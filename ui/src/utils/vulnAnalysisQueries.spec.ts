import { describe, it, expect } from 'vitest'
import { parse, validate, type GraphQLSchema } from 'graphql'
import { vulnAnalysisFieldsFragment, ORG_ASSESSMENTS_TO_CONFIRM_QUERY, CONFIRM_ORG_ASSESSMENTS_MUTATION, clearVulnAnalysisConclusionMutation, updateVulnAnalysisAwarenessMutation, updateVulnAnalysisCorrectionReferenceMutation } from './vulnAnalysisQueries'
import { ceSchema, proSchema } from './schemaDriftSupport'

/**
 * FDAW-17c (FDAW-73 row 16): the finding analysis selection the Finding Analysis page and the
 * Finding Analysis Records dialog interpolate into their queries. Interpolated, so
 * scripts/validate-graphql.mjs skips those documents; they are validated here, for every query
 * root the two views use. The CE fragment validates against the CE schema (always present),
 * the Pro fragment against Pro (SKIPPED when the rearm-core checkout is absent).
 */
const documents = (fields: string): string[] => [
    `query getVulnAnalysisByRelease($releaseUuid: ID!) { getVulnAnalysisByRelease(releaseUuid: $releaseUuid) { ${fields} } }`,
    `query getVulnAnalysisByBranch($branchUuid: ID!) { getVulnAnalysisByBranch(branchUuid: $branchUuid) { ${fields} } }`,
    `query getVulnAnalysisByComponent($componentUuid: ID!) { getVulnAnalysisByComponent(componentUuid: $componentUuid) { ${fields} } }`,
    `query getVulnAnalysisByPerspective($perspectiveUuid: ID!) { getVulnAnalysisByPerspective(perspectiveUuid: $perspectiveUuid) { ${fields} } }`,
    `query getVulnAnalysis($org: ID!) { getVulnAnalysis(org: $org) { ${fields} } }`,
    `query getVulnAnalysisByLocationAndFinding($org: ID!, $location: String!, $findingId: String!, $findingType: FindingType!) {
        getVulnAnalysisByLocationAndFinding(org: $org, location: $location, findingId: $findingId, findingType: $findingType) { ${fields} }
    }`
]

const count = (text: string, word: string) => (text.match(new RegExp(`\\b${word}\\b`, 'g')) || []).length
const historyOf = (fields: string) => fields.slice(fields.indexOf('analysisHistory'), fields.indexOf('releaseDetails'))
const recordOf = (fields: string) => fields.slice(0, fields.indexOf('analysisHistory'))

describe('CE fragment', () => {
    const ce = vulnAnalysisFieldsFragment(false)

    it.each(documents(ce).map((d, i) => [i, d]))('document %i validates against the CE schema', (_i, doc) => {
        expect(validate(ceSchema, parse(doc as string))).toEqual([])
    })

    it('selects responses, recommendation and workaround on the record and inside analysisHistory', () => {
        for (const part of [recordOf(ce), historyOf(ce)]) {
            for (const field of ['responses', 'recommendation', 'workaround']) {
                expect(count(part, field), field).toBe(1)
            }
        }
    })

    it('selects none of the typed assessment fields', () => {
        for (const field of ['discoveryMethod', 'riskLevel', 'controls', 'residualRiskAcceptability',
            'residualRiskRationale', 'riskFileReference', 'patchDisposition']) {
            expect(ce).not.toContain(field)
        }
    })
})

describe.runIf(proSchema)('Pro fragment', () => {
    const pro = vulnAnalysisFieldsFragment(true)

    it.each(documents(pro).map((d, i) => [i, d]))('document %i validates against the Pro schema', (_i, doc) => {
        expect(validate(proSchema as GraphQLSchema, parse(doc as string))).toEqual([])
    })

    it('selects the three fields on the record and inside analysisHistory, controls { type description } twice', () => {
        for (const part of [recordOf(pro), historyOf(pro)]) {
            for (const field of ['discoveryMethod', 'riskLevel', 'controls', 'responses', 'recommendation', 'workaround']) {
                expect(count(part, field), field).toBe(1)
            }
        }
        expect(pro.replace(/\s+/g, ' ').match(/controls \{ type description \}/g)).toHaveLength(2)
    })

    it('selects the residual risk conclusion and the update plan on the record and inside analysisHistory (FDAW-162 T-14, FDAW-218 T-14)', () => {
        for (const part of [recordOf(pro), historyOf(pro)]) {
            for (const field of ['residualRiskAcceptability', 'residualRiskRationale', 'riskFileReference', 'patchDisposition']) {
                expect(count(part, field), field).toBe(1)
            }
        }
    })
})

describe('FDAW-219 T-10: the withdrawal of a conclusion', () => {
    it('the Pro fragment selects conclusionWithdrawal { reason withdrawnBy withdrawnByName } inside analysisHistory only', () => {
        const pro = vulnAnalysisFieldsFragment(true)
        expect(count(historyOf(pro), 'conclusionWithdrawal')).toBe(1)
        expect(count(recordOf(pro), 'conclusionWithdrawal')).toBe(0)
        expect(historyOf(pro).replace(/\s+/g, ' ')).toContain('conclusionWithdrawal { reason withdrawnBy withdrawnByName }')
    })

    it('the CE fragment does not select it, and the withdrawal mutation validates against the CE schema', () => {
        expect(vulnAnalysisFieldsFragment(false)).not.toContain('conclusionWithdrawal')
        expect(validate(ceSchema, parse(clearVulnAnalysisConclusionMutation()))).toEqual([])
    })

    it.runIf(proSchema)('the mutation, selecting the Pro fragment, validates against the Pro schema', () => {
        const doc = clearVulnAnalysisConclusionMutation()
        expect(doc).toContain('clearVulnAnalysisConclusion(analysisUuid: $analysisUuid, reason: $reason)')
        expect(validate(proSchema as GraphQLSchema, parse(doc))).toEqual([])
    })
})

describe('FDAW-220 T-13: who concluded', () => {
    it('the Pro fragment selects conclusionRecord on the record and concludedBy / concludedAt inside analysisHistory', () => {
        const pro = vulnAnalysisFieldsFragment(true)
        expect(count(recordOf(pro), 'conclusionRecord')).toBe(1)
        expect(count(historyOf(pro), 'conclusionRecord')).toBe(0)
        expect(recordOf(pro).replace(/\s+/g, ' ')).toContain(
            'conclusionRecord { concludedBy { user name } concludedByKind concludedAt derived reconfirmationNeeded }')
        expect(historyOf(pro).replace(/\s+/g, ' ')).toContain('concludedBy { user name } concludedAt')
        expect(count(historyOf(pro), 'concludedByKind')).toBe(0)
    })

    it('the CE fragment selects none of it', () => {
        const ce = vulnAnalysisFieldsFragment(false)
        for (const field of ['conclusionRecord', 'concludedBy', 'concludedAt', 'concludedByKind', 'reconfirmationNeeded']) {
            expect(ce).not.toContain(field)
        }
    })
})

describe.runIf(proSchema)('FDAW-165 3.9: the Confirm for this release documents', () => {
    it.each([['query', ORG_ASSESSMENTS_TO_CONFIRM_QUERY], ['mutation', CONFIRM_ORG_ASSESSMENTS_MUTATION]])(
        'the %s validates against the Pro schema', (_k, doc) => {
            expect(validate(proSchema as GraphQLSchema, parse(doc as string))).toEqual([])
        })
})

describe('FDAW-165 3.9: the Confirm for this release documents (CE)', () => {
    it('both validate against the CE schema, which declares them with the shared schema files (only Pro serves them)', () => {
        expect(validate(ceSchema, parse(ORG_ASSESSMENTS_TO_CONFIRM_QUERY))).toEqual([])
        expect(validate(ceSchema, parse(CONFIRM_ORG_ASSESSMENTS_MUTATION))).toEqual([])
    })
})

describe('FDAW-175 T-13: the VEX import a history entry came from', () => {
    it('the Pro fragment selects importedFromArtifact and importedFromProposal inside analysisHistory only', () => {
        const pro = vulnAnalysisFieldsFragment(true)
        for (const field of ['importedFromArtifact', 'importedFromProposal']) {
            expect(count(historyOf(pro), field), field).toBe(1)
            expect(count(recordOf(pro), field), field).toBe(0)
        }
    })

    it('the CE fragment does not select them', () => {
        const ce = vulnAnalysisFieldsFragment(false)
        expect(ce).not.toContain('importedFromArtifact')
        expect(ce).not.toContain('importedFromProposal')
    })
})

describe('FDAW-226 T-13: the awareness date', () => {
    it('the Pro fragment selects awareness on the record and the four keys inside analysisHistory only', () => {
        const pro = vulnAnalysisFieldsFragment(true)
        expect(count(recordOf(pro), 'awareness')).toBe(1)
        expect(count(historyOf(pro), 'awareness')).toBe(0)
        expect(recordOf(pro).replace(/\s+/g, ' ')).toContain(
            'awareness { at source reason derived firstSeenAt firstSeenSource laterThanFirstSeen }')
        expect(historyOf(pro).replace(/\s+/g, ' ')).toContain(
            'awarenessAt awarenessSource awarenessReason awarenessEdit { editedBy editedByName }')
        for (const field of ['awarenessAt', 'awarenessSource', 'awarenessReason', 'awarenessEdit']) {
            expect(count(recordOf(pro), field), field).toBe(0)
            expect(count(historyOf(pro), field), field).toBe(1)
        }
    })

    it('the CE fragment selects none of it, and the awareness mutation validates against the CE schema', () => {
        expect(vulnAnalysisFieldsFragment(false).toLowerCase()).not.toContain('awareness')
        expect(validate(ceSchema, parse(updateVulnAnalysisAwarenessMutation()))).toEqual([])
    })

    it('the mutation names its three arguments', () => {
        expect(updateVulnAnalysisAwarenessMutation()).toContain(
            'updateVulnAnalysisAwareness(analysisUuid: $analysisUuid, date: $date, reason: $reason)')
    })

    it.runIf(proSchema)('the mutation, selecting the Pro fragment, validates against the Pro schema', () => {
        expect(validate(proSchema as GraphQLSchema, parse(updateVulnAnalysisAwarenessMutation()))).toEqual([])
    })
})

describe('FDAW-227 3.6: the correction/CAPA reference', () => {
    it('the Pro fragment selects the record and the entry keys', () => {
        const pro = vulnAnalysisFieldsFragment(true)
        expect(recordOf(pro).replace(/\s+/g, ' ')).toContain('correctionReference { reference setByName setAt }')
        expect(historyOf(pro).replace(/\s+/g, ' ')).toContain(
            'correctionReference correctionReferenceEdit { editedBy editedByName }')
        expect(count(recordOf(pro), 'correctionReferenceEdit')).toBe(0)
        expect(count(historyOf(pro), 'correctionReference')).toBe(1)
    })

    it('the CE fragment selects none of it, and the mutation validates against the CE schema', () => {
        expect(vulnAnalysisFieldsFragment(false)).not.toContain('correctionReference')
        expect(validate(ceSchema, parse(updateVulnAnalysisCorrectionReferenceMutation()))).toEqual([])
    })

    it('the mutation names its two arguments, the reference nullable', () => {
        const m = updateVulnAnalysisCorrectionReferenceMutation()
        expect(m).toContain('($analysisUuid: ID!, $reference: String)')
        expect(m).toContain('updateVulnAnalysisCorrectionReference(analysisUuid: $analysisUuid, reference: $reference)')
    })

    it.runIf(proSchema)('the mutation and the fragment validate against the Pro schema', () => {
        expect(validate(proSchema as GraphQLSchema, parse(updateVulnAnalysisCorrectionReferenceMutation()))).toEqual([])
        for (const d of documents(vulnAnalysisFieldsFragment(true))) {
            expect(validate(proSchema as GraphQLSchema, parse(d))).toEqual([])
        }
    })
})
