package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.secondpost.Api.Client;
import dev.secondpost.domain.Job;
import dev.secondpost.domain.Outcome;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** One endpoint or tenant in trouble does not become the trouble of the others. */
@IntegrationTest
@TestPropertySource(
        properties = {
            "secondpost.dispatch.retries.waits=1h",
            "secondpost.dispatch.per-endpoint=4",
            "secondpost.dispatch.per-tenant=6",
            "secondpost.dispatch.batch=5",
            "secondpost.health.break-after=3",
            "secondpost.health.first-pause=1500ms",
            "secondpost.health.longest-pause=1500ms"
        })
class HealthTest {

    @Autowired
    Api api;

    @Autowired
    FakeCarrier carrier;

    private static String url() {
        return "https://" + UUID.randomUUID() + ".example.com/in";
    }

    private static JsonNode endpoint(Client client, String id) {
        return client.get("/v1/endpoints/" + id).expect(200).body();
    }

    private static int count(Client client, String state) {
        return client.get("/v1/deliveries?state=" + state)
                .expect(200)
                .body()
                .path("items")
                .size();
    }

    private static List<String> send(Client client, int messages) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < messages; i++) {
            ids.add(client.message("order.paid"));
        }
        return ids;
    }

    @Test
    void anEndpointThatDoesNotAnswerGetsOnlyProbes() {
        Client client = api.tenant();
        String url = url();
        String id = client.endpoint("order.paid", url);
        carrier.answer(url, FakeCarrier::silence);
        send(client, 3);
        await().until(() -> endpoint(client, id).path("state").asString().equals("UNREACHABLE"));
        send(client, 4);
        assertThat(count(client, "HELD")).isGreaterThanOrEqualTo(3);
        JsonNode health = endpoint(client, id).path("health");
        assertThat(health.path("lastFailure").asString()).isEqualTo("TIMEOUT");
        assertThat(Instant.parse(health.path("nextProbeAt").asString())).isAfter(Instant.now());
        assertThat(Duration.between(
                        Instant.parse(health.path("failingSince").asString()),
                        Instant.parse(health.path("disableAt").asString())))
                .isEqualTo(Duration.ofDays(3));
        // The probe fails as well, and it was the only one.
        await().until(() -> carrier.jobs(url).size() == 4);
        await().until(() -> count(client, "RETRYING") + count(client, "HELD") == 7);
        assertThat(count(client, "QUEUED")).isZero();
        carrier.answer(url, job -> FakeCarrier.status(job, 200));
        // The next one succeeds, and everything that was held follows at once.
        await().until(() -> count(client, "DELIVERED") == 3);
        assertThat(endpoint(client, id).path("state").asString()).isEqualTo("HEALTHY");
        assertThat(count(client, "RETRYING")).isEqualTo(4);
        assertThat(count(client, "HELD")).isZero();
    }

    /** It costs little, and the schedule gives it time to recover. */
    @Test
    void anEndpointThatAnswersWithErrorsKeepsItsSchedule() {
        Client client = api.tenant();
        String url = url();
        String id = client.endpoint("order.paid", url);
        carrier.answer(url, job -> FakeCarrier.status(job, 500));
        send(client, 9);
        await().until(() -> count(client, "RETRYING") == 9);
        assertThat(endpoint(client, id).path("state").asString()).isEqualTo("FAILING");
        assertThat(endpoint(client, id).at("/health/lastExcerpt").asString()).isEqualTo("answer 500");
    }

    @Test
    void anEndpointAndATenantHaveLimitedPlaces() {
        Client busy = api.tenant();
        List<String> urls = List.of(url(), url(), url());
        for (String url : urls) {
            busy.endpoint("order.paid", url);
            carrier.answer(url, _ -> null);
        }
        send(busy, 10);
        Client other = api.tenant();
        String quick = url();
        other.endpoint("order.paid", quick);
        send(other, 10);
        // 30 deliveries are due before these.
        await().until(() -> count(other, "DELIVERED") == 10);
        assertThat(count(busy, "SENDING")).isEqualTo(6);
        assertThat(urls).allSatisfy(url -> assertThat(carrier.jobs(url)).hasSizeBetween(1, 4));
        // As soon as one is done there is room for another.
        String first = urls.stream()
                .filter(url -> !carrier.jobs(url).isEmpty())
                .findFirst()
                .orElseThrow();
        carrier.report(FakeCarrier.status(carrier.jobs(first).getFirst(), 200));
        await().until(() ->
                urls.stream().mapToInt(url -> carrier.jobs(url).size()).sum() == 7);
        assertThat(count(busy, "SENDING")).isEqualTo(6);
    }

    @Test
    void tenantsTakeTurns() throws SQLException {
        Client first = api.tenant();
        String slow = url();
        first.endpoint("order.paid", slow);
        Client second = api.tenant();
        String quick = url();
        second.endpoint("order.paid", quick);
        try (Connection connection = Infrastructure.connection();
                Statement statement = connection.createStatement()) {
            // Nobody claims while another session has the lock.
            statement.execute("select pg_advisory_lock(7258001)");
            send(first, 20);
            send(second, 1);
            assertThat(carrier.jobs(slow)).isEmpty();
        }
        // Five are claimed at once.
        await().until(() -> carrier.jobs(slow).size() == 20);
        assertThat(carrier.order().stream()
                        .filter(url -> url.equals(slow) || url.equals(quick))
                        .limit(5))
                .contains(quick);
    }

    @Test
    void aFailureFromBeforeTheLastSuccessSaysNothing() {
        Client client = api.tenant();
        String url = url();
        String id = client.endpoint("order.paid", url);
        carrier.answer(url, _ -> null);
        send(client, 2);
        await().until(() -> carrier.jobs(url).size() == 2);
        Outcome old = FakeCarrier.status(carrier.jobs(url).getFirst(), 500);
        carrier.report(new Outcome(
                carrier.jobs(url).get(1).delivery(), 1, old.sentAt().plusSeconds(1), 5, 200, null, "", 0, Map.of()));
        await().until(() ->
                endpoint(client, id).path("state").asString().equals("HEALTHY") && count(client, "DELIVERED") == 1);
        carrier.report(old);
        await().until(() -> count(client, "RETRYING") == 1);
        assertThat(endpoint(client, id).path("state").asString()).isEqualTo("HEALTHY");
    }

    /** What was with a carrier when it was disabled is not swept, and must not go out again after enabling. */
    @Test
    void enablingDoesNotSendWhatWaitedBefore() {
        Client client = api.tenant();
        String url = url();
        String id = client.endpoint("order.paid", url);
        carrier.answer(url, _ -> null);
        send(client, 6);
        await().until(() -> carrier.jobs(url).size() == 4);
        Infrastructure.admin()
                .sql("update endpoint set disabled_at = now() where id = :id")
                .param("id", id)
                .update();
        client.send(HttpMethod.POST, "/v1/endpoints/" + id + "/enable", null).expect(200);
        assertThat(count(client, "FAILED")).isEqualTo(6);
        // An outcome of before still counts if it is good.
        carrier.report(FakeCarrier.status(carrier.jobs(url).getFirst(), 200));
        await().until(() -> count(client, "DELIVERED") == 1);
        assertThat(count(client, "FAILED")).isEqualTo(5);
        assertThat(carrier.jobs(url)).hasSize(4);
    }

    @Test
    void anEndpointThatFailsForTooLongIsDisabled() {
        Client client = api.tenant();
        String url = url();
        String id = client.endpoint("order.paid", url);
        String reader = url();
        client.endpoint("secondpost.endpoint.disabled", reader);
        carrier.answer(url, job -> FakeCarrier.status(job, 500));
        send(client, 2);
        await().until(() -> count(client, "RETRYING") == 2);
        assertThat(client.get("/v1/notifications").body().path("items")).isEmpty();
        Infrastructure.admin().sql("""
                        update endpoint_health set failing_since = now() - interval '72 hours' where endpoint_id = :id
                        """).param("id", id).update();
        List<String> last = send(client, 1);
        await().until(() -> endpoint(client, id).path("state").asString().equals("DISABLED"));
        await().until(() -> count(client, "FAILED") == 3);

        assertThat(client.get("/v1/notifications").body().path("items").values())
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.path("kind").asString()).isEqualTo("ENDPOINT_DISABLED");
                    assertThat(notice.path("endpointId").asString()).isEqualTo(id);
                });
        // The notice is about the address of that time.
        Map<String, Object> moved = Map.of("url", url(), "description", "", "eventTypes", List.of("order.paid"));
        client.send(HttpMethod.PUT, "/v1/endpoints/" + id, moved).expect(200);
        assertThat(client.get("/v1/notifications").body().at("/items/0/url").asString())
                .isEqualTo(url);
        client.send(
                        HttpMethod.PUT,
                        "/v1/endpoints/" + id,
                        Map.of("url", url, "description", "", "eventTypes", List.of("order.paid")))
                .expect(200);
        await().until(() -> carrier.jobs(reader).size() == 1);
        assertThat(carrier.jobs(reader).getFirst().body()).contains("\"type\":\"secondpost.endpoint.disabled\"", id);
        assertThat(api.tenant().get("/v1/notifications").body().path("items")).isEmpty();

        // What comes now is kept for a replay, and not sent.
        int sent = carrier.jobs(url).size();
        String later = send(client, 1).getFirst();
        assertThat(client.delivery(later).path("state").asString()).isEqualTo("FAILED");
        String delivery = client.delivery(last.getFirst()).path("id").asString();
        assertThat(client.send(HttpMethod.POST, "/v1/deliveries/" + delivery + "/replay", null)
                        .problem(409))
                .isEqualTo("endpoint_disabled");
        String replay = "/v1/endpoints/" + id + "/replay";
        Map<String, String> range = Map.of("from", "2026-01-01T00:00:00Z", "to", "2100-01-01T00:00:00Z");
        assertThat(client.send(HttpMethod.POST, replay, range).problem(409)).isEqualTo("endpoint_disabled");
        assertThat(carrier.jobs(url)).hasSize(sent);

        carrier.answer(url, job -> FakeCarrier.status(job, 200));
        assertThat(api.tenant()
                        .send(HttpMethod.POST, "/v1/endpoints/" + id + "/enable", null)
                        .problem(404))
                .isEqualTo("not_found");
        assertThat(client.send(HttpMethod.POST, "/v1/endpoints/" + id + "/enable", null)
                        .expect(200)
                        .text("state"))
                .isEqualTo("HEALTHY");
        client.send(HttpMethod.POST, replay, range).expect(202);
        await().until(() -> carrier.jobs(url).stream()
                .map(Job::headers)
                .anyMatch(headers -> later.equals(headers.get("Webhook-Id"))));
        await().until(() -> count(client, "FAILED") == 0);
    }

    @Test
    void aNewAddressBeginsWithACleanSheet() {
        Client client = api.tenant();
        String url = url();
        String id = client.endpoint("order.paid", url);
        carrier.answer(url, FakeCarrier::silence);
        send(client, 3);
        await().until(() -> endpoint(client, id).path("state").asString().equals("UNREACHABLE"));
        String moved = url();
        client.send(
                        HttpMethod.PUT,
                        "/v1/endpoints/" + id,
                        Map.of("url", moved, "description", "", "eventTypes", List.of("order.paid")))
                .expect(200);
        assertThat(endpoint(client, id).path("state").asString()).isEqualTo("HEALTHY");
        send(client, 1);
        await().until(() -> carrier.jobs(moved).size() == 1);
    }

    @Test
    void onlySecondpostSendsItsOwnEvents() {
        Client client = api.tenant();
        client.type("secondpost.endpoint.disabled");
        assertThat(client.send(
                                HttpMethod.POST,
                                "/v1/messages",
                                Map.of("type", "secondpost.endpoint.disabled", "data", Map.of()))
                        .problem(422))
                .isEqualTo("reserved_event_type");
        assertThat(client.send(HttpMethod.PUT, "/v1/event-types/secondpost.other", Map.of("description", ""))
                        .problem(422))
                .isEqualTo("reserved_event_type");
    }
}
