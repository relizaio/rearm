<template>
    <template v-for="(part, n) in text.split('`')" :key="n"><code v-if="n % 2">{{ part }}</code><template v-else>{{ part }}</template></template>
</template>

<script lang="ts" setup>
// A text with what is typed between backticks. It is text throughout: nothing in it is read as HTML.
defineProps<{ text: string }>()
</script>
