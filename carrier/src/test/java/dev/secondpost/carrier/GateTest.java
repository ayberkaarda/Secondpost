package dev.secondpost.carrier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.secondpost.carrier.Gate.ForbiddenAddressException;
import dev.secondpost.carrier.Gate.SlowNameException;
import dev.secondpost.domain.Job;
import dev.secondpost.domain.Outcome;
import dev.secondpost.domain.Outcome.Failure;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.Test;

/** An attacker decides what a name means, and can change it between two questions. */
class GateTest {

    /** Answers each question with the next of the given answers. */
    private static class Names implements DnsResolver {

        private final Queue<InetAddress[]> answers = new ArrayDeque<>();

        Names answer(String... addresses) throws UnknownHostException {
            InetAddress[] answer = new InetAddress[addresses.length];
            for (int i = 0; i < addresses.length; i++) {
                answer[i] = InetAddress.getByName(addresses[i]);
            }
            answers.add(answer);
            return this;
        }

        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            InetAddress[] next = answers.poll();
            if (next == null) {
                throw new UnknownHostException("Asked more often than expected for " + host);
            }
            return next;
        }

        @Override
        public String resolveCanonicalHostname(String host) {
            return host;
        }
    }

    private static Outcome bring(DnsResolver names, int port) throws IOException {
        Courier courier = new Courier(
                new CarrierProperties(Duration.ofSeconds(1), Duration.ofSeconds(2), 1_000, Set.of()),
                new Gate(Set.of(), names, Duration.ofMillis(300)));
        try {
            return courier.bring(new Job(
                    "dlv_1",
                    1,
                    "http://attacker.example:" + port,
                    Map.of(),
                    "{}",
                    Instant.now().plusSeconds(9)));
        } finally {
            courier.close();
        }
    }

    @Test
    void aNameNeedsAnAddressInTime() throws IOException {
        assertThat(bring(new Names(), 80).failure()).isEqualTo(Failure.UNKNOWN_HOST);
        CountDownLatch end = new CountDownLatch(1);
        Outcome slow = bring(
                new Names() {
                    @Override
                    public InetAddress[] resolve(String host) throws UnknownHostException {
                        try {
                            var _ = end.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return super.resolve(host);
                    }
                },
                80);
        end.countDown();
        assertThat(slow.failure()).isEqualTo(Failure.TIMEOUT);
        assertThat(slow.millis()).isBetween(250L, 1_900L);
    }

    @Test
    void aNameThatLeadsInsideIsRefused() throws IOException {
        try (ServerSocket inside = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            inside.setSoTimeout(200);
            assertThat(bring(new Names().answer("127.0.0.1"), inside.getLocalPort())
                            .failure())
                    .isEqualTo(Failure.FORBIDDEN_ADDRESS);
            // The good address first, so that a check of only one would pass.
            assertThat(bring(new Names().answer("1.1.1.1", "127.0.0.1"), inside.getLocalPort())
                            .failure())
                    .isEqualTo(Failure.FORBIDDEN_ADDRESS);
            assertThatThrownBy(inside::accept).isInstanceOf(java.net.SocketTimeoutException.class);
        }
    }

    /** The first answer passes, the second one would be used by a client that looks the name up again. */
    @Test
    void aNameThatChangesIsCheckedEachTime() throws IOException {
        DnsResolver checked =
                new Gate(Set.of(), new Names().answer("1.1.1.1").answer("127.0.0.1"), Duration.ofSeconds(1)).resolver();
        assertThat(checked.resolve("attacker.example")).hasSize(1);
        assertThatThrownBy(() -> checked.resolve("attacker.example")).isInstanceOf(ForbiddenAddressException.class);
    }

    /** Somebody whose names never get an answer must not use up the threads of the carrier. */
    @Test
    void slowNamesKeepOnlySomeThreads() throws Exception {
        CountDownLatch end = new CountDownLatch(1);
        AtomicInteger asked = new AtomicInteger();
        Gate gate = new Gate(
                Set.of(),
                new Names() {
                    @Override
                    public InetAddress[] resolve(String host) throws UnknownHostException {
                        asked.incrementAndGet();
                        try {
                            var _ = end.await(20, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return new InetAddress[] {InetAddress.getByName("1.1.1.1")};
                    }
                },
                Duration.ofMillis(500));
        DnsResolver names = gate.resolver();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            ask(threads, names, 300, _ -> "same.example");
            assertThat(asked).hasValue(1);
            ask(threads, names, 3 * Gate.LOOKUPS, i -> i + ".example");
            assertThat(asked).hasValue(Gate.LOOKUPS);
            end.countDown();
            // As soon as the names have answers again.
            await().untilAsserted(
                            () -> assertThat(names.resolve("good.example")).hasSize(1));
        } finally {
            end.countDown();
            gate.close();
        }
    }

    private static void ask(ExecutorService threads, DnsResolver names, int times, IntFunction<String> name)
            throws Exception {
        List<Future<?>> waiting = new ArrayList<>();
        for (int i = 0; i < times; i++) {
            String host = name.apply(i);
            waiting.add(threads.submit(
                    () -> assertThatThrownBy(() -> names.resolve(host)).isInstanceOf(SlowNameException.class)));
        }
        for (Future<?> one : waiting) {
            one.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void aSocketDoesNotConnectToAPortOfAnotherService() throws IOException {
        Gate gate = new Gate(Set.of(), new Names(), Duration.ofSeconds(1));
        try (Socket socket = gate.socket()) {
            InetSocketAddress mail = new InetSocketAddress(InetAddress.getByName("1.1.1.1"), 25);
            assertThatThrownBy(() -> socket.connect(mail, 100)).isInstanceOf(ForbiddenAddressException.class);
        }
    }

    /** Even if every check of names were missing. */
    @Test
    void aSocketDoesNotConnectToAnAddressInside() throws IOException {
        Gate gate = new Gate(Set.of("demo"), new Names(), Duration.ofSeconds(1));
        try (ServerSocket inside = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
                Socket socket = gate.socket();
                Socket allowed = gate.socket()) {
            InetSocketAddress target = new InetSocketAddress(InetAddress.getLoopbackAddress(), inside.getLocalPort());
            for (InetSocketAddress wrong : List.of(target, InetSocketAddress.createUnresolved("localhost", 80))) {
                assertThatThrownBy(() -> socket.connect(wrong, 100)).isInstanceOf(UnknownHostException.class);
            }
            gate.begin("DEMO");
            allowed.connect(target, 1_000);
            assertThat(allowed.isConnected()).isTrue();
            gate.end();
            // The permission belongs to that one job.
            assertThatThrownBy(() -> socket.connect(target, 100)).isInstanceOf(ForbiddenAddressException.class);
        }
    }
}
