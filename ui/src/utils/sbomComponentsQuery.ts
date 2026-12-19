// Release SBOM-components query.

import gql from 'graphql-tag'
import { sendWithLatchedFallback, withoutAdditiveFields } from './graphqlDriftFallback'
import type { DriftFallbackClient, LatchedFallbackLatch } from './graphqlDriftFallback'
import type { SupportGapFilterInput } from './supportGaps'

/**
 * Which slice of a release's non-root components to load.
 *
 * Mirrors the backend SupportAttestationFilter enum. ATTESTED and UNATTESTED are evaluated
 * server-side with the SAME predicate the release-scoped coverage gauge counts with, which
 * is the point: the gauge says how many components are undisclosed and this filter is how
 * the operator selects exactly those. A client-side filter over a loaded page could not
 * agree with a gauge computed over the whole release.
 */
export type SupportAttestationFilter = 'ALL' | 'ATTESTED' | 'UNATTESTED'

/** Mirrors the backend SbomFindingsFilter: ANY lists rows with at least one finding (suppressed ones included). */
export type SbomFindingsFilter = 'ALL' | 'ANY' | 'NONE'

/** Mirrors the backend SbomSafetyFilter; a value other than ALL needs Finding Analysis read on the release. */
export type SbomSafetyFilter = 'ALL' | 'DECLARED' | 'UNDECLARED'

/**
 * The base component sub-selection.
 *
 * Split from the full one while deviceSupportRisk was Pro-only and CE needed a narrower
 * query. Both schemas carry every field here now, so the split no longer guards an edition
 * difference -- it is kept only because FULL is defined by APPENDING to it, which is what
 * makes an added field impossible to lose (see the note on COMPONENT_FULL_SELECTION).
 */
const COMPONENT_CORE_SELECTION = `
                uuid
                canonicalPurl
                type
                group
                name
                version
                isRoot
                supportStatus
                attestedLevelOfSupportText
                endOfSupportDate
                endOfSupportUnknown { code bulkAct }
                attestationState`

/**
 * CORE plus the Pro-only device verdict, by APPENDING rather than by text-substituting into
 * CORE. An earlier revision derived FULL with a .replace() keyed on an exact indentation
 * match, which is a silent failure waiting to happen: reformat the selection and the replace
 * no-ops, FULL becomes identical to CORE, deviceSupportRisk vanishes from every query, and
 * nothing fails -- the field simply stops being requested and the device-risk column goes
 * quietly blank. Appending cannot fail that way.
 *
 * A caller served CORE must treat an absent deviceSupportRisk as "not checked", never as
 * "not at risk" -- isDeviceRiskFlagged already does, since undefined is not a flagged value.
 */
const COMPONENT_FULL_SELECTION = COMPONENT_CORE_SELECTION + `
                deviceSupportRisk`

function releaseComponentFields (componentSelection: string): string {
    return `
            uuid
            sbomComponentUuid
            component {${componentSelection}
            }
            artifactParticipations {
                artifact
                exactPurls
            }`
}

export const SBOM_COMPONENT_FIELDS = releaseComponentFields(COMPONENT_FULL_SELECTION)

/**
 * Paged, filtered load. Deliberately NOT selecting dependencies / dependedOnBy / ancestors:
 * on the paged query the server hydrates only the page, so those three report edges WITHIN
 * the page rather than within the release -- wrong data presented as complete. The graph
 * view uses the unpaged query for that.
 *
 * FULL adds the findings and safety filters, the per-row findings and safety and the page's
 * safety completeness on lines tagged #additive-field (SAFE-71). A backend whose schema lacks
 * them (a CE server before its schema sync) refuses FULL as schema drift; the table load then
 * sends CORE, which is FULL without those lines and is the document every backend serves.
 */
export const SBOM_COMPONENTS_PAGE_QUERY_FULL = gql`
    query getReleaseSbomComponentsPage(
        $releaseUuid: ID!
        $attestation: SupportAttestationFilter
        $search: String
        $limit: Int
        $after: ID
        $findings: SbomFindingsFilter #additive-field
        $safety: SbomSafetyFilter #additive-field
    ) {
        getReleaseSbomComponentsPage(
            releaseUuid: $releaseUuid
            attestation: $attestation
            search: $search
            limit: $limit
            after: $after
            findings: $findings #additive-field
            safety: $safety #additive-field
        ) {
            items {${SBOM_COMPONENT_FIELDS}
            findings { severity analysisState knownExploited } #additive-field
            safety { state pending levels { schemeKey level levelRank issuerClass } } #additive-field
            }
            totalCount
            safetyIncompleteReasons #additive-field
            limit
            endCursor
            hasMore
        }
    }`

/** The page document every backend serves: FULL without its #additive-field lines. The bulk walk sends it. */
export const SBOM_COMPONENTS_PAGE_QUERY = withoutAdditiveFields(SBOM_COMPONENTS_PAGE_QUERY_FULL)

/** The unpaged query, used by callers that genuinely want the whole release at once. */
// FDAW-22 3.6 item 5 (F-4): the page narrowed to one group of releaseSupportGaps. A Pro-only document of its own,
// because the CE schema has neither SupportGapFilterInput nor the gap argument while the ce-sync is deferred, and a
// variable definition and an argument cannot be stripped as an #additive-field line. It is the page document with
// three differences only (the operation name, the $gap variable line, the gap argument line), and it interpolates
// the same SBOM_COMPONENT_FIELDS; sbomComponentsSchemaDrift.spec.ts pins the two against each other.
export const SBOM_COMPONENTS_GAP_PAGE_QUERY = gql`
    query getReleaseSbomComponentsGapPage(
        $releaseUuid: ID!
        $attestation: SupportAttestationFilter
        $search: String
        $limit: Int
        $after: ID
        $gap: SupportGapFilterInput!
    ) {
        getReleaseSbomComponentsPage(
            releaseUuid: $releaseUuid
            attestation: $attestation
            search: $search
            limit: $limit
            after: $after
            gap: $gap
        ) {
            items {${SBOM_COMPONENT_FIELDS}
            }
            totalCount
            limit
            endCursor
            hasMore
        }
    }`

export const SBOM_COMPONENTS_QUERY = gql`
    query getReleaseSbomComponentsList($releaseUuid: ID!) {
        getReleaseSbomComponents(releaseUuid: $releaseUuid) {${SBOM_COMPONENT_FIELDS}
        }
    }`

export interface SbomComponentsPage {
    items: any[]
    /**
     * Components matching the filter across all pages. Under UNATTESTED this is a moving
     * target BY DESIGN -- it is the size of the remaining work, so it falls as rows are
     * attested. Never derive "is there another page" from it; use hasMore.
     */
    totalCount: number
    endCursor: string | null
    hasMore: boolean
}

/**
 * Load one page of a release's components.
 *
 * KEYSET, not offset: `after` is the uuid of the last item seen. UNATTESTED is a predicate
 * over mutable state, so attesting a page removes those rows -- an offset would index into a
 * set that had shifted underneath it and silently skip exactly as many components as were
 * just written. Pass `endCursor` from the previous page; omit for the first.
 *
 * An unrecognised cursor is an error from the server, never a silent restart. Callers
 * walking the cursor should surface that rather than looping from the beginning.
 *
 * Always hits the network -- callers (e.g. the post-reconcile refresh, and any walk that
 * writes as it goes) rely on this never serving a stale Apollo-cached response.
 */
export async function loadSbomComponentsPage (
    client: DriftFallbackClient,
    releaseUuid: string,
    opts: {
        attestation?: SupportAttestationFilter,
        search?: string,
        limit?: number,
        after?: string | null,
        gap?: SupportGapFilterInput | null
    } = {}
): Promise<SbomComponentsPage> {
    const variables: Record<string, unknown> = {
        releaseUuid,
        attestation: opts.attestation || 'ALL',
        // Empty string is not a search. Sending one would ask the server to match a
        // literal empty substring, which is every row -- harmless but it makes the
        // request look like a filtered one in logs and in the cache key.
        search: opts.search && opts.search.trim() ? opts.search.trim() : null,
        limit: opts.limit || 50,
        after: opts.after || null
    }
    // FDAW-22: without a gap, exactly today's document and variables (no gap key), so the CE-checked page is
    // unchanged; with one, the Pro-only gap document. No retry without the gap: that would show the whole release
    // under a group's Showing line.
    if (opts.gap) variables.gap = opts.gap
    const resp = await client.query({
        query: opts.gap ? SBOM_COMPONENTS_GAP_PAGE_QUERY : SBOM_COMPONENTS_PAGE_QUERY,
        variables,
        fetchPolicy: 'network-only'
    })
    const page = (resp.data as any)?.getReleaseSbomComponentsPage
    return {
        items: page?.items || [],
        totalCount: page?.totalCount || 0,
        endCursor: page?.endCursor || null,
        hasMore: !!page?.hasMore
    }
}

/**
 * Load a release's SBOM components, unpaged. Always hits the network -- callers
 * (e.g. the post-reconcile refresh) rely on this never serving a stale
 * Apollo-cached response.
 */
export async function loadSbomComponentsForRelease (
    client: DriftFallbackClient,
    releaseUuid: string,
): Promise<any[]> {
    const resp = await client.query({
        query: SBOM_COMPONENTS_QUERY,
        variables: { releaseUuid },
        fetchPolicy: 'network-only'
    })
    return (resp.data as any)?.getReleaseSbomComponents || []
}

let sbomTableExtendedSupported = true

/**
 * The session verdict on whether the backend serves SBOM_COMPONENTS_PAGE_QUERY_FULL. Kept in this
 * module, not in the store, so the paging composable and its spec need no store; every surface on
 * the page talks to one backend.
 */
export const sbomTableExtendedLatch: LatchedFallbackLatch = {
    supported: () => sbomTableExtendedSupported,
    markUnsupported: (err: any) => {
        console.warn('The SBOM components page findings and safety fields are not available on this backend; the list is loaded without them', err)
        sbomTableExtendedSupported = false
    }
}

/** Test hook: the next table load sends FULL again. */
export function resetSbomTableLatchForTests (): void {
    sbomTableExtendedSupported = true
}

export interface SbomComponentsTablePage extends SbomComponentsPage {
    /** true when FULL was served: the rows carry findings and safety and the two filters were applied */
    extended: boolean
    /** true when FULL was served and the page lists safetyIncompleteReasons (the caller may read safety) */
    safetyReadable: boolean
    /** the page's reasons, or [] when none are listed or the caller may not read safety */
    safetyIncompleteReasons: string[]
}

/**
 * One page of the release's components for the SBOM table: FULL while the session latch holds,
 * else CORE (sendWithLatchedFallback). CORE carries no findings or safety variable. Errors other
 * than a schema-drift refusal of FULL are rethrown unchanged.
 */
export async function loadSbomComponentsTablePage (
    client: DriftFallbackClient,
    releaseUuid: string,
    opts: {
        attestation?: SupportAttestationFilter,
        search?: string,
        limit?: number,
        after?: string | null,
        findings?: SbomFindingsFilter,
        safety?: SbomSafetyFilter
    } = {}
): Promise<SbomComponentsTablePage> {
    const coreVariables = {
        releaseUuid,
        attestation: opts.attestation || 'ALL',
        search: opts.search && opts.search.trim() ? opts.search.trim() : null,
        limit: opts.limit || 50,
        after: opts.after || null
    }
    const fullVariables = { ...coreVariables, findings: opts.findings || 'ALL', safety: opts.safety || 'ALL' }
    const r = await sendWithLatchedFallback<any>({
        preferred: SBOM_COMPONENTS_PAGE_QUERY_FULL,
        fallback: SBOM_COMPONENTS_PAGE_QUERY,
        latch: sbomTableExtendedLatch,
        send: (doc) => client.query({
            query: doc,
            variables: doc === SBOM_COMPONENTS_PAGE_QUERY_FULL ? fullVariables : coreVariables,
            fetchPolicy: 'network-only'
        })
    })
    const page = (r.data as any)?.data?.getReleaseSbomComponentsPage
    const extended = r.served === 'preferred'
    const reasons = page?.safetyIncompleteReasons
    const safetyReadable = extended && Array.isArray(reasons)
    return {
        items: page?.items || [],
        totalCount: page?.totalCount || 0,
        endCursor: page?.endCursor || null,
        hasMore: !!page?.hasMore,
        extended,
        safetyReadable,
        safetyIncompleteReasons: safetyReadable ? reasons : []
    }
}
