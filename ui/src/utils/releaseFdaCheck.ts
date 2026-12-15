import gql from 'graphql-tag'
import { classifyGraphqlError } from './graphqlDriftFallback'
import { graphqlErrorEntries, graphqlRefusalText } from './graphqlErrorText'

/**
 * FDAW-197 3.6: the FDA check of a release, the fda profile's readiness check of the newest versioned release SBOM
 * of one profile, run on the server now and stored nowhere. Read-only: the rows carry no verb and no items, so the
 * document selects neither.
 */
export const RELEASE_FDA_CHECK = gql`
    query ReleaseFdaCheck($release: ID!, $profileName: String) {
        releaseFdaCheck(release: $release, profileName: $profileName) {
            release
            profileName
            profiles
            state
            message
            releaseSbom { serial version sha256 artifact }
            checker
            ranAt
            verdict
            score
            readiness { ruleSetVersion rows { rule severity outcome count justified text } }
            notes
        }
    }
`

export type ReleaseFdaCheckState = 'CHECKED' | 'NO_RELEASE_SBOM' | 'UNREADABLE'

export interface ReleaseFdaCheckRow {
    rule: string
    severity: 'MUST_FIX' | 'REVIEW'
    outcome: 'PASS' | 'FAIL' | 'ERROR'
    count: number
    justified: number | null
    text: string
}

export interface ReleaseFdaCheck {
    release: string
    profileName: string | null
    profiles: string[]
    state: ReleaseFdaCheckState
    message: string | null
    releaseSbom: { serial: string, version: number, sha256: string, artifact: string } | null
    checker: string | null
    ranAt: string | null
    verdict: string | null
    score: number | null
    readiness: { ruleSetVersion: string, rows: ReleaseFdaCheckRow[] } | null
    notes: string[]
}

/** The panel's fixed read-only line (3.6). */
export const FDA_CHECK_READ_ONLY_TEXT = "Read-only: this is the fda profile's check of the release SBOM as"
    + ' published, run now and stored nowhere. Correct the SBOMs uploaded to the release and publish again to change it.'

/** What a backend without the field (a CE backend before the ce-sync) shows instead of failing the page. */
export const FDA_CHECK_NOT_OFFERED_TEXT = 'This ReARM backend does not offer the FDA check yet'

/** `2026-12-01T10:00:00Z` as `2026-12-01 10:00 UTC`; an unreadable value as given. */
function utcMinute (iso: string | null): string {
    if (!iso) return ''
    const d = new Date(iso)
    if (Number.isNaN(d.getTime())) return iso
    return d.toISOString().slice(0, 16).replace('T', ' ') + ' UTC'
}

/**
 * The headline of a CHECKED check: `Release SBOM version 3 (profile default), checked 2026-12-01 10:00 UTC by
 * <checker>: <verdict>, score <n>`. Empty for a check that did not run.
 */
export function fdaCheckHeadline (check: ReleaseFdaCheck): string {
    if (check.state !== 'CHECKED' || !check.releaseSbom) return ''
    const score = check.score === null || check.score === undefined ? '' : `, score ${check.score}`
    return `Release SBOM version ${check.releaseSbom.version} (profile ${check.profileName}), checked`
        + ` ${utcMinute(check.ranAt)} by ${check.checker}: ${check.verdict}${score}`
}

export interface FdaCheckGroups {
    mustFix: ReleaseFdaCheckRow[]
    review: ReleaseFdaCheckRow[]
    passed: ReleaseFdaCheckRow[]
}

/**
 * The rows in three groups, the server's order kept inside each: Passed holds the PASS rows, Review the open rows of
 * severity REVIEW, Must fix every other open row (a FAIL or ERROR of severity MUST_FIX).
 */
export function fdaCheckRows (check: ReleaseFdaCheck | null): FdaCheckGroups {
    const groups: FdaCheckGroups = { mustFix: [], review: [], passed: [] }
    for (const row of check?.readiness?.rows ?? []) {
        if (row.outcome === 'PASS') groups.passed.push(row)
        else if (row.severity === 'REVIEW') groups.review.push(row)
        else groups.mustFix.push(row)
    }
    return groups
}

/**
 * The text of a failed check: a schema rejection of the field releaseFdaCheck (a backend that does not have it)
 * gives {@link FDA_CHECK_NOT_OFFERED_TEXT}; any other error its message as served.
 */
export function fdaCheckErrorText (error: unknown): string {
    const messages = [String((error as any)?.message ?? ''),
        ...graphqlErrorEntries(error).map((e: any) => String(e?.message ?? ''))]
    const namesTheField = messages.some(m => m.includes('releaseFdaCheck'))
    if (namesTheField && classifyGraphqlError(error) === 'validation') return FDA_CHECK_NOT_OFFERED_TEXT
    return graphqlRefusalText(error)
}
