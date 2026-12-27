package dev.secondpost.domain;

import java.time.Instant;

/**
 * How an endpoint has been doing. There are two kinds of trouble (docs/adr/0008). One that answers with an error costs
 * little, so its messages keep their schedule. One that does not answer occupies a place for the whole timeout, so after
 * some requests it only gets single probes.
 *
 * @param failingSince the first failure after the last success, or null
 * @param silent requests in a row without an answer
 * @param openSince since when only probes are sent, or null
 * @param probeAt when the next probe may go out, or null
 * @param probes how many had no answer since then
 */
public record Health(Instant failingSince, int silent, Instant openSince, Instant probeAt, int probes) {

    public static final Health GOOD = new Health(null, 0, null, null, 0);

    /** What an outcome makes of it. */
    public Health after(Outcome outcome, Instant now, HealthPolicy policy) {
        if (outcome.succeeded()) {
            return GOOD;
        }
        Instant since = failingSince == null ? now : failingSince;
        if (outcome.failure() == null) {
            return new Health(since, 0, null, null, 0);
        }
        if (probeAt == null) {
            return silent + 1 < policy.breakAfter()
                    ? new Health(since, silent + 1, null, null, 0)
                    : new Health(since, silent + 1, now, now.plus(policy.pause(0)), 0);
        }
        if (now.isBefore(probeAt) || outcome.sentAt().isBefore(openSince)) {
            // Not the probe, but a request from before the break. Its outcome may have waited for long.
            return this;
        }
        return new Health(since, silent + 1, openSince, now.plus(policy.pause(probes + 1)), probes + 1);
    }

    /** Whether it has failed for so long that nobody should go on. */
    public boolean isHopeless(Instant now, HealthPolicy policy) {
        return failingSince != null && !now.isBefore(failingSince.plus(policy.disableAfter()));
    }
}
