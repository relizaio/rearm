import { createStore } from 'vuex'
import { reactive } from 'vue'
import gql from 'graphql-tag'
import constants from './utils/constants'
import graphqlClient from './utils/graphql'
import graphqlQueries from './utils/graphqlQueries'
import { withIncompleteScanReasons } from './utils/incompleteScan'
import { LISTED_COMPONENT_KINDS } from './utils/agentDocumentsView'
import { loadWithSchemaDriftFallback, sendWithLatchedFallback, sendWithLatchedTiers, withoutAdditiveFields, artifactScanStateLatch, releaseBomScanLatch } from './utils/graphqlDriftFallback'
import { ORGANIZATIONS_CORE, ORGANIZATIONS_FULL } from './utils/organizationsQuery'
import { seatRefusalOf, withCombinedPermissionsOf } from './utils/licenseSeats'
import { DashboardView, isDashboardView, dashboardViewFromWire } from '@/utils/dashboardView'
import { classifyGraphqlError } from '@/utils/graphqlDriftFallback'
import { withExpectedRevision } from '@/utils/componentRevision'
import { productReleasePairs } from '@/utils/instanceReleasePosture'
import { orderBranchReleases } from '@/utils/branchReleaseOrder'
import VcsReposOfOrg from './components/VcsReposOfOrg.vue'
import { namespaceOrDefault } from '@/utils/blankNamespace'
import { dependencyInputs } from '@/utils/autoIntegrateInclusion'

// Browser memory of the view choice; sibling of relizaOrgUuid / relizaPerspectiveUuid.
const VIEW_STORAGE_KEY = 'relizaView'

// The board and task selections, shared by the list reads and the single reads so the task page
// and the board panel see the same shape. validate:graphql expands these where they are
// interpolated.
const AGENT_BOARD_SELECTION = `
    coordinatorCapabilities
    effectiveDocumentPaths
    uuid
    name
    description
    status
    sources
    documentsRepo { uuid uri }
    documentPaths
    documentsRoot
    documents { prefix shared root }
    perspectives
    perspectiveNames
    myPermissions
    taskPrefix
    taskPrefixHistory
    coordinatorPrompt
    missingCapabilities
    events { kind message actor { kind uuid name } eventAt }
    pause { level reason pausedBy { kind uuid name } pausedAt }
    coordinatorSeat { session agent claimedAt }
    perAgentWipLimit
    priorityType
    target
    targetDetails { uuid name type }
    defaultWorkLevel
    defaultInputResolution
    blockingPriority
    completionPriority
    budgetMicros
    softAlertPercent
    cycleCap
    noProgressRepeatsToStop
    humanQueueAgeMinutes
    coordinatorStopLift
    architectCheckpointWaiver
    deliveryPolicy { mode awaitDeclaration merge { by method atTestedHead requireDeclaration order } }
    effectiveDeliveryPolicy { merge { by method atTestedHead requireDeclaration order } }
    effectiveDeliveryPolicy { mode awaitDeclaration }
    effectiveCoordinatorStopLift
    effectiveArchitectCheckpointWaiver
    eventRetentionDays
    staleness { roleUnstaffedMinutes hopNoProgressMinutes deliveryStuckMinutes seatSilentMinutes repeatMinutes investigationOverdueMinutes }
    ladder { levels { number name description } prompt }
    createdDate
    declarative { specHash appliedAt source { repo path commit } }
    groups { uuid key name description order dependsOn defaultWorkLevel status createdAt
        progress { total done open complete } spentMicros }
`

// What a task export adds to AGENT_TASK_SELECTION: every AgentTask field the page itself does not
// read, so the exported JSON is the whole task in the page's shape. Left out on purpose: the element
// graph lookups that take an element as input (dependentsOf, elementHistory), the stored revisions
// (agentTaskHistory) and the documents' file text.
const AGENT_TASK_EXPORT_EXTRA = `
    updatedAt
    unassignments { role roleUuid agent session assignedAt unassignedAt unassignedBy { kind uuid name } reason usage { inputTokens outputTokens cacheReadTokens cacheWriteTokens requests turns reports derivedCostMicros priceVersions costComplete allowanceMicros refreshedAt } }
    unlinkedPrs { url by { kind uuid name } at note relinkedBy relinkedAt }
    testedHeads { pr head }
    requiredInputs { kind specification scope component minLifecycle resolution release }
    regressedInputs
    releases
    cycles
    roleUuid
    producesComponent
    producesComponentDetails { uuid name }
    elements { id family title parent level traces { verb target } assumes speculative contentDigest line release specification terms }
    elementChecks { catalogueVersion grammarVersion scope { task checked releases { release specification elementsDigest lifecycle } } results { check result blocking reason offences { elementId release message } } digest }
`

const AGENT_TASK_SELECTION = `
    uuid
    key
    number
    board
    org
    kind
    investigation { commissionedBy { role roleUuid session task by { kind uuid name } } deliverable role roleUuid
        review reviewUuid deadline returnTo report completedAt }
    reportsReturned { investigation investigationKey report session role at reoffered cancelled note }
    externalRef
    title
    description
    sourceUrl
    status
    role
    orderIndex
    dependsOn
    hold { level kind gateRole reason heldBy { kind uuid name } heldAt stop returnTo linked { prUrl by at } }
    requireHumanReview
    assignment { session agent role assignedAt promptVersion }
    stale { rule since minutes message }
    notTaken { reason role queuedSince barStands lastSignOffRole lastSignOffAt alertedAt message }
    sameAgentAllowance { role roleUuid agent againstSignedOffAt grantedBy { kind uuid name } grantedAt reason }
    signOffs { role roleUuid agent session assignedAt signedOffAt outcome note noSplit promptVersion reviewedBy { kind uuid name } sameAgentAllowance { role roleUuid agent againstSignedOffAt grantedBy { kind uuid name } grantedAt reason } outputs reviewedInputs { release specification round promotedTo } refusedPromotions { release specification round reason } usage { inputTokens outputTokens cacheReadTokens cacheWriteTokens requests turns reports derivedCostMicros costComplete } }
    returns { role agent session reason description returnedAt outputs usage { inputTokens outputTokens cacheReadTokens cacheWriteTokens requests turns reports derivedCostMicros costComplete } }
    designCheckpoint { reachedAt afterRole beforeRole design state settledBy { kind uuid name } settledAt note }
    designCheckpointWaiver { bySession byAgent role roleUuid at designRound note standing }
    splitRequest { requestedAt role roleUuid session description proposedChildren { title description dependsOnSiblingIndexes workLevel designFromParent } state settledBy { kind uuid name } settledAt note }
    carriedDesign { parentTask parentKey rounds { specification release round path } roles { role roleUuid signedOffAt session reviewedBy { kind uuid name } decidedOver live } at by { kind uuid name } standing }
    usage { inputTokens outputTokens cacheReadTokens cacheWriteTokens requests turns reports derivedCostMicros costComplete }
    documents {
        uuid
        version
        lifecycle
        component
        createdDate
        sourceCodeEntryDetails { commit commitMessage vcsRepository { uri name } }
        document {
            specification
            path
            digest
            mediaType
            indexPath
            task
            session
            round
            advisory
            publishedByRole
            supersededBy
            elements {
                grammarVersion
                digest
                elements { id family title parent level traces { verb target } assumes speculative contentDigest line }
                warnings { code elementId message }
            }
            elementChecks {
                catalogueVersion
                digest
                scope { checked releases { release specification elementsDigest lifecycle } }
                results { check result blocking reason offences { elementId release message } }
            }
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
                    location { path line ref element }
                    resolvedBy
                    resolution
                    decidedBy { kind uuid name }
                    decidedIn
                    decidedAt
                    correction
                }
                about { specification release }
            }
        }
    }
    openReviewItems {
        id
        priority
        status
        title
        location { path line ref element }
        resolvedBy
        resolution
        decidedBy { kind uuid name }
        decidedAt
        correction
    }
    openQuestions {
        id
        priority
        status
        title
        location { path line ref element }
        resolvedBy
        resolution
    }
    parentTask
    childTasks
    sessions
    registeredBySession
    statusHistory { from to at trigger actor { kind uuid name } note linked { prUrl by at } }
    orderSetBy { kind uuid name }
    orderSetAt
    requiredRolesSkipped
    rolesSkippedByCondition { role roleUuid reason at by { kind uuid name } waives live }
    reopenedAt
    reopenCount
    reopens { role at reason by { kind uuid name } }
    pullRequests { url state targetBranch mergedDate registered baseMovedBy
        declaration { unit commit outcome by { kind uuid name } at note supersededBy } }
    deliveries { unit commit outcome by { kind uuid name } at note supersededBy }
    budgetMicros
    budgetSetBy { kind uuid name }
    budgetSetAt
    workLevel
    effectiveWorkLevel
    workLevelSetBy { kind uuid name }
    workLevelSetAt
    group { uuid key name }
    tags { key value }
    waitingOnGroups
    coordinatorEstimateMicros
    spentMicros
    requiredStrength
    strengthSetBy { kind uuid name }
    strengthSetAt
    questionStack { askingRole askingSession askingAgent questionsRelease answeringRole askedAt }
    prUrls
    createdDate
    completedAt
`

// What the board's views read of every task without opening one: the kanban cards and their tooltips, the
// filters and lanes, the PERT, Timeline and Table views, the WIP chips and the review banner. Documents,
// review items, questions, usage and the other detail stay with AGENT_TASK_SELECTION, which a task's drawer
// and page read for that one task: on a 115-task board the full read is ~2.6 MB, this one ~0.1 MB.
const AGENT_TASK_CARD_SELECTION = `
    uuid
    key
    number
    externalRef
    title
    sourceUrl
    status
    role
    orderIndex
    dependsOn
    parentTask
    childTasks
    hold { level kind gateRole reason heldBy { kind } returnTo }
    requireHumanReview
    assignment { session agent role assignedAt }
    stale { rule since minutes message }
    signOffs { role agent session assignedAt signedOffAt outcome note reviewedBy { kind uuid name } }
    returns { role agent session reason description returnedAt }
    statusHistory { from to trigger actor { kind } }
    prUrls
    pullRequests { url state targetBranch mergedDate registered baseMovedBy head
        declaration { outcome commit note supersededBy by { kind uuid name } } }
    workLevel
    effectiveWorkLevel
    workLevelSetBy { kind uuid name }
    group { uuid key name }
    tags { key value }
    waitingOnGroups
    createdDate
    completedAt
`

// TPF-101 (TPF-74 child 2): the organization's component and product lists read the componentRefs
// projection (six scalars, no component document, no effectiveLifecycle). A backend without the field
// is served the caller's full components document instead, latched for the session through
// sendWithLatchedFallback (graphqlDriftFallback.ts), which states the rules.
async function loadComponentRows (context: any, fullQuery: any, variables: any,
    fetchPolicy: 'network-only' | 'cache-first'): Promise<any[]> {
    const { data, served } = await sendWithLatchedFallback<any>({
        preferred: graphqlQueries.ComponentRefsGql,
        fallback: fullQuery,
        send: (query) => graphqlClient.query({ query, variables, fetchPolicy }),
        latch: {
            supported: () => context.state.componentRefsSupported,
            markUnsupported: (err) => {
                console.error('componentRefs not available on this backend; the lists read components instead', err)
                context.commit('SET_COMPONENT_REFS_SUPPORTED', false)
            }
        }
    })
    return (served === 'preferred' ? data.data.componentRefs : data.data.components) || []
}

// TPF-127: the three release mutations whose documents were inline in their actions, hoisted (text
// unchanged) so each has a core twin. They carry the #additive-field line of graphqlQueries through
// SingleReleaseGqlData; the core twin is the same document without it, sent through
// sendWithLatchedFallback with the artifact scan state latch.
const ADD_RELEASE_GQL = gql`
                    mutation AddRelease($rel: ReleaseInput!) {
                        addReleaseManual(release: $rel) {
                            ${graphqlQueries.SingleReleaseGqlData}
                        }
                    }`
const ADD_RELEASE_GQL_CORE = withoutAdditiveFields(ADD_RELEASE_GQL)
const UPDATE_RELEASE_LIFECYCLE_GQL = gql`
                    mutation updateReleaseLifecycle($release: ID!, $newLifecycle: ReleaseLifecycleEnum!) {
                        updateReleaseLifecycle(release: $release, newLifecycle: $newLifecycle) {
                            ${graphqlQueries.SingleReleaseGqlData}
                        }
                    }
                `
const UPDATE_RELEASE_LIFECYCLE_GQL_CORE = withoutAdditiveFields(UPDATE_RELEASE_LIFECYCLE_GQL)
const REEVALUATE_RELEASE_TRIGGERS_GQL = gql`
                    mutation reevaluateReleaseTriggers($release: ID!) {
                        reevaluateReleaseTriggers(release: $release) {
                            ${graphqlQueries.SingleReleaseGqlData}
                        }
                    }`
const REEVALUATE_RELEASE_TRIGGERS_GQL_CORE = withoutAdditiveFields(REEVALUATE_RELEASE_TRIGGERS_GQL)

// TPF-133: the branch list document of fetchReleases, hoisted (text unchanged) so it has a core twin. Its
// fragment carries the #additive-field:bomScan line and the reason of an incomplete scan (no not-scannable line); the core
// is the document without both, sent through sendWithLatchedFallback with the release BOM scan latch.
const FETCH_RELEASES_GQL = gql`
                    query FetchReleases($branchID: ID!) {
                        releases(branchFilter: $branchID) {
                            ${graphqlQueries.BranchReleaseListGqlData}
                        }
                    }`
const FETCH_RELEASES_GQL_CORE = withoutAdditiveFields(FETCH_RELEASES_GQL)

// The release details of the instance page without the scan state of the artifacts and its reason, for a server without them.
const INSTANCE_RELEASE_DETAILS_GQL_CORE = {
    releases: withoutAdditiveFields(graphqlQueries.InstanceReleaseDetailsGql.releases),
    targetReleases: withoutAdditiveFields(graphqlQueries.InstanceReleaseDetailsGql.targetReleases),
    productReleases: withoutAdditiveFields(graphqlQueries.InstanceReleaseDetailsGql.productReleases)
}

const storeObject : any = {
    state () {
        return {
            resourceGroups: [],
            organizations: [],
            /**
             * Whether THIS backend declares Settings.supportInjection.
             *
             * False when the organizations query had to fall back to the core document, which
             * is how a CE mirror predating the deferred sync behaves. OrgSettings hides the
             * export-injection toggle rather than offering a control whose write the server
             * would reject.
             */
            supportInjectionSupported: true,
            /**
             * False once the organization settings section "SBOM export signing" had its key
             * list refused as schema drift: a backend without SBOM signing (a CE mirror before
             * its sync). Latched for the session, like the flag above; a reload clears it.
             */
            sbomSigningSupported: true,
            /**
             * False once a read of the declared licence (organization default, component or
             * release, SCORE-42) was refused as schema drift: a backend without the fields (a CE
             * mirror before its sync). Latched for the session, like the flags above; a reload
             * clears it. A failed request does not set it.
             */
            declaredLicenseSupported: true,
            /**
             * False once the organization lists' componentRefs document (TPF-101) was refused as
             * schema drift AND the full components document was then served: a backend without the
             * field (a CE mirror before its sync). The lists then read the full document. Latched for
             * the session, like the flags above; a reload clears it. A refusal of another kind does
             * not set it, and neither does a drift refusal whose fallback failed too (a blanket 400
             * from an edge proxy must not hide the refs document after it clears).
             */
            componentRefsSupported: true,
            /**
             * False once a release document carrying the artifact scan state (the #additive-field line
             * of graphqlQueries, TPF-127) was refused as schema drift AND the same document without it
             * was then served: a backend without Artifact.metrics.notScannable (a CE mirror before its
             * sync). Every release loader and mutation then sends the core document for the session; a
             * reload clears it. A refusal of another kind does not set it, and neither does a drift
             * refusal whose fallback failed too.
             */
            artifactScanStateSupported: true,
            /**
             * False once a list or product document carrying the release BOM scan tally (the
             * #additive-field:bomScan line of graphqlQueries, TPF-133) was refused as schema drift AND the
             * same document without that line was then served: a backend without
             * DependencyTrackMetrics.bomScan (a CE mirror, or a Pro backend that has the artifact marker
             * but not the tally). The lists then read no server state for the session and render as
             * TPF-127 left them; the artifact marker is unaffected (its own flag above). A reload clears
             * it; a refusal of another kind does not set it, nor a drift refusal whose fallback failed.
             */
            releaseBomScanSupported: true,
            components: [],
            branches: [],
            releases: [],
            // branch uuid -> release uuids of its latest fetchReleases page, in the server's order
            branchReleaseOrder: {},
            marketingReleases: [],
            vcsRepos: [],
            sourceCodeEntries: [],
            instances: [],
            changes: [],
            properties: [],
            users: [],
            iam: {
                user: {},
                orgUuid: '',
                appUuid: '00000000-0000-0000-0000-000000000000',
                name: '',
                perspectiveUuid: 'default',
                // Dashboard / component-page view: 'security' | 'devops'. Resolved at
                // boot from the browser's last choice, then the org default, then
                // security. Header dropdown, like the perspective.
                view: 'security'
            },
            perspectives: [],
            fetchUserStatus: null,
            instancePagination: () => {
                const instancePagination = reactive({
                    page: 1,
                    pageSize: 10,
                    onChange: (page: number) => {
                        instancePagination.page = page
                    }
                })
                return instancePagination
            }
        }
    },
    getters: {
        allResourceGroups (state: any) {
            return state.resourceGroups.slice()
        },
        allOrganizations (state: any) {
            return state.organizations.slice()
        },
        allUsers (state: any) {
            return state.users.slice()
        },
        branchById (state: any) {
            return (uuid: string) => state.branches.find((b: any) => b.uuid === uuid)
        },
        branchesOfComponent (state : any) {
            return (uuid: string) => state.branches.filter((b: any) => (b.component === uuid))
        },
        myorg (state : any) {
            for (let i = 0; i < state.organizations.length; i++) {
                let org = state.organizations[i]
                if (org.uuid === state.iam.orgUuid) {
                    return org
                }
            }
            return null
        },
        myuser (state : any) {
            return Object.assign({}, state.iam.user)
        },
        fetchUserStatus (state: any) {
            return state.fetchUserStatus
        },
        myperspective (state : any) {
            return state.iam.perspectiveUuid
        },
        myview (state : any) {
            return state.iam.view
        },
        allPerspectives (state: any) {
            return state.perspectives.slice()
        },
        perspectivesOfOrg (state: any) {
            return (orguuid: string) => state.perspectives.filter((p: any) => p.org === orguuid)
        },
        releaseById (state : any) {
            return (uuid : string) => state.releases.find((rl : any) => rl.uuid === uuid)
        },
        orgById (state : any) {
            return (uuid : string) => state.organizations.find((org : any) => org.uuid === uuid)
        },
        componentById (state : any) {
            return (uuid: string) => state.components.find((b: any) => b.uuid === uuid)
        },
        sourceCodeEntryById (state: any) {
            return (uuid: string) => state.sourceCodeEntries.find((sce: any) => sce.uuid === uuid)
        },
        vcsRepoById (state : any) {
            return (uuid: string) => state.vcsRepos.find((repo: any) => repo === uuid || repo.uuid === uuid)
        },
        vcsReposByOrg (state: any) {
            return (orguuid: string) => state.vcsRepos.filter((repo: any) => repo.org === orguuid)
        },
        componentsOfOrg (state : any) {
            return (uuid: string) => {
                const comps = state.components.filter((p: any) => (p.org === uuid) && (p.type === 'COMPONENT') && (p.status !== 'ARCHIVED'))
                if (comps && comps.length) {
                    comps.sort((a: any, b: any) => {
                        if (a.name.toLowerCase() < b.name.toLowerCase()) {
                            return -1
                        } else if (a.name.toLowerCase() > b.name.toLowerCase()) {
                            return 1
                        } else {
                            return 0
                        }
                    })
                }
                return comps
            }
        },
        propertiesOfOrg (state: any) {
            return (uuid: string) => state.properties.filter((p: any) => (p.org === uuid))
        },
        externalComponents (state: any) {
            return (uuid: string) => state.components.filter((p: any) => (p.org === constants.ExternalPublicComponentsOrg))
        },
        productsOfOrg (state: any) {
            return (uuid: string) => {
                const prods = state.components.filter((p: any) => (p.org === uuid) && (p.type === 'PRODUCT') && (p.status !== 'ARCHIVED'))
                if (prods && prods.length) {
                    prods.sort((a: any, b: any) => {
                        if (a.name.toLowerCase() < b.name.toLowerCase()) {
                            return -1
                        } else if (a.name.toLowerCase() > b.name.toLowerCase()) {
                            return 1
                        } else {
                            return 0
                        }
                    })
                }
                return prods
            }
        },
        vcsReposOfOrg (state: any) {
            return (uuid: string) => state.vcsRepos.filter((vcs: any) => (vcs.org === uuid))
        },
        releasesOfBranch (state: any) {
            // In the order of the branch's latest fetched page, not the order the store loaded them in
            // (orderBranchReleases says why).
            return (uuid: string) => orderBranchReleases(
                state.releases.filter((rlz: any) => (rlz.branch === uuid)), state.branchReleaseOrder[uuid])
        },
        instancesOfOrg (state: any) {
            return (uuid: string) => state.instances.filter((inst: any) => (inst.org === uuid))
        },
        currentOrginvitees (state: any) {
            const currentOrg = state.organizations.find((org: any) => org.uuid === state.iam.orgUuid)
            return currentOrg ? currentOrg.invitees : null
        },
        instanceById (state: any) {
            return (uuid: string, revision: string) => state.instances.find((inst: any) => (inst.uuid === uuid && inst.revision === revision))
        },
        instancePagination (state: any) {
            return state.instancePagination()
        }
    },
    mutations: {
        ADD_BRANCH (state : any, branch : any) {
            let foundBranch = false
            for (let i = 0; i < state.branches.length; i++) {
                if (state.branches[i].uuid === branch.uuid) {
                    state.branches[i] = branch
                    foundBranch = true
                    break
                }
            }
            if (!foundBranch) {
                state.branches.push(branch)
            }
        },
        ADD_INSTANCE (state: any, instance: any) {
            if (!instance.revision) instance.revision = -1
            state.instances = state.instances.filter((inst: any) => (!(inst.uuid === instance.uuid && inst.revision === instance.revision)))
            state.instances.push(instance)
        },
        ADD_ORGANIZATION (state: any, org: any) {
            const newOrgs = state.organizations.slice()
            newOrgs.push(org)
            state.organizations = newOrgs
        },
        ADD_RELEASE (state : any, release : any) {
            let ind = state.releases.findIndex((r : any) => (r.uuid === release.uuid))
            if (ind === 0 || (ind && ind > -1)) {
                state.releases[ind] = release
            } else {
                state.releases.unshift(release)
            }
        },
        ADD_RELEASES (state: any, releases: any[]) {
            releases.forEach(rl => {
                state.releases = state.releases.filter((srl: any) => (srl.uuid !== rl.uuid))
                state.releases.push(rl)
            })
        },
        ADD_PROPERTY (state: any, property: any) {
            state.properties = state.properties.filter((p: any) => (p.uuid !== property.uuid))
            state.properties.push(property)
        },
        ADD_COMPONENTS (state: any, components: any[]) {
            components.forEach(p => {
                state.components = state.components.filter((sp: any) => (sp.uuid !== p.uuid))
                state.components.push(p)
            })
        },
        SET_COMPONENTS_OF_ORG (state: any, payload: { orgUuid: string, componentType: string, components: any[] }) {
            // TPF-101: the one cache holds refs as its floor and fuller records above them. The org's
            // entries of this type are dropped (an archived component leaves the list), then each
            // fresh row is laid over the entry of the same uuid, if any: every field the row carries
            // takes the row's value, every other field the entry had is kept. Apollo rows are frozen,
            // so the merged entry is a new object.
            const fresh = new Set(payload.components.map((c: any) => c.uuid))
            const existingByUuid = new Map(state.components.map((c: any) => [c.uuid, c]))
            const kept = state.components.filter((c: any) =>
                !(c.org === payload.orgUuid && c.type === payload.componentType) && !fresh.has(c.uuid))
            payload.components.forEach((row: any) => {
                const existing = existingByUuid.get(row.uuid)
                kept.push(existing ? { ...existing, ...row } : row)
            })
            state.components = kept
        },
        ADD_UPDATE_COMPONENT (state: any, component: any) {
            const compIndex = state.components.findIndex((c: any) => (c.uuid === component.uuid))
            if (compIndex > -1) {
                state.components[compIndex] = component
            } else {
                state.components.push(component)
            }
        },
        ADD_UPDATE_MARKETING_RELEASE (state: any, marketingRelease: any) {
            state.marketingReleases = state.marketingReleases.filter((mr: any) => (mr.uuid !== marketingRelease.uuid))
            state.marketingReleases.push(marketingRelease)
        },
        ADD_SOURCE_CODE_ENTRY (state: any, sceToAdd: any) {
            state.sourceCodeEntries = state.sourceCodeEntries.filter((sce: any) => (sce.uuid !== sceToAdd.uuid))
            state.sourceCodeEntries.push(sceToAdd)
        },
        SET_ORGANIZATIONS (state : any, organizations : any[]) {
            state.organizations = organizations
        },
        SET_SUPPORT_INJECTION_SUPPORTED (state : any, supported : boolean) {
            state.supportInjectionSupported = supported
        },
        SET_SBOM_SIGNING_SUPPORTED (state : any, supported : boolean) {
            state.sbomSigningSupported = supported
        },
        SET_DECLARED_LICENSE_SUPPORTED (state : any, supported : boolean) {
            state.declaredLicenseSupported = supported
        },
        SET_COMPONENT_REFS_SUPPORTED (state : any, supported : boolean) {
            state.componentRefsSupported = supported
        },
        SET_ARTIFACT_SCAN_STATE_SUPPORTED (state : any, supported : boolean) {
            state.artifactScanStateSupported = supported
        },
        SET_RELEASE_BOM_SCAN_SUPPORTED (state : any, supported : boolean) {
            state.releaseBomScanSupported = supported
        },
        SET_RESOURCE_GROUPS (state : any, resourceGroups : any[]) {
            state.resourceGroups = resourceGroups
        },
        UPDATE_ORGANIZATION (state: any, organization: any) {
            state.organizations = state.organizations.filter((org: any) => (org.uuid !== organization.uuid))
            state.organizations.push(organization)
        },
        SET_BRANCHES_OF_COMP (state : any, setObj : any) {
            let newBranches = state.branches.filter((b : any) => (b.componentUuid !== setObj.id && b.component !== setObj.id))
            newBranches.push(...setObj.data)
            state.branches = newBranches
        },
        SET_MY_USER (state : any, user : any) {
            state.iam.user = Object.assign({}, user)
        },
        SET_FETCH_USER_STATUS (state: any, status: any) {
            state.fetchUserStatus = status
        },
        SET_VCS_REPOS (state : any, vcsRepos : any[]) {
            state.vcsRepos = vcsRepos
        },
        REMOVE_VCS_REPO (state: any, vcsUuid: string) {
            state.vcsRepos = state.vcsRepos.filter((repo: any) => repo.uuid !== vcsUuid)
        },
        SET_COMPONENTS (state: any, components: any[]) {
            state.components = components
        },
        UPDATE_MY_ORG (state : any, uuid : string) {
            state.iam.orgUuid = uuid
        },
        UPDATE_MY_PERSPECTIVE (state : any, uuid : string) {
            state.iam.perspectiveUuid = uuid
        },
        UPDATE_MY_VIEW (state : any, view : string) {
            state.iam.view = view
        },
        SET_PERSPECTIVES (state: any, perspectives: any[]) {
            state.perspectives = perspectives
        },
        ADD_VCS_REPO (state: any, vcsRepo: any) {
            if (vcsRepo) {
                state.vcsRepos = state.vcsRepos.filter((vcs: any) => (vcs.uuid !== vcsRepo.uuid))
                state.vcsRepos.push(vcsRepo)
            }
        },
        SET_INSTANCES (state: any, instances: any[]) {
            state.instances = instances
        },
        SET_PROPERTIES (state: any, properties: any[]) {
            state.properties = properties
        },
        ADD_RESOURCE_GROUP (state: any, app: any) {
            state.resourceGroups = [...state.resourceGroups, app]
        },
        SET_USERS (state:any, users: any) {
            state.users = users
        },
        SET_RELEASES (state: any, releases: any) {
            state.releases = releases
        },
        SET_BRANCH_RELEASE_ORDER (state: any, payload: { branch: string, releases: any[] }) {
            state.branchReleaseOrder = { ...state.branchReleaseOrder, [payload.branch]: payload.releases.map((r: any) => r.uuid) }
        }
    },
    actions: {
        async acceptMyUserPolicies (context: any, obj: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                        mutation acceptUserPolicies($tosAccepted: Boolean!, $marketingAccepted: Boolean!, $email: String) {
                            acceptUserPolicies(tosAccepted: $tosAccepted, marketingAccepted: $marketingAccepted, email: $email) {
                                ${graphqlQueries.UserData}
                            }
                        }`,
                variables: obj
            })
            context.commit('SET_MY_USER', withCombinedPermissionsOf(context.state.iam.user, data.data.acceptUserPolicies))
            return data.data.acceptUserPolicies
        },
        async archiveBranch (context: any, params: any) {
            const archived = await graphqlClient.mutate({
                mutation: gql`
                    mutation archiveBranch($branchUuid: ID!) {
                        archiveBranch(branchUuid: $branchUuid)
                    }`,
                variables: {
                    branchUuid: params.branchUuid
                }
            })
            if (archived) {
                // reload branches
                store.dispatch('fetchBranches', { componentId: params.componentUuid, forceRefresh: true })
            }
        },
        async archiveBranches (context: any, params: { branchUuids: string[], componentUuid: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation archiveBranches($branchUuids: [ID!]!) {
                        archiveBranches(branchUuids: $branchUuids) {
                            results { branchUuid outcome message }
                            archivedCount
                            skippedCount
                            failedCount
                        }
                    }`,
                variables: { branchUuids: params.branchUuids }
            })
            // Awaited (unlike archiveBranch) so the caller re-derives its selection from the
            // refreshed list; a thrown mutate skips the refresh and reaches the caller untouched.
            await store.dispatch('fetchBranches', { componentId: params.componentUuid, forceRefresh: true })
            return response.data.archiveBranches
        },
        async cloneBranch (context: any, brProps: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation cloneBranch($branchUuid: ID!, $name: String!, $branchType: BranchType, $versionSchema: String) {
                        cloneBranch(branchUuid: $branchUuid, name: $name, branchType: $branchType, versionSchema: $versionSchema) {
                            ${graphqlQueries.BranchGql}
                        }
                    }`,
                variables: {
                    branchUuid: brProps.branchUuid,
                    name: brProps.name,
                    branchType: brProps.branchType,
                    versionSchema: brProps.versionSchema
                }
            })
            context.commit('ADD_BRANCH', data.data.cloneBranch)
            return data.data.cloneBranch
        },
        // async addArtifactManual(context: any, artProps: any){
        //     const data = await graphqlClient.mutate({
        //         mutation: gql`
        //             mutation addArtifactManual($input: AddArtifactInput) {
        //                 addArtifactManual(artifactInput: $input) {
        //                     uuid
        //                 }
        //             }`,
        //         variables: {
        //             'input': artProps
        //         }
        //     })
        // },
        async createBranch (context : any, brProps : any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation createBranch($componentUuid: ID!, $name: String!, $versionSchema: String) {
                        createBranch(componentUuid: $componentUuid, name: $name, versionSchema: $versionSchema) {
                            ${graphqlQueries.BranchGql}
                        }
                    }`,
                variables: {
                    name: brProps.name,
                    versionSchema: brProps.versionSchema,
                    componentUuid: brProps.component
                }
            })
            context.commit('ADD_BRANCH', data.data.createBranch)
            return data.data.createBranch
        },
        async createComponent (context: any, projProps: any) {
            if (projProps.defaultBranch === '') {
                delete projProps.defaultBranch
            } else {
                projProps.defaultBranch = projProps.defaultBranch.toUpperCase()
            }
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation createComponent($component: CreateComponentInput!) {
                        createComponent(component: $component) {
                            ${graphqlQueries.ComponentFullData}
                        }
                    }`,
                variables: {
                    component: projProps
                }
            })
            context.commit('ADD_UPDATE_COMPONENT', data.data.createComponent)
            return data.data.createComponent
        },
        async createMarketingRelease (context: any, mrktRlz: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation addMarketingReleaseManual($marketingRelease: MarketingReleaseInput!) {
                        addMarketingReleaseManual(marketingRelease: $marketingRelease) {
                            ${graphqlQueries.MarketingRelease}
                        }
                    }`,
                variables: {
                    marketingRelease: mrktRlz
                }
            })
            context.commit('ADD_UPDATE_MARKETING_RELEASE', data.data.addMarketingReleaseManual)
            return data.data.addMarketingReleaseManual
        },
        async createProperty (context: any, propertyProps: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation createProperty($prop: PropertyInput!) {
                        createProperty(property: $prop) {
                            uuid
                            name
                            org
                            dataType
                            targetType
                        }
                    }`,
                variables: {
                    'prop': propertyProps
                }
            })
            context.commit('ADD_PROPERTY', data.data.createProperty)
            return data.data.createProperty
        },
        async createRelease (context: any, release: any) {
            delete release.namespace
            const { data } = await sendWithLatchedFallback<any>({
                preferred: ADD_RELEASE_GQL,
                fallback: ADD_RELEASE_GQL_CORE,
                send: (mutation) => graphqlClient.mutate({ mutation, variables: { 'rel': release } }),
                latch: artifactScanStateLatch(context)
            })
            context.commit('ADD_RELEASE', data.data.addReleaseManual)
            return data.data.addReleaseManual
        },
        async createSourceCodeEntry (context: any, sceProps: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation createSourceCodeEntry($sourceCodeEntry: SourceCodeEntryInput!) {
                        createSourceCodeEntry(sourceCodeEntry: $sourceCodeEntry) {
                            uuid
                            branch
                            commit
                            commits
                        }
                    }`,
                variables: {
                    sourceCodeEntry: sceProps
                }
            })
            context.commit('ADD_SOURCE_CODE_ENTRY', data.data.createSourceCodeEntry)
            return data.data.createSourceCodeEntry
        },
        async fetchMyUser (context : any) {
            try {
                const data = await graphqlClient.query({
                    query: gql`
                        query user {
                            user {
                                ${graphqlQueries.UserData}
                            }
                        }`,
                    errorPolicy: 'all'
                })
                if (!data.data || !data.data.user) {
                    if (data.error && data.error.errors && data.error.errors.length) {
                        // A typed license seat refusal (TPF-168): the server's text and reason,
                        // before the generic branches, so it never reads as inactive or offline.
                        const seatRefusal = seatRefusalOf((data.error as any).errors)
                        if (seatRefusal) {
                            return { _seatRefused: seatRefusal.reason, _errorMessage: seatRefusal.message }
                        }
                        const msg = data.error.errors[0].message
                        if (msg === 'Not authorized') {
                            return { _unauthorized: true, _errorMessage: msg }
                        }
                        return { _offline: true, _errorMessage: msg }
                    }
                    return { _offline: true, _errorMessage: 'No user data returned' }
                }
                context.commit('SET_MY_USER', data.data.user)
                return data.data.user
            } catch (error : any) {
                console.error(error)
                if (error.response && error.response.data && error.response.data.message && error.response.data.message.startsWith('redirect_')) {
                    console.log('Auth details expired, redirecting to auth provider...')
                    window.localStorage.setItem(constants.RelizaRedirectLocalStorage, window.location.href)
                    window.location.href = error.response.data.message.replace('redirect_', '')
                } else {
                    console.error(error)
                    return { _offline: true, _errorMessage: error.message || 'Unknown error' }
                }
            }
        },
        async fetchMyOrganizations (context: any) : Promise<string> {
            let myOrg = ''
            try {
                // DRIFT-TOLERANT, and load-bearing rather than defensive: every page derives
                // myorg from this one query. A field the backend does not declare fails the
                // WHOLE document, the catch below commits nothing, myorg stays null, and the
                // unguarded myorg.uuid derefs across the app abort the render -- a blank white
                // page with no navigation. supportInjection reaches CE only at the deferred
                // sync, so shipping it unguarded would blank CE for the entire mirror-lag
                // window. Verified in a browser: without this, the app renders nothing.
                //
                // CORE omits supportInjection and nothing else, so a backend that rejects the
                // full document still gets every other setting.
                const { data: orgs, degraded } = await loadWithSchemaDriftFallback(
                    graphqlClient as any, {
                        fullQuery: ORGANIZATIONS_FULL,
                        coreQuery: ORGANIZATIONS_CORE,
                        variables: {},
                        extractPath: (d: any) => d?.organizations
                    })
                context.commit('SET_SUPPORT_INJECTION_SUPPORTED', !degraded)
                context.commit('SET_ORGANIZATIONS', orgs)
                if (orgs.length) {
                    const storedOrg = window.localStorage.getItem('relizaOrgUuid')
                    let resolved = false
                    for (let i = 0; !resolved && i < orgs.length; i++) {
                        if (orgs[i].uuid === storedOrg) {
                            myOrg = orgs[i].uuid
                            context.commit('UPDATE_MY_ORG', myOrg)
                        }
                    }
                    if (!myOrg) {
                        myOrg = orgs[0].uuid
                        context.commit('UPDATE_MY_ORG', myOrg)
                    }
                    
                    // Load perspectives for the organization
                    await context.dispatch('fetchPerspectives', myOrg)
                    
                    // Load stored perspective
                    const storedPerspective = window.localStorage.getItem('relizaPerspectiveUuid')
                    const availablePerspectives = context.state.perspectives || []
                    const hasStoredPerspective = !!storedPerspective && availablePerspectives.some((p: any) => p.uuid === storedPerspective)
                    if (storedPerspective === 'default' || hasStoredPerspective) {
                        context.commit('UPDATE_MY_PERSPECTIVE', storedPerspective)
                    } else {
                        context.commit('UPDATE_MY_PERSPECTIVE', 'default')
                    }

                    // Resolve the view: this browser's choice wins over the org
                    // default, which wins over the built-in default.
                    await context.dispatch('resolveMyView', myOrg)
                } else {
                    console.error('Error fetching user organizations')
                }
            } catch (err) {
                console.error(err)
            }
            return myOrg
        },
        async fetchResourceGroups (context : any, org : string) {
            const response = await graphqlClient.query({
                query: gql`
                    query resourceGroups($orgUuid: ID!) {
                        resourceGroups(orgUuid: $orgUuid) {
                            uuid
                            org
                            name
                            protectedEnvironments
                        }
                    }`,
                variables: {
                    'orgUuid': org
                }
            })
            context.commit('SET_RESOURCE_GROUPS', response.data.resourceGroups)
        },
        async fetchBranch (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query FetchBranch($branchUuid: ID!) {
                        branch(branchUuid: $branchUuid) {
                            ${graphqlQueries.BranchGql}
                        }
                    }`
                ,
                variables: { branchUuid: uuid },
                fetchPolicy: 'no-cache'
            })
            context.commit('ADD_BRANCH', response.data.branch)
            return response.data.branch
        },
        async fetchBranches (context : any, payload: string | { componentId: string, forceRefresh?: boolean }) {
            // Support both string componentId and object payload for backwards compatibility
            const componentId = typeof payload === 'string' ? payload : payload.componentId
            const forceRefresh = typeof payload === 'object' ? payload.forceRefresh : false
            
            const response = await graphqlClient.query({
                query: graphqlQueries.BranchesGql,
                variables: { componentUuid: componentId },
                fetchPolicy: forceRefresh ? 'network-only' : 'cache-first'
            })
            const branches = response.data.branchesOfComponent
            const setObj = {
                data: branches,
                id: componentId
            }
            context.commit('SET_BRANCHES_OF_COMP', setObj)
            return branches
        },
        async fetchComponents (context : any, payload: string | { orgid: string, forceRefresh?: boolean }) : Promise<any[]> {
            // Support both string orgid and object payload for backwards compatibility
            const orgid = typeof payload === 'string' ? payload : payload.orgid
            const forceRefresh = typeof payload === 'object' ? payload.forceRefresh : false
            
            const perspectiveUuid = context.state.iam.perspectiveUuid
            const variables: any = { 
                orgUuid: orgid,
                componentType: 'COMPONENT',
                // Software and DOCUMENT components: a board's BOARD_DOCUMENT components are shown inside their board (task 36d0549e).
                kinds: LISTED_COMPONENT_KINDS
            }
            
            // Add perspective parameter if non-default perspective is selected
            if (perspectiveUuid && perspectiveUuid !== 'default') {
                variables.perspective = perspectiveUuid
            }
            
            const fullQuery = gql`
                    query FetchComponents($orgUuid: ID!, $componentType: ComponentType!, $perspective: ID, $kinds: [ComponentKind]) {
                        components(orgUuid: $orgUuid, componentType: $componentType, perspective: $perspective, kinds: $kinds) {
                            ${graphqlQueries.ComponentShortData}
                        }
                    }`
            const components = await loadComponentRows(context, fullQuery, variables,
                forceRefresh ? 'network-only' : 'cache-first')
            context.commit('SET_COMPONENTS_OF_ORG', { orgUuid: orgid, componentType: 'COMPONENT', components })
            return components
        },
        async fetchProducts (context : any, payload: string | { orgid: string, forceRefresh?: boolean }) : Promise<any[]> {
            // Support both string orgid and object payload for backwards compatibility
            const orgid = typeof payload === 'string' ? payload : payload.orgid
            const forceRefresh = typeof payload === 'object' ? payload.forceRefresh : false
            
            const perspectiveUuid = context.state.iam.perspectiveUuid
            const variables: any = { 
                orgUuid: orgid,
                componentType: 'PRODUCT'
            }
            
            // Add perspective parameter if non-default perspective is selected
            if (perspectiveUuid && perspectiveUuid !== 'default') {
                variables.perspective = perspectiveUuid
            }
            
            const fullQuery = gql`
                    query FetchComponents($orgUuid: ID!, $componentType: ComponentType!, $perspective: ID) {
                        components(orgUuid: $orgUuid, componentType: $componentType, perspective: $perspective) {
                            ${graphqlQueries.ComponentShortData}
                        }
                    }`
            const components = await loadComponentRows(context, fullQuery, variables,
                forceRefresh ? 'network-only' : 'cache-first')
            context.commit('SET_COMPONENTS_OF_ORG', { orgUuid: orgid, componentType: 'PRODUCT', components })
            return components
        },
        async fetchComponent (context: any, uuid: any) {
            const response = await graphqlClient.query({
                query: gql`
                    query FetchComponent($componentID: ID!) {
                        component(componentUuid: $componentID) {
                            ${graphqlQueries.ComponentShortData}
                        }
                    }`,
                variables: { componentID: uuid },
                fetchPolicy: 'no-cache'
            })
            context.commit('ADD_UPDATE_COMPONENT', response.data.component)
            return response.data.component
        },
        async fetchComponentFull (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query FetchComponent($componentID: ID!) {
                        component(componentUuid: $componentID) {
                            ${graphqlQueries.ComponentFullData}
                        }
                    }`,
                variables: { componentID: uuid },
                fetchPolicy: 'no-cache'
            })
            context.commit('ADD_UPDATE_COMPONENT', response.data.component)
            return response.data.component
        },
        async fetchReleases (context: any, params: any) {
            const { data: response } = await sendWithLatchedFallback<any>({
                preferred: FETCH_RELEASES_GQL,
                fallback: FETCH_RELEASES_GQL_CORE,
                send: (query) => graphqlClient.query({ query, variables: { branchID: params.branch }, fetchPolicy: 'no-cache' }),
                latch: releaseBomScanLatch(context)
            })
            context.commit('ADD_RELEASES', response.data.releases)
            context.commit('SET_BRANCH_RELEASE_ORDER', { branch: params.branch, releases: response.data.releases })
            return response.data.releases
        },
        async updateMyOrg (context : any, orgUuid : string) {
            // set local browser storage
            window.localStorage.setItem('relizaOrgUuid', orgUuid)
            await context.dispatch('resolveMyView', orgUuid)
            context.commit('UPDATE_MY_ORG', orgUuid)
            // Reset perspective to default when changing org
            context.dispatch('updateMyPerspective', 'default')
        },
        updateMyPerspective (context : any, perspectiveUuid : string) {
            // set local browser storage
            window.localStorage.setItem('relizaPerspectiveUuid', perspectiveUuid)
            context.commit('UPDATE_MY_PERSPECTIVE', perspectiveUuid)
        },
        // The org's default view lives in Pro org settings; a backend without the
        // field (CE mirror lag) fails this single small document only, and the
        // view falls back to the built-in default.
        async fetchOrgDefaultView (context : any, orgUuid : string) {
            try {
                const response = await graphqlClient.query({
                    query: graphqlQueries.OrgDefaultViewGql,
                    fetchPolicy: 'no-cache'
                })
                const org = (response.data.organizations || []).find((o: any) => o.uuid === orgUuid)
                return dashboardViewFromWire(org?.settings?.defaultView)
            } catch (err) {
                console.error('Org default view unavailable, using built-in default', err)
                return null
            }
        },
        async resolveMyView (context : any, orgUuid : string) {
            let stored: string | null = null
            try { stored = window.localStorage.getItem(VIEW_STORAGE_KEY) } catch { /* storage unavailable */ }
            let view: DashboardView = 'security'
            if (isDashboardView(stored)) {
                view = stored
            } else if (orgUuid) {
                view = (await context.dispatch('fetchOrgDefaultView', orgUuid)) || 'security'
            }
            context.commit('UPDATE_MY_VIEW', view)
        },
        async updateMyView (context : any, view : DashboardView) {
            try { window.localStorage.setItem(VIEW_STORAGE_KEY, view) } catch { /* storage unavailable */ }
            context.commit('UPDATE_MY_VIEW', view)
        },
        // Returns { rows, supported }: supported=false when the backend has no
        // deployedTo query (CE mirror lag) so the page can say so instead of
        // showing an empty table.
        async fetchDeployedTo (context : any, componentUuid : string) {
            try {
                const response = await graphqlClient.query({
                    query: graphqlQueries.DeployedToGql,
                    variables: { componentUuid },
                    fetchPolicy: 'no-cache'
                })
                return { rows: response.data.deployedTo || [], supported: true }
            } catch (err: any) {
                if (classifyGraphqlError(err) === 'validation') {
                    console.error('deployedTo query not available on this backend', err)
                    return { rows: [], supported: false }
                }
                throw err
            }
        },
        async fetchPerspectives (context : any, orgUuid : string) {
            try {
                const response = await graphqlClient.query({
                    query: gql`
                        query perspectives($org: ID!) {
                            perspectives(org: $org) {
                                uuid
                                name
                                org
                                type
                            }
                        }`,
                    variables: {
                        org: orgUuid
                    },
                    fetchPolicy: 'no-cache'
                })
                context.commit('SET_PERSPECTIVES', response.data.perspectives || [])
            } catch (error) {
                console.error('Error fetching perspectives:', error)
                context.commit('SET_PERSPECTIVES', [])
            }
        },   
        async fetchReleaseById (context : any, params : any) {
            const variables = { releaseID: params.release, orgID: params.org }
            let response: any
            if (params.light) {
                response = await graphqlClient.query({
                    query: graphqlQueries.SingleReleaseGqlLight,
                    variables,
                    fetchPolicy: 'no-cache'
                })
            } else {
                const send = (query: any) => graphqlClient.query({ query, variables, fetchPolicy: 'no-cache' })
                if (params.product) {
                    const sent = await sendWithLatchedTiers<any>({
                        tiers: [
                            { doc: graphqlQueries.SingleReleaseProductGql, latch: releaseBomScanLatch(context) },
                            { doc: graphqlQueries.SingleReleaseProductGqlWithoutBomScan, latch: artifactScanStateLatch(context) }
                        ],
                        core: graphqlQueries.SingleReleaseProductGqlCore,
                        send
                    })
                    response = sent.data
                } else {
                    const sent = await sendWithLatchedFallback<any>({
                        preferred: graphqlQueries.SingleReleaseGql,
                        fallback: graphqlQueries.SingleReleaseGqlCore,
                        send,
                        latch: artifactScanStateLatch(context)
                    })
                    response = sent.data
                }
            }
            const release = params.light
                ? response.data.release
                : await withIncompleteScanReasons(graphqlClient, response.data.release, params.org, !!params.product)
            context.commit('ADD_RELEASE', release)
            return release
        },
        // The releases a product pins, and theirs, with their artifacts only (the Underlying Artifacts tab).
        async fetchUnderlyingArtifacts (context : any, params : any) {
            const sent = await sendWithLatchedFallback<any>({
                preferred: graphqlQueries.UnderlyingArtifactsGql,
                fallback: graphqlQueries.UnderlyingArtifactsGqlCore,
                send: (query: any) => graphqlClient.query({ query, variables: { releaseID: params.release, orgID: params.org }, fetchPolicy: 'no-cache' }),
                latch: artifactScanStateLatch(context)
            })
            return withIncompleteScanReasons(graphqlClient, sent.data.data.release, params.org, true)
        },
        async fetchReleaseType (context : any, params : any) {
            const response = await graphqlClient.query({
                query: graphqlQueries.SingleReleaseTypeDetectGql,
                variables: { releaseID: params.release, orgID: params.org },
                fetchPolicy: 'no-cache'
            })
            return response.data.release
        },
        async fetchReleaseInProducts (context: any, params: any) {
            const response = await graphqlClient.query({
                query: graphqlQueries.FetchReleaseInProductsGql,
                variables: { releaseID: params.release, orgID: params.org },
                fetchPolicy: 'no-cache'
            })
            return response.data.release?.inProducts || []
        },
        async updateBranch (context: any, brProps: any) {
            const dependencies = dependencyInputs(brProps.dependencies)
            let dependencyPatterns = []
            if (brProps.dependencyPatterns && brProps.dependencyPatterns.length) {
                dependencyPatterns = brProps.dependencyPatterns.map((p: any) => {
                    return {
                        uuid: p.uuid,
                        pattern: p.pattern,
                        targetBranchName: p.targetBranchName,
                        defaultStatus: p.defaultStatus,
                        fallbackToBase: p.fallbackToBase
                    }
                })
            }
            const branchUpdObject = {
                uuid: brProps.uuid,
                name: brProps.name,
                vcs: brProps.vcs,
                vcsBranch: brProps.vcsBranch,
                versionSchema: brProps.versionSchema,
                metadata: brProps.metadata,
                dependencies: dependencies,
                dependencyPatterns: dependencyPatterns,
                autoIntegrate: brProps.autoIntegrate,
                type: brProps.type,
                marketingVersionSchema: brProps.marketingVersionSchema,
                findingAnalyticsParticipation: brProps.findingAnalyticsParticipation
            }
            const data = await graphqlClient.mutate({
                mutation: graphqlQueries.BranchGqlMutate,
                variables: {
                    'br': branchUpdObject
                }
            })
            context.commit('ADD_BRANCH', data.data.updateBranch)
            return data.data.updateBranch
        },
        async updateInstance (context: any, instanceProps: any) {
            let instProducts = []
            if (instanceProps.productPlans && instanceProps.productPlans.length) {
                instProducts = instanceProps.productPlans.map((p: any) => {
                    return {
                        featureSet: p.featureSet,
                        type: p.type,
                        release: p.matchedRelease,
                        namespace: p.namespace,
                        targetRelease: p.targetRelease,
                        identifier: p.identifier,
                        configuration: p.configuration,
                        alertsEnabled: p.alertsEnabled
                    }
                })
            }
            if (instanceProps.updProducts && instanceProps.updProducts.length) {
                let instProductsAdd = instanceProps.updProducts.map((p: any) => {
                    return {
                        featureSet: p.featureSet,
                        type: p.type,
                        release: p.matchedRelease,
                        namespace: namespaceOrDefault(p.namespace),
                        targetRelease: p.targetRelease,
                        identifier: p.identifier,
                        configuration: p.configuration,
                        alertsEnabled: p.alertsEnabled
                    }
                })
                instProducts = instProducts.concat(instProductsAdd)
            }
            let instComponents = []
            if (instanceProps.releases && instanceProps.releases.length) {
                instComponents = instanceProps.releases.map((r: any) => {
                    return {
                        timeSent: r.timeSent,
                        release: r.release,
                        artifact: r.artifact,
                        type: r.type,
                        namespace: r.namespace,
                        properties: r.properties,
                        state: r.state,
                        replicas: r.replicas ? r.replicas.map((rep: any) => ({ id: rep.id, state: rep.state })) : r.replicas,
                        partOf: r.partOf
                    }
                })
            }
            let instTargetReleases = []
            if (instanceProps.targetReleases && instanceProps.targetReleases.length) {
                instTargetReleases = instanceProps.targetReleases.map((r: any) => {
                    return {
                        timeSent: r.timeSent,
                        release: r.release,
                        artifact: r.artifact,
                        type: r.type,
                        namespace: r.namespace,
                        properties: r.properties,
                        state: r.state,
                        replicas: r.replicas ? r.replicas.map((rep: any) => ({ id: rep.id, state: rep.state })) : r.replicas
                    }
                })
            }
            let instProperties: any[] = []
            if (instanceProps.properties && instanceProps.properties.length) {
                instProperties = instanceProps.properties.map((p: any) => {
                    return {
                        uuid: p.uuid,
                        type: p.type,
                        value: p.value,
                        namespace: p.namespace,
                        product: p.product
                    }
                })
            }
            let instUpdObject = {
                uuid: instanceProps.uuid,
                uri: instanceProps.uri,
                org: instanceProps.org,
                properties: instProperties,
                releases: instComponents,
                targetReleases: instTargetReleases,
                environment: instanceProps.environment,
                products: instProducts,
                notes: instanceProps.notes,
                name: instanceProps.name
            }
            let data = await graphqlClient.mutate({
                mutation: gql`
                    mutation updateInstance($inst: InstanceInput!) {
                        updateInstance(instance:$inst) {
                            ${graphqlQueries.InstanceCoreGqlData}
                        }
                    }`,
                variables: {
                    'inst': instUpdObject
                }
            })
            context.commit('ADD_INSTANCE', data.data.updateInstance)
            return data.data.updateInstance
        },
        async updateComponent (context : any, component : any) {
            // Trim segments and drop empties — symmetry with org / perspective save paths,
            // and the server rejects leading/trailing whitespace anyway.
            const trimmedSegments = Array.isArray(component.sidAuthoritySegments)
                ? component.sidAuthoritySegments
                    .map((s: any) => (s ?? '').toString().trim())
                    .filter((s: string) => s.length > 0)
                : null
            // The read query returns `scope` and Apollo adds `__typename` to triggers;
            // neither field exists on the matching Input types, so the mutation rejects
            // with 400 if we send them through. Strip on every save path here, not just
            // in saveTriggers, so non-trigger updates (e.g. assigning an approval policy
            // while local triggers exist) don't fail.
            const stripTriggerFields = (triggers: any[]) => {
                if (!Array.isArray(triggers)) return triggers
                return triggers.map((t: any) => {
                    const c: any = { ...t }
                    delete c.__typename
                    delete c.scope
                    // Client-side `temp-…` UUIDs track unsaved triggers; server assigns real ones.
                    if (typeof c.uuid === 'string' && c.uuid.startsWith('temp-')) c.uuid = ''
                    if (Array.isArray(c.outputEvents)) {
                        c.outputEvents = c.outputEvents.map((oe: any) => {
                            if (typeof oe === 'string') return oe
                            const co = { ...oe }
                            delete co.__typename
                            delete co.scope
                            return co
                        })
                    }
                    return c
                })
            }
            const compUpdObject = {
                uuid: component.uuid,
                name: component.name,
                kind: component.kind,
                versionSchema: component.versionSchema,
                vcs: component.vcs,
                repoPath: component.repoPath,
                featureBranchVersioning: component.featureBranchVersioning,
                marketingVersionSchema: component.marketingVersionSchema,
                versionType: component.versionType,
                branchSuffixMode: component.branchSuffixMode || 'INHERIT',
                approvalPolicy: component.approvalPolicy,
                clearApprovalPolicy: component.clearApprovalPolicy || false,
                outputTriggers: stripTriggerFields(component.outputTriggers),
                releaseInputTriggers: stripTriggerFields(component.releaseInputTriggers),
                globalInputEventRefs: component.globalInputEventRefs?.map(({ uuid, disabled, overrideOutputEventsLocally, outputEventsOverride }: any) => ({ uuid, disabled: disabled || false, overrideOutputEventsLocally: overrideOutputEventsLocally || false, outputEventsOverride: outputEventsOverride || [] })),
                identifiers: component.identifiers?.map(({ idType, idValue }: any) => ({ idType, idValue })),
                authentication: component.authentication ? { login: component.authentication.login, password: component.authentication.password, type: component.authentication.type } : null,
                // INHERIT explicitly clears any prior override (server normalizes to null).
                sidPurlOverride: component.sidPurlOverride || 'INHERIT',
                sidAuthoritySegments: trimmedSegments,
                isInternal: component.isInternal || null,
                // Of the PEOPLE fields on a component, team/approvers are
                // read-only derived and contacts ({name, contact}) is the only
                // writeable one left. Strip Apollo's __typename off contacts so
                // the ComponentContactInput type matches.
                // Fall back to undefined (not []) when the field is absent: the
                // server reads null as "leave unchanged", so a partially-loaded
                // component can't accidentally clear contacts the operator never
                // touched. A real clear arrives as an actual empty array.
                // `leads` is deliberately never sent -- the editor for it was
                // removed in favour of Owner, and omitting it leaves any stored
                // value intact rather than silently clearing it.
                contacts: Array.isArray(component.contacts)
                    ? component.contacts.map(({ name, contact }: any) => ({ name, contact }))
                    : undefined,
                // Owner set/clear staged in component settings. null owner is
                // "leave unchanged" server-side; removal is the explicit flag.
                owner: component.owner
                    ? { ownerType: component.owner.ownerType, ownerRef: component.owner.ownerRef }
                    : null,
                clearOwner: component.clearOwner || false
            }
            // TPF-62: the revision the settings form was read at, when the caller sends one; the
            // server then refuses the save if the component changed since. Never sent as null.
            const data = await graphqlClient.mutate({
                mutation: graphqlQueries.ComponentMutate,
                variables: {
                    'component': withExpectedRevision(compUpdObject,
                        typeof component.expectedRevision === 'number' ? component.expectedRevision : null)
                }
            })
            context.commit('ADD_UPDATE_COMPONENT', data.data.updateComponent)
            return data.data.updateComponent
        },
        async updateComponentResourceGroup (context : any, component : any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation updateComponentResourceGroup($componentUuid: ID!, $resourceGroup: ID!) {
                        updateComponentResourceGroup(componentUuid: $componentUuid, resourceGroup: $resourceGroup) {
                            ${graphqlQueries.ComponentFullData}
                        }
                    }`,
                variables: {
                    componentUuid: component.uuid,
                    resourceGroup: component.resourceGroup
                }
            })
            context.commit('ADD_UPDATE_COMPONENT', data.data.updateComponentResourceGroup)
            return data.data.updateComponentResourceGroup
        },
        async setComponentVisibility (context : any, component : any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation setComponentVisibility($componentUuid: ID!, $visibility: VisibilitySetting!) {
                        setComponentVisibility(componentUuid: $componentUuid, visibility: $visibility) {
                            ${graphqlQueries.ComponentFullData}
                        }
                    }`,
                variables: {
                    componentUuid: component.uuid,
                    visibility: component.visibilitySetting
                }
            })
            context.commit('ADD_UPDATE_COMPONENT', data.data.setComponentVisibility)
            return data.data.setComponentVisibility
        },
        async archiveOrganization (context: any, params: any) {
            const archived = await graphqlClient.mutate({
                mutation: gql`
                    mutation archiveOrganization($orgUuid: ID!) {
                        archiveOrganization(orgUuid: $orgUuid)
                    }`,
                variables: {
                    orgUuid: params.orgUuid
                }
            })
            return archived
        },
        async archiveInstance (context: any, params: any) {
            const archived = await graphqlClient.mutate({
                mutation: gql`
                    mutation archiveInstance($instanceUuid: ID!) {
                        archiveInstance(instanceUuid: $instanceUuid)
                    }`,
                variables: {
                    instanceUuid: params.instanceUuid,
                    orgUuid: params.orgUuid
                }
            })
            if (archived) {
                // reload instances
                await store.dispatch('fetchInstances', params.orgUuid)
            }
            return archived
        },
        async archiveComponent (context: any, params:any) {
            const archived = await graphqlClient.mutate({
                mutation: gql`
                    mutation archiveComponent($componentUuid: ID!) {
                        archiveComponent(componentUuid: $componentUuid)
                    }`,
                variables: {
                    componentUuid: params.componentUuid,
                    orgUuid: params.orgUuid
                }
            })
            if (archived) {
                // reload components and products
                await store.dispatch('fetchComponents', params.orgUuid)
                await store.dispatch('fetchProducts', params.orgUuid)
            }
            return archived
        },
        async fetchVcsRepos (context: any, payload: string | { org: string, forceRefresh?: boolean }) {
            // Support both string org and object payload for backwards compatibility
            const org = typeof payload === 'string' ? payload : payload.org
            const forceRefresh = typeof payload === 'object' ? payload.forceRefresh : false
            
            const response = await graphqlClient.query({
                query: gql`
                    query listVcsReposOfOrganization($orgUuid: ID!) {
                        listVcsReposOfOrganization(orgUuid: $orgUuid) {
                            uuid
                            name
                            org
                            uri
                            type
                        }
                    }`,
                variables: {
                    orgUuid: org
                },
                fetchPolicy: forceRefresh ? 'network-only' : 'cache-first'
            })
            context.commit('SET_VCS_REPOS', response.data.listVcsReposOfOrganization)
            return response.data.listVcsReposOfOrganization
        },
        async fetchVcsRepo (context: any, vcs: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query vcsRepository($vcs: ID!) {
                        vcsRepository(vcs: $vcs) {
                            uuid
                            name
                            org
                            uri
                            type
                            outputTriggers {
                                uuid
                                name
                                type
                                integration
                                vcs
                                schedule
                                eventType
                                clientPayload
                                celClientPayload
                                checkName
                            }
                        }
                    }`,
                variables: {
                    vcs
                },
                fetchPolicy: 'no-cache'
            })
            context.commit('ADD_VCS_REPO', response.data.vcsRepository)
            return response.data.vcsRepository
        },
        async setVcsRepoOutputTriggers (context: any, payload: { vcsUuid: string, triggers: any[] }) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation setVcsRepositoryOutputTriggers($vcsUuid: ID!, $triggers: [ReleaseOutputEventInput!]!) {
                        setVcsRepositoryOutputTriggers(vcsUuid: $vcsUuid, triggers: $triggers) {
                            uuid
                            name
                            org
                            uri
                            type
                            outputTriggers {
                                uuid
                                name
                                type
                                integration
                                vcs
                                schedule
                                eventType
                                clientPayload
                                celClientPayload
                                checkName
                            }
                        }
                    }`,
                variables: {
                    vcsUuid: payload.vcsUuid,
                    triggers: payload.triggers
                }
            })
            context.commit('ADD_VCS_REPO', data.data.setVcsRepositoryOutputTriggers)
            return data.data.setVcsRepositoryOutputTriggers
        },
        async fetchOrgValidationTriggerRules (context: any, orgUuid: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query orgValidationTriggerRules {
                        organizations {
                            uuid
                            globalPrValidationTriggerRules {
                                name
                                uriPattern
                                trigger {
                                    uuid
                                    name
                                    type
                                    integration
                                    schedule
                                    checkName
                                }
                            }
                        }
                    }`,
                fetchPolicy: 'no-cache'
            })
            const orgs = response.data.organizations || []
            const found = orgs.find((o: any) => o.uuid === orgUuid)
            return found?.globalPrValidationTriggerRules || []
        },
        async setGlobalPrValidationTriggerRules (context: any, payload: { orgUuid: string, rules: any[] }) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation setGlobalPrValidationTriggerRules($orgUuid: ID!, $rules: [GlobalPrValidationTriggerRuleInput!]!) {
                        setGlobalPrValidationTriggerRules(orgUuid: $orgUuid, rules: $rules) {
                            uuid
                            globalPrValidationTriggerRules {
                                name
                                uriPattern
                                trigger {
                                    uuid
                                    name
                                    type
                                    integration
                                    schedule
                                    checkName
                                }
                            }
                        }
                    }`,
                variables: { orgUuid: payload.orgUuid, rules: payload.rules }
            })
            return data.data.setGlobalPrValidationTriggerRules.globalPrValidationTriggerRules || []
        },
        async fetchEffectivePrValidationTrigger (context: any, vcsUuid: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query vcsRepository($vcs: ID!) {
                        vcsRepository(vcs: $vcs) {
                            uuid
                            effectivePrValidationTrigger {
                                source
                                ruleName
                                alsoMatchedRuleNames
                                staleRuleNames
                                trigger {
                                    uuid
                                    name
                                    type
                                    integration
                                    schedule
                                    checkName
                                }
                            }
                        }
                    }`,
                variables: { vcs: vcsUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.vcsRepository?.effectivePrValidationTrigger || null
        },
        async fetchOrgApprovalPolicyRules (context: any, orgUuid: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query orgApprovalPolicyRules {
                        organizations {
                            uuid
                            globalApprovalPolicyRules {
                                name
                                namePattern
                                componentType
                                approvalPolicy
                                approvalPolicyDetails {
                                    uuid
                                    policyName
                                    status
                                }
                            }
                        }
                    }`,
                fetchPolicy: 'no-cache'
            })
            const orgs = response.data.organizations || []
            const found = orgs.find((o: any) => o.uuid === orgUuid)
            return found?.globalApprovalPolicyRules || []
        },
        // Action guards -- read per scope, written wholesale per scope. The three
        // mutations replace the whole list for their scope, because a guard list is a
        // policy document and a partial write is how two editors lose one version.
        async fetchOrgActionGuards (context: any, orgUuid: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query orgActionGuards {
                        organizations {
                            uuid
                            settings {
                                actionGuards { name action cel mode namePattern }
                            }
                        }
                    }`,
                fetchPolicy: 'no-cache'
            })
            const orgs = response.data.organizations || []
            const found = orgs.find((o: any) => o.uuid === orgUuid)
            return found?.settings?.actionGuards || []
        },
        async setOrgActionGuards (context: any, payload: { orgUuid: string, guards: any[] }) {
            const { data } = await graphqlClient.mutate({
                mutation: gql`
                    mutation setOrgActionGuards($orgUuid: ID!, $guards: [ActionGuardInput!]!) {
                        setOrgActionGuards(orgUuid: $orgUuid, guards: $guards) {
                            uuid
                            settings {
                                actionGuards { name action cel mode namePattern }
                            }
                        }
                    }`,
                variables: { orgUuid: payload.orgUuid, guards: payload.guards }
            })
            return data.setOrgActionGuards.settings?.actionGuards || []
        },
        async fetchPerspectiveActionGuards (context: any, payload: { orgUuid: string, perspectiveUuid: string }) {
            const response = await graphqlClient.query({
                query: gql`
                    query perspectiveActionGuards($org: ID!) {
                        perspectives(org: $org) {
                            uuid
                            actionGuards { name action cel mode namePattern }
                        }
                    }`,
                variables: { org: payload.orgUuid },
                fetchPolicy: 'no-cache'
            })
            const found = (response.data.perspectives || []).find((p: any) => p.uuid === payload.perspectiveUuid)
            return found?.actionGuards || []
        },
        async setPerspectiveActionGuards (context: any, payload: { perspectiveUuid: string, guards: any[] }) {
            const { data } = await graphqlClient.mutate({
                mutation: gql`
                    mutation setPerspectiveActionGuards($uuid: ID!, $guards: [ActionGuardInput!]!) {
                        setPerspectiveActionGuards(uuid: $uuid, guards: $guards) {
                            uuid
                            actionGuards { name action cel mode namePattern }
                        }
                    }`,
                variables: { uuid: payload.perspectiveUuid, guards: payload.guards }
            })
            return data.setPerspectiveActionGuards.actionGuards || []
        },
        // --- Build integrity: locks, attestations, recognition ---------------------------
        async fetchLocks (context: any, orgUuid: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query locks($orgUuid: ID!) {
                        locks(orgUuid: $orgUuid) {
                            uuid scope branch branchName component componentName status reason origin
                            outputEvent droppedCauses unlockLevel attestationRequirement
                            escalatedLevel effectiveLevel raisedAt releasedAt releaseAttestation
                            causes { subjectType subjectUuid detail }
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.locks || []
        },
        async fetchIntegrityInbox (context: any, orgUuid: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query integrityInbox($orgUuid: ID!) {
                        integrityInbox(orgUuid: $orgUuid) {
                            activeLocks {
                                uuid scope branch branchName component componentName status reason
                                origin droppedCauses unlockLevel attestationRequirement
                                effectiveLevel raisedAt
                                causes { subjectType subjectUuid detail }
                            }
                            escalatedLocks { uuid reason effectiveLevel componentName branchName }
                            unrecognizedCommits {
                                sourceCodeEntry commit component componentName detail claimState
                            }
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.integrityInbox
        },
        async fetchAttestations (context: any, payload: { orgUuid: string, subjectType: string, subjectUuid: string }) {
            const response = await graphqlClient.query({
                query: gql`
                    query attestations($orgUuid: ID!, $subjectType: AttestationSubjectType!, $subjectUuid: ID!) {
                        attestations(orgUuid: $orgUuid, subjectType: $subjectType, subjectUuid: $subjectUuid) {
                            uuid type verdict note actorType actorUuid agentSession override status
                            revokeReason createdDate
                            subjectRef { componentName commit version }
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.attestations || []
        },
        async lockComponent (context: any, payload: { componentUuid: string, reason: string, unlockLevel?: string, attestationRequirement?: string }) {
            const { data } = await graphqlClient.mutate({
                mutation: gql`
                    mutation lockComponent($componentUuid: ID!, $reason: String!, $unlockLevel: UnlockLevel,
                            $attestationRequirement: AttestationRequirement) {
                        lockComponent(componentUuid: $componentUuid, reason: $reason,
                                unlockLevel: $unlockLevel, attestationRequirement: $attestationRequirement) {
                            uuid status reason
                        }
                    }`,
                variables: payload
            })
            return data.lockComponent
        },
        async lockBranch (context: any, payload: { branchUuid: string, reason: string, unlockLevel?: string, attestationRequirement?: string }) {
            const { data } = await graphqlClient.mutate({
                mutation: gql`
                    mutation lockBranch($branchUuid: ID!, $reason: String!, $unlockLevel: UnlockLevel,
                            $attestationRequirement: AttestationRequirement) {
                        lockBranch(branchUuid: $branchUuid, reason: $reason,
                                unlockLevel: $unlockLevel, attestationRequirement: $attestationRequirement) {
                            uuid status reason
                        }
                    }`,
                variables: payload
            })
            return data.lockBranch
        },
        async releaseLock (context: any, payload: { orgUuid: string, lockUuid: string, reason: string, override?: boolean }) {
            const { data } = await graphqlClient.mutate({
                mutation: gql`
                    mutation releaseLock($orgUuid: ID!, $lockUuid: ID!, $reason: String!, $override: Boolean) {
                        releaseLock(orgUuid: $orgUuid, lockUuid: $lockUuid, reason: $reason, override: $override) {
                            uuid status releasedAt
                        }
                    }`,
                variables: payload
            })
            return data.releaseLock
        },
        async attest (context: any, payload: { subjectType: string, subjectUuid: string, verdict: string, note?: string }) {
            const { data } = await graphqlClient.mutate({
                mutation: gql`
                    mutation attest($subjectType: AttestationSubjectType!, $subjectUuid: ID!,
                            $verdict: AttestationVerdict!, $note: String) {
                        attest(subjectType: $subjectType, subjectUuid: $subjectUuid, verdict: $verdict, note: $note) {
                            uuid verdict note actorType createdDate
                        }
                    }`,
                variables: payload
            })
            return data.attest
        },
        async revokeAttestation (context: any, payload: { uuid: string, reason: string }) {
            const { data } = await graphqlClient.mutate({
                mutation: gql`
                    mutation revokeAttestation($uuid: ID!, $reason: String!) {
                        revokeAttestation(uuid: $uuid, reason: $reason) {
                            uuid status
                        }
                    }`,
                variables: payload
            })
            return data.revokeAttestation
        },
        async fetchComponentActionGuards (context: any, componentUuid: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query componentActionGuards($componentUuid: ID!) {
                        component(componentUuid: $componentUuid) {
                            uuid
                            actionGuards { name action cel mode namePattern }
                        }
                    }`,
                variables: { componentUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.component?.actionGuards || []
        },
        async setComponentActionGuards (context: any, payload: { componentUuid: string, guards: any[] }) {
            const { data } = await graphqlClient.mutate({
                mutation: gql`
                    mutation setComponentActionGuards($componentUuid: ID!, $guards: [ActionGuardInput!]!) {
                        setComponentActionGuards(componentUuid: $componentUuid, guards: $guards) {
                            uuid
                            actionGuards { name action cel mode namePattern }
                        }
                    }`,
                variables: { componentUuid: payload.componentUuid, guards: payload.guards }
            })
            return data.setComponentActionGuards.actionGuards || []
        },
        async fetchOrgTeamAssignmentRules (context: any, orgUuid: string) {
            // organizations (plural, no args) is the resolver the org-settings
            // surfaces use -- the single-org organization(orgUuid:) query returns
            // null here. Same shape as fetchOrgApprovalPolicyRules above.
            const response = await graphqlClient.query({
                query: gql`
                    query orgTeamAssignmentRules {
                        organizations {
                            uuid
                            globalTeamAssignmentRules { name namePattern componentType ownerTeam }
                        }
                    }`,
                fetchPolicy: 'no-cache'
            })
            const orgs = response.data.organizations || []
            return orgs.find((o: any) => o.uuid === orgUuid)?.globalTeamAssignmentRules || []
        },
        async setGlobalTeamAssignmentRules (context: any, payload: { orgUuid: string, rules: any[] }) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation setGlobalTeamAssignmentRules($orgUuid: ID!, $rules: [GlobalTeamAssignmentRuleInput!]!) {
                        setGlobalTeamAssignmentRules(orgUuid: $orgUuid, rules: $rules) {
                            uuid
                            globalTeamAssignmentRules { name namePattern componentType ownerTeam }
                        }
                    }`,
                variables: { orgUuid: payload.orgUuid, rules: payload.rules }
            })
            return data.data.setGlobalTeamAssignmentRules.globalTeamAssignmentRules || []
        },
        async setGlobalApprovalPolicyRules (context: any, payload: { orgUuid: string, rules: any[] }) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation setGlobalApprovalPolicyRules($orgUuid: ID!, $rules: [GlobalApprovalPolicyRuleInput!]!) {
                        setGlobalApprovalPolicyRules(orgUuid: $orgUuid, rules: $rules) {
                            uuid
                            globalApprovalPolicyRules {
                                name
                                namePattern
                                componentType
                                approvalPolicy
                                approvalPolicyDetails {
                                    uuid
                                    policyName
                                    status
                                }
                            }
                        }
                    }`,
                variables: { orgUuid: payload.orgUuid, rules: payload.rules }
            })
            return data.data.setGlobalApprovalPolicyRules.globalApprovalPolicyRules || []
        },
        async fetchEffectiveApprovalPolicy (context: any, componentUuid: NonNullable<string>) {
            // Rules section in ComponentView renders from this payload when
            // the policy is assigned via an org rule (no
            // updatedComponent.approvalPolicyDetails). Mirror the fields the
            // tab needs so users can opt-out of rules / override actions
            // without a separate query.
            const response = await graphqlClient.query({
                query: gql`
                    query component($componentUuid: ID!) {
                        component(componentUuid: $componentUuid) {
                            uuid
                            effectiveApprovalPolicy {
                                source
                                approvalPolicy
                                ruleName
                                alsoMatchedRuleNames
                                perComponentPolicyArchived
                                approvalPolicyDetails {
                                    uuid
                                    policyName
                                    status
                                    globalInputEvents {
                                        uuid
                                        name
                                        celExpression
                                        outputEvents
                                        outputEventsOnFalse
                                        enabled
                                        preconditionCelExpression
                                    }
                                    globalOutputEvents {
                                        uuid
                                        name
                                        type
                                    }
                                }
                            }
                        }
                    }`,
                variables: { componentUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.component?.effectiveApprovalPolicy || null
        },
        async listApprovalPoliciesOfOrg (context: any, orgUuid: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query approvalPoliciesOfOrg($orgUuid: ID!) {
                        approvalPoliciesOfOrg(orgUuid: $orgUuid) {
                            uuid policyName status
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'network-only'
            })
            return response.data.approvalPoliciesOfOrg || []
        },
        async fetchPullRequestsOfOrg (context: any, payload: string | { org: string, states?: string[] }) {
            const org = typeof payload === 'string' ? payload : payload.org
            const states = typeof payload === 'string' ? undefined : payload.states
            const response = await graphqlClient.query({
                query: gql`
                    query pullRequestsOfOrg($orgUuid: ID!, $states: [String!]) {
                        pullRequestsOfOrg(orgUuid: $orgUuid, states: $states) {
                            uuid
                            org
                            targetVcsRepository
                            sourceVcsRepository
                            identity
                            state
                            title
                            sourceBranchName
                            targetBranchName
                            endpoint
                            commits
                            prCreatedDate
                            closedDate
                            mergedDate
                            createdDate
                            currentValidationState
                        }
                    }`,
                variables: { orgUuid: org, states },
                fetchPolicy: 'no-cache'
            })
            return response.data.pullRequestsOfOrg
        },
        async fetchPullRequest (context: any, prUuid: NonNullable<string>) {
            const response = await graphqlClient.query({
                query: gql`
                    query pullRequest($prUuid: ID!) {
                        pullRequest(prUuid: $prUuid) {
                            uuid
                            org
                            targetVcsRepository
                            sourceVcsRepository
                            identity
                            state
                            title
                            sourceBranchName
                            targetBranchName
                            endpoint
                            commits
                            prCreatedDate
                            closedDate
                            mergedDate
                            createdDate
                            prValidationEvents {
                                date
                                validationState
                                comment
                                sourceCodeEntry
                                attributedReleases
                            }
                            releaseValidationEvents {
                                release
                                date
                                validationResult
                            }
                            commitDetails {
                                uuid
                                commit
                                commitMessage
                                commitAuthor
                                commitEmail
                                vcsUuid
                                vcsBranch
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
                            }
                            attributedReleases {
                                uuid
                                version
                                lifecycle
                                component
                                componentDetails {
                                    uuid
                                    name
                                    type
                                }
                                createdDate
                            }
                            validatedReleaseDetails {
                                uuid
                                version
                                component
                                componentDetails {
                                    uuid
                                    name
                                }
                            }
                            agents {
                                uuid
                                name
                                iconKind
                                color
                                agentIdentity
                                model {
                                    name
                                    version
                                    publisher
                                }
                            }
                        }
                    }`,
                variables: { prUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.pullRequest
        },
        async updateVcsRepo (context: any, vcsRepoProps: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation updateVcsRepository($vcsUuid: ID!, $name: String, $uri: String){
                        updateVcsRepository(vcsUuid: $vcsUuid, name: $name, uri: $uri) {
                            uuid
                            name
                            org
                            uri
                            type
                        }
                    }`,
                variables: {
                    vcsUuid: vcsRepoProps.uuid,
                    name: vcsRepoProps.name,
                    uri: vcsRepoProps.uri
                }
            })
            context.commit('ADD_VCS_REPO', data.data.updateVcsRepository)
            return data.data.updateVcsRepository
        },
        async archiveVcsRepo (context: any, vcsRepoProps: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation archiveVcsRepository($vcsUuid: ID!){
                        archiveVcsRepository(vcsUuid: $vcsUuid)
                    }`,
                variables: {
                    vcsUuid: vcsRepoProps.uuid
                }
            })
            if (data.data.archiveVcsRepository) {
                context.commit('REMOVE_VCS_REPO', vcsRepoProps.uuid)
            }
            return data.data.archiveVcsRepository
        },
        async createInstance (context: any, instanceProps: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation createInstance($orgUuid: ID!, $uri: String!, $name: String, $instanceType: InstanceType!, $namespace: String, $environment: String, $clusterId: ID) {
                        createInstance(orgUuid: $orgUuid, uri: $uri, name: $name, instanceType: $instanceType, namespace: $namespace, environment: $environment, clusterId: $clusterId) {
                            ${graphqlQueries.InstanceGqlData}
                        }
                    }`,
                variables: {
                    orgUuid: instanceProps.org,
                    uri: instanceProps.uri,
                    environment: instanceProps.environment,
                    name: instanceProps.name,
                    instanceType: instanceProps.instanceType,
                    namespace: instanceProps.namespace,
                    clusterId: instanceProps.clusterId
                }
            })
            data.data.createInstance.revision = -1
            context.commit('ADD_INSTANCE', data.data.createInstance)
            return data.data.createInstance
        },
        async createInstanceFromDto (context: any, instanceProps: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation createInstanceFromDto($inst: CreateInstanceInput!) {
                        createInstanceFromDto(instance: $inst) {
                            ${graphqlQueries.InstanceGqlData}
                        }
                    }`,
                variables: {
                    inst: instanceProps   
                }
            })
            data.data.createInstanceFromDto.revision = -1
            context.commit('ADD_INSTANCE', data.data.createInstanceFromDto)
            return data.data.createInstanceFromDto
        },
        async spawnInstance (context: any, instInput: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation spawnInstance($instance: InstanceSpawnInput!) {
                        spawnInstance(instance: $instance) {
                            ${graphqlQueries.InstanceGqlData}
                        }
                    }`,
                variables: {
                    'instance': instInput
                }
            })
            data.data.spawnInstance.revision = -1
            context.commit('ADD_INSTANCE', data.data.spawnInstance)
            return data.data.spawnInstance
        },
        async createOrganization (context: any, name: string) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation createOrganization($name: String!) {
                        createOrganization(name: $name) {
                            uuid
                            name
                            approvalRoles {
                                id
                                displayView
                            }
                        }
                    }`,
                variables: {
                    name
                }
            })
            context.commit('ADD_ORGANIZATION', data.data.createOrganization)
            return data.data.createOrganization
        },
        async createVcsRepo (context: any, vcsProps: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation createVcsRepository($vcsRepository: VcsRepositoryInput!) {
                        createVcsRepository(vcsRepository: $vcsRepository) {
                            uuid
                            name
                            uri
                            type
                        }
                    }`,
                variables: {
                    vcsRepository: vcsProps
                }
            })
            context.commit('ADD_VCS_REPO', data.data.createVcsRepository)
            return data.data.createVcsRepository
        },
        async fetchInstance (context: any, instFetchProps: any) {
            if (!instFetchProps.revision) instFetchProps.revision = -1
            const variables: any = { instanceUuid: instFetchProps.id, revision: instFetchProps.revision }
            if (instFetchProps.stateType) variables.stateType = instFetchProps.stateType
            // core: skip DeployedRelease.releaseDetails on both release lists
            // (the per-row release fan-out that dominates the query); the
            // InstanceView tabs fetch those on demand via
            // fetchInstanceReleaseDetails. Either shape is committed to the
            // store under (uuid, revision); store readers of instanceById only
            // use the shallow row fields, so the two shapes are interchangeable
            // there. A reader that needs releaseDetails must fetch them itself.
            const response = await graphqlClient.query({
                query: instFetchProps.core ? graphqlQueries.InstanceCoreGql : graphqlQueries.InstanceGql,
                variables,
                fetchPolicy: 'no-cache'
            })
            response.data.instance.revision = instFetchProps.revision
            context.commit('ADD_INSTANCE', response.data.instance)
            return response.data.instance
        },
        // params.part is the Instance field to resolve with releaseDetails:
        // 'releases' (deployed) or 'targetReleases', or 'productReleases' for
        // the releases of the Product Releases table (plan targets and matched
        // actuals). Returns { release, releaseDetails } pairs for that part
        // only; the caller merges them onto the rows it already holds.
        async fetchInstanceReleaseDetails (context: any, params: { id: string, part: 'releases' | 'targetReleases' | 'productReleases' }) {
            const { data: instance } = await loadWithSchemaDriftFallback(graphqlClient as any, {
                fullQuery: graphqlQueries.InstanceReleaseDetailsGql[params.part],
                coreQuery: INSTANCE_RELEASE_DETAILS_GQL_CORE[params.part],
                variables: { instanceUuid: params.id },
                extractPath: (d: any) => d.instance,
                fetchPolicy: 'no-cache'
            })
            if (params.part === 'productReleases') return productReleasePairs(instance)
            return instance ? (instance[params.part] || []) : []
        },
        // DevOps dashboard reads. Neither is committed to the store: the status
        // rows are a widget-local roll-up, and the perspective's components are
        // only needed to scope them.
        async fetchInstanceStatus (context: any, orgUuid: string) {
            const response = await graphqlClient.query({
                query: graphqlQueries.InstanceStatusGql,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.instancesOfOrganization || []
        },
        async fetchComponentsOfPerspective (context: any, perspectiveUuid: string) {
            const response = await graphqlClient.query({
                query: graphqlQueries.ComponentsOfPerspectiveGql,
                variables: { perspectiveUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.componentsOfPerspective || []
        },
        async fetchInstances (context: any, id: string) {
            const response = await graphqlClient.query({
                query: graphqlQueries.InstancesGql,
                variables: { orgUuid: id },
                fetchPolicy: 'no-cache'
            })
            let instances = response.data.instancesOfOrganization
            instances.forEach((x: any) => {
                if (!x.revision) x.revision = -1
            })
            context.commit('SET_INSTANCES', instances)
            return instances
        },
        async getInstanceRevisionCycloneDx (context: any, params: any) {
            const { instanceUuid, revision, namespace, stateType } = params
            const response = await graphqlClient.query({
                query: gql`query getInstanceRevisionCycloneDxExportManual(
                        $instanceUuid: ID!, $revision: Int, $namespace: String, $stateType: InstanceStateType) {
                    getInstanceRevisionCycloneDxExportManual(
                        instanceUuid: $instanceUuid, revision: $revision, namespace: $namespace, stateType: $stateType)
                }`,
                variables: { instanceUuid, revision, namespace, stateType },
                fetchPolicy: 'no-cache'
            })
            return response.data.getInstanceRevisionCycloneDxExportManual
        },
        async fetchInstanceHistoryPlan (context: any, params: any) {
            const { instanceUuid, fromDate, toDate, changeType } = params
            const variables: any = { instanceUuid, fromDate, toDate }
            if (changeType && changeType !== 'ANY') variables.changeType = changeType
            const response = await graphqlClient.query({
                query: gql`query instanceHistoryPlanByDate($instanceUuid: ID!, $fromDate: DateTime!, $toDate: DateTime!, $changeType: InstancePlanChangeType) {
                    instanceHistoryPlanByDate(instanceUuid: $instanceUuid, fromDate: $fromDate, toDate: $toDate, changeType: $changeType) {
                        uuid instanceUuid revision date updateType updatedBy changeType
                    }
                }`,
                variables,
                fetchPolicy: 'no-cache'
            })
            return response.data.instanceHistoryPlanByDate
        },
        async fetchInstanceHistoryActual (context: any, params: any) {
            const { instanceUuid, fromDate, toDate, changeType } = params
            const variables: any = { instanceUuid, fromDate, toDate }
            if (changeType && changeType !== 'ANY') variables.changeType = changeType
            const response = await graphqlClient.query({
                query: gql`query instanceHistoryActualByDate($instanceUuid: ID!, $fromDate: DateTime!, $toDate: DateTime!, $changeType: InstanceActualChangeType) {
                    instanceHistoryActualByDate(instanceUuid: $instanceUuid, fromDate: $fromDate, toDate: $toDate, changeType: $changeType) {
                        uuid instanceUuid revision date updateType updatedBy changeType
                    }
                }`,
                variables,
                fetchPolicy: 'no-cache'
            })
            return response.data.instanceHistoryActualByDate
        },
        async fetchReleasesByOrgUuids (context: any, params: any) {
            if (params.releases && params.releases.length) {
                const response = await graphqlClient.query({
                    query: gql`
                        query FetchReleasesByOrgUuids($orgId: ID!, $releaseIds: [ID]) {
                            releases(orgFilter: $orgId, releaseFilter: $releaseIds) {
                                ${graphqlQueries.ChildReleaseGqlData}
                            }
                        }`,
                    variables: {
                        orgId: params.org,
                        releaseIds: params.releases
                    }
                })
                context.commit('ADD_RELEASES', response.data.releases)
                return response.data.releases
            } else {
                return []
            }
        },
        async fetchProperties (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query propertiesOfOrg($orgUuid: ID!) {
                        propertiesOfOrg(orgUuid: $orgUuid) {
                            uuid
                            name
                            org
                            dataType
                            targetType
                            defaultValue
                            createdType
                            lastUpdatedBy
                            createdDate
                        }
                    }`,
                variables: {
                    orgUuid: uuid
                }
            })
            context.commit('SET_PROPERTIES', response.data.propertiesOfOrg)
            return response.data.propertiesOfOrg
        },
        async createResourceGroup (context: any, appObj: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation createResourceGroup($orgUuid: ID!, $name: String!) {
                        createResourceGroup(orgUuid: $orgUuid, name: $name) {
                            uuid
                            org
                            name
                            protectedEnvironments
                        }
                    }`,
                variables: {
                    orgUuid: appObj.org,
                    name: appObj.name
                }
            })
            context.commit('ADD_RESOURCE_GROUP', data.data.createResourceGroup)
            return data.data.createResourceGroup
        },
        async fetchChangelogBetweenReleases (context: any, params: any) {
            const { fetchComponentChangelog } = await import('./utils/changelogQueries')
            return await fetchComponentChangelog({
                release1: params.release1,
                release2: params.release2,
                org: params.org,
                aggregated: params.aggregated || 'AGGREGATED',
                timeZone: params.timeZone || Intl.DateTimeFormat().resolvedOptions().timeZone
            })
        },
        async updateRelease (context: any, release: any) {
            let rlzUpdObject: any = {
                approvals: release.approvals,
                artifacts: release.artifacts,
                branch: release.branch,
                notes: release.notes,
                org: release.org,
                sourceCodeEntry: release.sourceCodeEntry,
                uuid: release.uuid,
                version: release.version,
                identifiers: (release.identifiers || []).map((x: any) => ({idType: x.idType, idValue: x.idValue}))
            }
            if (release.parentReleases && release.parentReleases.length) {
                console.log(release.parentReleases)
                rlzUpdObject.parentReleases = release.parentReleases.map((x: any) => {
                    console.log(x)
                    return {release: x.release}
                })
                console.log(rlzUpdObject.parentReleases)
            } else {
                rlzUpdObject.parentReleases = []
            }
            if (release.tags && release.tags.length) {
                rlzUpdObject.tags = release.tags.map((x:any) => ({key: x.key, value: x.value}))
            } else {
                rlzUpdObject.tags = []
            }
            const { data } = await sendWithLatchedFallback<any>({
                preferred: graphqlQueries.ReleaseGqlMutate,
                fallback: graphqlQueries.ReleaseGqlMutateCore,
                send: (mutation) => graphqlClient.mutate({ mutation, variables: { 'rel': rlzUpdObject } }),
                latch: artifactScanStateLatch(context)
            })
            context.commit('ADD_RELEASE', data.data.updateRelease)
            if(data.errors){
                return data.errors
            }
            return data.data.updateRelease
        },
        async updateReleaseTagsMeta (context: any, release: any) {
            const rlzUpdObject: any = {
                notes: release.notes,
                uuid: release.uuid,
                org: release.org
            }
            if (release.tags && release.tags.length) {
                rlzUpdObject.tags = release.tags.map((x:any) => ({key: x.key, value: x.value}))
            } else {
                rlzUpdObject.tags = []
            }
            const { data } = await sendWithLatchedFallback<any>({
                preferred: graphqlQueries.ReleaseTagsMetaGqlMutate,
                fallback: graphqlQueries.ReleaseTagsMetaGqlMutateCore,
                send: (mutation) => graphqlClient.mutate({ mutation, variables: { 'rel': rlzUpdObject } }),
                latch: artifactScanStateLatch(context)
            })
            context.commit('ADD_RELEASE', data.data.updateReleaseTagsMeta)
            if(data.errors){
                return data.errors
            }
            return data.data.updateReleaseTagsMeta
        },
        async updateArtifactTags (context: any, payload: any) {
            const tags = (payload.tags || []).map((x: any) => ({key: x.key, value: x.value}))
            const data = await graphqlClient.mutate({
                mutation: graphqlQueries.UpdateArtifactTagsGqlMutate,
                variables: {
                    'artifact': payload.artifactUuid,
                    'tags': tags
                }
            })
            if(data.errors){
                throw new Error(data.errors[0]?.message || 'Failed to update artifact tags')
            }
            return data.data.updateArtifactTags
        },
        async updateReleaseLifecycle (context: any, release: any) {
            const { data } = await sendWithLatchedFallback<any>({
                preferred: UPDATE_RELEASE_LIFECYCLE_GQL,
                fallback: UPDATE_RELEASE_LIFECYCLE_GQL_CORE,
                send: (mutation) => graphqlClient.mutate({
                    mutation,
                    variables: {
                        release: release.uuid,
                        newLifecycle: release.lifecycle
                    }
                }),
                latch: artifactScanStateLatch(context)
            })
            context.commit('ADD_RELEASE', data.data.updateReleaseLifecycle)
            if(data.errors){
                return data.errors
            }
            return data.data.updateReleaseLifecycle
        },
        async fetchUsers (context: any, params: any) {
            const orgUuid = typeof params === 'string' ? params : params.orgUuid
            const includeInactive = typeof params === 'string' ? undefined : params.includeInactive
            const includeCombinedPermissions = typeof params === 'string' ? false : (params.includeCombinedPermissions || false)
            
            const combinedPermissionsFragment = includeCombinedPermissions ? `
                            combinedUserOrgPermissions {
                                permissions {
                                    org
                                    scope
                                    object
                                    type
                                    meta
                                    approvals
                                    functions
                                }
                            }` : ''
            
            const response = await graphqlClient.query({
                query: gql`
                    query FetchUsers($orgUuid: ID!, $includeInactive: Boolean) {
                        users(orgUuid: $orgUuid, includeInactive: $includeInactive) {
                            uuid
                            name
                            email
                            status
                            githubId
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
                            ${combinedPermissionsFragment}
                        }
                    }
                `,
                variables: { orgUuid, includeInactive },
                fetchPolicy: 'no-cache'
            })
            context.commit('SET_USERS', response.data.users)
            return response.data.users
        },
        // The org's keys, enough to label a key actor (task t20261013-072815-31687). The server answers
        // org admins only and the caller asks only as one; a failure leaves the short-id labels, no notification.
        async fetchApiKeyRefsOfOrg (context: any, orgUuid: string) {
            try {
                const response = await graphqlClient.query({
                    query: gql`
                        query apiKeyRefsOfOrg($orgUuid: ID!) {
                            apiKeys(orgUuid: $orgUuid) {
                                uuid
                                type
                                declaredName
                                notes
                                status
                            }
                        }`,
                    variables: { orgUuid },
                    fetchPolicy: 'no-cache'
                })
                return response.data?.apiKeys || []
            } catch (err) {
                console.error(err)
                return []
            }
        },
        async updateUserName (context: any, name: string) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation updateUserName($name: String!) {
                        updateUserName(name: $name) {
                            ${graphqlQueries.UserData}
                        }
                    }`,
                variables: {
                    name
                }
            })
            context.commit('SET_MY_USER', withCombinedPermissionsOf(context.state.iam.user, response.data.updateUserName))
            return response.data.updateUserName
        },
        async approveRelease (context: any, approveProps: any) {
            return new Promise((resolve, reject) => {
                sendWithLatchedFallback<any>({
                    preferred: graphqlQueries.ApproveReleaseGqlMutate,
                    fallback: graphqlQueries.ApproveReleaseGqlMutateCore,
                    send: (mutation) => graphqlClient.mutate({
                        mutation,
                        variables: {
                            'release': approveProps.release,
                            'approvals': approveProps.approvals
                        }
                    }),
                    latch: artifactScanStateLatch(context)
                }).then(({ data }) => {
                    context.commit('ADD_RELEASE', data.data.approveReleaseManual)
                    resolve(data)
                }).catch(err => {
                    reject(err)
                })
            })
        },
        /**
         * Ask a release's rules to look at it again (Pro only).
         *
         * Rules run when a release changes, so a promotion a guard withheld stays withheld while
         * the reason clears elsewhere -- a dependency promoted, a lock released. Nothing about
         * this release changed, so nothing re-evaluates it.
         */
        async reevaluateReleaseTriggers (context: any, releaseUuid: string) {
            const { data: response } = await sendWithLatchedFallback<any>({
                preferred: REEVALUATE_RELEASE_TRIGGERS_GQL,
                fallback: REEVALUATE_RELEASE_TRIGGERS_GQL_CORE,
                send: (mutation) => graphqlClient.mutate({ mutation, variables: { release: releaseUuid } }),
                latch: artifactScanStateLatch(context)
            })
            const { data } = response
            context.commit('ADD_RELEASE', data.reevaluateReleaseTriggers)
            return data.reevaluateReleaseTriggers
        },
        async approveReleaseLegacy (context: any, approveProps: any) {
            return new Promise((resolve, reject) => {
                let constructedApprovals: any = {} // no nulls
                Object.keys(approveProps.approvals).forEach(k => {
                    if (approveProps.approvals[k] === true || approveProps.approvals[k] === false) {
                        constructedApprovals[k] = approveProps.approvals[k]
                    }
                })
                let approvePropsCopy = {
                    uuid: approveProps.uuid,
                    approvals: constructedApprovals,
                    productsForDisapproval: approveProps.productsForDisapproval
                }
                sendWithLatchedFallback<any>({
                    preferred: graphqlQueries.ApproveReleaseGqlMutate,
                    fallback: graphqlQueries.ApproveReleaseGqlMutateCore,
                    send: (mutation) => graphqlClient.mutate({
                        mutation,
                        variables: {
                            'rel': approvePropsCopy.uuid,
                            'appr': approvePropsCopy.approvals,
                            'productFilter': approvePropsCopy.productsForDisapproval
                        }
                    }),
                    latch: artifactScanStateLatch(context)
                }).then(({ data }) => {
                    context.commit('ADD_RELEASE', data.data.approveReleaseManual)
                    resolve(data)
                }).catch(err => {
                    reject(err)
                })
            })
        },
        async searchReleasesByTags (context: any, params: any) {
            const variables: any = {
                orgUuid: params.org,
                tagKey: params.tagKey,
                tagValue: params.tagValue
            }
            if (params.perspectiveUuid && params.perspectiveUuid !== 'default') {
                variables.perspectiveUuid = params.perspectiveUuid
            }
            const response = await graphqlClient.query({
                query: gql`
                    query releasesByTags($orgUuid: ID!, $tagKey: String!, $tagValue: String, $perspectiveUuid: ID) {
                        releasesByTags(orgUuid: $orgUuid, tagKey: $tagKey, tagValue: $tagValue, perspectiveUuid: $perspectiveUuid) {
                            ${graphqlQueries.MultiReleaseGqlData}
                        }
                    }`,
                variables,
                fetchPolicy: 'no-cache'
            })
            context.commit('SET_RELEASES', response.data.releasesByTags)
            return response.data.releasesByTags
        },
        async addApprovalRole (context: any, updObj: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation addApprovalRole($orgUuid: ID!, $approvalRole: ApprovalRoleInput!) {
                        addApprovalRole(orgUuid: $orgUuid, approvalRole: $approvalRole) {
                            uuid
                            name
                            approvalRoles {
                                id
                                displayView
                            }
                        }
                    }`,
                variables: {
                    orgUuid: updObj.orgUuid,
                    approvalRole: updObj.approvalRole
                }
            })
            const updOrg = data.data.addApprovalRole
            context.commit('UPDATE_ORGANIZATION', updOrg)
            return updOrg
        },
        async deleteApprovalRole (context: any, updObj: any) {
            const data = await graphqlClient.mutate({
                mutation: gql`
                    mutation deleteApprovalRole($orgUuid: ID!, $approvalRoleId: String!) {
                        deleteApprovalRole(orgUuid: $orgUuid, approvalRoleId: $approvalRoleId) {
                            uuid
                            name
                            approvalRoles {
                                id
                                displayView
                            }
                        }
                    }`,
                variables: {
                    orgUuid: updObj.orgUuid,
                    approvalRoleId: updObj.approvalRoleId
                }
            })
            const updOrg = data.data.deleteApprovalRole
            context.commit('UPDATE_ORGANIZATION', updOrg)
            return updOrg
        },

        // ---------- AI Agents (PR 5) ----------
        async fetchAgentDashboardKpis (context: any, orgUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentDashboardKpis($orgUuid: ID!) {
                        agentDashboardKpis(orgUuid: $orgUuid) {
                            activeSessions
                            closedSessions30d
                            artifactsProduced7d
                            registeredAgents
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentDashboardKpis
        },
        async fetchAgentsOfOrg (context: any, orgUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentsOfOrg($orgUuid: ID!) {
                        agentsOfOrg(orgUuid: $orgUuid) {
                            uuid
                            org
                            name
                            displayName
                            effectiveDisplayName
                            iconKind
                            color
                            notes
                            agentIdentity
                            status
                            agentType
                            rootAgent
                            subAgents
                            createdDate
                            sessionCounts {
                                openSessions
                                closedSessions
                            }
                            lastActivityAt
                            model {
                                uuid
                                name
                                version
                                publisher
                                description
                            }
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentsOfOrg
        },
        async fetchAgent (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agent($uuid: ID!) {
                        agent(uuid: $uuid) {
                            uuid
                            org
                            name
                            displayName
                            iconKind
                            color
                            notes
                            agentIdentity
                            status
                            agentType
                            rootAgent
                            subAgents
                            createdDate
                            sessionCounts {
                                openSessions
                                closedSessions
                            }
                            lastActivityAt
                            openSessions {
                                uuid
                                clientSessionId
                                title
                                status
                                startedAt
                                lastActivityAt
                                artifacts
                                commits
                                releases { uuid }
                                pullRequests { uuid }
                            }
                            closedSessions {
                                uuid
                                clientSessionId
                                title
                                status
                                startedAt
                                closedAt
                                artifacts
                                commits
                                releases { uuid }
                                pullRequests { uuid }
                            }
                            model {
                                uuid
                                name
                                version
                                publisher
                                description
                            }
                            boundApiKeys {
                                uuid
                                type
                                declaredName
                            }
                        }
                    }`,
                variables: { uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agent
        },
        /** The org's boards by uuid and name, for the permission editors' board picker (task 428b4a71). */
        async fetchAgentBoardNamesOfOrg (context: any, orgUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentBoardNamesOfOrg($orgUuid: ID!) {
                        agentBoardsOfOrg(orgUuid: $orgUuid) { uuid name }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardsOfOrg ?? []
        },
        async fetchAgentBoardsOfOrg (context: any, orgUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentBoardsOfOrg($orgUuid: ID!) {
                        agentBoardsOfOrg(orgUuid: $orgUuid) {
                            ${AGENT_BOARD_SELECTION}
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardsOfOrg
        },
        async fetchAgentBoardSpec (context: any, boardUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentBoardSpec($boardUuid: ID!) {
                        agentBoardSpec(boardUuid: $boardUuid) {
                            kind
                            version
                            name
                            description
                            target
                            defaultWorkLevel
                            defaultInputResolution
                            priorityType
                            perAgentWipLimit
                            sources
                            documentsRepo
                            documentPaths
                            coordinatorPrompt
                            coordinatorCapabilities
                            roles {
                                name
                                prompt
                                orderIndex
                                wipLimit
                                requireDistinctAgent
                                blindReview
                                coordinatorCheckpoint
                                active
                                kind
                                necessity
                                humanGate
                                requiredCapabilities
                                requiredInputs {
                                    kind
                                    specification
                                    scope
                                    component
                                    minLifecycle
                                    resolution
                                }
                                producesOutputs {
                                    specification
                                    scope
                                    required
                                }
                                commissions { roles intake defaultBudgetMicros review }
                                runWhen { taggedAny taggedNone }
                            }
                        }
                    }`,
                variables: { boardUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardSpec
        },
        async createAgentBoard (context: any, payload: { orgUuid: string, input: any }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentBoardCreate($orgUuid: ID!, $input: AgentBoardInput!) {
                        agentBoardCreate(orgUuid: $orgUuid, input: $input) { uuid name }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardCreate
        },
        async updateAgentBoard (context: any, payload: { boardUuid: string, input: any }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentBoardUpdate($boardUuid: ID!, $input: AgentBoardInput!) {
                        agentBoardUpdate(boardUuid: $boardUuid, input: $input) { uuid name }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardUpdate
        },
        async setAgentBoardOperatorPause (context: any, payload: { boardUuid: string, pause: boolean, reason?: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentBoardOperatorPause($boardUuid: ID!, $pause: Boolean!, $reason: String) {
                        agentBoardOperatorPause(boardUuid: $boardUuid, pause: $pause, reason: $reason) {
                            uuid
                            pause { level reason }
                        }
                    }`,
                variables: { boardUuid: payload.boardUuid, pause: payload.pause, reason: payload.reason ?? null },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardOperatorPause
        },
        async forceCloseAgentSession (context: any, payload: { sessionUuid: string, reason?: string | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentSessionForceClose($sessionUuid: ID!, $reason: String) {
                        agentSessionForceClose(sessionUuid: $sessionUuid, reason: $reason) { uuid status closedAt closeReason }
                    }`,
                variables: { sessionUuid: payload.sessionUuid, reason: payload.reason ?? null },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentSessionForceClose
        },
        /**
         * A board's tasks, the card-level fields the board's views and the task page read
         * (AGENT_TASK_CARD_SELECTION). A task's whole read is fetchAgentTask.
         */
        async fetchAgentTasksOfBoard (context: any, payload: { boardUuid: string, status?: string }) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentTasksOfBoard($boardUuid: ID!, $status: AgentTaskStatus) {
                        agentTasksOfBoard(boardUuid: $boardUuid, status: $status) {
                            ${AGENT_TASK_CARD_SELECTION}
                        }
                    }`,
                variables: { boardUuid: payload.boardUuid, status: payload.status ?? null },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTasksOfBoard
        },
        /**
         * The tested heads of the tasks that link PRs, read after the board's cards: the server resolves
         * testedHeads per task from its newest passing review or test round, which on a 115-task board
         * was most of the card read's time (430 of 510 ms) for one line on the PR chips. Only PR-linked
         * tasks need it, in chunks of the server's 100-task limit; answers { uuid, testedHeads }.
         */
        async fetchAgentTaskTestedHeads (context: any, taskUuids: string[]) {
            const out: any[] = []
            for (let i = 0; i < taskUuids.length; i += 100) {
                const response = await graphqlClient.query({
                    query: gql`
                        query agentTaskTestedHeads($ts: [ID!]!) {
                            agentTasksByUuid(taskUuids: $ts) { uuid testedHeads { pr head } }
                        }`,
                    variables: { ts: taskUuids.slice(i, i + 100) },
                    fetchPolicy: 'no-cache'
                })
                out.push(...(response.data.agentTasksByUuid ?? []))
            }
            return out
        },
        /** The element check catalogue (elements.md §7): what each check means, for the report view. */
        async fetchElementCheckCatalogue () {
            const response = await graphqlClient.query({
                query: gql`
                    query elementCheckCatalogue { elementCheckCatalogue { name description skipsWhen } }`,
            })
            return response.data.elementCheckCatalogue ?? []
        },
        /** Re-run a document's element checks in its current scope; the report's release comes back. */
        async runAgentElementChecks (context: any, releaseUuid: string) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentElementCheckRun($releaseUuid: ID!) {
                        agentElementCheckRun(releaseUuid: $releaseUuid) {
                            uuid
                            lifecycle
                            document {
                                specification
                                round
                                elementChecks {
                                    catalogueVersion
                                    digest
                                    scope { checked releases { release specification elementsDigest lifecycle } }
                                    results { check result blocking reason offences { elementId release message } }
                                }
                            }
                        }
                    }`,
                variables: { releaseUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentElementCheckRun
        },
        async fetchAgentTask (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentTask($uuid: ID!) {
                        agentTask(uuid: $uuid) {
                            ${AGENT_TASK_SELECTION}
                            testedHeads { pr head }
                            pullRequests { url head unit }
                            unlinkedPrs { url by { kind uuid name } at note relinkedBy relinkedAt }
                        }
                    }`,
                variables: { uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTask
        },
        /** The whole task for its JSON export: the page's read plus every field the page does not show. */
        async exportAgentTask (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentTaskExport($uuid: ID!) {
                        agentTask(uuid: $uuid) {
                            ${AGENT_TASK_SELECTION}
                            pullRequests { url head unit }
                            ${AGENT_TASK_EXPORT_EXTRA}
                        }
                    }`,
                variables: { uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTask
        },
        /**
         * The task a document round belongs to, for its release page (RD2-24): its key and board, and the
         * newest element check report of each of its documents -- the round's own among them. Null when the person
         * may not read the task.
         */
        async fetchDocumentRoundTask (context: any, taskUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query documentRoundTask($ts: [ID!]!) {
                        agentTasksByUuid(taskUuids: $ts) {
                            uuid key board
                            elementChecks { scope { checked } results { check result blocking } }
                        }
                    }`,
                variables: { ts: [taskUuid] },
                fetchPolicy: 'no-cache'
            })
            return (response.data.agentTasksByUuid ?? [])[0] ?? null
        },
        /**
         * A document component's rounds (task 36d0549e): the releases of its base branch with what each
         * round is, and the keys of their tasks -- best-effort, since reading a task needs its board.
         */
        async fetchDocumentRounds (context: any, branchUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query documentRounds($branch: ID!) {
                        releases(branchFilter: $branch) {
                            uuid version lifecycle createdDate
                            document { specification round path task }
                        }
                    }`,
                variables: { branch: branchUuid },
                fetchPolicy: 'no-cache'
            })
            const releases = response.data.releases ?? []
            const taskUuids = [...new Set(releases.map((r: any) => r.document?.task).filter(Boolean))]
            const taskKeys: Record<string, string> = {}
            if (taskUuids.length) {
                try {
                    const t = await graphqlClient.query({
                        query: gql`
                            query documentRoundTasks($ts: [ID!]!) {
                                agentTasksByUuid(taskUuids: $ts) { uuid key }
                            }`,
                        variables: { ts: taskUuids.slice(0, 100) },
                        fetchPolicy: 'no-cache'
                    })
                    for (const task of t.data.agentTasksByUuid ?? []) if (task.key) taskKeys[task.uuid] = task.key
                } catch {
                    // without the board's read, a round names its task by uuid
                }
            }
            return { releases, taskKeys }
        },
        /** What no key can do on a board (task 5c70990d); read for the selected board only. */
        async fetchAgentBoardCoverage (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentBoardCoverage($uuid: ID!) {
                        agentBoard(uuid: $uuid) {
                            uuid
                            missingCoverage { function message }
                        }
                    }`,
                variables: { uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoard?.missingCoverage ?? []
        },
        /** What a board has produced, per document series (task 36d0549e): its own read, off the board list. */
        async fetchAgentBoardDocumentSeries (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentBoardDocumentSeries($uuid: ID!) {
                        agentBoard(uuid: $uuid) {
                            uuid
                            documentSeries {
                                specification
                                component { uuid name }
                                latestRound { round version lifecycle path task release }
                                roundsCount
                                openReviewItems
                                elementCheckVerdict
                                elementCheckCounts { pass fail skip blockingFailed }
                            }
                        }
                    }`,
                variables: { uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoard?.documentSeries ?? []
        },
        async fetchAgentBoard (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentBoard($uuid: ID!) {
                        agentBoard(uuid: $uuid) {
                            ${AGENT_BOARD_SELECTION}
                        }
                    }`,
                variables: { uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoard
        },
        /**
         * What only the server knows about an element of a task (elements.md §8): what depends on it
         * across the board, and which rounds changed it. One task, through agentTask (rearm-saas#607),
         * which the task page already reads by; boardUuid and status are no longer needed.
         */
        async fetchAgentTaskElementView (context: any, payload: { boardUuid?: string, taskUuid: string, status?: string, element: string, depth?: number }) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentTaskElementView($taskUuid: ID!, $element: String!, $depth: Int) {
                        agentTask(uuid: $taskUuid) {
                            uuid
                            dependentsOf(element: $element, depth: $depth) {
                                element found count truncated
                                dependents {
                                    distance
                                    via { from to kind }
                                    element { id family title release specification line }
                                }
                            }
                            elementHistory(element: $element) { release round specification contentDigest line changed }
                        }
                    }`,
                variables: { taskUuid: payload.taskUuid, element: payload.element, depth: payload.depth },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTask ?? null
        },
        async fetchAgentTaskRoleConfigsOfBoard (context: any, boardUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentTaskRoleConfigsOfBoard($boardUuid: ID!) {
                        agentTaskRoleConfigsOfBoard(boardUuid: $boardUuid) {
                            uuid
                            name
                            prompt
                            orderIndex
                            wipLimit
                            requireDistinctAgent
                            blindReview
                            coordinatorCheckpoint
                            active
                            requiredCapabilities
                            kind
                            necessity
                            humanGate
                            producesOutputs { specification scope required }
                            commissions { roles intake defaultBudgetMicros review }
                            runWhen { taggedAny taggedNone }
                            requiredStrength
                            strengthHeadroom
                            strengthCategory
                            hopBudgetMicros
                            modelStrengths { model strength }
                        }
                    }`,
                variables: { boardUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskRoleConfigsOfBoard
        },
        /**
         * Earlier revisions of a task, board or role config, newest first (22ddc644; org admin).
         * The selections keep to what a snapshot holds: computed fields such as a task's documents
         * or usage would be read against today's data, not the revision's.
         */
        async fetchAgentRevisions (context: any, payload: { kind: 'task' | 'board' | 'role', uuid: string, limit?: number, offset?: number }) {
            const queries = {
                task: gql`
                    query agentTaskHistory($uuid: ID!, $limit: Int, $offset: Int) {
                        agentTaskHistory(taskUuid: $uuid, limit: $limit, offset: $offset) {
                            revision
                            at
                            task {
                                uuid
                                title
                                status
                                role
                                orderIndex
                                dependsOn
                                hold { level kind gateRole reason heldBy { kind uuid name } heldAt }
                                requireHumanReview
                                assignment { session agent role assignedAt promptVersion }
                                signOffs { role agent session signedOffAt outcome note }
                                returns { role session reason description returnedAt }
                                statusHistory { from to at trigger actor { kind uuid name } note }
                                orderSetBy { kind uuid name }
                                orderSetAt
                                budgetMicros
                                coordinatorEstimateMicros
                                spentMicros
                                requiredStrength
                                strengthSetBy { kind uuid name }
                                prUrls
                                reopenCount
                                completedAt
                            }
                        }
                    }`,
                board: gql`
                    query agentBoardHistory($uuid: ID!, $limit: Int, $offset: Int) {
                        agentBoardHistory(boardUuid: $uuid, limit: $limit, offset: $offset) {
                            revision
                            at
                            board {
                                uuid
                                name
                                description
                                status
                                sources
                                documentPaths
                                coordinatorPrompt
                                coordinatorCapabilities
                                pause { level reason pausedBy { kind uuid name } pausedAt }
                                perAgentWipLimit
                                budgetMicros
                                softAlertPercent
                                cycleCap
                                noProgressRepeatsToStop
                                blockingPriority
                                completionPriority
                                priorityType
                                target
                                defaultWorkLevel
                                defaultInputResolution
                                declarative { specHash appliedAt source { repo path commit } }
                            }
                        }
                    }`,
                role: gql`
                    query agentRoleConfigHistory($uuid: ID!, $limit: Int, $offset: Int) {
                        agentRoleConfigHistory(roleConfigUuid: $uuid, limit: $limit, offset: $offset) {
                            revision
                            at
                            roleConfig {
                                uuid
                                name
                                prompt
                                orderIndex
                                wipLimit
                                requireDistinctAgent
                                blindReview
                                coordinatorCheckpoint
                                runWhen { taggedAny taggedNone }
                                active
                                requiredCapabilities
                                kind
                                necessity
                                humanGate
                                hopBudgetMicros
                                requiredStrength
                                strengthHeadroom
                                strengthCategory
                                producesOutputs { specification scope required }
                                requiredInputs { kind specification scope component minLifecycle resolution }
                            }
                        }
                    }`,
            }
            const field = { task: 'agentTaskHistory', board: 'agentBoardHistory', role: 'agentRoleConfigHistory' }[payload.kind]
            const response = await graphqlClient.query({
                query: queries[payload.kind],
                variables: { uuid: payload.uuid, limit: payload.limit ?? 20, offset: payload.offset ?? 0 },
                fetchPolicy: 'no-cache'
            })
            return response.data[field] ?? []
        },
        async fetchAgentTaskRolePresetsOfOrg (context: any, orgUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentTaskRolePresetsOfOrg($orgUuid: ID!) {
                        agentTaskRolePresetsOfOrg(orgUuid: $orgUuid) {
                            uuid
                            name
                            prompt
                            orderIndex
                            wipLimit
                            requireDistinctAgent
                            blindReview
                            active
                            requiredCapabilities
                            kind
                            necessity
                            humanGate
                            commissions { roles intake defaultBudgetMicros review }
                            runWhen { taggedAny taggedNone }
                            requiredStrength
                            strengthHeadroom
                            strengthCategory
                            hopBudgetMicros
                            modelStrengths { model strength }
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskRolePresetsOfOrg
        },
        async setAgentTaskRolePreset (context: any, payload: { orgUuid: string, input: any }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskRolePresetSet($orgUuid: ID!, $input: AgentTaskRoleConfigInput!) {
                        agentTaskRolePresetSet(orgUuid: $orgUuid, input: $input) { uuid name }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskRolePresetSet
        },
        async agentTaskHumanReview (context: any, payload: { taskUuid: string, accept: boolean, note?: string,
            reviewItems?: any[], about?: { specification: string, release?: string } | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskHumanReview($taskUuid: ID!, $accept: Boolean!, $note: String, $reviewItems: [BoardReviewItemDecisionInput!], $about: BoardReviewItemsAboutInput) {
                        agentTaskHumanReview(taskUuid: $taskUuid, accept: $accept, note: $note, reviewItems: $reviewItems, about: $about) { uuid status role }
                    }`,
                variables: {
                    taskUuid: payload.taskUuid,
                    accept: payload.accept,
                    note: payload.note ?? null,
                    reviewItems: payload.reviewItems?.length ? payload.reviewItems : null,
                    about: payload.about ?? null
                },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskHumanReview
        },
        // Declarative boards: apply a board or presets file (declarative-boards brief §6). The spec is
        // sent as parsed -- a null clears a field, an absent one leaves it -- so it is never reshaped.
        async agentBoardApplySpec (context: any, payload: { orgUuid: string, spec: any, dryRun: boolean }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentBoardApplySpec($orgUuid: ID!, $spec: BoardSpecInput!, $dryRun: Boolean) {
                        agentBoardApplySpec(orgUuid: $orgUuid, spec: $spec, dryRun: $dryRun) {
                            kind dryRun specHash created updated unchanged archived errors
                            changes { kind name action fields message warnings }
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardApplySpec
        },
        async agentRolePresetsApplySpec (context: any, payload: { orgUuid: string, spec: any, dryRun: boolean }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentRolePresetsApplySpec($orgUuid: ID!, $spec: RolePresetsSpecInput!, $dryRun: Boolean) {
                        agentRolePresetsApplySpec(orgUuid: $orgUuid, spec: $spec, dryRun: $dryRun) {
                            kind dryRun specHash created updated unchanged archived errors
                            changes { kind name action fields message warnings }
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentRolePresetsApplySpec
        },
        // Operator actions: people run a board without a coordinator (operator-actions brief §2).
        async agentTaskRegister (context: any, payload: { boardUuid: string, input: { title: string,
            description?: string | null, externalRef?: string | null, sourceUrl?: string | null,
            group?: string | null, tags?: { key: string }[] | null, workLevel?: number | null } }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskRegister($boardUuid: ID!, $input: AgentTaskUserRegisterInput!) {
                        agentTaskRegister(boardUuid: $boardUuid, input: $input) { uuid status }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskRegister
        },
        /**
         * A person commissions an investigation (task RD4-12): a new INVESTIGATION task for a role that produces
         * BOARD_INVESTIGATION_REPORT, from a task (its report comes back pinned there) or from none.
         */
        async agentTaskCommission (context: any, payload: { input: { boardUuid: string, role: string, title: string,
            brief?: string | null, fromTask?: string | null, budgetMicros?: number | null, deadline?: string | null,
            review?: string | null, returnTo?: string | null } }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskCommission($input: AgentTaskCommissionInput!) {
                        agentTaskCommission(input: $input) { uuid key status role }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskCommission
        },
        async agentTaskAuthorize (context: any, payload: { taskUuid: string, role: string, orderIndex?: number | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskAuthorize($taskUuid: ID!, $role: String!, $orderIndex: Int) {
                        agentTaskAuthorize(taskUuid: $taskUuid, role: $role, orderIndex: $orderIndex) { uuid status role }
                    }`,
                variables: { taskUuid: payload.taskUuid, role: payload.role, orderIndex: payload.orderIndex ?? null },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskAuthorize
        },
        /** A task's budget, in micros; null clears it (task 6f1b348d). Org admin. */
        async agentTaskSetBudget (context: any, payload: { taskUuid: string, budgetMicros: number | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskSetBudget($taskUuid: ID!, $budgetMicros: Long) {
                        agentTaskSetBudget(taskUuid: $taskUuid, budgetMicros: $budgetMicros) {
                            uuid status budgetMicros budgetSetBy { kind uuid name } budgetSetAt
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskSetBudget
        },
        async agentTaskOrder (context: any, payload: { taskUuid: string, orderIndex: number }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskOrder($taskUuid: ID!, $orderIndex: Int!) {
                        agentTaskOrder(taskUuid: $taskUuid, orderIndex: $orderIndex) { uuid orderIndex }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskOrder
        },
        async agentTaskComplete (context: any, payload: { taskUuid: string, note?: string, skipRequiredRoles?: boolean }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskComplete($taskUuid: ID!, $note: String, $skipRequiredRoles: Boolean) {
                        agentTaskComplete(taskUuid: $taskUuid, note: $note, skipRequiredRoles: $skipRequiredRoles) { uuid status }
                    }`,
                variables: {
                    taskUuid: payload.taskUuid,
                    note: payload.note || null,
                    skipRequiredRoles: payload.skipRequiredRoles ?? false
                },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskComplete
        },
        async agentTaskCancel (context: any, payload: { taskUuid: string, note?: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskCancel($taskUuid: ID!, $note: String) {
                        agentTaskCancel(taskUuid: $taskUuid, note: $note) { uuid status }
                    }`,
                variables: { taskUuid: payload.taskUuid, note: payload.note || null },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskCancel
        },
        async agentTaskReopen (context: any, payload: { taskUuid: string, role: string, reason: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskReopen($taskUuid: ID!, $role: String!, $reason: String!) {
                        agentTaskReopen(taskUuid: $taskUuid, role: $role, reason: $reason) { uuid status role }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskReopen
        },
        async agentTaskDecideReviewItems (context: any, payload: { taskUuid: string, specification: string,
            decisions: any[], about?: { specification: string, release?: string } | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskDecideReviewItems($taskUuid: ID!, $specification: SpecificationType!, $decisions: [BoardReviewItemDecisionInput!]!, $about: BoardReviewItemsAboutInput) {
                        agentTaskDecideReviewItems(taskUuid: $taskUuid, specification: $specification, decisions: $decisions, about: $about) { uuid status role }
                    }`,
                variables: {
                    taskUuid: payload.taskUuid,
                    specification: payload.specification,
                    decisions: payload.decisions,
                    about: payload.about ?? null
                },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskDecideReviewItems
        },
        async agentTaskHumanSignOff (context: any, payload: { taskUuid: string, outcome: string, note?: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskHumanSignOff($taskUuid: ID!, $outcome: AgentSignOffOutcome!, $note: String) {
                        agentTaskHumanSignOff(taskUuid: $taskUuid, outcome: $outcome, note: $note) { uuid status }
                    }`,
                variables: { taskUuid: payload.taskUuid, outcome: payload.outcome, note: payload.note ?? null },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskHumanSignOff
        },
        async agentTaskAnswer (context: any, payload: { taskUuid: string,
            answers?: { id: string, status: string, resolution: string }[], answerAll?: string,
            liftHold?: boolean }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskAnswer($taskUuid: ID!, $answers: [BoardReviewItemAnswerInput!], $answerAll: String, $liftHold: Boolean) {
                        agentTaskAnswer(taskUuid: $taskUuid, answers: $answers, answerAll: $answerAll, liftHold: $liftHold) { uuid status role }
                    }`,
                variables: {
                    taskUuid: payload.taskUuid,
                    answers: payload.answers?.length ? payload.answers : null,
                    answerAll: payload.answerAll ?? null,
                    liftHold: payload.liftHold ?? true
                },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskAnswer
        },
        async agentBoardReseedCoordinatorPrompt (context: any, payload: { boardUuid: string, presetName: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentBoardReseedCoordinatorPrompt($boardUuid: ID!, $presetName: String!) {
                        agentBoardReseedCoordinatorPrompt(boardUuid: $boardUuid, presetName: $presetName) { uuid coordinatorPrompt }
                    }`,
                variables: { boardUuid: payload.boardUuid, presetName: payload.presetName },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardReseedCoordinatorPrompt
        },
        /**
         * A person's declaration of a delivery unit (RD2-10, the verb of task 18c5c293): a linked PR merged
         * where this ReARM cannot see it, a push or release on a board without PRs, or a unit abandoned.
         * BOARD_WRITE on the task's board.
         */
        async agentTaskDeclareDelivery (context: any, payload: { taskUuid: string, unit: string, commit: string | null,
            outcome: string, note: string | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskDeclareDelivery($taskUuid: ID!, $unit: String!, $commit: String,
                        $outcome: AgentDeliveryOutcome, $note: String) {
                        agentTaskDeclareDelivery(taskUuid: $taskUuid, unit: $unit, commit: $commit, outcome: $outcome, note: $note) {
                            uuid status
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskDeclareDelivery
        },
        /** A person declares a linked PR superseded by its replacement (task RD3-13, RD3-18). BOARD_WRITE. */
        async agentTaskSupersedePullRequest (context: any, payload: { taskUuid: string, oldUrl: string, byUrl: string,
            note: string | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskSupersedePullRequest($taskUuid: ID!, $oldUrl: String!, $byUrl: String!, $note: String) {
                        agentTaskSupersedePullRequest(taskUuid: $taskUuid, oldUrl: $oldUrl, byUrl: $byUrl, note: $note) {
                            uuid status
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskSupersedePullRequest
        },
        /**
         * A person unlinks a PR that should never have counted (task t20261010-033523-18839, t20261010-033525-24393):
         * a mistaken link, or the superseded half of a pair. Recorded on unlinkedPrs. BOARD_WRITE.
         */
        async agentTaskUnlinkPr (context: any, payload: { taskUuid: string, prUrl: string, note: string | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskUnlinkPr($taskUuid: ID!, $prUrl: String!, $note: String) {
                        agentTaskUnlinkPr(taskUuid: $taskUuid, prUrl: $prUrl, note: $note) {
                            uuid status
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskUnlinkPr
        },
        /** A task's work level, a rung of the board's ladder (task RD3-6); null clears it to the default (RD2-1). BOARD_WRITE. */
        async agentTaskSetWorkLevel (context: any, payload: { taskUuid: string, workLevel: number | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskSetWorkLevel($taskUuid: ID!, $workLevel: Int) {
                        agentTaskSetWorkLevel(taskUuid: $taskUuid, workLevel: $workLevel) {
                            uuid workLevel effectiveWorkLevel workLevelSetBy { kind uuid name } workLevelSetAt
                        }
                    }`,
                variables: { taskUuid: payload.taskUuid, workLevel: payload.workLevel },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskSetWorkLevel
        },
        /**
         * Create or edit a board's group by key (task RD2-29); status CLOSED closes it. CONFIGURATION_WRITE
         * and BOARD_WRITE on the board. The refusal comes back as the error's message.
         */
        async agentBoardGroupSet (context: any, payload: { boardUuid: string, group: { key: string, uuid?: string | null,
            name?: string | null, description?: string | null, order?: number | null, dependsOn?: string[] | null,
            defaultWorkLevel?: number | null, status?: string | null } }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentBoardGroupSet($boardUuid: ID!, $group: TaskGroupInput!) {
                        agentBoardGroupSet(boardUuid: $boardUuid, group: $group) {
                            uuid key name description order dependsOn defaultWorkLevel status
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardGroupSet
        },
        /** Delete an empty group; refused while a task names it (task RD2-29). */
        async agentBoardGroupDelete (context: any, payload: { boardUuid: string, key: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentBoardGroupDelete($boardUuid: ID!, $key: String!) {
                        agentBoardGroupDelete(boardUuid: $boardUuid, key: $key)
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardGroupDelete
        },
        /** Move a task into a group by key, or out of every group with null (task RD2-29). BOARD_WRITE. */
        async agentTaskSetGroup (context: any, payload: { taskUuid: string, group: string | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskSetGroup($taskUuid: ID!, $group: String) {
                        agentTaskSetGroup(taskUuid: $taskUuid, group: $group) {
                            uuid group { uuid key name } waitingOnGroups
                        }
                    }`,
                variables: { taskUuid: payload.taskUuid, group: payload.group },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskSetGroup
        },
        /** Replace a task's tags (task RD2-29). BOARD_WRITE. */
        async agentTaskSetTags (context: any, payload: { taskUuid: string, tags: { key: string, value?: string | null }[] }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskSetTags($taskUuid: ID!, $tags: [TagRecordInput!]!) {
                        agentTaskSetTags(taskUuid: $taskUuid, tags: $tags) { uuid tags { key value } }
                    }`,
                variables: { taskUuid: payload.taskUuid, tags: payload.tags },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskSetTags
        },
        /** A task's required model strength; null clears it (task 6fdc5a37). Org admin. */
        async agentTaskSetStrength (context: any, payload: { taskUuid: string, requiredStrength: number | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskSetStrength($taskUuid: ID!, $requiredStrength: Float) {
                        agentTaskSetStrength(taskUuid: $taskUuid, requiredStrength: $requiredStrength) {
                            uuid requiredStrength strengthSetBy { kind uuid name } strengthSetAt
                        }
                    }`,
                variables: { taskUuid: payload.taskUuid, requiredStrength: payload.requiredStrength },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskSetStrength
        },
        async agentTaskOperatorHold (context: any, payload: { taskUuid: string, hold: boolean, reason?: string, role?: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskOperatorHold($taskUuid: ID!, $hold: Boolean!, $reason: String, $role: String) {
                        agentTaskOperatorHold(taskUuid: $taskUuid, hold: $hold, reason: $reason, role: $role) { uuid status role }
                    }`,
                variables: { taskUuid: payload.taskUuid, hold: payload.hold, reason: payload.reason ?? null,
                    role: payload.role ?? null },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskOperatorHold
        },
        /** A person with BOARD_WRITE unassigns a stalled assignment, back to the queue (task RD3-4). */
        async agentTaskUnassign (context: any, payload: { taskUuid: string, reason: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskUnassign($taskUuid: ID!, $reason: String!) {
                        agentTaskUnassign(taskUuid: $taskUuid, reason: $reason) { uuid status role }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskUnassign
        },
        /**
         * A person with write on the board lets the agent of the last sign-off take the task's role again, past the
         * same-agent rule (task TPF-390). The reason is required; the server refuses with its own words.
         */
        async agentTaskAllowSameAgent (context: any, payload: { taskUuid: string, reason: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskAllowSameAgent($taskUuid: ID!, $reason: String!) {
                        agentTaskAllowSameAgent(taskUuid: $taskUuid, reason: $reason) { uuid status role }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskAllowSameAgent
        },
        async agentTaskRequireHumanReview (context: any, payload: { taskUuid: string, value: boolean }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskRequireHumanReview($taskUuid: ID!, $value: Boolean!) {
                        agentTaskRequireHumanReview(taskUuid: $taskUuid, value: $value) { uuid requireHumanReview }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskRequireHumanReview
        },
        async setAgentTaskRoleConfig (context: any, payload: { boardUuid: string, input: any }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation agentTaskRoleConfigSet($boardUuid: ID!, $input: AgentTaskRoleConfigInput!) {
                        agentTaskRoleConfigSet(boardUuid: $boardUuid, input: $input) { uuid name }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentTaskRoleConfigSet
        },
        async fetchSessionsOfOrg (context: any, payload: { orgUuid: string, statuses?: string[] }) {
            const response = await graphqlClient.query({
                query: gql`
                    query sessionsOfOrg($orgUuid: ID!, $statuses: [SessionStatus]) {
                        sessionsOfOrg(orgUuid: $orgUuid, statuses: $statuses) {
                            uuid
                            org
                            agent
                            clientSessionId
                            apiKey
                            title
                            status
                            startedAt
                            closedAt
                            lastActivityAt
                            artifacts
                            commits
                            releases { uuid }
                            pullRequests { uuid }
                        }
                    }`,
                variables: { orgUuid: payload.orgUuid, statuses: payload.statuses ?? null },
                fetchPolicy: 'no-cache'
            })
            return response.data.sessionsOfOrg
        },
        // ---------- Agent usage ----------
        // Board and org rollups are period queries, so they are actions rather
        // than fields on an already-fetched object: the window is chosen in the
        // UI and re-fetched when it changes.
        /**
         * The Usage tab's breakdown (RD2-8): by role, by session, the coordinator seat and what no
         * hop owns, from the same rows and prices as agentBoardUsage, so the parts add up to it.
         */
        async fetchAgentBoardSpendBreakdown (context: any, payload: { boardUuid: string, from: string, to: string }) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentBoardSpendBreakdown($uuid: ID!, $from: DateTime, $to: DateTime) {
                        agentBoard(uuid: $uuid) {
                            uuid
                            spendBreakdown(from: $from, to: $to) {
                                totalMicros costComplete coordinatorEstimateMicros unattributedMicros from to
                                byRole { role costMicros closedHops openHops tokens { inputTokens outputTokens cacheReadTokens cacheWriteTokens requests turns reports } }
                                bySession { session agent role costMicros tokens { inputTokens outputTokens cacheReadTokens cacheWriteTokens requests turns reports } }
                            }
                        }
                    }`,
                variables: { uuid: payload.boardUuid, from: payload.from, to: payload.to },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoard?.spendBreakdown ?? null
        },
        /** Who works the board (task RD3-5): the Agents tab's rows over the window. */
        async fetchAgentBoardAgents (context: any, payload: { boardUuid: string, from: string, to: string }) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentBoardAgents($uuid: ID!, $from: DateTime, $to: DateTime) {
                        agentBoard(uuid: $uuid) {
                            uuid
                            agents(from: $from, to: $to) {
                                session agent agentName roles lastPollAt lastOfferAt lastActivityAt tasksCompleted
                                costMicros cacheShare
                                state { kind taskUuid taskKey since closedBy { kind uuid name } }
                                tokens { inputTokens outputTokens cacheReadTokens cacheWriteTokens requests turns reports }
                                stale { rule message }
                            }
                        }
                    }`,
                variables: { uuid: payload.boardUuid, from: payload.from, to: payload.to },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoard?.agents ?? []
        },
        async fetchAgentBoardUsage (context: any, payload: { boardUuid: string, from: string, to: string }) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentBoardUsage($boardUuid: ID!, $from: DateTime!, $to: DateTime!) {
                        agentBoardUsage(boardUuid: $boardUuid, from: $from, to: $to) {
                    inputTokens
                    outputTokens
                    cacheReadTokens
                    cacheWriteTokens
                    requests
                    turns
                    toolCalls
                    wallSeconds
                    reports
                    derivedCostMicros
                    priceVersions
                    costComplete
                    byModel {
                        model
                        modelName
                        inputTokens
                        outputTokens
                        cacheReadTokens
                        cacheWriteTokens
                        requests
                        turns
                        derivedCostMicros
                    }
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.agentBoardUsage
        },
        async fetchOrganizationAgentUsage (context: any, payload: { orgUuid: string, from: string, to: string }) {
            const response = await graphqlClient.query({
                query: gql`
                    query organizationAgentUsage($orgUuid: ID!, $from: DateTime!, $to: DateTime!) {
                        organizationAgentUsage(orgUuid: $orgUuid, from: $from, to: $to) {
                    inputTokens
                    outputTokens
                    cacheReadTokens
                    cacheWriteTokens
                    requests
                    turns
                    toolCalls
                    wallSeconds
                    reports
                    derivedCostMicros
                    priceVersions
                    costComplete
                    byModel {
                        model
                        modelName
                        inputTokens
                        outputTokens
                        cacheReadTokens
                        cacheWriteTokens
                        requests
                        turns
                        derivedCostMicros
                    }
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.organizationAgentUsage
        },

        // ---------- Model catalogue ----------
        async fetchModelOntologiesOfOrg (context: any, orgUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query modelOntologiesOfOrg($orgUuid: ID!) {
                        modelOntologiesOfOrg(orgUuid: $orgUuid) {
                            uuid
                            org
                            name
                            version
                            publisher
                            description
                            canonicalId
                            aliases
                            facts {
                                contextWindow
                                maxOutputTokens
                                modalities
                                hostingKind
                                releaseDate
                                deprecatedAt
                                knowledgeCutoff
                            }
                            tier
                            strength
                            strengthByRole { category strength }
                            resolution
                            modelCardSpecVersion
                            notes
                            createdDate
                            pricing {
                                uuid
                                effectiveFrom
                                effectiveTo
                                currency
                                unit
                                inputMicros
                                outputMicros
                                cacheReadMicros
                                cacheWriteMicros
                                reasoningMicros
                                appliesTo {
                                    contextAboveTokens
                                    contextVariant
                                    serviceTier
                                    hosting
                                    reasoning
                                }
                                source
                                note
                            }
                            mergeCandidates {
                                uuid
                                name
                                version
                                canonicalId
                                resolution
                            }
                            declaredVersion
                            suggestedCanonicalId
                            usage(days: 30) { sessions lines days }
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.modelOntologiesOfOrg
        },
        async addModelPricing (context: any, payload: { modelOntologyUuid: string, entry: any }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation addModelPricing($modelOntologyUuid: ID!, $entry: PricingEntryInput!) {
                        addModelPricing(modelOntologyUuid: $modelOntologyUuid, entry: $entry) {
                            uuid
                        }
                    }`,
                variables: payload
            })
            return response.data.addModelPricing
        },
        async expireModelPricing (context: any, payload: { modelOntologyUuid: string, entryUuid: string, effectiveTo: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation expireModelPricing($modelOntologyUuid: ID!, $entryUuid: ID!, $effectiveTo: DateTime!) {
                        expireModelPricing(modelOntologyUuid: $modelOntologyUuid, entryUuid: $entryUuid, effectiveTo: $effectiveTo) {
                            uuid
                        }
                    }`,
                variables: payload
            })
            return response.data.expireModelPricing
        },
        async applyModelCataloguePreset (context: any, payload: { orgUuid: string, canonicalId: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation applyModelCataloguePreset($orgUuid: ID!, $canonicalId: String!) {
                        applyModelCataloguePreset(orgUuid: $orgUuid, canonicalId: $canonicalId) {
                            uuid
                        }
                    }`,
                variables: payload
            })
            return response.data.applyModelCataloguePreset
        },
        async updateModelOntologyStrength (context: any, input: { uuid: string, strength: number | null,
            strengthByRole: { category: string, strength: number }[] }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation updateModelOntologyStrength($input: ModelOntologyUpdateInput!) {
                        updateModelOntology(input: $input) {
                            uuid
                            strength
                            strengthByRole { category strength }
                        }
                    }`,
                variables: { input },
                fetchPolicy: 'no-cache'
            })
            return response.data.updateModelOntology
        },
        /**
         * An operator's edit to a catalogue row (RD2-27): the uuid and only what changed -- name,
         * version and canonical id re-resolve the row. A refusal comes back as the error's message.
         */
        async updateModelOntology (context: any, input: Record<string, any>) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation updateModelOntology($input: ModelOntologyUpdateInput!) {
                        updateModelOntology(input: $input) {
                            uuid name version canonicalId resolution publisher tier strength description notes
                        }
                    }`,
                variables: { input },
                fetchPolicy: 'no-cache'
            })
            return response.data.updateModelOntology
        },
        /** The bundled catalogue's entries: what a row's canonical id may link to (RD2-27). */
        async fetchModelCatalogueBundle () {
            const response = await graphqlClient.query({
                query: gql`
                    query modelCatalogueBundle {
                        modelCatalogueBundle { canonicalId name version publisher }
                    }`,
                fetchPolicy: 'no-cache'
            })
            return response.data.modelCatalogueBundle
        },
        async mergeModelOntology (context: any, payload: { from: string, into: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation mergeModelOntology($from: ID!, $into: ID!) {
                        mergeModelOntology(from: $from, into: $into) {
                            uuid
                        }
                    }`,
                variables: payload
            })
            return response.data.mergeModelOntology
        },
        async fetchSession (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query session($uuid: ID!) {
                        session(uuid: $uuid) {
                            uuid
                            org
                            agent
                            clientSessionId
                            apiKey
                            title
                            status
                            startedAt
                            closedAt
                            lastActivityAt
                            closedBy { kind uuid name }
                            closeReason
                            idleWarnedAt
                            idleCloseAt
                            boardsWorked
                            tasksWorked { uuid key title role board boardName }
                            providerSessions {
                                provider
                                id
                                remoteId
                                reportedAt
                            }
                            origin {
                                authMethod
                                cliSession
                                ownerUser
                                ownerSource
                                observedIp
                                capturedAt
                                restricted
                                loginDevice { hostname os timeZone client observedIp }
                                reportedDevice { hostname os timeZone client }
                                federation { provider repository ref sha workflowRef event environment actor runId }
                            }
                            artifacts
                            commits
                            primaryModel {
                                uuid
                                name
                                version
                                publisher
                            }
                            modelAssertion
                            usageCompleteness
                            modelMismatch
                            usageTotals {
                                inputTokens
                                outputTokens
                                cacheReadTokens
                                cacheWriteTokens
                                requests
                                turns
                                toolCalls
                                wallSeconds
                                reports
                                derivedCostMicros
                                costComplete
                                byModel {
                                    model
                                    modelName
                                    inputTokens
                                    outputTokens
                                    cacheReadTokens
                                    cacheWriteTokens
                                    requests
                                    turns
                                    derivedCostMicros
                                }
                            }
                            policyEvents {
                                policyUuid
                                policyName
                                kind
                                severity
                                state
                                message
                                evaluatedAt
                            }
                            releases {
                                uuid
                                version
                                lifecycle
                                createdDate
                                component
                                componentDetails { uuid name }
                            }
                            pullRequests {
                                uuid
                                identity
                                state
                                title
                                sourceBranchName
                                targetBranchName
                                prCreatedDate
                            }
                        }
                    }`,
                variables: { uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.session
        },
        async fetchSourceCodeEntryByUuid (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query sourceCodeEntry($sceUuid: ID!) {
                        sourceCodeEntry(sceUuid: $sceUuid) {
                            uuid
                            commit
                            vcsBranch
                            commitMessage
                            commitAuthor
                            agent
                            agentSession
                            dateActual
                            vcsRepository {
                                uri
                                type
                            }
                            releases {
                                uuid
                                version
                                lifecycle
                                componentDetails {
                                    uuid
                                    name
                                }
                            }
                            signature {
                                state
                                format
                                signedByOwnerType
                                signedByOwnerUuid
                                keyFingerprint
                                verifiedAt
                            }
                        }
                    }`,
                variables: { sceUuid: uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.sourceCodeEntry
        },
        async fetchArtifactByUuid (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query artifact($artifactUuid: ID!) {
                        artifact(artifactUuid: $artifactUuid) {
                            uuid
                            type
                            displayIdentifier
                            bomFormat
                            storedIn
                            tags { key value }
                            downloadLinks { uri content }
                        }
                    }`,
                variables: { artifactUuid: uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.artifact
        },
        async updateAgent (context: any, input: { uuid: string, name?: string, iconKind?: string, color?: string, notes?: string, status?: string }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation updateAgent($input: AgentUpdateInput!) {
                        updateAgent(input: $input) {
                            uuid
                            name
                            notes
                        }
                    }`,
                variables: { input }
            })
            return response.data.updateAgent
        },
        async setAgentDisplayName (context: any, { uuid, displayName }: { uuid: string, displayName: string | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation setAgentDisplayName($uuid: ID!, $displayName: String) {
                        setAgentDisplayName(uuid: $uuid, displayName: $displayName) {
                            uuid name displayName
                        }
                    }`,
                variables: { uuid, displayName }
            })
            return response.data.setAgentDisplayName
        },
        async fetchAgentPoliciesOfOrg (context: any, orgUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentPoliciesOfOrg($orgUuid: ID!) {
                        agentPoliciesOfOrg(orgUuid: $orgUuid) {
                            uuid
                            org
                            name
                            description
                            kind
                            severity
                            cel
                            enabled
                            createdDate
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentPoliciesOfOrg
        },
        async fetchAgentPolicy (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query agentPolicy($uuid: ID!) {
                        agentPolicy(uuid: $uuid) {
                            uuid
                            org
                            name
                            description
                            kind
                            severity
                            cel
                            enabled
                            createdDate
                        }
                    }`,
                variables: { uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.agentPolicy
        },
        async upsertAgentPolicy (context: any, input: any) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation upsertAgentPolicy($input: AgentPolicyInput!) {
                        upsertAgentPolicy(input: $input) {
                            uuid
                            name
                            kind
                            severity
                            cel
                            enabled
                        }
                    }`,
                variables: { input }
            })
            return response.data.upsertAgentPolicy
        },
        async setAgentPolicyEnabled (context: any, payload: { uuid: string, enabled: boolean }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation setAgentPolicyEnabled($uuid: ID!, $enabled: Boolean!) {
                        setAgentPolicyEnabled(uuid: $uuid, enabled: $enabled) {
                            uuid
                            enabled
                        }
                    }`,
                variables: payload
            })
            return response.data.setAgentPolicyEnabled
        },
        async deleteAgentPolicy (context: any, uuid: string) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation deleteAgentPolicy($uuid: ID!) {
                        deleteAgentPolicy(uuid: $uuid)
                    }`,
                variables: { uuid }
            })
            return response.data.deleteAgentPolicy
        },

        // ---- Committers / signing keys / verifications ----

        async fetchCommittersOfOrg (context: any, orgUuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query committersOfOrg($orgUuid: ID!) {
                        committersOfOrg(orgUuid: $orgUuid) {
                            uuid org name email user aliases status createdDate
                            signingKeys { uuid format fingerprint identity createdDate revokedAt }
                        }
                    }`,
                variables: { orgUuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.committersOfOrg
        },
        async fetchCommitter (context: any, uuid: string) {
            const response = await graphqlClient.query({
                query: gql`
                    query committer($uuid: ID!) {
                        committer(uuid: $uuid) {
                            uuid org name email user aliases status createdDate
                            signingKeys { uuid format fingerprint identity pubKey createdDate revokedAt }
                        }
                    }`,
                variables: { uuid },
                fetchPolicy: 'no-cache'
            })
            return response.data.committer
        },
        async upsertCommitter (context: any, input: any) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation upsertCommitter($input: CommitterInput!) {
                        upsertCommitter(input: $input) {
                            uuid org name email user aliases status createdDate
                        }
                    }`,
                variables: { input }
            })
            return response.data.upsertCommitter
        },
        async archiveCommitter (context: any, uuid: string) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation archiveCommitter($uuid: ID!) {
                        archiveCommitter(uuid: $uuid) { uuid status }
                    }`,
                variables: { uuid }
            })
            return response.data.archiveCommitter
        },

        async fetchSigningKeysOfOwner (context: any, payload: { orgUuid: string, ownerType: string, ownerUuid: string }) {
            const response = await graphqlClient.query({
                query: gql`
                    query signingKeysOfOwner($orgUuid: ID!, $ownerType: SigningKeyOwnerType!, $ownerUuid: ID!) {
                        signingKeysOfOwner(orgUuid: $orgUuid, ownerType: $ownerType, ownerUuid: $ownerUuid) {
                            uuid format ownerType ownerUuid fingerprint identity pubKey createdDate revokedAt
                        }
                    }`,
                variables: payload,
                fetchPolicy: 'no-cache'
            })
            return response.data.signingKeysOfOwner
        },
        async enrollSigningKey (context: any, input: any) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation enrollSigningKey($input: SigningKeyInput!) {
                        enrollSigningKey(input: $input) {
                            uuid format ownerType ownerUuid fingerprint identity createdDate
                        }
                    }`,
                variables: { input }
            })
            return response.data.enrollSigningKey
        },
        async revokeSigningKey (context: any, uuid: string) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation revokeSigningKey($uuid: ID!) {
                        revokeSigningKey(uuid: $uuid) { uuid revokedAt }
                    }`,
                variables: { uuid }
            })
            return response.data.revokeSigningKey
        },
        async updateSigningKeyIdentity (context: any, { uuid, identity }: { uuid: string, identity: string | null }) {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation updateSigningKeyIdentity($uuid: ID!, $identity: String) {
                        updateSigningKeyIdentity(uuid: $uuid, identity: $identity) {
                            uuid format ownerType ownerUuid fingerprint identity createdDate revokedAt
                        }
                    }`,
                variables: { uuid, identity }
            })
            return response.data.updateSigningKeyIdentity
        },
    },
}


const store = createStore(storeObject)

// TPF-127: the hoisted release mutation documents and their core twins, for releaseScanStateDocuments.spec.ts only.
export const releaseScanStateDocumentsForTests = {
    ADD_RELEASE_GQL,
    ADD_RELEASE_GQL_CORE,
    UPDATE_RELEASE_LIFECYCLE_GQL,
    UPDATE_RELEASE_LIFECYCLE_GQL_CORE,
    REEVALUATE_RELEASE_TRIGGERS_GQL,
    REEVALUATE_RELEASE_TRIGGERS_GQL_CORE,
    FETCH_RELEASES_GQL,
    FETCH_RELEASES_GQL_CORE
}

export default {
    name: 'Store',
    store
}