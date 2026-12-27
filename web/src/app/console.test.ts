import { screen, waitFor, within } from '@testing-library/vue';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { key } from '../session';
import { activity, delivery, failing, hour, NOW } from '../test/samples';
import { type Answer, fakeService, openConsole } from '../test/service';

const me = (role: string) => ({
  body: { tenant: 'fennbrook-billing', keyId: 'key_1', keyName: 'admin', role },
});
const problem = (status: number, code: string, detail: string): Answer => ({
  status,
  body: { status, code, detail },
});

const day = activity({ failed: 72, retrying: 24 });
day.hours[23] = hour({ failed: 4 });

const calm = (role = 'ADMIN') => ({
  'GET /v1/me': me(role),
  'GET /v1/endpoints': { body: { items: [failing] } },
  'GET /v1/notifications': { body: { items: [] } },
  'GET /v1/activity': {
    body: {
      since: new Date(NOW - 86_400_000).toISOString(),
      until: new Date(NOW).toISOString(),
      endpoints: [day],
    },
  },
  'GET /v1/deliveries': { body: { items: [delivery()], next: null } },
});

beforeEach(() => {
  vi.spyOn(Date, 'now').mockReturnValue(NOW);
});

describe('signing in', () => {
  it('keeps a key only if the service knows it', async () => {
    const answers: Record<string, Answer> = { 'GET /v1/me': problem(401, 'unauthenticated', 'No.') };
    fakeService(answers);
    await openConsole('/', null);
    await userEvent.type(screen.getByLabelText('API key'), 'wrong{Enter}');
    expect(await screen.findByText('There is no such key, or it was revoked.')).toBeVisible();
    expect(key.value).toBeNull();

    Object.assign(answers, calm());
    await userEvent.clear(screen.getByLabelText('API key'));
    await userEvent.type(screen.getByLabelText('API key'), ' right {Enter}');
    expect(await screen.findByRole('heading', { level: 1, name: /^warehouse\.test/ })).toBeVisible();
    expect(sessionStorage.getItem('secondpost.key')).toBe('right');
  });

  it('is needed again when the key was revoked, and leads back', async () => {
    fakeService({ ...calm(), 'GET /v1/endpoints': problem(401, 'unauthenticated', 'No.') });
    const { router } = await openConsole('/endpoints/ep_warehouse');
    expect(await screen.findByText('The service does not accept this key any more.')).toBeVisible();
    expect(router.currentRoute.value.query['to']).toBe('/endpoints/ep_warehouse');
    expect(sessionStorage.getItem('secondpost.key')).toBeNull();
  });
});

describe('the overview', () => {
  it('counts down for an endpoint in trouble and says what is wrong', async () => {
    fakeService(calm());
    await openConsole();
    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: /^warehouse\.test will be disabled in 4 h 15 min$/,
      }),
    ).toBeVisible();
    expect(screen.getByText('column "currency" does not exist')).toBeVisible();
  });

  it('offers nothing to a key that may only read', async () => {
    fakeService(calm('READER'));
    await openConsole();
    await screen.findByRole('heading', { level: 1, name: /will be disabled/ });
    await waitFor(() => {
      expect(screen.getByText('fennbrook-billing')).toBeVisible();
    });
    expect(screen.queryByRole('button', { name: /Replay/ })).toBeNull();
  });

  it('says that the service is away', async () => {
    fakeService({ 'GET /v1/me': me('ADMIN') });
    await openConsole();
    expect(await screen.findByRole('heading', { name: 'The service does not answer' })).toBeVisible();
  });
});

describe('replaying a range', () => {
  const answers = () => ({
    ...calm(),
    'GET /v1/endpoints/ep_warehouse/replay': (url: URL) => ({
      body: { failed: url.searchParams.get('from') === '2026-12-14T00:00:00.000Z' ? 33 : 247 },
    }),
  });

  it('counts first and sends only after a confirmation', async () => {
    const calls = fakeService({
      ...answers(),
      'POST /v1/endpoints/ep_warehouse/replay': { status: 202, body: { replayed: 33, left: 0 } },
    });
    await openConsole();
    await userEvent.click(await screen.findByRole('button', { name: 'Replay a time range' }));
    const dialog = within(await screen.findByRole('dialog', { name: 'Replay 33 deliveries?' }));
    expect(calls).not.toContain('POST /v1/endpoints/ep_warehouse/replay');
    await userEvent.click(dialog.getByRole('button', { name: 'Replay 33 deliveries' }));
    await waitFor(() => {
      expect(screen.queryByRole('dialog')).toBeNull();
    });
    expect(calls.filter((call) => call.startsWith('POST'))).toHaveLength(1);
    expect(await screen.findByText(/^33 replays/)).toBeVisible();
  });

  it('shows why it was refused', async () => {
    fakeService({
      ...answers(),
      'POST /v1/endpoints/ep_warehouse/replay': problem(409, 'endpoint_disabled', 'Enable it first.'),
    });
    await openConsole();
    await userEvent.click(await screen.findByRole('button', { name: 'Replay a time range' }));
    const dialog = within(await screen.findByRole('dialog', { name: 'Replay 33 deliveries?' }));
    await userEvent.click(dialog.getByRole('button', { name: 'Replay 33 deliveries' }));
    expect(await dialog.findByText('Enable it first.')).toBeVisible();
  });

  it('says how long to wait after too many requests', async () => {
    fakeService({
      ...answers(),
      'POST /v1/endpoints/ep_warehouse/replay': { status: 429, body: {}, headers: { 'Retry-After': '3' } },
    });
    await openConsole();
    await userEvent.click(await screen.findByRole('button', { name: 'Replay a time range' }));
    const dialog = within(await screen.findByRole('dialog', { name: 'Replay 33 deliveries?' }));
    await userEvent.click(dialog.getByRole('button', { name: 'Replay 33 deliveries' }));
    expect(await dialog.findByText('Too many requests. Try again in 3 s.')).toBeVisible();
  });
});
