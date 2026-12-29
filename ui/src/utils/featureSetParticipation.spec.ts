import { describe, expect, it } from 'vitest'
import {
    IncludedByKind, MatchedByKind, NO_MATCH_BRANCH, NO_MATCH_COMPONENT, ParticipationMode, UNKNOWN_STATUS,
    WHY_NOT_AUTO_INTEGRATE_RULE, WhyNotPropertiesKind, includedByOf, noMatchText, participationRows, whyNotProperties
} from './featureSetParticipation'
import {
    F_BRANCH_DEVELOP_READER, F_COMPONENT, FS, M, PR_EMPTY_NOVCS, PR_EMPTY_VCS, PR_LIST, PR_NULL, featureSet, item
} from './featureSetParticipationFixtures'

// T-1402 to T-1405: the participation rows, the Included-by model and the why-not properties block are built from
// the server's answer only.

describe('participationRows (T-1402)', () => {
    it('T-1402 seven rows sorted by product then feature set name, each as the server returned it', () => {
        const rows = participationRows(F_COMPONENT())
        expect(rows.map(r => r.featureSetName)).toEqual(['FS1', 'FS2', 'FS3', 'FS4', 'FS5', 'FS6', 'FS7'])
        expect(rows.map(r => r.status)).toEqual(['TRANSIENT', 'REQUIRED', 'IGNORED', 'REQUIRED', 'REQUIRED', 'REQUIRED', 'TRANSIENT'])
        expect(rows.map(r => r.branchName)).toEqual(['main', 'main', 'main', 'main', 'develop', 'main', 'develop'])
        expect(rows.map(r => r.excluded)).toEqual([false, false, false, true, false, false, false])
        expect(rows[0]).toMatchObject({
            key: 'fs-1', org: 'org-1', productUuid: 'prod-1', productName: 'Payments Platform', featureSetUuid: 'fs-1'
        })
    })

    it('T-1402 a null status reads UNKNOWN, a null branch null, a missing product an empty name', () => {
        const [noStatus] = participationRows([{ ...FS[2], status: null }])
        expect(noStatus.status).toBe(UNKNOWN_STATUS)
        expect(UNKNOWN_STATUS).toBe('UNKNOWN')
        const [noBranch] = participationRows([{ ...FS[2], branch: null }])
        expect(noBranch.branchName).toBeNull()
        const [noProduct] = participationRows([{ ...FS[2], featureSet: { ...featureSet(2), componentDetails: null } }])
        expect(noProduct.productName).toBe('')
    })

    it('T-1402 ties on both names fall back to the feature set uuid; nothing is added or dropped', () => {
        const a = item(9, 'MANUAL', 'REQUIRED', 'main', 'ENABLED', null, null)
        const b = { ...a, featureSet: { ...a.featureSet, uuid: 'fs-8' } }
        expect(participationRows([a, b]).map(r => r.featureSetUuid)).toEqual(['fs-8', 'fs-9'])
        expect(participationRows(null)).toEqual([])
        expect(participationRows([])).toEqual([])
    })
})

describe('includedByOf (T-1403)', () => {
    it('T-1403 property patterns with matchedBy shown as returned', () => {
        for (const n of [1, 7]) {
            const by: any = includedByOf(FS[n])
            expect(by.kind).toBe(IncludedByKind.PROPERTY_PATTERN)
            expect(by.matched.kind).toBe(MatchedByKind.SHOWN)
            expect(by.matched.entries).toEqual([M])
            expect(Object.keys(by.matched.entries[0])).toEqual(['key', 'value', 'source'])
        }
    })

    it('T-1403 manual, name pattern, hidden matchedBy, pattern without uuid, untyped pattern, empty matchedBy', () => {
        expect(includedByOf(FS[2])).toEqual({ kind: IncludedByKind.MANUAL })
        expect(includedByOf(FS[3])).toEqual({ kind: IncludedByKind.NAME_PATTERN, text: '^payments-api$' })
        const reader7 = F_BRANCH_DEVELOP_READER()[1]
        expect(includedByOf(reader7)).toEqual({ kind: IncludedByKind.PROPERTY_PATTERN, matched: { kind: MatchedByKind.HIDDEN } })
        expect(includedByOf({ ...FS[3], sourcePattern: null })).toEqual({ kind: IncludedByKind.PATTERN })
        expect(includedByOf({ ...FS[3], sourcePattern: { uuid: 'x', pattern: 'abc', matchTarget: null } }))
            .toEqual({ kind: IncludedByKind.NAME_PATTERN, text: 'abc' })
        expect(includedByOf({ ...FS[1], matchedBy: [] }))
            .toEqual({ kind: IncludedByKind.PROPERTY_PATTERN, matched: { kind: MatchedByKind.NONE } })
    })
})

describe('whyNotProperties (T-1404)', () => {
    it('T-1404 a list is a table in the order given', () => {
        const list = PR_LIST()
        expect(whyNotProperties({ failed: false, component: list }))
            .toEqual({ kind: WhyNotPropertiesKind.TABLE, rows: list.properties })
    })

    it('T-1404 null is hidden with nothing derived; empty reads by vcs; a failure is a load error', () => {
        const hidden = whyNotProperties({ failed: false, component: PR_NULL() })
        expect(hidden).toEqual({ kind: WhyNotPropertiesKind.HIDDEN })
        expect(JSON.stringify(hidden)).not.toContain('vcs')
        expect(whyNotProperties({ failed: false, component: PR_EMPTY_NOVCS() })).toEqual({ kind: WhyNotPropertiesKind.NO_VCS })
        expect(whyNotProperties({ failed: false, component: PR_EMPTY_VCS() })).toEqual({ kind: WhyNotPropertiesKind.NO_PROPERTIES })
        expect(whyNotProperties({ failed: true })).toEqual({ kind: WhyNotPropertiesKind.LOAD_ERROR })
        expect(whyNotProperties({ failed: false, component: null })).toEqual({ kind: WhyNotPropertiesKind.HIDDEN })
    })

    it('the no-match text of each mode', () => {
        expect(noMatchText(ParticipationMode.COMPONENT)).toBe(NO_MATCH_COMPONENT)
        expect(noMatchText(ParticipationMode.BRANCH)).toBe(NO_MATCH_BRANCH)
    })
})

describe('the auto-integrate rule texts (T-2801)', () => {
    it('T-2801 the why-not sentence and both no-match texts name the auto-integrate condition', () => {
        expect(WHY_NOT_AUTO_INTEGRATE_RULE).toBe('This list counts dependency patterns only in feature sets whose ' +
            'auto-integrate is enabled. A feature set with auto-integrate disabled is listed here only through a manual ' +
            'entry, even when one of its patterns matches.')
        expect(NO_MATCH_COMPONENT).toBe('No pattern of a feature set with auto-integrate enabled matches this component, ' +
            'and no feature set has a manual entry for it.')
        expect(NO_MATCH_BRANCH).toBe('No feature set includes this branch: no manual entry names it and no pattern of a ' +
            'feature set with auto-integrate enabled places the component at this branch.')
        expect(noMatchText(ParticipationMode.COMPONENT)).toBe(NO_MATCH_COMPONENT)
        expect(noMatchText(ParticipationMode.BRANCH)).toBe(NO_MATCH_BRANCH)
    })
})

describe('hostile plain-word keys (T-1405)', () => {
    it('T-1405 keys named like Object members stay plain strings and change no prototype', () => {
        const hostile = ['__proto__', 'constructor', 'toString'].map(key => ({ key, value: 'hasOwnProperty', source: 'CI_KEY' }))
        const rows = participationRows([{ ...FS[1], matchedBy: hostile }])
        const by: any = rows[0].includedBy
        expect(by.matched.entries.map((e: any) => e.key)).toEqual(['__proto__', 'constructor', 'toString'])
        expect(by.matched.entries.map((e: any) => e.value)).toEqual(['hasOwnProperty', 'hasOwnProperty', 'hasOwnProperty'])
        const props = hostile.map(h => ({ ...h, syncedAt: '2026-12-20T08:00:00Z' }))
        const table: any = whyNotProperties({ failed: false, component: { vcs: 'vcs-x', properties: props } })
        expect(table.rows.map((r: any) => r.key)).toEqual(['__proto__', 'constructor', 'toString'])
        expect(typeof ({} as any).hasOwnProperty).toBe('function')
        expect(Object.getPrototypeOf({})).toBe(Object.prototype)
    })
})
