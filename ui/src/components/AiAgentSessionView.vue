<template>
    <div class="aiAgentSessionView" v-if="session">
        <n-breadcrumb separator="›" class="crumbs">
            <n-breadcrumb-item @click="openAgentsOfOrg">AI Agents</n-breadcrumb-item>
            <n-breadcrumb-item v-if="agent" @click="openAgent">{{ agentDisplayLabel(agent) }}</n-breadcrumb-item>
            <n-breadcrumb-item>Session {{ sessionShortLabel }}</n-breadcrumb-item>
        </n-breadcrumb>
        <div class="hero">
            <n-tag :type="session.status === 'OPEN' ? 'info' : 'default'" size="small">
                {{ session.status }}
            </n-tag>
            <!-- A stuck session (an agent that died holding tasks) is otherwise released only by the
                 idle autoclose. BOARD_WRITE on a board it worked, or the org admin, as the server
                 requires (task RD2-5); hidden, not disabled, for anyone else. -->
            <n-popconfirm v-if="canForceClose(session, isAdmin, orgBoards)" @positive-click="forceClose">
                <template #trigger>
                    <n-button size="tiny" type="error" ghost class="forceclose" :loading="closing">Force close</n-button>
                </template>
                <div>Returns every task this session holds to the queue and closes the session.</div>
                <growing-text-input v-model:value="closeReasonInput" class="forceclose-reason" placeholder="Reason (optional)" />
            </n-popconfirm>
            <n-tooltip v-if="isIdleWarned(session)" trigger="hover" :width="320">
                <template #trigger>
                    <n-tag size="small" type="warning" class="idle-warned">Closing idle</n-tag>
                </template>
                <span data-testid="idle-warning">{{ idleWarningText(session, formatDate) }}</span>
            </n-tooltip>
            <code class="dim">{{ session.uuid }}</code>
            <span class="dim">·</span>
            <a v-if="agent" @click.prevent="openAgent" href="#">
                <span :style="{ background: agent.color || '#888', color: 'white', padding: '0 4px', borderRadius: '4px', marginRight: '4px' }">
                    {{ agent.iconKind || '◆' }}
                </span>
                {{ agentOwnName(agent) }}<span class="dim agent-id" v-if="agent.uuid"> — uuid:{{ agent.uuid.slice(0, 8) }}…{{ agent.uuid.slice(-4) }}</span>
            </a>
            <template v-if="session.primaryModel">
                <span class="dim">·</span>
                <n-tooltip trigger="hover" :width="300">
                    <template #trigger>
                        <n-tag size="small" type="default" :bordered="false" class="model-badge">
                            {{ modelLabel }}
                            <span class="model-assert">{{ assertionLabel }}</span>
                        </n-tag>
                    </template>
                    {{ assertionTip }}
                </n-tooltip>
            </template>
        </div>
        <h3>{{ session.title || '(untitled)' }}</h3>

        <n-tabs ref="sessionTabsRef" type="line" show-scroll-button v-model:value="tab" animated v-tabs-a11y>
            <n-tab-pane name="overview" tab="Overview">
                <n-card size="small" title="Usage" style="margin-bottom: 14px;">
                    <agent-usage-summary
                        :usage="session.usageTotals"
                        :completeness="session.usageCompleteness"
                        :model-mismatch="session.modelMismatch"
                        empty-hint=" — this agent is running without the usage hooks installed"
                    />
                </n-card>
                <n-descriptions :column="1" bordered label-placement="left" label-align="left" :label-style="metaLabelStyle">
                    <n-descriptions-item label="Status">
                        <n-tag :type="session.status === 'OPEN' ? 'info' : 'default'" size="small">{{ session.status }}</n-tag>
                    </n-descriptions-item>
                    <n-descriptions-item label="Title">{{ session.title || '—' }}</n-descriptions-item>
                    <n-descriptions-item label="Client session ID"><code>{{ session.clientSessionId }}</code></n-descriptions-item>
                    <n-descriptions-item label="Provider sessions">
                        <div v-if="session.providerSessions?.length" class="provider-sessions">
                            <div v-for="ps in session.providerSessions" :key="ps.provider + ':' + ps.id" class="provider-session">
                                <n-tag size="tiny" :bordered="false">{{ ps.provider }}</n-tag>
                                <code class="copyable" title="Copy" @click="copyText(ps.id)">{{ ps.id }}</code>
                                <template v-if="ps.remoteId">
                                    <span class="dim">remote</span>
                                    <code class="copyable" title="Copy" @click="copyText(ps.remoteId)">{{ ps.remoteId }}</code>
                                </template>
                            </div>
                        </div>
                        <span v-else class="dim">— not reported</span>
                    </n-descriptions-item>
                    <n-descriptions-item label="Signed in via">
                        <template v-if="origin">
                            <span>{{ authMethodLabel }}</span>
                            <template v-if="origin.federation">
                                <span class="dim"> · </span>
                                <code>{{ origin.federation.repository }}</code>
                                <span v-if="origin.federation.ref" class="dim"> @ {{ origin.federation.ref }}</span>
                                <span v-if="origin.federation.runId" class="dim"> · run {{ origin.federation.runId }}</span>
                                <span v-if="origin.federation.actor" class="dim"> · by {{ origin.federation.actor }}</span>
                            </template>
                        </template>
                        <span v-else class="dim">— not recorded (session predates it)</span>
                    </n-descriptions-item>
                    <n-descriptions-item v-if="origin" label="Owner">
                        <template v-if="origin.ownerUser">
                            <span>{{ ownerName }}</span>
                            <n-tooltip trigger="hover" :width="320">
                                <template #trigger>
                                    <n-tag size="tiny" :bordered="false" class="model-assert-tag">{{ ownerSourceLabel }}</n-tag>
                                </template>
                                {{ ownerSourceTip }}
                            </n-tooltip>
                        </template>
                        <span v-else class="dim">— no one: {{ noOwnerReason }}</span>
                    </n-descriptions-item>
                    <n-descriptions-item v-if="origin" label="Device">
                        <div class="provider-sessions">
                            <div v-for="row in deviceRows" :key="row.label" class="provider-session">
                                <n-tag size="tiny" :bordered="false">{{ row.label }}</n-tag>
                                <code v-if="row.device.hostname">{{ row.device.hostname }}</code>
                                <span v-else-if="origin.restricted" class="dim">host hidden</span>
                                <span class="dim">{{ [row.device.os, row.device.timeZone, row.device.client].filter(Boolean).join(' · ') }}</span>
                                <span v-if="row.device.observedIp" class="dim">seen from <code>{{ row.device.observedIp }}</code></span>
                            </div>
                            <span v-if="!deviceRows.length" class="dim">— not reported</span>
                        </div>
                    </n-descriptions-item>
                    <n-descriptions-item v-if="origin" label="Seen from">
                        <code v-if="origin.observedIp">{{ origin.observedIp }}</code>
                        <span v-else-if="origin.restricted" class="dim">hidden</span>
                        <span v-else class="dim">—</span>
                        <div v-if="origin.restricted" class="dim restricted-note">
                            Hostnames and addresses are visible to org admins and the session's owner.
                        </div>
                    </n-descriptions-item>
                    <n-descriptions-item label="Model">
                        <template v-if="session.primaryModel">
                            <span>{{ modelLabel }}</span>
                            <n-tooltip trigger="hover" :width="300">
                                <template #trigger>
                                    <n-tag size="tiny" :bordered="false" class="model-assert-tag">{{ assertionLabel }}</n-tag>
                                </template>
                                {{ assertionTip }}
                            </n-tooltip>
                        </template>
                        <span v-else class="dim">—</span>
                    </n-descriptions-item>
                    <n-descriptions-item label="API key">
                        <code v-if="session.apiKey" :title="session.apiKey">{{ sessionKeyLabel }}</code>
                        <span v-else class="dim">—</span>
                    </n-descriptions-item>
                    <n-descriptions-item label="Started"><agent-time :at="session.startedAt"/></n-descriptions-item>
                    <n-descriptions-item label="Closed"><agent-time :at="session.closedAt"/></n-descriptions-item>
                    <n-descriptions-item v-if="closeAttribution(session)" label="Closed by">
                        <span class="close-attribution">{{ closeAttribution(session) }}</span>
                    </n-descriptions-item>
                    <!-- What the session worked, linked (RD2-11): its boards, and its tasks by key and title. -->
                    <n-descriptions-item v-if="session.boardsWorked?.length" label="Boards worked" :span="2">
                        <span v-for="b in session.boardsWorked" :key="b" class="worked" data-testid="board-worked">
                            <router-link :to="{ name: 'AiAgentsOfOrg', params: { orguuid: session.org }, query: { tab: 'boards', board: b } }">
                                {{ boardNames[b] ?? b.slice(0, 8) }}</router-link>
                        </span>
                    </n-descriptions-item>
                    <n-descriptions-item v-if="session.tasksWorked?.length" label="Tasks worked" :span="2">
                        <span v-for="t in session.tasksWorked" :key="t.uuid" class="worked" data-testid="task-worked">
                            <router-link :to="taskPagePath(t.uuid)">{{ t.key ? t.key + ' · ' : '' }}{{ t.title }}</router-link>
                            <span v-if="t.role" class="dim"> ({{ t.role }})</span>
                        </span>
                    </n-descriptions-item>
                    <n-descriptions-item label="Last activity"><agent-time :at="session.lastActivityAt"/></n-descriptions-item>
                    <n-descriptions-item label="Commits"><strong>{{ session.commits?.length ?? 0 }}</strong></n-descriptions-item>
                    <n-descriptions-item label="Artifacts"><strong>{{ session.artifacts?.length ?? 0 }}</strong></n-descriptions-item>
                    <n-descriptions-item label="Releases"><strong>{{ releaseRows.length }}</strong></n-descriptions-item>
                    <n-descriptions-item label="Pull requests"><strong>{{ prRows.length }}</strong></n-descriptions-item>
                    <n-descriptions-item label="Policy verdicts">
                        <span v-if="!verdictSummary.total" class="dim">—</span>
                        <span v-else class="verdict-summary">
                            <n-tag v-if="verdictSummary.failed" size="tiny" type="error">{{ verdictSummary.failed }} FAILING</n-tag>
                            <n-tag v-if="verdictSummary.pending" size="tiny" type="warning">{{ verdictSummary.pending }} PENDING</n-tag>
                            <n-tag v-if="verdictSummary.warning" size="tiny" type="warning">{{ verdictSummary.warning }} WARNING</n-tag>
                            <n-tag v-if="verdictSummary.passed" size="tiny" type="success">{{ verdictSummary.passed }} PASSING</n-tag>
                        </span>
                    </n-descriptions-item>
                </n-descriptions>
            </n-tab-pane>
            <n-tab-pane name="commits" :tab="`Commits · ${session.commits?.length ?? 0}`">
                <div v-if="!session.commits?.length" class="empty">No commits attributed yet.</div>
                <n-data-table v-else :columns="commitColumns" :data="commitRows" :pagination="{ pageSize: 25 }"/>
            </n-tab-pane>
            <n-tab-pane name="artifacts" :tab="`Artifacts · ${session.artifacts?.length ?? 0}`">
                <div v-if="!session.artifacts?.length" class="empty">No artifacts attached.</div>
                <n-data-table v-else :columns="artifactColumns" :data="artifactRows" :pagination="{ pageSize: 25 }"/>
            </n-tab-pane>
            <n-tab-pane name="releases" :tab="`Releases · ${releaseRows.length}`">
                <div v-if="!releaseRows.length" class="empty">No releases produced from this session.</div>
                <n-data-table v-else :columns="releaseColumns" :data="releaseRows" :pagination="{ pageSize: 25 }"/>
            </n-tab-pane>
            <n-tab-pane name="prs" :tab="`Pull requests · ${prRows.length}`">
                <div v-if="!prRows.length" class="empty">No pull requests touched by this session.</div>
                <n-data-table v-else :columns="prColumns" :data="prRows" :pagination="{ pageSize: 25 }"/>
            </n-tab-pane>
            <n-tab-pane name="policies" :tab="`Policies · ${latestPolicyVerdicts.length}`">
                <div v-if="!latestPolicyVerdicts.length" class="empty">No policy evaluations on this session.</div>
                <template v-else>
                    <n-data-table :columns="policyColumns" :data="latestPolicyVerdicts" :pagination="{ pageSize: 25 }"/>
                    <p v-if="session.policyEvents?.length > latestPolicyVerdicts.length" class="dim mt-1">
                        Showing the latest verdict per policy.
                        <a href="#" @click.prevent="showFullPolicyHistory = !showFullPolicyHistory">
                            {{ showFullPolicyHistory ? 'Hide full audit log' : `Show full audit log (${session.policyEvents.length} entries)` }}
                        </a>
                    </p>
                    <n-data-table v-if="showFullPolicyHistory" :columns="policyColumns" :data="session.policyEvents" :pagination="{ pageSize: 25 }" style="margin-top: 12px;"/>
                </template>
            </n-tab-pane>
        </n-tabs>
        <n-modal
            v-model:show="showReportModal"
            preset="dialog"
            :show-icon="false"
            style="width: 90%;"
            :title="reportTitle || 'Agentic report'"
        >
            <n-spin v-if="reportLoading" size="small"/>
            <prism-editor
                v-else
                class="editor reportEditor"
                v-model="reportContent"
                :highlight="jsonHighlighter"
                :readonly="true"
            ></prism-editor>
        </n-modal>
    </div>
    <!-- The wait ends in what the server said (RD2-9), never a spinner that keeps turning. -->
    <n-alert v-else-if="sessionError" type="error" :title="sessionError" data-testid="session-error"/>
    <n-spin v-else size="small"/>
</template>

<script setup lang="ts">
import { computed, h, onMounted, ref } from 'vue'
import { useStore } from 'vuex'
import { useRoute, useRouter } from 'vue-router'
import { NAlert, NBreadcrumb, NBreadcrumbItem, NTabs, NTabPane, NTag, NDataTable, NSpin, NDescriptions, NDescriptionsItem, NButton, NModal, NPopconfirm, NSpace, NTooltip, NCard, DataTableColumns, useNotification } from 'naive-ui'
import { vTabsA11y } from '@/utils/tabsA11y'
import { useTabsActiveInView } from '@/utils/useTabsActiveInView'
import type { TabsScrollInst } from '@/utils/useTabsActiveInView'
import { canForceClose, forceCloseNeedsBoards } from '@/utils/agentTaskAdmin'
import { sessionLoadErrorText } from '@/utils/agentAccessMessages'
import { closeAttribution, forceCloseReason, idleWarningText, isIdleWarned } from '@/utils/agentSessionIdle'
import { agentDisplayLabel, agentOwnName } from '@/utils/agentSessionLabel'
import { taskPagePath, ts } from '@/utils/agentTaskFormat'
import { lifecycleWord } from '@/utils/agentWords'
import { isOrgAdmin } from '@/utils/agentReopen'
import { apiKeyLabelOf } from '@/utils/apiKeyLabel'
import AgentUsageSummary from './AgentUsageSummary.vue'
import AgentTime from './AgentTime.vue'
import GrowingTextInput from './task/GrowingTextInput.vue'
import { fetchArrayBufferWithAuth, fetchWithAuth } from '@/utils/fetchClient'
import { PrismEditor } from 'vue-prism-editor'
import 'vue-prism-editor/dist/prismeditor.min.css'
import * as prism from 'prismjs'
import 'prismjs/components/prism-json'
import 'prismjs/themes/prism-tomorrow.css'

const store = useStore()
const route = useRoute()
const router = useRouter()
const notification = useNotification()

async function copyText (text: string) {
    try {
        await navigator.clipboard.writeText(text)
        notification.success({ content: 'Copied', duration: 1500 })
    } catch (e: any) {
        notification.error({ content: `Copy failed: ${e?.message ?? e}` })
    }
}

const sessionUuid = computed(() => route.params.uuid as string)
const session = ref<any>(null)
const agent = ref<any>(null)
const commitRows = ref<any[]>([])
const artifactRows = ref<any[]>([])
const tab = ref<string>('overview')
// FDAW-409 round 4: the counts in the labels arrive after the strip has its width (commits are hydrated one by one).
const sessionTabsRef = ref<TabsScrollInst | null>(null)
useTabsActiveInView(sessionTabsRef, tab)
const showFullPolicyHistory = ref<boolean>(false)

const metaLabelStyle = { width: '180px' }

// Policies are an append-only log — collapse to the latest verdict per
// policy uuid by default so the table reads "what is currently true",
// with an opt-in audit-log expander for the full history.
const latestPolicyVerdicts = computed(() => {
    const events = session.value?.policyEvents ?? []
    const byPolicy = new Map<string, any>()
    for (const ev of events) {
        if (!ev?.policyUuid) continue
        byPolicy.set(ev.policyUuid, ev)
    }
    return Array.from(byPolicy.values())
})

// Per-policy outcome summary for the overview card.
const verdictSummary = computed(() => {
    const out = { passed: 0, failed: 0, pending: 0, warning: 0, total: 0 }
    for (const ev of latestPolicyVerdicts.value) {
        out.total++
        if (ev.state === 'PASSED') out.passed++
        else if (ev.state === 'FAILED') out.failed++
        else if (ev.state === 'AWAITING') out.pending++
        else if (ev.state === 'WARNING') out.warning++
    }
    return out
})

// Distinct releases / PRs from per-SCE hydration; falls back to the
// Session.releases / Session.pullRequests lists when the session
// query returns them directly.
const releaseRows = computed<any[]>(() => {
    if (session.value?.releases?.length) return session.value.releases
    const byUuid = new Map<string, any>()
    for (const sce of commitRows.value) {
        for (const rel of (sce.releases ?? [])) {
            if (rel?.uuid) byUuid.set(rel.uuid, rel)
        }
    }
    return Array.from(byUuid.values())
})

const prRows = computed<any[]>(() => session.value?.pullRequests ?? [])

// Model surfacing (v1a). The model is a property of the chat, recorded on
// the session — see Session.primaryModel. modelAssertion starts at DECLARED
// (the agent self-reported the model string via the CLI) and the server
// upgrades it to RUNTIME_OBSERVED once usage reports arrive from a source
// that is not the agent's own claim — a transcript, an OTEL collector or the
// provider — and they resolve to the model the session declared. A
// disagreement does not upgrade it; it sets modelMismatch instead, which the
// usage card badges.
const orgUsers = ref<any[]>([])
const origin = computed<any>(() => session.value?.origin ?? null)

const AUTH_METHOD_LABELS: Record<string, string> = {
    KEY_SECRET: 'API key secret',
    CLI_LOGIN: 'CLI login',
    FEDERATED: 'Federated identity'
}
const authMethodLabel = computed<string>(() => {
    const o = origin.value
    if (!o) return ''
    const base = AUTH_METHOD_LABELS[o.authMethod] ?? o.authMethod
    return o.authMethod === 'FEDERATED' && o.federation?.provider ? `${base} (${o.federation.provider})` : base
})

const ownerName = computed<string>(() => {
    const uuid = origin.value?.ownerUser
    const u = orgUsers.value.find((x: any) => x.uuid === uuid)
    return u ? (u.name || u.email || uuid) : uuid
})
// The three sources make different claims, and the wording has to keep them apart: a holder
// answers for a secret, not for who was at the keyboard.
const OWNER_SOURCE: Record<string, { label: string, tip: string }> = {
    CLI_LOGIN: { label: 'signed in', tip: 'This person approved the CLI login the session was opened through.' },
    USER_KEY: { label: 'personal key', tip: 'The session was opened with this person\'s personal API key.' },
    KEY_HOLDER: { label: 'key holder', tip: 'This person holds the Free Form key the session used. They answer for the secret; anyone they gave it to could have opened the session.' }
}
const ownerSourceLabel = computed<string>(() => OWNER_SOURCE[origin.value?.ownerSource]?.label ?? '')
const ownerSourceTip = computed<string>(() => OWNER_SOURCE[origin.value?.ownerSource]?.tip ?? '')
const noOwnerReason = computed<string>(() => {
    const m = origin.value?.authMethod
    if (m === 'FEDERATED') return 'a federated identity, not a person'
    return 'a shared key names the key, not who used it'
})

const deviceRows = computed<{ label: string, device: any }[]>(() => {
    const o = origin.value
    if (!o) return []
    const rows: { label: string, device: any }[] = []
    if (o.reportedDevice) rows.push({ label: 'reported', device: o.reportedDevice })
    if (o.loginDevice) rows.push({ label: 'at login', device: o.loginDevice })
    return rows
})

const modelLabel = computed<string>(() => {
    const m = session.value?.primaryModel
    if (!m) return '—'
    const ver = m.version && m.version !== 'unknown' ? ` @ ${m.version}` : ''
    const pub = m.publisher ? `${m.publisher} · ` : ''
    return `${pub}${m.name}${ver}`
})

// Exhaustive map of the ModelAssertionState enum. Anything outside it
// (null on a legacy row, or a future enum member the UI predates) must
// render as the neutral 'unknown' rather than silently claiming the
// weaker-but-specific 'declared' provenance — mislabeling provenance is
// worse than admitting we don't know it.
const ASSERTION_LABELS: Record<string, string> = {
    DECLARED: 'declared',
    RUNTIME_OBSERVED: 'observed',
}

const ASSERTION_TIPS: Record<string, string> = {
    DECLARED: 'Declared: the agent self-reported this model via the CLI. ReARM trusts the agent\'s word; it is not independently verified, and does not carry the authority of the session\'s commit signatures.',
    RUNTIME_OBSERVED: 'Observed: this model was seen in the session\'s own usage reports — from a transcript, a collector or the provider, never from the agent\'s own claim — and it agrees with what the session declared. This label does not carry the authority of the session\'s commit signatures.',
}

const assertionLabel = computed<string>(() =>
    ASSERTION_LABELS[session.value?.modelAssertion] ?? 'unknown')

const assertionTip = computed<string>(() =>
    ASSERTION_TIPS[session.value?.modelAssertion] ?? 'The provenance of this model attribution is unknown.')

onMounted(load)

const isAdmin = computed(() => isOrgAdmin(store.getters?.myuser?.permissions?.permissions, session.value?.org))
// the session's key as a label from the agent's bound keys; a personal key, or a session whose agent is
// gone, reads by its short id, the full uuid in the tooltip
const sessionKeyLabel = computed(() => apiKeyLabelOf(session.value?.apiKey, agent.value?.boundApiKeys ?? []))
const closing = ref(false)
const closeReasonInput = ref('')
// The org's boards the reader sees, with their myPermissions: read only when they decide whether a
// non-admin may force-close (task RD2-5). A failed read offers nothing, as the server would refuse.
const orgBoards = ref<any[]>([])
// Board names for the boards the session worked; a board the reader cannot list keeps its short id.
const boardNames = ref<Record<string, string>>({})
async function forceClose () {
    closing.value = true
    try {
        await store.dispatch('forceCloseAgentSession', { sessionUuid: session.value.uuid, reason: forceCloseReason(closeReasonInput.value) })
        closeReasonInput.value = ''
        notification.success({ content: 'Session closed; its tasks went back to the queue', duration: 4000 })
        await load()
    } catch (e: any) {
        notification.error({ content: `Could not force-close: ${e?.message ?? e}`, duration: 8000 })
    } finally {
        closing.value = false
    }
}

const sessionError = ref<string | null>(null)

async function load () {
    sessionError.value = null
    try {
        session.value = await store.dispatch('fetchSession', sessionUuid.value)
    } catch (e: any) {
        session.value = null
        sessionError.value = sessionLoadErrorText(e)
        return
    }
    if (!session.value) {
        sessionError.value = sessionLoadErrorText(null)
        return
    }
    orgBoards.value = forceCloseNeedsBoards(session.value, isAdmin.value)
        ? await store.dispatch('fetchAgentBoardsOfOrg', session.value.org).catch(() => []) ?? []
        : []
    // Board names from the tasks worked, which carry them: no second read of the boards (RD2-11).
    boardNames.value = Object.fromEntries((session.value?.tasksWorked ?? []).filter((t: any) => t.boardName)
        .map((t: any) => [t.board, t.boardName]))
    if (session.value?.agent) {
        agent.value = await store.dispatch('fetchAgent', session.value.agent).catch(() => null)
    }
    if (session.value?.origin?.ownerUser && session.value?.org) {
        // A reader who cannot list the org's users still sees the owner, as a uuid.
        orgUsers.value = await store.dispatch('fetchUsers', session.value.org).catch(() => []) ?? []
    }
    const commitUuids: string[] = session.value?.commits ?? []
    const artifactUuids: string[] = session.value?.artifacts ?? []
    commitRows.value = (await Promise.all(commitUuids.map((u) =>
        store.dispatch('fetchSourceCodeEntryByUuid', u).catch(() => ({ uuid: u }))
    ))).filter(Boolean)
    artifactRows.value = (await Promise.all(artifactUuids.map((u) =>
        store.dispatch('fetchArtifactByUuid', u).catch(() => ({ uuid: u }))
    ))).filter(Boolean)
}

function openAgent () {
    if (agent.value) router.push({ name: 'AiAgentView', params: { uuid: agent.value.uuid } })
}

function openAgentsOfOrg () {
    const orgUuid = agent.value?.org ?? session.value?.org
    if (orgUuid) {
        router.push({ name: 'AiAgentsOfOrg', params: { orguuid: orgUuid } })
    } else {
        router.back()
    }
}

const sessionShortLabel = computed(() => {
    const csid = session.value?.clientSessionId
    if (csid) return csid.length > 12 ? csid.slice(0, 12) + '…' : csid
    return session.value?.uuid?.slice(0, 8) ?? ''
})

function commitUrl (row: any): string | null {
    const uri: string | undefined = row.vcsRepository?.uri
    const commit: string | undefined = row.commit
    if (!uri || !commit) return null
    // Normalise common Git remotes to their commit-view URL.
    const trimmed = uri.replace(/\.git$/, '').replace(/\/$/, '')
    if (trimmed.startsWith('git@')) {
        const idx = trimmed.indexOf(':')
        if (idx > 0) {
            return `https://${trimmed.slice(4, idx)}/${trimmed.slice(idx + 1)}/commit/${commit}`
        }
        return null
    }
    if (trimmed.startsWith('http://') || trimmed.startsWith('https://')) {
        return `${trimmed}/commit/${commit}`
    }
    return null
}

const showReportModal = ref<boolean>(false)
const reportContent = ref<string>('')
const reportTitle = ref<string>('')
const reportLoading = ref<boolean>(false)

const jsonHighlighter = (code: string) => prism.highlight(code, prism.languages.json, 'json')

// View a REARM-stored artifact (e.g. an AGENTIC_REPORT) inline, read-only,
// in the same PrismEditor used for instance agent data — no full download.
async function viewArtifact (a: any) {
    reportTitle.value = a.displayIdentifier || a.type || a.uuid
    reportContent.value = ''
    reportLoading.value = true
    showReportModal.value = true
    try {
        const resp = await fetchWithAuth(`/api/manual/v1/artifact/${a.uuid}/rawdownload`)
        // A refused or failed fetch has a body too (the edge's HTML error page); show the error
        // through the catch below instead of rendering that page as the report.
        if (!resp.ok) {
            throw new Error(`HTTP ${resp.status}: ${resp.statusText}`)
        }
        const text = await resp.text()
        try {
            reportContent.value = JSON.stringify(JSON.parse(text), null, 2)
        } catch {
            reportContent.value = text
        }
    } catch (e: any) {
        notification.error({ content: `Could not load artifact: ${e?.message ?? e}` })
        showReportModal.value = false
    } finally {
        reportLoading.value = false
    }
}

async function downloadArtifact (a: any) {
    // REARM-stored bytes — fetch the blob through the authenticated API
    // and trigger a browser download. For EXTERNALLY-stored artifacts
    // the UI links out to the first downloadLink directly (see template).
    try {
        const url = `/api/manual/v1/artifact/${a.uuid}/rawdownload`
        const buf = await fetchArrayBufferWithAuth(url)
        const blob = new Blob([buf])
        const link = document.createElement('a')
        link.href = URL.createObjectURL(blob)
        link.download = `${a.displayIdentifier || a.uuid}-${a.type || 'artifact'}`
        document.body.appendChild(link)
        link.click()
        document.body.removeChild(link)
        URL.revokeObjectURL(link.href)
    } catch (e: any) {
        notification.error({ content: `Download failed: ${e?.message ?? e}` })
    }
}

/** The session page's times in the board surfaces' one format (RD2-23); text-only uses such as the idle line. */
function formatDate (s: string | null | undefined) {
    return ts(s)
}

/** A time cell: the one format, the full timestamp on hover. */
function timeCell (s: string | null | undefined) {
    return s ? h(AgentTime, { at: s }) : '—'
}

function openPolicy (uuid: string) {
    router.push({
        name: 'AiAgentPolicyView',
        params: { uuid },
        query: { from: 'session', sessionUuid: sessionUuid.value },
    })
}

function renderSignatureBadge (sig: any) {
    if (!sig || !sig.state || sig.state === 'UNSIGNED') {
        return h(NTag, { size: 'tiny', type: 'default' }, { default: () => 'unsigned' })
    }
    const state = sig.state as string
    const tone: 'success' | 'warning' | 'error' | 'default' =
        state === 'VERIFIED' ? 'success'
            : state === 'INVALID_SIGNATURE' || state === 'WRONG_SIGNER' || state === 'ERRORED' ? 'error'
                : state === 'UNKNOWN_KEY' || state === 'KEY_REVOKED' ? 'warning'
                    : 'default'
    const tip = [
        sig.format ? `format: ${sig.format}` : '',
        sig.signedByOwnerType ? `owner: ${sig.signedByOwnerType}` : '',
        sig.keyFingerprint ? `fp: ${sig.keyFingerprint}` : '',
        sig.verifiedAt ? `verified: ${ts(sig.verifiedAt)}` : '',
    ].filter(Boolean).join(' · ')
    return h(NTooltip, {}, {
        trigger: () => h(NTag, { size: 'tiny', type: tone, bordered: false }, { default: () => state }),
        default: () => tip || state,
    })
}

const commitColumns: DataTableColumns<any> = [
    {
        title: 'Commit',
        key: 'commit',
        width: 110,
        render: (row: any) => {
            const short = row.commit ? row.commit.slice(0, 10) : row.uuid?.slice(0, 8)
            const url = commitUrl(row)
            if (url) {
                return h('a', { href: url, target: '_blank', rel: 'noopener' }, h('code', null, short ?? '—'))
            }
            return h('code', null, short ?? '—')
        },
    },
    { title: 'Branch', key: 'vcsBranch', render: (row: any) => row.vcsBranch ? h('code', null, row.vcsBranch) : '—' },
    {
        title: 'Signature',
        key: 'signature',
        width: 130,
        render: (row: any) => renderSignatureBadge(row.signature),
    },
    {
        title: 'Message',
        key: 'commitMessage',
        ellipsis: { tooltip: true },
        render: (row: any) => (row.commitMessage || '').split('\n')[0] || '—',
    },
    {
        title: 'Release',
        key: 'releases',
        width: 240,
        render: (row: any) => {
            const releases: any[] = row.releases ?? []
            if (!releases.length) return '—'
            return h('span', null, releases.flatMap((rel, i) => {
                const label = rel.componentDetails?.name
                    ? `${rel.componentDetails.name} ${rel.version || ''}`.trim()
                    : (rel.version || rel.uuid.slice(0, 8))
                const lc = rel.lifecycle ? h(NTag, { size: 'small', bordered: false, title: rel.lifecycle }, { default: () => lifecycleWord(rel.lifecycle) }) : null
                const link = h('a', {
                    href: '#',
                    onClick: (e: Event) => { e.preventDefault(); router.push({ name: 'ReleaseView', params: { uuid: rel.uuid } }) },
                }, label)
                const parts = [link]
                if (lc) parts.push(h('span', { style: 'margin-left: 4px;' }, [lc]))
                if (i < releases.length - 1) parts.push(', ')
                return parts
            }))
        },
    },
    { title: 'Date', key: 'dateActual', width: 170, render: (row: any) => timeCell(row.dateActual) },
]

function externalUri (a: any): string | null {
    const links = a.downloadLinks ?? []
    if (!links.length) return null
    return links[0].uri || null
}

const artifactColumns: DataTableColumns<any> = [
    {
        title: 'Name',
        key: 'displayIdentifier',
        render: (row: any) => row.displayIdentifier || h('code', null, row.uuid?.slice(0, 8) ?? ''),
    },
    {
        title: 'Type',
        key: 'type',
        width: 180,
        render: (row: any) => row.type ? h(NTag, { size: 'small', type: row.type === 'AGENTIC_REPORT' ? 'info' : 'default' }, { default: () => row.type }) : '—',
    },
    {
        title: 'Tags',
        key: 'tags',
        render: (row: any) => {
            const tags = row.tags ?? []
            if (!tags.length) return ''
            return h('span', { style: 'display: inline-flex; gap: 4px; flex-wrap: wrap;' },
                tags.map((t: any) => h(NTag, { size: 'tiny', bordered: false },
                    { default: () => `${t.key}=${t.value}` })))
        },
    },
    {
        title: '',
        key: 'download',
        width: 180,
        render: (row: any) => {
            if (row.storedIn === 'REARM') {
                const btns = []
                if (row.type === 'AGENTIC_REPORT') {
                    btns.push(h(NButton, { size: 'tiny', onClick: () => viewArtifact(row) },
                        { default: () => 'View' }))
                }
                btns.push(h(NButton, { size: 'tiny', onClick: () => downloadArtifact(row) },
                    { default: () => 'Download' }))
                return h(NSpace, { size: 4, wrapItem: false }, { default: () => btns })
            }
            const uri = externalUri(row)
            if (uri) {
                return h('a', { href: uri, target: '_blank', rel: 'noopener' },
                    h(NButton, { size: 'tiny' }, { default: () => 'Open link ↗' }))
            }
            return h('span', { class: 'dim' }, 'external (no link)')
        },
    },
]

const releaseColumns: DataTableColumns<any> = [
    {
        title: 'Component',
        key: 'component',
        render: (row: any) => row.componentDetails?.name || row.component?.slice(0, 8) || '—',
    },
    {
        title: 'Version',
        key: 'version',
        render: (row: any) => h('a', {
            href: '#',
            onClick: (e: Event) => { e.preventDefault(); router.push({ name: 'ReleaseView', params: { uuid: row.uuid } }) },
        }, row.version || '—'),
    },
    {
        title: 'Lifecycle',
        key: 'lifecycle',
        width: 160,
        render: (row: any) => row.lifecycle ? h(NTag, { size: 'small', bordered: false, title: row.lifecycle }, { default: () => lifecycleWord(row.lifecycle) }) : '—',
    },
    {
        title: 'Created',
        key: 'createdDate',
        width: 170,
        render: (row: any) => timeCell(row.createdDate),
    },
]

const prColumns: DataTableColumns<any> = [
    {
        title: 'PR',
        key: 'identity',
        width: 140,
        render: (row: any) => h('a', {
            href: '#',
            onClick: (e: Event) => { e.preventDefault(); router.push({ name: 'PullRequestView', params: { uuid: row.uuid } }) },
        }, row.identity || row.uuid?.slice(0, 8)),
    },
    { title: 'Title', key: 'title', ellipsis: { tooltip: true } },
    {
        title: 'State',
        key: 'state',
        width: 120,
        render: (row: any) => row.state ? h(NTag, { size: 'small', bordered: false, type: row.state === 'OPEN' ? 'success' : (row.state === 'MERGED' ? 'info' : 'default') }, { default: () => row.state }) : '—',
    },
    { title: 'Source', key: 'sourceBranchName', render: (row: any) => row.sourceBranchName ? h('code', null, row.sourceBranchName) : '—' },
    { title: 'Target', key: 'targetBranchName', render: (row: any) => row.targetBranchName ? h('code', null, row.targetBranchName) : '—' },
    {
        title: 'Created',
        key: 'prCreatedDate',
        width: 170,
        render: (row: any) => timeCell(row.prCreatedDate),
    },
]

const policyColumns: DataTableColumns<any> = [
    {
        title: 'Policy',
        key: 'policyName',
        render: (row: any) => row.policyUuid
            ? h('a', {
                href: '#',
                onClick: (e: Event) => { e.preventDefault(); openPolicy(row.policyUuid) },
            }, row.policyName || row.policyUuid.slice(0, 8))
            : (row.policyName || '—'),
    },
    { title: 'Kind', key: 'kind', width: 90 },
    { title: 'Severity', key: 'severity', width: 100 },
    {
        title: 'State',
        key: 'state',
        width: 110,
        render: (row: any) => {
            const tone = row.state === 'PASSED' ? 'success'
                : row.state === 'WARNING' ? 'warning'
                    : row.state === 'FAILED' ? 'error' : 'default'
            return h(NTag, { size: 'small', type: tone }, { default: () => row.state })
        },
    },
    { title: 'Message', key: 'message', render: (row: any) => row.message || '—' },
    { title: 'Evaluated', key: 'evaluatedAt', width: 170, render: (row: any) => timeCell(row.evaluatedAt) },
]
</script>

<style scoped>
.worked { margin-right: 12px; display: inline-block; }
.aiAgentSessionView { padding: 16px; }
.forceclose-reason { margin-top: 6px; }
.idle-warned { margin-left: 4px; }
.editor {
    background: #fffefe;
    color: #3a3838;
    font-family: Fira code, Fira Mono, Consolas, Menlo, Courier, monospace;
    font-size: 14px;
    line-height: 1.5;
    padding: 5px;
}
.reportEditor { max-height: 70vh; overflow: auto; }
/* prism-tomorrow is tuned for dark backgrounds; on the white editor its
   token colours wash out. Override the JSON tokens with darker,
   higher-contrast shades and drop the light text-shadow. */
.editor :deep(.token) { text-shadow: none; }
.editor :deep(.token.property) { color: #0550ae; }        /* JSON keys */
.editor :deep(.token.string) { color: #0a6e2e; }          /* string values */
.editor :deep(.token.number) { color: #8250df; }
.editor :deep(.token.boolean),
.editor :deep(.token.null),
.editor :deep(.token.keyword) { color: #953800; }
.editor :deep(.token.punctuation),
.editor :deep(.token.operator) { color: #57606a; }
.crumbs { margin-bottom: 12px; font-size: 13px; }
.crumbs :deep(.n-breadcrumb-item__link) { cursor: pointer; }
.hero { display: flex; align-items: center; gap: 8px; margin-bottom: 6px; font-size: 13px; }
.dim { color: var(--n-text-color-3, #666); }
/* A force-close reason keeps the line breaks it was written with (TPF-89). */
.close-attribution { white-space: pre-wrap; overflow-wrap: anywhere; }
.provider-sessions { display: flex; flex-direction: column; gap: 4px; }
.provider-session { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.copyable { cursor: pointer; }
.restricted-note { font-size: 12px; margin-top: 2px; }
.agent-id { font-family: monospace; font-size: 11px; }
.empty { color: var(--n-text-color-3, #666); font-style: italic; padding: 12px 0; }
.mt-1 { margin-top: 8px; font-size: 12px; }
.verdict-summary { display: inline-flex; gap: 6px; flex-wrap: wrap; }
.model-badge { font-size: 12px; }
.model-assert { margin-left: 6px; text-transform: uppercase; font-size: 9px; letter-spacing: 0.06em; opacity: 0.7; }
.model-assert-tag { margin-left: 8px; text-transform: uppercase; font-size: 9px; letter-spacing: 0.06em; }
</style>
