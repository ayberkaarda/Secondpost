<script setup lang="ts">
import { computed } from 'vue';
import type { Attempt } from '../api/client';
import Sign from '../ui/Sign.vue';
import { useIsPhone } from '../ui/media';
import { answered, isSuccess } from '../words';
import { stepsOf, triedFor } from './attempts';

/** Every attempt, how long the schedule waited before it, and the answer. */
const { attempts, createdAt } = defineProps<{ attempts: Attempt[]; createdAt: string }>();
const steps = computed(() => stepsOf(attempts, createdAt));
const isPhone = useIsPhone();

const sign = ({ status }: Attempt) => (isSuccess(status) ? 'done' : 'failed');
</script>

<template>
    <div>
        <h2>{{ triedFor(attempts) }}</h2>
        <ol v-if="isPhone">
            <li v-for="{ attempt, sent, shortWait } in steps" :key="attempt.number">
                <strong>{{ attempt.number }}</strong>
                <span>{{ sent }}</span>
                <span class="quiet">{{ shortWait }}</span>
                <span class="answer"
                    ><Sign :name="sign(attempt)" :size="15" />{{
                        answered({ ...attempt, millis: undefined })
                    }}</span
                >
            </li>
        </ol>
        <!-- Between a phone and a wide screen it can be wider than its column. -->
        <div v-else class="scroll" tabindex="0" role="group" aria-label="Attempts">
            <table class="table">
                <thead>
                    <tr>
                        <th scope="col" class="number">Attempt</th>
                        <th scope="col" class="sent">Sent</th>
                        <th scope="col" class="wait">Waited before it</th>
                        <th scope="col">Answer</th>
                    </tr>
                </thead>
                <tbody>
                    <tr v-for="{ attempt, sent, wait, part } in steps" :key="attempt.number">
                        <th scope="row">{{ attempt.number }}</th>
                        <td>{{ sent }}</td>
                        <td>
                            <span class="waited">
                                <span
                                    v-if="part !== null"
                                    class="bar"
                                    aria-hidden="true"
                                    :style="{ width: `${Math.max(3, part * 41)}%` }"
                                />
                                {{ wait }}
                            </span>
                        </td>
                        <td>
                            <span class="answer"
                                ><Sign :name="sign(attempt)" :size="16" />{{ answered(attempt) }}</span
                            >
                        </td>
                    </tr>
                </tbody>
            </table>
        </div>
    </div>
</template>

<style scoped>
h2 {
    font-size: 20px;
    line-height: 28px;
    font-weight: 600;
    margin-bottom: 14px;
}

.scroll {
    overflow-x: auto;
}

.table {
    min-width: 560px;
    font-size: 17px;
}

.table tbody th {
    font-weight: 600;
}

.table td:last-child {
    padding-right: 0;
}

.number {
    width: 14%;
}

.sent {
    width: 18%;
}

.wait {
    width: 47%;
}

.waited {
    display: flex;
    align-items: center;
    gap: 12px;
}

.bar {
    flex: none;
    height: 10px;
    border-radius: 2px;
    background: var(--wait-bar);
}

.answer {
    display: inline-flex;
    gap: 8px;
    align-items: center;
    vertical-align: middle;
}

li {
    display: grid;
    grid-template-columns: 18px auto minmax(0, 1fr) auto;
    gap: 0 10px;
    align-items: center;
    min-height: 39px;
    border-top: 1px solid var(--line);
    font-size: 15px;
    line-height: 20px;
}

li span:nth-child(2) {
    min-width: 66px;
}

@media (max-width: 640px) {
    h2 {
        font-size: 18px;
        line-height: 24px;
        margin-bottom: 8px;
    }
}
</style>
