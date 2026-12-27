<script setup lang="ts">
import { computed, reactive, useTemplateRef, watchEffect } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import type { DeliveryState, EndpointActivity } from '../api/client';
import Said from '../ui/Said.vue';
import { useIsNarrow, useIsPhone } from '../ui/media';
import { amount, STATES } from '../words';
import LogList from './LogList.vue';
import LogTable from './LogTable.vue';
import { useLog } from './useLog';

const { activities, endpoint } = defineProps<{
    /** What the numbers of the filters are made of. */
    activities: EndpointActivity[];
    since: string;
    /** Shows only deliveries to this one. */
    endpoint?: string;
}>();

const isPhone = useIsPhone();
const isNarrow = useIsNarrow();
const route = useRoute();
const router = useRouter();

const FILTERS: DeliveryState[] = ['DELIVERED', 'FAILED', 'RETRYING', 'HELD'];
const isState = (value: unknown): value is DeliveryState => typeof value === 'string' && value in STATES;

/** In the address, so that it is still there when somebody comes back from a delivery. */
const state = computed(() => (isState(route.query['state']) ? route.query['state'] : undefined));
const choose = (value?: DeliveryState) => router.replace({ query: value ? { state: value } : {} });

const filter = computed(() => ({ state: state.value, endpoint }));
const STEP = isPhone.value ? 5 : 12;
const {
    deliveries,
    fresh,
    showFresh,
    hasNextPage,
    fetchNextPage,
    isFetchingNextPage,
    isPlaceholderData,
    isPending,
    error,
} = useLog(filter, STEP);

const sum = (value: (activity: EndpointActivity) => number) =>
    activities.reduce((all, one) => all + value(one), 0);
const counts = computed<Record<DeliveryState, number>>(() => ({
    DELIVERED: sum((a) => a.delivered),
    FAILED: sum((a) => a.failed),
    RETRYING: sum((a) => a.retrying),
    HELD: sum((a) => a.held),
    QUEUED: sum((a) => a.queued),
    SENDING: sum((a) => a.sending),
    CANCELLED: sum((a) => a.cancelled),
}));
const all = computed(() => Object.values(counts.value).reduce((a, b) => a + b, 0));

/** As high as the first page, so that nothing shrinks and grows when somebody chooses a filter. */
const room = computed(() => {
    const rows = Math.min(all.value, STEP);
    return isNarrow.value ? rows * 65 : 30 + rows * 49;
});

/** States that are rare or short. A filter for one stays once it was there, so the others do not jump. */
const rare = reactive(new Set<DeliveryState>());
watchEffect(() => {
    for (const value of ['QUEUED', 'CANCELLED'] as const) if (counts.value[value] > 0) rare.add(value);
    if (state.value && !FILTERS.includes(state.value)) rare.add(state.value);
});

const total = computed(() => (state.value ? counts.value[state.value] : all.value));
const shown = computed(() => {
    const number = deliveries.value.length;
    return number <= total.value
        ? `Newest first, ${amount(number)} of ${amount(total.value)} in the last 24 hours`
        : `Newest first, ${amount(number)} shown, also older than 24 hours`;
});

const heading = useTemplateRef('heading');
async function onFresh() {
    await showFresh();
    // The button is gone.
    heading.value?.focus({ preventScroll: true });
}
</script>

<template>
    <section class="paper log" aria-labelledby="log">
        <div class="head">
            <div>
                <h2 id="log" ref="heading" tabindex="-1">Delivery log</h2>
                <p class="quiet small shown">
                    <span role="status">{{ shown }}</span>
                    <button v-if="fresh" type="button" class="fresh" @click="onFresh">
                        Show {{ fresh }} new
                    </button>
                </p>
            </div>
            <div
                class="filters"
                :class="{ many: all >= 10_000 || rare.size > 0 }"
                role="group"
                aria-label="Show"
            >
                <button type="button" :aria-pressed="!state" @click="choose()">All {{ amount(all) }}</button>
                <button
                    v-for="value in [...FILTERS, ...rare]"
                    :key="value"
                    type="button"
                    :aria-pressed="state === value"
                    @click="choose(value)"
                >
                    {{ STATES[value].word }} {{ amount(counts[value]) }}
                </button>
            </div>
        </div>

        <div
            :class="{ old: isPlaceholderData }"
            :style="{ minHeight: `${room}px` }"
            :aria-busy="isPending || isPlaceholderData"
        >
            <Said v-if="error && deliveries.length === 0" sign="failed" class="nothing">{{
                error.message
            }}</Said>
            <p v-else-if="!isPending && deliveries.length === 0" class="nothing quiet">
                {{ state ? `No deliveries are ${STATES[state].word.toLowerCase()}.` : 'No deliveries yet.' }}
            </p>
            <LogList v-else-if="isNarrow" :deliveries="deliveries" />
            <LogTable v-else :deliveries="deliveries" />
        </div>
        <div class="more">
            <button
                v-if="hasNextPage"
                type="button"
                class="button plain low"
                :disabled="isFetchingNextPage"
                @click="fetchNextPage()"
            >
                {{ total - deliveries.length >= STEP ? `Show ${STEP} more` : 'Show more' }}
            </button>
        </div>
    </section>
</template>

<style scoped>
.log {
    margin-top: 24px;
    padding: 28px var(--side) 20px;
}

.head {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
    align-items: center;
    gap: 8px 32px;
    margin-bottom: 18px;
}

h2 {
    font-size: 26px;
    line-height: 32px;
    font-weight: 600;
    letter-spacing: -0.005em;
}

.shown {
    display: flex;
    flex-wrap: wrap;
    gap: 0 14px;
}

.fresh {
    position: relative;
    padding: 0;
    border: 0;
    background: none;
    color: var(--blue);
    font-weight: 600;
    text-decoration: underline;
    text-decoration-thickness: 1px;
    text-underline-offset: 3px;
}

/* Easy to hit, without making the line higher. */
.fresh::after {
    content: '';
    position: absolute;
    inset: -10px -8px;
}

.filters {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
    margin: 0 -14px;
    font-size: 16px;
    line-height: 22px;
}

.filters button {
    min-height: 44px;
    padding: 0 14px;
    border: 0;
    border-radius: 8px;
    background: none;
    color: var(--slate);
    white-space: nowrap;
}

.filters button[aria-pressed='true'] {
    background: var(--airmail);
    color: var(--ink);
    font-weight: 600;
}

@media (hover: hover) and (pointer: fine) {
    .filters button:hover {
        color: var(--ink);
    }
}

.old {
    opacity: 0.6;
}

.nothing {
    border-top: 1px solid var(--line);
    padding-top: 20px;
}

.more {
    min-height: 52px;
    padding-top: 4px;
}

@media (max-width: 640px) {
    .log {
        margin-top: 14px;
        padding-top: 18px;
        padding-bottom: 8px;
    }

    h2 {
        font-size: 20px;
        line-height: 26px;
    }

    .head {
        display: block;
        margin-bottom: 8px;
    }

    .filters {
        display: grid;
        grid-template-columns: repeat(3, auto);
        justify-content: start;
        gap: 0 6px;
        margin: 8px -10px 0;
        font-size: 15px;
        line-height: 20px;
    }

    /* Large numbers and long words do not fit into three columns. */
    .filters.many {
        display: flex;
    }

    .filters button {
        padding: 0 10px;
        text-align: left;
    }
}
</style>
