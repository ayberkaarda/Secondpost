import { describe, expect, it } from 'vitest';
import { answered, count, list, shortId } from './words';

it('counts', () => {
  expect(count(1, 'delivery', 'deliveries')).toBe('1 delivery');
  expect(count(12_345, 'attempt')).toBe('12,345 attempts');
  expect(list(['1 failed', '2 retrying', '3 held'])).toBe('1 failed, 2 retrying and 3 held');
});

describe('an answer', () => {
  it('is a status and how long it took', () => {
    expect(answered({ status: 500, millis: 41 })).toBe('500 in 41 ms');
    expect(answered({ status: 200, millis: 1530 })).toBe('200 in 1.5 s');
    expect(answered({ status: 200 })).toBe('200');
  });

  it('that did not come has a reason', () => {
    expect(answered({ status: null, failure: 'TIMEOUT', millis: 15_004 })).toBe('No answer in 15 s');
    expect(answered({ status: null, failure: 'UNKNOWN_HOST', millis: 3 })).toBe('Host not found');
    expect(answered({ status: null, failure: 'SOMETHING_NEW' })).toBe('No answer');
  });
});

it('shortens an ID to its end', () => {
  expect(shortId('msg_01kd000000bbbbbbbb5s1dk8qv')).toBe('msg_…5s1dk8qv');
});
