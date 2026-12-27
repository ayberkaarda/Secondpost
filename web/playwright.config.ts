import { defineConfig, devices } from '@playwright/test';

const ACTIONS = 'actions.spec.ts';
const WIDE = { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } };

/** The tests run against a complete stack with the sample data and its history. */
export default defineConfig({
  testDir: 'e2e',
  // All tests share the tenant of the demo.
  workers: 1,
  forbidOnly: !!process.env['CI'],
  reporter: process.env['CI'] ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: { baseURL: process.env['CONSOLE_URL'] ?? 'http://localhost:3000', trace: 'retain-on-failure' },
  projects: [
    {
      name: 'phone',
      testIgnore: ACTIONS,
      use: { ...devices['Pixel 7'], viewport: { width: 390, height: 844 } },
    },
    { name: 'desktop', testIgnore: ACTIONS, use: WIDE },
    // Last, because it repairs what is broken in the history.
    { name: 'actions', testMatch: ACTIONS, use: WIDE },
  ],
});
