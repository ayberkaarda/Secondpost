<script setup lang="ts">
import { computed } from 'vue';
import type { Endpoint } from '../api/client';
import { useNotifications } from '../api/queries';
import EnableButton from '../endpoint/EnableButton.vue';
import EndpointName from '../ui/EndpointName.vue';
import Said from '../ui/Said.vue';
import { dayAndClock, exactly, HOUR } from '../time';
import { answered } from '../words';

/** Nothing is sent to this endpoint any more. */
const { endpoint } = defineProps<{
    endpoint: Endpoint;
    name: string;
    message: string | undefined;
    others: number;
}>();

const { data: notifications } = useNotifications();
const wasNotified = computed(() => notifications.value?.some(({ endpointId }) => endpointId === endpoint.id));

const health = computed(() => endpoint.health);
const reason = computed(() => {
    const { failingSince, disabledAt } = health.value;
    if (!failingSince || !disabledAt) return 'It failed for too long, so no more deliveries are sent to it.';
    const hours = Math.floor((Date.parse(disabledAt) - Date.parse(failingSince)) / HOUR);
    const time = hours > 0 ? `${hours} hours` : exactly(Date.parse(disabledAt) - Date.parse(failingSince));
    return `${time} passed without a successful delivery, so no more are sent to it.`;
});
</script>

<template>
    <section class="card" aria-labelledby="disabled">
        <h1 id="disabled"><EndpointName :id="endpoint.id" :name="name" /> is disabled</h1>
        <Said sign="failed" class="reason">
            {{ reason }}
            <template v-if="wasNotified">You were notified. </template>
            <template v-if="others > 0">
                {{
                    others === 1
                        ? 'The other endpoint is not affected.'
                        : `The other ${others} endpoints are not affected.`
                }}
            </template>
        </Said>
        <dl class="facts">
            <div v-if="health.lastSuccessAt">
                <dt>Last success</dt>
                <dd>{{ dayAndClock(health.lastSuccessAt) }}</dd>
            </div>
            <div v-if="health.disabledAt">
                <dt>Disabled</dt>
                <dd>{{ dayAndClock(health.disabledAt) }}</dd>
            </div>
            <div>
                <dt>Last answer</dt>
                <dd>{{ answered({ status: health.lastStatus, failure: health.lastFailure }) }}</dd>
            </div>
        </dl>
        <p v-if="message" class="quote">{{ message }}</p>
        <EnableButton :endpoint="endpoint" />
    </section>
</template>

<style scoped>
.reason {
    margin-top: 14px;
}

.facts {
    margin: 22px 0 20px;
}
</style>
