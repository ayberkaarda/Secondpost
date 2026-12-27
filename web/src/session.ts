import { computed, ref } from 'vue';

const NAME = 'secondpost.key';

const stored = ref(sessionStorage.getItem(NAME));

/** The API key of this tab, or null. The browser forgets it with the tab (docs/adr/0010). */
export const key = computed(() => stored.value);

/** Whether the service refused the key, so that nobody wonders why the page is gone. */
export const wasRefused = ref(false);

export function signIn(newKey: string) {
  sessionStorage.setItem(NAME, newKey);
  stored.value = newKey;
  wasRefused.value = false;
}

export function signOut(refused = false) {
  sessionStorage.removeItem(NAME);
  stored.value = null;
  wasRefused.value = refused;
}
