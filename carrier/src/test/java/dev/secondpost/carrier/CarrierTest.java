package dev.secondpost.carrier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.secondpost.domain.Job;
import dev.secondpost.domain.Outcome;
import dev.secondpost.domain.Outcome.Failure;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "secondpost.carrier.timeout=2s",
            "secondpost.carrier.connect-timeout=1s",
            "secondpost.carrier.internal-hosts=127.0.0.1"
        })
class CarrierTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Broker {
        @Bean
        @ServiceConnection
        RabbitMQContainer rabbit() {
            return new RabbitMQContainer("rabbitmq:4.4.2-alpine");
        }
    }

    private record Request(String method, String path, Map<String, String> headers, String body) {}

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    AmqpAdmin admin;

    @Autowired
    JsonMapper json;

    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch end = new CountDownLatch(1);
    private HttpServer server;

    @BeforeEach
    void serve() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    @AfterEach
    void stop() {
        end.countDown();
        server.stop(0);
    }

    private interface Behaviour {
        void answer(HttpExchange exchange) throws IOException, InterruptedException;
    }

    private String url(Behaviour behaviour) {
        String path = "/" + UUID.randomUUID();
        server.createContext(path, exchange -> {
            requests.add(new Request(
                    exchange.getRequestMethod(),
                    exchange.getRequestURI().toString(),
                    Map.of(
                            "id", String.valueOf(exchange.getRequestHeaders().getFirst("Webhook-Id")),
                            "type", String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")),
                            "agent", String.valueOf(exchange.getRequestHeaders().getFirst("User-Agent"))),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            try (exchange) {
                behaviour.answer(exchange);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private void hand(String delivery, String url, Instant until) {
        Job job = new Job(delivery, 3, url, Map.of("Webhook-Id", "msg_1"), "{\"text\":\"ç€\"}", until);
        rabbit.send(
                Job.QUEUE, MessageBuilder.withBody(json.writeValueAsBytes(job)).build());
    }

    private Outcome outcome() {
        Message message = rabbit.receive(Outcome.QUEUE, 10_000);
        assertThat(message).isNotNull();
        return json.readValue(message.getBody(), Outcome.class);
    }

    private Outcome bring(String url) {
        String delivery = UUID.randomUUID().toString();
        hand(delivery, url, Instant.now().plusSeconds(60));
        Outcome outcome = outcome();
        assertThat(outcome.delivery()).isEqualTo(delivery);
        assertThat(outcome.claim()).isEqualTo(3);
        return outcome;
    }

    @Test
    void sendsTheBodyAsItIsAndReportsTheAnswer() {
        Outcome outcome = bring(url(exchange -> reply(exchange, 202, "thank you")));
        assertThat(outcome.succeeded()).isTrue();
        assertThat(outcome.status()).isEqualTo(202);
        assertThat(outcome.excerpt()).isEqualTo("thank you");
        assertThat(outcome.bytes()).isEqualTo(9);
        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.body()).isEqualTo("{\"text\":\"ç€\"}");
            assertThat(request.headers())
                    .containsEntry("id", "msg_1")
                    .containsEntry("type", "application/json; charset=UTF-8")
                    .containsEntry("agent", "Secondpost/1");
        });
    }

    /** A redirect could lead anywhere, and an error is not tried again behind the back of the schedule. */
    @Test
    void takesEveryAnswerAsItIs() {
        String other = url(exchange -> reply(exchange, 200, ""));
        Outcome redirect = bring(url(exchange -> {
            exchange.getResponseHeaders().set("Location", other);
            reply(exchange, 307, "");
        }));
        assertThat(redirect.status()).isEqualTo(307);
        assertThat(redirect.succeeded()).isFalse();
        assertThat(bring(url(exchange -> {
                            exchange.getResponseHeaders().set("Retry-After", "0");
                            reply(exchange, 503, "later");
                        }))
                        .status())
                .isEqualTo(503);
        assertThat(requests).hasSize(2);
    }

    @Test
    void readsOnlyTheBeginningOfALongAnswer() {
        Outcome outcome = bring(url(exchange -> {
            exchange.sendResponseHeaders(200, 0);
            OutputStream body = exchange.getResponseBody();
            byte[] some = "€".repeat(1_000).getBytes(StandardCharsets.UTF_8);
            // Without an end, until the other side hangs up.
            while (true) {
                body.write(some);
            }
        }));
        assertThat(outcome.status()).isEqualTo(200);
        assertThat(outcome.succeeded()).isTrue();
        assertThat(outcome.excerpt()).isEqualTo("€".repeat(512));
        assertThat(outcome.bytes()).isEqualTo(65_536);
    }

    /** Neither one line without an end nor lines without an end. */
    @Test
    void readsOnlySoMuchOfTheHead() throws IOException {
        for (String part : List.of("a".repeat(1_000), "Some: thing\r\n")) {
            try (ServerSocket endless = new ServerSocket(0)) {
                AtomicLong sent = new AtomicLong();
                Thread.startVirtualThread(() -> {
                    try (Socket socket = endless.accept()) {
                        OutputStream out = socket.getOutputStream();
                        out.write("HTTP/1.1 200 OK\r\nX: ".getBytes(StandardCharsets.UTF_8));
                        byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                        while (true) {
                            out.write(bytes);
                            sent.addAndGet(bytes.length);
                        }
                    } catch (IOException e) {
                        // The other side has hung up.
                    }
                });
                Outcome outcome = bring("http://127.0.0.1:" + endless.getLocalPort());
                assertThat(outcome.failure()).isEqualTo(Failure.BROKEN_ANSWER);
                assertThat(outcome.millis()).isLessThan(1_500);
                // Most of it was only waiting in the buffers of the connection.
                assertThat(sent.get()).isLessThan(20_000_000);
            }
        }
    }

    @Test
    void doesNotWaitForever() {
        Outcome silent = bring(url(_ -> end.await()));
        assertThat(silent.failure()).isEqualTo(Failure.TIMEOUT);
        assertThat(silent.status()).isZero();
        assertThat(silent.millis()).isBetween(1_900L, 4_000L);
        // A byte now and then keeps every socket timeout away.
        Outcome dripping = bring(url(exchange -> {
            exchange.sendResponseHeaders(200, 0);
            while (!end.await(100, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                exchange.getResponseBody().write('.');
                exchange.getResponseBody().flush();
            }
        }));
        assertThat(dripping.failure()).isEqualTo(Failure.TIMEOUT);
        assertThat(dripping.succeeded()).isFalse();
        assertThat(dripping.millis()).isBetween(1_900L, 4_000L);
    }

    @Test
    void saysWhyThereWasNoAnswer() throws IOException {
        int free;
        try (ServerSocket socket = new ServerSocket(0)) {
            free = socket.getLocalPort();
        }
        assertThat(bring("http://127.0.0.1:" + free).failure()).isEqualTo(Failure.CONNECTION_FAILED);
        assertThat(bring("https://127.0.0.1:" + server.getAddress().getPort()).failure())
                .isEqualTo(Failure.TLS_FAILED);
        try (ServerSocket noise = new ServerSocket(0)) {
            Thread.startVirtualThread(() -> {
                try (Socket socket = noise.accept()) {
                    socket.getOutputStream().write("SSH-2.0-OpenSSH\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    // The test sees that there is no outcome.
                }
            });
            assertThat(bring("http://127.0.0.1:" + noise.getLocalPort()).failure())
                    .isEqualTo(Failure.BROKEN_ANSWER);
        }
    }

    /**
     * All of these lead to the server of this test, or to a neighbour. None may get a request. An octal 0177.0.0.1 is
     * not here: Java reads it as 177.0.0.1, which is on the internet, and connects to just that.
     */
    @Test
    void neverSpeaksToAnAddressInside() {
        String path = url(exchange -> reply(exchange, 200, "secret")).replaceFirst("http://127.0.0.1", "");
        for (String host : List.of(
                "localhost",
                "LOCALHOST",
                "127.0.0.2",
                "127.1",
                "2130706433",
                "0x7f000001",
                "0x7f.0.0.1",
                "017700000001",
                "0.0.0.0",
                "0",
                "[::1]",
                "[::]",
                "[::ffff:127.0.0.1]",
                "[::ffff:7f00:1]",
                "[::127.0.0.1]",
                "[64:ff9b::7f00:1]",
                "[2002:7f00:1::]",
                "169.254.169.254",
                "[fd00:ec2::254]",
                "10.0.0.1",
                "192.168.1.1",
                "%6cocalhost",
                "127.0.0.1.",
                "localhost.")) {
            Outcome outcome = bring("http://" + host + path);
            assertThat(outcome.failure())
                    .as(host)
                    .isIn(Failure.FORBIDDEN_ADDRESS, Failure.UNKNOWN_HOST, Failure.BROKEN_ANSWER);
            assertThat(outcome.excerpt()).as(host).isEmpty();
            assertThat(outcome.millis()).as(host).isLessThan(1_500);
        }
        assertThat(bring("http://localhost" + path).failure()).isEqualTo(Failure.FORBIDDEN_ADDRESS);
        assertThat(bring("http://[::1]" + path).failure()).isEqualTo(Failure.FORBIDDEN_ADDRESS);
        assertThat(requests).isEmpty();
    }

    /** Somebody else may have it already. */
    @Test
    void doesNotBeginAJobWhoseTimeIsOver() {
        String url = url(exchange -> reply(exchange, 200, ""));
        hand("late", url, Instant.now().minusSeconds(1));
        rabbit.send(Job.QUEUE, MessageBuilder.withBody(new byte[] {'{'}).build());
        rabbit.send(
                Job.QUEUE,
                MessageBuilder.withBody("null".getBytes(StandardCharsets.UTF_8)).build());
        assertThat(bring(url).succeeded()).isTrue();
        assertThat(requests).hasSize(1);
        await().until(() -> admin.getQueueInfo(Job.QUEUE).getMessageCount() == 0);
    }

    @Test
    void oneThatHangsDoesNotStopTheOthers() {
        String hanging = url(_ -> end.await());
        for (int i = 0; i < 50; i++) {
            hand("hanging", hanging, Instant.now().plusSeconds(60));
        }
        await().until(() -> requests.size() == 50);
        String healthy = url(exchange -> reply(exchange, 200, ""));
        hand("healthy", healthy, Instant.now().plusSeconds(60));
        assertThat(outcome().delivery()).isEqualTo("healthy");
        for (int i = 0; i < 50; i++) {
            assertThat(outcome().failure()).isEqualTo(Failure.TIMEOUT);
        }
    }
}
