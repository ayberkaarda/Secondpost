<script setup lang="ts">
import { answeredAt, trouble } from '../api/connection';
import { useMe } from '../api/queries';
import { key, signOut } from '../session';
import { clock, day, hourAndMinute } from '../time';
import Logo from '../ui/Logo.vue';
import { useIsPhone } from '../ui/media';

/** Whose data this is, and how old it is. */
const { data: me } = useMe();
const isPhone = useIsPhone();

function asOf(at: number) {
    return isPhone.value
        ? `${day(at)} ${hourAndMinute(at)} UTC`
        : `${day(at)} ${new Date(at).getUTCFullYear()}, ${clock(at)} UTC`;
}
</script>

<template>
    <header>
        <div class="who">
            <RouterLink to="/" class="logo"><Logo /></RouterLink>
            <span v-if="key && me && !isPhone">{{ me.tenant }}</span>
        </div>
        <div v-if="key" class="when">
            <span v-if="isPhone" class="tenant">{{ me?.tenant }}</span>
            <span role="status">
                <span v-if="trouble" class="trouble">{{ trouble }}</span>{{ ' ' }}
                <template v-if="answeredAt"
                    >{{ trouble && !isPhone ? 'Last answer: ' : '' }}{{ asOf(answeredAt) }}</template
                >
            </span>
            <button type="button" @click="signOut()">Sign out</button>
        </div>
    </header>
</template>

<style scoped>
header {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
    align-items: center;
    gap: 8px 28px;
    min-height: 69px;
    padding: 20px 0;
    font-size: 16px;
    line-height: 24px;
    color: var(--slate);
}

.who,
.when {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 4px 28px;
}

.when {
    gap: 4px 16px;
}

.logo {
    display: block;
    position: relative;
}

.trouble {
    color: var(--bad);
    font-weight: 600;
}

button {
    position: relative;
    padding: 0 8px;
    border: 1px solid var(--slate);
    border-radius: 5px;
    background: none;
    white-space: nowrap;
}

/* Easy to hit, without making the line higher. */
.logo::after,
button::after {
    content: '';
    position: absolute;
    inset: -11px -8px;
}

@media (hover: hover) and (pointer: fine) {
    button:hover {
        color: var(--ink);
        border-color: var(--ink);
    }
}

@media (max-width: 640px) {
    header {
        flex-wrap: nowrap;
        gap: 16px;
        min-height: 66px;
        padding: 14px 4px 12px;
        font-size: 14px;
        line-height: 20px;
    }

    .when {
        display: grid;
        grid-template-columns: auto auto;
        /* The second line has its place before anything has answered. */
        grid-auto-rows: minmax(20px, auto);
        justify-content: end;
        align-items: center;
        gap: 0 12px;
        text-align: right;
    }

    .when > span {
        grid-column: 1;
        overflow-wrap: anywhere;
    }

    .tenant {
        min-height: 20px;
    }

    .when button {
        grid-column: 2;
        grid-row: 1 / span 2;
        padding: 2px 8px;
    }
}

@media (max-width: 360px) {
    header {
        flex-wrap: wrap;
    }

    .when {
        grid-template-columns: minmax(0, 1fr) auto;
        width: 100%;
        text-align: left;
    }
}
</style>
