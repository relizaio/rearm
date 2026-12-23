<template>
    <div v-if="instances.length || loadError" data-testid="internal-dtrack">
        <h4 class="mt-4">Internal Dependency-Track: </h4>
        <div v-if="loadError" class="text-danger" data-testid="internal-dtrack-load-error">{{ loadError }}</div>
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
                <dt>Organizations</dt><dd data-testid="organizations">{{ i.organizationCount }}</dd>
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
            <div v-if="i.requestedAction !== 'NONE'" class="text-muted" data-testid="requested-action">{{ i.requestedAction }} requested</div>
            <div v-if="isReanalysisPending(i)" class="text-muted" data-testid="reanalysis-pending">Re-analysis requested</div>
            <!-- the server refuses every action on an instance that is no longer configured -->
            <n-space v-if="i.configPresence === 'CONFIGURED'">
                <n-button v-if="i.lastError" size="small" :disabled="busy" data-testid="retry" @click="requestAction(i, 'RETRY')">Retry</n-button>
                <n-button v-if="i.state === 'READY'" size="small" :disabled="busy" data-testid="reanalyze" @click="reanalyze(i)">Re-analyze</n-button>
                <n-button size="small" type="warning" :disabled="busy" data-testid="reset" @click="reset(i)">Reset</n-button>
            </n-space>
            <InternalDtrackLicensePolicy v-if="i.configPresence === 'CONFIGURED'" :name="i.name" :instance-state="i.state" />
        </div>
    </div>
</template>

<script lang="ts" setup>
import { onBeforeUnmount, onMounted, ref, type Ref } from 'vue'
import type { DocumentNode } from 'graphql'
import { NAlert, NButton, NSpace, NTag } from 'naive-ui'
import Swal from 'sweetalert2'
import commonFunctions from '@/utils/commonFunctions'
import graphqlClient from '@/utils/graphql'
import InternalDtrackLicensePolicy from './InternalDtrackLicensePolicy.vue'
import {
    INTERNAL_DTRACK_INSTANCES_QUERY, QUARANTINE_INSTRUCTION, REQUEST_INTERNAL_DTRACK_ACTION, REQUEST_INTERNAL_DTRACK_REANALYSIS,
    RESET_WARNING, failureReasonText, findingText, isInstanceSettling, isReanalysisPending,
    type InternalDtrackInstance, type InternalDtrackRequestedAction
} from '@/utils/internalDtrack'

const POLL_MS = 10_000

const instances: Ref<InternalDtrackInstance[]> = ref([])
const loadError = ref('')
const busy = ref(false)
let timer: ReturnType<typeof setTimeout> | undefined
let unmounted = false

onMounted(load)
onBeforeUnmount(() => {
    unmounted = true
    clearTimeout(timer)
})

async function load () {
    clearTimeout(timer)
    try {
        const resp = await graphqlClient.query<{ internalDependencyTrackInstances: InternalDtrackInstance[] }>({
            query: INTERNAL_DTRACK_INSTANCES_QUERY,
            fetchPolicy: 'no-cache'
        })
        instances.value = resp.data!.internalDependencyTrackInstances
        loadError.value = ''
    } catch (err: any) {
        console.error(err)
        loadError.value = 'Could not load the state of the internal Dependency-Track.'
    }
    schedulePoll()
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

function stateTagType (i: InternalDtrackInstance): 'success' | 'error' | 'warning' {
    if (i.state === 'READY') return 'success'
    return i.state === 'QUARANTINED' ? 'error' : 'warning'
}

function date (d: string | null): string {
    return d ? new Date(d).toLocaleString('en-CA', { hour12: false }) : '-'
}
</script>

<style scoped>
.instance {
    max-width: 760px;
    margin-bottom: 16px;
}
.instance-head {
    display: flex;
    align-items: center;
    gap: 8px;
}
dl {
    display: grid;
    grid-template-columns: max-content 1fr;
    gap: 2px 16px;
    margin: 8px 0;
}
dd {
    margin: 0;
    overflow-wrap: anywhere;
}
.n-alert { margin-bottom: 8px; }
</style>
