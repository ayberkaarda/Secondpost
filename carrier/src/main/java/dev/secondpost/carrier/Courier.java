package dev.secondpost.carrier;

import dev.secondpost.domain.Job;
import dev.secondpost.domain.Outcome;
import dev.secondpost.domain.Outcome.Failure;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLException;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.HttpHostConnectException;
import org.apache.hc.client5.http.SchemePortResolver;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.DefaultHttpClientConnectionOperator;
import org.apache.hc.client5.http.impl.io.ManagedHttpClientConnectionFactory;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.io.HttpClientConnectionOperator;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.URIScheme;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.http.config.RegistryBuilder;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;

/** Brings one message to one endpoint and tells what happened. Never throws because of what an endpoint does. */
@Component
class Courier {

    /** Characters of an answer that are kept. */
    static final int EXCERPT = 512;

    /** Requests at the same time. The queue hands out fewer. */
    private static final int MAX_CONNECTIONS = 10_000;

    /** The client reads the head of an answer completely. Without limits it would keep whatever comes. */
    private static final Http1Config HEAD =
            Http1Config.custom().setMaxLineLength(8_192).setMaxHeaderCount(100).build();

    private final CloseableHttpClient http;
    private final CarrierProperties properties;
    private final Gate gate;
    private final Clock clock = Clock.systemUTC();
    private final ScheduledExecutorService alarm = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("alarm").factory());

    Courier(CarrierProperties properties, Gate gate) {
        this.properties = properties;
        this.gate = gate;
        Timeout most = Timeout.of(properties.timeout());
        this.http = HttpClients.custom()
                .setConnectionManager(connections(gate)
                        .setConnectionFactory(ManagedHttpClientConnectionFactory.builder()
                                .http1Config(HEAD)
                                .build())
                        .setMaxConnTotal(MAX_CONNECTIONS)
                        .setMaxConnPerRoute(MAX_CONNECTIONS)
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(Timeout.of(properties.connectTimeout()))
                                .setSocketTimeout(most)
                                // A name can get another address.
                                .setTimeToLive(TimeValue.ofMinutes(1))
                                .build())
                        .build())
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(most)
                        .setResponseTimeout(most)
                        .build())
                // Each request is one attempt that somebody writes down, and nothing is remembered between two.
                .disableAutomaticRetries()
                .disableRedirectHandling()
                .disableCookieManagement()
                .disableAuthCaching()
                // A small answer could become a huge one.
                .disableContentCompression()
                .setUserAgent("Secondpost/1")
                .build();
    }

    private static PoolingHttpClientConnectionManagerBuilder connections(Gate gate) {
        return new PoolingHttpClientConnectionManagerBuilder() {
            @Override
            protected HttpClientConnectionOperator createConnectionOperator(
                    SchemePortResolver ports, DnsResolver names, TlsSocketStrategy tls) {
                return new DefaultHttpClientConnectionOperator(
                        _ -> gate.socket(),
                        ports,
                        gate.resolver(),
                        RegistryBuilder.<TlsSocketStrategy>create()
                                .register(
                                        URIScheme.HTTPS.id,
                                        tls == null ? DefaultClientTlsStrategy.createDefault() : tls)
                                .build());
            }
        };
    }

    Outcome bring(Job job) {
        Instant sentAt = clock.instant();
        long begin = System.nanoTime();
        HttpPost request = new HttpPost(job.url());
        gate.begin(request.getAuthority().getHostName());
        job.headers().forEach(request::setHeader);
        request.setEntity(new StringEntity(job.body(), ContentType.APPLICATION_JSON));
        // The timeouts of a socket begin again with every byte. This one does not.
        AtomicBoolean late = new AtomicBoolean();
        ScheduledFuture<?> bell = alarm.schedule(
                () -> {
                    late.set(true);
                    request.abort();
                },
                properties.timeout().toMillis(),
                TimeUnit.MILLISECONDS);
        try {
            return http.execute(request, response -> {
                Answer answer = read(response, request);
                return outcome(job, sentAt, begin, response.getCode(), null, answer);
            });
        } catch (IOException | RuntimeException e) {
            // Runtime exceptions come from answers that are no HTTP at all.
            Failure failure = late.get() ? Failure.TIMEOUT : failure(e);
            return outcome(job, sentAt, begin, 0, failure, new Answer("", 0));
        } finally {
            bell.cancel(false);
            gate.end();
        }
    }

    private static Outcome outcome(Job job, Instant sentAt, long begin, int status, Failure failure, Answer answer) {
        return new Outcome(
                job.delivery(),
                job.claim(),
                sentAt,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin),
                status,
                failure,
                answer.excerpt(),
                answer.bytes(),
                job.headers());
    }

    private record Answer(String excerpt, long bytes) {}

    private Answer read(ClassicHttpResponse response, HttpPost request) throws IOException {
        if (response.getEntity() == null) {
            return new Answer("", 0);
        }
        InputStream content = response.getEntity().getContent();
        byte[] bytes = content.readNBytes(properties.maxAnswer());
        if (bytes.length == properties.maxAnswer()) {
            // Whatever else comes, nobody reads it. Without this the client would, to use the connection again.
            request.abort();
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        String excerpt = text.codePoints()
                .limit(EXCERPT)
                // PostgreSQL has no place for it.
                .map(character -> character == 0 ? '\uFFFD' : character)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
        return new Answer(excerpt, bytes.length);
    }

    private static Failure failure(Exception e) {
        return switch (e) {
            case Gate.ForbiddenAddressException _ -> Failure.FORBIDDEN_ADDRESS;
            case Gate.SlowNameException _ -> Failure.TIMEOUT;
            case UnknownHostException _ -> Failure.UNKNOWN_HOST;
            case ConnectTimeoutException _ -> Failure.TIMEOUT;
            case java.net.SocketTimeoutException _ -> Failure.TIMEOUT;
            case HttpHostConnectException _ -> Failure.CONNECTION_FAILED;
            case java.net.ConnectException _ -> Failure.CONNECTION_FAILED;
            case java.net.NoRouteToHostException _ -> Failure.CONNECTION_FAILED;
            case SSLException _ -> Failure.TLS_FAILED;
            default -> Failure.BROKEN_ANSWER;
        };
    }

    @PreDestroy
    void close() throws IOException {
        alarm.shutdownNow();
        http.close();
    }
}
