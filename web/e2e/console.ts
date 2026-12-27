import AxeBuilder from '@axe-core/playwright';
import { type APIRequestContext, expect, type Page } from '@playwright/test';

export const KEY = process.env['SECONDPOST_ADMIN_KEY'] ?? 'demo-admin-key-change-me-0123456789';
const RECEIVER = process.env['RECEIVER_URL'] ?? 'http://localhost:8070';
const asAdmin = { Authorization: `Bearer ${KEY}` };

/** Opens a page for somebody who has signed in, and waits until it is there. */
export async function open(page: Page, path = '/', key = KEY) {
  await page.addInitScript((value) => {
    sessionStorage.setItem('secondpost.key', value);
  }, key);
  await page.goto(path);
  await expect(page.getByRole('main').locator('[aria-busy=true]')).toHaveCount(0);
}

export async function openEndpoint(page: Page, name: string) {
  await open(page);
  await page.getByRole('link', { name, exact: true }).click();
  await expect(page.getByRole('heading', { level: 1, name, exact: true })).toBeVisible();
  await expect(page.getByText('In use since').first()).toBeVisible();
}

export async function openNewestFailure(page: Page) {
  await open(page);
  await page.getByRole('link', { name: 'See the newest failure' }).click();
  await expect(page.getByRole('heading', { name: 'How the receiver checks it' })).toBeVisible();
}

/** What the receiver says from now on to requests for one of its endpoints. */
export async function answer(request: APIRequestContext, endpoint: string, status: number) {
  const url = `${RECEIVER}/hooks/${endpoint}/answer?status=${status}`;
  const headers = { 'Content-Type': 'text/plain' };
  expect((await request.put(url, { data: 'ERROR: out of paper', headers })).ok()).toBe(true);
}

export async function call<T>(request: APIRequestContext, method: string, path: string, data?: object) {
  const response = await request.fetch(path, { method, headers: asAdmin, data });
  expect(response.ok(), `${method} ${path}: ${response.status()}`).toBe(true);
  return (response.status() === 204 ? undefined : await response.json()) as T;
}

/** Changes what the service answers to GET, for states that would take days. */
export async function patch<T>(page: Page, path: string, change: (body: T) => T) {
  await page.route(
    (url) => url.pathname === path,
    async (route) => {
      const response = await route.fetch();
      await route.fulfill({ response, json: change((await response.json()) as T) });
    },
  );
}

/** No violations, nothing to scroll sideways, and on a phone everything is large enough for a finger. */
export async function expectSound(page: Page) {
  // Colours are measured, so nothing may be half there.
  await page.evaluate(() => Promise.all(document.getAnimations().map(({ finished }) => finished)));
  const { violations } = await new AxeBuilder({ page }).analyze();
  expect(violations.map(({ id, nodes }) => `${id}: ${nodes.map(({ html }) => html).join('\n')}`)).toEqual([]);

  const { width } = page.viewportSize() ?? { width: 0 };
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);

  if (width <= 640) expect(await page.evaluate(smallTargets)).toEqual([]);
}

/** Buttons and links that are lower than 44 px, together with what reaches over their edge. */
function smallTargets() {
  return [...document.querySelectorAll('button, a, input, label:has(input)')]
    .filter((element) => {
      const { width, height } = element.getBoundingClientRect();
      if (width <= 1 || height <= 1 || element.closest('.hidden')) return false;
      // A link in a sentence may be as high as its line, and a button in a label counts with it.
      if (element.tagName === 'A' && element.closest('p, h1, dd, .said')) return false;
      if (element.tagName === 'INPUT' && element.closest('label')) return false;
      const after = getComputedStyle(element, '::after');
      const reach =
        after.content !== 'none' && after.position === 'absolute'
          ? parseFloat(after.top) + parseFloat(after.bottom)
          : 0;
      return height - reach < 43.5;
    })
    .map((element) => element.outerHTML.slice(0, 120));
}
