# ADR-0004: The database keeps tenants apart

Status: accepted

## Context

One forgotten `where tenant_id = ?` shows the events of one company to another. Reviews find most of them, not all.

## Decision

- **Row-level security on every table with data of tenants.** A transaction of the API names its tenant first, and PostgreSQL shows and accepts only rows of that one. Without a name there are no rows.
- **Queries name the tenant as well.** Each of the two is enough, and a test runs without the condition to show it.
- **The schedule has a role of its own,** because it works for everybody. It can read endpoints and messages and change deliveries, and has no access to keys. The API cannot use that role by accident: it is another connection pool that only the package `dispatch` gets.
- **A key is looked up with a function of the owner,** because at that moment nobody knows the tenant. It takes the hash and returns the one key.
- **Keys are stored as SHA-256 hashes.** They have 256 random bits, so nothing slower is needed.

## Alternatives

- **A database or schema for each tenant** separates more and makes migrations and pools grow with the number of tenants.
- **Conditions in the code alone** are what this decision protects against.

## Consequences

- Each transaction of the API begins with one more statement.
- Whoever takes over the server process can name any tenant. This protects against mistakes, not against that.
