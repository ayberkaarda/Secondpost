package dev.secondpost.tenants;

/** What a key may do. Each role includes the ones before it. */
public enum Role {
    /** Reads everything but secrets. */
    READER,
    /** Also sends messages. */
    SENDER,
    /** Also changes endpoints, event types and keys. */
    ADMIN
}
