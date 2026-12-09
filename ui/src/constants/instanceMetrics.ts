/** Mirrors the GraphQL InstanceMetricsKind enum. */
export enum InstanceMetricsKind {
    ACTUAL = 'ACTUAL',
    PLAN = 'PLAN'
}

/** Mirrors the GraphQL InstanceMetricsState enum. */
export enum InstanceMetricsState {
    NOT_COMPUTED = 'NOT_COMPUTED',
    STALE = 'STALE',
    CURRENT = 'CURRENT'
}

/** The Instance field each kind's summary is read from. */
export const INSTANCE_METRICS_SUMMARY_FIELD: Record<InstanceMetricsKind, 'metricsActual' | 'metricsPlan'> = {
    [InstanceMetricsKind.ACTUAL]: 'metricsActual',
    [InstanceMetricsKind.PLAN]: 'metricsPlan'
}

/** The row label of each kind in the instance header, and the data-testid of its row. */
export const POSTURE_ROW_LABEL: Record<InstanceMetricsKind, string> = {
    [InstanceMetricsKind.ACTUAL]: 'Actual',
    [InstanceMetricsKind.PLAN]: 'Plan'
}
export const POSTURE_ROW_TEST_ID: Record<InstanceMetricsKind, string> = {
    [InstanceMetricsKind.ACTUAL]: 'instance-posture-actual',
    [InstanceMetricsKind.PLAN]: 'instance-posture-plan'
}

/** Title prefix of a row label when totals are drawn, followed by the local time of totals.lastScanned. */
export const POSTURE_CHANGED_AT_PREFIX = 'Result last changed: '

export const POSTURE_NOT_COMPUTED_LABEL = 'not computed yet'
export const POSTURE_NOT_COMPUTED_TITLE = 'These totals have not been computed yet. This is not an empty result: reload in a moment.'
export const POSTURE_STALE_LABEL = 'recompute pending'
export const POSTURE_STALE_TITLE = 'Something changed after these totals were computed. They are the last computed result; reload to see the new one.'
export const POSTURE_UNAVAILABLE_LABEL = 'not available'
export const POSTURE_UNAVAILABLE_TITLE = 'The server returned no totals.'
export const POSTURE_NO_PLAN_NOTE = 'no plan set'
export const POSTURE_NO_CLUSTER_INSTANCES_NOTE = 'no instances in this cluster'

/** Pill colours: grey for not computed, amber for a pending recompute; the muted text and the notes are grey. */
export const POSTURE_NOT_COMPUTED_COLOR = '#909399'
export const POSTURE_STALE_COLOR = '#f0a020'
export const POSTURE_MUTED_COLOR = '#909399'

/** The findings list of a document, opened from a header circle: its title is `Findings for <subject> (<row label>)`. */
export const FINDINGS_TITLE_PREFIX = 'Findings for '
export const FINDINGS_SUBJECT_INSTANCE_PREFIX = 'instance '
export const FINDINGS_SUBJECT_CLUSTER_PREFIX = 'cluster '

/** Sentences of the findings list when its read gives no list: each closes the dialog. */
export const FINDINGS_FORBIDDEN_SENTENCE = 'You do not have permission to view these findings.'
export const FINDINGS_FAILED_SENTENCE = 'Failed to load the findings.'
export const FINDINGS_NOT_COMPUTED_SENTENCE = 'These findings have not been computed yet.'

/** Notices above the list: after a triage until a newer document arrives, and for a stale document. */
export const FINDINGS_TRIAGE_NOTICE = 'The analysis was saved. This list still shows the result computed before it; the server recomputes the instance shortly. Use the reload icon in the title to read it again.'
export const FINDINGS_STALE_NOTICE = 'Something changed after this list was computed. It shows the last computed result; use the reload icon in the title in a moment.'

/** The title of the reload icon in the list's title. */
export const FINDINGS_RELOAD_TITLE = 'Reload this list'

/** Shown in both analysis dialogs opened from this list: the only scope offered there is the organization. */
export const FINDINGS_ORG_SCOPE_NOTE = 'Organization-wide: an analysis created or changed here applies to this finding in every release and on every instance of the organization, not only where you opened it.'

/** After a triage, the document is read again this long after the save, as a release's list does. */
export const FINDINGS_REFRESH_DELAY_MS = 3000
