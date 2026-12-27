import type { Attempt, Delivery, Endpoint, EndpointActivity, HourActivity } from '../api/client';
import { HOUR } from '../time';

/** 14 December 2026, 14:32 */
export const NOW = Date.parse('2026-12-14T14:32:00Z');

export function endpoint(given: Partial<Endpoint> = {}, health: Partial<Endpoint['health']> = {}): Endpoint {
  return {
    id: 'ep_warehouse',
    url: 'https://warehouse.test/inbound/payments',
    description: '',
    eventTypes: ['payment.succeeded'],
    createdAt: '2026-11-01T09:00:00Z',
    state: 'HEALTHY',
    health: {
      failingSince: null,
      disableAt: null,
      disabledAt: null,
      heldSince: null,
      nextProbeAt: null,
      lastSuccessAt: null,
      lastAttemptAt: null,
      lastStatus: null,
      lastFailure: null,
      lastExcerpt: null,
      ...health,
    },
    ...given,
  };
}

/** Answers 500 for almost three days. */
export const failing = endpoint(
  { state: 'FAILING' },
  {
    failingSince: '2026-12-11T18:47:09Z',
    disableAt: '2026-12-14T18:47:09Z',
    lastSuccessAt: '2026-12-11T18:40:00Z',
    lastAttemptAt: '2026-12-14T14:31:48Z',
    lastStatus: 500,
    lastExcerpt: '{"message":"ERROR: column \\"currency\\" does not exist","path":"/inb',
  },
);

export function delivery(given: Partial<Delivery> = {}): Delivery {
  return {
    id: 'dlv_01kd000000aaaaaaaaaaaaaaaa',
    messageId: 'msg_01kd000000bbbbbbbb5s1dk8qv',
    type: 'payment.succeeded',
    endpointId: 'ep_warehouse',
    url: 'https://warehouse.test/inbound/payments',
    state: 'FAILED',
    createdAt: '2026-12-14T07:58:12Z',
    nextAttemptAt: null,
    attempts: 7,
    lastAttemptAt: '2026-12-14T14:13:57Z',
    lastStatus: 500,
    lastFailure: null,
    ...given,
  };
}

export const attempt = (number: number, sentAt: string, given: Partial<Attempt> = {}): Attempt => ({
  number,
  replay: false,
  sentAt,
  millis: 43,
  status: 500,
  failure: null,
  excerpt: 'broken',
  bytes: 6,
  headers: {},
  ...given,
});

export const hour = (given: Partial<HourActivity> = {}): HourActivity => ({
  start: '2026-12-14T13:32:00Z',
  delivered: 0,
  failed: 0,
  cancelled: 0,
  open: 0,
  ...given,
});

export const activity = (given: Partial<EndpointActivity> = {}): EndpointActivity => ({
  endpointId: 'ep_warehouse',
  delivered: 0,
  failed: 0,
  cancelled: 0,
  queued: 0,
  sending: 0,
  retrying: 0,
  held: 0,
  nextAttemptAt: null,
  hours: Array.from({ length: 24 }, (_, index) =>
    hour({ start: new Date(NOW - (24 - index) * HOUR).toISOString() }),
  ),
  ...given,
});
