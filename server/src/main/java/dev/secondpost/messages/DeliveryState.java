package dev.secondpost.messages;

/** Where a delivery stands. */
enum DeliveryState {
    /** Waits for its first attempt, or for one that somebody asked for. */
    QUEUED,
    /** Its endpoint does not answer. Goes out as soon as a probe succeeds. */
    HELD,
    /** With a carrier. */
    SENDING,
    /** Failed, and will be tried again. */
    RETRYING,
    /** The endpoint has it. */
    DELIVERED,
    /** Failed, and will not be tried again by itself. */
    FAILED,
    /** The endpoint was deleted before. */
    CANCELLED
}
