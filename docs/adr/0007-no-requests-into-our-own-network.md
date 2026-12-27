# ADR-0007: The address of the connection is checked, not the text

Status: accepted

## Context

Customers type in addresses, and we call them from inside our network. `http://169.254.169.254` would read the credentials of a cloud, and `http://localhost` or the name of an internal service whatever is there. The log shows the beginning of the answer, so the attacker would even see it. There are many ways to write the same address, and a name can mean one thing when it is checked and another one when it is used.

## Decision

- **The carrier checks the address that a socket is about to connect to.** At that moment there is no text left to misread and no name that can change.
- **Only addresses on the internet are allowed.** The rest are the special-purpose registries of IANA, also IPv6 addresses that contain an IPv4 one.
- **A name with one address inside is refused** also if its other addresses are fine.
- **Redirects are not followed.** They count as failures.
- **Only the ports 80, 443 and from 1024 on** can be used, so nobody speaks to a mail server through us. The API and the socket both check it.
- **An address that is written as numbers is refused at once** when an endpoint is created. Names are not looked up there, because the answer would say nothing about later.
- **Exceptions are names, not networks,** and only the configuration of the carrier has them. The demo needs one.
- **Names are looked up by a limited number of threads,** one lookup for each name at a time. A lookup cannot be stopped, and names that never get an answer would otherwise use up the threads of the carrier.

## Alternatives

- **A list of forbidden texts** misses the next way to write an address.
- **Looking a name up and then connecting to that address** is safe if every place does it. The check at the socket is one place and cannot be forgotten.
- **A proxy for outgoing requests** is a good second wall and works in front of the carrier without a change here.

## Consequences

- Customers cannot use endpoints in private networks.
- The carrier must not run behind a proxy that looks names up itself, unless that proxy checks them too.
