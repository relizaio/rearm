<template>
    <n-card v-if="current.length" size="small" :title="PANE_TITLE" data-testid="safety-class-comparison">
        <div data-testid="safety-class-comparison-live">{{ LIVE_CLASS_TEXT }}</div>
        <div v-for="(line, i) in lines" :key="i" data-testid="safety-class-comparison-line">{{ line }}</div>
        <div data-testid="safety-class-comparison-note" style="opacity: 0.7; margin-top: 6px;">{{ COMPARISON_NOTE }}</div>
    </n-card>
</template>

<script lang="ts">
export default {
    name: 'SafetyClassComparison'
}
</script>
<script lang="ts" setup>
import { computed, onMounted, ref, watch } from 'vue'
import { NCard } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { RELEASE_COMPONENT_SAFETY_CLASSES } from '@/graphql/componentSafetyClass'
import { COMPARISON_NOTE, LIVE_CLASS_TEXT, PANE_TITLE, comparisonLines } from '@/utils/componentSafetyClass'

const props = defineProps<{ releaseUuid: string, view: any }>()

const current = ref<any[]>([])
const lines = computed(() => comparisonLines(current.value, props.view))
let seq = 0

// Advisory only: any failure (a backend without the field, no read on the component, a network
// error) leaves the card hidden.
async function load () {
    const mine = ++seq
    current.value = []
    if (!props.releaseUuid) return
    try {
        const r = await graphqlClient.query({
            query: RELEASE_COMPONENT_SAFETY_CLASSES,
            variables: { release: props.releaseUuid },
            fetchPolicy: 'no-cache'
        })
        if (mine !== seq) return
        current.value = (r.data as any)?.componentSafetyClassesOfRelease?.current ?? []
    } catch (err: any) {
        if (mine !== seq) return
        current.value = []
        console.warn('safety class comparison not shown', err)
    }
}

onMounted(load)
watch(() => props.releaseUuid, load)
</script>
