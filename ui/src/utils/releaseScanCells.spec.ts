import { describe, it, expect, vi } from 'vitest'

// releaseScanStatus imports the graphql client (for the org-integration
// lookup), which transitively boots keycloak against window at module load --
// mock it out; these tests only exercise the pure status logic.
vi.mock('./graphql', () => ({ default: { query: vi.fn() } }))

import type { VNode } from 'vue'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

import { renderVulnerabilityCells, renderViolationCells, renderPendingBadge, renderNotScannableNote, renderPostureLine, vulnerabilityCircles, violationCircles, kevCircle } from './releaseScanCells'
import constants from './constants'
import { getReleaseScanStatus, type ReleaseScanStatus } from './releaseScanStatus'
import { notScannableTitle, reasonLabel } from './artifactScanStatus'

const open = vi.fn()
const metrics = { lastScanned: '2026-09-29T00:00:00Z', critical: 1, high: 0, medium: 0, low: 0, unassigned: 0,
    policyViolationsLicenseTotal: 0, policyViolationsSecurityTotal: 0, policyViolationsOperationalTotal: 0 }
const status = (kind: ReleaseScanStatus['kind']): ReleaseScanStatus => ({ kind, label: kind, title: kind })

describe('release scan cells (RD4-11)', () => {
    it('render nothing for a release that is never scanned: no badge, no circles', () => {
        const row = { componentDetails: { kind: 'BOARD_DOCUMENT' }, metrics }
        expect(renderVulnerabilityCells(row, status('not-applicable'), open)).toEqual([])
        expect(renderViolationCells(row, status('not-applicable'), open)).toEqual([])
    })

    it('still draw the pending badge for a software release awaiting its scan', () => {
        const cells = renderVulnerabilityCells({ metrics: null }, status('scan-pending'), open) as VNode[]
        expect(cells).toHaveLength(1)
        expect(cells[0].type).toBe('span')
        expect(renderViolationCells({ metrics: null }, status('scan-pending'), open)).toHaveLength(1)
    })

    it('still draw the circles for a scanned software release', () => {
        const cells = renderVulnerabilityCells({ metrics }, status('ready'), open) as VNode[]
        expect(cells).toHaveLength(1)
        expect(cells[0].type).not.toBe('span')
        expect(renderViolationCells({ metrics }, status('ready'), open)).toHaveLength(1)
    })
})

// TPF-127: the grey kind, the colours from scanBadgeBackground, and the note beside the circles.
const m = { reason: 'ONLY_ROOT', at: '2026-10-29T08:00:00Z', components: 1, root: 1, terminal: 0, unmatchable: 0 }
const m2 = { reason: 'NO_COMPONENTS', at: null, components: 0, root: 0, terminal: 0, unmatchable: 0 }
const marked = (marker: any) => ({ type: 'BOM', metrics: { notScannable: marker } })
const slotOf = (cell: any): VNode[] => (cell.children as any).default()
const circlesOf = (nodes: VNode[]) => nodes.filter((n: any) => n.props?.class === 'circle')
const notesOf = (nodes: VNode[]) => nodes.filter((n: any) => n.props?.['data-testid'] === 'release-not-scannable-note')

describe('the note on components that were not scanned', () => {
    const noteOf = (row: any, kind: ReleaseScanStatus['kind'] = 'ready') => (renderVulnerabilityCells(row, status(kind), open) as VNode[])
        .flatMap(c => c.type === 'span' ? [c] : slotOf(c)).filter((n: any) => n.props?.['data-testid'] === 'release-not-scanned-note')
    const row = (notScanned: number, type = 'COMPONENT') => ({ componentDetails: { type }, metrics: { ...metrics, componentsNotScanned: { notScanned, partlyLookedUp: 1 } } })

    it('stands beside the circles of a release and of a product', () => {
        for (const type of ['COMPONENT', 'PRODUCT']) {
            const [note] = noteOf(row(3, type))
            expect(note.children).toBe('3 components not scanned')
            expect((note.props as any).title).toContain('can be missing')
        }
    })

    it('is not there without such components, from an older server, or beside a badge', () => {
        expect(noteOf(row(0))).toEqual([])
        expect(noteOf({ metrics })).toEqual([])
        expect(noteOf(row(3), 'scan-pending')).toEqual([])
    })
})

// TPF-308 (T-2614): a DOCUMENT release shows what the server answers. One that pins nothing draws nothing; a product
// of documents only is scanned with 0 findings and draws circles that read 0.
describe('release scan cells of DOCUMENT releases (TPF-308)', () => {
    it('draw nothing for a DOCUMENT release the server answers NOT_APPLICABLE', () => {
        const row = { componentDetails: { type: 'COMPONENT', kind: 'DOCUMENT' }, metrics: { dtrackFetchStatus: 'NOT_APPLICABLE', firstScanned: null },
            artifactDetails: [{ type: 'BOM', enrichmentStatus: 'PENDING', metrics: {} }] }
        const s = getReleaseScanStatus(row, true)
        expect(renderVulnerabilityCells(row, s, open)).toEqual([])
        expect(renderViolationCells(row, s, open)).toEqual([])
    })
    it('draw circles that read 0 for a DOCUMENT product scanned with no findings', () => {
        const zero = { firstScanned: '2026-12-01T00:00:00Z', lastScanned: '2026-12-01T00:00:00Z', critical: 0, high: 0, medium: 0, low: 0,
            unassigned: 0, policyViolationsLicenseTotal: 0, policyViolationsSecurityTotal: 0, policyViolationsOperationalTotal: 0 }
        const row = { componentDetails: { type: 'PRODUCT', kind: 'DOCUMENT' }, metrics: zero, artifactDetails: [] }
        const s = getReleaseScanStatus(row, true)
        expect(s.kind).toBe('ready')
        const vulns = circlesOf(slotOf((renderVulnerabilityCells(row, s, open) as VNode[])[0]))
        expect(vulns.map((c) => c.children)).toEqual(['0', '0', '0', '0', '0'])
        const violations = circlesOf(slotOf((renderViolationCells(row, s, open) as VNode[])[0]))
        expect(violations.map((c) => c.children)).toEqual(['0', '0', '0'])
    })
})

describe('release scan cells: not scannable (TPF-127)', () => {
    it('draw one grey span and no circle for the not-scannable kind, in both columns', () => {
        for (const render of [renderVulnerabilityCells, renderViolationCells]) {
            const cells = render({ metrics }, status('not-scannable'), open) as VNode[]
            expect(cells).toHaveLength(1)
            expect(cells[0].type).toBe('span')
            expect(String((cells[0].props as any).style)).toContain('#9e9e9e')
            expect(cells[0].children).toBe('not-scannable')
        }
    })

    it('take the badge colours from scanBadgeBackground', () => {
        expect(String((renderPendingBadge(status('rejected')).props as any).style)).toContain('#d03050')
        expect(String((renderPendingBadge(status('enrichment-pending')).props as any).style)).toContain('#fd8c00')
        expect(String((renderPendingBadge(status('scan-pending')).props as any).style)).toContain('#ffc107')
        const text = readFileSync(fileURLToPath(new URL('./releaseScanCells.ts', import.meta.url)), 'utf8')
        expect(text).not.toContain('#ffc107')
        const importLine = text.split('\n').find((l) => l.includes("from '@/utils/releaseScanStatus'")) || ''
        expect(importLine).toContain('scanBadgeBackground')
    })

    it('draw the note beside the five circles for a marked own BOM', () => {
        const cells = renderVulnerabilityCells({ metrics, artifactDetails: [marked(m)] }, status('ready'), open) as VNode[]
        expect(cells).toHaveLength(1)
        const nodes = slotOf(cells[0])
        expect(circlesOf(nodes)).toHaveLength(5)
        expect(nodes).toHaveLength(6)
        const note = nodes[5] as any
        expect(note.type).toBe('span')
        expect(note.props['data-testid']).toBe('release-not-scannable-note')
        expect(note.children).toBe('1 BOM not scannable')
        expect(note.props.title).toBe(notScannableTitle(m))
        expect(note.props.style).toContain('color')
        expect(note.props.style).toContain('#9e9e9e')
    })

    it('count two marked own BOMs, and keep a scanned own BOM in the circles beside the note', () => {
        const two = slotOf((renderVulnerabilityCells({ metrics, artifactDetails: [marked(m), marked(m2)] }, status('ready'), open) as VNode[])[0])
        expect((notesOf(two)[0] as any).children).toBe('2 BOMs not scannable')
        expect((notesOf(two)[0] as any).props.title.startsWith('Nothing to scan in 2 BOMs: ')).toBe(true)
        const mixed = slotOf((renderVulnerabilityCells({ metrics, artifactDetails: [marked(m), { type: 'BOM', metrics: { firstScanned: '2026-09-29T00:00:00Z' } }] }, status('ready'), open) as VNode[])[0])
        expect(circlesOf(mixed)).toHaveLength(5)
        expect(String((circlesOf(mixed)[0] as any).children)).toBe('1')
        expect(notesOf(mixed)).toHaveLength(1)
    })

    it('draw no note in the violations cell: one note per row', () => {
        for (const artifactDetails of [[marked(m)], [marked(m), marked(m2)], [marked(m), { type: 'BOM', metrics: { firstScanned: '2026-09-29T00:00:00Z' } }]]) {
            const nodes = slotOf((renderViolationCells({ metrics, artifactDetails }, status('ready'), open) as VNode[])[0])
            expect(circlesOf(nodes)).toHaveLength(3)
            expect(notesOf(nodes)).toHaveLength(0)
        }
    })

    it('draw no note for an untyped (branch-shaped) row or a row without artifacts', () => {
        const untyped = slotOf((renderVulnerabilityCells({ metrics, artifactDetails: [{ metrics: { notScannable: m } }] }, status('ready'), open) as VNode[])[0])
        expect(circlesOf(untyped)).toHaveLength(5)
        expect(notesOf(untyped)).toHaveLength(0)
        const bare = slotOf((renderVulnerabilityCells({ metrics }, status('ready'), open) as VNode[])[0])
        expect(circlesOf(bare)).toHaveLength(5)
        expect(notesOf(bare)).toHaveLength(0)
    })

    it('draw no note in a badge branch', () => {
        const row = { metrics, artifactDetails: [marked(m)] }
        const pending = renderVulnerabilityCells(row, status('scan-pending'), open) as VNode[]
        expect(pending).toHaveLength(1)
        expect(pending[0].type).toBe('span')
        expect(String((pending[0].props as any).style)).toContain('#ffc107')
        const grey = renderVulnerabilityCells(row, status('not-scannable'), open) as VNode[]
        expect(grey).toHaveLength(1)
        expect(String((grey[0].props as any).style)).toContain('#9e9e9e')
        expect((grey[0].props as any)['data-testid']).toBeUndefined()
    })

    it('renderNotScannableNote is a span with the label as text and the title as an attribute', () => {
        const note = renderNotScannableNote({ count: 1, label: 'x', title: 'y' }) as any
        expect(note.type).toBe('span')
        expect(note.children).toBe('x')
        expect(note.props.title).toBe('y')
    })
})

// TPF-133 (test 7): the branch list and the Latest tab cells, with the status from the real reader over
// rows that carry the served BOM scan tally (metrics.bomScan) the list documents now select.
const ANCHORED = { firstScanned: '2026-10-29T08:00:00Z', lastScanned: '2026-10-29T08:00:00Z', critical: 0, high: 0, medium: 0, low: 0,
    unassigned: 0, policyViolationsLicenseTotal: 0, policyViolationsSecurityTotal: 0, policyViolationsOperationalTotal: 0 }
const SERVED_ALL = { state: 'ALL_NOT_SCANNABLE', scannableBoms: 0, notScannableBoms: 2, reasons: ['ONLY_ROOT', 'NO_COMPONENTS'] }
/** The FetchReleases row shape: own artifacts without type, componentDetails { type }. */
const branchRow = (bomScan: any, opts: { type?: string, firstScanned?: string | null, omit?: boolean } = {}) => {
    const metrics: any = { ...ANCHORED, firstScanned: opts.firstScanned === undefined ? ANCHORED.firstScanned : opts.firstScanned }
    if (!opts.omit) metrics.bomScan = bomScan
    return { uuid: 'r1', lifecycle: 'ASSEMBLED', componentDetails: { type: opts.type ?? 'COMPONENT' }, metrics,
        artifactDetails: [{ enrichmentStatus: 'COMPLETED', metrics: { dtrackSubmissionFailed: false, dependencyTrackFullUri: null, firstScanned: null } }] }
}
const cellsOf = (row: any) => {
    const s = getReleaseScanStatus(row, true)
    return { vuln: renderVulnerabilityCells(row, s, open) as VNode[], viol: renderViolationCells(row, s, open) as VNode[] }
}
function expectGreyBadge (cells: VNode[], notScannableBoms: number) {
    expect(cells).toHaveLength(1)
    const span = cells[0] as any
    expect(span.type).toBe('span')
    expect(String(span.props.style)).toContain('#9e9e9e')
    expect(span.children).toBe('No scannable components')
    expect(String(span.props.title).startsWith(`Nothing to scan in ${notScannableBoms} BOMs: `)).toBe(true)
    expect(String(span.props.title)).toContain(reasonLabel('ONLY_ROOT'))
    expect(span.props['data-testid']).toBeUndefined()
}
function expectCircles (cells: { vuln: VNode[], viol: VNode[] }) {
    const v = slotOf(cells.vuln[0])
    expect(circlesOf(v)).toHaveLength(5)
    expect(circlesOf(slotOf(cells.viol[0]))).toHaveLength(3)
    return v
}

describe('release scan cells over a served BOM scan tally (TPF-133)', () => {
    it('(a) a branch row served ALL_NOT_SCANNABLE: one grey badge per column, no circle, no note', () => {
        const { vuln, viol } = cellsOf(branchRow(SERVED_ALL))
        expectGreyBadge(vuln, 2)
        expectGreyBadge(viol, 2)
    })

    it('(b) a product branch row served ALL_NOT_SCANNABLE keeps its circles (the guard reads componentDetails.type)', () => {
        const v = expectCircles(cellsOf(branchRow(SERVED_ALL, { type: 'PRODUCT' })))
        expect(notesOf(v)).toHaveLength(0)
    })

    it('(c) a branch row served SOME_NOT_SCANNABLE: circles, no badge, no note (untyped artifacts)', () => {
        const v = expectCircles(cellsOf(branchRow({ ...SERVED_ALL, state: 'SOME_NOT_SCANNABLE', scannableBoms: 1 })))
        expect(notesOf(v)).toHaveLength(0)
    })

    it.each([['NO_BOMS'], ['ALL_SCANNABLE']])('(d) a branch row served %s: circles', (state) => {
        expectCircles(cellsOf(branchRow({ state, scannableBoms: state === 'NO_BOMS' ? 0 : 1, notScannableBoms: 0, reasons: [] })))
    })

    it('(e) a null tally and an absent key: circles as today; unanchored besides: the yellow Scan pending badge', () => {
        expectCircles(cellsOf(branchRow(null)))
        expectCircles(cellsOf(branchRow(undefined, { omit: true })))
        for (const row of [branchRow(null, { firstScanned: null }), branchRow(undefined, { omit: true, firstScanned: null })]) {
            const { vuln } = cellsOf(row)
            expect(vuln).toHaveLength(1)
            expect((vuln[0] as any).type).toBe('span')
            expect(String((vuln[0] as any).props.style)).toContain('#ffc107')
            expect((vuln[0] as any).children).toBe('Scan pending')
        }
    })

    it('(f) a Latest-tab row with one marked own BOM: served ALL_NOT_SCANNABLE gives the grey badge, no note; SOME_NOT_SCANNABLE five circles and the note', () => {
        const latestRow = (bomScan: any) => ({ uuid: 'r1', lifecycle: 'ASSEMBLED', componentDetails: { type: 'COMPONENT', kind: 'GENERIC' },
            metrics: { ...ANCHORED, bomScan },
            artifactDetails: [{ type: 'BOM', enrichmentStatus: 'COMPLETED', metrics: { dtrackSubmissionFailed: false, dependencyTrackFullUri: null, firstScanned: null, scanState: 'NOT_SCANNABLE', notScannable: m } }] })
        const all = cellsOf(latestRow({ ...SERVED_ALL, notScannableBoms: 1, reasons: ['ONLY_ROOT'] }))
        expect(all.vuln).toHaveLength(1)
        expect((all.vuln[0] as any).type).toBe('span')
        expect(String((all.vuln[0] as any).props.style)).toContain('#9e9e9e')
        expect((all.vuln[0] as any).children).toBe('No scannable components')
        const some = cellsOf(latestRow({ state: 'SOME_NOT_SCANNABLE', scannableBoms: 1, notScannableBoms: 1, reasons: ['ONLY_ROOT'] }))
        const v = expectCircles(some)
        expect(notesOf(v)).toHaveLength(1)
        expect((notesOf(v)[0] as any).children).toBe('1 BOM not scannable')
    })
})

// TPF-297: the posture line of a two-line cell (the instance Product Releases table), built only from the two cells above.
describe('release posture line (TPF-297)', () => {
    const groupsOf = (line: any): VNode[] => line.children as VNode[]
    const circlesInGroup = (group: any): VNode[] => circlesOf(slotOf((group.children as VNode[])[0]))

    it('T-1900 a scanned branch row: one wrapping line, five vulnerability circles then three violation circles in two groups that may shrink', () => {
        const row = branchRow(null)
        const opener = vi.fn()
        const result = renderPostureLine(row, status('ready'), opener) as VNode[]
        expect(result).toHaveLength(1)
        const line = result[0] as any
        expect(line.type).toBe('div')
        expect(line.props['data-testid']).toBe('release-posture-line')
        expect(String(line.props.style)).toContain('flex-wrap: wrap')
        expect(String(line.props.style)).toContain('min-width: 0')
        const groups = groupsOf(line)
        expect(groups).toHaveLength(2)
        for (const group of groups) {
            expect(String((group.props as any).style)).toContain('flex: 0 1 auto')
            expect(String((group.props as any).style)).toContain('min-width: 0')
        }
        // a group that cannot shrink paints over the next cell when the cell is narrower than the group
        expect(renderPostureLine.toString()).not.toContain('0 0 auto')
        const vulnerabilities = circlesInGroup(groups[0])
        const violations = circlesInGroup(groups[1])
        expect(vulnerabilities).toHaveLength(5)
        expect(violations).toHaveLength(3)
        expect((vulnerabilities[0] as any).props.title).toBe('Critical Severity Vulnerabilities')
        expect((violations[0] as any).props.title).toBe('Licensing Policy Violations')

        const event = { stopPropagation: vi.fn() }
        ;(vulnerabilities[1] as any).props.onClick(event)
        expect(opener).toHaveBeenCalledWith(row, 'HIGH', ['Vulnerability', 'Weakness'])
        expect(event.stopPropagation).toHaveBeenCalledTimes(1)
        ;(violations[1] as any).props.onClick({ stopPropagation: vi.fn() })
        expect(opener).toHaveBeenLastCalledWith(row, '', 'Violation')
        expect(opener).toHaveBeenCalledTimes(2)
    })

    it.each([['scan-pending'], ['enrichment-pending'], ['rejected'], ['not-scannable'], ['dtrack-pending']] as const)(
        'T-1901 %s: one badge, as the vulnerability cell draws it, and no circle', (kind) => {
            const row = branchRow(null)
            const s = status(kind)
            const result = renderPostureLine(row, s, open) as VNode[]
            const expected = renderVulnerabilityCells(row, s, open) as VNode[]
            expect(result).toHaveLength(1)
            const badge = result[0] as any
            expect(badge.type).toBe('span')
            expect(badge.children).toBe((expected[0] as any).children)
            expect(badge.props.title).toBe((expected[0] as any).props.title)
            expect(badge.props.style).toBe((expected[0] as any).props.style)
            expect(badge.props.class).toBeUndefined()
        })

    it('T-1902 not-applicable gives nothing; ready without lastScanned gives the N/A pair once', () => {
        expect(renderPostureLine(branchRow(null), status('not-applicable'), open)).toEqual([])
        const row = { ...branchRow(null), metrics: { ...ANCHORED, lastScanned: null } }
        const result = renderPostureLine(row, status('ready'), open) as any[]
        const expected = renderVulnerabilityCells(row, status('ready'), open) as any[]
        expect(result).toHaveLength(2)
        expect((result[0] as any).type).toBe((expected[0] as any).type)
        expect(result[1]).toBe('N/A')
        expect(result.filter((n: any) => n?.props?.class === 'circle')).toHaveLength(0)
    })

    it('T-1903 a row with no metrics, through the real status: one yellow Scan pending badge, no circle', () => {
        const row = { uuid: 'r1', lifecycle: 'ASSEMBLED', componentDetails: { type: 'COMPONENT' }, metrics: null, artifactDetails: [] }
        const result = renderPostureLine(row, getReleaseScanStatus(row, true), open) as VNode[]
        expect(result).toHaveLength(1)
        const badge = result[0] as any
        expect(badge.type).toBe('span')
        expect(badge.children).toBe('Scan pending')
        expect(String(badge.props.style)).toContain('#ffc107')
        expect(badge.props.class).not.toBe('circle')
    })
})

// TPF-324: the circle builders the release cells and the instance header share.
describe('shared circle builders (TPF-324)', () => {
    const counts = { critical: 1, high: 2, medium: 3, low: 4, unassigned: 5, kevCount: 2,
        policyViolationsLicenseTotal: 6, policyViolationsSecurityTotal: 7, policyViolationsOperationalTotal: 8 }
    const props = (n: VNode) => n.props as any

    it('T-3003 vulnerabilityCircles: five circles critical to unassigned, with the titles and colours of the release cells; the third opens MEDIUM', () => {
        const opener = vi.fn()
        const circles = vulnerabilityCircles(counts, opener)
        expect(circles).toHaveLength(5)
        expect(circles.map((c) => props(c).class)).toEqual(['circle', 'circle', 'circle', 'circle', 'circle'])
        expect(circles.map((c) => c.children)).toEqual(['1', '2', '3', '4', '5'])
        // the same titles and colours as the release cell draws for the same metrics
        const cell = slotOf((renderVulnerabilityCells({ metrics: { ...counts, lastScanned: 'x' } }, status('ready'), open) as VNode[])[0])
        expect(circles.map((c) => props(c).title)).toEqual(cell.map((c) => props(c).title))
        expect(circles.map((c) => props(c).style)).toEqual(cell.map((c) => props(c).style))
        expect(cell.map((c) => c.children)).toEqual(['1', '2', '3', '4', '5'])
        expect(circles.map((c) => props(c).title)).toEqual(['Critical Severity Vulnerabilities', 'High Severity Vulnerabilities',
            'Medium Severity Vulnerabilities', 'Low Severity Vulnerabilities', 'Vulnerabilities with Unassigned Severity'])
        const colours = constants.VulnerabilityColors
        expect(circles.map((c) => props(c).style)).toEqual([colours.CRITICAL, colours.HIGH, colours.MEDIUM, colours.LOW, colours.UNASSIGNED]
            .map((colour) => `background: ${colour}; cursor: pointer;`))
        props(circles[2]).onClick({ stopPropagation: vi.fn() })
        expect(opener).toHaveBeenCalledTimes(1)
        expect(opener).toHaveBeenCalledWith('MEDIUM', ['Vulnerability', 'Weakness'])
    })

    it('T-3004 a circle built without open has no onClick and no pointer cursor; with open it has both', () => {
        const opener = vi.fn()
        const built = [...vulnerabilityCircles(counts), ...violationCircles(counts), kevCircle(counts)!]
        const clickable = [...vulnerabilityCircles(counts, opener), ...violationCircles(counts, opener), kevCircle(counts, opener)!]
        expect(built).toHaveLength(9)
        expect(clickable).toHaveLength(9)
        for (const c of built) {
            expect(props(c).onClick).toBeUndefined()
            expect(String(props(c).style)).not.toContain('cursor')
            expect(String(props(c).style)).toMatch(/^background: #?\w+;$/)
        }
        for (const c of clickable) {
            expect(typeof props(c).onClick).toBe('function')
            expect(String(props(c).style)).toContain('cursor: pointer')
        }
        expect(built.map((c) => c.children)).toEqual(clickable.map((c) => c.children))
    })

    it('T-3005 violationCircles: license, security, operational; kevCircle only above zero and opening the known exploited filter', () => {
        const opener = vi.fn()
        const circles = violationCircles(counts, opener)
        expect(circles.map((c) => c.children)).toEqual(['6', '7', '8'])
        expect(circles.map((c) => props(c).title)).toEqual(['Licensing Policy Violations', 'Security Policy Violations', 'Operational Policy Violations'])
        props(circles[2]).onClick({ stopPropagation: vi.fn() })
        expect(opener).toHaveBeenCalledTimes(1)
        expect(opener).toHaveBeenCalledWith('', 'Violation')

        for (const kevCount of [0, null, undefined]) {
            expect(kevCircle({ ...counts, kevCount }, opener)).toBeNull()
        }
        const kev = kevCircle(counts, opener)!
        expect(kev.children).toBe('2')
        expect(props(kev).class).toBe('circle')
        expect(props(kev).title).toBe('Known exploited vulnerabilities (KEV)')
        expect(String(props(kev).style)).toContain(constants.KevSeriesColor)
        opener.mockClear()
        props(kev).onClick({ stopPropagation: vi.fn() })
        expect(opener).toHaveBeenCalledTimes(1)
        expect(opener).toHaveBeenCalledWith('', '', { kevOnly: true })
    })
})
