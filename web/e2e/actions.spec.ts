import { type APIRequestContext, expect, type Page, test } from '@playwright/test';
import type { Schemas } from '../src/api/client';
import { answer, call, expectSound, open, openEndpoint, openNewestFailure } from './console';

/** These need the history as it was written: a warehouse that is broken, and failures of yesterday and today. */
test.describe.configure({ mode: 'serial' });

/** What the service says about the delivery whose page is open. */
const stored = (request: APIRequestContext, page: Page) =>
  call<Schemas['DeliveryDetail']>(request, 'GET', `/v1${new URL(page.url()).pathname}`);

test('a replay fails as long as the endpoint is broken', async ({ page, request }) => {
  await answer(request, 'warehouse', 500);
  await openNewestFailure(page);
  const before = await stored(request, page);
  await page.getByRole('button', { name: 'Replay this delivery' }).click();
  await expect(page.getByText(/failed again\./)).toBeVisible({ timeout: 20_000 });
  await expect(page.getByRole('row', { name: /Replayed/ })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Replay it again' })).toBeEnabled();
  await expectSound(page);

  const { delivery, attempts } = await stored(request, page);
  expect(delivery).toMatchObject({ state: 'FAILED', attempts: before.delivery.attempts + 1 });
  expect(attempts.at(-1)).toMatchObject({ replay: true, status: 500 });
});

test('a range is counted, confirmed and arrives', async ({ page, request }) => {
  await answer(request, 'warehouse', 200);
  await open(page);
  await page.getByRole('button', { name: 'Replay a time range' }).click();
  const title = page.getByRole('heading', { name: /^Replay \d+ deliveries\?$/ });
  await expect(title).toBeVisible();
  const number = /\d+/.exec(await title.innerText())?.[0] ?? '';
  const sent = page.waitForRequest((one) => one.method() === 'POST');
  await page.getByRole('button', { name: `Replay ${number} deliveries` }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(
    page.getByRole('heading', { level: 1, name: 'warehouse.test is receiving again' }),
  ).toBeVisible({ timeout: 20_000 });
  await expect(page.getByText(`All ${number} replays arrived.`)).toBeVisible({ timeout: 20_000 });
  await expectSound(page);

  const { from, to } = (await sent).postDataJSON() as Schemas['RangeRequest'];
  const path = new URL((await sent).url()).pathname;
  const left = await call<Schemas['RangeCount']>(
    request,
    'GET',
    `${path}?${new URLSearchParams({ from, to }).toString()}`,
  );
  expect(left.failed).toBe(0);
});

async function openAnyFailure(page: Page) {
  await open(page, '/?state=FAILED');
  await page.getByRole('link', { name: /msg_/ }).first().click();
  await expect(page.getByRole('button', { name: 'Replay this delivery' })).toBeVisible();
}

test('one delivery is replayed and arrives', async ({ page, request }) => {
  await answer(request, 'warehouse', 200);
  await openAnyFailure(page);
  await page.getByRole('button', { name: 'Replay this delivery' }).click();
  await expect(page.getByText(/^msg_.* arrived\./)).toBeVisible({ timeout: 20_000 });
  await expect(page.getByRole('heading', { level: 1, name: /^Delivered after \d+ attempts$/ })).toBeVisible();
  await expectSound(page);
  expect((await stored(request, page)).delivery.state).toBe('DELIVERED');
});

test('a replay whose answer gets lost is found all the same', async ({ page, request }) => {
  await openAnyFailure(page);
  let sent = 0;
  await page.route('**/v1/deliveries/*/replay', async (route) => {
    sent++;
    await route.fetch();
    await route.abort();
  });
  await page.getByRole('button', { name: 'Replay this delivery' }).click();
  await expect(page.getByText(/^msg_.* arrived\./)).toBeVisible({ timeout: 20_000 });
  await expect(page.getByText('Not replayed.')).toHaveCount(0);
  expect(sent).toBe(1);
  expect((await stored(request, page)).attempts.filter(({ replay }) => replay)).toHaveLength(1);
});

test('a secret is rotated, shown once, and the old one goes on for a while', async ({ page, request }) => {
  // One of its own, because only one rotation may run.
  const { endpoint, secret } = await call<Schemas['CreatedEndpoint']>(request, 'POST', '/v1/endpoints', {
    url: 'http://receiver:8070/hooks/e2e-rotation',
    description: 'Made by a test',
    eventTypes: ['customer.created'],
  });
  try {
    await openEndpoint(page, 'receiver');
    await page.getByRole('button', { name: 'Rotate the secret' }).click();
    await expect(page.getByRole('heading', { name: 'Rotate the secret?' })).toBeVisible();
    await expect(page.getByLabel('For 24 hours')).toBeChecked();
    await expectSound(page);
    await page.getByRole('dialog').getByRole('button', { name: 'Rotate the secret' }).click();

    const shown = page.getByRole('dialog').getByText(/^whsec_/);
    await expect(shown).toBeVisible();
    const created = await shown.innerText();
    expect(created).not.toBe(secret);
    await expectSound(page);
    // It cannot be lost with one key.
    await page.keyboard.press('Escape');
    await expect(shown).toBeVisible();
    await page.getByRole('button', { name: 'I have stored it' }).click();

    await expect(page.getByText(created)).toHaveCount(0);
    await expect(page.getByText(/^whsec_/)).toHaveCount(2);
    await expect(page.getByText(/^Old, stops/)).toBeVisible();
    const { items } = await call<Schemas['SecretList']>(
      request,
      'GET',
      `/v1/endpoints/${endpoint.id}/secrets`,
    );
    expect(items).toHaveLength(2);
    // The hint leaves out the padding of base64.
    expect(created.replace(/=+$/, '').endsWith(items[0]?.hint ?? '?')).toBe(true);
    expect(items.map(({ expiresAt }) => expiresAt !== null)).toEqual([false, true]);
  } finally {
    await call(request, 'DELETE', `/v1/endpoints/${endpoint.id}`);
  }
});
