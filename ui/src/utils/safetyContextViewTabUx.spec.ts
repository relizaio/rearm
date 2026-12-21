// SAFE-69 x1-x10: the Safety tab UX pass texts of safetyContextView: the count line's label for the
// release's own SBOM entries (selfCountLabel through undeclaredCountText), the summary card on a
// release that is not a product (summaryLine, emptySummaryText) and the proposal help texts.
import { describe, expect, it } from 'vitest'
import {
    LEVEL_CHANGE_HELP, NOT_ANALYSABLE_COUNT_QUALIFIER, PENDING_HELP, WHY_HELP, emptySummaryText, selfCountLabel, summaryLine,
    undeclaredCountText
} from './safetyContextView'

const CARRIED = '; levels carried from a previous package version are not counted'

function V (m: any, n: any, self: any, selfUndeclared: any, over: any = {}) {
    const v: any = { productView: false, inventoryComponentCount: m, undeclaredComponentCount: n, incompleteReasons: [], ...over }
    if (self !== undefined) v.selfComponentCount = self
    if (selfUndeclared !== undefined) v.selfUndeclaredComponentCount = selfUndeclared
    return v
}

describe('selfCountLabel through undeclaredCountText (SAFE-69 d3)', () => {
    it('x1 one own entry among the undeclared, not a product', () => {
        expect(undeclaredCountText(V(4, 3, 1, 1))).toBe('3 of 4 components declare no safety level of their own (incl. this release)' + CARRIED)
        expect(selfCountLabel(V(4, 3, 1, 1))).toBe(' (incl. this release)')
    })

    it('x1b the worked example 3.3.0: its own entry declares a level, so no label', () => {
        expect(undeclaredCountText(V(2, 1, 1, 0))).toBe('1 of 2 components declares no safety level of its own' + CARRIED)
        expect(undeclaredCountText(V(2, 1, 1, 0, { incompleteReasons: ['INVENTORY_NOT_ANALYSABLE'] })))
            .toBe('1 of 2 components declares no safety level of its own' + CARRIED + '; ' + NOT_ANALYSABLE_COUNT_QUALIFIER)
    })

    it('x2 every own entry among the undeclared: two for this release, one and three for component releases', () => {
        expect(undeclaredCountText(V(10, 5, 2, 2))).toBe('5 of 10 components declare no safety level of their own (incl. 2 entries for this release)' + CARRIED)
        expect(undeclaredCountText(V(10, 5, 1, 1, { productView: true })))
            .toBe('5 of 10 components declare no safety level of their own (incl. 1 entry for a component release)' + CARRIED)
        expect(undeclaredCountText(V(10, 5, 3, 3, { productView: true })))
            .toBe('5 of 10 components declare no safety level of their own (incl. 3 entries for component releases)' + CARRIED)
    })

    it('x2b some own entries among the undeclared; none of them gives no label', () => {
        expect(undeclaredCountText(V(10, 5, 2, 1)))
            .toBe('5 of 10 components declare no safety level of their own (incl. 1 of the 2 entries for this release)' + CARRIED)
        expect(undeclaredCountText(V(10, 5, 3, 1, { productView: true })))
            .toBe('5 of 10 components declare no safety level of their own (incl. 1 of the 3 entries for component releases)' + CARRIED)
        expect(undeclaredCountText(V(10, 5, 3, 2, { productView: true })))
            .toBe('5 of 10 components declare no safety level of their own (incl. 2 of the 3 entries for component releases)' + CARRIED)
        expect(undeclaredCountText(V(10, 5, 2, 0))).toBe('5 of 10 components declare no safety level of their own' + CARRIED)
        expect(undeclaredCountText(V(10, 5, 1, 0, { productView: true }))).toBe('5 of 10 components declare no safety level of their own' + CARRIED)
        expect(undeclaredCountText(V(10, 5, 3, 0, { productView: true }))).toBe('5 of 10 components declare no safety level of their own' + CARRIED)
    })

    it('x3 the label comes before the not-analysable qualifier', () => {
        expect(undeclaredCountText(V(10, 5, 2, 2, { productView: true, incompleteReasons: ['INVENTORY_NOT_ANALYSABLE'] })))
            .toBe('5 of 10 components declare no safety level of their own (incl. 2 entries for component releases)' + CARRIED + '; packages listed only'
                + ' in a BOM document that could not be analysed are not counted')
    })

    it('x4 no label for a self count that is 0, missing or not a finite number', () => {
        const base = '3 of 4 components declare no safety level of their own' + CARRIED
        for (const self of [0, null, undefined, NaN, Infinity, '1', -1]) {
            expect(undeclaredCountText(V(4, 3, self, 1)), String(self)).toBe(base)
        }
    })

    it('x5 no line without packages; one of one with the label', () => {
        expect(undeclaredCountText(V(0, 0, 1, 1))).toBeNull()
        expect(undeclaredCountText(V(1, 1, 1, 1))).toBe('1 of 1 component declares no safety level of its own (incl. this release)' + CARRIED)
    })

    it('x10 no label for an undeclared self count that is missing, not a number or out of range', () => {
        const base = '3 of 4 components declare no safety level of their own' + CARRIED
        for (const u of [null, undefined, NaN, '1', -1, 2]) {
            expect(undeclaredCountText(V(4, 3, 1, u)), String(u)).toBe(base)
        }
        expect(undeclaredCountText(V(3, 0, 1, 1))).toBe('0 of 3 components declare no safety level of their own')
        expect(undeclaredCountText(V(1, 1, 2, 1))).toBe('1 of 1 component declares no safety level of its own' + CARRIED)
    })
})

describe('summary card on a release that is not a product (SAFE-69 d4)', () => {
    it('x6 summaryLine with productView false', () => {
        expect(summaryLine({ schemeKey: 'IEC-62304', level: 'Class C', releaseCount: 1, unrankedLevels: [] }, false))
            .toBe('IEC-62304: Class C')
        expect(summaryLine({ schemeKey: 'ISO-26262', level: 'ASIL D', releaseCount: 1, fromCarriedOnly: true }, false))
            .toBe('ISO-26262: ASIL D - carried from a previous package version')
        expect(summaryLine({ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1, unrankedLevels: ['Class X', 'custom'] }, false))
            .toBe('IEC-62304: Class B; also cannot be ranked: Class X, custom')
        expect(summaryLine({ schemeKey: 'CUSTOM:acme', level: null, unrankedLevels: ['Gold'] }, false)).toBe('CUSTOM:acme: unranked scheme (Gold)')
        expect(summaryLine({ schemeKey: 'IEC-62304', level: null, unrankedLevels: ['Class X'] }, false))
            .toBe('IEC-62304: cannot be ranked (Class X)')
    })

    it('x7 summaryLine without the argument and with true is unchanged', () => {
        const s = { schemeKey: 'IEC-62304', level: 'Class C', releaseCount: 1, unrankedLevels: [] }
        expect(summaryLine(s)).toBe('IEC-62304: Class C (1 release)')
        expect(summaryLine(s, true)).toBe('IEC-62304: Class C (1 release)')
        expect(summaryLine({ ...s, releaseCount: 2 }, true)).toBe('IEC-62304: Class C (2 releases)')
    })

    it('x8 emptySummaryText for both views', () => {
        expect(emptySummaryText(true, false)).toBe('No safety integrity levels apply to this release.')
        expect(emptySummaryText(false, false))
            .toBe('No safety integrity levels are shown, but the levels of this release are incomplete: some may be missing.')
        expect(emptySummaryText(true)).toBe('No safety integrity levels apply to this product release or its component releases.')
        expect(emptySummaryText(false)).toBe('No safety integrity levels are visible to you.')
        expect(emptySummaryText(true, true)).toBe('No safety integrity levels apply to this product release or its component releases.')
    })
})

describe('proposal help texts (SAFE-69 d8)', () => {
    it('x9 the Change, PENDING and Why help', () => {
        expect(Object.keys(LEVEL_CHANGE_HELP)).toEqual(['NEW', 'UNCHANGED', 'UPGRADE', 'DOWNGRADE', 'UNCOMPARABLE'])
        expect(LEVEL_CHANGE_HELP.NEW).toBe('New: no current level of this package was found to compare with.')
        expect(LEVEL_CHANGE_HELP.UNCHANGED).toBe('Unchanged: the same level as the current one.')
        expect(LEVEL_CHANGE_HELP.UPGRADE).toBe('Raised: higher than the current level.')
        expect(LEVEL_CHANGE_HELP.DOWNGRADE).toBe('Lower than the current level: always staged for review; accepting it needs a comment.')
        expect(LEVEL_CHANGE_HELP.UNCOMPARABLE).toBe('Not comparable with the current level (a custom scheme, unrecognised level text'
            + ' or an ASIL decomposition): always staged for review; accepting it needs a comment.')
        expect(PENDING_HELP).toBe('Pending: waiting for a reviewer to accept or reject it. It does not count on the Safety Context'
            + ' tab until it is accepted.')
        expect(WHY_HELP).toBe('Why the level was staged for review (held until a reviewer accepts or rejects it) or accepted'
            + ' automatically. "Staged by the upload\'s import mode" means the upload asked for every level to be reviewed.')
    })

    it('no new text carries a banned word', () => {
        const BANNED = /\b(approved|signed|certified|critical)\b/i
        const texts = [...Object.values(LEVEL_CHANGE_HELP), PENDING_HELP, WHY_HELP, emptySummaryText(true, false),
            emptySummaryText(false, false), selfCountLabel(V(4, 3, 1, 1)), selfCountLabel(V(10, 5, 3, 2, { productView: true }))]
        for (const t of texts) expect(BANNED.test(t), t).toBe(false)
    })
})
