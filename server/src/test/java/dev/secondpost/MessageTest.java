package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.secondpost.Api.Client;
import dev.secondpost.Api.Response;
import dev.secondpost.domain.Job;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class MessageTest {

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

    @Test
    void anEventGoesToEveryEndpointThatWantsIt() {
        Client client = api.tenant();
        String one = url();
        String two = url();
        String other = url();
        client.endpoint("order.paid", one);
        client.endpoint("order.paid", two);
        client.endpoint("order.shipped", other);
        Response accepted = client.send(HttpMethod.POST, "/v1/messages", """
                        {"type": "order.paid", "data": {"amount": 10.50, "huge": 123456789012345678901234567890, "x": 1E+3,
                         "text": "ç\\u0000"}}
                        """).expect(202);
        assertThat(accepted.body().path("deliveries").asInt()).isEqualTo(2);
        String id = accepted.text("id");
        await().until(() -> !carrier.jobs(one).isEmpty() && !carrier.jobs(two).isEmpty());
        Job job = carrier.jobs(one).getFirst();
        assertThat(job.headers()).containsEntry("Webhook-Id", id);
        assertThat(job.body())
                .isEqualTo(carrier.jobs(two).getFirst().body())
                .isEqualTo(client.get("/v1/messages/" + id).text("body"))
                .startsWith("{\"type\":\"order.paid\",\"timestamp\":\"" + accepted.text("acceptedAt") + "\",\"data\":{")
                .contains("\"amount\":10.50,", "\"huge\":123456789012345678901234567890,", "\\u0000");
        await().untilAsserted(() -> assertThat(client.get("/v1/messages/" + id)
                        .body()
                        .path("deliveries")
                        .values())
                .extracting(delivery -> delivery.path("state").asString())
                .containsExactly("DELIVERED", "DELIVERED"));
        assertThat(carrier.jobs(other)).isEmpty();
    }

    @Test
    void theLogSaysWhatTheEndpointAnswered() {
        Client client = api.tenant();
        String url = url();
        client.endpoint("order.paid", url);
        carrier.answer(url, job -> FakeCarrier.status(job, 500));
        String message = client.message("order.paid");
        awaitState(client, message, "FAILED");
        JsonNode delivery = client.delivery(message);
        assertThat(delivery.path("nextAttemptAt").isNull()).isTrue();
        assertThat(delivery.path("attempts").asInt()).isEqualTo(3);
        JsonNode attempt = client.attempts(message).get(0);
        assertThat(attempt.path("status").asInt()).isEqualTo(500);
        assertThat(attempt.path("failure").isNull()).isTrue();
        assertThat(attempt.path("excerpt").asString()).isEqualTo("answer 500");

        carrier.answer(url, FakeCarrier::silence);
        String silent = client.message("order.paid");
        awaitState(client, silent, "FAILED");
        JsonNode none = client.attempts(silent).get(0);
        assertThat(none.path("status").isNull()).isTrue();
        assertThat(none.path("failure").asString()).isEqualTo("TIMEOUT");
    }

    /** The company did not get the answer and sends the request again, even while the first one is still running. */
    @Test
    void aKeyMakesOneMessageOfManyRequests() throws Exception {
        Client client = api.tenant();
        String url = url();
        client.endpoint("order.paid", url);
        Map<String, Object> event = Map.of("type", "order.paid", "data", Map.of("order", 7));
        List<Response> responses = Parallel.run(IntStream.range(0, 12)
                .<Callable<Response>>mapToObj(_ -> () -> client.send("order-7", event))
                .toList());
        assertThat(responses).extracting(Response::status).containsOnlyOnce(202).containsOnly(200, 202);
        assertThat(responses)
                .extracting(Response::body)
                .containsOnly(responses.getFirst().body());
        awaitState(client, responses.getFirst().text("id"), "DELIVERED");
        assertThat(carrier.jobs(url)).hasSize(1);

        // The members of an object have no order.
        String[] same = {"{\"a\": 1, \"b\": {\"c\": 2, \"d\": 3}}", "{\"b\": {\"d\": 3, \"c\": 2}, \"a\": 1}"};
        assertThat(Stream.of(same)
                        .map(data -> client.send("order-9", "{\"type\": \"order.paid\", \"data\": " + data + "}"))
                        .map(Response::status))
                .containsExactly(202, 200);

        Map<String, Object> changed = Map.of("type", "order.paid", "data", Map.of("order", 8));
        assertThat(client.send("order-7", changed).problem(422)).isEqualTo("idempotency_key_reused");
        // Another tenant can use the same key.
        Client other = api.tenant();
        other.endpoint("order.paid", url());
        other.send("order-7", changed).expect(202);
    }

    @Test
    void refusesWhatCannotBeSent() {
        Client client = api.tenant();
        client.type("order.paid");
        assertThat(client.send(HttpMethod.POST, "/v1/messages", Map.of("type", "order.lost", "data", Map.of()))
                        .problem(422))
                .isEqualTo("unknown_event_type");
        for (String body : List.of(
                "{\"type\": \"order.paid\"}",
                "{\"type\": \"order.paid\", \"data\": null}",
                "{\"type\": \"order.paid\", \"data\": 5}",
                "{\"type\": \"order.paid\", \"data\": {}, \"more\": 1}",
                "{\"type\": \"order.paid\", \"data\": {\"a\": 1, \"a\": 2}}",
                "{")) {
            assertThat(client.send(HttpMethod.POST, "/v1/messages", body).status())
                    .as(body)
                    .isEqualTo(400);
        }
        Map<String, Object> event = Map.of("type", "order.paid", "data", Map.of());
        for (String key : List.of("", "a b", "ü", "k".repeat(201))) {
            assertThat(client.send(key, event).status()).as(key).isEqualTo(400);
        }
        assertThat(client.send(
                                HttpMethod.POST,
                                "/v1/messages",
                                Map.of("type", "order.paid", "data", Map.of("a", "x".repeat(262_144))))
                        .problem(413))
                .isEqualTo("body_too_large");
        // Nobody wants it, and that is fine.
        assertThat(client.send(HttpMethod.POST, "/v1/messages", event)
                        .expect(202)
                        .body()
                        .path("deliveries")
                        .asInt())
                .isZero();
    }
}
