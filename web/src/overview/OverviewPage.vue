<script setup lang="ts">
import { computed, ref, shallowReactive, watch } from 'vue';
import type { Endpoint } from '../api/client';
import { now } from '../api/connection';
import { useActivity, useEndpoints, useRole } from '../api/queries';
import DayChart from '../chart/DayChart.vue';
import { peak, scaleOf } from '../chart/histogram';
import DeliveryLog from '../log/DeliveryLog.vue';
import { useNames } from '../names';
import Failure from '../ui/Failure.vue';
import Loading from '../ui/Loading.vue';
import { useIsPhone } from '../ui/media';
import AllWell from './AllWell.vue';
import EndpointRow from './EndpointRow.vue';
import NothingYet from './NothingYet.vue';
import Trouble from './Trouble.vue';
import { mostUrgent } from './trouble';

const endpoints = useEndpoints();
const activity = useActivity();
const nameOf = useNames();
const isPhone = useIsPhone();
const { isKnown } = useRole();

const all = computed(() => endpoints.data.value ?? []);
const activityOf = ({ id }: Endpoint) =>
    activity.data.value?.endpoints.find(({ endpointId }) => endpointId === id);
const isLoaded = computed(
    () => endpoints.data.value !== undefined && activity.data.value !== undefined && isKnown.value,
);
const error = computed(() => endpoints.error.value ?? activity.error.value);

function reload() {
    void endpoints.refetch();
    void activity.refetch();
}

/** The endpoint of a replay that somebody asked for here. It stays on top, also if that has helped. */
const followed = ref<string>();
const first = computed(
    () => all.value.find(({ id }) => id === followed.value) ?? mostUrgent(all.value, now.value),
);
const others = computed(() => all.value.filter(({ id }) => id !== first.value?.id));

/** Nobody has sent anything, neither today nor before. */
const isNew = computed(
    () =>
        activity.data.value?.endpoints.length === 0 &&
        all.value.every(({ health }) => health.lastAttemptAt === null),
);
const isWell = computed(() => all.value.every(({ state }) => state === 'HEALTHY'));

// All charts have one scale, and each keeps the height that it had at first.
const heights = shallowReactive<Record<string, number>>({});
const scale = computed(() => {
    const charts = activity.data.value?.endpoints ?? [];
    const peaks = Object.fromEntries(charts.map(({ endpointId, hours }) => [endpointId, peak(hours)]));
    return scaleOf(peaks, isPhone.value ? 48 : 80, heights);
});
watch(scale, (found) => Object.assign(heights, found.heights));
watch(isPhone, () => {
    for (const id of Object.keys(heights)) Reflect.deleteProperty(heights, id);
});
</script>

<template>
    <Failure v-if="error && !isLoaded" :error="error" @retry="reload" />
    <Loading v-else-if="!isLoaded" />
    <NothingYet v-else-if="isNew" :endpoints="all" />
    <template v-else-if="activity.data.value">
        <div class="paper">
            <Trouble
                v-if="first"
                :key="first.id"
                :endpoint="first"
                :name="nameOf(first.url)"
                :activity="activityOf(first)"
                :others="isWell ? 0 : others.filter(({ state }) => state === 'HEALTHY').length"
                @replayed="followed = first.id"
            >
                <DayChart
                    v-if="activityOf(first)"
                    :activity="activityOf(first)!"
                    :name="nameOf(first.url)"
                    :since="activity.data.value.since"
                    :step="scale.step"
                    :height="scale.heights[first.id] ?? 0"
                    large
                    axis
                />
            </Trouble>
            <AllWell v-else :activity="activity.data.value" :endpoints="all.length" />
            <EndpointRow
                v-for="(endpoint, index) in others"
                :key="endpoint.id"
                :endpoint="endpoint"
                :name="nameOf(endpoint.url)"
                :brief="isWell && !first && activityOf(endpoint) !== undefined"
            >
                <DayChart
                    v-if="activityOf(endpoint)"
                    :activity="activityOf(endpoint)!"
                    :name="nameOf(endpoint.url)"
                    :since="activity.data.value.since"
                    :step="scale.step"
                    :height="scale.heights[endpoint.id] ?? 0"
                    :axis="index === others.length - 1"
                />
                <p v-else class="quiet small">Nothing in the last 24 hours</p>
            </EndpointRow>
        </div>
        <DeliveryLog :activities="activity.data.value.endpoints" :since="activity.data.value.since" />
    </template>
</template>
