import { describe, expect, it } from 'vitest';
import {
  clockNear,
  DAY,
  dayAndClock,
  dayAndMinute,
  exactly,
  HOUR,
  midnight,
  MINUTE,
  roughly,
  SECOND,
} from './time';

describe('times', () => {
  it('are in UTC, whatever the computer says', () => {
    expect(dayAndClock('2026-12-11T18:47:09.812Z')).toBe('11 Dec, 18:47:09');
    expect(dayAndMinute('2026-01-01T00:05:00+02:00')).toBe('31 Dec 22:05');
    expect(new Date(midnight('2026-12-14T14:32:00Z')).toISOString()).toBe('2026-12-14T00:00:00.000Z');
  });

  it('have a day only if it is another one', () => {
    expect(clockNear('2026-12-14T00:00:00Z', '2026-12-14T23:59:59Z')).toBe('00:00:00');
    expect(clockNear('2026-12-13T23:59:59Z', '2026-12-14T00:00:00Z')).toBe('13 Dec, 23:59:59');
  });
});

describe('waits', () => {
  it.each([
    [0, '0 s'],
    [55 * SECOND, '55 s'],
    [3 * MINUTE + 21 * SECOND, '3 min 21 s'],
    [HOUR, '1 h'],
    [4 * HOUR + 21 * MINUTE + 8 * SECOND, '4 h 21 min 8 s'],
    [2 * DAY + 5 * SECOND, '2 d 5 s'],
  ])('%i ms are exactly %s', (millis, text) => {
    expect(exactly(millis)).toBe(text);
  });

  it.each([
    [55 * SECOND + 999, '55 s'],
    [59 * MINUTE + 59 * SECOND, '59 min'],
    [4 * HOUR + 15 * MINUTE + 9 * SECOND, '4 h 15 min'],
    [2 * DAY + 20 * HOUR + 59 * MINUTE, '2 d 20 h'],
    [-1, '0 s'],
  ])('%i ms are roughly %s', (millis, text) => {
    expect(roughly(millis)).toBe(text);
  });
});
