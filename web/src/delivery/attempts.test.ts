import { describe, expect, it } from 'vitest';
import type { Secret } from '../api/client';
import { attempt } from '../test/samples';
import { common, signers, stepsOf, triedFor } from './attempts';

const attempts = [
  attempt(1, '2026-12-13T23:58:12Z'),
  attempt(2, '2026-12-13T23:59:07Z'),
  attempt(3, '2026-12-14T04:20:15Z'),
  attempt(4, '2026-12-14T09:00:00Z', { replay: true, status: 200 }),
];

describe('the attempts', () => {
  const steps = stepsOf(attempts, '2026-12-13T23:58:12Z');

  it('have waits between them, except those that somebody asked for', () => {
    expect(steps.map(({ wait }) => wait)).toEqual(['Sent on arrival', '55 s', '4 h 21 min 8 s', 'Replayed']);
    expect(steps.map(({ shortWait }) => shortWait)).toEqual([
      'on arrival',
      'after 55 s',
      'after 4 h 21 min',
      'replayed',
    ]);
    expect(steps.map(({ part }) => part)).toEqual([null, 55 / 15_668, 1, null]);
  });

  it('name the day when it changes', () => {
    expect(steps.map(({ sent }) => sent)).toEqual(['23:58:12', '23:59:07', '14 Dec, 04:20:15', '09:00:00']);
  });

  it('took as long as the schedule did', () => {
    expect(triedFor(attempts)).toBe('Tried for 4 h 22 min');
    expect(triedFor(attempts.slice(0, 1))).toBe('Tried once');
  });

  it('that waited before the first one say so', () => {
    const [late] = stepsOf([attempt(1, '2026-12-14T10:00:00Z')], '2026-12-14T09:00:00Z');
    expect(late?.wait).toBe('1 h');
  });
});

it('finds a value that all share', () => {
  expect(common([500, 500])).toBe(500);
  expect(common([500, 503])).toBeUndefined();
});

describe('the secrets behind the signatures', () => {
  const secret = (id: string, createdAt: string): Secret => ({ id, hint: id, createdAt, expiresAt: null });
  const secrets = [secret('new', '2026-12-13T09:00:00Z'), secret('old', '2026-11-01T09:00:00Z')];

  it('are those that were there', () => {
    expect(signers(attempt(1, '2026-12-14T09:00:00Z'), 2, secrets)).toEqual(secrets);
    expect(signers(attempt(1, '2026-12-12T09:00:00Z'), 1, secrets)).toEqual([secrets[1]]);
  });

  it('are unknown if one has expired since', () => {
    expect(signers(attempt(1, '2026-12-12T09:00:00Z'), 2, secrets)).toBeNull();
  });
});
