package dev.secondpost.endpoints;

import dev.secondpost.domain.EndpointUrl;
import dev.secondpost.domain.Ids;
import dev.secondpost.domain.PublicAddress;
import dev.secondpost.domain.SigningSecret;
import dev.secondpost.endpoints.Endpoint.EndpointHealth;
import dev.secondpost.endpoints.Endpoint.EndpointState;
import dev.secondpost.health.HealthProperties;
import dev.secondpost.tenants.Tenancy;
import dev.secondpost.web.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class Endpoints {

    /** Every message of a tenant can go to all of them in one transaction (docs/adr/0002). */
    static final int MAX = 100;

    private static final String SELECT = """
            select e.id, e.url, e.description, e.created_at, e.disabled_at,
                   h.failing_since, h.open_since, h.probe_at, h.last_success_at, h.last_attempt_at, h.last_status,
                   h.last_failure, h.last_excerpt,
                   array(select s.event_type from subscription s
                          where s.tenant_id = e.tenant_id and s.endpoint_id = e.id order by s.event_type) as event_types
              from endpoint e left join endpoint_health h on h.tenant_id = e.tenant_id and h.endpoint_id = e.id
             where e.tenant_id = :tenant and e.deleted_at is null
            """;

    private final Tenancy tenancy;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final EndpointProperties properties;
    private final Secrets secrets;
    private final Duration disableAfter;

    Endpoints(
            Tenancy tenancy,
            JdbcClient jdbc,
            Clock clock,
            EndpointProperties properties,
            Secrets secrets,
            HealthProperties health) {
        this.disableAfter = health.disableAfter();
        this.tenancy = tenancy;
        this.jdbc = jdbc;
        this.clock = clock;
        this.properties = properties;
        this.secrets = secrets;
    }

    /** @param secret signs the requests, and is shown only now */
    record Created(Endpoint endpoint, SigningSecret secret) {}

    Created create(long tenant, String url, String description, Set<String> types) {
        String address = checked(url);
        return tenancy.write(tenant, () -> {
            tenancy.lock(tenant);
            if (all(tenant).size() >= MAX) {
                throw new ApiException(
                        HttpStatus.CONFLICT, "too_many_endpoints", "A tenant has at most %d endpoints.".formatted(MAX));
            }
            String id = Ids.next("ep", clock.instant());
            jdbc.sql("insert into endpoint (tenant_id, id, url, description) values (:tenant, :id, :url, :description)")
                    .param("tenant", tenant)
                    .param("id", id)
                    .param("url", address)
                    .param("description", description)
                    .update();
            subscribe(tenant, id, types);
            SigningSecret secret = secrets.add(tenant, id);
            return new Created(find(tenant, id), secret);
        });
    }

    /** Replaces everything that can be changed. Messages that were accepted before go to the new address, too. */
    Endpoint replace(long tenant, String id, String url, String description, Set<String> types) {
        String address = checked(url);
        return tenancy.write(tenant, () -> {
            lock(tenant, id);
            // What is known is about the old address.
            jdbc.sql("""
                            delete from endpoint_health h using endpoint e
                             where h.tenant_id = :tenant and h.endpoint_id = :id
                               and e.tenant_id = h.tenant_id and e.id = h.endpoint_id and e.url <> :url
                            """)
                    .param("tenant", tenant)
                    .param("id", id)
                    .param("url", address)
                    .update();
            jdbc.sql("""
                            update endpoint set url = :url, description = :description
                             where tenant_id = :tenant and id = :id and deleted_at is null
                            """)
                    .param("url", address)
                    .param("description", description)
                    .param("tenant", tenant)
                    .param("id", id)
                    .update();
            jdbc.sql("delete from subscription where tenant_id = :tenant and endpoint_id = :id")
                    .param("tenant", tenant)
                    .param("id", id)
                    .update();
            subscribe(tenant, id, types);
            return find(tenant, id);
        });
    }

    /** Sends to it again, as if it were new. Deliveries that failed stay failed until somebody replays them. */
    Endpoint enable(long tenant, String id) {
        return tenancy.write(tenant, () -> {
            lock(tenant, id);
            if (find(tenant, id).state() == EndpointState.DISABLED) {
                // What the schedule has not ended yet. Nobody expects these to go out now.
                end(tenant, id, "FAILED");
                jdbc.sql("delete from endpoint_health where tenant_id = :tenant and endpoint_id = :id")
                        .param("tenant", tenant)
                        .param("id", id)
                        .update();
                jdbc.sql("update endpoint set disabled_at = null where tenant_id = :tenant and id = :id")
                        .param("tenant", tenant)
                        .param("id", id)
                        .update();
            }
            return find(tenant, id);
        });
    }

    /** Nothing more is sent to it. A request that is on its way is not called back. */
    void delete(long tenant, String id) {
        tenancy.write(tenant, () -> {
            lock(tenant, id);
            jdbc.sql("""
                            update endpoint set deleted_at = now()
                             where tenant_id = :tenant and id = :id and deleted_at is null
                            """).param("tenant", tenant).param("id", id).update();
            jdbc.sql("delete from subscription where tenant_id = :tenant and endpoint_id = :id")
                    .param("tenant", tenant)
                    .param("id", id)
                    .update();
            return end(tenant, id, "CANCELLED");
        });
    }

    /** First of all, so that nobody who changes an endpoint waits for another one in a circle. */
    private void lock(long tenant, String id) {
        var _ = jdbc.sql("""
                        select 1 from endpoint where tenant_id = :tenant and id = :id and deleted_at is null
                           for no key update
                        """)
                .param("tenant", tenant)
                .param("id", id)
                .query(Integer.class)
                .optional()
                .orElseThrow(() -> ApiException.notFound("endpoint", id));
    }

    /** Ends all deliveries that wait. They are locked in the same order as by those who record outcomes. */
    private int end(long tenant, String id, String state) {
        return jdbc.sql("""
                        update delivery set state = :state, next_attempt_at = null, done_at = now()
                         where id = any (array(
                               select d.id from delivery d
                                where d.tenant_id = :tenant and d.endpoint_id = :id and d.next_attempt_at is not null
                                order by d.id collate "C" for update))
                        """)
                .param("state", state)
                .param("tenant", tenant)
                .param("id", id)
                .update();
    }

    List<Endpoint> list(long tenant) {
        return tenancy.read(tenant, () -> all(tenant));
    }

    Endpoint get(long tenant, String id) {
        return tenancy.read(tenant, () -> find(tenant, id));
    }

    private String checked(String url) {
        try {
            EndpointUrl address = EndpointUrl.parse(url);
            if (!address.isEncrypted() && !properties.allowHttp()) {
                throw new IllegalArgumentException("must begin with https://");
            }
            // A name can change its address at any time, so names are checked by the carrier for each request.
            // An address that is written as numbers can be refused now.
            if (address.literal()
                    .filter(literal -> !PublicAddress.isPublic(literal))
                    .isPresent()) {
                throw new IllegalArgumentException("must be on the internet");
            }
            return address.toString();
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "invalid_url", "The address " + e.getMessage() + ".");
        }
    }

    private void subscribe(long tenant, String id, Set<String> types) {
        Set<String> known =
                new HashSet<>(jdbc.sql("select name from event_type where tenant_id = :tenant and name in (:names)")
                        .param("tenant", tenant)
                        .param("names", types)
                        .query(String.class)
                        .list());
        Set<String> unknown = new TreeSet<>(types);
        unknown.removeAll(known);
        if (!unknown.isEmpty()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "unknown_event_type",
                    "There is no event type " + String.join(", ", unknown) + ".");
        }
        jdbc.sql("""
                        insert into subscription (tenant_id, endpoint_id, event_type)
                        select :tenant, :id, name from event_type where tenant_id = :tenant and name in (:names)
                        """)
                .param("tenant", tenant)
                .param("id", id)
                .param("names", types)
                .update();
    }

    private List<Endpoint> all(long tenant) {
        return jdbc.sql(SELECT + " order by e.created_at, e.id")
                .param("tenant", tenant)
                .query(this::endpoint)
                .list();
    }

    private Endpoint find(long tenant, String id) {
        Optional<Endpoint> found = jdbc.sql(SELECT + " and e.id = :id")
                .param("tenant", tenant)
                .param("id", id)
                .query(this::endpoint)
                .optional();
        return found.orElseThrow(() -> ApiException.notFound("endpoint", id));
    }

    private Endpoint endpoint(ResultSet rs, int row) throws SQLException {
        Instant failingSince = instant(rs, "failing_since");
        Instant disabledAt = instant(rs, "disabled_at");
        Instant heldSince = instant(rs, "open_since");
        boolean disabled = disabledAt != null;
        EndpointState state = disabled
                ? EndpointState.DISABLED
                : heldSince != null
                        ? EndpointState.UNREACHABLE
                        : failingSince != null ? EndpointState.FAILING : EndpointState.HEALTHY;
        EndpointHealth health = new EndpointHealth(
                failingSince,
                disabled || failingSince == null ? null : failingSince.plus(disableAfter),
                disabledAt,
                disabled ? null : heldSince,
                disabled ? null : instant(rs, "probe_at"),
                instant(rs, "last_success_at"),
                instant(rs, "last_attempt_at"),
                rs.getObject("last_status", Integer.class),
                rs.getString("last_failure"),
                rs.getString("last_excerpt"));
        return new Endpoint(
                rs.getString("id"),
                rs.getString("url"),
                rs.getString("description"),
                List.of((String[]) rs.getArray("event_types").getArray()),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                state,
                health);
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}
