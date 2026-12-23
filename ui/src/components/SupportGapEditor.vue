<template>
    <div class="support-gap-editor" data-testid="support-gap-editor">
        <div class="gap-toolbar">
            <n-button size="small" data-testid="gap-reload" :disabled="loading" @click="load">Reload</n-button>
        </div>
        <n-alert v-if="error" type="error" :show-icon="true" class="gap-block" data-testid="gap-load-error">
            {{ loadErrorText(error) }}
        </n-alert>
        <n-spin :show="loading">
            <n-tabs v-if="gaps && !error" v-model:value="tab" type="line" data-testid="gap-tabs" v-tabs-a11y>
                <n-tab-pane v-for="f in gaps.facts" :key="f.fact" :name="f.fact" :tab="TAB_NAMES[f.fact]">
                    <p class="gap-block" :data-testid="'gap-headline-' + f.fact">{{ headline(f) }}</p>
                    <template v-if="f.total > 0">
                        <n-data-table v-if="f.sources.length" class="gap-block" size="small" :columns="sourceColumns(f)"
                            :data="f.sources" :pagination="false" :row-key="rowKey"
                            :data-testid="'gap-sources-' + f.fact" />
                        <p v-if="sourcesTruncationLine(f)" class="text-muted" data-testid="gap-sources-truncation">
                            {{ sourcesTruncationLine(f) }}</p>
                        <template v-if="f.fact === 'END_OF_SUPPORT' && f.withdrawn > 0">
                            <p class="gap-block" data-testid="gap-withdrawn-line">{{ withdrawnLine(f.withdrawn) }}</p>
                            <n-data-table class="gap-block" size="small" :columns="sourceColumns(f)"
                                :data="f.withdrawnGroups" :pagination="false" :row-key="rowKey"
                                data-testid="gap-withdrawn" />
                        </template>
                        <template v-if="f.missing > 0">
                            <h4 :data-testid="'gap-missing-heading-' + f.fact">{{ MISSING_HEADINGS[f.fact] }}</h4>
                            <n-data-table class="gap-block" size="small" :columns="missingColumns(f)"
                                :data="missingRows(f)" :pagination="false" :row-key="rowKey"
                                :data-testid="'gap-missing-' + f.fact" />
                            <p v-if="truncationLine(f)" class="text-muted" data-testid="gap-truncation">
                                {{ truncationLine(f) }}</p>
                        </template>
                        <div v-if="!canWriteOrg" class="text-muted gap-org-write" data-testid="gap-org-write">
                            {{ GAP_ORG_WRITE_SENTENCE }}
                        </div>
                    </template>
                </n-tab-pane>
            </n-tabs>
        </n-spin>
    </div>
</template>

<script lang="ts" setup>
// FDAW-22 (ARCHITECTURE round 2, 3.6 item 2): the release's three support facts, how each was filled and what is
// still missing, grouped by rule, bulk act, ecosystem and namespace. Every text comes from utils/supportGaps.ts (3.7)
// and every value is bound as text. It writes nothing: Show components narrows the list, and the other actions open
// the bulk dialog or the SBOM Rules tab, which write under their own rights and texts.
import { h, ref, watch } from 'vue'
import { NAlert, NButton, NDataTable, NSpin, NTabPane, NTabs } from 'naive-ui'
import { vTabsA11y } from '@/utils/tabsA11y'
import type { DataTableColumns } from 'naive-ui'
import graphqlClient from '../utils/graphql'
import commonFunctions from '@/utils/commonFunctions'
import {
    GAP_ORG_WRITE_SENTENCE, MISSING_HEADINGS, TAB_NAMES, actionsOf, bulkPrefillOf, devGroup, filterOf, headline,
    loadErrorText, loadReleaseSupportGaps, missingLabel, rulePrefillOf, sourceRowText, sourcesTruncationLine,
    truncationLine, withdrawnLine,
    type BulkPrefill, type GapAction, type ReleaseSupportGaps, type RulePrefill, type SupportGapFact,
    type SupportGapFactSummary, type SupportGapFilterInput, type SupportGapGroup
} from '@/utils/supportGaps'

const props = defineProps<{
    releaseUuid: string
    canWriteOrg: boolean
    initialFact?: SupportGapFact | null
}>()

const emit = defineEmits<{
    (e: 'show-components', fact: SupportGapFact, group: SupportGapGroup, filter: SupportGapFilterInput): void,
    (e: 'open-bulk', half: BulkPrefill['half'], selector: BulkPrefill['selector']): void,
    (e: 'open-rule', prefill: RulePrefill | null): void
}>()

const gaps = ref<ReleaseSupportGaps | null>(null)
const loading = ref(false)
const error = ref('')
const tab = ref<SupportGapFact>(props.initialFact || 'SUPPORT_DATA')
let seq = 0

async function load () {
    if (!props.releaseUuid) return
    const mine = ++seq
    loading.value = true
    try {
        const g = await loadReleaseSupportGaps(graphqlClient as any, props.releaseUuid)
        if (mine !== seq) return
        gaps.value = g
        error.value = ''
    } catch (e: any) {
        if (mine !== seq) return
        // never zeros: the previous answer is dropped and only the error shows
        gaps.value = null
        error.value = commonFunctions.extractGraphQLErrorMessage(e)
    } finally {
        if (mine === seq) loading.value = false
    }
}

watch(() => props.releaseUuid, () => load(), { immediate: true })
watch(() => props.initialFact, (f) => { if (f) tab.value = f })

function rowKey (g: SupportGapGroup): string {
    return [g.kind, g.rule?.uuid, g.rule?.version, g.bulkAct?.uuid, g.basis, g.reason, g.namespaceForm, g.type,
        g.namespaceKey].map((v) => v ?? '').join('|')
}

function missingRows (f: SupportGapFactSummary): SupportGapGroup[] {
    return [...(f.missingDev > 0 ? [devGroup(f)] : []), ...f.missingByType, ...f.missingByNamespace]
}

function act (fact: SupportGapFact, g: SupportGapGroup, action: GapAction) {
    if (action === 'SHOW') {
        emit('show-components', fact, g, filterOf(fact, g))
    } else if (action === 'MAKE_RULE') {
        const p = rulePrefillOf(fact, g)
        if (p) emit('open-rule', p)
    } else if (action === 'OPEN_RULES') {
        // no prefill: the rules list itself
        emit('open-rule', null)
    } else {
        const b = bulkPrefillOf(fact, g)
        if (b) emit('open-bulk', b.half, b.selector)
    }
}

function actionCell (f: SupportGapFactSummary, g: SupportGapGroup) {
    const a = actionsOf(f.fact, g, props.canWriteOrg, f)
    const buttons = a.actions.map((v) => h(NButton, {
        size: 'tiny', disabled: v.disabled, title: v.title || undefined, 'data-testid': 'gap-action-' + v.action,
        onClick: () => act(f.fact, g, v.action)
    }, { default: () => v.label }))
    const note = a.note ? [h('span', { class: 'text-muted', 'data-testid': 'gap-supplier-note' }, a.note)] : []
    return h('div', { class: 'gap-actions' }, [...buttons, ...note])
}

function sourceColumns (f: SupportGapFactSummary): DataTableColumns<SupportGapGroup> {
    return [
        { title: '', key: 'label', render: (g) => sourceRowText(g) },
        { title: '', key: 'actions', render: (g) => actionCell(f, g) }
    ]
}

function missingColumns (f: SupportGapFactSummary): DataTableColumns<SupportGapGroup> {
    return [
        { title: '', key: 'label', render: (g) => missingLabel(g) },
        { title: '', key: 'actions', render: (g) => actionCell(f, g) }
    ]
}

defineExpose({ reload: load })
</script>

<style scoped>
.gap-toolbar {
    display: flex;
    justify-content: flex-end;
    margin-bottom: 8px;
}
.gap-block {
    margin-bottom: 12px;
}
.gap-org-write {
    font-size: 12px;
    margin-top: 4px;
}
.gap-actions {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 6px;
}
</style>
