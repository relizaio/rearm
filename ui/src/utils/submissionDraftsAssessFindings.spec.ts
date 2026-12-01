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

/**
 * FDAW-169 T-9 (3.5 item 1): an open row whose verb writes finding analyses carries the keys of its items, so the verb
 * opens only those findings, and whether the row lists only its first 100; every other row carries none. The printed
 * items (REVIEW rows only) are unchanged.
 */
describe('FDAW-169: the item keys of a finding row', () => {
    const item = (n: number) => ({ key: `CVE-2099-000${n}|pkg:npm/a@1|none`, label: `CVE-2099-000${n} on pkg:npm/a@1`,
        detail: 'missing: discovery method' })
    const ROW = { rule: 'VULN_FINDING_UNASSESSED', severity: 'MUST_FIX', outcome: 'FAIL', count: 3, justified: null,
        text: '3 of 3 findings have no complete assessment: 3 lack a discovery method', verb: 'ASSESS_FINDINGS',
        items: [item(1), item(2), item(3)], itemsTruncated: false }
    const one = (r: any) => D.readinessRows({ readiness: { ruleSetVersion: '6', rows: [r] } },
        { writable: true, canWriteFindingAnalysis: true })[0]

    it('an open Assess findings row: the three keys, in order, and the truncation of the row', () => {
        const v = one(ROW)
        expect(v.itemKeys).toEqual(['CVE-2099-0001|pkg:npm/a@1|none', 'CVE-2099-0002|pkg:npm/a@1|none',
            'CVE-2099-0003|pkg:npm/a@1|none'])
        expect(v.itemKeysTruncated).toBe(false)
        expect(one({ ...ROW, itemsTruncated: true }).itemKeysTruncated).toBe(true)
        // a must-fix row prints no items, as before
        expect(v.items).toEqual([])
        expect(v.itemsTruncated).toBe(false)
    })

    it('a REVIEW row with another verb and a PASS row carry no keys; the printed items are unchanged', () => {
        const review = one({ ...ROW, rule: 'SUPPORT_CLAIM_CONFLICT', severity: 'REVIEW', verb: 'ASSESS_SUPPORT', itemsTruncated: true })
        expect(review.itemKeys).toEqual([])
        expect(review.itemKeysTruncated).toBe(false)
        expect(review.items).toEqual(['CVE-2099-0001 on pkg:npm/a@1 (missing: discovery method)',
            'CVE-2099-0002 on pkg:npm/a@1 (missing: discovery method)', 'CVE-2099-0003 on pkg:npm/a@1 (missing: discovery method)'])
        const pass = one({ ...ROW, outcome: 'PASS', count: 0 })
        expect(pass.itemKeys).toEqual([])
        expect(pass.itemKeysTruncated).toBe(false)
        expect(pass.items).toEqual([])
    })

    it('a row without items, or with an item without a key, gives what it has', () => {
        expect(one({ ...ROW, items: null }).itemKeys).toEqual([])
        expect(one({ ...ROW, items: [item(1), { label: 'x' }] }).itemKeys).toEqual(['CVE-2099-0001|pkg:npm/a@1|none'])
    })
})
