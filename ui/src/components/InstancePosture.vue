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
    </div>
</template>

<script lang="ts" setup>
// The Actual and Plan totals of an instance, cluster instance or cluster, in the header of the
// instance page. Each row is decided by utils/instancePosture from the instance's own summary (a
// cluster's summaries are the server's roll-up of its children; nothing is added up here), and its
// circles are the ones the release tables draw. The circles open nothing yet, so they are drawn
// without a click handler and without a pointer cursor.
import { computed } from 'vue'
import { POSTURE_ROW_TEST_ID, POSTURE_MUTED_COLOR } from '@/constants/instanceMetrics'
import { postureRowsOf, postureMarkOf, postureChangedTitle } from '@/utils/instancePosture'
import { vulnerabilityCircles, violationCircles, kevCircle } from '@/utils/releaseScanCells'

const props = withDefaults(defineProps<{
    instance: any
    childInstances?: any[]
}>(), {
    childInstances: () => []
})

const hasInstance = computed<boolean>(() => !!(props.instance && props.instance.uuid))

const lines = computed(() => postureRowsOf(props.instance).map((row) => {
    const kev = row.totals ? kevCircle(row.totals) : null
    return {
        row,
        labelTitle: postureChangedTitle(row),
        vulnerabilities: row.totals ? [...vulnerabilityCircles(row.totals), ...(kev ? [kev] : [])] : [],
        violations: row.totals ? violationCircles(row.totals) : [],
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
