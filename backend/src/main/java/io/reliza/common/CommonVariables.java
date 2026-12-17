/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.common;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;

import com.fasterxml.jackson.annotation.JsonValue;

import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.AuthPrincipal;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Data;
import lombok.Setter;

public class CommonVariables {
	private CommonVariables() {} // non-initializable class
	
	public static final Pattern UUID_REGEX =
			  Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
	
	public static final UUID DEFAULT_RESOURCE_GROUP = new UUID(0,0); // 00000000-0000-0000-0000-000000000000
	public static final String DEFAULT_RESOURCE_GROUP_NAME = "default";
	
	// Default page size for paginated Dependency-Track API calls
	// (vulnerability/project, finding, violation, component search).
	// Sized to minimize the per-request rebuild cost on DT for large-project
	// vulnerability listings: DT pays a constant ~4 s of compute per request
	// regardless of pageSize (one rebuild of the full flattened (component x
	// vulnerability) list per call), so larger pages = fewer rebuilds = far
	// faster drains. Measured 2026-05-22 against a 1,868-row project: at
	// pageSize=50 the drain wall is ~160 s (38 pages x 4 s); at pageSize=2000
	// it's ~5 s (single page). Per-page wire size with the directDependencies
	// serialization fix is ~5 MB at this pageSize (well within the 150 MB
	// dtrackBufferSize cap in IntegrationService). See
	// memory/dtrack-pagination-fix-stress.md for the full numbers.
	public static final int DTRACK_DEFAULT_PAGE_SIZE = 2000;
	// Separate knob from the default so violations can be re-tuned
	// independently. Was held at 50 while the /api/v1/violation rows still
	// embedded the full BOM dependency graph per record
	// (PolicyViolation.project.directDependencies), which made each row
	// heavy. That redundancy is suppressed as of dtrack fork
	// 4.14.2-reliza.3, so the per-violation row is back to ~KB-scale and
	// this can match the default. See memory/dtrack-pagination-fix-stress.md.
	public static final int DTRACK_VIOLATIONS_PAGE_SIZE = 2000;
	
	public static final String NAME_FIELD = "name";
	/** The JSON key of the TEA-facing id in organization, component and artifact records (TEA-2, TEA-5). */
	public static final String TEA_UUID_FIELD = "teaUuid";
	/** The JSON key of the nightly Statistics totals in the organization record (TPF-141). */
	public static final String TOTALS_FIELD = "totals";
	/** Stored finding field every DTrack fetch stamps with the fetch time. */
	public static final String ATTRIBUTED_AT_FIELD = "attributedAt";
	public static final String DESCRIPTION_FIELD = "description";
	public static final String ORGANIZATION_FIELD = "org";
	public static final String PARENT_FIELD = "parent";
	public static final String PARENT_TYPE_FIELD = "parentType";
	public static final String CHILDREN_FIELD = "children";
	public static final String COMPONENT_FIELD = "component";
	public static final String COMPONENTS_FIELD = "components";
	public static final String PRODUCT_FIELD = "product";
	public static final String PRODUCTS_FIELD = "products";
	public static final String STATUS_FIELD = "status";
	public static final String TYPE_FIELD = "type";
	public static final String BRANCH_FIELD = "branch";
	/** The line order of an ingested release (TPF-182, design 3.5.1); written by the ingestion engine only. */
	public static final String LINE_ORDER_FIELD = "lineOrder";
	public static final String PARENT_BRANCH_FIELD = "parentBranch";
	public static final String BRANCHES_FIELD = "branches";
	public static final String TARGET_BRANCH_FIELD = "targetBranch";
	public static final String FEATURE_SET_FIELD = "featureSet";
	public static final String FEATURE_SETS_FIELD = "featureSets";
	public static final String PROJECTS_W_BRANCHES_FIELD = "childProjectsWithBranches";
	public static final String BASE_FEATURE_SET_NAME = "Base Feature Set";
	public static final String DEFAULT_BRANCH_FIELD = "defaultBranch";
	public static final String BASE_TYPE = "BASE";
	public static final String URI_FIELD = "uri";
	public static final String BRANCH_NAME_FIELD = "branchName";
	public static final String RELEASE_FIELD = "release";
	public static final String ORDER_FIELD = "order";
	public static final String COMMIT_FIELD = "commit";
	public static final String COMMITS_FIELD = "commits";
	public static final String COMMIT_RECORDS = "commitRecords";
	public static final String COMMIT_MESSAGE_FIELD = "commitMessage";
	public static final String COMMIT_MESSAGES_FIELD = "commitMessages";
	public static final String COMMIT_AUTHOR_FIELD = "commitAuthor";
	public static final String COMMIT_EMAIL_FIELD = "commitEmail";
	public static final String AUTHENTICATION_FIELD = "authentication";
	public static final String VERSION_FIELD = "version";
	public static final String MARKETING_VERSION_FIELD = "marketingVersion";
	public static final String VERSIONS_FIELD = "versions";
	public static final String NOTES_FIELD = "notes";
	public static final String IDENTIFIER_FIELD = "identifier";
	public static final String ARTIFACTS_FIELD = "artifacts";
	public static final String SYNTHETIC_ARTIFACTS_FIELD = "syntheticArtifacts";
	public static final String ARTIFACT_DETAILS_FIELD = "artifactDetails";
	public static final String ARTIFACT_FIELD = "artifact";
	public static final String DELIVERABLE_FIELD = "deliverable";
	public static final String VCS_TAG_FIELD = "vcsTag";
	public static final String VCS_BRANCH_FIELD = "vcsBranch";
	public static final String SOURCE_CODE_ENTRY_FIELD = "sourceCodeEntry";
	public static final String SOURCE_CODE_ENTRY_DETAILS_FIELD = "sourceCodeEntryDetails";
	public static final String BUILD_ID_FIELD = "buildId";
	public static final String BUILD_URI_FIELD = "buildUri";
	public static final String CICD_META_FIELD = "cicdMeta";
	public static final String DIGESTS_FIELD = "digests";
	public static final String PROJECT_RELEASE_FIELD = "projectRelease";
	public static final String UUIDS_FIELD = "uuids";
	public static final String UUID_FIELD = "uuid";
	public static final String IS_INTERNAL_FIELD = "isInternal";
	public static final String RELEASES_FIELD = "releases";
	public static final String TARGET_RELEASES_FIELD = "targetReleases";
	public static final String PARENT_RELEASES_FIELD = "parentReleases";
	public static final String FIRST_RELEASE_FIELD = "firstRelease";
	public static final String LAST_RELEASE_FIELD = "lastRelease";
	public static final String CONFIGURABLE_PROPS_FIELD = "configurableProps";
	public static final String INFO_PROPS_FIELD = "infoProps";
	public static final String PROPERTIES_FIELD = "properties";
	public static final String PROPERTY_FIELD = "property";
	public static final String SOFTWARE_VERSIONS_FIELD = "softwareVersions";
	public static final String INSTANCE_FIELD = "instance";
	public static final String INSTANCE_UNIT_FIELD = "instanceUnit";
	public static final String INSTANCE_UNITS_FIELD = "instanceUnits";
	public static final String DATA_TYPE_FIELD = "dataType";
	public static final String SCOPE_FIELD = "scope";
	public static final String VALUE_FIELD = "value";
	public static final String EMAIL_FIELD = "email";
	public static final String GITHUB_ID_FIELD = "githubId";
	public static final String OWNER_FIELD = "owner";
	public static final String DATE_PLANNED_FIELD = "datePlanned";
	public static final String DATE_ACTUAL_FIELD = "dateActual";
	public static final String DURATION_FIELD = "duration";
	public static final String SOURCE_RELEASE_FIELD = "sourceRelease";
	public static final String TARGET_RELEASE_FIELD = "targetRelease";
	public static final String SOURCE_PROPERTY_MAP_FIELD = "sourcePropertyMap";
	public static final String TARGET_PROPERTY_MAP_FIELD = "targetPropertyMap";
	public static final String COMMENT_FIELD = "comment";
	public static final String APP_SERVICE_FIELD = "appService";
	public static final String ORCHESTRATOR_FIELD = "orchestrator";
	public static final String USER_FIELD = "user";
	public static final String USERS_FIELD = "users";
	public static final String GLOBAL_ADMIN_FIELD = "isGlobalAdmin";
	public static final String API_KEY_ID_FIELD = "apiKeyId";
	public static final String API_KEY_FIELD = "apiKey";
	public static final String PLACEHOLDER_RELEASE_VERSION = "Placeholder Release";
	public static final String AGENT_DATA_FIELD = "agentData";
	public static final String VERSION_SCHEMA_FIELD = "versionSchema";
	public static final String MARKETING_VERSION_SCHEMA_FIELD = "marketingVersionSchema";
	public static final String VERSION_TYPE_FIELD = "versionType";
	public static final String MODIFIER_FIELD = "modifier";
	public static final String METADATA_FIELD = "metadata";
	public static final String ACTION_FIELD = "action";
	public static final String POLICIES_ACCEPTED_FIELD = "policiesAccepted";
	public static final String PRIMARY_EMAIL_VERIFIED_FIELD = "emailVerified";
	public static final String CREATED_TYPE_FIELD = "createdType";
	public static final String LAST_UPDATED_BY_FIELD = "lastUpdatedBy";
	public static final String LAST_UPDATED_IP_ADDRESS_FIELD = "lastUpdatedIp";
	/** the human behind a key-authenticated write (CLI browser login); absent for plain key calls */
	public static final String LAST_UPDATED_ACTOR_FIELD = "lastUpdatedActor";
	public static final String CREATED_DATE_FIELD = "createdDate";
	public static final String ENVIRONMENT_FIELD = "environment";
	public static final String OPTIONAL_RELEASES_FIELD = "optionalReleases";
	public static final String REVISION_FIELD = "revision";
	public static final String UPDATE_TYPE_FIELD = "updateType"; // programmatic or manual
	public static final String TARGET_TYPE_FIELD = "targetType";
	public static final String TARGET_UUID_FIELD = "targetUuid";
	public static final String DEFAULT_VALUE_FIELD = "defaultValue";
	public static final String NAMESPACE_FIELD = "namespace";
	public static final String CLUSTER_WIDE_NAMESPACE = "CLUSTER--WIDE";
	public static final String DEFAULT_NAMESPACE = "default";
	// Sentinel namespace for the embedded ReARM CD runtime -- when a CLUSTER
	// api key sends data or asks for a BOM scoped to this namespace and we
	// can't resolve a child instance for it, we fall back to the
	// hard-coded ReARM CD BOM in Utils.getHardCodedRearmCdBomJson().
	public static final String REARM_CD_NAMESPACE = "rearm-cd";
	public static final String DEFAULT_CONFIGURATION = "default";
	public static final String DEFAULT_SENDER_ID = "default";
	public static final String IMAGES_FIELD = "images";
	public static final String SENDER_ID_FIELD = "senderId";
	public static final String HASH_FIELD = "hash"; // hash and digest we use interchangeably
	public static final String QUERY_FIELD = "query";
	public static final String DATE_FROM_FIELD = "dateFrom";
	public static final String DATE_TO_FIELD = "dateTo";
	public static final String MATRIX_FIELD = "matrix";
	public static final String APPROVALS_FIELD = "approvals";
	public static final String VCS_REPOSITORY_FIELD = "vcsRepository";
	public static final String SECRET_FIELD = "secret";
	public static final String TAGS_FIELD = "tags";
	public static final String OBJECT_FIELD = "object";
	public static final String PERMISSIONS_FIELD = "permissions";
	public static final String INVITEES_FIELD = "invitees";
	public static final String ALL_EMAILS_FIELD = "allEmails";
	public static final String WHO_INVITED_FIELD = "whoInvited";
	public static final String IS_PRIMARY_FIELD = "isPrimary";
	public static final String IS_VERIFIED_FIELD = "isVerified";
	public static final String EXPIRY_FIELD = "expiry";
	public static final String FEATURE_BRANCH_VERSION_FIELD = "featureBranchVersioning";
	public static final String IS_ACCEPT_MARKETING = "isAcceptMarketing";
	public static final String LIFECYCLE_FIELD = "lifecycle";
	public static final String EVENT_FIELD = "event";
	public static final String CONTENT_FIELD = "content";
	public static final String PACKAGE_TYPE_FIELD = "packageType";
	public static final String PUBLISHER_FIELD = "publisher";
	public static final String GROUP_FIELD = "group";
	public static final String ARTIFACT_VERSION_FIELD = "artifactVersion"; // may be different from release version, i.e. in Google App Engine deployment
	public static final String ENDPOINT_FIELD = "endpoint";
	public static final String INTEGRATION_FIELD = "integration";
	public static final String INTEGRATIONS_FIELD = "integrations";
	public static final String DEPENDENCIES_FIELD = "dependencies";
	public static final Object INTEGRATION_UUID_FIELD = "integrationUuid";
	public static final String PARAMETERS_FIELD = "parameters";
	public static final String ENV_BRANCH_MAP_FIELD = "envBranchMap";
	public static final String OAUTH_ID_FIELD = "oauthId";
	public static final String OAUTH_TYPE_FIELD = "oauthType";
	public static final String IS_REPOSITORY_ENABLED = "isRepositoryEnabled";
	public static final String ONLY_VERSION_FLAG = "onlyVersion";
	public static final String REGISTRY_PROJECT_ID_FIELD = "project_id";
	public static final String REGISTRY_PROJECT_NAME_FIELD = "project_name";
	public static final String REGISTRY_PROJECT_PUBLIC_FIELD = "public";
	public static final String REGISTRY_ROBOT_ID_FIELD = "registryRobotId";
	public static final String ALL_REGISTRY_ROBOTS_FIELD = "allRegistryRobots";
	public static final String ALL_REGISTRY_USERS_FIELD = "allRegistryUsers";
	public static final String REGISTRY_USER_ID_FIELD = "registryUserId";
	public static final String REGISTRY_PROJECTS_FIELD = "registryProjects";
	public static final String All_REGISTRY_PROJECT_MEMBERS_FIELD = "allRegistryProjectMembers";
	public static final String VISIBILITY_FIELD = "visibility";
	public static final String ID_FIELD = "id";
	public static final String USERNAME_FIELD = "username";
	public static final String USER_ID_FIELD = "user_id";
	public static final String ENTITY_NAME_FIELD = "entity_name";
	public static final String KEY_ORDER_FIELD = "keyOrder";
	public static final String STATE_FIELD = "state";
	public static final String CHANGE_FIELD = "change";
	public static final String CHANGES_FIELD = "changes";
	public static final String CHANGE_TYPE_FIELD = "changeType";
	public static final String TICKET_FIELD = "ticket";
	public static final String TICKETS_FIELD = "tickets";
	public static final String TICKET_SUBJECT_FIELD = "ticketSubject";
	public static final String DONE_IN_RELEASE_FIELD = "doneInRelease";
	public static final String TICKETING_SYSTEM_URI_FIELD = "ticketingSystemUri";
	public static final String DATE_DONE_FIELD = "dateDone";
	public static final String CLOUD_ID_FIELD = "cloud_id";
	public static final String DOMAIN_FIELD = "domain";
	public static final String JIRA_INEGRATION_DATA = "jiraIntegrationData";
	public static final String WEBHOOK_ID_FIELD = "webhookId";
	public static final String SUMMARY_FIELD = "summary";
	public static final String NUMBER_FIELD = "number";
	public static final String TITLE_FIELD = "title";
	public static final String CLOSED_DATE_FIELD = "closedDate";
	public static final String MERGED_DATE_FIELD = "mergedDate";
	public static final String RAW_TEXT_FIELD = "rawText";
	public static final String LINKIFIED_TEXT_FIELD = "linkifiedText";
	public static final String PROTECTED_ENVIRONMENTS_FEILD = "protectedEnvironments";
	public static final String KEY_FIELD = "key";
	public static final String PUBLIC_SSH_KEYS_FIELD = "publicSshKeys";
	public static final String MEDIA_TYPE_FIELD = "mediaType";
	public static final String DIGEST_FEILD = "digest";
	public static final String SIZE_FEILD = "size";
	public static final String ACCESS_DATE_FIELD = "accessDate";
	public static final String IP_ADDRESS_FIELD = "ipAddress";
	public static final String NOT_MATCHING_SINCE_FIELD = "notMatchingSince";
	public static final String ALERTS_ENABLED = "alertsEnabled";
	public static final String INSTANCES_FIELD = "instances";
	public static final String INSTANCE_TYPE = "instanceType";
	public static final String EPHEMERAL_PROPERTIES_FIELD = "ephemeralProperties";
	public static final String SPAWN_TYPE_FIELD = "spawnType";
	public static final String CLUSTER_ID_FIELD = "clusterId";
	public static final String REBOM_UUID_FIELD = "rebomUuid";
	public static final String REBOMS_FIELD = "reboms";
	public static final String BOM_INPUTS_FIELD = "bomInputs";
	public static final String BOM_FIELD = "bom";
	public static final String FS_BOM_FIELD = "fsBom";
	public static final String DOWNLOAD_LINKS_FIELD = "downloadLinks";
	public static final String INVENTORY_TYPES_FIELD = "inventoryTypes";
	public static final String DOCUMENT_TYPE_FIELD = "documentType";
	public static final String IDENTIFIERS_FIELD = "identifiers";
	public static final String INTERNAL_BOMS_FIELD = "internalBoms";
	public static final String EXTERNAL_BOMS_FIELD = "externalBoms";
	public static final String BOM_FORMAT_FIELD = "bomFormat";
	public static final String DATE_FIELD = "date";

	public static final UUID EXTERNAL_PROJ_ORG_UUID = new UUID(0,0); // 00000000-0000-0000-0000-000000000000
	public static final String EXTERNAL_PROJ_ORG_STRING = EXTERNAL_PROJ_ORG_UUID.toString();
	
	public static final String JOIN_SECRET_SEPARATOR = "-.-";
	public static final String INSTANCE_URI_META = "instance___uri";

	public static final UUID ALL_INSTANCES = new UUID(0,0); // 00000000-0000-0000-0000-000000000000
	public static final UUID ALL_SPAWNED_INSTANCES = new UUID(0,1); // 00000000-0000-0000-0000-000000000001
	public static final UUID PERMISSION_TO_SPAWN = new UUID(0,2); // 00000000-0000-0000-0000-000000000002
	public static final UUID ALL_CLUSTERS = new UUID(0,3); // 00000000-0000-0000-0000-000000000003
	
	public static final String SPAWNED_INSTANCE_AUTH_CLASS = "spawnedInstance";
	
	public static final String DETAILS_UNAVAILABLE_MESSAGE = "Change details unavailable";

	/** The one answer of a programmatic write for a release it cannot target, missing or not the caller's. */
	public static final String PROGRAMMATIC_RELEASE_NOT_FOUND_MESSAGE =
			"Release not found. Provide either 'release' UUID or 'component' + 'version'.";
	/** As {@link #PROGRAMMATIC_RELEASE_NOT_FOUND_MESSAGE}, for a variant. */
	public static final String PROGRAMMATIC_VARIANT_NOT_FOUND_MESSAGE = "Variant not found in this organization";
	/** As {@link #PROGRAMMATIC_RELEASE_NOT_FOUND_MESSAGE}, for a named component. */
	public static final String PROGRAMMATIC_COMPONENT_NOT_FOUND_MESSAGE = "Component not found in this organization";
	/** An artifact upload's deliverable that is not the named release's own, missing or foreign alike; the id follows. */
	public static final String DELIVERABLE_NOT_FOUND_IN_ORG_PREFIX = "Deliverable not found in this organization: ";
	/** As DELIVERABLE_NOT_FOUND_IN_ORG_PREFIX, for a source code entry. */
	public static final String SCE_NOT_FOUND_IN_ORG_PREFIX = "Source code entry not found in this organization: ";
	
	public static final String ADDED_ON_COMPLETE = "addedOnComplete";
	
	public static final String BASE_INTEGRATION_IDENTIFIER = "base";

	/** The one refusal for a VCS repository a branch cannot link: missing or another organization's. */
	public static final String VCS_REPOSITORY_NOT_FOUND_MESSAGE = "VCS repository not found in this organization";
	/** A build on a branch whose linked VCS repository is unusable, with no VCS uri and type to relink it. */
	public static final String BRANCH_VCS_UNUSABLE_MESSAGE = VCS_REPOSITORY_NOT_FOUND_MESSAGE
			+ ": the branch's linked VCS repository is not available; supply the VCS uri and VCS type (vcstype)"
			+ " so the build can relink the branch to this organization's repository";
	/** The one refusal for a source code entry a build cannot record for its organization, whatever the cause. */
	public static final String SCE_NOT_RESOLVABLE_MESSAGE =
			"Source code entry not found in this organization: this commit cannot be recorded";
	
	public record ApprovalRole (String id, String displayView) {}
	public static final Set<ApprovalRole> DEFAULT_APPROVAL_ROLES = Set.of(
		new ApprovalRole("DEV", "Development"),
		new ApprovalRole("QA", "QA"),
		new ApprovalRole("QA_AUTO", "Automated QA"),
		new ApprovalRole("PM", "Project Management"),
		new ApprovalRole("MARKETING", "Marketing"),
		new ApprovalRole("CLIENT", "Client"),
		new ApprovalRole("EXEC", "Exec")
	);

	/*** Artifact Tags ***/
	public static final String TAG_FIELD = "tag";
	public static final String FILE_NAME_FIELD = "fileName";
	/** The key of an artifact input object (GraphQL {@code ArtifactInput}) that holds the uploaded file. */
	public static final String ARTIFACT_FILE_FIELD = "file";
	/** The key of an artifact input object that says how its {@link #ARTIFACT_FILE_FIELD} part was packed (TPF-281). */
	public static final String FILE_COMPRESSION_FIELD = "fileCompression";
	public static final String DOWNLOADABLE_ARTIFACT = "downloadableArtifact";
	public static final String ARTIFACT_COVERAGE_TYPE_TAG_KEY = "COVERAGE_TYPE";
	public static final String ARTIFACT_LIFECYCLE_DECLARED_TAG_KEY = "LIFECYCLE_DECLARED";
	public static final String ARTIFACT_LIFECYCLE_TAG_KEY = "LIFECYCLE";
	public static final String VDR_SNAPSHOT_TYPE_TAG_KEY = "VDR_SNAPSHOT_TYPE";
	public static final String VDR_SNAPSHOT_VALUE_TAG_KEY = "VDR_SNAPSHOT_VALUE";
	public static final String VDR_SNAPSHOT_TRIGGER_TAG_KEY = "VDR_SNAPSHOT_TRIGGER";
	public static final String VDR_SNAPSHOT_KEY_TAG_KEY = "VDR_SNAPSHOT_KEY";
	/** System tag on an artifact ReARM generated itself (value {@code true}); see ReleaseData.syntheticArtifacts. */
	public static final String SYNTHETIC_ARTIFACT_TAG_KEY = "syntheticArtifact";
	/** System tag naming the release a synthetic artifact was generated for (value: the release uuid). */
	public static final String SYNTHETIC_OF_RELEASE_TAG_KEY = "syntheticOfRelease";
	/** System tag on a generated part of a submission draft, until Finalize binds it (value: the draft uuid). */
	public static final String SUBMISSION_DRAFT_TAG_KEY = "submissionDraft";
	/** System tag on the generated aggregated SBOM a TEA publication serves (value {@code true}; task TEA-5). */
	public static final String TEA_AGGREGATE_TAG_KEY = "teaAggregate";
	/** System tag naming the TEA publication a generated aggregate belongs to (value: the publication uuid). */
	public static final String TEA_PUBLICATION_TAG_KEY = "teaPublication";
	/**
	 * System tag carrying the content digest of a generated TEA aggregate: the sha256 of the merged
	 * document without serialNumber, version and metadata.timestamp, properties sorted. Equal digests
	 * mean an unchanged aggregate, so a re-publish uploads nothing.
	 */
	public static final String TEA_CONTENT_DIGEST_TAG_KEY = "teaContentDigest";
	/**
	 * System tag naming the SBOM profile a generated TEA aggregate is the aggregate of (value: the profile
	 * name; task TEA-28): with {@link #TEA_AGGREGATE_TAG_KEY} it identifies the release's row of that name.
	 */
	public static final String TEA_PROFILE_NAME_TAG_KEY = "teaProfileName";
	/** System tag on the living VEX a TEA publication serves (value {@code true}; FDAW-25 3.2). */
	public static final String TEA_VEX_TAG_KEY = "teaVex";
	/** System tag on the device support statement a TEA publication serves (value {@code true}; FDAW-35 3.2). */
	public static final String TEA_DEVICE_STATEMENT_TAG_KEY = "teaDeviceStatement";

	/*** K8s Labels
	 * refer to https://helm.sh/docs/chart_best_practices/labels/
	 * ***/
	public static final String HELM_NAME_LABEL = "app.kubernetes.io/instance";
	// set on every pod of a Deployment (resp. Argo Rollout) ReplicaSet; Job pods never carry either
	public static final String K8S_POD_TEMPLATE_HASH_LABEL = "pod-template-hash";
	public static final String ARGO_ROLLOUTS_POD_TEMPLATE_HASH_LABEL = "rollouts-pod-template-hash";
	// key of containerStatuses[].state once the container has exited
	public static final String K8S_CONTAINER_STATE_TERMINATED = "terminated";
	public static final String K8S_CONTAINER_STATE_WAITING = "waiting";
	
	public enum ArtifactCoverageType {
		DEV,
		TEST,
		BUILD_TIME;
		
		public static ArtifactCoverageType get(String typeString) {
			ArtifactCoverageType retType = null;
			for (ArtifactCoverageType ct : ArtifactCoverageType.values()) {
				if (ct.toString().equalsIgnoreCase(typeString)) {
					retType = ct;
					break;
				}
			}
			return retType;
		}
	}
	
	/*** Properties ***/
	public static final String INSTANCE_PUBLIC_IP_PROPERTY = "PUBLIC_IP";
	public static final String INSTANCE_BITNAMI_SEALED_SECRETS_CERT_PROPERTY = "SEALED_SECRETS_CERT";
	public static final String FQDN_PROPERTY = "FQDN";

	public static final String BUNDLE_CONFIGURATION_PROPERTY = "CONFIGURATION";
	public static final String INTEGRATION_TYPE_PROPERTY = "reliza:devops:integrationType";
	public static final String ARGOCD_NAMESPACE = "argocd";
	
	/*** Release Tags ***/
	public static final String HELM_APP_VERSION = "HELM_APP_VERSION";
	
	public enum ProgrammaticType {
		MANUAL,
		AUTO,
		MANUAL_AND_AUTO,
		API,
		TEST;
		
		private ProgrammaticType () {}
	}
	
	public enum AuthPrincipalType {
		MANUAL,
		PROGRAMMATIC;
		
		private AuthPrincipalType() {}
	}
	
	public static final List<StatusEnum> RELEASE_STATUSES = Collections.unmodifiableList(List.of(StatusEnum.DRAFT,
			StatusEnum.COMPLETE, StatusEnum.REJECTED));
	
	public enum ApprovalState {
		APPROVED,
		DISAPPROVED,
		UNSET
	}
	
	public enum StatusEnum {
		ANY,
		ACTIVE,
		APPROVED,
		ARCHIVED,
		COMPLETE,
		DRAFT,
		IGNORED,
		// Schedule-driven workload (k8s Job / CronJob etc.). The
		// dep is included in the instance plan CDX (operator wants
		// to see the version that last ran) but it does NOT
		// participate in product-release matching at all -- the
		// actual deployed version legitimately lags the target
		// until the job next runs. Behaviour differs from TRANSIENT
		// (which still requires versions to agree when both sides
		// have the dep) and from IGNORED (which is fully omitted).
		JOB,
		PENDING,
		REJECTED,
		REQUIRED,
		TRANSIENT
		;
		
		public static StatusEnum get(String statusString) {
			StatusEnum retSe = null;
			for (StatusEnum se : StatusEnum.values()) {
				if (se.toString().equalsIgnoreCase(statusString)) {
					retSe = se;
					break;
				}
			}
			return retSe;
		}
		
		private StatusEnum() {}
	}
	
	public enum RegistryProjectStatus {
		PUBLIC,
		PRIVATE,
		RELIZAARTIFACTS;

		private RegistryProjectStatus () {}
	}
	
	public enum OauthType {
		GITHUB,
		GOOGLE,
		MICROSOFT,
		RELIZA_KEYCLOAK_OWN,
		RELIZA_KEYCLOAK_GITHUB,
		RELIZA_KEYCLOAK_MICROSOFT,
		RELIZA_KEYCLOAK_GOOGLE;
		
		private OauthType () {}
	}
	
	public enum UserStatus {
		ACTIVE,
		INACTIVE;
		
		private UserStatus () {}
	}
	
	public enum UserGroupStatus {
		ACTIVE,
		INACTIVE;
		
		private UserGroupStatus () {}
	}

	/** Status of an API key group (TPF-91); its own enum so it never crosses with UserGroupStatus. */
	public enum ApiKeyGroupStatus {
		ACTIVE,
		INACTIVE;

		private ApiKeyGroupStatus () {}
	}

	/** INTERNAL groups hold FREEFORM keys and feed RBAC; CUSTOMER groups hold EXTERNAL keys and feed TEA reads only (FDAW-25). */
	public enum ApiKeyGroupKind {
		INTERNAL,
		CUSTOMER;

		private ApiKeyGroupKind () {}
	}
	
	public enum TableName {
		AGENTS("agents"),
		AGENT_IDENTITIES("agent_identities"),
		AGENT_IDENTITY_CREDENTIALS("agent_identity_credentials"),
		AGENT_SESSIONS("agent_sessions"),
		AGENT_BOARDS("agent_boards"),
		AGENT_TASKS("agent_tasks"),
		AGENT_TASK_ROLE_CONFIGS("agent_task_role_configs"),
		API_KEYS("api_keys"),
		API_KEY_ACCESS("api_key_access"),
		APP_SERVICES("app_service"),
		ARTIFACTS(CommonVariables.ARTIFACTS_FIELD),
		AGENT_POLICIES("agent_policies"),
		COMMITTERS("committers"),
		CLIENTS("clients"),
		SITES("sites"),
		SHIPPED_PRODUCTS("shipped_products"),
		DEVICES("devices"),
		DEVICE_EVENTS("device_events"),
		SIGNING_KEYS("signing_keys"),
		SBOM_SIGNING_KEYS("sbom_signing_keys"),
		SIGNATURE_VERIFICATIONS("signature_verifications"),
		MODEL_ONTOLOGIES("model_ontologies"),
		DELIVERABLES("deliverables"),
		RESOURCE_GROUPS("resource_groups"),
		APPROVAL_MATRIX("approval_matrix"),
		APPROVAL_ENTRY("approval_entries"),
		APPROVAL_POLICY("approval_policies"),
		NOTIFICATION_SUBSCRIPTION("notification_subscriptions"),
		NOTIFICATION_CHANNEL("notification_channels"),
		NOTIFICATION_CHANNEL_GROUP("notification_channel_groups"),
		NOTIFICATION_OUTBOX_EVENT("notification_outbox_events"),
		NOTIFICATION_READ("notification_reads"),
		AUDIT("audit"),
		BRANCHES("branches"),
		CHANGES("changes"),
		COMPONENTS(CommonVariables.COMPONENTS_FIELD),
		INSTANCES("instances"),
		INSTANCE_DATA("instance_data"),
		INSTANCE_DATA_PLAN("instance_data_plan"),
		INSTANCE_DATA_ACTUAL("instance_data_actual"),
		INSTANCE_UNITS("instances"),
		INTEGRATIONS("integrations"),
		MARKETING_RELEASES("marketing_releases"),
		ORCHESTRATORS("orchestrators"),
		ORGANIZATIONS("organizations"),
		PROPERTIES(CommonVariables.PROPERTIES_FIELD),
		PULL_REQUESTS("pull_requests"),
		RELEASES(CommonVariables.RELEASES_FIELD),
		RELEASE_REBOMS("release_reboms"),
		RELEASE_REFERENCES("release_references"),
		TICKETS(CommonVariables.TICKETS_FIELD),
		SECRETS("secrets"),
		SOURCE_CODE_ENTRIES("source_code_entries"),
		USERS("users"),
		USER_GROUPS("user_groups"),
		API_KEY_GROUPS("api_key_groups"),
		PERMISSION_TEMPLATES("permission_templates"),
		TEAMS("teams"),
		VARIANTS("variants"),
		VCS_REPOSITORIES("vcs_repositories"),
		VERSION_ASSIGNMENTS("version_assignments"),
		VEX_STATEMENT_PROPOSAL("vex_statement_proposals"),
		SAFETY_CONTEXT_PROPOSAL("safety_context_proposals"),
		SAFETY_CONTEXT_RECORD("safety_context_records"),
		MITIGATION_ATTESTATION("mitigation_attestations"),
		ATTESTATION("attestations"),
		VULNERABILITY_RECORDS("vulnerability_records"),
		VULN_ANALYSIS("vuln_analysis"),
		PACKAGE_SETTINGS("package_settings"),
		PERSPECTIVE("perspectives"),
		SBOM_PROFILE("sbom_profiles"),
		SBOM_OVERLAY_RULE("sbom_overlay_rules"),
		SUBMISSION("submissions"),
		TEA_PROFILE("tea_profiles"),
		TEA_PUBLICATION("tea_publications"),
		UPSTREAM_FOLLOWS("upstream_follows"),
		UPSTREAM_ITEMS("upstream_items"),
		UPSTREAM_SOURCES("upstream_sources"),
		WEBHOOKS("webhooks"),
		WEBHOOK_DELIVERIES("webhook_deliveries")
		;
		
		private String name;
		
		private TableName(String name) {
			this.name = name;
		}
		
		@Override
		@JsonValue
		public String toString() {
			return this.name;
		}
		
		public static TableName get(String name) {
			TableName retTn = null;
			for (TableName tn : TableName.values()) {
				if (tn.toString().equalsIgnoreCase(name)) {
					retTn = tn;
					break;
				}
			}
			return retTn;
		}
	}
	
	public enum AuthorizationStatus {
		AUTHORIZED,
		FORBIDDEN;
		
		private AuthorizationStatus() {}
	}

	public enum SpawnType {
		MANUAL,
		RELIZA_AUTO;
		
		private SpawnType () {}
	}

	public enum InstanceType {
		STANDALONE_INSTANCE,
		CLUSTER_INSTANCE,
		CLUSTER;
		
		private InstanceType () {}
	}

	public enum InstanceStateType {
		PLAN,
		ACTUAL;

		private InstanceStateType () {}
	}

	// this is currently based on the k8s pod lifecycle but may be extended later
	// https://kubernetes.io/docs/concepts/workloads/pods/pod-lifecycle/
	// also taking known values from the state.statetype.reason field (Error, CrashLoopBackOff, ImagePullBackOff, Completed)
	public enum ServiceState {
		COMPLETED,
		CRASHLOOPBACKOFF,
		ERROR,
		ERRIMAGEPULL,
		IMAGEPULLBACKOFF,
		OOMKILLED,
		PENDING,
		WAITING,
		RUNNING,
		SUCCEEDED,
		FAILED,
		TERMINATING,
		TERMINATED,
		UNKNOWN,
		UNSET
		;
		
		private ServiceState() {}
	}
	
	@Data
	@Builder()
	public static class AuthHeaderParse implements AuthPrincipal {

		private static final Logger log = LoggerFactory.getLogger(AuthHeaderParse.class);

		@Setter(AccessLevel.PRIVATE) private ApiTypeEnum type;
		@Setter(AccessLevel.PRIVATE) private UUID objUuid;
		@Setter(AccessLevel.PRIVATE) private String apiKey;
		@Setter(AccessLevel.PRIVATE) private String apiKeyId;
		@Setter(AccessLevel.PRIVATE) private UUID orgUuid;
		@Setter(AccessLevel.PRIVATE) private String keyOrder;
		@Setter(AccessLevel.PRIVATE) private String remoteIp;
		/**
		 * Set when the caller presented a ReARM access token instead of the key secret: the
		 * token was already verified against the stored key (signature, expiry, audience and
		 * secret fingerprint), so isMatchingApiKey short-circuits to this uuid and apiKey stays null.
		 */
		@Setter(AccessLevel.PRIVATE) private UUID verifiedKeyUuid;
		/** CLI browser login: the user who approved the session this token came from */
		@Setter(AccessLevel.PRIVATE) private UUID actorUser;
		/** CLI browser login: the login session the token was minted for, so what it recorded about the device can be found */
		@Setter(AccessLevel.PRIVATE) private UUID cliSession;
		/** Federated identity exchange: the rules that admitted the token and the external identity behind it */
		@Setter(AccessLevel.PRIVATE) private FederatedContext federation;
		/** Slot of the secret that matched (Basic) or that the access token was exchanged with (Bearer). */
		private Integer matchedSecretSlot;
		private AuthorizationStatus authStatus = AuthorizationStatus.FORBIDDEN;

		/** Principal for a request authenticated by an access token issued for this key. */
		public static AuthHeaderParse fromVerifiedKey(io.reliza.model.ApiKey ak, Integer slot, String ipAddr) {
			ApiTypeEnum type = ak.getObjectType();
			String apiKeyId = type + "__" + ak.getObjectUuid();
			if (type == ApiTypeEnum.FREEFORM || (ak.getKeyOrder() != null && !ak.getKeyOrder().isEmpty())) {
				apiKeyId = apiKeyId + "__ord__" + ak.getKeyOrder();
			}
			AuthHeaderParseBuilder b = AuthHeaderParse.builder().type(type).objUuid(ak.getObjectUuid())
					.keyOrder(ak.getKeyOrder()).apiKeyId(apiKeyId).remoteIp(ipAddr).verifiedKeyUuid(ak.getUuid()).matchedSecretSlot(slot);
			if (type == ApiTypeEnum.ORGANIZATION || type == ApiTypeEnum.ORGANIZATION_RW) b.orgUuid(ak.getOrg());
			return b.build();
		}

		/** Principal for a CLI-session access token: the key, plus the user who logged in as the actor. */
		public static AuthHeaderParse fromVerifiedSession(io.reliza.model.ApiKey ak, UUID actorUser, String ipAddr) {
			return fromVerifiedSession(ak, actorUser, null, ipAddr);
		}

		/** As above, naming the CLI login session the token belongs to. */
		public static AuthHeaderParse fromVerifiedSession(io.reliza.model.ApiKey ak, UUID actorUser, UUID cliSession,
				String ipAddr) {
			AuthHeaderParse p = fromVerifiedKey(ak, null, ipAddr);
			p.setActorUser(actorUser);
			p.setCliSession(cliSession);
			return p;
		}


		/** A federated exchange delivered this principal: a FEDERATED identity row or a FREEFORM key a rule binds to. */
		public static AuthHeaderParse fromVerifiedFederation(io.reliza.model.ApiKey ak, FederatedContext federation, String ipAddr) {
			AuthHeaderParse p = fromVerifiedKey(ak, null, ipAddr);
			p.setFederation(federation);
			return p;
		}
		/** FREEFORM and USER keys carry their own permission set (USER additionally clamped by the owner's); FEDERATED rows compute theirs from the trust rules. */
		public boolean isRbacKey() {
			return type == ApiTypeEnum.FREEFORM || type == ApiTypeEnum.USER || type == ApiTypeEnum.FEDERATED;
		}

		/** A stored key order is a uuid text; anything else in a presented order renders as {@code __ord__?}. */
		private static final Pattern PLAIN_KEY_ORDER = Pattern.compile("[A-Za-z0-9-]{1,64}");

		/**
		 * The identity a credential-path log line writes, and the rate limiter's bucket for a presented key: the parsed
		 * type and object uuid (an enum name and a canonical uuid, never the client's bytes), plus {@code __ord__} and the
		 * key order only when the order is a plain token as stored orders are, else {@code __ord__?}; nothing after the
		 * object for a null or empty order. Empty for a parse without a type or an object, so a malformed header logs no
		 * id at all. For a principal built from a key row ({@link #fromVerifiedKey} and its siblings) it equals {@link #getApiKeyId()} for every
		 * type a Basic can present; a FEDERATED principal, whose stored order is {@code provider:repository}, renders
		 * {@code __ord__?}. The presented id text ({@link #getApiKeyId()} of a parsed header) is never logged: its order
		 * part is free text that can carry line breaks. Never log this object itself either: its {@code toString()}
		 * prints the secret and the id text.
		 */
		public String canonicalId() {
			if (type == null || objUuid == null) return "";
			String id = type + "__" + objUuid;
			if (keyOrder == null || keyOrder.isEmpty()) return id;
			return id + "__ord__" + (PLAIN_KEY_ORDER.matcher(keyOrder).matches() ? keyOrder : "?");
		}
		/** The access token came from a federated exchange (a FEDERATED identity row, or a Free Form key a rule binds to). */
		public boolean isFederated() {
			return federation != null;
		}
		/** A FEDERATED identity row acting through a template rule: permissions computed at check time, creation through its own gate. */
		public boolean isFederatedIdentity() {
			return federation != null && type == ApiTypeEnum.FEDERATED;
		}

		public static AuthHeaderParse parseAuthHeader(HttpHeaders headers, String ipAddr) {
			final String authorization = headers.getFirst(HttpHeaders.AUTHORIZATION);
			// based on parser from Gitblit project - Apache 2.0
			if (authorization == null || !authorization.toLowerCase().startsWith("basic")) {
				return AuthHeaderParse.builder().build();
			}
			AuthHeaderParseBuilder ahpBuilder = AuthHeaderParse.builder();
			try {
			    // Authorization: Basic base64credentials
			    String base64Credentials = authorization.substring("Basic".length()).trim();
			    byte[] credDecoded = Base64.getDecoder().decode(base64Credentials);
			    String credentials = new String(credDecoded, StandardCharsets.UTF_8);
			    // credentials = username:password
			    final String[] values = credentials.split(":", 2);
			    ahpBuilder.apiKey(values[1]);

			    // resolve key order if present
			    String[] orderParse = values[0].split("__ord__", 2);
			    if (orderParse.length > 1) {
			    	ahpBuilder.keyOrder = orderParse[1];
			    }
			    ahpBuilder.apiKeyId = values[0];

			    // resolve uuids and type
				String[] typeProj = orderParse[0].split("__", 0);
				ApiTypeEnum parsedType = ApiTypeEnum.valueOf(typeProj[0]);
				if (parsedType == ApiTypeEnum.EXTERNAL) {
					// The hard boundary of task TEA-3: an external key reaches nothing but TEA, so no Basic
					// credential path (programmatic GraphQL, the programmatic token endpoint, the download
					// endpoints, the rate limiter) ever sees one as a principal.
					log.debug("EXTERNAL keys authenticate at the TEA token endpoint only; refused a Basic credential from {}", ipAddr);
					return AuthHeaderParse.builder().build();
				}
			    ahpBuilder.type(parsedType);
				ahpBuilder.objUuid(UUID.fromString(typeProj[1]));
				if(typeProj.length > 2 && typeProj[2].startsWith("ORGANIZATION")){
					ahpBuilder.orgUuid(UUID.fromString(typeProj[3]));
				} else if (typeProj[0].startsWith("ORGANIZATION")) {
					ahpBuilder.orgUuid(ahpBuilder.objUuid);
				}
				ahpBuilder.remoteIp(ipAddr);
			} catch (RuntimeException e) {
				// Malformed Basic Authorization header. Most commonly an
				// unsubstituted CI/CD template variable (e.g. "$(ReARM-ApiKeyId)")
				// or a scanner probe -- i.e. an external client sending
				// garbage at the HTTP boundary, not an internal bug.
				// Without this catch the unchecked exception propagates up
				// through the filter chain and Spring logs a full stack
				// trace at ERROR level, which both pollutes operator alerts
				// and gives anyone hitting the endpoint a free log-spam
				// amplifier. Return an empty AHP so the caller treats the
				// request as unauthenticated; DEBUG keeps the cause
				// available without filling disk.
				// the class name only: the message of UUID.fromString or ApiTypeEnum.valueOf quotes the client's text
				log.debug("Malformed Basic Authorization header from {} -- treating as unauthenticated. Cause: {}",
						ipAddr, e.getClass().getSimpleName());
				return AuthHeaderParse.builder().build();
			}
			return ahpBuilder.build();
		}



		@Override
		public AuthPrincipalType getAuthPrincipalType() {
			return AuthPrincipalType.PROGRAMMATIC;
		}
		
	}
	
	/**
	 * The external identity a federated access token carries: which rules admitted it and the
	 * provider claims kept for authorization (repository) and provenance (ref, sha, run, actor).
	 */
	public record FederatedContext(List<UUID> ruleUuids, String provider, String issuer, String owner, String repository,
			String repositoryUri, String ref, String sha, String workflowRef, String environment, String event,
			String actor, String runId) {}

	public enum CallType {
		ADMIN,
		GLOBAL_ADMIN,
		INIT, // initial actions - i.e. create 1st org
		ESSENTIAL_READ, // read access to essential data only (e.g. org info, tag keys)
		READ,
		WRITE;
		
		private CallType() {}
	}
	
	public enum RequestType {
		REST,
		GRAPHQL;
		
		private RequestType() {}
	}
	
	public enum Removable {
		YES,
		NO;
	}
	
	public record TagRecord (String key, String value, Removable removable) {
		public TagRecord(String key, String value, Removable removable){
			this.key = key;
			this.value = value;
			this.removable = (removable != null) ? removable : Removable.YES;
		}
		public TagRecord(String key, String value){
			this(key, value, Removable.YES);
		}
	}
	
	/**
	 * Response shape for getversion / getNewVersion. Includes the
	 * resolved release's current {@code lifecycle} so the caller can
	 * detect that a component-level trigger has already pre-emptively
	 * moved the release to a terminal state (REJECTED, CANCELLED) and
	 * abort the rest of the CI pipeline instead of charging into a
	 * downstream {@code addrelease} that will collide on the V31
	 * dedup gate. Null when no release was created (onlyVersion path).
	 */
	public record VersionResponse (String version, String dockerTagSafeVersion, String changelog,
			Boolean releaseAlreadyExists, String lifecycle) {
		public VersionResponse(String version, String dockerTagSafeVersion, String changelog) {
			this(version, dockerTagSafeVersion, changelog, false, null);
		}
		public VersionResponse(String version, String dockerTagSafeVersion, String changelog,
				Boolean releaseAlreadyExists) {
			this(version, dockerTagSafeVersion, changelog, releaseAlreadyExists, null);
		}
	}
	
	public enum PullRequestState {
		OPEN,
		CLOSED,
		MERGED;

		public static PullRequestState get(String stateString) {
			PullRequestState retPrs = null;
			for (PullRequestState prs : PullRequestState.values()) {
				if (prs.toString().equalsIgnoreCase(stateString)) {
					retPrs = prs;
					break;
				}
			}
			return retPrs;
		}
	}
	
	public enum VisibilitySetting {
		PUBLIC,
		ORG_INTERNAL,
		ADMIN_INVITATION
	}
	
	public enum RegistryBotPermissionType {
		PULL_REPO,
		PUSH_REPO,
		PUSH_CHART,
		PULL_CHART;

	}
	
	public enum IntegrateType {
		FOLLOW,
		TARGET,
		NONE;
	}
	
	public enum InstallationType {
		DEMO,
		OSS,
		SAAS,
		MANAGED_SERVICE;
	}
	
	public enum PerspectiveType {
		PERSPECTIVE,
		PRODUCT;
	}

	public enum InstanceEventType {
		DEPLOYMENT,
		ARCHIVAL;
	}

	/**
	 * Controls whether non-base branches append a branch-derived suffix to
	 * semver, four-part, and calver versions.
	 *
	 * APPEND: append branch namespace to version (e.g., 1.2.3-feat_x)
	 * NO_APPEND: do not append; rely on conflict suffix (-0, -1, ...) for collisions
	 * APPEND_EXCEPT_FOLLOW_VERSION: append for all branches and feature sets, except
	 *   those that have at least one dependency with the follow-version option enabled
	 *   (treated as NO_APPEND for such branches)
	 * INHERIT: component-level only; defer to organization setting
	 */
	public enum BranchSuffixMode {
		APPEND,
		NO_APPEND,
		APPEND_EXCEPT_FOLLOW_VERSION,
		INHERIT;
	}

	/**
	 * Org-level mode for sid (Software IDentification) PURL emission.
	 * DISABLED: no sid PURLs emitted; tenant-supplied pkg:sid/... values pass through unchanged.
	 * ENABLED_STRICT: sid emitted org-wide; component/perspective overrides not honored.
	 * ENABLED_FLEXIBLE: sid emitted org-wide, but components and (SaaS) perspectives may override
	 *   the per-component decision and supply their own authority.
	 */
	public enum SidPurlMode {
		DISABLED,
		ENABLED_STRICT,
		ENABLED_FLEXIBLE;
	}

	/**
	 * Component- and perspective-level sid override.
	 * Only meaningful -- and only writeable -- when the org is in ENABLED_FLEXIBLE mode.
	 * INHERIT: defer to higher level; ENABLE: opt-in for this component/perspective;
	 * DISABLE: opt-out for this component/perspective.
	 */
	public enum SidPurlOverride {
		INHERIT,
		ENABLE,
		DISABLE;
	}

}
