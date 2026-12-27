import { expect, type Page, test } from '@playwright/test';
import { expectSound, KEY, open, openEndpoint, openNewestFailure } from './console';

test('somebody signs in with a key and out again', async ({ page }) => {
  await page.goto('/endpoints/ep_00000000000000000000000000?x=1');
  await expect(page.getByRole('heading', { name: 'Sign in with an API key' })).toBeVisible();
  await expectSound(page);

  await page.getByRole('textbox', { name: 'API key' }).fill('not-a-key');
  await page.keyboard.press('Enter');
  await expect(page.getByText('There is no such key, or it was revoked.')).toBeVisible();
  await expectSound(page);

  await page.getByRole('textbox', { name: 'API key' }).fill(KEY);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page).toHaveURL('/endpoints/ep_00000000000000000000000000?x=1');
  await expect(page.getByRole('heading', { name: 'There is no such thing here' })).toBeVisible();
  await expect(page.getByText('fennbrook-billing')).toBeVisible();

  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('textbox', { name: 'API key' })).toBeVisible();
  expect(await page.evaluate(() => JSON.stringify([sessionStorage, localStorage]))).not.toContain(KEY);
  await page.goto('/');
  await expect(page.getByRole('textbox', { name: 'API key' })).toBeVisible();
});

test('the overview says what needs somebody', async ({ page }) => {
  await open(page);
  await expect(page.getByRole('heading', { level: 1 })).toContainText(
    /warehouse\.test\s+(will be disabled in|is failing)/,
  );
  await expect(page.getByRole('heading', { name: 'crm.example.com' })).toBeVisible();
  await expect(page.getByRole('slider', { name: /^Deliveries to ledger\.example\.com/ })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Replay newest failure' })).toBeEnabled();
  await expectSound(page);
});

test('the bars can be read with the keyboard', async ({ page }) => {
  await open(page);
  const bars = page.getByRole('slider').first();
  await bars.focus();
  await expect(bars).toHaveAttribute('aria-valuenow', '23');
  await page.keyboard.press('ArrowLeft');
  await expect(bars).toHaveAttribute('aria-valuenow', '22');
  await expect(bars).toHaveAttribute('aria-valuetext', /^\d\d:\d\d to \d\d:\d\d, /);
  await page.keyboard.press('Home');
  await expect(bars).toHaveAttribute('aria-valuenow', '0');
});

test('the log is filtered, goes on, and is still so after a visit to a delivery', async ({ page }) => {
  await open(page);
  const log = page.getByRole('region', { name: 'Delivery log' });
  const rows = log.getByRole('link', { name: /msg_/ });
  await log.getByRole('button', { name: /^Failed/ }).click();
  await expect(page).toHaveURL('/?state=FAILED');
  await expect(log.getByText('Delivered', { exact: true })).toHaveCount(0);
  const first = await rows.count();
  await log.getByRole('button', { name: /^Show \d+ more/ }).click();
  await expect(rows).toHaveCount(2 * first);

  await rows.first().click();
  await expect(page.getByRole('heading', { level: 1, name: /^Not delivered after/ })).toBeVisible();
  await page.goBack();
  await expect(log.getByRole('button', { name: /^Failed/ })).toHaveAttribute('aria-pressed', 'true');
});

test('a failed delivery shows its attempts, the answer and the headers', async ({ page }) => {
  await openNewestFailure(page);
  await expect(
    page.getByRole('heading', { level: 1, name: /^Not delivered after \d+ attempts$/ }),
  ).toBeVisible();
  await expect(page.getByText(/^Tried for 6 h/)).toBeVisible();
  await expect(page.locator('mark')).toContainText('ERROR: column');
  await expect(page.getByText('Webhook-Signature:')).toBeVisible();
  await expect(page.getByText(/One match is enough: the first uses the new secret whsec_/)).toBeVisible();
  await expectSound(page);
});

test('an endpoint shows its health, its secrets and its events', async ({ page }) => {
  await openEndpoint(page, 'ledger.example.com');
  await expect(page.getByText(/^Healthy\. The last delivery arrived at/)).toBeVisible();
  await expect(page.getByText(/^whsec_/)).toHaveCount(1);
  await expect(page.getByText('invoice.finalized').first()).toBeVisible();
  await expectSound(page);
});

test('a dialog keeps the focus, counts, and sends nothing when it is closed', async ({ page }) => {
  await open(page);
  let isSent = false;
  page.on('request', (request) => (isSent ||= request.method() === 'POST'));
  const button = page.getByRole('button', { name: 'Replay a time range' });
  await button.click();
  await expect(page.getByRole('heading', { name: /^Replay \d+ deliveries\?$/ })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Cancel', exact: true })).toBeFocused();
  await expectSound(page);
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(button).toBeFocused();
  expect(isSent).toBe(false);
});

test('an address that does not exist leads back', async ({ page }) => {
  await open(page, '/nowhere');
  await expect(page.getByRole('heading', { name: 'There is no such page' })).toBeVisible();
  await expectSound(page);
  await page.getByRole('link', { name: 'All endpoints and deliveries' }).click();
  await expect(page.getByRole('heading', { name: 'Delivery log' })).toBeVisible();
});

test('nothing moves while a page loads', async ({ page }) => {
  await page.addInitScript(() => {
    new PerformanceObserver((list) => {
      for (const entry of list.getEntries() as (PerformanceEntry & { value: number })[]) {
        document.documentElement.dataset['moved'] = String(
          Number(document.documentElement.dataset['moved'] ?? 0) + entry.value,
        );
      }
    }).observe({ type: 'layout-shift', buffered: true });
  });
  const moved = () => page.evaluate(() => Number(document.documentElement.dataset['moved'] ?? 0));
  await slowly(page);
  await open(page);
  await expect(page.getByRole('link', { name: /msg_/ }).first()).toBeVisible();
  // Also not when it is loaded again after some seconds.
  await page.waitForResponse((response) => response.url().includes('/v1/activity'));
  expect(await moved()).toBeLessThan(0.02);
});

/** Every answer takes a different time, as in a bad network. */
async function slowly(page: Page) {
  let calls = 0;
  await page.route('**/v1/**', async (route) => {
    const wait = 150 * (1 + (calls++ % 4));
    await new Promise((resolve) => setTimeout(resolve, wait));
    await route.continue();
  });
}

test('everything fits on the smallest phone', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 });
  await open(page);
  await expectSound(page);
  await page.getByRole('button', { name: 'Replay a time range' }).click();
  await expect(page.getByRole('heading', { name: /^Replay \d+ deliveries\?$/ })).toBeVisible();
  await expectSound(page);
  await openNewestFailure(page);
  await expectSound(page);
  await openEndpoint(page, 'crm.example.com');
  await expectSound(page);
});
