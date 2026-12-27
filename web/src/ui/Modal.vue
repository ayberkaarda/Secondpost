<script setup lang="ts">
import { onMounted, useId, useTemplateRef } from 'vue';

/** Opens as soon as it is there. On a phone it comes up from the lower edge. */
const { title, stays = false } = defineProps<{
    title: string;
    /** Closing it by accident would lose something. */
    stays?: boolean;
}>();
const emit = defineEmits<{ close: [] }>();

const dialog = useTemplateRef('dialog');
const heading = useId();

// The browser keeps the focus inside, and gives it back to the button that was pressed.
onMounted(() => dialog.value?.showModal());

function onCancel(event: Event) {
    event.preventDefault();
    if (!stays) dialog.value?.close();
}

function onClick(event: MouseEvent) {
    // The content fills the dialog, so only a click beside it hits the dialog itself.
    if (event.target === dialog.value && !stays) dialog.value?.close();
}

defineExpose({ close: () => dialog.value?.close() });
</script>

<template>
    <dialog
        ref="dialog"
        :aria-labelledby="heading"
        @cancel="onCancel"
        @click="onClick"
        @close="emit('close')"
    >
        <div class="content">
            <h2 :id="heading">{{ title }}</h2>
            <slot />
        </div>
    </dialog>
</template>

<style scoped>
dialog {
    width: 560px;
    max-width: calc(100% - 40px);
    max-height: calc(100% - 40px);
    margin: auto;
    padding: 0;
    border: 0;
    border-radius: 16px;
    background: var(--white);
    color: inherit;
    box-shadow: 0 24px 64px rgb(20 35 61 / 28%);
    overflow: auto;
    overscroll-behavior: contain;
    transition:
        transform 240ms var(--out),
        opacity 200ms var(--out);

    @starting-style {
        opacity: 0;
        transform: scale(0.97);
    }
}

dialog::backdrop {
    background: rgb(20 35 61 / 46%);
    transition: opacity 200ms var(--out);

    @starting-style {
        opacity: 0;
    }
}

.content {
    padding: 32px 36px 30px;
    font-size: 17px;
    line-height: 25px;
}

h2 {
    font-size: 30px;
    line-height: 36px;
    font-weight: 600;
    letter-spacing: -0.012em;
}

:deep(.actions) {
    display: flex;
    flex-wrap: wrap;
    justify-content: flex-end;
    gap: 12px 20px;
    margin-top: 28px;
}

:deep(.actions .button) {
    min-width: 220px;
}

:deep(.actions .button.plain) {
    min-width: 120px;
}

@media (max-width: 640px) {
    dialog {
        width: 100%;
        max-width: 100%;
        max-height: 94%;
        margin: auto 0 0;
        border-radius: 16px 16px 0 0;
        transition: transform 320ms cubic-bezier(0.32, 0.72, 0, 1);

        @starting-style {
            opacity: 1;
            transform: translateY(100%);
        }
    }

    .content {
        padding: 24px 20px calc(20px + env(safe-area-inset-bottom, 0px));
        font-size: 16px;
        line-height: 24px;
    }

    h2 {
        font-size: 26px;
        line-height: 32px;
    }

    /* What the thumb looks for is above the way out. */
    :deep(.actions) {
        flex-direction: column-reverse;
        flex-wrap: nowrap;
        gap: 12px;
        margin-top: 22px;
    }
}

@media (prefers-reduced-motion: reduce) {
    dialog,
    dialog::backdrop {
        transition: none;
    }
}

@media (prefers-contrast: more) {
    dialog {
        outline: 1.5px solid var(--ink);
    }
}
</style>
<style>
/* What is behind a dialog stays where it is. With a mouse the bar for scrolling would go, and the page would jump. */
@media (pointer: coarse) {
    html:has(dialog[open]) {
        overflow: hidden;
    }
}
</style>
