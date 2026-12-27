import type { EndpointActivity, HourActivity } from '../api/client';
import { DAY, HOUR, hourAndMinute, type Instant, midnight } from '../time';
import { amount, list } from '../words';

/** A delivery is never drawn larger than this, so that three of them do not look like a flood. */
const LARGEST_STEP = 1 / 8;
const LOWEST_PLOT = 24;
const GAP = 2;

export const total = ({ delivered, failed, cancelled, open }: HourActivity) =>
  delivered + failed + cancelled + open;

export const peak = (hours: HourActivity[]) => Math.max(0, ...hours.map(total));

export interface Scale {
  /** Pixels for one delivery, the same in all charts, so that they can be compared. */
  step: number;
  /** The height of each chart. */
  heights: Record<string, number>;
}

/**
 * Finds a scale for the charts of all endpoints.
 *
 * @param peaks the most deliveries in an hour, by endpoint
 * @param tallest how high the highest chart may be
 * @param held heights that must not change any more, because the page would jump
 */
export function scaleOf(peaks: Record<string, number>, tallest: number, held: Record<string, number>): Scale {
  const most = Math.max(1, ...Object.values(peaks));
  const wanted = Math.min(tallest * LARGEST_STEP, tallest / most);
  const heights = Object.fromEntries(
    Object.entries(peaks).map(([id, own]) => [
      id,
      held[id] ?? Math.max(LOWEST_PLOT, Math.ceil(own * wanted)),
    ]),
  );
  const step = Math.min(
    wanted,
    ...Object.entries(peaks).map(([id, own]) => (heights[id] ?? tallest) / Math.max(1, own)),
  );
  return { step, heights };
}

export type Kind = 'delivered' | 'failed' | 'cancelled' | 'open';

export interface Block {
  kind: Kind;
  height: number;
  /** The space below it. */
  gap: number;
}

/** What one hour looks like, from top to bottom. What is done lies below what is open. */
export function blocks(hour: HourActivity, step: number): Block[] {
  return (['delivered', 'failed', 'cancelled', 'open'] as const)
    .filter((kind) => hour[kind] > 0)
    .map((kind, place) => {
      const gap = place > 0 ? GAP : 0;
      return { kind, gap, height: Math.max(GAP, hour[kind] * step - gap) };
    })
    .reverse();
}

/**
 * Being sent takes a moment. While others are retrying, it counts as that: otherwise a number for one delivery comes and
 * goes with each attempt, and moves everything below it.
 */
export function waiting({ queued, sending, retrying }: EndpointActivity): {
  queued: number;
  retrying: number;
} {
  return retrying > 0 ? { queued, retrying: retrying + sending } : { queued: queued + sending, retrying };
}

/** What the open deliveries of an endpoint are waiting for, if it is the same for all. */
export function openWord(activity: EndpointActivity): string {
  const { queued, retrying } = waiting(activity);
  const words = [queued > 0 && 'queued', retrying > 0 && 'retrying', activity.held > 0 && 'held'];
  const real = words.filter((word) => word !== false);
  return real.length === 1 && real[0] ? real[0] : 'waiting';
}

/** 4 delivered and 1 held */
export function describe(hour: HourActivity, open: string): string {
  const numbers: [number, string][] = [
    [hour.delivered, 'delivered'],
    [hour.failed, 'failed'],
    [hour.cancelled, 'cancelled'],
    [hour.open, open],
  ];
  return list(numbers.filter(([n]) => n > 0).map(([n, word]) => `${amount(n)} ${word}`)) || 'none';
}

/** 13:32 to 14:32 */
export const span = ({ start }: HourActivity) =>
  `${hourAndMinute(start)} to ${hourAndMinute(Date.parse(start) + HOUR)}`;

/** Where the day changes, from 0 to 1. */
export const midnightAt = (since: Instant) => (midnight(since) + DAY - new Date(since).getTime()) / DAY;
