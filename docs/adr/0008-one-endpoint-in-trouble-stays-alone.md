# ADR-0008: Places, turns and breaks keep trouble where it is

Status: accepted

## Context

An endpoint that hangs holds each request for 15 seconds. With enough messages for it, every place of every carrier would wait for that one endpoint, and all other customers of all tenants would get their messages late.

## Decision

- **An endpoint has 20 places and a tenant 200.** A delivery that has no place stays in PostgreSQL, where waiting costs nothing.
- **Tenants take turns, and so do the endpoints of a tenant.** The schedule asks each endpoint for its oldest deliveries and deals them out in rounds. Whoever has the fewest requests under way comes first, so a tenant with one message does not wait behind the long queues of others, however many tenants have one.
- **One instance at a time hands deliveries out,** with an advisory lock for that moment. Counting places only works if nobody else is taking them.
- **After five requests in a row without an answer only probes are sent,** one after 1, 2, 4, 8 and then every 15 minutes. The other deliveries are held and use up no attempts. The first answer of any kind ends this.
- **An error is an answer.** An endpoint that says 500 needs a place for some milliseconds, so its messages keep their schedule. Holding them back would only hide the errors from its owner.
- **After 72 hours without a success an endpoint is disabled.** What waits for it fails, and so does what comes later, so that everything can be replayed once it works. Deleting it instead would lose events without a trace. Enabling it does not send anything that waited before.
- **The tenant is told** in `GET /v1/notifications`, and with the event `secondpost.endpoint.disabled` if it subscribes another endpoint to that.
- **Results are written in batches,** up to 100 in one transaction. The health of an endpoint is written afterwards, in a short transaction of its own that does not wait for the disk. All results of a busy endpoint need this one row, so whoever holds it for longer makes them wait, and the results of healthy endpoints behind them.
- **Results that come late do not change what is known.** A failure from before the last success says nothing about the endpoint, and one from before the break is not a probe.
- **All of this is in PostgreSQL,** next to the schedule. The rules themselves are the class `Health` in `domain`.

## Alternatives

- **Resilience4j in the carrier** keeps its state in one process. Each carrier would have to find out for itself, and a delivery that it refuses has already left the schedule. It is used where one process is enough, in front of Redis (ADR-0009).
- **A queue for each endpoint in RabbitMQ** gives fair turns for free. It also gives as many queues as endpoints, and the waiting messages would be in the broker, which is not the truth here (ADR-0001).

## Consequences

- One endpoint gets at most 20 requests at the same time. If it needs 100 ms for each, that is 200 messages per second.
- Every round looks at each endpoint that has something waiting, so its cost grows with their number and not with the number of deliveries.
- What this is worth is measured, and the first measurements found mistakes that no test had seen ([benchmarks](../benchmarks.md)).
- The time until an endpoint is disabled begins with its first failure, not with its last success. One without traffic is never disabled.
