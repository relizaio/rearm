<template>
    <n-modal
        v-model:show="isVisible"
        preset="card"
        title="Import VEX into this release's findings"
        style="width: 95%; max-width: 1600px;"
        :mask-closable="false"
        data-testid="import-release-vex-modal"
    >
        <!-- Plain flex stacks, not n-space: naive-ui 2.45's n-space gives every item wrapper the same key, so a v-if
             child that comes or goes among other items logs Vue's duplicate-key warning (FDAW-212 T-1). -->
        <div class="vex-stack">
            <!-- 1. Choose -->
            <n-form label-placement="left" :label-width="170" size="small">
                <n-form-item label="VEX file">
                    <n-upload v-model:file-list="fileList" :max="1" accept=".json,application/json"
                        :default-upload="false" data-testid="import-vex-file">
                        <n-button size="small">Choose a CycloneDX JSON VEX or an OpenVEX file</n-button>
                    </n-upload>
                </n-form-item>
                <n-form-item label="Scope">
                    <n-space vertical :size="4" style="width: 100%;">
                        <n-select v-model:value="scope" :options="IMPORT_SCOPE_OPTIONS" style="max-width: 320px;"
                            data-testid="import-vex-scope" />
                        <n-text v-if="scope === 'ORG'" depth="3" style="font-size: 12px;" data-testid="import-vex-org-help">
                            {{ ORG_SCOPE_HELP }}
                        </n-text>
                    </n-space>
                </n-form-item>
                <n-form-item label="Who wrote it">
                    <n-select v-model:value="issuerClass" :options="IMPORT_ISSUER_OPTIONS" style="max-width: 320px;"
                        data-testid="import-vex-issuer" />
                </n-form-item>
                <n-form-item label="Discovery method" required>
                    <n-select v-model:value="discoveryMethod" :options="DISCOVERY_METHOD_OPTIONS" clearable
                        placeholder="How the vulnerabilities were found" style="max-width: 320px;"
                        data-testid="import-vex-method" />
                </n-form-item>
                <n-button type="primary" size="small" :loading="previewing" :disabled="!file || previewing"
                    data-testid="import-vex-preview" @click="runPreview">
                    Preview
                </n-button>
            </n-form>

            <n-alert v-if="errorText" type="error" data-testid="import-vex-error">
                <span class="vex-text">{{ errorText }}</span>
            </n-alert>

            <!-- 2. Preview -->
            <div v-if="preview" class="vex-stack" data-testid="import-vex-preview-block">
                <n-text data-testid="import-vex-summary">
                    {{ formatWords }}: {{ preview.statementsTotal }} {{ preview.statementsTotal === 1 ? 'entry' : 'entries' }},
                    {{ preview.rows.length }} {{ preview.rows.length === 1 ? 'row' : 'rows' }} for findings of this release
                </n-text>
                <n-alert v-if="preview.boundExceeded || preview.errorMessages.length" type="warning"
                    data-testid="import-vex-messages">
                    <div v-if="preview.boundExceeded" data-testid="import-vex-bound">
                        This document is over the import limits, so nothing can be applied from it.
                    </div>
                    <div v-for="(m, i) in preview.errorMessages" :key="i" class="vex-text">{{ m }}</div>
                </n-alert>
                <n-alert v-if="methodChanged" type="info" data-testid="import-vex-method-changed">{{ METHOD_CHANGED_TEXT }}</n-alert>

                <div v-if="preview.rows.length" style="overflow-x: auto;">
                    <table class="vex-preview-table" data-testid="import-vex-rows">
                        <thead>
                            <tr>
                                <th>Apply</th>
                                <th>Entry</th>
                                <th>Finding</th>
                                <th>Package</th>
                                <th>Current assessment</th>
                                <th>New assessment</th>
                                <th>Severity</th>
                                <th>Discovery method</th>
                                <th>What happens</th>
                                <th>Gaps after apply</th>
                                <th></th>
                            </tr>
                        </thead>
                        <tbody>
                            <template v-for="row in preview.rows" :key="rowKey(row)">
                                <tr :data-testid="`import-vex-row-${rowKey(row)}`">
                                    <td>
                                        <n-checkbox :checked="checked.has(rowKey(row))" :disabled="!rowCheckable(row)"
                                            data-testid="import-vex-row-check"
                                            @update:checked="(v: boolean) => setChecked(row, v)" />
                                    </td>
                                    <td>{{ entryNumber(row.statementIndex) }}</td>
                                    <td>
                                        <span class="vex-text">{{ row.findingId }}</span>
                                        <n-tag v-if="row.knownExploited" size="tiny" type="error" style="margin-left: 4px;"
                                            data-testid="import-vex-kev">KEV</n-tag>
                                        <div v-if="row.statementFindingId && row.statementFindingId !== row.findingId"
                                            class="vex-sub" data-testid="import-vex-named-as">
                                            named as <span class="vex-text">{{ row.statementFindingId }}</span>
                                        </div>
                                    </td>
                                    <td>
                                        <span class="vex-text">{{ row.findingPurl }}</span>
                                        <div v-if="row.topProduct" class="vex-sub">in <span class="vex-text">{{ row.topProduct }}</span></div>
                                    </td>
                                    <td>{{ currentText(row.current) }}</td>
                                    <td>
                                        {{ newStateText(row) }}
                                        <div v-for="(line, i) in riskLines(row)" :key="i" class="vex-sub vex-text"
                                            data-testid="import-vex-risk">{{ line }}</div>
                                    </td>
                                    <td data-testid="import-vex-severity">{{ severityText(row) }}</td>
                                    <td data-testid="import-vex-method-cell">{{ methodText(row) }}</td>
                                    <td class="vex-text" data-testid="import-vex-what">{{ whatHappens(row, mode) }}</td>
                                    <td data-testid="import-vex-gaps">{{ gapsText(row.gaps) || 'none' }}</td>
                                    <td>
                                        <n-button text size="tiny" type="primary" data-testid="import-vex-expand"
                                            @click="toggleExpanded(row)">
                                            {{ expanded.has(rowKey(row)) ? 'Hide text' : 'Show text' }}
                                        </n-button>
                                    </td>
                                </tr>
                                <tr v-if="expanded.has(rowKey(row))" class="vex-detail-row"
                                    :data-testid="`import-vex-detail-${rowKey(row)}`">
                                    <td colspan="11">
                                        <div v-if="row.details !== null && row.details !== undefined" data-testid="import-vex-details">
                                            <strong>Details:</strong>
                                            <div class="vex-text">{{ row.details }}</div>
                                            <n-text v-if="row.detailsTruncated" depth="3" style="font-size: 12px;">{{ DETAILS_TRUNCATED_TEXT }}</n-text>
                                        </div>
                                        <n-text v-if="row.detailsSuffixRemoved" depth="3" style="font-size: 12px;"
                                            data-testid="import-vex-suffix-removed">{{ DETAILS_SUFFIX_REMOVED_TEXT }}</n-text>
                                        <div v-if="row.recommendation !== null && row.recommendation !== undefined"
                                            data-testid="import-vex-recommendation">
                                            <strong>Recommendation:</strong>
                                            <div class="vex-text">{{ row.recommendation }}</div>
                                        </div>
                                        <div v-if="row.workaround !== null && row.workaround !== undefined"
                                            data-testid="import-vex-workaround">
                                            <strong>Workaround:</strong>
                                            <div class="vex-text">{{ row.workaround }}</div>
                                        </div>
                                        <div v-if="row.translationNotes?.length" data-testid="import-vex-notes">
                                            <strong>Translation notes:</strong>
                                            <div v-for="(n, i) in row.translationNotes" :key="i" class="vex-text">{{ n }}</div>
                                        </div>
                                    </td>
                                </tr>
                            </template>
                        </tbody>
                    </table>
                </div>

                <div v-if="preview.unmatched.length" data-testid="import-vex-unmatched">
                    <n-h4 style="margin: 8px 0 4px;">Entries that match no finding of this release ({{ preview.unmatched.length }})</n-h4>
                    <table class="vex-preview-table">
                        <thead>
                            <tr><th>Entry</th><th>Vulnerability</th><th>Why</th></tr>
                        </thead>
                        <tbody>
                            <tr v-for="entry in preview.unmatched" :key="entry.statementIndex"
                                :data-testid="`import-vex-unmatched-${entry.statementIndex}`">
                                <td>{{ entryNumber(entry.statementIndex) }}</td>
                                <td class="vex-text">{{ entry.findingId || '(no id)' }}</td>
                                <td>
                                    <span class="vex-text">{{ unmatchedReasonText(entry) }}</span>
                                    <ul v-if="entry.references?.length" class="vex-refs">
                                        <li v-for="(ref, i) in entry.references" :key="i" data-testid="import-vex-ref">
                                            <span class="vex-text">{{ refLabel(ref) }}</span>: {{ refReasonText(ref) }}
                                        </li>
                                    </ul>
                                </td>
                            </tr>
                        </tbody>
                    </table>
                </div>

                <!-- 3. Apply -->
                <n-space v-if="!result" vertical :size="8">
                    <n-radio-group v-model:value="mode" name="importVexMode" data-testid="import-vex-mode">
                        <n-space>
                            <n-radio v-for="o in IMPORT_MODE_OPTIONS" :key="o.value" :value="o.value"
                                :data-testid="`import-vex-mode-${o.value}`">{{ o.label }}</n-radio>
                        </n-space>
                    </n-radio-group>
                    <n-space align="center">
                        <n-button type="primary" :loading="applying" :disabled="!canApply"
                            data-testid="import-vex-apply" @click="runApply">
                            Apply {{ checked.size }} {{ checked.size === 1 ? 'row' : 'rows' }}
                        </n-button>
                        <n-text v-if="!discoveryMethod" depth="3" style="font-size: 12px;">Choose a discovery method to apply.</n-text>
                    </n-space>
                </n-space>
            </div>

            <n-alert v-if="result" type="success" data-testid="import-vex-result">
                <div v-for="(line, i) in resultLines(result)" :key="i">{{ line }}</div>
                <div v-if="result.skipped.length" data-testid="import-vex-skipped" style="margin-top: 6px;">
                    <strong>Not applied:</strong>
                    <div v-for="(s, i) in result.skipped" :key="i" class="vex-text">
                        Entry {{ entryNumber(s.statementIndex) }}, {{ findingIdOf(s) }}: {{ skipText(s) }}
                    </div>
                </div>
                <div v-for="(m, i) in result.errorMessages" :key="`e${i}`" class="vex-text">{{ m }}</div>
            </n-alert>
        </div>
    </n-modal>
</template>

<script lang="ts">
export default {
    name: 'ImportReleaseVexModal'
}
</script>

<script lang="ts" setup>
// Every value that comes from the VEX (ids, purls, details, recommendation, workaround, notes, messages) is shown as
// interpolated text, never inserted as markup; text that spans lines keeps its line breaks through CSS (vex-text).
import { computed, ref, watch } from 'vue'
import {
    NAlert, NButton, NCheckbox, NForm, NFormItem, NH4, NModal, NRadio, NRadioGroup, NSelect, NSpace, NTag, NText, NUpload
} from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { APPLY_RELEASE_VEX_IMPORT, PREVIEW_RELEASE_VEX_IMPORT } from '@/graphql/vexImport'
import { DISCOVERY_METHOD_OPTIONS } from '@/constants/vulnAnalysis'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import {
    currentText, DETAILS_SUFFIX_REMOVED_TEXT, DETAILS_TRUNCATED_TEXT, entryNumber, gapsText, IMPORT_ISSUER_OPTIONS,
    IMPORT_MODE_OPTIONS, IMPORT_SCOPE_OPTIONS, type ImportModeChoice, METHOD_CHANGED_TEXT, methodText, newStateText,
    ORG_SCOPE_HELP, refLabel, refReasonText, resultLines, riskLines, rowCheckable, rowCheckedByDefault, rowKey,
    severityText, skipText, unmatchedReasonText, whatHappens
} from '@/utils/releaseVexImport'

const props = withDefaults(defineProps<{
    show: boolean
    org?: string
    release: string
}>(), { org: '' })

const emit = defineEmits<{
    'update:show': [value: boolean]
    applied: [result: any]
}>()

const isVisible = computed({
    get: () => props.show,
    set: (v: boolean) => emit('update:show', v)
})

const fileList = ref<any[]>([])
const file = computed((): File | null => fileList.value?.[0]?.file ?? null)
const scope = ref('RELEASE')
const issuerClass = ref('SELF')
const discoveryMethod = ref<string | null>(null)
const mode = ref<ImportModeChoice>('AUTO_ACCEPT')

const preview = ref<any | null>(null)
const previewMethod = ref<string | null>(null)
const checked = ref<Set<string>>(new Set())
const expanded = ref<Set<string>>(new Set())
const result = ref<any | null>(null)
const errorText = ref('')
const previewing = ref(false)
const applying = ref(false)

const formatWords = computed(() => (preview.value?.format === 'OPENVEX' ? 'OpenVEX' : 'CycloneDX VEX'))
const methodChanged = computed(() => !!preview.value && !result.value && previewMethod.value !== discoveryMethod.value)
const canApply = computed(() => !!preview.value && !preview.value.boundExceeded && !!discoveryMethod.value
    && checked.value.size > 0 && !applying.value && !result.value && !!file.value)

function clearPreview () {
    preview.value = null
    previewMethod.value = null
    checked.value = new Set()
    expanded.value = new Set()
    result.value = null
    errorText.value = ''
}

function resetAll () {
    fileList.value = []
    scope.value = 'RELEASE'
    issuerClass.value = 'SELF'
    discoveryMethod.value = null
    mode.value = 'AUTO_ACCEPT'
    clearPreview()
}

// A preview is for one file, scope and issuer: changing any of them asks for a new preview.
watch([file, scope, issuerClass], clearPreview)
watch(() => props.show, (open) => { if (open) resetAll() })

function setChecked (row: any, value: boolean) {
    if (!rowCheckable(row)) return
    const next = new Set(checked.value)
    if (value) next.add(rowKey(row))
    else next.delete(rowKey(row))
    checked.value = next
}

function toggleExpanded (row: any) {
    const next = new Set(expanded.value)
    const key = rowKey(row)
    if (next.has(key)) next.delete(key)
    else next.add(key)
    expanded.value = next
}

function findingIdOf (skip: any): string {
    const row = preview.value?.rows?.find((r: any) => r.statementIndex === skip.statementIndex && r.findingKey === skip.findingKey)
    return row?.findingId ?? skip.findingKey
}

async function runPreview () {
    if (!file.value) return
    clearPreview()
    previewing.value = true
    const method = discoveryMethod.value
    try {
        const r: any = await graphqlClient.mutate({
            mutation: PREVIEW_RELEASE_VEX_IMPORT,
            variables: {
                release: props.release,
                file: file.value,
                scope: scope.value,
                issuerClass: issuerClass.value,
                discoveryMethod: method
            },
            fetchPolicy: 'no-cache'
        })
        const p = r?.data?.previewReleaseVexImport
        if (!p) {
            errorText.value = graphqlRefusalText(r) || 'The preview returned nothing.'
            return
        }
        preview.value = { ...p, rows: p.rows || [], unmatched: p.unmatched || [], errorMessages: p.errorMessages || [] }
        previewMethod.value = method
        checked.value = new Set(preview.value.rows.filter(rowCheckedByDefault).map(rowKey))
    } catch (e: any) {
        errorText.value = graphqlRefusalText(e)
    } finally {
        previewing.value = false
    }
}

async function runApply () {
    if (!canApply.value) return
    applying.value = true
    errorText.value = ''
    const rows = preview.value.rows
        .filter((r: any) => checked.value.has(rowKey(r)) && rowCheckable(r))
        .map((r: any) => ({ statementIndex: r.statementIndex, findingKey: r.findingKey }))
    try {
        const r: any = await graphqlClient.mutate({
            mutation: APPLY_RELEASE_VEX_IMPORT,
            variables: {
                release: props.release,
                file: file.value,
                scope: scope.value,
                issuerClass: issuerClass.value,
                discoveryMethod: discoveryMethod.value,
                mode: mode.value,
                documentDigest: preview.value.documentDigest,
                rows
            },
            fetchPolicy: 'no-cache'
        })
        const res = r?.data?.applyReleaseVexImport
        if (!res) {
            errorText.value = graphqlRefusalText(r) || 'The import returned nothing.'
            return
        }
        result.value = { ...res, skipped: res.skipped || [], errorMessages: res.errorMessages || [] }
        emit('applied', result.value)
    } catch (e: any) {
        errorText.value = graphqlRefusalText(e)
    } finally {
        applying.value = false
    }
}
</script>

<style scoped>
.vex-stack {
    display: flex;
    flex-direction: column;
    gap: 16px;
}
.vex-stack > * {
    max-width: 100%;
}
.vex-text {
    white-space: pre-wrap;
    overflow-wrap: anywhere;
}
.vex-sub {
    font-size: 12px;
    opacity: 0.8;
}
.vex-preview-table {
    width: 100%;
    border-collapse: collapse;
    font-size: 13px;
}
.vex-preview-table th,
.vex-preview-table td {
    border-bottom: 1px solid rgba(128, 128, 128, 0.25);
    padding: 4px 6px;
    text-align: left;
    vertical-align: top;
}
.vex-detail-row td {
    background: rgba(128, 128, 128, 0.06);
}
.vex-refs {
    margin: 4px 0 0;
    padding-left: 18px;
}
</style>
