import { expect, it, vi } from 'vitest';
import { key, signIn, signOut } from '../session';
import { answer, api, NoAnswer, Refused } from './client';

const refusal = () => new Response('{"code":"unauthenticated"}', { status: 401 });

it('ends the session when its key is refused', async () => {
  signIn('mine');
  vi.stubGlobal('fetch', () => Promise.resolve(refusal()));
  await expect(answer(api.GET('/v1/me'))).rejects.toBeInstanceOf(Refused);
  expect(key.value).toBeNull();
});

it('does not end the next session because of an answer to an earlier key', async () => {
  signIn('earlier');
  let respond: (response: Response) => void = () => undefined;
  vi.stubGlobal('fetch', () => new Promise<Response>((resolve) => (respond = resolve)));
  const late = answer(api.GET('/v1/me'));
  await vi.waitFor(() => {
    expect(respond).toHaveLength(1);
  });
  signOut();
  signIn('next');
  respond(refusal());
  await expect(late).rejects.toBeInstanceOf(Refused);
  expect(key.value).toBe('next');
  expect(sessionStorage.getItem('secondpost.key')).toBe('next');
});

it.each([502, 504])('does not know what happened if there is a %i in between', async (status) => {
  vi.stubGlobal('fetch', () => Promise.resolve(new Response('Bad Gateway', { status })));
  await expect(answer(api.POST('/v1/messages', { body: { type: 'a', data: {} } }))).rejects.toBeInstanceOf(
    NoAnswer,
  );
});
