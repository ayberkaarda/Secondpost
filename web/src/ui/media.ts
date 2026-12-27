import { onScopeDispose, readonly, ref } from 'vue';

function useMedia(query: string) {
  const media = window.matchMedia(query);
  const matches = ref(media.matches);
  const update = () => (matches.value = media.matches);
  media.addEventListener('change', update);
  onScopeDispose(() => {
    media.removeEventListener('change', update);
  });
  return readonly(matches);
}

export const useIsPhone = () => useMedia('(max-width: 640px)');

/** Too narrow for the table of the delivery log. */
export const useIsNarrow = () => useMedia('(max-width: 1100px)');
