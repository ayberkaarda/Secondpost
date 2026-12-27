<script setup lang="ts">
import type { Delivery } from '../api/client';
import { now } from '../api/connection';
import { useNames } from '../names';
import { clockNear } from '../time';
import StateWord from '../ui/StateWord.vue';
import { answered, shortId } from '../words';

defineProps<{ deliveries: Delivery[] }>();
const nameOf = useNames();

function next({ state, nextAttemptAt }: Delivery) {
    if (state === 'HELD') return 'After a probe succeeds';
    return state === 'RETRYING' && nextAttemptAt ? clockNear(nextAttemptAt, now.value) : '';
}
</script>

<template>
    <table class="table">
        <thead>
            <tr>
                <th scope="col" class="created">Created</th>
                <th scope="col" class="state">Status</th>
                <th scope="col" class="message">Message ID</th>
                <th scope="col" class="event">Event</th>
                <th scope="col" class="endpoint">Endpoint</th>
                <th scope="col" class="answer">Last answer</th>
                <th scope="col" class="attempts">Attempts</th>
                <th scope="col" class="next">Next attempt</th>
            </tr>
        </thead>
        <tbody>
            <tr v-for="delivery in deliveries" :key="delivery.id">
                <td>{{ clockNear(delivery.createdAt, now) }}</td>
                <td><StateWord :state="delivery.state" /></td>
                <th scope="row" class="id">
                    <RouterLink class="name" :to="`/deliveries/${delivery.id}`" :title="delivery.messageId">{{
                        shortId(delivery.messageId)
                    }}</RouterLink>
                </th>
                <td>{{ delivery.type }}</td>
                <td :title="delivery.url">{{ nameOf(delivery.url) }}</td>
                <td>
                    {{
                        delivery.attempts === 0
                            ? 'Not sent yet'
                            : answered({ status: delivery.lastStatus, failure: delivery.lastFailure })
                    }}
                </td>
                <td>{{ delivery.attempts }}</td>
                <td>{{ next(delivery) }}</td>
            </tr>
        </tbody>
    </table>
</template>

<style scoped>
/* Fixed, so that nothing moves when other rows come. What is too long is cut and is on the page of the delivery. */
.table {
    table-layout: fixed;
}

.table th,
.table td {
    overflow: hidden;
    text-overflow: ellipsis;
}

.created {
    width: 12%;
}

.state {
    width: 10%;
}

.message {
    width: 13%;
}

.event {
    width: 14%;
}

.endpoint {
    width: 16%;
}

.answer {
    width: 13%;
}

.attempts {
    width: 8%;
}

.table .id {
    font-family: var(--mono);
    font-size: 15px;
}
</style>
