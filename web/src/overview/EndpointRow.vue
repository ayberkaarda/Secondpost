<script setup lang="ts">
import type { Endpoint } from '../api/client';
import { now } from '../api/connection';
import EndpointName from '../ui/EndpointName.vue';
import Sign from '../ui/Sign.vue';
import { ENDPOINT_SIGNS } from '../words';
import { stateSentence } from './trouble';

defineProps<{
    endpoint: Endpoint;
    name: string;
    /** Leaves out the sentence, because all are fine and the page says so. */
    brief?: boolean;
}>();
</script>

<template>
    <section class="row columns" :class="{ brief }" :aria-labelledby="`name-${endpoint.id}`">
        <div class="about">
            <h2 :id="`name-${endpoint.id}`">
                <Sign :name="ENDPOINT_SIGNS[endpoint.state]" />
                <EndpointName :id="endpoint.id" :name="name" />
            </h2>
            <p v-if="!brief">{{ stateSentence(endpoint, now) }}</p>
        </div>
        <slot />
    </section>
</template>

<style scoped>
.row {
    align-items: end;
    padding: 28px var(--side) 26px;
}

.row + .row {
    border-top: 1px solid var(--line);
}

.brief {
    padding-top: 22px;
    padding-bottom: 20px;
    row-gap: 4px;
}

.about {
    align-self: start;
    min-width: 0;
}

h2 {
    display: flex;
    gap: 10px;
    align-items: center;
    font-size: 23px;
    line-height: 30px;
    font-weight: 600;
}

h2 a {
    min-width: 0;
    overflow-wrap: anywhere;
}

p {
    margin-top: 6px;
    font-size: 17px;
    line-height: 26px;
    max-width: 48ch;
}

@media (max-width: 640px) {
    .row {
        padding-top: 18px;
        padding-bottom: 16px;
        row-gap: 10px;
    }

    h2 {
        gap: 9px;
        font-size: 18px;
        line-height: 24px;
    }

    p {
        margin-top: 3px;
        font-size: 15px;
        line-height: 22px;
    }
}
</style>
