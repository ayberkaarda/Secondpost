<script setup lang="ts">
import { computed } from 'vue';
import type { Attempt } from '../api/client';
import { useSecrets } from '../api/queries';
import { clock, day } from '../time';
import { hint, signers } from './attempts';

/** What the receiver does with the headers of an attempt before it believes the message. */
const { attempt, endpointId } = defineProps<{ attempt: Attempt; endpointId: string }>();

const { data: secrets } = useSecrets(() => endpointId);

const header = (name: string) =>
    Object.entries(attempt.headers).find(([key]) => key.toLowerCase() === name.toLowerCase())?.[1];
const timestamp = computed(() => header('Webhook-Timestamp'));
const signatures = computed(() => header('Webhook-Signature')?.split(' ') ?? []);
const id = computed(() => header('Webhook-Id'));

const signedWith = computed(() => {
    const number = signatures.value.length;
    const known = signers(attempt, number, secrets.value ?? []);
    if (number < 2) return known?.[0] ? `With the secret ${hint(known[0])}.` : '';
    const [current, old] = known ?? [];
    if (!current || !old?.expiresAt) return 'One match is enough: during a rotation each secret signs.';
    return (
        `One match is enough: the first uses the new secret ${hint(current)}, the second the old ${hint(old)}, ` +
        `which stops on ${day(old.expiresAt)} at ${clock(old.expiresAt)}.`
    );
});
</script>

<template>
    <section aria-labelledby="checks">
        <h2 id="checks" class="section-title">How the receiver checks it</h2>
        <p class="quiet small note">Headers of attempt {{ attempt.number }}</p>
        <ol v-if="timestamp && id && signatures.length > 0">
            <li>
                <h3>1. Is it recent?</h3>
                <p class="header">Webhook-Timestamp: {{ timestamp }}</p>
                <p class="quiet small">Reject the request if this is more than 5 minutes old.</p>
            </li>
            <li>
                <h3>2. Is it ours?</h3>
                <p class="header">
                    Webhook-Signature: <span v-for="one in signatures" :key="one">{{ one }}{{ ' ' }}</span>
                </p>
                <p class="quiet small">HMAC-SHA256 over message ID, timestamp and body. {{ signedWith }}</p>
            </li>
            <li>
                <h3>3. Is it new?</h3>
                <p class="header">Webhook-Id: {{ id }}</p>
                <p class="quiet small">Skip it if this ID was already handled. Replays keep the ID.</p>
            </li>
        </ol>
        <p v-else class="quiet small">The headers of this attempt were not recorded.</p>
    </section>
</template>

<style scoped>
.note {
    margin: 4px 0 14px;
}

li {
    padding: 14px 0 16px;
    border-top: 1px solid var(--line);
}

h3 {
    font-size: 18px;
    line-height: 26px;
    font-weight: 600;
}

.header {
    margin: 4px 0;
    font-family: var(--mono);
    font-size: 15px;
    line-height: 23px;
    overflow-wrap: anywhere;
}

.header span {
    display: block;
}

@media (max-width: 640px) {
    h3 {
        font-size: 16px;
        line-height: 24px;
    }

    .header {
        font-size: 13px;
        line-height: 20px;
    }
}
</style>
