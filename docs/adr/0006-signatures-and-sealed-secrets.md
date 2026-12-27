# ADR-0006: Signatures follow Standard Webhooks, and secrets are stored sealed

Status: accepted

## Context

An endpoint is an open address, so its owner must be able to tell a message of Secondpost from one that somebody made up, changed or recorded. For that both sides share a secret. A hash of it is not enough for us, because we need it to sign.

## Decision

- **Requests are signed as the [Standard Webhooks](https://www.standardwebhooks.com) specification says:** HMAC-SHA256 over message ID, timestamp and body, in the headers `Webhook-Id`, `Webhook-Timestamp` and `Webhook-Signature`. Receivers can use its libraries.
- **Every endpoint has a secret of its own.** It is shown once, when it is made.
- **A rotation has an overlap of up to seven days.** Both secrets sign during that time. An overlap of 0 stops every old secret at once, for one that others have seen.
- **Only two secrets sign at the same time.** Another rotation with an overlap has to wait until the first one has ended.
- **Secrets are encrypted in the database** with AES-GCM and a key from the environment. Each is tied to its endpoint and its ID, so a row that is copied or moved to another endpoint cannot be opened. Deliveries of such an endpoint wait, and the others go on.
- **The key can be changed.** The first of several keys seals and all of them open.

## Alternatives

- **Signatures with a key pair** would not need a shared secret. Few receivers can check them, and the specification calls them optional.
- **A key service of a cloud** is better than an environment variable. It would tie the project to one cloud, and `Vault` is the only class to change for it.

## Consequences

- Without the key all secrets are lost and every endpoint needs a new one. It has to be in a backup, but not in the one of the database.
- A new key seals only new secrets. An old key can go when every secret that it sealed was rotated.
- The signatures are made before a job goes to the broker. Whoever reads the broker sees messages and signatures, but no secrets.
