// The Actual and Plan rows of the instance page header: what each row draws, decided from the
// summary the instance answer carries. Pure: the component draws the result with the shared
// circle builders of releaseScanCells.
import constants from '@/utils/constants'
import {
    InstanceMetricsKind, InstanceMetricsState, INSTANCE_METRICS_SUMMARY_FIELD, POSTURE_ROW_LABEL, POSTURE_CHANGED_AT_PREFIX,
    POSTURE_NOT_COMPUTED_LABEL, POSTURE_NOT_COMPUTED_TITLE, POSTURE_STALE_LABEL, POSTURE_STALE_TITLE,
    POSTURE_UNAVAILABLE_LABEL, POSTURE_UNAVAILABLE_TITLE, POSTURE_NO_PLAN_NOTE, POSTURE_NO_CLUSTER_INSTANCES_NOTE,
    POSTURE_NOT_COMPUTED_COLOR, POSTURE_STALE_COLOR, POSTURE_MUTED_COLOR,
    FINDINGS_SUBJECT_INSTANCE_PREFIX, FINDINGS_SUBJECT_CLUSTER_PREFIX, FINDINGS_TRIAGE_NOTICE, FINDINGS_STALE_NOTICE
} from '@/constants/instanceMetrics'
import { FindingSubject, type FindingSourceContext } from '@/utils/findingSources'

/** What a header row draws. The values are the row's data-state attribute. */
export enum PostureDisplay {
    UNAVAILABLE = 'unavailable',
    NOT_COMPUTED = 'not-computed',
    CURRENT = 'current',
    STALE = 'stale'
}

export interface PostureRow {
    kind: InstanceMetricsKind
    label: string
    display: PostureDisplay
    /** The totals to draw as circles; null when the row draws no circle. */
    totals: any | null
    revision: number
    /** A grey note beside the row (no plan, no instances in the cluster), or null. */
    note: string | null
    /** totals.lastScanned of the drawn totals: when the shown result last changed. */
    changedAt: string | null
}

/** The pill or muted text a row draws for its state, or null for a current row. */
export interface PostureMark {
    label: string
    title: string
    style: string
}

const PILL_STYLE = 'display: inline-block; padding: 2px 10px; border-radius: 12px; color: white; font-size: 0.8em; white-space: nowrap;'

const STATES = new Set<string>(Object.values(InstanceMetricsState))

/** The state of a summary as the enum, or null when the summary is missing or its state is not one of the enum's. */
function stateOf (summary: any): InstanceMetricsState | null {
    return summary && STATES.has(summary.state) ? summary.state as InstanceMetricsState : null
}

/** Decided by `state`, never by null or zero totals (design D3): not computed with totals is still not computed. */
function displayOf (summary: any): PostureDisplay {
    const state = stateOf(summary)
    if (state === InstanceMetricsState.NOT_COMPUTED) return PostureDisplay.NOT_COMPUTED
    if (state === null || !summary.totals) return PostureDisplay.UNAVAILABLE
    return state === InstanceMetricsState.STALE ? PostureDisplay.STALE : PostureDisplay.CURRENT
}

function isEmpty (list: any): boolean {
    return !Array.isArray(list) || list.length === 0
}

function noteOf (kind: InstanceMetricsKind, instance: any): string | null {
    if (instance.instanceType === constants.InstanceType.CLUSTER) {
        return isEmpty(instance.instances) ? POSTURE_NO_CLUSTER_INSTANCES_NOTE : null
    }
    if (kind === InstanceMetricsKind.PLAN && isEmpty(instance.productPlans) && isEmpty(instance.targetReleases)) return POSTURE_NO_PLAN_NOTE
    return null
}

/** One header row of an instance, cluster instance or cluster, from that instance's own summary of the kind. */
export function postureRowOf (kind: InstanceMetricsKind, instance: any): PostureRow {
    const summary = instance ? instance[INSTANCE_METRICS_SUMMARY_FIELD[kind]] : null
    const display = displayOf(summary)
    const drawn = display === PostureDisplay.CURRENT || display === PostureDisplay.STALE
    const totals = drawn ? summary.totals : null
    return {
        kind,
        label: POSTURE_ROW_LABEL[kind],
        display,
        totals,
        revision: summary && typeof summary.revision === 'number' ? summary.revision : 0,
        note: instance ? noteOf(kind, instance) : null,
        changedAt: totals && totals.lastScanned ? totals.lastScanned : null
    }
}

/** Both rows, Actual first. */
export function postureRowsOf (instance: any): PostureRow[] {
    return [postureRowOf(InstanceMetricsKind.ACTUAL, instance), postureRowOf(InstanceMetricsKind.PLAN, instance)]
}

/** The pill (not computed, recompute pending) or muted text (not available) of a row; null when it draws only circles. */
export function postureMarkOf (display: PostureDisplay): PostureMark | null {
    switch (display) {
    case PostureDisplay.NOT_COMPUTED:
        return { label: POSTURE_NOT_COMPUTED_LABEL, title: POSTURE_NOT_COMPUTED_TITLE, style: `${PILL_STYLE} background: ${POSTURE_NOT_COMPUTED_COLOR};` }
    case PostureDisplay.STALE:
        return { label: POSTURE_STALE_LABEL, title: POSTURE_STALE_TITLE, style: `${PILL_STYLE} background: ${POSTURE_STALE_COLOR};` }
    case PostureDisplay.UNAVAILABLE:
        return { label: POSTURE_UNAVAILABLE_LABEL, title: POSTURE_UNAVAILABLE_TITLE, style: `color: ${POSTURE_MUTED_COLOR}; font-size: 0.8em; white-space: nowrap;` }
    default:
        return null
    }
}

/** The title of a row label: when the drawn result last changed, in local time; empty without drawn totals. */
export function postureChangedTitle (row: PostureRow): string {
    return row.changedAt ? POSTURE_CHANGED_AT_PREFIX + new Date(row.changedAt).toLocaleString() : ''
}

/** A summary as the header draws it, or as a findings document answer reports it. */
export interface MetricsSummary {
    state: InstanceMetricsState | string
    revision: number
    totals: any | null
}

/**
 * What the header shows for a kind after a findings document of that kind answered (design D11):
 * an answer of a lower revision than the shown summary keeps the shown one; an equal or higher one,
 * or any answer when nothing is shown, takes the answer.
 */
export function adoptedSummary (shown: MetricsSummary | null | undefined, answer: MetricsSummary): MetricsSummary {
    if (!shown || typeof shown.revision !== 'number') return answer
    return answer.revision < shown.revision ? shown : answer
}

/**
 * The notice above a findings list: the triage notice while the answer's revision is not above the
 * revision shown when an analysis was saved (null when none was), else the stale notice for a
 * STALE answer, else none.
 */
export function findingsNoticeOf (answer: MetricsSummary, revisionAtTriage: number | null | undefined): string {
    if (typeof revisionAtTriage === 'number' && !(answer.revision > revisionAtTriage)) return FINDINGS_TRIAGE_NOTICE
    if (answer.state === InstanceMetricsState.STALE) return FINDINGS_STALE_NOTICE
    return ''
}

function isCluster (instance: any): boolean {
    return !!instance && instance.instanceType === constants.InstanceType.CLUSTER
}

/** The subject in the findings list's title: `cluster <name>` for a cluster, `instance <uri>` otherwise. */
export function findingsSubjectTitleOf (instance: any): string {
    if (!instance) return ''
    return isCluster(instance)
        ? FINDINGS_SUBJECT_CLUSTER_PREFIX + (instance.name || instance.uri || instance.uuid)
        : FINDINGS_SUBJECT_INSTANCE_PREFIX + (instance.uri || instance.name || instance.uuid)
}

/** The source context of the findings list: a cluster's subject names its children from the page's own list of them. */
export function findingSourceContextOf (instance: any, childInstances: any[] | null | undefined): FindingSourceContext {
    return {
        subject: isCluster(instance) ? FindingSubject.CLUSTER : FindingSubject.INSTANCE,
        instanceUuid: instance?.uuid || '',
        children: (childInstances || []).filter((c) => c && c.uuid)
            .map((c) => ({ uuid: c.uuid, namespace: c.namespace, uri: c.uri, name: c.name }))
    }
}
