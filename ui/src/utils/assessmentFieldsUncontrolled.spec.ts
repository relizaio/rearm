import { describe, expect, it } from 'vitest'
import * as A from './assessmentFields'
import { DEMOTION_TEXT } from './importOutcome'

// FDAW-227 T-13 (3.4): the 30/60-day flag of an uncontrolled risk.
const NOW = Date.parse('2026-12-04T23:59:00Z')
const rec = (over: Record<string, unknown> = {}) => ({
    analysisState: 'EXPLOITABLE',
    residualRiskAcceptability: 'NOT_ACCEPTABLE',
    awareness: { at: '2026-11-04T00:00:00.000000Z', source: 'FIRST_ATTRIBUTED', derived: false },
    ...over
})

describe('isUncontrolledRisk', () => {
    it('is true only for EXPLOITABLE with Not acceptable', () => {
        expect(A.isUncontrolledRisk(rec())).toBe(true)
        expect(A.isUncontrolledRisk(rec({ residualRiskAcceptability: 'ACCEPTABLE' }))).toBe(false)
        expect(A.isUncontrolledRisk(rec({ residualRiskAcceptability: null }))).toBe(false)
        expect(A.isUncontrolledRisk(rec({ analysisState: 'IN_TRIAGE' }))).toBe(false)
        expect(A.isUncontrolledRisk(rec({ analysisState: 'NOT_AFFECTED' }))).toBe(false)
        expect(A.isUncontrolledRisk(null)).toBe(false)
        expect(A.isUncontrolledRisk(undefined)).toBe(false)
    })
})

describe('the day count', () => {
    it('counts whole UTC days from the awareness date, day 0 on that date, never below 0', () => {
        expect(A.uncontrolledDay('2026-11-04T00:00:00.000000Z', NOW)).toBe(30)
        expect(A.uncontrolledDay('2026-11-04T00:00:00.000000Z', Date.parse('2026-11-04T00:00:01Z'))).toBe(0)
        expect(A.uncontrolledDay('2026-12-10T00:00:00.000000Z', NOW)).toBe(0)
        expect(A.uncontrolledDay('2026-11-04T23:59:59.999999Z', Date.parse('2026-11-05T00:00:00Z'))).toBe(1)
        expect(A.uncontrolledDay('2026-11-04T23:59:59.999999Z', Date.parse('2026-11-04T23:59:59Z'))).toBe(0)
    })

    it('dates day 30 and day 60 across a month end', () => {
        expect(A.uncontrolledDayDate('2026-11-04T00:00:00.000000Z', 30)).toBe('2026-12-04')
        expect(A.uncontrolledDayDate('2026-11-04T00:00:00.000000Z', 60)).toBe('2027-01-03')
        expect(A.uncontrolledDayDate('2026-01-31T12:00:00Z', 30)).toBe('2026-03-02')
    })

    it('is neutral before day 20, a warning from day 20 to 30, an error from day 31', () => {
        expect(A.uncontrolledTone(0)).toBe('default')
        expect(A.uncontrolledTone(19)).toBe('default')
        expect(A.uncontrolledTone(20)).toBe('warning')
        expect(A.uncontrolledTone(30)).toBe('warning')
        expect(A.uncontrolledTone(31)).toBe('error')
    })
})

describe('the badge', () => {
    it('says the day and the day-30 and day-60 dates', () => {
        expect(A.uncontrolledBadgeText(rec(), NOW))
            .toBe('Uncontrolled risk: day 30 since awareness (day 30: 2026-12-04, day 60: 2027-01-03)')
        expect(A.uncontrolledBadgeTone(rec(), NOW)).toBe('warning')
    })

    it('is null for an Acceptable conclusion and for a record that is not exploitable', () => {
        expect(A.uncontrolledBadgeText(rec({ residualRiskAcceptability: 'ACCEPTABLE' }), NOW)).toBeNull()
        expect(A.uncontrolledBadgeText(rec({ analysisState: 'RESOLVED' }), NOW)).toBeNull()
    })

    it.each([
        ['no awareness', { awareness: undefined }],
        ['a null value', { awareness: { at: null } }],
        ['an unreadable value', { awareness: { at: 'garbage' } }]
    ])('fails closed with %s: the no-date badge, error tone', (_, over) => {
        expect(A.uncontrolledBadgeText(rec(over), NOW)).toBe('Uncontrolled risk: no awareness date')
        expect(A.uncontrolledBadgeTone(rec(over), NOW)).toBe('error')
        expect(A.uncontrolledBadgeHelp(rec(over))).toBe(A.UNCONTROLLED_NO_AWARENESS_HELP)
    })

    it('adds the estimated note to the help when the date is derived', () => {
        expect(A.uncontrolledBadgeHelp(rec())).toBe(A.UNCONTROLLED_BADGE_HELP)
        expect(A.uncontrolledBadgeHelp(rec({ awareness: { at: '2026-11-04T00:00:00Z', derived: true } })))
            .toBe(`${A.UNCONTROLLED_BADGE_HELP} ${A.UNCONTROLLED_ESTIMATED_HELP}`)
    })
})

describe('the list cells', () => {
    it('reads the awareness date, the day, the update plan and the reference', () => {
        expect(A.uncontrolledAwareSinceText(rec())).toBe('2026-11-04 (First seen on this device)')
        expect(A.uncontrolledDayText(rec(), NOW)).toBe('30')
        expect(A.uncontrolledUpdatePlanText(rec())).toBe('Out-of-cycle update, as soon as possible')
        expect(A.uncontrolledDecidedInText(rec({ riskFileReference: 'RMF-12' }))).toBe('RMF-12')
        expect(A.uncontrolledDecidedInText(rec())).toBe('not referenced')
    })

    it('a record without an awareness date shows "no awareness date" and "-"', () => {
        expect(A.uncontrolledAwareSinceText(rec({ awareness: null }))).toBe('no awareness date')
        expect(A.uncontrolledDayText(rec({ awareness: null }), NOW)).toBe('-')
    })
})

describe('the words', () => {
    it('are exactly these', () => {
        expect(A.UNCONTROLLED_NO_AWARENESS_TEXT).toBe('Uncontrolled risk: no awareness date')
        expect(A.UNCONTROLLED_BADGE_HELP).toBe('Days since the awareness date (UTC) of a finding assessed as exploitable'
            + ' with the residual risk conclusion Not acceptable (uncontrolled risk). FDA postmarket cybersecurity guidance'
            + ' (section VIII.B) describes conditions at 30 and 60 days after awareness. ReARM counts the days only; it'
            + ' does not track or decide those conditions.')
        expect(A.UNCONTROLLED_ESTIMATED_HELP).toBe('The awareness date is estimated from the analysis history.')
        expect(A.UNCONTROLLED_NO_AWARENESS_HELP).toBe('No awareness date can be read for this finding, so no day is'
            + ' counted. The readiness row Uncontrolled risks in this release lists it.')
        expect(A.UNCONTROLLED_READ_FAILED).toBe('Uncontrolled risks could not be read. This does not mean there are none.')
        expect(A.UNCONTROLLED_FILTER_LABEL).toBe('Uncontrolled risk only')
        expect(A.UNCONTROLLED_DECIDED_IN_NONE).toBe('not referenced')
    })

    // A local check of FDAW-214's banned words until its scan merges (O-2), plus this task's own.
    it('hold none of the banned words', () => {
        const texts = [A.UNCONTROLLED_NO_AWARENESS_TEXT, A.UNCONTROLLED_BADGE_HELP, A.UNCONTROLLED_ESTIMATED_HELP,
            A.UNCONTROLLED_NO_AWARENESS_HELP, A.UNCONTROLLED_READ_FAILED, A.UNCONTROLLED_FILTER_LABEL,
            A.UNCONTROLLED_DECIDED_IN_NONE, A.UNCONTROLLED_NO_AWARENESS_CELL,
            A.uncontrolledBadgeText(rec(), NOW) as string,
            DEMOTION_TEXT.UNCONTROLLED_RISK_CONFLICT, DEMOTION_TEXT.PERSON_DECISION_REQUIRED]
        const banned = /signed|approved|authorized|\bSign\b|critical|Known unacceptable|reportable|overdue|exempt|non-compliant/i
        for (const t of texts) expect(t).not.toMatch(banned)
    })
})
