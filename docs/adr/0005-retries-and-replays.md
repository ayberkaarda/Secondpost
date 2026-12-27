# ADR-0005: Seven attempts in six hours, and replays are single attempts

Status: accepted

## Context

Endpoints fail for seconds during a deployment and for hours over a weekend. Trying often helps with the first and hurts with the second. When everything automatic has ended, a person decides.

## Decision

- **A delivery is tried seven times,** about 1, 3, 8, 30, 75 and 260 minutes apart. That is a little more than six hours. The waits can be configured for the whole service.
- **Every wait is up to 10 % shorter or longer.** Messages that failed together would otherwise hit the endpoint together again.
- **Every answer but 2xx is a failure and is tried again,** also 4xx. A receiver with a wrong route answers 404 until somebody repairs it.
- **A replay is one attempt.** Whoever asks for it is there and looks at the result. A second schedule would run for hours after a click.
- **One delivery can be replayed, or all that failed for an endpoint in a range of time.** A range takes at most 10,000 at once and says how many are left. It begins with those that ended first, so asking again goes on with the others, even if the first ones have failed again.
- **A replay keeps the message ID and the body.** A receiver that has the message can skip it.

- **An outcome of an earlier request does not answer a replay.** It is recorded, and the replay is still sent. In all other cases a late success counts, also after the last failure or after the endpoint was deleted: the receiver has the message, and the log says so.
- **Late failures count as attempts.** Otherwise a delivery whose results are always late would be sent forever.

## Alternatives

- **Waits that double from a second on** reach an hour after twelve attempts, most of them in the first minutes, when nothing has changed yet.
- **Giving up at 4xx** saves requests and loses events because of a typing error in a route.
- **Copying the delivery for a replay** gives two rows for one message and endpoint, and the log would have to explain how they belong together.

## Consequences

- An endpoint that is down for longer than six hours needs a replay.
- The log shows for each attempt whether the schedule or a person asked for it.
