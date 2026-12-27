import { VueQueryPlugin } from '@tanstack/vue-query';
import { render } from '@testing-library/vue';
import { vi } from 'vitest';
import { createQueryClient } from '../api/queries';
import App from '../app/App.vue';
import { createConsoleRouter } from '../app/router';
import { signIn, signOut } from '../session';

export type Answer = { status?: number; body?: unknown; headers?: Record<string, string> } | 'away';

/** Stands for the service. Answers by method and path, and remembers what was asked. */
export function fakeService(answers: Record<string, Answer | ((url: URL) => Answer)>) {
  const calls: string[] = [];
  vi.stubGlobal('fetch', (request: Request) => {
    const url = new URL(request.url);
    const what = `${request.method} ${url.pathname}`;
    calls.push(what);
    const found = answers[what];
    const answer = typeof found === 'function' ? found(url) : found;
    if (answer === undefined || answer === 'away') return Promise.reject(new TypeError('Failed to fetch'));
    const { status = 200, body, headers } = answer;
    return Promise.resolve(
      new Response(JSON.stringify(body), {
        status,
        headers: { 'Content-Type': 'application/json', ...headers },
      }),
    );
  });
  return calls;
}

/** Opens the console, as somebody who has signed in or not. */
export async function openConsole(path = '/', key: string | null = 'key') {
  if (key === null) signOut();
  else signIn(key);
  window.history.replaceState(null, '', path);
  const router = createConsoleRouter();
  const queryClient = createQueryClient();
  const view = render(App, { global: { plugins: [router, [VueQueryPlugin, { queryClient }]] } });
  await router.isReady();
  return { ...view, router };
}
