package dev.secondpost.messages;

import dev.secondpost.tenants.Tenancy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Counts deliveries for an overview. */
@Service
class Activity {

    static final int HOURS = 24;

    /** @param endpoints those that got something in this time, also if they were deleted since */
    record DayActivity(Instant since, Instant until, List<EndpointActivity> endpoints) {}

    /**
     * The deliveries for one endpoint.
     *
     * @param sending with a carrier at this moment
     * @param nextAttemptAt when the next one that is retrying goes out, or null if none is
     * @param hours 24 of them, oldest first
     */
    record EndpointActivity(
            String endpointId,
            int delivered,
            int failed,
            int cancelled,
            int queued,
            int sending,
            int retrying,
            int held,
            @Nullable Instant nextAttemptAt,
            List<HourActivity> hours) {}

    /** @param open neither delivered nor failed nor cancelled */
    record HourActivity(Instant start, int delivered, int failed, int cancelled, int open) {}

    private record Row(
            String endpoint,
            int hour,
            DeliveryState state,
            int count,
            @Nullable Instant next) {}

    private final Tenancy tenancy;
    private final JdbcClient jdbc;
    private final Clock clock;

    Activity(Tenancy tenancy, JdbcClient jdbc, Clock clock) {
        this.tenancy = tenancy;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    DayActivity day(long tenant) {
        Instant until = clock.instant();
        Instant since = until.minus(Duration.ofHours(HOURS));
        List<Row> rows = tenancy.read(
                tenant,
                () -> jdbc.sql("""
                        select d.endpoint_id, least(floor(extract(epoch from d.created_at - :since) / 3600), 23) as hour,
                               case when d.state in ('QUEUED', 'RETRYING') and d.next_attempt_at < h.probe_at then 'HELD'
                                    else d.state end as state,
                               count(*) as n, min(d.next_attempt_at) as next
                          from delivery d
                          left join endpoint_health h on h.tenant_id = d.tenant_id and h.endpoint_id = d.endpoint_id
                         where d.tenant_id = :tenant and d.created_at >= :since
                         group by 1, 2, 3
                        """)
                        .param("tenant", tenant)
                        .param("since", since.atOffset(ZoneOffset.UTC))
                        .query((rs, _) -> {
                            OffsetDateTime next = rs.getObject("next", OffsetDateTime.class);
                            return new Row(
                                    rs.getString("endpoint_id"),
                                    rs.getInt("hour"),
                                    DeliveryState.valueOf(rs.getString("state")),
                                    rs.getInt("n"),
                                    next == null ? null : next.toInstant());
                        })
                        .list());
        Map<String, List<Row>> byEndpoint = new TreeMap<>();
        rows.forEach(row -> byEndpoint
                .computeIfAbsent(row.endpoint(), _ -> new ArrayList<>())
                .add(row));
        List<EndpointActivity> endpoints = new ArrayList<>();
        byEndpoint.forEach((endpoint, own) -> endpoints.add(of(endpoint, own, since)));
        return new DayActivity(since, until, endpoints);
    }

    private static EndpointActivity of(String endpoint, List<Row> rows, Instant since) {
        List<HourActivity> hours = new ArrayList<>();
        for (int hour = 0; hour < HOURS; hour++) {
            int wanted = hour;
            Map<DeliveryState, Integer> sums =
                    sums(rows.stream().filter(row -> row.hour() == wanted).toList());
            int delivered = sums.getOrDefault(DeliveryState.DELIVERED, 0);
            int failed = sums.getOrDefault(DeliveryState.FAILED, 0);
            int cancelled = sums.getOrDefault(DeliveryState.CANCELLED, 0);
            int all = sums.values().stream().mapToInt(Integer::intValue).sum();
            hours.add(new HourActivity(
                    since.plus(Duration.ofHours(hour)),
                    delivered,
                    failed,
                    cancelled,
                    all - delivered - failed - cancelled));
        }
        Map<DeliveryState, Integer> sums = sums(rows);
        Instant next = rows.stream()
                .filter(row -> row.state() == DeliveryState.RETRYING && row.next() != null)
                .map(Row::next)
                .min(Instant::compareTo)
                .orElse(null);
        return new EndpointActivity(
                endpoint,
                sums.getOrDefault(DeliveryState.DELIVERED, 0),
                sums.getOrDefault(DeliveryState.FAILED, 0),
                sums.getOrDefault(DeliveryState.CANCELLED, 0),
                sums.getOrDefault(DeliveryState.QUEUED, 0),
                sums.getOrDefault(DeliveryState.SENDING, 0),
                sums.getOrDefault(DeliveryState.RETRYING, 0),
                sums.getOrDefault(DeliveryState.HELD, 0),
                next,
                hours);
    }

    private static Map<DeliveryState, Integer> sums(List<Row> rows) {
        Map<DeliveryState, Integer> sums = new EnumMap<>(DeliveryState.class);
        rows.forEach(row -> sums.merge(row.state(), row.count(), Integer::sum));
        return sums;
    }
}
