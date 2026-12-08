// The Safety impact report page (ReARM Pro, SAFE-73 architecture 3.5 and 3.6): its fixed texts, the
// edition gate of the page and of the link on the Safety tab, and the pure helpers the page renders
// with. The backend holds the same texts (SafetyImpactTexts); the report lists and groups, it never
// concludes.
import { isProEdition } from './editionCapabilities'
import { shownBanners } from './safetyContextView'

export const TITLE = 'Safety impact report'
export const RECORD_NOTE = 'Record of review prepared in ReARM. It lists the safety levels this release declares, what'
    + ' changed since its baseline and, later, the findings on parts with a declared level. It draws no conclusion: the'
    + ' decision of record is in your risk management file.'
export const SUPPLIER_DECLARED = 'Supplier-declared level (unverified)'
export const SELF_DECLARED = 'Self-declared level (imported, unverified)'
export const BASELINE_FDA_PACKAGE = 'Compared with release {version}, the latest earlier release with a finalized FDA'
    + ' package (version {n})'
export const BASELINE_PREVIOUS = 'Compared with release {version}, the previous release on this branch'
export const BASELINE_NONE = 'No baseline: there is no earlier release on this branch to compare with (cancelled'
    + ' releases are not counted), and no earlier release has a finalized FDA package'
export const BASELINE_NONE_CANCELLED = 'No baseline: this release is cancelled, so it has no previous release on its'
    + ' branch, and no earlier release has a finalized FDA package'
export const BASELINE_NOT_VISIBLE = 'The baseline release is not visible to you, so changes are not shown'
export const BASELINE_LIVE_TEXT = 'Both releases are resolved with the levels recorded today and their inventories as'
    + ' they are today, not as they stood at the baseline. A level the baseline release shows that was recorded after'
    + ' the baseline is listed, not counted as unchanged.'
export const BASELINE_INSTANT_PACKAGE = 'Baseline time: when FDA package version {n} was finalized, {instant}'
export const BASELINE_INSTANT_RELEASE = 'Baseline time: when release {version} was created, {instant}'
export const BASELINE_INSTANT_UNKNOWN = 'Baseline time unknown: every compared level is listed'

/** The fixed text of each change, as the server sends it in changeText. */
export const CHANGE_TEXTS: Record<string, string> = {
    ADDED: 'Level added',
    REMOVED: 'Level removed',
    RAISED: 'Level raised',
    LOWERED: 'Level lowered',
    LEVEL_CHANGED: 'Level changed (not comparable by rank)',
    DECLARER_CHANGED: 'Declared by a different issuer',
    PACKAGE_VERSION_CHANGED: 'Other package version, same level',
    DECIDED_AFTER_BASELINE: 'Same level on both sides, but the baseline release\'s level was recorded after the'
        + ' baseline: the level at the baseline is not known'
}

export const DECIDED_AFTER_BASELINE_FLAG = 'Baseline level recorded after the baseline'
/** The asset and blueprint lines of a change row's Package cell, when the row's ref is set. */
export const ASSET_LINE = 'Asset: {ref}'
export const BLUEPRINT_LINE = 'Blueprint: {ref}'
export const NOT_COMPARED_TEXT = '{n} components were not compared, because on one side they are hidden from you, not'
    + ' evaluated or not fully read: {reasons}'
export const NO_CHANGES_TEXT = 'No changes'
export const UNCHANGED_TEXT = '{n} levels unchanged'
export const NO_LEVELS_TEXT = 'No safety levels are shown for this release.'
export const NOT_AVAILABLE_TEXT = 'The safety impact report is not available in this edition.'
export const PENDING_TEXT = '{n} levels uploaded on this release are pending review and are not counted'
export const TRUNCATED_TEXT = 'Showing the first {shown} of {total}; download the JSON for the same list.'
export const ENTRIES_TRUNCATED_TEXT = 'Showing {shown} of {total} entries on this side, those that differ from the'
    + ' other side first; the change is computed over all of them.'
export const MANUFACTURER_NOT_VISIBLE = 'Your manufacturer safety class is not shown: you need read access to the'
    + ' component.'

/**
 * Section 1 banners whose Safety tab text carries a release count the report record does not hold: the
 * Safety tab's texts with the count replaced by "at least one release".
 */
export const INVENTORY_PENDING_BANNER = 'The SBOM of at least one release is still being processed; levels for'
    + ' packages not yet indexed are missing.'
export const INVENTORY_NOT_ANALYSABLE_PRODUCT_BANNER = 'The SBOM of at least one release includes a BOM document'
    + ' that could not be analysed; levels for packages listed only in such a document are not shown. The most'
    + ' stringent level of this product may be higher than shown.'

/** Section headings and the download button of the page. */
export const DEVICE_PICTURE_TITLE = 'Device picture'
export const CHANGES_TITLE = 'Changes since the baseline'
export const DOWNLOAD_JSON_TEXT = 'Download JSON'

/** Fills the {name} placeholders of a fixed text. */
export function fill (text: string, values: Record<string, string | number | null | undefined>): string {
    return text.replace(/\{(\w+)\}/g, (m, k) => (k in values ? String(values[k] ?? '') : m))
}

/**
 * Whether the report exists in this edition: the page, its request and the link on the Safety tab. As
 * upstreamSourcesAvailable: an unset installationType (user not loaded yet) reads as not available, so
 * no Pro-only request is sent against what may be a CE backend.
 */
export function safetyImpactReportAvailable (installationType: string | undefined | null): boolean {
    return typeof installationType === 'string' && installationType !== '' && isProEdition(installationType)
}

/** The sentence that names the baseline, or says why there is none or why it is not shown. */
export function baselineSentence (changes: any): string {
    const visibility = changes?.baselineVisibility
    if (visibility === 'NOT_VISIBLE') return BASELINE_NOT_VISIBLE
    if (visibility === 'VISIBLE') {
        const version = changes?.baselineRelease?.version
        if (changes?.baselineKind === 'FDA_PACKAGE') {
            return fill(BASELINE_FDA_PACKAGE, { version, n: changes?.baselinePackageVersion })
        }
        return fill(BASELINE_PREVIOUS, { version })
    }
    return changes?.noBaselineReason === 'RELEASE_CANCELLED' ? BASELINE_NONE_CANCELLED : BASELINE_NONE
}

/** The baseline time line; only rendered when the baseline was compared. */
export function baselineTimeLine (changes: any): string {
    const instant = changes?.baselineInstant
    if (!instant) return BASELINE_INSTANT_UNKNOWN
    if (changes?.baselineInstantSource === 'PACKAGE_FINALIZED') {
        return fill(BASELINE_INSTANT_PACKAGE, { n: changes?.baselinePackageVersion, instant })
    }
    return fill(BASELINE_INSTANT_RELEASE, { version: changes?.baselineRelease?.version, instant })
}

/** Whether section 2 shows the comparison (time line, rows, counts): only against a visible baseline. */
export function showComparison (changes: any): boolean {
    return changes?.baselineVisibility === 'VISIBLE'
}

/** The download's file name: the release uuid only, never stored text. */
export function fileName (releaseUuid: string): string {
    return `safety-impact-report-${releaseUuid}.json`
}

/** The change rows grouped by their change text, groups and rows in the server order. */
export function changeGroups (rows: any[] | null | undefined): { changeText: string, rows: any[] }[] {
    const groups: { changeText: string, rows: any[] }[] = []
    for (const r of rows || []) {
        const last = groups[groups.length - 1]
        if (last && last.changeText === r.changeText) last.rows.push(r)
        else groups.push({ changeText: r.changeText, rows: [r] })
    }
    return groups
}

/** One entry of a change row's side: "level (declarer) purl". */
export function entryLine (e: any): string {
    return `${e?.level ?? ''} (${e?.declarerText ?? ''}) ${e?.purl ?? ''}`
}

/** The truncation line under a capped table, or null when nothing was cut. */
export function truncatedText (shown: number, total: number | null | undefined, truncated: boolean | null | undefined): string | null {
    return truncated ? fill(TRUNCATED_TEXT, { shown, total }) : null
}

/** The truncation line under one side of a change row, or null when its entries were not cut. */
export function entriesTruncatedText (side: any): string | null {
    if (!side?.entriesTruncated) return null
    return fill(ENTRIES_TRUNCATED_TEXT, { shown: (side.entries || []).length, total: side.entriesTotal })
}

/** One line per current manufacturer class: "<scheme>: <level>, declared <declaredAt>". */
export function manufacturerClassLine (c: any): string {
    return c?.declaredAt ? `${c.scheme}: ${c.level}, declared ${c.declaredAt}` : `${c?.scheme}: ${c?.level}`
}

/**
 * The section 1 banners: the Safety tab's banners (shownBanners) over the device picture, with the
 * release's productView, in the same order. The INVENTORY_PENDING text and, in a product view, the
 * INVENTORY_NOT_ANALYSABLE text are replaced by count-free texts, because the record has no inventory
 * release counts; the other texts are the tab's.
 */
export function pictureBanners (devicePicture: any, productView: boolean): { reason: string, text: string }[] {
    if (!devicePicture) return []
    return shownBanners({ ...devicePicture, productView }).map(b => {
        if (b.reason === 'INVENTORY_PENDING') return { reason: b.reason, text: INVENTORY_PENDING_BANNER }
        if (b.reason === 'INVENTORY_NOT_ANALYSABLE' && productView === true) {
            return { reason: b.reason, text: INVENTORY_NOT_ANALYSABLE_PRODUCT_BANNER }
        }
        return b
    })
}

/** The text lines of a change row's Package cell: the package, then its asset and blueprint when set. */
export function packageLines (row: any): string[] {
    const lines: string[] = [row?.packageKey ?? '']
    if (typeof row?.assetRefId === 'string' && row.assetRefId !== '') lines.push(fill(ASSET_LINE, { ref: row.assetRefId }))
    if (typeof row?.blueprintRefId === 'string' && row.blueprintRefId !== '') {
        lines.push(fill(BLUEPRINT_LINE, { ref: row.blueprintRefId }))
    }
    return lines
}

/**
 * Whether a change row shows DECIDED_AFTER_BASELINE_FLAG: only when the server set decidedAfterBaseline
 * and the change is neither ADDED (no baseline side) nor DECIDED_AFTER_BASELINE (its change text already
 * says it).
 */
export function showDecidedAfterFlag (row: any): boolean {
    return row?.decidedAfterBaseline === true && row?.change !== 'ADDED' && row?.change !== 'DECIDED_AFTER_BASELINE'
}

/** One phrase per reason a component was not compared, in the enum order of the reasons. */
export const NOT_COMPARED_REASON_TEXTS: Record<string, string> = {
    HIDDEN_RELEASES: 'a component release is not visible to you',
    CONSTITUENT_CAP: 'a release was not evaluated (more releases than are evaluated per view)',
    INVENTORY_PENDING: 'the SBOM of a release is still being processed',
    INVENTORY_NOT_ANALYSABLE: 'the SBOM of a release includes a BOM document that could not be analysed',
    READ_CAP: 'a release has more levels than can be listed'
}
const NOT_COMPARED_REASON_ORDER = ['HIDDEN_RELEASES', 'CONSTITUENT_CAP', 'INVENTORY_PENDING', 'INVENTORY_NOT_ANALYSABLE', 'READ_CAP']

/** The not-compared line, or null when the comparison is complete or not shown. */
export function notComparedText (changes: any): string | null {
    if (!showComparison(changes) || changes?.changesComplete !== false) return null
    const listed: string[] = changes?.notComparedReasons || []
    const reasons = NOT_COMPARED_REASON_ORDER.filter(r => listed.includes(r)).map(r => NOT_COMPARED_REASON_TEXTS[r])
    return fill(NOT_COMPARED_TEXT, { n: changes?.notComparedComponentCount ?? 0, reasons: reasons.join('; ') })
}

/** Every fixed string of this module, for the word check of the report's texts. */
export const ALL_TEXTS: string[] = [
    TITLE, RECORD_NOTE, SUPPLIER_DECLARED, SELF_DECLARED, BASELINE_FDA_PACKAGE, BASELINE_PREVIOUS, BASELINE_NONE,
    BASELINE_NONE_CANCELLED, BASELINE_NOT_VISIBLE, BASELINE_LIVE_TEXT, BASELINE_INSTANT_PACKAGE, BASELINE_INSTANT_RELEASE,
    BASELINE_INSTANT_UNKNOWN, ...Object.values(CHANGE_TEXTS), DECIDED_AFTER_BASELINE_FLAG, NOT_COMPARED_TEXT,
    NO_CHANGES_TEXT, UNCHANGED_TEXT, NO_LEVELS_TEXT, NOT_AVAILABLE_TEXT, PENDING_TEXT, TRUNCATED_TEXT,
    ENTRIES_TRUNCATED_TEXT, MANUFACTURER_NOT_VISIBLE, DEVICE_PICTURE_TITLE, CHANGES_TITLE, DOWNLOAD_JSON_TEXT,
    ...Object.values(NOT_COMPARED_REASON_TEXTS), ASSET_LINE, BLUEPRINT_LINE, INVENTORY_PENDING_BANNER,
    INVENTORY_NOT_ANALYSABLE_PRODUCT_BANNER
]
