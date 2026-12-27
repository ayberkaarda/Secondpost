import { DAY, dayAndMinute, midnight, startOfMinute } from '../time';

export interface Range {
  /** When the first delivery was created, in milliseconds. */
  from: number;
  label: string;
}

/**
 * From when on failed deliveries can be replayed, the shortest range first: since midnight, for a day, and since the
 * trouble began.
 */
export function rangesUntil(now: number, failingSince: string | null): Range[] {
  // What failed first was created a moment before it failed.
  const begin = failingSince === null ? now - 7 * DAY : Date.parse(failingSince) - 1000;
  const starts = [midnight(now), now - DAY, begin].map(startOfMinute);
  return [...new Set(starts)].sort((a, b) => b - a).map((from) => ({ from, label: dayAndMinute(from) }));
}
