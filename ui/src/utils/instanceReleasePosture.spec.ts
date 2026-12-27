import { describe, it, expect, vi } from 'vitest'

// releaseScanStatus imports the graphql client (for the org-integration lookup), which boots
// keycloak against window at module load -- mock it out; these tests exercise pure logic only.
vi.mock('./graphql', () => ({ default: { query: vi.fn() } }))

import type { VNode } from 'vue'
import { parse, type SelectionSetNode } from 'graphql'
import graphqlQueries from './graphqlQueries'
import { getReleaseScanStatus } from './releaseScanStatus'
import { renderVulnerabilityCells, renderViolationCells } from './releaseScanCells'
import {
    matchedReleaseUuid, shownTargetReleaseUuid, productReleaseRefs, productReleasePairs,
    renderProductReleasePosture, renderVersionWithPosture
} from './instanceReleasePosture'

// --- helpers ---------------------------------------------------------------------------------

/** The selection set of a fragment, read from `{ x { <fragment> } }`. */
function selectionOf (fragment: string): SelectionSetNode {
    const op = parse(`{ x { ${fragment} } }`).definitions[0] as any
    return op.selectionSet.selections[0].selectionSet
}

/** What a server answers for `value` under `selection`: only the selected keys, recursively, through lists; an absent key is null. */
function project (value: any, selection: SelectionSetNode): any {
    if (value === null || value === undefined) return null
    if (Array.isArray(value)) return value.map((v) => project(v, selection))
    const out: Record<string, any> = {}
    for (const sel of selection.selections) {
        if (sel.kind !== 'Field') throw new Error('fragments and inline fragments are not expected here')
        const key = sel.name.value
        const v = key in value ? value[key] : null
        out[key] = sel.selectionSet ? project(v, sel.selectionSet) : v
    }
    return out
}

/** A comparable summary of rendered cells: element types, texts, titles and circle values in order; handlers dropped. */
function summary (node: any): any {
    if (node === null || node === undefined) return null
    if (Array.isArray(node)) return node.map(summary)
    if (typeof node !== 'object') return node
    const type = typeof node.type === 'string' ? node.type : (node.type?.name || 'component')
    let children = node.children
    if (children && typeof children === 'object' && !Array.isArray(children) && typeof children.default === 'function') {
        children = children.default()
    }
    return { type, title: node.props?.title ?? null, class: node.props?.class ?? null, children: summary(children) }
}

function circlesIn (nodes: any): VNode[] {
    const found: VNode[] = []
    const walk = (n: any) => {
        if (n === null || n === undefined || typeof n !== 'object') return
        if (Array.isArray(n)) { n.forEach(walk); return }
        if (n.props?.class === 'circle') found.push(n)
        let children = n.children
        if (children && typeof children === 'object' && !Array.isArray(children) && typeof children.default === 'function') children = children.default()
        walk(children)
    }
    walk(nodes)
    return found
}

// --- fixtures: full releases, with every field the helpers can read, artifacts typed ---------

const SCANNED_AT = '2026-12-01T10:00:00Z'
const COUNTS = { critical: 3, high: 2, medium: 7, low: 1, unassigned: 4,
    policyViolationsSecurityTotal: 1, policyViolationsLicenseTotal: 5, policyViolationsOperationalTotal: 2 }

function fullRelease (overrides: { lifecycle?: string, componentType?: string, metrics?: any, artifacts?: any[] } = {}) {
    return {
        uuid: 'rel-1',
        version: '1.4.2',
        marketingVersion: null,
        createdDate: '2026-12-01T09:00:00Z',
        lifecycle: overrides.lifecycle ?? 'ASSEMBLED',
        branch: 'branch-1',
        tags: [],
        componentDetails: { uuid: 'comp-1', name: 'api', type: overrides.componentType ?? 'COMPONENT', kind: 'GENERIC' },
        sourceCodeEntryDetails: { uuid: 'sce-1', commit: 'abc123', vcsRepository: { uri: 'example.com/acme/api' },
            artifactDetails: [{ uuid: 'sce-art', type: 'BOM', componentUuid: 'comp-1', enrichmentStatus: 'COMPLETED',
                metrics: { dtrackSubmissionFailed: false, dependencyTrackFullUri: 'https://dtrack.example/p/2', firstScanned: SCANNED_AT, scanState: 'SCANNED', notScannable: null } }] },
        variantDetails: [],
        metrics: overrides.metrics === undefined
            ? { dtrackFetchStatus: 'COMPLETED', firstScanned: SCANNED_AT, lastScanned: SCANNED_AT, ...COUNTS, bomScan: null }
            : overrides.metrics,
        artifactDetails: overrides.artifacts ?? [{ uuid: 'art-1', type: 'BOM', enrichmentStatus: 'COMPLETED',
            metrics: { dtrackSubmissionFailed: false, dependencyTrackFullUri: 'https://dtrack.example/p/1', firstScanned: SCANNED_AT, scanState: 'SCANNED', notScannable: null } }]
    }
}
const scannedMetrics = (extra: any = {}) => ({ dtrackFetchStatus: 'COMPLETED', firstScanned: SCANNED_AT, lastScanned: SCANNED_AT, ...COUNTS, bomScan: null, ...extra })
const ALL_NOT_SCANNABLE = { state: 'ALL_NOT_SCANNABLE', scannableBoms: 0, notScannableBoms: 2, reasons: ['ONLY_ROOT'] }

const FIXTURES: Array<[string, any]> = [
    ['scanned with counts', fullRelease()],
    ['never scanned (no metrics)', fullRelease({ metrics: null })],
    ['firstScanned null', fullRelease({ metrics: scannedMetrics({ firstScanned: null, lastScanned: null }) })],
    ['an own BOM still enriching', fullRelease({ artifacts: [{ uuid: 'a', type: 'BOM', enrichmentStatus: 'PENDING',
        metrics: { dtrackSubmissionFailed: false, dependencyTrackFullUri: null, firstScanned: null, scanState: 'NOT_SUBMITTED', notScannable: null } }] })],
    ['an own BOM not yet submitted to Dependency-Track', fullRelease({ metrics: scannedMetrics({ firstScanned: null, lastScanned: null }),
        artifacts: [{ uuid: 'a', type: 'BOM', enrichmentStatus: 'COMPLETED',
            metrics: { dtrackSubmissionFailed: false, dependencyTrackFullUri: null, firstScanned: null, scanState: 'NOT_SUBMITTED', notScannable: null } }] })],
    ['an own BOM with an incomplete scan', fullRelease({ metrics: scannedMetrics({ firstScanned: null, lastScanned: null }),
        artifacts: [{ uuid: 'a', type: 'BOM', enrichmentStatus: 'COMPLETED',
            metrics: { dtrackSubmissionFailed: false, dependencyTrackFullUri: 'https://dtrack.example/p/1', firstScanned: null, scanState: 'SCAN_INCOMPLETE', notScannable: null } }] })],
    ['rejected and unscanned', fullRelease({ lifecycle: 'REJECTED', metrics: scannedMetrics({ firstScanned: null, lastScanned: null }) })],
    ['served ALL_NOT_SCANNABLE on a component', fullRelease({ metrics: scannedMetrics({ bomScan: ALL_NOT_SCANNABLE }) })],
    ['served ALL_NOT_SCANNABLE on a product', fullRelease({ componentType: 'PRODUCT', metrics: scannedMetrics({ bomScan: ALL_NOT_SCANNABLE }) })],
    ['dtrackFetchStatus NOT_APPLICABLE', fullRelease({ metrics: scannedMetrics({ dtrackFetchStatus: 'NOT_APPLICABLE', firstScanned: null, lastScanned: null }) })]
]

const INSTANCE_ROW = selectionOf(graphqlQueries.InstanceRowReleaseGqlData)
const BRANCH_ROW = selectionOf(graphqlQueries.BranchReleaseListGqlData)

describe('instance release rows show what the branch release table shows (TPF-297)', () => {
    const cases = FIXTURES.flatMap(([name, release]) => [true, false].map((dtrack) => [name, release, dtrack] as const))

    it.each(cases)('T-1904 %s, Dependency-Track configured %s: same status, same cells', (_name, release, dtrack) => {
        const instanceRow = project(release, INSTANCE_ROW)
        const branchRow = project(release, BRANCH_ROW)
        const instanceStatus = getReleaseScanStatus(instanceRow, dtrack)
        const branchStatus = getReleaseScanStatus(branchRow, dtrack)
        expect(instanceStatus).toEqual(branchStatus)
        const open = vi.fn()
        expect(summary(renderVulnerabilityCells(instanceRow, instanceStatus, open)))
            .toEqual(summary(renderVulnerabilityCells(branchRow, branchStatus, open)))
        expect(summary(renderViolationCells(instanceRow, instanceStatus, open)))
            .toEqual(summary(renderViolationCells(branchRow, branchStatus, open)))
    })

    it('T-1904 the fixtures cover every state the branch table can show', () => {
        const kinds = new Set(FIXTURES.map(([, release]) => getReleaseScanStatus(project(release, BRANCH_ROW), true).kind))
        expect([...kinds].sort()).toEqual(['enrichment-pending', 'not-applicable', 'not-scannable', 'ready', 'rejected', 'scan-incomplete', 'scan-pending'])
    })
})

describe('which releases a Product Releases row shows (TPF-297)', () => {
    it('T-1905 the Actual and Target releases of a plan row', () => {
        expect(matchedReleaseUuid({ matchedRelease: 'm1' })).toBe('m1')
        expect(matchedReleaseUuid({})).toBeNull()
        expect(matchedReleaseUuid(null)).toBeNull()
        expect(shownTargetReleaseUuid({ type: 'TARGET', targetRelease: 't1', targetReleaseDetails: { version: '1.0' } })).toBe('t1')
        expect(shownTargetReleaseUuid({ type: 'INTEGRATE', targetRelease: 't1', targetReleaseDetails: { version: '1.0' } })).toBeNull()
        expect(shownTargetReleaseUuid({ type: 'TARGET', targetReleaseDetails: { version: '1.0' } })).toBeNull()
        expect(shownTargetReleaseUuid({ type: 'TARGET', targetRelease: 't1', targetReleaseDetails: null })).toBeNull()
        expect(shownTargetReleaseUuid({ type: 'TARGET', targetRelease: 't1', targetReleaseDetails: {} })).toBeNull()
        // a target release with nothing deployed keeps its circles (operator decision 4)
        const notDeployed = { type: 'TARGET', targetRelease: 't1', targetReleaseDetails: { version: '1.0' } }
        expect(shownTargetReleaseUuid(notDeployed)).toBe('t1')
        expect(matchedReleaseUuid(notDeployed)).toBeNull()
    })

    it('T-1906 productReleaseRefs: distinct uuids in row order over both cells', () => {
        const plans = [
            { type: 'TARGET', matchedRelease: 'a', targetRelease: 'b', targetReleaseDetails: { version: '2' } },
            { type: 'TARGET', matchedRelease: 'c', targetRelease: 'c', targetReleaseDetails: { version: '3' } },
            { type: 'INTEGRATE', matchedRelease: 'd', targetRelease: 'e', targetReleaseDetails: { version: '5' } },
            { type: 'TARGET', matchedRelease: 'b' }
        ]
        expect(productReleaseRefs(plans)).toEqual([{ release: 'a' }, { release: 'b' }, { release: 'c' }, { release: 'd' }])
        expect(productReleaseRefs(undefined)).toEqual([])
        expect(productReleaseRefs([])).toEqual([])
    })

    it('T-1907 productReleasePairs over a document answer', () => {
        const r1 = { uuid: 't1' }
        const r2 = { uuid: 'm1' }
        const instance = {
            uuid: 'i1',
            productPlans: [{ targetRelease: 't1', targetReleaseDetails: r1 }, { targetRelease: 't2', targetReleaseDetails: null }, { targetRelease: null, targetReleaseDetails: null }],
            productActuals: [{ matchedRelease: 'm1', matchedReleaseDetails: r2 }, { matchedRelease: '', matchedReleaseDetails: null }]
        }
        expect(productReleasePairs(instance)).toEqual([
            { release: 't1', releaseDetails: r1 },
            { release: 't2', releaseDetails: null },
            { release: 'm1', releaseDetails: r2 }
        ])
        expect(productReleasePairs({ uuid: 'i1', productPlans: null, productActuals: null })).toEqual([])
        expect(productReleasePairs({ uuid: 'i1' })).toEqual([])
        expect(productReleasePairs(null)).toEqual([])
    })
})

describe('the posture of a product release cell (TPF-297)', () => {
    const scanned = (uuid: string) => ({ ...project(fullRelease(), INSTANCE_ROW), uuid })

    it('T-1908 (a) a circle reports its own release', () => {
        const a = scanned('ra')
        const b = scanned('rb')
        const open = vi.fn()
        const circlesA = circlesIn(renderProductReleasePosture(a, 'READY', false, open))
        const circlesB = circlesIn(renderProductReleasePosture(b, 'READY', false, open))
        expect(circlesA).toHaveLength(8)
        expect(circlesB).toHaveLength(8)
        ;(circlesA[0] as any).props.onClick({ stopPropagation: vi.fn() })
        expect(open).toHaveBeenCalledTimes(1)
        expect(open.mock.calls[0][0]).toBe(a)
        ;(circlesB[6] as any).props.onClick({ stopPropagation: vi.fn() })
        expect(open).toHaveBeenCalledTimes(2)
        expect(open.mock.calls[1][0]).toBe(b)
    })

    it('T-1908 (b) a release without metrics: the Scan pending badge', () => {
        const result = renderProductReleasePosture({ ...scanned('rc'), metrics: null }, 'READY', false, vi.fn()) as any[]
        expect(result).toHaveLength(1)
        expect(result[0].type).toBe('span')
        expect(result[0].children).toBe('Scan pending')
        expect(circlesIn(result)).toHaveLength(0)
    })

    it('T-1908 (c) not loaded yet: nothing, never a badge', () => {
        expect(renderProductReleasePosture(undefined, 'LOADING', true, vi.fn())).toEqual([])
        expect(renderProductReleasePosture(undefined, 'READY', true, vi.fn())).toEqual([])
    })

    it('T-1908 (d) not loaded after a failed load: the muted unavailable note', () => {
        const result = renderProductReleasePosture(undefined, 'FAILED', true, vi.fn()) as any[]
        expect(result).toHaveLength(1)
        expect(result[0].type).toBe('span')
        expect(result[0].props['data-testid']).toBe('release-posture-unavailable')
        expect(result[0].children).toBe('scan state unavailable')
        expect(result[0].props.title).toBe('The scan state of this release could not be loaded. Refresh the instance data to try again.')
    })

    it('T-1908 (e) a release the server resolved to null: nothing, in every load state', () => {
        for (const load of ['READY', 'LOADING', 'FAILED'] as const) {
            expect(renderProductReleasePosture(null, load, true, vi.fn())).toEqual([])
        }
    })

    it('T-1909 the two-line cell keeps the version line and holds the posture under it', () => {
        const versionLine = ['icon', 'version']
        const posture = renderProductReleasePosture(scanned('rd'), 'READY', false, vi.fn())
        const cell = renderVersionWithPosture(versionLine, posture) as any
        expect(cell.children).toHaveLength(2)
        expect(cell.children[0].props['data-testid']).toBe('release-version-line')
        expect(cell.children[0].children).toBe(versionLine)
        expect(cell.children[1].props['data-testid']).toBe('release-posture')
        expect(String(cell.children[1].props.style)).toContain('min-height')
        expect(cell.children[1].children).toBe(posture)
        // the same release as Actual and Target: eight circles in each cell
        const release = scanned('re')
        const actual = renderVersionWithPosture(['a'], renderProductReleasePosture(release, 'READY', false, vi.fn()))
        const target = renderVersionWithPosture(['t'], renderProductReleasePosture(release, 'READY', false, vi.fn()))
        expect(circlesIn(actual)).toHaveLength(8)
        expect(circlesIn(target)).toHaveLength(8)
    })
})
