import { beforeEach, describe, expect, it, vi } from 'vitest'

// T-721: a feature-set save sends every dependency pattern as its input type: a name pattern with exactly its five
// fields, a property pattern with its conditions and sources copied unchanged, pattern null and no __typename. The
// GraphQL client and keycloak are mocked so the store module loads under node (the storeUpdateInstance.spec.ts idiom).
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))

const store = (await import('@/store')).default.store

const P1: any = {
    __typename: 'DependencyPattern', uuid: 'u1', pattern: null, targetBranchName: null, defaultStatus: 'TRANSIENT',
    fallbackToBase: 'ENABLED', matchTarget: 'PROPERTY',
    propertyConditions: [
        { __typename: 'PropertyCondition', key: 'team', values: [' payments ', 'search'] },
        { __typename: 'PropertyCondition', key: 'tier', values: ['2', '1'] }
    ],
    acceptedSources: ['CI_KEY', 'ORG_SYNC']
}
const N1: any = {
    __typename: 'DependencyPattern', uuid: 'u2', pattern: '^api-.*', targetBranchName: 'main', defaultStatus: 'REQUIRED',
    fallbackToBase: 'DISABLED', matchTarget: 'NAME', propertyConditions: null, acceptedSources: null
}

function featureSet (dependencyPatterns: any[]): any {
    return {
        uuid: 'b1', name: 'fs', vcs: null, vcsBranch: null, versionSchema: 'semver', metadata: '', dependencies: [],
        dependencyPatterns, autoIntegrate: 'ENABLED', type: 'REGULAR', marketingVersionSchema: null,
        findingAnalyticsParticipation: 'INCLUDED'
    }
}

describe('store action updateBranch: dependency patterns', () => {
    beforeEach(() => {
        mutate.mockReset()
        mutate.mockResolvedValue({ data: { updateBranch: { uuid: 'b1', component: 'c1', name: 'fs' } } })
    })

    it('T-721 sends a name and a property pattern as their exact inputs, in order', async () => {
        await store.dispatch('updateBranch', featureSet([N1, P1]))
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(mutate.mock.calls[0][0].variables.br.dependencyPatterns).toStrictEqual([
            { uuid: 'u2', pattern: '^api-.*', targetBranchName: 'main', defaultStatus: 'REQUIRED', fallbackToBase: 'DISABLED' },
            {
                uuid: 'u1', pattern: null, targetBranchName: null, defaultStatus: 'TRANSIENT', fallbackToBase: 'ENABLED',
                matchTarget: 'PROPERTY',
                propertyConditions: [{ key: 'team', values: [' payments ', 'search'] }, { key: 'tier', values: ['2', '1'] }],
                acceptedSources: ['CI_KEY', 'ORG_SYNC']
            }
        ])
    })

    it('T-721 sends an empty list as an empty list', async () => {
        await store.dispatch('updateBranch', featureSet([]))
        expect(mutate.mock.calls[0][0].variables.br.dependencyPatterns).toStrictEqual([])
    })
})
