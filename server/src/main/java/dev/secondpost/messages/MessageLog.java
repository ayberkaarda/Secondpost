package dev.secondpost.messages;

import dev.secondpost.tenants.Tenancy;
import dev.secondpost.web.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** What became of messages. */
@Service
class MessageLog {

    /** @param body the exact text that endpoints get */
    record Message(String id, String type, Instant acceptedAt, String body, List<Delivery> deliveries) {}

    /**
     * A message on its way to one endpoint.
     *
     * @param state {@code QUEUED}, {@code SENDING}, {@code DELIVERED}, {@code FAILED} or {@code CANCELLED}
     * @param nextAttemptAt when it is tried next, or null if it is not waiting for that
     */
    record Delivery(
            String id,
            String endpointId,
            String url,
            String state,
            @Nullable Instant nextAttemptAt,
            List<Attempt> attempts) {}

    /**
     * One request to the endpoint.
     *
     * @param status the HTTP status, or null if there was no answer
     * @param failure why there was no answer, or null if there was one
     * @param excerpt the beginning of the answer
     * @param bytes how many bytes of the answer were read
     */
    record Attempt(
            int number,
            Instant sentAt,
            long millis,
            @Nullable Integer status,
            @Nullable String failure,
            String excerpt,
            long bytes) {}

    private record Of(String delivery, Attempt attempt) {}

    private final Tenancy tenancy;
    private final JdbcClient jdbc;

    MessageLog(Tenancy tenancy, JdbcClient jdbc) {
        this.tenancy = tenancy;
        this.jdbc = jdbc;
    }

    Message message(long tenant, String id) {
        return tenancy.read(tenant, () -> {
            Map<String, List<Attempt>> attempts = attempts(tenant, id);
            List<Delivery> deliveries = jdbc.sql("""
                            select d.id, d.endpoint_id, e.url, d.state,
                                   case when d.state = 'QUEUED' then d.next_attempt_at end as next_attempt_at
                              from delivery d join endpoint e on e.tenant_id = d.tenant_id and e.id = d.endpoint_id
                             where d.tenant_id = :tenant and d.message_id = :id order by d.id
                            """)
                    .param("tenant", tenant)
                    .param("id", id)
                    .query((rs, _) -> new Delivery(
                            rs.getString("id"),
                            rs.getString("endpoint_id"),
                            rs.getString("url"),
                            rs.getString("state"),
                            instant(rs, "next_attempt_at"),
                            attempts.getOrDefault(rs.getString("id"), List.of())))
                    .list();
            return jdbc.sql("""
                            select event_type, accepted_at, body from message where tenant_id = :tenant and id = :id
                            """)
                    .param("tenant", tenant)
                    .param("id", id)
                    .query((rs, _) -> new Message(
                            id,
                            rs.getString("event_type"),
                            rs.getObject("accepted_at", OffsetDateTime.class).toInstant(),
                            rs.getString("body"),
                            deliveries))
                    .optional()
                    .orElseThrow(() -> ApiException.notFound("message", id));
        });
    }

    private Map<String, List<Attempt>> attempts(long tenant, String message) {
        return jdbc
                .sql("""
                        select a.delivery_id, a.number, a.sent_at, a.millis, a.status, a.failure, a.excerpt, a.bytes
                          from attempt a join delivery d on d.tenant_id = a.tenant_id and d.id = a.delivery_id
                         where d.tenant_id = :tenant and d.message_id = :id order by a.delivery_id, a.number
                        """)
                .param("tenant", tenant)
                .param("id", message)
                .query((rs, _) -> new Of(
                        rs.getString("delivery_id"),
                        new Attempt(
                                rs.getInt("number"),
                                rs.getObject("sent_at", OffsetDateTime.class).toInstant(),
                                rs.getLong("millis"),
                                rs.getObject("status", Integer.class),
                                rs.getString("failure"),
                                rs.getString("excerpt"),
                                rs.getLong("bytes"))))
                .list()
                .stream()
                .collect(Collectors.groupingBy(Of::delivery, Collectors.mapping(Of::attempt, Collectors.toList())));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}
