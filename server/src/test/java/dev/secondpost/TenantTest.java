package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.secondpost.Api.Client;
import dev.secondpost.Api.Response;
import dev.secondpost.tenants.Tenancy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class TenantTest {

    private static final List<String> TABLES = List.of(
            "api_key",
            "event_type",
            "endpoint",
            "subscription",
            "message",
            "delivery",
            "signing_secret",
            "endpoint_health",
            "notification");

    @Autowired
    Api api;

    @Autowired
    Tenancy tenancy;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    @Qualifier("dispatch")
    DataSource dispatch;

    private long idOf(Client client) {
        return Infrastructure.admin()
                .sql("select id from tenant where name = :name")
                .param("name", client.get("/v1/me").text("tenant"))
                .query(Long.class)
                .single();
    }

    private static Response newKey(Client admin, String role) {
        return admin.send(HttpMethod.POST, "/v1/keys", Map.of("name", role, "role", role))
                .expect(201);
    }

    @Test
    void everyRoleMayDoItsPart() {
        Client admin = api.tenant();
        admin.type("order.paid");
        Client sender = admin.with(newKey(admin, "SENDER").text("secret"));
        Client reader = admin.with(newKey(admin, "READER").text("secret"));
        Map<String, Object> event = Map.of("type", "order.paid", "data", Map.of());
        Map<String, Object> endpoint = Api.endpointBody("https://example.com", "order.paid");
        sender.send(HttpMethod.POST, "/v1/messages", event).expect(202);
        reader.get("/v1/endpoints").expect(200);
        assertThat(reader.send(HttpMethod.POST, "/v1/messages", event).problem(403))
                .isEqualTo("forbidden");
        assertThat(sender.send(HttpMethod.POST, "/v1/endpoints", endpoint).problem(403))
                .isEqualTo("forbidden");
        assertThat(sender.send(HttpMethod.PUT, "/v1/event-types/a", Map.of("description", ""))
                        .problem(403))
                .isEqualTo("forbidden");
        assertThat(reader.get("/v1/keys").problem(403)).isEqualTo("forbidden");
        assertThat(api.anybody().get("/v1/endpoints").problem(401)).isEqualTo("unauthenticated");
        assertThat(admin.with("sp_wrong").get("/v1/endpoints").problem(401)).isEqualTo("unauthenticated");
    }

    @Test
    void aRevokedKeyStopsAtOnceAndTheLastAdminStays() {
        Client admin = api.tenant();
        Response key = newKey(admin, "SENDER");
        Client sender = admin.with(key.text("secret"));
        sender.get("/v1/me").expect(200);
        admin.send(HttpMethod.DELETE, "/v1/keys/" + key.text("id"), null).expect(204);
        assertThat(sender.get("/v1/me").problem(401)).isEqualTo("unauthenticated");
        assertThat(admin.send(
                                HttpMethod.DELETE,
                                "/v1/keys/" + admin.get("/v1/me").text("keyId"),
                                null)
                        .problem(409))
                .isEqualTo("last_admin_key");
        assertThat(admin.get("/v1/keys").body().toString()).doesNotContain("secret", "hash");
    }

    @Test
    void theApiShowsNothingOfOthers() {
        Client one = api.tenant();
        String endpoint = one.endpoint("order.paid", "https://example.com");
        String message = one.message("order.paid");
        Client other = api.tenant();
        assertThat(other.get("/v1/endpoints/" + endpoint).problem(404)).isEqualTo("not_found");
        assertThat(other.get("/v1/messages/" + message).problem(404)).isEqualTo("not_found");
        assertThat(other.send(HttpMethod.DELETE, "/v1/endpoints/" + endpoint, null)
                        .problem(404))
                .isEqualTo("not_found");
        assertThat(other.get("/v1/endpoints").body().path("items")).isEmpty();
        one.get("/v1/endpoints/" + endpoint).expect(200);
    }

    /** As if every query had forgotten its condition. */
    @Test
    void theDatabaseShowsOnlyTheTenantOfTheTransaction() {
        Client one = api.tenant();
        one.endpoint("order.paid", "https://example.com");
        one.message("order.paid");
        Client other = api.tenant();
        other.endpoint("order.paid", "https://example.com");
        other.message("order.paid");
        Infrastructure.admin().sql("""
                        insert into notification (tenant_id, id, kind, endpoint_id, url, created_at)
                        select tenant_id, 'ntf_' || substr(id, 4), 'ENDPOINT_DISABLED', id, url, now() from endpoint
                        on conflict do nothing
                        """).update();
        Infrastructure.admin().sql("""
                        insert into endpoint_health (tenant_id, endpoint_id) select tenant_id, id from endpoint
                        on conflict do nothing
                        """).update();
        long tenant = idOf(one);
        for (String table : TABLES) {
            String all = "select distinct tenant_id from " + table;
            assertThat(tenancy.read(
                            tenant, () -> jdbc.sql(all).query(Long.class).list()))
                    .as(table)
                    .containsExactly(tenant);
            assertThat(jdbc.sql(all).query(Long.class).list())
                    .as("%s, nobody", table)
                    .isEmpty();
        }
        assertThat(tenancy.read(
                        tenant,
                        () -> jdbc.sql("select id from tenant")
                                .query(Long.class)
                                .list()))
                .containsExactly(tenant);
        assertThat(tenancy.write(
                        tenant,
                        () -> jdbc.sql("update endpoint set url = 'https://evil.example'")
                                .update()))
                .isEqualTo(1);
        assertThat(other.get("/v1/endpoints").body().at("/items/0/url").asString())
                .isEqualTo("https://example.com");
        // Nor can a row be added for somebody else.
        long stranger = idOf(other);
        assertThatThrownBy(() -> tenancy.write(
                        tenant,
                        () -> jdbc.sql("insert into event_type (tenant_id, name, description) values (:id, 'x', '')")
                                .param("id", stranger)
                                .update()))
                .hasMessageContaining("row-level security");
    }

    /** Otherwise a delivery could have failed without an attempt, if the outcome came between two queries. */
    @Test
    void whatIsReadTogetherIsFromOneMoment() {
        Client client = api.tenant();
        client.type("order.paid");
        String types = "select count(*) from event_type";
        List<Long> counts = tenancy.read(idOf(client), () -> {
            long before = jdbc.sql(types).query(Long.class).single();
            CompletableFuture.runAsync(() -> client.type("order.shipped")).join();
            return List.of(before, jdbc.sql(types).query(Long.class).single());
        });
        assertThat(counts).containsExactly(1L, 1L);
        assertThat(client.get("/v1/event-types").body().path("items")).hasSize(2);
    }

    /** Neither role can do more than its work. */
    @Test
    void theRolesAreNarrow() {
        JdbcClient schedule = JdbcClient.create(dispatch);
        for (String statement : List.of(
                "select * from api_key",
                "select * from key_with_hash(''::bytea)",
                "delete from delivery",
                "update message set body = ''",
                "update endpoint set url = ''")) {
            assertThatThrownBy(() -> schedule.sql(statement).query().listOfRows())
                    .as(statement)
                    .hasMessageContaining("permission denied");
        }
        for (String statement : List.of(
                "delete from message",
                "update message set body = ''",
                "update delivery set attempts = 0",
                "insert into tenant (name) values ('mine')",
                "delete from api_key")) {
            assertThatThrownBy(() -> jdbc.sql(statement).update())
                    .as(statement)
                    .hasMessageContaining("permission denied");
        }
    }
}
