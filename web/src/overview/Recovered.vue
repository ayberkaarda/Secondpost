<script setup lang="ts">
import { computed } from 'vue';
import type { Endpoint, EndpointActivity } from '../api/client';
import { now } from '../api/connection';
import type { News } from '../replay/useReplay';
import { clock, clockNear } from '../time';
import EndpointName from '../ui/EndpointName.vue';
import Said from '../ui/Said.vue';
import { amount } from '../words';

/** A replay has helped. */
const { endpoint, activity, arrived } = defineProps<{
    endpoint: Endpoint;
    name: string;
    activity: EndpointActivity | undefined;
    news: News | null;
    arrived: number;
    disableAt: string | null;
}>();
const emit = defineEmits<{ open: [] }>();

const numbers = computed(() => {
    const next = activity?.nextAttemptAt ? `, next at ${clock(activity.nextAttemptAt)}` : '';
    return [
        { kind: 'delivered', count: arrived, word: 'delivered by this replay' },
        { kind: 'failed', count: activity?.failed ?? 0, word: 'failed and not replayed, last 24 hours' },
        { kind: 'retrying', count: activity?.retrying ?? 0, word: `go out on their own${next}` },
    ].filter(({ count }) => count > 0);
});
</script>

<template>
    <section class="card" aria-labelledby="recovered">
        <h1 id="recovered"><EndpointName :id="endpoint.id" :name="name" /> is receiving again</h1>
        <Said v-if="news" :sign="news.sign" class="news" role="status">
            <strong>{{ news.title }}</strong> {{ news.text }}
            <template v-if="disableAt"
                >It will no longer be disabled at {{ clockNear(disableAt, now) }}.</template
            >
        </Said>
        <div class="bar" aria-hidden="true">
            <span v-for="{ kind, count } in numbers" :key="kind" :class="kind" :style="{ flexGrow: count }" />
        </div>
        <div class="numbers">
            <p v-for="{ kind, count, word } in numbers" :key="kind">
                <span class="swatch" :class="kind" aria-hidden="true" />
                <strong>{{ amount(count) }}</strong>
                <span class="word">{{ word }}</span>
            </p>
        </div>
        <button type="button" class="button plain" @click="emit('open')">Replay a time range</button>
    </section>
</template>

<style scoped>
.news {
    margin: 14px 0 28px;
}

.bar {
    display: flex;
    gap: 3px;
    height: 20px;
}

.bar span {
    flex: 0 1 0;
    min-width: 6px;
    border-radius: 3px;
}

.numbers {
    display: grid;
    gap: 6px;
    margin: 18px 0 26px;
}

.numbers p {
    display: flex;
    align-items: baseline;
    gap: 8px;
    font-size: 17px;
    line-height: 32px;
}

.numbers strong {
    font-size: 30px;
    letter-spacing: -0.01em;
}

.swatch {
    width: 11px;
    height: 11px;
    border-radius: 2px;
    flex: none;
}

.delivered {
    background: var(--good-bar);
}

.failed {
    background: var(--bad-bar);
}

.retrying {
    box-shadow: inset 0 0 0 1.5px var(--bad-bar);
}

@media (max-width: 640px) {
    .news {
        margin-bottom: 22px;
    }

    .numbers {
        gap: 4px;
        margin-bottom: 22px;
    }

    .numbers p {
        font-size: 16px;
        line-height: 24px;
    }

    .numbers strong {
        font-size: 18px;
        letter-spacing: 0;
    }

    .word {
        color: var(--slate);
    }

    .button {
        width: 100%;
    }
}
</style>
