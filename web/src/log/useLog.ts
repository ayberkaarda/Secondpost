import { keepPreviousData, useInfiniteQuery, useQuery } from '@tanstack/vue-query';
import { computed, type Ref, ref, watch } from 'vue';
import { fetchDeliveries, type LogFilter } from '../api/queries';

/** More than these are not counted. */
const NEW = 20;

/**
 * The delivery log, newest first. Rows change by themselves, but new ones wait until somebody asks for them, so that
 * nothing moves away under a finger.
 */
export function useLog(filter: Ref<LogFilter>, step: number) {
  /** The newest delivery that is shown. Undefined until something is. */
  const top = ref<string>();
  watch(filter, () => (top.value = undefined));

  const pages = useInfiniteQuery({
    queryKey: ['deliveries', 'log', filter],
    initialPageParam: '',
    queryFn: async ({ pageParam }) => {
      if (pageParam) return fetchDeliveries(filter.value, step, pageParam);
      // The page begins with this delivery, and the next larger text is this one with something behind it.
      const page = await fetchDeliveries(filter.value, step, top.value && `${top.value}0`);
      top.value ??= page.items[0]?.id;
      return page;
    },
    getNextPageParam: ({ next }) => next,
    placeholderData: keepPreviousData,
  });

  const newest = useQuery({
    queryKey: ['deliveries', 'new', filter],
    queryFn: () => fetchDeliveries(filter.value, NEW + 1),
    placeholderData: keepPreviousData,
  });

  return {
    ...pages,
    deliveries: computed(() => pages.data.value?.pages.flatMap(({ items }) => items) ?? []),
    fresh: computed(() => {
      const shown = top.value;
      if (shown === undefined || pages.isPlaceholderData.value) return '';
      const count = newest.data.value?.items.filter(({ id }) => id > shown).length ?? 0;
      return count > NEW ? `more than ${NEW}` : count > 0 ? String(count) : '';
    }),
    showFresh: async () => {
      top.value = undefined;
      await pages.refetch();
    },
  };
}
