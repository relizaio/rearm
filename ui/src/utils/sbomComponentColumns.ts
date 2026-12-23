// The Findings and Safety columns of the release SBOM Components list and its findings and safety
// filters (SAFE-71): every fixed string and every rule, with no Vue import. The cells are built by
// components/sbomComponentColumnsRender.ts, which adds no rule (the supportCell / supportCellRender split).

import { isSuppressedAnalysisState } from '@/constants/vulnAnalysis'
import { ROW_SEVERITIES, severityBucketOf } from './findingUtils'
import type { RowSeverity } from './findingUtils'
import { INCOMPLETE_REASONS, issuerClassLabel } from './safetyContextView'
import type { IncompleteReason } from './safetyContextView'
import type { SbomFindingsFilter, SbomSafetyFilter } from './sbomComponentsQuery'

export const FINDINGS_COLUMN_TITLE = 'Findings'
export const SAFETY_COLUMN_TITLE = 'Safety'
export const FINDINGS_NONE_TEXT = 'none'
export const FINDINGS_LINK_TITLE = 'Open this component\'s findings'
export const KEV_TITLE = 'CISA Known Exploited Vulnerability'
export const SAFETY_NOT_SHOWN_TEXT = '-'
export const SAFETY_UNDECLARED_TEXT = 'undeclared'
export const SAFETY_PENDING_TEXT = 'level pending review'
export const SAFETY_NOT_COUNTED_HELP = 'Not counted on the Safety Context tab: the package is only in releases you cannot read, '
    + 'in releases beyond those evaluated or in product releases, or a release that holds it has more levels than can be listed.'
export const SAFETY_UNDECLARED_WITH_LEVELS_HELP = 'No level of its own in at least one release the Safety Context tab counts; '
    + 'the levels listed are declared in the other releases that hold it.'
export const SAFETY_COLUMN_HELP = 'Accepted levels of the package from the Safety Context tab, declared by their issuer and not '
    + 'verified by ReARM. "undeclared": a release that holds the package has no level of its own for it. "-": the tab does not '
    + 'count the package.'
export const BULK_NEEDS_ALL_TEXT = 'Set the findings and safety filters to all to use bulk actions.'
export const SAFETY_FILTER_REFUSED_TEXT = 'The safety filter needs Finding Analysis read on this release; it was set back to Safety: all.'
export const SAFETY_INCOMPLETE_PREFIX = 'Safety levels may be incomplete: '

const UNKNOWN_SCHEME_TEXT = 'unknown scheme'
const UNKNOWN_LEVEL_TEXT = 'unknown level'

export const FINDINGS_FILTER_OPTIONS: Array<{ label: string, value: SbomFindingsFilter }> = [
    { label: 'Findings: all', value: 'ALL' },
    { label: 'With findings', value: 'ANY' },
    { label: 'Without findings', value: 'NONE' }
]

export const SAFETY_FILTER_OPTIONS: Array<{ label: string, value: SbomSafetyFilter }> = [
    { label: 'Safety: all', value: 'ALL' },
    { label: 'Safety level declared', value: 'DECLARED' },
    { label: 'No safety level declared', value: 'UNDECLARED' }
]

/** The reasons the tab knows (INCOMPLETE_REASONS). */
export type SafetyIncompleteReason = IncompleteReason

/** The phrase of each reason; the line lists them in the order of INCOMPLETE_REASONS. */
export const SAFETY_INCOMPLETE_PHRASES: Record<IncompleteReason, string> = {
    HIDDEN_RELEASES: 'some component releases are not visible to you',
    CONSTITUENT_CAP: 'not every component release was evaluated',
    INVENTORY_PENDING: 'an SBOM is still being processed',
    INVENTORY_NOT_ANALYSABLE: 'a BOM document could not be analysed',
    READ_CAP: 'some releases have more levels than can be listed'
}

/** The line under the toolbar for the page's reasons, or null when no known reason is listed. */
export function safetyIncompleteText (reasons: string[] | null | undefined): string | null {
    if (!Array.isArray(reasons) || reasons.length === 0) return null
    const phrases = INCOMPLETE_REASONS.filter(r => reasons.includes(r)).map(r => SAFETY_INCOMPLETE_PHRASES[r])
    return phrases.length ? SAFETY_INCOMPLETE_PREFIX + phrases.join('; ') + '.' : null
}

export interface FindingsCellCounts {
    kind: 'COUNTS'
    open: Array<{ severity: RowSeverity, count: number }>
    kev: number
    suppressed: number
}
export type FindingsCell = { kind: 'NONE' } | FindingsCellCounts

/** The count title of one severity, as the component's page words it. */
export function findingsCountTitle (count: number, severity: string): string {
    return `${count} open ${severity.toLowerCase()}`
}

export function kevText (count: number): string {
    return `KEV ${count}`
}

export function suppressedText (count: number): string {
    return `${count} suppressed`
}

/**
 * The Findings cell of a row: null when the column was not served (no findings array), NONE for
 * an empty list, else the open findings counted per severity bucket (worst first, non-zero only),
 * the open known-exploited ones and the suppressed rest.
 */
export function findingsCellOf (findings: any): FindingsCell | null {
    if (!Array.isArray(findings)) return null
    if (findings.length === 0) return { kind: 'NONE' }
    const counts = new Map<RowSeverity, number>()
    let kev = 0
    let suppressed = 0
    for (const f of findings) {
        if (isSuppressedAnalysisState(f?.analysisState)) {
            suppressed += 1
            continue
        }
        const bucket = severityBucketOf({ severity: f?.severity ?? undefined })
        counts.set(bucket, (counts.get(bucket) ?? 0) + 1)
        if (f?.knownExploited === true) kev += 1
    }
    const open = ROW_SEVERITIES.filter(s => (counts.get(s) ?? 0) > 0).map(s => ({ severity: s, count: counts.get(s) as number }))
    return { kind: 'COUNTS', open, kev, suppressed }
}

/** Mirrors the backend SafetyPackageState. */
export type SafetyPackageState = 'DECLARED' | 'UNDECLARED' | 'NOT_COUNTED'

export interface SafetyCell {
    kind: 'NOT_SHOWN' | SafetyPackageState
    lines: string[]
    pending: boolean
    help: string | null
}

interface SafetyLevel {
    schemeKey?: string | null
    level?: string | null
    levelRank?: number | null
    issuerClass?: string | null
}

function filled (v: string | null | undefined): v is string {
    return typeof v === 'string' && v !== ''
}

export function safetyLevelLine (l: SafetyLevel): string {
    const scheme = filled(l.schemeKey) ? l.schemeKey : UNKNOWN_SCHEME_TEXT
    const level = filled(l.level) ? l.level : UNKNOWN_LEVEL_TEXT
    return filled(l.issuerClass) ? `${scheme}: ${level} (${issuerClassLabel(l.issuerClass)})` : `${scheme}: ${level}`
}

function compareText (a: string | null | undefined, b: string | null | undefined): number {
    return (a ?? '').localeCompare(b ?? '')
}

// schemeKey ascending, levelRank descending with no rank last, then level, then issuer class.
function compareLevels (a: SafetyLevel, b: SafetyLevel): number {
    const byScheme = compareText(a.schemeKey, b.schemeKey)
    if (byScheme !== 0) return byScheme
    const ra = typeof a.levelRank === 'number' ? a.levelRank : null
    const rb = typeof b.levelRank === 'number' ? b.levelRank : null
    if (ra !== rb) {
        if (ra === null) return 1
        if (rb === null) return -1
        return rb - ra
    }
    const byLevel = compareText(a.level, b.level)
    if (byLevel !== 0) return byLevel
    return compareText(a.issuerClass, b.issuerClass)
}

/** One line per distinct level, in the order of compareLevels. */
function levelLines (levels: any): string[] {
    if (!Array.isArray(levels)) return []
    const lines: string[] = []
    for (const l of ([...levels] as SafetyLevel[]).sort(compareLevels)) {
        const line = safetyLevelLine(l)
        if (!lines.includes(line)) lines.push(line)
    }
    return lines
}

/** The Safety cell of a row, by the package's state (the backend's rendering contract). */
export function safetyCellOf (safety: any): SafetyCell {
    if (safety === null || safety === undefined) {
        return { kind: 'NOT_SHOWN', lines: [SAFETY_NOT_SHOWN_TEXT], pending: false, help: null }
    }
    const pending = safety.pending === true
    const state = safety.state as SafetyPackageState
    const levels = levelLines(safety.levels)
    switch (state) {
        case 'NOT_COUNTED':
            return { kind: 'NOT_COUNTED', lines: [SAFETY_NOT_SHOWN_TEXT], pending, help: SAFETY_NOT_COUNTED_HELP }
        case 'DECLARED':
            return { kind: 'DECLARED', lines: levels.length ? levels : [SAFETY_NOT_SHOWN_TEXT], pending, help: null }
        case 'UNDECLARED':
            return {
                kind: 'UNDECLARED',
                lines: [SAFETY_UNDECLARED_TEXT, ...levels],
                pending,
                help: levels.length ? SAFETY_UNDECLARED_WITH_LEVELS_HELP : null
            }
        default: {
            const unknown: never = state
            // A state this UI does not know shows nothing it cannot explain.
            console.warn('Unknown safety package state', unknown)
            return { kind: 'NOT_SHOWN', lines: [SAFETY_NOT_SHOWN_TEXT], pending, help: null }
        }
    }
}

/** The route of the component's page in this release (its findings are listed there), or null. */
export function sbomComponentGraphRoute (releaseUuid: string | null | undefined, row: any):
    { name: 'SbomComponentGraph', params: { releaseUuid: string, sbomComponentUuid: string } } | null {
    const sbomComponentUuid = row?.sbomComponentUuid || row?.component?.uuid
    if (!releaseUuid || !sbomComponentUuid) return null
    return { name: 'SbomComponentGraph', params: { releaseUuid, sbomComponentUuid } }
}
