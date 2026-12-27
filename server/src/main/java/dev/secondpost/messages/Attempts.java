package dev.secondpost.messages;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** What happened each time when something was sent. */
@Repository
class Attempts {

    /**
     * One request to the endpoint.
     *
     * @param replay whether somebody asked for it, or it was sent by the schedule
     * @param status the HTTP status, or null if there was no answer
     * @param failure why there was no answer, or null if there was one
     * @param excerpt the beginning of the answer
     * @param bytes how many bytes of the answer were read
     */
    record Attempt(
            int number,
            boolean replay,
            java.time.Instant sentAt,
            long millis,
            @Nullable Integer status,
            @Nullable String failure,
            String excerpt,
            long bytes) {}

    private final JdbcClient jdbc;

    Attempts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Oldest first. */
    List<Attempt> of(long tenant, String delivery) {
        return jdbc.sql("""
                        select number, replay, sent_at, millis, status, failure, excerpt, bytes from attempt
                         where tenant_id = :tenant and delivery_id = :delivery order by number
                        """)
                .param("tenant", tenant)
                .param("delivery", delivery)
                .query((rs, _) -> new Attempt(
                        rs.getInt("number"),
                        rs.getBoolean("replay"),
                        rs.getObject("sent_at", OffsetDateTime.class).toInstant(),
                        rs.getLong("millis"),
                        rs.getObject("status", Integer.class),
                        rs.getString("failure"),
                        rs.getString("excerpt"),
                        rs.getLong("bytes")))
                .list();
    }
}
