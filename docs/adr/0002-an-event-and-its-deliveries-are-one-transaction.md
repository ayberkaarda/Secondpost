# ADR-0002: An event and its deliveries are one transaction

Status: accepted

## Context

After the API has said yes, no event may be lost, and no endpoint may be forgotten.

## Decision

- **The request stores the message and one delivery for each subscribed endpoint, and then answers.** There is no step between accepting and fanning out that could be lost.
- **A tenant has at most 100 endpoints,** so the transaction stays small.
- **The body is fixed when it is accepted** and stored as the text that is sent. Every attempt sends the same bytes, also after an update of Secondpost.
- **An `Idempotency-Key` makes sending again safe.** The same key with the same request gives the same message. With another request it is an error, because one of the two would be lost silently.

## Alternatives

- **Fan-out in the background** makes the request faster for tenants with thousands of endpoints, and needs a second queue with its own failures. It can be added behind the same API.
- **Writing the event to a broker first** makes the broker a second source of truth for what was accepted.

## Consequences

- The time of a request grows with the number of endpoints.
- Endpoints that subscribe later do not get earlier messages.
