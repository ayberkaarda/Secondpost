<script setup lang="ts">
import { useMutation, useQueryClient } from '@tanstack/vue-query';
import { computed } from 'vue';
import { answer, api, type Endpoint, NoAnswer } from '../api/client';
import { useRole } from '../api/queries';
import Said from '../ui/Said.vue';

/** Failed deliveries stay failed, so this sends nothing that somebody did not ask for. */
const { endpoint } = defineProps<{ endpoint: Endpoint }>();
const { isAdmin } = useRole();
const client = useQueryClient();
const enable = useMutation({
    mutationFn: () =>
        answer(api.POST('/v1/endpoints/{id}/enable', { params: { path: { id: endpoint.id } } })),
    onSettled: () => client.invalidateQueries(),
});
const problem = computed(() =>
    enable.error.value instanceof NoAnswer
        ? 'No answer arrived, so nobody knows whether it is enabled. If it is, this page changes by itself.'
        : enable.error.value?.message,
);
</script>

<template>
    <div v-if="isAdmin && endpoint.state === 'DISABLED'" class="enable">
        <button type="button" class="button" :disabled="enable.isPending.value" @click="enable.mutate()">
            Enable the endpoint
        </button>
        <p class="quiet small">New events go out again. What has failed stays failed until you replay it.</p>
        <Said v-if="problem" sign="failed" role="alert">{{ problem }}</Said>
    </div>
</template>

<style scoped>
.enable {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 12px 20px;
    margin-top: 24px;
}

@media (max-width: 640px) {
    .button {
        width: 100%;
    }
}
</style>
