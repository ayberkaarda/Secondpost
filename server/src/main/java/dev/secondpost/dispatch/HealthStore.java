package dev.secondpost.dispatch;

import dev.secondpost.domain.Health;
import dev.secondpost.domain.Outcome;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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

    /**
     * Whether another success would change nothing that matters. Without this, every success of a busy endpoint would
     * wait for the one before.
     */
    boolean isKnownToBeGood(long tenant, String endpoint) {
        return jdbc.sql("""
                        select 1 from endpoint_health
                         where tenant_id = :tenant and endpoint_id = :endpoint and failing_since is null
                           and last_success_at > now() - interval '1 second'
                        """)
                .param("tenant", tenant)
                .param("endpoint", endpoint)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** Locks the row until the transaction ends. */
    Health lock(long tenant, String endpoint) {
        jdbc.sql("""
                        insert into endpoint_health (tenant_id, endpoint_id) values (:tenant, :endpoint)
                        on conflict do nothing
                        """).param("tenant", tenant).param("endpoint", endpoint).update();
        return jdbc.sql("""
                        select failing_since, silent, open_since, probe_at, probes from endpoint_health
                         where tenant_id = :tenant and endpoint_id = :endpoint for update
                        """)
                .param("tenant", tenant)
                .param("endpoint", endpoint)
                .query((rs, _) -> new Health(
                        instant(rs, "failing_since"),
                        rs.getInt("silent"),
                        instant(rs, "open_since"),
                        instant(rs, "probe_at"),
                        rs.getInt("probes")))
                .single();
    }

    void save(long tenant, String endpoint, Health health, Outcome outcome) {
        jdbc.sql("""
                        update endpoint_health
                           set failing_since = :failingSince, silent = :silent, open_since = :openSince,
                               probe_at = :probeAt, probes = :probes,
                               last_success_at = case when :succeeded then greatest(last_success_at, :sentAt)
                                                      else last_success_at end,
                               last_attempt_at = :sentAt, last_status = nullif(:status, 0), last_failure = :failure,
                               last_excerpt = :excerpt
                         where tenant_id = :tenant and endpoint_id = :endpoint
                        """)
                .param("failingSince", at(health.failingSince()))
                .param("silent", health.silent())
                .param("openSince", at(health.openSince()))
                .param("probeAt", at(health.probeAt()))
                .param("probes", health.probes())
                .param("succeeded", outcome.succeeded())
                .param("sentAt", at(outcome.sentAt()))
                .param("status", outcome.status())
                .param(
                        "failure",
                        outcome.failure() == null ? null : outcome.failure().name())
                .param("excerpt", outcome.excerpt())
                .param("tenant", tenant)
                .param("endpoint", endpoint)
                .update();
    }

    /** False if somebody else has done it, or is changing the endpoint now. Then the next failure tries again. */
    boolean disable(long tenant, String endpoint) {
        return jdbc.sql("""
                        update endpoint set disabled_at = now() where id in (
                            select id from endpoint
                             where tenant_id = :tenant and id = :endpoint and disabled_at is null and deleted_at is null
                               for no key update skip locked)
                        """).param("tenant", tenant).param("endpoint", endpoint).update() == 1;
    }

    private static @Nullable OffsetDateTime at(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}
