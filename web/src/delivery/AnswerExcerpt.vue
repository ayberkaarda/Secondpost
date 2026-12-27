<script setup lang="ts">
import { computed } from 'vue';
import type { Attempt } from '../api/client';
import { amount } from '../words';
import Breakable from '../ui/Breakable.vue';
import { common } from './attempts';
import { findMessage } from './excerpt';

/** The beginning of the last answer, as it was sent. */
const { attempts } = defineProps<{ attempts: Attempt[] }>();

const last = computed(() => attempts.at(-1));
const parts = computed(() => findMessage(last.value?.excerpt ?? ''));

/** The service reads no more than this. */
const MOST = 65_536;

const note = computed(() => {
    if (!last.value) return '';
    const { excerpt, bytes } = last.value;
    const length = Array.from(excerpt).length;
    const size = bytes >= MOST ? 'more than 64 KB' : `${amount(bytes)} bytes`;
    const what =
        new TextEncoder().encode(excerpt).length < bytes ? `First ${length} characters of ${size}` : size;
    if (attempts.length < 2) return what;
    return common(attempts.map((attempt) => attempt.excerpt)) === undefined
        ? `${what}, attempt ${last.value.number}`
        : `${what}, the same on all ${attempts.length} attempts`;
});
</script>

<template>
    <section aria-labelledby="answer">
        <h2 id="answer" class="section-title">What it answered</h2>
        <template v-if="last?.excerpt">
            <p class="quiet small note">{{ note }}</p>
            <p class="text">
                <template v-if="parts"
                    ><Breakable :text="parts.before" /><mark>{{ parts.marked }}</mark
                    ><Breakable :text="parts.after" /></template
                ><Breakable v-else :text="last.excerpt" />
            </p>
        </template>
        <p v-else class="quiet small note">
            {{
                last
                    ? last.status
                        ? 'The answer had no body.'
                        : 'There was no answer.'
                    : 'Nothing was sent yet.'
            }}
        </p>
    </section>
</template>

<style scoped>
.note {
    margin: 4px 0 14px;
}

.text {
    font-family: var(--mono);
    font-size: 15px;
    line-height: 24px;
    overflow-wrap: anywhere;
    white-space: pre-wrap;
    background: var(--white);
    border: 1px solid var(--line);
    border-radius: 8px;
    padding: 16px 18px;
}

mark {
    background: var(--airmail);
    color: inherit;
    font-weight: 600;
}

@media (max-width: 640px) {
    .note {
        margin: 2px 0 10px;
    }

    .text {
        font-size: 13px;
        line-height: 20px;
        background: none;
        border: 0;
        border-radius: 0;
        padding: 0;
    }
}
</style>
