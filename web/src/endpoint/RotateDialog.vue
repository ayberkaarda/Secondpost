<script setup lang="ts">
import { useMutation, useQueryClient } from '@tanstack/vue-query';
import { computed, ref, useTemplateRef } from 'vue';
import { answer, api, type Endpoint, NoAnswer, type Secret } from '../api/client';
import { now } from '../api/connection';
import { hint } from '../delivery/attempts';
import { clock, clockNear, day, HOUR } from '../time';
import Choices from '../ui/Choices.vue';
import Copy from '../ui/Copy.vue';
import Modal from '../ui/Modal.vue';
import Said from '../ui/Said.vue';

/** Puts a new secret in use, and shows it once. */
const { endpoint, secrets } = defineProps<{ endpoint: Endpoint; name: string; secrets: Secret[] }>();
const emit = defineEmits<{ close: [] }>();

/** Three secrets at once would confuse everybody, so the service only allows two. */
const running = computed(() => secrets.find(({ expiresAt }) => expiresAt !== null));
const hours = ref(running.value ? '0' : '24');
const choices = computed(() => [
    { value: '24', label: 'For 24 hours', disabled: !!running.value },
    { value: '72', label: 'For 3 days', disabled: !!running.value },
    { value: '168', label: 'For 7 days', disabled: !!running.value },
    { value: '0', label: 'Not at all, somebody else knows it' },
]);
const until = computed(() => now.value + Number(hours.value) * HOUR);

const dialog = useTemplateRef('dialog');
const client = useQueryClient();
// The secret is only in here. It is gone when the dialog is closed.
const secret = ref('');
const isLost = ref(false);
const newestBefore = ref<string>();
const rotate = useMutation({
    mutationFn: () =>
        answer(
            api.POST('/v1/endpoints/{id}/secrets/rotate', {
                params: { path: { id: endpoint.id } },
                body: { overlapHours: Number(hours.value) },
            }),
        ),
    onMutate: () => {
        if (!isLost.value) newestBefore.value = secrets[0]?.id;
    },
    onSuccess: (created) => (secret.value = created.secret),
    onError: (error) => {
        if (error instanceof NoAnswer) isLost.value = true;
    },
    onSettled: () => client.invalidateQueries({ queryKey: ['secrets'] }),
    gcTime: 0,
});
/** After a lost answer the list of secrets says whether there is a new one. */
const problem = computed(() => {
    if (!isLost.value) return rotate.error.value?.message;
    return secrets[0]?.id === newestBefore.value
        ? 'No answer arrived. As far as we know there is no new secret.'
        : 'A new secret is in use, but the answer with it was lost, so nobody has seen it. Rotate again to get another one.';
});
</script>

<template>
    <Modal
        ref="dialog"
        :title="secret ? 'The new secret' : 'Rotate the secret?'"
        :stays="secret !== ''"
        @close="emit('close')"
    >
        <template v-if="secret">
            <p class="first">Give it to {{ name }} now. It is shown only this once.</p>
            <p class="quote">{{ secret }}</p>
            <p class="copy"><Copy :text="secret" what="the new secret" /></p>
            <p>
                {{
                    hours === '0'
                        ? 'The old one has stopped. Requests are refused until the receiver knows the new one.'
                        : `The old one signs as well until ${day(until)} at ${clock(until)}.`
                }}
            </p>
            <div class="actions">
                <button type="button" class="button" @click="dialog?.close()">I have stored it</button>
            </div>
        </template>
        <template v-else>
            <p class="first">
                From now on a new secret signs the requests to {{ name }}. The old one can go on for a while,
                so that nothing is refused before the receiver has changed.
            </p>
            <Choices v-model="hours" legend="How long the old one signs as well" :choices="choices" />
            <Said v-if="running?.expiresAt" sign="held" class="note">
                A rotation is running: {{ hint(running) }} still signs. For another one wait until
                {{ clockNear(running.expiresAt, now) }}, or stop all old ones at once.
            </Said>
            <Said v-if="hours === '0'" sign="failed" class="note">
                {{ name }} refuses every request until it knows the new secret.
            </Said>
            <Said v-if="problem" sign="failed" class="note" role="alert">{{ problem }}</Said>
            <div class="actions">
                <button type="button" class="button plain" autofocus @click="dialog?.close()">Cancel</button>
                <button
                    type="button"
                    class="button"
                    :disabled="rotate.isPending.value"
                    @click="rotate.mutate()"
                >
                    Rotate the secret
                </button>
            </div>
        </template>
    </Modal>
</template>

<style scoped>
.first {
    margin: 6px 0 18px;
}

.note {
    margin-top: 14px;
}

.copy {
    margin: 8px 0 14px -4px;
}
</style>
