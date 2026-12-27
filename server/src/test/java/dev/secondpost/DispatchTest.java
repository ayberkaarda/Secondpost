package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.secondpost.Api.Client;
import dev.secondpost.domain.Job;
import dev.secondpost.domain.Outcome;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;

/** What is accepted arrives, although something breaks on the way. */
@IntegrationTest
@TestPropertySource(properties = "secondpost.dispatch.lease=2s")
class DispatchTest {

    @Autowired
    Api api;

    @Autowired
    FakeCarrier carrier;

    private static String url() {
        return "https://" + UUID.randomUUID() + ".example.com/in";
    }

    private static String state(Client client, String message) {
        return client.delivery(message).path("state").asString();
    }

    @Test
    void aJobThatGetsLostIsHandedOverAgain() {
        Client client = api.tenant();
        String url = url();
        client.endpoint("order.paid", url);
        carrier.answer(url, job -> job.claim() < 3 ? null : FakeCarrier.status(job, 200));
        String message = client.message("order.paid");
        await().until(() -> state(client, message).equals("DELIVERED"));
        assertThat(carrier.jobs(url)).extracting(Job::claim).containsExactly(1, 2, 3);
        assertThat(client.attempts(message)).hasSize(1);
    }

    @Test
    void anOutcomeCountsOnceAndALateSuccessStillCounts() {
        Client client = api.tenant();
        String url = url();
        client.endpoint("order.paid", url);
        carrier.answer(url, _ -> null);
        String message = client.message("order.paid");
        await().until(() -> carrier.jobs(url).size() >= 2);
        Job first = carrier.jobs(url).getFirst();
        // The second one has it now, so a failure of the first one changes nothing.
        carrier.report(FakeCarrier.status(first, 500));
        carrier.report(FakeCarrier.status(first, 500));
        await().until(() -> client.attempts(message).size() == 1);
        assertThat(state(client, message)).isNotEqualTo("FAILED");
        Job second = carrier.jobs(url).get(1);
        carrier.report(FakeCarrier.status(second, 200));
        carrier.report(FakeCarrier.status(second, 200));
        await().until(() -> state(client, message).equals("DELIVERED"));
        // Whatever comes later does not take it back.
        carrier.jobs(url).stream().skip(2).forEach(job -> carrier.report(FakeCarrier.status(job, 500)));
        String next = client.message("order.paid");
        await().until(() -> carrier.jobs(url).stream()
                .anyMatch(job -> next.equals(job.headers().get("Webhook-Id"))));
        assertThat(state(client, message)).isEqualTo("DELIVERED");
        assertThat(client.attempts(message).size()).isGreaterThanOrEqualTo(2);
    }

    /** Otherwise its outcome would come back forever, and those next to it as well. */
    @Test
    void anAnswerCanContainAnything() {
        Client client = api.tenant();
        String url = url();
        client.endpoint("order.paid", url);
        carrier.answer(
                url,
                job -> new Outcome(job.delivery(), job.claim(), Instant.now(), 5, 200, null, "a\0b", 3, job.headers()));
        String message = client.message("order.paid");
        await().until(() -> state(client, message).equals("DELIVERED"));
        assertThat(client.attempts(message).get(0).path("excerpt").asString()).isEqualTo("a\uFFFDb");
        assertThat(carrier.jobs(url)).hasSize(1);
    }

    @Test
    void aDeletedEndpointGetsNothingMore() {
        Client client = api.tenant();
        String url = url();
        String endpoint = client.endpoint("order.paid", url);
        carrier.answer(url, _ -> null);
        String message = client.message("order.paid");
        await().until(() -> !carrier.jobs(url).isEmpty());
        client.send(HttpMethod.DELETE, "/v1/endpoints/" + endpoint, null).expect(204);
        assertThat(state(client, message)).isEqualTo("CANCELLED");
        // Accepted at the same moment: the subscription was read before it was deleted.
        Infrastructure.admin().sql("""
                        update delivery set state = 'QUEUED', next_attempt_at = now(), done_at = null where endpoint_id = :id
                        """).param("id", endpoint).update();
        int sent = carrier.jobs(url).size();
        await().until(() -> state(client, message).equals("CANCELLED"));
        assertThat(carrier.jobs(url)).hasSize(sent);
    }

    @Test
    void manyAreAllSent() throws Exception {
        Client client = api.tenant();
        String url = url();
        client.endpoint("order.paid", url);
        List<String> messages = Parallel.run(IntStream.range(0, 300)
                .<java.util.concurrent.Callable<String>>mapToObj(_ -> () -> client.message("order.paid"))
                .toList());
        Set<String> expected = new HashSet<>(messages);
        await().untilAsserted(() -> assertThat(carrier.jobs(url))
                .extracting(job -> job.headers().get("Webhook-Id"))
                .containsExactlyInAnyOrderElementsOf(expected));
    }
}
