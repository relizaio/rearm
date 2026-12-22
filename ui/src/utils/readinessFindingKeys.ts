/**
 * FDAW-169 3.5: the item keys of a readiness row (`<vulnId>|<purl>|<group>`, the backend's VulnAssessmentRows.keyOf) as
 * a filter on the findings list. Pure: no store, no GraphQL.
 */

import { countNoun } from './countNoun'

export interface FindingKey { vulnId: string, purl: string }

/**
 * Split on the first and the last `|`: a purl holds no `|` but may be empty; the group part is ignored (one findings
 * row per id and purl). null for a key without two separators.
 */
export function parseFindingKey (key: string): FindingKey | null {
    if (typeof key !== 'string') return null
    const first = key.indexOf('|')
    const last = key.lastIndexOf('|')
    if (first < 0 || last <= first) return null
    return { vulnId: key.substring(0, first), purl: key.substring(first + 1, last) }
}

/** Does a findings row match one of the keys: the same id and the same purl (a missing purl reads as ''). */
export function findingKeyMatches (row: any, keys: string[]): boolean {
    return (keys || []).some(k => {
        const p = parseFindingKey(k)
        return p !== null && row?.id === p.vulnId && (row?.purl || '') === p.purl
    })
}

/** How many of the keys match no row of the list (a release rescanned since the build). */
export function unmatchedFindingKeys (rows: any[], keys: string[]): number {
    return (keys || []).filter(k => !(rows || []).some(row => findingKeyMatches(row, [k]))).length
}

/** The line above the filtered findings list. */
export function findingKeysLine (keys: number, unmatched: number, truncated: boolean): string {
    return `Showing the ${countNoun(keys, 'finding')} the readiness row names.`
        + (truncated ? ' The row lists the first 100; fix these and rebuild to see the rest.' : '')
        + (unmatched > 0 ? ' ' + unmatchedText(keys, unmatched) : '')
}
function unmatchedText (keys: number, unmatched: number): string {
    if (keys === 1) return 'It is not in this list.'
    return unmatched === 1 ? '1 of them is not in this list.' : unmatched + ' of them are not in this list.'
}
