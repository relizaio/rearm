<template>
    <div v-if="view || loadError || edited" class="license-policy" data-testid="license-policy">
        <strong>License policy</strong>
        <div v-if="loadError" class="text-danger" data-testid="license-policy-load-error">{{ loadError }}</div>
        <template v-if="view">
            <div v-if="!view.policy" data-testid="no-license-policy">{{ NO_POLICY_TEXT }}</div>
            <template v-else>
                <div data-testid="license-policy-summary">{{ policySummary(view.policy) }}</div>
                <div data-testid="license-policy-state">
                    <n-tag size="small" :type="stateTagType(view.policy.syncState)">{{ view.policy.syncState }}</n-tag>
                    {{ syncStateText(view.policy, org ? instance?.sharing === 'SHARED' : shared) }}
                </div>
            </template>
            <div v-if="instance && notUsedHint(instance.mode)" data-testid="license-policy-external">{{ notUsedHint(instance.mode) }}</div>
            <div v-if="view.policy" class="text-muted" data-testid="license-policy-changed">{{ lastChangedText(view.policy) }}</div>
            <n-alert v-if="view.lastError" type="warning" :show-icon="false" data-testid="license-policy-error">
                {{ syncErrorText(view.lastError, view.policy?.syncState) }}
                Attempts: {{ view.attempts }}, next attempt: {{ formatTime(view.nextAttemptAt) }}
            </n-alert>
            <div v-if="view.leftoverLicenses > 0" class="text-muted" data-testid="license-policy-leftover">{{ leftoverText(view.leftoverLicenses) }}</div>
            <n-button size="small" :disabled="opening || !!editBlocked" :title="editBlocked" data-testid="edit-license-policy" @click="edit">Edit</n-button>
        </template>
        <!-- outside of the view: a later read that finds no policy to show must not take away what was typed -->
        <LicensePolicyEditor v-if="edited" :key="opened" :initial="edited" :org="org" :shared="editedInstance?.sharing === 'SHARED'"
            :reloading="opening" :reload-error="loadError" @close="edited = null" @reload="edit" @saved="onSaved" />
    </div>
    <slot v-else-if="unavailable" />
</template>

<script lang="ts" setup>
// The license policy of one internal Dependency-Track: what is stored, whether it is in effect, and the editor. For
// global administrators by the name of the instance, for the administrators of an organization by the organization, of
// which the server finds the instance; how that instance is used is then read with the policy. On a backend that does not
// have the license policy yet nothing is shown; for an organization whose policy cannot be read, the slot.
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { NAlert, NButton, NTag } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { DEPENDENCY_TRACK_INSTANCE_QUERY, type DependencyTrackInstance } from '@/utils/internalDtrack'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import LicensePolicyEditor from './LicensePolicyEditor.vue'
import {
    DEPENDENCY_TRACK_LICENSE_POLICY_FOR_ADMIN_QUERY, INTERNAL_DTRACK_LICENSE_POLICY_QUERY, NO_POLICY_TEXT,
    formatTime, lastChangedText, leftoverText, notUsedHint, policySummary, syncErrorText, syncStateText,
    type InternalDtrackLicensePolicy, type LicensePolicySyncState
} from '@/utils/licensePolicy'

const props = defineProps<{
    /** The instance, for a global administrator. */
    name?: string
    /** With name: whether several organizations can use the instance. With org the server says it. */
    shared?: boolean
    /** The organization, for its administrators: neither a read nor a save then names an instance. */
    org?: string
    /** Why the policy cannot be edited now; empty when it can. */
    editBlocked?: string
    /** The state of the instance as the page last read it; when it changes, what is said about the policy is read again. */
    instanceState?: string
    /** Which organizations use the instance and how: a change of either can change the policy, which is then read again too. */
    usedBy?: string
}>()

const emit = defineEmits<{
    /** With org: the instance the policy that is shown belongs to. */
    (e: 'instance', instance: DependencyTrackInstance): void
    /** With org: it has left its instance, or uses it in another way, so the page around is to be read again. Not while the editor is open. */
    (e: 'outdated'): void
    (e: 'saved'): void
    /** Whether the editor is open or about to open: this block has to stay on the page until it is not. */
    (e: 'editing', isEditing: boolean): void
}>()

/** A policy, null when there is none to show, and with org the instance it belongs to. */
interface Answer {
    policy: InternalDtrackLicensePolicy | null
    instance: DependencyTrackInstance | null
}

const POLL_MS = 10_000
const MAX_READS = 3

const view = shallowRef<InternalDtrackLicensePolicy | null>(null)
const instance = shallowRef<DependencyTrackInstance | null>(null)
const edited = shallowRef<InternalDtrackLicensePolicy | null>(null)
/** The instance of the open editor, which stays that one when the organization moves. */
const editedInstance = shallowRef<DependencyTrackInstance | null>(null)
const outdated = ref(false)
const loadError = ref('')
const opening = ref(false)
/** Counts the editors: one that is reloaded starts anew. */
const opened = ref(0)
/** Whether a read for an organization ended without anything to show. */
const unavailable = ref(false)
let timer: ReturnType<typeof setTimeout> | undefined
let unmounted = false
let newestRead: Promise<Answer | undefined> | undefined

onMounted(load)
watch(() => [props.instanceState, props.usedBy], () => load())
watch(() => outdated.value && !opening.value && !edited.value, isDue => {
    if (!isDue) return
    outdated.value = false
    emit('outdated')
})
// at once: a refusal of a read can come in the same turn as the click
watch(() => opening.value || !!edited.value, isEditing => emit('editing', isEditing), { flush: 'sync' })
onBeforeUnmount(() => {
    unmounted = true
    clearTimeout(timer)
})

/** Reads the policy and answers what is shown then: the answer of a later read, when one overtook it. Undefined when it failed. */
function load (): Promise<Answer | undefined> {
    clearTimeout(timer)
    const read: Promise<Answer | undefined> = (props.org ? readForOrg(props.org) : readByName()).then(
        answer => {
            if (read !== newestRead) return newestRead
            show(answer)
            return answer
        },
        err => {
            if (read !== newestRead) return newestRead
            showFailure(err)
            return undefined
        })
    newestRead = read
    return read
}

function show (answer: Answer) {
    const before = instance.value
    view.value = answer.policy
    instance.value = answer.instance
    unavailable.value = !answer.policy
    loadError.value = ''
    if (answer.instance) {
        if (answer.instance.instanceName === editedInstance.value?.instanceName) editedInstance.value = answer.instance
        if (before && (before.instanceName !== answer.instance.instanceName || before.mode !== answer.instance.mode)) outdated.value = true
        // one that is gone takes this block with it, so an open editor keeps it until it is closed
        if (answer.policy || !before) emit('instance', answer.instance)
    }
    schedulePoll()
}

function showFailure (err: unknown) {
    if (props.org && !view.value && !edited.value) {
        console.error(err)
        unavailable.value = true
    } else if (!isSchemaDriftError(err)) {
        console.error(err)
        loadError.value = 'Could not load the license policy.'
    }
    schedulePoll()
}

async function readByName (): Promise<Answer> {
    const resp = await graphqlClient.query<{ internalDtrackLicensePolicy: InternalDtrackLicensePolicy }>({
        query: INTERNAL_DTRACK_LICENSE_POLICY_QUERY,
        variables: { name: props.name },
        fetchPolicy: 'no-cache'
    })
    return { policy: resp.data!.internalDtrackLicensePolicy, instance: null }
}

/**
 * The policy of the organization's instance and how that instance is used. The organization can be moved between the two
 * reads, so answers that do not belong together are read again. Without knowing how it is used there is no answer.
 */
async function readForOrg (org: string): Promise<Answer> {
    for (let i = 0; i < MAX_READS; i++) {
        const [policy, used] = await Promise.all([readPolicyOf(org), readInstanceOf(org)])
        const name = used.assignment === 'ASSIGNED' ? used.instanceName : null
        if ((policy?.instanceName ?? null) !== name) continue
        if (policy && !used.sharing) throw new Error(`It is not known how ${name} is used`)
        return { policy, instance: used }
    }
    throw new Error('The Dependency-Track of the organization changed during each read')
}

/** null for an organization that is assigned to no instance. */
async function readPolicyOf (org: string): Promise<InternalDtrackLicensePolicy | null> {
    const resp = await graphqlClient.query<{ dependencyTrackLicensePolicyForAdmin: InternalDtrackLicensePolicy | null }>({
        query: DEPENDENCY_TRACK_LICENSE_POLICY_FOR_ADMIN_QUERY,
        variables: { org },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.dependencyTrackLicensePolicyForAdmin
}

async function readInstanceOf (org: string): Promise<DependencyTrackInstance> {
    const resp = await graphqlClient.query<{ dependencyTrackInstance: DependencyTrackInstance }>({
        query: DEPENDENCY_TRACK_INSTANCE_QUERY,
        variables: { org },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.dependencyTrackInstance
}

/** Reads again in ten seconds until the policy is in effect; one read at a time. */
function schedulePoll () {
    clearTimeout(timer)
    const policy = view.value?.policy
    if (!unmounted && policy && policy.syncState !== 'IN_EFFECT') timer = setTimeout(load, POLL_MS)
}

/**
 * Opens the editor on what is stored now: a policy that is in effect is not read again by itself. An editor that is open
 * starts anew, and stays as it is when the read fails.
 */
async function edit () {
    const open = edited.value
    opening.value = true
    const answer = await load()
    opening.value = false
    if (answer === undefined || edited.value !== open) return
    edited.value = answer.policy
    editedInstance.value = answer.instance
    opened.value++
}

function onSaved (saved: InternalDtrackLicensePolicy) {
    // the answer of a read that is still on its way is older
    newestRead = Promise.resolve({ policy: saved, instance: instance.value })
    view.value = saved
    loadError.value = ''
    edited.value = null
    schedulePoll()
    emit('saved')
}

function stateTagType (state: LicensePolicySyncState): 'success' | 'error' | 'warning' {
    if (state === 'IN_EFFECT') return 'success'
    return state === 'FAILED' ? 'error' : 'warning'
}
</script>

<style scoped>
.license-policy {
    display: grid;
    gap: 4px;
    justify-items: start;
    margin-top: 12px;
}
</style>
