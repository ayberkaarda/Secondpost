<script setup lang="ts">
import { computed, ref } from 'vue';
import { Refused } from '../api/client';
import { now } from '../api/connection';
import { useActivity, useEndpoints, useRole } from '../api/queries';
import DayChart from '../chart/DayChart.vue';
import { peak, scaleOf } from '../chart/histogram';
import { findMessage } from '../delivery/excerpt';
import DeliveryLog from '../log/DeliveryLog.vue';
import { useNames } from '../names';
import { stateSentence } from '../overview/trouble';
import RangeDialog from '../replay/RangeDialog.vue';
import ReplayNews from '../replay/ReplayNews.vue';
import { useReplay } from '../replay/useReplay';
import { dayAndClock } from '../time';
import BackLink from '../ui/BackLink.vue';
import Breakable from '../ui/Breakable.vue';
import Failure from '../ui/Failure.vue';
import Loading from '../ui/Loading.vue';
import { useIsPhone } from '../ui/media';
import Said from '../ui/Said.vue';
import { answered, ENDPOINT_SIGNS } from '../words';
import EnableButton from './EnableButton.vue';
import SecretList from './SecretList.vue';

const { id } = defineProps<{ id: string }>();

const endpoints = useEndpoints();
const activity = useActivity();
const nameOf = useNames();
const isPhone = useIsPhone();
const { isKnown, maySend } = useRole();

const endpoint = computed(() => endpoints.data.value?.find((one) => one.id === id));
const own = computed(() => activity.data.value?.endpoints.find(({ endpointId }) => endpointId === id));
const problem = computed(() => {
    const error = endpoints.error.value ?? activity.error.value;
    if (error && !(endpoints.data.value && activity.data.value)) return error;
    if (endpoints.data.value && !endpoint.value)
        return new Refused(404, 'not_found', 'The endpoint was deleted, or the address is wrong.');
    return null;
});
function reload() {
    void endpoints.refetch();
    void activity.refetch();
}

const name = computed(() => (endpoint.value ? nameOf(endpoint.value.url) : ''));
const health = computed(() => endpoint.value?.health);
const message = computed(() =>
    endpoint.value?.state === 'HEALTHY' ? undefined : findMessage(health.value?.lastExcerpt ?? '')?.message,
);

// The height stays what it was at first, so that the page does not jump.
const heights: Record<string, number> = {};
const scale = computed(() => {
    const found = scaleOf({ own: peak(own.value?.hours ?? []) }, isPhone.value ? 48 : 80, heights);
    if (own.value) Object.assign(heights, found.heights);
    return found;
});

const isOpen = ref(false);
const { followRange, news } = useReplay(() => endpoint.value);
</script>

<template>
    <BackLink>All endpoints</BackLink>
    <Failure v-if="problem" :error="problem" @retry="reload" />
    <Loading v-else-if="!endpoint || !activity.data.value || !isKnown" />
    <template v-else>
        <div class="paper">
            <section class="card urgent" aria-labelledby="title">
                <h1 id="title">{{ name }}</h1>
                <div class="columns top">
                    <div>
                        <Said :sign="ENDPOINT_SIGNS[endpoint.state]">{{ stateSentence(endpoint, now) }}</Said>
                        <p v-if="message" class="quote">{{ message }}</p>
                        <dl class="facts">
                            <div>
                                <dt>Address</dt>
                                <dd><Breakable :text="endpoint.url" /></dd>
                            </div>
                            <div v-if="endpoint.description">
                                <dt>Description</dt>
                                <dd>{{ endpoint.description }}</dd>
                            </div>
                            <div>
                                <dt>Created</dt>
                                <dd>{{ dayAndClock(endpoint.createdAt) }}</dd>
                            </div>
                            <div v-if="health?.lastSuccessAt">
                                <dt>Last success</dt>
                                <dd>{{ dayAndClock(health.lastSuccessAt) }}</dd>
                            </div>
                            <div v-if="health?.lastAttemptAt">
                                <dt>Last answer</dt>
                                <dd>
                                    {{
                                        answered({ status: health.lastStatus, failure: health.lastFailure })
                                    }}, on
                                    {{ dayAndClock(health.lastAttemptAt) }}
                                </dd>
                            </div>
                            <div v-if="health?.disableAt">
                                <dt>Disabled on</dt>
                                <dd>{{ dayAndClock(health.disableAt) }}, unless a delivery arrives before</dd>
                            </div>
                        </dl>
                    </div>
                    <div class="day">
                        <DayChart
                            v-if="own"
                            :activity="own"
                            :name="name"
                            :since="activity.data.value.since"
                            :step="scale.step"
                            :height="scale.heights['own'] ?? 0"
                            large
                            axis
                        />
                        <p v-else class="quiet">Nothing was sent in the last 24 hours.</p>
                        <div
                            v-if="maySend && endpoint.state !== 'DISABLED' && endpoint.health.lastAttemptAt"
                            class="replay"
                        >
                            <button type="button" class="button plain" @click="isOpen = true">
                                Replay a time range
                            </button>
                            <ReplayNews v-if="news" :news="news" />
                        </div>
                    </div>
                </div>
                <EnableButton :endpoint="endpoint" />
            </section>
            <div class="columns below">
                <SecretList :endpoint="endpoint" :name="name" />
                <section aria-labelledby="events">
                    <h2 id="events" class="section-title">Events it gets</h2>
                    <p class="quiet small note">Each event of these types becomes one delivery</p>
                    <ul>
                        <li v-for="type in endpoint.eventTypes" :key="type">{{ type }}</li>
                    </ul>
                </section>
            </div>
        </div>
        <DeliveryLog :activities="own ? [own] : []" :since="activity.data.value.since" :endpoint="id" />
        <RangeDialog
            v-if="isOpen"
            :endpoint="endpoint"
            :name="name"
            @close="isOpen = false"
            @replayed="followRange"
        />
    </template>
</template>

<style scoped>
.columns > * {
    min-width: 0;
}

.top {
    margin-top: 24px;
}

.quote {
    margin-top: 12px;
}

.facts {
    margin-top: 22px;
}

.replay {
    display: grid;
    gap: 16px;
    justify-items: start;
    margin-top: 28px;
}

.below {
    padding: 34px var(--side);
    gap: 40px 72px;
}

.note {
    margin: 4px 0 14px;
}

li {
    padding: 10px 0;
    border-top: 1px solid var(--line);
    font-size: 17px;
    line-height: 25px;
    overflow-wrap: anywhere;
}

@media (max-width: 640px) {
    .top {
        margin-top: 12px;
    }

    .facts {
        margin-top: 16px;
    }

    .replay {
        justify-items: stretch;
        margin-top: 20px;
    }

    .below {
        padding: 20px var(--side) 18px;
        gap: 28px;
    }

    .note {
        margin: 2px 0 10px;
    }

    li {
        font-size: 15px;
        line-height: 22px;
    }
}
</style>
