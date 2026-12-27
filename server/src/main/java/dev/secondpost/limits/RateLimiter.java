package dev.secondpost.limits;

import dev.secondpost.limits.LimitProperties.Rate;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private final StringRedisTemplate redis;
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

    /** How long this request has to wait. Zero if it may go on. */
    Duration take(long tenant, String what, Rate rate) {
        try {
            Long wait = breaker.executeSupplier(() -> redis.execute(
                    TAKE,
                    List.of("secondpost:rate:%s:%d".formatted(what, tenant)),
                    Integer.toString(rate.perSecond()),
                    Integer.toString(rate.burst())));
            return Duration.ofMillis(wait == null ? 0 : wait);
        } catch (CallNotPermittedException | DataAccessException e) {
            skipped.increment();
            return Duration.ZERO;
        }
    }
}
