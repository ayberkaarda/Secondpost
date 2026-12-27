<script setup lang="ts">
import { computed } from 'vue';
import { now } from '../api/connection';
import type { Delivery } from '../api/client';
import { useDelivery, useEndpoints, useRole } from '../api/queries';
import { useNames } from '../names';
import ReplayNews from '../replay/ReplayNews.vue';
import { useReplay } from '../replay/useReplay';
import { clockNear, dayAndClock } from '../time';
import BackLink from '../ui/BackLink.vue';
import Copy from '../ui/Copy.vue';
import Failure from '../ui/Failure.vue';
import Loading from '../ui/Loading.vue';
import Said from '../ui/Said.vue';
import { answered, count, isSuccess } from '../words';
import AnswerExcerpt from './AnswerExcerpt.vue';
import { common } from './attempts';
import AttemptTable from './AttemptTable.vue';
import { findMessage } from './excerpt';
import ReceiverChecks from './ReceiverChecks.vue';

const { id } = defineProps<{ id: string }>();

const { data, error, refetch } = useDelivery(() => id);
const delivery = computed(() => data.value?.delivery);
const attempts = computed(() => data.value?.attempts ?? []);
const last = computed(() => attempts.value.at(-1));

const { data: endpoints } = useEndpoints();
const endpoint = computed(() => endpoints.value?.find((one) => one.id === delivery.value?.endpointId));
const nameOf = useNames();
const name = computed(() => (delivery.value ? nameOf(delivery.value.url) : ''));

const { isKnown, maySend } = useRole();
const { replayOne, isWaiting, news } = useReplay(() => endpoint.value);

function title({ state, attempts: number }: Delivery): string {
    switch (state) {
        case 'DELIVERED':
            return number <= 1 ? 'Delivered at the first attempt' : `Delivered after ${number} attempts`;
        case 'FAILED':
            return number === 0
                ? 'Failed without an attempt'
                : `Not delivered after ${count(number, 'attempt')}`;
        case 'RETRYING':
            return 'Not delivered yet';
        case 'HELD':
            return 'Held until a probe succeeds';
        case 'QUEUED':
            return 'Waiting to be sent';
        case 'SENDING':
            return 'On its way';
        case 'CANCELLED':
            return 'Cancelled';
    }
}

/** The address in two parts, so that a long one breaks between them. */
const address = computed(() => {
    const { origin, pathname, search } = new URL(delivery.value?.url ?? 'http://unknown');
    return [origin, pathname + search];
});

const failures = computed(() => attempts.value.filter(({ status }) => !isSuccess(status)));
const summary = computed(() => {
    if (!last.value || isSuccess(last.value.status)) return '';
    const what = answered({ ...last.value, millis: undefined });
    const isSame = common(attempts.value.map((one) => answered({ ...one, millis: undefined }))) !== undefined;
    if (last.value.status === null)
        return isSame && failures.value.length > 1 ? `Each time: ${what}.` : `${what}.`;
    return isSame && failures.value.length > 1
        ? `Every attempt was answered ${what}`
        : `The last attempt was answered ${what}`;
});
const message = computed(() => findMessage(last.value?.excerpt ?? '')?.message);

const advice = computed(() => {
    const state = delivery.value?.state;
    const health = endpoint.value?.health;
    if (state === 'CANCELLED' || !endpoint.value)
        return 'The endpoint was deleted, so nothing is sent to it.';
    if (state === 'DELIVERED') return 'It has arrived. A replay sends it once more with the same ID.';
    if (state !== 'FAILED') return '';
    if (endpoint.value.state === 'DISABLED')
        return `${name.value} is disabled. Enable it before you replay this.`;
    if (endpoint.value.state === 'HEALTHY') return `${name.value} is working now, so a replay should arrive.`;
    return health?.lastStatus
        ? `${name.value} still answers ${health.lastStatus}. Repair it first, or this replay fails too.`
        : `${name.value} still does not answer. Repair it first, or this replay fails too.`;
});
const canReplay = computed(
    () =>
        maySend.value &&
        endpoint.value !== undefined &&
        endpoint.value.state !== 'DISABLED' &&
        (delivery.value?.state === 'FAILED' || delivery.value?.state === 'DELIVERED' || isWaiting.value),
);
</script>

<template>
    <BackLink>All deliveries</BackLink>
    <Failure v-if="error && !data" :error="error" @retry="refetch" />
    <Loading v-else-if="!delivery || !endpoints || !isKnown" />
    <div v-else class="paper">
        <section class="card urgent" aria-labelledby="title">
            <h1 id="title">{{ title(delivery) }}</h1>
            <div class="columns">
                <div>
                    <dl class="facts">
                        <div>
                            <dt>Message</dt>
                            <dd class="mono">
                                {{ delivery.messageId }} <Copy :text="delivery.messageId" what="message ID" />
                            </dd>
                        </div>
                        <div>
                            <dt>Event</dt>
                            <dd>{{ delivery.type }}</dd>
                        </div>
                        <div>
                            <dt>To</dt>
                            <dd>
                                <RouterLink v-if="endpoint" class="name" :to="`/endpoints/${endpoint.id}`"
                                    >{{ address[0] }}<wbr />{{ address[1] }}</RouterLink
                                >
                                <template v-else>{{ address[0] }}<wbr />{{ address[1] }}</template>
                            </dd>
                        </div>
                        <div>
                            <dt>Accepted</dt>
                            <dd>{{ dayAndClock(delivery.createdAt) }}</dd>
                        </div>
                        <div
                            v-if="
                                delivery.nextAttemptAt &&
                                (delivery.state === 'RETRYING' || delivery.state === 'HELD')
                            "
                        >
                            <dt>{{ delivery.state === 'HELD' ? 'Next probe' : 'Next attempt' }}</dt>
                            <dd>{{ clockNear(delivery.nextAttemptAt, now) }}</dd>
                        </div>
                    </dl>
                    <Said v-if="summary" sign="failed" class="summary">{{ summary }}</Said>
                    <p v-if="message && !isSuccess(last?.status)" class="quote">{{ message }}</p>
                    <!-- A replay that fails may be the last straw. -->
                    <ReplayNews
                        v-if="advice || news"
                        class="news"
                        :news="endpoint?.state === 'DISABLED' ? null : news"
                        >{{ advice }}</ReplayNews
                    >
                    <div v-if="canReplay" class="buttons">
                        <button
                            type="button"
                            class="button replay"
                            :class="{ plain: delivery.state === 'DELIVERED' }"
                            :disabled="isWaiting"
                            @click="replayOne(delivery.id)"
                        >
                            {{
                                isWaiting
                                    ? 'Replay queued'
                                    : news
                                      ? 'Replay it again'
                                      : 'Replay this delivery'
                            }}
                        </button>
                    </div>
                </div>
                <AttemptTable
                    v-if="attempts.length > 0"
                    :attempts="attempts"
                    :created-at="delivery.createdAt"
                />
                <p v-else class="quiet">No attempt was made.</p>
            </div>
        </section>
        <div v-if="last" class="columns below">
            <AnswerExcerpt :attempts="attempts" />
            <ReceiverChecks :attempt="last" :endpoint-id="delivery.endpointId" />
        </div>
    </div>
</template>

<style scoped>
.columns > * {
    min-width: 0;
}

.card .columns {
    margin-top: 26px;
}

.facts {
    margin-bottom: 22px;
}

.summary {
    margin-bottom: 10px;
}

.news {
    margin: 18px 0;
}

.replay {
    min-width: 220px;
}

.below {
    padding: 34px var(--side);
    gap: 40px 72px;
}

@media (max-width: 640px) {
    .card .columns {
        margin-top: 14px;
        gap: 22px;
    }

    .facts {
        margin-bottom: 14px;
    }

    .news {
        margin: 14px 0;
    }

    /* The answer is below in full. */
    .summary,
    .summary + .quote {
        display: none;
    }

    .below {
        padding: 20px 0 8px;
        gap: 0;
    }

    .below > * {
        padding: 0 var(--side) 18px;
    }

    .below > * + * {
        border-top: 1px solid var(--line);
        padding-top: 18px;
    }
}
</style>
