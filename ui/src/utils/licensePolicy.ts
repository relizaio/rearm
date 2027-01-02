import gql from 'graphql-tag'
import { joinParagraphs } from './confirmation'
import type { DtrackRoutingMode, InternalDtrackSharing } from './internalDtrack'

// The license policy of an internal Dependency-Track: the list of allowed and denied licenses an administrator keeps
// for the instance, by its name or for an organization that is assigned to it, and the read-only view a member of an
// organization has of it, with the fixed texts the pages show for the enum values.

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
    lastUpdatedDate: string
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
    /** Stands for the organization's assignment at the time of the read, and goes back with its save; null in a read by name. */
    assignment: string | null
}

const POLICY_FIELDS = `status unlistedLicenses entries { kind value disposition } lastUpdatedDate syncState appliedAt`

const ADMIN_FIELDS = `
    instanceName revision lastError attempts nextAttemptAt leftoverLicenses assignment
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

export const DEPENDENCY_TRACK_LICENSE_POLICY_FOR_ADMIN_QUERY = gql`
    query dependencyTrackLicensePolicyForAdmin($org: ID!) {
        dependencyTrackLicensePolicyForAdmin(org: $org) { ${ADMIN_FIELDS} }
    }`

export const SAVE_DEPENDENCY_TRACK_LICENSE_POLICY = gql`
    mutation saveDependencyTrackLicensePolicy($org: ID!, $assignment: String!, $policy: LicensePolicyInput!) {
        saveDependencyTrackLicensePolicy(org: $org, assignment: $assignment, policy: $policy) { ${ADMIN_FIELDS} }
    }`

export const DEPENDENCY_TRACK_LICENSE_POLICY_QUERY = gql`
    query dependencyTrackLicensePolicy($org: ID!) {
        dependencyTrackLicensePolicy(org: $org) { ${POLICY_FIELDS} }
    }`

/** The longest license name the server takes. */
export const MAX_LICENSE_NAME_LENGTH = 255
/** The most entries it saves. */
export const MAX_LICENSE_ENTRIES = 2000

export const DISPOSITION_TEXT: Record<LicenseDisposition, string> = { ALLOWED: 'Allowed', DENIED: 'Denied' }
export const KIND_TEXT: Record<LicenseEntryKind, string> = { SPDX: 'SPDX id', NAME: 'Name' }
/** The rule for licenses that are not on the list, as a choice of the editor and as a statement. */
export const UNLISTED_CHOICE: Record<UnlistedLicenseHandling, string> = { IGNORE: 'Ignore them', FLAG: 'Report them as violations' }
export const UNLISTED_RULE: Record<UnlistedLicenseHandling, string> = {
    IGNORE: 'Licenses that are not on the list, and components without license information, are ignored.',
    FLAG: 'Licenses that are not on the list, and components without license information, are reported as violations.'
}

export const NO_POLICY_TEXT = 'No license policy. Dependency-Track reports license violations only for '
    + 'package rules of type LICENSE.'
export const IGNORE_HINT = 'Also ignores every component that has no license information.'
export const FLAG_HINT = 'Components without license information are reported too.'
export const ONE_VIOLATION_HINT = 'A component with a denied license is reported as one violation, not two.'
export const NAME_HINT = 'For a license without an SPDX id. Enter the name exactly as the violation shows it.'
export const DENIED_WINS_HINT = 'If a name and an SPDX entry mean the same license and one of them is denied, the license is denied.'
export const EXCEPTION_HINT = 'An entry for a license does not cover the same license with an exception, such as '
    + 'GPL-2.0-only WITH Classpath-exception-2.0.'
export const EXCEPTION_ADVICE = 'Add the whole expression as a name.'

const CONFIRM_REST = 'Releases can start to fail rules that read the number of license violations. Under \'Report them as violations\', '
    + 'components without license information are reported too.'

/** What the editor says to an organization whose instance others can use too. */
export const SHARED_EDITOR_HINT = 'This Dependency-Track is shared. The policy applies to every organization that uses it, and '
    + 'administrators of other organizations can change it too.'
/** Beside the state of the policy, for an organization that is assigned an instance and does not use it; null for one that does. */
export function notUsedHint (mode: DtrackRoutingMode): string | null {
    if (mode === 'INTERNAL') return null
    return 'This list applies when the organization uses the internal Dependency-Track. Until then '
        + (mode === 'EXTERNAL' ? 'its external Dependency-Track decides.' : 'nothing scans this organization.')
}
export const NOT_ASSIGNED_TEXT = 'This organization does not use an internal Dependency-Track.'
export const EDIT_UNASSIGNED_TITLE = 'Assign the instance to an organization, or set it to shared, first'

const MEMBER_REST = 'To accept a violation for a release, a branch, a component or the organization, use its analysis; to ignore '
    + 'packages by name, use the license violation ignore patterns under Package exclusions.'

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

/**
 * The state of the policy in words. A value this build has no text for is shown by its name.
 *
 * @param isShared whether several organizations can use the instance; false also when that is not known
 */
export function syncStateText (policy: LicensePolicy, isShared = false): string {
    if (policy.syncState === 'IN_EFFECT') return policy.appliedAt ? `In effect since ${formatTime(policy.appliedAt)}.` : 'In effect.'
    const text = SYNC_STATE_TEXT[policy.syncState] ?? policy.syncState
    // nothing waits for a policy that is not enforced
    return policy.status === 'ACTIVE' && NOT_APPLIED.includes(policy.syncState) ? `${text} ${waitText(isShared)}` : text
}

const NOT_APPLIED: LicensePolicySyncState[] = ['INSTANCE_NOT_READY', 'PENDING', 'FAILED']

/** What a license policy or a package rule that is not applied yet means for releases. */
export function waitText (isShared: boolean): string {
    return 'Until it is applied, packages scanned for the first time stay on Scan pending'
        + (isShared ? ' in all organizations on this instance.' : '.')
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

/** What a save changes that the page asks about first. */
export interface PolicyChange {
    /** it starts to report more violations, see needsConfirmation */
    isStricter: boolean
    /** how many licenses an import allows that are reported today */
    newlyAllowed: number
}

/**
 * The question before a save that starts to report more violations, or stops to report some because of an import.
 *
 * @param sharing how the instance is used; null when it is not known, and the text then speaks of every organization
 * @param isUsed whether the organization that saves uses the instance now
 */
export function confirmText (sharing: InternalDtrackSharing | null, isUsed: boolean, change: PolicyChange): string {
    const whose = sharing === 'EXCLUSIVE' ? 'the organization that uses' : 'every organization that uses'
    return joinParagraphs(`This changes the license violations of ${whose} this Dependency-Track.`
        + (change.isStricter ? ` ${CONFIRM_REST}` : '')
        + (isUsed ? '' : ' For this organization it takes effect when it uses the internal Dependency-Track.'),
    change.newlyAllowed > 0 && newlyAllowedText(change.newlyAllowed))
}

export function newlyAllowedText (n: number): string {
    return n === 1 ? '1 license that is reported today will be allowed.' : `${n} licenses that are reported today will be allowed.`
}

/** Who sets the policy, and what a member can do; the mode is known to administrators of the organization only. */
export function memberHint (sharing: InternalDtrackSharing | null | undefined): string {
    const who = sharing === 'EXCLUSIVE' ? 'this organization' : 'the organizations that use this Dependency-Track, or of this ReARM installation'
    return `The license policy is set by the administrators of ${who}. ${MEMBER_REST}`
}

export function lastChangedText (policy: LicensePolicy): string {
    return `Last changed ${formatTime(policy.lastUpdatedDate)}.`
}

/** What the list says, in one line; null when none is stored. */
export function policySummary (policy: LicensePolicyContent | null): string {
    if (!policy || isCleared(policy)) return 'License policy: none.'
    if (policy.status === 'INACTIVE') return 'License policy: not enforced.'
    const count = (d: LicenseDisposition) => policy.entries.filter(e => e.disposition === d).length
    const unlisted = policy.unlistedLicenses === 'FLAG' ? ', everything else is reported' : ''
    return `License policy: ${count('DENIED')} denied, ${count('ALLOWED')} allowed${unlisted}.`
}

/** An organization that leaves an instance leaves this behind: a stored policy that says nothing. */
function isCleared (policy: LicensePolicyContent): boolean {
    return policy.status === 'INACTIVE' && policy.unlistedLicenses === 'IGNORE' && !policy.entries.length
}

/** Whether a save makes Dependency-Track report more than the list alone says, so that the page asks first. */
export function needsConfirmation (stored: LicensePolicyContent | null, next: LicensePolicyContent): boolean {
    if (next.status !== 'ACTIVE') return false
    return stored?.status !== 'ACTIVE' || (next.unlistedLicenses === 'FLAG' && stored.unlistedLicenses !== 'FLAG')
}
