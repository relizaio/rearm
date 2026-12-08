import { describe, it, expect } from 'vitest'
import { coerceInputValue, GraphQLError, type GraphQLInputType, type GraphQLSchema } from 'graphql'
import { assessmentInputOf, emptyAssessmentForm } from './assessmentFields'
import { proSchema } from './schemaDriftSupport'

/**
 * FDAW-17c (FDAW-73 row 16): the assessment keys the triage dialogs merge into their mutation
 * input coerce against the Pro schema's CreateVulnAnalysisInput and UpdateVulnAnalysisInput.
 * Document validation cannot see an enum value passed as a variable; coercion can (the pattern
 * of attestationVariablesCoercion.spec.ts). The dialogs send none of the keys on CE (its schema has
 * them since the CE catch-up, FDAW-194), so only Pro is checked; absent, the cells report SKIPPED.
 */
function inputType (schema: GraphQLSchema, mutation: string): GraphQLInputType {
    const field = schema.getMutationType()!.getFields()[mutation]
    const arg = field.args.find(a => a.name === 'analysis')
    if (!arg) throw new Error(`${mutation} has no argument analysis`)
    return arg.type
}

function coerceErrors (schema: GraphQLSchema, mutation: string, value: unknown): string[] {
    const errors: string[] = []
    coerceInputValue(value, inputType(schema, mutation), (_p, _v, err: GraphQLError) => errors.push(err.message))
    return errors
}

const ALL_THREE = assessmentInputOf(emptyAssessmentForm(), {
    ...emptyAssessmentForm(),
    discoveryMethod: 'SECURITY_TESTING',
    riskLevel: 'NEGLIGIBLE',
    controls: [{ type: 'COMPENSATING', description: 'network isolated' }, { type: 'PLANNED_UPDATE', description: 'next release' }]
})

/** FDAW-162 T-13: the six keys, the three of FDAW-17 and the residual risk conclusion. */
const ALL_SIX = assessmentInputOf(emptyAssessmentForm(), {
    discoveryMethod: 'SECURITY_TESTING',
    riskLevel: 'NEGLIGIBLE',
    controls: [{ type: 'COMPENSATING', description: 'network isolated' }],
    residualRiskAcceptability: 'NOT_ACCEPTABLE',
    residualRiskRationale: 'Reachable on the service port; fixed in the next release.',
    riskFileReference: 'SRMR-014 section 4.2'
})

const CREATE = {
    org: '00000000-0000-0000-0000-000000000001',
    location: 'pkg:npm/vite@5.4.8',
    locationType: 'PURL',
    findingId: 'CVE-2025-31125',
    findingType: 'VULNERABILITY',
    scope: 'ORG',
    scopeUuid: '00000000-0000-0000-0000-000000000001',
    state: 'EXPLOITABLE'
}

const UPDATE = {
    analysisUuid: '00000000-0000-0000-0000-0000000000aa',
    state: 'EXPLOITABLE'
}

describe.runIf(proSchema)('assessment input coerces against the Pro schema', () => {
    const schema = proSchema as GraphQLSchema

    it('the built keys are the three fields', () => {
        expect(Object.keys(ALL_THREE).sort()).toEqual(['controls', 'discoveryMethod', 'riskLevel'])
    })

    it('CreateVulnAnalysisInput with all three fields', () => {
        expect(coerceErrors(schema, 'createVulnAnalysis', { ...CREATE, ...ALL_THREE })).toEqual([])
    })

    it('UpdateVulnAnalysisInput with all three fields', () => {
        expect(coerceErrors(schema, 'updateVulnAnalysis', { ...UPDATE, ...ALL_THREE })).toEqual([])
    })

    it('the six keys coerce against both inputs (FDAW-162 T-13)', () => {
        expect(Object.keys(ALL_SIX).sort()).toEqual(['controls', 'discoveryMethod', 'residualRiskAcceptability',
            'residualRiskRationale', 'riskFileReference', 'riskLevel'])
        expect(coerceErrors(schema, 'createVulnAnalysis', { ...CREATE, ...ALL_SIX })).toEqual([])
        expect(coerceErrors(schema, 'updateVulnAnalysis', { ...UPDATE, ...ALL_SIX })).toEqual([])
    })

    it('a residual risk acceptability outside the enum does not coerce (FDAW-162 T-13)', () => {
        const maybe = { residualRiskAcceptability: 'MAYBE' }
        expect(coerceErrors(schema, 'createVulnAnalysis', { ...CREATE, ...maybe }).length).toBeGreaterThan(0)
        expect(coerceErrors(schema, 'updateVulnAnalysis', { ...UPDATE, ...maybe }).length).toBeGreaterThan(0)
    })

    it('the update plan coerces against both inputs; a value outside the enum does not (FDAW-218 T-14)', () => {
        const legacy = { ...emptyAssessmentForm(), residualRiskAcceptability: 'NOT_ACCEPTABLE', patchDisposition: 'OUT_OF_CYCLE' }
        const moved = assessmentInputOf(legacy, { ...legacy, residualRiskAcceptability: 'ACCEPTABLE' })
        expect(moved).toEqual({ residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'OUT_OF_CYCLE' })
        for (const plan of ['NOT_NEEDED', 'REGULAR_CYCLE', 'OUT_OF_CYCLE']) {
            expect(coerceErrors(schema, 'createVulnAnalysis', { ...CREATE, ...moved, patchDisposition: plan })).toEqual([])
            expect(coerceErrors(schema, 'updateVulnAnalysis', { ...UPDATE, ...moved, patchDisposition: plan })).toEqual([])
        }
        const sometime = { patchDisposition: 'SOMETIME' }
        expect(coerceErrors(schema, 'createVulnAnalysis', { ...CREATE, ...sometime }).length).toBeGreaterThan(0)
        expect(coerceErrors(schema, 'updateVulnAnalysis', { ...UPDATE, ...sometime }).length).toBeGreaterThan(0)
    })

    it('an emptied controls list coerces (it clears the stored controls)', () => {
        const cleared = assessmentInputOf({ ...emptyAssessmentForm(), controls: [{ type: 'DESIGN', description: 'd' }] }, emptyAssessmentForm())
        expect(cleared).toEqual({ controls: [] })
        expect(coerceErrors(schema, 'updateVulnAnalysis', { ...UPDATE, ...cleared })).toEqual([])
    })

    it('a control of type OTHER does not coerce (the control of the test)', () => {
        const controls = [{ type: 'OTHER', description: 'x' }]
        expect(coerceErrors(schema, 'updateVulnAnalysis', { ...UPDATE, controls }).length).toBeGreaterThan(0)
        expect(coerceErrors(schema, 'createVulnAnalysis', { ...CREATE, controls }).length).toBeGreaterThan(0)
    })
})
