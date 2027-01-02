import { describe, it, expect, vi } from 'vitest'

// releaseScanStatus imports the graphql client (for the org-integration
// lookup), which transitively boots keycloak against window at module load —
// mock it out; these tests only exercise the pure status logic.
vi.mock('./graphql', () => ({ default: { query: vi.fn() } }))

import {
    collectArtifactsForStatus, getReleaseScanStatus, isScanNotApplicable, showsScanBadge,
    hasCompleteScanInputs, releaseBomScanState, scanBadgeBackground, ownNotScannableNote, NOT_SCANNABLE_GREY,
    ownFileNotScanned, dtrackPillOf, hasPendingStatuses, notProcessedPillOf
} from './releaseScanStatus'
import { notScannableTitle, notScannableReleaseTitle, reasonLabel } from './artifactScanStatus'
import { BOM_SCAN_STATES } from './celConditionBuilder'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

/** A minimal unscanned BOM artifact — the shape isBomDtrackPending flags. */
function pendingBom (componentUuid?: string) {
    return { type: 'BOM', componentUuid, metrics: { scanState: 'NOT_SUBMITTED' } }
}
function scannedBom (componentUuid?: string) {
    return { type: 'BOM', componentUuid, metrics: { scanState: 'SCANNED', firstScanned: '2026-07-12T21:52:12Z' } }
}

const OWN_COMPONENT = 'aaaaaaaa-0000-0000-0000-000000000001'
const OTHER_COMPONENT = 'bbbbbbbb-0000-0000-0000-000000000002'

function releaseWithSceArts (arts: any[], componentUuid: string | null = OWN_COMPONENT) {
    return {
        componentDetails: componentUuid ? { uuid: componentUuid } : undefined,
        metrics: { firstScanned: '2026-07-12T22:00:00Z' },
        sourceCodeEntryDetails: { artifactDetails: arts },
        variantDetails: []
    }
}

describe('collectArtifactsForStatus SCE component scoping', () => {
    it('excludes another component\'s SCE artifacts', () => {
        const release = releaseWithSceArts([pendingBom(OTHER_COMPONENT), scannedBom(OWN_COMPONENT)])
        const collected = collectArtifactsForStatus(release)
        expect(collected).toHaveLength(1)
        expect(collected[0].componentUuid).toBe(OWN_COMPONENT)
    })

    it('keeps commit-scoped signature artifacts from any component', () => {
        const release = releaseWithSceArts([
            { type: 'SIGNATURE', componentUuid: OTHER_COMPONENT },
            { type: 'SIGNED_PAYLOAD', componentUuid: OTHER_COMPONENT }
        ])
        expect(collectArtifactsForStatus(release)).toHaveLength(2)
    })

    it('keeps artifacts with no component attribution (commit-scoped convention)', () => {
        const release = releaseWithSceArts([pendingBom(undefined)])
        expect(collectArtifactsForStatus(release)).toHaveLength(1)
    })

    it('falls back to including everything when the release lacks component fields', () => {
        const release = releaseWithSceArts([pendingBom(OTHER_COMPONENT)], null)
        expect(collectArtifactsForStatus(release)).toHaveLength(1)
    })
})

describe('getReleaseScanStatus with shared-SCE artifacts', () => {
    it('does not report DTrack pending for another component\'s unscanned BOM', () => {
        // The 2026-07-12 prod shape: this release's own BOMs are scanned, but a
        // sibling component's fs-BOM on the shared commit never was. The badge
        // must not pin on an artifact the artifact table does not display.
        const release = releaseWithSceArts([scannedBom(OWN_COMPONENT), pendingBom(OTHER_COMPONENT)])
        expect(getReleaseScanStatus(release, true).kind).toBe('ready')
    })

    it('still reports DTrack pending for this component\'s own unscanned BOM', () => {
        const release = releaseWithSceArts([pendingBom(OWN_COMPONENT)])
        expect(getReleaseScanStatus(release, true).kind).toBe('dtrack-pending')
    })
})

describe('a board document is never scanned (RD4-11)', () => {
    const unscanned = { lifecycle: 'DRAFT', metrics: null, artifactDetails: [pendingBom()] }

    it('reports not-applicable for a BOARD_DOCUMENT component, whatever its metrics say', () => {
        const release = { ...unscanned, componentDetails: { uuid: OWN_COMPONENT, kind: 'BOARD_DOCUMENT' } }
        expect(isScanNotApplicable(release)).toBe(true)
        expect(getReleaseScanStatus(release, true).kind).toBe('not-applicable')
        expect(getReleaseScanStatus(release, false).kind).toBe('not-applicable')
    })

    it('reports not-applicable when the backend serves NOT_APPLICABLE (a legacy GENERIC document component)', () => {
        const release = { lifecycle: 'ASSEMBLED', componentDetails: { kind: 'GENERIC' },
            metrics: { dtrackFetchStatus: 'NOT_APPLICABLE', firstScanned: null } }
        expect(isScanNotApplicable(release)).toBe(true)
        expect(getReleaseScanStatus(release, true).kind).toBe('not-applicable')
    })

    it('leaves a software release as it was: pending until scanned, then ready', () => {
        const pending = { ...unscanned, componentDetails: { uuid: OWN_COMPONENT, kind: 'GENERIC' } }
        expect(isScanNotApplicable(pending)).toBe(false)
        expect(getReleaseScanStatus(pending, true).kind).toBe('dtrack-pending')
        expect(getReleaseScanStatus({ ...pending, artifactDetails: [], metrics: {} }, false).kind).toBe('scan-pending')
        const ready = { componentDetails: { kind: 'HELM' }, metrics: { firstScanned: '2026-09-29T00:00:00Z' } }
        expect(getReleaseScanStatus(ready, true).kind).toBe('ready')
    })

    it('draws a badge for pending and rejected states only', () => {
        expect(showsScanBadge({ kind: 'not-applicable', label: '', title: '' })).toBe(false)
        expect(showsScanBadge({ kind: 'ready', label: '', title: '' })).toBe(false)
        for (const kind of ['scan-pending', 'dtrack-pending', 'enrichment-pending', 'rejected', 'not-scannable'] as const) {
            expect(showsScanBadge({ kind, label: '', title: '' })).toBe(true)
        }
    })
})

// --- TPF-308: a release of a DOCUMENT component. R1: whether it is scanned at all is the server's answer.
// R2: its own BOM files are never submitted, so nothing waits on them. ---

/** A DOCUMENT release that pins nothing, as the server serves it; the BOM is there so that no pending stage answers. */
function documentRelease (kind = 'DOCUMENT', metrics: any = { dtrackFetchStatus: 'NOT_APPLICABLE', firstScanned: null }, enrichmentStatus = 'PENDING') {
    return { componentDetails: { type: 'COMPONENT', kind }, metrics, artifactDetails: [{ type: 'BOM', enrichmentStatus, metrics: {} }] }
}
const NOT_COMPUTED = { dtrackFetchStatus: null, firstScanned: null }
const COMPUTED = { firstScanned: '2026-12-01T00:00:00Z', lastScanned: '2026-12-01T00:00:00Z', critical: 2 }

describe('a release of a DOCUMENT component (TPF-308)', () => {
    // T-2610
    it('is not applicable when the server says so, before any pending stage', () => {
        expect(getReleaseScanStatus(documentRelease(), true).kind).toBe('not-applicable')
    })
    // T-2611
    it('that pins and is not computed yet is scan-pending, not not-applicable and not dtrack-pending', () => {
        expect(isScanNotApplicable(documentRelease('DOCUMENT', NOT_COMPUTED, 'COMPLETED'))).toBe(false)
        expect(getReleaseScanStatus(documentRelease('DOCUMENT', NOT_COMPUTED, 'COMPLETED'), true).kind).toBe('scan-pending')
        // control: the same fixture of a software component reaches the dtrack-pending stage
        expect(getReleaseScanStatus(documentRelease('GENERIC', NOT_COMPUTED, 'COMPLETED'), true).kind).toBe('dtrack-pending')
    })
    // T-2612
    it('that pins and is computed is ready, whatever its own BOM file says', () => {
        expect(getReleaseScanStatus(documentRelease('DOCUMENT', COMPUTED, 'COMPLETED'), true).kind).toBe('ready')
        expect(getReleaseScanStatus(documentRelease('GENERIC', COMPUTED, 'COMPLETED'), true).kind).toBe('dtrack-pending')
    })
    // T-2613
    it('shows the enrichment of its own file as served', () => {
        expect(getReleaseScanStatus(documentRelease('DOCUMENT', NOT_COMPUTED, 'PENDING'), true).kind).toBe('enrichment-pending')
    })
})

describe('ownFileNotScanned (TPF-308, R2 for one file)', () => {
    const NO_FACTS = [
        { type: 'BOM' },
        { type: 'BOM', metrics: {} },
        { type: 'BOM', enrichmentStatus: 'PENDING', metrics: { scanState: 'NOT_SUBMITTED', firstScanned: null, lastScanned: null } }
    ]
    // T-2619
    it('marks a BOM without any scan fact of a component that holds documents', () => {
        for (const a of NO_FACTS) {
            expect(ownFileNotScanned(a, { kind: 'DOCUMENT' })).toBe(true)
            expect(ownFileNotScanned(a, { kind: 'BOARD_DOCUMENT' })).toBe(true)
        }
    })
    it('marks nothing of another component: the kind decides', () => {
        for (const a of NO_FACTS) {
            expect(ownFileNotScanned(a, { kind: 'GENERIC' })).toBe(false)
            expect(ownFileNotScanned(a, { kind: 'HELM' })).toBe(false)
            expect(ownFileNotScanned(a, {})).toBe(false)
            expect(ownFileNotScanned(a, null)).toBe(false)
        }
    })
    it('marks no file of another type and no missing file', () => {
        expect(ownFileNotScanned({ type: 'ATTESTATION', metrics: {} }, { kind: 'DOCUMENT' })).toBe(false)
        expect(ownFileNotScanned(null, { kind: 'DOCUMENT' })).toBe(false)
    })
    it('keeps the server\'s statement for a file another release had scanned: each scan fact alone unmarks it', () => {
        const facts: any[] = [
            { scanState: 'SCANNED' },
            { scanState: 'SUBMITTED' },
            { scanState: 'SUBMISSION_FAILED' },
            { scanState: 'NOT_SCANNABLE' },
            { scanState: 'FETCH_FAILED' },
            { scanState: 'NOT_SUBMITTED', lastScanned: '2026-12-01T00:00:00Z' }
        ]
        for (const m of facts) {
            expect(ownFileNotScanned({ type: 'BOM', metrics: m }, { kind: 'DOCUMENT' }), JSON.stringify(m)).toBe(false)
        }
    })
})

// --- TPF-127: the not-scannable marker, the release-level kind, the colour and the list note ---

const M1 = { reason: 'ONLY_ROOT', at: '2026-10-29T08:00:00Z', components: 1, root: 1, terminal: 0, unmatchable: 0 }
const M2 = { reason: 'NO_COMPONENTS', at: '2026-10-29T08:00:00Z', components: 0, root: 0, terminal: 0, unmatchable: 0 }
const markedBom = (marker: any = M1, componentUuid?: string) => ({ type: 'BOM', componentUuid, metrics: { scanState: 'NOT_SCANNABLE', notScannable: marker } })
const ANCHORED = { firstScanned: '2026-10-29T08:00:00Z', lastScanned: '2026-10-29T08:00:00Z', critical: 0 }
/** The full single-release document's shape: own, SCE and deliverable artifacts selected. */
function full (own: any[], extra: any = {}) {
    return { componentDetails: { uuid: OWN_COMPONENT, type: 'COMPONENT' }, metrics: ANCHORED, artifactDetails: own,
        sourceCodeEntryDetails: null, variantDetails: [], ...extra }
}
/** A list document's row: own artifacts and an SCE without artifacts, no variantDetails. */
function listRow (own: any[], metrics: any = ANCHORED, type = 'COMPONENT') {
    return { componentDetails: { uuid: OWN_COMPONENT, type }, metrics, artifactDetails: own, sourceCodeEntryDetails: { uuid: 's' } }
}

describe('hasCompleteScanInputs (TPF-127, D17)', () => {
    it('holds only for a row that selected the three sources', () => {
        expect(hasCompleteScanInputs({ artifactDetails: [], sourceCodeEntryDetails: null, variantDetails: [] })).toBe(true)
        expect(hasCompleteScanInputs({ artifactDetails: [], sourceCodeEntryDetails: { uuid: 's', artifactDetails: [] }, variantDetails: [] })).toBe(true)
        expect(hasCompleteScanInputs({ artifactDetails: [], sourceCodeEntryDetails: null, variantDetails: [{ uuid: 'v', outboundDeliverableDetails: [] }] })).toBe(true)
        expect(hasCompleteScanInputs({ artifactDetails: [markedBom()], sourceCodeEntryDetails: { uuid: 's' }, componentDetails: { uuid: 'c', type: 'COMPONENT' } })).toBe(false)
        expect(hasCompleteScanInputs({ artifactDetails: [{ metrics: {} }] })).toBe(false)
        expect(hasCompleteScanInputs({ artifactDetails: [], sourceCodeEntryDetails: null, variantDetails: [{ uuid: 'v', type: 'BASE' }] })).toBe(false)
        expect(hasCompleteScanInputs({ artifactDetails: [], variantDetails: [] })).toBe(false)
        expect(hasCompleteScanInputs({ sourceCodeEntryDetails: null, variantDetails: [] })).toBe(false)
        expect(hasCompleteScanInputs(undefined)).toBe(false)
        expect(hasCompleteScanInputs({})).toBe(false)
    })
})

describe('releaseBomScanState (TPF-127)', () => {
    it('derives the partition from the whole set', () => {
        expect(releaseBomScanState(full([]))).toEqual({ state: 'NO_BOMS', notScannableBoms: 0, reasons: [], markers: [], source: 'derived' })
        expect(releaseBomScanState(full([scannedBom(), pendingBom()]))?.state).toBe('ALL_SCANNABLE')
        const some = releaseBomScanState(full([markedBom(), scannedBom()]))
        expect(some).toEqual({ state: 'SOME_NOT_SCANNABLE', notScannableBoms: 1, reasons: ['ONLY_ROOT'], markers: [M1], source: 'derived' })
        const all = releaseBomScanState(full([markedBom(M2), markedBom(M1), markedBom(M2)]))
        expect(all?.state).toBe('ALL_NOT_SCANNABLE')
        expect(all?.markers).toEqual([M2, M1, M2])
        expect(all?.reasons).toEqual(['NO_COMPONENTS', 'ONLY_ROOT'])
    })

    it('counts null and a missing key as unmarked, and ignores a non-BOM carrying a marker', () => {
        expect(releaseBomScanState(full([{ type: 'BOM', metrics: { notScannable: null } }, { type: 'BOM', metrics: {} }]))?.state).toBe('ALL_SCANNABLE')
        expect(releaseBomScanState(full([{ type: 'VEX', metrics: { notScannable: M1 } }]))?.state).toBe('NO_BOMS')
    })

    it('scopes SCE artifacts by component and counts deliverable artifacts', () => {
        const otherSce = full([scannedBom()], { sourceCodeEntryDetails: { uuid: 's', artifactDetails: [markedBom(M1, OTHER_COMPONENT)] } })
        expect(releaseBomScanState(otherSce)?.state).toBe('ALL_SCANNABLE')
        const deliverable = full([scannedBom()], { variantDetails: [{ uuid: 'v', outboundDeliverableDetails: [{ uuid: 'd', artifactDetails: [markedBom()] }] }] })
        expect(releaseBomScanState(deliverable)?.state).toBe('SOME_NOT_SCANNABLE')
        const ownMarkedSceScanned = full([markedBom()], { sourceCodeEntryDetails: { uuid: 's', artifactDetails: [scannedBom(OWN_COMPONENT)] } })
        expect(releaseBomScanState(ownMarkedSceScanned)?.state).toBe('SOME_NOT_SCANNABLE')
    })

    it('returns null for a partial row', () => {
        expect(releaseBomScanState(listRow([markedBom()]))).toBeNull()
        expect(releaseBomScanState({ artifactDetails: [{ metrics: { notScannable: M1 } }] })).toBeNull()
    })

    it('reads the server state first, and only by one of the four names', () => {
        const served = { metrics: { bomScan: { state: 'ALL_NOT_SCANNABLE', scannableBoms: 0, notScannableBoms: 2, reasons: ['ONLY_ROOT', 'NO_COMPONENTS'] } } }
        expect(releaseBomScanState(served)).toEqual({ state: 'ALL_NOT_SCANNABLE', notScannableBoms: 2, reasons: ['ONLY_ROOT', 'NO_COMPONENTS'], markers: [], source: 'server' })
        const wins = full([markedBom()], { metrics: { ...ANCHORED, bomScan: { state: 'SOME_NOT_SCANNABLE', scannableBoms: 1, notScannableBoms: 1, reasons: ['ONLY_ROOT'] } } })
        expect(releaseBomScanState(wins)).toMatchObject({ state: 'SOME_NOT_SCANNABLE', source: 'server' })
        for (const bomScan of [null, {}, { state: 'SOMETHING' }]) {
            expect(releaseBomScanState(full([markedBom()], { metrics: { ...ANCHORED, bomScan } }))).toMatchObject({ state: 'ALL_NOT_SCANNABLE', source: 'derived' })
            expect(releaseBomScanState(listRow([markedBom()], { ...ANCHORED, bomScan }))).toBeNull()
        }
    })
})

describe('getReleaseScanStatus with not-scannable BOMs (TPF-127)', () => {
    it('reads not-scannable for an all-marked release from the whole set, anchored or not, rejected or not', () => {
        const anchored = getReleaseScanStatus(full([markedBom()]), true)
        expect(anchored.kind).toBe('not-scannable')
        expect(anchored.label).toBe('No scannable components')
        expect(anchored.title).toContain(reasonLabel('ONLY_ROOT'))
        expect(getReleaseScanStatus(full([markedBom()], { metrics: { firstScanned: null } }), true).kind).toBe('not-scannable')
        expect(getReleaseScanStatus(full([markedBom()], { lifecycle: 'REJECTED' }), true).kind).toBe('not-scannable')
        expect(getReleaseScanStatus(full([markedBom()]), false).kind).toBe('not-scannable')
    })

    it('keeps ready where a scanned BOM carries the counts (F-5)', () => {
        expect(getReleaseScanStatus(full([markedBom(), scannedBom()]), true).kind).toBe('ready')
        const sce = full([markedBom()], { metrics: { ...ANCHORED, critical: 3 }, sourceCodeEntryDetails: { uuid: 's', artifactDetails: [scannedBom(OWN_COMPONENT)] } })
        expect(getReleaseScanStatus(sce, true).kind).toBe('ready')
        const deliverable = full([markedBom()], { variantDetails: [{ uuid: 'v', outboundDeliverableDetails: [{ uuid: 'd', artifactDetails: [scannedBom()] }] }] })
        expect(getReleaseScanStatus(deliverable, true).kind).toBe('ready')
    })

    it('a marked BOM is never awaiting submission; an unmarked one still is', () => {
        const sceAwaiting = full([markedBom()], { sourceCodeEntryDetails: { uuid: 's', artifactDetails: [pendingBom(OWN_COMPONENT)] } })
        expect(getReleaseScanStatus(sceAwaiting, true).kind).toBe('dtrack-pending')
        expect(getReleaseScanStatus(full([pendingBom()]), true).kind).toBe('dtrack-pending')
        expect(getReleaseScanStatus(full([{ type: 'BOM', metrics: { notScannable: null } }]), true).kind).toBe('dtrack-pending')
        expect(getReleaseScanStatus(full([markedBom(), { type: 'BOM', enrichmentStatus: 'PENDING', metrics: {} }]), true).kind).toBe('enrichment-pending')
    })

    it('never gives a product the kind', () => {
        const product = { componentDetails: { uuid: OWN_COMPONENT, type: 'PRODUCT' } }
        expect(getReleaseScanStatus(full([markedBom()], product), true).kind).toBe('ready')
        expect(getReleaseScanStatus(full([markedBom()], { ...product, metrics: { firstScanned: null } }), true).kind).toBe('scan-pending')
    })

    it('a list row derives nothing; a served state decides there', () => {
        expect(getReleaseScanStatus(listRow([markedBom()]), true).kind).toBe('ready')
        expect(getReleaseScanStatus(listRow([markedBom()], { firstScanned: null }), true).kind).toBe('scan-pending')
        const served = { ...ANCHORED, bomScan: { state: 'ALL_NOT_SCANNABLE', scannableBoms: 0, notScannableBoms: 1, reasons: ['ONLY_ROOT'] } }
        expect(getReleaseScanStatus(listRow([markedBom()], served), true).kind).toBe('not-scannable')
        expect(getReleaseScanStatus(listRow([markedBom()], served, 'PRODUCT'), true).kind).toBe('ready')
    })

    it('a document component stays not-applicable', () => {
        const doc = full([markedBom()], { componentDetails: { uuid: OWN_COMPONENT, type: 'COMPONENT', kind: 'BOARD_DOCUMENT' } })
        expect(getReleaseScanStatus(doc, true).kind).toBe('not-applicable')
    })
})

describe('scanBadgeBackground (TPF-127)', () => {
    it('gives each kind its colour', () => {
        const of = (kind: any) => scanBadgeBackground({ kind, label: '', title: '' })
        expect(of('rejected')).toBe('#d03050')
        expect(of('enrichment-pending')).toBe('#fd8c00')
        expect(of('not-scannable')).toBe('#9e9e9e')
        expect(of('scan-pending')).toBe('#ffc107')
        expect(of('dtrack-pending')).toBe('#ffc107')
    })
})

describe('ownNotScannableNote (TPF-127, round 5)', () => {
    it('counts the own typed BOMs that carry the marker', () => {
        expect(ownNotScannableNote(listRow([markedBom(M1)]))).toEqual({ count: 1, label: '1 BOM not scannable', title: notScannableTitle(M1) })
        expect(ownNotScannableNote(listRow([markedBom(M1), markedBom(M2)])))
            .toEqual({ count: 2, label: '2 BOMs not scannable', title: notScannableReleaseTitle([M1, M2], 2, ['ONLY_ROOT', 'NO_COMPONENTS']) })
        expect(ownNotScannableNote(listRow([markedBom(M1), scannedBom()]))?.count).toBe(1)
    })

    it('is null for an untyped row, a marker on the SCE only, null markers, no artifacts, and a served tally', () => {
        expect(ownNotScannableNote({ artifactDetails: [{ metrics: { notScannable: M1 } }] })).toBeNull()
        expect(ownNotScannableNote(full([scannedBom()], { sourceCodeEntryDetails: { uuid: 's', artifactDetails: [markedBom(M1, OWN_COMPONENT)] } }))).toBeNull()
        expect(ownNotScannableNote({ artifactDetails: [{ type: 'BOM', metrics: { notScannable: null, firstScanned: 'x' } }] })).toBeNull()
        expect(ownNotScannableNote({})).toBeNull()
        expect(ownNotScannableNote({ metrics: { bomScan: { state: 'ALL_NOT_SCANNABLE', scannableBoms: 0, notScannableBoms: 1, reasons: ['ONLY_ROOT'] } } })).toBeNull()
    })

    it('uses the kind grey', () => {
        expect(NOT_SCANNABLE_GREY).toBe(scanBadgeBackground({ kind: 'not-scannable', label: '', title: '' }))
    })
})

// TPF-133 (test 8): the four BOM scan state names come from celConditionBuilder.ts alone.
describe('the BOM scan state names have one source (TPF-133)', () => {
    it('releaseScanStatus.ts imports BOM_SCAN_STATES from celConditionBuilder and declares no copy', () => {
        const text = readFileSync(fileURLToPath(new URL('./releaseScanStatus.ts', import.meta.url)), 'utf8')
        const importLine = text.split('\n').find((l) => l.includes("from './celConditionBuilder'")) || ''
        expect(importLine).toContain('BOM_SCAN_STATES')
        expect(text).not.toContain('const BOM_SCAN_STATES')
        expect(text).not.toContain('export type BomScanState =')
    })

    it.each([...BOM_SCAN_STATES])('a served %s is read as the server state', (state) => {
        const served = { metrics: { bomScan: { state, scannableBoms: 0, notScannableBoms: 0, reasons: [] } } }
        expect(releaseBomScanState(served)).toMatchObject({ state, source: 'server' })
    })
})

// --- scanState (DependencyTrackMetrics.scanState): what each value shows, without a Dependency-Track URL anywhere ---

const AT = '2026-12-01T00:00:00Z'
const bom = (metrics: any, extra: any = {}) => ({ type: 'BOM', enrichmentStatus: 'COMPLETED', metrics, ...extra })

describe('dtrackPillOf: one pill per scanState', () => {
    it.each([
        ['SUBMISSION_FAILED', { dtrackSubmissionFailureReason: 'too large' }, 'error', 'Scan failed', 'DependencyTrack submission failed: too large'],
        ['FETCH_FAILED', { dtrackFetchFailureReason: 'timeout' }, 'error', 'Scan fetch failed', 'DependencyTrack fetch failed: timeout'],
        ['NOT_SCANNABLE', { notScannable: M1 }, 'default', 'No scannable components', notScannableTitle(M1)],
        ['SCANNED', { firstScanned: AT }, 'success', 'Scan done', 'Dependency-Track scan complete'],
        ['SUBMITTED', {}, 'warning', 'Scanning…', 'Submitted to Dependency-Track, awaiting scan results'],
        ['NOT_SUBMITTED', {}, 'warning', 'Scan pending', 'Awaiting Dependency-Track submission']
    ])('%s', (scanState, facts, type, label, title) => {
        expect(dtrackPillOf(bom({ scanState, ...facts }), true, 'ASSEMBLED')).toMatchObject({ type, label, title })
    })

    it('a scanned SBOM says how many components were not scanned', () => {
        const pill = (notScanned: number, partlyLookedUp: number) => dtrackPillOf(bom({ scanState: 'SCANNED', componentsNotScanned: { notScanned, partlyLookedUp } }), true)
        expect(pill(2, 0)).toEqual({ type: 'warning', label: 'Scanned, 2 components not scanned', testId: 'artifact-components-not-scanned',
            title: 'Dependency-Track scan complete. 2 components of this SBOM are not sent to Dependency-Track, so findings of them can be missing. The scan status lists them.' })
        // a part that was not sent is in the title only
        expect(pill(0, 1)).toEqual({ type: 'success', label: 'Scan done', title: 'Dependency-Track scan complete. 1 component was looked up without part of its data. The scan status lists them.' })
        expect(dtrackPillOf(bom({ scanState: 'SCANNED', componentsNotScanned: null }), true)).toEqual({ type: 'success', label: 'Scan done', title: 'Dependency-Track scan complete' })
    })

    it('names stale data and the next retry of a failed refresh', () => {
        const pill = dtrackPillOf(bom({ scanState: 'FETCH_FAILED', firstScanned: AT, lastScanned: AT, dtrackFetchSkipUntil: AT }), true)
        expect(pill.label).toBe('Scan refresh failed')
        expect(pill.title).toContain('next retry at')
        expect(pill.title).toContain('showing stale data from')
    })

    it('says that a rejected release is not scanned, only where nothing was submitted', () => {
        expect(dtrackPillOf(bom({ scanState: 'NOT_SUBMITTED' }), true, 'REJECTED').label).toBe('Release rejected')
        expect(dtrackPillOf(bom({ scanState: 'SCANNED' }), true, 'REJECTED').label).toBe('Scan done')
    })

    it('is pending without metrics, and not configured for an organization without Dependency-Track', () => {
        expect(dtrackPillOf(bom(null), true).label).toBe('Scan pending')
        expect(dtrackPillOf(bom({ scanState: 'SCANNED' }), false).label).toBe('DTrack: not configured')
    })
})

describe('getReleaseScanStatus by scanState', () => {
    const kindOf = (scanState: string) => getReleaseScanStatus({ metrics: { firstScanned: AT }, artifactDetails: [bom({ scanState })] }, true).kind
    it.each([
        ['NOT_SUBMITTED', 'dtrack-pending'],
        ['SUBMITTED', 'ready'],
        ['SCANNED', 'ready'],
        ['NOT_SCANNABLE', 'ready'],
        ['SUBMISSION_FAILED', 'ready'],
        ['FETCH_FAILED', 'ready']
    ])('%s on a scanned release reads %s', (scanState, kind) => {
        expect(kindOf(scanState)).toBe(kind)
    })
})

describe('hasPendingStatuses', () => {
    const pending = (artifact: any, componentDetails: any = { kind: 'GENERIC' }, configured = true) =>
        hasPendingStatuses({ componentDetails, artifactDetails: [artifact] }, configured)

    it.each([
        ['NOT_SUBMITTED', true], ['SUBMITTED', true], ['SCANNED', false],
        ['NOT_SCANNABLE', false], ['SUBMISSION_FAILED', false], ['FETCH_FAILED', false], ['SCAN_INCOMPLETE', false]
    ])('%s: %s', (scanState, expected) => {
        expect(pending(bom({ scanState }))).toBe(expected)
    })

    it('waits on a BOM without metrics, on enrichment and on the SBOM reconcile', () => {
        expect(pending(bom(null))).toBe(true)
        expect(pending(bom({ scanState: 'SCANNED' }, { enrichmentStatus: 'PENDING' }))).toBe(true)
        expect(hasPendingStatuses({ sbomReconcilePending: true, artifactDetails: [] }, true)).toBe(true)
    })

    it('does not wait on Dependency-Track where none is configured, nor for a file that is no BOM', () => {
        expect(pending(bom({ scanState: 'NOT_SUBMITTED' }), undefined, false)).toBe(false)
        expect(pending({ type: 'VEX', metrics: { scanState: 'NOT_SUBMITTED' } })).toBe(false)
    })

    it('waits on the enrichment of a document\'s own file only', () => {
        const own = bom({ scanState: 'NOT_SUBMITTED' })
        expect(pending(own, { kind: 'DOCUMENT' })).toBe(false)
        expect(pending({ ...own, enrichmentStatus: 'PENDING' }, { kind: 'DOCUMENT' })).toBe(true)
    })

    describe('once every BOM is done', () => {
        const scanned = scannedBom()
        const release = (o: any = {}) => ({ componentDetails: { kind: 'GENERIC', type: 'COMPONENT' }, lifecycle: 'DRAFT', metrics: { firstScanned: null }, artifactDetails: [scanned], ...o })

        it('waits until the release itself is computed', () => {
            expect(hasPendingStatuses(release(), true)).toBe(true)
            expect(hasPendingStatuses(release({ artifactDetails: [scanned, bom({ scanState: 'NOT_SCANNABLE' })] }), true)).toBe(true)
            expect(hasPendingStatuses(release({ metrics: { firstScanned: '2026-07-12T21:53:00Z' } }), true)).toBe(false)
        })

        it.each([
            ['a BOM that failed', { artifactDetails: [scanned, bom({ scanState: 'SUBMISSION_FAILED' })] }],
            ['a BOM whose scan is incomplete', { artifactDetails: [scanned, bom({ scanState: 'SCAN_INCOMPLETE', firstScanned: '2026-07-12T21:52:12Z' })] }],
            ['no BOM', { artifactDetails: [] }],
            ['a rejected release', { lifecycle: 'REJECTED' }],
            ['a product', { componentDetails: { kind: 'GENERIC', type: 'PRODUCT' } }],
            ['a release that is not scanned', { metrics: { firstScanned: null, dtrackFetchStatus: 'NOT_APPLICABLE' } }]
        ])('does not wait for %s', (_name, o) => {
            expect(hasPendingStatuses(release(o), true)).toBe(false)
        })
    })
})

describe('an incomplete scan', () => {
    const marker = { reason: 'INGEST_FAILED', at: '2026-12-26T14:00:00Z', components: 12 }
    const incomplete = (scanIncomplete?: any) => bom({ scanState: 'SCAN_INCOMPLETE', firstScanned: '2026-07-12T21:52:12Z', scanIncomplete })
    const release = (artifactDetails: any[], o: any = {}) => ({
        lifecycle: 'ASSEMBLED', componentDetails: { type: 'COMPONENT', kind: 'GENERIC' }, metrics: { firstScanned: null }, artifactDetails, ...o
    })

    it('the pill says so, with the reason', () => {
        const pill = dtrackPillOf(incomplete(marker), true)
        expect(pill).toMatchObject({ type: 'warning', label: 'Scan incomplete', testId: 'artifact-scan-incomplete' })
        expect(pill.title).toContain('the scan results of 12 packages, because reading them failed ten times in a row')
    })

    describe('that only waits for the data of the scanner', () => {
        const waiting = incomplete({ ...marker, reason: 'DATA_NOT_LOADED' })
        const TITLE = /^Scan pending: The scanner had not finished loading .* when it analysed 12 packages\./

        it('pill and badge say Scan pending, with the reason', () => {
            expect(dtrackPillOf(waiting, true)).toMatchObject({ type: 'warning', label: 'Scan pending', title: expect.stringMatching(TITLE), testId: 'artifact-scan-incomplete' })
            for (const others of [[], [scannedBom()], [pendingBom()]]) {
                const status = getReleaseScanStatus(release([...others, waiting]), true)
                expect(status).toMatchObject({ kind: 'scan-pending', label: 'Scan pending', title: expect.stringMatching(TITLE) })
                expect(scanBadgeBackground(status)).toBe('#ffc107')
            }
        })

        it('beside an SBOM that is incomplete for another reason the release says Scan incomplete and both reasons', () => {
            const status = getReleaseScanStatus(release([waiting, incomplete(marker)]), true)
            expect(status).toMatchObject({ kind: 'scan-incomplete', label: 'Scan incomplete', title: expect.stringMatching(/had not finished loading.*failed ten times/) })
        })

        it('a product does not give the reason of a release in it', () => {
            const product = release([], { componentDetails: { type: 'PRODUCT', kind: 'GENERIC' }, parentReleases: [{ releaseDetails: release([waiting]) }] })
            expect(getReleaseScanStatus(product, true).title).toBe('The vulnerability scan of this release has not completed')
        })
    })

    it('the pill says so without a reason, when it was not served', () => {
        expect(dtrackPillOf(incomplete(), true)).toMatchObject({ label: 'Scan incomplete', title: expect.stringMatching(/^Scan incomplete: ReARM does not have a complete scan result\./) })
    })

    it('from a backend without the state, pill and badge are as before', () => {
        expect(dtrackPillOf(scannedBom(), true).label).toBe('Scan done')
        expect(getReleaseScanStatus(release([scannedBom()]), true)).toMatchObject({ kind: 'scan-pending', label: 'Scan pending' })
    })

    it('the badge of the release says so with the reason, also beside an SBOM that is not submitted yet', () => {
        for (const others of [[], [scannedBom()], [pendingBom()]]) {
            const status = getReleaseScanStatus(release([...others, incomplete(marker)]), true)
            expect(status).toMatchObject({ kind: 'scan-incomplete', label: 'Scan incomplete' })
            expect(status.title).toContain('failed ten times in a row')
            expect(showsScanBadge(status)).toBe(true)
            expect(scanBadgeBackground(status)).toBe('#ffc107')
        }
    })

    it.each([
        ['one that the server counts as scanned', { metrics: { firstScanned: '2026-07-12T22:00:00Z' } }, 'ready'],
        ['a rejected one', { lifecycle: 'REJECTED' }, 'rejected'],
        ['a document, whose own files are not scanned', { componentDetails: { type: 'COMPONENT', kind: 'DOCUMENT' } }, 'scan-pending']
    ])('the badge of %s is as before', (_name, o, kind) => {
        expect(getReleaseScanStatus(release([incomplete(marker)], o), true).kind).toBe(kind)
    })

    it('a product does not say that a release in it is incomplete', () => {
        const product = release([], { componentDetails: { type: 'PRODUCT', kind: 'GENERIC' }, parentReleases: [{ releaseDetails: release([incomplete(marker)]) }] })
        expect(getReleaseScanStatus(product, true)).toMatchObject({ kind: 'scan-pending', title: 'The vulnerability scan of this release has not completed' })
        expect(getReleaseScanStatus({ ...product, metrics: { firstScanned: '2026-07-12T22:00:00Z' } }, true).kind).toBe('ready')
    })
})

describe('an SBOM that was not processed', () => {
    const NOW = Date.parse('2026-12-28T12:00:00Z')
    const AHEAD = '2026-12-28T12:40:00Z'
    const COMPUTED = { firstScanned: '2026-07-12T22:00:00Z' }
    const named = bom({ scanState: 'NOT_SCANNABLE', notScannable: M1 }, { uuid: 'named' })
    const scanned = { ...scannedBom(), uuid: 'scanned' }
    const release = (sbomReconcileState: string | undefined, f: any = {}, o: any = {}) => ({
        lifecycle: 'ASSEMBLED', componentDetails: { type: 'COMPONENT', kind: 'GENERIC' }, metrics: COMPUTED, artifactDetails: [named], variantDetails: [],
        sourceCodeEntryDetails: null, sbomReconcilePending: true, sbomReconcileState,
        sbomReconcileFailure: f && { reason: 'NOT_STORED', holdsScan: true, artifacts: ['named'], nextAttempt: AHEAD, ...f }, ...o
    })

    describe('the badge', () => {
        it.each(['PENDING', 'NOT_PROCESSED', 'NEWER'])('%s: a held release is pending, whatever its artifacts say', (state) => {
            for (const artifactDetails of [[named], [scanned], [named, scanned], [pendingBom()], [bom({ scanState: 'SCAN_INCOMPLETE' })],
                [bom({ scanState: 'SCANNED' }, { enrichmentStatus: 'PENDING' })], []]) {
                for (const artifacts of [['named'], []]) {
                    expect(getReleaseScanStatus(release(state, { artifacts }, { artifactDetails }), true)).toMatchObject({ kind: 'scan-pending', label: 'Scan pending' })
                }
            }
        })

        it('without the hold the same marks give what they gave', () => {
            expect(getReleaseScanStatus(release(undefined, null), true).kind).toBe('not-scannable')
            expect(getReleaseScanStatus(release(undefined, null, { artifactDetails: [scanned] }), true).kind).toBe('ready')
        })

        it('a held release that is rejected says rejected', () => {
            for (const metrics of [COMPUTED, { firstScanned: null }]) {
                expect(getReleaseScanStatus(release('NOT_PROCESSED', {}, { lifecycle: 'REJECTED', metrics }), true)).toMatchObject({ kind: 'rejected', label: 'Release rejected' })
            }
        })

        it('is the one of the marks when the SBOM does not count for the scan', () => {
            const outside = (artifactDetails: any[], o: any = {}) => getReleaseScanStatus(release('NOT_PROCESSED_OUTSIDE_SCAN', { holdsScan: false, artifacts: ['inbound'] }, { artifactDetails, ...o }), true).kind
            expect(outside([scanned])).toBe('ready')
            expect(outside([named])).toBe('not-scannable')
            expect(outside([scanned], { metrics: { firstScanned: null } })).toBe('scan-pending')
        })

        it('a failure that is over says nothing', () => {
            expect(getReleaseScanStatus(release('NONE', {}, { sbomReconcilePending: false, artifactDetails: [scanned] }), true).kind).toBe('ready')
        })

        it('a product does not say it for a release in it', () => {
            const product = { componentDetails: { type: 'PRODUCT' }, metrics: COMPUTED, artifactDetails: [], parentReleases: [{ releaseDetails: release('NOT_PROCESSED') }] }
            expect(getReleaseScanStatus(product, true).kind).toBe('ready')
        })
    })

    describe('the pill', () => {
        it.each([['PENDING', true, 'warning'], ['NEWER', true, 'warning'], ['NOT_PROCESSED', true, 'error'], ['NOT_PROCESSED_OUTSIDE_SCAN', false, 'warning']])(
            '%s', (state, holdsScan, type) => {
                expect(notProcessedPillOf(release(state, { holdsScan }), named)).toMatchObject({ label: 'SBOM not processed', type })
            })

        it('is there for a named SBOM only', () => {
            expect(notProcessedPillOf(release('NOT_PROCESSED'), scanned)).toBeNull()
            expect(notProcessedPillOf(release('NOT_PROCESSED', { artifacts: [] }), named)).toBeNull()
            expect(notProcessedPillOf(release(undefined, null), named)).toBeNull()
        })
    })

    describe('polling', () => {
        const unscanned = bom({ scanState: 'NOT_SUBMITTED' }, { uuid: 'named' })
        const polls = (r: any) => hasPendingStatuses(r, true, NOW)
        const at = (nextAttempt: string | null, o: any = {}) => ({ nextAttempt, ...o })

        it.each(['NOT_PROCESSED', 'NOT_PROCESSED_OUTSIDE_SCAN'])('%s: not before the next try is due', (state) => {
            for (const artifact of [named, unscanned, { ...unscanned, enrichmentStatus: 'PENDING' }]) {
                expect(polls(release(state, at(AHEAD), { artifactDetails: [artifact] }))).toBe(false)
                expect(polls(release(state, at(new Date(NOW + 1).toISOString()), { artifactDetails: [artifact] }))).toBe(false)
                expect(polls(release(state, at(new Date(NOW).toISOString()), { artifactDetails: [artifact] }))).toBe(true)
                expect(polls(release(state, at(null), { artifactDetails: [artifact] }))).toBe(true)
            }
        })

        it('goes on for another SBOM of the release', () => {
            expect(polls(release('NOT_PROCESSED', at(AHEAD), { artifactDetails: [named, pendingBom()] }))).toBe(true)
        })

        it('does not wait for the metrics of a held release, but for those of one that is not held', () => {
            const o = { artifactDetails: [scanned], metrics: { firstScanned: null } }
            expect(polls(release('NOT_PROCESSED', at(AHEAD, { artifacts: [] }), o))).toBe(false)
            expect(polls(release('NOT_PROCESSED_OUTSIDE_SCAN', at(AHEAD, { artifacts: ['inbound'], holdsScan: false }), o))).toBe(true)
        })

        it.each([['PENDING', {}], ['PENDING', null], ['NEWER', {}], [undefined, null]])('as today for the state %s', (state, f) => {
            expect(polls(release(state, f))).toBe(true)
        })
    })
})
