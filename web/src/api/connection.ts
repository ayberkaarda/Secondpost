import { ref } from 'vue';
import { SECOND } from '../time';

/** How far the clock of the service is ahead of this computer. Countdowns would be wrong without it. */
let ahead = 0;

const serverTime = () => Date.now() + ahead;

/** The time of the service, second by second. */
export const now = ref(serverTime());

/** When the service last answered, or null if it never did. */
export const answeredAt = ref<number | null>(null);

/** Why the last answer did not come, or null if it did. */
export const trouble = ref<string | null>(null);

export function startClock() {
  setInterval(() => (now.value = serverTime()), SECOND);
}

export function heard(response: Response) {
  const date = Date.parse(response.headers.get('Date') ?? '');
  if (!Number.isNaN(date)) {
    // The header has no fractions of a second, and the answer was on its way for a moment.
    ahead = Math.abs(date - Date.now()) > 2 * SECOND ? date - Date.now() : 0;
  }
  now.value = answeredAt.value = serverTime();
  trouble.value = null;
}
