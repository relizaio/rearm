import { describe, expect, it } from 'vitest'
import { DEMOTION_TEXT, importOutcomeLines } from './importOutcome'

describe('importOutcomeLines', () => {
    it('gives one line per demotion reason, in the order sent, then the ignored override', () => {
        expect(importOutcomeLines({
            demotions: [{ reason: 'SAME_SCOPE_CONFLICT', count: 1 }, { reason: 'SEVERITY_CHANGE', count: 4 }],
            overrideOutcome: 'IGNORED'
        })).toEqual([
            '1 staged: an existing analysis at this scope says otherwise',
            '4 staged: the statement changes the severity',
            'Issuer override not applied'
        ])
    })

    it('has a text for every reason the schema names', () => {
        expect(Object.keys(DEMOTION_TEXT).sort()).toEqual(
            ['BROADER_SCOPE_CONFLICT', 'JUSTIFICATION_REQUIRED', 'NO_FINDING_ANALYSIS_WRITE', 'PERSON_DECISION_REQUIRED',
                'SAME_SCOPE_CONFLICT', 'SEVERITY_CHANGE', 'SEVERITY_MISSING', 'UNCONTROLLED_RISK_CONFLICT'])
    })

    // FDAW-232 T-9
    it('says why a statement was staged for the organization justification rule', () => {
        expect(importOutcomeLines({ demotions: [{ reason: 'JUSTIFICATION_REQUIRED', count: 2 }] }))
            .toEqual(['2 staged: this organization requires a justification for Not affected'])
    })

    it('reads a summary of the older reasons as before', () => {
        expect(importOutcomeLines({ demotions: [{ reason: 'NO_FINDING_ANALYSIS_WRITE', count: 3 },
            { reason: 'SEVERITY_MISSING', count: 1 }] })).toEqual([
            '3 staged: you need Finding Analysis write at this scope',
            '1 staged: the statement has no severity and none could be derived'
        ])
    })

    it('no reason text holds a banned word (FDAW-214 list)', () => {
        for (const t of Object.values(DEMOTION_TEXT)) {
            for (const w of ['signed', 'approved', 'authorized', 'sign', 'critical', 'known unacceptable', 'reportable']) {
                expect(new RegExp(`\\b${w}\\b`, 'i').test(t), `${w} in ${t}`).toBe(false)
            }
        }
    })

    // FDAW-227 T-21 (3.8)
    it('says why a statement over an uncontrolled risk was staged', () => {
        expect(importOutcomeLines({ demotions: [{ reason: 'UNCONTROLLED_RISK_CONFLICT', count: 1 }] }))
            .toEqual(['1 staged: this finding is recorded as an uncontrolled risk; a person decides a change of it'])
        expect(importOutcomeLines({ demotions: [{ reason: 'PERSON_DECISION_REQUIRED', count: 2 }] }))
            .toEqual(['2 staged: a person must decide this change'])
    })

    it.each(['uncontrolled', 'risk', 'release', 'product', 'source'])(
        'the person-decision text names nothing it checked: no "%s"', (word) => {
            expect(DEMOTION_TEXT.PERSON_DECISION_REQUIRED).not.toMatch(new RegExp(word, 'i'))
        })

    it.each(['NONE', 'UNCHANGED', 'LOWERED', 'RAISED', null, undefined])('says nothing about an override outcome %s', (overrideOutcome) => {
        expect(importOutcomeLines({ demotions: [], overrideOutcome })).toEqual([])
    })

    it('names a reason it does not know rather than dropping it, and skips zero counts', () => {
        expect(importOutcomeLines({ demotions: [{ reason: 'NEW_REASON', count: 2 }, { reason: 'SEVERITY_MISSING', count: 0 }] }))
            .toEqual(['2 staged: NEW_REASON'])
    })

    it('reads an absent summary or absent fields as nothing to say', () => {
        expect(importOutcomeLines(null)).toEqual([])
        expect(importOutcomeLines({})).toEqual([])
    })
})
