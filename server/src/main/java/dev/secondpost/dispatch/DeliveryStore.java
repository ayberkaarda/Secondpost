package dev.secondpost.dispatch;

import dev.secondpost.domain.Outcome;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The deliveries of all tenants. */
@Repository
class DeliveryStore {

    /** A delivery that was just claimed, with all that has to be sent. */
    record Claimed(
            String id,
            int claim,
            String message,
            String url,
            String body,
            OffsetDateTime until,
            List<Sealed> secrets) {}

    /** @param id the ID of the secret, to which the vault has tied it */
    record Sealed(String id, String base64) {}

    /** A delivery that an outcome is about. */
    record Open(
            long tenant,
            String state,
            int claim,
            int attempts,
            int tries,
            @Nullable Integer replayAfter) {

        boolean isReplay(int claim) {
            return replayAfter != null && claim > replayAfter;
        }
    }

    private final JdbcClient jdbc;

    DeliveryStore(@Qualifier(DispatchConfiguration.DISPATCH) JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Takes deliveries that are due, also those whose lease has ended. Others skip what is taken here. */
    List<Claimed> claim(int most, Duration lease) {
        return jdbc.sql("""
                        with due as (
                            select tenant_id, id from delivery where next_attempt_at <= now()
                             order by next_attempt_at limit :most for update skip locked),
                        gone as (
                            -- A message can be accepted at the same moment at which its endpoint is deleted.
                            update delivery d set state = 'CANCELLED', next_attempt_at = null, done_at = now()
                              from due, endpoint e
                             where d.tenant_id = due.tenant_id and d.id = due.id
                               and e.tenant_id = d.tenant_id and e.id = d.endpoint_id and e.deleted_at is not null)
                        update delivery d
                           set state = 'SENDING', claim = d.claim + 1, next_attempt_at = now() + :lease * interval '1 ms'
                          from due, endpoint e, message m
                         where d.tenant_id = due.tenant_id and d.id = due.id
                           and e.tenant_id = d.tenant_id and e.id = d.endpoint_id and e.deleted_at is null
                           and m.tenant_id = d.tenant_id and m.id = d.message_id
                        returning d.id, d.claim, d.message_id, e.url, m.body, d.next_attempt_at,
                                  array(select s.id || ' ' || encode(s.sealed, 'base64') from signing_secret s
                                         where s.tenant_id = d.tenant_id and s.endpoint_id = d.endpoint_id
                                           and (s.expires_at is null or s.expires_at > now())
                                         order by s.id desc) as secrets
                        """)
                .param("most", most)
                .param("lease", lease.toMillis())
                .query((rs, _) -> new Claimed(
                        rs.getString("id"),
                        rs.getInt("claim"),
                        rs.getString("message_id"),
                        rs.getString("url"),
                        rs.getString("body"),
                        rs.getObject("next_attempt_at", OffsetDateTime.class),
                        sealed((String[]) rs.getArray("secrets").getArray())))
                .list();
    }

    private static List<Sealed> sealed(String[] texts) {
        return Arrays.stream(texts)
                .map(text -> text.split(" ", 2))
                .map(parts -> new Sealed(parts[0], parts[1]))
                .toList();
    }

    /** Makes a delivery due again that did not get to the broker, unless something has happened to it since. */
    void release(Claimed delivery, Duration pause) {
        jdbc.sql("""
                        update delivery set state = case when tries = 0 or replay_after is not null then 'QUEUED' else 'RETRYING' end,
                               next_attempt_at = now() + :pause * interval '1 ms'
                         where id = :id and claim = :claim and state = 'SENDING'
                        """)
                .param("pause", pause.toMillis())
                .param("id", delivery.id())
                .param("claim", delivery.claim())
                .update();
    }

    /** Locks a delivery until the transaction ends. */
    Optional<Open> lock(String id) {
        return jdbc.sql(
                        "select tenant_id, state, claim, attempts, tries, replay_after from delivery where id = :id for update")
                .param("id", id)
                .query((rs, _) -> new Open(
                        rs.getLong("tenant_id"),
                        rs.getString("state"),
                        rs.getInt("claim"),
                        rs.getInt("attempts"),
                        rs.getInt("tries"),
                        rs.getObject("replay_after", Integer.class)))
                .optional();
    }

    /** Adds the next attempt, unless this outcome was recorded before. The delivery must be locked. */
    boolean record(Open delivery, Outcome outcome) {
        return jdbc.sql("""
                        insert into attempt (tenant_id, delivery_id, number, claim, sent_at, millis, status, failure,
                                             excerpt, bytes, replay)
                        values (:tenant, :id, :number, :claim, :sentAt, :millis, nullif(:status, 0), :failure, :excerpt,
                                :bytes, :replay)
                        on conflict (tenant_id, delivery_id, claim) do nothing
                        """)
                        .param("tenant", delivery.tenant())
                        .param("id", outcome.delivery())
                        .param("number", delivery.attempts() + 1)
                        .param("claim", outcome.claim())
                        .param("sentAt", outcome.sentAt().atOffset(ZoneOffset.UTC))
                        .param("millis", outcome.millis())
                        .param("status", outcome.status())
                        .param(
                                "failure",
                                outcome.failure() == null
                                        ? null
                                        : outcome.failure().name())
                        .param("excerpt", outcome.excerpt())
                        .param("bytes", outcome.bytes())
                        .param("replay", delivery.isReplay(outcome.claim()))
                        .update()
                == 1;
    }

    void count(String id, boolean replay) {
        jdbc.sql("update delivery set attempts = attempts + 1, tries = tries + :try where id = :id")
                .param("try", replay ? 0 : 1)
                .param("id", id)
                .update();
    }

    void retry(String id, Duration wait) {
        jdbc.sql("""
                        update delivery set state = 'RETRYING', next_attempt_at = now() + :wait * interval '1 ms'
                         where id = :id
                        """).param("wait", wait.toMillis()).param("id", id).update();
    }

    void finish(String id, String state) {
        jdbc.sql("update delivery set state = :state, next_attempt_at = null, done_at = now() where id = :id")
                .param("state", state)
                .param("id", id)
                .update();
    }
}
