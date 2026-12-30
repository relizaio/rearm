<template>
    <div class="safety-impact-report" data-testid="safety-impact-report">
        <h2>{{ TITLE }}</h2>
        <div v-if="!available" data-testid="impact-not-available">{{ NOT_AVAILABLE_TEXT }}</div>
        <div v-else-if="loading" style="text-align: center; padding: 16px;" data-testid="impact-loading">
            <n-spin size="small" />
        </div>
        <n-alert v-else-if="error" type="error" :show-icon="false" class="wrap" data-testid="impact-error">{{ error }}</n-alert>
        <div v-else-if="loaded && !report" data-testid="impact-not-available">{{ NOT_AVAILABLE_TEXT }}</div>
        <n-space v-else-if="report" vertical data-testid="impact-body">
            <div class="wrap" data-testid="impact-release-line">{{ releaseLine }}</div>
            <n-alert type="info" :show-icon="false" class="wrap" data-testid="impact-record-note">{{ report.recordNote || RECORD_NOTE }}</n-alert>
            <div>
                <n-button size="small" :loading="downloading" data-testid="impact-download" @click="downloadJson">{{ DOWNLOAD_JSON_TEXT }}</n-button>
                <div class="wrap impact-note" data-testid="impact-download-logged">{{ DOWNLOAD_LOGGED_TEXT }}</div>
            </div>
            <n-alert v-if="downloadError" type="error" :show-icon="false" class="wrap" data-testid="impact-download-error">{{ downloadError }}</n-alert>

            <h3>{{ DEVICE_PICTURE_TITLE }}</h3>
            <section data-testid="impact-section-1">
                <div v-if="!picture.manufacturerClassVisible || manufacturerClasses.length" class="impact-label" data-testid="impact-label-yours">{{ CLASS_COLUMN_YOURS }}</div>
                <div v-if="!picture.manufacturerClassVisible" class="wrap" data-testid="impact-manufacturer-not-visible">{{ MANUFACTURER_NOT_VISIBLE }}</div>
                <div v-for="(c, i) in manufacturerClasses" :key="'mc' + i" class="wrap" data-testid="impact-manufacturer-class">{{ manufacturerClassLine(c) }}</div>
                <div v-if="summary.length" class="impact-label" data-testid="impact-label-parts">{{ CLASS_COLUMN_PARTS }}</div>
                <div v-for="s in summary" :key="s.schemeKey" class="wrap" data-testid="impact-summary-line">{{ summaryLine(s, productView) }}</div>
                <n-alert v-for="b in pictureBanners" :key="b.reason" type="warning" class="wrap" :data-testid="`impact-banner-${b.reason}`">{{ b.text }}</n-alert>
                <div v-if="pendingLine" class="wrap" data-testid="impact-pending">{{ pendingLine }}</div>
                <div v-if="!picture.partsTotal" class="wrap" data-testid="impact-no-levels">{{ NO_LEVELS_TEXT }}</div>
                <template v-else>
                    <div class="impact-scroll">
                        <n-table size="small" class="impact-table" data-testid="impact-parts">
                            <thead>
                                <tr>
                                    <th v-if="productView">Release</th>
                                    <th>Package</th>
                                    <th>Scheme</th>
                                    <th>Level</th>
                                    <th>Declared by</th>
                                </tr>
                            </thead>
                            <tbody>
                                <tr v-for="(p, i) in parts" :key="'p' + i" data-testid="impact-part-row">
                                    <td v-if="productView">{{ partRelease(p) }}</td>
                                    <td data-testid="impact-part-package">
                                        <div v-for="(line, li) in partPackageLines(p)" :key="'pl' + li" data-testid="impact-part-package-line">{{ line }}</div>
                                    </td>
                                    <td>{{ p.schemeKey }}</td>
                                    <td>{{ p.level }}<template v-if="p.carried"> (carried)</template></td>
                                    <td>{{ p.declarerText }}</td>
                                </tr>
                            </tbody>
                        </n-table>
                    </div>
                    <div v-if="partsTruncatedLine" class="wrap" data-testid="impact-parts-truncated">{{ partsTruncatedLine }}</div>
                </template>
            </section>

            <h3>{{ CHANGES_TITLE }}</h3>
            <section data-testid="impact-section-2">
                <div class="wrap" data-testid="impact-baseline-sentence">{{ baselineSentence(changes) }}</div>
                <template v-if="comparison">
                    <div class="wrap" data-testid="impact-baseline-time">{{ baselineTimeLine(changes) }}</div>
                    <div class="wrap" data-testid="impact-baseline-live">{{ BASELINE_LIVE_TEXT }}</div>
                    <n-alert v-if="notComparedLine" type="warning" class="wrap" data-testid="impact-not-compared">{{ notComparedLine }}</n-alert>
                    <div v-if="!changes.rowsTotal" data-testid="impact-no-changes">{{ NO_CHANGES_TEXT }}</div>
                    <template v-else>
                        <div class="impact-scroll">
                            <n-table size="small" class="impact-table" data-testid="impact-changes">
                                <thead>
                                    <tr>
                                        <th>Component</th>
                                        <th>Package</th>
                                        <th>Scheme</th>
                                        <th>Baseline</th>
                                        <th>This release</th>
                                    </tr>
                                </thead>
                                <tbody v-for="(g, gi) in groups" :key="'g' + gi" data-testid="impact-change-group">
                                    <tr>
                                        <th colspan="5" data-testid="impact-change-group-title">{{ g.changeText }}</th>
                                    </tr>
                                    <tr v-for="(r, ri) in g.rows" :key="'r' + ri" data-testid="impact-change-row">
                                        <td>{{ r.componentName }}</td>
                                        <td data-testid="impact-package-cell">
                                            <div v-for="(line, li) in packageLines(r)" :key="'l' + li" data-testid="impact-package-line">{{ line }}</div>
                                            <div v-if="showDecidedAfterFlag(r)" class="impact-flag" data-testid="impact-decided-after-flag">{{ DECIDED_AFTER_BASELINE_FLAG }}</div>
                                        </td>
                                        <td>{{ r.schemeKey }}</td>
                                        <td data-testid="impact-side-before">
                                            <template v-if="r.before">
                                                <div v-for="(e, ei) in r.before.entries || []" :key="'b' + ei" data-testid="impact-entry">
                                                    <div data-testid="impact-entry-level">{{ entryLine(e) }}</div>
                                                    <div class="impact-note" data-testid="impact-entry-purl">{{ e.purl }}</div>
                                                </div>
                                                <div v-if="entriesTruncatedText(r.before)" class="impact-note" data-testid="impact-entries-truncated">{{ entriesTruncatedText(r.before) }}</div>
                                            </template>
                                        </td>
                                        <td data-testid="impact-side-after">
                                            <template v-if="r.after">
                                                <div v-for="(e, ei) in r.after.entries || []" :key="'a' + ei" data-testid="impact-entry">
                                                    <div data-testid="impact-entry-level">{{ entryLine(e) }}</div>
                                                    <div class="impact-note" data-testid="impact-entry-purl">{{ e.purl }}</div>
                                                </div>
                                                <div v-if="entriesTruncatedText(r.after)" class="impact-note" data-testid="impact-entries-truncated">{{ entriesTruncatedText(r.after) }}</div>
                                            </template>
                                        </td>
                                    </tr>
                                </tbody>
                            </n-table>
                        </div>
                        <div v-if="rowsTruncatedLine" class="wrap" data-testid="impact-rows-truncated">{{ rowsTruncatedLine }}</div>
                    </template>
                    <div v-if="unchangedLine" data-testid="impact-unchanged">{{ unchangedLine }}</div>
                </template>
            </section>

            <h3>{{ FINDINGS_TITLE }}</h3>
            <section data-testid="impact-section-3">
                <div v-if="findingsNotRead" class="wrap" data-testid="impact-findings-not-read">{{ FINDINGS_NOT_READ_TEXT }}</div>
                <template v-else>
                    <div v-if="hiddenFindingsLine" class="wrap" data-testid="impact-hidden-findings">{{ hiddenFindingsLine }}</div>
                    <div v-if="!findings.rowsTotal" class="wrap" data-testid="impact-no-findings">{{ NO_FINDINGS_TEXT }}</div>
                    <template v-else>
                        <div class="impact-scroll">
                            <n-table size="small" class="impact-table" data-testid="impact-findings">
                                <thead>
                                    <tr>
                                        <th>Finding</th>
                                        <th>Package</th>
                                        <th>Severity</th>
                                        <th>Analysis</th>
                                        <th>Levels</th>
                                    </tr>
                                </thead>
                                <tbody v-for="(g, gi) in findingGroupList" :key="'fg' + gi" data-testid="impact-finding-group">
                                    <tr>
                                        <th colspan="5" data-testid="impact-finding-group-title">{{ g.groupText }}</th>
                                    </tr>
                                    <tr v-for="(r, ri) in g.rows" :key="'f' + ri" data-testid="impact-finding-row">
                                        <td data-testid="impact-finding-id">
                                            {{ r.vulnId }}
                                            <n-tag v-if="r.knownExploited" type="error" size="small" :bordered="false" data-testid="impact-kev">KEV</n-tag>
                                        </td>
                                        <td>{{ r.purl }}</td>
                                        <td>{{ r.severity }}</td>
                                        <td data-testid="impact-finding-analysis">
                                            <div v-for="(line, li) in analysisLines(r)" :key="'al' + li" data-testid="impact-analysis-line">{{ line }}</div>
                                        </td>
                                        <td data-testid="impact-finding-levels">
                                            <div v-for="(line, li) in levelLines(r)" :key="'ll' + li" data-testid="impact-level-line">{{ line }}</div>
                                            <div v-if="r.supplierDeclaredOnly" class="impact-note" data-testid="impact-supplier-only">{{ SUPPLIER_DECLARED_ONLY_TEXT }}</div>
                                            <div v-if="levelsTruncatedText(r)" class="impact-note" data-testid="impact-levels-truncated">{{ levelsTruncatedText(r) }}</div>
                                        </td>
                                    </tr>
                                </tbody>
                            </n-table>
                        </div>
                        <div v-if="findingsTruncatedLine" class="wrap" data-testid="impact-findings-truncated">{{ findingsTruncatedLine }}</div>
                    </template>
                </template>
            </section>

            <h3>{{ DECISIONS_TITLE }}</h3>
            <section data-testid="impact-section-4">
                <div v-if="decisionsNotRead" class="wrap" data-testid="impact-decisions-not-read">{{ FINDINGS_NOT_READ_TEXT }}</div>
                <template v-else>
                    <div v-if="!decisionSplit.open.length" class="wrap" data-testid="impact-no-open-decisions">{{ NO_OPEN_DECISIONS_TEXT }}</div>
                    <template v-for="t in decisionTables" :key="t.testId">
                        <h4 v-if="t.title" data-testid="impact-concluded-title">{{ t.title }}</h4>
                        <div class="impact-scroll">
                            <n-table size="small" class="impact-table" :data-testid="t.testId">
                                <thead>
                                    <tr>
                                        <th>Finding</th>
                                        <th>Package</th>
                                        <th>Status</th>
                                        <th>Conclusion</th>
                                        <th>Concluded</th>
                                    </tr>
                                </thead>
                                <tbody>
                                    <tr v-for="(d, di) in t.rows" :key="'d' + di" data-testid="impact-decision-row">
                                        <td data-testid="impact-decision-finding">
                                            <div>{{ d.vulnId }}</div>
                                            <div v-if="sourceStateLine(d)" data-testid="impact-decision-source-state">{{ sourceStateLine(d) }}</div>
                                        </td>
                                        <td>{{ d.purl }}</td>
                                        <td data-testid="impact-decision-status">{{ d.statusText }}</td>
                                        <td data-testid="impact-decision-conclusion">
                                            <div v-for="(line, li) in conclusionLines(d)" :key="'cl' + li">{{ line }}</div>
                                        </td>
                                        <td data-testid="impact-decision-concluded">
                                            <div v-for="(line, li) in concludedLines(d)" :key="'dl' + li" data-testid="impact-concluded-line">{{ line }}</div>
                                        </td>
                                    </tr>
                                </tbody>
                            </n-table>
                        </div>
                    </template>
                    <div v-if="decisionsTruncatedLine" class="wrap" data-testid="impact-decisions-truncated">{{ decisionsTruncatedLine }}</div>
                </template>
                <h4>{{ PENDING_LEVELS_TITLE }}</h4>
                <div v-if="!pendingLevels.length" class="wrap" data-testid="impact-no-pending-levels">{{ NO_PENDING_LEVELS_TEXT }}</div>
                <template v-else>
                    <div class="impact-scroll">
                        <n-table size="small" class="impact-table" data-testid="impact-pending-levels">
                            <thead>
                                <tr>
                                    <th>Package</th>
                                    <th>Scheme</th>
                                    <th>Level</th>
                                    <th>Declared by</th>
                                </tr>
                            </thead>
                            <tbody>
                                <tr v-for="(p, pi) in pendingLevels" :key="'pd' + pi" data-testid="impact-pending-level-row">
                                    <td>
                                        <div v-for="(line, li) in partPackageLines(p)" :key="'pp' + li" data-testid="impact-pending-package-line">{{ line }}</div>
                                    </td>
                                    <td>{{ p.schemeKey }}</td>
                                    <td>{{ p.level }}</td>
                                    <td>{{ p.declarerText }}</td>
                                </tr>
                            </tbody>
                        </n-table>
                    </div>
                    <div v-if="pendingTruncatedLine" class="wrap" data-testid="impact-pending-truncated">{{ pendingTruncatedLine }}</div>
                </template>
            </section>
        </n-space>
    </div>
</template>

<script lang="ts">
export default {
    name: 'SafetyImpactReport'
}
</script>
<script lang="ts" setup>
import { computed, ref, watch } from 'vue'
import { useStore } from 'vuex'
import { NAlert, NButton, NSpace, NSpin, NTable, NTag } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { isUuid } from '@/utils/upstream'
import { CLASS_COLUMN_PARTS, CLASS_COLUMN_YOURS } from '@/utils/componentSafetyClass'
import { summaryLine } from '@/utils/safetyContextView'
import { GET_SAFETY_IMPACT_REPORT, GET_SAFETY_IMPACT_REPORT_JSON } from '@/graphql/safetyImpactReport'
import {
    BASELINE_LIVE_TEXT, CHANGES_TITLE, CONCLUDED_DECISIONS_TITLE, DECIDED_AFTER_BASELINE_FLAG, DECISIONS_TITLE,
    DEVICE_PICTURE_TITLE, DOWNLOAD_JSON_TEXT, DOWNLOAD_LOGGED_TEXT, FINDINGS_NOT_READ_TEXT, FINDINGS_TITLE,
    MANUFACTURER_NOT_VISIBLE, NO_CHANGES_TEXT, NO_FINDINGS_TEXT, NO_LEVELS_TEXT, NO_OPEN_DECISIONS_TEXT,
    NO_PENDING_LEVELS_TEXT, NOT_AVAILABLE_TEXT, PENDING_LEVELS_TITLE, PENDING_TEXT, PENDING_TEXT_ONE, RECORD_NOTE,
    SUPPLIER_DECLARED_ONLY_TEXT, TITLE, UNCHANGED_TEXT, analysisLines, baselineSentence, baselineTimeLine,
    changeGroups, concludedLines, conclusionLines, decisionParts, entriesTruncatedText, entryLine, fileName, fill,
    findingGroups, hiddenFindingsText, levelLines, levelsTruncatedText, manufacturerClassLine, notComparedText,
    packageLines, partPackageLines, pictureBanners as pictureBannersOf, safetyImpactReportAvailable, showComparison,
    showDecidedAfterFlag, sourceStateLine, truncatedText
} from '@/utils/safetyImpactReport'

const props = defineProps<{ releaseUuid: string, orgUuid?: string }>()

const store = useStore()
const available = computed((): boolean => safetyImpactReportAvailable(store.getters.myuser?.installationType))
// The org of the link (?org=) when it is a uuid, else the current organization of the store.
const org = computed((): string => {
    if (isUuid(props.orgUuid)) return props.orgUuid as string
    const mine = store.getters.myorg?.uuid
    return typeof mine === 'string' ? mine : ''
})

const report = ref<any>(null)
const loaded = ref(false)
const loading = ref(false)
const error = ref<string | null>(null)
const downloading = ref(false)
const downloadError = ref<string | null>(null)
let seq = 0

async function load () {
    const mySeq = ++seq
    loading.value = true
    error.value = null
    try {
        const r = await graphqlClient.query({
            query: GET_SAFETY_IMPACT_REPORT,
            variables: { org: org.value, release: props.releaseUuid },
            fetchPolicy: 'no-cache'
        })
        if (mySeq !== seq) return
        report.value = (r.data as any)?.safetyImpactReport ?? null
    } catch (err: any) {
        if (mySeq !== seq) return
        report.value = null
        error.value = graphqlRefusalText(err)
    } finally {
        if (mySeq === seq) {
            loading.value = false
            loaded.value = true
        }
    }
}

// No request until the edition is known to have the report and the org is a uuid.
watch([available, org, () => props.releaseUuid], ([isAvailable, o]) => {
    if (!isAvailable || !isUuid(o)) return
    load()
}, { immediate: true })

async function downloadJson () {
    downloading.value = true
    downloadError.value = null
    try {
        const r = await graphqlClient.query({
            query: GET_SAFETY_IMPACT_REPORT_JSON,
            variables: { org: org.value, release: props.releaseUuid },
            fetchPolicy: 'no-cache'
        })
        const json = (r.data as any)?.safetyImpactReportJson
        if (typeof json !== 'string') {
            downloadError.value = NOT_AVAILABLE_TEXT
            return
        }
        const blob = new Blob([json], { type: 'application/json' })
        const link = document.createElement('a')
        link.href = window.URL.createObjectURL(blob)
        link.download = fileName(props.releaseUuid)
        document.body.appendChild(link)
        link.click()
        document.body.removeChild(link)
        window.URL.revokeObjectURL(link.href)
    } catch (err: any) {
        downloadError.value = graphqlRefusalText(err)
    } finally {
        downloading.value = false
    }
}

const productView = computed(() => report.value?.release?.productView === true)
const picture = computed<any>(() => report.value?.devicePicture ?? {})
const changes = computed<any>(() => report.value?.changes ?? {})
const manufacturerClasses = computed<any[]>(() => picture.value.manufacturerClassVisible ? (picture.value.manufacturerClasses ?? []) : [])
const summary = computed<any[]>(() => picture.value.summary ?? [])
const parts = computed<any[]>(() => picture.value.parts ?? [])
const pictureBanners = computed(() => report.value ? pictureBannersOf(picture.value, productView.value) : [])
const pendingLine = computed(() => {
    const n = picture.value.pendingLevelCount ?? 0
    if (n === 1) return PENDING_TEXT_ONE
    return n > 1 ? fill(PENDING_TEXT, { n }) : null
})
const partsTruncatedLine = computed(() => truncatedText(parts.value.length, picture.value.partsTotal, picture.value.partsTruncated))
const comparison = computed(() => showComparison(changes.value))
const notComparedLine = computed(() => notComparedText(changes.value))
const groups = computed(() => changeGroups(changes.value.rows))
const rowsTruncatedLine = computed(() => truncatedText((changes.value.rows ?? []).length, changes.value.rowsTotal, changes.value.rowsTruncated))
const unchangedLine = computed(() => typeof changes.value.unchangedCount === 'number' ? fill(UNCHANGED_TEXT, { n: changes.value.unchangedCount }) : null)
const findings = computed<any>(() => report.value?.findings ?? {})
const decisions = computed<any>(() => report.value?.decisions ?? {})
const findingsNotRead = computed(() => findings.value.status === 'NOT_READ')
const decisionsNotRead = computed(() => decisions.value.status === 'NOT_READ')
const findingGroupList = computed(() => findingGroups(findings.value.rows))
const hiddenFindingsLine = computed(() => hiddenFindingsText(findings.value))
const findingsTruncatedLine = computed(() => truncatedText((findings.value.rows ?? []).length, findings.value.rowsTotal, findings.value.rowsTruncated))
const decisionRows = computed<any[]>(() => decisions.value.rows ?? [])
const decisionSplit = computed(() => decisionParts(decisionRows.value))
// The open rows, then the concluded ones under their own heading; a part without rows has no table.
const decisionTables = computed<{ testId: string, title: string | null, rows: any[] }[]>(() => [
    { testId: 'impact-decisions', title: null, rows: decisionSplit.value.open },
    { testId: 'impact-decisions-concluded', title: CONCLUDED_DECISIONS_TITLE, rows: decisionSplit.value.concluded }
].filter(t => t.rows.length > 0))
const decisionsTruncatedLine = computed(() => truncatedText(decisionRows.value.length, decisions.value.rowsTotal, decisions.value.rowsTruncated))
const pendingLevels = computed<any[]>(() => decisions.value.pendingLevels ?? [])
const pendingTruncatedLine = computed(() => truncatedText(pendingLevels.value.length, decisions.value.pendingLevelsTotal, decisions.value.pendingLevelsTruncated))
const releaseLine = computed(() => {
    const r = report.value?.release ?? {}
    return `Release ${r.componentName ?? ''} ${r.version ?? ''}`.trim()
})

function partRelease (p: any): string {
    const r = p?.release ?? {}
    return `${r.componentName ?? ''} ${r.version ?? ''}`.trim()
}
</script>

<style scoped>
.wrap { word-break: break-word; overflow-wrap: anywhere; }
.impact-table td, .impact-table th { word-break: break-word; overflow-wrap: anywhere; white-space: normal; }
.impact-label { font-weight: bold; }
/* On a narrow window a table scrolls sideways instead of squeezing its cells. */
.impact-scroll { overflow-x: auto; }
.impact-scroll .impact-table { min-width: 560px; }
.impact-note { font-size: 12px; opacity: 0.8; }
.impact-flag { color: #f0a020; }
</style>
