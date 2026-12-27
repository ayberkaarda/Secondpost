package dev.secondpost.limits;

import dev.secondpost.limits.LimitProperties.Rate;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.context.ContextExecutorService;
import io.micrometer.context.ContextSnapshotFactory;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Counts requests in Redis, for all instances together. If Redis is away everything is allowed (docs/adr/0009): this
 * protects tenants from each other, and is no reason to refuse events.
 */
@Component
class RateLimiter {

    private static final Logger LOG = LoggerFactory.getLogger(RateLimiter.class);

    /** Returns 0 if the request may go on, or after how many milliseconds it may. The clock is the one of Redis. */
    private static final RedisScript<Long> TAKE = RedisScript.of("""
            local rate, burst = tonumber(ARGV[1]) / 1000, tonumber(ARGV[2])
            local time = redis.call('TIME')
            local now = time[1] * 1000 + time[2] / 1000
            local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'at')
            local tokens = tonumber(bucket[1]) or burst
            tokens = math.min(burst, tokens + math.max(0, now - (tonumber(bucket[2]) or now)) * rate)
            if tokens < 1 then
                return math.ceil((1 - tokens) / rate)
            end
            redis.call('HSET', KEYS[1], 'tokens', tokens - 1, 'at', now)
            redis.call('PEXPIRE', KEYS[1], math.ceil(burst / rate) + 1000)
            return 0
            """, Long.class);

    private static final long PATIENCE_MILLIS = 200;

    private final StringRedisTemplate redis;

    /** The other thread goes on with the trace of the request. */
    private final ExecutorService threads = ContextExecutorService.wrap(
            Executors.newVirtualThreadPerTaskExecutor(),
            ContextSnapshotFactory.builder().build()::captureAll);

    private final Counter skipped;

    /** After some failures nobody waits for Redis any more, except for a request every few seconds. */
    private final CircuitBreaker breaker = CircuitBreaker.of(
            "redis",
            CircuitBreakerConfig.custom()
                    .slidingWindowSize(20)
                    .minimumNumberOfCalls(5)
                    .failureRateThreshold(50)
                    .waitDurationInOpenState(Duration.ofSeconds(5))
                    .permittedNumberOfCallsInHalfOpenState(1)
                    .build());

    RateLimiter(StringRedisTemplate redis, MeterRegistry metrics) {
        this.redis = redis;
        this.skipped = Counter.builder("secondpost.limits.skipped")
                .description("Requests that were not counted because Redis did not answer")
                .register(metrics);
        breaker.getEventPublisher()
                .onStateTransition(event -> LOG.warn("Counting requests: {}", event.getStateTransition()));
    }

    /**
     * Connects before the first request comes. Connecting takes longer than a request waits, so otherwise the first ones
     * would open the breaker and nobody would be counted for some seconds after each start.
     */
    @EventListener(ApplicationStartedEvent.class)
    void connect() {
        for (int i = 0; i < 3; i++) {
            try {
                redis.hasKey("secondpost:rate");
                return;
            } catch (DataAccessException e) {
                LOG.warn("No connection to Redis yet: {}", e.getMessage());
            }
        }
    }

    /** How long this request has to wait. Zero if it may go on. */
    Duration take(long tenant, String what, Rate rate) {
        try {
            return Duration.ofMillis(breaker.executeCallable(() -> ask(tenant, what, rate)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (CallNotPermittedException | TimeoutException | ExecutionException e) {
            // Nobody has counted, so nobody can refuse.
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        skipped.increment();
        return Duration.ZERO;
    }

    /**
     * Waits in another thread. While there is no connection, the client lets everybody try to connect one after the
     * other, and its own timeouts only begin when it is their turn.
     */
    private long ask(long tenant, String what, Rate rate)
            throws InterruptedException, ExecutionException, TimeoutException {
        Future<Long> answer = threads.submit(() -> redis.execute(
                TAKE,
                List.of("secondpost:rate:%s:%d".formatted(what, tenant)),
                Integer.toString(rate.perSecond()),
                Integer.toString(rate.burst())));
        try {
            Long wait = answer.get(PATIENCE_MILLIS, TimeUnit.MILLISECONDS);
            return wait == null ? 0 : wait;
        } finally {
            answer.cancel(true);
        }
    }

    @PreDestroy
    void close() {
        threads.shutdownNow();
    }
}
