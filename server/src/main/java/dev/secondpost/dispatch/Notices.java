package dev.secondpost.dispatch;

import dev.secondpost.domain.Ids;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tells a tenant that an endpoint was disabled: in the list of notifications, and as a message to those of its other
 * endpoints that are subscribed to it.
 */
@Component
class Notices {

    /** A tenant that wants the messages creates this type and subscribes an endpoint. */
    static final String DISABLED = "secondpost.endpoint.disabled";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    Notices(@Qualifier(DispatchConfiguration.DISPATCH) JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** Must be called in the transaction that disables. */
    void disabled(long tenant, String endpoint, Instant failingSince) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        jdbc.sql("""
                        insert into notification (tenant_id, id, kind, endpoint_id, url, created_at)
                        select tenant_id, :id, 'ENDPOINT_DISABLED', id, url, :now from endpoint
                         where tenant_id = :tenant and id = :endpoint
                        """)
                .param("tenant", tenant)
                .param("id", Ids.next("ntf", now))
                .param("endpoint", endpoint)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
        List<String> readers = jdbc.sql("""
                        select s.endpoint_id from subscription s
                          join endpoint e on e.tenant_id = s.tenant_id and e.id = s.endpoint_id
                         where s.tenant_id = :tenant and s.event_type = :type
                           and e.disabled_at is null and e.deleted_at is null
                        """)
                .param("tenant", tenant)
                .param("type", DISABLED)
                .query(String.class)
                .list();
        if (!readers.isEmpty()) {
            send(tenant, body(endpoint, failingSince, now), readers, now);
        }
    }

    private String body(String endpoint, Instant failingSince, Instant now) {
        ObjectNode data = json.createObjectNode();
        data.put("endpointId", endpoint);
        data.put("failingSince", failingSince.toString());
        ObjectNode envelope = json.createObjectNode();
        envelope.put("type", DISABLED);
        envelope.put("timestamp", now.toString());
        envelope.set("data", data);
        return json.writeValueAsString(envelope);
    }

    private void send(long tenant, String body, List<String> readers, Instant now) {
        String message = Ids.next("msg", now);
        jdbc.sql("""
                        insert into message (tenant_id, id, event_type, body, accepted_at)
                        values (:tenant, :id, :type, :body, :now)
                        """)
                .param("tenant", tenant)
                .param("id", message)
                .param("type", DISABLED)
                .param("body", body)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
        for (String reader : readers) {
            jdbc.sql("""
                            insert into delivery (tenant_id, id, message_id, endpoint_id, created_at, next_attempt_at)
                            values (:tenant, :id, :message, :endpoint, :now, :now)
                            """)
                    .param("tenant", tenant)
                    .param("id", Ids.next("dlv", now))
                    .param("message", message)
                    .param("endpoint", reader)
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .update();
        }
    }
}
