import type { DeliveryState, Endpoint } from './api/client';
import { exactly, roughly, SECOND } from './time';

/** 1 delivery, 1,200 deliveries */
export const count = (number: number, one: string, many = `${one}s`) =>
  `${amount(number)} ${number === 1 ? one : many}`;

export const amount = (number: number) => number.toLocaleString('en-US');

/** 2 failed, 3 retrying and 1 held */
export const list = (words: string[]) =>
  words.length < 2 ? words.join('') : `${words.slice(0, -1).join(', ')} and ${words.at(-1) ?? ''}`;

const FAILURES: Record<string, string> = {
  FORBIDDEN_ADDRESS: 'Address not allowed',
  UNKNOWN_HOST: 'Host not found',
  CONNECTION_FAILED: 'No connection',
  TLS_FAILED: 'TLS failed',
  TIMEOUT: 'No answer in time',
  BROKEN_ANSWER: 'Broken answer',
};

interface Answered {
  status?: number | null;
  failure?: string | null;
  millis?: number | undefined;
}

/** 500 in 41 ms, or what went wrong instead of an answer. */
export function answered({ status, failure, millis }: Answered): string {
  if (status) return millis === undefined ? String(status) : `${status} in ${took(millis)}`;
  if (failure === 'TIMEOUT' && millis !== undefined) return `No answer in ${roughly(millis)}`;
  return FAILURES[failure ?? ''] ?? 'No answer';
}

const took = (millis: number) =>
  millis < SECOND
    ? `${millis} ms`
    : millis < 10 * SECOND
      ? `${(millis / SECOND).toFixed(1)} s`
      : exactly(millis);

export const isSuccess = (status?: number | null) => !!status && status >= 200 && status < 300;

export type SignName = 'done' | 'failed' | 'retry' | 'held' | 'waiting';

export const STATES: Record<DeliveryState, { word: string; sign: SignName }> = {
  DELIVERED: { word: 'Delivered', sign: 'done' },
  FAILED: { word: 'Failed', sign: 'failed' },
  RETRYING: { word: 'Retrying', sign: 'retry' },
  HELD: { word: 'Held', sign: 'held' },
  QUEUED: { word: 'Queued', sign: 'waiting' },
  SENDING: { word: 'Sending', sign: 'waiting' },
  CANCELLED: { word: 'Cancelled', sign: 'failed' },
};

export const ENDPOINT_SIGNS: Record<Endpoint['state'], SignName> = {
  HEALTHY: 'done',
  FAILING: 'failed',
  UNREACHABLE: 'held',
  DISABLED: 'failed',
};

/** The end of an ID is enough to recognize it. The beginning is only the time. */
export const shortId = (id: string) => id.replace(/^([a-z]+_).+(.{8})$/, '$1…$2');
