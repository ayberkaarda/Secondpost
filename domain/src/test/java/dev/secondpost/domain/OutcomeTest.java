package dev.secondpost.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OutcomeTest {

    private static Outcome outcome(int status, Outcome.Failure failure) {
        return new Outcome("dlv_1", 1, Instant.EPOCH, 5, status, failure, "", 0, Map.of());
    }

    @Test
    void onlyAnAnswerBetween200And299Counts() {
        assertThat(outcome(200, null).succeeded()).isTrue();
        assertThat(outcome(299, null).succeeded()).isTrue();
        for (int status : new int[] {0, 100, 199, 300, 302, 404, 410, 500}) {
            assertThat(outcome(status, null).succeeded()).as("%d", status).isFalse();
        }
        // The status came, but the answer never ended.
        assertThat(outcome(200, Outcome.Failure.TIMEOUT).succeeded()).isFalse();
    }
}
