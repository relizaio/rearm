import { describe, expect, it } from 'vitest'
import { validate, Kind, type DocumentNode, type FieldNode, type GraphQLObjectType, type GraphQLSchema, type SelectionSetNode } from 'graphql'
import graphqlQueries from './graphqlQueries'
import { proSchema } from './schemaDriftSupport'

// T-1416: the participation view's four documents against the Pro schema. No CE row: the CE mirror lacks the
// participation queries and the properties fields until its sync.
const DOCUMENTS: Array<[string, DocumentNode]> = [
    ['FeatureSetParticipationOfComponentGql', graphqlQueries.FeatureSetParticipationOfComponentGql],
    ['FeatureSetParticipationOfBranchGql', graphqlQueries.FeatureSetParticipationOfBranchGql],
    ['ParticipationPropertiesOfComponentGql', graphqlQueries.ParticipationPropertiesOfComponentGql],
    ['ParticipationPropertiesOfBranchGql', graphqlQueries.ParticipationPropertiesOfBranchGql]
]

const fieldsOf = (type: string): string[] =>
    Object.keys(((proSchema as GraphQLSchema).getType(type) as GraphQLObjectType).getFields())

/** The field names selected directly under the first field called `name`, searched depth first. */
function selectionUnder (set: SelectionSetNode | undefined, name: string): string[] | null {
    for (const s of set?.selections ?? []) {
        if (s.kind !== Kind.FIELD) continue
        const f = s as FieldNode
        if (f.name.value === name) return (f.selectionSet?.selections ?? []).map(x => (x as FieldNode).name.value)
        const inner = selectionUnder(f.selectionSet, name)
        if (inner) return inner
    }
    return null
}

describe('the participation documents vs the Pro schema (skipped when it is not checked out alongside)', () => {
    for (const [name, doc] of DOCUMENTS) {
        it.runIf(proSchema)(`T-1416 ${name} validates against the Pro schema`, () => {
            expect(validate(proSchema as GraphQLSchema, doc).map(e => e.message)).toEqual([])
        })
    }

    it.runIf(proSchema)('T-1416 the Pro types carry the fields the view reads', () => {
        expect(fieldsOf('FeatureSetParticipation')).toEqual(expect.arrayContaining(
            ['featureSet', 'source', 'status', 'branch', 'autoIntegrateInclusion', 'sourcePattern', 'matchedBy']))
        expect(fieldsOf('RepositoryProperty')).toEqual(expect.arrayContaining(['key', 'value', 'source', 'syncedAt']))
    })

    it('T-1416 each participation document selects exactly key, value and source under matchedBy', () => {
        for (const doc of [graphqlQueries.FeatureSetParticipationOfComponentGql, graphqlQueries.FeatureSetParticipationOfBranchGql]) {
            const op: any = doc.definitions[0]
            expect(selectionUnder(op.selectionSet, 'matchedBy')).toEqual(['key', 'value', 'source'])
        }
    })
})
