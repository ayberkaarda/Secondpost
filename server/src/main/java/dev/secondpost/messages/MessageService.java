package dev.secondpost.messages;

import dev.secondpost.domain.Ids;
import dev.secondpost.tenants.Tenancy;
import dev.secondpost.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Accepts events. What it returns is committed together with a delivery for each endpoint (docs/adr/0002). */
@Service
class MessageService {

    /**
     * A message that was accepted.
     *
     * @param deliveries how many endpoints it goes to
     */
    record Accepted(String id, String type, Instant acceptedAt, int deliveries) {}

    /** @param repeated whether an earlier request with the same key created the message */
    record Answer(Accepted message, boolean repeated) {}

    private final Tenancy tenancy;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final JsonMapper sorted;
    private final Clock clock;
    private final CurrentTrace trace;

    MessageService(Tenancy tenancy, JdbcClient jdbc, JsonMapper json, Clock clock, CurrentTrace trace) {
        this.trace = trace;
        this.tenancy = tenancy;
        this.jdbc = jdbc;
        this.json = json;
        this.sorted =
                json.rebuild().enable(JsonNodeFeature.WRITE_PROPERTIES_SORTED).build();
        this.clock = clock;
    }

    Answer accept(long tenant, String type, ObjectNode data, @Nullable String key) {
        if (type.startsWith("secondpost.")) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "reserved_event_type", "Only Secondpost sends such events.");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        ObjectNode envelope = json.createObjectNode();
        envelope.put("type", type);
        envelope.put("timestamp", now.toString());
        envelope.set("data", data);
        String body = json.writeValueAsString(envelope);
        byte[] fingerprint = key == null ? null : fingerprint(type, data);
        return tenancy.write(tenant, () -> {
            requireType(tenant, type);
            String id = Ids.next("msg", now);
            int stored = jdbc.sql("""
                            insert into message (tenant_id, id, event_type, body, accepted_at, idempotency_key, fingerprint,
                                                 trace)
                            values (:tenant, :id, :type, :body, :now, :key, :fingerprint, :trace)
                            on conflict (tenant_id, idempotency_key) where idempotency_key is not null do nothing
                            """)
                    .param("tenant", tenant)
                    .param("id", id)
                    .param("type", type)
                    .param("body", body)
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .param("key", key)
                    .param("fingerprint", fingerprint)
                    .param("trace", trace.parent())
                    .update();
            if (stored == 0) {
                // The one that was first has committed: the insert waited for it.
                return new Answer(earlier(tenant, String.valueOf(key), fingerprint), true);
            }
            return new Answer(new Accepted(id, type, now, fanOut(tenant, id, type, now)), false);
        });
    }

    private void requireType(long tenant, String type) {
        if (jdbc.sql("select 1 from event_type where tenant_id = :tenant and name = :type")
                .param("tenant", tenant)
                .param("type", type)
                .query(Integer.class)
                .optional()
                .isEmpty()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "unknown_event_type",
                    "There is no event type " + type + ". Create it first.");
        }
    }

    private int fanOut(long tenant, String message, String type, Instant now) {
        List<String> endpoints = jdbc.sql("""
                        select s.endpoint_id from subscription s
                          join endpoint e on e.tenant_id = s.tenant_id and e.id = s.endpoint_id
                         where s.tenant_id = :tenant and s.event_type = :type and e.deleted_at is null
                        """)
                .param("tenant", tenant)
                .param("type", type)
                .query(String.class)
                .list();
        if (!endpoints.isEmpty()) {
            jdbc.sql("""
                            insert into delivery (tenant_id, id, message_id, endpoint_id, created_at, state, next_attempt_at,
                                                  done_at)
                            select :tenant, one.id, :message, one.endpoint, :now,
                                   -- Nothing is sent to a disabled endpoint, but a replay can bring it later.
                                   case when e.disabled_at is null then 'QUEUED' else 'FAILED' end,
                                   case when e.disabled_at is null then :now::timestamptz end,
                                   case when e.disabled_at is not null then :now::timestamptz end
                              from unnest(:ids::text[], :endpoints::text[]) as one (id, endpoint)
                              join endpoint e on e.tenant_id = :tenant and e.id = one.endpoint
                            """)
                    .param("tenant", tenant)
                    .param("message", message)
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .param(
                            "ids",
                            endpoints.stream().map(_ -> Ids.next("dlv", now)).toArray(String[]::new))
                    .param("endpoints", endpoints.toArray(String[]::new))
                    .update();
        }
        return endpoints.size();
    }

    private Accepted earlier(long tenant, String key, byte[] fingerprint) {
        record Earlier(Accepted message, boolean same) {}
        Earlier earlier = jdbc.sql("""
                        select m.id, m.event_type, m.accepted_at, m.fingerprint = :fingerprint as same,
                               (select count(*) from delivery d
                                 where d.tenant_id = m.tenant_id and d.message_id = m.id) as deliveries
                          from message m where m.tenant_id = :tenant and m.idempotency_key = :key
                        """)
                .param("tenant", tenant)
                .param("key", key)
                .param("fingerprint", fingerprint)
                .query((rs, _) -> new Earlier(
                        new Accepted(
                                rs.getString("id"),
                                rs.getString("event_type"),
                                rs.getObject("accepted_at", OffsetDateTime.class)
                                        .toInstant(),
                                rs.getInt("deliveries")),
                        rs.getBoolean("same")))
                .single();
        if (!earlier.same()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "idempotency_key_reused",
                    "Another message was sent with this idempotency key. Nothing was sent now.");
        }
        return earlier.message();
    }

    /** The members of an object have no order, so another one is the same event. */
    private byte[] fingerprint(String type, ObjectNode data) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((type + "\n" + sorted.writeValueAsString(data)).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
