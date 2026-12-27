<script setup lang="ts">
import type { SignName } from '../words';

/** Always stands next to a word that says the same. */
const { name, size = 18 } = defineProps<{ name: SignName; size?: number }>();

const SIGNS: Record<SignName, { path: string; tone: 'good' | 'bad' | 'neutral' }> = {
    done: { path: 'M3 8.5L6.5 12L13 4.5', tone: 'good' },
    failed: { path: 'M4 4L12 12M12 4L4 12', tone: 'bad' },
    retry: { path: 'M13 8A5 5 0 1 1 10.9 3.9M11.2 1V4.2H8', tone: 'bad' },
    held: { path: 'M5.5 3V13M10.5 3V13', tone: 'neutral' },
    waiting: { path: 'M8 2.5A5.5 5.5 0 1 1 7.99 2.5M8 5V8.5H11', tone: 'neutral' },
};
</script>

<template>
    <svg :width="size" :height="size" viewBox="0 0 16 16" aria-hidden="true" :class="SIGNS[name].tone">
        <path :d="SIGNS[name].path" />
    </svg>
</template>

<style scoped>
path {
    fill: none;
    stroke: currentcolor;
    stroke-width: 2;
}

.good {
    color: var(--good);
}

.bad {
    color: var(--bad);
}

.neutral {
    color: var(--slate);
}
</style>
