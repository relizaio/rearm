import { beforeEach, describe, expect, it, vi } from 'vitest'
import { Kind, OperationDefinitionNode } from 'graphql'

// TPF-302 test T-1926: a save of an instance never sends agentData. The GraphQL client and keycloak
// are mocked so the store module loads under node (the storeArchiveBranches.spec.ts idiom).
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))

const store = (await import('@/store')).default.store

const ANSWER = { uuid: 'i1', revision: -1, org: 'o1', name: 'n2' }

function instanceWith (agentData: string): any {
    return {
        uuid: 'i1',
        uri: 'host.example',
        org: 'o1',
        name: 'n',
        notes: 'x',
        environment: 'DEV',
        agentData,
        properties: [{ uuid: 'p1', type: 'SOME', value: 'v', namespace: 'ns', product: 'pr' }],
        productPlans: [{ featureSet: 'f1', type: 'T', matchedRelease: 'r1', namespace: 'ns', targetRelease: 'r2', identifier: 'id', configuration: 'c', alertsEnabled: true }],
        releases: [{ timeSent: 't', release: 'r1', artifact: 'a', type: 'T', namespace: 'ns', properties: [], state: 'S', replicas: [], partOf: [] }],
        targetReleases: [{ timeSent: 't', release: 'r2', artifact: 'a', type: 'T', namespace: 'ns', properties: [], state: 'S', replicas: [] }]
    }
}

describe('store action updateInstance (TPF-302)', () => {
    beforeEach(() => {
        mutate.mockReset()
        mutate.mockResolvedValue({ data: { updateInstance: { ...ANSWER } } })
    })

    for (const agentData of ['[{"senderId":"a"}]', '']) {
        it(`T-1926 sends the instance without agentData (loaded agent data ${agentData === '' ? 'empty' : 'present'})`, async () => {
            const result = await store.dispatch('updateInstance', instanceWith(agentData))

            expect(mutate).toHaveBeenCalledTimes(1)
            const call = mutate.mock.calls[0][0]
            const operations = call.mutation.definitions.filter((d: any) => d.kind === Kind.OPERATION_DEFINITION) as OperationDefinitionNode[]
            expect(operations).toHaveLength(1)
            expect(operations[0].operation).toBe('mutation')
            expect(operations[0].name?.value).toBe('updateInstance')

            const inst = call.variables.inst
            expect(inst).not.toHaveProperty('agentData')
            expect(Object.keys(inst)).toEqual(expect.arrayContaining(['uuid', 'uri', 'org', 'properties', 'releases', 'targetReleases', 'environment', 'products', 'notes', 'name']))
            expect(inst).toMatchObject({ uuid: 'i1', uri: 'host.example', org: 'o1', name: 'n', notes: 'x', environment: 'DEV' })
            for (const key of ['properties', 'products', 'releases', 'targetReleases']) {
                expect(inst[key]).toHaveLength(1)
            }

            expect(result).toEqual(ANSWER)
            expect(store.getters.instanceById('i1', -1)).toEqual(ANSWER)
        })
    }
})

describe('store action updateInstance, product namespaces', () => {
    beforeEach(() => {
        mutate.mockReset()
        mutate.mockResolvedValue({ data: { updateInstance: { ...ANSWER } } })
    })

    it('T-5531 new entries with a blank namespace are sent with default, stored ones as stored', async () => {
        const entry = (featureSet: string, namespace: any) => ({ featureSet, type: 'T', namespace })
        const inst = {
            ...instanceWith(''),
            productPlans: [entry('s1', null), entry('s2', 'x')],
            updProducts: [entry('n1', null), entry('n2', ''), entry('n3', '  \t'), entry('n4', 'team-a')]
        }
        await store.dispatch('updateInstance', inst)
        const products = mutate.mock.calls[0][0].variables.inst.products
        expect(products.map((p: any) => p.featureSet)).toEqual(['s1', 's2', 'n1', 'n2', 'n3', 'n4'])
        expect(products.map((p: any) => p.namespace)).toEqual([null, 'x', 'default', 'default', 'default', 'team-a'])
    })
})
