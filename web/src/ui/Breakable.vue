<script setup lang="ts">
import { computed } from 'vue';

/** A text from a program. A long name in it breaks after a dot or a slash, and not in the middle of a word. */
const { text } = defineProps<{ text: string }>();
const parts = computed(() => text.split(/(?<=[./])(?=\w)|(?=\()/));
</script>

<template>
    <template v-for="(part, index) in parts" :key="index"><wbr v-if="index > 0" />{{ part }}</template>
</template>
