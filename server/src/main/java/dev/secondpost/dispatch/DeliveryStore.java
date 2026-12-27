package dev.secondpost.dispatch;

import dev.secondpost.domain.Outcome;
import java.time.Duration;
import java.time.Instant;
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
            @Nullable String trace,
            OffsetDateTime until,
            List<Sealed> secrets) {}

    /** @param place the endpoint and the ID of the secret, to which the vault has tied it */
    record Sealed(String place, String base64) {}

    /** A delivery that an outcome is about. */
    record Open(
            long tenant,
            String endpoint,
            String state,
            int claim,
            int attempts,
            int tries,
            @Nullable Integer replayAfter,
            int openAfter,
            Instant createdAt) {

        boolean isOpen() {
            return state.equals("QUEUED") || state.equals("SENDING") || state.equals("RETRYING");
        }

        /** Whether the claim is older than the last wish for a replay. */
        boolean isBeforeReplay(int claim) {
            return claim <= openAfter;
        }

        boolean isReplay(int claim) {
            return replayAfter != null && claim > replayAfter;
        }
    }

    private final JdbcClient jdbc;

    DeliveryStore(@Qualifier(DispatchConfiguration.DISPATCH) JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Whoever holds this lock claims. With two at the same time neither would see what the other one adds. */
    static final long TURN = 7_258_001;

    /**
     * The endpoints that have something waiting. It jumps from one to the next in the index, so it does not matter how
     * much is waiting for each.
     */
    private static final String LANES = """
            with recursive lane (id) as (
                (select endpoint_id from delivery where next_attempt_at is not null order by endpoint_id limit 1)
                union all
                select (select d.endpoint_id from delivery d
                         where d.next_attempt_at is not null and d.endpoint_id > lane.id
                         order by d.endpoint_id limit 1)
                  from lane where lane.id is not null)
            """;

    /** Must be called in a transaction, which holds the lock. False if another instance has it. */
    boolean takeTurn() {
        // Does not wait for the disk, which would cost a busy endpoint most of its places. A crash can lose a claim,
        // and then
        // two jobs have the same number. Both outcomes are recorded all the same.
        jdbc.sql("set local synchronous_commit = off").update();
        return jdbc.sql("select pg_try_advisory_xact_lock(:turn)")
                .param("turn", TURN)
                .query(Boolean.class)
                .single();
    }

    /**
     * Takes deliveries that are due, also those whose lease has ended. Tenants take turns, and the endpoints of a tenant
     * as well, so nobody waits behind the queue of somebody else (docs/adr/0008).
     *
     * <p>The tables grow faster than the statistics of the planner, and a wrong guess once made it combine every message
     * of a tenant with every delivery. So rows are looked up one by one ({@code lateral} with {@code offset 0} or a lock,
     * and {@code any (array(...))}), which leaves it no choice.
     */
    List<Claimed> claim(int most, int perEndpoint, int perTenant, Duration lease) {
        return jdbc.sql(LANES + """
                        , place as (
                            select e.tenant_id, e.id, busy.n as busy,
                                   case when e.deleted_at is not null or e.disabled_at is not null then 0
                                        when h.probe_at > now() then 0
                                        when h.probe_at is not null then 1 - busy.n
                                        else :perEndpoint - busy.n end as free
                              from lane join endpoint e on e.id = lane.id
                              left join endpoint_health h on h.tenant_id = e.tenant_id and h.endpoint_id = e.id
                             cross join lateral (
                                   select count(*) as n from delivery s
                                    where s.endpoint_id = e.id and s.state = 'SENDING' and s.next_attempt_at > now()) busy),
                        ready as (
                            select place.tenant_id, d.id, d.next_attempt_at,
                                   row_number() over (partition by place.id order by d.next_attempt_at, d.id)
                                       + place.busy as turn
                              from place cross join lateral (
                                   select d.id, d.next_attempt_at from delivery d
                                    where d.endpoint_id = place.id and d.next_attempt_at <= now()
                                    order by d.next_attempt_at limit greatest(place.free, 0)) d),
                        fair as (
                            select ready.id, ready.next_attempt_at,
                                   -- Whoever has the fewest requests under way comes first.
                                   tenant.busy + row_number() over (
                                       partition by ready.tenant_id
                                       order by ready.turn, ready.next_attempt_at, ready.id) as turn
                              from ready join (
                                   select tenant_id, sum(busy) as busy from place group by tenant_id) tenant
                                on tenant.tenant_id = ready.tenant_id),
                        chosen as (
                            select fair.id from fair
                             where fair.turn <= :perTenant
                             order by fair.turn, fair.next_attempt_at limit :most),
                        due as (
                            select one.tenant_id, one.id from chosen cross join lateral (
                                   select d.tenant_id, d.id from delivery d
                                    where d.id = chosen.id and d.next_attempt_at <= now()
                                      for update skip locked) one),
                        claimed as (
                            update delivery d
                               set state = 'SENDING', claim = d.claim + 1,
                                   next_attempt_at = now() + :lease * interval '1 ms'
                             where d.id = any (array(select due.id from due))
                            returning d.tenant_id, d.id, d.claim, d.message_id, d.endpoint_id, d.next_attempt_at)
                        select c.id, c.claim, c.message_id, e.url, m.body, m.trace, c.next_attempt_at,
                               array(select s.endpoint_id || '/' || s.id || ' ' || encode(s.sealed, 'base64') from signing_secret s
                                      where s.tenant_id = c.tenant_id and s.endpoint_id = c.endpoint_id
                                        and (s.expires_at is null or s.expires_at > now())
                                      order by s.id desc) as secrets
                          from claimed c
                         cross join lateral (
                               select url from endpoint
                                where tenant_id = c.tenant_id and id = c.endpoint_id offset 0) e
                         cross join lateral (
                               select body, trace from message
                                where tenant_id = c.tenant_id and id = c.message_id offset 0) m
                        """)
                .param("most", most)
                .param("perEndpoint", perEndpoint)
                .param("perTenant", perTenant)
                .param("lease", lease.toMillis())
                .query((rs, _) -> new Claimed(
                        rs.getString("id"),
                        rs.getInt("claim"),
                        rs.getString("message_id"),
                        rs.getString("url"),
                        rs.getString("body"),
                        rs.getString("trace"),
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

    /** Ends what waits for endpoints that get nothing any more. Returns how many there were, at most as many as asked. */
    int sweep(int most) {
        return jdbc.sql(LANES + """
                        , stopped as (
                            select waiting.id, e.deleted_at is not null as deleted
                              from lane join endpoint e on e.id = lane.id
                               and (e.deleted_at is not null or e.disabled_at is not null)
                             cross join lateral (
                                   select d.id from delivery d
                                    where d.endpoint_id = e.id and d.next_attempt_at is not null
                                      and (d.state <> 'SENDING' or d.next_attempt_at <= now())
                                    limit :most) waiting
                             limit :most),
                        mine as (
                            select d.id, stopped.deleted from stopped join delivery d on d.id = stopped.id
                             where d.next_attempt_at is not null for update of d skip locked)
                        update delivery d
                           set state = case when mine.deleted then 'CANCELLED' else 'FAILED' end,
                               next_attempt_at = null, done_at = now()
                          from mine where d.id = mine.id
                        """).param("most", most).update();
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
                        "select tenant_id, endpoint_id, state, claim, attempts, tries, replay_after, open_after, created_at from delivery where id = :id for update")
                .param("id", id)
                .query((rs, _) -> new Open(
                        rs.getLong("tenant_id"),
                        rs.getString("endpoint_id"),
                        rs.getString("state"),
                        rs.getInt("claim"),
                        rs.getInt("attempts"),
                        rs.getInt("tries"),
                        rs.getObject("replay_after", Integer.class),
                        rs.getInt("open_after"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    /** Adds the next attempt, unless this outcome was recorded before. The delivery must be locked. */
    boolean record(Open delivery, Outcome outcome, String headers) {
        return jdbc.sql("""
                        insert into attempt (tenant_id, delivery_id, number, claim, sent_at, millis, status, failure,
                                             excerpt, bytes, replay, headers)
                        values (:tenant, :id, :number, :claim, :sentAt, :millis, nullif(:status, 0), :failure, :excerpt,
                                :bytes, :replay, :headers::jsonb)
                        on conflict (tenant_id, delivery_id, claim, sent_at) do nothing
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
                        .param("excerpt", storable(outcome.excerpt()))
                        .param("bytes", outcome.bytes())
                        .param("replay", delivery.isReplay(outcome.claim()))
                        .param("headers", headers)
                        .update()
                == 1;
    }

    /** An endpoint can answer with anything, and PostgreSQL has no text with a null character. */
    static String storable(String text) {
        return text.replace('\0', '\uFFFD');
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
