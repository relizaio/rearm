import { describe, expect, it } from 'vitest'
import {
    walkedRowOf, forecastSweep, eosSweepCountLine, bulkConfirmSkipLine, bulkConfirmWithdrawnLine, bulkResultWithdrawnLine
} from './bulkSweepForecast'
import type { SweepForm, WalkedRow } from './bulkSweepForecast'
import type { SupportSweepKind } from './bulkNeeds'
import { justifiedUnknownLabel } from './justifiedUnknownLabels'

// FDAW-377 architecture-2.md 3.5: the 11-row fixture and the four sweeps.
const ROWS: Record<string, WalkedRow> = {
    wd0: { eos: 'DATE', withdrawn: true, attested: false },
    wd1: { eos: 'DATE', withdrawn: true, attested: false },
    wu0: { eos: 'UNKNOWN', withdrawn: true, attested: false },
    wn0: { eos: null, withdrawn: true, attested: false },
    nd0: { eos: 'DATE', withdrawn: false, attested: false },
    nd1: { eos: 'DATE', withdrawn: false, attested: false },
    nd2: { eos: 'DATE', withdrawn: false, attested: false },
    nn0: { eos: null, withdrawn: false, attested: false },
    ad0: { eos: 'DATE', withdrawn: false, attested: true },
    ad1: { eos: 'DATE', withdrawn: false, attested: true },
    an0: { eos: null, withdrawn: false, attested: true }
}
const IDS = Object.keys(ROWS)
const T = IDS.length

const LEVEL_PLAIN: SweepForm = { endOfSupportMode: 'DATE', endOfSupportDate: null }
const LEVEL_DATE: SweepForm = { endOfSupportMode: 'DATE', endOfSupportDate: '2030-12-31' }
const LEVEL_UNKNOWN: SweepForm = { endOfSupportMode: 'UNKNOWN', endOfSupportUnknownCode: 'COMMUNITY_PROJECT' }
const UNKNOWN_ONLY: SweepForm = { endOfSupportMode: 'UNKNOWN', endOfSupportUnknownCode: 'COMMUNITY_PROJECT' }

const REVIVED_4 = '4 of them were withdrawn. Attesting them again makes their whole assessment current again: the'
    + ' level, party, justification, dates and justified unknown they held, except what this sweep gives.'

/** A mirror of the server rules of 3.1 (root, unreadable payload and reason rules left out). */
function server (kind: SupportSweepKind, form: SweepForm, r: WalkedRow): string {
    const unknownInForm = form.endOfSupportMode === 'UNKNOWN' && !!form.endOfSupportUnknownCode
    if (kind === 'END_OF_SUPPORT') return r.eos ? 'SKIPPED_HAS_END_OF_SUPPORT' : 'APPLIED'
    if (r.attested && !r.withdrawn) return 'SKIPPED_ATTESTED'
    if (unknownInForm && r.eos === 'DATE') return 'FAILED'
    return 'APPLIED'
}

function outcomes (kind: SupportSweepKind, form: SweepForm): Record<string, number> {
    const out: Record<string, number> = {}
    for (const id of IDS) {
        const o = server(kind, form, ROWS[id])
        out[o] = (out[o] ?? 0) + 1
    }
    return out
}

describe('walkedRowOf', () => {
    it('reads the three facts, never attested on a withdrawn row', () => {
        expect(walkedRowOf({ attestationState: 'WITHDRAWN', endOfSupportDate: '2027-03-31' }, true))
            .toEqual({ eos: 'DATE', withdrawn: true, attested: false })
        expect(walkedRowOf({ attestationState: 'ATTESTED', endOfSupportUnknown: { code: 'COMMUNITY_PROJECT' } }, true))
            .toEqual({ eos: 'UNKNOWN', withdrawn: false, attested: true })
        expect(walkedRowOf(null, false)).toEqual({ eos: null, withdrawn: false, attested: false })
        expect(walkedRowOf({ endOfSupportDate: '2027-03-31', endOfSupportUnknown: { code: 'X' } }, false).eos)
            .toBe('DATE')
    })
})

describe('the 3.5 fixture, four sweeps', () => {
    it('level sweep, no end of support in the form', () => {
        const f = forecastSweep('LEVEL', LEVEL_PLAIN, IDS, ROWS)
        expect(f).toEqual({ write: 8, skipAttested: 3, failDated: 0, skipHeld: 0, skipHeldWithdrawn: 0, revived: 4,
            revivedHeld: 3 })
        expect(`${f.write} of ${T} components will be attested.`).toBe('8 of 11 components will be attested.')
        expect(bulkConfirmSkipLine('LEVEL', f)).toBe('3 are already attested and will be skipped, not rewritten.')
        expect(bulkConfirmWithdrawnLine('LEVEL', LEVEL_PLAIN, f)).toBe(REVIVED_4 + ' 3 of those hold an end of'
            + ' support, which becomes current again as it was entered; to change it, edit each one.')
        const results = IDS.map(id => ({ sbomComponentUuid: id, outcome: server('LEVEL', LEVEL_PLAIN, ROWS[id]) }))
        expect(bulkResultWithdrawnLine(results, ROWS)).toBe('4 of the attested had been withdrawn: they are current'
            + ' again as a whole, except what this sweep gave.')
    })

    it('level sweep with a date', () => {
        const f = forecastSweep('LEVEL', LEVEL_DATE, IDS, ROWS)
        expect(f.write).toBe(8)
        expect(f.skipAttested).toBe(3)
        expect(bulkConfirmWithdrawnLine('LEVEL', LEVEL_DATE, f)).toBe(REVIVED_4 + ' 3 of those hold an end of support,'
            + ' which this sweep replaces with 2030-12-31.')
    })

    it('level sweep with a justified unknown', () => {
        const f = forecastSweep('LEVEL', LEVEL_UNKNOWN, IDS, ROWS)
        expect(f).toEqual({ write: 3, skipAttested: 3, failDated: 5, skipHeld: 0, skipHeldWithdrawn: 0, revived: 2,
            revivedHeld: 1 })
        expect(`${f.write} of ${T} components will be attested.`).toBe('3 of 11 components will be attested.')
        expect(bulkConfirmSkipLine('LEVEL', f)).toBe('3 are already attested and will be skipped, not rewritten. 5 hold'
            + ' an end-of-support date and will fail: a component holds a date or a justified unknown, not both. Edit'
            + ' each one.')
        expect(justifiedUnknownLabel('COMMUNITY_PROJECT')).toBe('Community project, no support commitment')
        expect(bulkConfirmWithdrawnLine('LEVEL', LEVEL_UNKNOWN, f)).toBe('2 of them were withdrawn. Attesting them'
            + ' again makes their whole assessment current again: the level, party, justification, dates and justified'
            + ' unknown they held, except what this sweep gives. 1 of those holds a justified unknown, which this sweep'
            + ' replaces with "Community project, no support commitment".')
        const results = IDS.map(id => ({ sbomComponentUuid: id, outcome: server('LEVEL', LEVEL_UNKNOWN, ROWS[id]) }))
        expect(bulkResultWithdrawnLine(results, ROWS)).toBe('2 of the attested had been withdrawn: they are current'
            + ' again as a whole, except what this sweep gave.')
    })

    it('justified unknown only', () => {
        const f = forecastSweep('END_OF_SUPPORT', UNKNOWN_ONLY, IDS, ROWS)
        expect(f).toEqual({ write: 3, skipAttested: 0, failDated: 0, skipHeld: 8, skipHeldWithdrawn: 3, revived: 1,
            revivedHeld: 0 })
        expect(eosSweepCountLine(f, T)).toBe('3 of 11 components will get the justified unknown; 8 already hold an end'
            + ' of support and will be skipped.')
        expect(bulkConfirmSkipLine('END_OF_SUPPORT', f)).toBeNull()
        expect(bulkConfirmWithdrawnLine('END_OF_SUPPORT', UNKNOWN_ONLY, f)).toBe('1 of them was withdrawn. Attesting it'
            + ' again makes its whole assessment current again: the level, party, justification, dates and justified'
            + ' unknown it held, except what this sweep gives. 3 of the skipped hold it on a withdrawn assessment; edit'
            + ' each one.')
        const results = IDS.map(id => ({ sbomComponentUuid: id, outcome: server('END_OF_SUPPORT', UNKNOWN_ONLY, ROWS[id]) }))
        expect(bulkResultWithdrawnLine(results, ROWS)).toBe('1 of the attested had been withdrawn: it is current again'
            + ' as a whole, except what this sweep gave. 3 of the skipped held it on a withdrawn assessment; edit each one.')
    })

    it('the forecast counts equal a mirror of the server outcomes', () => {
        const sweeps: Array<[SupportSweepKind, SweepForm]> = [
            ['LEVEL', LEVEL_PLAIN], ['LEVEL', LEVEL_DATE], ['LEVEL', LEVEL_UNKNOWN], ['END_OF_SUPPORT', UNKNOWN_ONLY]]
        for (const [kind, form] of sweeps) {
            const f = forecastSweep(kind, form, IDS, ROWS)
            const o = outcomes(kind, form)
            expect(f.write).toBe(o.APPLIED ?? 0)
            expect(f.skipAttested).toBe(o.SKIPPED_ATTESTED ?? 0)
            expect(f.failDated).toBe(o.FAILED ?? 0)
            expect(f.skipHeld).toBe(o.SKIPPED_HAS_END_OF_SUPPORT ?? 0)
        }
    })

    it('the original FDAW-376 case: 10 withdrawn rows with an end of support, level sweep', () => {
        const rows: Record<string, WalkedRow> = {}
        for (let i = 0; i < 10; i++) rows[`w${i}`] = { eos: 'DATE', withdrawn: true, attested: false }
        const f = forecastSweep('LEVEL', LEVEL_PLAIN, Object.keys(rows), rows)
        expect(`${f.write} of 10 components will be attested.`).toBe('10 of 10 components will be attested.')
        expect(bulkConfirmSkipLine('LEVEL', f)).toBeNull()
        expect(bulkConfirmWithdrawnLine('LEVEL', LEVEL_PLAIN, f)).toBe('10 of them were withdrawn. Attesting them again'
            + ' makes their whole assessment current again: the level, party, justification, dates and justified unknown'
            + ' they held, except what this sweep gives. 10 of those hold an end of support, which becomes current again'
            + ' as it was entered; to change it, edit each one.')
    })
})

describe('withdrawn rows without an end of support', () => {
    it('a level-kind sweep with no level, only a justification, revives them', () => {
        const form = { justification: 'x', endOfSupportMode: 'DATE' } as SweepForm
        const rows: Record<string, WalkedRow> = { w: { eos: null, withdrawn: true, attested: false } }
        const f = forecastSweep('LEVEL', form, ['w'], rows)
        expect(f.revived).toBe(1)
        expect(f.revivedHeld).toBe(0)
        expect(bulkConfirmWithdrawnLine('LEVEL', form, f)).toBe('1 of them was withdrawn. Attesting it again makes its'
            + ' whole assessment current again: the level, party, justification, dates and justified unknown it held,'
            + ' except what this sweep gives.')
    })

    it('an unknown-only sweep writes and revives them, not skips them', () => {
        const rows: Record<string, WalkedRow> = { w: { eos: null, withdrawn: true, attested: false } }
        const f = forecastSweep('END_OF_SUPPORT', UNKNOWN_ONLY, ['w'], rows)
        expect(f.write).toBe(1)
        expect(f.revived).toBe(1)
        expect(f.skipHeld).toBe(0)
    })
})

describe('singulars and zeros', () => {
    const one = (row: WalkedRow): Record<string, WalkedRow> => ({ x: row })

    it('every 3.4 singular', () => {
        const att = forecastSweep('LEVEL', LEVEL_PLAIN, ['x'], one({ eos: null, withdrawn: false, attested: true }))
        expect(bulkConfirmSkipLine('LEVEL', att)).toBe('1 is already attested and will be skipped, not rewritten.')
        const dated = forecastSweep('LEVEL', LEVEL_UNKNOWN, ['x'], one({ eos: 'DATE', withdrawn: false, attested: false }))
        expect(bulkConfirmSkipLine('LEVEL', dated)).toBe('1 holds an end-of-support date and will fail: a component'
            + ' holds a date or a justified unknown, not both. Edit each one.')
        const rev = forecastSweep('LEVEL', LEVEL_PLAIN, ['x'], one({ eos: 'DATE', withdrawn: true, attested: false }))
        const revText = '1 of them was withdrawn. Attesting it again makes its whole assessment current again: the'
            + ' level, party, justification, dates and justified unknown it held, except what this sweep gives.'
        expect(bulkConfirmWithdrawnLine('LEVEL', LEVEL_PLAIN, rev)).toBe(revText + ' 1 of those holds an end of support,'
            + ' which becomes current again as it was entered; to change it, edit each one.')
        expect(bulkConfirmWithdrawnLine('LEVEL', LEVEL_DATE, rev)).toBe(revText + ' 1 of those holds an end of support,'
            + ' which this sweep replaces with 2030-12-31.')
        const revU = forecastSweep('LEVEL', LEVEL_UNKNOWN, ['x'], one({ eos: 'UNKNOWN', withdrawn: true, attested: false }))
        expect(bulkConfirmWithdrawnLine('LEVEL', LEVEL_UNKNOWN, revU)).toBe(revText + ' 1 of those holds a justified'
            + ' unknown, which this sweep replaces with "Community project, no support commitment".')
        const held = forecastSweep('END_OF_SUPPORT', UNKNOWN_ONLY, ['x'], one({ eos: 'DATE', withdrawn: true, attested: false }))
        expect(eosSweepCountLine(held, 1)).toBe('0 of 1 component will get the justified unknown; 1 already holds an end'
            + ' of support and will be skipped.')
        expect(bulkConfirmWithdrawnLine('END_OF_SUPPORT', UNKNOWN_ONLY, held)).toBe('1 of the skipped holds it on a'
            + ' withdrawn assessment; edit each one.')
        expect(bulkResultWithdrawnLine([{ sbomComponentUuid: 'x', outcome: 'APPLIED' }],
            one({ eos: null, withdrawn: true, attested: false }))).toBe('1 of the attested had been withdrawn: it is'
            + ' current again as a whole, except what this sweep gave.')
        expect(bulkResultWithdrawnLine([{ sbomComponentUuid: 'x', outcome: 'SKIPPED_HAS_END_OF_SUPPORT' }],
            one({ eos: 'DATE', withdrawn: true, attested: false }))).toBe('1 of the skipped held it on a withdrawn'
            + ' assessment; edit each one.')
    })

    it('zero: each line is null, a missing id is bare, an id not walked is not counted', () => {
        const bare = forecastSweep('LEVEL', LEVEL_PLAIN, ['x'], {})
        expect(bare).toEqual({ write: 1, skipAttested: 0, failDated: 0, skipHeld: 0, skipHeldWithdrawn: 0, revived: 0,
            revivedHeld: 0 })
        expect(bulkConfirmSkipLine('LEVEL', bare)).toBeNull()
        expect(bulkConfirmWithdrawnLine('LEVEL', LEVEL_PLAIN, bare)).toBeNull()
        expect(bulkConfirmWithdrawnLine('END_OF_SUPPORT', UNKNOWN_ONLY,
            forecastSweep('END_OF_SUPPORT', UNKNOWN_ONLY, ['x'], {}))).toBeNull()
        expect(eosSweepCountLine(forecastSweep('END_OF_SUPPORT', UNKNOWN_ONLY, ['x'], {}), 1))
            .toBe('1 of 1 component will get the justified unknown.')
        expect(bulkResultWithdrawnLine([], ROWS)).toBeNull()
        const notWalked = forecastSweep('LEVEL', LEVEL_PLAIN, ['nn0'], ROWS)
        expect(notWalked.write).toBe(1)
        expect(notWalked.revived).toBe(0)
        expect(notWalked.skipAttested).toBe(0)
    })
})

describe('bulkResultWithdrawnLine', () => {
    const rows: Record<string, WalkedRow> = {
        w1: { eos: null, withdrawn: true, attested: false },
        w2: { eos: 'DATE', withdrawn: true, attested: false },
        w3: { eos: 'DATE', withdrawn: true, attested: false },
        n1: { eos: null, withdrawn: false, attested: false }
    }

    it('counts only ids withdrawn at the walk, each uuid once', () => {
        expect(bulkResultWithdrawnLine([
            { sbomComponentUuid: 'w1', outcome: 'APPLIED' },
            { sbomComponentUuid: 'w1', outcome: 'APPLIED' },
            { sbomComponentUuid: 'w2', outcome: 'FAILED' },
            { sbomComponentUuid: 'n1', outcome: 'APPLIED' },
            { sbomComponentUuid: 'zz', outcome: 'APPLIED' }
        ], rows)).toBe('1 of the attested had been withdrawn: it is current again as a whole, except what this sweep gave.')
    })

    it('both sentences together', () => {
        expect(bulkResultWithdrawnLine([
            { sbomComponentUuid: 'w1', outcome: 'APPLIED' },
            { sbomComponentUuid: 'w2', outcome: 'SKIPPED_HAS_END_OF_SUPPORT' },
            { sbomComponentUuid: 'w3', outcome: 'SKIPPED_HAS_END_OF_SUPPORT' }
        ], rows)).toBe('1 of the attested had been withdrawn: it is current again as a whole, except what this sweep'
            + ' gave. 2 of the skipped held it on a withdrawn assessment; edit each one.')
    })
})
