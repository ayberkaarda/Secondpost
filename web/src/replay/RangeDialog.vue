<script setup lang="ts">
import { useMutation, useQueries, useQueryClient } from '@tanstack/vue-query';
import { computed, ref, useTemplateRef } from 'vue';
import { answer, api, type Endpoint, NoAnswer } from '../api/client';
import { now } from '../api/connection';
import { clockNear } from '../time';
import Choices from '../ui/Choices.vue';
import Modal from '../ui/Modal.vue';
import Said from '../ui/Said.vue';
import { amount, answered, count } from '../words';
import { rangesUntil } from './ranges';
import type { RangeReplay } from './useReplay';

/** Says how many deliveries go out again before it sends anything. */
const { endpoint, name } = defineProps<{ endpoint: Endpoint; name: string }>();
const emit = defineEmits<{ close: []; replayed: [replay: RangeReplay] }>();

/** What a service replays with one request. */
const MOST = 10_000;

// Nothing moves while the dialog is open, so what is counted is what is replayed.
const until = now.value;
const to = new Date(until).toISOString();
const ranges = rangesUntil(until, endpoint.health.failingSince);
const instant = (from: number) => new Date(from).toISOString();

const counts = useQueries({
    queries: ranges.map(({ from }) => ({
        queryKey: ['replay', 'count', endpoint.id, from, until],
        queryFn: async () =>
            (
                await answer(
                    api.GET('/v1/endpoints/{id}/replay', {
                        params: { path: { id: endpoint.id }, query: { from: instant(from), to } },
                    }),
                )
            ).failed,
    })),
});

const chosenByHand = ref<string>();
const chosen = computed({
    get: () => {
        const first = counts.value.findIndex(({ data }) => data !== 0);
        return chosenByHand.value ?? String(Math.max(0, first));
    },
    set: (value) => (chosenByHand.value = value),
});
const range = computed(() => ranges[Number(chosen.value)]);
const failed = computed(() => counts.value[Number(chosen.value)]?.data);
const problem = computed(() => counts.value.find(({ error }) => error)?.error ?? replay.error.value);

const choices = computed(() =>
    ranges.map(({ label }, index) => {
        const known = counts.value[index]?.data;
        return {
            value: String(index),
            label,
            note: known === undefined ? '…' : amount(known),
            disabled: known === 0,
        };
    }),
);

const title = computed(() => {
    if (failed.value === undefined) return 'Replay a time range';
    return failed.value === 0
        ? 'Nothing to replay'
        : `Replay ${count(failed.value, 'delivery', 'deliveries')}?`;
});

const dialog = useTemplateRef('dialog');
const client = useQueryClient();
const replay = useMutation({
    mutationFn: (from: string) =>
        answer(
            api.POST('/v1/endpoints/{id}/replay', {
                params: { path: { id: endpoint.id } },
                body: { from, to },
            }),
        ),
    onSuccess: ({ replayed, left }, from) => {
        emit('replayed', { from, to, replayed, left, disableAt: endpoint.health.disableAt });
        dialog.value?.close();
        void client.invalidateQueries();
    },
    onError: () => client.invalidateQueries(),
});
const isLost = computed(() => replay.error.value instanceof NoAnswer);

function confirm() {
    if (range.value && !replay.isPending.value) replay.mutate(instant(range.value.from));
}
</script>

<template>
    <Modal ref="dialog" :title="title" @close="emit('close')">
        <p class="scope">To {{ name }}, created from {{ range?.label }} until now.</p>
        <Choices v-model="chosen" legend="Failed deliveries created since" :choices="choices" />
        <p class="note">{{ name }} may see some messages again. IDs stay the same, so it can skip repeats.</p>
        <p v-if="failed && failed > MOST" class="note">
            One replay sends {{ amount(MOST) }} at most, the oldest first. Replay again for the rest.
        </p>
        <Said v-if="endpoint.state === 'FAILING' && endpoint.health.lastAttemptAt" sign="failed" class="note">
            Its last answer was
            {{ answered({ status: endpoint.health.lastStatus, failure: endpoint.health.lastFailure }) }} at
            {{ clockNear(endpoint.health.lastAttemptAt, until) }}. Until it is fixed, these replays fail too.
        </Said>
        <Said v-if="endpoint.state === 'UNREACHABLE'" sign="held" class="note">
            It does not answer. These replays are held until a probe succeeds.
        </Said>
        <Said v-if="isLost" sign="waiting" class="note" role="alert">
            No answer arrived, so nobody knows whether they were replayed. They are counted again, without
            those that are on their way. Look at the log before you replay more.
        </Said>
        <Said v-else-if="problem" sign="failed" class="note" role="alert">{{ problem.message }}</Said>
        <div class="actions">
            <button type="button" class="button plain" autofocus @click="dialog?.close()">Cancel</button>
            <button
                type="button"
                class="button"
                :disabled="!failed || replay.isPending.value"
                @click="confirm"
            >
                {{
                    failed
                        ? `Replay ${count(failed, 'delivery', 'deliveries')}`
                        : failed === 0
                          ? 'Nothing to replay'
                          : 'Counting'
                }}
            </button>
        </div>
    </Modal>
</template>

<style scoped>
.scope {
    margin: 6px 0 18px;
}

.note {
    margin-top: 10px;
}

fieldset + .note {
    margin-top: 16px;
}
</style>
