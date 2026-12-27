<script setup lang="ts">
import { computed, ref } from 'vue';
import type { EndpointActivity } from '../api/client';
import { clock, dayAndMinute, type Instant } from '../time';
import { amount } from '../words';
import { blocks, describe, midnightAt, openWord, span, waiting } from './histogram';

/** The deliveries to one endpoint in the last 24 hours: numbers, and a bar for each hour. */
const {
    activity,
    step,
    large = false,
} = defineProps<{
    activity: EndpointActivity;
    name: string;
    since: Instant;
    step: number;
    height: number;
    /** For the endpoint that the page is about. */
    large?: boolean;
    /** Says when the bars begin and end. Once is enough for charts below each other. */
    axis?: boolean;
}>();

const numbers = computed(() => {
    const { delivered, failed, held, nextAttemptAt } = activity;
    const { queued, retrying } = waiting(activity);
    const all = [
        { kind: 'delivered', count: delivered, word: 'delivered' },
        { kind: 'failed', count: failed, word: 'failed' },
        { kind: 'queued', count: queued, word: 'queued' },
        {
            kind: 'retrying',
            count: retrying,
            word: large && nextAttemptAt ? `retrying, next at ${clock(nextAttemptAt)}` : 'retrying',
        },
        { kind: 'held', count: held, word: 'held' },
    ];
    const some = all.filter(({ count }) => count > 0);
    return some.length > 0 ? some : all.slice(0, 1);
});

const open = computed(() => openWord(activity));
/** One replay that is queued does not take the colour from all that is retrying. */
const openColour = computed(() => (activity.retrying > 0 ? 'retrying' : 'waiting'));
const summary = computed(() => numbers.value.map(({ count, word }) => `${amount(count)} ${word}`).join(', '));

/** The hour that somebody looks at, or null. */
const chosen = ref<number | null>(null);
const last = computed(() => activity.hours.length - 1);
const current = computed(() => chosen.value ?? last.value);
const reading = computed(() => {
    const hour = activity.hours[current.value];
    return hour ? `${span(hour)}, ${describe(hour, open.value)}` : '';
});

const within = (hour: number) => Math.max(0, Math.min(last.value, hour));

function onPointer(event: PointerEvent) {
    const box = (event.currentTarget as HTMLElement).getBoundingClientRect();
    chosen.value = within(Math.floor(((event.clientX - box.left) / box.width) * activity.hours.length));
}

function onLeave(event: PointerEvent) {
    if (document.activeElement !== event.currentTarget) chosen.value = null;
}

function onKey(event: KeyboardEvent) {
    const next: Partial<Record<string, number>> = {
        ArrowLeft: current.value - 1,
        ArrowDown: current.value - 1,
        ArrowRight: current.value + 1,
        ArrowUp: current.value + 1,
        PageDown: current.value - 6,
        PageUp: current.value + 6,
        Home: 0,
        End: last.value,
    };
    const hour = next[event.key];
    if (hour === undefined) return;
    event.preventDefault();
    chosen.value = within(hour);
}
</script>

<template>
    <div class="chart" :class="{ large }">
        <p v-if="large" class="caption">
            <span>Last 24 hours<span class="more">, by hour created</span></span>
            <span class="reading">{{ chosen === null ? '' : reading }}</span>
        </p>
        <div class="head">
            <div class="numbers">
                <p v-for="{ kind, count, word } in numbers" :key="kind">
                    <span class="swatch" :class="kind" aria-hidden="true" />
                    <strong>{{ amount(count) }}</strong>
                    <span class="word">{{ word }}</span>
                </p>
            </div>
            <span v-if="!large" class="reading">{{ chosen === null ? '' : reading }}</span>
        </div>

        <div
            class="plot"
            role="slider"
            tabindex="0"
            :aria-label="`Deliveries to ${name} by hour, last 24 hours: ${summary}`"
            aria-valuemin="0"
            :aria-valuemax="last"
            :aria-valuenow="current"
            :aria-valuetext="reading"
            :style="{ height: `${height}px` }"
            @pointermove="onPointer"
            @pointerdown="onPointer"
            @pointerleave="onLeave"
            @focus="chosen ??= last"
            @blur="chosen = null"
            @keydown="onKey"
        >
            <span
                v-for="(hour, index) in activity.hours"
                :key="index"
                class="hour"
                :class="{ chosen: index === chosen }"
                aria-hidden="true"
            >
                <span
                    v-for="block in blocks(hour, step)"
                    :key="block.kind"
                    class="block"
                    :class="block.kind === 'open' ? openColour : block.kind"
                    :style="{ height: `${block.height}px`, marginBottom: `${block.gap}px` }"
                />
            </span>
        </div>
        <div v-if="axis" class="axis" aria-hidden="true">
            <span>{{ dayAndMinute(since) }}</span>
            <!-- It would run into the other two near the ends. -->
            <span
                v-if="midnightAt(since) > 0.27 && midnightAt(since) < 0.8"
                class="midnight"
                :style="{ left: `${midnightAt(since) * 100}%` }"
                >00:00</span
            >
            <span>Now</span>
        </div>
    </div>
</template>

<style scoped>
.chart {
    min-width: 0;
}

.caption {
    display: flex;
    justify-content: space-between;
    gap: 20px;
    min-height: 24px;
    margin-bottom: 8px;
    font-size: 16px;
    line-height: 24px;
    color: var(--slate);
}

.head {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
    gap: 0 24px;
    min-height: 24px;
    margin-bottom: 14px;
}

.numbers {
    display: flex;
    flex-wrap: wrap;
    gap: 0 28px;
}

.numbers p {
    display: flex;
    align-items: baseline;
    gap: 8px;
    font-size: 16px;
    line-height: 24px;
}

.numbers strong {
    font-size: 18px;
}

.word {
    color: var(--slate);
}

.large .numbers {
    gap: 4px 36px;
    margin-bottom: 14px;
}

.large .numbers p {
    font-size: 17px;
    line-height: 32px;
}

.large .numbers strong {
    font-size: 30px;
    letter-spacing: -0.01em;
}

.large .word {
    color: var(--ink);
}

.reading {
    font-size: 16px;
    line-height: 24px;
    color: var(--ink);
}

.swatch {
    width: 11px;
    height: 11px;
    border-radius: 2px;
    flex: none;
}

.plot {
    display: grid;
    grid-template: 100% / repeat(24, minmax(0, 1fr));
    border-bottom: 1px solid var(--slate);
    box-sizing: content-box;
    touch-action: pan-y;
    cursor: default;
}

.plot:focus-visible {
    outline-offset: 4px;
}

.hour {
    display: flex;
    flex-direction: column;
    justify-content: flex-end;
    padding: 0 15%;
    position: relative;
}

/* Lies behind the bars and reaches a little higher. */
.hour.chosen::before {
    content: '';
    position: absolute;
    inset: -6px 0 0;
    border-radius: 4px 4px 0 0;
    background: var(--airmail);
}

.block {
    position: relative;
    border-radius: 2px;
}

/* Filled is done, an outline still waits. */
.delivered {
    background: var(--good-bar);
}

.failed {
    background: var(--bad-bar);
}

.cancelled {
    background: var(--wait-bar);
}

.retrying {
    background: var(--white);
    box-shadow: inset 0 0 0 1.5px var(--bad-bar);
}

.queued,
.held,
.waiting {
    background: var(--white);
    box-shadow: inset 0 0 0 1.5px var(--slate);
}

.axis {
    position: relative;
    display: flex;
    justify-content: space-between;
    margin-top: 6px;
    font-size: 15px;
    line-height: 20px;
    color: var(--slate);
}

.midnight {
    position: absolute;
}

@media (max-width: 640px) {
    .caption {
        min-height: 20px;
        margin-bottom: 4px;
        font-size: 14px;
        line-height: 20px;
    }

    .more {
        display: none;
    }

    .head {
        margin-bottom: 8px;
    }

    .numbers {
        gap: 0 18px;
    }

    .large .numbers {
        gap: 0 18px;
        margin-bottom: 4px;
    }

    .large .numbers p {
        font-size: 16px;
        line-height: 24px;
    }

    .large .numbers strong {
        font-size: 18px;
        letter-spacing: 0;
    }

    .large .word {
        color: var(--slate);
    }

    .reading {
        font-size: 14px;
    }

    .axis {
        font-size: 14px;
    }
}
</style>
