# ADR-0009: Rate limits are counted in Redis and fail open

Status: accepted

## Context

A tenant with an endless loop would fill the database that all share. A limit has to count for all instances together, on every request, and must cost next to nothing.

## Decision

- **Each tenant has two buckets in Redis,** one for sending messages (500 per second, 1,000 at once) and one for everything else (50 and 200). A script takes from the bucket in one step and uses the clock of Redis.
- **Whoever asks too much gets 429** with `Retry-After`. Nothing was done, so sending again is safe. Requests are counted before their body is read, so those that are refused for their size count as well.
- **If Redis is away, everything is allowed.** The limits protect the service from a mistake. Refusing events for want of a counter would be a bigger one.
- **A circuit breaker of Resilience4j stands before Redis,** so requests do not each wait for a timeout.

## Alternatives

- **Counting in PostgreSQL** makes every request a write on one row for each tenant.
- **Counting in each instance** needs no Redis, and the real limit changes with the number of instances.

## Consequences

- Redis holds nothing that would be missed, so it has no volume and no backup.
- While Redis is away there are no limits. `secondpost_limits_skipped_total` shows it.
