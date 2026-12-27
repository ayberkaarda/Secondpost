<script setup lang="ts">
/** The name of an endpoint, which leads to its page. */
defineProps<{ id: string; name: string }>();
</script>

<template>
    <RouterLink class="name" :to="`/endpoints/${id}`">{{ name }}</RouterLink>
</template>
