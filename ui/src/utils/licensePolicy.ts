import gql from 'graphql-tag'

// The license policy of an internal Dependency-Track: the list of allowed and denied licenses a global administrator
// keeps for the instance, and the read-only view a member of an organization has of it, with the fixed texts the
// pages show for the enum values.

export type LicensePolicyStatus = 'ACTIVE' | 'INACTIVE'
export type UnlistedLicenseHandling = 'IGNORE' | 'FLAG'
export type LicenseEntryKind = 'SPDX' | 'NAME'
export type LicenseDisposition = 'ALLOWED' | 'DENIED'
export type LicensePolicySyncState = 'INSTANCE_NOT_READY' | 'PENDING' | 'FAILED' | 'REEVALUATING' | 'IN_EFFECT'
export type DtrackPolicySyncError = 'UNREACHABLE' | 'UNEXPECTED_RESPONSE' | 'POLICY_TOO_LARGE' | 'LICENSE_UNKNOWN_TO_DTRACK'

export interface LicensePolicyEntry {
    kind: LicenseEntryKind
    value: string
    disposition: LicenseDisposition
}

/** What an administrator edits. */
export interface LicensePolicyContent {
    status: LicensePolicyStatus
    unlistedLicenses: UnlistedLicenseHandling
    entries: LicensePolicyEntry[]
}

export interface LicensePolicy extends LicensePolicyContent {
    syncState: LicensePolicySyncState
    /** null while the policy is not applied, and when there was nothing to apply */
    appliedAt: string | null
}

export interface InternalDtrackLicensePolicy {
    instanceName: string
    /** null when no policy is stored */
    revision: number | null
    policy: LicensePolicy | null
    lastError: DtrackPolicySyncError | null
    attempts: number
    nextAttemptAt: string | null
    leftoverLicenses: number
}

const POLICY_FIELDS = `status unlistedLicenses entries { kind value disposition } syncState appliedAt`

const ADMIN_FIELDS = `
    instanceName revision lastError attempts nextAttemptAt leftoverLicenses
    policy { ${POLICY_FIELDS} }
`

export const INTERNAL_DTRACK_LICENSE_POLICY_QUERY = gql`
    query internalDtrackLicensePolicy($name: String!) {
        internalDtrackLicensePolicy(name: $name) { ${ADMIN_FIELDS} }
    }`

export const SPDX_LICENSE_CATALOGUE_QUERY = gql`
    query spdxLicenseCatalogue { spdxLicenseCatalogue }`

export const SAVE_INTERNAL_DTRACK_LICENSE_POLICY = gql`
    mutation saveInternalDtrackLicensePolicy($name: String!, $policy: LicensePolicyInput!) {
        saveInternalDtrackLicensePolicy(name: $name, policy: $policy) { ${ADMIN_FIELDS} }
    }`

export const DEPENDENCY_TRACK_LICENSE_POLICY_QUERY = gql`
    query dependencyTrackLicensePolicy($org: ID!) {
        dependencyTrackLicensePolicy(org: $org) { ${POLICY_FIELDS} }
    }`

/** The longest license name the server takes. */
export const MAX_LICENSE_NAME_LENGTH = 255

export const DISPOSITION_TEXT: Record<LicenseDisposition, string> = { ALLOWED: 'Allowed', DENIED: 'Denied' }
export const KIND_TEXT: Record<LicenseEntryKind, string> = { SPDX: 'SPDX id', NAME: 'Name' }
/** The rule for licenses that are not on the list, as a choice of the editor and as a statement. */
export const UNLISTED_CHOICE: Record<UnlistedLicenseHandling, string> = { IGNORE: 'Ignore them', FLAG: 'Report them as violations' }
export const UNLISTED_RULE: Record<UnlistedLicenseHandling, string> = {
    IGNORE: 'Licenses that are not on the list, and components without license information, are ignored.',
    FLAG: 'Licenses that are not on the list, and components without license information, are reported as violations.'
}

export const NO_POLICY_TEXT = 'No license policy. Dependency-Track reports no license violations.'
export const IGNORE_HINT = 'Also ignores every component that has no license information.'
export const FLAG_HINT = 'Also reports every component that has no license information.'
export const ONE_VIOLATION_HINT = 'A component with a denied license is reported as one violation, not two.'
export const NAME_HINT = 'For a license without an SPDX id. Enter the name exactly as the violation shows it.'
export const DENIED_WINS_HINT = 'If a name and an SPDX entry mean the same license and one of them is denied, the license is denied.'
export const EXCEPTION_HINT = 'An entry for a license does not cover the same license with an exception, such as '
    + 'GPL-2.0-only WITH Classpath-exception-2.0.'
export const EXCEPTION_ADVICE = 'Add the whole expression as a name.'
export const CONFIRM_TEXT = 'This changes the license violations of every organization that uses this Dependency-Track. '
    + 'Releases can start to fail rules that read the number of license violations. Under \'Report them as violations\', '
    + 'components without license information are reported too.'
export const MEMBER_HINT = 'The license policy is set by the administrators of this ReARM installation. To accept a violation '
    + 'for a release, a branch, a component or the organization, use its analysis; to ignore packages by name, use the '
    + 'violation ignore patterns in the organization settings.'

const SYNC_STATE_TEXT: Record<string, string> = {
    INSTANCE_NOT_READY: 'The internal Dependency-Track is not ready. The policy is applied when it is.',
    PENDING: 'Saved. It is applied within a minute.',
    FAILED: 'The policy could not be applied yet. ReARM keeps trying.',
    REEVALUATING: 'Applied. Dependency-Track is checking every component again; violations shown may be out of date.'
}

const SYNC_ERROR_TEXT: Record<string, string> = {
    UNREACHABLE: 'Dependency-Track did not answer. ReARM keeps trying.',
    UNEXPECTED_RESPONSE: 'Dependency-Track gave an answer ReARM does not expect. ReARM keeps trying; the backend log has the request.',
    POLICY_TOO_LARGE: 'The list is too long for Dependency-Track. Remove entries and save again.',
    LICENSE_UNKNOWN_TO_DTRACK: 'Dependency-Track does not know one of the SPDX licenses of the list. The backend log names it. Remove it and save again.'
}

export function formatTime (d: string | null): string {
    return d ? new Date(d).toLocaleString('en-CA', { hour12: false }) : '-'
}

/** A value this build has no text for is shown by its name. */
export function syncStateText (policy: LicensePolicy): string {
    if (policy.syncState === 'IN_EFFECT') return policy.appliedAt ? `In effect since ${formatTime(policy.appliedAt)}.` : 'In effect.'
    return SYNC_STATE_TEXT[policy.syncState] ?? policy.syncState
}

/** The last failure; beside a state that reads as good it says that it was a check that failed. */
export function syncErrorText (error: DtrackPolicySyncError, state: LicensePolicySyncState | undefined): string {
    const text = SYNC_ERROR_TEXT[error] ?? error
    return state === 'IN_EFFECT' || state === 'REEVALUATING' ? `The last check failed: ${text}` : text
}

export function leftoverText (n: number): string {
    return `${n} license name(s) that were removed from the list are still known to Dependency-Track as licenses, because `
        + 'components use them. A component that declares one of them is treated as having a license that is on neither list.'
}

/** What the list says, in one line; null when none is stored. */
export function policySummary (policy: LicensePolicyContent | null): string {
    if (!policy) return 'License policy: none. License violations are not reported.'
    if (policy.status === 'INACTIVE') return 'License policy: not enforced.'
    const count = (d: LicenseDisposition) => policy.entries.filter(e => e.disposition === d).length
    const unlisted = policy.unlistedLicenses === 'FLAG' ? ', everything else is reported' : ''
    return `License policy: ${count('DENIED')} denied, ${count('ALLOWED')} allowed${unlisted}.`
}

/** Whether a save makes Dependency-Track report more than the list alone says, so that the page asks first. */
export function needsConfirmation (stored: LicensePolicyContent | null, next: LicensePolicyContent): boolean {
    if (next.status !== 'ACTIVE') return false
    return stored?.status !== 'ACTIVE' || (next.unlistedLicenses === 'FLAG' && stored.unlistedLicenses !== 'FLAG')
}
