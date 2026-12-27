package dev.secondpost.dispatch;

import dev.secondpost.domain.Outcome;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/** Numbers for the operator. No label names a tenant or an endpoint: there can be any number of them. */
@Component
class DispatchMetrics {

    private static final Logger LOG = LoggerFactory.getLogger(DispatchMetrics.class);

    private static final String WAITING = "waiting";
    private static final String ENDPOINTS = "endpoints";

    private final JdbcClient jdbc;
    private final MeterRegistry metrics;
    private final Timer wait;
    private final Map<String, AtomicLong> gauges = new ConcurrentHashMap<>();

    DispatchMetrics(@Qualifier(DispatchConfiguration.DISPATCH) JdbcClient jdbc, MeterRegistry metrics) {
        this.jdbc = jdbc;
        this.metrics = metrics;
        this.wait = Timer.builder("secondpost.delivery.wait")
                .description("From accepting a message to the first request to an endpoint")
                .register(metrics);
        for (String state : new String[] {"QUEUED", "SENDING", "RETRYING", "HELD"}) {
            gauge(WAITING, state, "Deliveries that are not done");
        }
        for (String state : new String[] {"HEALTHY", "FAILING", "UNREACHABLE", "DISABLED"}) {
            gauge(ENDPOINTS, state, "Endpoints by how they are doing");
        }
        gauge("late", "", "Milliseconds that the oldest delivery is late, without those that are held");
        for (String result : new String[] {"2xx", "3xx", "4xx", "5xx", "none"}) {
            attempts(result);
        }
    }

    private void gauge(String name, String state, String description) {
        AtomicLong value = gauges.computeIfAbsent(name + state, _ -> new AtomicLong());
        Gauge.Builder<AtomicLong> gauge = Gauge.builder("secondpost." + name, value, AtomicLong::doubleValue)
                .description(description);
        (state.isEmpty() ? gauge : gauge.tag("state", state)).register(metrics);
    }

    private Counter attempts(String result) {
        return metrics.counter("secondpost.attempts", "answer", result);
    }

    void attempt(Outcome outcome, boolean first, Instant created) {
        attempts(outcome.failure() == null ? outcome.status() / 100 + "xx" : "none")
                .increment();
        if (first) {
            Duration waited = Duration.between(created, outcome.sentAt());
            wait.record(waited.isNegative() ? Duration.ZERO : waited);
        }
    }

    /** Every instance says the same here, so a dashboard must not add them up. */
    @Scheduled(fixedDelayString = "${secondpost.dispatch.count}")
    void count() {
        try {
            Map<String, Long> found = new ConcurrentHashMap<>();
            jdbc.sql("""
                            select case when d.state <> 'SENDING' and d.next_attempt_at < h.probe_at then 'HELD'
                                        else d.state end as state,
                                   count(*) as n,
                                   extract(epoch from now() - min(d.next_attempt_at)) * 1000 as late
                              from delivery d
                              left join endpoint_health h on h.tenant_id = d.tenant_id and h.endpoint_id = d.endpoint_id
                             where d.next_attempt_at is not null group by 1
                            """)
                    .query((rs, _) -> {
                        String state = rs.getString("state");
                        found.put(WAITING + state, rs.getLong("n"));
                        return state.equals("HELD") ? 0L : rs.getLong("late");
                    })
                    .list()
                    .forEach(late -> found.merge("late", Math.max(0, late), Math::max));
            jdbc.sql("""
                            select case when e.disabled_at is not null then 'DISABLED'
                                        when h.open_since is not null then 'UNREACHABLE'
                                        when h.failing_since is not null then 'FAILING' else 'HEALTHY' end as state,
                                   count(*) as n
                              from endpoint e
                              left join endpoint_health h on h.tenant_id = e.tenant_id and h.endpoint_id = e.id
                             where e.deleted_at is null group by 1
                            """)
                    .query((rs, _) -> found.put(ENDPOINTS + rs.getString("state"), rs.getLong("n")))
                    .list();
            gauges.forEach((name, value) -> value.set(found.getOrDefault(name, 0L)));
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not count what is waiting: {}", e.getMessage());
        }
    }
}
