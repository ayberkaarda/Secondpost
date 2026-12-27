import { expect, it } from 'vitest';
import { nameOf } from './names';

it('is the host, or more if several endpoints share it', () => {
  const alone = 'https://warehouse.test/hooks';
  const shared = ['https://hooks.example.com/a', 'https://hooks.example.com:8443/b?x=1'];
  expect(nameOf(alone, [alone, ...shared])).toBe('warehouse.test');
  expect(shared.map((url) => nameOf(url, [alone, ...shared]))).toEqual([
    'hooks.example.com/a',
    'hooks.example.com:8443/b?x=1',
  ]);
  expect(nameOf('https://deleted.test/', [alone])).toBe('deleted.test');
});
