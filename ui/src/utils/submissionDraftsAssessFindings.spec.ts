import { describe, it, expect, vi } from 'vitest'

vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
import * as D from './submissionDrafts'

/**
 * FDAW-17 / FDAW-73 row 18: the Assess findings verb of the three finding rows. Its button needs the Finding Analysis
 * Write permission (the server's gate, FINDING_ANALYSIS_WRITE on the organization), not organization write, and
 * says so in the sentence of 3.10; a row without the verb (a catalog that fails with nothing listed, or findings
 * without a package identifier only) has no button.
 */
describe('FDAW-17 row 18: the Assess findings verb', () => {
    const SENTENCE = 'Assessing findings needs the Finding Analysis Write permission on the organization; an organization'
        + ' administrator grants it.'
    const KEV = { rule: 'VULN_KEV_UNASSESSED', severity: 'MUST_FIX', outcome: 'FAIL', count: 1, justified: null,
        text: '1 known exploited (KEV) finding has no complete assessment and explanation', verb: 'ASSESS_FINDINGS' }
    const REVIEW = { ...KEV, rule: 'VULN_KEV_AFFECTS_DEVICE', severity: 'REVIEW' }
    const one = (r: any, facts: D.ReadinessFacts) =>
        D.readinessRows({ readiness: { ruleSetVersion: '2', rows: [r] } }, facts)[0]

    it('a writer with the permission gets the button, enabled, whatever organization write says', () => {
        const v = one(KEV, { writable: true, canWriteOrg: false, canWriteFindingAnalysis: true })
        expect([v.verb, v.verbLabel, v.verbDisabled, v.sentence, v.tag]).toEqual(['ASSESS_FINDINGS', 'Assess findings', false, null, 'Must fix'])
    })
    it('a writer without it gets the button disabled with the sentence, even with organization write', () => {
        const v = one(KEV, { writable: true, canWriteOrg: true, canWriteFindingAnalysis: false })
        expect([v.verb, v.verbDisabled, v.sentence]).toEqual(['ASSESS_FINDINGS', true, SENTENCE])
        expect(D.FINDING_ANALYSIS_WRITE_SENTENCE).toBe(SENTENCE)
        expect(D.ORG_WIDE_VERBS).not.toContain('ASSESS_FINDINGS')
    })
    it('a review row carries it the same; a reader, a PASS row and a row without the verb get none', () => {
        const r = one(REVIEW, { writable: true, canWriteFindingAnalysis: true })
        expect([r.verb, r.tag]).toEqual(['ASSESS_FINDINGS', 'Review'])
        expect(one(KEV, { writable: false, canWriteFindingAnalysis: true }).verb).toBeNull()
        expect(one({ ...KEV, outcome: 'PASS' }, { writable: true, canWriteFindingAnalysis: true }).verb).toBeNull()
        const noVerb = one({ ...KEV, verb: null }, { writable: true, canWriteFindingAnalysis: false })
        expect([noVerb.verb, noVerb.verbDisabled, noVerb.sentence, noVerb.tag]).toEqual([null, false, null, 'Must fix'])
    })
    it('the fix text names other places (3.10)', () => {
        expect(D.READINESS_FIX_TEXT).toBe('Fix these items, then rebuild the draft. A must-fix item without a button, or an entry a'
            + ' button does not list, is corrected in the SBOM uploaded to the release, or to the component release that carries the'
            + ' entry, unless its text names another place.')
    })
})

/**
 * FDAW-165 T-10: row 19's verb, Confirm for this release, writes release-scoped finding analyses: it needs the Finding
 * Analysis Write permission like Assess findings, and a writer without it sees the button disabled with the same sentence.
 */
describe('FDAW-165 row 19: the Confirm for this release verb', () => {
    const ROW = { rule: 'VULN_ORG_SCOPED_UNCONFIRMED', severity: 'MUST_FIX', outcome: 'FAIL', count: 2, justified: null,
        text: '2 of 3 findings rest on an assessment recorded once for the whole organization; confirm each for this'
            + ' release or assess it for this release', verb: 'CONFIRM_ORG_ASSESSMENTS' }
    const one = (r: any, facts: D.ReadinessFacts) =>
        D.readinessRows({ readiness: { ruleSetVersion: '7', rows: [r] } }, facts)[0]

    it('the label, and the verb is a finding analysis verb, not an organization-wide one', () => {
        expect(D.READINESS_VERB_LABELS.CONFIRM_ORG_ASSESSMENTS).toBe('Confirm for this release')
        expect(D.FINDING_ANALYSIS_VERBS).toEqual(['ASSESS_FINDINGS', 'CONFIRM_ORG_ASSESSMENTS'])
        expect(D.ORG_WIDE_VERBS).not.toContain('CONFIRM_ORG_ASSESSMENTS')
    })
    it('a writer with the permission gets the button enabled, whatever organization write says', () => {
        const v = one(ROW, { writable: true, canWriteOrg: false, canWriteFindingAnalysis: true })
        expect([v.verb, v.verbLabel, v.verbDisabled, v.sentence, v.tag])
            .toEqual(['CONFIRM_ORG_ASSESSMENTS', 'Confirm for this release', false, null, 'Must fix'])
        expect(v.text).toBe(ROW.text)
    })
    it('a writer without it gets the button disabled with the sentence, even with organization write', () => {
        const v = one(ROW, { writable: true, canWriteOrg: true, canWriteFindingAnalysis: false })
        expect([v.verb, v.verbDisabled, v.sentence]).toEqual(['CONFIRM_ORG_ASSESSMENTS', true, D.FINDING_ANALYSIS_WRITE_SENTENCE])
    })
    it('a reader and a PASS row get no button', () => {
        expect(one(ROW, { writable: false, canWriteFindingAnalysis: true }).verb).toBeNull()
        expect(one({ ...ROW, outcome: 'PASS', count: 0 }, { writable: true, canWriteFindingAnalysis: true }).verb).toBeNull()
    })
})
