import gql from 'graphql-tag'
import { joinParagraphs } from './confirmation'
import { formatTime } from './licensePolicy'
import { exclusionsAtMoveText, type PackageExclusions } from './packageExclusions'

// The internal Dependency-Track of an installation: how one organization is routed to it (any member), the instance it
// is assigned to (its administrators) and the state and the organizations of each instance (global administrators), with
// the fixed texts the pages show.

export type DtrackRoutingMode = 'NONE' | 'EXTERNAL' | 'INTERNAL'
export type DtrackRoutingState = 'READY' | 'NOT_READY' | 'REFUSED'

export interface DependencyTrackStatus {
    mode: DtrackRoutingMode
    /** null when mode is NONE */
    state: DtrackRoutingState | null
    /** the internal instance that serves, or would serve, the organization; null when none is configured for it */
    internalState: DtrackRoutingState | null
    version: string | null
    /** INTERNAL only */
    dtrackRelease: string | null
}

export const DEPENDENCY_TRACK_STATUS_QUERY = gql`
    query dependencyTrackStatus($org: ID!) {
        dependencyTrackStatus(org: $org) { mode state internalState version dtrackRelease }
    }`

export type InternalDtrackSharing = 'EXCLUSIVE' | 'SHARED'
export type DtrackOrgAssignmentState = 'NO_INTERNAL_INSTANCE' | 'AUTOMATIC_PENDING' | 'UNASSIGNED' | 'ASSIGNED'

/** The instance an organization is assigned to. The fields after mode are null unless assignment is ASSIGNED, the last one excepted. */
export interface DependencyTrackInstance {
    assignment: DtrackOrgAssignmentState
    /** EXTERNAL while the organization has an external integration, whatever its assignment */
    mode: DtrackRoutingMode
    instanceName: string | null
    sharing: InternalDtrackSharing | null
    state: InternalDtrackState | null
    health: InternalDtrackHealth | null
    /**
     * Since when an organization that had a Dependency-Track of its own has not chosen the internal one: until it does, no
     * instance scans it, assigned or not. null for every other; undefined where it was not asked for or the backend does not
     * have it.
     */
    internalNotUsedSince?: string | null
}

export const DEPENDENCY_TRACK_INSTANCE_QUERY = gql`
    query dependencyTrackInstance($org: ID!) {
        dependencyTrackInstance(org: $org) { assignment mode instanceName sharing state health }
    }`

export const DEPENDENCY_TRACK_ASSIGNMENT_QUERY = gql`
    query dependencyTrackAssignment($org: ID!) {
        dependencyTrackInstance(org: $org) {
            assignment mode
            internalNotUsedSince #additive-field
        }
    }`

export type DtrackMoveLicenseListState = 'NO_LIST' | 'INACTIVE' | 'NOT_IN_EFFECT' | 'IN_EFFECT'

/** What an organization meets that chooses the internal Dependency-Track. The last two are null when no instance is assigned. */
export interface DependencyTrackMoveCheck {
    canUseInternal: boolean
    targetHasData: boolean | null
    licenseList: DtrackMoveLicenseListState | null
}

export const DEPENDENCY_TRACK_MOVE_CHECK_QUERY = gql`
    query dependencyTrackMoveCheck($org: ID!) {
        dependencyTrackMoveCheck(org: $org) { canUseInternal targetHasData licenseList }
    }`

export const USE_INTERNAL_DEPENDENCY_TRACK = gql`
    mutation useInternalDependencyTrack($org: ID!) {
        useInternalDependencyTrack(org: $org)
    }`

export const REQUEST_DEPENDENCY_TRACK_REANALYSIS = gql`
    mutation requestDependencyTrackReanalysis($org: ID!) {
        requestDependencyTrackReanalysis(org: $org)
    }`

export const REANALYZE_TITLE = 'Ask Dependency-Track to check this organization\'s components again'

/** The state of the organization's instance, for its administrators: without the reason of a refusal. */
export function orgInstanceStateText (state: InternalDtrackState | null): string {
    switch (state) {
    case 'READY': return 'Ready'
    case 'QUARANTINED': return 'Refused. Ask an administrator of this ReARM installation.'
    default: return 'Being set up'
    }
}

/** The button by which an organization starts to use the instance it is assigned to. */
export const USE_INTERNAL = 'Use the internal Dependency-Track'

type Assignment = Pick<DependencyTrackInstance, 'assignment' | 'mode' | 'internalNotUsedSince'>

/** Whether the organization has to choose the internal Dependency-Track before one scans it. Never on a backend without that choice. */
export function waitsForChoice (i: Assignment): boolean {
    return !!i.internalNotUsedSince || (i.internalNotUsedSince !== undefined && i.assignment === 'ASSIGNED' && i.mode === 'NONE')
}

const NOT_SCANNED = 'This organization is not scanned for vulnerabilities and license violations.'

/** What the banner says of an organization that nobody scans although the installation runs an internal Dependency-Track; null for any other. */
export function notScannedText (i: Assignment | null | undefined): string | null {
    if (i?.mode !== 'NONE') return null
    if (i.assignment === 'ASSIGNED' && waitsForChoice(i)) {
        return `${NOT_SCANNED} An internal Dependency-Track is assigned to it and it does not use it. An organization administrator can `
            + 'switch to it, or connect an external Dependency-Track, on the Integrations page.'
    }
    if (i.assignment !== 'UNASSIGNED') return null
    const isChoiceNext = waitsForChoice(i)
    return `${NOT_SCANNED} This ReARM installation runs its own Dependency-Track, and none is assigned to this organization. A global `
        + 'administrator can assign one in System Settings'
        + (isChoiceNext ? `. After that, an organization administrator presses "${USE_INTERNAL}" on the Integrations page to start scanning. An `
            : '; an ')
        + 'organization administrator can connect an external Dependency-Track on the Integrations page.'
}

/** Whether the user may ask for the instance of this organization: a global administrator, or an ADMIN of the whole organization. */
export function mayReadOrgInstance (myUser: any, org: string | undefined): boolean {
    if (!myUser || !org) return false
    if (myUser.isGlobalAdmin) return true
    return Object.values(myUser.permissions?.permissions ?? {})
        .some((p: any) => p?.scope === 'ORGANIZATION' && p.org === org && p.object === org && p.type === 'ADMIN')
}

const NOT_REMOVED = 'Projects on the external Dependency-Track are not removed.'
const NOTE_THE_ADDRESS = 'Note the address first, and keep the API key: ReARM does not show it again, and you need both to go back.'
const FINDINGS_STAY = 'Findings stored so far stay and are no longer updated. Release rules, approvals and exported vulnerability reports go '
    + 'on using them, and new vulnerabilities are not found.'
const ONLY_AFTER = `the organization is scanned there only after "${USE_INTERNAL}" is pressed on this page.`

/**
 * What deleting the external integration does to the organization's scanning, for the delete confirmation: it stops, and
 * nothing starts by itself.
 *
 * @param check undefined when it could not be read, as status and assignment
 */
export function deleteDtrackText (status: DependencyTrackStatus | undefined, assignment: DtrackOrgAssignmentState | undefined,
    check: DependencyTrackMoveCheck | 'UNSUPPORTED' | undefined): string {
    if (check === 'UNSUPPORTED') return deleteAndMoveText(status, assignment)
    if (status && check && (assignment === 'UNASSIGNED' || assignment === 'AUTOMATIC_PENDING')) {
        return joinParagraphs(
            'Deleting this integration stops scanning. This ReARM installation runs its own Dependency-Track, and none is assigned to this '
                + 'organization. ' + (assignment === 'UNASSIGNED' ? `If one is assigned to it later, ${ONLY_AFTER}`
                : `This installation may assign its own Dependency-Track to this organization by itself; ${ONLY_AFTER}`),
            FINDINGS_STAY, NOTE_THE_ADDRESS)
    }
    return joinParagraphs('Deleting this integration stops scanning for this organization.', `${FINDINGS_STAY} ${NOT_REMOVED}`, NOTE_THE_ADDRESS,
        status && check?.canUseInternal && `To scan on the internal Dependency-Track of this installation instead, cancel and use "${USE_INTERNAL}".`)
}

/** The same for a backend where the delete takes the organization to the internal Dependency-Track, if there is one. */
function deleteAndMoveText (status: DependencyTrackStatus | undefined, assignment?: DtrackOrgAssignmentState): string {
    if (!status) {
        return 'This will remove the integration configuration. ReARM could not check whether this installation runs an '
            + 'internal Dependency-Track. If it does, this organization will then use it and its SBOM data will be uploaded there.'
    }
    if (assignment === 'UNASSIGNED') {
        return 'Deleting this integration stops scanning. This ReARM installation runs its own Dependency-Track, and none is '
            + 'assigned to this organization.'
    }
    switch (status.internalState) {
    case 'READY':
        return 'Deleting this integration does not stop scanning. This organization will then use the internal '
            + 'Dependency-Track that ReARM manages for this installation, and its SBOM data will be uploaded there. ' + NOT_REMOVED
    case 'NOT_READY':
        return 'Deleting this integration stops scanning for now. This installation runs an internal Dependency-Track '
            + 'that is not ready; when it is, this organization will use it and its SBOM data will be uploaded there. ' + NOT_REMOVED
    default:
        return 'This will remove the integration configuration.'
    }
}

/** Under an external integration, for an organization that can choose the internal instance; and what a backend without that choice does. */
export const INTERNAL_AVAILABLE_TEXT = 'This installation also runs an internal Dependency-Track. This organization does not use it while this '
    + `integration is set, and deleting the integration does not switch to it: use "${USE_INTERNAL}".`
export const INTERNAL_FOLLOWS_TEXT = 'This installation also runs an internal Dependency-Track. It is used when no external integration is set.'
/** The same without an integration. */
export const INTERNAL_NOT_USED_TEXT = 'An internal Dependency-Track is assigned to this organization and it does not use it. Nothing scans this organization.'
export const CHOICE_GONE_TEXT = 'This organization already uses the internal Dependency-Track, or none is assigned to it any more. Nothing was changed.'

/** In the form of an external Dependency-Track, for an organization that uses the internal one. */
export const LEAVE_INTERNAL_TEXT = 'This takes the organization off the internal Dependency-Track. All packages are uploaded again to the '
    + 'Dependency-Track at this address. ReARM then shows what that one finds: if it is new or still loading its data, findings can be missing '
    + 'until it has them. The key is not checked here; if it is wrong, scans fail, and you delete the integration and enter it again.'

/** What leaves the installation once an internal Dependency-Track scans an organization. */
export const ASKS_REGISTRIES_TEXT = 'The internal Dependency-Track asks public package registries about your packages by name and, if a Trivy server '
    + 'is configured, sends it the package list.'

/**
 * The confirmation before an organization uses the internal Dependency-Track.
 *
 * @param isExternal whether it has an external integration, which is removed in the same step
 * @param packageRules whether this edition has package rules
 * @param exclusions the package exclusions of the organization; undefined when they could not be read
 */
export function useInternalText (isExternal: boolean, check: DependencyTrackMoveCheck, packageRules: boolean, exclusions?: PackageExclusions): string {
    return joinParagraphs(
        'This organization will use the internal Dependency-Track.' + (isExternal
            ? ' The connection to your own Dependency-Track is removed in the same step: ReARM forgets its address and key. '
                + `${NOTE_THE_ADDRESS} Its projects and ReARM's API key stay in your Dependency-Track until you delete them there.`
            : ''),
        'ReARM uploads all its packages there and then shows what that one finds. Findings will differ. Until a package has been scanned there, '
            + 'its releases show the earlier findings, and new releases can wait for their scan; on an installation with several organizations, '
            + 'scans of the others wait until this organization\'s packages are uploaded.',
        'For every release whose findings change, shipped and old ones included, the release\'s rules are evaluated again: a rule can reject a '
            + 'release, lock it, start a build, publish or send an email, and most of these are not taken back. Every vulnerability that is new '
            + 'to this organization sends one notification to each subscription that matches. This can be many at once, also for findings you '
            + 'had suppressed in your Dependency-Track: ReARM never saw those suppressions and lists the findings again.',
        'The policies of your Dependency-Track do not move. License violations will come from the license list of the internal Dependency-Track'
            + (packageRules ? ', and its package rules apply' : '') + '; other policies no longer report. Assessments made under a distribution\'s '
            + 'id no longer apply, and assessments made under a CVE id can close findings that are open today.',
        'To go back, enter the address and key of your Dependency-Track again while it still runs: its findings return, and what rules did and '
            + 'what was sent stays.',
        check.targetHasData === false && 'The internal Dependency-Track has not loaded its vulnerability data yet. You can switch now. Until the '
            + 'data is loaded, packages ReARM already knows keep the vulnerabilities they have today, no new vulnerability is found for them, and '
            + 'a release with a package that was never scanned waits. If the data does not load, this stays so; a global administrator sees the '
            + 'cause under System Settings.',
        licenseListText(check.licenseList, packageRules),
        `${ASKS_REGISTRIES_TEXT} Patterns for private packages set in your own Dependency-Track are not carried over. ${exclusionsAtMoveText(exclusions)}`.trim())
}

function licenseListText (state: DtrackMoveLicenseListState | null, packageRules: boolean): string {
    switch (state) {
    case 'NO_LIST':
    case 'INACTIVE':
        return 'No license list is in effect on the internal Dependency-Track. After the move '
            + (packageRules ? 'license violations are reported only by package rules with the violation type License' : 'no license violation is reported')
            + ', also for packages you add later. Save and enforce a list first.'
    case 'NOT_IN_EFFECT':
        return 'A license list is saved on the internal Dependency-Track and is not in effect yet. Wait until it is.'
    default: return ''
    }
}

export type InternalDtrackConfigPresence = 'CONFIGURED' | 'ABSENT'
export type InternalDtrackState = 'PENDING' | 'PASSWORD_STAGED' | 'PASSWORD_SET' | 'FRESH_VERIFIED' | 'READY' | 'QUARANTINED'
export type InternalDtrackHealth = 'UNKNOWN' | 'REACHABLE' | 'UNREACHABLE'
export type InternalDtrackRequestedAction = 'NONE' | 'RETRY' | 'RESET'

export interface InternalDtrackInstance {
    name: string
    uri: string | null
    configPresence: InternalDtrackConfigPresence
    state: InternalDtrackState
    stateSince: string
    health: InternalDtrackHealth
    dtrackRelease: string | null
    failureReason: string | null
    failureFindings: string[] | null
    lastError: string | null
    attempts: number
    nextAttemptAt: string | null
    apiKeyPublicId: string | null
    bootstrappedAt: string | null
    lastVerifiedAt: string | null
    requestedAction: InternalDtrackRequestedAction
    reanalysisRequestedAt: string | null
    reanalysisDoneAt: string | null
    /** those it serves now; organizations has every one that is assigned */
    organizationCount: number
    sharing: InternalDtrackSharing
    organizations: InternalDtrackOrganization[]
    /**
     * Whose package exclusions are, or can still be, on the instance, also after that organization left it; null for nobody's,
     * undefined from a backend without package exclusions.
     */
    packageExclusionsOrganization?: string | null
}

export interface InternalDtrackOrganization {
    uuid: string
    /** null when the organization no longer exists */
    name: string | null
    /** null for an organization without an assignment, as is origin */
    assignedAt: string | null
    origin: 'ADMINISTRATOR' | 'AUTOMATIC' | null
    /** as in DependencyTrackInstance; null also below an instance that is not configured any more */
    internalNotUsedSince?: string | null
}

const INSTANCE_FIELDS = `
    name uri configPresence state stateSince health dtrackRelease failureReason failureFindings lastError attempts
    nextAttemptAt apiKeyPublicId bootstrappedAt lastVerifiedAt requestedAction reanalysisRequestedAt reanalysisDoneAt
    organizationCount sharing organizations { uuid name assignedAt origin }
`

export const INTERNAL_DTRACK_INSTANCES_QUERY = gql`
    query internalDependencyTrackInstances {
        internalDependencyTrackInstances {
            ${INSTANCE_FIELDS}
            organizations { internalNotUsedSince } #additive-field
            packageExclusionsOrganization #additive-field
        }
    }`

export type InternalDtrackScanProfileAlertKind = 'SETTINGS_INVALID' | 'GITHUB_TOKEN_MISSING' | 'TRIVY_TOKEN_REFUSED'
    | 'TRIVY_UNREACHABLE' | 'TRIVY_UNEXPECTED_RESPONSE' | 'PASS_FAILING' | 'DOWNLOAD_FAILED' | 'DOWNLOAD_LATE'
    | 'IDENTIFY_LATE' | 'NEWER_VERSION'

/** One thing that is wrong now with the scanning of an instance. The fields after kind are null where they do not apply. */
export interface InternalDtrackScanProfileAlert {
    kind: InternalDtrackScanProfileAlertKind
    since: string | null
    problem: string | null
    step: string | null
    error: string | null
    httpStatus: number | null
    source: string | null
    /** point/name */
    extension: string | null
    configKey: string | null
    /** the time budget is the reason then, and not error */
    timeBudgetUsedUp: boolean | null
    tokenSent: boolean | null
}

/**
 * A query of its own, and scanProfileAlerts is not in INSTANCE_FIELDS: a backend that does not have the field yet would
 * otherwise refuse the list of the instances and the actions on them.
 */
export const INTERNAL_DTRACK_SCAN_ALERTS_QUERY = gql`
    query internalDtrackScanProfileAlerts {
        internalDependencyTrackInstances {
            name
            scanProfileAlerts { kind since problem step error httpStatus source extension configKey timeBudgetUsedUp tokenSent }
        }
    }`

export const DEPENDENCY_TRACK_SCAN_ALERT_KINDS_QUERY = gql`
    query dependencyTrackScanProfileAlertKinds($org: ID!) {
        dependencyTrackScanProfileAlertKinds(org: $org)
    }`

export const REQUEST_INTERNAL_DTRACK_ACTION = gql`
    mutation requestInternalDtrackAction($name: String!, $action: InternalDtrackRequestedAction!) {
        requestInternalDtrackAction(name: $name, action: $action) { ${INSTANCE_FIELDS} }
    }`

export const REQUEST_INTERNAL_DTRACK_REANALYSIS = gql`
    mutation requestInternalDtrackReanalysis($name: String!) {
        requestInternalDtrackReanalysis(name: $name) { ${INSTANCE_FIELDS} }
    }`

export const INTERNAL_DTRACK_UNASSIGNED_QUERY = gql`
    query internalDtrackUnassignedOrganizations {
        internalDtrackUnassignedOrganizations {
            uuid name assignedAt origin
            internalNotUsedSince #additive-field
        }
    }`

export const ASSIGN_INTERNAL_DTRACK_INSTANCE = gql`
    mutation assignInternalDtrackInstance($name: String!, $org: ID!) {
        assignInternalDtrackInstance(name: $name, org: $org) { name }
    }`

export const UNASSIGN_INTERNAL_DTRACK_ORGANIZATION = gql`
    mutation unassignInternalDtrackOrganization($org: ID!) {
        unassignInternalDtrackOrganization(org: $org)
    }`

export const SET_INTERNAL_DTRACK_INSTANCE_SHARING = gql`
    mutation setInternalDtrackInstanceSharing($name: String!, $sharing: InternalDtrackSharing!) {
        setInternalDtrackInstanceSharing(name: $name, sharing: $sharing) { name }
    }`

const FAILURE_REASON_TEXT: Record<string, string> = {
    NOT_FRESH_NO_CREDENTIALS: 'The instance did not accept the initial administrator account and ReARM holds no credentials for it.',
    CREDENTIALS_REJECTED: 'The instance no longer accepts the credentials ReARM created.',
    FRESHNESS_CHECK_FAILED: 'The instance was not empty when ReARM first connected:',
    CREDENTIALS_UNREADABLE: 'The stored credentials cannot be decrypted.'
}

const FINDING_TEXT: Record<string, string> = {
    EXTRA_USER: 'a user other than the initial administrator exists',
    IDENTITY_MAPPING_PRESENT: 'an identity provider or group mapping exists',
    EXTRA_TEAM: 'a team other than the default ones exists',
    API_KEY_PRESENT: 'an API key exists',
    SERVICE_ACCOUNT_PRESENT: 'a service account exists',
    SECRET_PRESENT: 'a secret is stored',
    NOTIFICATION_RULE_PRESENT: 'a notification rule exists',
    POLICY_PRESENT: 'a policy exists',
    VULN_POLICY_PRESENT: 'a vulnerability policy exists',
    REPOSITORY_CHANGED: 'the package repositories differ from a new installation\'s',
    PROJECT_PRESENT: 'a project exists',
    INTEGRATION_ENABLED: 'an outbound integration is enabled',
    BADGE_ENABLED: 'public badges are enabled',
    ACL_ENABLED: 'portfolio access control is enabled',
    ANALYZER_ENABLED: 'an analyzer other than the internal one is enabled',
    CHECK_UNAVAILABLE: 'a part of the instance could not be checked'
}

export const QUARANTINE_INSTRUCTION = 'Reset the instance as described in the deployment guide (this deletes its database), then press Reset.'

export const RESET_WARNING = 'ReARM forgets its credentials for this instance and bootstraps it again. Unless the instance\'s '
    + 'database was deleted first, the instance will be refused.'

/** A value this build has no text for is shown by its name. */
export function failureReasonText (reason: string | null): string {
    return reason ? FAILURE_REASON_TEXT[reason] ?? reason : ''
}

export function findingText (finding: string): string {
    return FINDING_TEXT[finding] ?? finding
}

export const SCAN_ALERTS_LOAD_ERROR = 'Could not load the alerts.'

const CORRECT_AND_RESTART = 'Correct it and restart the backend.'
const RESTART_IF_THERE = 'If it is there now, restart the backend.'
const TOKEN_RULE = 'is too long, or has a space or a character that is not printable ASCII'
const TRIVY_LEFT_AS_IS = 'The instance keeps the Trivy configuration it had (none, if it had none); an instance set up or rebuilt '
    + 'meanwhile has no Trivy. ReARM does not check meanwhile whether that Trivy server answers; findings from Trivy may be '
    + 'missing for components analyzed meanwhile.'

const SETTING_PROBLEM: Record<string, { words: string, toDo: string, isTrivy: boolean }> = {
    TRIVY_SECRET_UNREADABLE: { words: 'the Secret named for Trivy was not there, or had no URL, when the backend started',
        toDo: RESTART_IF_THERE, isTrivy: true },
    TRIVY_TOKEN_WITHOUT_URL: { words: 'a Trivy token is configured without a Trivy URL', toDo: CORRECT_AND_RESTART, isTrivy: true },
    TRIVY_URL_INVALID: { words: 'the Trivy URL is not an http or https URL with a host and without a user name, a query or a fragment',
        toDo: CORRECT_AND_RESTART, isTrivy: true },
    TRIVY_TOKEN_INVALID: { words: `the Trivy token ${TOKEN_RULE}`, toDo: CORRECT_AND_RESTART, isTrivy: true },
    GITHUB_SECRET_UNREADABLE: { words: 'the Secret named for the GitHub token was not there, or had no token, when the backend started',
        toDo: RESTART_IF_THERE, isTrivy: false },
    GITHUB_TOKEN_INVALID: { words: `the GitHub token ${TOKEN_RULE}`, toDo: CORRECT_AND_RESTART, isTrivy: false }
}

const STEP_TEXT: Record<string, string> = {
    PATTERN_READ: 'reading the package exclusions on the instance',
    PATTERN_WRITE: 'writing the package exclusions to the instance',
    IDENTIFY_READ: 'reading whether the stored packages are marked by the package exclusions',
    IDENTIFY_START: 'having the stored packages marked by the package exclusions',
    SECRET: 'storing a token in Dependency-Track',
    EXTENSION_LIST: 'reading the list of extensions',
    CONFIG_SCHEMA: 'reading what an extension can be configured with',
    CONFIG_READ: 'reading the configuration of an extension',
    CONFIG_WRITE: 'writing the configuration of an extension',
    SECRET_REMOVAL: 'removing a token that is not configured',
    MIRROR_READ: 'reading the state of a vulnerability data download',
    MIRROR_START: 'starting a vulnerability data download'
}

const ERROR_TEXT: Record<string, string> = {
    UNREACHABLE: 'no answer from the instance',
    UNSUPPORTED_VERSION: 'the version of the instance is not supported',
    UNEXPECTED_RESPONSE: 'unexpected answer from the instance'
}

/** For an alert that also comes on an instance that has its data, where nothing waits. */
const WAITS_IF_NOT_LOADED = 'If this instance has not loaded all its data yet, packages scanned for the first time stay on Scan pending '
    + 'until it has.'

const SOURCE_NAME: Record<string, string> = { nvd: 'NVD', osv: 'OSV', github: 'GitHub' }

function settingsInvalidText (problem: string | null): string {
    const known = problem ? SETTING_PROBLEM[problem] : undefined
    const words = known?.words ?? problem
    return `A deployment setting of the internal Dependency-Track is not in effect${words ? ': ' + words : ''}. `
        + (known?.toDo ?? CORRECT_AND_RESTART) + (known?.isTrivy ? ' ' + TRIVY_LEFT_AS_IS : '')
}

function passFailingText (a: InternalDtrackScanProfileAlert): string {
    const details = [
        a.step && (STEP_TEXT[a.step] ?? a.step),
        a.timeBudgetUsedUp ? 'the instance answered too slowly' : a.error && (ERROR_TEXT[a.error] ?? a.error),
        a.httpStatus != null && `HTTP ${a.httpStatus}`,
        a.extension && `extension ${a.extension}`,
        a.configKey && `configuration key ${a.configKey}`
    ].filter(Boolean).join(', ')
    return `The scanning configuration cannot be applied or checked${details ? ': ' + details : ''}. Details are in the backend log. `
        + WAITS_IF_NOT_LOADED
}

function downloadFailedText (source: string | null): string {
    const from = source ? ` from ${SOURCE_NAME[source] ?? source}` : ''
    return `The last download of vulnerability data${from} failed. Until the first complete download ReARM tries again every hour; after `
        + `that Dependency-Track tries again daily. Until a download succeeds, vulnerability data${from} is missing or out of date. `
        + WAITS_IF_NOT_LOADED + (source === 'github' ? ' Check the GitHub token.' : '')
}

/** What is wrong and what to do about it, for a global administrator. A kind this build has no text for is shown by its name. */
export function scanAlertText (a: InternalDtrackScanProfileAlert): string {
    switch (a.kind) {
    case 'SETTINGS_INVALID': return settingsInvalidText(a.problem)
    case 'GITHUB_TOKEN_MISSING':
        return 'No GitHub token is configured: GitHub advisories are read through OSV only, which misses some.'
    case 'TRIVY_TOKEN_REFUSED':
        return a.tokenSent
            ? 'The Trivy server refuses the configured token: analyses run without Trivy until the server accepts it. If the token is '
                + 'wrong, correct it and restart the backend.'
            : 'The Trivy server refuses the request, and no token arrived from the deployment configuration: analyses run without '
                + 'Trivy. Check the Secret and its token key, then restart the backend.'
    case 'TRIVY_UNREACHABLE': return 'The backend cannot reach the configured Trivy server.'
    case 'TRIVY_UNEXPECTED_RESPONSE':
        return `The configured Trivy URL does not answer like a Trivy server${a.httpStatus != null ? ` (HTTP ${a.httpStatus})` : ''}.`
    case 'PASS_FAILING': return passFailingText(a)
    case 'DOWNLOAD_FAILED': return downloadFailedText(a.source)
    case 'DOWNLOAD_LATE':
        return 'Vulnerability data is not complete two hours after the configuration was applied. Findings can be incomplete; known '
            + 'findings are kept meanwhile. Packages scanned for the first time stay on Scan pending until it is complete. Check that the '
            + 'instance can reach the sources; the upgrade note says what else helps.'
    case 'IDENTIFY_LATE':
        return `Dependency-Track has not marked its stored packages by the package exclusions${a.since ? `, waiting since ${formatTime(a.since)}` : ''}. Of the `
            + 'packages uploaded earlier, newly listed ones are still sent to Trivy, and ones taken off the list are still not checked by Trivy. '
            + 'ReARM keeps trying. Details are in the backend log.'
    case 'NEWER_VERSION':
        return 'The instance was configured by a newer ReARM version; this version does not check it. Until that version runs again, uploads of '
            + 'organizations whose package exclusions are not on the instance wait, and their SBOM checks are refused.'
    default: return a.kind
    }
}

const CONTACT = ' Contact the administrator of this ReARM installation.'
const ORG_TRIVY_TEXT = 'The Trivy server does not pass ReARM\'s check; findings from Trivy may be missing.' + CONTACT
const ORG_DOWNLOAD_TEXT = `Vulnerability data is missing or out of date; findings can be incomplete. ${WAITS_IF_NOT_LOADED}${CONTACT}`

/** For an administrator of an organization. NEWER_VERSION is not here: nothing is wrong with the configuration then. */
const ORG_SCAN_ALERT_TEXT: Partial<Record<InternalDtrackScanProfileAlertKind, string>> = {
    SETTINGS_INVALID: 'A part of the scanning configuration of your Dependency-Track instance is not in effect; some findings may be '
        + 'missing.' + CONTACT,
    GITHUB_TOKEN_MISSING: 'GitHub advisories are read in part only.' + CONTACT,
    TRIVY_TOKEN_REFUSED: ORG_TRIVY_TEXT,
    TRIVY_UNREACHABLE: ORG_TRIVY_TEXT,
    TRIVY_UNEXPECTED_RESPONSE: ORG_TRIVY_TEXT,
    PASS_FAILING: 'ReARM cannot check or apply the scanning configuration of your Dependency-Track instance at the moment. '
        + WAITS_IF_NOT_LOADED + CONTACT,
    DOWNLOAD_FAILED: ORG_DOWNLOAD_TEXT,
    DOWNLOAD_LATE: ORG_DOWNLOAD_TEXT,
    IDENTIFY_LATE: 'Marking the packages uploaded earlier by your package exclusions does not succeed: newly listed ones are still sent to Trivy, '
        + 'and ones taken off the list are still not checked by Trivy.' + CONTACT
}

/** What the administrators of an organization read: each sentence once, under the first kind that has it. */
export function orgScanAlerts (kinds: InternalDtrackScanProfileAlertKind[]): { kind: InternalDtrackScanProfileAlertKind, text: string }[] {
    const shown: { kind: InternalDtrackScanProfileAlertKind, text: string }[] = []
    for (const kind of kinds) {
        const text = ORG_SCAN_ALERT_TEXT[kind]
        if (text && !shown.some(s => s.text === text)) shown.push({ kind, text })
    }
    return shown
}

export function isReanalysisPending (i: InternalDtrackInstance): boolean {
    return !!i.reanalysisRequestedAt && (!i.reanalysisDoneAt || Date.parse(i.reanalysisDoneAt) < Date.parse(i.reanalysisRequestedAt))
}

/** Whether ReARM still works on the instance, so that the page reads it again. One that left the configuration is not worked on. */
export function isInstanceSettling (i: InternalDtrackInstance): boolean {
    return i.configPresence === 'CONFIGURED' && (i.state !== 'READY' || i.requestedAction !== 'NONE' || isReanalysisPending(i))
}
