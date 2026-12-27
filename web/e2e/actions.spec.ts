import { expect, test } from '@playwright/test';
import type { Schemas } from '../src/api/client';
import { answer, call, expectSound, open, openEndpoint, openNewestFailure } from './console';

/** These need the history as it was written: a warehouse that is broken, and failures of yesterday and today. */
test.describe.configure({ mode: 'serial' });

test('a replay fails as long as the endpoint is broken', async ({ page, request }) => {
  await answer(request, 'warehouse', 500);
  await openNewestFailure(page);
  await page.getByRole('button', { name: 'Replay this delivery' }).click();
  await expect(page.getByText(/failed again\./)).toBeVisible({ timeout: 20_000 });
  await expect(page.getByRole('row', { name: /Replayed/ })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Replay it again' })).toBeEnabled();
  await expectSound(page);
});

test('a range is counted, confirmed and arrives', async ({ page, request }) => {
  await answer(request, 'warehouse', 200);
  await open(page);
  await page.getByRole('button', { name: 'Replay a time range' }).click();
  const title = page.getByRole('heading', { name: /^Replay \d+ deliveries\?$/ });
  await expect(title).toBeVisible();
  const number = /\d+/.exec(await title.innerText())?.[0] ?? '';
  await page.getByRole('button', { name: `Replay ${number} deliveries` }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(
    page.getByRole('heading', { level: 1, name: 'warehouse.test is receiving again' }),
  ).toBeVisible({
    timeout: 20_000,
  });
  await expect(page.getByText(`All ${number} replays arrived.`)).toBeVisible({ timeout: 20_000 });
  await expectSound(page);
});

test('one delivery is replayed and arrives', async ({ page, request }) => {
  await answer(request, 'warehouse', 200);
  await open(page, '/?state=FAILED');
  await page.getByRole('link', { name: /msg_/ }).first().click();
  await page.getByRole('button', { name: 'Replay this delivery' }).click();
  await expect(page.getByText(/^msg_.* arrived\./)).toBeVisible({ timeout: 20_000 });
  await expect(page.getByRole('heading', { level: 1, name: /^Delivered after \d+ attempts$/ })).toBeVisible();
  await expectSound(page);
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
  } finally {
    await call(request, 'DELETE', `/v1/endpoints/${endpoint.id}`);
  }
});
