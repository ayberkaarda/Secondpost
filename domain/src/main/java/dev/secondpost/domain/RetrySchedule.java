package dev.secondpost.domain;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * How long to wait before each new attempt. The waits grow, so an endpoint gets time to recover, and nobody waits for one
 * that never will.
 *
 * @param waits the wait after the first attempt, after the second one, and so on
 * @param jitter by which part a wait may be shorter or longer, so that messages that failed together do not return
 *     together
 */
public record RetrySchedule(List<Duration> waits, double jitter) {

    public RetrySchedule {
        waits = List.copyOf(waits);
        if (waits.stream().anyMatch(wait -> wait.isNegative() || wait.isZero())) {
            throw new IllegalArgumentException("Every wait must be positive");
        }
        if (jitter < 0 || jitter >= 1) {
            throw new IllegalArgumentException("The jitter must be at least 0 and less than 1");
        }
    }

    /**
     * The wait before the next attempt, or empty if there is none.
     *
     * @param attempts how many were made
     * @param random a number from 0 to 1 that decides about the jitter
     */
    public Optional<Duration> after(int attempts, double random) {
        if (attempts < 1 || attempts > waits.size()) {
            return Optional.empty();
        }
        double factor = 1 + jitter * (2 * random - 1);
        return Optional.of(Duration.ofMillis(
                Math.max(1, Math.round(waits.get(attempts - 1).toMillis() * factor))));
    }
}
