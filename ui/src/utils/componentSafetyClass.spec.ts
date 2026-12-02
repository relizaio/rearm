import { describe, expect, it } from 'vitest'
import * as M from './componentSafetyClass'
import {
    COMPARISON_NOTE, INCOMPLETE_SUFFIX, LIVE_CLASS_TEXT, NOT_COMPARABLE_SUFFIX, NO_SUPPLIER_LEVEL_INCOMPLETE_TEXT,
    NO_SUPPLIER_LEVEL_TEXT, SUPPLIER_NOT_LOADED_TEXT, SUPPLIER_PREFIX, SUPPLIER_PRODUCT_ONLY_TEXT,
    comparisonLines, defaultScheme, levelOptions, loadComponentSafetyClasses
} from './componentSafetyClass'
import { summaryLine } from './safetyContextView'

// The manufacturer-assigned safety class: helpers of the settings pane and the advisory comparison
// on a release's Safety tab (c1-c6).

const JANE = { scheme: 'IEC-62304', level: 'Class C', declaredByName: 'Jane Roe', declaredAt: '2026-12-01T10:00:00.000Z' }
const JANE_LINE = 'Manufacturer-assigned: Class C (IEC-62304), recorded by Jane Roe on 2026-12-01'
const EXAMPLE_SUMMARY = [
    { schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 2 },
    { schemeKey: 'IEC-61508', level: 'SIL 2', releaseCount: 1 }
]
const IEC62304_B = 'Most stringent accepted supplier-declared, IEC-62304: Class B (2 releases)'
const IEC61508_NC = 'Most stringent accepted supplier-declared, IEC-61508: SIL 2 (1 release); not comparable: no manufacturer-assigned class in this scheme'
const INC = '; incomplete: the most stringent level of this release may be higher than shown'

function V (summary: any[], over: any = {}) {
    return { productView: true, complete: true, incompleteReasons: [], summary, ...over }
}

const REASONS = ['HIDDEN_RELEASES', 'CONSTITUENT_CAP', 'INVENTORY_PENDING', 'INVENTORY_NOT_ANALYSABLE', 'READ_CAP']

// Every c3 output, gathered for c4 and c5.
const outputs: string[][] = []
function lines (current: any[], view: any): string[] {
    const out = comparisonLines(current, view)
    outputs.push(out)
    return out
}

describe('c1 defaultScheme', () => {
    it('preselects IEC 62304 for a medical device only', () => {
        expect(defaultScheme('MEDICAL_UNTRACKED')).toBe('IEC_62304')
        expect(defaultScheme('MEDICAL_TRACKED')).toBe('IEC_62304')
        for (const v of ['NONE', '', null, undefined]) expect(defaultScheme(v as any)).toBeNull()
    })
})

describe('c2 levelOptions', () => {
    it('lists the levels of each scheme in its own spelling', () => {
        expect(levelOptions('IEC_62304')).toEqual(['Class A', 'Class B', 'Class C'])
        expect(levelOptions('IEC_61508')).toEqual(['SIL 1', 'SIL 2', 'SIL 3', 'SIL 4'])
        expect(levelOptions('ISO_26262')).toEqual(['QM', 'ASIL A', 'ASIL B', 'ASIL C', 'ASIL D'])
        expect(levelOptions(null)).toEqual([])
        expect(levelOptions('DO_178C')).toEqual([])
    })
})

describe('c3 comparisonLines', () => {
    it('c3a the example, complete', () => {
        expect(lines([JANE], V(EXAMPLE_SUMMARY))).toEqual([JANE_LINE, IEC62304_B, IEC61508_NC])
    })

    it('c3b an empty summary of a complete view names the pending caveat', () => {
        expect(lines([JANE], V([]))).toEqual([JANE_LINE,
            'No accepted supplier-declared level applies to this release; levels still pending review are not counted.'])
    })

    it('c3c every incomplete reason, and a missing or false complete, qualify every supplier line', () => {
        const expected = [JANE_LINE, IEC62304_B + INC, IEC61508_NC + INC]
        for (const r of REASONS) {
            expect(lines([JANE], V(EXAMPLE_SUMMARY, { complete: false, incompleteReasons: [r] }))).toEqual(expected)
        }
        expect(lines([JANE], V(EXAMPLE_SUMMARY, { complete: false, incompleteReasons: [] }))).toEqual(expected)
        const absent: any = V(EXAMPLE_SUMMARY)
        delete absent.complete
        expect(lines([JANE], absent)).toEqual(expected)
        // a listed reason with complete true still counts as incomplete
        expect(lines([JANE], V(EXAMPLE_SUMMARY, { incompleteReasons: ['READ_CAP'] }))).toEqual(expected)
    })

    it('c3d an empty summary of an incomplete view', () => {
        const out = lines([JANE], V([], { complete: false, incompleteReasons: ['HIDDEN_RELEASES'] }))
        expect(out).toEqual([JANE_LINE, NO_SUPPLIER_LEVEL_INCOMPLETE_TEXT])
        expect(out).not.toContain(NO_SUPPLIER_LEVEL_TEXT)
    })

    it('c3d2 a view with no summary field at all is treated as an empty summary (fail-closed)', () => {
        const noSummary: any = { productView: true, complete: true, incompleteReasons: [] }
        delete noSummary.summary
        expect(lines([JANE], noSummary)).toEqual([JANE_LINE, NO_SUPPLIER_LEVEL_TEXT])
    })

    it('c3e a level-null entry of the declared scheme is shown, without suffix', () => {
        expect(lines([JANE], V([{ schemeKey: 'IEC-62304', level: null, unrankedLevels: ['Class X'] }])))
            .toEqual([JANE_LINE, 'Most stringent accepted supplier-declared, IEC-62304: cannot be ranked (Class X)'])
    })

    it('c3f a ranked entry with unranked levels', () => {
        expect(lines([JANE], V([{ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1, unrankedLevels: ['Class X'] }])))
            .toEqual([JANE_LINE, 'Most stringent accepted supplier-declared, IEC-62304: Class B (1 release); also cannot be ranked: Class X'])
    })

    it('c3g a carried-only entry', () => {
        expect(lines([JANE], V([{ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1, fromCarriedOnly: true }])))
            .toEqual([JANE_LINE, 'Most stringent accepted supplier-declared, IEC-62304: Class B (1 release) - carried from a previous package version'])
    })

    it('c3h not a product view: one fixed line, no summary line', () => {
        const out = lines([JANE], { productView: false, complete: true, incompleteReasons: [], summary: EXAMPLE_SUMMARY })
        expect(out).toEqual([JANE_LINE, SUPPLIER_PRODUCT_ONLY_TEXT])
        expect(out.some(l => l.includes('Most stringent'))).toBe(false)
    })

    it('c3i no view', () => {
        expect(lines([JANE], null)).toEqual([JANE_LINE, SUPPLIER_NOT_LOADED_TEXT])
        expect(lines([JANE], undefined)).toEqual([JANE_LINE, SUPPLIER_NOT_LOADED_TEXT])
    })

    it('c3j a custom scheme is never comparable', () => {
        const s = { schemeKey: 'CUSTOM:acme', level: null, releaseCount: 0, unrankedLevels: ['Gold'] }
        expect(lines([JANE], V([s]))).toEqual([JANE_LINE, SUPPLIER_PREFIX + summaryLine(s) + NOT_COMPARABLE_SUFFIX])
    })

    it('c3k unknown user and an unreadable date', () => {
        const out = lines([{ ...JANE, declaredByName: null, declaredAt: 'garbage' }], V([]))
        expect(out[0]).toBe('Manufacturer-assigned: Class C (IEC-62304), recorded by unknown user on date unknown')
        expect(out[0].startsWith('Manufacturer-assigned: ')).toBe(true)
        expect(out[0]).not.toContain('Declared')
    })

    it('c3l every supplier summary line says accepted, and the empty texts and note say pending is not counted', () => {
        const supplier = [
            ...comparisonLines([JANE], V(EXAMPLE_SUMMARY)).slice(1),
            ...REASONS.flatMap(r => comparisonLines([JANE], V(EXAMPLE_SUMMARY, { complete: false, incompleteReasons: [r] })).slice(1)),
            ...comparisonLines([JANE], V([{ schemeKey: 'IEC-62304', level: null, unrankedLevels: ['Class X'] }])).slice(1),
            ...comparisonLines([JANE], V([{ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1, unrankedLevels: ['Class X'] }])).slice(1),
            ...comparisonLines([JANE], V([{ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1, fromCarriedOnly: true }])).slice(1)
        ]
        expect(supplier.length).toBe(15)
        for (const l of supplier) expect(l.startsWith('Most stringent accepted supplier-declared, ')).toBe(true)
        for (const t of [NO_SUPPLIER_LEVEL_TEXT, NO_SUPPLIER_LEVEL_INCOMPLETE_TEXT, COMPARISON_NOTE]) {
            expect(t).toContain('pending review are not counted')
        }
    })

    it('several manufacturer classes come first, in their order', () => {
        const sil = { scheme: 'IEC-61508', level: 'SIL 3', declaredByName: 'Joe', declaredAt: '2026-11-30T23:59:59.999Z' }
        expect(lines([JANE, sil], V(EXAMPLE_SUMMARY))).toEqual([JANE_LINE,
            'Manufacturer-assigned: SIL 3 (IEC-61508), recorded by Joe on 2026-11-30',
            IEC62304_B, 'Most stringent accepted supplier-declared, IEC-61508: SIL 2 (1 release)'])
    })
})

const exportedStrings = Object.values(M).filter((v): v is string => typeof v === 'string')

describe('c4 no verdict', () => {
    const VERDICT = /\b(higher|lower|above|below|exceeds|meets|sufficient|insufficient|compliant|pass|fail|ok)\b/i

    it('no c3 output, nor the live text or the note, carries a verdict word', () => {
        expect(outputs.length).toBeGreaterThan(10)
        for (const s of [...outputs.flat(), LIVE_CLASS_TEXT, COMPARISON_NOTE]) {
            expect(VERDICT.test(s.split(INCOMPLETE_SUFFIX).join('')), s).toBe(false)
        }
    })

    it('INCOMPLETE_SUFFIX is the only exported text containing "higher"', () => {
        expect(exportedStrings.filter(s => /higher/i.test(s))).toEqual([INCOMPLETE_SUFFIX])
    })
})

describe('c5 banned words', () => {
    const BANNED = /\b(approved|signed|certified)\b/i

    it('the matcher is whole-word', () => {
        expect(BANNED.test('Safety class (manufacturer-assigned)')).toBe(false)
        expect(BANNED.test('The class you assign to this item')).toBe(false)
        expect(BANNED.test('it was signed by QA')).toBe(true)
        expect(BANNED.test('Approved')).toBe(true)
        expect(BANNED.test('certified')).toBe(true)
    })

    it('no exported text, pane text or comparison line carries one', () => {
        const pane = ['Scheme', 'Level', 'Declared by', 'Declared at', 'Reason', 'Risk file reference',
            'Risk file reference (optional)', 'IEC 62304', 'IEC 61508', 'ISO 26262']
        expect(exportedStrings.length).toBeGreaterThan(15)
        for (const s of [...exportedStrings, ...pane, ...outputs.flat()]) expect(BANNED.test(s), s).toBe(false)
    })
})

describe('c6 loadComponentSafetyClasses', () => {
    const driftError = () => Object.assign(new Error('Validation error'), {
        graphQLErrors: [{ message: "Validation error (FieldUndefined@[componentSafetyClasses]) : Field 'componentSafetyClasses'"
            + " in type 'Query' is undefined", extensions: { classification: 'ValidationError' } }]
    })

    it('a backend without the field is unsupported', async () => {
        const client = { query: async () => { throw driftError() } }
        expect(await loadComponentSafetyClasses(client, 'c1')).toEqual({ supported: false, data: null })
    })

    it('a network error rejects', async () => {
        const client = { query: async () => { throw new TypeError('Failed to fetch') } }
        await expect(loadComponentSafetyClasses(client, 'c1')).rejects.toThrow('Failed to fetch')
    })

    it('success gives the data, read with no-cache', async () => {
        const data = { component: 'c1', canDeclare: true, current: [JANE], history: [JANE] }
        let opts: any
        const client = { query: async (o: any) => { opts = o; return { data: { componentSafetyClasses: data } } } }
        expect(await loadComponentSafetyClasses(client, 'c1')).toEqual({ supported: true, data })
        expect(opts.variables).toEqual({ component: 'c1' })
        expect(opts.fetchPolicy).toBe('no-cache')
    })
})
