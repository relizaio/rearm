<template>
    <n-spin :show="loading">
        <n-card v-if="proposal" :title="`VEX Proposal — ${proposal.findingId}`">
            <div v-if="originLine" style="margin-bottom: 12px;" data-testid="vex-proposal-origin">
                {{ originLine }}
                <router-link v-if="originReleaseLink" :to="originReleaseLink" data-testid="vex-proposal-origin-release">open the release</router-link>
            </div>

            <n-alert v-if="sameScopeAnalyses.length > 0" type="info" style="margin-bottom: 12px;">
                <template #header>Finding-analysis row exists at this scope</template>
                <div style="margin-bottom: 6px;">
                    A <strong>{{ sameScopeAnalyses[0].analysisState }}</strong> analysis row exists for
                    <code>{{ proposal.findingId }}</code> on
                    <code>{{ proposal.location }}</code>
                    at <strong>{{ proposal.scope }}</strong> scope.
                </div>
                <n-button text type="primary" @click="goToFindingAnalysis">Open in Finding Analysis →</n-button>
            </n-alert>

            <n-grid :cols="2" x-gap="24">
                <n-gi>
                    <n-h4>Original VEX statement</n-h4>
                    <!-- word-wrap: the statement JSON routinely carries long single-line
                         string values (analysis.detail); without wrapping the pre keeps
                         white-space: pre and overflows the grid cell, running underneath
                         the proposed-analysis column. -->
                    <n-code language="json" :code="formatJson(proposal.sourceStatementJson)" word-wrap />
                </n-gi>
                <n-gi>
                    <n-h4>
                        Proposed ReARM analysis
                        <n-button v-if="proposal.status === 'PENDING' && !editing"
                            text size="small" type="primary" style="margin-left: 8px;"
                            @click="startEditing">
                            Modify
                        </n-button>
                    </n-h4>

                    <!-- Read-only view -->
                    <n-descriptions v-if="!editing" :column="1" bordered label-placement="left" :label-style="{ width: '160px', minWidth: '160px' }">
                        <n-descriptions-item label="Vulnerability">{{ proposal.findingId }}</n-descriptions-item>
                        <n-descriptions-item label="Location">{{ proposal.rawLocation }}</n-descriptions-item>
                        <n-descriptions-item label="Scope">
                            <n-tag size="small" round style="margin-right: 6px;">{{ proposal.scope }}</n-tag>
                            <router-link v-if="scopeLink" :to="scopeLink.to" target="_blank">{{ scopeLink.text }}</router-link>
                            <span v-else-if="proposal.scope !== 'ORG' && proposal.scope !== 'RESOURCE_GROUP'"
                                class="text-muted">{{ proposal.scopeUuid }}</span>
                            <span v-if="scopePath && scopePath !== scopeLink?.text" class="text-muted" style="margin-left: 8px;">
                                ({{ scopePath }})
                            </span>
                        </n-descriptions-item>
                        <n-descriptions-item label="State">{{ proposal.analysisState }}</n-descriptions-item>
                        <n-descriptions-item label="Justification">{{ proposal.analysisJustification ?? '—' }}</n-descriptions-item>
                        <n-descriptions-item label="Responses">{{ (proposal.responses?.length ? proposal.responses.join(', ') : '—') }}</n-descriptions-item>
                        <n-descriptions-item label="Severity">{{ proposal.severity ?? '—' }}</n-descriptions-item>
                        <n-descriptions-item label="Aliases">{{ (proposal.findingAliases?.length ? proposal.findingAliases.join(', ') : '—') }}</n-descriptions-item>
                        <n-descriptions-item label="Details">{{ proposal.details ?? '—' }}</n-descriptions-item>
                        <n-descriptions-item label="Recommendation">{{ proposal.recommendation ?? '—' }}</n-descriptions-item>
                        <n-descriptions-item label="Workaround">{{ proposal.workaround ?? '—' }}</n-descriptions-item>
                        <n-descriptions-item v-if="assessmentServed" label="Discovery method">
                            <span data-testid="vex-proposal-method">{{ proposal.discoveryMethod ? discoveryMethodLabel(proposal.discoveryMethod) : '—' }}</span>
                        </n-descriptions-item>
                        <n-descriptions-item v-if="proposal.riskLevel" label="Risk level">
                            <span data-testid="vex-proposal-risk-level">{{ riskLevelLabel(proposal.riskLevel) }}</span>
                        </n-descriptions-item>
                        <n-descriptions-item v-if="proposal.controls?.length" label="Risk controls">
                            <div v-for="(c, i) in proposal.controls" :key="i" style="white-space: pre-wrap;"
                                data-testid="vex-proposal-control">{{ controlTypeLabel(c.type) }}: {{ c.description }}</div>
                        </n-descriptions-item>
                        <n-descriptions-item label="Status">{{ proposal.status }}</n-descriptions-item>
                    </n-descriptions>

                    <!-- Edit form -->
                    <n-form v-else label-placement="left" :label-width="160" size="small">
                        <n-form-item label="State">
                            <n-select v-model:value="edits.analysisState" :options="stateOptions" />
                        </n-form-item>
                        <n-form-item label="Justification">
                            <n-select v-model:value="edits.analysisJustification" :options="justificationOptions" clearable />
                        </n-form-item>
                        <n-form-item label="Responses">
                            <n-select v-model:value="edits.responses" :options="responseOptions" multiple clearable />
                        </n-form-item>
                        <n-form-item label="Severity">
                            <n-select v-model:value="edits.severity" :options="severityOptions" clearable />
                        </n-form-item>
                        <n-form-item label="Details">
                            <n-input v-model:value="edits.details" type="textarea" :autosize="{ minRows: 2, maxRows: 4 }" placeholder="Impact statement / details" />
                        </n-form-item>
                        <n-form-item label="Recommendation">
                            <n-input v-model:value="edits.recommendation" type="textarea" :autosize="{ minRows: 2, maxRows: 4 }" placeholder="Recommended action" />
                        </n-form-item>
                        <n-form-item label="Workaround">
                            <n-input v-model:value="edits.workaround" type="textarea" :autosize="{ minRows: 2, maxRows: 4 }" placeholder="Workaround text" />
                        </n-form-item>
                        <n-form-item v-if="assessmentServed" label="Discovery method">
                            <n-select v-model:value="edits.discoveryMethod" :options="DISCOVERY_METHOD_OPTIONS" clearable
                                data-testid="vex-proposal-method-select" />
                        </n-form-item>
                        <n-space>
                            <n-button size="small" type="primary" :loading="busy" @click="onSaveEdits">Save changes</n-button>
                            <n-button size="small" @click="cancelEditing">Cancel</n-button>
                        </n-space>
                    </n-form>

                    <n-divider />
                    <n-h4 v-if="proposal.translationNotes?.length">Translation notes</n-h4>
                    <n-list v-if="proposal.translationNotes?.length" bordered>
                        <n-list-item v-for="(note, i) in proposal.translationNotes" :key="i">{{ note }}</n-list-item>
                    </n-list>
                </n-gi>
            </n-grid>

            <n-divider />
            <n-h4 v-if="otherAnalyses.length || proposal.demotionReason">Existing analyses at other scopes for this finding</n-h4>
            <n-alert v-if="hasDemotion('BROADER_SCOPE_CONFLICT')" type="warning" style="margin-bottom: 12px;">
                Auto-accept was demoted to STAGE: an analysis at a broader scope already exists with a different
                suppression class. Review the rows below before accepting.
            </n-alert>
            <n-alert v-if="hasDemotion('SEVERITY_MISSING')" type="warning" style="margin-bottom: 12px;">
                Auto-accept was demoted to STAGE: the inbound statement has no severity and the system could not
                derive one from existing finding analyses or the canonical vulnerability record.
                <strong>Use Modify to set severity</strong> before accepting.
            </n-alert>
            <n-alert v-if="hasDemotion('JUSTIFICATION_REQUIRED')" type="warning" style="margin-bottom: 12px;">
                Auto-accept was demoted to STAGE: this organization requires a justification for Not affected and the
                statement has none. <strong>Use Modify to set a justification before accepting.</strong>
            </n-alert>
            <n-data-table
                v-if="otherAnalyses.length"
                :columns="otherAnalysisColumns"
                :data="otherAnalyses"
                :pagination="{ pageSize: 10 }"
                size="small" />
            <n-text v-else-if="proposal.demotionReason" depth="3">
                No additional context rows found at this load — they may have been removed since the proposal was created.
            </n-text>

            <n-divider />

            <!-- Action area for PENDING -->
            <template v-if="proposal.status === 'PENDING' && !editing">
                <n-alert v-if="sameScopeAnalyses.length > 0" type="warning" style="margin-bottom: 12px;">
                    A finding-analysis row already exists at this exact scope (likely from an earlier accepted proposal).
                    <strong>Rejecting this proposal won't remove that row</strong> — Reject is an audit-only action on this batch entry. To change the rendered state, accept a contradicting VEX or edit the analysis directly.
                </n-alert>

                <n-space vertical :size="8">
                    <n-input
                        v-model:value="actionComment"
                        type="textarea"
                        :autosize="{ minRows: 2, maxRows: 4 }"
                        placeholder="Optional comment (reviewer note for accept, reason for reject)" />
                    <n-space>
                        <n-button type="primary" :loading="busy" :disabled="!proposal.severity" @click="onAccept">Accept</n-button>
                        <n-button type="error" :loading="busy" :disabled="!actionComment.trim()" @click="onReject">
                            Reject
                        </n-button>
                        <n-text v-if="!proposal.severity" depth="3" style="font-size: 12px; align-self: center;">
                            (Severity is required — use Modify to set it)
                        </n-text>
                        <n-text v-else-if="!actionComment.trim()" depth="3" style="font-size: 12px; align-self: center;">
                            (Reject requires a comment)
                        </n-text>
                    </n-space>
                </n-space>
            </template>

            <!-- Acted summary for completed proposals -->
            <n-alert v-else-if="proposal.mitigationAttestation && !proposal.targetVulnAnalysis && attestation?.status === 'WAIVED'" type="info">
                Proposal is <strong>{{ proposal.status }}</strong>; the linked mitigation was <strong>waived</strong>, so the deferred finding-analysis write is permanently abandoned.
                <div style="margin-top: 6px;">
                    <span v-if="proposal.actedBy" style="font-size: 12px;">Acted by: {{ formatUser(proposal.actedBy) }} at {{ formatTime(proposal.actedAt) }}</span>
                </div>
                <div v-if="proposal.statusReason" style="margin-top: 6px;">
                    <strong>Comment:</strong> {{ proposal.statusReason }}
                </div>
                <n-button text type="primary" @click="goToAttestation">Open attestation →</n-button>
            </n-alert>
            <n-alert v-else-if="proposal.mitigationAttestation && !proposal.targetVulnAnalysis" type="warning">
                Proposal is <strong>{{ proposal.status }}</strong>; the finding-analysis write is <strong>deferred</strong> until the linked mitigation is attested or waived.
                <div style="margin-top: 6px;">
                    <span v-if="proposal.actedBy" style="font-size: 12px;">Acted by: {{ formatUser(proposal.actedBy) }} at {{ formatTime(proposal.actedAt) }}</span>
                </div>
                <div v-if="proposal.statusReason" style="margin-top: 6px;">
                    <strong>Comment:</strong> {{ proposal.statusReason }}
                </div>
                <n-button text type="primary" @click="goToAttestation">Open attestation →</n-button>
            </n-alert>
            <n-alert v-else-if="proposal.mitigationAttestation && proposal.targetVulnAnalysis" type="success">
                Proposal is <strong>{{ proposal.status }}</strong>. Mitigation has been attested and a finding-analysis row was written.
                <div style="margin-top: 6px;">
                    <span v-if="proposal.actedBy" style="font-size: 12px;">Acted by: {{ formatUser(proposal.actedBy) }} at {{ formatTime(proposal.actedAt) }}</span>
                </div>
                <div v-if="proposal.statusReason" style="margin-top: 6px;">
                    <strong>Comment:</strong> {{ proposal.statusReason }}
                </div>
                <n-button text type="primary" @click="goToAttestation">View attestation →</n-button>
            </n-alert>
            <n-alert v-else-if="proposal.status !== 'PENDING'" :type="proposal.status === 'ACCEPTED' ? 'success' : 'info'">
                Proposal is <strong>{{ proposal.status }}</strong>.
                <div style="margin-top: 6px;">
                    <span v-if="proposal.actedBy" style="font-size: 12px;">Acted by: {{ formatUser(proposal.actedBy) }} at {{ formatTime(proposal.actedAt) }}</span>
                </div>
                <div v-if="proposal.statusReason" style="margin-top: 6px;">
                    <strong>Comment:</strong> {{ proposal.statusReason }}
                </div>
            </n-alert>
        </n-card>
    </n-spin>
</template>

<script lang="ts">
export default {
    name: 'VexProposalReview'
}
</script>
<script lang="ts" setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useStore } from 'vuex'
import {
    NAlert, NButton, NCard, NCode, NDataTable, NDescriptions, NDescriptionsItem, NDivider,
    NForm, NFormItem, NGi, NGrid, NH4, NInput, NList, NListItem, NSelect, NSpace, NSpin, NTag, NText, useMessage
} from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { useOrgUsersIndex } from '@/utils/userLookup'
import { isUuid, upstreamSourcesAvailable } from '@/utils/upstream'
import { GET_VEX_PROPOSAL_ORIGIN } from '@/utils/upstreamMarkerQueries'
import { GET_UPSTREAM_SOURCE } from '@/utils/upstreamSourceQueries'
import {
    ACCEPT_VEX_PROPOSAL, GET_MITIGATION_ATTESTATION, GET_VEX_PROPOSAL,
    GET_VULN_ANALYSIS_BY_LOCATION_AND_FINDING, REJECT_VEX_PROPOSAL, UPDATE_VEX_PROPOSAL
} from '@/graphql/vexImport'
import { DISCOVERY_METHOD_OPTIONS } from '@/constants/vulnAnalysis'
import { loadWithSchemaDriftFallback, withoutAdditiveFields } from '@/utils/graphqlDriftFallback'
import { controlTypeLabel, discoveryMethodLabel, riskLevelLabel } from '@/utils/releaseVexImport'

const route = useRoute()
const router = useRouter()
const message = useMessage()
const uuid = computed(() => route.params.uuid as string)
const orgUuid = computed(() => route.params.orguuid as string)
const { format: formatUser } = useOrgUsersIndex(orgUuid)

function goToAttestation () {
    if (!proposal.value?.mitigationAttestation) return
    router.push({
        name: 'MitigationAttestationReview',
        params: { orguuid: orgUuid.value, uuid: proposal.value.mitigationAttestation }
    })
}

function goToFindingAnalysis () {
    if (!proposal.value) return
    router.push({
        name: 'VulnerabilityAnalysis',
        params: { orguuid: orgUuid.value },
        query: { cveId: proposal.value.findingId }
    })
}

const actionComment = ref('')
const busy = ref(false)
const loading = ref(false)
const proposal = ref<any | null>(null)
// false on a backend without the proposal's discovery method, risk level and controls (the CE mirror until the ce-sync)
const assessmentServed = ref(true)
const attestation = ref<any | null>(null)
const allAnalyses = ref<any[]>([])

const editing = ref(false)
const edits = ref<any>({
    analysisState: null,
    analysisJustification: null,
    details: null,
    severity: null,
    responses: [],
    recommendation: null,
    workaround: null,
    discoveryMethod: null,
})

const stateOptions = [
    { label: 'EXPLOITABLE', value: 'EXPLOITABLE' },
    { label: 'IN_TRIAGE', value: 'IN_TRIAGE' },
    { label: 'NOT_AFFECTED', value: 'NOT_AFFECTED' },
    { label: 'FALSE_POSITIVE', value: 'FALSE_POSITIVE' },
    { label: 'RESOLVED', value: 'RESOLVED' },
]
const justificationOptions = [
    { label: 'CODE_NOT_PRESENT', value: 'CODE_NOT_PRESENT' },
    { label: 'CODE_NOT_REACHABLE', value: 'CODE_NOT_REACHABLE' },
    { label: 'REQUIRES_CONFIGURATION', value: 'REQUIRES_CONFIGURATION' },
    { label: 'REQUIRES_DEPENDENCY', value: 'REQUIRES_DEPENDENCY' },
    { label: 'REQUIRES_ENVIRONMENT', value: 'REQUIRES_ENVIRONMENT' },
    { label: 'PROTECTED_BY_COMPILER', value: 'PROTECTED_BY_COMPILER' },
    { label: 'PROTECTED_AT_RUNTIME', value: 'PROTECTED_AT_RUNTIME' },
    { label: 'PROTECTED_AT_PERIMETER', value: 'PROTECTED_AT_PERIMETER' },
    { label: 'PROTECTED_BY_MITIGATING_CONTROL', value: 'PROTECTED_BY_MITIGATING_CONTROL' },
]
const responseOptions = [
    { label: 'CAN_NOT_FIX', value: 'CAN_NOT_FIX' },
    { label: 'WILL_NOT_FIX', value: 'WILL_NOT_FIX' },
    { label: 'UPDATE', value: 'UPDATE' },
    { label: 'ROLLBACK', value: 'ROLLBACK' },
    { label: 'WORKAROUND_AVAILABLE', value: 'WORKAROUND_AVAILABLE' },
]
const severityOptions = [
    { label: 'CRITICAL', value: 'CRITICAL' },
    { label: 'HIGH', value: 'HIGH' },
    { label: 'MEDIUM', value: 'MEDIUM' },
    { label: 'LOW', value: 'LOW' },
    { label: 'INFO', value: 'INFO' },
    { label: 'UNASSIGNED', value: 'UNASSIGNED' },
]

function hasDemotion (reason: string): boolean {
    // demotionReason is a ';'-separated list (e.g. "BROADER_SCOPE_CONFLICT;SEVERITY_MISSING")
    // so both banners can render simultaneously.
    const raw = proposal.value?.demotionReason
    if (!raw) return false
    return raw.split(';').map((s: string) => s.trim()).includes(reason)
}

// Scope display: the backend resolves scope+scopeUuid into component / branch /
// release names. Link text is the MOST SPECIFIC name; the fuller path is shown
// beside it. Falls back to the raw uuid when the scoped object no longer
// resolves, and to the bare enum for ORG scope.
const scopePath = computed(() => {
    const p: any = proposal.value
    if (!p) return ''
    return [p.scopeComponentName, p.scopeBranchName, p.scopeReleaseVersion].filter(Boolean).join(' / ')
})

const scopeLink = computed(() => {
    const p: any = proposal.value
    if (!p) return null
    if (p.scope === 'RELEASE' && p.scopeReleaseUuid) {
        return { text: p.scopeReleaseVersion || p.scopeReleaseUuid, to: `/release/show/${p.scopeReleaseUuid}` }
    }
    if (p.scope === 'BRANCH' && p.scopeBranchUuid && p.scopeComponentUuid) {
        return {
            text: p.scopeBranchName || p.scopeBranchUuid,
            to: `/componentsOfOrg/${p.org}/${p.scopeComponentUuid}/${p.scopeBranchUuid}`
        }
    }
    if (p.scope === 'COMPONENT' && p.scopeComponentUuid) {
        return { text: p.scopeComponentName || p.scopeComponentUuid, to: `/componentsOfOrg/${p.org}/${p.scopeComponentUuid}` }
    }
    return null
})

const otherAnalyses = computed(() => {
    if (!proposal.value) return []
    return allAnalyses.value.filter((a: any) =>
        a.scope !== proposal.value.scope || a.scopeUuid !== proposal.value.scopeUuid)
})

const sameScopeAnalyses = computed(() => {
    if (!proposal.value) return []
    return allAnalyses.value.filter((a: any) =>
        a.scope === proposal.value.scope && a.scopeUuid === proposal.value.scopeUuid)
})

const otherAnalysisColumns = [
    { title: 'Scope', key: 'scope' },
    { title: 'Scope UUID', key: 'scopeUuid' },
    { title: 'State', key: 'analysisState' },
    { title: 'Justification', key: 'analysisJustification', render: (r: any) => r.analysisJustification ?? '—' },
]

async function fetchProposal () {
    loading.value = true
    try {
        const r = await loadWithSchemaDriftFallback(graphqlClient as any, {
            fullQuery: GET_VEX_PROPOSAL,
            coreQuery: withoutAdditiveFields(GET_VEX_PROPOSAL),
            variables: { uuid: uuid.value },
            extractPath: (d: any) => d?.getVexStatementProposal
        })
        assessmentServed.value = !r.degraded
        proposal.value = r.data ?? null
        if (proposal.value) {
            await fetchExistingAnalyses()
            await fetchAttestation()
        }
    } finally {
        loading.value = false
    }
}

async function fetchExistingAnalyses () {
    if (!proposal.value) return
    try {
        const r = await graphqlClient.query({
            query: GET_VULN_ANALYSIS_BY_LOCATION_AND_FINDING,
            variables: {
                org: proposal.value.org,
                location: proposal.value.location,
                findingId: proposal.value.findingId,
                findingType: proposal.value.findingType,
            },
            fetchPolicy: 'network-only'
        })
        allAnalyses.value = r.data?.getVulnAnalysisByLocationAndFinding ?? []
    } catch {
        allAnalyses.value = []
    }
}

async function fetchAttestation () {
    if (!proposal.value?.mitigationAttestation) {
        attestation.value = null
        return
    }
    try {
        const r = await graphqlClient.query({
            query: GET_MITIGATION_ATTESTATION,
            variables: { uuid: proposal.value.mitigationAttestation },
            fetchPolicy: 'network-only'
        })
        attestation.value = r.data?.getMitigationAttestation ?? null
    } catch {
        attestation.value = null
    }
}

onMounted(fetchProposal)

// Upstream sources (ReARM Pro): a supplier's statement says where it came from, read by documents
// of the feature, only behind the edition gate. A failed read shows nothing and is not an error.
const store = useStore()
const upstreamAvailable = computed((): boolean => upstreamSourcesAvailable(store.getters.myuser?.installationType))
const origin = ref<any | null>(null)
const originSourceName = ref('')

async function fetchOrigin () {
    if (!upstreamAvailable.value || !uuid.value) return
    try {
        const r: any = await graphqlClient.query({ query: GET_VEX_PROPOSAL_ORIGIN, variables: { uuid: uuid.value }, fetchPolicy: 'no-cache' })
        origin.value = r?.data?.getVexStatementProposal?.ingested ?? null
    } catch {
        return
    }
    if (!origin.value) return
    try {
        const r: any = await graphqlClient.query({ query: GET_UPSTREAM_SOURCE, variables: { uuid: origin.value.source }, fetchPolicy: 'no-cache' })
        originSourceName.value = r?.data?.upstreamSource?.name ?? ''
    } catch {
        // read access to the whole organization is needed: "an upstream source" stands in
    }
}

onMounted(fetchOrigin)

const originLine = computed((): string => {
    const o = origin.value
    if (!o) return ''
    const line = 'Supplier statement from ' + (originSourceName.value || 'an upstream source') + ', collection version ' + o.collectionVersion
    return o.presence === 'GONE' ? line + ', gone upstream' : line
})

const originReleaseLink = computed(() => (origin.value && isUuid(proposal.value?.scopeReleaseUuid)
    ? { name: 'ReleaseView', params: { uuid: proposal.value.scopeReleaseUuid } }
    : null))

function formatJson (s: string): string {
    try { return JSON.stringify(JSON.parse(s), null, 2) } catch { return s }
}

function formatTime (s: string | null | undefined): string {
    if (!s) return '—'
    try { return new Date(s).toLocaleString() } catch { return s }
}

function startEditing () {
    edits.value = {
        analysisState: proposal.value.analysisState,
        analysisJustification: proposal.value.analysisJustification,
        details: proposal.value.details,
        severity: proposal.value.severity,
        responses: proposal.value.responses ? [...proposal.value.responses] : [],
        recommendation: proposal.value.recommendation,
        workaround: proposal.value.workaround,
        discoveryMethod: proposal.value.discoveryMethod ?? null,
    }
    editing.value = true
}

// The discovery method is sent only when one is chosen: left out keeps the proposal's (FDAW-175 3.3).
function proposalUpdatesOf (e: any): Record<string, unknown> {
    const { discoveryMethod, ...rest } = e
    return discoveryMethod ? { ...rest, discoveryMethod } : rest
}

function cancelEditing () {
    editing.value = false
}

async function onSaveEdits () {
    busy.value = true
    try {
        await graphqlClient.mutate({
            mutation: UPDATE_VEX_PROPOSAL,
            variables: { uuid: uuid.value, updates: proposalUpdatesOf(edits.value) }
        })
        message.success('Proposal updated')
        editing.value = false
        await fetchProposal()
    } catch (e: any) {
        message.error(e.message ?? 'Update failed')
    } finally { busy.value = false }
}

async function onAccept () {
    busy.value = true
    try {
        await graphqlClient.mutate({
            mutation: ACCEPT_VEX_PROPOSAL,
            variables: { uuid: uuid.value, comment: actionComment.value.trim() || null }
        })
        message.success('Proposal accepted')
        actionComment.value = ''
        await fetchProposal()
    } catch (e: any) {
        message.error(e.message ?? 'Accept failed')
    } finally { busy.value = false }
}

async function onReject () {
    if (!actionComment.value.trim()) {
        message.warning('Please add a comment explaining why you\'re rejecting this proposal')
        return
    }
    busy.value = true
    try {
        await graphqlClient.mutate({
            mutation: REJECT_VEX_PROPOSAL,
            variables: { uuid: uuid.value, reason: actionComment.value.trim() }
        })
        message.success('Proposal rejected')
        actionComment.value = ''
        await fetchProposal()
    } catch (e: any) {
        message.error(e.message ?? 'Reject failed')
    } finally { busy.value = false }
}
</script>
