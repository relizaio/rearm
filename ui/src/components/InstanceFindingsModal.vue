<template>
    <vulnerability-modal
        v-model:show="show"
        :component-name="title"
        :data="rows"
        :loading="loading"
        :org-uuid="orgUuid"
        :initial-severity-filter="severityFilter"
        :initial-type-filter="typeFilter"
        :initial-kev-only="kevOnly"
        :source-context="sourceContext"
        :notice="notice"
        :analysis-scope-note="FINDINGS_ORG_SCOPE_NOTE"
        :show-refresh-action="true"
        :on-refresh-action="reload"
        :refresh-action-title="FINDINGS_RELOAD_TITLE"
        @refresh-data="onRefreshData"
    />
</template>

<script lang="ts" setup>
// The findings list of one document (Actual or Plan) of an instance or cluster, opened by a click
// on a circle of the header. It reads the document once per open, never at mount, and keeps
// nothing between two opens. No release, branch or component is passed to the list, so triage
// offers the organization scope only, and both analysis dialogs say what that means. A refusal,
// a failure or a document not computed yet closes the dialog with a sentence: an empty list left
// open would read as nothing found.
import { computed, onBeforeUnmount, ref, watch, type Ref } from 'vue'
import { useNotification } from 'naive-ui'
import VulnerabilityModal from '@/components/VulnerabilityModal.vue'
import { fetchInstanceFindings, type InstanceFindings } from '@/utils/instanceFindingsService'
import { findingsNoticeOf } from '@/utils/instancePosture'
import type { FindingSourceContext } from '@/utils/findingSources'
import { isForbidden, refusalOf } from '@/utils/upstream'
import {
    InstanceMetricsKind, InstanceMetricsState, POSTURE_ROW_LABEL, FINDINGS_TITLE_PREFIX, FINDINGS_FORBIDDEN_SENTENCE,
    FINDINGS_FAILED_SENTENCE, FINDINGS_NOT_COMPUTED_SENTENCE, FINDINGS_RELOAD_TITLE, FINDINGS_ORG_SCOPE_NOTE, FINDINGS_REFRESH_DELAY_MS
} from '@/constants/instanceMetrics'

const props = defineProps<{
    instanceUuid: string
    orgUuid: string
    /** `instance <uri>` or `cluster <name>`, for the title. */
    subjectTitle: string
    sourceContext?: FindingSourceContext
}>()

const emit = defineEmits<{
    /** After each answer of a read, so the header can show what the list shows. */
    loaded: [answer: { kind: InstanceMetricsKind, state: InstanceMetricsState, revision: number, totals: any | null }]
}>()

const notification = useNotification()

const show = ref(false)
const loading = ref(false)
const kind = ref<InstanceMetricsKind>(InstanceMetricsKind.ACTUAL)
const rows: Ref<any[]> = ref([])
const severityFilter = ref('')
const typeFilter: Ref<string | string[]> = ref('')
const kevOnly = ref(false)
// The answer the list shows, and the revision it had when an analysis was saved from the list
// (null when none was since the open).
const shownAnswer: Ref<InstanceFindings | null> = ref(null)
const revisionAtTriage: Ref<number | null> = ref(null)

const title = computed(() => `${FINDINGS_TITLE_PREFIX}${props.subjectTitle} (${POSTURE_ROW_LABEL[kind.value]})`)
const notice = computed(() => shownAnswer.value ? findingsNoticeOf(shownAnswer.value, revisionAtTriage.value) : '')

// Each read takes a number; only the latest one may fill the dialog, so a slow answer for one kind
// or instance cannot show under the title of another.
let latestLoad = 0
let refreshTimer: ReturnType<typeof setTimeout> | null = null

function cancelRefresh () {
    if (refreshTimer !== null) clearTimeout(refreshTimer)
    refreshTimer = null
}

function close () {
    show.value = false
    rows.value = []
    shownAnswer.value = null
    revisionAtTriage.value = null
}

async function load (target: InstanceMetricsKind) {
    const run = ++latestLoad
    loading.value = true
    try {
        const answer = await fetchInstanceFindings(props.instanceUuid, target)
        if (run !== latestLoad) return
        emit('loaded', { kind: target, state: answer.state, revision: answer.revision, totals: answer.totals })
        if (answer.state === InstanceMetricsState.NOT_COMPUTED) {
            close()
            notification.warning({ content: FINDINGS_NOT_COMPUTED_SENTENCE, meta: 'Findings', duration: 3500, keepAliveOnHover: true })
            return
        }
        shownAnswer.value = answer
        rows.value = answer.rows
    } catch (err: any) {
        if (run !== latestLoad) return
        console.error('Error fetching instance findings:', err)
        close()
        const sentence = isForbidden(refusalOf(err)) ? FINDINGS_FORBIDDEN_SENTENCE : FINDINGS_FAILED_SENTENCE
        notification.error({ content: sentence, meta: 'Error', duration: 3500, keepAliveOnHover: true })
    } finally {
        if (run === latestLoad) loading.value = false
    }
}

/** Opens the list of the document of `target`, with the filters the clicked circle passes. */
function open (target: InstanceMetricsKind, severity: string = '', type: string | string[] = '', options: { kevOnly?: boolean } = {}) {
    cancelRefresh()
    kind.value = target
    severityFilter.value = severity
    typeFilter.value = type
    kevOnly.value = !!options.kevOnly
    rows.value = []
    shownAnswer.value = null
    revisionAtTriage.value = null
    show.value = true
    return load(target)
}

/** The reload icon in the title: the same document again, the filters kept. */
function reload () {
    cancelRefresh()
    return load(kind.value)
}

// After an analysis is saved in the dialog: the server applies it to the document at its next
// compute, so the list says so until an answer of a higher revision arrives, and reads the
// document again once, after the delay a release's list waits.
function onRefreshData () {
    if (!shownAnswer.value) return
    revisionAtTriage.value = shownAnswer.value.revision
    cancelRefresh()
    loading.value = true
    refreshTimer = setTimeout(() => {
        refreshTimer = null
        load(kind.value)
    }, FINDINGS_REFRESH_DELAY_MS)
}

// Another instance in the same view: close, empty, and drop any answer still on its way.
watch(() => props.instanceUuid, () => {
    cancelRefresh()
    latestLoad++
    loading.value = false
    close()
})

onBeforeUnmount(cancelRefresh)

defineExpose({ open })
</script>
