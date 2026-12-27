package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;

import dev.secondpost.Api.Client;
import dev.secondpost.Api.Response;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;

class RateLimitTest {

    private static Response message(Client client) {
        return client.send(HttpMethod.POST, "/v1/messages", Map.of("type", "order.paid", "data", Map.of()));
    }

    /** One message in 100 seconds, so that the bucket does not fill up during the test. */
    @Nested
    @IntegrationTest
    @TestPropertySource(properties = {"secondpost.limits.messages.per-second=1", "secondpost.limits.messages.burst=5"})
    class WithRedis {

        @Autowired
        Api api;

        @Test
        void aTenantThatSendsTooMuchHasToWaitAndTheOthersDoNot() throws Exception {
            Client greedy = api.tenant();
            greedy.type("order.paid");
            List<Response> responses = Parallel.run(IntStream.range(0, 30)
                    .<Callable<Response>>mapToObj(_ -> () -> message(greedy))
                    .toList());
            // One more for each second that the requests take.
            assertThat(responses.stream().filter(response -> response.status() == 202))
                    .hasSizeBetween(5, 9);
            Response refused = responses.stream()
                    .filter(response -> response.status() != 202)
                    .findFirst()
                    .orElseThrow();
            assertThat(refused.problem(429)).isEqualTo("rate_limited");
            assertThat(refused.header("Retry-After")).isEqualTo("1");
            // Looking at the log is counted apart.
            greedy.get("/v1/deliveries").expect(200);
            Client other = api.tenant();
            other.type("order.paid");
            message(other).expect(202);
        }
    }

    /** Nobody listens there. */
    @Nested
    @IntegrationTest
    @TestPropertySource(
            properties = {"spring.data.redis.url=redis://127.0.0.1:1", "secondpost.limits.messages.burst=1"})
    class WithoutRedis {

        @Autowired
        Api api;

        @Test
        void everythingIsAccepted() {
            Client client = api.tenant();
            client.type("order.paid");
            for (int i = 0; i < 20; i++) {
                message(client).expect(202);
            }
        }
    }
}
