import { QueryClient, useQuery } from '@tanstack/vue-query';
import { computed, type MaybeRefOrGetter, toValue } from 'vue';
import { SECOND } from '../time';
import { answer, api, type Delivery } from './client';

/** How often everything on the screen is asked for again. Not while the tab is hidden. */
export const REFRESH = 5 * SECOND;

export const createQueryClient = () =>
  new QueryClient({
    // Whatever fails is asked for again with the next round, so nothing is tried several times at once.
    defaultOptions: { queries: { retry: false, refetchInterval: REFRESH, staleTime: SECOND } },
  });

/** What the key is good for. It does not change while it is used. */
export const useMe = () =>
  useQuery({
    queryKey: ['me'],
    queryFn: () => answer(api.GET('/v1/me')),
    staleTime: Infinity,
    refetchInterval: ({ state }) => (state.data ? false : REFRESH),
  });

/** The service checks this again. Here it only decides what is offered. */
export function useRole() {
  const { data } = useMe();
  return {
    isKnown: computed(() => data.value !== undefined),
    maySend: computed(() => data.value !== undefined && data.value.role !== 'READER'),
    isAdmin: computed(() => data.value?.role === 'ADMIN'),
  };
}

export const useEndpoints = () =>
  useQuery({
    queryKey: ['endpoints'],
    queryFn: async () => (await answer(api.GET('/v1/endpoints'))).items,
  });

/** What became of the deliveries of the last 24 hours. */
export const useActivity = () =>
  useQuery({ queryKey: ['activity'], queryFn: () => answer(api.GET('/v1/activity')) });

export const useNotifications = () =>
  useQuery({
    queryKey: ['notifications'],
    queryFn: async () => (await answer(api.GET('/v1/notifications'))).items,
  });

export const useSecrets = (endpoint: MaybeRefOrGetter<string | undefined>) =>
  useQuery({
    queryKey: ['secrets', endpoint],
    queryFn: async () =>
      (
        await answer(
          api.GET('/v1/endpoints/{id}/secrets', { params: { path: { id: toValue(endpoint) ?? '' } } }),
        )
      ).items,
    enabled: () => toValue(endpoint) !== undefined,
  });

export interface LogFilter {
  state?: Delivery['state'] | undefined;
  endpoint?: string | undefined;
}

/** A page of the delivery log, newest first. */
export const fetchDeliveries = (filter: LogFilter, limit: number, before?: string) =>
  answer(
    api.GET('/v1/deliveries', {
      params: {
        query: {
          limit,
          ...(filter.state && { state: filter.state }),
          ...(filter.endpoint && { endpoint: filter.endpoint }),
          ...(before && { before }),
        },
      },
    }),
  );

/** The newest delivery to an endpoint that ended in this state, or null. */
export const useNewest = (state: Delivery['state'], endpoint: MaybeRefOrGetter<string>) =>
  useQuery({
    queryKey: ['deliveries', 'newest', state, endpoint],
    queryFn: async () => (await fetchDeliveries({ state, endpoint: toValue(endpoint) }, 1)).items[0] ?? null,
  });

/** Whether it is with the service or on its way, so that an answer can come at any moment. */
export const isMoving = (state: Delivery['state']) => state === 'QUEUED' || state === 'SENDING';

/** One delivery with its attempts. While an answer can come at any moment it is asked for more often. */
export const useDelivery = (id: MaybeRefOrGetter<string | null>) =>
  useQuery({
    queryKey: ['deliveries', 'one', id],
    queryFn: () => answer(api.GET('/v1/deliveries/{id}', { params: { path: { id: toValue(id) ?? '' } } })),
    enabled: () => toValue(id) !== null,
    refetchInterval: ({ state: { data } }) => (data && isMoving(data.delivery.state) ? SECOND : REFRESH),
  });
