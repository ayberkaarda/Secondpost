<script setup lang="ts">
import type { Endpoint } from '../api/client';
import { useNames } from '../names';
import EndpointName from '../ui/EndpointName.vue';

/** The page of a tenant that has just begun. */
defineProps<{ endpoints: Endpoint[] }>();
const nameOf = useNames();
</script>

<template>
    <div class="paper">
        <section class="card" aria-labelledby="nothing">
            <h1 id="nothing">{{ endpoints.length > 0 ? 'No deliveries yet' : 'No endpoints yet' }}</h1>
            <p v-if="endpoints.length > 0">
                Send an event to the API. Every endpoint subscribed to its type gets one delivery, and each
                attempt shows up in the log.
            </p>
            <p v-else>Create an endpoint with the API, and send it an event. Both show up here.</p>
        </section>
        <ul v-if="endpoints.length > 0">
            <li v-for="endpoint in endpoints" :key="endpoint.id">
                <h2><EndpointName :id="endpoint.id" :name="nameOf(endpoint.url)" /></h2>
                <span class="quiet">{{
                    endpoint.state === 'DISABLED' ? 'Disabled' : 'Waiting for its first event'
                }}</span>
            </li>
        </ul>
    </div>
</template>

<style scoped>
.card p {
    margin-top: 14px;
}

ul {
    padding: 6px 0 8px;
}

li {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
    gap: 2px 24px;
    padding: 16px var(--side);
    font-size: 17px;
}

li + li {
    border-top: 1px solid var(--line);
}

h2 {
    min-width: 0;
    font-size: 20px;
    line-height: 27px;
    font-weight: 600;
    overflow-wrap: anywhere;
}

@media (max-width: 640px) {
    li {
        font-size: 15px;
    }

    h2 {
        font-size: 18px;
        line-height: 24px;
    }
}
</style>
