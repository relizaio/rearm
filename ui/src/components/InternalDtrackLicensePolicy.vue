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
                    {{ syncStateText(view.policy) }}
                </div>
            </template>
            <div v-if="external" data-testid="license-policy-external">{{ EXTERNAL_HINT }}</div>
            <div v-if="view.policy" class="text-muted" data-testid="license-policy-changed">{{ lastChangedText(view.policy) }}</div>
            <n-alert v-if="view.lastError" type="warning" :show-icon="false" data-testid="license-policy-error">
                {{ syncErrorText(view.lastError, view.policy?.syncState) }}
                Attempts: {{ view.attempts }}, next attempt: {{ formatTime(view.nextAttemptAt) }}
            </n-alert>
            <div v-if="view.leftoverLicenses > 0" class="text-muted" data-testid="license-policy-leftover">{{ leftoverText(view.leftoverLicenses) }}</div>
            <n-button size="small" :disabled="opening || !!editBlocked" :title="editBlocked" data-testid="edit-license-policy" @click="edit">Edit</n-button>
        </template>
        <!-- outside of the view: a later read that finds no policy to show must not take away what was typed -->
        <LicensePolicyEditor v-if="edited" :key="opened" :initial="edited" :org="org" :shared="sharing === 'SHARED'"
            :reloading="opening" :reload-error="loadError" @close="edited = null" @reload="edit" @saved="onSaved" />
    </div>
    <slot v-else-if="unavailable" />
</template>

<script lang="ts" setup>
// The license policy of one internal Dependency-Track: what is stored, whether it is in effect, and the editor. For
// global administrators by the name of the instance, for the administrators of an organization by the organization, of
// which the server finds the instance. On a backend that does not have the license policy yet nothing is shown; for an
// organization whose policy cannot be read, the slot.
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { NAlert, NButton, NTag } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import LicensePolicyEditor from './LicensePolicyEditor.vue'
import type { InternalDtrackSharing } from '@/utils/internalDtrack'
import {
    DEPENDENCY_TRACK_LICENSE_POLICY_FOR_ADMIN_QUERY, EXTERNAL_HINT, INTERNAL_DTRACK_LICENSE_POLICY_QUERY, NO_POLICY_TEXT,
    formatTime, lastChangedText, leftoverText, policySummary, syncErrorText, syncStateText,
    type InternalDtrackLicensePolicy, type LicensePolicySyncState
} from '@/utils/licensePolicy'

const props = defineProps<{
    /** The instance, for a global administrator. */
    name?: string
    /** The organization, for its administrators: neither a read nor a save then names an instance. */
    org?: string
    /** With org: whether other organizations can use its instance too. */
    sharing?: InternalDtrackSharing | null
    /** With org: whether it still has an external integration, so that the policy does not judge it yet. */
    external?: boolean
    /** Why the policy cannot be edited now; empty when it can. */
    editBlocked?: string
    /** The state of the instance as the page last read it; when it changes, what is said about the policy is read again. */
    instanceState?: string
    /** Which organizations use the instance and how: a change of either can change the policy, which is then read again too. */
    usedBy?: string
}>()

const POLL_MS = 10_000

const view = shallowRef<InternalDtrackLicensePolicy | null>(null)
const edited = shallowRef<InternalDtrackLicensePolicy | null>(null)
const loadError = ref('')
const opening = ref(false)
/** Counts the editors: one that is reloaded starts anew. */
const opened = ref(0)
/** Whether a read for an organization ended without anything to show. */
const unavailable = ref(false)
let timer: ReturnType<typeof setTimeout> | undefined
let unmounted = false
let newestRead = 0

onMounted(load)
watch(() => [props.instanceState, props.usedBy], () => load())
onBeforeUnmount(() => {
    unmounted = true
    clearTimeout(timer)
})

/**
 * Reads the policy and answers what was read, null when the organization has no instance, undefined when it failed. An
 * answer that a later read or a save overtook is not shown.
 */
async function load (): Promise<InternalDtrackLicensePolicy | null | undefined> {
    clearTimeout(timer)
    const read = ++newestRead
    let answer: InternalDtrackLicensePolicy | null | undefined
    try {
        answer = await (props.org ? readForOrg(props.org) : readByName())
        if (read !== newestRead) return answer
        view.value = answer
        unavailable.value = !answer
        loadError.value = ''
    } catch (err: any) {
        if (read !== newestRead) return
        if (props.org && !view.value && !edited.value) {
            console.error(err)
            unavailable.value = true
        } else if (!isSchemaDriftError(err)) {
            console.error(err)
            loadError.value = 'Could not load the license policy.'
        }
    }
    schedulePoll()
    return answer
}

async function readByName (): Promise<InternalDtrackLicensePolicy> {
    const resp = await graphqlClient.query<{ internalDtrackLicensePolicy: InternalDtrackLicensePolicy }>({
        query: INTERNAL_DTRACK_LICENSE_POLICY_QUERY,
        variables: { name: props.name },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.internalDtrackLicensePolicy
}

/** null for an organization that is assigned to no instance. */
async function readForOrg (org: string): Promise<InternalDtrackLicensePolicy | null> {
    const resp = await graphqlClient.query<{ dependencyTrackLicensePolicyForAdmin: InternalDtrackLicensePolicy | null }>({
        query: DEPENDENCY_TRACK_LICENSE_POLICY_FOR_ADMIN_QUERY,
        variables: { org },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.dependencyTrackLicensePolicyForAdmin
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
    edited.value = answer
    opened.value++
}

function onSaved (saved: InternalDtrackLicensePolicy) {
    newestRead++
    view.value = saved
    loadError.value = ''
    edited.value = null
    schedulePoll()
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
