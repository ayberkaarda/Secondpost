<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query';
import { useTemplateRef, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { key } from '../session';
import PageHeader from './PageHeader.vue';

const router = useRouter();
const route = useRoute();
const client = useQueryClient();
const main = useTemplateRef('main');

// Nothing of one key may be seen with the next one.
watch(key, (current) => {
    client.clear();
    if (current === null)
        void router.push({ path: '/sign-in', query: route.path === '/' ? {} : { to: route.fullPath } });
});

// Whoever uses a keyboard or a screen reader begins at the top of the new page, too.
watch(
    () => route.path,
    () => main.value?.focus({ preventScroll: true }),
    { flush: 'post' },
);
</script>

<template>
    <PageHeader />
    <main ref="main" tabindex="-1">
        <RouterView :key="route.path" />
    </main>
</template>

<style scoped>
main {
    padding-bottom: 40px;
}

@media (max-width: 640px) {
    main {
        padding-bottom: calc(24px + env(safe-area-inset-bottom, 0px));
    }
}
</style>
