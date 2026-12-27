# ADR-0010: The console keeps an API key in the browser

Status: accepted

## Context

The console shows people what happened to their deliveries. The service knows no people, only keys ([ADR-0004](0004-tenants-are-kept-apart-by-the-database.md)). A login for people needs a store of its own for users, passwords and sessions, and that is out of scope.

## Decision

- **Whoever opens the console enters an API key.** It is kept in `sessionStorage`, where it survives a reload and is not shared with other tabs. Signing out deletes it. The console never writes it to an address or a log.
- **The console can do what the key can do.** It uses the public API on its own origin and nothing else. What the role does not allow is not offered, and the service checks every request all the same.
- **A strict Content Security Policy** allows scripts, styles, fonts and requests from the own origin only, no inline code and no frames. The page has no script of anybody else.
- **A new signing secret is only in memory** while its dialog is open.

## Alternatives

- **A cookie that scripts cannot read** needs a session on the server and protection against forged requests. It would keep a stolen script from taking the key along, but not from using it.
- **`localStorage`** would leave the key on a shared computer.
- **Asking again after each reload** makes people keep the key in a worse place.

## Consequences

- A script that runs in the page can read the key. The policy makes that unlikely, not impossible: a bad version of one of our own dependencies would have it. The lock file and the scan of dependencies are what stands against that.
- **The end of the tab is not the end of the key.** A browser copies `sessionStorage` into a duplicated tab, and may bring it back with a closed tab or after a crash. Signing out deletes the key in that tab only. Whoever wants it gone everywhere revokes it.
- An extension of the browser, or somebody at the unlocked computer, can read the key as well. A key of the role `READER` is enough for looking, and any key can be revoked.
- The service sees the key and not the person. A key for each person solves that.
- Traffic is only as secret as the connection. Outside of a demo the console belongs behind HTTPS and the login of the company.
