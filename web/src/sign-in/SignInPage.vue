<script setup lang="ts">
import { computed, ref, useTemplateRef } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { answer, api, bearer, Refused } from '../api/client';
import { signIn, wasRefused } from '../session';
import Said from '../ui/Said.vue';

const key = ref('');
const problem = ref(wasRefused.value ? 'The service does not accept this key any more.' : '');
const isBusy = ref(false);
const input = useTemplateRef('input');
const route = useRoute();
const router = useRouter();

const target = computed(() => {
    const to = route.query['to'];
    // Only pages of the console.
    return typeof to === 'string' && /^\/(?![/\\])/.test(to) ? to : '/';
});

async function submit() {
    const candidate = key.value.trim();
    if (!candidate || isBusy.value) return;
    isBusy.value = true;
    problem.value = '';
    try {
        await answer(api.GET('/v1/me', { headers: { Authorization: bearer(candidate) } }));
        signIn(candidate);
        await router.replace(target.value);
    } catch (error) {
        if (!(error instanceof Error)) throw error;
        problem.value =
            error instanceof Refused && error.status === 401
                ? 'There is no such key, or it was revoked.'
                : error.message;
        input.value?.focus();
    } finally {
        isBusy.value = false;
    }
}
</script>

<template>
    <section class="card" aria-labelledby="title">
        <h1 id="title">Sign in with an API key</h1>
        <p class="intro">
            The key decides what you see and what you may do. It stays in this tab and is forgotten when you
            close it.
        </p>
        <form @submit.prevent="submit">
            <label for="key">API key</label>
            <div class="line">
                <!-- Not a password: the browser should not offer to keep it. -->
                <input
                    id="key"
                    ref="input"
                    v-model="key"
                    type="password"
                    autocomplete="off"
                    autocapitalize="off"
                    spellcheck="false"
                    autofocus
                    :aria-invalid="problem !== ''"
                    aria-describedby="problem"
                />
                <button type="submit" class="button" :disabled="isBusy">Sign in</button>
            </div>
            <div id="problem" class="problem" role="alert">
                <Said v-if="problem" sign="failed">{{ problem }}</Said>
            </div>
        </form>
    </section>
</template>

<style scoped>
.card {
    padding-top: 38px;
    padding-bottom: 28px;
}

.intro {
    margin: 14px 0 26px;
    max-width: 60ch;
}

form {
    max-width: 600px;
}

label {
    display: block;
    margin-bottom: 6px;
    font-size: 16px;
    line-height: 24px;
    color: var(--slate);
}

.line {
    display: flex;
    gap: 12px;
}

input {
    flex: 1;
    min-width: 0;
    height: 48px;
    padding: 0 16px;
    border: 1.5px solid var(--slate);
    border-radius: 8px;
    background: var(--white);
    font: 16px/24px var(--mono);
}

input:focus-visible {
    border-radius: 8px;
    outline-offset: 1px;
}

.problem {
    min-height: 27px;
    margin-top: 12px;
}

@media (max-width: 640px) {
    .card {
        padding-top: 22px;
        padding-bottom: 14px;
    }

    .line {
        display: grid;
    }
}
</style>
