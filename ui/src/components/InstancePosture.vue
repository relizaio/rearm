<template>
    <div v-if="hasInstance" class="instancePosture" data-testid="instance-posture">
        <div
            v-for="line in lines"
            :key="line.row.kind"
            class="postureRow"
            :data-testid="POSTURE_ROW_TEST_ID[line.row.kind]"
            :data-state="line.row.display">
            <span class="postureLabel" :title="line.labelTitle || undefined">{{ line.row.label }}</span>
            <div v-if="line.vulnerabilities.length" class="postureGroup" data-testid="instance-posture-vulnerabilities">
                <component :is="node" v-for="(node, i) in line.vulnerabilities" :key="i" />
            </div>
            <div v-if="line.violations.length" class="postureGroup" data-testid="instance-posture-violations">
                <component :is="node" v-for="(node, i) in line.violations" :key="i" />
            </div>
            <span v-if="line.mark" data-testid="instance-posture-mark" :title="line.mark.title" :style="line.mark.style">{{ line.mark.label }}</span>
            <span v-if="line.row.note" class="postureNote" data-testid="instance-posture-note" :style="{ color: POSTURE_MUTED_COLOR }">{{ line.row.note }}</span>
        </div>
        <instance-findings-modal
            ref="findingsModal"
            :instance-uuid="instance.uuid"
            :org-uuid="instance.org || ''"
            :subject-title="subjectTitle"
            :source-context="sourceContext"
            @loaded="onLoaded" />
    </div>
</template>

<script lang="ts" setup>
// The Actual and Plan totals of an instance, cluster instance or cluster, in the header of the
// instance page. Each row is decided by utils/instancePosture from the instance's own summary (a
// cluster's summaries are the server's roll-up of its children; nothing is added up here), and its
// circles are the ones the release tables draw. A circle opens the findings list of its row's
// document with the filter the same circle of a release row passes. When the list reads a
// document, the row of that kind shows the answer's state and totals unless it is of a lower
// revision than the row shows, so the header and the open list agree; a new summary in the
// instance prop, or another instance, drops what was taken over.
import { computed, ref, watch, type Ref } from 'vue'
import { InstanceMetricsKind, INSTANCE_METRICS_SUMMARY_FIELD, POSTURE_ROW_TEST_ID, POSTURE_MUTED_COLOR } from '@/constants/instanceMetrics'
import {
    postureRowsOf, postureMarkOf, postureChangedTitle, adoptedSummary, findingsSubjectTitleOf, findingSourceContextOf,
    type MetricsSummary
} from '@/utils/instancePosture'
import { vulnerabilityCircles, violationCircles, kevCircle, type OpenCircleFindings } from '@/utils/releaseScanCells'
import InstanceFindingsModal from '@/components/InstanceFindingsModal.vue'

const props = withDefaults(defineProps<{
    instance: any
    childInstances?: any[]
}>(), {
    childInstances: () => []
})

const hasInstance = computed<boolean>(() => !!(props.instance && props.instance.uuid))

const findingsModal: Ref<InstanceType<typeof InstanceFindingsModal> | null> = ref(null)

// The summaries taken over from answers of the findings list, by kind.
const adopted: Ref<Partial<Record<InstanceMetricsKind, MetricsSummary>>> = ref({})
watch(() => [props.instance?.uuid, props.instance?.metricsActual, props.instance?.metricsPlan], () => { adopted.value = {} })

// The instance as the header draws it: its own summaries, or the ones taken over from the list.
const shownInstance = computed(() => {
    if (!props.instance) return props.instance
    const shown = { ...props.instance }
    for (const kind of Object.values(InstanceMetricsKind)) {
        const taken = adopted.value[kind]
        if (taken) shown[INSTANCE_METRICS_SUMMARY_FIELD[kind]] = taken
    }
    return shown
})

function onLoaded (answer: { kind: InstanceMetricsKind } & MetricsSummary) {
    const shown = shownInstance.value?.[INSTANCE_METRICS_SUMMARY_FIELD[answer.kind]]
    const summary = { state: answer.state, revision: answer.revision, totals: answer.totals }
    adopted.value = { ...adopted.value, [answer.kind]: adoptedSummary(shown, summary) }
}

const subjectTitle = computed(() => findingsSubjectTitleOf(props.instance))
const sourceContext = computed(() => findingSourceContextOf(props.instance, props.childInstances))

const lines = computed(() => postureRowsOf(shownInstance.value).map((row) => {
    const open: OpenCircleFindings = (...filters) => findingsModal.value?.open(row.kind, ...filters)
    const kev = row.totals ? kevCircle(row.totals, open) : null
    return {
        row,
        labelTitle: postureChangedTitle(row),
        vulnerabilities: row.totals ? [...vulnerabilityCircles(row.totals, open), ...(kev ? [kev] : [])] : [],
        violations: row.totals ? violationCircles(row.totals, open) : [],
        mark: postureMarkOf(row.display)
    }
}))
</script>

<style scoped>
.instancePosture {
    white-space: normal;
    display: flex;
    flex-direction: column;
    gap: 4px;
    margin: 4px 0 8px;
}
.postureRow {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 4px 12px;
}
.postureLabel {
    flex: 0 0 56px;
    font-weight: 600;
}
.postureGroup {
    display: flex;
    flex-wrap: nowrap;
    flex: 0 0 auto;
    gap: 1px;
}
.postureNote {
    font-size: 0.8em;
}
</style>
