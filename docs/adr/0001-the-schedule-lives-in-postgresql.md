# ADR-0001: The schedule lives in PostgreSQL, RabbitMQ carries what is due now

Status: accepted

## Context

A delivery is tried for hours. It can be replayed, held back or cancelled at any time, and people want to see when the next attempt is. Brokers offer delays in several ways, and all of them put the waiting message where nobody can see or change it.

## Decision

- **A delivery is a row with the time of its next attempt.** The server claims rows that are due with `for update skip locked`, so any number of servers can do that together.
- **A claim is a lease.** It sets the next attempt to a moment at which the job must long be done. Whatever gets lost afterwards, the row becomes due again. No carrier begins a request that could still run when the lease ends.
- **RabbitMQ carries jobs that are due now, and results.** Both can be lost without losing a delivery.
- **Each claim has a number.** Results name it, so an old one cannot end a newer claim, and one that arrives twice is recorded once. The broker can also bring a job twice. Then there are two requests for one claim, which differ in the time when they began, and both are recorded.
- **A claim does not wait for the disk.** A crash of PostgreSQL can lose one and give its number to a second job. That is the same case. Waiting was tried: a busy endpoint then spent most of its places on the disk, and its messages were seconds late.

## Alternatives

- **Delay queues in RabbitMQ (time to live and a dead letter exchange):** a queue per delay, no list of what waits, no way to take one message out, and a message with a short time behind one with a long time waits as long.
- **Kafka:** a partition is read in order, so one slow endpoint stops everything behind it, or each consumer needs a store for what it skipped. Delays need topics per step and paused consumers. Its strength, reading the past again, is what the database does here.
- **No broker, carriers read the database:** the simplest, and right for many services. Here the carrier talks to strangers and must not reach the database, see [ADR-0003](0003-a-carrier-without-secrets.md).

## Consequences

- If the connection to RabbitMQ breaks while jobs are handed over, nobody knows which of them arrived. All are handed over again after a second, so for a moment an endpoint can get more requests than it has places. Waiting for the end of the lease would keep the limit and make every message of that moment a minute late.
- PostgreSQL limits how much can be sent. The load test report says where that is.
- There is one more thing to operate, but nothing in it needs a backup.
