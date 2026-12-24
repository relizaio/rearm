import { describe, expect, it } from 'vitest'
import * as M from './componentSafetyClass'
import { ALSO_CANNOT_BE_RANKED_TEXT, CANNOT_BE_RANKED_TEXT } from './safetyContextView'
import {
    CLASS_COLUMN_PARTS, CLASS_COLUMN_SCHEME, CLASS_COLUMN_YOURS, CLASS_NONE, COMPARISON_BUTTON, COMPARISON_NOTE, GAP_LINE,
    LIVE_CLASS_TEXT, PARTS_INCOMPLETE_SUFFIX, PARTS_NONE, PARTS_NOT_LOADED, PARTS_OWN_ENTRY_SUFFIX,
    comparisonRows, defaultScheme, levelOptions, loadComponentSafetyClasses, type ComparisonRow
} from './componentSafetyClass'

// The manufacturer-assigned safety class: helpers of the settings pane and the advisory comparison
// on a release's Safety tab (c1, c2, c4-c6; SAFE-69 y1-y12 for the comparison table).

const JANE = { scheme: 'IEC-62304', level: 'Class C', declaredByName: 'Jane Roe', declaredAt: '2026-12-01T10:00:00.000Z' }
const JANE_DETAIL = 'recorded by Jane Roe on 2026-12-01 10:00 UTC'
const EXAMPLE_SUMMARY = [
    { schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 2 },
    { schemeKey: 'IEC-61508', level: 'SIL 2', releaseCount: 1 }
]
const INC = ' (incomplete: may be higher)'

function V (summary: any[], over: any = {}) {
    return { productView: true, complete: true, incompleteReasons: [], summary, ...over }
}

const REASONS = ['HIDDEN_RELEASES', 'CONSTITUENT_CAP', 'INVENTORY_PENDING', 'INVENTORY_NOT_ANALYSABLE', 'READ_CAP']

function row (scheme: string, yours: string, yoursDetail: string | null, parts: string): ComparisonRow {
    return { scheme, yours, yoursDetail, parts }
}

// Every comparison cell text, gathered for c4 and c5.
const outputs: string[][] = []
function rows (current: any[], view: any): ComparisonRow[] {
    const out = comparisonRows(current, view)
    outputs.push(out.flatMap(r => [r.scheme, r.yours, r.yoursDetail ?? '', r.parts]))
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

describe('y comparisonRows (SAFE-69)', () => {
    const EXAMPLE_ROWS = [row('IEC-62304', 'Class C', JANE_DETAIL, 'Class B'), row('IEC-61508', 'none declared', null, 'SIL 2')]

    it('y1 the example on a product view', () => {
        expect(rows([JANE], V(EXAMPLE_SUMMARY))).toEqual(EXAMPLE_ROWS)
    })

    it('y2 the same rows on a component view: no product-only text', () => {
        expect(rows([JANE], V(EXAMPLE_SUMMARY, { productView: false }))).toEqual(EXAMPLE_ROWS)
    })

    it('y3 an empty summary of a complete view', () => {
        expect(rows([JANE], V([]))).toEqual([row('IEC-62304', 'Class C', JANE_DETAIL,
            'none accepted; pending levels are not counted')])
        const noSummary: any = { productView: true, complete: true, incompleteReasons: [] }
        expect(rows([JANE], noSummary)).toEqual([row('IEC-62304', 'Class C', JANE_DETAIL, PARTS_NONE)])
    })

    it('y4 every incomplete reason, a false or missing complete: every parts cell ends with the suffix', () => {
        const expected = [row('IEC-62304', 'Class C', JANE_DETAIL, 'Class B' + INC), row('IEC-61508', CLASS_NONE, null, 'SIL 2' + INC)]
        for (const r of REASONS) {
            expect(rows([JANE], V(EXAMPLE_SUMMARY, { complete: false, incompleteReasons: [r] }))).toEqual(expected)
        }
        expect(rows([JANE], V(EXAMPLE_SUMMARY, { complete: false, incompleteReasons: [] }))).toEqual(expected)
        const absent: any = V(EXAMPLE_SUMMARY)
        delete absent.complete
        expect(rows([JANE], absent)).toEqual(expected)
        expect(rows([JANE], V(EXAMPLE_SUMMARY, { incompleteReasons: ['READ_CAP'] }))).toEqual(expected)
        expect(rows([JANE], V([], { complete: false, incompleteReasons: ['HIDDEN_RELEASES'] })))
            .toEqual([row('IEC-62304', 'Class C', JANE_DETAIL, 'none accepted; pending levels are not counted (incomplete: may be higher)')])
    })

    it('y5 no view: every parts cell not loaded, never incomplete', () => {
        for (const v of [null, undefined]) {
            expect(rows([JANE, { ...JANE, scheme: 'ISO-26262', level: 'ASIL D' }], v)).toEqual([
                row('IEC-62304', 'Class C', JANE_DETAIL, 'not loaded'),
                row('ISO-26262', 'ASIL D', JANE_DETAIL, PARTS_NOT_LOADED)])
        }
    })

    it('y6 carried, extra unranked, custom with and without levels, predefined with no ranked level', () => {
        const cell = (s: any) => rows([], V([s]))[0].parts
        expect(cell({ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1, fromCarriedOnly: true }))
            .toBe('Class B, carried from a previous package version')
        expect(cell({ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1, unrankedLevels: ['Class X', 'custom'] }))
            .toBe('Class B; also cannot be ranked: Class X, custom')
        expect(cell({ schemeKey: 'CUSTOM:acme', level: null, unrankedLevels: ['Gold', 'Silver'] })).toBe('unranked scheme (Gold, Silver)')
        expect(cell({ schemeKey: 'CUSTOM:acme', level: null, unrankedLevels: [] })).toBe('unranked scheme')
        expect(cell({ schemeKey: 'IEC-62304', level: null, unrankedLevels: ['Class X'] })).toBe('cannot be ranked (Class X)')
    })

    it('y7 unknown user and an unreadable date', () => {
        expect(rows([{ ...JANE, declaredByName: null, declaredAt: 'garbage' }], V([]))[0].yoursDetail)
            .toBe('recorded by unknown user on date unknown')
    })

    it('y8 classes in the order given, then the other summary schemes in summary order, no duplicate', () => {
        const iso = { scheme: 'ISO-26262', level: 'ASIL B', declaredByName: 'Joe', declaredAt: '2026-11-30T23:59:59.999Z' }
        const summary = [
            { schemeKey: 'CUSTOM:z', level: null, unrankedLevels: ['Z1'] },
            { schemeKey: 'IEC-61508', level: 'SIL 2', releaseCount: 1 },
            { schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1 }
        ]
        expect(rows([iso, JANE], V(summary)).map(r => r.scheme)).toEqual(['ISO-26262', 'IEC-62304', 'CUSTOM:z', 'IEC-61508'])
    })

    it('y9 many schemes and a 200-character custom scheme key', () => {
        const longKey = 'CUSTOM:' + 'x'.repeat(193)
        expect(longKey.length).toBe(200)
        const classes = ['IEC-62304', 'IEC-61508', 'ISO-26262'].map(scheme => ({ ...JANE, scheme }))
        const summary = [longKey, ...Array.from({ length: 11 }, (_, i) => `CUSTOM:s${i}`)]
            .map(schemeKey => ({ schemeKey, level: null, unrankedLevels: ['L'] }))
        const out = rows(classes, V(summary))
        expect(out.length).toBe(15)
        expect(out[3].scheme).toBe(longKey)
    })

    it('y10 the constants', () => {
        expect(CLASS_COLUMN_SCHEME).toBe('Scheme')
        expect(CLASS_COLUMN_YOURS).toBe('Your class')
        expect(CLASS_COLUMN_PARTS).toBe('Parts declare (most stringent)')
        expect(GAP_LINE).toBe('ReARM shows the gap; your risk file decides.')
        expect(COMPARISON_BUTTON).toBe('About this comparison')
        expect(PARTS_OWN_ENTRY_SUFFIX).toBe('; for this release itself, not a part')
        expect(CLASS_NONE).toBe('none declared')
        expect(PARTS_NONE).toBe('none accepted; pending levels are not counted')
        expect(PARTS_INCOMPLETE_SUFFIX).toBe(' (incomplete: may be higher)')
        expect(PARTS_NOT_LOADED).toBe('not loaded')
        expect(LIVE_CLASS_TEXT).toBe('The current class of the component or product this release belongs to, read now: it was not'
            + ' recorded with this release. An FDA premarket package keeps the class current when it was built, in its'
            + ' internal/ folder.')
        expect(COMPARISON_NOTE).toBe('Shown side by side only: ReARM draws no conclusion from these values, and levels of'
            + ' different schemes are not comparable. Supplier levels still pending review are not counted.')
    })

    it('y11 a component view whose top level comes only from the release itself', () => {
        const own = { schemeKey: 'IEC-62304', level: 'Class C', releaseCount: 1, fromOwnEntryOnly: true }
        expect(rows([JANE], V([own], { productView: false }))[0].parts).toBe('Class C; for this release itself, not a part')
        expect(rows([JANE], V([{ ...own, fromOwnEntryOnly: false }], { productView: false }))[0].parts).toBe('Class C')
        const absent: any = { ...own }
        delete absent.fromOwnEntryOnly
        expect(rows([JANE], V([absent], { productView: false }))[0].parts).toBe('Class C')
    })

    it('y12 the own-entry mark with incomplete, carried and unranked-only entries', () => {
        const own = { schemeKey: 'IEC-62304', level: 'Class C', releaseCount: 1, fromOwnEntryOnly: true }
        expect(rows([JANE], V([own], { productView: false, complete: false, incompleteReasons: ['INVENTORY_PENDING'] }))[0].parts)
            .toBe('Class C; for this release itself, not a part (incomplete: may be higher)')
        expect(rows([JANE], V([{ ...own, fromCarriedOnly: true }], { productView: false }))[0].parts)
            .toBe('Class C, carried from a previous package version; for this release itself, not a part')
        expect(rows([JANE], V([{ ...own, level: null, unrankedLevels: ['Class X'] }], { productView: false }))[0].parts)
            .toBe('cannot be ranked (Class X); for this release itself, not a part')
        // never on the cells without an entry
        expect(rows([JANE], V([], { productView: false }))[0].parts).toBe(PARTS_NONE)
        expect(rows([JANE], null)[0].parts).toBe(PARTS_NOT_LOADED)
    })
})

const exportedStrings = Object.values(M).filter((v): v is string => typeof v === 'string')

describe('c4 no verdict', () => {
    const VERDICT = /\b(higher|lower|above|below|exceeds|meets|sufficient|insufficient|compliant|pass|fail|ok)\b/i

    it('no comparison cell, nor the live text, the note or the gap line, carries a verdict word', () => {
        expect(outputs.length).toBeGreaterThan(10)
        for (const s of [...outputs.flat(), LIVE_CLASS_TEXT, COMPARISON_NOTE, GAP_LINE]) {
            expect(VERDICT.test(s.split(PARTS_INCOMPLETE_SUFFIX).join('')), s).toBe(false)
        }
    })

    it('PARTS_INCOMPLETE_SUFFIX is the only exported text containing "higher"', () => {
        expect(exportedStrings.filter(s => /higher/i.test(s))).toEqual([PARTS_INCOMPLETE_SUFFIX])
    })
})

describe('c5 banned words', () => {
    const BANNED = /\b(approved|signed|certified|critical)\b/i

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

describe('shared wording and time form (REQ-9809, REQ-9814)', () => {
    it('dateOf prints the instant to the minute in UTC', () => {
        expect(M.dateOf('2026-11-28T18:34:18Z')).toBe('2026-11-28 18:34 UTC')
        for (const v of [null, undefined, '', 'soon']) expect(M.dateOf(v)).toBe(M.DATE_UNKNOWN)
    })

    it('the comparison and the summary card share the wording of unranked levels', () => {
        expect(M.PARTS_CANNOT_BE_RANKED).toBe(CANNOT_BE_RANKED_TEXT)
        expect(M.PARTS_ALSO_CANNOT_BE_RANKED).toBe(ALSO_CANNOT_BE_RANKED_TEXT)
    })
})
