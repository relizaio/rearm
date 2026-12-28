import gql from 'graphql-tag'
import { formatInstant } from './artifactScanStatus'
import { isDriftRejected, isSchemaDriftError, markDriftRejected } from './graphqlDriftFallback'

// What the release page says while ReARM has not processed the SBOMs of a release: the tag beside the lifecycle and the
// answer to Reconcile. The server sends a state, a reason and times; the words are here. A backend that does not have the
// two fields yet refuses their document, so it is sent on its own.

export type SbomReconcileState = 'NONE' | 'PENDING' | 'NOT_PROCESSED' | 'NOT_PROCESSED_OUTSIDE_SCAN'
export type SbomReconcileFailureReason = 'NOT_STORED' | 'NOT_READ' | 'OTHER'

/** Release.sbomReconcileFailure; null unless the last try of the server failed. */
export interface SbomReconcileFailure {
    /** null for a try that an earlier version of the server recorded; a newer server can have more reasons */
    reason: SbomReconcileFailureReason | string | null
    /** whether the release does not count as scanned because of it */
    holdsScan: boolean
    /** the SBOMs that could not be processed, as far as the server names them */
    artifacts: string[]
    nextAttempt: string | null
}

export const RELEASE_SBOM_RECONCILE_QUERY = gql`
    query releaseSbomReconcile($releaseID: ID!, $orgID: ID) {
        release(releaseUuid: $releaseID, orgUuid: $orgID) {
            uuid
            sbomReconcileState
            sbomReconcileFailure { reason holdsScan artifacts nextAttempt }
        }
    }`

/**
 * The release with its reconcile state. It is asked for only while the reconcile is pending, since there is no failure
 * otherwise. When it cannot be read, the release is answered as it is, and the page says what it says without it.
 */
export async function withSbomReconcileStatus<T> (client: { query: Function }, release: T, org: string | undefined): Promise<T> {
    if (!(release as any)?.sbomReconcilePending || isDriftRejected(RELEASE_SBOM_RECONCILE_QUERY)) return release
    try {
        const resp = await client.query({
            query: RELEASE_SBOM_RECONCILE_QUERY,
            variables: { releaseID: (release as any).uuid, orgID: org },
            fetchPolicy: 'no-cache'
        })
        const { sbomReconcileState, sbomReconcileFailure } = resp.data.release
        return { ...release, sbomReconcileState, sbomReconcileFailure }
    } catch (err) {
        if (isSchemaDriftError(err)) markDriftRejected(RELEASE_SBOM_RECONCILE_QUERY)
        else console.error('Could not read why the SBOMs of the release are not processed', err)
        return release
    }
}

function failureOf (release: any): SbomReconcileFailure | null {
    return release?.sbomReconcilePending ? release.sbomReconcileFailure ?? null : null
}

/** Whether the release does not count as scanned because ReARM could not process its SBOMs, whatever its artifacts say. */
export function sbomFailureHoldsScan (release: any): boolean {
    return !!failureOf(release)?.holdsScan
}

/** Whether the last try could not process this SBOM. */
export function isSbomNotProcessed (release: any, artifactUuid: string): boolean {
    return !!failureOf(release)?.artifacts?.includes(artifactUuid)
}

/** Whether the tries failed so often that the page says "not processed". A state this UI does not know reads as pending. */
export function hasStoppedWaiting (release: any): boolean {
    return !!release?.sbomReconcilePending
        && ['NOT_PROCESSED', 'NOT_PROCESSED_OUTSIDE_SCAN'].includes(release.sbomReconcileState)
}

/** Milliseconds until the server tries again by itself; 0 when that is due, or not known. */
export function msUntilNextTry (release: any, nowMs: number): number {
    const at = Date.parse(failureOf(release)?.nextAttempt ?? '')
    return at > nowMs ? at - nowMs : 0
}

const ASK_ADMINISTRATOR = 'ask an administrator of this ReARM installation'

const REASON_TEXT: Record<SbomReconcileFailureReason, { sentence: string, advice: string, adviceWhenDue: string }> = {
    NOT_STORED: {
        sentence: 'ReARM could not store the components of an SBOM of this release.',
        advice: 'The same file is likely to fail again. Upload a corrected SBOM as a new version of the artifact, or '
            + `${ASK_ADMINISTRATOR}, who finds the cause in the server log.`,
        adviceWhenDue: 'A new try is due within the next minutes. The same file is likely to fail again. Upload a corrected SBOM '
            + `as a new version of the artifact, or ${ASK_ADMINISTRATOR}, who finds the cause in the server log.`
    },
    NOT_READ: {
        sentence: 'ReARM could not read an SBOM of this release from its document store.',
        advice: 'This can be a passing fault of the installation: ReARM tries again every hour. If other releases say the same, '
            + `${ASK_ADMINISTRATOR}. If only this one does, upload the SBOM again.`,
        adviceWhenDue: 'This can be a passing fault of the installation. A new try is due within the next minutes. If other '
            + `releases say the same, ${ASK_ADMINISTRATOR}. If only this one does, upload the SBOM again.`
    },
    OTHER: {
        sentence: 'ReARM could not process the SBOMs of this release.',
        advice: `ReARM tries again every hour. If this stays, ${ASK_ADMINISTRATOR}.`,
        adviceWhenDue: `A new try is due within the next minutes. If this stays, ${ASK_ADMINISTRATOR}.`
    }
}

const OUTSIDE_SCAN_SENTENCES = 'ReARM could not process an SBOM on an inbound deliverable of this release. The component list of '
    + 'this release can be incomplete. The vulnerability scan of this release does not read this SBOM.'

const MAX_NAMES = 20

/** "SBOM: " and the names of the SBOMs the server names, as far as the page holds them; empty without one. */
function namesText (failure: SbomReconcileFailure | null, artifacts: any[]): string {
    const names = [...new Set(failure?.artifacts ?? [])]
        .map(uuid => artifacts.find(a => a.uuid === uuid))
        .filter(a => !!a)
        .map(a => a.displayIdentifier || a.uuid)
    return names.length ? `SBOM: ${names.slice(0, MAX_NAMES).join(', ')}.` : ''
}

export interface SbomReconcileTag { label: string, type: 'warning' | 'error', title: string }

/**
 * The tag of the release page; null when nothing is pending.
 * @param artifacts the artifacts the page holds, for the names
 * @param canReconcile whether the person has the Reconcile button on this page
 */
export function sbomReconcileTag (release: any, artifacts: any[], canReconcile: boolean, nowMs: number): SbomReconcileTag | null {
    if (!release?.sbomReconcilePending) return null
    const failure = failureOf(release)
    const names = namesText(failure, artifacts)
    if (hasStoppedWaiting(release)) {
        const outsideScan = release.sbomReconcileState === 'NOT_PROCESSED_OUTSIDE_SCAN'
        const text = REASON_TEXT[failure?.reason as SbomReconcileFailureReason] ?? REASON_TEXT.OTHER
        return {
            label: 'SBOM not processed',
            type: outsideScan ? 'warning' : 'error',
            title: [
                outsideScan ? OUTSIDE_SCAN_SENTENCES : text.sentence,
                msUntilNextTry(release, nowMs) ? text.advice : text.adviceWhenDue,
                canReconcile ? 'Reconcile under SBOM Components tries again now.' : '',
                names
            ].filter(s => s).join(' ')
        }
    }
    return {
        label: 'SBOM reconcile pending',
        type: 'warning',
        title: failure
            ? [
                'ReARM could not process the SBOMs of this release yet and tries again by itself.',
                names,
                msUntilNextTry(release, nowMs) ? `Next try: ${formatInstant(failure.nextAttempt)}.` : ''
            ].filter(s => s).join(' ')
            : 'SBOM components are scheduled for reconciliation; the every-minute scheduler will rebuild the inventory.'
    }
}

/** What the page says when Reconcile answered that an SBOM was left out. A release that was not waiting has no tag then. */
export function reconcileLeftOutText (release: any): string {
    return 'ReARM could still not process an SBOM of this release.' + (failureOf(release) ? ' The tag on the release says more.' : '')
}
