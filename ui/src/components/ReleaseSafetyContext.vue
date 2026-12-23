<template>
    <div v-if="summaryLoading" key="summary-loading" style="text-align: center; padding: 16px;" data-testid="safety-tab-loading">
        <n-spin size="small" />
    </div>
    <n-alert v-else-if="summaryError" key="summary-error" type="error" :show-icon="false" data-testid="safety-tab-error"
        style="word-break: break-word;">
        Could not load the safety levels of this release: {{ summaryError }}
    </n-alert>
    <n-alert v-else-if="!canRead" key="no-read" type="info" data-testid="safety-tab-no-read">
        You need Finding Analysis read on this release to see its safety levels and proposals. Ask an organization administrator to grant it.
    </n-alert>
    <n-space v-else key="tab" vertical>
        <h3>Safety integrity levels</h3>
        <div v-if="impactReportLink" key="impact-report-link">
            <router-link :to="impactReportLink" data-testid="safety-impact-report-link">{{ IMPACT_REPORT_TITLE }}</router-link>
        </div>
        <n-alert type="info" :show-icon="false" data-testid="safety-context-not-verified">
            <span data-testid="safety-context-not-verified-text">{{ DECLARED_NOT_VERIFIED }}</span>
            <n-popover v-if="layout === 'WIDE'" v-model:show="rulesOpen" trigger="click" placement="bottom-start" :style="RULES_POPOVER_STYLE">
                <template #trigger>
                    <n-button text type="primary" size="small" style="margin-left: 8px;" data-testid="safety-context-rules-button"
                        :aria-expanded="rulesOpen ? 'true' : 'false'" :aria-controls="rulesId">How levels apply</n-button>
                </template>
                <div :id="rulesId" data-testid="safety-context-rules">
                    <p v-for="(s, i) in rulesSentences(productView)" :key="i" style="margin: 0 0 6px 0;">{{ s }}</p>
                </div>
            </n-popover>
            <!-- Narrow window: the rules open inline in the box, so they wrap inside the page (SAFE-69 F-2). -->
            <template v-else>
                <n-button text type="primary" size="small" style="margin-left: 8px;" data-testid="safety-context-rules-button"
                    :aria-expanded="rulesOpen ? 'true' : 'false'" :aria-controls="rulesId"
                    @click="rulesOpen = !rulesOpen">How levels apply</n-button>
                <div v-if="rulesOpen" :id="rulesId" data-testid="safety-context-rules" style="margin-top: 6px;">
                    <p v-for="(s, i) in rulesSentences(productView)" :key="i" style="margin: 0 0 6px 0;">{{ s }}</p>
                </div>
            </template>
        </n-alert>
        <n-alert v-if="view" key="live-view" type="info" :show-icon="false" data-testid="safety-live-view">{{ liveViewText(view.releaseCreatedAt) }}</n-alert>
        <n-card v-if="view && !recordsError" key="summary" size="small" :title="SUMMARY_TITLE" data-testid="safety-context-summary">
            <div v-if="!summary.length" data-testid="safety-summary-empty">{{ emptySummaryText(complete, productView) }}</div>
            <div v-for="s in summary" :key="s.schemeKey" data-testid="safety-summary-line">{{ summaryLine(s, productView) }}</div>
        </n-card>
        <n-space v-if="viewBanners.length" key="banners" vertical data-testid="safety-context-banners">
            <n-alert v-for="b in viewBanners" :key="b.reason" type="warning" :data-testid="`safety-banner-${b.reason}`">
                {{ b.text }}
            </n-alert>
        </n-space>
        <div v-if="undeclaredLine" key="undeclared" data-testid="safety-undeclared-count">{{ undeclaredLine }}</div>
        <safety-class-comparison key="safety-class" :release-uuid="releaseUuid" :view="recordsError ? null : view" />
        <n-alert v-if="recordsError" key="records-error" type="error" :show-icon="false" data-testid="safety-records-error"
            style="word-break: break-word;">
            Could not load the safety levels of this release: {{ recordsError }}
        </n-alert>
        <n-checkbox v-model:checked="includeSuperseded">Show superseded levels</n-checkbox>
        <n-data-table
            :columns="recordColumns"
            :data="records"
            :loading="loading"
            :row-key="rowKey"
            :pagination="{ pageSize: 25 }"
            :scroll-x="recordsScrollX"
            data-testid="safety-context-records"
        />
        <div v-if="showing" key="showing" data-testid="safety-context-showing">{{ showing }}</div>
        <h3>Proposals for this release</h3>
        <safety-context-proposals :org-uuid="orgUuid" :release-uuid="releaseUuid" @changed="onProposalsChanged" />
        <safety-context-source-modal v-model:show="sourceOpen" :uuid="sourceUuid" />
    </n-space>
</template>

<script lang="ts">
export default {
    name: 'ReleaseSafetyContext'
}
</script>
<script lang="ts" setup>
import { computed, h, onMounted, ref, useId, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useStore } from 'vuex'
import { NAlert, NButton, NCard, NCheckbox, NDataTable, NIcon, NPopover, NSpace, NSpin, NTag } from 'naive-ui'
import { Code } from '@vicons/tabler'
import graphqlClient from '@/utils/graphql'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { documentInstantText } from '@/utils/fdaLabels'
import { TITLE as IMPACT_REPORT_TITLE, safetyImpactReportAvailable } from '@/utils/safetyImpactReport'
import { DECLARED_NOT_VERIFIED, GET_SAFETY_RELEASE_SUMMARY, GET_SAFETY_RELEASE_VIEW, scopeLabel } from '@/graphql/safetyContext'
import {
    REDACTED_SOURCE_TEXT, SUMMARY_TITLE, UNRANKED_SCHEME_TEXT, acceptedDetail, acceptedWho, columnsScrollX,
    distinctActiveLevels, emptySummaryText, issuerClassLabel, issuerOverrideTooltip, liveViewText, releaseCellText, rowKey, rulesSentences,
    showingText, shownBanners, summaryLine, undeclaredCountText
} from '@/utils/safetyContextView'
import { renderComponentCell } from './safetyComponentCell'
import { COMPONENT_WIDTH_WIDE, layoutColumns, useTableLayout } from './safetyTableLayout'
import { RULES_POPOVER_STYLE } from './safetyHelpStyle'
import SafetyContextProposals from './SafetyContextProposals.vue'
import SafetyContextSourceModal from './SafetyContextSourceModal.vue'
import SafetyClassComparison from './SafetyClassComparison.vue'
import SafetyHelpTip from './SafetyHelpTip.vue'

const props = defineProps<{ orgUuid: string, releaseUuid: string }>()
const emit = defineEmits(['changed'])
const store = useStore()

const view = ref<any>(null)
const records = computed<any[]>(() => view.value?.rows ?? [])
const productView = computed(() => view.value?.productView === true)
const summary = computed<any[]>(() => view.value?.summary ?? [])
const complete = computed(() => view.value?.complete !== false)
const viewBanners = computed(() => shownBanners(view.value))
const showing = computed(() => showingText(records.value.length, view.value?.totalRows))
// A count, not a warning: a plain line after the banners.
const undeclaredLine = computed(() => undeclaredCountText(view.value))
const loading = ref(false)
const includeSuperseded = ref(false)
const sourceOpen = ref(false)
const sourceUuid = ref<string | null>(null)
// The info box rules, shown on demand in a popover beside its one line (inline below it on a narrow window);
// closed on every mount.
const rulesOpen = ref(false)
const rulesId = useId()

const recordsError = ref<string | null>(null)

// The summary says first whether the caller may read the release's safety data; without Finding
// Analysis read on the release the tab shows a note and runs none of its other queries.
const summaryLoading = ref(true)
const summaryError = ref<string | null>(null)
const canRead = ref(false)
let summarySeq = 0

// The Safety impact report (ReARM Pro): linked only where the edition has it and the caller may read the tab.
const impactReportLink = computed(() => canRead.value && safetyImpactReportAvailable(store.getters.myuser?.installationType)
    ? { name: 'SafetyImpactReport', params: { releaseUuid: props.releaseUuid }, query: { org: props.orgUuid } }
    : null)

async function fetchSummary () {
    if (!props.orgUuid || !props.releaseUuid) return
    const seq = ++summarySeq
    summaryLoading.value = true
    summaryError.value = null
    try {
        const r = await graphqlClient.query({
            query: GET_SAFETY_RELEASE_SUMMARY,
            variables: { org: props.orgUuid, release: props.releaseUuid },
            fetchPolicy: 'network-only'
        })
        if (seq !== summarySeq) return
        canRead.value = (r.data as any)?.getSafetyContextReleaseSummary?.canRead === true
    } catch (err: any) {
        if (seq !== summarySeq) return
        canRead.value = false
        summaryError.value = graphqlRefusalText(err)
    } finally {
        if (seq === summarySeq) summaryLoading.value = false
    }
    if (canRead.value) await fetchRecords()
}

// Only the latest request may write the list (the superseded toggle can race).
let requestSeq = 0

async function fetchRecords () {
    if (!props.orgUuid || !props.releaseUuid || !canRead.value) return
    const seq = ++requestSeq
    loading.value = true
    try {
        const r = await graphqlClient.query({
            query: GET_SAFETY_RELEASE_VIEW,
            variables: { org: props.orgUuid, release: props.releaseUuid, includeSuperseded: includeSuperseded.value, limit: 500 },
            fetchPolicy: 'network-only'
        })
        if (seq === requestSeq) {
            view.value = (r.data as any)?.getSafetyContextReleaseView ?? null
            recordsError.value = null
        }
    } catch (err: any) {
        if (seq === requestSeq) recordsError.value = graphqlRefusalText(err)
    } finally {
        if (seq === requestSeq) loading.value = false
    }
}

function onProposalsChanged () {
    fetchRecords()
    emit('changed')
}

onMounted(fetchSummary)
watch(includeSuperseded, fetchRecords)
watch([() => props.orgUuid, () => props.releaseUuid], fetchSummary)

function purlVersion (purl: string): string {
    const at = (purl || '').indexOf('@')
    if (at < 0) return purl
    return purl.slice(at + 1).split(/[?#]/)[0]
}

const releaseColumn = {
    title: 'Release',
    key: 'appliesToRelease',
    width: 120,
    ellipsis: { tooltip: true },
    render: (r: any) => {
        const text = releaseCellText(r, props.releaseUuid)
        if (!r.appliesToRelease || r.appliesToRelease === props.releaseUuid) return text
        const parts: any[] = [h(RouterLink, { to: `/release/show/${r.appliesToRelease}` }, () => text)]
        if (r.appliesToReleaseArchived) {
            parts.push(' ', h(NTag, { size: 'small', round: true, 'data-testid': 'safety-release-archived' }, () => 'archived'))
        }
        return h('span', {}, parts)
    }
}

const baseColumns = [
    { title: 'Component', key: 'componentPurl', width: COMPONENT_WIDTH_WIDE, render: (r: any) => renderComponentCell(r.componentPurl) },
    { title: 'Asset', key: 'assetRefId', width: 110, ellipsis: { tooltip: true } },
    { title: 'Scheme', key: 'schemeKey', width: 100, ellipsis: { tooltip: true } },
    {
        title: 'Applies via',
        key: 'scope',
        width: 130,
        render: (r: any) => {
            const where = scopeLabel(r.scope)
            const fromOther = r.releaseUuid && r.releaseUuid !== props.releaseUuid
            const parts: any[] = [where]
            if (r.sourceRedacted) {
                parts.push(h('br'), h('span', { 'data-testid': 'safety-source-redacted' }, REDACTED_SOURCE_TEXT))
            } else if (fromOther) {
                parts.push(h('br'), h(RouterLink, { to: `/release/show/${r.releaseUuid}` },
                    () => `uploaded on ${r.sourceReleaseVersion || 'another release'}`))
            }
            if (r.overridesScope) {
                parts.push(h('br'), h('span', { 'data-testid': 'safety-overrides' },
                    `overrides ${scopeLabel(r.overridesScope)}: ${r.overridesLevel}`))
            }
            return parts.length > 1 ? h('span', {}, parts) : where
        }
    },
    {
        title: 'Level',
        key: 'levelRaw',
        width: 150,
        render: (r: any) => {
            const label = h('strong', {}, r.levelNormalized || r.levelRaw)
            // Marked only where several active levels exist for the component and scheme.
            const stringent = r.componentMostConservative && distinctActiveLevels(records.value, r) > 1
            // A custom scheme's levels cannot be ranked; the server marks them (levelNote CUSTOM_SCHEME).
            const unranked = r.levelNote === 'CUSTOM_SCHEME'
            if (!stringent && !r.carried && !unranked) return label
            const parts: any[] = [label]
            if (stringent) parts.push(' ', h(NTag, { size: 'small', type: 'warning', round: true }, () => 'most stringent'))
            if (unranked) {
                parts.push(' ', h(NTag, { size: 'small', round: true, 'data-testid': 'safety-unranked-scheme' }, () => UNRANKED_SCHEME_TEXT))
            }
            if (r.carried) {
                parts.push(' ', h(SafetyHelpTip, null, {
                    trigger: () => h(NTag, { size: 'small', round: true, type: 'info', 'data-testid': 'safety-carried' },
                        () => `carried from ${purlVersion(r.componentPurl)}`),
                    default: () => `declared for ${r.componentPurl}; no level declared yet for ${r.shownForPurl}`
                }))
            }
            return h('span', {}, parts)
        }
    },
    {
        title: 'Status',
        key: 'recordStatus',
        width: 120,
        render: (r: any) => h(NTag, { size: 'small', round: true, type: r.recordStatus === 'ACTIVE' ? 'success' : 'default' },
            () => r.recordStatus)
    },
    {
        title: 'Accepted',
        key: 'acceptedVia',
        width: 140,
        render: (r: any) => {
            const text = `${acceptedWho(r)}${r.acceptedAt ? ', ' + documentInstantText(r.acceptedAt) : ''}`
            const detail = acceptedDetail(r)
            return detail ? h(SafetyHelpTip, null, { trigger: () => h('span', {}, text), default: () => detail }) : text
        }
    },
    {
        title: 'Issuer',
        key: 'issuerClassEffective',
        width: 110,
        render: (r: any) => r.elevatedByOverride
            ? h(SafetyHelpTip, null, {
                trigger: () => h('span', {}, `${issuerClassLabel(r.issuerClassEffective)} *`),
                default: () => issuerOverrideTooltip(r)
            })
            : issuerClassLabel(r.issuerClassEffective)
    },
    {
        title: 'Source',
        key: 'sourceArtifact',
        width: 130,
        fixed: 'right',
        render: (r: any) => h('span', {}, [
            r.sourceDeleted && !r.sourceRedacted ? h(NTag, { size: 'small', round: true, style: 'margin-right: 4px;' }, () => 'source archived') : null,
            h(NButton, {
                size: 'small', title: 'View the imported asset', 'aria-label': 'View the imported asset',
                onClick: () => { sourceUuid.value = r.uuid; sourceOpen.value = true }
            }, { default: () => h(NIcon, null, { default: () => h(Code) }) })
        ])
    }
]

const layout = useTableLayout()
const recordColumns = computed(() => layoutColumns(productView.value ? [releaseColumn, ...baseColumns] : baseColumns, layout.value))
const recordsScrollX = computed(() => columnsScrollX(recordColumns.value))
</script>
