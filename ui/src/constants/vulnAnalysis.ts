export enum AnalysisState {
    EXPLOITABLE = 'EXPLOITABLE',
    IN_TRIAGE = 'IN_TRIAGE',
    FALSE_POSITIVE = 'FALSE_POSITIVE',
    NOT_AFFECTED = 'NOT_AFFECTED',
    RESOLVED = 'RESOLVED'
}

export enum AnalysisResponse {
    CAN_NOT_FIX = 'CAN_NOT_FIX',
    WILL_NOT_FIX = 'WILL_NOT_FIX',
    UPDATE = 'UPDATE',
    ROLLBACK = 'ROLLBACK',
    WORKAROUND_AVAILABLE = 'WORKAROUND_AVAILABLE'
}

/**
 * States considered "non-affecting" / suppressed. Used for UI filters,
 * metrics counts, VDR filtering (client side previews), and BOV export.
 */
export const SUPPRESSED_ANALYSIS_STATES: ReadonlySet<string> = new Set([
    AnalysisState.FALSE_POSITIVE,
    AnalysisState.NOT_AFFECTED,
    AnalysisState.RESOLVED
])

export const isSuppressedAnalysisState = (state: string | null | undefined): boolean =>
    !!state && SUPPRESSED_ANALYSIS_STATES.has(state)

export const ANALYSIS_STATE_OPTIONS = [
    { label: 'Exploitable', value: AnalysisState.EXPLOITABLE },
    { label: 'In Triage', value: AnalysisState.IN_TRIAGE },
    { label: 'False Positive', value: AnalysisState.FALSE_POSITIVE },
    { label: 'Not Affected', value: AnalysisState.NOT_AFFECTED },
    { label: 'Resolved', value: AnalysisState.RESOLVED }
]

export const ANALYSIS_RESPONSE_OPTIONS = [
    { label: 'Cannot Fix', value: AnalysisResponse.CAN_NOT_FIX },
    { label: 'Will Not Fix', value: AnalysisResponse.WILL_NOT_FIX },
    { label: 'Update Available', value: AnalysisResponse.UPDATE },
    { label: 'Rollback', value: AnalysisResponse.ROLLBACK },
    { label: 'Workaround Available', value: AnalysisResponse.WORKAROUND_AVAILABLE }
]

export const ANALYSIS_JUSTIFICATION_OPTIONS = [
    { label: 'Code Not Present', value: 'CODE_NOT_PRESENT' },
    { label: 'Code Not Reachable', value: 'CODE_NOT_REACHABLE' },
    { label: 'Requires Configuration', value: 'REQUIRES_CONFIGURATION' },
    { label: 'Requires Dependency', value: 'REQUIRES_DEPENDENCY' },
    { label: 'Requires Environment', value: 'REQUIRES_ENVIRONMENT' },
    { label: 'Protected by Compiler', value: 'PROTECTED_BY_COMPILER' },
    { label: 'Protected at Runtime', value: 'PROTECTED_AT_RUNTIME' },
    { label: 'Protected at Perimeter', value: 'PROTECTED_AT_PERIMETER' },
    { label: 'Protected by Mitigating Control', value: 'PROTECTED_BY_MITIGATING_CONTROL' }
]

/**
 * The typed assessment fields of a finding analysis (Pro schema: DiscoveryMethod, RiskLevel,
 * RiskControlType), value and label in enum order. The labels are the backend's AssessmentLabels.
 */
export const DISCOVERY_METHOD_OPTIONS = [
    { label: 'SBOM analysis', value: 'SBOM_ANALYSIS' },
    { label: 'Security testing', value: 'SECURITY_TESTING' },
    { label: 'Supplier notification', value: 'SUPPLIER_NOTIFICATION' },
    { label: 'External report', value: 'EXTERNAL_REPORT' },
    { label: 'Internal review', value: 'INTERNAL_REVIEW' }
]

export const RISK_LEVEL_OPTIONS = [
    { label: 'High', value: 'HIGH' },
    { label: 'Medium', value: 'MEDIUM' },
    { label: 'Low', value: 'LOW' },
    { label: 'Negligible', value: 'NEGLIGIBLE' }
]

export const RISK_CONTROL_TYPE_OPTIONS = [
    { label: 'Design', value: 'DESIGN' },
    { label: 'Compensating', value: 'COMPENSATING' },
    { label: 'Labeling', value: 'LABELING' },
    { label: 'Planned update (not yet in place)', value: 'PLANNED_UPDATE' }
]

/**
 * The control kinds a new control row can pick (FDAW-218 3.8): a planned update is no longer offered, because it
 * controls nothing until it ships; a row that already holds one keeps it (controlTypeOptions).
 */
export const CONTROL_TYPE_PICKER_VALUES = ['DESIGN', 'COMPENSATING', 'LABELING']

/** At most this many risk controls per assessment (the backend's AssessmentFields.MAX_CONTROLS). */
export const MAX_CONTROLS = 10

/** The longest control description the backend accepts (AssessmentFields.MAX_CONTROL_DESCRIPTION_LENGTH). */
export const MAX_CONTROL_DESCRIPTION_LENGTH = 2048

/** The residual risk conclusion of an exploitable finding (FDAW-162; the backend's ResidualRiskAcceptability and AssessmentLabels). */
export const RESIDUAL_RISK_OPTIONS = [
    { label: 'Acceptable (controlled risk)', value: 'ACCEPTABLE' },
    { label: 'Not acceptable (uncontrolled risk)', value: 'NOT_ACCEPTABLE' }
]

/** The update plan of an exploitable finding (FDAW-218; the backend's PatchDisposition and AssessmentLabels), in enum order. */
export const PATCH_DISPOSITION_OPTIONS = [
    { label: 'No update needed', value: 'NOT_NEEDED' },
    { label: 'Regular update cycle', value: 'REGULAR_CYCLE' },
    { label: 'Out-of-cycle update, as soon as possible', value: 'OUT_OF_CYCLE' }
]

/** The note under a locked update plan: the backend's AssessmentFields.UPDATE_PLAN_OUT_OF_CYCLE, word for word. */
export const UPDATE_PLAN_LOCKED_NOTE = 'An uncontrolled residual risk needs an out-of-cycle update.'

/** The note under the update plan when No update needed is chosen. */
export const UPDATE_PLAN_NOT_NEEDED_NOTE = 'Say why in the rationale.'

/** The longest residual risk rationale the backend accepts (AssessmentFields.MAX_RESIDUAL_RISK_RATIONALE_LENGTH). */
export const MAX_RESIDUAL_RISK_RATIONALE_LENGTH = 2048

/** The longest risk file reference the backend accepts (AssessmentFields.MAX_RISK_FILE_REFERENCE_LENGTH). */
export const MAX_RISK_FILE_REFERENCE_LENGTH = 512

/** The server's FindingType (FDAW-150 3.1): one source for the Finding Analysis filter and the printed label. */
export const FINDING_TYPE_OPTIONS = [
    { label: 'Vulnerability', value: 'VULNERABILITY' },
    { label: 'Violation', value: 'VIOLATION' },
    { label: 'Weakness', value: 'WEAKNESS' }
]

/** The server's LocationType (FDAW-150 3.1). */
export const LOCATION_TYPE_OPTIONS = [
    { label: 'Package URL', value: 'PURL' },
    { label: 'Code location', value: 'CODE_POINT' }
]
