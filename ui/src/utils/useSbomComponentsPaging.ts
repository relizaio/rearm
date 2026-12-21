import { computed, ref, type ComputedRef, type Ref } from 'vue'
import { loadSbomComponentsPage, loadSbomComponentsTablePage } from './sbomComponentsQuery'
import type { DriftFallbackClient } from './graphqlDriftFallback'
import type {
    SbomComponentsPage, SbomComponentsTablePage,
    SbomFindingsFilter, SbomSafetyFilter, SupportAttestationFilter
} from './sbomComponentsQuery'
import type { SupportGapFilterInput } from './supportGaps'
import { graphqlRefusalText } from './graphqlErrorText'
import { NOT_AUTHORIZED } from './upstream'
import { SAFETY_FILTER_REFUSED_TEXT } from './sbomComponentColumns'

/**
 * Paging + filtering state for a release's SBOM component list.
 *
 * Extracted from ReleaseView.vue rather than left inline for two reasons, both found in
 * review. First, none of it was testable inside a 6,000-line SFC, and the bugs here are
 * ordering bugs that only a test can hold down. Second, the fix for those bugs is a request
 * fence, and a fence is only trustworthy if EVERY assignment goes through it -- which is
 * much easier to see, and to review, in eighty lines than scattered through a component.
 *
 * The fence: every request captures a sequence number and the release it was issued for,
 * and writes nothing back unless both still match on return. Three real failures need it:
 *
 *  - A "Load more" in flight when the filter changes. The late response would otherwise
 *    concat ALL rows onto an UNATTESTED list and overwrite the cursor, so the next page
 *    would resume from a position in the other ordering -- skipping rows and re-appending
 *    others under a filter label that does not describe them.
 *  - Two debounced searches resolving out of order, leaving the list and cursor from a
 *    stale query while the input shows the new one.
 *  - A trailing debounce firing after the user navigated to another release. The old
 *    release's components would load and mark the list loaded, so every later load
 *    early-returned and release B kept showing release A's SBOM.
 *
 * The loader's rules (SAFE-71 d16), each held by a test in useSbomComponentsPaging.spec.ts:
 *  1. Fence: a request takes its sequence number before its first await and writes only while
 *     it is the newest and the release is unchanged.
 *  2. Busy flags follow the newest request: a first page sets loading and clears loadingMore,
 *     because every older request, a "Load more" included, is stale from then on.
 *  3. The applied values describe the rows on screen: only a first page's answer, its failure
 *     and reset() write them; neither "Load more" nor the safety refusal does.
 *  4. The page-level refs (extended, safetyReadable, safetyIncompleteReasons) describe the shape
 *     of the rows on screen; a "Load more" answer of another shape is not appended, the list
 *     reloads from the first page instead.
 *  5. A failed newest request reports once, graphqlRefusalText(err) || String(err); the safety
 *     refusal reports SAFETY_FILTER_REFUSED_TEXT instead; a stale failure reports nothing.
 */
export interface SbomComponentsPaging {
    items: Ref<any[]>
    totalCount: Ref<number>
    hasMore: Ref<boolean>
    loading: Ref<boolean>
    loadingMore: Ref<boolean>
    loaded: Ref<boolean>
    failed: Ref<boolean>
    filter: Ref<SupportAttestationFilter>
    searchInput: Ref<string>
    /**
     * The filter and search the CURRENTLY DISPLAYED rows were fetched with, as opposed to
     * what the controls show. They differ during the debounce and during any in-flight
     * request, and labels must key off these: saying "3 matching" next to unfiltered rows,
     * or "no components match" while the applied search is still empty, states something
     * about the data that is not true yet.
     */
    appliedFilter: Ref<SupportAttestationFilter>
    appliedSearch: Ref<string>
    /** The findings and safety filter controls, and the values the rows on screen were fetched with. */
    findingsFilter: Ref<SbomFindingsFilter>
    safetyFilter: Ref<SbomSafetyFilter>
    appliedFindings: Ref<SbomFindingsFilter>
    appliedSafety: Ref<SbomSafetyFilter>
    /** true once a first page was served with the findings and safety fields (FULL) */
    extended: Ref<boolean>
    /** true when the newest first page shows the reader may read the release's safety data */
    safetyReadable: Ref<boolean>
    safetyIncompleteReasons: Ref<string[]>
    /** a findings or safety filter is applied to the rows on screen */
    viewFiltersApplied: ComputedRef<boolean>
    /** FDAW-22: the gap group the controls ask for, and the one (with its label) the rows on screen were fetched with. */
    gap: Ref<SupportGapFilterInput | null>
    appliedGap: Ref<SupportGapFilterInput | null>
    appliedGapLabel: Ref<string | null>
    showGap: (gap: SupportGapFilterInput, attestation: SupportAttestationFilter, label: string) => void
    clearGap: () => void
    load: (force?: boolean) => Promise<void>
    loadMore: () => Promise<void>
    onFilterChange: () => void
    onSearchInput: () => void
    reset: () => void
    dispose: () => void
}

export interface SbomComponentsPagingDeps {
    client: DriftFallbackClient
    /** Read at issue time AND re-read on return; a change discards the response. */
    releaseUuid: () => string | undefined
    onError: (message: string) => void
    /** Invoked only when a load actually replaces the list, so callers can drop caches. */
    onDataReplaced?: () => void
    pageSize?: number
    debounceMs?: number
}

export function useSbomComponentsPaging (deps: SbomComponentsPagingDeps): SbomComponentsPaging {
    const pageSize = deps.pageSize ?? 50
    const debounceMs = deps.debounceMs ?? 300

    const items: Ref<any[]> = ref([])
    const totalCount = ref(0)
    const hasMore = ref(false)
    const loading = ref(false)
    const loadingMore = ref(false)
    const loaded = ref(false)
    const failed = ref(false)
    const filter: Ref<SupportAttestationFilter> = ref('ALL')
    const searchInput = ref('')
    const appliedFilter: Ref<SupportAttestationFilter> = ref('ALL')
    const appliedSearch = ref('')
    const findingsFilter: Ref<SbomFindingsFilter> = ref('ALL')
    const safetyFilter: Ref<SbomSafetyFilter> = ref('ALL')
    const appliedFindings: Ref<SbomFindingsFilter> = ref('ALL')
    const appliedSafety: Ref<SbomSafetyFilter> = ref('ALL')
    const extended = ref(false)
    const safetyReadable = ref(false)
    const safetyIncompleteReasons: Ref<string[]> = ref([])
    const viewFiltersApplied = computed(() => appliedFindings.value !== 'ALL' || appliedSafety.value !== 'ALL')
    const gap: Ref<SupportGapFilterInput | null> = ref(null)
    const gapLabel: Ref<string | null> = ref(null)
    const appliedGap: Ref<SupportGapFilterInput | null> = ref(null)
    const appliedGapLabel: Ref<string | null> = ref(null)

    let cursor: string | null = null
    let seq = 0
    let debounceTimer: ReturnType<typeof setTimeout> | null = null

    /** Invalidates every in-flight request. Returns the token for the new one. */
    function nextSeq (): number {
        seq += 1
        return seq
    }

    function stale (mySeq: number, myRelease: string | undefined): boolean {
        return mySeq !== seq || myRelease !== deps.releaseUuid()
    }

    async function load (force: boolean = false): Promise<void> {
        const releaseUuid = deps.releaseUuid()
        if (!releaseUuid) return
        if (loaded.value && !force) return
        const mySeq = nextSeq()
        cursor = null
        loading.value = true
        // Rule 2: any "Load more" in flight is stale now; its finally will not clear the flag.
        loadingMore.value = false
        const reqFilter = filter.value
        const reqSearch = searchInput.value
        const reqGap = gap.value
        const reqGapLabel = gapLabel.value
        // FDAW-22 x SAFE-71: a gap page is served in CORE shape by the gap document, so neither the findings
        // nor the safety filter is sent with it; without a gap the table loader serves FULL or CORE.
        const reqFindings: SbomFindingsFilter = reqGap ? 'ALL' : findingsFilter.value
        const reqSafety: SbomSafetyFilter = reqGap ? 'ALL' : safetyFilter.value
        try {
            const page = reqGap
                ? coreShaped(await loadSbomComponentsPage(deps.client, releaseUuid, {
                    attestation: reqFilter, search: reqSearch, limit: pageSize, gap: reqGap
                }))
                : await loadSbomComponentsTablePage(deps.client, releaseUuid, {
                    attestation: reqFilter, search: reqSearch, limit: pageSize,
                    findings: reqFindings, safety: reqSafety
                })
            if (stale(mySeq, releaseUuid)) return
            items.value = page.items
            totalCount.value = page.totalCount
            cursor = page.endCursor
            hasMore.value = page.hasMore
            appliedFilter.value = reqFilter
            appliedSearch.value = reqSearch
            extended.value = page.extended
            safetyReadable.value = page.safetyReadable
            safetyIncompleteReasons.value = page.safetyIncompleteReasons
            if (page.extended) {
                appliedFindings.value = reqFindings
                appliedSafety.value = reqSafety
            } else {
                // CORE answered: the server applied neither filter, so none is shown as applied.
                findingsFilter.value = 'ALL'
                safetyFilter.value = 'ALL'
                appliedFindings.value = 'ALL'
                appliedSafety.value = 'ALL'
            }
            appliedGap.value = reqGap
            appliedGapLabel.value = reqGapLabel
            loaded.value = true
            failed.value = false
            if (deps.onDataReplaced) deps.onDataReplaced()
        } catch (err: any) {
            if (stale(mySeq, releaseUuid)) return
            if (isSafetyRefusal(err, reqSafety)) {
                onSafetyRefused()
                return
            }
            // Clear rather than leave the previous filter's rows on screen under the new
            // filter's label -- that reads as a successful, differently-filtered result.
            items.value = []
            totalCount.value = 0
            hasMore.value = false
            cursor = null
            failed.value = true
            loaded.value = true
            appliedFilter.value = reqFilter
            appliedSearch.value = reqSearch
            appliedFindings.value = reqFindings
            appliedSafety.value = reqSafety
            appliedGap.value = reqGap
            appliedGapLabel.value = reqGapLabel
            deps.onError(errorText(err))
        } finally {
            if (!stale(mySeq, releaseUuid)) loading.value = false
        }
    }

    async function loadMore (): Promise<void> {
        const releaseUuid = deps.releaseUuid()
        // A null cursor with hasMore true would send after: null and append page one again,
        // forever. Guard on the cursor, not just on hasMore.
        if (!releaseUuid || !hasMore.value || !cursor || loadingMore.value || loading.value) return
        const mySeq = nextSeq()
        const after = cursor
        loadingMore.value = true
        const reqSafety = appliedSafety.value
        try {
            const page = appliedGap.value
                ? coreShaped(await loadSbomComponentsPage(deps.client, releaseUuid, {
                    attestation: appliedFilter.value, search: appliedSearch.value,
                    limit: pageSize, after, gap: appliedGap.value
                }))
                : await loadSbomComponentsTablePage(deps.client, releaseUuid, {
                    attestation: appliedFilter.value, search: appliedSearch.value,
                    limit: pageSize, after, findings: appliedFindings.value, safety: reqSafety
                })
            if (stale(mySeq, releaseUuid)) return
            if (page.extended !== extended.value || page.safetyReadable !== safetyReadable.value) {
                // Rule 4: rows of another shape (the session fell back to CORE, or the reader lost
                // safety read) must not join rows fetched under the first page's filters.
                reloadFromStart()
                return
            }
            items.value = items.value.concat(page.items)
            totalCount.value = page.totalCount
            cursor = page.endCursor
            hasMore.value = page.hasMore
        } catch (err: any) {
            if (stale(mySeq, releaseUuid)) return
            if (isSafetyRefusal(err, reqSafety)) {
                onSafetyRefused()
                return
            }
            // Cursor and hasMore deliberately untouched: the button stays and a retry
            // resumes from the correct position rather than stranding the walk.
            deps.onError(errorText(err))
        } finally {
            if (!stale(mySeq, releaseUuid)) loadingMore.value = false
        }
    }

    function errorText (err: any): string {
        return graphqlRefusalText(err) || String(err)
    }

    /** A gap page as the table sees it: CORE-shaped, with no findings or safety fields and no safety reasons. */
    function coreShaped (page: SbomComponentsPage): SbomComponentsTablePage {
        return { ...page, extended: false, safetyReadable: false, safetyIncompleteReasons: [] }
    }

    /** The server's uniform refusal of a safety filter the reader may not use (SAFE-71 d8). */
    function isSafetyRefusal (err: any, reqSafety: SbomSafetyFilter): boolean {
        return reqSafety !== 'ALL' && graphqlRefusalText(err) === NOT_AUTHORIZED
    }

    // Sets the control back and hides the safety controls, but writes no applied value and keeps
    // the list: the retry with safety ALL replaces both (rule 3). The retry sends ALL, so it
    // cannot take this branch again.
    function onSafetyRefused (): void {
        safetyFilter.value = 'ALL'
        safetyReadable.value = false
        deps.onError(SAFETY_FILTER_REFUSED_TEXT)
        reloadFromStart()
    }

    function reloadFromStart (): void {
        loaded.value = false
        load(true)
    }

    function onFilterChange (): void {
        cancelDebounce()
        reloadFromStart()
    }

    function onSearchInput (): void {
        cancelDebounce()
        debounceTimer = setTimeout(() => { debounceTimer = null; reloadFromStart() }, debounceMs)
    }

    /**
     * FDAW-22 3.6 item 3a: the list under one gap group, in one step and one reload from the start: the search
     * debounce cancelled and the search box cleared, the attestation filter set (UNATTESTED for a SUPPORT_DATA
     * missing group, ALL otherwise, so the total is the group's count), the gap and its label set.
     */
    function showGap (next: SupportGapFilterInput, attestation: SupportAttestationFilter, label: string): void {
        cancelDebounce()
        searchInput.value = ''
        filter.value = attestation
        gap.value = next
        gapLabel.value = label
        reloadFromStart()
    }

    /** Drops the gap and reloads from the start; the attestation filter and the search stay as they are. */
    function clearGap (): void {
        cancelDebounce()
        gap.value = null
        gapLabel.value = null
        reloadFromStart()
    }

    function cancelDebounce (): void {
        if (debounceTimer) {
            clearTimeout(debounceTimer)
            debounceTimer = null
        }
    }

    /** Release changed. Everything about the old release is now wrong, including in flight. */
    function reset (): void {
        cancelDebounce()
        nextSeq()
        items.value = []
        totalCount.value = 0
        hasMore.value = false
        cursor = null
        loading.value = false
        loadingMore.value = false
        loaded.value = false
        failed.value = false
        appliedFilter.value = filter.value
        appliedSearch.value = searchInput.value
        // The findings filter is kept like the others; whether the reader may use the safety
        // filter is decided per release. extended stays: the latch is per session.
        safetyFilter.value = 'ALL'
        appliedSafety.value = 'ALL'
        appliedFindings.value = findingsFilter.value
        safetyReadable.value = false
        safetyIncompleteReasons.value = []
        // a group belongs to the release it was read on
        gap.value = null
        gapLabel.value = null
        appliedGap.value = null
        appliedGapLabel.value = null
    }

    function dispose (): void {
        cancelDebounce()
        // Bump the fence so anything already awaiting discards its result instead of
        // writing to refs on a component that is gone.
        nextSeq()
    }

    return {
        items, totalCount, hasMore, loading, loadingMore, loaded, failed,
        filter, searchInput, appliedFilter, appliedSearch,
        findingsFilter, safetyFilter, appliedFindings, appliedSafety,
        extended, safetyReadable, safetyIncompleteReasons, viewFiltersApplied,
        gap, appliedGap, appliedGapLabel, showGap, clearGap,
        load, loadMore, onFilterChange, onSearchInput, reset, dispose
    }
}
