package dev.secondpost.domain;

import java.time.Instant;
import java.util.Map;

/**
 * What a carrier found out about one job.
 *
 * @param sentAt when the request began
 * @param millis how long it took until the answer was read or given up
 * @param status the HTTP status, or 0 if there was no answer
 * @param failure why there was no answer, or null if there was one
 * @param excerpt the beginning of the body of the answer
 * @param bytes how many bytes of the body were read
 * @param headers what was sent, so the log can show it. Null from a carrier that is a version behind.
 */
public record Outcome(
        String delivery,
        int claim,
        Instant sentAt,
        long millis,
        int status,
        Failure failure,
        String excerpt,
        long bytes,
        Map<String, String> headers) {

    public static final String QUEUE = "secondpost.outcomes";

    /** Reasons for having no answer. */
    public enum Failure {
        /** The host leads to an address that is not on the internet. Nothing was sent. */
        FORBIDDEN_ADDRESS,
        /** The host has no address. */
        UNKNOWN_HOST,
        /** Nobody accepted the connection. */
        CONNECTION_FAILED,
        /** The certificate or the protocol was not acceptable. */
        TLS_FAILED,
        /** The answer was not complete in time. */
        TIMEOUT,
        /** The other side ended the connection or did not speak HTTP. */
        BROKEN_ANSWER
    }

    /** Only 2xx counts. A redirect is an answer, but nobody has taken the message. */
    public boolean succeeded() {
        return failure == null && status >= 200 && status < 300;
    }
}
