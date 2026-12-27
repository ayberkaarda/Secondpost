<script setup lang="ts">
import { useMutation, useQueryClient } from '@tanstack/vue-query';
import { answer, api, type Endpoint } from '../api/client';
import { useRole } from '../api/queries';
import Said from '../ui/Said.vue';

/** Failed deliveries stay failed, so this sends nothing that somebody did not ask for. */
const { endpoint } = defineProps<{ endpoint: Endpoint }>();
const { isAdmin } = useRole();
const client = useQueryClient();
const enable = useMutation({
    mutationFn: () =>
        answer(api.POST('/v1/endpoints/{id}/enable', { params: { path: { id: endpoint.id } } })),
    onSuccess: () => client.invalidateQueries(),
});
</script>

<template>
    <div v-if="isAdmin && endpoint.state === 'DISABLED'" class="enable">
        <button type="button" class="button" :disabled="enable.isPending.value" @click="enable.mutate()">
            Enable the endpoint
        </button>
        <p class="quiet small">New events go out again. What has failed stays failed until you replay it.</p>
        <Said v-if="enable.error.value" sign="failed" role="alert">{{ enable.error.value.message }}</Said>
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
