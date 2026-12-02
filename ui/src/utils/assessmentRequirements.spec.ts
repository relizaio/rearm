import { describe, it, expect } from 'vitest'
import TABLE from '@/constants/assessmentRequirements.json'
import { AnalysisState } from '@/constants/vulnAnalysis'
import { ASSESSMENT_FIELD_ITEMS, ASSESSMENT_REQUIREMENTS } from './assessmentFields'

// FDAW-231 T-6: the imported requirement table (a byte copy of rearm-saas AssessmentRequirements.json()) and the UI's
// map of its fields: every field the table names has a dialog item, so no requirement goes unmarked unnoticed.
const ASSESSED = ['EXPLOITABLE', 'FALSE_POSITIVE', 'NOT_AFFECTED', 'RESOLVED']

describe('the assessment requirement table (FDAW-231 T-6)', () => {
    it('is the imported file, version 1', () => {
        expect(ASSESSMENT_REQUIREMENTS).toBe(TABLE)
        expect(TABLE.version).toBe(1)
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

    it('labels the conclusion and the update plan by their decided names (FDAW-218)', () => {
        expect(ASSESSMENT_FIELD_ITEMS.RESIDUAL_RISK_ACCEPTABILITY.label).toBe('Residual risk conclusion')
        expect(ASSESSMENT_FIELD_ITEMS.PATCH_DISPOSITION.label).toBe('Update plan')
    })
})
