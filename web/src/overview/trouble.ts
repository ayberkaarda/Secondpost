import type { Endpoint } from '../api/client';
import { clockNear, DAY, dayAndClock } from '../time';
import { answered } from '../words';

/** How long it has until nothing is sent to it any more, or null if nobody is counting. */
export const timeLeft = ({ health }: Endpoint, now: number) =>
  health.disableAt === null ? null : Math.max(0, Date.parse(health.disableAt) - now);

/** Whether somebody has to do something today. */
export function isUrgent(endpoint: Endpoint, now: number): boolean {
  const left = timeLeft(endpoint, now);
  return left !== null && left < DAY;
}

/** The endpoint that the page should begin with, or null if all are fine. */
export function mostUrgent(endpoints: Endpoint[], now: number): Endpoint | null {
  const rank = (endpoint: Endpoint) => (isUrgent(endpoint, now) ? 0 : endpoint.state === 'DISABLED' ? 1 : 2);
  const left = (endpoint: Endpoint) => timeLeft(endpoint, now) ?? 0;
  return (
    endpoints
      .filter(({ state }) => state !== 'HEALTHY')
      .sort((a, b) => rank(a) - rank(b) || left(a) - left(b))[0] ?? null
  );
}

/** How an endpoint is doing and what happens next, in one or two sentences. */
export function stateSentence({ state, health }: Endpoint, now: number): string {
  const last = answered({ status: health.lastStatus, failure: health.lastFailure });
  const time = (at: string | null) => (at === null ? '' : clockNear(at, now));
  switch (state) {
    case 'HEALTHY':
      return health.lastSuccessAt
        ? `Healthy. The last delivery arrived at ${time(health.lastSuccessAt)}.`
        : 'Waiting for its first event.';
    case 'FAILING':
      return (
        `Nothing has succeeded since ${time(health.failingSince)}, and the last answer was ${last}. ` +
        'Deliveries are tried again on their schedule.'
      );
    case 'UNREACHABLE': {
      const isDue = health.nextProbeAt === null || Date.parse(health.nextProbeAt) <= now;
      const next = isDue ? 'which is due now' : `next at ${time(health.nextProbeAt)}`;
      return (
        `${last}, so its circuit has been open since ${time(health.heldSince)}. ` +
        `Held deliveries go out once a probe succeeds, ${next}.`
      );
    }
    case 'DISABLED':
      return health.disabledAt
        ? `Disabled since ${dayAndClock(health.disabledAt)}. Nothing is sent until somebody enables it.`
        : 'Disabled. Nothing is sent until somebody enables it.';
  }
}
