// SAFE-71 u1 and u7: the rules and fixed strings of the SBOM list's Findings and Safety columns and filters,
// and the docs passages that quote them (REQ-7102, REQ-7107, REQ-7108, REQ-7109, REQ-7113).
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import * as columns from './sbomComponentColumns'
import {
    BULK_NEEDS_ALL_TEXT, FINDINGS_FILTER_OPTIONS, SAFETY_FILTER_OPTIONS, SAFETY_INCOMPLETE_PHRASES,
    SAFETY_INCOMPLETE_PREFIX, SAFETY_NOT_COUNTED_HELP, SAFETY_PENDING_TEXT, SAFETY_UNDECLARED_TEXT,
    SAFETY_UNDECLARED_WITH_LEVELS_HELP,
    findingsCellOf, safetyCellOf, safetyIncompleteText, sbomComponentGraphRoute
} from './sbomComponentColumns'
import { INCOMPLETE_REASONS } from './safetyContextView'
import { enumValuesOf, proSchema } from './schemaDriftSupport'

const BANNED = /\b(approved|signed|certified|critical|authorized)\b/i

describe('SBOM list column strings (REQ-7109)', () => {
    it('every constant equals its text', () => {
        expect(columns.FINDINGS_COLUMN_TITLE).toBe('Findings')
        expect(columns.SAFETY_COLUMN_TITLE).toBe('Safety')
        expect(SAFETY_UNDECLARED_WITH_LEVELS_HELP).toBe('No level of its own in at least one release the Safety Context tab '
            + 'counts; the levels listed are declared in the other releases that hold it.')
        expect(columns.FINDINGS_NONE_TEXT).toBe('none')
        expect(columns.FINDINGS_LINK_TITLE).toBe('Open this component\'s findings')
        expect(columns.KEV_TITLE).toBe('CISA Known Exploited Vulnerability')
        expect(columns.SAFETY_NOT_SHOWN_TEXT).toBe('-')
        expect(columns.SAFETY_UNDECLARED_TEXT).toBe('undeclared')
        expect(columns.SAFETY_PENDING_TEXT).toBe('level pending review')
        expect(columns.SAFETY_NOT_COUNTED_HELP).toBe('Not counted on the Safety Context tab: the package is only in '
            + 'releases you cannot read, in releases beyond those evaluated or in product releases, or a release that '
            + 'holds it has more levels than can be listed.')
        expect(columns.SAFETY_COLUMN_HELP).toBe('Accepted levels of the package from the Safety Context tab, declared '
            + 'by their issuer and not verified by ReARM. "undeclared": a release that holds the package has no level of '
            + 'its own for it. "-": the tab does not count the package.')
        expect(columns.BULK_NEEDS_ALL_TEXT).toBe('Set the findings and safety filters to all to use bulk actions.')
        expect(columns.SAFETY_FILTER_REFUSED_TEXT).toBe('The safety filter needs Finding Analysis read on this release; '
            + 'it was set back to Safety: all.')
        expect(columns.SAFETY_INCOMPLETE_PREFIX).toBe('Safety levels may be incomplete: ')
    })

    it('the formed strings', () => {
        expect(columns.findingsCountTitle(2, 'HIGH')).toBe('2 open high')
        expect(columns.kevText(1)).toBe('KEV 1')
        expect(columns.suppressedText(3)).toBe('3 suppressed')
    })

    it('the filter options, labels and values in order', () => {
        expect(FINDINGS_FILTER_OPTIONS).toEqual([
            { label: 'Findings: all', value: 'ALL' },
            { label: 'With findings', value: 'ANY' },
            { label: 'Without findings', value: 'NONE' }
        ])
        expect(SAFETY_FILTER_OPTIONS).toEqual([
            { label: 'Safety: all', value: 'ALL' },
            { label: 'Safety level declared', value: 'DECLARED' },
            { label: 'No safety level declared', value: 'UNDECLARED' }
        ])
    })

    it.runIf(proSchema)('the option values and reasons are the Pro schema enums', () => {
        expect(FINDINGS_FILTER_OPTIONS.map(o => o.value)).toEqual(enumValuesOf(proSchema!, 'SbomFindingsFilter'))
        expect(SAFETY_FILTER_OPTIONS.map(o => o.value)).toEqual(enumValuesOf(proSchema!, 'SbomSafetyFilter'))
        expect(Object.keys(SAFETY_INCOMPLETE_PHRASES)).toEqual(enumValuesOf(proSchema!, 'SafetyViewIncompleteReason'))
    })

    it('no exported string, option label or phrase holds a banned word', () => {
        const texts: string[] = []
        for (const v of Object.values(columns)) {
            if (typeof v === 'string') texts.push(v)
        }
        texts.push(...FINDINGS_FILTER_OPTIONS.map(o => o.label), ...SAFETY_FILTER_OPTIONS.map(o => o.label))
        texts.push(...Object.values(SAFETY_INCOMPLETE_PHRASES))
        texts.push(columns.findingsCountTitle(1, 'LOW'), columns.kevText(1), columns.suppressedText(1))
        expect(texts.length).toBeGreaterThan(20)
        for (const t of texts) expect(t).not.toMatch(BANNED)
    })
})

describe('findingsCellOf (REQ-7107)', () => {
    it('undefined is not served, [] is none', () => {
        expect(findingsCellOf(undefined)).toBeNull()
        expect(findingsCellOf(null)).toBeNull()
        expect(findingsCellOf([])).toEqual({ kind: 'NONE' })
    })

    it('counts open findings per severity worst first, open KEV, and the suppressed rest', () => {
        expect(findingsCellOf([
            { severity: 'HIGH', analysisState: null, knownExploited: false },
            { severity: 'HIGH', analysisState: 'IN_TRIAGE', knownExploited: null },
            { severity: 'HIGH', analysisState: 'NOT_AFFECTED', knownExploited: true },
            { severity: 'LOW', analysisState: 'EXPLOITABLE', knownExploited: true },
            { severity: null, analysisState: null, knownExploited: false }
        ])).toEqual({
            kind: 'COUNTS',
            open: [{ severity: 'HIGH', count: 2 }, { severity: 'LOW', count: 1 }, { severity: 'UNASSIGNED', count: 1 }],
            kev: 1,
            suppressed: 1
        })
    })

    it('a list of suppressed findings only has no open count', () => {
        expect(findingsCellOf([
            { severity: 'MEDIUM', analysisState: 'FALSE_POSITIVE' },
            { severity: 'LOW', analysisState: 'RESOLVED', knownExploited: true }
        ])).toEqual({ kind: 'COUNTS', open: [], kev: 0, suppressed: 2 })
    })
})

describe('safetyCellOf (REQ-7108)', () => {
    const levels = [
        { schemeKey: 'IEC62304', level: 'B', levelRank: 2, issuerClass: 'SELF' },
        { schemeKey: 'IEC62304', level: 'C', levelRank: 3, issuerClass: 'VENDOR' },
        { schemeKey: 'ASIL', level: 'QM', levelRank: null, issuerClass: 'VENDOR' },
        { schemeKey: 'ASIL', level: 'A', levelRank: 1, issuerClass: 'VENDOR' },
        { schemeKey: 'IEC62304', level: 'C', levelRank: 3, issuerClass: 'VENDOR' }
    ]

    it('null safety is the dash, not pending, no help', () => {
        expect(safetyCellOf(null)).toEqual({ kind: 'NOT_SHOWN', lines: ['-'], pending: false, help: null })
        expect(safetyCellOf(undefined)).toEqual({ kind: 'NOT_SHOWN', lines: ['-'], pending: false, help: null })
    })

    it('NOT_COUNTED shows the dash with its help, not its levels', () => {
        expect(safetyCellOf({ state: 'NOT_COUNTED', levels, pending: false }))
            .toEqual({ kind: 'NOT_COUNTED', lines: ['-'], pending: false, help: SAFETY_NOT_COUNTED_HELP })
    })

    it('DECLARED lists its levels sorted, each line once', () => {
        expect(safetyCellOf({ state: 'DECLARED', levels, pending: false }).lines).toEqual([
            'ASIL: A (Vendor)', 'ASIL: QM (Vendor)', 'IEC62304: C (Vendor)', 'IEC62304: B (Self)'
        ])
    })

    it('DECLARED with null scheme, level and issuer, and with no levels', () => {
        expect(safetyCellOf({ state: 'DECLARED', levels: [{ schemeKey: null, level: null, levelRank: null, issuerClass: null }],
            pending: false }).lines).toEqual(['unknown scheme: unknown level'])
        expect(safetyCellOf({ state: 'DECLARED', levels: [{ schemeKey: '', level: '', issuerClass: '' }],
            pending: false }).lines).toEqual(['unknown scheme: unknown level'])
        expect(safetyCellOf({ state: 'DECLARED', levels: [], pending: false }).lines).toEqual(['-'])
    })

    it('UNDECLARED reads undeclared, then the levels other releases declare, with a help (REQ-9812)', () => {
        const two = [levels[0], levels[1], levels[4]]
        expect(safetyCellOf({ state: 'UNDECLARED', levels: two, pending: false })).toEqual({
            kind: 'UNDECLARED', lines: ['undeclared', 'IEC62304: C (Vendor)', 'IEC62304: B (Self)'], pending: false,
            help: SAFETY_UNDECLARED_WITH_LEVELS_HELP
        })
        for (const none of [[], null, undefined]) {
            expect(safetyCellOf({ state: 'UNDECLARED', levels: none, pending: false }))
                .toEqual({ kind: 'UNDECLARED', lines: ['undeclared'], pending: false, help: null })
        }
    })

    it('the issuer class of a level line reads as its label (REQ-9806)', () => {
        expect(columns.safetyLevelLine({ schemeKey: 'IEC-62304', level: 'Class C', issuerClass: 'SELF' })).toBe('IEC-62304: Class C (Self)')
        expect(columns.safetyLevelLine({ schemeKey: 'IEC-62304', level: 'Class C', issuerClass: null })).toBe('IEC-62304: Class C')
    })

    it.each(['DECLARED', 'UNDECLARED', 'NOT_COUNTED'])('pending shows in %s', (state) => {
        expect(safetyCellOf({ state, levels, pending: true }).pending).toBe(true)
        expect(safetyCellOf({ state, levels, pending: false }).pending).toBe(false)
    })

    it('pending is false for null safety', () => {
        expect(safetyCellOf(null).pending).toBe(false)
    })
})

describe('safetyIncompleteText', () => {
    it('null and [] give no line', () => {
        expect(safetyIncompleteText(null)).toBeNull()
        expect(safetyIncompleteText([])).toBeNull()
    })

    it('one phrase per reason the tab knows (REQ-9811)', () => {
        expect(Object.keys(SAFETY_INCOMPLETE_PHRASES)).toEqual([...INCOMPLETE_REASONS])
    })

    it('one reason', () => {
        expect(safetyIncompleteText(['INVENTORY_PENDING'])).toBe('Safety levels may be incomplete: an SBOM is still being processed.')
    })

    it('all five out of order give the enum order, joined, one period', () => {
        expect(safetyIncompleteText(['READ_CAP', 'INVENTORY_PENDING', 'HIDDEN_RELEASES', 'INVENTORY_NOT_ANALYSABLE', 'CONSTITUENT_CAP']))
            .toBe('Safety levels may be incomplete: some component releases are not visible to you; not every component '
                + 'release was evaluated; an SBOM is still being processed; a BOM document could not be analysed; some '
                + 'releases have more levels than can be listed.')
    })

    it('skips an unknown value, and names no Safety Context tab', () => {
        expect(safetyIncompleteText(['SOMETHING_NEW'])).toBeNull()
        expect(safetyIncompleteText(['SOMETHING_NEW', 'READ_CAP'])).toBe(
            'Safety levels may be incomplete: some releases have more levels than can be listed.')
        const all = safetyIncompleteText(Object.keys(SAFETY_INCOMPLETE_PHRASES)) as string
        expect(all).not.toMatch(/Safety Context/)
    })
})

describe('sbomComponentGraphRoute (REQ-7107)', () => {
    it('by sbomComponentUuid, else component.uuid', () => {
        expect(sbomComponentGraphRoute('rel-1', { sbomComponentUuid: 'sc-1', component: { uuid: 'c-1' } }))
            .toEqual({ name: 'SbomComponentGraph', params: { releaseUuid: 'rel-1', sbomComponentUuid: 'sc-1' } })
        expect(sbomComponentGraphRoute('rel-1', { component: { uuid: 'c-1' } }))
            .toEqual({ name: 'SbomComponentGraph', params: { releaseUuid: 'rel-1', sbomComponentUuid: 'c-1' } })
    })

    it('null for a missing release or component id', () => {
        expect(sbomComponentGraphRoute(undefined, { sbomComponentUuid: 'sc-1' })).toBeNull()
        expect(sbomComponentGraphRoute('rel-1', { component: {} })).toBeNull()
        expect(sbomComponentGraphRoute('rel-1', null)).toBeNull()
    })
})

// u7: the docs passages quote the strings above (imported, not retyped).
function docsPage (name: string): string {
    return readFileSync(fileURLToPath(new URL(`../../../documentation_site/docs/workflows/${name}`, import.meta.url)), 'utf8')
}

function section (text: string, heading: string): string {
    const start = text.indexOf(heading)
    expect(start).toBeGreaterThanOrEqual(0)
    const next = text.indexOf('\n#', start + heading.length)
    return next < 0 ? text.slice(start) : text.slice(start, next)
}

describe('docs of the SBOM list columns (REQ-7113)', () => {
    const attestation = docsPage('sbom-support-attestation.md')
    const safety = docsPage('safety-context.md')

    it('sbom-support-attestation.md names the six option labels, the bulk line and the anchor', () => {
        for (const o of [...FINDINGS_FILTER_OPTIONS, ...SAFETY_FILTER_OPTIONS]) expect(attestation).toContain(o.label)
        expect(attestation).toContain(BULK_NEEDS_ALL_TEXT)
        expect(attestation).toContain('./safety-context#sbom-list')
    })

    it('safety-context.md has the sbom-list section with the cell texts and the five phrases', () => {
        expect(safety).toContain('{#sbom-list}')
        const s = section(safety, '### On the SBOM components list {#sbom-list}')
        expect(s).toContain(SAFETY_UNDECLARED_TEXT)
        expect(s).toContain(SAFETY_PENDING_TEXT)
        expect(s).toContain(SAFETY_NOT_COUNTED_HELP)
        expect(s).toContain(SAFETY_UNDECLARED_WITH_LEVELS_HELP)
        expect(s).toContain(SAFETY_INCOMPLETE_PREFIX.trimEnd())
        for (const p of Object.values(SAFETY_INCOMPLETE_PHRASES)) expect(s).toContain(p)
        expect(safety).not.toContain('The Safety Context tab gives the details')
    })

    it('neither new passage holds a banned word', () => {
        const s = section(safety, '### On the SBOM components list {#sbom-list}')
        const a1 = section(attestation, '## Where it is')
        const a2 = section(attestation, '## Attest many components')
        for (const t of [s, a1, a2]) expect(t).not.toMatch(BANNED)
    })
})
