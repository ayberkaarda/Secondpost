import { describe, expect, it } from 'vitest';
import { activity, hour } from '../test/samples';
import { blocks, describe as say, midnightAt, openWord, peak, scaleOf, span, waiting } from './histogram';

describe('the scale', () => {
  it('is the same for all charts, and each is as high as it needs to be', () => {
    expect(scaleOf({ a: 5, b: 8, c: 0 }, 80, {})).toEqual({ step: 10, heights: { a: 50, b: 80, c: 24 } });
  });

  it('does not make a few deliveries look like many', () => {
    expect(scaleOf({ a: 2 }, 80, {})).toEqual({ step: 10, heights: { a: 24 } });
  });

  it('fits thousands', () => {
    const { step, heights } = scaleOf({ a: 4000, b: 1000 }, 80, {});
    expect(step * 4000).toBeCloseTo(80);
    expect(heights).toEqual({ a: 80, b: 24 });
  });

  it('shrinks the bars and not the chart when more comes', () => {
    const { step, heights } = scaleOf({ a: 10, b: 8 }, 80, { a: 50, b: 80 });
    expect(heights).toEqual({ a: 50, b: 80 });
    expect(step).toBe(5);
  });
});

describe('an hour', () => {
  it('has what is open on top of what is done', () => {
    expect(blocks(hour({ failed: 2, open: 1 }), 10)).toEqual([
      { kind: 'open', height: 8, gap: 2 },
      { kind: 'failed', height: 20, gap: 0 },
    ]);
  });

  it('shows one delivery among thousands', () => {
    expect(blocks(hour({ delivered: 4000, failed: 1 }), 0.02)[0]).toEqual({
      kind: 'failed',
      height: 2,
      gap: 2,
    });
  });

  it('is described in words', () => {
    expect(say(hour({ failed: 2, open: 1 }), 'retrying')).toBe('2 failed and 1 retrying');
    expect(say(hour(), 'retrying')).toBe('none');
    expect(span(hour())).toBe('13:32 to 14:32');
    expect(peak([hour({ failed: 2, open: 1 }), hour({ delivered: 2 })])).toBe(3);
  });
});

it('names what open deliveries wait for only if all wait for the same', () => {
  expect(openWord(activity({ held: 3 }))).toBe('held');
  expect(openWord(activity({ queued: 1, sending: 1 }))).toBe('queued');
  // Not another word for the moment in which one of them is sent.
  expect(openWord(activity({ retrying: 23, sending: 1 }))).toBe('retrying');
  expect(waiting(activity({ retrying: 23, sending: 1 }))).toEqual({ queued: 0, retrying: 24 });
  expect(openWord(activity({ held: 3, retrying: 1 }))).toBe('waiting');
});

it('finds midnight', () => {
  expect(midnightAt('2026-12-13T14:32:00Z')).toBeCloseTo(0.3944, 3);
  expect(midnightAt('2026-12-13T06:00:00Z')).toBe(0.75);
});
