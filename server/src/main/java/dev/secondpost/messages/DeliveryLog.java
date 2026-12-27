package dev.secondpost.messages;

import dev.secondpost.messages.Attempts.Attempt;
import dev.secondpost.tenants.Tenancy;
import dev.secondpost.web.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** What became of messages. */
@Service
class DeliveryLog {

    /** @param body the exact text that endpoints get */
    record Message(String id, String type, Instant acceptedAt, String body, List<Delivery> deliveries) {}

    /**
     * A message on its way to one endpoint.
     *
     * @param nextAttemptAt when it is tried next, or null if it is not waiting for that. If it is held, the time of the
     *     next probe.
     * @param attempts how many requests were made
     * @param lastAttemptAt when the last one was sent, or null if there was none
     * @param lastStatus the HTTP status of its answer, or null if there was none
     * @param lastFailure why it had no answer, or null
     */
    record Delivery(
            String id,
            String messageId,
            String type,
            String endpointId,
            String url,
            DeliveryState state,
            Instant createdAt,
            @Nullable Instant nextAttemptAt,
            int attempts,
            @Nullable Instant lastAttemptAt,
            @Nullable Integer lastStatus,
            @Nullable String lastFailure) {}

    /** @param body the exact text that the endpoint gets */
    record DeliveryDetail(Delivery delivery, String body, List<Attempt> attempts) {}

    /** @param next where the next page begins, or null if this is the last one */
    record DeliveryPage(List<Delivery> items, @Nullable String next) {}

    /**
     * Which deliveries to show. Whatever is null does not matter.
     *
     * @param before only deliveries that are older than this one
     */
    record Filter(
            @Nullable DeliveryState state,
            @Nullable String endpoint,
            @Nullable String type,
            @Nullable String before) {}

    private static final String SELECT = """
            select d.id, d.message_id, m.event_type, d.endpoint_id, e.url, d.created_at, d.attempts,
                   case when held then 'HELD' else d.state end as state,
                   case when held then h.probe_at when d.state <> 'SENDING' then d.next_attempt_at end
                       as next_attempt_at,
                   a.sent_at, a.status, a.failure
              from delivery d
              join message m on m.tenant_id = d.tenant_id and m.id = d.message_id
              join endpoint e on e.tenant_id = d.tenant_id and e.id = d.endpoint_id
              left join endpoint_health h on h.tenant_id = d.tenant_id and h.endpoint_id = d.endpoint_id
             cross join lateral (
                   select coalesce(d.state in ('QUEUED', 'RETRYING') and d.next_attempt_at < h.probe_at, false) as held)
              left join lateral (
                   -- Not the one that was recorded last: an outcome can be late.
                   select sent_at, status, failure from attempt
                    where tenant_id = d.tenant_id and delivery_id = d.id
                    order by claim desc, sent_at desc limit 1) a on true
             where d.tenant_id = :tenant
            """;

    private final Tenancy tenancy;
    private final JdbcClient jdbc;
    private final Attempts attempts;

    DeliveryLog(Tenancy tenancy, JdbcClient jdbc, Attempts attempts) {
        this.tenancy = tenancy;
        this.jdbc = jdbc;
        this.attempts = attempts;
    }

    Message message(long tenant, String id) {
        return tenancy.read(
                tenant,
                () -> jdbc.sql(
                                "select event_type, accepted_at, body from message where tenant_id = :tenant and id = :id")
                        .param("tenant", tenant)
                        .param("id", id)
                        .query((rs, _) -> new Message(
                                id,
                                rs.getString("event_type"),
                                rs.getObject("accepted_at", OffsetDateTime.class)
                                        .toInstant(),
                                rs.getString("body"),
                                select(" and d.message_id = :id order by d.id", Map.of("tenant", tenant, "id", id))))
                        .optional()
                        .orElseThrow(() -> ApiException.notFound("message", id)));
    }

    DeliveryDetail delivery(long tenant, String id) {
        return tenancy.read(tenant, () -> {
            Delivery delivery = find(tenant, id);
            String body = jdbc.sql("select body from message where tenant_id = :tenant and id = :id")
                    .param("tenant", tenant)
                    .param("id", delivery.messageId())
                    .query(String.class)
                    .single();
            return new DeliveryDetail(delivery, body, attempts.of(tenant, id));
        });
    }

    /** Newest first. A delivery that changes while somebody turns the pages stays where it is. */
    DeliveryPage page(long tenant, Filter filter, int limit) {
        StringBuilder conditions = new StringBuilder();
        Map<String, Object> values = new java.util.HashMap<>(Map.of("tenant", tenant, "limit", limit + 1));
        if (filter.state() != null) {
            if (filter.state() == DeliveryState.HELD) {
                conditions.append(" and held");
            } else {
                conditions.append(" and d.state = :state and not held");
                values.put("state", filter.state().name());
            }
        }
        if (filter.endpoint() != null) {
            conditions.append(" and d.endpoint_id = :endpoint");
            values.put("endpoint", filter.endpoint());
        }
        if (filter.type() != null) {
            conditions.append(" and m.event_type = :type");
            values.put("type", filter.type());
        }
        if (filter.before() != null) {
            conditions.append(" and d.id < :before");
            values.put("before", filter.before());
        }
        conditions.append(" order by d.id desc limit :limit");
        List<Delivery> found = new ArrayList<>(tenancy.read(tenant, () -> select(conditions.toString(), values)));
        if (found.size() <= limit) {
            return new DeliveryPage(found, null);
        }
        found.removeLast();
        return new DeliveryPage(found, found.getLast().id());
    }

    /** Must be called in a transaction of the tenant. */
    Delivery find(long tenant, String id) {
        return select(" and d.id = :id", Map.of("tenant", tenant, "id", id)).stream()
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("delivery", id));
    }

    private List<Delivery> select(String conditions, Map<String, Object> values) {
        return jdbc.sql(SELECT + conditions)
                .params(values)
                .query((rs, _) -> delivery(rs))
                .list();
    }

    private static Delivery delivery(ResultSet rs) throws SQLException {
        return new Delivery(
                rs.getString("id"),
                rs.getString("message_id"),
                rs.getString("event_type"),
                rs.getString("endpoint_id"),
                rs.getString("url"),
                DeliveryState.valueOf(rs.getString("state")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                instant(rs, "next_attempt_at"),
                rs.getInt("attempts"),
                instant(rs, "sent_at"),
                rs.getObject("status", Integer.class),
                rs.getString("failure"));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}
