import { describe, it, expect, vi } from 'vitest'
import { validate, type DocumentNode, type GraphQLInputObjectType, type GraphQLSchema } from 'graphql'
import { enumValuesOf, proSchema } from './schemaDriftSupport'

// T-725: the feature-set property pattern and repository property documents, and the values the UI sends, against the
// Pro schema. No CE row: the CE mirror lacks these fields until its sync.
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))
vi.mock('./graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('./keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))

const graphqlQueries = (await import('./graphqlQueries')).default
const q = await import('./propertyPatternQueries')
const { PROPERTY_SOURCES, toPatternInput } = await import('./propertyPatterns')

const DOCUMENTS: Array<[string, DocumentNode]> = [
    ['BranchesGql', graphqlQueries.BranchesGql],
    ['BranchGqlMutate', graphqlQueries.BranchGqlMutate],
    ['PREVIEW_DEPENDENCY_PATTERN_QUERY', q.PREVIEW_DEPENDENCY_PATTERN_QUERY],
    ['REPOSITORY_PROPERTY_KEYS_QUERY', q.REPOSITORY_PROPERTY_KEYS_QUERY],
    ['VCS_REPOSITORY_PROPERTIES_QUERY', q.VCS_REPOSITORY_PROPERTIES_QUERY],
    ['COMPONENT_REPOSITORY_PROPERTIES_QUERY', q.COMPONENT_REPOSITORY_PROPERTIES_QUERY],
    ['CLEAR_REPOSITORY_PROPERTIES_MUTATION', q.CLEAR_REPOSITORY_PROPERTIES_MUTATION]
]

const P1 = {
    uuid: 'u1', pattern: null, targetBranchName: null, defaultStatus: 'TRANSIENT', fallbackToBase: 'ENABLED',
    matchTarget: 'PROPERTY', propertyConditions: [{ key: 'team', values: ['payments'] }], acceptedSources: ['ORG_SYNC']
}
const N1 = {
    uuid: 'u2', pattern: '^api-.*', targetBranchName: 'main', defaultStatus: 'REQUIRED', fallbackToBase: 'DISABLED',
    matchTarget: 'NAME', propertyConditions: null, acceptedSources: null
}

describe('feature-set property patterns vs the Pro schema (skipped when it is not checked out alongside)', () => {
    for (const [name, doc] of DOCUMENTS) {
        it.runIf(proSchema)(`T-725 ${name} validates against the Pro schema`, () => {
            expect(validate(proSchema as GraphQLSchema, doc).map(e => e.message)).toEqual([])
        })
    }

    it.runIf(proSchema)('T-725 PropertySource has the UI sources in order', () => {
        expect(enumValuesOf(proSchema as GraphQLSchema, 'PropertySource')).toEqual(PROPERTY_SOURCES.map(s => s.value))
        expect(PROPERTY_SOURCES.map(s => s.value)).toEqual(['ORG_SYNC', 'CI_KEY', 'CI_FEDERATED'])
    })

    it.runIf(proSchema)('T-725 DependencyPatternTarget is NAME and PROPERTY', () => {
        expect(enumValuesOf(proSchema as GraphQLSchema, 'DependencyPatternTarget')).toEqual(['NAME', 'PROPERTY'])
    })

    it.runIf(proSchema)('T-725 PropertyConditionInput has exactly key and values', () => {
        const input = (proSchema as GraphQLSchema).getType('PropertyConditionInput') as GraphQLInputObjectType
        expect(Object.keys(input.getFields())).toEqual(['key', 'values'])
    })

    it.runIf(proSchema)('T-725 every key toPatternInput sends is a DependencyPatternInput field', () => {
        const fields = Object.keys(((proSchema as GraphQLSchema).getType('DependencyPatternInput') as GraphQLInputObjectType).getFields())
        for (const p of [P1, N1]) {
            for (const key of Object.keys(toPatternInput(p))) expect(fields).toContain(key)
        }
    })
})
