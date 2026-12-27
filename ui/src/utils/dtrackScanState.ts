/** Where an artifact stands with Dependency-Track: DependencyTrackMetrics.scanState, set on an artifact's metrics only. */
export type DtrackScanState = 'NOT_SUBMITTED' | 'SUBMITTED' | 'SCANNED' | 'SCAN_INCOMPLETE' | 'NOT_SCANNABLE' | 'SUBMISSION_FAILED' | 'FETCH_FAILED'

/** The scan state of an artifact; an artifact without metrics was never submitted. */
export function dtrackScanStateOf (artifact: any): DtrackScanState {
    return artifact?.metrics?.scanState ?? 'NOT_SUBMITTED'
}

/**
 * The Dependency-Track project of an artifact that was submitted on its own, or null. Never derived from
 * dependencyTrackFullUri: that is a link to a Dependency-Track frontend, which need not exist.
 */
export function dtrackProjectOf (artifact: any): string | null {
    return artifact?.metrics?.dependencyTrackProject ?? null
}

/** The distinct Dependency-Track projects of the artifacts, in order. */
export function dtrackProjectUuidsOf (artifacts: any[]): string[] {
    return [...new Set(artifacts.map(dtrackProjectOf).filter((p): p is string => !!p))]
}
