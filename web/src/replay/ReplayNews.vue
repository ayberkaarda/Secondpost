<script setup lang="ts">
import Said from '../ui/Said.vue';
import type { News } from './useReplay';

/** Tells what became of a replay. Until then it says what the slot says, and takes the same space. */
defineProps<{ news: News | null }>();
</script>

<template>
    <div class="news" role="status">
        <Said v-if="news" :sign="news.sign"
            ><strong>{{ news.title }}</strong> {{ news.text }}</Said
        >
        <p v-else><slot /></p>
    </div>
</template>

<style scoped>
.news {
    font-size: 18px;
    line-height: 26px;
    min-height: 52px;
}

@media (max-width: 640px) {
    .news {
        font-size: 16px;
        line-height: 24px;
        min-height: 72px;
    }
}
</style>
