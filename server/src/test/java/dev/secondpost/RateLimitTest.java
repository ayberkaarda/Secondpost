package dev.secondpost;

import static org.assertj.core.api.Assertions.assertThat;

import dev.secondpost.Api.Client;
import dev.secondpost.Api.Response;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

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

    @Nested
    @IntegrationTest
    @TestPropertySource(
            properties = {
                "secondpost.limits.messages.per-second=1",
                "secondpost.limits.messages.burst=3",
                "secondpost.limits.other.per-second=1",
                "secondpost.limits.other.burst=3"
            })
    class WhatCounts {

        @Autowired
        Api api;

        @Autowired
        MockMvc mvc;

        @Test
        void aBodyThatIsTooLargeCounts() {
            Client client = api.tenant();
            Map<String, Object> large = Map.of("type", "order.paid", "data", Map.of("a", "x".repeat(262_144)));
            List<Integer> answers = IntStream.range(0, 12)
                    .mapToObj(_ ->
                            client.send(HttpMethod.POST, "/v1/messages", large).status())
                    .toList();
            assertThat(answers).startsWith(413, 413, 413).contains(429).containsOnly(413, 429);
        }

        /** Behind a path of its own, messages still do not use up what is meant for everything else. */
        @Test
        void thePathOfTheServiceDoesNotMatter() throws Exception {
            Client client = api.tenant();
            List<Integer> answers = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                answers.add(mvc.perform(MockMvcRequestBuilders.post("/secondpost/v1/messages")
                                .contextPath("/secondpost")
                                .header("Authorization", "Bearer " + client.secret())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                        .andReturn()
                        .getResponse()
                        .getStatus());
            }
            assertThat(answers).contains(429);
            client.get("/v1/endpoints").expect(200);
        }
    }

    /**
     * Something takes the connection and never says a word. Requests that wait for each other would need a minute.
     */
    @Nested
    @IntegrationTest
    @Import(WithSilentRedis.Silence.class)
    @TestPropertySource(properties = "spring.data.redis.url=${test.silence}")
    class WithSilentRedis {

        @TestConfiguration(proxyBeanMethods = false)
        static class Silence {

            @Bean(destroyMethod = "close")
            ServerSocket silence() throws IOException {
                return new ServerSocket(0, 1_000, InetAddress.getLoopbackAddress());
            }

            @Bean
            DynamicPropertyRegistrar silentRedis(ServerSocket silence) {
                return registry -> registry.add("test.silence", () -> "redis://127.0.0.1:" + silence.getLocalPort());
            }
        }

        @Autowired
        Api api;

        @Test
        void nobodyWaitsLong() throws Exception {
            Client client = api.tenant();
            client.type("order.paid");
            long begin = System.nanoTime();
            List<Response> responses = Parallel.run(IntStream.range(0, 200)
                    .<Callable<Response>>mapToObj(_ -> () -> message(client))
                    .toList());
            assertThat(responses).extracting(Response::status).containsOnly(202);
            assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(10));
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
