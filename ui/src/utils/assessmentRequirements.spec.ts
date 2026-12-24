import { describe, it, expect } from 'vitest'
import TABLE from '@/constants/assessmentRequirements.json'
import { AnalysisState } from '@/constants/vulnAnalysis'
import { ASSESSMENT_FIELD_ITEMS, ASSESSMENT_REQUIREMENTS } from './assessmentFields'

// FDAW-231 T-6: the imported requirement table (a byte copy of the backend's AssessmentRequirements.json()) and the UI's
// map of its fields: every field the table names has a dialog item, so no requirement goes unmarked unnoticed.
const ASSESSED = ['EXPLOITABLE', 'FALSE_POSITIVE', 'NOT_AFFECTED', 'RESOLVED']
// preconditions decided in code (3.1), never a row; a later gap that is deliberately not a dialog requirement is
// added here with its reason (mirrors NOT_ROWS in the backend's AssessmentRequirementsTest)
// FDAW-220: CONCLUSION_NOT_RECONFIRMED is decided over the history in AssessmentCompleteness.gapsOf(ResolvedFinding), not
// a field a dialog can ask for
const NOT_ROWS = ['NO_PACKAGE_IDENTIFIER', 'NO_ASSESSMENT', 'IN_TRIAGE', 'CONCLUSION_NOT_RECONFIRMED']

describe('the assessment requirement table (FDAW-231 T-6)', () => {
    it('is the imported file, version 2 (FDAW-223: the conclusion column)', () => {
        expect(ASSESSMENT_REQUIREMENTS).toBe(TABLE)
        expect(TABLE.version).toBe(2)
    })

    it('every row has a conclusion key; a row with one is a one-field EXPLOITABLE row, not KEV-only (FDAW-223 T-10)', () => {
        let withConclusion = 0
        for (const r of TABLE.requirements) {
            expect(Object.keys(r), r.gap).toContain('conclusion')
            expect([null, 'ACCEPTABLE', 'NOT_ACCEPTABLE'], r.gap).toContain(r.conclusion)
            if (r.conclusion === null) continue
            withConclusion++
            expect(r.anyOf.length, r.gap).toBe(1)
            expect(r.kevOnly, r.gap).toBe(false)
            expect(r.states, r.gap).toEqual(['EXPLOITABLE'])
        }
        expect(withConclusion).toBe(2)
    })

    it('maps CONTROLS_IN_PLACE to the Risk controls item (FDAW-223 T-10)', () => {
        expect(TABLE.fields).toContain('CONTROLS_IN_PLACE')
        expect(ASSESSMENT_FIELD_ITEMS.CONTROLS_IN_PLACE.key).toBe('controls')
        expect(ASSESSMENT_FIELD_ITEMS.CONTROLS_IN_PLACE.label).toBe('Risk controls')
    })

    it('names the same fields as the dialog items, both ways', () => {
        const items = Object.keys(ASSESSMENT_FIELD_ITEMS)
        for (const f of TABLE.fields) expect(items, f).toContain(f)
        for (const k of items) expect(TABLE.fields, k).toContain(k)
    })

    it('each row asks for known fields, names a known gap and lists assessed states only', () => {
        const gaps = TABLE.gaps.map(g => g.gap)
        const states = Object.values(AnalysisState) as string[]
        expect(states.sort()).toEqual([...ASSESSED, 'IN_TRIAGE'].sort())
        for (const r of TABLE.requirements) {
            expect(r.anyOf.length, r.gap).toBeGreaterThan(0)
            for (const f of r.anyOf) expect(TABLE.fields, r.gap).toContain(f)
            expect(gaps).toContain(r.gap)
            for (const s of r.states) expect(states, r.gap).toContain(s)
            expect(r.states, r.gap).not.toContain('IN_TRIAGE')
            if (r.kevOnly) expect([...r.states].sort(), r.gap).toEqual([...ASSESSED].sort())
        }
    })

    it('every gap other than the preconditions is the gap of at least one row (FDAW-231 round 3, tester T-1)', () => {
        const rowGaps = new Set(TABLE.requirements.map(r => r.gap))
        const want = TABLE.gaps.map(g => g.gap).filter(g => !NOT_ROWS.includes(g))
        for (const p of NOT_ROWS) expect(TABLE.gaps.map(g => g.gap), p).toContain(p)
        for (const g of want) expect(rowGaps.has(g), g + ' has no requirement row').toBe(true)
        expect([...rowGaps].sort()).toEqual([...want].sort())
    })

    it('labels the conclusion and the update plan by their decided names (FDAW-218)', () => {
        expect(ASSESSMENT_FIELD_ITEMS.RESIDUAL_RISK_ACCEPTABILITY.label).toBe('Residual risk conclusion')
        expect(ASSESSMENT_FIELD_ITEMS.PATCH_DISPOSITION.label).toBe('Update plan')
    })
})
