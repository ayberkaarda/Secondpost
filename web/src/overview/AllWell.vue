<script setup lang="ts">
import { computed } from 'vue';
import type { Schemas } from '../api/client';
import Said from '../ui/Said.vue';
import { amount, count, list } from '../words';

/** No endpoint is in trouble. */
const { activity } = defineProps<{ activity: Schemas['DayActivity']; endpoints: number }>();

const sentence = computed(() => {
    const sum = { delivered: 0, failed: 0, cancelled: 0, open: 0 };
    for (const { hours } of activity.endpoints) {
        for (const hour of hours) {
            sum.delivered += hour.delivered;
            sum.failed += hour.failed;
            sum.cancelled += hour.cancelled;
            sum.open += hour.open;
        }
    }
    const total = sum.delivered + sum.failed + sum.cancelled + sum.open;
    if (total === 0) return 'Nothing was sent in the last 24 hours.';
    if (sum.delivered === total) {
        return `${total === 1 ? 'The only delivery' : `All ${count(total, 'delivery', 'deliveries')}`} of the last 24 hours arrived. Nothing is retrying or held.`;
    }
    const rest = [
        sum.failed > 0 && `${amount(sum.failed)} failed`,
        sum.cancelled > 0 && `${amount(sum.cancelled)} were cancelled`,
        sum.open > 0 && `${amount(sum.open)} are under way`,
    ].filter((word) => word !== false);
    return `${amount(sum.delivered)} of ${count(total, 'delivery', 'deliveries')} of the last 24 hours arrived, ${list(rest)}.`;
});
</script>

<template>
    <section class="card" aria-labelledby="well">
        <h1 id="well">
            {{ endpoints === 1 ? 'The endpoint is delivering' : `All ${endpoints} endpoints are delivering` }}
        </h1>
        <Said sign="done" class="sentence">{{ sentence }}</Said>
    </section>
</template>

<style scoped>
.sentence {
    margin-top: 14px;
}
</style>
