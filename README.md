# Secondpost

A webhook delivery service in Java. A company hands over its events once, and Secondpost brings them to the HTTP endpoints of its customers: at least once, without one slow endpoint stopping the others.

**In development.** Done so far: tenants, keys, event types, endpoints, ingestion with idempotency keys, retries over six hours, a delivery log, replays, signatures, protection against hostile addresses, limits, breaks for endpoints that do not answer, and rate limits. [The architecture](docs/architecture.md) lists the phases.

## Quick start

```sh
docker compose up -d --build --wait server carrier receiver
docker compose run --rm seed
scripts/smoke.sh
```

The API is on http://localhost:8080, its documentation on http://localhost:8080/docs. The key of the demo tenant is `demo-admin-key-change-me-0123456789`. [Receiving messages](docs/receiving.md) is for the owners of endpoints.
