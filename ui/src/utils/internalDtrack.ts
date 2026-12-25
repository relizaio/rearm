import gql from 'graphql-tag'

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

/** The instance an organization is assigned to. The fields after mode are null unless assignment is ASSIGNED. */
export interface DependencyTrackInstance {
    assignment: DtrackOrgAssignmentState
    /** EXTERNAL while the organization has an external integration, whatever its assignment */
    mode: DtrackRoutingMode
    instanceName: string | null
    sharing: InternalDtrackSharing | null
    state: InternalDtrackState | null
    health: InternalDtrackHealth | null
}

export const DEPENDENCY_TRACK_INSTANCE_QUERY = gql`
    query dependencyTrackInstance($org: ID!) {
        dependencyTrackInstance(org: $org) { assignment mode instanceName sharing state health }
    }`

export const DEPENDENCY_TRACK_ASSIGNMENT_QUERY = gql`
    query dependencyTrackAssignment($org: ID!) {
        dependencyTrackInstance(org: $org) { assignment mode }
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

export const UNASSIGNED_BANNER_TEXT = 'This organization is not scanned for vulnerabilities and license violations. This ReARM '
    + 'installation runs its own Dependency-Track, and none is assigned to this organization. A global administrator can assign '
    + 'one in System Settings; an organization administrator can connect an external Dependency-Track on the Integrations page.'

/** Whether nobody scans the organization although the installation runs an internal Dependency-Track. */
export function isNotScanned (i: Pick<DependencyTrackInstance, 'assignment' | 'mode'> | null | undefined): boolean {
    return i?.assignment === 'UNASSIGNED' && i.mode === 'NONE'
}

/** Whether the user may ask for the instance of this organization: a global administrator, or an ADMIN of the whole organization. */
export function mayReadOrgInstance (myUser: any, org: string | undefined): boolean {
    if (!myUser || !org) return false
    if (myUser.isGlobalAdmin) return true
    return Object.values(myUser.permissions?.permissions ?? {})
        .some((p: any) => p?.scope === 'ORGANIZATION' && p.org === org && p.object === org && p.type === 'ADMIN')
}

const NOT_REMOVED = 'Projects on the external Dependency-Track are not removed.'

/**
 * What deleting the external integration does to the organization's scanning, for the delete confirmation. An
 * undefined status is one that could not be read: the text then says what may happen instead of leaving it out.
 *
 * @param assignment what is known of the organization's instance; undefined when it could not be read
 */
export function deleteDtrackText (status: DependencyTrackStatus | undefined, assignment?: DtrackOrgAssignmentState): string {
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
}

export interface InternalDtrackOrganization {
    uuid: string
    /** null when the organization no longer exists */
    name: string | null
    /** null for an organization without an assignment, as is origin */
    assignedAt: string | null
    origin: 'ADMINISTRATOR' | 'AUTOMATIC' | null
}

const INSTANCE_FIELDS = `
    name uri configPresence state stateSince health dtrackRelease failureReason failureFindings lastError attempts
    nextAttemptAt apiKeyPublicId bootstrappedAt lastVerifiedAt requestedAction reanalysisRequestedAt reanalysisDoneAt
    organizationCount sharing organizations { uuid name assignedAt origin }
`

export const INTERNAL_DTRACK_INSTANCES_QUERY = gql`
    query internalDependencyTrackInstances {
        internalDependencyTrackInstances { ${INSTANCE_FIELDS} }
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
        internalDtrackUnassignedOrganizations { uuid name assignedAt origin }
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

export function isReanalysisPending (i: InternalDtrackInstance): boolean {
    return !!i.reanalysisRequestedAt && (!i.reanalysisDoneAt || Date.parse(i.reanalysisDoneAt) < Date.parse(i.reanalysisRequestedAt))
}

/** Whether ReARM still works on the instance, so that the page reads it again. One that left the configuration is not worked on. */
export function isInstanceSettling (i: InternalDtrackInstance): boolean {
    return i.configPresence === 'CONFIGURED' && (i.state !== 'READY' || i.requestedAction !== 'NONE' || isReanalysisPending(i))
}
