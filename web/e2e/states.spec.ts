import { expect, test } from '@playwright/test';
import type { Schemas } from '../src/api/client';
import { call, expectSound, open, patch } from './console';

test('a key that may only read is offered nothing else', async ({ page, request }) => {
  const { secret, id } = await call<Schemas['CreatedKey']>(request, 'POST', '/v1/keys', {
    name: 'e2e reader',
    role: 'READER',
  });
  try {
    await open(page, '/', secret);
    await expect(page.getByRole('link', { name: 'See the newest failure' })).toBeVisible();
    await expect(page.getByRole('button', { name: /Replay/ })).toHaveCount(0);
    await page.getByRole('link', { name: 'warehouse.test', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Events it gets' })).toBeVisible();
    await expect(page.getByRole('button', { name: /Replay|Rotate/ })).toHaveCount(0);
    await expectSound(page);
  } finally {
    await call(request, 'DELETE', `/v1/keys/${id}`);
  }
  const headers = { Authorization: `Bearer ${secret}` };
  expect((await request.get('/v1/me', { headers })).status()).toBe(401);
  // It is asked again after some seconds, and then it is over.
  await expect(page.getByText('The service does not accept this key any more.')).toBeVisible({
    timeout: 15_000,
  });
});

test('a disabled endpoint can be enabled', async ({ page }) => {
  await patch<Schemas['EndpointList']>(page, '/v1/endpoints', ({ items }) => ({
    items: items.map((endpoint) => ({
      ...endpoint,
      state: endpoint.url.includes('warehouse') ? 'DISABLED' : 'HEALTHY',
      health: { ...endpoint.health, disableAt: null, disabledAt: new Date().toISOString() },
    })),
  }));
  let enabled = '';
  await page.route('**/enable', async (route) => {
    enabled = route.request().method();
    await route.fulfill({ status: 409, json: { code: 'not_disabled', detail: 'It is not disabled.' } });
  });
  await open(page);
  await expect(page.getByRole('heading', { level: 1, name: 'warehouse.test is disabled' })).toBeVisible();
  await expect(page.getByRole('button', { name: /Replay/ })).toHaveCount(0);
  await expectSound(page);
  await page.getByRole('button', { name: 'Enable the endpoint' }).click();
  await expect(page.getByText('It is not disabled.')).toBeVisible();
  expect(enabled).toBe('POST');
});

test('a tenant without deliveries sees what to do', async ({ page }) => {
  await patch<Schemas['EndpointList']>(page, '/v1/endpoints', ({ items }) => ({
    items: items.map((endpoint) => ({
      ...endpoint,
      state: 'HEALTHY',
      health: { ...endpoint.health, lastAttemptAt: null },
    })),
  }));
  await patch<Schemas['DayActivity']>(page, '/v1/activity', (day) => ({ ...day, endpoints: [] }));
  await open(page);
  await expect(page.getByRole('heading', { name: 'No deliveries yet' })).toBeVisible();
  await expect(page.getByText('Waiting for its first event')).toHaveCount(3);
  await expectSound(page);
});

test('the service goes away and comes back', async ({ page }) => {
  await page.route('**/v1/**', (route) => route.abort());
  await open(page);
  await expect(page.getByRole('heading', { name: 'The service does not answer' })).toBeVisible();
  await expectSound(page);
  await page.unroute('**/v1/**');
  await page.getByRole('button', { name: 'Try again' }).click();
  await expect(page.getByRole('heading', { name: 'Delivery log' })).toBeVisible();

  // What is there stays, and the header says how old it is.
  await page.route('**/v1/**', (route) => route.fulfill({ status: 502, body: 'Bad Gateway' }));
  await expect(page.getByText('The service does not answer.')).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole('heading', { name: 'Delivery log' })).toBeVisible();
  await expectSound(page);
});
