import gql from 'graphql-tag'
import { formatInstant } from './artifactScanStatus'
import { dtrackScanStateOf } from './dtrackScanState'
import { isSchemaDriftError, sendOrWithoutAdditiveFields } from './graphqlDriftFallback'

// Scans that are not complete because ReARM does not read the findings of some packages: the marker of an SBOM with its
// reason, and the batches of packages that are at rest, for the administrators of the organization. A backend that does
// not have them yet refuses the documents of this file, so each is sent on its own and never as a part of another one.

/** Why a batch of packages is at rest. A newer backend can have more reasons: every text here has a default for them. */
export type BatchRestReason = 'INGEST_ABORTED' | 'PASS_ABORTED' | 'INGEST_FAILED' | 'RUN_NOT_COMPLETED' | 'RUN_NOT_ENDED'
/**
 * Why the scan of an SBOM is incomplete: one of its batches rests, it would get too many vulnerabilities, or packages of it
 * wait for their first scan because the scanner was still loading its data.
 */
export type IncompleteScanReason = BatchRestReason | 'SOURCE_FINDINGS_OVER_MAXIMUM' | 'DATA_NOT_LOADED'

/** DependencyTrackMetrics.scanIncomplete of an artifact. */
export interface ArtifactScanIncomplete {
    reason: IncompleteScanReason | string
    /** when this was found */
    at: string
    /** how many packages of the SBOM are concerned */
    components: number
}

const READ_AGAIN_BY_ADMINISTRATOR = 'They are read again when an administrator of the organization synchronizes '
    + 'Dependency-Track on the Integrations page.'

const ONE_PACKAGE = '1 package'
const packagesText = (n: number) => n === 1 ? ONE_PACKAGE : `${n} packages`

const themOf = (packages: string) => packages === ONE_PACKAGE ? 'it' : 'them'
const RESTART_ENDS_IT = 'If it does not finish, ask the administrator of Dependency-Track; a restart ends it.'

const MARKER_REASON_TEXT: Record<IncompleteScanReason, (packages: string) => string> = {
    INGEST_ABORTED: packages => `ReARM does not have the scan results of ${packages}, because the backend stopped twice while it `
        + `read them. ${READ_AGAIN_BY_ADMINISTRATOR}`,
    PASS_ABORTED: packages => `ReARM does not have the scan results of ${packages}, because the backend stopped twice while it `
        + `processed them. ${READ_AGAIN_BY_ADMINISTRATOR}`,
    INGEST_FAILED: packages => `ReARM does not have the scan results of ${packages}, because reading them failed ten times in a `
        + 'row. It tries again once an hour.',
    RUN_NOT_COMPLETED: packages => `ReARM does not have the scan results of ${packages}, because Dependency-Track does not finish `
        + `processing ${themOf(packages)}. ${packages === ONE_PACKAGE ? 'It is' : 'They are'} tried again every hour.`,
    RUN_NOT_ENDED: packages => `ReARM does not have the scan results of ${packages}, because Dependency-Track has been processing `
        + `${themOf(packages)} for more than a day. Nothing more is sent until it has finished. ${RESTART_ENDS_IT}`,
    // no batch rests for this one, so the text does not lead to the Integrations page
    SOURCE_FINDINGS_OVER_MAXIMUM: () => 'One SBOM gets at most 100,000 vulnerabilities through source packages. When it would get '
        + 'more, ReARM writes no new result for this SBOM, also not for vulnerabilities found under a package\'s own name. Updating '
        + 'the packages of the image usually brings it below the number; otherwise upload separate SBOMs for its parts.',
    DATA_NOT_LOADED: packages => 'The scanner had not finished loading its vulnerability data, license policy or package rules when it '
        + `analysed ${packages}. ${packages === ONE_PACKAGE ? 'It is' : 'They are'} analysed again when loading has ended, and what is `
        + 'found is shown then. If this lasts longer than a day, ask the administrator of this ReARM installation.'
}

function markerReasonText (reason: string, packages: string): string {
    return MARKER_REASON_TEXT[reason as IncompleteScanReason]?.(packages)
        ?? `ReARM does not have a complete scan result, for a reason this page does not describe (${reason}).`
}

const FINDINGS_KEPT = 'Findings may be missing; those found before are kept.'

export const SCAN_PENDING = 'Scan pending'
export const SCAN_INCOMPLETE = 'Scan incomplete'
/** The word for an incomplete scan: one that only waits for the scanner's data is pending. Without a reason it is incomplete. */
export function scanIncompleteLabel (marker?: ArtifactScanIncomplete | null): string {
    return marker?.reason === 'DATA_NOT_LOADED' ? SCAN_PENDING : SCAN_INCOMPLETE
}

/** Why a scan is pending, for one that waits for the scanner's data; null for any other. */
export function scanPendingReason (marker?: ArtifactScanIncomplete | null): string | null {
    return marker?.reason === 'DATA_NOT_LOADED' ? markerReasonText(marker.reason, packagesText(marker.components)) : null
}

/** What a pill, a badge or a facts line says about an incomplete scan; without the marker when its reason is not known. */
export function scanIncompleteTitle (marker?: ArtifactScanIncomplete | null): string {
    if (!marker) return `Scan incomplete: ReARM does not have a complete scan result. ${FINDINGS_KEPT}`
    const found = formatInstant(marker.at)
    return `${scanIncompleteLabel(marker)}: ${markerReasonText(marker.reason, packagesText(marker.components))} ${FINDINGS_KEPT}`
        + (found ? ` Noted ${found}.` : '')
}

/**
 * The badge of a release with an incomplete scan; null without one. The title is the one SBOM's text, or how many SBOMs are
 * incomplete and each reason once. The release is pending only when every one of them is.
 */
export function scanIncompleteBadge (artifacts: any[]): { label: string, title: string } | null {
    const incomplete = artifacts.filter(a => dtrackScanStateOf(a) === 'SCAN_INCOMPLETE')
    if (!incomplete.length) return null
    const label = incomplete.every(a => scanIncompleteLabel(a.metrics.scanIncomplete) === SCAN_PENDING) ? SCAN_PENDING : SCAN_INCOMPLETE
    return { label, title: releaseTitle(label, incomplete) }
}

function releaseTitle (label: string, incomplete: any[]): string {
    const markers: ArtifactScanIncomplete[] = incomplete.map(a => a.metrics.scanIncomplete).filter(m => !!m)
    if (incomplete.length < 2 || !markers.length) return scanIncompleteTitle(markers[0])
    const reasons = [...new Set(markers.map(m => m.reason))].map(r => markerReasonText(r, 'some packages'))
    return `${label} for ${incomplete.length} SBOMs. ${reasons.join(' ')} ${FINDINGS_KEPT}`
}

const MARKED_ARTIFACTS = 'artifactDetails { uuid metrics { scanIncomplete { reason at components } } }'
const MARKED_ARTIFACTS_OF_RELEASE = `
    uuid
    ${MARKED_ARTIFACTS}
    sourceCodeEntryDetails { uuid ${MARKED_ARTIFACTS} }
    variantDetails { uuid outboundDeliverableDetails { uuid ${MARKED_ARTIFACTS} } }
`

export const RELEASE_INCOMPLETE_SCANS_QUERY = gql`
    query releaseIncompleteScans($releaseID: ID!, $orgID: ID) {
        release(releaseUuid: $releaseID, orgUuid: $orgID) { ${MARKED_ARTIFACTS_OF_RELEASE} }
    }`

/** For a product: also the releases it pins, and theirs. */
export const PRODUCT_INCOMPLETE_SCANS_QUERY = gql`
    query productIncompleteScans($releaseID: ID!, $orgID: ID) {
        release(releaseUuid: $releaseID, orgUuid: $orgID) {
            ${MARKED_ARTIFACTS_OF_RELEASE}
            parentReleases {
                releaseDetails {
                    ${MARKED_ARTIFACTS_OF_RELEASE}
                    parentReleases { releaseDetails { ${MARKED_ARTIFACTS_OF_RELEASE} } }
                }
            }
        }
    }`

/** Calls visit for each object in a served answer, at any depth. */
function walk (node: any, visit: (o: any) => void): void {
    if (Array.isArray(node)) node.forEach(n => walk(n, visit))
    else if (node && typeof node === 'object') {
        visit(node)
        Object.values(node).forEach(n => walk(n, visit))
    }
}

/** The answer with the markers at its incomplete artifacts. Changes nothing in place: an answer may be frozen. */
function withMarkers (node: any, markers: Map<string, ArtifactScanIncomplete>): any {
    if (Array.isArray(node)) return node.map(n => withMarkers(n, markers))
    if (!node || typeof node !== 'object') return node
    const copy = Object.fromEntries(Object.entries(node).map(([k, v]) => [k, withMarkers(v, markers)]))
    const marker = dtrackScanStateOf(copy) === 'SCAN_INCOMPLETE' ? markers.get(copy.uuid) : undefined
    if (marker) copy.metrics = { ...copy.metrics, scanIncomplete: marker }
    return copy
}

/**
 * The release with the reasons of its incomplete scans. They are asked for only when an artifact of it says SCAN_INCOMPLETE,
 * so a backend without them is not asked. When they cannot be read, the release is answered as it is.
 */
export async function withIncompleteScanReasons<T> (client: { query: Function }, release: T, org: string | undefined, product: boolean): Promise<T> {
    let incomplete = false
    walk(release, o => { incomplete ||= dtrackScanStateOf(o) === 'SCAN_INCOMPLETE' })
    if (!incomplete) return release
    try {
        const resp = await client.query({
            query: product ? PRODUCT_INCOMPLETE_SCANS_QUERY : RELEASE_INCOMPLETE_SCANS_QUERY,
            variables: { releaseID: (release as any).uuid, orgID: org },
            fetchPolicy: 'no-cache'
        })
        const markers = new Map<string, ArtifactScanIncomplete>()
        walk(resp.data?.release, o => { if (o.metrics?.scanIncomplete) markers.set(o.uuid, o.metrics.scanIncomplete) })
        return markers.size ? withMarkers(release, markers) : release
    } catch (err) {
        console.error('Could not read why scans are incomplete', err)
        return release
    }
}

/** A batch of packages whose findings ReARM does not read, as dependencyTrackBucketsAtRest lists it. */
export interface BatchAtRest {
    bucketIndex: number
    reason: BatchRestReason | string
    since: string
    /** when a read last left it at rest, or when Dependency-Track was last asked about it for RUN_NOT_ENDED; null when neither was since */
    lastChecked: string | null
    /** when ReARM tries it again by itself, or asks about it for RUN_NOT_ENDED; null when it does not */
    nextAttempt: string | null
    /** how many packages are in it */
    components: number
    /** how many of them are not sent, or not in full; not there from a backend that does not say it */
    componentsNotSent?: number
}

export const BATCHES_AT_REST_QUERY = gql`
    query dependencyTrackBucketsAtRest($org: ID!) {
        dependencyTrackBucketsAtRest(org: $org) {
            bucketIndex reason since lastChecked nextAttempt components
            componentsNotSent #additive-field
        }
    }`

/** The batches at rest of the organization; undefined from a backend that does not list them yet. */
export async function loadBatchesAtRest (client: { query: Function }, org: string): Promise<BatchAtRest[] | undefined> {
    try {
        const resp: any = await sendOrWithoutAdditiveFields(BATCHES_AT_REST_QUERY, query =>
            client.query({ query, variables: { org }, fetchPolicy: 'no-cache' }))
        return resp.data.dependencyTrackBucketsAtRest
    } catch (err) {
        if (isSchemaDriftError(err)) return undefined
        throw err
    }
}

export const BATCHES_LOAD_ERROR = 'It could not be read whether batches of packages are at rest.'

/** Whether a batch rests because the backend stopped while it processed it; ReARM does not try such a batch again by itself. */
export function isRestAfterStop (b: BatchAtRest): boolean {
    return b.reason === 'INGEST_ABORTED' || b.reason === 'PASS_ABORTED'
}

export interface BatchGroup { reason: string, title: string, action: string, batches: BatchAtRest[] }

const SYNCHRONIZE = '"Synchronize D-Track Projects"'
const AFTER_STOP_ACTION = 'ReARM does not try again by itself. The usual cause is too little memory for the backend. Have the '
    + `administrator of this ReARM installation give it more, then use ${SYNCHRONIZE}.`

const GROUP_TEXT: Record<BatchRestReason, { title: string, action: string }> = {
    INGEST_ABORTED: { title: 'The backend stopped twice while it read these batches', action: AFTER_STOP_ACTION },
    PASS_ABORTED: { title: 'The backend stopped twice while it processed the findings of these batches', action: AFTER_STOP_ACTION },
    INGEST_FAILED: {
        title: 'Reading these batches failed ten times in a row',
        action: `ReARM tries again once an hour; ${SYNCHRONIZE} tries now. When a read takes too long, the backend log names the `
            + 'setting for the time that ended it, which the administrator of this ReARM installation can raise.'
    },
    RUN_NOT_COMPLETED: {
        title: 'Dependency-Track does not finish processing these batches',
        action: `ReARM sends each of them again every hour; ${SYNCHRONIZE} does it now. If this lasts, the log of Dependency-Track `
            + 'can say why.'
    },
    RUN_NOT_ENDED: {
        title: 'Dependency-Track has been processing these batches for more than a day',
        action: 'Nothing more of them is sent until it has finished. ReARM asks once an hour whether it has; '
            + `${SYNCHRONIZE} asks now. ${RESTART_ENDS_IT}`
    }
}

/** What an administrator has to know before a corrected SBOM is uploaded for a batch that rests after a stop. */
export const CORRECTED_SBOM_NOTE = 'Uploading a corrected SBOM does not bring such a batch back, because a package stays in its '
    + 'batch. More memory for the backend and then Synchronize does. Synchronize reads what was uploaded last; if packages have '
    + 'left the batch since, a forced re-upload is needed to send the change.'

/** The batches by reason, in the order of the reasons; those that this UI does not know come last. */
export function batchGroups (batches: BatchAtRest[]): BatchGroup[] {
    const known = Object.keys(GROUP_TEXT)
    const reasons = [...new Set([...known, ...batches.map(b => b.reason)])]
    return reasons
        .map(reason => ({
            reason,
            ...(GROUP_TEXT[reason as BatchRestReason] ?? {
                title: `At rest for a reason this page does not describe (${reason})`,
                action: 'The backend log names these batches and says more.'
            }),
            batches: batches.filter(b => b.reason === reason)
        }))
        .filter(g => g.batches.length)
}

/** One batch in words. Its number is the one the backend log names. */
export function batchText (b: BatchAtRest): string {
    // nothing is sent for RUN_NOT_ENDED: ReARM only asks Dependency-Track whether it has finished
    const [last, next] = b.reason === 'RUN_NOT_ENDED' ? ['last asked', 'asked again'] : ['last tried', 'next try']
    return `Batch ${b.bucketIndex}: ${packagesText(b.components)}, at rest since ${formatInstant(b.since)}`
        + (b.lastChecked ? `, ${last} ${formatInstant(b.lastChecked)}` : '')
        + (b.nextAttempt ? `, ${next} ${formatInstant(b.nextAttempt)}` : '')
        + (b.componentsNotSent ? `; ${b.componentsNotSent} of them ${b.componentsNotSent === 1 ? 'is' : 'are'} not sent, or not in full` : '')
}

const FORCE_REUPLOAD_QUESTION = 'Force re-upload ALL synthetic data to Dependency-Track? This re-submits every project and triggers '
    + 'a full re-analysis — heavier than a sync. Use for recovery only.'

/** The question before a forced re-upload; undefined batches are not known. */
export function forceReuploadQuestion (batches: BatchAtRest[] | undefined): string {
    const n = (batches ?? []).filter(isRestAfterStop).length
    if (!n) return FORCE_REUPLOAD_QUESTION
    return FORCE_REUPLOAD_QUESTION + '\n\n' + (n === 1
        ? '1 batch is at rest because the backend stopped while it processed it. A forced re-upload tries it again, and it can stop '
            + 'the backend once more.'
        : `${n} batches are at rest because the backend stopped while it processed them. A forced re-upload tries each of them `
            + 'again, and each can stop the backend once more.')
        + ' Use Synchronize first.'
}
