<script setup lang="ts" generic="T extends string">
import { useId } from 'vue';

/** One of a few, each with something to compare it by. */
defineProps<{
    legend: string;
    choices: { value: T; label: string; note?: string; disabled?: boolean }[];
}>();
const chosen = defineModel<T>({ required: true });
const name = useId();
</script>

<template>
    <fieldset>
        <legend>{{ legend }}</legend>
        <label v-for="choice in choices" :key="choice.value" :class="{ disabled: choice.disabled }">
            <input
                v-model="chosen"
                type="radio"
                :name="name"
                :value="choice.value"
                :disabled="choice.disabled"
            />
            <span>{{ choice.label }}</span>
            <strong v-if="choice.note">{{ choice.note }}</strong>
        </label>
    </fieldset>
</template>

<style scoped>
legend {
    padding: 0 0 4px;
    font-size: 16px;
    line-height: 22px;
    color: var(--slate);
}

label {
    display: flex;
    align-items: center;
    gap: 12px;
    min-height: 45px;
    border-top: 1px solid var(--line);
    cursor: pointer;
}

label.disabled {
    color: var(--slate);
    cursor: default;
}

span {
    flex: 1;
}

input {
    width: 20px;
    height: 20px;
    margin: 0;
    flex: none;
    accent-color: var(--blue);
}
</style>
