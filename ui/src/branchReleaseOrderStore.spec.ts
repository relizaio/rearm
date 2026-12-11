import { beforeEach, describe, expect, it, vi } from 'vitest'

// A branch's release list renders in the order of its latest fetched page. Before, a release loaded
// on its own (ADD_RELEASE puts an unseen release first) and absent from the latest page stayed ahead
// of every refreshed release: an old product release topped the list after auto-integrate refreshed it.
const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))

const store = (await import('@/store')).default.store
const { orderBranchReleases } = await import('@/utils/branchReleaseOrder')

const B = 'branch-1'
const rel = (uuid: string, version: string, createdDate: string, branch = B) => ({ uuid, version, createdDate, branch })
const OLD = rel('r-old', '26.09.27', '2026-09-09T11:00:59Z')
const R23 = rel('r23', '26.12.23', '2026-12-10T11:56:32Z')
const R24 = rel('r24', '26.12.24', '2026-12-10T16:16:50Z')
const R25 = rel('r25', '26.12.25', '2026-12-11T10:44:48Z')
const versions = () => store.getters.releasesOfBranch(B).map((r: any) => r.version)

describe('releasesOfBranch order', () => {
    beforeEach(() => {
        query.mockReset()
        store.state.releases = []
        store.state.branchReleaseOrder = {}
    })

    it('keeps an old release loaded on its own out of the top after a refresh without it', async () => {
        query.mockResolvedValueOnce({ data: { releases: [R24, R23] } })
        await store.dispatch('fetchReleases', { branch: B })
        store.commit('ADD_RELEASE', OLD) // e.g. the old release's page was opened
        query.mockResolvedValueOnce({ data: { releases: [R25, R24, R23] } }) // auto-integrate's refresh
        await store.dispatch('fetchReleases', { branch: B })
        expect(versions()).toEqual(['26.12.25', '26.12.24', '26.12.23', '26.09.27'])
    })

    it('shows a release created after the latest refresh first', async () => {
        query.mockResolvedValueOnce({ data: { releases: [R24, R23] } })
        await store.dispatch('fetchReleases', { branch: B })
        store.commit('ADD_RELEASE', R25)
        expect(versions()).toEqual(['26.12.25', '26.12.24', '26.12.23'])
    })

    it('follows the server order of the page, not the creation dates', async () => {
        // the server orders by version (and ingested line order); a later-created lower version stays below
        const late = rel('r-late', '26.12.20', '2026-12-11T12:00:00Z')
        query.mockResolvedValueOnce({ data: { releases: [R25, R24, late, R23] } })
        await store.dispatch('fetchReleases', { branch: B })
        expect(versions()).toEqual(['26.12.25', '26.12.24', '26.12.20', '26.12.23'])
    })

    it('leaves other branches and a branch never fetched in store order', async () => {
        const other = rel('r-other', '1.0.0', '2026-12-01T00:00:00Z', 'branch-2')
        store.commit('ADD_RELEASES', [R23, R24])
        store.commit('ADD_RELEASE', other)
        expect(versions()).toEqual(['26.12.23', '26.12.24'])
        expect(store.getters.releasesOfBranch('branch-2')).toEqual([other])
    })
})

describe('orderBranchReleases', () => {
    it('returns a copy in store order without a page', () => {
        const input = [R23, R25]
        const out = orderBranchReleases(input, undefined)
        expect(out).toEqual([R23, R25])
        expect(out).not.toBe(input)
    })

    it('puts a release without a creation date with the older ones', () => {
        const undated = { uuid: 'x', version: '?', branch: B }
        expect(orderBranchReleases([undated, R24], ['r24']).map((r: any) => r.uuid)).toEqual(['r24', 'x'])
    })
})
