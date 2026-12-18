import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest'
import { useSbomComponentsPaging } from './useSbomComponentsPaging'
import {
    SBOM_COMPONENTS_GAP_PAGE_QUERY, SBOM_COMPONENTS_PAGE_QUERY, SBOM_COMPONENTS_PAGE_QUERY_FULL, resetSbomTableLatchForTests
} from './sbomComponentsQuery'
import { SAFETY_FILTER_REFUSED_TEXT } from './sbomComponentColumns'

beforeEach(() => { resetSbomTableLatchForTests() })

// The table load goes through the drift fallback (SAFE-71), a few promise hops deeper than the plain
// query was: settle them all before asserting.
const flush = async (n = 6) => { for (let i = 0; i < n; i++) await Promise.resolve() }

/** A client whose responses are resolved by the test, so ordering is explicit. */
function deferredClient () {
    const pending: Array<{ vars: any, doc: any, resolve: (v: any) => void, reject: (e: any) => void }> = []
    const query = vi.fn((opts: any) => new Promise((resolve, reject) => {
        pending.push({ vars: opts.variables, doc: opts.query, resolve, reject })
    }))
    return { client: { query } as any, pending, query }
}

function page (items: any[], totalCount: number, endCursor: string | null, hasMore: boolean) {
    return { data: { getReleaseSbomComponentsPage: { items, totalCount, endCursor, hasMore } } }
}
const row = (id: string) => ({ uuid: id, sbomComponentUuid: id })

describe('useSbomComponentsPaging request fencing', () => {
    // THE bug this composable exists for. A load-more issued under ALL must not append its
    // rows to a list that has since been replaced by an UNATTESTED load -- and must not
    // overwrite the cursor, which would make the next page resume from a position in the
    // other ordering: rows skipped, rows repeated, under a filter label describing neither.
    it('discards a load-more that lands after the filter changed', async () => {
        const { client, pending } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })

        p.load()
        pending[0].resolve(page([row('a1'), row('a2')], 99, 'ca2', true))
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['a1', 'a2'])

        const more = p.loadMore()            // issued under ALL
        p.filter.value = 'UNATTESTED'
        p.onFilterChange()                   // replaces the list
        pending[2].resolve(page([row('u1')], 5, 'cu1', true))
        await flush()
        pending[1].resolve(page([row('a3')], 99, 'ca3', true))   // the stale one, last
        await more
        await Promise.resolve()

        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['u1'])
        expect(p.totalCount.value).toBe(5)
        expect(p.hasMore.value).toBe(true)
        expect(p.appliedFilter.value).toBe('UNATTESTED')
        // SAFE-71 F-7 (REQ-7117): the superseded "Load more" left the button busy for good.
        expect(p.loadingMore.value).toBe(false)
        p.loadMore()
        await Promise.resolve()
        expect(pending).toHaveLength(4)
        expect(pending[3].vars.after).toBe('cu1')
        expect(pending[3].vars.attestation).toBe('UNATTESTED')
    })

    it('keeps the last-ISSUED search when two resolve out of order', async () => {
        const { client, pending } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn(), debounceMs: 0 })
        vi.useFakeTimers()

        p.searchInput.value = 'log4j'
        p.onSearchInput(); vi.advanceTimersByTime(1)
        p.searchInput.value = 'jackson'
        p.onSearchInput(); vi.advanceTimersByTime(1)
        vi.useRealTimers()

        // The FIRST request resolves last.
        pending[1].resolve(page([row('jackson-1')], 1, null, false))
        await flush()
        pending[0].resolve(page([row('log4j-1')], 1, null, false))
        await flush()

        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['jackson-1'])
        expect(p.appliedSearch.value).toBe('jackson')
    })

    // Release B showing release A's components, persistently, because the stale load set
    // loaded=true and every later load then early-returned.
    it('discards a response for a release the user has navigated away from', async () => {
        const { client, pending } = deferredClient()
        let current = 'rel-A'
        const p = useSbomComponentsPaging({ client, releaseUuid: () => current, onError: vi.fn() })

        p.load()
        current = 'rel-B'
        p.reset()
        pending[0].resolve(page([row('from-A')], 7, null, false))
        await flush()

        expect(p.items.value).toEqual([])
        expect(p.loaded.value).toBe(false)
        expect(p.totalCount.value).toBe(0)
    })

    it('reset clears every piece of paging state, not just the rows', async () => {
        const { client, pending } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        p.load()
        pending[0].resolve(page([row('a1')], 312, 'c1', true))
        await flush()
        expect(p.totalCount.value).toBe(312)

        p.reset()
        expect(p.items.value).toEqual([])
        expect(p.totalCount.value).toBe(0)
        expect(p.hasMore.value).toBe(false)
        expect(p.loaded.value).toBe(false)
    })
})

describe('useSbomComponentsPaging debounce lifecycle', () => {
    beforeEach(() => { vi.useFakeTimers() })
    afterEach(() => { vi.useRealTimers() })

    it('never fires a trailing search after dispose', () => {
        const { client, query } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        p.searchInput.value = 'log4j'
        p.onSearchInput()
        p.dispose()
        vi.advanceTimersByTime(1000)
        expect(query).not.toHaveBeenCalled()
    })

    it('never fires a trailing search after the release changed', () => {
        const { client, query } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-A', onError: vi.fn() })
        p.searchInput.value = 'log4j'
        p.onSearchInput()
        p.reset()
        vi.advanceTimersByTime(1000)
        expect(query).not.toHaveBeenCalled()
    })

    it('collapses a burst of keystrokes into one request', () => {
        const { client, query } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        for (const q of ['l', 'lo', 'log', 'log4', 'log4j']) {
            p.searchInput.value = q
            p.onSearchInput()
            vi.advanceTimersByTime(50)
        }
        vi.advanceTimersByTime(300)
        expect(query).toHaveBeenCalledOnce()
        expect(query.mock.calls[0][0].variables.search).toBe('log4j')
    })
})

describe('useSbomComponentsPaging failure handling', () => {
    // Leaving the previous filter's rows on screen under the new filter's label reads as a
    // successful, differently-filtered result. It is not one.
    it('clears the list when a filter change fails rather than relabelling old rows', async () => {
        const { client, pending } = deferredClient()
        const onError = vi.fn()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError })
        p.load()
        pending[0].resolve(page([row('a1'), row('a2')], 2, null, false))
        await flush()

        p.filter.value = 'UNATTESTED'
        p.onFilterChange()
        pending[1].reject(new Error('boom'))
        await flush()

        expect(p.items.value).toEqual([])
        expect(p.failed.value).toBe(true)
        expect(onError).toHaveBeenCalledOnce()
    })

    it('does not send after: null when hasMore is true but the cursor is missing', async () => {
        const { client, pending, query } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        p.load()
        pending[0].resolve(page([row('a1')], 9, null, true))
        await flush()
        expect(p.hasMore.value).toBe(true)

        await p.loadMore()
        expect(query).toHaveBeenCalledOnce()
    })

    it('leaves the cursor intact when load-more fails, so a retry resumes', async () => {
        const { client, pending } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        p.load()
        pending[0].resolve(page([row('a1')], 9, 'c1', true))
        await flush()

        const more = p.loadMore()
        pending[1].reject(new Error('network'))
        await more
        expect(p.hasMore.value).toBe(true)

        // Not awaited: the deferred client never resolves this one, and the assertion is
        // about what was REQUESTED, not what came back.
        p.loadMore()
        await Promise.resolve()
        expect(pending[2].vars.after).toBe('c1')
    })
})

// ---- SAFE-71 u5: the findings and safety filters, the CORE fallback, the refusal and the d16 rules ----


function fullPage (items: any[], totalCount: number, endCursor: string | null, hasMore: boolean,
    safetyIncompleteReasons: string[] | null = []) {
    return { data: { getReleaseSbomComponentsPage: { items, totalCount, endCursor, hasMore, safetyIncompleteReasons } } }
}

const driftError = () => Object.assign(new Error('Validation error: Cannot query field "safety"'), {
    errors: [{ message: 'Validation error (FieldUndefined): Cannot query field "safety" on type "ReleaseSbomComponent"',
        extensions: { classification: 'ValidationError' } }]
})

const R = { message: 'Not authorized', extensions: { classification: 'DataFetchingException' } }
const N = {
    message: 'The field at path \'/getReleaseSbomComponentsPage\' was declared as a non null type, but the code involved in '
        + 'retrieving data has wrongly returned a null value.',
    path: ['getReleaseSbomComponentsPage'],
    extensions: { classification: 'NullValueInNonNullableField' }
}
const joined = (entries: any[]) => Object.assign(new Error(entries.map(e => e.message).join(', ')), { errors: entries })

function setup () {
    const c = deferredClient()
    const onError = vi.fn()
    const p = useSbomComponentsPaging({ client: c.client, releaseUuid: () => 'rel-1', onError })
    return { ...c, onError, p }
}

describe('useSbomComponentsPaging findings and safety filters (SAFE-71)', () => {
    it('a first page with reasons [] is extended and safety readable; null is not safety readable', async () => {
        const { pending, p } = setup()
        p.load()
        expect(pending[0].doc).toBe(SBOM_COMPONENTS_PAGE_QUERY_FULL)
        expect(pending[0].vars).toMatchObject({ findings: 'ALL', safety: 'ALL' })
        pending[0].resolve(fullPage([row('a1')], 1, null, false, ['READ_CAP']))
        await flush()
        expect(p.extended.value).toBe(true)
        expect(p.safetyReadable.value).toBe(true)
        expect(p.safetyIncompleteReasons.value).toEqual(['READ_CAP'])

        p.onFilterChange()
        pending[1].resolve(fullPage([row('a1')], 1, null, false, null))
        await flush()
        expect(p.extended.value).toBe(true)
        expect(p.safetyReadable.value).toBe(false)
        expect(p.safetyIncompleteReasons.value).toEqual([])
    })

    it('a findings change reloads from the first page and replaces items and count (REQ-7104)', async () => {
        const { pending, p } = setup()
        p.load()
        pending[0].resolve(fullPage([row('a1'), row('a2')], 40, 'ca2', true))
        await flush()
        p.findingsFilter.value = 'ANY'
        p.onFilterChange()
        expect(pending[1].vars).toMatchObject({ after: null, findings: 'ANY', safety: 'ALL' })
        expect(p.appliedFindings.value).toBe('ALL')
        expect(p.viewFiltersApplied.value).toBe(false)
        pending[1].resolve(fullPage([row('f1')], 3, 'cf1', true))
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['f1'])
        expect(p.totalCount.value).toBe(3)
        expect(p.appliedFindings.value).toBe('ANY')
        expect(p.viewFiltersApplied.value).toBe(true)
    })

    it('discards a load-more issued before the findings change; the button works after (REQ-7104, REQ-7117)', async () => {
        const { pending, p } = setup()
        p.load()
        pending[0].resolve(fullPage([row('a1')], 40, 'ca1', true))
        await flush()
        const more = p.loadMore()
        expect(p.loadingMore.value).toBe(true)
        p.findingsFilter.value = 'ANY'
        p.onFilterChange()
        expect(p.loadingMore.value).toBe(false)
        pending[2].resolve(fullPage([row('f1')], 3, 'cf1', true))
        await flush()
        pending[1].resolve(fullPage([row('a2')], 40, 'ca2', true))
        await more
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['f1'])
        expect(p.loadingMore.value).toBe(false)
        expect(p.loading.value).toBe(false)
        p.loadMore()
        await flush()
        expect(pending[3].vars).toMatchObject({ after: 'cf1', findings: 'ANY' })
    })

    it('a settled search during a load-more leaves the button working (REQ-7117)', async () => {
        const c = deferredClient()
        const p = useSbomComponentsPaging({ client: c.client, releaseUuid: () => 'rel-1', onError: vi.fn(), debounceMs: 0 })
        p.load()
        c.pending[0].resolve(fullPage([row('a1')], 40, 'ca1', true))
        await flush()
        const more = p.loadMore()
        vi.useFakeTimers()
        p.searchInput.value = 'log4j'
        p.onSearchInput(); vi.advanceTimersByTime(1)
        vi.useRealTimers()
        expect(p.loadingMore.value).toBe(false)
        c.pending[2].resolve(fullPage([row('s1')], 2, 'cs1', true))
        await flush()
        c.pending[1].resolve(fullPage([row('a2')], 40, 'ca2', true))
        await more
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['s1'])
        expect(p.loadingMore.value).toBe(false)
        p.loadMore()
        await flush()
        expect(c.pending[3].vars).toMatchObject({ after: 'cs1', search: 'log4j' })
    })

    it('a load-more sends the applied values, not the controls (REQ-7104)', async () => {
        const { pending, p } = setup()
        p.findingsFilter.value = 'NONE'
        p.load()
        pending[0].resolve(fullPage([row('a1')], 40, 'ca1', true))
        await flush()
        p.findingsFilter.value = 'ANY'
        p.safetyFilter.value = 'DECLARED'
        p.loadMore()
        await flush()
        expect(pending[1].vars).toMatchObject({ after: 'ca1', findings: 'NONE', safety: 'ALL' })
    })

    it('reset sets the safety filter back and hides it, and keeps the findings filter (REQ-7105)', async () => {
        const { pending, p } = setup()
        p.findingsFilter.value = 'ANY'
        p.safetyFilter.value = 'DECLARED'
        p.load()
        pending[0].resolve(fullPage([row('a1')], 1, null, false, ['READ_CAP']))
        await flush()
        expect(p.appliedSafety.value).toBe('DECLARED')
        p.reset()
        expect(p.safetyFilter.value).toBe('ALL')
        expect(p.appliedSafety.value).toBe('ALL')
        expect(p.safetyReadable.value).toBe(false)
        expect(p.safetyIncompleteReasons.value).toEqual([])
        expect(p.findingsFilter.value).toBe('ANY')
        expect(p.appliedFindings.value).toBe('ANY')
        expect(p.extended.value).toBe(true)
    })

    it('a CORE-served first page sets both filters and applied values to ALL (REQ-7103)', async () => {
        vi.spyOn(console, 'warn').mockImplementation(() => {})
        const { pending, p } = setup()
        p.findingsFilter.value = 'ANY'
        p.load()
        expect(pending[0].vars).toMatchObject({ findings: 'ANY' })
        pending[0].reject(driftError())
        await flush()
        expect(pending[1].doc).toBe(SBOM_COMPONENTS_PAGE_QUERY)
        expect(Object.keys(pending[1].vars)).not.toContain('findings')
        pending[1].resolve(page([row('c1')], 1, null, false))
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['c1'])
        expect(p.extended.value).toBe(false)
        expect(p.safetyReadable.value).toBe(false)
        expect(p.findingsFilter.value).toBe('ALL')
        expect(p.safetyFilter.value).toBe('ALL')
        expect(p.appliedFindings.value).toBe('ALL')
        expect(p.appliedSafety.value).toBe('ALL')
        vi.restoreAllMocks()
    })
})

describe('useSbomComponentsPaging safety refusal (SAFE-71 d8, REQ-7106, REQ-7118)', () => {
    async function servedWith (safety: 'ALL' | 'DECLARED', hasMore: boolean) {
        const s = setup()
        s.p.safetyFilter.value = safety
        s.p.load()
        s.pending[0].resolve(fullPage([row('a1')], 9, hasMore ? 'ca1' : null, hasMore))
        await flush()
        return s
    }

    it.each([['[R, N]', [R, N]], ['[N, R]', [N, R]]])('(a/b) a refused first page %s: reset control, one retry with ALL', async (_n, entries) => {
        const { pending, p, onError } = await servedWith('ALL', false)
        expect(p.safetyReadable.value).toBe(true)
        p.safetyFilter.value = 'UNDECLARED'
        p.onFilterChange()
        pending[1].reject(joined(entries))
        await flush()
        expect(onError).toHaveBeenCalledOnce()
        expect(onError).toHaveBeenCalledWith(SAFETY_FILTER_REFUSED_TEXT)
        expect(p.safetyFilter.value).toBe('ALL')
        expect(p.safetyReadable.value).toBe(false)
        expect(p.appliedSafety.value).toBe('ALL')
        expect(p.appliedFindings.value).toBe('ALL')
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['a1'])
        expect(pending).toHaveLength(3)
        expect(pending[2].vars).toMatchObject({ safety: 'ALL', after: null })
        pending[2].resolve(fullPage([row('r1')], 1, null, false, null))
        await flush()
        expect(p.appliedSafety.value).toBe('ALL')
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['r1'])
        expect(onError).toHaveBeenCalledOnce()
    })

    it.each([['[R, N]', [R, N]], ['[N, R]', [N, R]]])('(c/d) a refused load-more %s: applied stays until the retry answers', async (_n, entries) => {
        const { pending, p, onError } = await servedWith('DECLARED', true)
        expect(p.appliedSafety.value).toBe('DECLARED')
        const more = p.loadMore()
        expect(pending[1].vars).toMatchObject({ safety: 'DECLARED', after: 'ca1' })
        pending[1].reject(joined(entries))
        await more
        await flush()
        expect(onError).toHaveBeenCalledOnce()
        expect(onError).toHaveBeenCalledWith(SAFETY_FILTER_REFUSED_TEXT)
        expect(p.safetyFilter.value).toBe('ALL')
        expect(p.safetyReadable.value).toBe(false)
        expect(p.appliedSafety.value).toBe('DECLARED')
        expect(p.viewFiltersApplied.value).toBe(true)
        expect(pending).toHaveLength(3)
        expect(pending[2].vars).toMatchObject({ safety: 'ALL', after: null })
        pending[2].resolve(fullPage([row('r1')], 30, 'cr1', true, null))
        await flush()
        expect(p.appliedSafety.value).toBe('ALL')
        expect(p.loading.value).toBe(false)
        expect(p.loadingMore.value).toBe(false)
        p.loadMore()
        await flush()
        expect(pending[3].vars).toMatchObject({ after: 'cr1', safety: 'ALL' })
    })

    it('(e) a one-entry graphQLErrors refusal counts', async () => {
        const { pending, p, onError } = await servedWith('ALL', false)
        p.safetyFilter.value = 'DECLARED'
        p.onFilterChange()
        pending[1].reject({ graphQLErrors: [R] })
        await flush()
        expect(onError).toHaveBeenCalledWith(SAFETY_FILTER_REFUSED_TEXT)
        expect(pending[2].vars).toMatchObject({ safety: 'ALL' })
    })

    it('(f) a refusal with safety ALL reports Not authorized once, no retry (REQ-7120)', async () => {
        const { pending, p, onError } = await servedWith('ALL', true)
        p.onFilterChange()
        pending[1].reject(joined([R, N]))
        await flush()
        expect(onError).toHaveBeenCalledOnce()
        expect(onError).toHaveBeenCalledWith('Not authorized')
        expect(pending).toHaveLength(2)
        expect(p.failed.value).toBe(true)
    })

    it('(f) the same on a load-more with safety ALL, [N, R]', async () => {
        const { pending, p, onError } = await servedWith('ALL', true)
        const more = p.loadMore()
        pending[1].reject(joined([N, R]))
        await more
        expect(onError).toHaveBeenCalledOnce()
        expect(onError).toHaveBeenCalledWith('Not authorized')
        expect(pending).toHaveLength(2)
    })

    it('(f) a plain Error reports its message', async () => {
        const { pending, p, onError } = await servedWith('ALL', false)
        p.onFilterChange()
        pending[1].reject(new Error('boom'))
        await flush()
        expect(onError).toHaveBeenCalledWith('boom')
    })

    it('(g) another server error with a non-ALL safety takes the error path, no retry', async () => {
        const { pending, p, onError } = await servedWith('ALL', false)
        p.safetyFilter.value = 'UNDECLARED'
        p.onFilterChange()
        pending[1].reject(joined([N, { message: 'Something else' }]))
        await flush()
        expect(onError).toHaveBeenCalledOnce()
        expect(onError).toHaveBeenCalledWith('Something else')
        expect(pending).toHaveLength(2)
        expect(p.safetyFilter.value).toBe('UNDECLARED')
    })

    it('a stale load-more failure reports nothing (REQ-7120)', async () => {
        const { pending, p, onError } = await servedWith('ALL', true)
        const more = p.loadMore()
        p.findingsFilter.value = 'ANY'
        p.onFilterChange()
        pending[1].reject(new Error('late'))
        await more
        await flush()
        expect(onError).not.toHaveBeenCalled()
    })
})

describe('useSbomComponentsPaging load-more of another shape (SAFE-71 S-2, REQ-7119)', () => {
    it('CORE answering a load-more is not appended; the list reloads as CORE', async () => {
        vi.spyOn(console, 'warn').mockImplementation(() => {})
        const { pending, p, onError } = setup()
        p.findingsFilter.value = 'ANY'
        p.load()
        pending[0].resolve(fullPage([row('a1')], 9, 'ca1', true))
        await flush()
        const more = p.loadMore()
        pending[1].reject(driftError())
        await flush()
        expect(pending[2].doc).toBe(SBOM_COMPONENTS_PAGE_QUERY)
        pending[2].resolve(page([row('c2')], 9, 'cc2', true))
        await more
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['a1'])
        expect(onError).not.toHaveBeenCalled()
        expect(pending).toHaveLength(4)
        expect(pending[3].doc).toBe(SBOM_COMPONENTS_PAGE_QUERY)
        expect(pending[3].vars.after).toBeNull()
        pending[3].resolve(page([row('c1')], 9, null, false))
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['c1'])
        expect(p.extended.value).toBe(false)
        expect(p.findingsFilter.value).toBe('ALL')
        expect(p.safetyFilter.value).toBe('ALL')
        expect(p.appliedFindings.value).toBe('ALL')
        expect(p.appliedSafety.value).toBe('ALL')
        vi.restoreAllMocks()
    })

    it('a FULL load-more whose reasons turned null is not appended; the reload is not safety readable', async () => {
        const { pending, p, onError } = setup()
        p.load()
        pending[0].resolve(fullPage([row('a1')], 9, 'ca1', true, []))
        await flush()
        expect(p.safetyReadable.value).toBe(true)
        const more = p.loadMore()
        pending[1].resolve(fullPage([row('a2')], 9, 'ca2', true, null))
        await more
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['a1'])
        expect(onError).not.toHaveBeenCalled()
        expect(pending[2].vars.after).toBeNull()
        pending[2].resolve(fullPage([row('a1')], 9, 'ca1', true, null))
        await flush()
        expect(p.safetyReadable.value).toBe(false)
        expect(p.loadingMore.value).toBe(false)
    })
})

describe('useSbomComponentsPaging failed first page under the new filters (REQ-7115)', () => {
    it('a network error clears the list and applies the sent findings value', async () => {
        const { pending, p, onError } = setup()
        p.load()
        pending[0].resolve(fullPage([row('a1')], 1, null, false))
        await flush()
        p.findingsFilter.value = 'ANY'
        p.onFilterChange()
        pending[1].reject(new Error('Failed to fetch'))
        await flush()
        expect(p.items.value).toEqual([])
        expect(p.appliedFindings.value).toBe('ANY')
        expect(p.appliedSafety.value).toBe('ALL')
        expect(p.viewFiltersApplied.value).toBe(true)
        expect(p.failed.value).toBe(true)
        expect(onError).toHaveBeenCalledOnce()
        expect(onError).toHaveBeenCalledWith('Failed to fetch')
        expect(pending).toHaveLength(2)
    })

    it('a non-refusal server error with safety DECLARED applies DECLARED and keeps safetyReadable', async () => {
        const { pending, p } = setup()
        p.load()
        pending[0].resolve(fullPage([row('a1')], 1, null, false, []))
        await flush()
        p.safetyFilter.value = 'DECLARED'
        p.onFilterChange()
        pending[1].reject(joined([{ message: 'Internal error' }]))
        await flush()
        expect(p.appliedSafety.value).toBe('DECLARED')
        expect(p.safetyReadable.value).toBe(true)
        expect(p.extended.value).toBe(true)
        expect(pending).toHaveLength(2)
    })

    it('viewFiltersApplied follows the applied values, not the controls', async () => {
        const { pending, p } = setup()
        p.load()
        pending[0].resolve(fullPage([row('a1')], 1, null, false))
        await flush()
        p.findingsFilter.value = 'NONE'
        expect(p.viewFiltersApplied.value).toBe(false)
    })
})

// FDAW-22 row 15: the gap is tracked like the filter (asked for, then applied when a response lands) and fenced.
describe('useSbomComponentsPaging gap', () => {
    const GAP = { fact: 'SUPPORT_DATA' as const, kind: 'MISSING' as const, namespaceForm: 'TYPE' as const, type: 'npm' }
    const OTHER = { fact: 'SUPPLIER' as const, kind: 'MANUAL' as const }

    it('showGap clears the search, sets the filter and the gap, and reloads with the gap document', async () => {
        const { client, pending, query } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        p.searchInput.value = 'log4j'
        p.showGap(GAP, 'UNATTESTED', 'Support assessment: none, npm')
        expect(p.searchInput.value).toBe('')
        expect(p.filter.value).toBe('UNATTESTED')
        expect(pending[0].vars).toMatchObject({ attestation: 'UNATTESTED', search: null, gap: GAP })
        expect(query.mock.calls[0][0].query.loc.source.body).toContain('getReleaseSbomComponentsGapPage')
        expect(p.appliedGapLabel.value).toBeNull()
        pending[0].resolve(page([row('n1')], 40, 'c1', true))
        await flush()
        expect(p.appliedGap.value).toEqual(GAP)
        expect(p.appliedGapLabel.value).toBe('Support assessment: none, npm')

        p.loadMore()
        expect(pending[1].vars).toMatchObject({ gap: GAP, after: 'c1' })
    })

    it('showGap cancels a pending search debounce and loads once', () => {
        const { client, query } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn(), debounceMs: 50 })
        vi.useFakeTimers()
        p.searchInput.value = 'log4j'
        p.onSearchInput()
        p.showGap(GAP, 'UNATTESTED', 'label')
        vi.advanceTimersByTime(100)
        vi.useRealTimers()
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0].variables).toMatchObject({ search: null, gap: GAP })
    })

    it('drops a response under an old gap', async () => {
        const { client, pending } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        p.showGap(GAP, 'UNATTESTED', 'old')
        p.showGap(OTHER, 'ALL', 'new')
        pending[1].resolve(page([row('m1')], 3, null, false))
        await flush()
        pending[0].resolve(page([row('n1')], 40, null, false))
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['m1'])
        expect(p.appliedGap.value).toEqual(OTHER)
        expect(p.appliedGapLabel.value).toBe('new')
    })

    it('clearGap drops the gap and keeps the filter and search; without a gap no gap key is sent', async () => {
        const { client, pending, query } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        p.showGap(GAP, 'UNATTESTED', 'label')
        pending[0].resolve(page([], 0, null, false))
        await flush()
        p.clearGap()
        expect(p.filter.value).toBe('UNATTESTED')
        expect('gap' in pending[1].vars).toBe(false)
        expect(query.mock.calls[1][0].query.loc.source.body).not.toContain('gap')
        pending[1].resolve(page([row('a')], 1, null, false))
        await flush()
        expect(p.appliedGap.value).toBeNull()
        expect(p.appliedGapLabel.value).toBeNull()
    })

    // SAFE-89 f1: a gap page is served in CORE shape by the gap document, whatever the findings and safety
    // controls say; clearing the gap goes back to the FULL table document.
    it('a gap page sends neither findings nor safety, is CORE-shaped, and clearGap loads FULL again', async () => {
        const { client, pending } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        p.findingsFilter.value = 'ANY'
        p.safetyFilter.value = 'DECLARED'
        p.showGap(GAP, 'UNATTESTED', 'label')
        expect(pending[0].doc).toBe(SBOM_COMPONENTS_GAP_PAGE_QUERY)
        expect(pending[0].vars).toMatchObject({ gap: GAP })
        expect('findings' in pending[0].vars).toBe(false)
        expect('safety' in pending[0].vars).toBe(false)
        pending[0].resolve(page([row('n1')], 40, 'c1', true))
        await flush()
        expect(p.extended.value).toBe(false)
        expect(p.safetyReadable.value).toBe(false)
        expect(p.findingsFilter.value).toBe('ALL')
        expect(p.safetyFilter.value).toBe('ALL')
        expect(p.appliedFindings.value).toBe('ALL')
        expect(p.appliedSafety.value).toBe('ALL')

        p.loadMore()
        expect(pending[1].doc).toBe(SBOM_COMPONENTS_GAP_PAGE_QUERY)
        expect(pending[1].vars).toMatchObject({ gap: GAP, after: 'c1' })
        pending[1].resolve(page([row('n2')], 40, null, false))
        await flush()
        expect(p.items.value.map((r: any) => r.uuid)).toEqual(['n1', 'n2'])

        p.clearGap()
        await flush()
        expect(pending[2].doc).toBe(SBOM_COMPONENTS_PAGE_QUERY_FULL)
        expect(pending[2].vars).toMatchObject({ findings: 'ALL', safety: 'ALL' })
        expect('gap' in pending[2].vars).toBe(false)
    })

    it('reset drops the gap with the release', () => {
        const { client } = deferredClient()
        const p = useSbomComponentsPaging({ client, releaseUuid: () => 'rel-1', onError: vi.fn() })
        p.showGap(GAP, 'UNATTESTED', 'label')
        p.reset()
        expect(p.gap.value).toBeNull()
        expect(p.appliedGap.value).toBeNull()
        expect(p.appliedGapLabel.value).toBeNull()
    })
})
