import { describe, expect, it } from 'vitest'
import { execute, validate, type GraphQLSchema } from 'graphql'
import graphqlQueries from './graphqlQueries'
import { ceSchema, enumValuesOf, proSchema } from './schemaDriftSupport'
import {
    ComponentStatus, MIN_LIFECYCLES, RANGE_EXTENTS, REFERENCE_STATUSES, REFERENCE_TYPES, SCOPE_STATES, SOURCE_KINDS, SUPERSESSIONS, TARGET_MODES
} from './releaseReferences'
import { A, B, BRANCH_ANSWER, DOC, FS_BRANCH, P2, P2_ANSWER } from './__fixtures__/releaseReferences/fixtures'

// TPF-333 T-2640 (design TPF-308 4.2): the release reference documents against the target schema, the
// fixtures of the panel spec are exactly what the tab's document selects, and the enum lists of
// releaseReferences.ts are the schema's. The rows that need the target schema run only where it is
// present; the pin candidates document uses a field this repository's schema has too.

const errorsAgainst = (schema: GraphQLSchema, doc: any) => validate(schema, doc).map(e => e.message)

describe('the release reference documents (T-2640)', () => {
    it.runIf(proSchema)('the three release reference documents validate on the target schema', () => {
        const target = proSchema as GraphQLSchema
        for (const doc of [graphqlQueries.ReleaseReferencesOfReleaseGql, graphqlQueries.CreateReleaseReferenceGql,
            graphqlQueries.ArchiveReleaseReferenceGql]) {
            expect(errorsAgainst(target, doc)).toEqual([])
        }
    })

    it.runIf(proSchema)('the pin candidates document validates on the target schema', () => {
        expect(errorsAgainst(proSchema as GraphQLSchema, graphqlQueries.ReleaseReferencePinCandidatesGql)).toEqual([])
    })

    it('the pin candidates document validates on this repository\'s schema', () => {
        expect(errorsAgainst(ceSchema, graphqlQueries.ReleaseReferencePinCandidatesGql)).toEqual([])
    })

    it.runIf(proSchema)('the panel fixtures come back unchanged through the tab document on the target schema', async () => {
        for (const [release, answer] of [[DOC.uuid, A], ['00000000-0000-4000-8000-000000000102', B]] as const) {
            const seen: any[] = []
            const rootValue = {
                releaseReferencesOfSource: (args: any) => { seen.push(['source', args]); return answer.outgoing },
                releaseReferencesToRelease: (args: any) => {
                    seen.push(['to', args])
                    return args.type === 'DESCRIBES' ? answer.describedBy : answer.derivedBy
                }
            }
            const result: any = await execute({
                schema: proSchema as GraphQLSchema,
                document: graphqlQueries.ReleaseReferencesOfReleaseGql,
                rootValue,
                variableValues: { releaseUuid: release }
            })
            expect(result.errors).toBeUndefined()
            expect(JSON.parse(JSON.stringify(result.data))).toEqual(answer)
            expect(seen).toEqual([
                ['source', { releaseUuid: release, status: 'ACTIVE' }],
                ['to', { releaseUuid: release, type: 'DESCRIBES' }],
                ['to', { releaseUuid: release, type: 'DERIVED_FROM' }]
            ])
        }
    })

    it.runIf(proSchema)('the branch document validates on the target schema (T-4559)', () => {
        expect(errorsAgainst(proSchema as GraphQLSchema, graphqlQueries.ReleaseReferencesOfBranchGql)).toEqual([])
    })

    it.runIf(proSchema)('the branch fixtures come back unchanged through the branch document (T-4559)', async () => {
        const seen: any[] = []
        const result: any = await execute({
            schema: proSchema as GraphQLSchema,
            document: graphqlQueries.ReleaseReferencesOfBranchGql,
            rootValue: { releaseReferencesOfSourceBranch: (args: any) => { seen.push(args); return BRANCH_ANSWER.outgoing } },
            variableValues: { branchUuid: FS_BRANCH.uuid }
        })
        expect(result.errors).toBeUndefined()
        expect(JSON.parse(JSON.stringify(result.data))).toEqual(BRANCH_ANSWER)
        expect(seen).toEqual([{ branchUuid: FS_BRANCH.uuid, status: 'ACTIVE' }])
    })

    it.runIf(proSchema)('the target side fixtures carry the new fields through the tab document (T-4559)', async () => {
        const result: any = await execute({
            schema: proSchema as GraphQLSchema,
            document: graphqlQueries.ReleaseReferencesOfReleaseGql,
            rootValue: {
                releaseReferencesOfSource: () => [],
                releaseReferencesToRelease: (args: any) => args.type === 'DESCRIBES' ? P2_ANSWER.describedBy : []
            },
            variableValues: { releaseUuid: P2.uuid }
        })
        expect(result.errors).toBeUndefined()
        expect(JSON.parse(JSON.stringify(result.data.describedBy))).toEqual(P2_ANSWER.describedBy)
        expect(P2_ANSWER.describedBy.every(l => l.sourceKind === 'RELEASE' && l.sourceBranch === null)).toBe(true)
    })

    it.runIf(proSchema)('the new enum lists are the target schema\'s (T-4559)', () => {
        const target = proSchema as GraphQLSchema
        expect(SOURCE_KINDS).toEqual(enumValuesOf(target, 'ReleaseReferenceSourceKind'))
        expect(MIN_LIFECYCLES).toEqual(enumValuesOf(target, 'ReleaseReferenceMinLifecycle'))
        expect(SUPERSESSIONS).toEqual(enumValuesOf(target, 'ReleaseReferenceSupersession'))
    })

    it.runIf(proSchema)('the enum lists are the target schema\'s', () => {
        const target = proSchema as GraphQLSchema
        expect(REFERENCE_TYPES).toEqual(enumValuesOf(target, 'ReleaseReferenceType'))
        expect(TARGET_MODES).toEqual(enumValuesOf(target, 'ReleaseReferenceTargetMode'))
        expect(RANGE_EXTENTS).toEqual(enumValuesOf(target, 'ReleaseReferenceRangeExtent'))
        expect(SCOPE_STATES).toEqual(enumValuesOf(target, 'ReleaseReferenceScopeState'))
        expect(REFERENCE_STATUSES).toEqual(enumValuesOf(target, 'ReleaseReferenceStatus'))
        expect(enumValuesOf(target, 'Status')).toContain(ComponentStatus.ARCHIVED)
    })
})
