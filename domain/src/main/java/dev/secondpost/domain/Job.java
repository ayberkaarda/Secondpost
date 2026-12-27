package dev.secondpost.domain;

import java.time.Instant;
import java.util.Map;

/**
 * One request that a carrier sends. Holds all that it needs, because it can ask nobody.
 *
 * @param delivery the ID of the delivery
 * @param claim which handing over of this delivery it is; the outcome names it
 * @param url where to send it
 * @param headers what to send with it, already signed
 * @param body the text to send
 * @param until after this moment somebody else may have the job, so it must not begin any more
 */
public record Job(String delivery, int claim, String url, Map<String, String> headers, String body, Instant until) {

    public static final String QUEUE = "secondpost.jobs";
}
