<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Secondpost" width="340">
</picture>

**Webhook delivery for companies whose customers want to know. What was accepted arrives at least once, and one endpoint in trouble does not slow down the others.**

English | [Türkçe](README.tr.md)

[![CI](https://github.com/ayberkaarda/Secondpost/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Secondpost/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/overview.png" alt="The Secondpost console: an endpoint that will be disabled in four hours with its error message and the last 24 hours, two other endpoints, and the delivery log" width="900">

</div>

> **Pre-release.** All six phases are done and covered by integration, failure, load and browser tests. There is no tagged release yet. See [Project status](#project-status).

**The problem.** An invoice is paid, and three customers want to hear about it on their own servers. One of them is down for the night. One takes every request and never answers. One gave an address that leads into your own network. Meanwhile your service restarts, and somebody asks what exactly was sent last Tuesday. Secondpost takes the event once and does the rest, with a console that shows what happened.

**Worth a look:**

- **Everything is killed while events arrive.** For every pull request a test ends a carrier, the server, RabbitMQ and PostgreSQL with `SIGKILL` and stops Redis, then compares what the company was told with what the endpoint got ([report](docs/benchmarks.md#killing-everything-in-turn)).
- **A bad neighbour changes nothing.** One endpoint hangs, another answers 500, and the healthy one next to them gets its messages as before. Without the protection it waits for seconds ([report](docs/benchmarks.md#one-bad-endpoint-next-to-a-healthy-one)).
- **The program that speaks to strangers knows nothing.** It has no password of the database, no signing secret, and no network with either ([ADR-0003](docs/adr/0003-a-carrier-without-secrets.md)).
- **Addresses are checked when the connection is made,** so a name that changes its meaning in between leads nowhere ([ADR-0007](docs/adr/0007-no-requests-into-our-own-network.md)).
- **The database keeps the tenants apart.** A forgotten condition finds nothing instead of everything ([ADR-0004](docs/adr/0004-tenants-are-kept-apart-by-the-database.md)).
- **The schedule is a table and not a queue.** Whatever waits can be seen, changed, held back and cancelled ([ADR-0001](docs/adr/0001-the-schedule-lives-in-postgresql.md)).

## Features

- **Events once, deliveries many.** Each event goes to every endpoint that subscribed to its type. An idempotency key makes repeating a request harmless.
- **Seven attempts in about six hours**, then a person decides.
- **Replay** of one delivery, or of everything that failed for an endpoint in a range of time, with the same message ID.
- **Signatures** that follow [Standard Webhooks](https://www.standardwebhooks.com). Secrets can be rotated while both the old and the new one sign.
- **Limits, fair turns and breaks**, so that nobody waits for the endpoint of somebody else.
- **Endpoints that fail for 72 hours are disabled**, and the tenant is told in advance in the console and afterwards by a notification.
- **Delivery log** with every attempt, the beginning of each answer and the headers that were sent.
- **Console** that begins with the endpoint that needs somebody.
- **Metrics, traces and a dashboard.** One trace leads from the request of the company to the answer of the endpoint.

Non-goals: order between messages, exactly once, transforming events, and receivers other than HTTP.

## Architecture

```mermaid
flowchart LR
  C["Company"]
  WEB["Console<br/>Vue"]
  subgraph inside["Server (Spring Boot, any number of instances)"]
    API["HTTP API<br/>keys, idempotency, log"]
    PLAN["Schedule<br/>leases, turns, breaks"]
    RES["Results<br/>attempts, health"]
  end
  PG[("PostgreSQL<br/>messages, deliveries,<br/>attempts, sealed secrets")]
  R[("Redis<br/>request counters")]
  Q[["RabbitMQ<br/>jobs and results"]]
  W["Carrier<br/>checks addresses, knows no secrets"]
  E["Endpoints of customers"]

  C -- events --> API
  WEB --> API
  API --> PG
  API -. "may be away" .-> R
  PG --> PLAN -- "signed jobs" --> Q --> W -- POST --> E
  W -- results --> Q --> RES --> PG
```

**Critical path: the endpoint got the message, and nobody heard the answer**

```mermaid
sequenceDiagram
  participant S as Server
  participant DB as PostgreSQL
  participant W1 as Carrier 1
  participant E as Endpoint
  participant W2 as Carrier 2
  S->>DB: delivery is SENDING, lease until 10:01
  S->>W1: job, signed, with message ID 7f3
  W1->>E: POST, Webhook-Id 7f3
  E-->>W1: 200
  Note over W1: is killed before it reports
  Note over W2: RabbitMQ gives it the job again
  W2->>E: POST, Webhook-Id 7f3
  Note over E: knows 7f3 and skips it
  E-->>W2: 200
  W2->>S: result
  S->>DB: attempt, DELIVERED
```

The data model and what can go wrong are in [docs/architecture.md](docs/architecture.md), the reasons are in [docs/adr/](docs/adr/).

## Guarantees

| Promise | Holds because |
|---|---|
| What got a `202` is not lost | The event and one delivery for each endpoint are committed together before the answer ([ADR-0002](docs/adr/0002-an-event-and-its-deliveries-are-one-transaction.md)) |
| It is sent until the endpoint takes it or the attempts end | Each job is a lease. If nobody reports, the delivery is due again ([ADR-0001](docs/adr/0001-the-schedule-lives-in-postgresql.md)) |
| A receiver can tell a message that it already has | The message ID and the body stay the same in every attempt and replay |
| Nobody can make up a message | ID, time and body are signed with a secret of that endpoint. Secrets are stored encrypted ([ADR-0006](docs/adr/0006-signatures-and-sealed-secrets.md)) |
| No tenant sees another one | Row-level security in PostgreSQL, also for queries that forget the tenant |
| Without Redis events are still accepted | It only counts requests. If it does not answer in 200 ms, nobody is limited ([ADR-0009](docs/adr/0009-rate-limits-that-fail-open.md)) |

A message can arrive twice, and in another order than it was sent. [Receiving messages](docs/receiving.md) tells the owners of endpoints what to do about it.

## Screenshots

Taken from the running stack with its sample data in a headless browser.

### A delivery

Every attempt, what the endpoint said, and how the receiver checks the signature.

![A delivery that failed after seven attempts, with the waits between them, the answer and the headers](docs/images/delivery.png)

### Replaying

![Confirm dialog before a delivery is sent again](docs/images/replay-confirm.png)

The endpoint was repaired, and one success is enough to keep it on.

![The replay arrived, and the endpoint is no longer about to be disabled](docs/images/replayed.png)

### An endpoint

![An endpoint with its address, its last answer, two signing secrets in rotation and its deliveries](docs/images/endpoint.png)

![An endpoint that was disabled, with a button to enable it](docs/images/disabled.png)

### When all is well

![The console when every endpoint is healthy](docs/images/healthy.png)

![The console before the first event](docs/images/empty.png)

### Phone

<p>
  <img src="docs/images/phone-overview.png" alt="The console on a phone" width="270">
  <img src="docs/images/phone-delivery.png" alt="A delivery on a phone" width="270">
</p>

## Modules

| Module | Contents |
|---|---|
| `domain` | Waits, health of endpoints, signatures, public addresses, and the messages between the two programs. It depends on the JDK only |
| `server` | API, schedule, results and delivery log. Tests check that its packages have no cycles |
| `carrier` | Sends the requests. A process of its own, because it speaks to addresses that strangers chose |
| `receiver` | A sample endpoint with a verifier to copy. Never needed in production |
| `web` | The console. Its API types are generated from [docs/openapi.json](docs/openapi.json), which a test keeps current |

## Tech stack

| Area | Choice |
|---|---|
| Language | Java 25, TypeScript |
| Service | Spring Boot 4.2, Spring Security, Resilience4j, explicit SQL with `JdbcClient` |
| Data | PostgreSQL 18, Flyway, RabbitMQ 4, Redis 8 |
| Console | Vue 3, Vite, plain CSS |
| Observability | Micrometer, OpenTelemetry, Grafana |
| Tests | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright, k6 |

## Quick start

**Requirements:** Docker with Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Secondpost.git
cd Secondpost
docker compose up -d --build --wait web
```

Open http://localhost:3000 and sign in with `demo-admin-key-change-me-0123456789`. There are three days of sample data. One endpoint answers 500 and will be disabled in a few hours. Repair it, then press "Replay newest failure":

```sh
curl -X PUT 'http://localhost:8070/hooks/warehouse/answer?status=200' -H 'Content-Type: text/plain' --data ok
```

The API is on http://localhost:8080, its documentation on http://localhost:8080/docs. To send an event of your own:

```sh
curl -s localhost:8080/v1/messages \
  -H 'Authorization: Bearer demo-admin-key-change-me-0123456789' \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: payment-40719' \
  -d '{"type": "payment.succeeded", "data": {"payment": 40719, "amount": 20.00, "currency": "EUR"}}'
```

The answer is `202` with the ID of the message and the number of endpoints. The same request again gets `200` and the same message, and nothing is sent twice.

`docker compose down -v` stops everything and deletes the data.

## Observability

```sh
SECONDPOST_TELEMETRY=true docker compose --profile observability up -d --build
```

Grafana on http://localhost:3001 has a dashboard named Secondpost: how late the oldest delivery is, requests by the kind of answer, and how long the broker needs. What the measurements mean is in [docs/architecture.md](docs/architecture.md#watching-it).

## Benchmarks

200 events per second go to three endpoints of one tenant for 40 seconds. One hangs, one answers 500. The time is that of the healthy one, from accepting an event until its answer was there:

| | p50 | p95 | p99 |
|---|---:|---:|---:|
| All endpoints healthy | 12 ms | 22 ms | 62 ms |
| Two in trouble | 15 ms | 25 ms | 42 ms |
| Two in trouble, without limits and breaks | 10,054 ms | 15,105 ms | 15,120 ms |

<img src="docs/images/isolation.svg" alt="p99 for each second of the three runs, on a logarithmic scale" width="760">

In the failure test a carrier, the server, RabbitMQ and PostgreSQL are killed while 50 events arrive every second. All 3,624 events that the company was told are accepted reached the endpoint, ten of them twice.

Everything ran on one desktop computer. On a busy one the times are longer. Method, what the measurements found and their limits: [docs/benchmarks.md](docs/benchmarks.md).

## Running tests

```sh
./gradlew build                        # formatting, static analysis, all tests; needs JDK 25 and Docker
cd web && pnpm install
pnpm typecheck && pnpm lint && pnpm test && pnpm build
```

`scripts/smoke.sh` checks a running stack from the outside, `load/failures.sh` kills it while events arrive, and `load/isolation.sh` measures one bad endpoint next to a healthy one.

## CI

Every pull request has to pass these jobs:

| Job | Checks |
|---|---|
| `build` | Error Prone with warnings as errors, formatting, unit, property and integration tests against real PostgreSQL, RabbitMQ and Redis |
| `web` | Types against the API document, lint, unit tests, production build |
| `stack` | The Compose stack from the outside: smoke test, browser tests with accessibility checks, then each part is killed under load and what arrives is counted |
| `dependencies` | Known vulnerabilities in the locked dependencies of both builds |

## Security notes

- The passwords, the admin key and the key for signing secrets in `docker-compose.yml` are examples. Do not use them anywhere else.
- Compose allows `http` addresses and lets the sample endpoints lead into its own network. A real installation leaves `SECONDPOST_ALLOW_HTTP` and `SECONDPOST_INTERNAL_HOSTS` unset.
- The console keeps an API key in the session storage of the tab ([ADR-0010](docs/adr/0010-an-api-key-in-the-browser.md)). Use a key that can do no more than its reader has to.
- The service runs with two database roles that do not own the schema. Migrations run in a process of their own with a third one.
- Compose publishes its ports only on the loopback address.

## Project status

| Phase | Scope | Status |
|---|---|---|
| 1 | Tenants, keys, endpoints, ingestion, delivery | Done |
| 2 | Retries, delivery log, replay | Done |
| 3 | Signatures, rotation, hostile addresses | Done |
| 4 | Limits, breaks, fair turns, disabling, rate limits | Done |
| 5 | Observability, failure tests, load tests | Done |
| 6 | Console | Done |

### Known limitations

- An endpoint has 20 places. If it needs 100 ms for an answer, it gets at most 200 messages per second, and what is more waits.
- The schedule of attempts is the same for all endpoints.
- If the connection to RabbitMQ breaks while jobs are handed over, an endpoint can get more requests at once than it has places, for a moment.
- Messages and attempts are kept forever. Nothing deletes old ones yet.
- The console cannot create endpoints, event types or keys. The API can.
- The console was tested in Chromium only, and with simulated touch instead of a real phone.

## Project structure

```
domain/       rules without a framework
server/       API, schedule, results, migrations
carrier/      the program that speaks to endpoints
receiver/     sample endpoint for demos and tests
web/          the console
deploy/       Grafana dashboard
load/         load and failure tests
scripts/      sample data and smoke test
docs/         architecture, measurements, decisions
```

## Documentation

| Document | Contents |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Parts, data model, attempts, what can go wrong, measurements |
| [docs/receiving.md](docs/receiving.md) | For the owners of endpoints: signatures, repeated messages, changing the secret |
| [docs/benchmarks.md](docs/benchmarks.md) | Isolation and failure tests: method, numbers and what they found |
| [docs/adr/](docs/adr/) | Decision records |

## Contributing

Issues and pull requests are welcome. Run the tests above first. A change of the API also needs a new `docs/openapi.json` and `pnpm api` in `web`; the build says when one is missing. Migrations that are on `main` are never edited.

## License

Released under the [MIT License](LICENSE).
