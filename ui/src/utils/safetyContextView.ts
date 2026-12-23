// Text for the release Safety Context tab: the product (device) view of component safety levels,
// its per-scheme summary and completeness banners, and the cells of rows whose source details the
// server withheld (sourceRedacted). Every string is plain text; the component renders it as text.

import { GATE_RULE_LABELS } from '@/graphql/safetyContext'

/** The server's completeness reasons, in the order the banners are shown. */
export const INCOMPLETE_REASONS = ['HIDDEN_RELEASES', 'CONSTITUENT_CAP', 'INVENTORY_PENDING', 'INVENTORY_NOT_ANALYSABLE', 'READ_CAP'] as const
export type IncompleteReason = typeof INCOMPLETE_REASONS[number]

const SOURCES_SENTENCE = 'Levels come from SAFETY_CONTEXT (CycloneDX 2.0) artifacts uploaded to this release, or to'
    + ' other releases of the same component, branch or organization, for packages this release contains.'
const PRODUCT_SENTENCE = 'This is a product release. The table lists the levels that apply to this release and to'
    + ' each component release it contains, resolved the way each component release\'s own Safety Context tab'
    + ' resolves them; each row names the release it applies to.'
const OVERRIDE_SENTENCE = 'A level set for this release overrides one set more broadly; the row names the level it'
    + ' overrides.'
const CARRIED_SENTENCE = 'A package version without a level shows the level of its previous version, marked carried,'
    + ' until one is declared.'
const STRINGENT_SENTENCE = 'Where assets declare different levels for one component and scheme, the most stringent is'
    + ' marked.'

/** The rules of the tab, one sentence each, shown on demand under the info box line; a product view replaces the
 *  sentence on where levels come from. */
export function rulesSentences (productView: boolean): string[] {
    return [productView ? PRODUCT_SENTENCE : SOURCES_SENTENCE, OVERRIDE_SENTENCE, CARRIED_SENTENCE, STRINGENT_SENTENCE]
}

/** Name and version of a purl for the Component cell: qualifiers and subpath dropped, then the text after the last
 *  slash split at its first '@'. Each part is percent-decoded; a part that does not decode stays raw. */
export function purlNameVersion (purl: string | null | undefined): { name: string, version: string | null } {
    const s = (purl || '').split(/[?#]/)[0]
    const tail = s.slice(s.lastIndexOf('/') + 1)
    const at = tail.indexOf('@')
    const rawName = at < 0 ? tail : tail.slice(0, at)
    const rawVersion = at < 0 ? '' : tail.slice(at + 1)
    return { name: decodePart(rawName), version: rawVersion ? decodePart(rawVersion) : null }
}

function decodePart (part: string): string {
    try {
        return decodeURIComponent(part)
    } catch {
        return part
    }
}

/** The minimum width of a data table: the sum of its columns' widths (a selection column without a width counts
 *  naive-ui's default 40 px; a column without a positive width counts 0). */
export function columnsScrollX (cols: Array<{ type?: string, width?: number }>): number {
    let sum = 0
    for (const c of cols) {
        if (c.type === 'selection' && c.width == null) sum += 40
        else if (typeof c.width === 'number' && Number.isFinite(c.width) && c.width > 0) sum += c.width
    }
    return sum
}

export const SUMMARY_TITLE = 'Most stringent level per scheme'
export const REDACTED_SOURCE_TEXT = 'uploaded on a release not visible to you'
export const REDACTED_REVIEWER_TEXT = 'reviewer (not visible to you)'
export const OWN_RELEASE_TEXT = 'This release'

/** The tag of a level whose scheme is custom (levelNote CUSTOM_SCHEME), and the summary wording for such a scheme. */
export const UNRANKED_SCHEME_TEXT = 'unranked scheme'
// The stored key of a custom scheme: "CUSTOM:" plus its name, as the safety context import writes it.
export const CUSTOM_SCHEME_PREFIX = 'CUSTOM:'

/** One line of the summary card for one SafetyLevelSummary entry. */
export function summaryLine (s: any): string {
    const unranked: string[] = s?.unrankedLevels || []
    if (s?.level == null && String(s?.schemeKey).startsWith(CUSTOM_SCHEME_PREFIX)) {
        return unranked.length
            ? `${s.schemeKey}: ${UNRANKED_SCHEME_TEXT} (${unranked.join(', ')})`
            : `${s.schemeKey}: ${UNRANKED_SCHEME_TEXT}`
    }
    if (s?.level == null) return `${s?.schemeKey}: cannot be ranked (${unranked.join(', ')})`
    const n = s.releaseCount ?? 0
    let line = `${s.schemeKey}: ${s.level} (${n} ${n === 1 ? 'release' : 'releases'})`
    if (s.fromCarriedOnly) line += ' - carried from a previous package version'
    if (unranked.length) line += `; also cannot be ranked: ${unranked.join(', ')}`
    return line
}

/** The summary card's text when the summary is empty. */
export function emptySummaryText (complete: boolean): string {
    return complete
        ? 'No safety integrity levels apply to this product release or its component releases.'
        : 'No safety integrity levels are visible to you.'
}

const MAY_BE_HIGHER = 'The most stringent level of this product may be higher than shown.'

function bannerText (reason: IncompleteReason, v: any): string {
    switch (reason) {
    case 'HIDDEN_RELEASES':
        return `${v.hiddenReleaseCount} component release(s) are not visible to you; ${v.hiddenLevelCount} level(s)`
            + ` on them are not shown. ${MAY_BE_HIGHER}`
    case 'CONSTITUENT_CAP':
        return `Only ${v.evaluatedReleaseCount} of ${v.constituentReleaseCount} releases were evaluated. ${MAY_BE_HIGHER}`
    case 'INVENTORY_PENDING':
        return `The SBOM of ${v.pendingInventoryReleaseCount} release(s) is still being processed; levels for packages`
            + ' not yet indexed are missing.'
    case 'INVENTORY_NOT_ANALYSABLE':
        return v.productView
            ? `The SBOM of ${v.notAnalysableInventoryReleaseCount} release(s) includes a BOM document that could not be`
                + ` analysed; levels for packages listed only in such a document are not shown. ${MAY_BE_HIGHER}`
            : 'The SBOM of this release includes a BOM document that could not be analysed; levels for packages'
                + ' listed only in it are not shown. The most stringent level of this release may be higher than shown.'
    case 'READ_CAP':
        return 'Some releases have more levels than can be listed; the rows and the summary may be incomplete.'
    }
}

/** One warning banner per reason the server listed, in enum order. */
export function banners (v: any): { reason: IncompleteReason, text: string }[] {
    const listed: string[] = v?.incompleteReasons || []
    return INCOMPLETE_REASONS.filter(r => listed.includes(r)).map(reason => ({ reason, text: bannerText(reason, v) }))
}

/**
 * The banners the tab shows: all of them in a product view; otherwise only the one about a
 * BOM document that could not be analysed.
 */
export function shownBanners (v: any): { reason: IncompleteReason, text: string }[] {
    if (!v) return []
    const all = banners(v)
    return v.productView === true ? all : all.filter(b => b.reason === 'INVENTORY_NOT_ANALYSABLE')
}

const LIVE_VIEW_PREFIX = 'Live view, recomputed on every read; a Final FDA premarket package keeps the view of its build in internal/safety-view.json; levels accepted after'

/** The note under the info box: the tab is recomputed on every read. The date is the UTC calendar date of the
 *  release's creation instant; a missing or unparseable value gives a fixed text, never the raw value. */
export function liveViewText (createdAt: string | null | undefined): string {
    const t = createdAt ? new Date(createdAt) : null
    if (t && !Number.isNaN(t.getTime())) return `${LIVE_VIEW_PREFIX} ${t.toISOString().slice(0, 10)} are included.`
    return `${LIVE_VIEW_PREFIX} this release was created are included.`
}

export const NOT_ANALYSABLE_COUNT_QUALIFIER = 'packages listed only in a BOM document that could not be analysed are not counted'

function isCount (x: unknown): x is number {
    return typeof x === 'number' && Number.isFinite(x)
}

/** The count line after the banners: how many of the view's packages declare no safety level. Null (no line) unless
 *  the server sent both counts and at least one package; the server sends null counts when they cannot be decided. */
export function undeclaredCountText (v: any): string | null {
    const m = v?.inventoryComponentCount
    const n = v?.undeclaredComponentCount
    if (!isCount(m) || !isCount(n) || m <= 0) return null
    let text = `${n} of ${m} ${m === 1 ? 'component' : 'components'} ${n === 1 ? 'declares' : 'declare'} no safety level`
    if ((v.incompleteReasons || []).includes('INVENTORY_NOT_ANALYSABLE')) text += '; ' + NOT_ANALYSABLE_COUNT_QUALIFIER
    return text
}

/** The line under the table when the server holds more rows than it sent; null otherwise. */
export function showingText (received: number, totalRows: number | null | undefined): string | null {
    return totalRows != null && totalRows > received ? `Showing the first ${received} of ${totalRows} rows.` : null
}

/** The "Release" cell of the product view: the viewed release itself, or the component release a row applies to. */
export function releaseCellText (r: any, viewedRelease: string): string {
    if (!r.appliesToRelease || r.appliesToRelease === viewedRelease) return OWN_RELEASE_TEXT
    return `${r.appliesToComponentName} ${r.appliesToReleaseVersion}`
}

/** Who accepted a level, as the "Accepted" cell names them (without the date). */
export function acceptedWho (r: any): string {
    if (r.acceptedVia !== 'MANUAL') return 'auto'
    if (r.sourceRedacted) return REDACTED_REVIEWER_TEXT
    return r.acceptedByName || 'reviewer'
}

/** The "Accepted" cell's tooltip; a redacted row carries no comment. */
export function acceptedDetail (r: any): string {
    return [GATE_RULE_LABELS[r.gateRule] || r.gateRule, r.sourceRedacted ? null : r.acceptComment, r.statusReason,
        r.supersededBy ? 'superseded by a later level' : null].filter(Boolean).join(' - ')
}

/** The "Issuer" tooltip of a level raised by an override. */
export function issuerOverrideTooltip (r: any): string {
    if (r.sourceRedacted) return `Raised from ${r.issuerClassDerived} by an override (not visible to you)`
    return `Raised from ${r.issuerClassDerived} by ${r.overrideActorName || 'an override'}`
}

/** A table row's key: one record can be listed under several constituents and, carried, for several purls. */
export function rowKey (r: any): string {
    return `${r.appliesToRelease}|${r.uuid}|${r.shownForPurl}`
}

/**
 * The number of distinct active, non-carried level records among rows that apply to the same
 * release, component and scheme as r. The "most stringent" tag needs more than one.
 */
export function distinctActiveLevels (rows: any[], r: any): number {
    const uuids = new Set<string>()
    for (const x of rows) {
        if (x.recordStatus === 'ACTIVE' && !x.carried && x.appliesToRelease === r.appliesToRelease
            && x.componentPurl === r.componentPurl && x.schemeKey === r.schemeKey) uuids.add(x.uuid)
    }
    return uuids.size
}
