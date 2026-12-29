<template>
    <div v-if="instances.length || loadError" class="internal-dtrack" data-testid="internal-dtrack">
        <h4 class="mt-4">Internal Dependency-Track: </h4>
        <p class="hint text-muted" data-testid="internal-dtrack-hint">{{ instancesHint(packageRules) }}</p>
        <div v-if="loadError" class="text-danger" data-testid="internal-dtrack-load-error">{{ loadError }}</div>
        <div v-if="alertsError" class="text-danger" data-testid="scan-profile-alerts-load-error">{{ alertsError }}</div>
        <div v-for="i in instances" :key="i.name" class="instance" :data-testid="'internal-dtrack-' + i.name">
            <div class="instance-head">
                <strong>{{ i.name }}</strong>
                <n-tag size="small" :type="stateTagType(i)" data-testid="state">{{ i.state }}</n-tag>
                <span class="text-muted">since {{ date(i.stateSince) }}</span>
            </div>
            <dl>
                <dt>URL</dt><dd>{{ i.uri ?? 'not in the deployment configuration' }}</dd>
                <dt>Health</dt><dd>{{ i.health }}</dd>
                <dt>Dependency-Track release</dt><dd>{{ i.dtrackRelease ?? '-' }}</dd>
                <dt>Key public id</dt><dd>{{ i.apiKeyPublicId ?? '-' }}</dd>
                <dt>Bootstrapped at</dt><dd>{{ date(i.bootstrappedAt) }}</dd>
                <dt>Last verified</dt><dd>{{ date(i.lastVerifiedAt) }}</dd>
                <dt>Organizations</dt>
                <dd data-testid="organizations">
                    <n-tag size="small" data-testid="sharing">{{ i.sharing === 'SHARED' ? 'Shared' : 'Exclusive' }}</n-tag>
                    <span v-if="!i.organizations.length"> none</span>
                    <div v-for="o in i.organizations" :key="o.uuid" class="assigned-organization" :data-testid="'organization-' + o.uuid">
                        <span>{{ organizationName(o) }}</span>
                        <span v-if="o.origin === 'AUTOMATIC'" class="text-muted">{{ AUTOMATIC_NOTE }}</span>
                        <n-button size="tiny" :disabled="busy" data-testid="remove" @click="remove(i, o)">Remove</n-button>
                    </div>
                    <div v-if="notUsingNote(i)" class="text-muted" data-testid="not-using">{{ notUsingNote(i) }}</div>
                </dd>
            </dl>
            <n-alert v-if="i.state === 'QUARANTINED'" type="error" :show-icon="false" data-testid="quarantine">
                {{ failureReasonText(i.failureReason) }}
                <ul v-if="i.failureReason === 'FRESHNESS_CHECK_FAILED' && i.failureFindings?.length">
                    <li v-for="f in i.failureFindings" :key="f">{{ findingText(f) }}</li>
                </ul>
                <div>{{ QUARANTINE_INSTRUCTION }}</div>
            </n-alert>
            <n-alert v-if="i.lastError" type="warning" :show-icon="false" data-testid="transient-error">
                {{ i.lastError }}, attempts: {{ i.attempts }}, next attempt: {{ date(i.nextAttemptAt) }}
            </n-alert>
            <n-alert v-for="(a, n) in alerts[i.name]" :key="n" type="warning" :show-icon="false" :data-testid="'scan-profile-alert-' + a.kind">
                {{ scanAlertText(a) }}
            </n-alert>
            <div v-if="i.requestedAction !== 'NONE'" class="text-muted" data-testid="requested-action">{{ i.requestedAction }} requested</div>
            <div v-if="isReanalysisPending(i)" class="text-muted" data-testid="reanalysis-pending">Re-analysis requested</div>
            <!-- the server refuses every action on an instance that is no longer configured. Not an n-space: it leaves
                 dead buttons behind when one goes away and another comes in the same update -->
            <div v-if="i.configPresence === 'CONFIGURED'" class="actions">
                <n-button v-if="i.lastError" size="small" :disabled="busy" data-testid="retry" @click="requestAction(i, 'RETRY')">Retry</n-button>
                <n-button v-if="i.state === 'READY'" size="small" :disabled="busy" data-testid="reanalyze" @click="reanalyze(i)">Re-analyze</n-button>
                <n-button size="small" type="warning" :disabled="busy" data-testid="reset" @click="reset(i)">Reset</n-button>
                <n-button v-if="i.sharing === 'SHARED' || !i.organizations.length" size="small" :disabled="busy" data-testid="assign" @click="openAssign(i)">Assign organization</n-button>
                <n-button v-if="i.sharing === 'EXCLUSIVE'" size="small" :disabled="busy" data-testid="set-sharing" @click="setSharing(i, 'SHARED')">Set to shared</n-button>
                <n-button v-else-if="i.organizations.length <= 1" size="small" :disabled="busy" data-testid="set-sharing" @click="setSharing(i, 'EXCLUSIVE')">Set to exclusive</n-button>
            </div>
            <InternalDtrackLicensePolicy v-if="i.configPresence === 'CONFIGURED'" :name="i.name" :instance-state="i.state" :used-by="usedBy(i) + saves(ruleSaves, i)"
                :edit-blocked="i.sharing === 'EXCLUSIVE' && !i.organizations.length ? EDIT_UNASSIGNED_TITLE : ''" @saved="count(policySaves, i)" />
            <InternalDtrackComponentRules v-if="packageRules && i.configPresence === 'CONFIGURED'" :name="i.name" :shared="i.sharing === 'SHARED'"
                :edit-blocked="i.sharing === 'EXCLUSIVE' && !i.organizations.length ? EDIT_UNASSIGNED_TITLE : ''"
                :instance-state="i.state" :follows="usedBy(i) + saves(policySaves, i)" @saved="count(ruleSaves, i)" />
        </div>
        <div v-if="unassigned?.length" data-testid="unassigned-organizations">{{ unassignedText(unassigned) }}</div>
        <InternalDtrackAssignDialog v-if="assigning" :name="assigning" :instances="instances" :unassigned="unassigned"
            :reading="reading" :error="assignError" @close="closeAssign" @chosen="assign" />
    </div>
</template>

<script lang="ts" setup>
import { onBeforeUnmount, onMounted, ref, type Ref } from 'vue'
import type { DocumentNode } from 'graphql'
import { NAlert, NButton, NTag } from 'naive-ui'
import Swal from 'sweetalert2'
import commonFunctions from '@/utils/commonFunctions'
import graphqlClient from '@/utils/graphql'
import graphqlQueries from '@/utils/graphqlQueries'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import InternalDtrackAssignDialog from './InternalDtrackAssignDialog.vue'
import InternalDtrackComponentRules from './InternalDtrackComponentRules.vue'
import InternalDtrackLicensePolicy from './InternalDtrackLicensePolicy.vue'
import {
    ASSIGN_INTERNAL_DTRACK_INSTANCE, DEPENDENCY_TRACK_ASSIGNMENT_QUERY, INTERNAL_DTRACK_INSTANCES_QUERY,
    INTERNAL_DTRACK_SCAN_ALERTS_QUERY, INTERNAL_DTRACK_UNASSIGNED_QUERY, QUARANTINE_INSTRUCTION, REQUEST_INTERNAL_DTRACK_ACTION,
    REQUEST_INTERNAL_DTRACK_REANALYSIS, RESET_WARNING, SCAN_ALERTS_LOAD_ERROR, SET_INTERNAL_DTRACK_INSTANCE_SHARING,
    UNASSIGN_INTERNAL_DTRACK_ORGANIZATION, failureReasonText, findingText, isInstanceSettling, isReanalysisPending, scanAlertText,
    type DependencyTrackInstance, type InternalDtrackInstance, type InternalDtrackOrganization, type InternalDtrackRequestedAction,
    type InternalDtrackScanProfileAlert, type InternalDtrackSharing
} from '@/utils/internalDtrack'
import { INTERNAL_DTRACK_COMPONENT_RULES_QUERY, stateRule, type DtrackComponentRuleSet } from '@/utils/dtrackRules'
import {
    AUTOMATIC_NOTE, CHANGED_MEANWHILE, MORE_THAN_ONE, USED_BY_ANOTHER, assignText, instanceOf, instancesHint, notUsingNote,
    organizationName, organizationUse, pendingState, removeText, sharingText, unassignedText
} from '@/utils/internalDtrackAssignment'
import { EDIT_UNASSIGNED_TITLE, INTERNAL_DTRACK_LICENSE_POLICY_QUERY, type InternalDtrackLicensePolicy as LicensePolicyOfInstance } from '@/utils/licensePolicy'

const props = defineProps<{
    /** Whether this edition has package rules. */
    packageRules?: boolean
}>()

const POLL_MS = 10_000

const instances: Ref<InternalDtrackInstance[]> = ref([])
const loadError = ref('')
/** what is wrong with the scanning, by the name of the instance */
const alerts: Ref<Record<string, InternalDtrackScanProfileAlert[]>> = ref({})
const alertsError = ref('')
const busy = ref(false)
/** null while it is not known */
const unassigned: Ref<InternalDtrackOrganization[] | null> = ref(null)
/** the name of the instance the dialog assigns an organization to */
const assigning = ref('')
const assignError = ref('')
/** the state is read again for a confirmation of the dialog */
const reading = ref(false)
/** How often the license policy and the package rules of an instance were saved here: each changes the state of the other. */
const policySaves: Ref<Record<string, number>> = ref({})
const ruleSaves: Ref<Record<string, number>> = ref({})
let dialogs = 0
let newestRead = 0
let newestAlertsRead = 0
let timer: ReturnType<typeof setTimeout> | undefined
let unmounted = false

onMounted(load)
onBeforeUnmount(() => {
    unmounted = true
    clearTimeout(timer)
})

async function load () {
    try {
        await readInstances()
    } catch (err: any) {
        console.error(err)
        loadError.value = 'Could not load the state of the internal Dependency-Track.'
    }
    if (!instances.value.length) return
    void loadAlerts()
    await loadUnassigned()
}

/** Nothing waits for it. When it fails the last answer stays, with a line that says so; a backend without the alerts shows none. */
async function loadAlerts () {
    const read = ++newestAlertsRead
    try {
        const resp = await graphqlClient.query<{ internalDependencyTrackInstances: { name: string, scanProfileAlerts: InternalDtrackScanProfileAlert[] }[] }>({
            query: INTERNAL_DTRACK_SCAN_ALERTS_QUERY,
            fetchPolicy: 'no-cache'
        })
        const answer = Object.fromEntries(resp.data!.internalDependencyTrackInstances.map(i => [i.name, i.scanProfileAlerts]))
        if (read !== newestAlertsRead) return
        alerts.value = answer
        alertsError.value = ''
    } catch (err: any) {
        if (read !== newestAlertsRead) return
        const isUnknown = isSchemaDriftError(err)
        alertsError.value = isUnknown ? '' : SCAN_ALERTS_LOAD_ERROR
        if (!isUnknown) console.error(err)
    }
}

/** Reads the list and answers what was read. An answer that a later read overtook is not shown. */
async function readInstances (): Promise<InternalDtrackInstance[]> {
    clearTimeout(timer)
    const read = ++newestRead
    try {
        const resp = await graphqlClient.query<{ internalDependencyTrackInstances: InternalDtrackInstance[] }>({
            query: INTERNAL_DTRACK_INSTANCES_QUERY,
            fetchPolicy: 'no-cache'
        })
        const answer = resp.data!.internalDependencyTrackInstances
        if (read === newestRead) {
            instances.value = answer
            loadError.value = ''
        }
        return answer
    } finally {
        if (read === newestRead) schedulePoll()
    }
}

/** A failure shows nothing: the list above it stands without this sentence. */
async function loadUnassigned () {
    try {
        const resp = await graphqlClient.query<{ internalDtrackUnassignedOrganizations: InternalDtrackOrganization[] }>({
            query: INTERNAL_DTRACK_UNASSIGNED_QUERY,
            fetchPolicy: 'no-cache'
        })
        unassigned.value = resp.data?.internalDtrackUnassignedOrganizations ?? null
    } catch {
        unassigned.value = null
    }
}

/** Reads again in ten seconds while ReARM still works on an instance; one read at a time. */
function schedulePoll () {
    clearTimeout(timer)
    if (!unmounted && instances.value.some(isInstanceSettling)) timer = setTimeout(load, POLL_MS)
}

async function mutate (mutation: DocumentNode, variables: Record<string, string>) {
    busy.value = true
    try {
        await graphqlClient.mutate({ mutation, variables, fetchPolicy: 'no-cache' })
        await load()
    } catch (err: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
        // a refusal often means that the list on the page is out of date
        void load()
    } finally {
        busy.value = false
    }
}

function requestAction (i: InternalDtrackInstance, action: InternalDtrackRequestedAction) {
    return mutate(REQUEST_INTERNAL_DTRACK_ACTION, { name: i.name, action })
}

function reanalyze (i: InternalDtrackInstance) {
    return mutate(REQUEST_INTERNAL_DTRACK_REANALYSIS, { name: i.name })
}

async function reset (i: InternalDtrackInstance) {
    const confirm = await Swal.fire({
        titleText: `Reset the internal Dependency-Track "${i.name}"?`,
        text: RESET_WARNING,
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, reset'
    })
    if (confirm.isConfirmed) await requestAction(i, 'RESET')
}

function showError (text: string) {
    return Swal.fire({ titleText: 'Error!', text, icon: 'error' })
}

/**
 * Asks before a change and makes it. The text comes from what `compose` reads now, not from the list the page has held:
 * another global administrator may have changed it. When a read fails, the error is shown and no confirmation.
 */
async function confirmChange (compose: () => Promise<Confirmation>, mutation: DocumentNode, variables: Record<string, string>) {
    busy.value = true
    try {
        const confirmation = await compose()
        if (unmounted || !await isConfirmed(confirmation)) return
    } catch (err: any) {
        console.error(err)
        if (!unmounted) await showError(graphqlRefusalText(err))
        return
    } finally {
        busy.value = false
    }
    await mutate(mutation, variables)
}

interface Confirmation {
    titleText: string
    text: string
    confirmButtonText: string
}

async function isConfirmed (c: Confirmation): Promise<boolean> {
    return (await Swal.fire({ ...c, icon: 'warning', showCancelButton: true })).isConfirmed
}

/** The instance in a list that was just read. */
function configured (list: InternalDtrackInstance[], name: string): InternalDtrackInstance {
    const found = list.find(i => i.name === name && i.configPresence === 'CONFIGURED')
    if (!found) throw new Error(`${name} is not in the deployment configuration any more.`)
    return found
}

function setSharing (i: InternalDtrackInstance, sharing: InternalDtrackSharing) {
    return confirmChange(async () => {
        const now = configured(await readInstances(), i.name)
        if (now.sharing === sharing) throw new Error(CHANGED_MEANWHILE)
        if (sharing === 'EXCLUSIVE' && now.organizations.length > 1) throw new Error(MORE_THAN_ONE)
        const mode = sharing === 'SHARED' ? 'shared' : 'exclusive'
        return { titleText: `Set ${i.name} to ${mode}?`, text: sharingText(now, props.packageRules), confirmButtonText: `Yes, set to ${mode}` }
    }, SET_INTERNAL_DTRACK_INSTANCE_SHARING, { name: i.name, sharing })
}

function remove (i: InternalDtrackInstance, o: InternalDtrackOrganization) {
    return confirmChange(async () => {
        const [list, live, isExternal] = await Promise.all([readInstances(), readLiveOrganizations(), readIsExternal(o.uuid)])
        const now = instanceOf(list, o.uuid)
        // the server removes the organization from whatever instance it is on
        if (now?.name !== i.name) throw new Error(CHANGED_MEANWHILE)
        const org = now.organizations.find(x => x.uuid === o.uuid)!
        return { titleText: `Remove ${organizationName(org)} from ${i.name}?`,
            text: removeText(org, now, organizationUse(org, now, live, isExternal), props.packageRules), confirmButtonText: 'Yes, remove' }
    }, UNASSIGN_INTERNAL_DTRACK_ORGANIZATION, { org: o.uuid })
}

/** The organizations that are not archived; null when the backend does not serve them. */
async function readLiveOrganizations (): Promise<string[] | null> {
    try {
        const resp = await graphqlClient.query<{ allOrganizations: { uuid: string }[] | null }>({
            query: graphqlQueries.AllOrganizationsGql,
            fetchPolicy: 'no-cache'
        })
        return resp.data?.allOrganizations?.map(o => o.uuid) ?? null
    } catch (err: any) {
        if (isSchemaDriftError(err)) return null
        throw err
    }
}

async function readIsExternal (org: string): Promise<boolean> {
    const resp = await graphqlClient.query<{ dependencyTrackInstance: DependencyTrackInstance }>({
        query: DEPENDENCY_TRACK_ASSIGNMENT_QUERY,
        variables: { org },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.dependencyTrackInstance.mode === 'EXTERNAL'
}

async function readPolicyState (name: string) {
    const resp = await graphqlClient.query<{ internalDtrackLicensePolicy: LicensePolicyOfInstance }>({
        query: INTERNAL_DTRACK_LICENSE_POLICY_QUERY,
        variables: { name },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.internalDtrackLicensePolicy.policy?.syncState ?? null
}

/** The state every rule shares that the instance is to have; null when it is to have none, and on a backend without package rules. */
async function readRuleState (name: string) {
    try {
        const resp = await graphqlClient.query<{ internalDtrackComponentRules: DtrackComponentRuleSet | null }>({
            query: INTERNAL_DTRACK_COMPONENT_RULES_QUERY,
            variables: { name },
            fetchPolicy: 'no-cache'
        })
        const rules = resp.data?.internalDtrackComponentRules
        return rules ? stateRule(rules)?.syncState ?? null : null
    } catch (err: any) {
        if (isSchemaDriftError(err)) return null
        throw err
    }
}

function openAssign (i: InternalDtrackInstance) {
    dialogs++
    assignError.value = ''
    assigning.value = i.name
    void load()
}

function closeAssign () {
    dialogs++
    reading.value = false
    assigning.value = ''
}

/** The dialog stays open, with what was chosen, until the confirmation can be shown; closing it drops the reads. */
async function assign (org: { uuid: string, name: string | null }) {
    const name = assigning.value
    const dialog = dialogs
    reading.value = true
    assignError.value = ''
    let confirmation: Confirmation
    try {
        const [list, isExternal, policyState, ruleState] = await Promise.all([
            readInstances(), readIsExternal(org.uuid), readPolicyState(name), props.packageRules ? readRuleState(name) : null])
        const to = configured(list, name)
        const from = instanceOf(list, org.uuid)
        const who = organizationName(org)
        if (from?.name === name) throw new Error(`${who} is already assigned to ${name}.`)
        if (to.sharing === 'EXCLUSIVE' && to.organizations.length) throw new Error(USED_BY_ANOTHER)
        confirmation = { titleText: from ? `Move ${who} from ${from.name} to ${name}?` : `Assign ${who} to ${name}?`,
            text: assignText(org, to, from, isExternal, pendingState(policyState, ruleState), props.packageRules),
            confirmButtonText: from ? 'Yes, move' : 'Yes, assign' }
    } catch (err: any) {
        console.error(err)
        if (dialog !== dialogs) return
        assignError.value = graphqlRefusalText(err)
        reading.value = false
        return
    }
    if (unmounted || dialog !== dialogs) return
    closeAssign()
    await confirmChange(async () => confirmation, ASSIGN_INTERNAL_DTRACK_INSTANCE, { name, org: org.uuid })
}

function usedBy (i: InternalDtrackInstance): string {
    return [i.sharing, ...i.organizations.map(o => o.uuid)].join(' ')
}

function count (saved: Record<string, number>, i: InternalDtrackInstance) {
    saved[i.name] = (saved[i.name] ?? 0) + 1
}

function saves (saved: Record<string, number>, i: InternalDtrackInstance): string {
    return ` ${saved[i.name] ?? 0}`
}

function stateTagType (i: InternalDtrackInstance): 'success' | 'error' | 'warning' {
    if (i.state === 'READY') return 'success'
    return i.state === 'QUARANTINED' ? 'error' : 'warning'
}

function date (d: string | null): string {
    return d ? new Date(d).toLocaleString('en-CA', { hour12: false }) : '-'
}
</script>

<style scoped>
/* a long name without spaces wraps; inherited by everything in here */
.internal-dtrack { overflow-wrap: anywhere; }
.instance {
    max-width: 760px;
    margin-bottom: 16px;
}
.instance-head {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
}
dl {
    display: grid;
    grid-template-columns: max-content 1fr;
    gap: 2px 16px;
    margin: 8px 0;
}
.actions {
    display: flex;
    flex-wrap: wrap;
    gap: 8px 12px;
}
.hint { max-width: 760px; }
.assigned-organization {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
    margin-top: 4px;
}
dd { margin: 0; }
.n-alert { margin-bottom: 8px; }
</style>
