import { describe, it, expect } from 'vitest'
import { validate, parse, type GraphQLSchema } from 'graphql'
import { GET_SAFETY_PROPOSALS, GET_SAFETY_PROPOSALS_BY_RELEASE, GET_SAFETY_RELEASE_VIEW } from './safetyContext'
import { ceSchema, proSchema } from '../utils/schemaDriftSupport'
import { withoutAdditiveFields } from '../utils/graphqlDriftFallback'

/**
 * SAFE-69 (REQ-6902): the release view document interpolates the shared entry field list, so
 * scripts/validate-graphql.mjs skips it (it cannot resolve `${` from source text; see
 * utils/sbomComponentsSchemaDrift.spec.ts). This is its static validation.
 *
 * Not validated against the CE schema: the CE backend copy lacks the SAFE-56 package counts and the
 * SAFE-69 self counts and own-entry flag until the CE sync copies them over.
 */
function errorsAgainst (schema: GraphQLSchema, doc: any): string[] {
    return validate(schema, parse(doc.loc.source.body)).map(e => e.message)
}

describe('the interpolated release view document', () => {
    it('parses after interpolation and selects the SAFE-69 fields', () => {
        const body = GET_SAFETY_RELEASE_VIEW.loc!.source.body
        expect(() => parse(body)).not.toThrow()
        for (const f of ['selfComponentCount', 'selfUndeclaredComponentCount', 'fromOwnEntryOnly']) expect(body).toContain(f)
    })

    // runIf, not an early return: an early return reports PASSED when the Pro schema is absent.
    it.runIf(proSchema)('validates against the Pro schema', () => {
        expect(errorsAgainst(proSchema as GraphQLSchema, GET_SAFETY_RELEASE_VIEW)).toEqual([])
    })
})

/**
 * SAFE-72 (architecture round 4, 4.4): the two proposal list documents select rejectedOnOtherVersion on an
 * #additive-field line. The full documents validate against the Pro schema; their core forms (the line
 * stripped) validate against the CE schema, which lacks the field until the CE sync.
 */
describe('the interpolated proposal list documents', () => {
    const DOCS = { GET_SAFETY_PROPOSALS, GET_SAFETY_PROPOSALS_BY_RELEASE }

    for (const [name, doc] of Object.entries(DOCS)) {
        it(`${name} parses after interpolation and selects rejectedOnOtherVersion on an additive line`, () => {
            const body = doc.loc!.source.body
            expect(() => parse(body)).not.toThrow()
            const lines = body.split('\n').filter(l => l.includes('rejectedOnOtherVersion'))
            expect(lines.map(l => l.trim())).toEqual(['rejectedOnOtherVersion { version level otherVersionCount } #additive-field'])
            const core = withoutAdditiveFields(doc).loc!.source.body
            expect(core).not.toContain('rejectedOnOtherVersion')
            expect(core).toContain('levelNormalized')
        })

        it.runIf(proSchema)(`${name} validates against the Pro schema`, () => {
            expect(errorsAgainst(proSchema as GraphQLSchema, doc)).toEqual([])
        })

        it(`${name} core form validates against the CE schema`, () => {
            expect(errorsAgainst(ceSchema, withoutAdditiveFields(doc))).toEqual([])
        })
    }
})
