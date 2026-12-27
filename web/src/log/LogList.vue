<script setup lang="ts">
import type { Delivery } from '../api/client';
import { now } from '../api/connection';
import { useNames } from '../names';
import { clockNear } from '../time';
import StateWord from '../ui/StateWord.vue';
import { shortId } from '../words';

defineProps<{ deliveries: Delivery[] }>();
const nameOf = useNames();
</script>

<template>
    <ul>
        <li v-for="delivery in deliveries" :key="delivery.id">
            <RouterLink :to="`/deliveries/${delivery.id}`">
                <span class="id">{{ shortId(delivery.messageId) }}</span>
                <StateWord :state="delivery.state" class="state" />
                <span class="quiet cut">{{ nameOf(delivery.url) }}</span>
                <span class="quiet time">{{ clockNear(delivery.createdAt, now) }}</span>
            </RouterLink>
        </li>
    </ul>
</template>

<style scoped>
li {
    border-top: 1px solid var(--line);
}

a {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 0 12px;
    align-items: baseline;
    padding: 9px 0;
    font-size: 14px;
    line-height: 22px;
    color: inherit;
    text-decoration: none;
    overflow-wrap: anywhere;
}

.id {
    font-family: var(--mono);
}

.cut {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.state,
.time {
    justify-self: end;
}

.state {
    font-size: 15px;
}

a:active {
    background: #edf3f6;
}
</style>
