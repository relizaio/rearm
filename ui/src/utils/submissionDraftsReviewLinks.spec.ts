import { describe, it, expect, vi } from 'vitest'
vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
import {
    FINDING_ANALYSIS_WRITE_SENTENCE, READINESS_NO_SOURCE, READINESS_SOURCES, READINESS_REVIEW_LABEL, REASON_UNCHANGED,
    START_NO_CATEGORY, draftEditable, draftReasonChanges, draftReasonEditProblem, draftReasonEditVariables, readinessRows,
} from './submissionDrafts'
import { orgWriteSentence } from './orgWrite'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

// FDAW-173 T-12 and T-13 (ARCHITECTURE round 3, 3.3 and 3.4).

/** T-12 (F-2): the rule ids of the Readiness rules page, not a list kept in this spec. */
function pageRuleIds (): string[] {
    const page = readFileSync(fileURLToPath(new URL('../../../documentation_site/docs/workflows/readiness-rules.md',
        import.meta.url)), 'utf8')
    return [...page.matchAll(/^\|\s*\d+\s*\|\s*`([A-Z0-9_]+)`\s*\|/gm)].map(m => m[1])
}

const ALL = { writable: true, canWriteOrg: true, canWriteFindingAnalysis: true }
const editing = (rows: any[]) => ({ state: 'EDITING', readiness: { rows } })
const row = (rule: string, outcome = 'PASS', extra: any = {}) => ({ rule, severity: 'MUST_FIX', outcome, count: 0,
    justified: null, text: rule + ' text', verb: null, items: [], itemsTruncated: false, ...extra })
const one = (r: any, facts: any = ALL, state = 'EDITING') => readinessRows({ state, readiness: { rows: [r] } }, facts)[0]

describe('FDAW-173 T-12: every readiness rule has a source or says it has none', () => {
    it('every rule id of the Readiness rules page is in exactly one of the two maps', () => {
        const ids = pageRuleIds()
        const known = ['SBOM_AUTHOR', 'SBOM_TIMESTAMP', 'SBOM_SUPPLIER', 'SBOM_COMPONENT_NAME', 'SBOM_VERSION', 'SBOM_HASH',
            'SBOM_IDENTIFIER', 'SBOM_RELATIONSHIP', 'SUPPORT_LEVEL', 'SUPPORT_END_DATE', 'SUPPORT_CLAIM_CONFLICT',
            'VENDORED_UNDESCRIBED', 'COVER_SUMMARY', 'DEVICE_DATES', 'OPTIONAL_PARTS_OFF', 'VULN_KEV_UNASSESSED',
            'VULN_FINDING_UNASSESSED', 'VULN_KEV_AFFECTS_DEVICE', 'VULN_ORG_SCOPED_UNCONFIRMED', 'VULN_SBOM_NOT_ANALYSED',
            'VULN_UNCONTROLLED']
        // the parse works: at least the 21 known ids (FDAW-224 T-9: row 20; FDAW-227 T-17: row 21)
        expect(ids).toEqual(expect.arrayContaining(known))
        for (const id of ids) {
            expect(id in READINESS_SOURCES || id in READINESS_NO_SOURCE, id).toBe(true)
        }
        expect(Object.keys(READINESS_SOURCES).filter(k => k in READINESS_NO_SOURCE)).toEqual([])
    })

    it('a passing row of each mapped rule links to its source, for a writer while Editing', () => {
        for (const [rule, source] of Object.entries(READINESS_SOURCES)) {
            const v = one(row(rule))
            expect(v.review, rule).toEqual({ source, disabled: false, title: '' })
            expect(v.noSource, rule).toBeNull()
            expect(v.verb, rule).toBeNull()
        }
    })

    it('SBOM author and SBOM timestamp have no link but the sentence, passing or not', () => {
        for (const rule of ['SBOM_AUTHOR', 'SBOM_TIMESTAMP']) {
            for (const outcome of ['PASS', 'FAIL']) {
                const v = one(row(rule, outcome))
                expect(v.review, rule + outcome).toBeNull()
                expect(v.noSource, rule + outcome).toBe(READINESS_NO_SOURCE[rule])
            }
        }
    })

    it('an open row with a verb button keeps only the button', () => {
        const v = one(row('SBOM_SUPPLIER', 'FAIL', { verb: 'ADD_SUPPLIERS' }))
        expect(v.verb).toBe('ADD_SUPPLIERS')
        expect(v.review).toBeNull()
        expect(v.noSource).toBeNull()
    })

    it('open rows without a verb get the link; a server verb the card does not know falls back to the table', () => {
        expect(one(row('DEVICE_DATES', 'FAIL', { severity: 'REVIEW' })).review?.source).toBe('SOURCE_DEVICE_DATES')
        expect(one(row('SBOM_RELATIONSHIP', 'REVIEW')).review?.source).toBe('SOURCE_SBOM_COMPONENTS')
        expect(one(row('SBOM_COMPONENT_NAME', 'ERROR')).review?.source).toBe('SOURCE_SBOM_COMPONENTS')
        expect(one(row('OPTIONAL_PARTS_OFF', 'FAIL', { verb: 'SOMETHING_NEW' })).review?.source).toBe('SOURCE_PACKAGE_SETTINGS')
        // a known server verb on a passing row wins over the table
        expect(one(row('SUPPORT_LEVEL', 'PASS', { verb: 'ASSESS_SUPPORT' })).review?.source).toBe('ASSESS_SUPPORT')
    })

    it('FDAW-224 T-9: an open SBOM analysis row has no verb and links to the BOM components, for a writer while Editing', () => {
        const v = one(row('VULN_SBOM_NOT_ANALYSED', 'FAIL', { count: 1 }))
        expect(v.verb).toBeNull()
        expect(v.review).toEqual({ source: 'SOURCE_SBOM_COMPONENTS', disabled: false, title: '' })
        expect(v.noSource).toBeNull()
    })

    it('FDAW-227 T-17: an open uncontrolled risks row with its verb keeps the button; without one it links to the findings', () => {
        expect(READINESS_SOURCES.VULN_UNCONTROLLED).toBe('ASSESS_FINDINGS')
        const v = one(row('VULN_UNCONTROLLED', 'FAIL', { severity: 'REVIEW', count: 1, verb: 'ASSESS_FINDINGS' }))
        expect(v.verb).toBe('ASSESS_FINDINGS')
        expect(v.review).toBeNull()
        const linked = one(row('VULN_UNCONTROLLED', 'FAIL', { severity: 'REVIEW', count: 1 }))
        expect(linked.review?.source).toBe('ASSESS_FINDINGS')
    })

    it('an unknown rule gets neither a link nor a line', () => {
        const v = one(row('A_RULE_FROM_THE_FUTURE'))
        expect(v.review).toBeNull()
        expect(v.noSource).toBeNull()
    })

    it('nothing while awaiting confirmation or for a reader, on every row', () => {
        const rules = [...Object.keys(READINESS_SOURCES), ...Object.keys(READINESS_NO_SOURCE)]
        for (const rule of rules) {
            for (const v of [one(row(rule), ALL, 'AWAITING_CONFIRMATION'), one(row(rule), { ...ALL, writable: false })]) {
                expect(v.review, rule).toBeNull()
                expect(v.noSource, rule).toBeNull()
            }
        }
    })

    it('the verbs permission rule: disabled with a title, never a printed sentence', () => {
        const support = one(row('SUPPORT_LEVEL'), { writable: true, canWriteOrg: false, canWriteFindingAnalysis: true })
        expect(support.review).toEqual({ source: 'ASSESS_SUPPORT', disabled: true, title: orgWriteSentence('Assess support') })
        expect(support.sentence).toBeNull()
        const findings = one(row('VULN_FINDING_UNASSESSED'), { writable: true, canWriteOrg: true, canWriteFindingAnalysis: false })
        expect(findings.review).toEqual({ source: 'ASSESS_FINDINGS', disabled: true, title: FINDING_ANALYSIS_WRITE_SENTENCE })
        expect(findings.sentence).toBeNull()
        // FDAW-165 row 19, passing
        expect(one(row('VULN_ORG_SCOPED_UNCONFIRMED')).review?.source).toBe('ASSESS_FINDINGS')
    })

    it('items, tag and sentence of a row are as they were', () => {
        const r = { rule: 'SUPPORT_CLAIM_CONFLICT', severity: 'REVIEW', outcome: 'FAIL', count: 1, justified: null, text: 't',
            verb: 'ASSESS_SUPPORT', items: [{ key: 'k', label: 'a 1', detail: 'entered in bulk' }], itemsTruncated: false }
        const [v] = readinessRows(editing([r]), { writable: true, canWriteOrg: false })
        expect(v.items).toEqual(['a 1 (entered in bulk)'])
        expect(v.tag).toBe('Review')
        expect(v.sentence).toBe(orgWriteSentence('Assess support'))
        expect(v.review).toBeNull()
        expect(READINESS_REVIEW_LABEL).toBe('Review')
    })
})

describe('FDAW-173 T-13: the reason edited on the card', () => {
    it('draftEditable: a writer while Editing', () => {
        expect(draftEditable({ state: 'EDITING' }, true)).toBe(true)
        expect(draftEditable({ state: 'AWAITING_CONFIRMATION' }, true)).toBe(false)
        expect(draftEditable({ state: 'EDITING' }, false)).toBe(false)
        expect(draftEditable(null, true)).toBe(false)
    })

    it('draftReasonChanges: the change acts oldest first, with what each replaced', () => {
        const acts = [
            { uuid: 'b', kind: 'CHANGE_DRAFT_REASON', actedAt: '2026-12-01T10:00:00Z', actor: 'u2', actorName: 'Bo',
                previousReasonCategory: 'OTHER', previousReasonText: null },
            { uuid: 's', kind: 'START_DRAFT', actedAt: '2026-12-01T08:00:00Z', actor: 'u1', actorName: 'Al', reasonText: 'x' },
            { uuid: 'a', kind: 'CHANGE_DRAFT_REASON', actedAt: '2026-12-01T09:00:00Z', actor: 'u1', actorName: 'Al',
                previousReasonCategory: 'CORRECTION', previousReasonText: 'typo here' },
        ]
        const c = draftReasonChanges({ acts })
        expect(c.map(x => x.key)).toEqual(['a', 'b'])
        expect(c[0].was).toBe('Correction - typo here')
        expect(c[1].was).toBe('Other')
        expect(c[0].by).toBe('Al')
        expect(c[0].actor).toBe('u1')
        expect(draftReasonChanges({})).toEqual([])
    })

    it('draftReasonEditProblem: no category, blank required text, unchanged, changed', () => {
        const draft = { reasonCategory: 'CORRECTION', reasonText: 'a' }
        expect(draftReasonEditProblem({ reasonCategory: null, reasonText: 'a' }, draft)).toBe(START_NO_CATEGORY)
        expect(draftReasonEditProblem({ reasonCategory: 'OTHER', reasonText: '  ' }, draft)).toBe('A reason is required')
        expect(draftReasonEditProblem({ reasonCategory: 'CORRECTION', reasonText: ' a ' }, draft)).toBe(REASON_UNCHANGED)
        expect(draftReasonEditProblem({ reasonCategory: 'OTHER', reasonText: 'a' }, draft)).toBeNull()
        expect(draftReasonEditProblem({ reasonCategory: 'CORRECTION', reasonText: 'b' }, draft)).toBeNull()
        // a first draft without text: null reads as ''
        expect(draftReasonEditProblem({ reasonCategory: 'FIRST_VERSION', reasonText: '' },
            { reasonCategory: 'FIRST_VERSION', reasonText: null })).toBe(REASON_UNCHANGED)
    })

    it('draftReasonEditVariables: trimmed, blank as null, the revision as given', () => {
        expect(draftReasonEditVariables({ uuid: 'd1' }, 7, { reasonCategory: 'OTHER', reasonText: '  b  ' }))
            .toEqual({ draft: 'd1', expectedRevision: 7, reasonCategory: 'OTHER', reasonText: 'b' })
        expect(draftReasonEditVariables({ uuid: 'd1' }, 0, { reasonCategory: 'FIRST_VERSION', reasonText: '   ' }))
            .toEqual({ draft: 'd1', expectedRevision: 0, reasonCategory: 'FIRST_VERSION', reasonText: null })
    })

    it('the draft query reads the acts with their reason fields', () => {
        const q = readFileSync(fileURLToPath(new URL('./submissionQueries.ts', import.meta.url)), 'utf8')
        // FDAW-230: the acts' two documentation level fields follow the reason fields
        expect(q).toContain('acts { uuid kind actedAt actor actorName reasonText reasonCategory previousReasonCategory '
            + 'previousReasonText\n        documentationLevel previousDocumentationLevel }')
        expect(q).toContain('changeDraftReason(draft: $draft, expectedRevision: $expectedRevision')
    })
})
