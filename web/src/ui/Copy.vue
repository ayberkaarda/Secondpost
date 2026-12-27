<script setup lang="ts">
import { onScopeDispose, ref } from 'vue';

/** Copies a text that is shown next to it. */
const { text } = defineProps<{ text: string; what: string }>();
const word = ref('Copy');
let timer: ReturnType<typeof setTimeout> | undefined;

async function copy() {
    try {
        await navigator.clipboard.writeText(text);
        word.value = 'Copied';
    } catch {
        // The browser may forbid it, for example without https.
        word.value = 'Select it to copy';
    }
    clearTimeout(timer);
    timer = setTimeout(() => (word.value = 'Copy'), 2000);
}

onScopeDispose(() => {
    clearTimeout(timer);
});
</script>

<template>
    <button type="button" class="copy" @click="copy">
        <span aria-live="polite">{{ word }}</span><span class="hidden">{{ ` ${what}` }}</span>
    </button>
</template>

<style scoped>
.copy {
    position: relative;
    padding: 0 4px;
    border: 0;
    background: none;
    color: var(--blue);
    font: 600 15px/22px var(--words);
}

/* Easy to hit, without making the line higher. */
.copy::after {
    content: '';
    position: absolute;
    inset: -11px -8px;
}
</style>
