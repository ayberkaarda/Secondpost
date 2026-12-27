<script setup lang="ts">
import type { DeliveryState } from '../api/client';
import { STATES } from '../words';
import Sign from './Sign.vue';

defineProps<{ state: DeliveryState }>();
</script>

<template>
    <span class="state"><Sign :name="STATES[state].sign" :size="16" />{{ STATES[state].word }}</span>
</template>

<style scoped>
.state {
    display: inline-flex;
    gap: 8px;
    align-items: center;
    font-weight: 600;
    vertical-align: middle;
}
</style>
