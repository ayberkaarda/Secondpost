import type { Attempt, Secret } from '../api/client';
import { clockNear, exactly, roughly, SECOND } from '../time';

export interface Step {
  attempt: Attempt;
  /** The time alone if the day is known from the line above. */
  sent: string;
  /** Why it was sent then. */
  wait: string;
  /** The same in a few words. */
  shortWait: string;
  /** From 0 to 1, compared with the longest wait. Null if the schedule did not wait. */
  part: number | null;
}

/** The attempts of a delivery with the waits between them. */
export function stepsOf(attempts: Attempt[], createdAt: string): Step[] {
  const waits = attempts.map(({ sentAt, replay }, index) => {
    const before = attempts[index - 1]?.sentAt ?? createdAt;
    const wait = Math.max(0, Date.parse(sentAt) - Date.parse(before));
    // Somebody asked for a replay, so its wait says nothing about the schedule.
    return replay || (index === 0 && wait < 5 * SECOND) ? null : wait;
  });
  const longest = Math.max(1, ...waits.map((wait) => wait ?? 0));
  return attempts.map((attempt, index) => {
    const wait = waits[index] ?? null;
    return {
      attempt,
      sent: clockNear(attempt.sentAt, attempts[index - 1]?.sentAt ?? createdAt),
      wait: attempt.replay ? 'Replayed' : wait === null ? 'Sent on arrival' : exactly(wait),
      shortWait: attempt.replay ? 'replayed' : wait === null ? 'on arrival' : `after ${roughly(wait)}`,
      part: wait === null ? null : wait / longest,
    };
  });
}

/** How long the schedule tried, without replays. */
export function triedFor(attempts: Attempt[]): string {
  const own = attempts.filter(({ replay }) => !replay);
  const [first, last] = [own[0], own.at(-1)];
  if (!first || !last || first === last) return 'Tried once';
  return `Tried for ${roughly(Date.parse(last.sentAt) - Date.parse(first.sentAt))}`;
}

/** The value if all have the same one. */
export function common<T>(values: T[]): T | undefined {
  return values.every((value) => value === values[0]) ? values[0] : undefined;
}

/**
 * The secrets behind the signatures of an attempt, in the same order. Null if that cannot be known any more, because one
 * of them has expired since.
 */
export function signers(attempt: Attempt, signatures: number, secrets: Secret[]): Secret[] | null {
  const known = secrets.filter(({ createdAt }) => Date.parse(createdAt) <= Date.parse(attempt.sentAt));
  return known.length === signatures ? known : null;
}

export const hint = (secret: Secret) => `whsec_••••${secret.hint}`;
