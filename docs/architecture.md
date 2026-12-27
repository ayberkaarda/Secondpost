# Architecture

Secondpost sends the events of a company to the HTTP endpoints of its customers. This document says how it is built. The reasons for each decision are in [adr](adr).

## What it promises

1. **What was accepted is delivered at least once.** When the API answers 202, the event and one delivery for each subscribed endpoint are committed in PostgreSQL. They are sent until the endpoint takes them or the schedule of attempts ends, whatever crashes in between.
2. **At least once is not once.** An endpoint can see a message again, for example when its answer was lost. The message ID stays the same, so receivers can skip what they know.
3. **There is no order.** A message that is tried again arrives after younger ones.
4. **Tenants do not see each other.** Every query runs under row-level security of PostgreSQL, so a forgotten condition finds nothing instead of everything.

## Parts

```mermaid
flowchart LR
    company([Company]) -- events --> server
    subgraph secondpost [Secondpost]
        server[server: API, schedule, results]
        carrier[carrier: speaks to endpoints]
        domain[domain: rules without a framework]
        server --> domain
        carrier --> domain
    end
    server --> postgres[(PostgreSQL)]
    server -- counts requests --> redis[(Redis)]
    server -- jobs --> rabbit[(RabbitMQ)]
    rabbit -- results --> server
    rabbit -- jobs --> carrier
    carrier -- results --> rabbit
    carrier -- POST --> endpoints([Endpoints of customers])
```

| Module | What it is |
| --- | --- |
| `domain` | Rules, and the messages between the two programs. Compiles against the JDK alone |
| `server` | The API, the schedule and the delivery log. Its packages have no cycles, which a test checks |
| `carrier` | Sends requests to addresses that strangers chose. A process of its own, because it must not hold a password of the database or a signing secret ([ADR-0003](adr/0003-a-carrier-without-secrets.md)) |
| `receiver` | A sample endpoint for demos and tests. Never needed in production |

## Data

```mermaid
erDiagram
    tenant ||--o{ api_key : has
    tenant ||--o{ event_type : defines
    tenant ||--o{ endpoint : has
    endpoint ||--|{ signing_secret : "is signed for with"
    endpoint ||--|{ subscription : "wants"
    event_type ||--o{ subscription : "is wanted by"
    event_type ||--o{ message : "is the kind of"
    message ||--o{ delivery : "goes out as"
    endpoint ||--o| endpoint_health : "is doing"
    endpoint ||--o{ notification : "is told about in"
    endpoint ||--o{ delivery : receives
    delivery ||--o{ attempt : "was tried in"
    message {
        text id PK "also the Webhook-Id"
        text idempotency_key "unique for the tenant"
        text body "the exact bytes that are sent"
    }
    delivery {
        text id PK
        text state "QUEUED, SENDING, RETRYING, DELIVERED, FAILED or CANCELLED"
        timestamptz next_attempt_at "also the end of the lease"
        int claim "which handing over counts"
    }
```

The service has two roles in the database, and neither owns the schema. The API uses one that sees only the rows of the tenant that the request belongs to. The schedule works for all tenants, so it uses another one, which can read endpoints and change deliveries but cannot read keys. It can read the signing secrets, but only sealed ones ([ADR-0006](adr/0006-signatures-and-sealed-secrets.md)).

## From an event to an endpoint

```mermaid
sequenceDiagram
    participant C as Company
    participant S as server
    participant P as PostgreSQL
    participant R as RabbitMQ
    participant W as carrier
    participant E as Endpoint
    C->>S: POST /v1/messages
    S->>P: message and one delivery per endpoint, one transaction
    S-->>C: 202
    S->>P: claim what is due, with a lease
    S->>R: job
    R->>W: job
    W->>E: POST with ID and signature
    E-->>W: 200
    W->>R: result
    R->>S: result
    S->>P: attempt, DELIVERED
```

## Attempts

An endpoint that does not answer with 2xx gets the message again after about 1, 3, 8, 30, 75 and 260 minutes. After seven attempts the delivery has failed, and a person can replay it, alone or with everything that failed in a range of time ([ADR-0005](adr/0005-retries-and-replays.md)).

```mermaid
stateDiagram-v2
    [*] --> QUEUED
    QUEUED --> SENDING: claimed
    RETRYING --> SENDING: claimed
    SENDING --> SENDING: the lease ended
    SENDING --> DELIVERED: 2xx
    SENDING --> RETRYING: failed, attempts are left
    SENDING --> FAILED: failed for the last time
    DELIVERED --> QUEUED: replay
    FAILED --> QUEUED: replay
```

Whatever is not done becomes `CANCELLED` when its endpoint is deleted, and `FAILED` when it is disabled.

## Endpoints in trouble

| What the endpoint does | What happens |
| --- | --- |
| Answers with errors | Its messages keep their schedule |
| Does not answer five times in a row | It gets one probe after 1, 2, 4, 8 and then every 15 minutes. The other deliveries are `HELD` until one has an answer |
| Has no success for 72 hours | It is disabled and the tenant is notified. Deliveries fail and can be replayed after somebody enables it |

No endpoint has more than 20 requests at the same time and no tenant more than 200. Whatever is more waits in PostgreSQL. Tenants take turns, so a long queue of one does not delay another ([ADR-0008](adr/0008-one-endpoint-in-trouble-stays-alone.md)).

## Safety

| Danger | What stops it |
| --- | --- |
| Somebody makes up a message, or changes or records one | A signature over ID, time and body, with a secret for each endpoint. See [Receiving messages](receiving.md) |
| A copy of the database gets out | API keys are stored as hashes, signing secrets are encrypted with a key that is not in the database |
| An endpoint leads into our network | The carrier checks the address of every connection ([ADR-0007](adr/0007-no-requests-into-our-own-network.md)) |
| An endpoint answers forever or with gigabytes | One limit for the whole request, and only the first 64 KB of the body are read. The head has at most 100 lines of 8 KB |
| A hole in the HTTP client | The carrier has no password of the database and no secret, and no network with either |

## When something fails

| What | What happens |
| --- | --- |
| The server dies before it answers | The transaction was committed or not. With an idempotency key the company sends again and gets the same message |
| The server dies between claim and job | The lease ends and the delivery is claimed again |
| RabbitMQ is away or loses its data | Events are still accepted. Leases end, and everything is handed over again |
| A carrier dies | RabbitMQ gives its unconfirmed jobs to another one. The endpoint may see them twice |
| A result arrives twice or late | Each request is recorded once. A late success still counts, but it does not answer a replay that was asked for since |
| Redis is away | Requests are not limited for that time ([ADR-0009](adr/0009-rate-limits-that-fail-open.md)) |
| PostgreSQL is away | Nothing is accepted. The API says so with 503 |

## Watching it

Both programs measure themselves with Micrometer. Prometheus reads them at `/actuator/prometheus` on a port that is not public. The important ones:

| Measurement | What it says |
| --- | --- |
| `secondpost_late` | How many milliseconds the oldest delivery is late, without held ones. It grows if there are too few carriers, or if one endpoint has a long queue |
| `secondpost_attempts_total` | Requests to endpoints by the kind of answer |
| `secondpost_handover_seconds` | How long RabbitMQ needs to store a batch of jobs |

A trace begins with the request of the company and goes on in the carrier until the endpoint has answered, also if hours are in between. `SECONDPOST_TELEMETRY=true docker compose --profile observability up` starts Grafana with a dashboard and the traces.

How it behaves under load, and with parts of it killed, is in [benchmarks](benchmarks.md).

## Phases

1. Tenants, keys, event types, endpoints, ingestion and basic delivery.
2. Retries, delivery log and replay.
3. Signatures, rotation of secrets and protection against hostile addresses.
4. Limits for each endpoint, circuit breakers, fair turns, automatic disabling and rate limits.
5. Observability, failure tests and the load test report.
6. The console, a Vue application.
