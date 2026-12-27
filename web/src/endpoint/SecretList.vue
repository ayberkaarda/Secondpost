<script setup lang="ts">
import { ref } from 'vue';
import type { Endpoint } from '../api/client';
import { now } from '../api/connection';
import { useRole, useSecrets } from '../api/queries';
import { hint } from '../delivery/attempts';
import { clockNear, dayAndClock } from '../time';
import Said from '../ui/Said.vue';
import RotateDialog from './RotateDialog.vue';

/** The secrets that sign now. Nobody can read them here, only recognize them. */
const { endpoint } = defineProps<{ endpoint: Endpoint; name: string }>();
const { data: secrets, error } = useSecrets(() => endpoint.id);
const { isAdmin } = useRole();
const isOpen = ref(false);
</script>

<template>
    <section aria-labelledby="secrets">
        <h2 id="secrets" class="section-title">Signing secrets</h2>
        <p class="quiet small note">
            {{
                secrets?.length === 2
                    ? 'Both sign every request until the old one stops'
                    : 'Signs every request'
            }}
        </p>
        <Said v-if="error && !secrets" sign="failed">{{ error.message }}</Said>
        <ul>
            <li v-for="secret in secrets" :key="secret.id">
                <span class="mono">{{ hint(secret) }}</span>
                <span class="quiet">{{
                    secret.expiresAt
                        ? `Old, stops ${clockNear(secret.expiresAt, now)}`
                        : `In use since ${dayAndClock(secret.createdAt)}`
                }}</span>
            </li>
        </ul>
        <button v-if="isAdmin && secrets" type="button" class="button plain" @click="isOpen = true">
            Rotate the secret
        </button>
        <RotateDialog
            v-if="isOpen"
            :endpoint="endpoint"
            :name="name"
            :secrets="secrets ?? []"
            @close="isOpen = false"
        />
    </section>
</template>

<style scoped>
.note {
    margin: 4px 0 14px;
}

ul {
    border-bottom: 1px solid var(--line);
    margin-bottom: 20px;
}

li {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
    gap: 0 20px;
    padding: 10px 0;
    border-top: 1px solid var(--line);
    font-size: 17px;
    line-height: 25px;
}

@media (max-width: 640px) {
    .note {
        margin: 2px 0 10px;
    }

    li {
        font-size: 15px;
        line-height: 22px;
    }

    .button {
        width: 100%;
    }
}
</style>
