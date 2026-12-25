<template>
    <div v-if="view || loadError" class="license-policy" data-testid="license-policy">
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
            <n-alert v-if="view.lastError" type="warning" :show-icon="false" data-testid="license-policy-error">
                {{ syncErrorText(view.lastError, view.policy?.syncState) }}
                Attempts: {{ view.attempts }}, next attempt: {{ formatTime(view.nextAttemptAt) }}
            </n-alert>
            <div v-if="view.leftoverLicenses > 0" class="text-muted" data-testid="license-policy-leftover">{{ leftoverText(view.leftoverLicenses) }}</div>
            <n-button size="small" :disabled="opening" data-testid="edit-license-policy" @click="edit">Edit</n-button>
            <LicensePolicyEditor v-if="edited" :initial="edited" @close="edited = null" @saved="onSaved" />
        </template>
    </div>
</template>

<script lang="ts" setup>
// The license policy of one internal Dependency-Track for global administrators: what is stored, whether it is in
// effect, and the editor. On a backend that does not have the license policy yet nothing is shown.
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { NAlert, NButton, NTag } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import LicensePolicyEditor from './LicensePolicyEditor.vue'
import {
    INTERNAL_DTRACK_LICENSE_POLICY_QUERY, NO_POLICY_TEXT, formatTime, leftoverText, policySummary, syncErrorText, syncStateText,
    type InternalDtrackLicensePolicy, type LicensePolicySyncState
} from '@/utils/licensePolicy'

const props = defineProps<{
    name: string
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
let timer: ReturnType<typeof setTimeout> | undefined
let unmounted = false
let newestRead = 0

onMounted(load)
watch(() => [props.instanceState, props.usedBy], () => load())
onBeforeUnmount(() => {
    unmounted = true
    clearTimeout(timer)
})

/** Reads the policy and answers what was read, null when it failed. An answer that a later read or a save overtook is not shown. */
async function load (): Promise<InternalDtrackLicensePolicy | null> {
    clearTimeout(timer)
    const read = ++newestRead
    let answer: InternalDtrackLicensePolicy | null = null
    try {
        const resp = await graphqlClient.query<{ internalDtrackLicensePolicy: InternalDtrackLicensePolicy }>({
            query: INTERNAL_DTRACK_LICENSE_POLICY_QUERY,
            variables: { name: props.name },
            fetchPolicy: 'no-cache'
        })
        answer = resp.data!.internalDtrackLicensePolicy
        if (read !== newestRead) return answer
        view.value = answer
        loadError.value = ''
    } catch (err: any) {
        if (read !== newestRead) return null
        if (!isSchemaDriftError(err)) {
            console.error(err)
            loadError.value = 'Could not load the license policy.'
        }
    }
    schedulePoll()
    return answer
}

/** Reads again in ten seconds until the policy is in effect; one read at a time. */
function schedulePoll () {
    clearTimeout(timer)
    const policy = view.value?.policy
    if (!unmounted && policy && policy.syncState !== 'IN_EFFECT') timer = setTimeout(load, POLL_MS)
}

/** Opens the editor on what is stored now: a policy that is in effect is not read again by itself. */
async function edit () {
    opening.value = true
    edited.value = await load()
    opening.value = false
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
