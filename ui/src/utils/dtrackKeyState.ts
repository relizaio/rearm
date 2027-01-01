/**
 * FDAW-511: what the Dependency-Track card and the Synchronize answer show about the organization's API key.
 * The backend's dependencyTrackKeyState query answers the refusal of that key ReARM stored from one of its calls and has
 * not cleared (a stored 401 by any accepted call, a stored 403 by a success of the same call), with a message it builds;
 * null when no integration is configured or the backend predates the query.
 */
/** FDAW-543: the call Dependency-Track refused, as the backend's DependencyTrackKeyCall enum sends it. */
export type DependencyTrackKeyCall = 'KEY_CHECK' | 'SUBMIT' | 'INGEST' | 'FINDINGS_RESYNC'

export interface DtrackKeyState {
    rejected: boolean
    httpStatus: number | null
    rejectedAt: string | null
    /** the call that met the refusal; shown only inside the server's message */
    during: DependencyTrackKeyCall | null
    message: string | null
    /** FDAW-526: the same refusal worded for a release page (who fixes it and where); null when not rejected */
    scanMessage?: string | null
}

/** FDAW-583: the label of a scan blocked by a stored key refusal (release badges and artifact pills). */
export const SCAN_BLOCKED_LABEL = 'Scan blocked'

/**
 * FDAW-526: what a release page says about a stored refusal (the Explain scan status panel, the Scan blocked
 * pills): the release-page sentence, else the card's, else a fixed line; null when no refusal is stored.
 */
export function scanBlockedText (state: DtrackKeyState | null | undefined): string | null {
    if (state?.rejected) {
        return state.scanMessage || state.message || 'Dependency-Track refused the organization\'s API key.'
    }
    return null
}

export interface DtrackCardStatus {
    label: string
    pillClass: string
    dotClass: string
    reason: string | null
}

/** The card's pill and the instance row's dot: Key refused (danger) while a refusal is stored, else Active. */
export function dtrackCardStatus (state: DtrackKeyState | null): DtrackCardStatus {
    if (state?.rejected) {
        return { label: 'Key refused', pillClass: 'pill-danger', dotClass: 'err', reason: state.message }
    }
    return { label: 'Active', pillClass: 'pill-success', dotClass: 'ok', reason: null }
}

/**
 * The answer to a Synchronize the backend accepted (it checked the key first). A refusal still stored then is a
 * 403 met by another call (submit, ingest or findings resync): the key reads, but that call stays refused.
 */
export function syncAnswer (state: DtrackKeyState | null): { type: 'success' | 'warning'; text: string } {
    if (state?.rejected) {
        return { type: 'warning', text: 'Key accepted for reading; synchronization started. ' + (state.message ?? '') }
    }
    return {
        type: 'success',
        text: 'Key accepted. Synchronization started; results appear as Dependency-Track finishes its analysis.'
    }
}
