<script setup lang="ts">
import { computed } from 'vue';
import { NoAnswer, Refused } from '../api/client';

/** Stands where a page would be if it could not be loaded. */
const { error } = defineProps<{ error: Error }>();
const emit = defineEmits<{ retry: [] }>();

const isGone = computed(() => error instanceof Refused && error.status === 404);

function title(error: Error) {
    if (error instanceof Refused && error.status === 404) return 'There is no such thing here';
    if (error instanceof Refused) return 'The service refused this';
    return error instanceof NoAnswer ? 'The service does not answer' : 'This page is broken';
}

function advice(error: Error) {
    if (error instanceof Refused) return error.message;
    return error instanceof NoAnswer
        ? 'It is asked again every few seconds. Deliveries that were accepted are not lost.'
        : 'Load it again. If that does not help, look into the console of the browser.';
}
</script>

<template>
    <section class="card" role="alert">
        <h1>{{ title(error) }}</h1>
        <p class="advice">{{ advice(error) }}</p>
        <button v-if="!isGone" type="button" class="button plain" @click="emit('retry')">Try again</button>
    </section>
</template>

<style scoped>
.advice {
    margin-top: 14px;
}

.button {
    margin-top: 22px;
}
</style>
