import { describe, expect, it } from 'vitest';
import { findMessage } from './excerpt';

describe('the message of an answer', () => {
  it('is found in JSON that is cut off', () => {
    const text =
      '{"status":500,"error":"Internal Server Error","message":"ERROR: column \\"currency\\" is missing","tr';
    const found = findMessage(text);
    expect(found?.message).toBe('column "currency" is missing');
    expect(found?.marked).toBe('ERROR: column \\"currency\\" is missing');
    expect(`${found?.before ?? ''}${found?.marked ?? ''}${found?.after ?? ''}`).toBe(text);
  });

  it('is the first line of a text', () => {
    expect(findMessage('\n  Out of paper \nCall somebody')?.message).toBe('Out of paper');
  });

  it('is cut if it is long, but marked as a whole', () => {
    const found = findMessage('x'.repeat(512));
    expect(found?.message).toBe(`${'x'.repeat(200)}…`);
    expect(found?.marked).toHaveLength(512);
  });

  it('is nothing in a page for browsers, in other JSON and in an empty answer', () => {
    expect(findMessage('<html><body>502</body></html>')).toBeNull();
    expect(findMessage('{"ok":false}')).toBeNull();
    expect(findMessage('')).toBeNull();
  });
});
