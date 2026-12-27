<script setup lang="ts">
import { computed, ref } from 'vue';
import type { Endpoint, EndpointActivity } from '../api/client';
import { now } from '../api/connection';
import { useNewest, useRole } from '../api/queries';
import { findMessage } from '../delivery/excerpt';
import RangeDialog from '../replay/RangeDialog.vue';
import ReplayNews from '../replay/ReplayNews.vue';
import { type RangeReplay, useReplay } from '../replay/useReplay';
import { clock, clockNear, day, DAY, roughly } from '../time';
import EndpointName from '../ui/EndpointName.vue';
import Said from '../ui/Said.vue';
import { answered } from '../words';
import DisabledFacts from './DisabledFacts.vue';
import Recovered from './Recovered.vue';
import { isUrgent, timeLeft } from './trouble';

/** The endpoint that needs somebody: what is wrong, how long there is left, and the way out. */
const { endpoint, activity } = defineProps<{
    endpoint: Endpoint;
    name: string;
    activity: EndpointActivity | undefined;
    others: number;
}>();
const emit = defineEmits<{ replayed: [] }>();

const { maySend } = useRole();
const { replayOne, followRange, isOne, isWaiting, news, arrived, disableAt } = useReplay(() => endpoint);
const { data: failed } = useNewest('FAILED', () => endpoint.id);
const { data: retrying } = useNewest('RETRYING', () => endpoint.id);
const newest = computed(() => failed.value ?? retrying.value);
/** Already before the newest one is there, so that nothing moves when it comes. */
const hasFailed = computed(() => (failed.value === undefined ? !!activity?.failed : failed.value !== null));

const health = computed(() => endpoint.health);
const urgent = computed(() => isUrgent(endpoint, now.value));
const message = computed(() => findMessage(health.value.lastExcerpt ?? '')?.message);
const last = computed(() => answered({ status: health.value.lastStatus, failure: health.value.lastFailure }));
const since = computed(() => {
    const at = health.value.failingSince;
    if (at === null) return '';
    return now.value - Date.parse(at) < DAY ? clockNear(at, now.value) : day(at);
});
const deadline = computed(() => {
    const at = health.value.disableAt;
    if (at === null) return '';
    return urgent.value
        ? `One success before ${clockNear(at, now.value)} keeps the endpoint on.`
        : `Without a success it is disabled on ${day(at)} at ${clock(at)}.`;
});

const isOpen = ref(false);

function onReplayOne() {
    if (!failed.value) return;
    emit('replayed');
    replayOne(failed.value.id);
}

function onReplayRange(replay: RangeReplay) {
    emit('replayed');
    followRange(replay);
}
</script>

<template>
    <Recovered
        v-if="endpoint.state === 'HEALTHY'"
        :name="name"
        :endpoint="endpoint"
        :activity="activity"
        :news="news"
        :arrived="arrived"
        :disable-at="disableAt"
        @open="isOpen = true"
    />
    <DisabledFacts
        v-else-if="endpoint.state === 'DISABLED'"
        :endpoint="endpoint"
        :name="name"
        :message="message"
        :others="others"
    />
    <section v-else class="card urgent" aria-labelledby="trouble">
        <h1 id="trouble">
            <EndpointName :id="endpoint.id" :name="name" />{{ ' ' }}
            <template v-if="urgent">
                will be disabled in <span class="left">{{ roughly(timeLeft(endpoint, now) ?? 0) }}</span>
            </template>
            <template v-else>{{ endpoint.state === 'FAILING' ? 'is failing' : 'does not answer' }}</template>
        </h1>
        <div class="columns">
            <div class="reason">
                <Said :sign="endpoint.state === 'FAILING' ? 'failed' : 'held'">
                    Nothing has arrived since {{ since }}.
                    {{ health.lastStatus ? `It answers ${last}.` : `${last}.` }}{{ ' ' }}
                    <RouterLink v-if="newest" class="newest" :to="`/deliveries/${newest.id}`"
                        >See the newest failure</RouterLink
                    ><span v-else-if="failed === undefined" class="newest coming" aria-hidden="true"
                        >See the newest failure</span
                    >
                </Said>
                <p v-if="message" class="quote">{{ message }}</p>
                <ReplayNews class="news" :news="news">
                    <template v-if="hasFailed && maySend">Repair it, then replay one delivery. </template
                    >{{ deadline }}
                </ReplayNews>
                <div v-if="hasFailed && maySend" class="buttons">
                    <button type="button" class="button one" :disabled="isWaiting" @click="onReplayOne">
                        {{
                            isWaiting
                                ? 'Newest failure queued'
                                : isOne
                                  ? 'Replay it again'
                                  : 'Replay newest failure'
                        }}
                    </button>
                    <button type="button" class="button plain" @click="isOpen = true">
                        Replay a time range
                    </button>
                </div>
            </div>
            <div class="day"><slot /></div>
        </div>
    </section>
    <RangeDialog
        v-if="isOpen"
        :endpoint="endpoint"
        :name="name"
        @close="isOpen = false"
        @replayed="onReplayRange"
    />
</template>

<style scoped>
.left {
    color: var(--bad);
    white-space: nowrap;
}

.columns {
    margin-top: 24px;
}

.reason,
.day {
    min-width: 0;
}

.day {
    align-self: end;
}

.newest {
    white-space: nowrap;
}

.coming {
    visibility: hidden;
}

.quote {
    margin-top: 12px;
}

.news {
    margin: 18px 0 20px;
}

.news:last-child {
    margin-bottom: 0;
}

.one {
    min-width: 232px;
}

@media (max-width: 640px) {
    .columns {
        margin-top: 12px;
        gap: 20px;
    }

    .quote {
        margin-top: 10px;
    }

    .news {
        margin: 12px 0 14px;
    }

    .day {
        border-top: 1px solid var(--line);
        padding-top: 14px;
    }
}
</style>
