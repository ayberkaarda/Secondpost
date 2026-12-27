import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query';
import { computed, ref, watch } from 'vue';
import { answer, api, type Delivery, type Endpoint, NoAnswer } from '../api/client';
import { fetchDeliveries, isMoving, useDelivery } from '../api/queries';
import { clockNear, SECOND } from '../time';
import { now } from '../api/connection';
import { amount, answered, count, isSuccess, shortId, type SignName } from '../words';

/** What the dialog has sent. */
export interface RangeReplay {
  from: string;
  to: string;
  replayed: number;
  /** Failed deliveries in the range that were too many for one replay. */
  left: number;
  /** When the endpoint would have been disabled. */
  disableAt: string | null;
}

/** What became of a replay, in words. */
export interface News {
  sign: SignName;
  title: string;
  text: string;
}

const PAGE = 200;

/** Replays deliveries of one endpoint, and follows them until there is an answer. */
export function useReplay(endpoint: () => Pick<Endpoint, 'id' | 'health'> | undefined) {
  const client = useQueryClient();
  const latest = ref<'one' | 'range' | null>(null);

  // One delivery. A replay is one attempt, so it is done as soon as there is one more than before.
  const one = ref<(Pick<Delivery, 'id' | 'messageId' | 'attempts'> & { disableAt: string | null }) | null>(
    null,
  );
  /** No answer to the request arrived, so the delivery may be replayed all the same. */
  const isLost = ref(false);
  const send = useMutation({
    mutationFn: ({ id }: Delivery) =>
      answer(api.POST('/v1/deliveries/{id}/replay', { params: { path: { id } } })),
    onMutate: ({ id, messageId, attempts }) => {
      latest.value = 'one';
      // A second try after a lost answer still waits for what the first one may have caused.
      if (isLost.value && one.value?.id === id && !attempt.value) return;
      isLost.value = false;
      one.value = { id, messageId, attempts, disableAt: endpoint()?.health.disableAt ?? null };
    },
    onSuccess: ({ attempts }) => {
      isLost.value = false;
      if (one.value) one.value.attempts = attempts;
    },
    onError: (error) => {
      if (error instanceof NoAnswer) isLost.value = true;
    },
    onSettled: () => client.invalidateQueries(),
  });
  const { data: detail } = useDelivery(() => one.value?.id ?? null);
  const attempt = computed(() => {
    const last = detail.value?.attempts.at(-1);
    return one.value &&
      last &&
      last.number > one.value.attempts &&
      !isMoving(detail.value?.delivery.state ?? 'QUEUED')
      ? last
      : null;
  });

  const isOpen = computed(() => {
    const state = detail.value?.delivery.state;
    return state !== undefined && (isMoving(state) || state === 'HELD');
  });
  /** After a lost answer the delivery itself says whether the service has got the request. */
  const isRefused = computed(() => send.error.value !== null && !(isLost.value && isOpen.value));

  // A range. What is not open any more has arrived or failed again.
  const range = ref<RangeReplay | null>(null);
  const { data: progress } = useQuery({
    queryKey: ['replay', 'progress', range],
    enabled: () => range.value !== null,
    queryFn: async () => {
      const id = endpoint()?.id ?? '';
      const { from = '', to = '' } = range.value ?? {};
      const pages = await Promise.all(
        (['QUEUED', 'SENDING', 'HELD'] as const).map((state) =>
          fetchDeliveries({ state, endpoint: id }, PAGE),
        ),
      );
      const { failed } = await answer(
        api.GET('/v1/endpoints/{id}/replay', { params: { path: { id }, query: { from, to } } }),
      );
      const isInRange = ({ createdAt }: Delivery) =>
        Date.parse(createdAt) >= Date.parse(from) && Date.parse(createdAt) < Date.parse(to);
      return {
        open: pages.flatMap(({ items }) => items).filter(isInRange).length,
        // Too many to count, so nobody says how many have arrived.
        isMore: pages.some(({ next }) => next !== null),
        failed,
      };
    },
    refetchInterval: ({ state: { data } }) => (data && data.open === 0 && !data.isMore ? false : 2 * SECOND),
  });
  const result = computed(() => {
    if (!range.value || !progress.value) return null;
    const { replayed, left } = range.value;
    const { open, isMore } = progress.value;
    const failed = Math.max(0, progress.value.failed - left);
    return { replayed, open, isMore, failed, arrived: Math.max(0, replayed - open - failed) };
  });

  // What else the page says is some seconds old, and must not contradict the result.
  const isDone = computed(() =>
    latest.value === 'range' ? result.value?.open === 0 && !result.value.isMore : attempt.value !== null,
  );
  watch(
    isDone,
    (done) => done && client.invalidateQueries({ predicate: ({ queryKey }) => queryKey[0] !== 'replay' }),
  );

  const newsOfOne = (): News => {
    const name = one.value ? shortId(one.value.messageId) : 'The delivery';
    if (!attempt.value) {
      if (isRefused.value && isLost.value) {
        const text = `Nobody knows whether ${name} was replayed. If it was, the result appears here.`;
        return { sign: 'waiting', title: 'No answer arrived.', text };
      }
      if (isRefused.value) {
        return { sign: 'failed', title: 'Not replayed.', text: send.error.value?.message ?? '' };
      }
      return detail.value?.delivery.state === 'HELD'
        ? { sign: 'held', title: `${name} is held.`, text: 'It goes out once a probe succeeds.' }
        : { sign: 'waiting', title: `${name} is queued.`, text: 'The answer appears here.' };
    }
    const text = `${answered(attempt.value)} at ${clockNear(attempt.value.sentAt, now.value)}.`;
    return isSuccess(attempt.value.status)
      ? { sign: 'done', title: `${name} arrived.`, text }
      : { sign: 'failed', title: `${name} failed again.`, text };
  };

  const newsOfRange = ({ replayed }: RangeReplay): News => {
    const all = count(replayed, 'replay');
    if (!result.value || result.value.isMore) {
      return { sign: 'waiting', title: `${all} queued.`, text: 'The result appears here.' };
    }
    const { open, failed, arrived } = result.value;
    if (open > 0) {
      const text = `${amount(replayed - open)} answered so far.`;
      return { sign: 'waiting', title: `${all} queued.`, text };
    }
    const { lastStatus = null, lastFailure = null } = endpoint()?.health ?? {};
    const reason = `The last answer: ${answered({ status: lastStatus, failure: lastFailure })}.`;
    if (arrived === 0) return { sign: 'failed', title: `${all} failed again.`, text: reason };
    if (failed > 0) {
      const text = `${amount(failed)} failed again.`;
      return { sign: 'failed', title: `${amount(arrived)} of ${all} arrived.`, text };
    }
    return { sign: 'done', title: replayed === 1 ? 'The replay arrived.' : `All ${all} arrived.`, text: '' };
  };

  return {
    replayOne: (delivery: Delivery) => {
      if (!send.isPending.value) send.mutate(delivery);
    },
    followRange: (replay: RangeReplay) => {
      range.value = replay;
      latest.value = 'range';
    },
    /** Whether the single delivery has no answer yet. */
    isWaiting: computed(
      () => send.isPending.value || (one.value !== null && !attempt.value && !isRefused.value),
    ),
    /** Whether the latest replay was one of a single delivery. */
    isOne: computed(() => latest.value === 'one'),
    news: computed(() => {
      if (latest.value === 'range' && range.value) return newsOfRange(range.value);
      return latest.value === 'one' ? newsOfOne() : null;
    }),
    /** How many deliveries arrived because of the latest replay. */
    arrived: computed(() => {
      if (latest.value === 'range') return result.value?.arrived ?? 0;
      return isSuccess(attempt.value?.status) ? 1 : 0;
    }),
    /** When the endpoint would have been disabled without it. */
    disableAt: computed(() => (latest.value === 'range' ? range.value : one.value)?.disableAt ?? null),
  };
}
