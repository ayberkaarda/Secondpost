package dev.secondpost.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.DoubleRange;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

class RetryScheduleTest {

    private static final RetrySchedule SCHEDULE =
            new RetrySchedule(List.of(Duration.ofMinutes(1), Duration.ofMinutes(10), Duration.ofHours(1)), 0.1);

    @Test
    void endsAfterTheLastWait() {
        assertThat(SCHEDULE.after(1, 0.5)).contains(Duration.ofMinutes(1));
        assertThat(SCHEDULE.after(3, 0.5)).contains(Duration.ofHours(1));
        assertThat(SCHEDULE.after(4, 0.5)).isEmpty();
        assertThat(SCHEDULE.after(0, 0.5)).isEmpty();
        assertThat(SCHEDULE.after(1, 0)).contains(Duration.ofSeconds(54));
        assertThat(SCHEDULE.after(1, 1)).contains(Duration.ofSeconds(66));
    }

    @Property
    void staysWithinTheJitter(
            @ForAll @IntRange(min = 1, max = 3) int attempts, @ForAll @DoubleRange(min = 0, max = 1) double random) {
        long wait = SCHEDULE.waits().get(attempts - 1).toMillis();
        assertThat(SCHEDULE.after(attempts, random).orElseThrow().toMillis())
                .isBetween(Math.round(wait * 0.9), Math.round(wait * 1.1));
    }

    @Test
    void refusesWaitsThatWouldFloodAnEndpoint() {
        assertThatIllegalArgumentException().isThrownBy(() -> new RetrySchedule(List.of(Duration.ZERO), 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new RetrySchedule(List.of(), 1));
    }
}
