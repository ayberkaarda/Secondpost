package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.secondpost.Api.Client;
import dev.secondpost.Api.Response;
import dev.secondpost.domain.Job;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** Here a delivery is tried three times. */
@IntegrationTest
class RetryTest {

    @Autowired
    Api api;

    @Autowired
    FakeCarrier carrier;

    private static String url() {
        return "https://" + UUID.randomUUID() + ".example.com/in";
    }

    private static void awaitState(Client client, String message, String state) {
        await().untilAsserted(() ->
                assertThat(client.delivery(message).path("state").asString()).isEqualTo(state));
    }

    private static List<Boolean> replays(Client client, String message) {
        return client.attempts(message).values().stream()
                .map(attempt -> attempt.path("replay").asBoolean())
                .toList();
    }

    @Test
    void triesAgainUntilItArrives() {
        Client client = api.tenant();
        String url = url();
        client.endpoint("order.paid", url);
        carrier.answer(url, job -> FakeCarrier.status(job, job.claim() < 3 ? 503 : 200));
        String message = client.message("order.paid");
        awaitState(client, message, "DELIVERED");
        assertThat(client.attempts(message).values())
                .extracting(attempt -> attempt.path("status").asInt())
                .containsExactly(503, 503, 200);
        assertThat(carrier.jobs(url))
                .extracting(Job::body)
                .containsOnly(carrier.jobs(url).getFirst().body());
        JsonNode delivery = client.delivery(message);
        assertThat(delivery.path("lastStatus").asInt()).isEqualTo(200);
        assertThat(delivery.path("attempts").asInt()).isEqualTo(3);
    }

    @Test
    void givesUpAndAReplayIsOneMoreAttempt() {
        Client client = api.tenant();
        String url = url();
        client.endpoint("order.paid", url);
        carrier.answer(url, job -> FakeCarrier.status(job, 500));
        String message = client.message("order.paid");
        awaitState(client, message, "FAILED");
        assertThat(replays(client, message)).containsExactly(false, false, false);
        String replay = "/v1/deliveries/" + client.delivery(message).path("id").asString() + "/replay";

        client.send(HttpMethod.POST, replay, null).expect(202);
        await().until(() -> client.attempts(message).size() == 4);
        awaitState(client, message, "FAILED");
        // Still broken, and nobody tries again by themselves.
        assertThat(client.delivery(message).path("nextAttemptAt").isNull()).isTrue();

        carrier.answer(url, job -> FakeCarrier.status(job, 200));
        assertThat(client.send(HttpMethod.POST, replay, null).expect(202).text("state"))
                .isEqualTo("QUEUED");
        awaitState(client, message, "DELIVERED");
        // The customer lost it and wants it once more.
        client.send(HttpMethod.POST, replay, null).expect(202);
        await().until(() -> client.attempts(message).size() == 6);
        assertThat(replays(client, message)).containsExactly(false, false, false, true, true, true);
        assertThat(carrier.jobs(url))
                .extracting(job -> job.headers().get("Webhook-Id"))
                .containsOnly(message);
    }

    /** A replay that nobody answers for is handed over again, but it is still one attempt and still a replay. */
    @Test
    void refusesToReplayWhatIsStillOpen() {
        Client client = api.tenant();
        String url = url();
        String endpoint = client.endpoint("order.paid", url);
        carrier.answer(url, _ -> null);
        String message = client.message("order.paid");
        String id = client.delivery(message).path("id").asString();
        assertThat(client.send(HttpMethod.POST, "/v1/deliveries/" + id + "/replay", null)
                        .problem(409))
                .isEqualTo("still_open");
        client.send(HttpMethod.DELETE, "/v1/endpoints/" + endpoint, null).expect(204);
        assertThat(client.send(HttpMethod.POST, "/v1/deliveries/" + id + "/replay", null)
                        .problem(409))
                .isEqualTo("endpoint_deleted");
        assertThat(api.tenant()
                        .send(HttpMethod.POST, "/v1/deliveries/" + id + "/replay", null)
                        .problem(404))
                .isEqualTo("not_found");
    }

    @Test
    void replaysWhatFailedInARange() {
        Client client = api.tenant();
        String url = url();
        String endpoint = client.endpoint("order.paid", url);
        String other = url();
        client.endpoint("order.paid", other);
        carrier.answer(url, job -> FakeCarrier.status(job, 500));
        carrier.answer(other, job -> FakeCarrier.status(job, 500));
        List<String> messages = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            messages.add(client.message("order.paid"));
        }
        String failed = "/v1/deliveries?state=FAILED";
        await().until(() -> client.get(failed).body().path("items").size() == 8);
        String from = accepted(client, messages.get(1));
        String to = accepted(client, messages.get(3));
        String path = "/v1/endpoints/" + endpoint + "/replay";
        assertThat(client.get(path + "?from=" + from + "&to=" + to)
                        .expect(200)
                        .body()
                        .path("failed")
                        .asInt())
                .isEqualTo(2);
        carrier.answer(url, job -> FakeCarrier.status(job, 200));
        Map<String, String> range = Map.of("from", from, "to", to);
        Response replay = client.send(HttpMethod.POST, path, range).expect(202);
        assertThat(replay.body().path("replayed").asInt()).isEqualTo(2);
        assertThat(replay.body().path("left").asInt()).isZero();
        await().until(() -> client.get("/v1/deliveries?state=DELIVERED")
                        .body()
                        .path("items")
                        .size()
                == 2);
        assertThat(client.get("/v1/deliveries?state=DELIVERED")
                        .body()
                        .path("items")
                        .values())
                .extracting(delivery -> delivery.path("messageId").asString())
                .containsExactly(messages.get(2), messages.get(1));
        assertThat(client.get(failed).body().path("items")).hasSize(6);
        // Again there is nothing to do.
        assertThat(client.send(HttpMethod.POST, path, range)
                        .body()
                        .path("replayed")
                        .asInt())
                .isZero();
        for (Map<String, String> wrong : List.of(
                Map.of("from", to, "to", from),
                Map.of("from", from),
                Map.of("from", "+300000-01-01T00:00:00Z", "to", "+300001-01-01T00:00:00Z"))) {
            assertThat(client.send(HttpMethod.POST, path, wrong).status()).isEqualTo(400);
        }
        assertThat(api.tenant().send(HttpMethod.POST, path, range).problem(404)).isEqualTo("not_found");
    }

    private static String accepted(Client client, String message) {
        return Instant.parse(client.get("/v1/messages/" + message).text("acceptedAt"))
                .toString();
    }

    @Test
    void theLogIsReadPageByPage() {
        Client client = api.tenant();
        String paid = client.endpoint("order.paid", url());
        client.endpoint("order.shipped", url());
        List<String> messages = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            messages.add(client.message(i == 2 ? "order.shipped" : "order.paid"));
        }
        Collections.reverse(messages);
        List<String> seen = new ArrayList<>();
        String before = "";
        do {
            JsonNode page =
                    client.get("/v1/deliveries?limit=2" + before).expect(200).body();
            page.path("items").forEach(item -> seen.add(item.path("messageId").asString()));
            before = page.path("next").isNull()
                    ? null
                    : "&before=" + page.path("next").asString();
        } while (before != null);
        assertThat(seen).containsExactlyElementsOf(messages);
        assertThat(client.get("/v1/deliveries?type=order.shipped").body().path("items"))
                .hasSize(1);
        assertThat(client.get("/v1/deliveries?endpoint=" + paid).body().path("items"))
                .hasSize(4);
        assertThat(api.tenant().get("/v1/deliveries").body().path("items")).isEmpty();
        assertThat(client.get("/v1/deliveries?state=LOST").status()).isEqualTo(400);
        assertThat(client.get("/v1/deliveries?limit=201").problem(400)).isEqualTo("invalid_request");
    }
}
