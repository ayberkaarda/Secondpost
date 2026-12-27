import { describe, expect, it } from 'vitest';
import { endpoint, failing, NOW } from '../test/samples';
import { isUrgent, mostUrgent, stateSentence } from './trouble';

const silent = endpoint(
  { id: 'ep_crm', state: 'UNREACHABLE' },
  {
    failingSince: '2026-12-14T13:27:00Z',
    disableAt: '2026-12-17T13:27:00Z',
    heldSince: '2026-12-14T13:39:56Z',
    nextProbeAt: '2026-12-14T14:40:41Z',
    lastFailure: 'TIMEOUT',
  },
);
const disabled = endpoint({ id: 'ep_shop', state: 'DISABLED' }, { disabledAt: '2026-12-13T18:47:09Z' });
const healthy = endpoint({ id: 'ep_ledger' }, { lastSuccessAt: '2026-12-14T14:31:48Z' });

describe('the page begins with', () => {
  it('what will be disabled today, then what is disabled, then any other trouble', () => {
    expect(mostUrgent([healthy, silent, disabled, failing], NOW)).toBe(failing);
    expect(mostUrgent([healthy, silent, disabled], NOW)).toBe(disabled);
    expect(mostUrgent([healthy, silent], NOW)).toBe(silent);
    expect(mostUrgent([healthy], NOW)).toBeNull();
  });

  it('a countdown only on the last day', () => {
    expect(isUrgent(failing, NOW)).toBe(true);
    expect(isUrgent(silent, NOW)).toBe(false);
    expect(isUrgent(disabled, NOW)).toBe(false);
  });
});

describe('a state in a sentence', () => {
  it.each([
    [healthy, 'Healthy. The last delivery arrived at 14:31:48.'],
    [endpoint(), 'Waiting for its first event.'],
    [
      failing,
      'Nothing has succeeded since 11 Dec, 18:47:09, and the last answer was 500. Deliveries are tried again on their schedule.',
    ],
    [
      silent,
      'No answer in time, so its circuit has been open since 13:39:56. Held deliveries go out once a probe succeeds, next at 14:40:41.',
    ],
    [disabled, 'Disabled since 13 Dec, 18:47:09. Nothing is sent until somebody enables it.'],
  ])('%#', (given, sentence) => {
    expect(stateSentence(given, NOW)).toBe(sentence);
  });

  it('does not promise a probe in the past', () => {
    expect(stateSentence(silent, NOW + 600_000)).toMatch(/which is due now\.$/);
  });
});
