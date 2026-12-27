package dev.secondpost.endpoints;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Where a customer wants to get events, and which. */
record Endpoint(
        String id,
        String url,
        String description,
        List<String> eventTypes,
        Instant createdAt,
        EndpointState state,
        EndpointHealth health) {

    /** What is sent to it. */
    enum EndpointState {
        /** Everything, and the last request was a success. Also if nothing was sent yet. */
        HEALTHY,
        /** Everything, but it answers with errors. */
        FAILING,
        /** Only a probe from time to time, because it does not answer. The rest is held. */
        UNREACHABLE,
        /** Nothing, until somebody enables it. */
        DISABLED
    }

    /**
     * What led to the state.
     *
     * @param failingSince the first failure after the last success, or null
     * @param disableAt when it will be disabled if nothing succeeds until then, or null
     * @param disabledAt or null if it is not disabled
     * @param heldSince since when only probes are sent, or null
     * @param nextProbeAt or null
     * @param lastSuccessAt exact to about a second, or null if there was none
     * @param lastStatus the HTTP status of the last answer, or null if there was none
     * @param lastFailure why there was none, or null
     * @param lastExcerpt the beginning of the last answer, or null
     */
    record EndpointHealth(
            @Nullable Instant failingSince,
            @Nullable Instant disableAt,
            @Nullable Instant disabledAt,
            @Nullable Instant heldSince,
            @Nullable Instant nextProbeAt,
            @Nullable Instant lastSuccessAt,
            @Nullable Instant lastAttemptAt,
            @Nullable Integer lastStatus,
            @Nullable String lastFailure,
            @Nullable String lastExcerpt) {}
}
