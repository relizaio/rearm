// The names of the package rules a violation carries in its detail, and the text of a violation in a findings list.
// Dependency-Track package rules put their names behind a mark; every other detail is a text of its own.

/** What the detail of a violation starts with when it names package rules; the names follow, joined with "; ". */
export const RULE_DETAIL_PREFIX = 'Package rules: '

interface Violation {
    type: string
    license?: string | null
    violationDetails?: string | null
}

/** The findings list row of a violation, as far as its text is concerned. */
interface ViolationRow {
    id: string
    details: string
    ruleDetail?: string
}

/** The detail of a violation when it names package rules, else empty. */
export function ruleDetailOf (violation: Pick<Violation, 'violationDetails'>): string {
    const detail = violation.violationDetails
    return detail?.startsWith(RULE_DETAIL_PREFIX) ? detail : ''
}

/** What the Details column says about a violation. */
export function violationText (violation: Violation): string {
    if (violation.type !== 'LICENSE') return `${violation.type}: ${violation.violationDetails || ''}`
    const rules = ruleDetailOf(violation)
    return `License: ${violation.license}${rules ? ` (${rules})` : ''}`
}

/** The text of a row as it is without rule names: a rename of a rule must not change what is built from it. */
export function detailsWithoutRules (row: ViolationRow): string {
    if (!row.ruleDetail) return row.details
    return row.id === 'LICENSE' ? row.details.slice(0, -` (${row.ruleDetail})`.length) : `${row.id}: `
}

/** The id the Vulnerability Analysis page gives a violation, which has none of its own; rule names are left out of it. */
export function violationIdOf (violation: Violation): string {
    return `${violation.type}-${violation.license || (ruleDetailOf(violation) ? null : violation.violationDetails)}`
}
