// What still needs a fact in the bulk dialog (FDAW-171 3.1): the components of this release each half
// would change, the ecosystems present, and the hints. Pure helpers and one loader, so the rules are
// tested here; ReleaseView.vue, BulkNeedsList and BulkEcosystemFields only display.

import gql from 'graphql-tag'
import type { BulkSelectorChoice } from './bulkSelectorForm'
import { isSelectorForm, selectorLabel, SELECTOR_TYPE_PATTERN, validateSelector } from './bulkSelectorForm'
import { BULK_MAX_IDS, BULK_WALK_LIMIT } from './useBulkAttest'

/**
 * A purl's type (lower case) and decoded namespace; null for a string that is not a purl. Follows the
 * server's readers: `+` is a literal plus (`key.replace("+", "%2B")`), a decode error is not a purl.
 */
export function purlParts (purl: string | null | undefined): { type: string, namespace: string | null } | null {
    if (!purl || !/^pkg:/i.test(purl)) return null
    let rest = purl.slice(4)
    const hash = rest.indexOf('#')
    if (hash >= 0) rest = rest.slice(0, hash)
    const q = rest.indexOf('?')
    if (q >= 0) rest = rest.slice(0, q)
    rest = rest.replace(/^\/+/, '')
    const slash = rest.indexOf('/')
    if (slash <= 0) return null
    const type = rest.slice(0, slash).toLowerCase()
    const segments = rest.slice(slash + 1).split('/').filter(s => s.length > 0)
    if (!segments.length) return null
    // The last segment is name@version; everything between it and the type is the namespace.
    const nsSegments = segments.slice(0, -1)
    try {
        const decoded = segments.map(s => decodeURIComponent(s.replace(/\+/g, '%2B')))
        if (!nsSegments.length) return { type, namespace: null }
        return { type, namespace: decoded.slice(0, -1).join('/') }
    } catch {
        return null
    }
}

export interface NeedsRow { key: string, name: string, version: string, type: string | null, namespace: string | null }
export interface EcosystemOption { label: string, value: string }

function countedOptions (values: Array<string | null>): EcosystemOption[] {
    const counts = new Map<string, number>()
    for (const v of values) if (v) counts.set(v, (counts.get(v) ?? 0) + 1)
    return [...counts.entries()]
        .sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0))
        .map(([value, n]) => ({ label: `${value} (${n})`, value }))
}

/** The purl types present, `npm (12)`, by count descending then type. */
export function ecosystemOptions (rows: NeedsRow[]): EcosystemOption[] {
    return countedOptions(rows.map(r => r.type))
}

/** The namespaces present for one type, same order. */
export function namespaceOptions (rows: NeedsRow[], type: string): EcosystemOption[] {
    const t = normalizeEcosystem(type)
    return countedOptions(rows.filter(r => r.type === t).map(r => r.namespace))
}

/** The server's equality: type equal; for NAMESPACE the decoded namespace equal. EXPLICIT: every row. */
export function matchingRows (rows: NeedsRow[], choice: BulkSelectorChoice): NeedsRow[] {
    if (!isSelectorForm(choice)) return rows
    const type = choice.type
    const ns = (choice.namespace ?? '').trim()
    return rows.filter(r => r.type !== null && r.type === type
        && (choice.form !== 'NAMESPACE' || r.namespace === ns))
}

/** What a typed ecosystem is stored as: trimmed, lower case. */
export function normalizeEcosystem (typed: string): string {
    return (typed ?? '').trim().toLowerCase()
}

/** The information line for an ecosystem (or namespace) this release does not have; null otherwise. */
export function unknownEcosystemText (choice: BulkSelectorChoice, present: EcosystemOption[],
    where: 'release' | 'releaseSbom', namespaces: EcosystemOption[] = []): string | null {
    if (!isSelectorForm(choice)) return null
    const type = choice.type ?? ''
    if (!type || !SELECTOR_TYPE_PATTERN.test(type)) return null
    const subject = where === 'release' ? 'No component in this release'
        : 'No component without a hash in this release SBOM'
    const list = (opts: EcosystemOption[]) => opts.length ? opts.map(o => o.value).join(', ') : 'none'
    if (!present.some(o => o.value === type)) {
        return `${subject} has the ecosystem "${type}". Ecosystems here: ${list(present)}.`
    }
    if (choice.form === 'NAMESPACE') {
        const ns = (choice.namespace ?? '').trim()
        if (ns && !namespaces.some(o => o.value === ns)) {
            return `${subject} has the ecosystem "${type}/${ns}". Ecosystems here: ${list(namespaces)}.`
        }
    }
    return null
}

export type SupportSweepKind = 'LEVEL' | 'END_OF_SUPPORT'

/** The server's bulkKindOf over the variables the write sends (bulkSupportVariables(bulkForm)). */
export function supportSweepKind (vars: Record<string, unknown>): SupportSweepKind {
    const nil = (k: string) => vars[k] === null || vars[k] === undefined
    return !nil('endOfSupportUnknown') && nil('levelOfSupport') && nil('justification') && nil('supportParty')
        && nil('endOfGuaranteedSupportDate') && nil('endOfSupportDate') && nil('endOfLifeDate')
        ? 'END_OF_SUPPORT' : 'LEVEL'
}

export const NEEDS_LIST_MAX = 50
export type NeedsHalf = 'support' | 'endOfSupport' | 'supplier' | 'hashes'

const plural = (n: number, one: string, many: string) => (n === 1 ? one : many)

function needsHeading (half: NeedsHalf, n: number): string {
    const comp = `${n} ${plural(n, 'component', 'components')}`
    const have = plural(n, 'has', 'have')
    switch (half) {
    case 'support':
        if (!n) return 'No component in this release needs a support attestation'
        return `${comp} in this release ${have} no support attestation yet`
    case 'endOfSupport':
        if (!n) return 'Every component in this release has an end-of-support date or reason'
        return `${comp} in this release ${have} no end-of-support date or reason`
    case 'supplier':
        if (!n) return 'No component in this release needs a supplier'
        return `${comp} in this release ${have} no supplier recorded in ReARM`
    case 'hashes':
        if (!n) return 'Every component of this release SBOM has a hash or a justification'
        return `${comp} in this release SBOM ${have} no hash and no justification`
    }
}

/** The grey line under the heading while a selector form is incomplete (round 3, tester T-1). */
export const NEEDS_SELECTOR_PENDING_TEXT = 'Choose an ecosystem above to see which of them match.'
export const NEEDS_NAMESPACE_PENDING_TEXT = 'Choose an ecosystem and a namespace above to see which of them match.'

export interface NeedsSummary {
    heading: string
    shown: NeedsRow[]
    more: number
    pending: string | null
}

/** The list's heading and the rows it shows (at most NEEDS_LIST_MAX), with how many more there are. */
export function needsSummary (all: NeedsRow[], matched: NeedsRow[], half: NeedsHalf,
    choice: BulkSelectorChoice): NeedsSummary {
    // Round 3 (tester T-1): a selector form counts as a selector only once it is complete, the same test the
    // server's refusals mirror. Until then (the Supplier half opens with an empty ecosystem) the heading has no
    // match clause and the list shows every row that still needs the fact, with a grey line saying why.
    const selector = isSelectorForm(choice)
    const complete = selector && validateSelector(choice).length === 0
    let heading = needsHeading(half, all.length)
    if (complete && all.length) heading += `; ${matched.length} of them match ${selectorLabel(choice)}`
    const pending = selector && !complete && all.length
        ? (choice.form === 'NAMESPACE' ? NEEDS_NAMESPACE_PENDING_TEXT : NEEDS_SELECTOR_PENDING_TEXT)
        : null
    const source = complete ? matched : all
    return { heading, shown: source.slice(0, NEEDS_LIST_MAX), more: Math.max(0, source.length - NEEDS_LIST_MAX),
        pending }
}

/** The other support kind's count, one grey line under the list; null when it is 0. */
export function otherSupportNeedLine (kind: SupportSweepKind, levelCount: number, eosCount: number): string | null {
    if (kind === 'LEVEL') {
        if (eosCount <= 0) return null
        return `${eosCount} ${plural(eosCount, 'component', 'components')} in this release`
            + ` ${plural(eosCount, 'has', 'have')} no end-of-support date or reason. To give a reason for all of them,`
            + ' choose End of support: Justified unknown and leave Level of support, Whose component is it? and'
            + ' Justification empty; that sweep also reaches components that already hold a level.'
    }
    if (levelCount <= 0) return null
    return `${levelCount} ${plural(levelCount, 'component', 'components')} in this release`
        + ` ${plural(levelCount, 'has', 'have')} no support attestation yet. A sweep with only an end-of-support`
        + ' reason does not give them one.'
}

/** The ecosystems whose public registries publish a digest of every package file. */
export const HASH_PUBLISHING_ECOSYSTEMS = ['npm', 'maven', 'pypi', 'nuget', 'gem', 'cargo', 'golang'] as const

/** The hash-publishing ecosystems among the rows, by count descending then type. */
export function hashPublishingCounts (rows: NeedsRow[]): Array<{ type: string, count: number }> {
    const publishing = new Set<string>(HASH_PUBLISHING_ECOSYSTEMS)
    const counts = new Map<string, number>()
    for (const r of rows) if (r.type && publishing.has(r.type)) counts.set(r.type, (counts.get(r.type) ?? 0) + 1)
    return [...counts.entries()]
        .sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0))
        .map(([type, count]) => ({ type, count }))
}

/** The clause the hint gains while the package registry lookups are on (FDAW-171 3.6, FDAW-168 3.11). */
export const REGISTRY_LOOKUP_HINT_CLAUSE = ', or use Look up in package registries below for npm, PyPI and Maven Central'

/**
 * The hint above the hash reason select: the fix for these ecosystems is a regenerated SBOM, or, while the package
 * registry lookups are on (instance and organization), a lookup. It never claims a hash exists.
 */
export function ecosystemHashHint (counts: Array<{ type: string, count: number }>, lookupAvailable = false)
    : string | null {
    if (!counts.length) return null
    return `${counts.map(c => `${c.type} (${c.count})`).join(', ')}: these registries publish a hash for every`
        + ' package file, so the hash can usually be given. Regenerate the SBOM with hashes (most generators have a'
        + ` setting for it) and upload it again${lookupAvailable ? REGISTRY_LOOKUP_HINT_CLAUSE : ''}; justify only what`
        + ' still has no hash.'
}

export const BULK_NEEDS_PAGE_QUERY = gql`
    query bulkNeedsPage($releaseUuid: ID!, $attestation: SupportAttestationFilter, $limit: Int, $after: ID) {
        getReleaseSbomComponentsPage(releaseUuid: $releaseUuid, attestation: $attestation, limit: $limit,
                after: $after) {
            items {
                sbomComponentUuid
                component {
                    uuid
                    canonicalPurl
                    name
                    version
                    isRoot
                    overlay { supplier }
                    ruleOverlay { supplier }
                    endOfSupportDate
                    endOfSupportUnknown { code }
                }
            }
            totalCount
            endCursor
            hasMore
        }
    }`

export interface ReleaseNeedsRow extends NeedsRow { uuid: string, hasSupplier: boolean, hasEndOfSupport: boolean }
export interface ReleaseNeeds { rows: ReleaseNeedsRow[], unattested: Set<string>, tooMany: boolean, total: number }

type QueryClient = { query (opts: any): Promise<{ data?: any }> }

const nonBlank = (s: unknown): boolean => typeof s === 'string' && s.trim().length > 0

/** One keyset walk; null when the first page says the release is above BULK_MAX_IDS. */
async function walk (client: QueryClient, releaseUuid: string, attestation: 'ALL' | 'UNATTESTED')
    : Promise<{ items: any[], total: number } | null> {
    const items: any[] = []
    let after: string | null = null
    let total = 0
    for (let first = true; ; first = false) {
        const resp = await client.query({
            query: BULK_NEEDS_PAGE_QUERY,
            variables: { releaseUuid, attestation, limit: BULK_WALK_LIMIT, after },
            fetchPolicy: 'no-cache'
        })
        const page = (resp.data as any)?.getReleaseSbomComponentsPage
        if (!page) throw new Error('the server returned no components page')
        if (first) {
            total = page.totalCount ?? 0
            if (total > BULK_MAX_IDS) return null
        }
        const got = page.items ?? []
        items.push(...got)
        if (!page.hasMore || !page.endCursor) break
        if (!got.length) {
            throw new Error('The server returned an empty page while reporting more results;'
                + ' the list stopped rather than looping.')
        }
        after = page.endCursor
    }
    return { items, total }
}

/** The release's non-root components with the facts the three lists read, and its UNATTESTED set. */
export async function loadReleaseNeeds (client: QueryClient, releaseUuid: string): Promise<ReleaseNeeds> {
    const all = await walk(client, releaseUuid, 'ALL')
    if (!all) return { rows: [], unattested: new Set(), tooMany: true, total: 0 }
    const rows: ReleaseNeedsRow[] = []
    for (const item of all.items) {
        const c = item?.component
        if (!item?.sbomComponentUuid || !c || c.isRoot) continue
        const key = c.canonicalPurl ?? ''
        const parts = purlParts(key)
        rows.push({
            uuid: item.sbomComponentUuid,
            key,
            name: c.name ?? '(unnamed)',
            version: c.version ?? '',
            type: parts?.type ?? null,
            namespace: parts?.namespace ?? null,
            hasSupplier: nonBlank(c.overlay?.supplier) || nonBlank(c.ruleOverlay?.supplier),
            hasEndOfSupport: c.endOfSupportDate != null || c.endOfSupportUnknown?.code != null
        })
    }
    const un = await walk(client, releaseUuid, 'UNATTESTED')
    if (!un) return { rows: [], unattested: new Set(), tooMany: true, total: 0 }
    const unattested = new Set<string>()
    for (const item of un.items) {
        if (item?.sbomComponentUuid && !item.component?.isRoot) unattested.add(item.sbomComponentUuid)
    }
    return { rows, unattested, tooMany: false, total: rows.length }
}

/** Support, kind LEVEL: the release's non-root components on the server's UNATTESTED filter. */
export function levelNeedRows (rows: ReleaseNeedsRow[], unattested: Set<string>): ReleaseNeedsRow[] {
    return rows.filter(r => unattested.has(r.uuid))
}

/** Support, kind END_OF_SUPPORT: no end-of-support date and no end-of-support reason. */
export function endOfSupportNeedRows (rows: ReleaseNeedsRow[]): ReleaseNeedsRow[] {
    return rows.filter(r => !r.hasEndOfSupport)
}

/** Supplier: neither a manual nor a rule supplier in ReARM. */
export function supplierNeedRows (rows: ReleaseNeedsRow[]): ReleaseNeedsRow[] {
    return rows.filter(r => !r.hasSupplier)
}

/** The tooMany line of the list. */
export const NEEDS_TOO_MANY_TEXT = `This release has more than ${BULK_MAX_IDS} components; the list is not shown.`
    + ' Review counts the matches.'

/** The notes the halves pass to the list. */
export const NEEDS_ORG_SCOPE_NOTE = 'Listed for this release only. Review counts the matches across the organization.'
export const NEEDS_SUPPLIER_NOTE = 'A supplier the uploaded SBOM already names is not checked here; the package\'s'
    + ' Supplier name check counts it.'
export function needsShownNote (filterLabel: string, gapLabel?: string | null): string {
    // FDAW-22 3.7: under a Gaps group the table shows the group too
    if (gapLabel) {
        return `Shown components writes the rows the component table shows under its filter (${filterLabel}) and group`
            + ` (${gapLabel}).`
    }
    return `Shown components writes the rows the component table shows under its filter (${filterLabel}).`
}
