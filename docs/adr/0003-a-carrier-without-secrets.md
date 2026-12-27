# ADR-0003: Endpoints are called by a process that knows no secrets

Status: accepted

## Context

Customers choose the addresses that Secondpost calls, and their servers choose what comes back. This is where an attacker would try to get in, with an address inside our network or an answer that breaks the client.

## Decision

- **A program of its own, `carrier`, sends the requests.** It gets a job with the address, the headers and the body, and gives back what happened. It has no password of the database and no signing secret: the server signs before it hands over.
- **It only needs RabbitMQ and the internet,** so its network can be closed to everything else.
- **It keeps no state.** Several can run, and killing one loses nothing.

## Alternatives

- **Sending from the server** saves a process and a broker. A hole in the HTTP client would then be a hole next to all keys and all tenants.

## Consequences

- A message crosses the broker twice, which costs a few milliseconds.
- The timestamp in a signature is from the moment of handing over. Receivers accept some minutes of difference anyway.
