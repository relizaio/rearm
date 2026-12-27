import { beforeEach, describe, expect, it, vi } from 'vitest'
import { print } from 'graphql'

// The release details of the instance page: read with the scan state of the artifacts, and without it from a
// server that does not know the field, so that the page still loads.
const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))

const store = (await import('@/store')).default.store

const REFUSED = Object.assign(new Error('Validation error'), { errors: [{
    message: "Validation error of type FieldUndefined: Field 'scanState' in type 'DependencyTrackIntegration' is undefined",
    extensions: { classification: 'ValidationError' }
}] })
const release = { uuid: 'r1' }
const ROWS = [{ release: 'r1', releaseDetails: release }]
const INSTANCE = {
    uuid: 'i1', releases: ROWS, targetReleases: ROWS,
    productPlans: [{ targetRelease: 'r1', targetReleaseDetails: release }], productActuals: []
}
const read = (part: string) => store.dispatch('fetchInstanceReleaseDetails', { id: 'i1', part })
const asksForScanState = () => query.mock.calls.map(([o]) => print(o.query).includes('scanState'))

describe('store action fetchInstanceReleaseDetails', () => {
    let errorSpy: any
    beforeEach(() => {
        query.mockReset()
        errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
        return () => errorSpy.mockRestore()
    })

    it.each(['releases', 'targetReleases', 'productReleases'])('%s: asks for the scan state, past the cache', async (part) => {
        query.mockResolvedValue({ data: { instance: INSTANCE } })
        expect(await read(part)).toEqual(ROWS)
        expect(asksForScanState()).toEqual([true])
        expect(query.mock.calls[0][0]).toMatchObject({ variables: { instanceUuid: 'i1' }, fetchPolicy: 'no-cache' })
    })

    it.each(['releases', 'targetReleases', 'productReleases'])('%s: a server without the field is asked again without it', async (part) => {
        query.mockRejectedValueOnce(REFUSED).mockResolvedValue({ data: { instance: INSTANCE } })
        expect(await read(part)).toEqual(ROWS)
        expect(asksForScanState()).toEqual([true, false])
        const again = query.mock.calls[1][0]
        expect(print(again.query)).toContain('enrichmentStatus')
        expect(again).toMatchObject({ variables: { instanceUuid: 'i1' }, fetchPolicy: 'no-cache' })
    })

    it('another failure is not asked again', async () => {
        query.mockRejectedValue(new Error('Failed to fetch'))
        await expect(read('releases')).rejects.toThrow('Failed to fetch')
        expect(query).toHaveBeenCalledTimes(1)
    })

    it('an instance that is not there has no details', async () => {
        query.mockResolvedValue({ data: { instance: null } })
        expect(await read('releases')).toEqual([])
        expect(await read('productReleases')).toEqual([])
    })
})
