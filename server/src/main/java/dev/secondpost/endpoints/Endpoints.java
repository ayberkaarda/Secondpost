package dev.secondpost.endpoints;

import dev.secondpost.domain.EndpointUrl;
import dev.secondpost.domain.Ids;
import dev.secondpost.domain.PublicAddress;
import dev.secondpost.domain.SigningSecret;
import dev.secondpost.tenants.Tenancy;
import dev.secondpost.web.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class Endpoints {

    /** Every message of a tenant can go to all of them in one transaction (docs/adr/0002). */
    static final int MAX = 100;

    private static final String SELECT = """
            select e.id, e.url, e.description, e.created_at,
                   array(select s.event_type from subscription s
                          where s.tenant_id = e.tenant_id and s.endpoint_id = e.id order by s.event_type) as event_types
              from endpoint e where e.tenant_id = :tenant and e.deleted_at is null
            """;

    private final Tenancy tenancy;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final EndpointProperties properties;
    private final Secrets secrets;

    Endpoints(Tenancy tenancy, JdbcClient jdbc, Clock clock, EndpointProperties properties, Secrets secrets) {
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
            int changed = jdbc.sql("""
                            update endpoint set url = :url, description = :description
                             where tenant_id = :tenant and id = :id and deleted_at is null
                            """)
                    .param("url", address)
                    .param("description", description)
                    .param("tenant", tenant)
                    .param("id", id)
                    .update();
            if (changed == 0) {
                throw ApiException.notFound("endpoint", id);
            }
            jdbc.sql("delete from subscription where tenant_id = :tenant and endpoint_id = :id")
                    .param("tenant", tenant)
                    .param("id", id)
                    .update();
            subscribe(tenant, id, types);
            return find(tenant, id);
        });
    }

    /** Nothing more is sent to it. A request that is on its way is not called back. */
    void delete(long tenant, String id) {
        tenancy.write(tenant, () -> {
            int deleted = jdbc.sql("""
                            update endpoint set deleted_at = now()
                             where tenant_id = :tenant and id = :id and deleted_at is null
                            """).param("tenant", tenant).param("id", id).update();
            if (deleted == 0) {
                throw ApiException.notFound("endpoint", id);
            }
            jdbc.sql("delete from subscription where tenant_id = :tenant and endpoint_id = :id")
                    .param("tenant", tenant)
                    .param("id", id)
                    .update();
            return jdbc.sql("""
                            update delivery set state = 'CANCELLED', next_attempt_at = null, done_at = now()
                             where tenant_id = :tenant and endpoint_id = :id and next_attempt_at is not null
                            """).param("tenant", tenant).param("id", id).update();
        });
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
                .query((rs, _) -> endpoint(rs))
                .list();
    }

    private Endpoint find(long tenant, String id) {
        Optional<Endpoint> found = jdbc.sql(SELECT + " and e.id = :id")
                .param("tenant", tenant)
                .param("id", id)
                .query((rs, _) -> endpoint(rs))
                .optional();
        return found.orElseThrow(() -> ApiException.notFound("endpoint", id));
    }

    private static Endpoint endpoint(ResultSet rs) throws SQLException {
        return new Endpoint(
                rs.getString("id"),
                rs.getString("url"),
                rs.getString("description"),
                List.of((String[]) rs.getArray("event_types").getArray()),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
