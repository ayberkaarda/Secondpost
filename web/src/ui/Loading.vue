<template>
    <section class="card" aria-busy="true">
        <h1 class="hidden">Loading</h1>
        <div class="line title" />
        <div class="line" />
        <div class="line short" />
    </section>
</template>

<style scoped>
/* Most answers come at once, and then nobody should see this. */
.card {
    min-height: 385px;
}

.line {
    height: 18px;
    margin-top: 18px;
    max-width: 480px;
    border-radius: 6px;
    background: var(--ground);
    opacity: 0;
    animation: appear 200ms 300ms forwards;
}

.title {
    height: 44px;
    margin: 6px 0 30px;
    max-width: 760px;
}

.short {
    max-width: 320px;
}

@keyframes appear {
    to {
        opacity: 1;
    }
}
</style>
