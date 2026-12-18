import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
    SBOM_COMPONENTS_GAP_PAGE_QUERY, SBOM_COMPONENTS_PAGE_QUERY, SBOM_COMPONENTS_PAGE_QUERY_FULL, loadSbomComponentsPage,
    loadSbomComponentsTablePage, resetSbomTableLatchForTests
} from './sbomComponentsQuery'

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

// SAFE-71 u3 (REQ-7100, REQ-7101): the SBOM table's load sends FULL while the session latch holds and
// falls back to CORE, with no findings or safety variable, on a schema-drift refusal only.
describe('loadSbomComponentsTablePage', () => {
    beforeEach(() => { resetSbomTableLatchForTests() })
    afterEach(() => { vi.restoreAllMocks() })

    const fullPage = (over: Record<string, unknown> = {}) => ({
        data: { getReleaseSbomComponentsPage: { items: [{ uuid: 'a' }], totalCount: 1, endCursor: 'c', hasMore: true, safetyIncompleteReasons: [], ...over } }
    })
    const corePage = { data: { getReleaseSbomComponentsPage: { items: [{ uuid: 'b' }], totalCount: 1, endCursor: null, hasMore: false } } }
    const driftError = () => Object.assign(new Error('Validation error: Cannot query field "safety" on type "ReleaseSbomComponent"'), {
        errors: [{ message: 'Validation error (FieldUndefined): Cannot query field "safety" on type "ReleaseSbomComponent"',
            extensions: { classification: 'ValidationError' } }]
    })

    it('sends FULL with findings and safety ALL by default, network-only', async () => {
        const query = vi.fn().mockResolvedValue(fullPage())
        const r = await loadSbomComponentsTablePage({ query } as any, 'rel-1')
        expect(query).toHaveBeenCalledOnce()
        expect(query.mock.calls[0][0].query).toBe(SBOM_COMPONENTS_PAGE_QUERY_FULL)
        expect(query.mock.calls[0][0].fetchPolicy).toBe('network-only')
        expect(query.mock.calls[0][0].variables).toEqual({
            releaseUuid: 'rel-1', attestation: 'ALL', search: null, limit: 50, after: null, findings: 'ALL', safety: 'ALL'
        })
        expect(r).toEqual({ items: [{ uuid: 'a' }], totalCount: 1, endCursor: 'c', hasMore: true,
            extended: true, safetyReadable: true, safetyIncompleteReasons: [] })
    })

    it('passes the given findings and safety values', async () => {
        const query = vi.fn().mockResolvedValue(fullPage())
        await loadSbomComponentsTablePage({ query } as any, 'rel-1', { findings: 'ANY', safety: 'UNDECLARED', after: 'c9' })
        expect(query.mock.calls[0][0].variables).toMatchObject({ findings: 'ANY', safety: 'UNDECLARED', after: 'c9' })
    })

    it('falls back to CORE on a validation error, without findings or safety, and stays on CORE', async () => {
        vi.spyOn(console, 'warn').mockImplementation(() => {})
        const query = vi.fn()
            .mockRejectedValueOnce(driftError())
            .mockResolvedValue(corePage)
        const r = await loadSbomComponentsTablePage({ query } as any, 'rel-1', { findings: 'ANY', safety: 'DECLARED' })
        expect(query).toHaveBeenCalledTimes(2)
        expect(query.mock.calls[1][0].query).toBe(SBOM_COMPONENTS_PAGE_QUERY)
        const coreVars = query.mock.calls[1][0].variables
        expect(Object.keys(coreVars)).not.toContain('findings')
        expect(Object.keys(coreVars)).not.toContain('safety')
        expect(r.extended).toBe(false)
        expect(r.safetyReadable).toBe(false)
        expect(r.safetyIncompleteReasons).toEqual([])
        expect(console.warn).toHaveBeenCalledOnce()

        await loadSbomComponentsTablePage({ query } as any, 'rel-1')
        expect(query).toHaveBeenCalledTimes(3)
        expect(query.mock.calls[2][0].query).toBe(SBOM_COMPONENTS_PAGE_QUERY)

        resetSbomTableLatchForTests()
        await loadSbomComponentsTablePage({ query } as any, 'rel-1')
        expect(query.mock.calls[3][0].query).toBe(SBOM_COMPONENTS_PAGE_QUERY_FULL)
    })

    it.each([
        ['a network error', () => new Error('Failed to fetch')],
        ['Not authorized', () => Object.assign(new Error('Not authorized'),
            { errors: [{ message: 'Not authorized', extensions: { classification: 'DataFetchingException' } }] })]
    ])('rethrows %s of FULL, sends no CORE and keeps the latch', async (_n, make) => {
        const err = make()
        const query = vi.fn().mockRejectedValueOnce(err).mockResolvedValue(fullPage())
        await expect(loadSbomComponentsTablePage({ query } as any, 'rel-1')).rejects.toBe(err)
        expect(query).toHaveBeenCalledOnce()
        await loadSbomComponentsTablePage({ query } as any, 'rel-1')
        expect(query.mock.calls[1][0].query).toBe(SBOM_COMPONENTS_PAGE_QUERY_FULL)
    })

    it('safetyReadable is true for [], false for null and for an absent field', async () => {
        const q1 = vi.fn().mockResolvedValue(fullPage({ safetyIncompleteReasons: ['READ_CAP'] }))
        expect(await loadSbomComponentsTablePage({ query: q1 } as any, 'rel-1')).toMatchObject(
            { safetyReadable: true, safetyIncompleteReasons: ['READ_CAP'] })
        const q2 = vi.fn().mockResolvedValue(fullPage({ safetyIncompleteReasons: null }))
        expect(await loadSbomComponentsTablePage({ query: q2 } as any, 'rel-1')).toMatchObject(
            { extended: true, safetyReadable: false, safetyIncompleteReasons: [] })
        const q3 = vi.fn().mockResolvedValue({ data: { getReleaseSbomComponentsPage: { items: [], totalCount: 0, endCursor: null, hasMore: false } } })
        expect(await loadSbomComponentsTablePage({ query: q3 } as any, 'rel-1')).toMatchObject(
            { extended: true, safetyReadable: false })
    })

    it('loadSbomComponentsPage still sends CORE with exactly the variables it sent before', async () => {
        const query = vi.fn().mockResolvedValue(corePage)
        await loadSbomComponentsPage({ query } as any, 'rel-1', { attestation: 'UNATTESTED', search: 'x', after: 'c1' })
        expect(query.mock.calls[0][0].query).toBe(SBOM_COMPONENTS_PAGE_QUERY)
        expect(query.mock.calls[0][0].variables).toEqual({
            releaseUuid: 'rel-1', attestation: 'UNATTESTED', search: 'x', limit: 50, after: 'c1'
        })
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
