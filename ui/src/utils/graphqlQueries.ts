import gql from 'graphql-tag'
import { withoutAdditiveFields, BOM_SCAN_FIELD_MARKER } from './graphqlDriftFallback'

// TPF-127 (TPF-125 part 2): the fan-out's not-scannable marker on a BOM artifact. One line, tagged
// #additive-field, so a server without the field (a CE mirror before its sync) is served the same
// document with this line stripped (withoutAdditiveFields and artifactScanStateLatch, both in graphqlDriftFallback.ts). RULE
// (changelogQueryTexts.ts): a tagged selection is self-contained on its one line.
export const ARTIFACT_NOT_SCANNABLE_LINE = `notScannable { reason at components root terminal unmatchable } #additive-field`
// TPF-127: the same six fields beside MULTI_RELEASE_GQL_DATA in the three list documents (GraphQL merges
// this artifactDetails selection with the fragment's own), so the instance documents that embed the
// fragment never select the field.
export const ARTIFACT_NOT_SCANNABLE_LIST_LINE = `artifactDetails { metrics { notScannable { reason at components root terminal unmatchable } } } #additive-field`

// Why the scan of an SBOM is incomplete, so that a list gives a release the same name as its page. In the lists only: the
// release documents get the reasons with a request of their own (incompleteScan.ts).
export const ARTIFACT_SCAN_INCOMPLETE_LINE = `scanIncomplete { reason at components } #additive-field`
export const ARTIFACT_SCAN_INCOMPLETE_LIST_LINE = `artifactDetails { metrics { scanIncomplete { reason at components } } } #additive-field`

// TPF-127 (round 4): what getReleaseScanStatus reads on a child row of the product release page: the
// child's whole scan-input set (own artifacts, its source code entry's, its variants' outbound
// deliverables': what ArtifactGatherService gathers), the list-row artifact shape plus the marker, on
// three tagged lines. A release-level state is derived from the whole set only (D17). A server without
// the field is served the product document without these lines and the child rows read as today; the
// same reads the page performs on "load artifacts", bounded by the product's children.
export const CHILD_SCAN_INPUT_ARTIFACT_FIELDS = `uuid type componentUuid enrichmentStatus metrics { dependencyTrackFullUri dependencyTrackProject scanState dtrackSubmissionFailed firstScanned notScannable { reason at components root terminal unmatchable } }`
export const CHILD_RELEASE_SCAN_INPUTS_LINE = `artifactDetails { ${CHILD_SCAN_INPUT_ARTIFACT_FIELDS} } #additive-field`
export const CHILD_RELEASE_SCE_SCAN_INPUTS_LINE = `sourceCodeEntryDetails { uuid artifactDetails { ${CHILD_SCAN_INPUT_ARTIFACT_FIELDS} } } #additive-field`
export const CHILD_RELEASE_DELIVERABLE_SCAN_INPUTS_LINE = `variantDetails { uuid outboundDeliverableDetails { uuid artifactDetails { ${CHILD_SCAN_INPUT_ARTIFACT_FIELDS} } } } #additive-field`
// TPF-133: the server's BOM scan tally of a release (DependencyTrackMetrics.bomScan), the statement
// releaseBomScanState reads first, on the documents whose rows hold a partial artifact set (the lists)
// and on the product page's child rows. Its own marker tier, #additive-field:bomScan: a server that has
// the artifact marker but not yet the tally is served the document without this line and keeps the
// marker (withoutAdditiveFields(doc, BOM_SCAN_FIELD_MARKER), releaseBomScanLatch); the core strip removes
// every tier, because every tier's marker starts with #additive-field. RULE as above: one self-contained
// line. The list field is reasons, the served name (not the longer name of the record component behind it).
export const RELEASE_BOM_SCAN_LINE = `bomScan { state scannableBoms notScannableBoms reasons } #additive-field:bomScan`
export const RELEASE_BOM_SCAN_LIST_LINE = `metrics { bomScan { state scannableBoms notScannableBoms reasons } } #additive-field:bomScan`

// How many components of an SBOM, a release or a product Dependency-Track is not sent, or not in full. A tier of its own, newer
// than all the others: a server without it is sent the document without this line and keeps what it has (newestTierFirst).
export const COMPONENTS_NOT_SCANNED_LINE = `componentsNotScanned { notScanned partlyLookedUp } #additive-field:componentsNotScanned`
export const COMPONENTS_NOT_SCANNED_LIST_LINE = `metrics { componentsNotScanned { notScanned partlyLookedUp } } #additive-field:componentsNotScanned`

const MULTI_RELEASE_GQL_DATA = `
    createdDate
    org
    artifacts
    artifactDetails {
        uuid
        displayIdentifier
        digestRecords{
            algo
            digest
            scope
        }
        type
        tags {
            key
            value
            removable
        }
        enrichmentStatus
        metrics {
            dependencyTrackFullUri
            dependencyTrackProject
            scanState
            dtrackSubmissionFailed
            firstScanned
        }
    }
    status
    lifecycle
    uuid
    version
    marketingVersion
    sourceCodeEntry
    sourceCodeEntryDetails {
        uuid
        commit
        commitMessage
        commitAuthor
        commitEmail
        dateActual
        vcsRepository {
            uri
        }
        vcsBranch
        vcsTag
        agent
        agentSession
        signature {
            state
            format
            signedByOwnerType
            signedByOwnerUuid
            keyFingerprint
            verifiedAt
        }
        recognized
        attestation {
            state
            actorType
            actor
            actorName
            claimedAt
            detail
            claims {
                uuid
                verdict
                actorType
                actor
                actorName
                note
                createdDate
            }
        }
    }
    branch
    branchDetails {
        uuid
        name
    }
    componentDetails {
        uuid
        name
        type
        kind
        nature
        resourceGroup
    }
    ticketDetails {
        uuid
        identifier
        status
        org
        summary
        content
        doneInRelease
        dateDone
        uri
    }
    tags {
        key
        value
        removable
    }
    parentReleases {
        release
    }
    metrics {
        dtrackFetchStatus
        lastScanned
        firstScanned
        critical
        high
        medium
        low
        unassigned
        policyViolationsSecurityTotal
        policyViolationsLicenseTotal
        policyViolationsOperationalTotal
    }
`

// Slim fragment for the branch-view release list (store.fetchReleases). Only
// the fields the BranchView table + scan-status util actually read — no SCE
// block, events, tickets, branch/component details, or artifact digests/tags.
// Metrics totals come from the backend's light view; the detail modal
// re-fetches the full release on open.
const BRANCH_RELEASE_LIST_GQL_DATA = `
    uuid
    branch
    version
    marketingVersion
    createdDate
    lifecycle
    tags {
        key
        value
        removable
    }
    metrics {
        dtrackFetchStatus
        lastScanned
        firstScanned
        critical
        high
        medium
        low
        unassigned
        policyViolationsSecurityTotal
        policyViolationsLicenseTotal
        policyViolationsOperationalTotal
        ${RELEASE_BOM_SCAN_LINE}
        ${COMPONENTS_NOT_SCANNED_LINE}
    }
    artifactDetails {
        enrichmentStatus
        metrics {
            dtrackSubmissionFailed
            dependencyTrackFullUri
            dependencyTrackProject
            scanState
            ${ARTIFACT_SCAN_INCOMPLETE_LINE}
            firstScanned
        }
    }
    componentDetails {
        type
    }
`

// Slim fragment for child releases rendered by ReleaseEl in the product
// release view (store.fetchReleasesByOrgUuids). Only the fields ReleaseEl
// reads — no metrics, tags, tickets, branch details, marketing version, or
// commit-author/signature detail. The "open release" action re-fetches the
// full release on demand.
const CHILD_RELEASE_GQL_DATA = `
    uuid
    version
    status
    org
    sourceCodeEntry
    componentDetails {
        uuid
        name
        type
    }
    sourceCodeEntryDetails {
        commit
        vcsBranch
        vcsRepository {
            uri
        }
    }
    artifactDetails {
        uuid
        displayIdentifier
        digestRecords {
            digest
        }
    }
    parentReleases {
        release
    }
`

// Instance selection sets. The backend resolves DeployedRelease.releaseDetails,
// InstanceProductMapPlan.*Details, deploymentFailures and deploymentHealth as
// per-field resolvers, so the cost of an instance query is driven by what the
// document asks for. The shallow deployed-release rows below are cheap (they
// live on the instance record) and are what updateInstance sends back, so
// every instance document keeps them; only releaseDetails -- one release
// lookup plus its artifacts / source-code-entry / component fan-out per row --
// is split out so InstanceView can defer it to the tab that renders it.
const DEPLOYED_RELEASE_SHALLOW_GQL_DATA = `
        timeSent
        release
        deliverable
        namespace
        properties
        state
        partOf
        replicas {
            id
            state
        }
        isInError
`
const TARGET_RELEASE_SHALLOW_GQL_DATA = `
        timeSent
        release
        deliverable
        namespace
        properties
`
// Everything on Instance before the two release lists ...
const INSTANCE_HEAD_GQL_DATA = `
    uuid
    name
    instanceType
    namespace
    instances
    uri
    org
    properties {
        uuid
        type
        value
        namespace
        product
        productDetails {
            name
        }
        property {
            name
            dataType
            defaultValue
        }
    }
`
// ... and everything after them. Both instance shapes below are composed
// from these so the only difference between them is the release lists.
const INSTANCE_TAIL_GQL_DATA = `
    unmatchedReleases {
        image
        digestRecords {
            algo
            digest
            scope
        }
        namespace
        pod
        lastSeen
        state
        replicas {
            id
            state
        }
    }
    deploymentFailures {
        uuid
        namespace
        deploymentName
        phase
        failureClass
        message
        detail
        senderId
        firstSeen
        lastSeen
        occurrenceCount
    }
    deploymentHealth
    agentData
    lastSeen
    senders {
        senderId
        lastSeen
        lastSeenSource
    }
    environment
    productPlans {
        featureSet
        featureSetDetails {
            name
            componentDetails {
                uuid
                name
            }
            dependencies {
                uuid
                status
                branch
                release
                componentDetails {
                    name
                }
            }
        }
        type
        namespace
        targetRelease
        targetReleaseDetails {
            version
            parentReleases {
                release
                releaseDetails {
                    uuid
                    version
                    componentDetails {
                        uuid
                        name
                    }
                }
            }
        }
        identifier
        configuration
        alertsEnabled
    }
    productActuals {
        featureSet
        featureSetDetails {
            name
            componentDetails {
                uuid
                name
            }
        }
        matchedRelease
        matchedReleaseDetails {
            version
            parentReleases {
                release
                releaseDetails {
                    uuid
                    version
                    componentDetails {
                        uuid
                        name
                    }
                }
            }
        }
        namespace
        identifier
        notMatchingSince
    }
    notes
    status
    spawnType
`
// The Actual and Plan findings totals of an instance or cluster, drawn in the
// instance page header. Totals only: the finding lists of a document are read
// when the user opens them, not with the instance. `state` decides what the
// header draws (NOT_COMPUTED is not the same as nothing found).
export const INSTANCE_METRICS_TOTALS_GQL_DATA = `
            lastScanned
            critical
            high
            medium
            low
            unassigned
            kevCount
            policyViolationsSecurityTotal
            policyViolationsLicenseTotal
            policyViolationsOperationalTotal
`
const INSTANCE_METRICS_SUMMARY_GQL_DATA = `
    metricsActual {
        state
        revision
        totals {
            ${INSTANCE_METRICS_TOTALS_GQL_DATA}
        }
    }
    metricsPlan {
        state
        revision
        totals {
            ${INSTANCE_METRICS_TOTALS_GQL_DATA}
        }
    }
`
// Slim shape: shallow release rows only, plus the header totals. What InstanceView loads first.
// group is the server's mark of each deployed row (the groups of the Deployed tab). It belongs to
// a row and changes with the plan, so it is read here, with the rows, and not with the release
// details the view caches by release; the shared shallow fragment stays without it.
const INSTANCE_CORE_GQL_DATA = `
    ${INSTANCE_HEAD_GQL_DATA}
    releases {
        senders
        ${DEPLOYED_RELEASE_SHALLOW_GQL_DATA}
        group
    }
    targetReleases {
        ${TARGET_RELEASE_SHALLOW_GQL_DATA}
    }
    ${INSTANCE_METRICS_SUMMARY_GQL_DATA}
    ${INSTANCE_TAIL_GQL_DATA}
    # The senders of each deployed row and unmatched image (the Sender column of the Deployed tab)
    # are read here only, not in the shared shallow fragment or tail, so the full document stays as
    # it is. This second unmatchedReleases selection merges with the one of the tail (same field,
    # no arguments).
    unmatchedReleases {
        senders
    }
`
// Full shape: core plus resolved release details on both deployed-release
// lists. Used where a single round trip must return everything (revision
// comparison, legacy callers).
const INSTANCE_GQL_DATA = `
    ${INSTANCE_HEAD_GQL_DATA}
    releases {
        ${DEPLOYED_RELEASE_SHALLOW_GQL_DATA}
        releaseDetails {
            ${MULTI_RELEASE_GQL_DATA}
        }
    }
    targetReleases {
        ${TARGET_RELEASE_SHALLOW_GQL_DATA}
        releaseDetails {
            ${MULTI_RELEASE_GQL_DATA}
        }
    }
    ${INSTANCE_TAIL_GQL_DATA}
`

const MULTI_INSTANCE_GQL_DATA = `
    uuid
    uri
    name
    instanceType
    namespace
    instances
    org
    releases {
        isInError
    }
    environment
    productPlans {
        featureSet
        featureSetDetails {
            name
            componentDetails {
                uuid
                name
            }
            dependencies {
                uuid
                status
                branch
                release
            }
        }
        type
        namespace
        targetRelease
        targetReleaseDetails {
            version
        }
        alertsEnabled
    }
    productActuals {
        featureSet
        featureSetDetails {
            name
            componentDetails {
                uuid
                name
            }
        }
        matchedRelease
        matchedReleaseDetails {
            version
        }
        namespace
        notMatchingSince
    }
    notes
    status
    spawnType
`
const INSTANCE_GQL = gql`
query FetchInstance($instanceUuid: ID!, $revision:Int, $stateType: InstanceStateType) {
    instance(instanceUuid: $instanceUuid, revision:$revision, stateType:$stateType) {
        ${INSTANCE_GQL_DATA}
    }
}`

const INSTANCE_CORE_GQL = gql`
query FetchInstanceCore($instanceUuid: ID!, $revision:Int, $stateType: InstanceStateType) {
    instance(instanceUuid: $instanceUuid, revision:$revision, stateType:$stateType) {
        ${INSTANCE_CORE_GQL_DATA}
    }
}`

// Deferred halves of the instance view: release details for every release
// the instance tables show (deployed rows, individual target rows, and the
// Actual and Target cells of Product Releases), keyed by the release uuid.
// One fragment for all of them, so the view's one cache stays uniform
// whichever document filled an entry. It carries what the tables and the
// product-match tooltip read, plus the scan-state inputs the shared posture
// helpers (getReleaseScanStatus, renderVulnerabilityCells,
// renderViolationCells) read on a branch-list row: lifecycle, the metrics
// totals with the BOM scan tally, and the own artifacts' enrichment status
// and scan state with its reason. Totals only: no finding detail lists, and of the artifacts
// only these two; the findings dialog loads the details of one release on
// a click. branch is the branch uuid, for the triage dialogs. A server without
// them is served the document without their line (store.fetchInstanceReleaseDetails).
// InstanceView merges these onto the shallow rows it already holds.
const DEPLOYED_RELEASE_DETAILS_GQL_DATA = `
            uuid
            version
            lifecycle
            branch
            componentDetails {
                uuid
                name
                type
            }
            sourceCodeEntryDetails {
                uuid
                commit
                vcsRepository {
                    uri
                }
            }
            metrics {
                dtrackFetchStatus
                lastScanned
                firstScanned
                critical
                high
                medium
                low
                unassigned
                policyViolationsSecurityTotal
                policyViolationsLicenseTotal
                policyViolationsOperationalTotal
                bomScan { state scannableBoms notScannableBoms reasons }
                ${COMPONENTS_NOT_SCANNED_LINE}
            }
            artifactDetails {
                enrichmentStatus
                metrics { scanState scanIncomplete { reason at components } } #additive-field
            }
`
const INSTANCE_DEPLOYED_RELEASE_DETAILS_GQL = gql`
query FetchInstanceDeployedReleaseDetails($instanceUuid: ID!) {
    instance(instanceUuid: $instanceUuid, revision: -1) {
        uuid
        releases {
            release
            releaseDetails {
                ${DEPLOYED_RELEASE_DETAILS_GQL_DATA}
            }
        }
    }
}`

const INSTANCE_TARGET_RELEASE_DETAILS_GQL = gql`
query FetchInstanceTargetReleaseDetails($instanceUuid: ID!) {
    instance(instanceUuid: $instanceUuid, revision: -1) {
        uuid
        targetReleases {
            release
            releaseDetails {
                ${DEPLOYED_RELEASE_DETAILS_GQL_DATA}
            }
        }
    }
}`

// The releases of the Product Releases table: the target of each plan and
// the release matched for each actual. Its own deferred document rather than
// two more selections in the core one, because the core selection is also
// the answer of every instance save.
const INSTANCE_PRODUCT_RELEASE_DETAILS_GQL = gql`
query FetchInstanceProductReleaseDetails($instanceUuid: ID!) {
    instance(instanceUuid: $instanceUuid, revision: -1) {
        uuid
        productPlans {
            targetRelease
            targetReleaseDetails {
                ${DEPLOYED_RELEASE_DETAILS_GQL_DATA}
            }
        }
        productActuals {
            matchedRelease
            matchedReleaseDetails {
                ${DEPLOYED_RELEASE_DETAILS_GQL_DATA}
            }
        }
    }
}`

// DevOps dashboard: one org-wide read for the instance status widget. Kept
// separate from FetchInstances (the instances list) because deploymentHealth
// and deploymentFailures resolve per instance on the backend, and the list
// page has no use for them.
const INSTANCE_STATUS_GQL = gql`
query FetchInstanceStatus($orgUuid: ID!) {
    instancesOfOrganization(orgUuid: $orgUuid) {
        uuid
        uri
        name
        displayName
        instanceType
        environment
        releases {
            namespace
            isInError
        }
        productPlans {
            featureSet
            type
            namespace
            targetReleaseDetails {
                version
            }
            featureSetDetails {
                name
                componentDetails {
                    uuid
                    name
                }
            }
        }
        productActuals {
            featureSet
            namespace
            matchedRelease
            matchedReleaseDetails {
                version
            }
            notMatchingSince
        }
        deploymentHealth
        deploymentFailures {
            uuid
        }
    }
}`

const COMPONENTS_OF_PERSPECTIVE_GQL = gql`
query ComponentsOfPerspective($perspectiveUuid: ID!) {
    componentsOfPerspective(perspectiveUuid: $perspectiveUuid, kinds: [GENERIC, HELM]) {
        uuid
        name
        type
    }
}`

// TEA profiles (task TEA-2): the profile editor reads one view per scope, the org settings list
// every row and the discovery block.
const TEA_PROFILE_FIELDS_GQL = `
    uuid
    scope
    object
    mode
    followedPerspective
    publishing
    visibility
    rawArtifacts
    productComponents
    minimumLifecycle
    tei
    teiDomain
    profiles
    revision
    autoPublish #additive-field
    autoPublishState #additive-field
`

const TEA_RESOLVED_PROFILE_GQL = `
    status
    source
    sourceObject
    profile {
        ${TEA_PROFILE_FIELDS_GQL}
    }
    conflictingPerspectives {
        uuid
        name
        type
    }
`

const TEA_PROFILE_EDITOR_VIEW = gql`
query TeaProfileEditorView($org: ID!, $scope: TeaProfileScope!, $object: ID) {
    teaProfileEditorView(org: $org, scope: $scope, object: $object) {
        stored {
            ${TEA_PROFILE_FIELDS_GQL}
        }
        effective {
            ${TEA_RESOLVED_PROFILE_GQL}
        }
        parent {
            ${TEA_RESOLVED_PROFILE_GQL}
        }
        publishedReleases
        publishedVersions #additive-field
        supportInjection
    }
}`

const TEA_PROFILES_OF_ORG = gql`
query TeaProfilesOfOrg($org: ID!) {
    teaProfilesOfOrg(org: $org) {
        uuid
        scope
        object
        mode
        followedPerspective
        publishing
        visibility
    }
}`

const TEA_ORG_DISCOVERY = gql`
query TeaOrgDiscovery($org: ID!) {
    teaOrgDiscovery(org: $org) {
        org
        teaUuid
        apiBase
        wellKnownDocument
    }
}`

const TEA_ORG_SERVING_FIELDS = `
        org
        teaUuid
        apiBase
        wellKnownDocument
        assignedHost
        teaServing
        teaWellKnownHosting
        wellKnownUrl`

const TEA_ORG_SERVING = gql`
query TeaOrgServing($org: ID!) {
    teaOrgDiscovery(org: $org) {${TEA_ORG_SERVING_FIELDS}
    }
}`

const SET_TEA_ORG_SERVING = gql`
mutation SetTeaOrgServing($org: ID!, $teaServing: TeaServing!, $teaWellKnownHosting: TeaWellKnownHosting!) {
    setTeaOrgServing(org: $org, teaServing: $teaServing, teaWellKnownHosting: $teaWellKnownHosting) {${TEA_ORG_SERVING_FIELDS}
    }
}`

const TEA_HOST_ASSIGNMENT_FIELDS = `
        host
        org
        orgName
        isBaseuriHost
        inAllowList
        teaServing`

const TEA_HOST_ASSIGNMENTS = gql`
query TeaHostAssignments {
    teaHostAssignments {${TEA_HOST_ASSIGNMENT_FIELDS}
    }
}`

const ASSIGN_TEA_HOST = gql`
mutation AssignTeaHost($host: String!, $org: ID!) {
    assignTeaHost(host: $host, org: $org) {${TEA_HOST_ASSIGNMENT_FIELDS}
    }
}`

const UNASSIGN_TEA_HOST = gql`
mutation UnassignTeaHost($host: String!) {
    unassignTeaHost(host: $host)
}`

const ALL_ORGANIZATIONS = gql`
query AllOrganizations {
    allOrganizations {
        uuid
        name
    }
}`

const SAVE_TEA_PROFILE = gql`
mutation SaveTeaProfile($org: ID!, $scope: TeaProfileScope!, $object: ID, $profile: TeaProfileInput!) {
    saveTeaProfile(org: $org, scope: $scope, object: $object, profile: $profile) {
        ${TEA_PROFILE_FIELDS_GQL}
    }
}`

// Every field of TeaExposureChange; widened lists the other components a write makes PUBLIC (TEA-9).
const TEA_EXPOSURE_CHANGE_FIELDS_GQL = `
    before
    after
    path
    afterSource
    afterSourceObject
    publishedReleases
    widened {
        component
        name
        afterSource
        afterSourceObject
    }
    publishedVersions #additive-field
    autoPublishStarts #additive-field
    autoPublishStartsFor { component name afterSource afterSourceObject } #additive-field
`

const TEA_PROFILE_EXPOSURE_CHANGE = gql`
query TeaProfileExposureChange($org: ID!, $scope: TeaProfileScope!, $object: ID, $profile: TeaProfileInput) {
    teaProfileExposureChange(org: $org, scope: $scope, object: $object, profile: $profile) {
        ${TEA_EXPOSURE_CHANGE_FIELDS_GQL}
    }
}`

// What setPerspectivesOnComponent with exactly these perspectives would do to the component's
// effective visibility (TEA-9 round 2); the membership writes confirm on it.
const TEA_MEMBERSHIP_EXPOSURE_CHANGE = gql`
query TeaMembershipExposureChange($componentUuid: ID!, $perspectiveUuids: [ID!]!) {
    teaMembershipExposureChange(componentUuid: $componentUuid, perspectiveUuids: $perspectiveUuids) {
        ${TEA_EXPOSURE_CHANGE_FIELDS_GQL}
    }
}`

const TEA_COMPONENT_NAME = gql`
query TeaComponentName($componentUuid: ID!) {
    component(componentUuid: $componentUuid) {
        uuid
        name
        type
        status
    }
}`

// The members dialog's stored-perspectives read (TEA-16): the dry-run before an add asks about the
// stored list plus the one being added. Long-standing fields only, valid on CE and Pro.
const TEA_COMPONENT_PERSPECTIVES = gql`
query TeaComponentPerspectives($componentUuid: ID!) {
    component(componentUuid: $componentUuid) {
        uuid
        perspectiveDetails {
            uuid
            name
        }
    }
}`

const DELETE_TEA_PROFILE = gql`
mutation DeleteTeaProfile($org: ID!, $scope: TeaProfileScope!, $object: ID) {
    deleteTeaProfile(org: $org, scope: $scope, object: $object)
}`

// TEA publications (task TEA-5): the release page's view, and publish, re-publish and hide. A
// Pro-only schema surface like the profiles above (no CE backend sync): the release page sends
// them only where teaProfilesAvailable says the backend serves TEA, and Release.teaPublication is
// deliberately absent from the shared release fragments. teaProfileSchemaDrift.spec.ts pins both
// schemas.
const TEA_PUBLICATION_FIELDS_GQL = `
    uuid
    org
    release
    component
    componentType
    state
    latestVersion
    profile
    profileRevision
    profileSource
    profileSourceObject
    cascadeOf
    aggregateArtifact
    aggregateArtifacts {
        profileName
        artifact
    }
    tei
    firstPublishedDate
    lastPublishedDate
    lastHiddenDate
    lastPublishedBy
    exposure
    concealedBecause
    cascadeOfLabel
    publicUrl
`

const TEA_PUBLISHED_COLLECTION_FIELDS_GQL = `
    uuid
    version
    createdDate
    createdBy
    belongsTo
    updateReasonType
    updateReasonComment
    profileRevision
    documentSha256
    document
    entries {
        artifact
        teaUuid
        revision
        origin
        type
        name
        mediaType
        url
        checksums {
            algType
            algValue
        }
        signatureArtifact
        signatureRevision
        sbomProfileName
        sbomProfileUuid
        sbomProfileRevision
    }
`

const TEA_PUBLISH_RESULT_FIELDS_GQL = `
    publication {
        ${TEA_PUBLICATION_FIELDS_GQL}
    }
    collection {
        ${TEA_PUBLISHED_COLLECTION_FIELDS_GQL}
    }
    outcome
    artifacts {
        artifact
        status
        detail
    }
    children {
        release
        componentName
        version
        outcome
        refusal
        detail
        publication
    }
`

const RELEASE_TEA_PUBLICATION_VIEW = gql`
query ReleaseTeaPublicationView($release: ID!) {
    releaseTeaPublicationView(release: $release) {
        release
        kind
        canPublish
        refusal
        refusalMessage
        effectiveVisibility
        profileSource
        profileSourceObject
        apiBase
        publicUrl
        cascades
        cascadeChildren
        profileRevision
        publication {
            ${TEA_PUBLICATION_FIELDS_GQL}
        }
        collections {
            ${TEA_PUBLISHED_COLLECTION_FIELDS_GQL}
        }
        publishing
        profiles
    }
}`

// The direct component releases a product publish would leave behind (FDAW-39, FDAW-38's field
// resolver): read only when the publish or share dialog of a product that cascades needs the list.
const RELEASE_TEA_PUBLISH_CHILDREN = gql`
query ReleaseTeaPublishChildren($release: ID!) {
    releaseTeaPublicationView(release: $release) {
        release
        children {
            release
            componentName
            version
            outcome
            refusal
            detail
            ownRow
        }
    }
}`

// FDAW-80: the published revisions TEA answers 410 for. A document of its own, never a selection in the
// view document: a backend without TeaPublishPreview.withdrawn (CE before its catch-up) rejects it alone.
const RELEASE_TEA_WITHDRAWN = gql`
query ReleaseTeaWithdrawn($release: ID!) {
    releaseTeaPublicationView(release: $release) {
        release
        withdrawn {
            teaUuid
            revision
            reason
        }
    }
}`

const PUBLISH_RELEASE_ON_TEA = gql`
mutation PublishReleaseOnTea($release: ID!, $comment: String) {
    publishReleaseOnTea(release: $release, comment: $comment) {
        ${TEA_PUBLISH_RESULT_FIELDS_GQL}
    }
}`

const REPUBLISH_RELEASE_ON_TEA = gql`
mutation RepublishReleaseOnTea($release: ID!, $comment: String) {
    republishReleaseOnTea(release: $release, comment: $comment) {
        ${TEA_PUBLISH_RESULT_FIELDS_GQL}
    }
}`

// A publish of releases without an SBOM (task TPF-257): the list of releases the act would publish
// without an SBOM, read on the click, and the publish documents that carry the noSbom policy and
// select withoutAggregate on the result and on each child row. They live in documents of their own
// that ReleaseView sends only where teaNoSbomConfirmAvailable holds; the four documents above stay as
// they are for CE. The CE schema has these fields since the CE catch-up (FDAW-194); the UI keeps the
// earlier flow on CE until the gate is removed. teaProfileSchemaDrift.spec.ts pins both schemas.
const TEA_PUBLISH_NO_SBOM_RESULT_FIELDS_GQL = `
    ${TEA_PUBLISH_RESULT_FIELDS_GQL}
    withoutAggregate
    children {
        withoutAggregate
    }
`

const RELEASE_TEA_PUBLICATION_NO_SBOM = gql`
query ReleaseTeaPublicationNoSbom($release: ID!) {
    releaseTeaPublicationView(release: $release) {
        release
        withoutSbom {
            release
            componentName
            version
            profiles
        }
    }
}`

const PUBLISH_RELEASE_ON_TEA_NO_SBOM = gql`
mutation PublishReleaseOnTeaNoSbom($release: ID!, $comment: String, $noSbom: TeaNoSbomPolicy) {
    publishReleaseOnTea(release: $release, comment: $comment, noSbom: $noSbom) {
        ${TEA_PUBLISH_NO_SBOM_RESULT_FIELDS_GQL}
    }
}`

const REPUBLISH_RELEASE_ON_TEA_NO_SBOM = gql`
mutation RepublishReleaseOnTeaNoSbom($release: ID!, $comment: String, $noSbom: TeaNoSbomPolicy) {
    republishReleaseOnTea(release: $release, comment: $comment, noSbom: $noSbom) {
        ${TEA_PUBLISH_NO_SBOM_RESULT_FIELDS_GQL}
    }
}`

const HIDE_RELEASE_ON_TEA = gql`
mutation HideReleaseOnTea($release: ID!, $comment: String) {
    hideReleaseOnTea(release: $release, comment: $comment) {
        ${TEA_PUBLICATION_FIELDS_GQL}
    }
}`

// EXTERNAL API keys (task TEA-3): keys handed to a party outside the organization, which reach
// nothing but TEA. Pro only, like the TEA profile documents above: the CE schema has none of these
// fields or operations, so the External Keys pane reads them itself and the shared apiKeys
// document of OrgSettings never names keyId, holderName or teaOrg.
const EXTERNAL_API_KEYS = gql`
query ExternalApiKeys($orgUuid: ID!) {
    externalApiKeys(orgUuid: $orgUuid) {
        uuid
        keyId
        holderName
        teaOrg
        object
        type
        keyOrder
        createdDate
        accessDate
        notes
        status
        adminDisabled
        secrets { slot active createdDate lastUsedDate expiresDate }
        permissions { permissions { org scope object type functions } }
    }
}`

const CREATE_EXTERNAL_API_KEY = gql`
mutation CreateExternalApiKey($orgUuid: ID!, $holderName: String!, $notes: String) {
    createExternalApiKey(orgUuid: $orgUuid, holderName: $holderName, notes: $notes) {
        uuid
        keyId
        holderName
        teaOrg
    }
}`

const SET_API_KEY_HOLDER_NAME = gql`
mutation SetApiKeyHolderName($apiKeyUuid: ID!, $holderName: String!) {
    setApiKeyHolderName(apiKeyUuid: $apiKeyUuid, holderName: $holderName) {
        uuid
        holderName
    }
}`

// Org default view (Pro org setting). Deliberately its own tiny document:
// the boot-time organizations query must keep working on a backend that
// predates the field. Uses the organizations list (the single-organization
// query in the schema has no resolver and always returns null).
const ORG_DEFAULT_VIEW_GQL = gql`
query OrgDefaultView {
    organizations {
        uuid
        settings {
            defaultView
        }
    }
}`

// DevOps view on the component / product page: where is this thing deployed.
// Pro-only query; the page degrades to a note when the backend lacks it.
const DEPLOYED_TO_GQL = gql`
query DeployedTo($componentUuid: ID!) {
    deployedTo(componentUuid: $componentUuid) {
        instanceUuid
        instanceDisplayName
        namespace
        environment
        featureSetUuid
        featureSetName
        releaseUuid
        version
        matched
    }
}`

const INSTANCES_GQL = gql`
query FetchInstances($orgUuid: ID!) {
    instancesOfOrganization(orgUuid: $orgUuid) {
        ${MULTI_INSTANCE_GQL_DATA}
    }
}`

const ARTIFACT_DETAIL_DATA_SINGLE = `
    uuid
    displayIdentifier
    buildId
    buildUri
    version
    cicdMeta
    digestRecords{
        algo
        digest
        scope
    }
    type
    bomFormat
    serializationFormat
    specVersion
    importSummary {
        statementsTotal
        proposalsCreated
        proposalsAutoAccepted
        proposalsAutoRejected
        statementsUnmatched
        statementsErrored
        errorMessages
    }
    tags{
        key
        value
        removable
    }
    metrics {
        dependencyTrackFullUri
        dependencyTrackProject
        scanState
        lastScanned
        firstScanned
        dtrackSubmissionFailed
        dtrackSubmissionAttempts
        dtrackSubmissionFailureReason
        dtrackFetchStatus
        dtrackFetchFailureCount
        dtrackFetchFailureReason
        dtrackFetchSkipUntil
        critical
        high
        medium
        low
        unassigned
        policyViolationsSecurityTotal
        policyViolationsLicenseTotal
        policyViolationsOperationalTotal
    }
    downloadLinks{
        uri
        content
    }
    internalBom {
        id
        belongsTo
    }
    enrichmentStatus
    componentUuid
`
const RELEASE_COLLECTION_DATA = `
    uuid
    artifactComparison{
        changelog {
            added {
                purl
                version
            }
            removed {
                purl
                version
            }
        }
        comparedReleaseUuid
    }
    
`
// SBOM readiness score (SCORE-6): the scoring engine's report as a JSON string, or one error
// with extensions.code SBOM_SCORE_ERROR and extensions.reason. Queries, always sent no-cache.
// The release one takes exactly the export's shaping arguments, so it scores what Export gives.
const RELEASE_SBOM_SCORE_GQL = gql`
query releaseSbomScore($release: ID!, $tldOnly: Boolean, $ignoreDev: Boolean, $structure: BomStructureType,
    $belongsTo: ArtifactBelongsToEnum, $excludeCoverageTypes: [ArtifactCoverageType],
    $includeSupportMetadata: Boolean, $includeInternalMetadata: Boolean, $excludeFileComponents: Boolean,
    $profiles: [String!]!) {
    releaseSbomScore(release: $release, tldOnly: $tldOnly, ignoreDev: $ignoreDev, structure: $structure,
        belongsTo: $belongsTo, excludeCoverageTypes: $excludeCoverageTypes,
        includeSupportMetadata: $includeSupportMetadata, includeInternalMetadata: $includeInternalMetadata,
        excludeFileComponents: $excludeFileComponents, profiles: $profiles)
}`

// FDAW-280 3.7: the release score with "Include components classified Dev", sent only when the
// switch is on (releaseScoreUsesDevSwitch), so a server without the argument still scores the
// switch-off form with the query above.
const RELEASE_SBOM_SCORE_WITH_DEV_GQL = gql`
query releaseSbomScore($release: ID!, $tldOnly: Boolean, $ignoreDev: Boolean, $structure: BomStructureType,
    $belongsTo: ArtifactBelongsToEnum, $excludeCoverageTypes: [ArtifactCoverageType],
    $includeSupportMetadata: Boolean, $includeInternalMetadata: Boolean, $excludeFileComponents: Boolean,
    $includeDevClassifiedComponents: Boolean, $profiles: [String!]!) {
    releaseSbomScore(release: $release, tldOnly: $tldOnly, ignoreDev: $ignoreDev, structure: $structure,
        belongsTo: $belongsTo, excludeCoverageTypes: $excludeCoverageTypes,
        includeSupportMetadata: $includeSupportMetadata, includeInternalMetadata: $includeInternalMetadata,
        excludeFileComponents: $excludeFileComponents, includeDevClassifiedComponents: $includeDevClassifiedComponents,
        profiles: $profiles)
}`

const ARTIFACT_SBOM_SCORE_GQL = gql`
query artifactSbomScore($artifact: ID!, $raw: Boolean, $version: Int, $profiles: [String!]!) {
    artifactSbomScore(artifact: $artifact, raw: $raw, version: $version, profiles: $profiles)
}`

const ARTIFACT_DETAIL_DATA = `
    uuid
    displayIdentifier
    createdDate
    buildId
    buildUri
    version
    cicdMeta
    digestRecords{
        algo
        digest
        scope
    }
    type
    bomFormat
    serializationFormat
    specVersion
    importSummary {
        statementsTotal
        proposalsCreated
        proposalsAutoAccepted
        proposalsAutoRejected
        statementsUnmatched
        statementsErrored
        errorMessages
    }
    tags{
        key
        value
        removable
    }
    metrics {
        dependencyTrackFullUri
        dependencyTrackProject
        scanState
        dtrackSubmissionFailed
        dtrackSubmissionAttempts
        dtrackSubmissionFailureReason
        dtrackFetchStatus
        dtrackFetchFailureCount
        dtrackFetchFailureReason
        dtrackFetchSkipUntil
        lastScanned
        firstScanned
        ${ARTIFACT_NOT_SCANNABLE_LINE}
        ${COMPONENTS_NOT_SCANNED_LINE}
        critical
        high
        medium
        low
        unassigned
        policyViolationsSecurityTotal
        policyViolationsLicenseTotal
        policyViolationsOperationalTotal
    }
    downloadLinks{
        uri
        content
    }
    internalBom {
        id
        belongsTo
    }
    enrichmentStatus
    componentUuid
    artifacts
    artifactDetails {
        ${ARTIFACT_DETAIL_DATA_SINGLE}
    }
`
const DELIVERABLE_DETAIL_DATA = `
    uuid
    name
    org
    displayIdentifier
    identifiers {
        idType
        idValue
    }
    branch
    type
    notes
    tags{
            key
            value
        }
    version
    publisher
    group
    supportedOs
    supportedCpuArchitectures
    softwareMetadata {
        buildId
        buildUri
        cicdMeta
        digestRecords {
            algo
            digest
        }
        dateFrom
        dateTo
        duration
        packageType
        downloadLinks {
            uri
            content
        }
    }
    artifacts
    artifactDetails {
        ${ARTIFACT_DETAIL_DATA}
    }
`

// eos / eol / fdaAssessmentNarrative: the DEVICE support window and the per-release FDA
// narrative override. Selected by BOTH release queries deliberately.
// fetchRelease switches to the full query once the artifacts tab has been visited, so a
// field present in only one of them reads as "not declared" from that point on -- which for
// these is a meaningful value, not an obvious absence, so the omission is invisible rather
// than loud. That exact bug shipped once on eos/eol: the editor saved correctly, the refetch
// read undefined, and the pickers blanked while the value sat safely in the database.
// releaseFragmentsSchemaDrift.spec.ts asserts the pairing for all three.
const singleReleaseDataNoParent = `
    eos
    eol
    fdaAssessmentNarrative
    createdDate
    org
    hardware
    document {
        specification
        path
        digest
        mediaType
        indexPath
        task
        session
        round
        elements { elements { id } }
        reviewItems {
            kind
            round
            verdict
            counts { passed failed skipped }
            reviewItems {
                id
                priority
                status
                title
                location { path line ref }
                resolvedBy
            }
        }
    }
    artifacts
    artifactDetails {
        ${ARTIFACT_DETAIL_DATA}
    }
    inboundDeliverables
    inboundDeliverableDetails{
        ${DELIVERABLE_DETAIL_DATA}
    }
    orgDetails {
        uuid
        name
    }
    status
    lifecycle
    uuid
    version
    marketingVersion
    notes
    endpoint
    sourceCodeEntry
    sourceCodeEntryDetails {
        uuid
        commit
        commitMessage
        commitAuthor
        commitEmail
        dateActual
        vcsRepository {
            uri
        }
        vcsBranch
        vcsTag
        agent
        agentSession
        artifacts
        artifactDetails {
            ${ARTIFACT_DETAIL_DATA}
        }
        signature {
            state
            format
            signedByOwnerType
            signedByOwnerUuid
            keyFingerprint
            verifiedAt
        }
        recognized
        attestation {
            state
            actorType
            actor
            actorName
            claimedAt
            detail
            claims {
                uuid
                verdict
                actorType
                actor
                actorName
                note
                createdDate
            }
        }
    }
    commitsDetails {
        uuid
        commit
        commitMessage
        commitAuthor
        commitEmail
        dateActual
        agent
        agentSession
        signature {
            state
            format
            signedByOwnerType
            signedByOwnerUuid
            keyFingerprint
            verifiedAt
        }
        recognized
        attestation {
            state
            actorType
            actor
            actorName
            claimedAt
            detail
            claims {
                uuid
                verdict
                actorType
                actor
                actorName
                note
                createdDate
            }
        }
    }
    pullRequests {
        uuid
        identity
        state
        title
        sourceBranchName
        targetBranchName
        endpoint
        mergedDate
        closedDate
    }
    branch
    branchDetails {
        uuid
        name
        vcs
    }
    componentDetails {
        uuid
        name
        type
        kind
        nature
        resourceGroup
        versionType
        identifiers {
            idType
            idValue
        }
        approvalPolicyDetails {
            uuid
            policyName
            approvalEntryDetails {
                uuid
                approvalName
                approvalRequirements {
                    allowedApprovalRoleIds
                    allowedApprovalRoleIdExpanded {
                        id
                        displayView
                    }
                }
            }
        }
    }
    tags {
        key
        value
        removable
    }
    approvedEnvironments
    approvalEvents {
        approvalEntry
        approvalEntryName
        approvalRoleId
        state
        date
        comment
        wu {
            createdType
            lastUpdatedBy
        }
    }
    updateEvents {
        rus
        rua
        oldValue
        newValue
        objectId
        message
        date
        wu {
            createdType
            lastUpdatedBy
        }
    }
    variantDetails {
        uuid
        type
        outboundDeliverableDetails {
            ${DELIVERABLE_DETAIL_DATA}
        }
    }
    metrics {
        dtrackFetchStatus
        lastScanned
        firstScanned
        critical
        high
        medium
        low
        unassigned
        policyViolationsSecurityTotal
        policyViolationsLicenseTotal
        policyViolationsOperationalTotal
        ${COMPONENTS_NOT_SCANNED_LINE}
    }
    identifiers {
        idType
        idValue
    }
    sidComponentName
    preferredBomIdentifier
    releaseCollection {
        ${RELEASE_COLLECTION_DATA}
    }
    intermediateFailedReleases {
        releaseUuid
        releaseVersion
        releaseLifecycle
        releaseCreatedDate
        commits {
            uuid
            commit
            commitMessage
            commitAuthor
            commitEmail
            dateActual
            agent
            agentSession
            signature {
                state
                format
                signedByOwnerType
                signedByOwnerUuid
                keyFingerprint
                verifiedAt
            }
            recognized
            attestation {
                state
                actorType
                actor
                actorName
                claimedAt
                detail
                claims {
                    uuid
                    verdict
                    actorType
                    actor
                    actorName
                    note
                    createdDate
                }
            }
        }
    }
    sbomReconcilePending
`

const singleReleaseDataParentLast = `
    ${singleReleaseDataNoParent}
    parentReleases {
        release
        releaseDetails {
            ${singleReleaseDataNoParent}
        }
    }
`

const singleReleaseDataParentRecursion = `
    ${singleReleaseDataNoParent}
    parentReleases {
        release
        releaseDetails {
            ${singleReleaseDataParentLast}        
        }
    }
`

// The release header's KEV count and read-time risk summary. Selected on the
// single release itself only, never on its parents or in list fragments: the
// summary loads the org's vulnerability records for every open finding of the
// release.
const RELEASE_RISK_SUMMARY_DATA = `
    metrics {
        kevCount
        riskSummary {
            maxCvss
            maxCvssType
            maxCvssVulnId
            maxEpss
            maxEpssVulnId
            cvssBands { critical high medium low none unscored }
            epssAtLeastTenPercent
            kevCount
            severityWeightedScore
            scoredFindings
            totalFindings
        }
    }
`

const SINGLE_RELEASE_GQL_DATA = `
    ${singleReleaseDataNoParent}
    ${RELEASE_RISK_SUMMARY_DATA}
    parentReleases {
        release
        releaseDetails {
            ${singleReleaseDataParentRecursion}
        }
    }
    previousRelease {
        uuid
        version
        lifecycle
        createdDate
    }
    nextRelease {
        uuid
        version
        lifecycle
        createdDate
    }
`

const SINGLE_RELEASE_GQL_DATA_LIGHT = `
    createdDate
    org
    orgDetails {
        uuid
        name
    }
    parentReleases {
        release
    }
    status
    lifecycle
    uuid
    version
    marketingVersion
    notes
    branch
    branchDetails {
        uuid
        name
    }
    componentDetails {
        uuid
        name
        type
        nature
        resourceGroup
    }
    tags {
        key
        value
        removable
    }
`

const COMPONENT_FULL_DATA = `
    uuid
    name
    org
    resourceGroup
    type
    # Read by the TEA tab: an archived component's TEA profile can only hide it (TEA-9).
    status
    # Read by ComponentView's lifecycle tag (TPF-101). The org lists read componentRefs, which never
    # carries it, so every document that writes a full record to the store selects it here: one
    # indexed statement per component (releases_component_version). CE declares it too.
    effectiveLifecycle
    # Read by ComponentView to decide whether the device support window panel applies (D7).
    # CE declares Component.deviceClass too, so this needs no CORE/FULL split -- unlike
    # medicalProfile.deviceSupportWindow, which CE does not declare and which therefore has
    # its own drift-guarded document in utils/componentDeviceWindow.ts.
    deviceClass
    kind
    agentBoard { uuid name taskPrefix readable }
    versionSchema
    marketingVersionSchema
    versionType
    featureBranchVersioning
    branchSuffixMode
    vcs
    repoPath
    vcsRepositoryDetails {
        uuid
        name
        uri
    }
    createdDate
    defaultConfig
    visibilitySetting
    approvalPolicy
    approvalPolicyDetails {
        approvalEntryDetails {
            uuid
            approvalName
        }
        globalInputEvents {
            uuid
            name
            celExpression
            outputEvents
            outputEventsOnFalse
            scope
            enabled
            preconditionCelExpression
        }
        globalOutputEvents {
            uuid
            name
            type
            toReleaseLifecycle
            integration
            users
            notificationMessage
            vcs
            eventType
            clientPayload
            schedule
            celClientPayload
            includeSuppressed
            snapshotApprovalEntry
            snapshotLifecycle
            approvedEnvironment
            checkName
            scope
            lockScope
            lockUnlockLevel
            lockAttestationRequirement
            lockReason
        }
    }
    outputTriggers {
        uuid
        name
        type
        toReleaseLifecycle
        integration
        users
        notificationMessage
        vcs
        eventType
        clientPayload
        schedule
        celClientPayload
        includeSuppressed
        snapshotApprovalEntry
        snapshotLifecycle
        approvedEnvironment
        checkName
        scope
        lockScope
        lockUnlockLevel
        lockAttestationRequirement
        lockReason
    }
    releaseInputTriggers {
        uuid
        name
        celExpression
        outputEvents
        outputEventsOnFalse
        scope
        enabled
        preconditionCelExpression
    }
    globalInputEventRefs {
        uuid
        disabled
        overrideOutputEventsLocally
        outputEventsOverride
    }
    identifiers {
        idType
        idValue
    }
    authentication {
        login
        password
        type
    }
    perspectiveDetails {
        uuid
        name
        type
        sidPurlOverride
        sidAuthoritySegments
    }
    sidPurlOverride
    sidAuthoritySegments
    isInternal
    contacts {
        name
        contact
    }
    team {
        uuid
        name
        email
    }
    approvers {
        uuid
        name
        email
    }
`

const BRANCH_GQL_DATA = `
    uuid
    name
    locks {
        uuid
        status
        reason
        origin
        effectiveLevel
        attestationRequirement
        droppedCauses
        causes {
            subjectType
            subjectUuid
            detail
        }
    }
    component
    componentDetails {
        uuid
        name
        type
        nature
        resourceGroup
        versionType
        identifiers { idType idValue }
    }
    status
    type
    vcs
    vcsBranch
    org
    versionSchema
    marketingVersionSchema
    metadata
    autoIntegrate
    findingAnalyticsParticipation
    createdDate
    dependencies {
        uuid
        status
        branch
        release
        componentDetails {
            name
        }
        branchDetails {
            name
        }
        releaseDetails {
            version
        }
        isFollowVersion
        autoIntegrateInclusion
    }
    dependencyPatterns {
        uuid
        pattern
        targetBranchName
        defaultStatus
        fallbackToBase
    }
    effectiveDependencies {
        component {
            uuid
            name
            type
            kind
        }
        branch {
            uuid
            name
        }
        status
        source
        releaseDetails {
            uuid
            version
        }
        isFollowVersion
        autoIntegrateInclusion
    }
    vcsRepositoryDetails {
        uuid
        name
        uri
        type
        createdType
    }
`

const SINGLE_RELEASE_GQL = gql`
query FetchRelease($releaseID: ID!, $orgID: ID) {
    release(releaseUuid: $releaseID, orgUuid: $orgID) {
        ${SINGLE_RELEASE_GQL_DATA}
    }
}`
const SINGLE_RELEASE_GQL_CORE = withoutAdditiveFields(SINGLE_RELEASE_GQL)

const SINGLE_RELEASE_GQL_LIGHT = gql`
query FetchRelease($releaseID: ID!, $orgID: ID) {
    release(releaseUuid: $releaseID, orgUuid: $orgID) {
        ${SINGLE_RELEASE_GQL_DATA_LIGHT}
    }
}`

const SINGLE_RELEASE_TYPE_DETECT_GQL = gql`
query FetchRelease($releaseID: ID!, $orgID: ID) {
    release(releaseUuid: $releaseID, orgUuid: $orgID) {
        uuid
        componentDetails {
            uuid
            type
        }
    }
}`

// Slim selection used by ReleaseView's lazy "Part of Products" tab.
// Stripped from the main SingleReleaseGql payload because the inProducts
// resolver walks every release that lists this one as a parent, which
// blows up page load for components that ship across many product releases.
//
// Field set mirrors what ComponentBranchesTable consumes after the
// (release → component → branch → releases) transform in
// ReleaseView.partOfProductsComponentRows — we group the flat inProducts
// list back into the 3-level shape the table renders.
const FETCH_RELEASE_IN_PRODUCTS_GQL = gql`
query FetchReleaseInProducts($releaseID: ID!, $orgID: ID) {
    release(releaseUuid: $releaseID, orgUuid: $orgID) {
        uuid
        inProducts {
            uuid
            version
            component
            createdDate
            lifecycle
            componentDetails {
                uuid
                name
                type
                versionSchema
            }
            branchDetails {
                uuid
                name
                status
                versionSchema
            }
            metrics {
                dtrackFetchStatus
                critical
                high
                medium
                low
                unassigned
                policyViolationsLicenseTotal
                policyViolationsSecurityTotal
                policyViolationsOperationalTotal
            }
        }
    }
}`

// eos / eol: the DEVICE support window. Selected here rather than fetched on demand because
// the release view seeds its editor from the loaded release, and an unselected field reads
// as "not declared" -- a meaningful value here, so the omission would be invisible rather
// than obviously broken. Must stay in step with singleReleaseDataNoParent -- the drift spec
// asserts it, because a comment was the only thing holding the pair together when eos/eol
// diverged.
const singleReleaseProductNoParent = `
    createdDate
    org
    eos
    eol
    fdaAssessmentNarrative
    artifacts
    artifactDetails {
        ${ARTIFACT_DETAIL_DATA}
    }
    inboundDeliverables
    orgDetails {
        uuid
        name
    }
    status
    lifecycle
    uuid
    version
    marketingVersion
    notes
    branch
    branchDetails {
        uuid
        name
    }
    componentDetails {
        uuid
        name
        type
        kind
        nature
        resourceGroup
        versionType
        identifiers {
            idType
            idValue
        }
        approvalPolicyDetails {
            uuid
            policyName
            approvalEntryDetails {
                uuid
                approvalName
                approvalRequirements {
                    allowedApprovalRoleIds
                    allowedApprovalRoleIdExpanded {
                        id
                        displayView
                    }
                }
            }
        }
    }
    tags {
        key
        value
        removable
    }
    approvedEnvironments
    approvalEvents {
        approvalEntry
        approvalEntryName
        approvalRoleId
        state
        date
        comment
        wu {
            createdType
            lastUpdatedBy
        }
    }
    updateEvents {
        rus
        rua
        oldValue
        newValue
        objectId
        message
        date
        wu {
            createdType
            lastUpdatedBy
        }
    }
    variantDetails {
        uuid
        type
    }
    metrics {
        dtrackFetchStatus
        lastScanned
        firstScanned
        critical
        high
        medium
        low
        unassigned
        policyViolationsSecurityTotal
        policyViolationsLicenseTotal
        policyViolationsOperationalTotal
        ${COMPONENTS_NOT_SCANNED_LINE}
    }
    identifiers {
        idType
        idValue
    }
    releaseCollection {
        ${RELEASE_COLLECTION_DATA}
    }
`

const SINGLE_RELEASE_PRODUCT_GQL_DATA = `
    ${singleReleaseProductNoParent}
    ${RELEASE_RISK_SUMMARY_DATA}
    parentReleases {
        release
        releaseDetails {
            uuid
            version
            lifecycle
            status
            createdDate
            org
            branch
            branchDetails {
                uuid
                name
            }
            componentDetails {
                uuid
                name
                type
                kind
            }
            metrics {
                dtrackFetchStatus
                lastScanned
                firstScanned
                critical
                high
                medium
                low
                unassigned
                policyViolationsSecurityTotal
                policyViolationsLicenseTotal
                policyViolationsOperationalTotal
                ${RELEASE_BOM_SCAN_LINE}
                ${COMPONENTS_NOT_SCANNED_LINE}
            }
            tags {
                key
                value
                removable
            }
            ${CHILD_RELEASE_SCAN_INPUTS_LINE}
            ${CHILD_RELEASE_SCE_SCAN_INPUTS_LINE}
            ${CHILD_RELEASE_DELIVERABLE_SCAN_INPUTS_LINE}
            parentReleases {
                release
                releaseDetails {
                    uuid
                    version
                    lifecycle
                    status
                    createdDate
                    org
                    branch
                    branchDetails {
                        uuid
                        name
                    }
                    componentDetails {
                        uuid
                        name
                        type
                        kind
                    }
                    metrics {
                        dtrackFetchStatus
                        lastScanned
                        firstScanned
                        critical
                        high
                        medium
                        low
                        unassigned
                        policyViolationsSecurityTotal
                        policyViolationsLicenseTotal
                        policyViolationsOperationalTotal
                        ${RELEASE_BOM_SCAN_LINE}
                        ${COMPONENTS_NOT_SCANNED_LINE}
                    }
                    tags {
                        key
                        value
                        removable
                    }
                    ${CHILD_RELEASE_SCAN_INPUTS_LINE}
                    ${CHILD_RELEASE_SCE_SCAN_INPUTS_LINE}
                    ${CHILD_RELEASE_DELIVERABLE_SCAN_INPUTS_LINE}
                }
            }
        }
    }
    previousRelease {
        uuid
        version
        lifecycle
        createdDate
    }
    nextRelease {
        uuid
        version
        lifecycle
        createdDate
    }
`

const SINGLE_RELEASE_PRODUCT_GQL = gql`
query FetchRelease($releaseID: ID!, $orgID: ID) {
    release(releaseUuid: $releaseID, orgUuid: $orgID) {
        ${SINGLE_RELEASE_PRODUCT_GQL_DATA}
    }
}`
const SINGLE_RELEASE_PRODUCT_GQL_CORE = withoutAdditiveFields(SINGLE_RELEASE_PRODUCT_GQL)
const SINGLE_RELEASE_PRODUCT_GQL_WITHOUT_BOM_SCAN = withoutAdditiveFields(SINGLE_RELEASE_PRODUCT_GQL, BOM_SCAN_FIELD_MARKER)

const BRANCHES_GQL = gql`
query FetchBranches($componentUuid: ID!) {
    branchesOfComponent(componentUuid: $componentUuid) {
        ${BRANCH_GQL_DATA}
    }
}`

const FEATURE_SETS_USING_COMPONENT_GQL = gql`
query FeatureSetsUsingComponent($componentUuid: ID!) {
    featureSetsUsingComponent(componentUuid: $componentUuid) {
        uuid
        name
        org
        type
        componentDetails { uuid name }
        dependencies { status branch autoIntegrateInclusion componentDetails { uuid } }
        dependencyPatterns { pattern defaultStatus targetBranchName fallbackToBase }
    }
}`

const FEATURE_SETS_USING_BRANCH_GQL = gql`
query FeatureSetsUsingBranch($branchUuid: ID!) {
    featureSetsUsingBranch(branchUuid: $branchUuid) {
        uuid
        name
        org
        type
        componentDetails { uuid name }
        dependencies { status branch autoIntegrateInclusion componentDetails { uuid } }
        dependencyPatterns { pattern defaultStatus targetBranchName fallbackToBase }
    }
}`

const BRANCH_GQL_MUTATE = gql`
mutation updateBranch($br: BranchInput!) {
    updateBranch(branch:$br) {
        ${BRANCH_GQL_DATA}
    }
}`

const COMPONENT_MUTATE = gql`
mutation updateComponent($component: UpdateComponentInput!) {
    updateComponent(component:$component) {
        ${COMPONENT_FULL_DATA}
    }
}`

const RELEASE_GQL_MUTATE = gql`
mutation updateRelease($rel: ReleaseInput!) {
    updateRelease(release:$rel) {
        ${SINGLE_RELEASE_GQL_DATA}
    }
}`
const RELEASE_GQL_MUTATE_CORE = withoutAdditiveFields(RELEASE_GQL_MUTATE)

const RELEASE_TAGS_META_GQL_MUTATE = gql`
mutation updateReleaseTagsMeta($rel: ReleaseInput!) {
    updateReleaseTagsMeta(release:$rel) {
        ${SINGLE_RELEASE_GQL_DATA}
    }
}`
const RELEASE_TAGS_META_GQL_MUTATE_CORE = withoutAdditiveFields(RELEASE_TAGS_META_GQL_MUTATE)

const UPDATE_ARTIFACT_TAGS_GQL_MUTATE = gql`
mutation updateArtifactTags($artifact: ID!, $tags: [TagRecordInput]!) {
    updateArtifactTags(artifact: $artifact, tags: $tags) {
        uuid
        tags {
            key
            value
            removable
        }
    }
}`

const APPROVE_RELEASE_GQL_MUTATE = gql`
mutation approveReleaseManual($release: ID!, $approvals: [ReleaseApprovalInput!]) {
    approveReleaseManual(release:$release, approvals: $approvals) {
        ${SINGLE_RELEASE_GQL_DATA}
    }
}`
const APPROVE_RELEASE_GQL_MUTATE_CORE = withoutAdditiveFields(APPROVE_RELEASE_GQL_MUTATE)

// Pro-only surface (like the notification inbox queries): the mutation and
// the approvalRequests field are absent from the OSS schema, so callers must
// gate on installationType !== 'OSS' — never fold approvalRequests into the
// shared release fragments above.
const REQUEST_RELEASE_APPROVALS_GQL_MUTATE = gql`
mutation requestReleaseApprovals($release: ID!, $approvalEntries: [ID!]) {
    requestReleaseApprovals(release: $release, approvalEntries: $approvalEntries) {
        uuid
        requestedBy
        approvalEntries
        requestedAt
        resolvedAt
    }
}`

const RELEASE_APPROVAL_REQUESTS_GQL = gql`
query releaseApprovalRequests($releaseID: ID!, $orgID: ID) {
    release(releaseUuid: $releaseID, orgUuid: $orgID) {
        uuid
        approvalRequests {
            uuid
            requestedBy
            approvalEntries
            requestedAt
            resolvedAt
        }
    }
}`

// TEA-4: the documents ReARM generated for a release (aggregated SBOMs, VDR snapshots). Its own query
// (not the shared release fragments) so a failure never blanks the release page; both editions serve
// Release.syntheticArtifactDetails. generatedArtifactsSchemaDrift.spec.ts pins both schemas.
// TPF-127: the generated-artifacts table renders no scan state (its Status column is a fixed tag) and
// this document is sent directly, without the latched fallback, on every edition, so the
// #additive-field line ARTIFACT_DETAIL_DATA carries is stripped here, at the definition: the document
// never selects notScannable, on no server, and needs no fallback.
const RELEASE_SYNTHETIC_ARTIFACTS_GQL = withoutAdditiveFields(gql`
query releaseSyntheticArtifacts($releaseID: ID!, $orgID: ID) {
    release(releaseUuid: $releaseID, orgUuid: $orgID) {
        uuid
        syntheticArtifactDetails {
            ${ARTIFACT_DETAIL_DATA}
        }
    }
}`)

const COMPONENT_SHORT_DATA = `
    uuid
    name
    org
    resourceGroup
    type
    versionSchema
    featureBranchVersioning
    vcs
    identifiers {
        idType
        idValue
    }
    effectiveLifecycle
`

// TPF-101 (TPF-74 child 2): the organization's component and product lists read light rows. A static
// document (the COMPONENTS_OF_PERSPECTIVE_GQL shape) so scripts/validate-graphql.mjs validates it and a
// spec can import it; the store's two list actions share it (fetchProducts sends no kinds, as today).
// The documents the lists send when a backend lacks the field stay inline in store.ts (their text is
// under documentsViewContract.spec.ts).
const COMPONENT_REFS_GQL = gql`
query ComponentRefs($orgUuid: ID!, $componentType: ComponentType!, $perspective: ID, $kinds: [ComponentKind]) {
    componentRefs(orgUuid: $orgUuid, componentType: $componentType, perspective: $perspective, kinds: $kinds) {
        uuid
        name
        type
        status
        org
        vcs
    }
}`

const MARKETING_RELEASE_GQL_DATA = `
    uuid
    version
    status
    org
    orgDetails {
        uuid
        name
    }
    component
    componentDetails {
        uuid
        name
        type
    }
    notes
    tags {
        key
        value
    }
    lifecycle
    integrateType
    integrateBranch
    integrateBranchDetails {
        name
    }
    devReleasePointer
    devReleaseDetails {
        version
        metrics {
            dtrackFetchStatus
            lastScanned
            firstScanned
            critical
            high
            medium
            low
            unassigned
            policyViolationsSecurityTotal
            policyViolationsLicenseTotal
            policyViolationsOperationalTotal
        }
    }
    createdDate
    events {
        release
        releaseDetails {
            version
            marketingVersion
            createdDate
            status
        }
        lifecycle
        date
        wu {
            createdType
            lastUpdatedBy
        }
    }
`

const USER_GQL_DATA = `
    uuid
    name
    email
    allEmails {
        email
	    isPrimary
	    isVerified
	    isAcceptMarketing
    }
    organizations
    systemSealed
    githubId
    oauthId
    installationType
    defaultDashboard
    permissions {
        permissions {
            org
            scope
            object
            type
            meta
            approvals
            functions
        }
    }
    publicSshKeys {
        uuid
        name
    }
    policiesAccepted
    isGlobalAdmin
    isLicenseValid
`

const ENVIRONMENT_TYPES_GQL = gql`
query EnvironmentTypes($orgUuid: ID!) {
    environmentTypes(orgUuid: $orgUuid, includeBuiltIn: true)
}`

const RELEASES_BY_DATE_RANGE_GQL = gql`
query releasesByDateRange($org: ID!, $startDate: DateTime!, $endDate: DateTime!, $limit: Int, $componentType: ComponentType, $componentKinds: [ComponentKind]) {
    releasesByDateRange(org: $org, startDate: $startDate, endDate: $endDate, limit: $limit, componentType: $componentType, componentKinds: $componentKinds) {
        ${MULTI_RELEASE_GQL_DATA}
        ${ARTIFACT_NOT_SCANNABLE_LIST_LINE}
        ${ARTIFACT_SCAN_INCOMPLETE_LIST_LINE}
        ${RELEASE_BOM_SCAN_LIST_LINE}
        ${COMPONENTS_NOT_SCANNED_LIST_LINE}
    }
}`
const RELEASES_BY_DATE_RANGE_GQL_CORE = withoutAdditiveFields(RELEASES_BY_DATE_RANGE_GQL)
const RELEASES_BY_DATE_RANGE_GQL_WITHOUT_BOM_SCAN = withoutAdditiveFields(RELEASES_BY_DATE_RANGE_GQL, BOM_SCAN_FIELD_MARKER)

// Most recent releases of a component across all its branches, for the
// component page's Latest tab. branchDetails is widened beyond the shared
// fragment so the row can show the branch type without a store lookup.
const LATEST_RELEASES_OF_COMPONENT_GQL = gql`
query latestReleasesOfComponent($componentUuid: ID!, $limit: Int) {
    latestReleasesOfComponent(componentUuid: $componentUuid, limit: $limit) {
        ${MULTI_RELEASE_GQL_DATA}
        ${ARTIFACT_NOT_SCANNABLE_LIST_LINE}
        ${ARTIFACT_SCAN_INCOMPLETE_LIST_LINE}
        ${RELEASE_BOM_SCAN_LIST_LINE}
        ${COMPONENTS_NOT_SCANNED_LIST_LINE}
        branchDetails {
            uuid
            name
            type
            status
        }
    }
}`
const LATEST_RELEASES_OF_COMPONENT_GQL_CORE = withoutAdditiveFields(LATEST_RELEASES_OF_COMPONENT_GQL)
const LATEST_RELEASES_OF_COMPONENT_GQL_WITHOUT_BOM_SCAN = withoutAdditiveFields(LATEST_RELEASES_OF_COMPONENT_GQL, BOM_SCAN_FIELD_MARKER)
// The Underlying Artifacts tab of a product release: the artifacts of the releases the product pins
// and of the releases those pin, with the artifact fields the release page shows, and nothing else of
// those releases (the full release document resolves every release's collection, commits and approvals).
const UNDERLYING_ARTIFACTS_RELEASE_DATA = `
    uuid
    version
    componentDetails {
        uuid
        name
        type
        kind
    }
    artifactDetails {
        ${ARTIFACT_DETAIL_DATA}
    }
    sourceCodeEntry
    sourceCodeEntryDetails {
        uuid
        artifactDetails {
            ${ARTIFACT_DETAIL_DATA}
        }
    }
    variantDetails {
        uuid
        outboundDeliverableDetails {
            ${DELIVERABLE_DETAIL_DATA}
        }
    }
`
const UNDERLYING_ARTIFACTS_GQL = gql`
query FetchUnderlyingArtifacts($releaseID: ID!, $orgID: ID) {
    release(releaseUuid: $releaseID, orgUuid: $orgID) {
        uuid
        parentReleases {
            release
            releaseDetails {
                ${UNDERLYING_ARTIFACTS_RELEASE_DATA}
                parentReleases {
                    release
                    releaseDetails {
                        ${UNDERLYING_ARTIFACTS_RELEASE_DATA}
                    }
                }
            }
        }
    }
}`
const UNDERLYING_ARTIFACTS_GQL_CORE = withoutAdditiveFields(UNDERLYING_ARTIFACTS_GQL)

const RELEASES_BY_DATE_RANGE_AND_PERSPECTIVE_GQL = gql`
query releasesByDateRangeAndPerspective($perspectiveUuid: ID!, $startDate: DateTime!, $endDate: DateTime!, $limit: Int, $componentType: ComponentType, $componentKinds: [ComponentKind]) {
    releasesByDateRangeAndPerspective(perspectiveUuid: $perspectiveUuid, startDate: $startDate, endDate: $endDate, limit: $limit, componentType: $componentType, componentKinds: $componentKinds) {
        ${MULTI_RELEASE_GQL_DATA}
        ${ARTIFACT_NOT_SCANNABLE_LIST_LINE}
        ${ARTIFACT_SCAN_INCOMPLETE_LIST_LINE}
        ${RELEASE_BOM_SCAN_LIST_LINE}
        ${COMPONENTS_NOT_SCANNED_LIST_LINE}
    }
}`
const RELEASES_BY_DATE_RANGE_AND_PERSPECTIVE_GQL_CORE = withoutAdditiveFields(RELEASES_BY_DATE_RANGE_AND_PERSPECTIVE_GQL)
const RELEASES_BY_DATE_RANGE_AND_PERSPECTIVE_GQL_WITHOUT_BOM_SCAN = withoutAdditiveFields(RELEASES_BY_DATE_RANGE_AND_PERSPECTIVE_GQL, BOM_SCAN_FIELD_MARKER)

// TPF-333 (TPF-308 child B): release references on the release page. One document serves the whole
// References tab: the three root fields share their entry check (read on the release), so they
// succeed or fail together. createdBy, archivedBy and archivedDate are not selected: the tab shows
// no user and no archived link.
const RELEASE_REFERENCE_LINK_FIELDS = `
    uuid
    org
    type
    status
    note
    createdDate
    source { uuid version lifecycle createdDate }
    sourceComponent { uuid name type status documentIdentifiers { idType idValue } }
    targetComponent { uuid name type status documentIdentifiers { idType idValue } }
    targetMode
    targetRelease { uuid version lifecycle createdDate }
    targetRange
    rangeExtent
    sourceKind
    sourceBranch { uuid name type status }
    minLifecycle
    supersession
    supersededBy { uuid version lifecycle createdDate }
`

const RELEASE_REFERENCES_OF_RELEASE = gql`
query ReleaseReferencesOfRelease($releaseUuid: ID!) {
    outgoing: releaseReferencesOfSource(releaseUuid: $releaseUuid, status: ACTIVE) {
        ${RELEASE_REFERENCE_LINK_FIELDS}
        scope { state tested total noOrder releases { uuid version lifecycle createdDate } }
    }
    describedBy: releaseReferencesToRelease(releaseUuid: $releaseUuid, type: DESCRIBES) {
        ${RELEASE_REFERENCE_LINK_FIELDS}
    }
    derivedBy: releaseReferencesToRelease(releaseUuid: $releaseUuid, type: DERIVED_FROM) {
        ${RELEASE_REFERENCE_LINK_FIELDS}
    }
}`

// The Map tab of the release page: one release, its artifacts, the releases it pins and its links,
// fetched once per release the map walks upstream. The scope of a range and the downstream of the
// release (the products that pin it, the releases derived from it, with what grouping them needs)
// are asked only of the release the map starts from ($root). The artifacts of the source code entry
// and of the outbound deliverables are asked for the root and for a release whose artifacts were
// requested on the map ($artifacts).
const RELEASE_MAP_NODE = gql`
query ReleaseMapNode($releaseUuid: ID!, $root: Boolean!, $artifacts: Boolean!) {
    release(releaseUuid: $releaseUuid) {
        uuid
        version
        componentDetails { uuid name type kind }
        artifactDetails { uuid displayIdentifier type specVersion bomFormat tags { key value } }
        sourceCodeEntryDetails @include(if: $artifacts) { uuid commit artifactDetails { uuid displayIdentifier type specVersion bomFormat tags { key value } } }
        variantDetails @include(if: $artifacts) {
            uuid
            outboundDeliverableDetails { uuid displayIdentifier artifactDetails { uuid displayIdentifier type specVersion bomFormat tags { key value } } }
        }
        parentReleases { release }
        inProducts @include(if: $root) { uuid version createdDate componentDetails { uuid name type kind } }
    }
    outgoing: releaseReferencesOfSource(releaseUuid: $releaseUuid, status: ACTIVE) {
        uuid
        type
        targetRelease { uuid }
        scope @include(if: $root) { releases { uuid } }
    }
    describedBy: releaseReferencesToRelease(releaseUuid: $releaseUuid, type: DESCRIBES) {
        uuid
        source { uuid }
    }
    derivedBy: releaseReferencesToRelease(releaseUuid: $releaseUuid, type: DERIVED_FROM) @include(if: $root) {
        uuid
        source { uuid version createdDate }
        sourceComponent { uuid name type documentIdentifiers { idType } }
    }
}`

// TPF-378 (TPF-352 child 3): the links that start at one branch or feature set, for its page.
const RELEASE_REFERENCES_OF_BRANCH = gql`
query ReleaseReferencesOfBranch($branchUuid: ID!) {
    outgoing: releaseReferencesOfSourceBranch(branchUuid: $branchUuid, status: ACTIVE) {
        ${RELEASE_REFERENCE_LINK_FIELDS}
        scope { state tested total noOrder releases { uuid version lifecycle createdDate } }
    }
}`

const CREATE_RELEASE_REFERENCE = gql`
mutation CreateReleaseReference($input: ReleaseReferenceInput!) {
    createReleaseReference(input: $input) { uuid }
}`

const ARCHIVE_RELEASE_REFERENCE = gql`
mutation ArchiveReleaseReference($uuid: ID!) {
    archiveReleaseReference(uuid: $uuid) { uuid status }
}`

const RELEASE_REFERENCE_PIN_CANDIDATES = gql`
query ReleaseReferencePinCandidates($branchUuid: ID!, $numRecords: Int) {
    releases(branchFilter: $branchUuid, numRecords: $numRecords) { uuid version lifecycle createdDate }
}`

export default {
    BranchGql: BRANCH_GQL_DATA,
    BranchesGql: BRANCHES_GQL,
    BranchGqlMutate: BRANCH_GQL_MUTATE,
    InstanceGql: INSTANCE_GQL,
    InstanceGqlData: INSTANCE_GQL_DATA,
    InstanceCoreGql: INSTANCE_CORE_GQL,
    InstanceCoreGqlData: INSTANCE_CORE_GQL_DATA,
    InstanceMetricsSummaryGqlData: INSTANCE_METRICS_SUMMARY_GQL_DATA,
    DeployedReleaseShallowGqlData: DEPLOYED_RELEASE_SHALLOW_GQL_DATA,
    TargetReleaseShallowGqlData: TARGET_RELEASE_SHALLOW_GQL_DATA,
    // Keyed by the Instance field each document resolves, so callers can
    // select the deferred half by field name (see store.fetchInstanceReleaseDetails).
    InstanceReleaseDetailsGql: {
        releases: INSTANCE_DEPLOYED_RELEASE_DETAILS_GQL,
        targetReleases: INSTANCE_TARGET_RELEASE_DETAILS_GQL,
        productReleases: INSTANCE_PRODUCT_RELEASE_DETAILS_GQL
    },
    // The release fragment every instance table row is read with (for the specs).
    InstanceRowReleaseGqlData: DEPLOYED_RELEASE_DETAILS_GQL_DATA,
    InstancesGql: INSTANCES_GQL,
    InstanceStatusGql: INSTANCE_STATUS_GQL,
    OrgDefaultViewGql: ORG_DEFAULT_VIEW_GQL,
    DeployedToGql: DEPLOYED_TO_GQL,
    ComponentsOfPerspectiveGql: COMPONENTS_OF_PERSPECTIVE_GQL,
    ComponentRefsGql: COMPONENT_REFS_GQL,
    TeaProfileEditorViewGql: TEA_PROFILE_EDITOR_VIEW,
    TeaProfilesOfOrgGql: TEA_PROFILES_OF_ORG,
    TeaOrgDiscoveryGql: TEA_ORG_DISCOVERY,
    SaveTeaProfileGql: SAVE_TEA_PROFILE,
    TeaProfileExposureChangeGql: TEA_PROFILE_EXPOSURE_CHANGE,
    TeaMembershipExposureChangeGql: TEA_MEMBERSHIP_EXPOSURE_CHANGE,
    TeaComponentNameGql: TEA_COMPONENT_NAME,
    TeaComponentPerspectivesGql: TEA_COMPONENT_PERSPECTIVES,
    DeleteTeaProfileGql: DELETE_TEA_PROFILE,
    TeaOrgServingGql: TEA_ORG_SERVING,
    SetTeaOrgServingGql: SET_TEA_ORG_SERVING,
    TeaHostAssignmentsGql: TEA_HOST_ASSIGNMENTS,
    AssignTeaHostGql: ASSIGN_TEA_HOST,
    UnassignTeaHostGql: UNASSIGN_TEA_HOST,
    AllOrganizationsGql: ALL_ORGANIZATIONS,
    ReleaseTeaPublicationViewGql: RELEASE_TEA_PUBLICATION_VIEW,
    ReleaseTeaWithdrawnGql: RELEASE_TEA_WITHDRAWN,
    ReleaseTeaPublishChildrenGql: RELEASE_TEA_PUBLISH_CHILDREN,
    PublishReleaseOnTeaGql: PUBLISH_RELEASE_ON_TEA,
    RepublishReleaseOnTeaGql: REPUBLISH_RELEASE_ON_TEA,
    ReleaseTeaPublicationNoSbomGql: RELEASE_TEA_PUBLICATION_NO_SBOM,
    PublishReleaseOnTeaNoSbomGql: PUBLISH_RELEASE_ON_TEA_NO_SBOM,
    RepublishReleaseOnTeaNoSbomGql: REPUBLISH_RELEASE_ON_TEA_NO_SBOM,
    HideReleaseOnTeaGql: HIDE_RELEASE_ON_TEA,
    ExternalApiKeysGql: EXTERNAL_API_KEYS,
    CreateExternalApiKeyGql: CREATE_EXTERNAL_API_KEY,
    SetApiKeyHolderNameGql: SET_API_KEY_HOLDER_NAME,
    MultiReleaseGqlData: MULTI_RELEASE_GQL_DATA,
    BranchReleaseListGqlData: BRANCH_RELEASE_LIST_GQL_DATA,
    ChildReleaseGqlData: CHILD_RELEASE_GQL_DATA,
    SingleReleaseGql: SINGLE_RELEASE_GQL,
    SingleReleaseGqlData: SINGLE_RELEASE_GQL_DATA,
    SingleReleaseGqlLight: SINGLE_RELEASE_GQL_LIGHT,
    SingleReleaseProductGql: SINGLE_RELEASE_PRODUCT_GQL,
    SingleReleaseTypeDetectGql: SINGLE_RELEASE_TYPE_DETECT_GQL,
    FetchReleaseInProductsGql: FETCH_RELEASE_IN_PRODUCTS_GQL,
    ComponentFullData: COMPONENT_FULL_DATA,
    ComponentMutate: COMPONENT_MUTATE,
    ReleaseGqlMutate: RELEASE_GQL_MUTATE,
    ReleaseTagsMetaGqlMutate: RELEASE_TAGS_META_GQL_MUTATE,
    UpdateArtifactTagsGqlMutate: UPDATE_ARTIFACT_TAGS_GQL_MUTATE,
    ApproveReleaseGqlMutate: APPROVE_RELEASE_GQL_MUTATE,
    RequestReleaseApprovalsGqlMutate: REQUEST_RELEASE_APPROVALS_GQL_MUTATE,
    ReleaseApprovalRequestsGql: RELEASE_APPROVAL_REQUESTS_GQL,
    ReleaseSyntheticArtifactsGql: RELEASE_SYNTHETIC_ARTIFACTS_GQL,
    ComponentShortData: COMPONENT_SHORT_DATA,
    MarketingRelease: MARKETING_RELEASE_GQL_DATA,
    UserData: USER_GQL_DATA,
    EnvironmentTypesGql: ENVIRONMENT_TYPES_GQL,
    ReleasesByDateRangeGql: RELEASES_BY_DATE_RANGE_GQL,
    ReleasesByDateRangeAndPerspectiveGql: RELEASES_BY_DATE_RANGE_AND_PERSPECTIVE_GQL,
    LatestReleasesOfComponentGql: LATEST_RELEASES_OF_COMPONENT_GQL,
    FeatureSetsUsingComponentGql: FEATURE_SETS_USING_COMPONENT_GQL,
    FeatureSetsUsingBranchGql: FEATURE_SETS_USING_BRANCH_GQL,
    ReleaseSbomScoreGql: RELEASE_SBOM_SCORE_GQL,
    ReleaseSbomScoreWithDevGql: RELEASE_SBOM_SCORE_WITH_DEV_GQL,
    ArtifactSbomScoreGql: ARTIFACT_SBOM_SCORE_GQL,
    SingleReleaseGqlCore: SINGLE_RELEASE_GQL_CORE,
    SingleReleaseProductGqlCore: SINGLE_RELEASE_PRODUCT_GQL_CORE,
    ReleasesByDateRangeGqlCore: RELEASES_BY_DATE_RANGE_GQL_CORE,
    ReleasesByDateRangeAndPerspectiveGqlCore: RELEASES_BY_DATE_RANGE_AND_PERSPECTIVE_GQL_CORE,
    LatestReleasesOfComponentGqlCore: LATEST_RELEASES_OF_COMPONENT_GQL_CORE,
    ReleaseGqlMutateCore: RELEASE_GQL_MUTATE_CORE,
    ReleaseTagsMetaGqlMutateCore: RELEASE_TAGS_META_GQL_MUTATE_CORE,
    ApproveReleaseGqlMutateCore: APPROVE_RELEASE_GQL_MUTATE_CORE,
    ReleasesByDateRangeGqlWithoutBomScan: RELEASES_BY_DATE_RANGE_GQL_WITHOUT_BOM_SCAN,
    LatestReleasesOfComponentGqlWithoutBomScan: LATEST_RELEASES_OF_COMPONENT_GQL_WITHOUT_BOM_SCAN,
    ReleasesByDateRangeAndPerspectiveGqlWithoutBomScan: RELEASES_BY_DATE_RANGE_AND_PERSPECTIVE_GQL_WITHOUT_BOM_SCAN,
    SingleReleaseProductGqlWithoutBomScan: SINGLE_RELEASE_PRODUCT_GQL_WITHOUT_BOM_SCAN,
    ReleaseReferencesOfReleaseGql: RELEASE_REFERENCES_OF_RELEASE,
    ReleaseMapNodeGql: RELEASE_MAP_NODE,
    UnderlyingArtifactsGql: UNDERLYING_ARTIFACTS_GQL,
    UnderlyingArtifactsGqlCore: UNDERLYING_ARTIFACTS_GQL_CORE,
    ReleaseReferencesOfBranchGql: RELEASE_REFERENCES_OF_BRANCH,
    CreateReleaseReferenceGql: CREATE_RELEASE_REFERENCE,
    ArchiveReleaseReferenceGql: ARCHIVE_RELEASE_REFERENCE,
    ReleaseReferencePinCandidatesGql: RELEASE_REFERENCE_PIN_CANDIDATES,
}