package dev.secondpost.messages;

import dev.secondpost.messages.DeliveryLog.Delivery;
import dev.secondpost.tenants.Tenancy;
import dev.secondpost.web.ApiException;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Sends again what is done. A replay is one attempt, with the same message ID and body (docs/adr/0005). */
@Service
class Replays {

    /** Keeps the transaction small. Whoever has more asks again. */
    static final int MOST = 10_000;

    /**
     * What a replay of a time range did.
     *
     * @param replayed how many deliveries are sent again
     * @param left how many in the range still wait for somebody to ask again
     */
    record RangeReplay(int replayed, long left) {}

    private static final String FAILED = """
             where tenant_id = :tenant and endpoint_id = :endpoint and state = 'FAILED'
               and created_at >= :from and created_at < :to
            """;

    private final Tenancy tenancy;
    private final JdbcClient jdbc;
    private final DeliveryLog log;

    Replays(Tenancy tenancy, JdbcClient jdbc, DeliveryLog log) {
        this.tenancy = tenancy;
        this.jdbc = jdbc;
        this.log = log;
    }

    /** Sends one delivery again, also if it has arrived before. */
    Delivery one(long tenant, String id) {
        return tenancy.write(tenant, () -> {
            int queued = jdbc.sql("""
                            update delivery d
                               set state = 'QUEUED', next_attempt_at = now(), done_at = null,
                                   replay_after = coalesce(replay_after, claim), open_after = claim
                              from endpoint e
                             where d.tenant_id = :tenant and d.id = :id and d.state in ('DELIVERED', 'FAILED')
                               and e.tenant_id = d.tenant_id and e.id = d.endpoint_id and e.deleted_at is null
                               and e.disabled_at is null
                            """).param("tenant", tenant).param("id", id).update();
            Delivery now = log.find(tenant, id);
            if (queued == 0) {
                throw switch (now.state()) {
                    case QUEUED, HELD, SENDING, RETRYING ->
                        new ApiException(
                                HttpStatus.CONFLICT, "still_open", "This delivery is not done. It is sent anyway.");
                    case DELIVERED, FAILED, CANCELLED ->
                        isDisabled(tenant, now.endpointId())
                                ? disabled()
                                : new ApiException(
                                        HttpStatus.CONFLICT, "endpoint_deleted", "The endpoint was deleted.");
                };
            }
            return now;
        });
    }

    /**
     * Sends everything again that failed for one endpoint and was created in a range of time. First what has waited
     * longest: if it fails again, the next call goes on with the others.
     */
    RangeReplay range(long tenant, String endpoint, Instant from, Instant to) {
        return tenancy.write(tenant, () -> {
            requireEndpoint(tenant, endpoint);
            if (isDisabled(tenant, endpoint)) {
                throw disabled();
            }
            // Locked in the same order as by those who record outcomes.
            int replayed = jdbc.sql("""
                            with chosen as materialized (
                                select id from delivery
                            """ + FAILED + """
                                 order by done_at, id limit :most)
                            update delivery
                               set state = 'QUEUED', next_attempt_at = now(), done_at = null,
                                   replay_after = coalesce(replay_after, claim), open_after = claim
                             where tenant_id = :tenant and state = 'FAILED' and id = any (array(
                                   select d.id from delivery d
                                    where d.id = any (array(select chosen.id from chosen)) and d.state = 'FAILED'
                                    order by d.id collate "C" for update))
                            """)
                    .param("tenant", tenant)
                    .param("endpoint", endpoint)
                    .param("from", from.atOffset(ZoneOffset.UTC))
                    .param("to", to.atOffset(ZoneOffset.UTC))
                    .param("most", MOST)
                    .update();
            return new RangeReplay(replayed, count(tenant, endpoint, from, to));
        });
    }

    /** How many deliveries {@link #range} would send again. */
    long countRange(long tenant, String endpoint, Instant from, Instant to) {
        return tenancy.read(tenant, () -> {
            requireEndpoint(tenant, endpoint);
            return count(tenant, endpoint, from, to);
        });
    }

    private long count(long tenant, String endpoint, Instant from, Instant to) {
        return jdbc.sql("select count(*) from delivery" + FAILED)
                .param("tenant", tenant)
                .param("endpoint", endpoint)
                .param("from", from.atOffset(ZoneOffset.UTC))
                .param("to", to.atOffset(ZoneOffset.UTC))
                .query(Long.class)
                .single();
    }

    private static ApiException disabled() {
        return new ApiException(
                HttpStatus.CONFLICT, "endpoint_disabled", "Nothing is sent to this endpoint. Enable it first.");
    }

    private boolean isDisabled(long tenant, String endpoint) {
        return jdbc.sql("""
                        select 1 from endpoint
                         where tenant_id = :tenant and id = :id and disabled_at is not null and deleted_at is null
                        """)
                .param("tenant", tenant)
                .param("id", endpoint)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    private void requireEndpoint(long tenant, String id) {
        if (jdbc.sql("select 1 from endpoint where tenant_id = :tenant and id = :id and deleted_at is null")
                .param("tenant", tenant)
                .param("id", id)
                .query(Integer.class)
                .optional()
                .isEmpty()) {
            throw ApiException.notFound("endpoint", id);
        }
    }
}
