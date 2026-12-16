import { describe, expect, it, vi } from 'vitest'
import { SBOM_COMPONENTS_GAP_PAGE_QUERY, SBOM_COMPONENTS_PAGE_QUERY, loadSbomComponentsPage } from './sbomComponentsQuery'

function clientReturning (page: any) {
    const query = vi.fn().mockResolvedValue({ data: { getReleaseSbomComponentsPage: page } })
    return { client: { query } as any, query }
}

describe('loadSbomComponentsPage', () => {
    it('defaults to the whole release, unsearched, one page', async () => {
        const { client, query } = clientReturning({ items: [], totalCount: 0, endCursor: null, hasMore: false })
        await loadSbomComponentsPage(client, 'rel-1')
        expect(query.mock.calls[0][0].variables).toEqual({
            releaseUuid: 'rel-1', attestation: 'ALL', search: null, limit: 50, after: null
        })
    })

    // Never cache this. The bulk-attest walk re-reads the SAME filter after writing to it,
    // and a cached page would hand back rows that have just been attested -- re-attesting
    // them, or reporting them as still missing.
    it('always hits the network', async () => {
        const { client, query } = clientReturning({ items: [], totalCount: 0, endCursor: null, hasMore: false })
        await loadSbomComponentsPage(client, 'rel-1')
        expect(query.mock.calls[0][0].fetchPolicy).toBe('network-only')
    })

    it('passes the filter, the trimmed search and the cursor through', async () => {
        const { client, query } = clientReturning({ items: [], totalCount: 0, endCursor: null, hasMore: false })
        await loadSbomComponentsPage(client, 'rel-1', {
            attestation: 'UNATTESTED', search: '  log4j  ', limit: 10, after: 'cursor-9'
        })
        expect(query.mock.calls[0][0].variables).toEqual({
            releaseUuid: 'rel-1', attestation: 'UNATTESTED', search: 'log4j', limit: 10, after: 'cursor-9'
        })
    })

    // An empty or whitespace search is NO search, not a search for "". The server would
    // match every row either way, but sending it makes an unfiltered request look filtered.
    it.each(['', '   '])('sends null rather than a blank search (%s)', async (search) => {
        const { client, query } = clientReturning({ items: [], totalCount: 0, endCursor: null, hasMore: false })
        await loadSbomComponentsPage(client, 'rel-1', { search })
        expect(query.mock.calls[0][0].variables.search).toBeNull()
    })

    it('surfaces the page fields', async () => {
        const { client } = clientReturning({
            items: [{ uuid: 'a' }], totalCount: 312, endCursor: 'c-1', hasMore: true
        })
        expect(await loadSbomComponentsPage(client, 'rel-1')).toEqual({
            items: [{ uuid: 'a' }], totalCount: 312, endCursor: 'c-1', hasMore: true
        })
    })

    /**
     * The defensive coalescing survives the fallback's removal, so its test should have too:
     * only the `degraded: false` expectation needed dropping. Its sibling in
     * releaseSupportCoverage.spec.ts kept the equivalent case.
     */
    it('coalesces an absent page to an empty one rather than to undefined', async () => {
        const { client } = clientReturning(null)
        expect(await loadSbomComponentsPage(client, 'rel-1')).toEqual({
            items: [], totalCount: 0, endCursor: null, hasMore: false
        })
    })

    // hasMore is the server's over-fetch answer. Deriving it from totalCount would be wrong
    // under UNATTESTED, where the population shrinks as the caller attests.
    it('does not infer hasMore from totalCount', async () => {
        const { client } = clientReturning({
            items: [{ uuid: 'a' }], totalCount: 999, endCursor: 'c-1', hasMore: false
        })
        expect((await loadSbomComponentsPage(client, 'rel-1')).hasMore).toBe(false)
    })

    // A rejected cursor is NOT schema drift. Retrying it as a full unfiltered reload would
    // turn a broken walk into a silently different result set.
    it('does not treat a rejected cursor as drift', async () => {
        const query = vi.fn().mockRejectedValue(new Error('unknown pagination cursor: abc'))
        await expect(loadSbomComponentsPage({ query } as any, 'rel-1', { after: 'abc' }))
            .rejects.toThrow('unknown pagination cursor')
        expect(query).toHaveBeenCalledOnce()
    })

    // A rejected cursor is a server error and must reach the caller. Swallowing it and
    // returning an empty page would make a cursor walk look finished when it had failed.
    it('propagates a rejected cursor rather than returning an empty page', async () => {
        const query = vi.fn().mockRejectedValue(new Error('unknown pagination cursor: abc'))
        await expect(loadSbomComponentsPage({ query } as any, 'rel-1', { after: 'abc' }))
            .rejects.toThrow('unknown pagination cursor')
    })
})

// FDAW-22 row 15: with a gap, the Pro-only gap document and today's variables plus gap; without, today's exactly.
describe('loadSbomComponentsPage with a gap', () => {
    it('a refusal of the gap document rejects, with no retry without the gap', async () => {
        const err: any = new Error('Validation error (UnknownArgument@[getReleaseSbomComponentsPage]) : Unknown field argument \'gap\'')
        err.errors = [{ message: err.message, extensions: { classification: 'ValidationError' } }]
        const query = vi.fn().mockRejectedValue(err)
        await expect(loadSbomComponentsPage({ query } as any, 'rel-1', { gap: { fact: 'SUPPLIER', kind: 'MANUAL' } }))
            .rejects.toThrow('Unknown field argument')
        expect(query).toHaveBeenCalledOnce()
    })

    it('sends the gap document with the gap', async () => {
        const { client, query } = clientReturning({ items: [], totalCount: 0, endCursor: null, hasMore: false })
        const gap = { fact: 'SUPPORT_DATA' as const, kind: 'MISSING' as const, namespaceForm: 'TYPE' as const, type: 'npm' }
        await loadSbomComponentsPage(client, 'rel-1', { attestation: 'UNATTESTED', gap })
        expect(query.mock.calls[0][0].query).toBe(SBOM_COMPONENTS_GAP_PAGE_QUERY)
        expect(query.mock.calls[0][0].variables).toEqual({
            releaseUuid: 'rel-1', attestation: 'UNATTESTED', search: null, limit: 50, after: null, gap
        })
    })

    it('a null gap sends the page document without a gap key', async () => {
        const { client, query } = clientReturning({ items: [], totalCount: 0, endCursor: null, hasMore: false })
        await loadSbomComponentsPage(client, 'rel-1', { gap: null })
        expect(query.mock.calls[0][0].query).toBe(SBOM_COMPONENTS_PAGE_QUERY)
        expect('gap' in query.mock.calls[0][0].variables).toBe(false)
    })
})
