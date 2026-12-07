<template>
    <n-card v-if="current.length" size="small" :title="PANE_TITLE" data-testid="safety-class-comparison">
        <n-table size="small" :single-line="false" :style="TABLE_STYLE" data-testid="safety-class-comparison-table">
            <thead>
                <tr>
                    <th :style="HEADER_STYLE">{{ CLASS_COLUMN_SCHEME }}</th>
                    <th :style="HEADER_STYLE">{{ CLASS_COLUMN_YOURS }}</th>
                    <th :style="HEADER_STYLE">{{ CLASS_COLUMN_PARTS }}</th>
                </tr>
            </thead>
            <tbody>
                <tr v-for="row in rows" :key="row.scheme" data-testid="safety-class-comparison-row">
                    <td :style="CELL_STYLE" data-testid="safety-class-comparison-scheme">{{ row.scheme }}</td>
                    <td :style="CELL_STYLE" data-testid="safety-class-comparison-yours">
                        <n-tooltip v-if="row.yoursDetail" trigger="hover" :style="HELP_TOOLTIP_STYLE">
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
        <n-popover v-if="layout === 'WIDE'" v-model:show="aboutOpen" trigger="click" placement="bottom-start" :style="RULES_POPOVER_STYLE">
            <template #trigger>
                <n-button text type="primary" size="small" data-testid="safety-class-comparison-about-button"
                    :aria-expanded="aboutOpen ? 'true' : 'false'" :aria-controls="aboutId">{{ COMPARISON_BUTTON }}</n-button>
            </template>
            <div :id="aboutId" data-testid="safety-class-comparison-about">
                <p style="margin: 0 0 6px 0;">{{ LIVE_CLASS_TEXT }}</p>
                <p style="margin: 0;">{{ COMPARISON_NOTE }}</p>
            </div>
        </n-popover>
        <!-- Narrow window: the text opens inline in the card, so it wraps inside the page (SAFE-69 F-2). -->
        <template v-else>
            <n-button text type="primary" size="small" data-testid="safety-class-comparison-about-button"
                :aria-expanded="aboutOpen ? 'true' : 'false'" :aria-controls="aboutId"
                @click="aboutOpen = !aboutOpen">{{ COMPARISON_BUTTON }}</n-button>
            <div v-if="aboutOpen" :id="aboutId" data-testid="safety-class-comparison-about" style="margin-top: 6px;">
                <p style="margin: 0 0 6px 0;">{{ LIVE_CLASS_TEXT }}</p>
                <p style="margin: 0;">{{ COMPARISON_NOTE }}</p>
            </div>
        </template>
    </n-card>
</template>

<script lang="ts">
export default {
    name: 'SafetyClassComparison'
}
</script>
<script lang="ts" setup>
import { computed, onMounted, ref, useId, watch } from 'vue'
import { NButton, NCard, NPopover, NTable, NTooltip } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { RELEASE_COMPONENT_SAFETY_CLASSES } from '@/graphql/componentSafetyClass'
import {
    CLASS_COLUMN_PARTS, CLASS_COLUMN_SCHEME, CLASS_COLUMN_YOURS, COMPARISON_BUTTON, COMPARISON_NOTE, GAP_LINE,
    LIVE_CLASS_TEXT, PANE_TITLE, comparisonRows
} from '@/utils/componentSafetyClass'
import { CLASS_TABLE_CELL_STYLE, CLASS_TABLE_HEADER_STYLE, HELP_TOOLTIP_STYLE, RULES_POPOVER_STYLE } from './safetyHelpStyle'
import { useTableLayout } from './safetyTableLayout'

const props = defineProps<{ releaseUuid: string, view: any }>()

// Fixed layout and wrapping cells: a long scheme key, level or header wraps inside the card, also at phone width.
const TABLE_STYLE = 'table-layout: fixed; width: 100%;'
const CELL_STYLE = CLASS_TABLE_CELL_STYLE
const HEADER_STYLE = CLASS_TABLE_HEADER_STYLE

// About this comparison: a popover on a wide window, inline below the button on a narrow one; closed on every mount.
const layout = useTableLayout()
const aboutOpen = ref(false)
const aboutId = useId()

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
