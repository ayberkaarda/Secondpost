import { expect, it } from 'vitest';
import { NOW } from '../test/samples';
import { rangesUntil } from './ranges';

const labels = (now: number, since: string | null) => rangesUntil(now, since).map(({ label }) => label);

it('begins at midnight, a day ago, and when the trouble began', () => {
  expect(labels(NOW, '2026-12-11T18:47:09Z')).toEqual(['14 Dec 00:00', '13 Dec 14:32', '11 Dec 18:47']);
});

it('has the message that failed first, which was accepted a moment before', () => {
  expect(rangesUntil(NOW, '2026-12-11T18:47:00.050Z').at(-1)?.from).toBeLessThan(
    Date.parse('2026-12-11T18:47:00Z'),
  );
});

it('offers a week if there is no trouble, and nothing twice', () => {
  expect(labels(NOW, null)).toEqual(['14 Dec 00:00', '13 Dec 14:32', '7 Dec 14:32']);
  expect(labels(Date.parse('2026-12-14T00:00:30Z'), null)).toEqual([
    '14 Dec 00:00',
    '13 Dec 00:00',
    '7 Dec 00:00',
  ]);
});
