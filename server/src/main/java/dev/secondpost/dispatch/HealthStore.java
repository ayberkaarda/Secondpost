package dev.secondpost.dispatch;

import dev.secondpost.domain.Health;
import dev.secondpost.domain.HealthPolicy;
import dev.secondpost.domain.Outcome;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** How the endpoints of all tenants are doing. */
@Repository
class HealthStore {

    private final JdbcClient jdbc;

    HealthStore(@Qualifier(DispatchConfiguration.DISPATCH) JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** An endpoint of a tenant. In the order in which they are locked. */
    record Endpoint(long tenant, String id) implements Comparable<Endpoint> {

        @Override
        public int compareTo(Endpoint other) {
            return id.compareTo(other.id);
        }
    }

    private static final String SELECT = """
            select failing_since, silent, open_since, probe_at, probes from endpoint_health
             where tenant_id = :tenant and endpoint_id = :endpoint
            """;

    /**
     * Whether these outcomes would change nothing that matters: the endpoint is known to be good or known to answer with
     * errors, and that was written down less than a second ago. Without this, all outcomes of a busy endpoint would wait
     * for each other.
     */
    boolean isOldNews(Endpoint endpoint, List<Outcome> outcomes, Instant now, HealthPolicy policy) {
        Optional<Health> recent = jdbc.sql(SELECT + " and last_attempt_at > now() - interval '1 second'")
                .param("tenant", endpoint.tenant())
                .param("endpoint", endpoint.id())
                .query((rs, _) -> health(rs))
                .optional();
        if (recent.isEmpty() || recent.get().isHopeless(now, policy)) {
            return false;
        }
        Health health = recent.get();
        return outcomes.stream()
                .allMatch(outcome -> health.after(outcome, now, policy).equals(health));
    }

    /** Locks the row until the transaction ends. */
    Health lock(Endpoint endpoint) {
        jdbc.sql("""
                        insert into endpoint_health (tenant_id, endpoint_id) values (:tenant, :endpoint)
                        on conflict do nothing
                        """)
                .param("tenant", endpoint.tenant())
                .param("endpoint", endpoint.id())
                .update();
        return jdbc.sql(SELECT + " for update")
                .param("tenant", endpoint.tenant())
                .param("endpoint", endpoint.id())
                .query((rs, _) -> health(rs))
                .single();
    }

    private static Health health(ResultSet rs) throws SQLException {
        return new Health(
                instant(rs, "failing_since"),
                rs.getInt("silent"),
                instant(rs, "open_since"),
                instant(rs, "probe_at"),
                rs.getInt("probes"));
    }

    /** @param outcomes at least one, oldest first */
    void save(Endpoint endpoint, Health health, List<Outcome> outcomes) {
        Outcome last = outcomes.getLast();
        Instant success = outcomes.stream()
                .filter(Outcome::succeeded)
                .map(Outcome::sentAt)
                .max(Instant::compareTo)
                .orElse(null);
        jdbc.sql("""
                        update endpoint_health
                           set failing_since = :failingSince, silent = :silent, open_since = :openSince,
                               probe_at = :probeAt, probes = :probes,
                               last_success_at = greatest(last_success_at, :success),
                               last_attempt_at = :sentAt, last_status = nullif(:status, 0), last_failure = :failure,
                               last_excerpt = :excerpt
                         where tenant_id = :tenant and endpoint_id = :endpoint
                        """)
                .param("failingSince", at(health.failingSince()))
                .param("silent", health.silent())
                .param("openSince", at(health.openSince()))
                .param("probeAt", at(health.probeAt()))
                .param("probes", health.probes())
                .param("success", at(success))
                .param("sentAt", at(last.sentAt()))
                .param("status", last.status())
                .param("failure", last.failure() == null ? null : last.failure().name())
                .param("excerpt", DeliveryStore.storable(last.excerpt()))
                .param("tenant", endpoint.tenant())
                .param("endpoint", endpoint.id())
                .update();
    }

    /** False if somebody else has done it, or is changing the endpoint now. Then the next failure tries again. */
    boolean disable(Endpoint endpoint) {
        return jdbc.sql("""
                        update endpoint set disabled_at = now() where id in (
                            select id from endpoint
                             where tenant_id = :tenant and id = :endpoint and disabled_at is null and deleted_at is null
                               for no key update skip locked)
                        """)
                        .param("tenant", endpoint.tenant())
                        .param("endpoint", endpoint.id())
                        .update()
                == 1;
    }

    private static @Nullable OffsetDateTime at(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}
