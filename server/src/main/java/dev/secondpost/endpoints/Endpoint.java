package dev.secondpost.endpoints;

import java.time.Instant;
import java.util.List;

/** Where a customer wants to get events, and which. */
record Endpoint(String id, String url, String description, List<String> eventTypes, Instant createdAt) {}
