<template>
    <n-card v-if="current.length" size="small" :title="PANE_TITLE" data-testid="safety-class-comparison">
        <n-table size="small" :single-line="false" :style="TABLE_STYLE" data-testid="safety-class-comparison-table">
            <thead>
                <tr>
                    <th :style="CELL_STYLE">{{ CLASS_COLUMN_SCHEME }}</th>
                    <th :style="CELL_STYLE">{{ CLASS_COLUMN_YOURS }}</th>
                    <th :style="CELL_STYLE">{{ CLASS_COLUMN_PARTS }}</th>
                </tr>
            </thead>
            <tbody>
                <tr v-for="row in rows" :key="row.scheme" data-testid="safety-class-comparison-row">
                    <td :style="CELL_STYLE" data-testid="safety-class-comparison-scheme">{{ row.scheme }}</td>
                    <td :style="CELL_STYLE" data-testid="safety-class-comparison-yours">
                        <n-tooltip v-if="row.yoursDetail" trigger="hover">
                            <template #trigger><span>{{ row.yours }}</span></template>
                            <span data-testid="safety-class-comparison-yours-detail">{{ row.yoursDetail }}</span>
                        </n-tooltip>
                        <span v-else>{{ row.yours }}</span>
                    </td>
                    <td :style="CELL_STYLE" data-testid="safety-class-comparison-parts">{{ row.parts }}</td>
                </tr>
            </tbody>
        </n-table>
        <div data-testid="safety-class-comparison-gap" style="margin-top: 6px;">{{ GAP_LINE }}</div>
        <n-popover trigger="click" placement="bottom-start" style="max-width: min(480px, 90vw);">
            <template #trigger>
                <n-button text type="primary" size="small" data-testid="safety-class-comparison-about-button">{{ COMPARISON_BUTTON }}</n-button>
            </template>
            <div data-testid="safety-class-comparison-about">
                <p style="margin: 0 0 6px 0;">{{ LIVE_CLASS_TEXT }}</p>
                <p style="margin: 0;">{{ COMPARISON_NOTE }}</p>
            </div>
        </n-popover>
    </n-card>
</template>

<script lang="ts">
export default {
    name: 'SafetyClassComparison'
}
</script>
<script lang="ts" setup>
import { computed, onMounted, ref, watch } from 'vue'
import { NButton, NCard, NPopover, NTable, NTooltip } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { RELEASE_COMPONENT_SAFETY_CLASSES } from '@/graphql/componentSafetyClass'
import {
    CLASS_COLUMN_PARTS, CLASS_COLUMN_SCHEME, CLASS_COLUMN_YOURS, COMPARISON_BUTTON, COMPARISON_NOTE, GAP_LINE,
    LIVE_CLASS_TEXT, PANE_TITLE, comparisonRows
} from '@/utils/componentSafetyClass'

const props = defineProps<{ releaseUuid: string, view: any }>()

// Fixed layout and wrapping cells: a long scheme key or level wraps inside the card, also at phone width.
const TABLE_STYLE = 'table-layout: fixed; width: 100%;'
const CELL_STYLE = 'overflow-wrap: anywhere;'

const current = ref<any[]>([])
const rows = computed(() => comparisonRows(current.value, props.view))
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

