import { describe, expect, it } from 'vitest'
import { parse, validate, type GraphQLSchema } from 'graphql'
import {
    APPLY_RELEASE_VEX_IMPORT, GET_VEX_PROPOSAL, GET_VEX_PROPOSALS, GET_VEX_PROPOSALS_BY_RELEASE,
    PREVIEW_RELEASE_VEX_IMPORT, UPDATE_VEX_PROPOSAL
} from '@/graphql/vexImport'
import { ceSchema, enumValuesOf, proSchema } from './schemaDriftSupport'
import { withoutAdditiveFields } from './graphqlDriftFallback'
import {
    demotionWords, IMPORT_ISSUER_OPTIONS, IMPORT_SCOPE_OPTIONS, METHOD_SOURCE_TEXT, REF_REASON_TEXT, refReasonText,
    releaseVexTabRoute, rowCheckable, rowCheckedByDefault, scopeWords, SEVERITY_SOURCE_TEXT, SKIP_REASON_TEXT,
    UNMATCHED_REASON_TEXT, whatHappens, IMPORT_MODE_OPTIONS, currentText, gapsText, skipText
} from './releaseVexImport'
import { DEMOTION_TEXT } from './importOutcome'

// FDAW-175 3.9: the rules and words of the release VEX import dialog, and its documents against the Pro schema
// (REARM_PRO_SCHEMA or a rearm-core checkout; the Pro cells skip without one). The CE mirror has neither mutation nor
// the proposal's new fields until the ce-sync: the proposal documents stay valid on it (the review's without its
// #additive-field line).
const base = { verdict: 'AUTO_ACCEPT', needsAttestation: false, refusal: null, supersededBy: null, shadowedBy: null,
    change: 'NEW', targetScope: 'RELEASE', demotionReason: null }

describe('whatHappens', () => {
    it('follows the verdict with Apply what the rules allow', () => {
        expect(whatHappens(base, 'AUTO_ACCEPT')).toBe('Applied')
        expect(whatHappens({ ...base, needsAttestation: true }, 'AUTO_ACCEPT')).toBe('Needs a mitigation attestation first')
        expect(whatHappens({ ...base, verdict: 'STAGE' }, 'AUTO_ACCEPT')).toBe('Staged for review')
        expect(whatHappens({ ...base, verdict: 'STAGE', demotionReason: 'SEVERITY_MISSING' }, 'AUTO_ACCEPT'))
            .toBe('Staged for review: the statement has no severity and none could be derived')
        expect(whatHappens({ ...base, verdict: 'STAGE', demotionReason: 'BROADER_SCOPE_CONFLICT' }, 'AUTO_ACCEPT'))
            .toBe('Staged for review: an analysis at a broader scope already exists with a different suppression class')
    })

    it('stages every row with Stage everything for review', () => {
        expect(whatHappens(base, 'STAGE')).toBe('Staged for review')
        expect(whatHappens({ ...base, needsAttestation: true }, 'STAGE'))
            .toBe('Staged for review (a mitigation attestation is asked at accept)')
        expect(whatHappens({ ...base, verdict: 'STAGE', demotionReason: 'SEVERITY_CHANGE' }, 'STAGE')).toBe('Staged for review')
    })

    it('refused, superseded and shadowed override both modes, in that order', () => {
        for (const mode of ['AUTO_ACCEPT', 'STAGE'] as const) {
            expect(whatHappens({ ...base, refusal: 'No.' }, mode)).toBe('Would be refused: No.')
            expect(whatHappens({ ...base, supersededBy: 0 }, mode)).toBe('Superseded by entry 1')
            expect(whatHappens({ ...base, shadowedBy: 'BRANCH', targetScope: 'ORG' }, mode)).toBe('A branch assessment keeps '
                + 'answering for this release; this writes an organization assessment that applies to other releases only')
        }
    })

    it('a demotion name this build does not know is shown by its name', () => {
        expect(demotionWords('NEW_REASON')).toBe('NEW_REASON')
        expect(demotionWords('SAME_SCOPE_CONFLICT;SEVERITY_CHANGE'))
            .toBe('an existing analysis at this scope says otherwise; the statement changes the severity')
        // FDAW-232 T-9
        expect(demotionWords('NO_FINDING_ANALYSIS_WRITE;JUSTIFICATION_REQUIRED'))
            .toBe('you need Finding Analysis write at this scope; this organization requires a justification for Not affected')
    })

    // FDAW-227 T-21 (3.8)
    it('words the uncontrolled risk reasons', () => {
        expect(demotionWords('UNCONTROLLED_RISK_CONFLICT'))
            .toBe('this finding is recorded as an uncontrolled risk; a person decides a change of it')
        expect(demotionWords('PERSON_DECISION_REQUIRED')).toBe('a person must decide this change')
        expect(whatHappens({ ...base, verdict: 'STAGE', demotionReason: 'PERSON_DECISION_REQUIRED' }, 'AUTO_ACCEPT'))
            .toBe('Staged for review: a person must decide this change')
    })
})

describe('checks', () => {
    it('refused and superseded rows cannot be checked; shadowed and SAME rows can, unchecked', () => {
        expect([rowCheckable(base), rowCheckedByDefault(base)]).toEqual([true, true])
        expect([rowCheckable({ ...base, refusal: 'x' }), rowCheckedByDefault({ ...base, refusal: 'x' })]).toEqual([false, false])
        expect([rowCheckable({ ...base, supersededBy: 0 }), rowCheckedByDefault({ ...base, supersededBy: 0 })]).toEqual([false, false])
        expect([rowCheckable({ ...base, shadowedBy: 'RELEASE' }), rowCheckedByDefault({ ...base, shadowedBy: 'RELEASE' })])
            .toEqual([true, false])
        expect([rowCheckable({ ...base, change: 'SAME' }), rowCheckedByDefault({ ...base, change: 'SAME' })]).toEqual([true, false])
    })
})

describe('words', () => {
    it('scopes, current assessment, gaps, references and skips', () => {
        expect(scopeWords('ORG')).toBe('organization')
        expect(currentText(null)).toBe('None')
        expect(currentText({ state: 'EXPLOITABLE', scope: 'COMPONENT', justification: null })).toBe('Exploitable (Component)')
        expect(gapsText(['DISCOVERY_METHOD', 'RISK_LEVEL'])).toBe('discovery method, risk level')
        expect(refReasonText({ reason: 'NO_MATCHING_FINDING', packageHasOtherFindings: true }))
            .toBe('The package is in this release; this vulnerability is not reported for it')
        expect(refReasonText({ reason: 'OTHER_RELEASE', packageHasOtherFindings: false }))
            .toBe('names another release of this component (or a release this one is built from), not a package')
        expect(skipText({ reason: 'REFUSED', message: 'Because.' })).toBe('refused: Because.')
        expect(skipText({ reason: 'CHANGED_SINCE_PREVIEW', message: null })).toBe('changed since the preview')
    })

    it('the history link opens the release VEX tab', () => {
        expect(releaseVexTabRoute('r1')).toEqual({ name: 'ReleaseView', params: { uuid: 'r1' }, query: { tab: 'vex' } })
        expect(releaseVexTabRoute('')).toBeNull()
    })

    it('no text holds a banned word (FDAW-214 list)', () => {
        const texts = [...Object.values(SEVERITY_SOURCE_TEXT), ...Object.values(METHOD_SOURCE_TEXT),
            ...Object.values(UNMATCHED_REASON_TEXT), ...Object.values(REF_REASON_TEXT), ...Object.values(SKIP_REASON_TEXT),
            ...IMPORT_SCOPE_OPTIONS.map(o => o.label), ...IMPORT_ISSUER_OPTIONS.map(o => o.label),
            ...IMPORT_MODE_OPTIONS.map(o => o.label), whatHappens({ ...base, shadowedBy: 'RELEASE' }, 'AUTO_ACCEPT')]
        for (const t of texts) {
            for (const w of ['signed', 'approved', 'authorized', 'sign', 'critical', 'known unacceptable', 'reportable']) {
                expect(new RegExp(`\\b${w}\\b`, 'i').test(t), `${w} in ${t}`).toBe(false)
            }
        }
    })
})

function errorsAgainst (schema: GraphQLSchema, doc: any): string[] {
    return validate(schema, parse(doc.loc.source.body)).map(e => e.message)
}

describe.runIf(proSchema)('against the Pro schema', () => {
    it.each([
        ['PREVIEW_RELEASE_VEX_IMPORT', PREVIEW_RELEASE_VEX_IMPORT], ['APPLY_RELEASE_VEX_IMPORT', APPLY_RELEASE_VEX_IMPORT],
        ['GET_VEX_PROPOSALS', GET_VEX_PROPOSALS], ['GET_VEX_PROPOSALS_BY_RELEASE', GET_VEX_PROPOSALS_BY_RELEASE],
        ['GET_VEX_PROPOSAL', GET_VEX_PROPOSAL], ['UPDATE_VEX_PROPOSAL', UPDATE_VEX_PROPOSAL]
    ])('%s is valid', (_name, doc) => {
        expect(errorsAgainst(proSchema!, doc)).toEqual([])
    })

    it.each([
        ['ReleaseVexImportSeveritySource', SEVERITY_SOURCE_TEXT], ['ReleaseVexImportMethodSource', METHOD_SOURCE_TEXT],
        ['ReleaseVexImportUnmatchedReason', UNMATCHED_REASON_TEXT], ['ReleaseVexImportRefReason', REF_REASON_TEXT],
        ['ReleaseVexImportSkipReason', SKIP_REASON_TEXT]
    ])('every %s value has words, and only those', (name, table) => {
        expect(Object.keys(table).sort()).toEqual(enumValuesOf(proSchema!, name).sort())
    })

    it('the scope, issuer and mode choices are Pro enum values; every demotion reason has words', () => {
        const scopes = enumValuesOf(proSchema!, 'AnalysisScope')
        expect(IMPORT_SCOPE_OPTIONS.every(o => scopes.includes(o.value))).toBe(true)
        expect(IMPORT_ISSUER_OPTIONS.map(o => o.value).sort()).toEqual(enumValuesOf(proSchema!, 'IssuerClass').sort())
        const modes = enumValuesOf(proSchema!, 'ImportMode')
        expect(IMPORT_MODE_OPTIONS.every(o => modes.includes(o.value))).toBe(true)
        expect(Object.keys(DEMOTION_TEXT).sort()).toEqual(enumValuesOf(proSchema!, 'ImportDemotionReason').sort())
    })
})

describe('the proposal documents on the CE mirror', () => {
    it.each([
        ['GET_VEX_PROPOSALS', GET_VEX_PROPOSALS], ['GET_VEX_PROPOSALS_BY_RELEASE', GET_VEX_PROPOSALS_BY_RELEASE],
        ['GET_VEX_PROPOSAL without the additive line', withoutAdditiveFields(GET_VEX_PROPOSAL)],
        ['UPDATE_VEX_PROPOSAL', UPDATE_VEX_PROPOSAL]
    ])('%s is valid', (_name, doc) => {
        expect(errorsAgainst(ceSchema, doc)).toEqual([])
    })

    it('the review document selects the three fields on its additive line only', () => {
        const body = (GET_VEX_PROPOSAL as any).loc.source.body as string
        const line = body.split('\n').find(l => l.includes('discoveryMethod'))
        expect(line).toMatch(/discoveryMethod riskLevel controls \{ type description \} #additive-field/)
    })
})
