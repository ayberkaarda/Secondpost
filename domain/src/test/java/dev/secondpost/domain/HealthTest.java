package dev.secondpost.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.secondpost.domain.Outcome.Failure;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import org.junit.jupiter.api.Test;

class HealthTest {

    private static final HealthPolicy POLICY =
            new HealthPolicy(3, Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofDays(3));
    private static final Instant START = Instant.parse("2026-12-27T10:00:00Z");

    private static Outcome status(int status) {
        return new Outcome("dlv_1", 1, START, 5, status, null, "", 0, Map.of());
    }

    private static Outcome silence() {
        return new Outcome("dlv_1", 1, START, 5, 0, Failure.TIMEOUT, "", 0, Map.of());
    }

    private static Health after(Health health, Outcome outcome, int second) {
        Instant now = START.plusSeconds(second);
        return health.after(
                new Outcome(
                        outcome.delivery(),
                        outcome.claim(),
                        now,
                        outcome.millis(),
                        outcome.status(),
                        outcome.failure(),
                        "",
                        0,
                        Map.of()),
                now,
                POLICY);
    }

    @Test
    void breaksAfterSilenceAndProbesLessAndLessOften() {
        Health health = after(after(Health.GOOD, silence(), 0), silence(), 1);
        assertThat(health.probeAt()).isNull();
        health = after(health, silence(), 2);
        assertThat(health.openSince()).isEqualTo(START.plusSeconds(2));
        assertThat(health.probeAt()).isEqualTo(START.plusSeconds(62));
        // These were on their way when it broke. They do not count as probes.
        assertThat(after(health, silence(), 10)).isEqualTo(health);
        // Nor does this one, although its outcome had to wait until a probe was due.
        assertThat(health.after(silence(), START.plusSeconds(63), POLICY)).isEqualTo(health);
        int now = 62;
        for (int minutes : new int[] {2, 4, 5, 5}) {
            health = after(health, silence(), now);
            assertThat(health.probeAt()).isEqualTo(START.plusSeconds(now + minutes * 60L));
            now += minutes * 60;
        }
        assertThat(health.openSince()).isEqualTo(START.plusSeconds(2));
        assertThat(after(health, status(204), now)).isEqualTo(Health.GOOD);
    }

    @Test
    void anErrorIsAnAnswer() {
        Health health = Health.GOOD;
        for (int second = 0; second < 100; second++) {
            health = after(health, status(500), second);
        }
        assertThat(health).isEqualTo(new Health(START, 0, null, null, 0));
        Health open = after(after(after(health, silence(), 100), silence(), 101), silence(), 102);
        assertThat(open.probeAt()).isNotNull();
        assertThat(after(open, status(503), 200)).isEqualTo(health);
    }

    @Test
    void isHopelessAfterSomeTimeWithoutASuccess() {
        Health health = after(Health.GOOD, status(500), 0);
        Duration most = POLICY.disableAfter();
        assertThat(health.isHopeless(START.plus(most).minusMillis(1), POLICY)).isFalse();
        assertThat(health.isHopeless(START.plus(most), POLICY)).isTrue();
        assertThat(Health.GOOD.isHopeless(START.plus(most), POLICY)).isFalse();
    }

    /** 0 is a success, 1 an error, 2 silence. */
    @Property
    void isOpenOnlyAfterSilence(@ForAll @Size(max = 40) List<@IntRange(max = 2) Integer> outcomes) {
        Health health = Health.GOOD;
        int second = 0;
        int silent = 0;
        for (int outcome : outcomes) {
            second += 1_000;
            health = after(health, outcome == 0 ? status(200) : outcome == 1 ? status(500) : silence(), second);
            silent = outcome == 2 ? silent + 1 : 0;
            assertThat(health.probeAt() != null).isEqualTo(silent >= POLICY.breakAfter());
            assertThat(health.openSince() != null).isEqualTo(health.probeAt() != null);
            assertThat(health.failingSince() == null).isEqualTo(outcome == 0);
        }
    }
}
