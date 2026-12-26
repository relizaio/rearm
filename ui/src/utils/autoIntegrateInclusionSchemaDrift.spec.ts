import { describe, it, expect } from 'vitest'
import { validate, type DocumentNode, type GraphQLInputObjectType, type GraphQLSchema } from 'graphql'
import graphqlQueries from './graphqlQueries'
import { enumValuesOf, proSchema } from './schemaDriftSupport'
import { AutoIntegrateInclusion } from './autoIntegrateInclusion'

// The per-dependency auto-integrate inclusion setting (task TPF-404, T-6108): the branch documents and the two
// participation documents select autoIntegrateInclusion, and the branch update sends it. They are checked against
// the Pro schema, which declares the field and its enum. No CE row: the CE mirror lacks the field until its sync.
const DOCUMENTS: Array<[string, DocumentNode]> = [
    ['BranchesGql', graphqlQueries.BranchesGql],
    ['BranchGqlMutate', graphqlQueries.BranchGqlMutate],
    ['FeatureSetParticipationOfComponentGql', graphqlQueries.FeatureSetParticipationOfComponentGql],
    ['FeatureSetParticipationOfBranchGql', graphqlQueries.FeatureSetParticipationOfBranchGql]
]

describe('the auto-integrate inclusion setting vs the Pro schema (skipped when it is not checked out alongside)', () => {
    for (const [name, doc] of DOCUMENTS) {
        it.runIf(proSchema)(`T-6108 ${name} validates against the Pro schema`, () => {
            expect(validate(proSchema as GraphQLSchema, doc).map(e => e.message)).toEqual([])
        })
    }

    it.runIf(proSchema)('T-6108 the Pro enum has exactly the values of the UI enum', () => {
        expect(enumValuesOf(proSchema as GraphQLSchema, 'AutoIntegrateInclusion').sort())
            .toEqual(Object.values(AutoIntegrateInclusion).sort())
    })

    it.runIf(proSchema)('T-6108 ChildComponentInput of the Pro schema carries the field the store sends', () => {
        const input = (proSchema as GraphQLSchema).getType('ChildComponentInput') as GraphQLInputObjectType
        expect(input).toBeTruthy()
        expect(Object.keys(input.getFields())).toContain('autoIntegrateInclusion')
        expect(String(input.getFields().autoIntegrateInclusion.type)).toBe('AutoIntegrateInclusion')
    })
})
