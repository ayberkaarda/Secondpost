<script setup lang="ts">
import type { SignName } from '../words';
import Sign from './Sign.vue';

/** A sentence with the sign of what it says. */
defineProps<{ sign: SignName }>();
</script>

<template>
    <p class="said">
        <Sign :name="sign" />
        <span><slot /></span>
    </p>
</template>
