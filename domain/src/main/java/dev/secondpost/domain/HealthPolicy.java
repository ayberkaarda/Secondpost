package dev.secondpost.domain;

import java.time.Duration;

/**
 * When an endpoint is left alone.
 *
 * @param breakAfter after so many requests in a row without an answer nothing is sent for a while
 * @param firstPause how long that lasts at first. It doubles each time that a probe has no answer either.
 * @param longestPause but it does not get longer than this
 * @param disableAfter how long an endpoint may fail before nothing is sent any more
 */
public record HealthPolicy(int breakAfter, Duration firstPause, Duration longestPause, Duration disableAfter) {

    public HealthPolicy {
        if (breakAfter < 1) {
            throw new IllegalArgumentException("At least one request must fail before a break");
        }
        if (!firstPause.isPositive() || longestPause.compareTo(firstPause) < 0 || !disableAfter.isPositive()) {
            throw new IllegalArgumentException("The pauses must be positive, and the longest not below the first");
        }
    }

    /** @param probes how many had no answer since the break began */
    Duration pause(int probes) {
        Duration pause = firstPause;
        for (int i = 0; i < probes && pause.compareTo(longestPause) < 0; i++) {
            pause = pause.multipliedBy(2);
        }
        return pause.compareTo(longestPause) < 0 ? pause : longestPause;
    }
}
