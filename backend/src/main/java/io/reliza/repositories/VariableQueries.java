/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import io.reliza.common.CommonVariables;

class VariableQueries {
	
	private VariableQueries() {} // non-initializable


	/** API Key Access **/
	
	protected static final String FIND_API_KEY_ACCESS_BY_ORGANIZATION = """
		 		SELECT DISTINCT ON (aka.api_key_uuid) aka.* FROM rearm.api_key_access aka
				where aka.org = :orgUuid 
				ORDER BY aka.api_key_uuid, aka.access_date DESC
		 		""";
	
	 protected static final String COUNT_KEY_ACCESS_BY_KEY_ID = """
		 		SELECT COUNT(aka.*) FROM rearm.api_key_access aka
				where aka.api_key_uuid = :keyUuid
		 		""";
	 
	 /** API Key **/
 
	/** A key row is live while it has a legacy secret column or a status other than REVOKED (registry robot rows always); a deleted key is not. */
	protected static final String API_KEY_LIVE = "((ak.api_key IS NOT NULL OR (ak.record_data->>'status' IS NOT NULL AND ak.record_data->>'status' <> 'REVOKED')) OR "
			+ "(ak.object_type = 'REGISTRY_ORG' OR ak.object_type = 'REGISTRY_USER'))";

	protected static final String FIND_API_KEY_BY_UUID = "SELECT * from rearm.api_keys ak WHERE " + API_KEY_LIVE + " AND ak.uuid = :uuid";

	protected static final String LOCK_API_KEY_LIVENESS = "SELECT " + API_KEY_LIVE + " FROM rearm.api_keys ak WHERE ak.uuid = :uuid FOR UPDATE";

	protected static final String FIND_API_KEY_BY_ID_AND_TYPE = "SELECT * from rearm.api_keys ak WHERE (ak.api_key IS NOT NULL OR (ak.record_data->>'status' IS NOT NULL AND ak.record_data->>'status' <> 'REVOKED')) and "
			+ "ak.object_uuid = :uuid and ak.object_type = :type and ak.org = :org";

	// Liveness rule used above: a key is live when it still carries a legacy
	// column hash, or when its record_data status says so (ACTIVE / INACTIVE).
	// Legacy tombstones have a NULL column and no status key; rows deleted by
	// deleteApiKey carry status REVOKED. A key created without a secret yet
	// has a NULL column but status ACTIVE, so it stays visible.
	// Mint-side variant: includes revoked / tombstoned rows.
	// Used only by setObjectApiKey so it can UPDATE a tombstone in place rather
	// than INSERT and collide on the (object_uuid, object_type, org, key_order)
	// unique index. Every other read path keeps the NULL filter so revoked
	// keys remain invisible to auth + listing + archive-loop callers.
	protected static final String FIND_API_KEY_INCLUDING_REVOKED_BY_ID_AND_TYPE = "SELECT * from rearm.api_keys ak WHERE "
			+ "ak.object_uuid = :uuid and ak.object_type = :type and ak.org = :org";

	protected static final String FIND_API_KEY_ORG_BY_ID_AND_TYPE = "SELECT * from rearm.api_keys ak WHERE (ak.api_key IS NOT NULL OR (ak.record_data->>'status' IS NOT NULL AND ak.record_data->>'status' <> 'REVOKED')) and "
			+ "ak.object_uuid = :uuid and ak.object_type = :type and (:keyOrder IS NULL OR ak.key_order = :keyOrder)";
	
	protected static final String FIND_API_KEY_BY_ID_AND_TYPE_WITHOUT_ORDER = "SELECT * from rearm.api_keys ak WHERE (ak.api_key IS NOT NULL OR (ak.record_data->>'status' IS NOT NULL AND ak.record_data->>'status' <> 'REVOKED')) and "
			+ "ak.object_uuid = :uuid and ak.object_type = :type and (ak.key_order IS NULL OR ak.key_order = '')";

	protected static final String FIND_REGISTRY_API_KEY = "SELECT * from rearm.api_keys ak WHERE "
			+ "ak.object_uuid = :objUuid and ak.object_type = :type and ak.org = :orgUuid";

	protected static final String FIND_USER_API_KEY_BY_USER_ID_AND_ORG = "SELECT * from rearm.api_keys ak WHERE (ak.api_key IS NOT NULL OR (ak.record_data->>'status' IS NOT NULL AND ak.record_data->>'status' <> 'REVOKED')) and "
			+ "ak.object_uuid = :userUuid and ak.object_type = 'USER' and ak.org = :orgUuid";
	
	protected static final String FIND_HELD_API_KEYS_BY_USER_AND_ORG = "SELECT * from rearm.api_keys ak WHERE (ak.api_key IS NOT NULL OR (ak.record_data->>'status' IS NOT NULL AND ak.record_data->>'status' <> 'REVOKED')) and "
			+ "ak.object_type = 'FREEFORM' and ak.org = :orgUuid and ak.record_data->>'holder' = cast(:userUuid as varchar)";

	protected static final String FIND_USER_API_KEYS_BY_USER = "SELECT * from rearm.api_keys ak WHERE (ak.api_key IS NOT NULL OR (ak.record_data->>'status' IS NOT NULL AND ak.record_data->>'status' <> 'REVOKED')) and "
			+ "((ak.object_uuid = :userUuid and ak.object_type = 'USER') or ak.record_data->>'holder' = cast(:userUuid as varchar))";
	
	protected static final String FIND_API_KEYS_BY_ORGANIZATION = "SELECT * from rearm.api_keys ak WHERE ((ak.api_key IS NOT NULL OR (ak.record_data->>'status' IS NOT NULL AND ak.record_data->>'status' <> 'REVOKED')) OR "
			+ "((ak.object_type = 'REGISTRY_ORG' OR ak.object_type = 'REGISTRY_USER') AND "
			+ "cast (ak.record_data->>'registryRobotId' as integer) > -1)) and ak.org = :orgUuid";
	 
	 /** Organization **/ 
	
	
	 /** User **/
	 
	protected static final String FIND_USERS_BY_ORGANIZATION = """
			SELECT * FROM rearm.users
			WHERE jsonb_contains(record_data, jsonb_build_object('org', jsonb_build_array(:orgUuidAsString))) 
			AND (record_data->>'status' = 'ACTIVE')
			""";

	protected static final String FIND_USERS_BY_ORGANIZATION_INCLUDING_INACTIVE = """
			SELECT * FROM rearm.users
			WHERE jsonb_contains(record_data, jsonb_build_object('org', jsonb_build_array(:orgUuidAsString)))
			""";

	protected static final String FIND_USER_BY_ID_WITH_ORGANIZATION = """
			SELECT * FROM rearm.users
			WHERE uuid = :userUuid 
			AND jsonb_contains(record_data, jsonb_build_object('org', jsonb_build_array(:orgUuidAsString))) 
			AND (record_data->>'status' = 'ACTIVE')
			""";
	
	protected static final String FIND_USER_BY_EMAIL = """
		WITH search_emails AS (select uuid as emuuid, jsonb_array_elements(record_data->'allEmails')->>'email'
		AS email from rearm.users)
		SELECT * FROM rearm.users u, search_emails WHERE ((u.uuid = search_emails.emuuid
		AND search_emails.email = :email) OR (u.uuid = search_emails.emuuid AND u.record_data->>'email' = :email)) 
		AND (u.record_data->>'status' = 'ACTIVE') limit 1;
			""";
	

	// Similar to FIND_USER_BY_EMAIL but won't filter on active users, used to resolve new registrations
	/* License seat census (TPF-167 D1, T-4): four statements per census, whatever the number of organizations. */
	protected static final String CENSUS_ACTIVE_USERS = """
			SELECT uuid, created_date, cast(record_data as text) FROM rearm.users
			WHERE coalesce(record_data->>'status', 'ACTIVE') = 'ACTIVE'
			""";

	protected static final String CENSUS_ACTIVE_GLOBAL_ADMINS = """
			SELECT uuid, created_date, cast(record_data as text) FROM rearm.users
			WHERE record_data->>'isGlobalAdmin' = 'true'
			AND coalesce(record_data->>'status', 'ACTIVE') = 'ACTIVE'
			""";

	protected static final String CENSUS_USER_GROUPS = """
			SELECT uuid, cast(record_data as text) FROM rearm.user_groups
			""";

	protected static final String CENSUS_ORGANIZATION_UUIDS = """
			SELECT uuid FROM rearm.organizations
			WHERE coalesce(record_data->>'status', '') <> 'ARCHIVED'
			""";

	protected static final String STAMP_USER_LAST_LOGIN = """
			UPDATE rearm.users SET record_data = jsonb_set(record_data, '{lastLoginDate}', to_jsonb(cast(:at as text)), true)
			WHERE uuid = :uuid
			""";

	protected static final String FIND_ANY_USER_BY_EMAIL = """
		WITH search_emails AS (select uuid as emuuid, jsonb_array_elements(record_data->'allEmails')->>'email'
		AS email from rearm.users)
		SELECT * FROM rearm.users u, search_emails WHERE ((u.uuid = search_emails.emuuid
		AND search_emails.email = :email) OR (u.uuid = search_emails.emuuid AND u.record_data->>'email' = :email)) 
		limit 1;
			""";
	
	protected static final String FIND_USER_BY_GITHUB_ID = "select * from rearm.users u where u.record_data->>'"
			+ CommonVariables.GITHUB_ID_FIELD + "' = :githubId AND (u.record_data->>'"
			+ CommonVariables.STATUS_FIELD +"'is null OR u.record_data->>'"
			+ CommonVariables.STATUS_FIELD +"' <> 'INACTIVE')"; //
	
	protected static final String FIND_USER_BY_OAUTH_ID_AND_TYPE = "select * from rearm.users u where u.record_data->>'"
			+ CommonVariables.OAUTH_TYPE_FIELD + "' = :oauthType AND u.record_data->>'" 
			+ CommonVariables.OAUTH_ID_FIELD + "' = :oauthId AND (u.record_data->>'"
			+ CommonVariables.STATUS_FIELD +"'is null OR u.record_data->>'"
			+ CommonVariables.STATUS_FIELD +"' <> 'INACTIVE')"; //

	/** As FIND_USER_BY_OAUTH_ID_AND_TYPE, inactive accounts included: tells a deactivated account at sign-in. */
	protected static final String FIND_ANY_USER_BY_OAUTH_ID_AND_TYPE = "select * from rearm.users u where u.record_data->>'"
			+ CommonVariables.OAUTH_TYPE_FIELD + "' = :oauthType AND u.record_data->>'"
			+ CommonVariables.OAUTH_ID_FIELD + "' = :oauthId";
	
	protected static final String FIND_ALL_USERS_CREATED_AFTER_DATE = "select * from rearm.users u where"
			+ " u.created_date > cast (:cutOffDate as timestamptz)";

	// jsonb @> containment (instead of an EXISTS jsonb_array_elements scan) so the
	// jsonb_path_ops GIN index from V47 (idx_users_permission_objects) can serve it.
	// `arr @> '[{"object":"<id>"}]'` matches any user whose permission array has an
	// element containing object==:objectId -- semantically equal to the prior scan.
	protected static final String FIND_USERS_BY_PERMISSION_OBJECT = "select * from rearm.users u"
			+ " WHERE u.record_data->'permissions'->'permissions'"
			+ " @> jsonb_build_array(jsonb_build_object('object', cast(:objectId as text)))";
	
	
	/** Audit **/
	
	protected static final String RETRIEVE_AUDIT_RECORDS_FOR_ENTITY = "SELECT * FROM rearm.audit a WHERE "
			+ "a.entity_name = :tableName AND a.entity_uuid = cast (:entUuidAsStr as UUID) ORDER BY a.revision desc LIMIT cast (:limitAsStr as bigint) "
			+ "OFFSET cast (:offsetAsStr as bigint)";

	protected static final String RETRIEVE_ENTITY_REVISION = "SELECT * FROM rearm.audit a WHERE "
			+ "a.entity_name = :tableName AND a.entity_uuid = cast (:entUuidAsStr as UUID) AND a.revision = cast (:revisionAsStr as int)";

	protected static final String RETRIEVE_ALL_AUDIT_REVISIONS = "SELECT * FROM rearm.audit a WHERE"
			+ " a.revision_record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "' = :orgUuid and a.entity_name = :tableName AND a.revision_created_date >"
			+ " cast (:cutOffDate as timestamptz)";

	protected static final String RETRIEVE_ALL_AUDIT_REVISIONS_BY_ORG = "SELECT * FROM rearm.audit a WHERE a.revision_record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "' = :orgUuid";

	protected static final String RETRIEVE_AUDIT_RECORDS_FOR_ENTITY_BY_DATES = "SELECT * FROM rearm.audit a WHERE"
			+ " a.revision_record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "' = :orgUuid and a.entity_name = :tableName AND a.revision_created_date >"
			+ " cast (:dateFrom as timestamptz)"
			+ " AND a.revision_created_date < cast (:dateTo as timestamptz) ORDER BY a.revision desc LIMIT cast (:limitAsStr as bigint)";

	protected static final String RETRIEVE_AUDIT_RECORDS_FOR_SINGLE_ENTITY_BY_DATES = "SELECT * FROM rearm.audit a WHERE"
			+ " a.entity_uuid = cast (:entUuidAsStr as UUID) AND"
			+ " a.entity_name = :tableName AND a.revision_created_date > cast (:dateFrom as timestamptz)" 
			+ " AND a.revision_created_date < cast (:dateTo as timestamptz) ORDER BY a.revision desc LIMIT :limit"
			+ " OFFSET :offset";
	
	
	/*
	* SystemInfo
	*/

	protected static final String FIND_SYSTEM_INFO = "select * from rearm.system_info s where s.id = 1";
	
	protected static final String MAKE_USER_GLOBAL_ADMIN = "update rearm.users set record_data = jsonb_set(record_data, '{isGlobalAdmin}', 'true') where uuid = :userId";

	// Write-once, and atomic because it is one statement: whichever pod gets there first sets the
	// pepper and everyone else reads that value back. Two pods generating different peppers and
	// last-write-winning would leave tokens signed by one rejected by the other.
	protected static final String SET_API_TOKEN_PEPPER_IF_ABSENT =
			"update rearm.system_info set data = jsonb_set(data, '{apiTokenPepper}', to_jsonb(cast(:pepper as text)))"
			+ " where id = 1 and coalesce(data->>'apiTokenPepper', '') = ''";

	// Fan-out drained-at watermark per org (TPF-114): an in-place stamp of one key of the
	// fanOutDrainedAt map; creates the map when absent. Bookkeeping: no revision, no audit row.
	// "Absent" includes a JSON null: the whole-record setters write every SystemInfoData field,
	// a null map as "fanOutDrainedAt": null, and a plain coalesce does not see that (it is not
	// SQL NULL), so 'null'::jsonb || {...} would store an ARRAY and break every later read of
	// the row. Anything that is not a jsonb object is therefore replaced by an empty map.
	protected static final String STAMP_FANOUT_DRAINED_AT =
			"update rearm.system_info set data = jsonb_set(data, '{fanOutDrainedAt}',"
			+ " (case when jsonb_typeof(data->'fanOutDrainedAt') = 'object'"
			+ " then data->'fanOutDrainedAt' else '{}'::jsonb end)"
			+ " || jsonb_build_object(cast(:org as text), cast(:at as text)))"
			+ " where id = 1";
	// Fan-out walk state per org (TPF-137): an in-place stamp of one key of the fanOutWalk map, the
	// whole {cutoff, cursor} object; creates the map when absent (a JSON null included, as above).
	// Bookkeeping: no revision, no audit row.
	protected static final String STAMP_FANOUT_WALK =
			"update rearm.system_info set data = jsonb_set(data, '{fanOutWalk}',"
			+ " (case when jsonb_typeof(data->'fanOutWalk') = 'object'"
			+ " then data->'fanOutWalk' else '{}'::jsonb end)"
			+ " || jsonb_build_object(cast(:org as text),"
			+ " jsonb_build_object('cutoff', cast(:cutoff as text), 'cursor', cast(:cursor as text))))"
			+ " where id = 1";
	// Removes the org's walk state (the drain completed); a no-op when absent. path = {fanOutWalk,<org>}.
	protected static final String CLEAR_FANOUT_WALK =
			"update rearm.system_info set data = data #- cast(:path as text[]) where id = 1";
	// TEA custom domain assignment (TPF-142): sets or replaces one key of the teaHostAssignments map
	// in place; creates the map when absent (a JSON null included, as STAMP_FANOUT_DRAINED_AT explains).
	// Content a global administrator wrote, written in place because system_info has no audit funnel
	// and its whole-record setters race with the scheduler stamps (architecture D1); logged by the service.
	protected static final String ASSIGN_TEA_HOST =
			"update rearm.system_info set data = jsonb_set(data, '{teaHostAssignments}',"
			+ " (case when jsonb_typeof(data->'teaHostAssignments') = 'object'"
			+ " then data->'teaHostAssignments' else '{}'::jsonb end)"
			+ " || jsonb_build_object(cast(:host as text), cast(:org as text)))"
			+ " where id = 1";
	// Removes one host from the map (TPF-142); the host is a bound text in an array path, never a
	// text-array literal built from it; a no-op when the map or the key is absent.
	protected static final String UNASSIGN_TEA_HOST =
			"update rearm.system_info set data = data #- array['teaHostAssignments', cast(:host as text)] where id = 1";
	// The committed map as JSON text with the row locked FOR UPDATE until the caller's transaction ends
	// (TPF-142): the one statement takes the lock and answers past any managed copy.
	protected static final String CURRENT_TEA_HOST_ASSIGNMENTS_FOR_UPDATE =
			"select data->>'teaHostAssignments' from rearm.system_info where id = 1 for update";
	
	/*
	 * Resource Groups
	 */
	protected static final String FIND_RESOURCE_GROUP_BY_ORG = """
				select * from rearm.resource_groups a where a.record_data->>'org' = 
				:orgUuidAsString
			""";

	protected static final String FIND_RESOURCE_GROUP_BY_ID_ORG = """
			select * from rearm.resource_groups a where a.record_data->>'uuid' = 
			:uuid and a.record_data->>'org' = :orgUuidAsString
		""";
	
	/*
	 * Deliverables
	 */
	protected static final String FIND_DELIVERABLE_BY_DIGEST_RECORD = """
	    select * from rearm.deliverables a where a.record_data->>'org' = :orgUuidAsString 
	    and a.record_data @> jsonb_build_object('softwareMetadata', jsonb_build_object('digestRecords', jsonb_build_array(jsonb_build_object('algo',:algo,'scope',:scope,'digest',:digest))));
	""";
	
	protected static final String FIND_DELIVERABLE_BY_DIGEST_ANY_ALGO = """
		    select * from rearm.deliverables a where a.record_data->>'org' = :orgUuidAsString 
		    and a.record_data @> jsonb_build_object('softwareMetadata', jsonb_build_object('digestRecords', jsonb_build_array(jsonb_build_object('scope',:scope,'digest',:digest))));
		""";
	
	protected static final String FIND_DELIVERABLE_BY_DIGEST_AND_COMPONENT = """
			SELECT * FROM rearm.deliverables a
				WHERE a.record_data @> jsonb_build_object('softwareMetadata', jsonb_build_object('digestRecords', jsonb_build_array(jsonb_build_object('digest',:digest))))
				AND cast (a.record_data->>'branch' as UUID) in (select uuid from rearm.branches where
					record_data->>'component' = :compUuidAsStr)
				AND (a.record_data->>'status' != 'ARCHIVED' or a.record_data->>'status' is null)
			""";
	
	protected static final String LIST_DELIVERABLES_BY_COMPONENT = "select * from rearm.deliverables a"
			+ " where cast (a.record_data->>'" + CommonVariables.BRANCH_FIELD + "' as UUID) in"
			+ " (select uuid from rearm.branches where"
			+ " record_data->>'" + CommonVariables.COMPONENT_FIELD + "' = :compUuidAsStr)"
			+ " and (a.record_data->>'status' != 'ARCHIVED' or a.record_data->>'status' is null)";

	protected static final String LIST_DELIVERABLES_BY_ORG = "select * from rearm.deliverables a where a.record_data->>'org' = :orgUuidAsString";

	protected static final String FIND_DELIVERABLE_BY_BUILD_ID = "select * from rearm.deliverables a"
			+ " where a.record_data->'softwareMetadata'->>'buildId' = :query AND a.record_data->>'" + 
			CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString"
			+ " and (a.record_data->>'status' != 'ARCHIVED' or a.record_data->>'status' is null)";
	
	/*
	 * Artifacts
	 */
	protected static final String LIST_ARTIFACTS_BY_ORG = "select * from rearm.artifacts a where a.record_data->>'org' = :orgUuidAsString";
	
	// Caps per-tick scan + downstream API calls to DTrack. Ordered FIFO by
	// upload (createdDate ASC) so a burst of new BOMs doesn't starve older
	// ones still waiting to be processed. Returns UUIDs only so the
	// every-minute scheduler can iterate with a heap-pressure guard between
	// findById materializations -- at most one Artifact (and one row's JSONB
	// snapshot) is resident in the persistence context. Loading full rows
	// up front triggered Hibernate dirty-checking snapshots that deep-copy
	// the metrics JSONB via serialize->bytes->deserialize, large enough on
	// projects with thousands of vulns to OOM the scheduler thread.
	// dtrackFetchSkipUntil filter excludes artifacts whose last fetch attempt
	// threw and whose backoff window hasn't elapsed. Most rows have no fetch
	// failure history (skipUntil IS NULL) so the filter is essentially a
	// no-op on the happy path; only artifacts actively in backoff are excluded.
	// Storage is flat at metrics->>'dtrackFetchSkipUntil' (DependencyTrackIntegration
	// fields serialize at the top level of metrics, mirroring dtrackSubmissionFailed).
	// ISO-8601 string cast to timestamptz matches FlowControl's sbomReconcileSkipUntil
	// pattern in ReleaseRepository.findUuidsOfReleasesPendingSbomReconcile.
	// split_part(.., '[', 1) strips any trailing zone-region suffix ("...Z[GMT]")
	// before the cast: a buggy writer (since fixed) stored ZonedDateTime.toString()
	// values that Postgres can't cast, and one such row threw for the whole query,
	// stalling the scheduler. Stripping the suffix keeps those legacy rows castable
	// so they get picked up and rewritten with a clean Instant string (self-heal).
	// DTrack dedup ordering: when multiple artifacts share a stored
	// digest, prefer one that already has a dependencyTrackProject
	// (so dedup picks the existing target instead of a sibling that's
	// also still pending). Within each group, oldest-first so dedup
	// is deterministic across runs. Self-skip stays in the caller --
	// keeping the SQL self-blind so the same query is reusable.
	protected static final String FIND_ARTIFACTS_BY_STORED_DIGEST = "select * from rearm.artifacts a where a.record_data->>'org' = :orgUuidAsString"
	+ " and record_data @> jsonb_build_object('digestRecords', jsonb_build_array(jsonb_build_object('digest',:digest)))"
	+ " order by (case when a.metrics->>'dependencyTrackProject' is not null"
	+ "                  and a.metrics->>'dependencyTrackProject' <> '' then 0 else 1 end) asc,"
	+ "          a.record_data->>'createdDate' asc";
	
	// UUID-only finder. Used by callers (findReleaseDatasByDtrackProjects) that
	// only need the artifact identities -- loading the full Artifact entity row
	// fired Hibernate's snapshot deep-copy on the metrics JSONB column for every
	// result, which contributed to the same heap-pressure pattern PR #92 / #94
	// closed elsewhere.
	protected static final String FIND_ARTIFACT_UUIDS_BY_DTRACK_PROJECTS = """
			select a.uuid from rearm.artifacts a where a.metrics->>'dependencyTrackProject' in (:dtrackProjectIds)
		""";

	// UUID-only -- caller (VulnAnalysisUpdateService) feeds the UUID
	// straight to computeArtifactMetrics(uuid). Avoids materializing
	// full Artifact rows (and their JSONB-snapshot deep copies) in the
	// persistence context for a finding-affected sweep that can return
	// large lists org-wide.
	//
	// TPF-131: the id is matched through the V103 GIN over rearm.vuln_ids(metrics) (spelled
	// exactly as the index expression, or the planner does not match it), and the exact
	// containment on the same element (purl and vulnId together) filters only the rows the
	// bitmap returns. The location guard keeps the old answer for a null location (the old
	// equality was never true; a containment would match a finding stored with "purl": null).
	// An id over 512 bytes is not in the index array and is not found (V103 header).
	protected static final String FIND_ARTIFACTS_WITH_VULNERABILITY = """
			SELECT uuid FROM rearm.artifacts
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND cast(:location as text) IS NOT NULL
				AND rearm.vuln_ids(metrics) @> ARRAY[cast(:findingId as text)]
				AND metrics->'vulnerabilityDetails' @> jsonb_build_array(
					jsonb_build_object('purl', cast(:location as text), 'vulnId', cast(:findingId as text)))
			""";

	// Notifications fan-out enrichment (Phase 2c): given a vuln primary id,
	// find every artifact in the org whose metrics carry it. Distinct from
	// FIND_ARTIFACTS_WITH_VULNERABILITY above which requires a purl too --
	// at fan-out time we know the vulnPrimaryId but not which purl(s) it
	// landed against, since one CVE can affect multiple components in
	// the same org.
	// TPF-131: the primary id only, as before (an alias is not a match here: the event names
	// the primary id); the GIN on rearm.vuln_ids(metrics) selects the rows, the containment
	// keeps those where the id is a finding's vulnId.
	protected static final String FIND_ARTIFACTS_WITH_VULN_ID = """
			SELECT uuid FROM rearm.artifacts
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND rearm.vuln_ids(metrics) @> ARRAY[cast(:vulnId as text)]
				AND metrics->'vulnerabilityDetails' @> jsonb_build_array(
					jsonb_build_object('vulnId', cast(:vulnId as text)))
			""";

	// Notifications fan-out: the most recent artifact-metrics scan stamp in an
	// org, as epoch seconds. lastScanned is stored as a JSON number, which is
	// why V74's index casts it to float; this query is shaped to use that index
	// (equality on org, max() over the cast expression).
	//
	// Answers "has the pipeline that writes the CVE -> release link run for
	// this org since a given moment?" The affected-release guard needs that
	// answer before it may conclude a vulnerability affects nothing: an empty
	// resolve only means "nothing is affected" if the metrics behind it are
	// current. NULL means the org has no scanned artifact at all, which is
	// itself definitive -- nothing can be carrying the vuln.
	protected static final String FIND_MAX_LAST_SCANNED_EPOCH_FOR_ORG = """
			SELECT max(cast(metrics->>'lastScanned' as float)) FROM rearm.artifacts
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND metrics->>'lastScanned' IS NOT NULL
			""";

	// Notifications fan-out enrichment (S-3): the distinct package purls a
	// vuln landed against in the org, ordered for a deterministic pick when
	// one CVE affects multiple packages.
	// TPF-131: the GIN on rearm.vuln_ids(metrics) selects the rows first, so only the
	// documents that carry the id are unnested.
	protected static final String FIND_VULN_PURLS_FOR_VULN_ID = """
			SELECT DISTINCT vuln->>'purl' FROM rearm.artifacts a,
				jsonb_array_elements(a.metrics->'vulnerabilityDetails') AS vuln
				WHERE a.record_data->>'org' = :orgUuidAsString
				AND a.metrics IS NOT NULL
				AND rearm.vuln_ids(a.metrics) @> ARRAY[cast(:vulnId as text)]
				AND vuln->>'vulnId' = :vulnId
				AND vuln->>'purl' IS NOT NULL
				ORDER BY 1
			""";

	protected static final String FIND_ARTIFACTS_WITH_VIOLATION = """
			SELECT uuid FROM rearm.artifacts
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND EXISTS (
					SELECT 1 FROM jsonb_array_elements(metrics->'violationDetails') AS violation
					WHERE violation->>'purl' = :location
					AND violation->>'type' = :findingId
				)
			""";

	protected static final String FIND_ARTIFACTS_WITH_WEAKNESS = """
			SELECT uuid FROM rearm.artifacts
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND EXISTS (
					SELECT 1 FROM jsonb_array_elements(metrics->'weaknessDetails') AS weakness
					WHERE weakness->>'location' = :location
					AND (weakness->>'cweId' = :findingId OR weakness->>'ruleId' = :findingId)
				)
			""";
	
	/*
	 * Branches and Feature Sets
	 */
	protected static final String FIND_ALL_BRANCHES_OF_COMPONENT = "select * from rearm.branches b where b.record_data->>'"
			+ CommonVariables.COMPONENT_FIELD + "' = :compUuidAsString AND b.record_data->>'status' != 'ARCHIVED'";
	
	protected static final String FIND_BRANCHES_OF_COMPONENT_BY_STATUS = "select * from rearm.branches b where b.record_data->>'"
			+ CommonVariables.COMPONENT_FIELD + "' = :compUuidAsString" + " and b.record_data->>'" + CommonVariables.STATUS_FIELD + "' = :status";

	protected static final String FIND_BASE_BRANCH_OF_COMPONENT = "select * from rearm.branches b where b.record_data->>'"
			+ CommonVariables.COMPONENT_FIELD + "' = :compUuidAsString" + " and b.record_data->>'" + CommonVariables.TYPE_FIELD + "' = '"
			+ CommonVariables.BASE_TYPE + "' and b.record_data->>'" + CommonVariables.STATUS_FIELD + "' != 'ARCHIVED'";

	protected static final String FIND_BRANCHES_OF_ORG = "select * from rearm.branches b where b.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString AND b.record_data->>'status' != 'ARCHIVED'";
	
	protected static final String FIND_BRANCHES_BY_CHILD_COMPONENT_AND_BRANCH = "select * from rearm.branches b where b.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString AND b.record_data->>'status' != 'ARCHIVED' AND "
			+ "record_data @> jsonb_build_object('dependencies', jsonb_build_array(jsonb_build_object('uuid', :compUuidAsString, 'branch', :branchUuidAsString))) ";

	protected static final String FIND_FEATURE_SETS_BY_CHILD_COMPONENT = "select * from rearm.branches b where b.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString AND b.record_data->>'status' != 'ARCHIVED' AND "
			+ "record_data @> jsonb_build_object('dependencies', jsonb_build_array(jsonb_build_object('uuid', :compUuidAsString))) ";
	
	protected static final String FIND_FEATURE_SETS_WITH_DEPENDENCY_PATTERNS = "select * from rearm.branches b where b.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString AND b.record_data->>'status' != 'ARCHIVED' AND "
			+ "b.record_data->>'autoIntegrate' = 'ENABLED' AND "
			+ "jsonb_array_length(COALESCE(b.record_data->'dependencyPatterns', '[]'::jsonb)) > 0";
	
	/*
	 * Components
	 */ 
	protected static final String FIND_COMPONENTS_BY_ORG = "select * from rearm.components p where p.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString"
			+ " and (p.record_data->>'status' != 'ARCHIVED' or p.record_data->>'status' is null)";
	
	protected static final String FIND_COMPONENTS_BY_ORG_BY_TYPE = "select * from rearm.components p where p.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString and p.record_data->>'" + CommonVariables.TYPE_FIELD + "' = :componentTypeAsString"
			+ " and (p.record_data->>'status' != 'ARCHIVED' or p.record_data->>'status' is null)";

	/** TPF-100 (TPF-74 child 1): the list projection; the predicates are FIND_COMPONENTS_BY_ORG's, verbatim. */
	protected static final String FIND_COMPONENT_REFS_BY_ORG = "select cast(p.uuid as text), p.record_data->>'"
			+ CommonVariables.NAME_FIELD + "', p.record_data->>'" + CommonVariables.TYPE_FIELD + "',"
			+ " p.record_data->>'status', p.record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "', p.record_data->>'vcs',"
			+ " p.record_data->>'kind'"
			+ " from rearm.components p where p.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString"
			+ " and (p.record_data->>'status' != 'ARCHIVED' or p.record_data->>'status' is null)";

	/** TPF-100: as FIND_COMPONENT_REFS_BY_ORG with FIND_COMPONENTS_BY_ORG_BY_TYPE's type predicate. */
	protected static final String FIND_COMPONENT_REFS_BY_ORG_BY_TYPE = "select cast(p.uuid as text), p.record_data->>'"
			+ CommonVariables.NAME_FIELD + "', p.record_data->>'" + CommonVariables.TYPE_FIELD + "',"
			+ " p.record_data->>'status', p.record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "', p.record_data->>'vcs',"
			+ " p.record_data->>'kind'"
			+ " from rearm.components p where p.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString and p.record_data->>'" + CommonVariables.TYPE_FIELD + "' = :componentTypeAsString"
			+ " and (p.record_data->>'status' != 'ARCHIVED' or p.record_data->>'status' is null)";
	
	protected static final String FIND_COMPONENT_BY_PARENT = """
			SELECT * FROM rearm.components p
				WHERE p.record_data->>'parent' =:parentUuidAsString 
					AND p.record_data->>'org' = :orgUuidAsString
			""";
	
	protected static final String FIND_COMPONENT_BY_ORG_NAME_TYPE = """
				SELECT * from rearm.components p WHERE 
				p.record_data->>'org' = :orgUuidAsString 
				AND p.record_data->>'name' = :componentName
				AND p.record_data->>'type' = :componentType
				AND (p.record_data->>'status' != 'ARCHIVED' 
					OR p.record_data->>'status' IS NULL)
			""";
	
	protected static final String FIND_COMPONENTS_BY_BRANCH = "select * from rearm.components p where p.uuid = (select cast (b.record_data->>'"
			+ CommonVariables.COMPONENT_FIELD + "' as uuid) from rearm.branches b where b.uuid = cast (:branchUuidAsString as uuid))"
			+ " and (p.record_data->>'status' != 'ARCHIVED' or p.record_data->>'status' is null)";

	protected static final String FIND_COMPONENTS_BY_SOURCE_CODE_ENTRY = "select * from rearm.components p where p.uuid = (select cast (b.record_data->>'"
			+ CommonVariables.COMPONENT_FIELD + "' as uuid) from rearm.branches b where b.uuid = (select cast (sce.record_data->>'"
			+ CommonVariables.BRANCH_FIELD + "' as uuid) from rearm.source_code_entries sce where sce.uuid = cast (:sourceCodeEntryUuidAsString as uuid)))"
			+ " and (p.record_data->>'status' != 'ARCHIVED' or p.record_data->>'status' is null)";
	
	protected static final String FIND_COMPONENTS_BY_APPROVAL_POLICY = """
				SELECT * from rearm.components c 
				WHERE c.record_data->>'approvalPolicy' = :approvalPolicyUuid
				AND c.record_data->>'status' != 'ARCHIVED';
			""";
	
	protected static final String FIND_COMPONENT_BY_VCS_AND_PATH = """
			SELECT * from rearm.components c 
			WHERE c.record_data->>'vcs' = :vcsUuidAsString
			AND c.record_data->>'org' = :orgUuidAsString
			AND (
				c.record_data->>'repoPath' = :repoPath 
				OR (
					(NULLIF(c.record_data->>'repoPath', '') IS NULL OR c.record_data->>'repoPath' = '.') 
					AND (NULLIF(:repoPath, '') IS NULL OR :repoPath = '.')
				)
			)
			AND (c.record_data->>'status' IS NULL OR c.record_data->>'status' != 'ARCHIVED');
		""";
			
	/*
	 * ReleaseReboms
	 */
	 protected static final String FIND_RELEASE_REBOM_BY_RELEASE_AND_ORG = """
		SELECT * from rearm.release_reboms r where r.record_data->>'release' = :releaseUuidAsString
		AND r.record_data->>'org' = :orgUuidAsString
		""";

	protected static final String EXISTS_RELEASE_REBOM_LISTING_REBOM_ID = """
		SELECT EXISTS (SELECT 1 FROM rearm.release_reboms
			WHERE record_data->'reboms' @> jsonb_build_array(
				jsonb_build_object('rebomId', cast(:rebomIdAsString as text))))
		""";

	/*
	 * SCORE-71 ADR-1: the stored merged rows of the seed releases and of every release of the same
	 * organization above them (parentReleases, transitively) are emptied, and the revision and
	 * last_updated_date of every one of those records move, already empty or not, so a store fenced on
	 * an earlier read is refused (ADR-11). UNION (not UNION ALL) ends the walk on a cycle. The step
	 * finds the parents of each release of the level by whole-column containment, one probe of
	 * idx_releases_record_data_gin (V13/V61) per release: the @> operator form, as no index serves
	 * jsonb_contains() or jsonb_exists() over jsonb_path_query_array.
	 */
	private static final String INVALIDATE_RELEASE_REBOMS_ABOVE_TAIL = """
		  UNION
			SELECT p.uuid::text FROM rearm.releases p JOIN above a
				ON p.record_data->>'org' = :orgUuidAsString
			   AND p.record_data @> jsonb_build_object('parentReleases',
					jsonb_build_array(jsonb_build_object('release', a.u)))
		)
		UPDATE rearm.release_reboms rr
		   SET record_data = jsonb_set(rr.record_data, '{reboms}', '[]'::jsonb),
			   revision = rr.revision + 1,
			   last_updated_date = now()
		 WHERE rr.record_data->>'org' = :orgUuidAsString
		   AND rr.record_data->>'release' IN (SELECT u FROM above)
		""";

	protected static final String INVALIDATE_RELEASE_REBOMS_OF_RELEASES_AND_ABOVE = """
		WITH RECURSIVE above(u) AS (
			SELECT r.uuid::text FROM rearm.releases r
			 WHERE r.record_data->>'org' = :orgUuidAsString
			   AND r.uuid::text = ANY(CAST(:seedReleaseUuidsAsStrings AS text[]))
		""" + INVALIDATE_RELEASE_REBOMS_ABOVE_TAIL;

	protected static final String INVALIDATE_RELEASE_REBOMS_OF_COMPONENT_RELEASES_AND_ABOVE = """
		WITH RECURSIVE above(u) AS (
			SELECT r.uuid::text FROM rearm.releases r
			 WHERE r.record_data->>'org' = :orgUuidAsString
			   AND r.record_data->>'component' = :componentUuidAsString
		""" + INVALIDATE_RELEASE_REBOMS_ABOVE_TAIL;

	/*
	 * SCORE-71 ADR-11: the record of a release read as scalars (uuid, revision, created epoch millis,
	 * record_data), so the persistence context is neither read nor written; the predicate of
	 * FIND_RELEASE_REBOM_BY_RELEASE_AND_ORG, so the same record is found.
	 */
	protected static final String READ_RELEASE_REBOM_STAMP = """
		SELECT r.uuid::text, r.revision, cast(extract(epoch from r.created_date) * 1000 as bigint), r.record_data::text
		FROM rearm.release_reboms r WHERE r.record_data->>'release' = :releaseUuidAsString
		AND r.record_data->>'org' = :orgUuidAsString
		""";

	protected static final String UPDATE_RELEASE_REBOM_IF_REVISION = """
		UPDATE rearm.release_reboms SET record_data = CAST(:recordData AS jsonb), revision = revision + 1,
		last_updated_date = now() WHERE uuid = :uuid AND revision = :revision
		""";

	protected static final String INSERT_RELEASE_REBOM_IF_ABSENT = """
		INSERT INTO rearm.release_reboms (uuid, revision, schema_version, created_date, last_updated_date, record_data)
		SELECT CAST(:uuid AS uuid), 0, 0, now(), now(), CAST(:recordData AS jsonb)
		WHERE NOT EXISTS (SELECT 1 FROM rearm.release_reboms e WHERE e.record_data->>'release' = :releaseUuidAsString
		AND e.record_data->>'org' = :orgUuidAsString)
		""";



	/*
	 * Releases
	 */

	protected static final String FIND_RELEASE_BY_ID_AND_ORG = """
			SELECT * from rearm.releases r where r.uuid = :releaseUuid
			AND r.record_data->>'org' = :orgUuidAsString
			""";
	
	protected static final String FIND_ALL_RELEASES_OF_BRANCH = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.BRANCH_FIELD + "' = :branchUuidAsString ORDER BY r.created_date desc LIMIT cast (:limitAsStr as bigint) "
			+ "OFFSET cast (:offsetAsStr as bigint)";

	protected static final String FIND_ALL_RELEASES_OF_BRANCH_UP_TO_DATE = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.BRANCH_FIELD + "' = :branchUuidAsString AND r.created_date < :upToDate "
			+ "ORDER BY r.created_date desc LIMIT cast (:limitAsStr as bigint) "
			+ "OFFSET cast (:offsetAsStr as bigint)";

	/**
	 * The releases of a branch that carry a line order, highest first (TPF-182, design 3.5.1): the first step of
	 * a branch's window, served by the partial index releases_branch_line_order (V106). Answers nothing for a
	 * branch that never held an ingested release.
	 */
	protected static final String FIND_LINE_ORDERED_RELEASES_OF_BRANCH = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.BRANCH_FIELD + "' = :branchUuidAsString and r.record_data->>'"
			+ CommonVariables.LINE_ORDER_FIELD + "' is not null order by (r.record_data->>'"
			+ CommonVariables.LINE_ORDER_FIELD + "') collate \"C\" desc LIMIT cast (:limitAsStr as bigint)";

	protected static final String FIND_LINE_ORDERED_RELEASES_OF_BRANCH_UP_TO_DATE = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.BRANCH_FIELD + "' = :branchUuidAsString and r.record_data->>'"
			+ CommonVariables.LINE_ORDER_FIELD + "' is not null and r.created_date < :upToDate order by (r.record_data->>'"
			+ CommonVariables.LINE_ORDER_FIELD + "') collate \"C\" desc LIMIT cast (:limitAsStr as bigint)";

	protected static final String FIND_ALL_RELEASES_OF_BRANCH_WHERE_IN_SCE = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.BRANCH_FIELD + "' = :branchUuidAsString "
			+ "and r.record_data->>'" + CommonVariables.SOURCE_CODE_ENTRY_FIELD + "' in (:sces) "
			+ "ORDER BY r.created_date desc LIMIT cast (:limitAsStr as bigint) "
			+ "OFFSET cast (:offsetAsStr as bigint)";

	protected static final String FIND_RELEASES_OF_BRANCH_BETWEEN_DATES = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.BRANCH_FIELD + "' = :branchUuidAsString" 
			+ " AND r.created_date > cast (:fromDate as timestamptz)"
			+ " AND r.created_date <= cast (:toDate as timestamptz)"
			+ " ORDER BY r.created_date desc ";

	// SBOM-changelog lineage queries (prev / next / fork-point). Only CANCELLED
	// releases are excluded -- a CANCELLED release never really existed. REJECTED
	// releases ARE kept in the lineage on purpose: a rejected build is a real
	// artifact set, and in gate workflows (a build rejected by a gate, then a
	// fixed build passes) the user expects the passing release's "Changes in
	// SBOM Components" to diff against the rejected predecessor, not skip it.
	protected static final String FIND_PREVIOUS_RELEASES_OF_BRANCH_FOR_RELEASE =
			"""
			WITH PreviousRelease AS (
				SELECT *,
					LAG(uuid) OVER (
						ORDER BY created_date
					) as previous_release_uuid
				FROM rearm.releases r where r.record_data->>'branch' = :branch
				AND r.record_data->>'lifecycle' NOT IN ('CANCELLED')
			)	
			""" 
			+ "select previous_release_uuid from PreviousRelease where record_data->>'branch' = :branch AND uuid = :release ORDER BY created_date desc;";
	
		protected static final String FIND_NEXT_RELEASES_OF_BRANCH_FOR_RELEASE = 
			"""
			WITH NextRelease AS (
				SELECT *,
					LEAD(uuid) OVER (
						ORDER BY created_date
					) as next_release_uuid
				FROM rearm.releases r where r.record_data->>'branch' = :branch
				AND r.record_data->>'lifecycle' NOT IN ('CANCELLED')
			)	
			""" 
			+ "select next_release_uuid from NextRelease where record_data->>'branch' = :branch AND uuid = :release ORDER BY created_date desc;";

	protected static final String FIND_LATEST_RELEASE_BEFORE_TIMESTAMP = """
			SELECT uuid FROM rearm.releases r
			WHERE r.record_data->>'branch' = :branchUuidAsString
			AND r.created_date < cast(:timestamp as timestamptz)
			AND r.record_data->>'lifecycle' NOT IN ('CANCELLED')
			ORDER BY r.created_date DESC
			LIMIT 1
			""";

	/**
	 * Branch-latest release created AT-OR-BEFORE a timestamp (INCLUSIVE, {@code <=}).
	 * Used by the changelog posture-diff from-baseline (board task #38, phase 3, "Finding
	 * Changes" rollup): the snapshot in effect AT the window start {@code from} is the newest
	 * release on the branch created {@code <= from}. Excludes CANCELLED / REJECTED whose metrics
	 * may be incomplete (mirrors the lineage / audit paths). Bounded per-branch lookup (LIMIT 1),
	 * never a full-history scan.
	 */
	protected static final String FIND_LATEST_RELEASE_AT_OR_BEFORE_TIMESTAMP = """
			SELECT uuid FROM rearm.releases r
			WHERE r.record_data->>'branch' = :branchUuidAsString
			AND r.created_date <= cast(:timestamp as timestamptz)
			AND r.record_data->>'lifecycle' NOT IN ('CANCELLED', 'REJECTED')
			ORDER BY r.created_date DESC
			LIMIT 1
			""";

	/**
	 * BATCHED form of {@link #FIND_LATEST_RELEASE_AT_OR_BEFORE_TIMESTAMP} (org posture-diff N+1
	 * elimination): the branch-latest release created {@code <= :timestamp} for a SET of branches, in
	 * one round-trip. DISTINCT ON (branch) with (branch, created_date DESC) picks the single newest
	 * qualifying release per branch -- byte-identical per-branch semantics to the LIMIT-1 single-branch
	 * query, just resolved for many branches at once. Uses {@code = ANY(CAST(:branchUuidStrings AS
	 * text[]))} (Postgres array param) to avoid IN-list parameter limits with thousands of branches.
	 * Excludes CANCELLED / REJECTED identically. Returns full release rows so the caller can map to
	 * ReleaseData directly.
	 */
	protected static final String FIND_LATEST_RELEASES_AT_OR_BEFORE_TIMESTAMP_BATCH = """
			SELECT DISTINCT ON (r.record_data->>'branch') * FROM rearm.releases r
			WHERE r.record_data->>'branch' = ANY(CAST(:branchUuidStrings AS text[]))
			AND r.created_date <= cast(:timestamp as timestamptz)
			AND r.record_data->>'lifecycle' NOT IN ('CANCELLED', 'REJECTED')
			ORDER BY r.record_data->>'branch', r.created_date DESC
			""";

	protected static final String FIND_ALL_RELEASES_OF_ORG = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString";

	// Approval-queue candidate scan (BUG 13): only releases under a policy-covered
	// component, in a pending lifecycle, non-archived. Ordered newest-first and
	// paginated so ApprovalNeedsService never deserialises the whole org into heap
	// (the previous full-org scan OOM-crashed the backend on large instances).
	protected static final String FIND_APPROVAL_CANDIDATE_RELEASES = """
			SELECT * FROM rearm.releases r
			WHERE r.record_data->>'org' = :orgUuidAsString
			  AND r.record_data->>'component' IN (:componentUuidsAsStrings)
			  AND r.record_data->>'lifecycle' IN (:lifecyclesAsStrings)
			  AND (r.record_data->>'status' != 'ARCHIVED' OR r.record_data->>'status' IS NULL)
			ORDER BY r.created_date DESC, r.uuid DESC
			LIMIT cast(:limitAsStr as bigint) OFFSET cast(:offsetAsStr as bigint)
			""";
	
	protected static final String FIND_ALL_PRODUCT_RELEASES_OF_ORG = """
			SELECT * FROM rearm.releases r WHERE r.record_data->>'org' = :orgUuidAsString
			 AND r.record_data->>'parentReleases' != '[]'
			 ORDER BY r.created_date desc 
			 LIMIT cast (:limitAsStr as bigint)
			 OFFSET cast (:offsetAsStr as bigint)
			""";
	
	protected static final String FIND_ALL_RELEASES_OF_COMPONENT = """
			SELECT * FROM rearm.releases r WHERE r.record_data->>'component' = :componentUuidAsString
				ORDER BY r.created_date desc LIMIT cast (:limitAsStr as bigint)
				OFFSET cast (:offsetAsStr as bigint)
			""";

	/*
	 * Batched lookup used by the components-list GraphQL resolver to fold what was an
	 * N+1 of per-component release fetches (84 components x ~40ms = ~3.5s on agent-scully)
	 * into a single round-trip. Returns one row per release across the requested
	 * components, projecting just the two columns needed to compute the
	 * synthetic effectiveLifecycle bucket -- never the full record_data JSONB.
	 *
	 * Caller groups by component_uuid in memory and applies the same min-post-GA /
	 * max-pre-or-at-GA logic the per-component path used to run inline.
	 */
	protected static final String FIND_RELEASE_LIFECYCLES_BY_COMPONENTS = """
			SELECT r.record_data->>'component' AS component_uuid,
			       r.record_data->>'lifecycle' AS lifecycle
			FROM rearm.releases r
			WHERE r.record_data->>'component' IN (:componentUuidsAsStrings)
			  AND r.record_data->>'lifecycle' IS NOT NULL
			""";
	
	// A deliverable can legitimately sit in the base variant of several releases (same digest
	// rebuilt or re-tagged on different branches, a release and its proxy, ...). Return every
	// candidate newest first and let the caller pick; the previous scalar `uuid = (subquery)`
	// form made Postgres reject the whole lookup on the second candidate.
	protected static final String FIND_RELEASES_BY_DELIVERABLE_AND_ORG = """
			select * from rearm.releases where uuid in (select cast (record_data->>'release' as UUID) from rearm.variants
			WHERE record_data @> jsonb_build_object('outboundDeliverables', jsonb_build_array(:deliverableUuidAsString))
			AND record_data->>'org' = :orgUuidAsString)
			order by created_date desc
			""";
	
	private static final String RELEASES_BY_ARTIFACT_AND_ORG_WHERE = """
			WHERE record_data @> jsonb_build_object('artifacts', jsonb_build_array(:artifactUuidAsString))
			AND record_data->>'org' = :orgUuidAsString
			""";

	protected static final String FIND_RELEASES_BY_ARTIFACT_AND_ORG = "select * from rearm.releases "
			+ RELEASES_BY_ARTIFACT_AND_ORG_WHERE;

	// The uuid-only form for the affected-release gather, which reads nothing else: a full row
	// carries record_data and metrics jsonb.
	protected static final String FIND_RELEASE_UUIDS_BY_ARTIFACT_AND_ORG = "select uuid from rearm.releases "
			+ RELEASES_BY_ARTIFACT_AND_ORG_WHERE;
	
	// Twin of FIND_RELEASES_BY_ARTIFACT_AND_ORG over the generated-artifact list; the same
	// top-level containment rides idx_releases_record_data_gin (jsonb_path_ops).
	private static final String RELEASES_BY_SYNTHETIC_ARTIFACT_AND_ORG_WHERE = """
			WHERE record_data @> jsonb_build_object('syntheticArtifacts', jsonb_build_array(:artifactUuidAsString))
			AND record_data->>'org' = :orgUuidAsString
			""";

	protected static final String FIND_RELEASES_BY_SYNTHETIC_ARTIFACT_AND_ORG = "select * from rearm.releases "
			+ RELEASES_BY_SYNTHETIC_ARTIFACT_AND_ORG_WHERE;

	// The uuid-only form for the affected-release gather (see FIND_RELEASE_UUIDS_BY_ARTIFACT_AND_ORG).
	protected static final String FIND_RELEASE_UUIDS_BY_SYNTHETIC_ARTIFACT_AND_ORG = "select uuid from rearm.releases "
			+ RELEASES_BY_SYNTHETIC_ARTIFACT_AND_ORG_WHERE;

	// ===================================================================
	// SAFE-3 inventory holders (REQ-320). The releases whose SBOM inventory reads a deliverable,
	// a source code entry or a deliverable's artifact, so a write to it can request their
	// reconcile in its own transaction. Uuid only, and every statement binds the writer's org on
	// the releases it returns (threat model 8: a write in one org never marks another org's release).
	// ===================================================================

	// FIND_RELEASES_BY_DELIVERABLE_AND_ORG projected to the uuid: releases whose variant lists the
	// deliverable in outboundDeliverables.
	protected static final String FIND_RELEASE_UUIDS_BY_DELIVERABLE_OUTBOUND = """
			select uuid from rearm.releases where uuid in (select cast (record_data->>'release' as UUID) from rearm.variants
			WHERE record_data @> jsonb_build_object('outboundDeliverables', jsonb_build_array(:deliverableUuidAsString))
			AND record_data->>'org' = :orgUuidAsString)
			AND record_data->>'org' = :orgUuidAsString
			""";

	// Releases listing the deliverable in inboundDeliverables; top-level containment rides
	// idx_releases_record_data_gin (jsonb_path_ops).
	protected static final String FIND_RELEASE_UUIDS_BY_INBOUND_DELIVERABLE = """
			select uuid from rearm.releases
			WHERE record_data @> jsonb_build_object('inboundDeliverables', jsonb_build_array(:deliverableUuidAsString))
			AND record_data->>'org' = :orgUuidAsString
			""";

	// Releases listing in inboundDeliverables a deliverable of the org that lists the artifact. The
	// EXISTS / IN-list form of FIND_RELEASES_BY_SYNTHETIC_ARTIFACTS_AND_ORG: the org btree bounds the
	// scan and the deliverable probe is one GIN read. Its only caller is an in-place BOM version
	// (a manual upload), so the per-org walk is rare.
	protected static final String FIND_RELEASE_UUIDS_BY_INBOUND_DELIVERABLE_ARTIFACT = """
			SELECT r.uuid FROM rearm.releases r
			WHERE r.record_data->>'org' = :orgUuidAsString
			AND EXISTS (
				SELECT 1 FROM jsonb_array_elements_text(r.record_data->'inboundDeliverables') AS inb
				WHERE inb IN (
					SELECT cast(del.uuid as text) FROM rearm.deliverables del
					WHERE del.record_data @> jsonb_build_object('artifacts', jsonb_build_array(:artifactUuidAsString))
					AND del.record_data->>'org' = :orgUuidAsString)
			)
			""";

	// Releases of the org whose sourceCodeEntry is the entry, all components (a superset of those
	// whose component filter reads a changed artifact); on the record_data->>'sourceCodeEntry' index.
	protected static final String FIND_RELEASE_UUIDS_BY_SCE = """
			select uuid from rearm.releases
			WHERE record_data->>'sourceCodeEntry' = :sceUuidAsString
			AND record_data->>'org' = :orgUuidAsString
			""";

	// ===================================================================
	// End of SAFE-3 inventory holders
	// ===================================================================

	// TPF-131: the batched twin of FIND_RELEASES_BY_SYNTHETIC_ARTIFACT_AND_ORG (the list form of
	// FIND_RELEASES_BY_ARTIFACTS_AND_ORG over syntheticArtifacts, with the singular statement's org
	// predicate), so the plural gather reaches a release through its generated artifacts (a
	// submission's VDR part carries vulnerabilityDetails) as the per-artifact gather does. The
	// EXISTS / IN-list form, not a containment per uuid: the org btree bounds the scan and the
	// key is absent on most rows (measured 128 ms per 500 uuids at 120k releases, against 843 ms).
	protected static final String FIND_RELEASES_BY_SYNTHETIC_ARTIFACTS_AND_ORG = """
			SELECT DISTINCT r.uuid FROM rearm.releases r
			WHERE record_data->>'org' = :orgUuidAsString
			AND EXISTS (
				SELECT 1 FROM jsonb_array_elements_text(r.record_data->'syntheticArtifacts') AS art
				WHERE art IN (:artifactUuidsAsStrings)
			)
			""";
	
	// Commit membership is expressed as whole-document containment
	// (record_data @> {"commits": [sce]}) rather than
	// jsonb_contains(record_data->'commits', ...): the two are
	// equivalent, but only the top-level @> operator form can use the
	// jsonb_path_ops GIN index (idx_releases_record_data_gin) -- the
	// function-call form on a sub-path always sequential-scans.
	protected static final String FIND_RELEASES_BY_SCE_AND_ORG = "select * from rearm.releases"
			+ " where record_data->>'"+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString"
			+ " AND "
			+ "(record_data->>'" + CommonVariables.SOURCE_CODE_ENTRY_FIELD + "' = :sceUuidAsString OR "
			+ "record_data @> jsonb_build_object('commits', jsonb_build_array(:sceUuidAsString)))";

	protected static final String FIND_LATEST_RELEASE_BY_SCE_AND_ORG = "select * from rearm.releases"
			+ " where record_data->>'"+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString"
			+ " AND "
			+ "(record_data->>'" + CommonVariables.SOURCE_CODE_ENTRY_FIELD + "' = :sceUuidAsString OR "
			+ "record_data @> jsonb_build_object('commits', jsonb_build_array(:sceUuidAsString)))"
			+ "ORDER BY last_updated_date desc LIMIT 1";

	/**
	 * Batched form of {@link #FIND_RELEASES_BY_SCE_AND_ORG}: one
	 * round-trip for any number of SCEs. Both branches stay
	 * index-backed -- the sourceCodeEntry equality list uses the
	 * releases_source_code_entry expression index, and the per-SCE
	 * containment probes (built by unnesting the same array) use the
	 * jsonb_path_ops GIN index via {@code @> ANY}.
	 */
	protected static final String FIND_RELEASES_BY_SCES_AND_ORG = "select * from rearm.releases"
			+ " where record_data->>'"+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString"
			+ " AND "
			+ "(record_data->>'" + CommonVariables.SOURCE_CODE_ENTRY_FIELD + "' = ANY(CAST(:sceUuidsAsStrings AS text[])) OR "
			+ "record_data @> ANY(ARRAY(SELECT jsonb_build_object('commits', jsonb_build_array(sce))"
			+ " FROM unnest(CAST(:sceUuidsAsStrings AS text[])) sce)))"
			+ " ORDER BY last_updated_date desc";

	/**
	 * TPF-75: leaves out the releases of BOARD_DOCUMENT components (a ReARM
	 * agent board's document rounds) from the org-wide release analytics:
	 * {@link #COUNT_RELEASES_OF_ORG_BY_DATE} and the six
	 * ANALYTICS_*_WITH_MOST_RELEASES* statements. Appended to the WHERE of
	 * their releases scan, whose alias must be {@code r}. A component without
	 * a kind key, or a release whose component row is gone, stays counted.
	 * Written once so the statements cannot drift; it takes no parameter and
	 * must stay a compile-time constant (the statements are used in
	 * {@code @Query} annotations). The Java twin of the rule is in
	 * ReleaseService.getReleaseCreateOverTimeAnalyticsByPerspective and
	 * SharedReleaseService.findReleasesByTimeFrame.
	 */
	protected static final String RELEASE_NOT_OF_DOCUMENT_COMPONENT = """
					AND NOT EXISTS (SELECT 1 FROM rearm.components dc
						WHERE dc.uuid = CAST(r.record_data->>'component' AS uuid)
						AND dc.record_data->>'kind' = 'BOARD_DOCUMENT')
			""";

	protected static final String COUNT_RELEASES_OF_ORG_BY_DATE = """
			select d.date, COUNT(*) as num from (
				select to_char(DATE(r.created_date AT TIME ZONE :tz), 'YYYY-MM-DD') as date
				from rearm.releases r
				where r.record_data->>'org' = :orgUuidAsString
					AND r.created_date > :cutOffDate
			""" + RELEASE_NOT_OF_DOCUMENT_COMPONENT + """
			) d
			GROUP BY d.date
			ORDER BY d.date
			""";

	protected static final String FIND_ALL_RELEASES_OF_ORG_BETWEEN_DATES = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString AND r.created_date > :startDate AND r.created_date <= :endDate";

	protected static final String FIND_ALL_RELEASES_OF_COMPONENT_BETWEEN_DATES = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.COMPONENT_FIELD + "' = :componentUuidAsString AND r.created_date > :startDate AND r.created_date <= :endDate";

	protected static final String FIND_ALL_RELEASES_OF_BRANCH_BETWEEN_DATES = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.BRANCH_FIELD + "' = :branchUuidAsString AND r.created_date > :startDate AND r.created_date <= :endDate";

	protected static final String COUNT_RELEASES_OF_COMPONENT_BY_DATE = """
			select d.date, COUNT(*) as num from (
				select to_char(DATE(r.created_date AT TIME ZONE :tz), 'YYYY-MM-DD') as date
				from rearm.releases r
				where r.record_data->>'component' = :componentUuidAsString
					AND r.created_date > :cutOffDate
			) d
			GROUP BY d.date
			ORDER BY d.date
			""";
	
	protected static final String COUNT_RELEASES_OF_BRANCH_BY_DATE = """
			select d.date, COUNT(*) as num from (
				select to_char(DATE(r.created_date AT TIME ZONE :tz), 'YYYY-MM-DD') as date
				from rearm.releases r
				where r.record_data->>'branch' = :branchUuidAsString
					AND r.created_date > :cutOffDate
			) d
			GROUP BY d.date
			ORDER BY d.date
			""";
	
	protected static final String FIND_ALL_RELEASES_OF_ORG_BY_VERSION = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString AND (r.record_data->>'" + CommonVariables.VERSION_FIELD + "' = :version OR r.record_data->>'" + CommonVariables.MARKETING_VERSION_FIELD + "' = :version)";
	
	protected static final String FIND_RELEASE_BY_COMPONENT_AND_VERSION = "select * from rearm.releases r where r.record_data->>'"
			+ CommonVariables.COMPONENT_FIELD + "' = :compUuidAsString AND r.record_data->>'" + CommonVariables.VERSION_FIELD + "' = :version";

	protected static final String LIST_RELEASES_BY_COMPONENT = "select * from rearm.releases r" + " where r.record_data->>'"
			+ CommonVariables.COMPONENT_FIELD + "' = :compUuidAsString ORDER BY r.created_date desc";

	protected static final String LIST_RELEASES_BY_COMPONENTS = "select * from rearm.releases r where cast(r.record_data->>'"
			+ CommonVariables.COMPONENT_FIELD + "' as uuid) in (:componentUuids)";
	
	// The products of one release: whole-column containment, so the V13 GIN index
	// idx_releases_record_data_gin (jsonb_path_ops on record_data) serves it as a bitmap scan.
	// It replaced jsonb_path_match('$.parentReleases[*].release == ...'), which no index serves
	// and which therefore walked every release of the organization (31.8ms against 5.2ms on a
	// 7,669-release organization, same rows). Keep the @> operator: jsonb_contains() and
	// sub-path forms (record_data->'parentReleases' @> ...) never match this index.
	private static final String PRODUCTS_THAT_HAVE_THIS_RELEASE_WHERE = " where r.record_data->>'"
			+ CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString AND r.record_data @> jsonb_build_object("
			+ "'parentReleases', jsonb_build_array(jsonb_build_object('release', cast(:releaseUuidAsString as text))))";

	protected static final String FIND_PRODUCTS_THAT_HAVE_THIS_RELEASE = "select * from rearm.releases r"
			+ PRODUCTS_THAT_HAVE_THIS_RELEASE_WHERE;
	
	// The products that contain ALL of the given releases (:releaseArrString is a JSON array of
	// release uuids): the feature-set match needs a candidate holding every reported release.
	// {"parentReleases": [{"release": a}, {"release": b}, ...]} is contained only when every element
	// matches some entry, which is that ALL. Whole-column @>, served by idx_releases_record_data_gin,
	// like PRODUCTS_THAT_HAVE_THIS_RELEASE_WHERE. An empty array keeps its old meaning, every release
	// of the organization: the HAVING leaves no row, and record_data @> '{}' holds for every row.
	protected static final String FIND_PRODUCTS_THAT_HAVE_THESE_RELEASES = """
			select * from rearm.releases r where r.record_data->>'org' = :orgUuidAsString
			 AND r.record_data @> coalesce(
			     (select jsonb_build_object('parentReleases', jsonb_agg(jsonb_build_object('release', e)))
			        from jsonb_array_elements_text(cast(:releaseArrString as jsonb)) e
			      having count(*) > 0),
			     '{}'::jsonb)
	""";
	
	protected static final String FIND_RELEASES_BY_ORG_AND_IDENTIFIER = """
		SELECT * FROM rearm.releases where record_data->>'org' = :orgUuidAsString 
		AND record_data @> jsonb_build_object('identifiers', 
		jsonb_build_array(jsonb_build_object('idType', :idType, 'idValue', :idValue)))
	""";
			
	// LIMIT keeps the per-tick batch bounded so a flood of abandoned PENDING releases
	// can't pull thousands of rows into memory in one scheduler pass. Order by created_date ASC
	// so the oldest stuck release is rejected first -- guarantees forward progress under load.
	protected static final String FIND_PENDING_RELEASES_AFTER_CUTOFF = "SELECT * FROM rearm.releases r WHERE r.record_data->>'"
	+ CommonVariables.LIFECYCLE_FIELD +"' = :lifecycle AND r.created_date < cast (:cutOffDate as timestamptz)"
	+ " ORDER BY r.created_date ASC LIMIT :limit";

	protected static final String FIND_DISTINCT_RELEASE_TAG_KEYS_OF_ORG = """
	  SELECT distinct(tags.key)
	    FROM rearm.releases r, jsonb_to_recordset(r.record_data->'tags')
	    AS tags(key text, value text, removable text) 
	    WHERE r.record_data->'tags' IS NOT NULL and r.record_data->>'tags' != '[]' and r.record_data->>'org' = :orgUuidAsString
	""";

	protected static final String FIND_RELEASES_BY_TAG_KEY = """
			SELECT * FROM rearm.releases rlzs
			WHERE rlzs.record_data->>'org' = :orgUuidAsString AND record_data->'tags' IS NOT NULL and record_data->>'tags' != '[]'
			AND :tagKey IN (SELECT tags.key FROM jsonb_to_recordset(record_data->'tags') AS tags(key text, value text, removable text))
	""";

	protected static final String FIND_BRANCH_RELEASES_BY_TAG_KEY = """
			SELECT * FROM rearm.releases rlzs
			WHERE rlzs.record_data->>'org' = :orgUuidAsString
			AND rlzs.record_data->>'branch' = :branchUuidAsString
			AND :tagKey IN (SELECT tags.key FROM jsonb_to_recordset(record_data->'tags') AS tags(key text, value text, removable text))
	""";
	
	protected static final String FIND_RELEASES_BY_TAG_KEY_VALUE = """
			SELECT * FROM rearm.releases rlzs, jsonb_to_recordset(record_data->'tags') AS tags(key text, value text, removable text)
			  WHERE rlzs.record_data->>'org' = :orgUuidAsString
			  AND tags.key = :tagKey AND tags.value = :tagValue
	""";
	
	protected static final String FIND_BRANCH_RELEASES_BY_TAG_KEY_VALUE = """
			SELECT * FROM rearm.releases rlzs, jsonb_to_recordset(record_data->'tags') AS tags(key text, value text, removable text)
			  WHERE rlzs.record_data->>'org' = :orgUuidAsString 
			  AND rlzs.record_data->>'branch' = :branchUuidAsString
			  AND tags.key = :tagKey AND tags.value = :tagValue
	""";

	/*
	 * Per-org change signal for the every-N-min "today" analytics refresh.
	 * One grouped pass over releases instead of per-org scans. The pair
	 * (SUM(metrics_revision), assembled_count) moves on every input change
	 * the findings-over-time chart cares about:
	 *   - SUM(metrics_revision): +1 on every metrics write (scan ingest AND
	 *     triage both funnel through updateMetrics). Per-row counters make
	 *     MAX useless as a watermark; the SUM is a monotonic change counter.
	 *   - assembled_count: catches a release ENTERING/LEAVING the chart's
	 *     input set (DRAFT->ASSEMBLED with unchanged metrics takes the
	 *     touch-only branch and bumps no revision; cancel/reject of an
	 *     assembled release likewise). Counts every scannable (ASSEMBLED+)
	 *     lifecycle so internal transitions (e.g. ASSEMBLED->GA) don't
	 *     produce false positives.
	 *   - MAX(last_updated_date): catches offsetting lifecycle transitions in
	 *     one window (one release cancelled while another assembles keeps the
	 *     count flat) -- any release-entity save bumps it. The jsonb-only
	 *     updateMetrics path doesn't touch it, which SUM(metrics_revision)
	 *     covers.
	 * Known blind spots (heal at next org write or the midnight job):
	 * branch archival, FindingAnalyticsParticipation toggles, perspective
	 * membership edits (today's row; history is handled by the existing
	 * perspective-hash recompute).
	 */
	protected static final String ORG_METRICS_SIGNALS = """
		SELECT record_data->>'org' AS org,
		       COALESCE(SUM(metrics_revision), 0) AS rev_sum,
		       COUNT(*) FILTER (WHERE record_data->>'lifecycle' IN
		           ('ASSEMBLED','READY_TO_SHIP','GENERAL_AVAILABILITY','END_OF_MARKETING',
		            'END_OF_DISTRIBUTION','END_OF_SUPPORT','END_OF_LIFE')) AS assembled_count,
		       COALESCE(MAX(EXTRACT(EPOCH FROM last_updated_date))::bigint, 0) AS max_updated_epoch
		FROM rearm.releases
		WHERE record_data->>'org' IS NOT NULL
		GROUP BY record_data->>'org'
		""";

	
	/*
	 * Pick releases whose metrics need recomputing because at least one artifact they
	 * directly contain has been re-scanned more recently than the release was last
	 * aggregated.
	 *
	 * Per-release comparison: art.lastScanned > THIS release's lastScanned.
	 *
	 * History: prior versions used a global :cutoffTimestamp parameter bound to
	 * MAX(release.lastScanned) and filtered as art.lastScanned > MAX(release.lastScanned).
	 * Whenever any release was recomputed (via this path or BY_UPDATE), the global max
	 * jumped forward and stranded any artifact older than the new floor -- even if the
	 * release containing it was much older still. The V17 column-extraction commit
	 * (f67d0292, 2026-03-30) compounded the issue by adding an outer WHERE on
	 * release.metrics->>'lastScanned' that was definitionally empty
	 * (release.lastScanned > MAX(release.lastScanned) cannot hold for any row).
	 * Net effect: this scheduler path was a no-op since 2026-03-30, leaving releases
	 * stuck whenever a DTrack refetch updated artifact metrics without also bumping
	 * record_data (BY_UPDATE handles record_data-driven cases, BY_ARTIFACT_DIRECT was
	 * the only path for artifact-only updates).
	 *
	 * Trade: per-row comparison can't use the artifact lastScanned index for filtering;
	 * acceptable because the row count is bounded by releases-with-artifacts joined to
	 * their own artifact list, and the scheduler dedup short-circuit drops no-op
	 * recomputes anyway.
	 */
	// LIMIT caps the per-tick batch so a backlog of out-of-date releases doesn't blow up
	// memory in one pass. ORDER BY last_updated_date ASC puts the staleest unprocessed release
	// first so nothing starves -- the next tick processes the next batch.
	//
	// metricsComputeSkipUntil fence (all four metrics finders): a release whose
	// compute ended incomplete (own BOM / child release still unscanned) or threw
	// is fenced out until its backoff expires. Without the fence such rows stamp
	// no lastScanned, keep their old last_updated_date, and permanently occupy
	// the head of the ASC order -- >= :limit of them starves everything younger.
	// The metricsComputeClaimedUntil claim (TPF-329) is filtered the same way: it is
	// written and committed before a compute starts, so a release whose compute ended the
	// process is not at the head of the next tick after the restart either.
	// RETIRED: FIND_RELEASES_FOR_METRICS_COMPUTE_BY_ARTIFACT_DIRECT lived here.
	// It expanded record_data->'artifacts' for EVERY release with artifacts on
	// every tick -- the same whole-estate shape as the retired BY_SCE /
	// BY_OUTBOUND_DELIVERABLES polls, and it hit the finders' 10s fail-fast
	// timeout on large instances once touch traffic grew. Replaced by
	// touchReleasesByScannedArtifactDirect fired from
	// SharedArtifactService.saveArtifactMetrics; the historical comment above is
	// kept because BY_UPDATE still references it for the LIMIT / ORDER BY /
	// fence rationale.


	/*
	 * SCE variant of the above. Same per-release comparison, joined through the SCE link:
	 * release.record_data->>'sourceCodeEntry' -> sce.uuid -> sce.record_data->'artifacts'[].artifactUuid.
	 * See BY_ARTIFACT_DIRECT comment for why the global cutoff was dropped.
	 */

	/*
	 * Outbound-deliverable variant. Same per-release comparison, joined through the
	 * variant.outboundDeliverables -> deliverable.artifacts chain back to the variant's
	 * release. See BY_ARTIFACT_DIRECT comment for why the global cutoff was dropped.
	 *
	 * NOTE on shape: keep the variants-driven element-unnest join. A rewrite to
	 * whole-column jsonb containment (record_data @> {"outboundDeliverables": [...]})
	 * regressed catastrophically on prod: the planner correlated the deliverable's
	 * artifacts unnest into the hash-build side and rebuilt the releasesxartifacts
	 * hash once per deliverable row (statement timeout, from a ~0.5s baseline).
	 * This shape decomposes only one reasonable way (one variants scan, PK joins,
	 * one merge with releases) and measures ~0.5s/tick on prod-scale data.
	 */

	// See the BY_ARTIFACT_DIRECT retirement comment above for LIMIT/ORDER BY
	// rationale and the metricsComputeSkipUntil fence.
	//
	// The timestamp predicate is served by the V73 partial index
	// releases_metrics_pending_idx -- its WHERE clause is spelled IDENTICALLY to
	// the first condition here so the planner's implication proof matches. Do not
	// reword one without the other: a mismatch silently degrades this finder back
	// to a whole-table walk (the fence condition is deliberately NOT part of the
	// index predicate; now() is not immutable).
	//
	// The eligibility condition is defined ONCE, here, and composed into the finder, the
	// backlog count (ReleaseRepository#countReleasesEligibleForMetricsCompute) and the
	// per-release check (ReleaseRepository#isEligibleForMetricsComputeByUpdate), so the three
	// cannot drift apart -- and none of them can drift from the index predicate above. The
	// recent-lane finder (FIND_RELEASES_FOR_METRICS_COMPUTE_RECENT, TPF-138) composes it too.
	//
	// The third condition is the claim of the release metrics tick (TPF-329): a release whose
	// metrics compute was claimed and has not returned (the process ended during it, or the
	// claim of another worker or node is still running) is held out of every tick until
	// metricsComputeClaimedUntil has passed. Like the delay condition it is a filter on the rows
	// the index returns, never part of the index predicate. It is true when the key is absent or
	// its instant has passed, exactly as (key IS NULL OR key::timestamptz < now()) is, but it is
	// spelled as a range that IS NOT TRUE on purpose: the planner has no statistics for the key
	// and estimates that OR spelling (or a coalesce of the comparison) to keep a third or a half
	// of the rows, which tips both finders from their ordered partial-index scan with an early
	// stop to a bitmap scan plus a sort (ReleaseMetricsRecentLanePlanTest). A two-sided range on
	// an expression without statistics is estimated as narrow, so its IS NOT TRUE keeps almost
	// every row and the plans stay as they were. The upper bound never excludes a written claim.
	//
	// The first line, the pool condition, is its own constant so the held read
	// (FIND_RELEASES_HELD_BY_METRICS_COMPUTE_CLAIM) composes the same text and cannot drift
	// either; METRICS_COMPUTE_BY_UPDATE_ELIGIBLE still starts with it on its first line, which
	// ReleaseMetricsRecentLanePlanTest compares with the V73 and V105 index predicates.
	//
	// The fourth condition is the held-empty PARK (ReleaseRepository#recordMetricsHeldEmpty): a leaf
	// that held its findings with nothing gathered stays out until its last_updated_date moves past
	// the value the park recorded (a release save), or a touch strips the key. Like the fence it is
	// NOT part of the V73/V105 index predicate and need not be: the index still holds the parked rows
	// (they are past their lastScanned), and the finders filter them on the heap rows exactly as they
	// filter fenced rows today -- the same population, which was fenced hourly before it was parked.
	// The cast is the one the fence uses: the value is last_updated_date written as timestamptz text,
	// so an unchanged row compares equal and stays out.
	//
	// Spelled as a key-existence test on purpose, not "->> IS NULL OR ...": PostgreSQL has no
	// statistics for a jsonb path, so it prices "->> IS NULL" at 0.5% and the OR at about a third,
	// which cut the estimated eligible rows threefold and flipped the BY_UPDATE and RECENT finders
	// from the ordered partial-index scan with an early stop to a bitmap scan of the whole pending set
	// plus a sort (ReleaseMetricsRecentLanePlanTest; "NOT (a IS NOT NULL AND ...)" flips them too).
	// "NOT jsonb_exists(...)" is priced at two thirds, which keeps both index plans. The function, not
	// the ? operator: Hibernate's native-query parser reads ? as a positional parameter. The coalesce
	// on the value makes a key holding JSON null read as not parked (nothing writes one) instead of
	// excluding the row for good.
	protected static final String METRICS_COMPUTE_POOL =
		"last_updated_date > to_timestamp(coalesce(cast (metrics->>'lastScanned' as float), 0))";

	protected static final String METRICS_COMPUTE_BY_UPDATE_ELIGIBLE = METRICS_COMPUTE_POOL + "\n" + """
			   AND (flow_control->>'metricsComputeSkipUntil' IS NULL
			        OR (flow_control->>'metricsComputeSkipUntil')::timestamptz < now())
			   AND ((flow_control->>'metricsComputeClaimedUntil')::timestamptz >= now()
			        AND (flow_control->>'metricsComputeClaimedUntil')::timestamptz <= 'infinity') IS NOT TRUE
			   AND (NOT jsonb_exists(coalesce(flow_control, '{}'::jsonb), 'metricsHeldEmptyAt')
			        OR last_updated_date > coalesce((flow_control->>'metricsHeldEmptyAt')::timestamptz,
			                                        '-infinity'::timestamptz))
		""";

	// What the metrics tick reads of each release it picks, and nothing else: the uuid (the
	// compute locks and reloads the row itself), the failure count the poison-pill fence
	// escalates on (read with the same cast recordMetricsComputeIncomplete writes it with), the
	// unfinished count its claim is sized on (TPF-329), and the drain-mode product flag (a
	// non-empty parentReleases array). Selecting the whole row
	// kept record_data and the metrics jsonb of the whole batch alive for the whole tick. The
	// aliases are quoted so they match the ReleaseRepository.MetricsComputeCandidate getters.
	// Single-table statements only: the columns are unqualified.
	private static final String METRICS_COMPUTE_CANDIDATE_COLUMNS = """
		uuid AS "uuid",
		(flow_control->>'metricsComputeFailureCount')::int AS "metricsComputeFailureCount",
		(flow_control->>'metricsComputeUnfinishedCount')::int AS "metricsComputeUnfinishedCount",
		CASE WHEN jsonb_typeof(record_data->'parentReleases') = 'array'
		     THEN jsonb_array_length(record_data->'parentReleases') > 0
		     ELSE false END AS "product"
		""";

	// The releases the metrics tick holds after an attempt that did not finish (TPF-329), for its
	// [METRICS-UNFINISHED] log line: in the pool (the index predicate, so the V73 index serves the
	// ordered scan) and claimed until a time not yet passed. A held product outside the pool is not
	// found here; the refused claim reports that one. The instant is rendered as a UTC instant.
	protected static final String FIND_RELEASES_HELD_BY_METRICS_COMPUTE_CLAIM = "SELECT uuid AS \"uuid\","
		+ " (flow_control->>'metricsComputeUnfinishedCount')::int AS \"unfinishedCount\","
		+ " to_char((flow_control->>'metricsComputeClaimedUntil')::timestamptz AT TIME ZONE 'UTC',"
		+ " 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS \"claimedUntil\""
		+ " FROM rearm.releases WHERE " + METRICS_COMPUTE_POOL
		+ " AND (flow_control->>'metricsComputeClaimedUntil')::timestamptz >= now()"
		+ " ORDER BY last_updated_date ASC LIMIT :limit";

	protected static final String FIND_RELEASES_FOR_METRICS_COMPUTE_BY_UPDATE =
		"SELECT " + METRICS_COMPUTE_CANDIDATE_COLUMNS + " FROM rearm.releases WHERE " + METRICS_COMPUTE_BY_UPDATE_ELIGIBLE
		+ " ORDER BY last_updated_date ASC LIMIT :limit";

	// The RECENT lane of the metrics tick (TPF-138): the eligible releases created inside the window,
	// oldest-created first (FIFO within the window, never newest-first), capped. Composed from the SAME
	// METRICS_COMPUTE_BY_UPDATE_ELIGIBLE as the finder above, the count and the per-release check, so
	// the four statements and the V73/V105 index predicate cannot drift. Served by the V105 partial
	// index releases_metrics_pending_recent_idx (created_date, V73's predicate): one forward range
	// scan from now() - window that stops at the limit, the fence filtered on the heap rows. The
	// window and the limit are bind parameters so the statement text is constant; the int-into-
	// interval spelling is ReleaseRepository.recordMetricsComputeIncomplete's.
	protected static final String FIND_RELEASES_FOR_METRICS_COMPUTE_RECENT =
		"SELECT " + METRICS_COMPUTE_CANDIDATE_COLUMNS + " FROM rearm.releases WHERE " + METRICS_COMPUTE_BY_UPDATE_ELIGIBLE
		+ " AND created_date > now() - (:recentWindowMinutes || ' minutes')::interval"
		+ " ORDER BY created_date ASC LIMIT :limit";

	// Whether a metrics push (a statement that bumps releases back into the BY_UPDATE pool) may
	// re-queue release r: it is not PENDING, CANCELLED or REJECTED, its branch is not ARCHIVED and
	// its component is not ARCHIVED. Such a release never needs a metrics refresh, and re-queueing
	// every one of them is how a single child change once touched about 17,600 product releases of
	// one product (one per CI build) in five minutes. The archived terms are the rule
	// AnalyticsMetricsService.isAnalyticsEligible applies to the findings analytics, without its
	// analytics-only EXCLUDED flag. A release with no branch, component or lifecycle, or whose
	// branch or component row is missing, is pushed as before. The literals are the
	// ReleaseLifecycle and StatusEnum names; MetricsPushSkipsInactiveReleasesTest pins them.
	//
	// The branch and component checks are correlated scalar subqueries on purpose, not joins or
	// NOT EXISTS: a subquery runs as a per-row SubPlan on the primary key after the statement's
	// own predicates have filtered, so the planner has no join order to choose and the existing
	// GIN probes stay the driving paths (join plans that hang on jsonb selectivity estimates have
	// timed out on prod before). Every statement that composes this aliases the releases row as r.
	protected static final String METRICS_PUSH_ELIGIBLE = """
		coalesce(r.record_data->>'lifecycle', '') NOT IN ('PENDING', 'CANCELLED', 'REJECTED')
		AND coalesce((SELECT b.record_data->>'status' FROM rearm.branches b
		              WHERE b.uuid = cast(r.record_data->>'branch' as uuid)), '') <> 'ARCHIVED'
		AND coalesce((SELECT c.record_data->>'status' FROM rearm.components c
		              WHERE c.uuid = cast(r.record_data->>'component' as uuid)), '') <> 'ARCHIVED'
		""";

	// The product predicate of FIND_PRODUCTS_THAT_HAVE_THIS_RELEASE, for the metrics paths that
	// read only the products' uuids (markContainingProductsStale) or the candidate columns (the
	// tick's product cascade). The uuid form feeds a push, so it keeps only the products
	// METRICS_PUSH_ELIGIBLE allows to be re-queued.
	protected static final String FIND_PRODUCT_UUIDS_TO_REQUEUE_THAT_HAVE_THIS_RELEASE = "select r.uuid from rearm.releases r"
		+ PRODUCTS_THAT_HAVE_THIS_RELEASE_WHERE + " AND " + METRICS_PUSH_ELIGIBLE;

	protected static final String FIND_PRODUCT_METRICS_CANDIDATES_THAT_HAVE_THIS_RELEASE = "select "
		+ METRICS_COMPUTE_CANDIDATE_COLUMNS + " from rearm.releases r" + PRODUCTS_THAT_HAVE_THIS_RELEASE_WHERE;

	protected static final String FIND_ORG_OF_RELEASE = "SELECT record_data->>'"
		+ CommonVariables.ORGANIZATION_FIELD + "' FROM rearm.releases WHERE uuid = :uuid";

	protected static final String IS_RELEASE_ELIGIBLE_FOR_METRICS_COMPUTE_BY_UPDATE =
		"SELECT EXISTS (SELECT 1 FROM rearm.releases WHERE uuid = :uuid AND ("
		+ METRICS_COMPUTE_BY_UPDATE_ELIGIBLE + "))";

	protected static final String COUNT_RELEASES_ELIGIBLE_FOR_METRICS_COMPUTE_BY_UPDATE =
		"SELECT count(*) FROM rearm.releases WHERE " + METRICS_COMPUTE_BY_UPDATE_ELIGIBLE;

	// uuid only: the affected-release gather is its only reader. The containment probe is served by
	// the GIN on record_data->'artifacts' (V71); only the matching SCEs are expanded, for the
	// element's componentUuid (the shape of FIND_SCE_ARTIFACT_HOLDERS).
	protected static final String FIND_RELEASE_UUIDS_SHARING_SCE_ARTIFACT = """
		WITH
		unprocessedSces (uuid, componentUuid) AS (
			SELECT sce.uuid,
				(artifact_element->>'componentUuid')::uuid as componentUuid
			FROM rearm.source_code_entries sce,
				jsonb_array_elements(sce.record_data->'artifacts') as artifact_element
			WHERE sce.record_data->'artifacts' @> jsonb_build_array(
					jsonb_build_object('artifactUuid', cast(:artUuidAsString as text)))
			  AND artifact_element->>'artifactUuid' = :artUuidAsString
		)
		SELECT rlzs.uuid FROM unprocessedSces, rearm.releases rlzs
		WHERE record_data->>'sourceCodeEntry' = cast (unprocessedSces.uuid as text)
		  AND (rlzs.record_data->>'component')::uuid = unprocessedSces.componentUuid;
		""";

	// The releases whose variants list a deliverable carrying the artifact: one probe of
	// idx_deliverables_record_data_gin, one of idx_variants_record_data_gin per deliverable, then the
	// release ids as one = ANY array on the primary key. The release lookup used to be a join, and the
	// default @> estimates (2000 variants per probe) made the planner hash-join the ids against a
	// sequential scan of every release: about 120 ms on 300k releases for probes that take 0.1 ms.
	// An ARRAY(subquery) is an InitPlan, so the outer scan is a primary-key lookup whatever the
	// estimates; = ANY returns each release once, as the DISTINCT did. Not a LATERAL fence as in
	// FIND_RELEASES_SHARING_DELIVERABLE_ARTIFACTS: fenced, the estimated cost (about 156k) crossed
	// jit_above_cost, and this statement runs in its callers' transactions with JIT on; this form
	// costs about 30k.
	private static final String RELEASES_SHARING_DELIVERABLE_ARTIFACT_WHERE = """
		WHERE r.uuid = ANY(ARRAY(
			SELECT cast(var.record_data->>'release' as uuid)
			FROM rearm.deliverables del, rearm.variants var
			WHERE del.record_data @> jsonb_build_object('artifacts', jsonb_build_array(:artUuidAsString))
			  AND var.record_data @> jsonb_build_object('outboundDeliverables', jsonb_build_array(del.uuid))))
		""";

	protected static final String FIND_RELEASES_SHARING_DELIVRABLE_ARTIFACT = "SELECT r.* FROM rearm.releases r "
			+ RELEASES_SHARING_DELIVERABLE_ARTIFACT_WHERE;

	// The uuid-only form for the affected-release gather (see FIND_RELEASE_UUIDS_BY_ARTIFACT_AND_ORG).
	protected static final String FIND_RELEASE_UUIDS_SHARING_DELIVERABLE_ARTIFACT = "SELECT r.uuid FROM rearm.releases r "
			+ RELEASES_SHARING_DELIVERABLE_ARTIFACT_WHERE;

	protected static final String FIND_BOM_ARTIFACTS_BY_ORG_AND_INTERNAL_BOM = """
		SELECT * FROM rearm.artifacts
		WHERE record_data->>'org' = :org
		  AND record_data->'internalBom'->>'id' = :serial
		  AND record_data->>'type' = 'BOM'
		""";

	/*
	 * Every release listing an artifact, in any organization (SCORE-52 ADR-8): rule B's holder
	 * read. Not bounded by organization, as the deliverable and container reads are not, so that a
	 * listing of another organization is seen and fails closed rather than being missed.
	 */
	protected static final String FIND_RELEASES_HOLDING_ARTIFACT = """
		SELECT * FROM rearm.releases
		WHERE record_data @> jsonb_build_object('artifacts', jsonb_build_array(cast(:artUuidAsString as text)))
		""";

	/**
	 * Unmapped-BOM sweep driver (ArtifactRepository.findUnmappedBomArtifactUuidsInWindow). The first part
	 * is the window's unmapped BOM artifacts, computed once. An artifact a release of a kind that is not
	 * scanned holds directly is left out (TPF-307), before the limit, so a document's BOM file neither
	 * pins the watermark nor uses up the limit. The probe of releases is the shape of
	 * FIND_RELEASES_HOLDING_ARTIFACT, served by the whole-row GIN, and fenced with OFFSET 0 so the
	 * default estimate of the containment does not invite a join over a scan of the whole table. The
	 * kinds are a parameter (ComponentKindPolicy.notScannedKindNames()), never a literal here. A
	 * component without a kind does not match and is scanned.
	 */
	protected static final String FIND_UNMAPPED_BOM_ARTIFACT_UUIDS_IN_WINDOW = """
		WITH unmapped AS MATERIALIZED (
			SELECT a.uuid, a.created_date FROM rearm.artifacts a
			WHERE a.record_data->>'type' = 'BOM'
			  AND (a.record_data->'internalBom'->>'id') IS NOT NULL
			  AND a.record_data->>'org' IS NOT NULL
			  AND a.created_date >= :fromTs AND a.created_date < :toTs
			  AND NOT EXISTS (SELECT 1 FROM rearm.artifact_canonical_map m WHERE m.artifact_uuid = a.uuid)
		)
		SELECT u.uuid FROM unmapped u
		WHERE NOT EXISTS (
			SELECT 1 FROM (
				SELECT r.record_data->>'component' AS component FROM rearm.releases r
				WHERE r.record_data @> jsonb_build_object('artifacts', jsonb_build_array(CAST(u.uuid AS text)))
				OFFSET 0) holder
			JOIN rearm.components c ON c.uuid = CAST(holder.component AS uuid)
			WHERE c.record_data->>'kind' = ANY (CAST(:notScannedKinds AS text[])))
		ORDER BY u.created_date ASC
		LIMIT :lim
		""";

	protected static final String FIND_DELIVERABLES_BY_ARTIFACT = """
		SELECT * FROM rearm.deliverables
		WHERE record_data @> jsonb_build_object('artifacts', jsonb_build_array(:artUuidAsString))
		""";

	protected static final String FIND_SCE_ARTIFACT_HOLDERS = """
		SELECT cast(sce.uuid as text), artifact_element->>'componentUuid', sce.record_data->>'org'
		FROM rearm.source_code_entries sce,
			jsonb_array_elements(sce.record_data->'artifacts') AS artifact_element
		WHERE sce.record_data->'artifacts' @> jsonb_build_array(
				jsonb_build_object('artifactUuid', cast(:artUuidAsString as text)))
		  AND artifact_element->>'artifactUuid' = :artUuidAsString
		""";

	protected static final String FIND_ARTIFACTS_CONTAINING_ARTIFACT = """
		SELECT * FROM rearm.artifacts
		WHERE record_data @> jsonb_build_object('artifacts', jsonb_build_array(cast(:artUuidAsString as text)))
		""";

	// The batched statements of the affected-release gather project the uuid only (its sole
	// reader): a full row carries record_data and metrics jsonb, and a CVE in thousands of
	// releases held that many entities in one read transaction.
	protected static final String FIND_RELEASES_BY_ARTIFACTS_AND_ORG = """
		SELECT DISTINCT r.uuid FROM rearm.releases r
		WHERE record_data->>'org' = :orgUuidAsString
		AND EXISTS (
			SELECT 1 FROM jsonb_array_elements_text(r.record_data->'artifacts') AS art
			WHERE art IN (:artifactUuidsAsStrings)
		)
		""";

	// The batched SCE and deliverable statements take the artifact list as one text[] and walk it
	// element by element: each artifact is one probe of the GIN on the jsonb array (V71 for SCEs,
	// V68 for deliverables and variants), each matching row one btree probe of releases, rather than
	// an expansion of every row of the table. Every hop is a LATERAL subquery fenced with OFFSET 0,
	// so the planner cannot flatten it into a join: the default @> estimates (1% of the table per
	// probe) otherwise turned the unfenced form into a hash join over a sequential scan of
	// source_code_entries and a merge join over the whole releases primary key.
	protected static final String FIND_RELEASES_SHARING_SCE_ARTIFACTS = """
		SELECT DISTINCT rlzs.uuid
		FROM unnest(CAST(:artifactUuidsAsStrings AS text[])) AS wanted (u)
		CROSS JOIN LATERAL (
			SELECT sce.uuid,
				(artifact_element->>'componentUuid')::uuid as componentUuid
			FROM rearm.source_code_entries sce,
				jsonb_array_elements(sce.record_data->'artifacts') as artifact_element
			WHERE sce.record_data->'artifacts' @> jsonb_build_array(
					jsonb_build_object('artifactUuid', wanted.u))
			  AND artifact_element->>'artifactUuid' = wanted.u
			OFFSET 0) unprocessedSces
		CROSS JOIN LATERAL (
			SELECT r.uuid FROM rearm.releases r
			WHERE r.record_data->>'sourceCodeEntry' = cast (unprocessedSces.uuid as text)
			  AND (r.record_data->>'component')::uuid = unprocessedSces.componentUuid
			OFFSET 0) rlzs
		""";

	protected static final String FIND_RELEASES_SHARING_DELIVERABLE_ARTIFACTS = """
		SELECT DISTINCT rlzs.uuid
		FROM (
			SELECT DISTINCT del.uuid
			FROM unnest(CAST(:artifactUuidsAsStrings AS text[])) AS wanted (u)
			CROSS JOIN LATERAL (
				SELECT d.uuid FROM rearm.deliverables d
				WHERE d.record_data->'artifacts' @> jsonb_build_array(wanted.u)
				OFFSET 0) del) unprocessedDeliverables
		CROSS JOIN LATERAL (
			SELECT var.record_data->>'release' AS uuid FROM rearm.variants var
			WHERE var.record_data->'outboundDeliverables' @> jsonb_build_array(unprocessedDeliverables.uuid::text)
			OFFSET 0) unprocessedRlzIds
		CROSS JOIN LATERAL (
			SELECT r.uuid FROM rearm.releases r
			WHERE r.uuid = cast (unprocessedRlzIds.uuid as uuid)
			OFFSET 0) rlzs
		""";

	// UUID-only -- caller (VulnAnalysisUpdateService) feeds each UUID
	// straight to computeReleaseMetrics(uuid, false). See the
	// FIND_ARTIFACTS_WITH_* block above for the heap-pressure
	// rationale; Release rows are even worse offenders because they
	// carry five JSONB columns each.
	// TPF-131: FIND_ARTIFACTS_WITH_VULNERABILITY's shape on releases (the GIN on
	// rearm.vuln_ids(metrics), the exact containment as a filter, the null-location guard).
	protected static final String FIND_RELEASES_WITH_VULNERABILITY = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND cast(:location as text) IS NOT NULL
				AND rearm.vuln_ids(metrics) @> ARRAY[cast(:findingId as text)]
				AND metrics->'vulnerabilityDetails' @> jsonb_build_array(
					jsonb_build_object('purl', cast(:location as text), 'vulnId', cast(:findingId as text)))
			""";

	// Same as FIND_RELEASES_WITH_VULNERABILITY but with NO location/purl
	// predicate -- matches a CVE in any package location. Used by the KEV
	// live re-gate fan-out: when a CVE newly enters the KEV catalog, every
	// release that ships it (regardless of which purl carries it) must have
	// its metrics recomputed so kevCount/the gate re-fires.
	// KEV re-gate: match the CVE as a finding's primary id OR one of its
	// aliases (KEV resolution is alias-aware -- a release is KEV if the listed
	// CVE is an alias even when the primary id is a GHSA/OSV id). Location is
	// intentionally not predicated (the CVE may sit in any package).
	// TPF-131: rearm.vuln_ids(metrics) holds exactly the primary ids and the alias ids, so the
	// GIN condition is the whole predicate.
	protected static final String FIND_RELEASES_WITH_VULNERABILITY_ANY_LOCATION = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND rearm.vuln_ids(metrics) @> ARRAY[cast(:findingId as text)]
			""";

	/**
	 * Yes/no form of {@link #FIND_RELEASES_WITH_VULNERABILITY_ANY_LOCATION}. A count, not
	 * SELECT EXISTS (...): under an EXISTS the planner takes a low-startup sequential scan
	 * expecting an early hit (23 s for a rare id at 120k rows, TPF-131); the count takes the
	 * bitmap on the GIN and costs milliseconds.
	 */
	protected static final String EXISTS_RELEASE_WITH_VULNERABILITY_ANY_LOCATION =
			"SELECT count(*) > 0 FROM (" + FIND_RELEASES_WITH_VULNERABILITY_ANY_LOCATION + ") q";

	// TPF-131 KEV re-gate: the releases of an org carrying ANY of the ids (primary or alias),
	// one static statement for the whole newly-KEV list: the overlap operator on the GIN over
	// rearm.vuln_ids(metrics), the ids bound as one text[] parameter.
	protected static final String FIND_RELEASES_WITH_ANY_VULNERABILITY_ANY_LOCATION = """
			SELECT DISTINCT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND rearm.vuln_ids(metrics) && CAST(:findingIds AS text[])
			""";

	protected static final String FIND_RELEASES_WITH_VIOLATION = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND EXISTS (
					SELECT 1 FROM jsonb_array_elements(metrics->'violationDetails') AS violation
					WHERE violation->>'purl' = :location
					AND violation->>'type' = :findingId
				)
			""";

	protected static final String FIND_RELEASES_WITH_WEAKNESS = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND metrics IS NOT NULL
				AND EXISTS (
					SELECT 1 FROM jsonb_array_elements(metrics->'weaknessDetails') AS weakness
					WHERE weakness->>'location' = :location
					AND (weakness->>'cweId' = :findingId OR weakness->>'ruleId' = :findingId)
				)
			""";

	// FDAW-226 3.2: the earliest attributedAt (decimal epoch seconds as stored, numeric so nothing is rounded before
	// Java) of one finding (exact purl and vulnId) in the metrics of a release of the component (the device: every
	// branch). The GIN on rearm.vuln_ids(metrics) selects the rows, the exact containment filters them (TPF-131).
	protected static final String EARLIEST_VULN_ATTRIBUTION_IN_COMPONENT = """
			SELECT min(cast(vuln->>'attributedAt' as numeric)) FROM rearm.releases r,
				jsonb_array_elements(r.metrics->'vulnerabilityDetails') AS vuln
				WHERE r.record_data->>'org' = :orgUuidAsString
				AND r.record_data->>'component' = :componentUuidAsString
				AND r.metrics IS NOT NULL
				AND rearm.vuln_ids(r.metrics) @> ARRAY[cast(:findingId as text)]
				AND r.metrics->'vulnerabilityDetails' @> jsonb_build_array(
					jsonb_build_object('purl', cast(:location as text), 'vulnId', cast(:findingId as text)))
				AND vuln->>'purl' = :location AND vuln->>'vulnId' = :findingId
				AND vuln->>'attributedAt' IS NOT NULL
			""";

	// FDAW-226 3.2: EARLIEST_VULN_ATTRIBUTION_IN_COMPONENT over every release of the org (ORG and RESOURCE_GROUP records).
	protected static final String EARLIEST_VULN_ATTRIBUTION_IN_ORG = """
			SELECT min(cast(vuln->>'attributedAt' as numeric)) FROM rearm.releases r,
				jsonb_array_elements(r.metrics->'vulnerabilityDetails') AS vuln
				WHERE r.record_data->>'org' = :orgUuidAsString
				AND r.metrics IS NOT NULL
				AND rearm.vuln_ids(r.metrics) @> ARRAY[cast(:findingId as text)]
				AND r.metrics->'vulnerabilityDetails' @> jsonb_build_array(
					jsonb_build_object('purl', cast(:location as text), 'vulnId', cast(:findingId as text)))
				AND vuln->>'purl' = :location AND vuln->>'vulnId' = :findingId
				AND vuln->>'attributedAt' IS NOT NULL
			""";

	// TPF-131: FIND_RELEASES_WITH_VULNERABILITY with the branch predicate.
	protected static final String FIND_RELEASES_WITH_VULNERABILITY_IN_BRANCH = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'branch' = :branchUuidAsString
				AND metrics IS NOT NULL
				AND cast(:location as text) IS NOT NULL
				AND rearm.vuln_ids(metrics) @> ARRAY[cast(:findingId as text)]
				AND metrics->'vulnerabilityDetails' @> jsonb_build_array(
					jsonb_build_object('purl', cast(:location as text), 'vulnId', cast(:findingId as text)))
			""";

	protected static final String FIND_RELEASES_WITH_VIOLATION_IN_BRANCH = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'branch' = :branchUuidAsString
				AND metrics IS NOT NULL
				AND EXISTS (
					SELECT 1 FROM jsonb_array_elements(metrics->'violationDetails') AS violation
					WHERE violation->>'purl' = :location
					AND violation->>'type' = :findingId
				)
			""";

	protected static final String FIND_RELEASES_WITH_WEAKNESS_IN_BRANCH = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'branch' = :branchUuidAsString
				AND metrics IS NOT NULL
				AND EXISTS (
					SELECT 1 FROM jsonb_array_elements(metrics->'weaknessDetails') AS weakness
					WHERE weakness->>'location' = :location
					AND (weakness->>'cweId' = :findingId OR weakness->>'ruleId' = :findingId)
				)
			""";

	// TPF-131: FIND_RELEASES_WITH_VULNERABILITY with the component predicate.
	protected static final String FIND_RELEASES_WITH_VULNERABILITY_IN_COMPONENT = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'component' = :componentUuidAsString
				AND metrics IS NOT NULL
				AND cast(:location as text) IS NOT NULL
				AND rearm.vuln_ids(metrics) @> ARRAY[cast(:findingId as text)]
				AND metrics->'vulnerabilityDetails' @> jsonb_build_array(
					jsonb_build_object('purl', cast(:location as text), 'vulnId', cast(:findingId as text)))
			""";

	protected static final String FIND_RELEASES_WITH_VIOLATION_IN_COMPONENT = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'component' = :componentUuidAsString
				AND metrics IS NOT NULL
				AND EXISTS (
					SELECT 1 FROM jsonb_array_elements(metrics->'violationDetails') AS violation
					WHERE violation->>'purl' = :location
					AND violation->>'type' = :findingId
				)
			""";

	protected static final String FIND_RELEASES_WITH_WEAKNESS_IN_COMPONENT = """
			SELECT uuid FROM rearm.releases
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'component' = :componentUuidAsString
				AND metrics IS NOT NULL
				AND EXISTS (
					SELECT 1 FROM jsonb_array_elements(metrics->'weaknessDetails') AS weakness
					WHERE weakness->>'location' = :location
					AND (weakness->>'cweId' = :findingId OR weakness->>'ruleId' = :findingId)
				)
			""";
	
	
	/*
	 * Variants 
	 */
	protected static final String FIND_ALL_VARIANTS_OF_RELEASE = """
			SELECT * FROM rearm.variants WHERE
			record_data->>'release' = :releaseUuidAsString
			""";
	
	protected static final String FIND_BASE_VARIANT_OF_RELEASE = """
			SELECT * FROM rearm.variants WHERE
			record_data->>'release' = :releaseUuidAsString
			AND record_data->>'type' = 'BASE'
			""";
	
	/*
	 * Source Code Entries
	 */
	protected static final String FIND_SCE_BY_COMMIT_AND_VCS = "select * from rearm.source_code_entries sce"
			+ " where sce.record_data->>'" + CommonVariables.COMMIT_FIELD + "' = :commit and"
			+ " sce.record_data->>'vcs' = :vcsUuidAsString";

	/**
	 * The newest source code entry on a repository's branch (task RD4-2): what a hop records as its PR's base.
	 * The leading {@code vcs} expression of the (vcs, commit) unique index narrows it to the repository.
	 */
	protected static final String FIND_NEWEST_SCE_ON_VCS_BRANCH = "select * from rearm.source_code_entries sce"
			+ " where sce.record_data->>'vcs' = :vcsUuidAsString and sce.record_data->>'"
			+ CommonVariables.VCS_BRANCH_FIELD + "' = :vcsBranch order by sce.created_date desc limit 1";

	/** How many source code entries ReARM recorded on a repository's branch after an instant (task RD4-2). */
	protected static final String COUNT_SCES_ON_VCS_BRANCH_AFTER = "select count(*) from rearm.source_code_entries sce"
			+ " where sce.record_data->>'vcs' = :vcsUuidAsString and sce.record_data->>'"
			+ CommonVariables.VCS_BRANCH_FIELD + "' = :vcsBranch and sce.created_date > :after";

	protected static final String FIND_SCE_BY_COMMITS_AND_VCS = "select * from rearm.source_code_entries sce"
			+ " where sce.record_data->>'" + CommonVariables.COMMIT_FIELD + "' in (:commits) and"
			+ " sce.record_data->>'vcs' = :vcsUuidAsString";

	protected static final String FIND_SCE_BY_TICKET_AND_ORG = "select * from rearm.source_code_entries sce"
			+ " where sce.record_data->>'" + CommonVariables.TICKET_FIELD + "' = :ticket and"
			+ " sce.record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "' = :org "
			+ "ORDER BY sce.record_data->>'" + CommonVariables.DATE_ACTUAL_FIELD + "' desc LIMIT 1";
	
	protected static final String FIND_SCE_BY_COMMIT_OR_TAG_AND_ORG = "select * from rearm.source_code_entries sce"
			+ " where sce.record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString and"
			+ " (sce.record_data->>'" + CommonVariables.COMMIT_FIELD + "' like :commit OR "
					+ "sce.record_data->>'" + CommonVariables.VCS_TAG_FIELD + "' = :tag)";
	
	/**
	 * Entries of an organization recording exactly this commit, one per repository (TPF-72 / TPF-98).
	 * A top-level containment predicate so the V13 jsonb_path_ops GIN index
	 * (idx_source_code_entries_record_data_gin) serves it; equality, not like.
	 */
	protected static final String FIND_SCE_BY_COMMIT_AND_ORG = "select * from rearm.source_code_entries sce"
			+ " where sce.record_data @> jsonb_build_object('" + CommonVariables.ORGANIZATION_FIELD + "', :orgUuidAsString,"
			+ " '" + CommonVariables.COMMIT_FIELD + "', :commit)";
	
	protected static final String FIND_SCE_BY_COMPONENT = "select * from rearm.source_code_entries where"
			+ " uuid in (select cast (record_data->>'sourceCodeEntry' as uuid) from rearm.releases where"
			+ " record_data->>'component' = :compUuidAsString and record_data ->>'sourceCodeEntry'"
			+ " is not null)";

	protected static final String FIND_ALL_SCES_OF_ORGS_BY_ID = "select * from rearm.source_code_entries where uuid in (:sces)"
			+ " AND cast(record_data->>'org' as uuid) in (:orgs)";

	protected static final String FIND_ALL_SCES_BY_ORG = "select * from rearm.source_code_entries a where a.record_data->>'org' = :orgUuidAsString";
	
	/*
	 * VCS Repositories
	 */
	protected static final String FIND_VCS_REPOS_BY_ORG = "select * from rearm.vcs_repositories v"
			+ " where v.record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString"
			+ " and (v.record_data->>'status' != 'ARCHIVED' or v.record_data->>'status' is null)";

	/**
	 * Case-insensitive variant of the lookup below, used only after the byte-equal one misses and
	 * only when the host is one the tracker enum knows to resolve case-insensitively.
	 *
	 * <p>Ordered so a caller can take the oldest of several: two rows differing only by case
	 * already exist on any instance that saw both spellings, and merging them is an operator
	 * action. The org predicate is the leading column of the existing unique index, so this stays
	 * an index scan over one org's repositories.
	 */
	protected static final String FIND_VCS_REPOS_BY_ORG_AND_URI_FOLDED = """
			select * from rearm.vcs_repositories v
			where v.record_data->>'org' = :orgUuidAsString and
			(lower(v.record_data->>'uri') = lower(:uri)
			 or lower(v.record_data->>'uri') = 'https://' || lower(:uri)
			 or lower(v.record_data->>'uri') = 'http://' || lower(:uri))
			and (v.record_data->>'status' != 'ARCHIVED' or v.record_data->>'status' is null)
			order by v.record_data->>'createdDate' asc
			""";

	protected static final String FIND_VCS_REPO_BY_ORG_AND_URI = """
			select * from rearm.vcs_repositories v
			where v.record_data->>'org' = :orgUuidAsString and
			(v.record_data->>'uri' = :uri or v.record_data->>'uri' = 'https://' || :uri or v.record_data->>'uri' = 'http://' || :uri)
			and (v.record_data->>'status' != 'ARCHIVED' or v.record_data->>'status' is null)
			""";
	
	protected static final String FIND_VCS_REPO_BY_ORG_AND_URI_INCLUDING_ARCHIVED = """
			select * from rearm.vcs_repositories v
			where v.record_data->>'org' = :orgUuidAsString and
			(v.record_data->>'uri' = :uri or v.record_data->>'uri' = 'https://' || :uri or v.record_data->>'uri' = 'http://' || :uri)
			""";
	
	protected static final String FIND_LIVE_VCS_COMPONENTS_OF_ORG = """
			select * from rearm.components c
			where c.record_data->>'org' = :orgUuidAsString
			and c.record_data->>'vcs' is not null
			and c.record_data->>'type' = 'COMPONENT'
			and (c.record_data->>'status' != 'ARCHIVED' or c.record_data->>'status' is null)
			""";

	protected static final String FIND_COMPONENTS_BY_VCS = """
			select * from rearm.components c
			where c.record_data->>'vcs' = :vcsUuidAsString
			and (c.record_data->>'status' != 'ARCHIVED' or c.record_data->>'status' is null)
			""";
	
	protected static final String FIND_COMPONENTS_BY_PERSPECTIVE = """
			select * from rearm.components c
			where jsonb_exists(c.record_data->'perspectives', :perspectiveUuidAsString)
			and (c.record_data->>'status' != 'ARCHIVED' or c.record_data->>'status' is null)
			""";

	/** As FIND_COMPONENTS_BY_PERSPECTIVE, archived components included (task TEA-9). */
	protected static final String FIND_COMPONENTS_BY_PERSPECTIVE_WITH_ARCHIVED = """
			select * from rearm.components c
			where jsonb_exists(c.record_data->'perspectives', :perspectiveUuidAsString)
			""";

	protected static final String FIND_BRANCHES_BY_VCS = """
			select * from rearm.branches b
			where b.record_data->>'vcs' = :vcsUuidAsString
			and (b.record_data->>'status' != 'ARCHIVED' or b.record_data->>'status' is null)
			""";
	/*
	 * Version Assignments
	 */
	protected static final String LATEST_VERSION_ASSIGNMENTS_WITH_LIMIT = "SELECT * from rearm.version_assignments va WHERE "
			+ "va.branch = :branchUuid AND va.version_type = :versionType ORDER BY va.created_date desc LIMIT :limit";
	
	protected static final String LATEST_VERSION_ASSIGNMENTS_WITH_BRANCH_SCHEMA_AND_LIMIT_BY_BRANCH = "SELECT * from rearm.version_assignments va "
			+ "WHERE va.branch = :branchUuid AND va.branch_schema = :schema AND va.version_type = :versionType ORDER BY va.created_date desc LIMIT :limit";
	
	protected static final String LATEST_VERSION_ASSIGNMENTS_WITH_COMPONENT_SCHEMA_AND_LIMIT_BY_BRANCH = "SELECT * from rearm.version_assignments va "
			+ "WHERE va.branch = :branchUuid AND va.version_schema = :schema AND va.version_type = :versionType ORDER BY va.created_date desc LIMIT :limit";
	
	protected static final String LATEST_VERSION_ASSIGNMENTS_WITH_SCHEMA_AND_LIMIT_BY_COMPONENT = "SELECT * from rearm.version_assignments va "
			+ "WHERE va.component = :componentUuid AND va.version_schema = :schema AND va.version_type = :versionType ORDER BY va.created_date desc LIMIT :limit";
	
	protected static final String FIND_VERSION_ASSIGNMENT_BY_COMPONENT_AND_VERSION = "SELECT * from rearm.version_assignments va "
			+ "WHERE va.component = :componentUuid AND va.version = :version AND va.version_type = :versionType";

	protected static final String FIND_VERSION_ASSIGNMENTS_BY_COMPONENT_AND_VERSION_LIKE = "SELECT * from rearm.version_assignments va "
			+ "WHERE va.component = :componentUuid AND va.version_type = :versionType AND va.version LIKE :versionLike ESCAPE '\\'";
	
	protected static final String FIND_OPEN_VERSION_ASSIGNMENT_BY_BRANCH = "SELECT * from rearm.version_assignments va WHERE "
			+ "va.branch = :branchUuid AND va.assignment_type = 'OPEN' AND va.version_type = :versionType";		

	protected static final String FIND_ALL_VERSION_ASSIGNMENTS_BY_ORG = "select * from rearm.version_assignments a where a.org = :orgUuid";
	
	/*
	 * Integrations 
	 */
	protected static final String FIND_INTEGRATION_BY_ORG_TYPE_IDENTIFIER = "select * from rearm.integrations"
			+ " where record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString AND"
			+ " record_data->>'" + CommonVariables.TYPE_FIELD + "' = :typeAsString AND"
			+ " record_data->>'" + CommonVariables.IDENTIFIER_FIELD + "' = :identifier";
	
	protected static final String FIND_INTEGRATION_BY_ORG_IDENTIFIER = "select * from rearm.integrations"
			+ " where record_data->>'" + CommonVariables.ORGANIZATION_FIELD + "' = :orgUuidAsString AND"
			+ " record_data->>'" + CommonVariables.IDENTIFIER_FIELD + "' = :identifier";

	protected static final String LIST_INTEGRATIONS_BY_ORG = "select * from rearm.integrations a where a.record_data->>'org' = :orgUuidAsString";

	protected static final String LIST_ORGS_WITH_DTRACK_INTEGRATION = """
			select distinct a.record_data->>'org' as org_uuid from rearm.integrations a
			where a.record_data->>'type' = 'DEPENDENCYTRACK'
			and a.record_data->>'identifier' = 'base'
		""";

	/** Every org's base integration of one type, enabled or not. */
	protected static final String LIST_BASE_INTEGRATIONS_BY_TYPE = """
			select * from rearm.integrations a
			where a.record_data->>'type' = :typeAsString
			and a.record_data->>'identifier' = 'base'
		""";

	/**
	 * Per-org KEV sync orchestration (V54): list enabled integrations of one
	 * type across all orgs. KevCatalogSyncService iterates the result and
	 * dispatches one fetch + reconcile per row (per-org credential resolved
	 * from the integration's encrypted secret for VULNCHECK_KEV; ignored for
	 * CISA_KEV's public feed).
	 */
	protected static final String LIST_ENABLED_INTEGRATIONS_BY_TYPE = """
			select * from rearm.integrations a
			where a.record_data->>'type' = :typeAsString
			and coalesce(a.record_data->>'isEnabled', 'true') = 'true'
			and a.record_data->>'identifier' = 'base'
		""";

	/*
	 * Organizations
	 */
	/**
	 * TPF-139: the four nightly counts (OrgTotalsCountRepository), one statement per table, each the
	 * body of the derived table it was in the former nine-count statement (TPF-70) with its alias
	 * dropped, spelled the TPF-70 way (org predicate as an index condition on the org totals indexes
	 * migration; "status missing or ACTIVE" as coalesce(...) = 'ACTIVE' so it is an index condition
	 * too). Run only inside OrgTotalsCacheService.inNightlyCountTransaction (enable_seqscan off, jit
	 * off, the long statement_timeout), never on request. The plan and text pins
	 * (OrgTotalsIndexTest) hold each text to this spelling.
	 */
	protected static final String ORG_TOTALS_COUNT_RELEASES = """
			select count(*) from rearm.releases where record_data->>'org' = :orgUuidAsString
			and coalesce(record_data->>'status', 'ACTIVE') = 'ACTIVE'
			""";
	protected static final String ORG_TOTALS_COUNT_ARTIFACTS = """
			select count(*) from rearm.artifacts where record_data->>'org' = :orgUuidAsString
			""";
	protected static final String ORG_TOTALS_COUNT_COMMITS = """
			select count(*) from rearm.source_code_entries where record_data->>'org' = :orgUuidAsString
			""";
	protected static final String ORG_TOTALS_COUNT_DELIVERABLES = """
			select count(*) from rearm.deliverables where record_data->>'org' = :orgUuidAsString
			and coalesce(record_data->>'status', 'ACTIVE') = 'ACTIVE'
			""";

	/**
	 * TPF-139: the Statistics totals that stay live, five counts over the tables that do not grow
	 * with release volume (components, products, vcs repositories, branches, feature sets): the
	 * former nine-count statement (TPF-70) minus the four derived tables of releases, artifacts,
	 * source code entries and deliverables and their four select items; the TPF-70 shape otherwise
	 * (index paths, the coalesce spelling, the branch join on the primary key, the one cast spelled
	 * cast(... as uuid) because the plan tests bind named parameters by regex). Run only through
	 * OrganizationService.inTotalsReadTransaction (enable_seqscan off, jit off, 30 s). The four
	 * cached counts never come from this statement: they come from the organization's record data
	 * (OrganizationData.totals, stamped by OrgTotalsCacheService).
	 */
	protected static final String GET_NUMERIC_ANALYTICS_LIVE_FOR_ORG = """
			select component_count.components, component_count.products, vcs_count.vcs,
			branch_count.branches, branch_count.feature_sets
			from
			(select count(*) filter (where record_data->>'type' = 'COMPONENT') as components,
			        count(*) filter (where record_data->>'type' = 'PRODUCT') as products
			   from rearm.components where record_data->>'org' = :orgUuidAsString
			   and coalesce(record_data->>'status', 'ACTIVE') = 'ACTIVE') as component_count,
			(select count(*) as vcs from rearm.vcs_repositories where record_data->>'org' = :orgUuidAsString
			    and coalesce(record_data->>'status', 'ACTIVE') = 'ACTIVE') as vcs_count,
			(select count(*) filter (where c.record_data->>'type' = 'COMPONENT') as branches,
			        count(*) filter (where c.record_data->>'type' = 'PRODUCT') as feature_sets
			   from rearm.branches b join rearm.components c on c.uuid = cast(b.record_data->>'component' as uuid)
			   where b.record_data->>'org' = :orgUuidAsString
			   and coalesce(b.record_data->>'status', 'ACTIVE') = 'ACTIVE') as branch_count
			""";

	/*
	 * Analytical Queries
	 */
	protected static final String ANALYTICS_COMPONENTS_WITH_MOST_RELEASES = """
			WITH release_stats (uuid, rlzcount) AS (
				select r.record_data->>'component', count(*) AS rlzcount FROM rearm.releases r
					WHERE r.record_data->>'org' = :organization
					AND r.created_date > :cutOffDate
			""" + RELEASE_NOT_OF_DOCUMENT_COMPONENT + """
					group by r.record_data->>'component')
			SELECT comp.uuid AS componentuuid, comp.record_data->>'name' AS componentname,
				comp.record_data->>'type' AS componenttype, rs.rlzcount AS rlzcount 
				FROM rearm.components comp, release_stats rs WHERE comp.uuid::text = rs.uuid
				AND (comp.record_data->>'status' IS NULL OR comp.record_data->>'status' = 'ACTIVE')
				AND comp.record_data->>'type' = :compType ORDER by rlzcount desc limit :maxComponents
			""";
	
	protected static final String ANALYTICS_BRANCHES_WITH_MOST_RELEASES = """
			WITH release_stats (uuid, rlzcount) AS (
				SELECT r.record_data->>'branch', count(*) AS rlzcount FROM rearm.releases r
					WHERE r.record_data->>'org' = :organization
					AND r.created_date > :cutOffDate
			""" + RELEASE_NOT_OF_DOCUMENT_COMPONENT + """
					group by r.record_data->>'branch')
			SELECT comp.uuid AS componentuuid, comp.record_data->>'name' AS componentname,
			    branch.uuid AS branchuuid, branch.record_data->>'name' AS branchname,
				comp.record_data->>'type' AS componenttype, rs.rlzcount AS rlzcount 
				FROM rearm.components comp, rearm.branches branch, release_stats rs WHERE branch.uuid::text = rs.uuid
			    AND comp.uuid::text = branch.record_data->>'component'
				AND (comp.record_data->>'status' IS NULL OR comp.record_data->>'status' = 'ACTIVE')
				AND comp.record_data->>'type' = :compType ORDER by rlzcount desc limit :maxBranches
			""";
	
	protected static final String ANALYTICS_COMPONENTS_WITH_MOST_RELEASES_BY_PERSPECTIVE = """
			WITH release_stats (uuid, rlzcount) AS (
				select r.record_data->>'component', count(*) AS rlzcount FROM rearm.releases r
					WHERE r.record_data->>'org' = :organization
					AND r.created_date > :cutOffDate
			""" + RELEASE_NOT_OF_DOCUMENT_COMPONENT + """
					group by r.record_data->>'component')
			SELECT comp.uuid AS componentuuid, comp.record_data->>'name' AS componentname,
				comp.record_data->>'type' AS componenttype, rs.rlzcount AS rlzcount 
				FROM rearm.components comp, release_stats rs WHERE comp.uuid::text = rs.uuid
				AND (comp.record_data->>'status' IS NULL OR comp.record_data->>'status' = 'ACTIVE')
				AND comp.record_data->>'type' = :compType
				AND jsonb_exists(comp.record_data->'perspectives', :perspectiveUuidAsString)
				ORDER by rlzcount desc limit :maxComponents
			""";
	
	protected static final String ANALYTICS_BRANCHES_WITH_MOST_RELEASES_BY_PERSPECTIVE = """
			WITH release_stats (uuid, rlzcount) AS (
				SELECT r.record_data->>'branch', count(*) AS rlzcount FROM rearm.releases r
					WHERE r.record_data->>'org' = :organization
					AND r.created_date > :cutOffDate
			""" + RELEASE_NOT_OF_DOCUMENT_COMPONENT + """
					group by r.record_data->>'branch')
			SELECT comp.uuid AS componentuuid, comp.record_data->>'name' AS componentname,
			    branch.uuid AS branchuuid, branch.record_data->>'name' AS branchname,
				comp.record_data->>'type' AS componenttype, rs.rlzcount AS rlzcount 
				FROM rearm.components comp, rearm.branches branch, release_stats rs WHERE branch.uuid::text = rs.uuid
			    AND comp.uuid::text = branch.record_data->>'component'
				AND (comp.record_data->>'status' IS NULL OR comp.record_data->>'status' = 'ACTIVE')
				AND comp.record_data->>'type' = :compType
				AND jsonb_exists(comp.record_data->'perspectives', :perspectiveUuidAsString)
				ORDER by rlzcount desc limit :maxBranches
			""";
	
	protected static final String ANALYTICS_COMPONENTS_WITH_MOST_RELEASES_BY_PRODUCT = """
			WITH release_stats (uuid, rlzcount) AS (
				select r.record_data->>'component', count(*) AS rlzcount FROM rearm.releases r
					WHERE r.record_data->>'org' = :organization
					AND r.created_date > :cutOffDate
			""" + RELEASE_NOT_OF_DOCUMENT_COMPONENT + """
					group by r.record_data->>'component')
			SELECT comp.uuid AS componentuuid, comp.record_data->>'name' AS componentname,
				comp.record_data->>'type' AS componenttype, rs.rlzcount AS rlzcount 
				FROM rearm.components comp, release_stats rs WHERE comp.uuid::text = rs.uuid
				AND (comp.record_data->>'status' IS NULL OR comp.record_data->>'status' = 'ACTIVE')
				AND comp.record_data->>'type' = :compType
				AND comp.uuid IN (:componentUuids)
				ORDER by rlzcount desc limit :maxComponents
			""";
	
	protected static final String ANALYTICS_BRANCHES_WITH_MOST_RELEASES_BY_PRODUCT = """
			WITH release_stats (uuid, rlzcount) AS (
				SELECT r.record_data->>'branch', count(*) AS rlzcount FROM rearm.releases r
					WHERE r.record_data->>'org' = :organization
					AND r.created_date > :cutOffDate
			""" + RELEASE_NOT_OF_DOCUMENT_COMPONENT + """
					group by r.record_data->>'branch')
			SELECT comp.uuid AS componentuuid, comp.record_data->>'name' AS componentname,
			    branch.uuid AS branchuuid, branch.record_data->>'name' AS branchname,
				comp.record_data->>'type' AS componenttype, rs.rlzcount AS rlzcount 
				FROM rearm.components comp, rearm.branches branch, release_stats rs WHERE branch.uuid::text = rs.uuid
			    AND comp.uuid::text = branch.record_data->>'component'
				AND (comp.record_data->>'status' IS NULL OR comp.record_data->>'status' = 'ACTIVE')
				AND comp.record_data->>'type' = :compType
				AND comp.uuid IN (:componentUuids)
				ORDER by rlzcount desc limit :maxBranches
			""";
	
	/*
	 * Analytics Metrics
	 */
	protected static final String FIND_ANALYTICS_CHART_DATA_BY_ORG_DATES = """
			SELECT
				am.date_key as dateKey,
				COALESCE((am.numeric_metrics->>'critical')::int, 0) as critical,
				COALESCE((am.numeric_metrics->>'high')::int, 0) as high,
				COALESCE((am.numeric_metrics->>'medium')::int, 0) as medium,
				COALESCE((am.numeric_metrics->>'low')::int, 0) as low,
				COALESCE((am.numeric_metrics->>'unassigned')::int, 0) as unassigned,
				(am.numeric_metrics->>'kevCount')::int as kevCount,
				COALESCE((am.numeric_metrics->>'policyViolationsLicenseTotal')::int, 0) as licenseViolations,
				COALESCE((am.numeric_metrics->>'policyViolationsOperationalTotal')::int, 0) as operationalViolations,
				COALESCE((am.numeric_metrics->>'policyViolationsSecurityTotal')::int, 0) as securityViolations
			FROM rearm.analytics_metrics am
			WHERE am.org = cast(:orgUuidAsString as uuid)
				AND am.date_key >= :dateKeyFrom
				AND am.date_key <= :dateKeyTo
				AND am.perspective IS NULL
			ORDER BY am.date_key
			""";

	protected static final String FIND_ANALYTICS_METRICS_BY_ORG_DATE_KEY = """
			SELECT * FROM rearm.analytics_metrics am
			WHERE am.org = cast(:orgUuidAsString as uuid)
				AND am.date_key = :dateKey
				AND am.perspective IS NULL
			""";

	protected static final String FIND_ANALYTICS_METRICS_BY_ORG_PERSPECTIVE_DATE_KEY = """
			SELECT * FROM rearm.analytics_metrics am
			WHERE am.org = cast(:orgUuidAsString as uuid)
				AND am.perspective = cast(:perspectiveUuidAsString as uuid)
				AND am.date_key = :dateKey
			""";

	protected static final String FIND_ANALYTICS_CHART_DATA_BY_ORG_PERSPECTIVE_DATES = """
			SELECT
				am.date_key as dateKey,
				COALESCE((am.numeric_metrics->>'critical')::int, 0) as critical,
				COALESCE((am.numeric_metrics->>'high')::int, 0) as high,
				COALESCE((am.numeric_metrics->>'medium')::int, 0) as medium,
				COALESCE((am.numeric_metrics->>'low')::int, 0) as low,
				COALESCE((am.numeric_metrics->>'unassigned')::int, 0) as unassigned,
				(am.numeric_metrics->>'kevCount')::int as kevCount,
				COALESCE((am.numeric_metrics->>'policyViolationsLicenseTotal')::int, 0) as licenseViolations,
				COALESCE((am.numeric_metrics->>'policyViolationsOperationalTotal')::int, 0) as operationalViolations,
				COALESCE((am.numeric_metrics->>'policyViolationsSecurityTotal')::int, 0) as securityViolations
			FROM rearm.analytics_metrics am
			WHERE am.org = cast(:orgUuidAsString as uuid)
				AND am.perspective = cast(:perspectiveUuidAsString as uuid)
				AND am.date_key >= :dateKeyFrom
				AND am.date_key <= :dateKeyTo
			ORDER BY am.date_key
			""";

	/*
	 * Artifact Collections
	 */
	protected static final String FIND_ACOLLECTIONS_BY_RELEASE = """
			SELECT * from rearm.acollections a
			    WHERE a.record_data->>'release' = :releaseUuidAsString
			    ORDER BY a.record_data->'version' DESC
			""";
	
	/*
	 * User Groups
	 */
	protected static final String FIND_ALL_USER_GROUPS_BY_ORGANIZATION = """
			SELECT * FROM rearm.user_groups
				WHERE record_data->>'org' = :orgUuidAsString
			""";
	
	protected static final String FIND_ALL_TEAMS_BY_ORGANIZATION = """
			SELECT * FROM rearm.teams
				WHERE record_data->>'org' = :orgUuidAsString
			""";

	protected static final String FIND_USER_GROUPS_BY_USER_AND_ORGANIZATION = """
			SELECT * FROM rearm.user_groups
				WHERE record_data->>'org' = :orgUuidAsString
				AND (
					jsonb_contains(record_data, jsonb_build_object('users', jsonb_build_array(:userUuidAsString)))
					OR jsonb_contains(record_data, jsonb_build_object('manualUsers', jsonb_build_array(:userUuidAsString)))
				)
				AND record_data->>'status' = 'ACTIVE'
			""";

	/*
	 * API Key Groups (TPF-91)
	 */
	protected static final String FIND_ALL_API_KEY_GROUPS_BY_ORGANIZATION = """
			SELECT * FROM rearm.api_key_groups
				WHERE record_data->>'org' = :orgUuidAsString
			""";

	protected static final String FIND_API_KEY_GROUPS_BY_KEY_AND_ORGANIZATION = """
			SELECT * FROM rearm.api_key_groups
				WHERE record_data->>'org' = :orgUuidAsString
				AND jsonb_contains(record_data, jsonb_build_object('apiKeys', jsonb_build_array(:keyUuidAsString)))
				AND record_data->>'status' = 'ACTIVE'
			""";

	/* Permission templates (TPF-87) */
	protected static final String FIND_PERMISSION_TEMPLATES_BY_USER_AND_ORGANIZATION = """
			SELECT * FROM rearm.permission_templates
				WHERE record_data->>'user' = :userUuidAsString
				AND record_data->>'org' = :orgUuidAsString
				ORDER BY record_data->>'name'
			""";

	protected static final String FIND_PERMISSION_TEMPLATES_BY_USER = """
			SELECT * FROM rearm.permission_templates
				WHERE record_data->>'user' = :userUuidAsString
				ORDER BY record_data->>'name'
			""";
	
	/*
	 * Vulnerability Analysis
	 */
	protected static final String FIND_VULN_ANALYSIS_BY_ORG_LOCATION_FINDING_SCOPE = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'location' = :location
				AND (record_data->>'findingId' = :findingId OR EXISTS (
					SELECT 1 FROM jsonb_array_elements_text(record_data->'findingAliases') AS alias
					WHERE alias = :findingId
				))
				AND record_data->>'scope' = :scope
			""";
	
	protected static final String FIND_VULN_ANALYSIS_BY_ORG_LOCATION_FINDING_SCOPE_TYPE = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'location' = :location
				AND (record_data->>'findingId' = :findingId OR EXISTS (
					SELECT 1 FROM jsonb_array_elements_text(record_data->'findingAliases') AS alias
					WHERE alias = :findingId
				))
				AND record_data->>'scope' = :scope
				AND record_data->>'scopeUuid' = :scopeId
				AND record_data->>'findingType' = :findingType
			""";
	
	// The analyses one enrichment pass can use (VulnAnalysisService.EnrichmentLookup): an org's rows at the
	// given locations (a json array of strings) whose scope is one of the four the pass walks. An absent scope
	// is bound as '', which no scopeUuid equals.
	//
	// Shaped so that every plan, custom or generic, probes vuln_analysis_org_location_idx once per location:
	// the LATERAL subquery with OFFSET 0 is not flattened into a join, and the scope test is a CASE, which
	// the planner cannot turn into an index condition on vuln_analysis_org_scope_scopeuuid_idx. With the
	// scope pairs as an OR in the WHERE, the generic plan PostgreSQL switches to after five executions of
	// one prepared statement read every org-wide analysis of the org through that index: 4.7 s per 1000
	// locations against 180k org-wide analyses, against 10 ms for this shape (PostgreSQL 17).
	protected static final String FIND_VULN_ANALYSIS_FOR_ENRICHMENT = """
			SELECT va.* FROM jsonb_array_elements_text(CAST(:locationsJson AS jsonb)) AS l(location)
				CROSS JOIN LATERAL (
					SELECT * FROM rearm.vuln_analysis v
						WHERE v.record_data->>'org' = :orgUuidAsString
						AND v.record_data->>'location' = l.location
						OFFSET 0) va
				WHERE CASE va.record_data->>'scope'
					WHEN 'RELEASE' THEN va.record_data->>'scopeUuid' = :releaseUuidAsString
					WHEN 'BRANCH' THEN va.record_data->>'scopeUuid' = :branchUuidAsString
					WHEN 'COMPONENT' THEN va.record_data->>'scopeUuid' = :componentUuidAsString
					WHEN 'ORG' THEN va.record_data->>'scopeUuid' = :orgScopeUuidAsString
					ELSE false END
			""";
	
	protected static final String FIND_VULN_ANALYSIS_BY_ORG_SCOPE_SCOPEUUID = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'scope' = :scope
				AND record_data->>'scopeUuid' = :scopeUuidAsString
			""";
	
	protected static final String FIND_VULN_ANALYSIS_BY_ORG_LOCATION = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'location' = :location
			""";
	
	protected static final String FIND_VULN_ANALYSIS_BY_ORG_FINDING_ID = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND (record_data->>'findingId' = :findingId OR EXISTS (
					SELECT 1 FROM jsonb_array_elements_text(record_data->'findingAliases') AS alias
					WHERE alias = :findingId
				))
			""";
	
	protected static final String FIND_VULN_ANALYSIS_BY_ORG_LOCATION_FINDING_TYPE = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'location' = :location
				AND (record_data->>'findingId' = :findingId OR EXISTS (
					SELECT 1 FROM jsonb_array_elements_text(record_data->'findingAliases') AS alias
					WHERE alias = :findingId
				))
				AND record_data->>'findingType' = :findingType
			""";
	
	protected static final String FIND_VULN_ANALYSIS_BY_ORG = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
			""";
	
	protected static final String FIND_VULN_ANALYSIS_AFFECTING_COMPONENT = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND (record_data->>'component' = :componentUuidAsString
					OR record_data->>'scope' = 'ORG')
			""";
	
	protected static final String FIND_VULN_ANALYSIS_AFFECTING_BRANCH = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND (record_data->>'branch' = :branchUuidAsString
					OR record_data->>'component' = :componentUuidAsString
					OR record_data->>'scope' = 'ORG')
			""";
	
	protected static final String FIND_VULN_ANALYSIS_AFFECTING_RELEASE = """
			SELECT * FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND (record_data->>'release' = :releaseUuidAsString
					OR record_data->>'branch' = :branchUuidAsString
					OR record_data->>'component' = :componentUuidAsString
					OR record_data->>'scope' = 'ORG')
			""";

	/*
	 * VEX Statement Proposals
	 */
	protected static final String FIND_VEX_PROPOSAL_BY_ORG_AND_STATUS = """
			SELECT * FROM rearm.vex_statement_proposals
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'status' = :status
				ORDER BY created_date DESC
			""";

	// SAFE-1 REQ-111: the import authority report, a projection of the keys it reads (never the
	// statement JSON, details, responses, translation notes or aliases). Accepted rows at ORG or BRANCH
	// scope or with a suppressing state, newest write first; the caller passes one more than it returns
	// to learn whether the list was truncated.
	protected static final String FIND_VEX_PROPOSALS_FOR_AUTHORITY_REPORT = """
			SELECT uuid AS uuid,
				record_data->>'sourceArtifact' AS sourceArtifact,
				record_data->>'scope' AS scope,
				record_data->>'scopeUuid' AS scopeUuid,
				record_data->>'location' AS location,
				record_data->>'findingId' AS findingId,
				record_data->>'analysisState' AS analysisState,
				record_data->>'targetVulnAnalysis' AS targetVulnAnalysis,
				record_data->>'mitigationAttestation' AS mitigationAttestation,
				record_data->>'actedBy' AS actedBy,
				record_data->>'acceptedVia' AS acceptedVia,
				record_data->>'acceptedByKind' AS acceptedByKind,
				record_data->>'acceptedByCredential' AS acceptedByCredential,
				record_data->>'createdType' AS createdType,
				record_data->>'lastUpdatedBy' AS lastUpdatedBy,
				CAST(record_data->'actedAt' AS text) AS actedAtJson
			FROM rearm.vex_statement_proposals
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'status' = 'ACCEPTED'
				AND (record_data->>'scope' IN ('ORG', 'BRANCH')
					OR record_data->>'analysisState' IN ('NOT_AFFECTED', 'FALSE_POSITIVE', 'RESOLVED'))
				ORDER BY last_updated_date DESC, uuid
				LIMIT :limit
			""";

	// FDAW-226 3.2: the earliest receipt (created_date, as epoch seconds with microseconds) of a VEX statement proposal
	// of the org about one finding at one location, whatever its state, status and scope, by the stored issuer class
	// (the class the trust gate decided; userIssuerClassOverride is never read). A proposal stored without a class
	// counts as a supplier's (VexTrustGate reads null as VENDOR).
	protected static final String EARLIEST_SUPPLIER_VEX_PROPOSAL = """
			SELECT extract(epoch FROM min(created_date)) FROM rearm.vex_statement_proposals
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'findingId' = :findingId
				AND record_data->>'location' = :location
				AND (record_data->>'issuerClass' IS NULL OR record_data->>'issuerClass' = 'VENDOR')
			""";

	// FDAW-226 3.2: EARLIEST_SUPPLIER_VEX_PROPOSAL for the organization's own (SELF) statements.
	protected static final String EARLIEST_OWN_VEX_PROPOSAL = """
			SELECT extract(epoch FROM min(created_date)) FROM rearm.vex_statement_proposals
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'findingId' = :findingId
				AND record_data->>'location' = :location
				AND record_data->>'issuerClass' = 'SELF'
			""";

	protected static final String FIND_VEX_PROPOSAL_BY_ORG = """
			SELECT * FROM rearm.vex_statement_proposals
				WHERE record_data->>'org' = :orgUuidAsString
				ORDER BY created_date DESC
			""";

	// A proposal is one statement's word about one location at one target: its identity for
	// supersession is (org, artifact, statementHash, scope, scopeUuid, location). One inbound VEX
	// statement can resolve to several scope-targets, and several of its references can resolve to
	// the same target at different locations (e.g. three components of one release), so several
	// rows per (org, artifact, statementHash, scope, scopeUuid) are normal; both finders return
	// every row, in uuid order so that two transactions lock the same rows in the same order.
	// See ai-plans/vex_imports/05_staging_entity_proposal.md section "Per-target dedupe".
	//
	// The five-part key: every proposal of a statement at a target, whatever its location.
	protected static final String FIND_VEX_PROPOSAL_DEDUPE = """
			SELECT * FROM rearm.vex_statement_proposals
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'sourceArtifact' = :sourceArtifactAsString
				AND record_data->>'sourceStatementHash' = :sourceStatementHash
				AND record_data->>'scope' = :scope
				AND record_data->>'scopeUuid' = :scopeUuidAsString
				ORDER BY uuid
			""";

	// The six-part key: the proposals of a statement at a target and one location. The location
	// is the minimized purl of the reference, which can be null, hence the null-safe comparison.
	protected static final String FIND_VEX_PROPOSAL_DEDUPE_AT_LOCATION = """
			SELECT * FROM rearm.vex_statement_proposals
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'sourceArtifact' = :sourceArtifactAsString
				AND record_data->>'sourceStatementHash' = :sourceStatementHash
				AND record_data->>'scope' = :scope
				AND record_data->>'scopeUuid' = :scopeUuidAsString
				AND record_data->>'location' IS NOT DISTINCT FROM CAST(:location AS text)
				AND record_data->>'findingId' IS NOT DISTINCT FROM CAST(:findingId AS text)
				ORDER BY uuid
			""";

	// The rows an artifact already holds per (statementHash, scope, scopeUuid), whatever their
	// status and location, for the given statement hashes: what the import's plan reads before its
	// first write. Uses vex_statement_proposals_dedupe_idx like the two finders above.
	protected static final String COUNT_VEX_PROPOSALS_BY_STATEMENT_AND_TARGET = """
			SELECT record_data->>'sourceStatementHash' AS sourceStatementHash,
					record_data->>'scope' AS scope,
					record_data->>'scopeUuid' AS scopeUuid,
					count(*) AS n
				FROM rearm.vex_statement_proposals
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'sourceArtifact' = :sourceArtifactAsString
				AND record_data->>'sourceStatementHash' = ANY(CAST(:hashes AS text[]))
				GROUP BY 1, 2, 3
			""";

	protected static final String FIND_VEX_PROPOSAL_BY_ARTIFACT = """
			SELECT * FROM rearm.vex_statement_proposals
				WHERE record_data->>'sourceArtifact' = :sourceArtifactAsString
				ORDER BY created_date DESC
			""";

	protected static final String FIND_VEX_PROPOSAL_BY_SOURCE_ARTIFACT_IN = """
			SELECT * FROM rearm.vex_statement_proposals
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'sourceArtifact' IN (:sourceArtifactsAsStrings)
				ORDER BY created_date DESC
			""";

	/*
	 * Mitigation Attestations
	 */
	/**
	 * The commit ids of a branch's last N releases and nothing else.
	 *
	 * <p>Projected on purpose. A release row carries the metrics JSONB, so selecting whole rows
	 * for a history window is N fat reads to answer a question about a handful of uuids -- the
	 * projection is the difference between this being cheap and being felt.
	 */
	protected static final String FIND_BRANCH_HISTORY_COMMIT_IDS = """
			SELECT r.record_data->>'sourceCodeEntry' AS sce,
			       r.record_data->'commits' AS commits
				FROM rearm.releases r
				WHERE r.record_data->>'branch' = :branch
				ORDER BY r.created_date DESC
				LIMIT :horizon
			""";

	protected static final String FIND_INTEGRITY_ATTESTATIONS_BY_SUBJECT = """
			SELECT * FROM rearm.attestations
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'subjectType' = :subjectType
				AND record_data->>'subjectUuid' = :subjectUuidAsString
				ORDER BY created_date DESC
			""";

	/**
	 * Every attestation of a set of subjects in one round trip. Recognition needs this per
	 * commit of a release, and asking per commit would be one query per commit on a path that
	 * already runs on every metrics change.
	 */
	protected static final String FIND_INTEGRITY_ATTESTATIONS_BY_SUBJECTS = """
			SELECT * FROM rearm.attestations
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'subjectType' = :subjectType
				AND record_data->>'subjectUuid' = ANY(:subjectUuidsAsString)
				ORDER BY created_date DESC
			""";

	protected static final String FIND_INTEGRITY_ATTESTATIONS_BY_ORG_AND_TYPE = """
			SELECT * FROM rearm.attestations
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'type' = :type
				AND record_data->>'status' = :status
				ORDER BY created_date DESC
			""";

	protected static final String FIND_ATTESTATION_BY_ORG_AND_STATUS = """
			SELECT * FROM rearm.mitigation_attestations
				WHERE record_data->>'org' = :orgUuidAsString
				AND record_data->>'status' = :status
				ORDER BY created_date DESC
			""";

	protected static final String FIND_ATTESTATION_BY_PROPOSAL = """
			SELECT * FROM rearm.mitigation_attestations
				WHERE record_data->>'proposal' = :proposalUuidAsString
			""";

	protected static final String FIND_ATTESTATION_BY_ASSIGNEE = """
			SELECT * FROM rearm.mitigation_attestations
				WHERE record_data->>'assignedTo' = :assigneeUuidAsString
				AND record_data->>'status' = :status
				ORDER BY created_date DESC
			""";

	/*
	 * Release UUIDs by component (used for perspective-scoped download log filtering)
	 */
	protected static final String LIST_RELEASE_UUIDS_BY_COMPONENTS = """
			SELECT r.uuid::text FROM rearm.releases r
			WHERE r.record_data->>'component' IN (:componentUuids)
			""";

	protected static final String LIST_ARTIFACT_UUIDS_BY_COMPONENTS = """
			SELECT DISTINCT jsonb_array_elements_text(r.record_data->'artifacts') AS artifact_uuid
			FROM rearm.releases r
			WHERE r.record_data->>'component' IN (:componentUuids)
			AND r.record_data->'artifacts' IS NOT NULL
			UNION
			SELECT DISTINCT jsonb_array_elements(sce.record_data->'artifacts')->>'artifactUuid' AS artifact_uuid
			FROM rearm.source_code_entries sce
			JOIN rearm.releases r ON r.record_data->>'sourceCodeEntry' = sce.uuid::text
			WHERE r.record_data->>'component' IN (:componentUuids)
			AND sce.record_data->'artifacts' IS NOT NULL
			UNION
			SELECT DISTINCT jsonb_array_elements_text(d.record_data->'artifacts') AS artifact_uuid
			FROM rearm.releases r
			JOIN rearm.variants v ON v.record_data->>'release' = r.uuid::text
			CROSS JOIN LATERAL jsonb_array_elements_text(v.record_data->'outboundDeliverables') AS deliv(uuid_text)
			JOIN rearm.deliverables d ON d.uuid = deliv.uuid_text::uuid
			WHERE r.record_data->>'component' IN (:componentUuids)
			AND d.record_data->'artifacts' IS NOT NULL
			""";

	/*
	 * Download Logs
	 */
	protected static final String LIST_DOWNLOAD_LOGS_BY_ORG = """
			SELECT * FROM rearm.download_logs dl
			WHERE dl.record_data->>'org' = :orgUuidAsString
			AND (CAST(:fromDate AS timestamptz) IS NULL OR dl.created_date >= :fromDate)
			AND (CAST(:toDate AS timestamptz) IS NULL OR dl.created_date <= :toDate)
			ORDER BY dl.created_date DESC
			""";

	protected static final String LIST_DOWNLOAD_LOGS_BY_ORG_AND_SUBJECTS = """
			SELECT * FROM rearm.download_logs dl
			WHERE dl.record_data->>'org' = :orgUuidAsString
			AND (CAST(:fromDate AS timestamptz) IS NULL OR dl.created_date >= :fromDate)
			AND (CAST(:toDate AS timestamptz) IS NULL OR dl.created_date <= :toDate)
			AND dl.record_data->>'subjectUuid' IN (:subjectUuids)
			ORDER BY dl.created_date DESC
			""";

	/*
	 * Release Metrics CVE Search
	 */
	/*
	 * UUID-only projection with a window total, capped at :limit newest matches.
	 * A previous SELECT * variant loaded every matching Release entity (five
	 * JSONB columns each, snapshot-doubled by JsonBinaryType dirty-checking) --
	 * a widely-present CVE matching thousands of releases exhausted the heap
	 * and OOM-restarted a client instance. Callers hydrate the capped uuid page
	 * through the lite loader (totals only, no metrics detail arrays).
	 *
	 * TPF-131: the id and alias arms are one probe of the GIN on rearm.vuln_ids(metrics), the
	 * weakness arm one of the GIN on rearm.weakness_ids(metrics): a BitmapOr of two exact
	 * indexes instead of unnesting every release of the org.
	 *
	 * TPF-135: :branchScope is a ReleaseBranchScope name; ACTIVE_BRANCHES leaves out the releases
	 * of ARCHIVED branches inside the WHERE, so the window count and the LIMIT see the scope;
	 * ALL_BRANCHES is the statement as it was.
	 */
	protected static final String FIND_RELEASES_BY_CVE_ID = """
			SELECT r.uuid, count(*) OVER () AS total_matches FROM rearm.releases r
			WHERE r.record_data->>'org' = :orgUuidAsString
			AND r.metrics IS NOT NULL
			AND (
				rearm.vuln_ids(r.metrics) @> ARRAY[cast(:cveId as text)]
				OR rearm.weakness_ids(r.metrics) @> ARRAY[cast(:cveId as text)]
			)
			AND (
				cast(:branchScope as text) = 'ALL_BRANCHES'
				OR NOT EXISTS (
					SELECT 1 FROM rearm.branches b
					WHERE b.uuid = cast(r.record_data->>'branch' as uuid)
					AND b.record_data->>'status' = 'ARCHIVED'
				)
			)
			ORDER BY r.created_date DESC
			LIMIT :limit
			""";

	// TEA profiles (task TEA-2). The key columns are plain columns, so these read no jsonb.

	protected static final String FIND_TEA_PROFILE_OF_ORG = """
			SELECT * FROM rearm.tea_profiles
				WHERE org = :org AND scope = 'ORGANIZATION' AND object IS NULL
			""";

	protected static final String FIND_TEA_PROFILE_BY_SCOPE_OBJECT = """
			SELECT * FROM rearm.tea_profiles
				WHERE org = :org AND scope = :scope AND object = :object
			""";

	protected static final String LIST_TEA_PROFILES_OF_ORG = """
			SELECT * FROM rearm.tea_profiles
				WHERE org = :org
				ORDER BY created_date
			""";

	protected static final String LIST_TEA_PROFILES_OF_SCOPE_OBJECTS = """
			SELECT * FROM rearm.tea_profiles
				WHERE org = :org AND scope = :scope AND CAST(object AS text) = ANY(:objectsAsString)
				ORDER BY created_date
			""";

	protected static final String LIST_TEA_PROFILES_OF_OBJECT = """
			SELECT * FROM rearm.tea_profiles
				WHERE org = :org AND object = :object
			""";

	// SBOM profiles (task TEA-27). The key columns are plain columns, every lookup is covered by the
	// unique (org, scope, object, name) index, and none reads jsonb.

	protected static final String FIND_SBOM_PROFILE_OF_ORG = """
			SELECT * FROM rearm.sbom_profiles
				WHERE org = :org AND scope = 'ORGANIZATION' AND object IS NULL AND name = :name
			""";

	protected static final String FIND_SBOM_PROFILE_BY_SCOPE_OBJECT_NAME = """
			SELECT * FROM rearm.sbom_profiles
				WHERE org = :org AND scope = :scope AND object = :object AND name = :name
			""";

	protected static final String LIST_SBOM_PROFILES_OF_ORG_SCOPE = """
			SELECT * FROM rearm.sbom_profiles
				WHERE org = :org AND scope = 'ORGANIZATION' AND object IS NULL
				ORDER BY name
			""";

	protected static final String LIST_SBOM_PROFILES_OF_SCOPE_OBJECT = """
			SELECT * FROM rearm.sbom_profiles
				WHERE org = :org AND scope = :scope AND object = :object
				ORDER BY name
			""";

	protected static final String LIST_SBOM_PROFILES_OF_SCOPE_OBJECTS_AND_NAME = """
			SELECT * FROM rearm.sbom_profiles
				WHERE org = :org AND scope = :scope AND CAST(object AS text) = ANY(:objectsAsString) AND name = :name
				ORDER BY created_date
			""";

	protected static final String LIST_SBOM_PROFILES_OF_ORG = """
			SELECT * FROM rearm.sbom_profiles
				WHERE org = :org
				ORDER BY scope, name, created_date
			""";

	protected static final String LIST_SBOM_PROFILES_OF_OBJECT = """
			SELECT * FROM rearm.sbom_profiles
				WHERE org = :org AND object = :object
			""";

	/** The TEA request path (part 5) finds a live organization by its TEA-facing id, never an ARCHIVED one (TEA-22); indexed by V97. */
	protected static final String FIND_ORGANIZATION_BY_TEA_UUID = """
			SELECT * FROM rearm.organizations
				WHERE record_data->>'teaUuid' = :teaUuidAsString
				AND COALESCE(record_data->>'status', '') <> 'ARCHIVED'
			""";

	/** The organizations that have a TEA id: the instance discovery document (task TEA-6); the V97 partial index. */
	protected static final String LIST_ORGANIZATIONS_WITH_TEA_UUID = """
			SELECT * FROM rearm.organizations
				WHERE record_data->>'teaUuid' IS NOT NULL
			""";

	/** The TEA request path (part 5) finds a component by its TEA-facing id; indexed by V97. */
	protected static final String FIND_COMPONENT_BY_TEA_UUID = """
			SELECT * FROM rearm.components
				WHERE record_data->>'teaUuid' = :teaUuidAsString
			""";
	/** The TEA request path (part 5) finds an artifact row by its TEA artifact id; indexed by V97. */
	protected static final String FIND_ARTIFACT_BY_TEA_UUID = """
			SELECT * FROM rearm.artifacts
				WHERE record_data->>'teaUuid' = :teaUuidAsString
			""";

	/**
	 * The TEA artifact endpoints (task TEA-10) find every collection version of the organization whose
	 * frozen entries name a TEA artifact id: {@code needle} is {@code [{"teaUuid":"<id>"}]}, which
	 * jsonb containment matches against any element carrying that id. Oldest first, so the first
	 * publication of a revision answers. No index yet: the scan is bounded by the organization's rows.
	 */
	protected static final String LIST_TEA_COLLECTIONS_NAMING_ARTIFACT = """
			SELECT * FROM rearm.tea_collections
				WHERE org = :org AND record_data->'entries' @> CAST(:needle AS jsonb)
				ORDER BY created_date, uuid, version
			""";

	/**
	 * The oldest collection version of one publication whose entries contain {@code needle} (task TEA-28,
	 * D13): the containment shape of {@link #LIST_TEA_COLLECTIONS_NAMING_ARTIFACT}, narrowed by the
	 * primary key.
	 */
	protected static final String FIND_OLDEST_TEA_COLLECTION_NAMING = """
			SELECT * FROM rearm.tea_collections
				WHERE uuid = :uuid AND record_data->'entries' @> CAST(:needle AS jsonb)
				ORDER BY version LIMIT 1
			""";

	// ---- release references (TPF-306, design 3.3) ---------------------------------------------------------------
	// Every finder that is to use a partial index of V112 writes its predicate as the literal the index has: the
	// status 'ACTIVE' (ReleaseReferenceStatus.ACTIVE) and the IS NOT NULL of the target key. A bound status
	// would leave the index unusable.

	/** The links of a source release with one status, newest first ({@code release_references_source_idx}). */
	protected static final String FIND_RELEASE_REFERENCES_BY_SOURCE = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceRelease' = :sourceRelease
				AND rr.record_data->>'status' = :status
				AND rr.record_data->>'org' = :org
				ORDER BY rr.created_date DESC, rr.uuid LIMIT :limit
			""";

	/**
	 * The links of a source release with one status whose target component is one of {@code targetComponents}, the
	 * components the caller may read, newest first ({@code release_references_source_idx}, the array as a filter):
	 * a hidden target takes no place under the limit (design 3.7 (a)).
	 */
	protected static final String FIND_RELEASE_REFERENCES_BY_SOURCE_AMONG_TARGETS = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceRelease' = :sourceRelease
				AND rr.record_data->>'status' = :status
				AND rr.record_data->>'org' = :org
				AND rr.record_data->>'targetComponent' = ANY(:targetComponents)
				ORDER BY rr.created_date DESC, rr.uuid LIMIT :limit
			""";

	/**
	 * The links of a source branch with one status, newest first ({@code release_references_source_branch_idx}); the
	 * literal {@code IS NOT NULL} is the predicate of that partial index (TPF-352).
	 */
	protected static final String FIND_RELEASE_REFERENCES_BY_SOURCE_BRANCH = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceBranch' = :sourceBranch
				AND rr.record_data->>'sourceBranch' IS NOT NULL
				AND rr.record_data->>'status' = :status
				AND rr.record_data->>'org' = :org
				ORDER BY rr.created_date DESC, rr.uuid LIMIT :limit
			""";

	/** The same among the links whose target component is one of {@code targetComponents} (TPF-352). */
	protected static final String FIND_RELEASE_REFERENCES_BY_SOURCE_BRANCH_AMONG_TARGETS = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceBranch' = :sourceBranch
				AND rr.record_data->>'sourceBranch' IS NOT NULL
				AND rr.record_data->>'status' = :status
				AND rr.record_data->>'org' = :org
				AND rr.record_data->>'targetComponent' = ANY(:targetComponents)
				ORDER BY rr.created_date DESC, rr.uuid LIMIT :limit
			""";

	/** The live pins of a target release with one type ({@code release_references_target_release_idx}). */
	protected static final String FIND_LIVE_RELEASE_REFERENCE_PINS_OF_TARGET = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'targetRelease' = :targetRelease
				AND rr.record_data->>'type' = :type
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'targetRelease' IS NOT NULL
				AND rr.record_data->>'org' = :org
				ORDER BY rr.created_date DESC, rr.uuid LIMIT :limit
			""";

	/** The live range links of a target component with one type ({@code release_references_target_range_idx}). */
	protected static final String FIND_LIVE_RELEASE_REFERENCE_RANGES_OF_TARGET_COMPONENT = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'targetComponent' = :targetComponent
				AND rr.record_data->>'type' = :type
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'targetRange' IS NOT NULL
				AND rr.record_data->>'org' = :org
				ORDER BY rr.created_date DESC, rr.uuid LIMIT :limit
			""";

	/**
	 * One page of the live links of a target component with one type, pins and ranges, newest first
	 * ({@code release_references_target_component_idx}).
	 */
	protected static final String FIND_LIVE_RELEASE_REFERENCES_OF_TARGET_COMPONENT = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'targetComponent' = :targetComponent
				AND rr.record_data->>'type' = :type
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'org' = :org
				ORDER BY rr.created_date DESC, rr.uuid LIMIT :limit OFFSET :offset
			""";

	/**
	 * The same page among the links whose source component is one of {@code sourceComponents}, the components the
	 * caller may read: a hidden source takes no place on a page (design 3.7 (c)).
	 */
	protected static final String FIND_LIVE_RELEASE_REFERENCES_OF_TARGET_COMPONENT_AMONG_SOURCES = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'targetComponent' = :targetComponent
				AND rr.record_data->>'type' = :type
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'org' = :org
				AND rr.record_data->>'sourceComponent' = ANY(:sourceComponents)
				ORDER BY rr.created_date DESC, rr.uuid LIMIT :limit OFFSET :offset
			""";

	/** The live pin of one key, if any ({@code release_references_live_pin_key}). */
	protected static final String FIND_LIVE_RELEASE_REFERENCE_PIN = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceRelease' = :sourceRelease
				AND rr.record_data->>'type' = :type
				AND rr.record_data->>'targetRelease' = :targetRelease
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'targetRelease' IS NOT NULL
			""";

	/** The live range of one key, if any ({@code release_references_live_range_key}). */
	protected static final String FIND_LIVE_RELEASE_REFERENCE_RANGE = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceRelease' = :sourceRelease
				AND rr.record_data->>'type' = :type
				AND rr.record_data->>'targetComponent' = :targetComponent
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'targetRange' IS NOT NULL
			""";

	/**
	 * The live pin of one branch key, if any ({@code release_references_live_branch_pin_key}, TPF-352): the
	 * predicate repeats the literals of the partial index.
	 */
	protected static final String FIND_LIVE_RELEASE_REFERENCE_BRANCH_PIN = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceBranch' = :sourceBranch
				AND rr.record_data->>'type' = :type
				AND rr.record_data->>'targetRelease' = :targetRelease
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'targetRelease' IS NOT NULL
				AND rr.record_data->>'sourceBranch' IS NOT NULL
			""";

	/** The live range of one branch key, if any ({@code release_references_live_branch_range_key}, TPF-352). */
	protected static final String FIND_LIVE_RELEASE_REFERENCE_BRANCH_RANGE = """
			SELECT * FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceBranch' = :sourceBranch
				AND rr.record_data->>'type' = :type
				AND rr.record_data->>'targetComponent' = :targetComponent
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'targetRange' IS NOT NULL
				AND rr.record_data->>'sourceBranch' IS NOT NULL
			""";

	/**
	 * The live links of a source branch: all of them, and the range links among them (TPF-352,
	 * {@code release_references_source_branch_idx}). The links of the branch's releases are not counted here.
	 */
	protected static final String COUNT_LIVE_RELEASE_REFERENCES_OF_SOURCE_BRANCH = """
			SELECT count(*) AS "total",
				count(*) FILTER (WHERE rr.record_data->>'targetRange' IS NOT NULL) AS "ranges"
				FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceBranch' = :sourceBranch
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'sourceBranch' IS NOT NULL
			""";

	/** The live links of a source release: all of them, and the range links among them. */
	protected static final String COUNT_LIVE_RELEASE_REFERENCES_OF_SOURCE = """
			SELECT count(*) AS "total",
				count(*) FILTER (WHERE rr.record_data->>'targetRange' IS NOT NULL) AS "ranges"
				FROM rearm.release_references rr
				WHERE rr.record_data->>'sourceRelease' = :sourceRelease
				AND rr.record_data->>'status' = 'ACTIVE'
			""";

	/** The live pins of a target release, every type. */
	protected static final String COUNT_LIVE_RELEASE_REFERENCE_PINS_OF_TARGET = """
			SELECT count(*) FROM rearm.release_references rr
				WHERE rr.record_data->>'targetRelease' = :targetRelease
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'targetRelease' IS NOT NULL
			""";

	/** The live range links of a target component with one type. */
	protected static final String COUNT_LIVE_RELEASE_REFERENCE_RANGES_OF_TARGET_COMPONENT = """
			SELECT count(*) FROM rearm.release_references rr
				WHERE rr.record_data->>'targetComponent' = :targetComponent
				AND rr.record_data->>'type' = :type
				AND rr.record_data->>'status' = 'ACTIVE'
				AND rr.record_data->>'targetRange' IS NOT NULL
			""";

	/**
	 * The duplicate-component repair (design 3.9, D15): every release link of the organization, any status, whose
	 * {@code sourceComponent} is the folded member now names the leader. In place: no revision, no audit row. A
	 * branch link stays on the branch it was written for, and so on that branch's component (TPF-352, D13).
	 */
	protected static final String REPOINT_RELEASE_REFERENCE_SOURCE_COMPONENT = """
			UPDATE rearm.release_references
				SET record_data = jsonb_set(record_data, '{sourceComponent}', to_jsonb(CAST(:to AS text)))
				WHERE record_data->>'org' = :org
				AND record_data->>'sourceComponent' = :from
				AND record_data->>'sourceRelease' IS NOT NULL
			""";

	/**
	 * The branch links of the organization, any status, whose {@code sourceComponent} is the folded member: they
	 * stay behind on the member's branches (TPF-352, D13), and the repair logs how many.
	 */
	protected static final String COUNT_RELEASE_REFERENCE_BRANCH_LINKS_OF_SOURCE_COMPONENT = """
			SELECT count(*) FROM rearm.release_references
				WHERE record_data->>'org' = :org
				AND record_data->>'sourceComponent' = :component
				AND record_data->>'sourceBranch' IS NOT NULL
			""";

	/**
	 * The duplicate-component repair (design 3.9, D15): every pin of the organization, any status, whose
	 * {@code targetComponent} is the folded member now names the leader. A range is never re-pointed. In place.
	 */
	protected static final String REPOINT_RELEASE_REFERENCE_PINNED_TARGET_COMPONENT = """
			UPDATE rearm.release_references
				SET record_data = jsonb_set(record_data, '{targetComponent}', to_jsonb(CAST(:to AS text)))
				WHERE record_data->>'org' = :org
				AND record_data->>'targetComponent' = :from
				AND record_data->>'targetRelease' IS NOT NULL
			""";

	/**
	 * What a release reference shows of branches (TPF-352): no entity. {@code uuids} is one comma-separated text of
	 * stored branch uuids.
	 */
	protected static final String FIND_BRANCH_MARKS = """
			SELECT b.uuid AS "uuid", b.record_data->>'org' AS "org", b.record_data->>'component' AS "component",
				b.record_data->>'name' AS "name", b.record_data->>'type' AS "type",
				b.record_data->>'status' AS "status"
				FROM rearm.branches b
				WHERE b.uuid = ANY(CAST(string_to_array(:uuids, ',') AS uuid[]))
			""";

	/**
	 * What a release reference shows of releases (TPF-306): no entity, nothing of metrics or events. {@code uuids}
	 * is one comma-separated text of stored release uuids.
	 */
	protected static final String FIND_RELEASE_MARKS = """
			SELECT r.uuid AS "uuid", r.record_data->>'org' AS "org", r.record_data->>'component' AS "component",
				r.record_data->>'version' AS "version", r.record_data->>'lifecycle' AS "lifecycle",
				r.created_date AS "createdDate", r.record_data->>'branch' AS "branch",
				r.record_data->>'lineOrder' AS "lineOrder"
				FROM rearm.releases r
				WHERE r.uuid = ANY(CAST(string_to_array(:uuids, ',') AS uuid[]))
			""";

	/**
	 * For each named branch, each component found on it and each named lifecycle, the newest release (TPF-352, design 3.5 and 3.6): a release
	 * with a line order before one without, the higher line order first (plain character order), then the later
	 * creation date, then the uuid. At most one row per branch, component and lifecycle; read through an index on the branch
	 * key. The lists are one comma-separated text each, bound like those of {@link #FIND_RELEASE_MARKS}.
	 */
	protected static final String FIND_NEWEST_RELEASE_MARKS_PER_BRANCH_AND_LIFECYCLE = """
			SELECT DISTINCT ON (r.record_data->>'branch', r.record_data->>'component', r.record_data->>'lifecycle')
					r.uuid AS "uuid", r.record_data->>'org' AS "org", r.record_data->>'component' AS "component",
					r.record_data->>'version' AS "version", r.record_data->>'lifecycle' AS "lifecycle",
					r.created_date AS "createdDate", r.record_data->>'branch' AS "branch",
					r.record_data->>'lineOrder' AS "lineOrder"
				FROM rearm.releases r
				WHERE r.record_data->>'branch' = ANY(string_to_array(:branches, ','))
					AND r.record_data->>'lifecycle' = ANY(string_to_array(:lifecycles, ','))
					AND r.record_data->>'org' = :org
				ORDER BY r.record_data->>'branch', r.record_data->>'component', r.record_data->>'lifecycle',
					((r.record_data->>'lineOrder') COLLATE "C") DESC NULLS LAST, r.created_date DESC, r.uuid
			""";

	/**
	 * The marks of a component's releases, every branch and lifecycle, newest first, up to {@code limit}: what the
	 * scope of a range link is tested over (TPF-306, design 3.7 step 4; {@code releases_component_version}).
	 */
	protected static final String FIND_RELEASE_MARKS_OF_COMPONENT = """
			SELECT r.uuid AS "uuid", r.record_data->>'org' AS "org", r.record_data->>'component' AS "component",
				r.record_data->>'version' AS "version", r.record_data->>'lifecycle' AS "lifecycle",
				r.created_date AS "createdDate"
				FROM rearm.releases r
				WHERE r.record_data->>'component' = :component
				ORDER BY r.created_date DESC, r.uuid LIMIT :limit
			""";

	/*
	 * SAFETY_CONTEXT proposals and records (V108). Every query filters by org first; identity
	 * predicates repeat the partial unique index expressions verbatim (null scopeUuid and refs are
	 * bound as '').
	 */
	private static final String SAFETY_CONTEXT_IDENTITY = """
			record_data->>'org' = :org
			AND record_data->>'scope' = :scope
			AND COALESCE(record_data->>'scopeUuid', '') = :scopeUuid
			AND record_data->>'componentPurl' = :componentPurl
			AND record_data->>'schemeKey' = :schemeKey
			AND COALESCE(record_data->>'blueprintRefId', '') = :blueprintRefId
			AND COALESCE(record_data->>'assetRefId', '') = :assetRefId
			""";

	protected static final String SAFETY_CONTEXT_LOCK_COARSE_KEY = """
			SELECT 1 FROM (SELECT pg_advisory_xact_lock(:lockNamespace, hashtext(:key))) AS locked
			""";

	protected static final String FIND_SAFETY_CONTEXT_PROPOSAL_PENDING_AT_IDENTITY =
			"SELECT * FROM rearm.safety_context_proposals WHERE " + SAFETY_CONTEXT_IDENTITY + """
			AND record_data->>'lineageKey' = :lineageKey
			AND record_data->>'status' = 'PENDING'
			""";

	protected static final String FIND_SAFETY_CONTEXT_PROPOSALS_PENDING_AT_IDENTITY =
			"SELECT * FROM rearm.safety_context_proposals WHERE " + SAFETY_CONTEXT_IDENTITY + """
			AND record_data->>'status' = 'PENDING'
			""";

	protected static final String EXISTS_SAFETY_CONTEXT_PROPOSAL_UNDECIDED_OR_REJECTED_WITH_HASH =
			"SELECT count(*) > 0 FROM rearm.safety_context_proposals WHERE " + SAFETY_CONTEXT_IDENTITY + """
			AND record_data->>'lineageKey' = :lineageKey
			AND record_data->>'sourceAssertionHash' = :sourceAssertionHash
			AND (record_data->>'status' = 'PENDING'
				OR (record_data->>'status' = 'REJECTED' AND COALESCE(record_data->>'rejectKind', '') <> :undoneKind))
			""";

	/** The rejected-level hold key's reads (SAFE-68): org first, then the purl; scheme and level are compared in Java. */
	private static final String SAFETY_CONTEXT_HOLD_KEY = """
			record_data->>'org' = :org
			AND record_data->>'componentPurl' = :componentPurl
			""";

	/** The level columns both hold reads select, aliased for {@code SafetyContextLevelDecisionRow}. */
	private static final String SAFETY_CONTEXT_HOLD_LEVEL_COLUMNS = """
			record_data->>'schemeKey' AS "schemeKey", record_data->>'levelRaw' AS "levelRaw",
			record_data->>'levelNormalized' AS "levelNormalized", record_data->>'levelRank' AS "levelRank",
			record_data->>'scope' AS "scope", record_data->>'scopeUuid' AS "scopeUuid",
			""";

	/**
	 * REJECTED proposals of one (org, purl) other than the undo of an upload, with what the hold
	 * reads of each (SAFE-68): the level, the place, {@code actedAt}, the upload release, the reject
	 * kind and whether an actor is set.
	 */
	protected static final String FIND_SAFETY_CONTEXT_PROPOSAL_REJECTIONS_FOR_HOLD_KEY = "SELECT "
			+ SAFETY_CONTEXT_HOLD_LEVEL_COLUMNS + """
			record_data->>'actedAt' AS "decidedAt", record_data->>'releaseUuid' AS "releaseUuid",
			record_data->>'rejectKind' AS "rejectKind", (record_data->>'actedBy') IS NOT NULL AS "hasActor"
			FROM rearm.safety_context_proposals WHERE\s""" + SAFETY_CONTEXT_HOLD_KEY + """
			AND record_data->>'status' = 'REJECTED'
			AND COALESCE(record_data->>'rejectKind', '') <> :undoneKind
			""";

	/**
	 * Records of one (org, purl) accepted by a reviewer ({@code acceptedVia} {@code :manual}), ACTIVE
	 * or SUPERSEDED, with the level, the place and {@code acceptedAt} (SAFE-68).
	 */
	protected static final String FIND_SAFETY_CONTEXT_RECORD_MANUAL_ACCEPTANCES_FOR_HOLD_KEY = "SELECT "
			+ SAFETY_CONTEXT_HOLD_LEVEL_COLUMNS + """
			record_data->>'acceptedAt' AS "decidedAt"
			FROM rearm.safety_context_records WHERE\s""" + SAFETY_CONTEXT_HOLD_KEY + """
			AND record_data->>'acceptedVia' = :manual
			""";

	/**
	 * REJECTED proposals of one org whose package base is one of {@code :bases} (a jsonb array of
	 * strings), other than the undo of an upload, with the level, the place, {@code actedAt}, the
	 * upload release, the reject kind, whether an actor is set and the purl (SAFE-72: the hint of a
	 * rejection on another version). Reads the (org, status) range of
	 * {@code safety_context_proposals_org_status_idx}; the package base filters those rows.
	 */
	protected static final String FIND_SAFETY_CONTEXT_PROPOSAL_REJECTIONS_FOR_PACKAGE_BASES = "SELECT "
			+ SAFETY_CONTEXT_HOLD_LEVEL_COLUMNS + """
			record_data->>'actedAt' AS "decidedAt", record_data->>'releaseUuid' AS "releaseUuid",
			record_data->>'rejectKind' AS "rejectKind", (record_data->>'actedBy') IS NOT NULL AS "hasActor",
			record_data->>'componentPurl' AS "componentPurl"
			FROM rearm.safety_context_proposals r
			WHERE record_data->>'org' = :org
			AND record_data->>'status' = 'REJECTED'
			AND COALESCE(record_data->>'rejectKind', '') <> :undoneKind
			AND\s""" + VariableQueries.SAFETY_CONTEXT_PACKAGE_BASE + """
			 IN (SELECT jsonb_array_elements_text(CAST(:bases AS jsonb)))
			""";

	/**
	 * Records of one org accepted by a reviewer ({@code acceptedVia} {@code :manual}), ACTIVE or
	 * SUPERSEDED, whose package base is one of {@code :bases} (a jsonb array of strings), with the
	 * level, the place, {@code acceptedAt} and the purl (SAFE-72: whether a rejection on another
	 * version still holds there).
	 */
	protected static final String FIND_SAFETY_CONTEXT_RECORD_MANUAL_ACCEPTANCES_FOR_PACKAGE_BASES = "SELECT "
			+ SAFETY_CONTEXT_HOLD_LEVEL_COLUMNS + """
			record_data->>'acceptedAt' AS "decidedAt", record_data->>'componentPurl' AS "componentPurl"
			FROM rearm.safety_context_records r
			WHERE record_data->>'org' = :org
			AND record_data->>'acceptedVia' = :manual
			AND\s""" + VariableQueries.SAFETY_CONTEXT_PACKAGE_BASE + """
			 IN (SELECT jsonb_array_elements_text(CAST(:bases AS jsonb)))
			""";

	protected static final String COUNT_SAFETY_CONTEXT_PROPOSALS_PENDING_BY_ORG_AND_RELEASE = """
			SELECT count(*) FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
				AND record_data->>'status' = 'PENDING'
			""";

	/**
	 * The distinct component purls of the PENDING proposals uploaded on any of {@code :releases} (comma-joined
	 * uuids, at most the view cap), on the org/release index (SAFE-70 d5).
	 */
	protected static final String FIND_SAFETY_CONTEXT_PROPOSAL_PENDING_PURLS_BY_ORG_AND_RELEASES = """
			SELECT DISTINCT record_data->>'componentPurl' FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org
				AND record_data->>'releaseUuid' = ANY(string_to_array(:releases, ','))
				AND record_data->>'status' = :pending
			""";

	/** Pending counts of one release for its summary (SAFE-8 REQ-810), on the org/release index. */
	protected static final String COUNT_SAFETY_CONTEXT_PROPOSALS_PENDING_SUMMARY_BY_ORG_AND_RELEASE = """
			SELECT count(*) AS pending,
				count(*) FILTER (WHERE record_data->>'levelChange' = :downgrade) AS "pendingDowngrade",
				count(*) FILTER (WHERE record_data->>'levelChange' = :uncomparable) AS "pendingUncomparable",
				count(*) FILTER (WHERE record_data->>'matchStatus' = :sbomPending) AS "pendingAwaitingSbom"
			FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
				AND record_data->>'status' = 'PENDING'
			""";

	/** The PENDING proposals of one uploaded document version, org first (SAFE-8 REQ-804, REQ-822). */
	protected static final String FIND_SAFETY_CONTEXT_PROPOSALS_PENDING_BY_DOCUMENT = """
			SELECT * FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'sourceArtifact' = :artifact
				AND record_data->>'sourceDocumentHash' = :hash
				AND record_data->>'status' = 'PENDING'
				ORDER BY uuid LIMIT :limit
			""";

	/**
	 * SUPERSEDED proposals of one release whose supersededByProposal is one of :uuids (a jsonb array
	 * of uuid strings), for the undo's restore (SAFE-8 REQ-821).
	 */
	protected static final String FIND_SAFETY_CONTEXT_PROPOSALS_SUPERSEDED_BY = """
			SELECT * FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
				AND record_data->>'status' = 'SUPERSEDED'
				AND record_data->>'supersededByProposal' IN (SELECT jsonb_array_elements_text(CAST(:uuids AS jsonb)))
				ORDER BY uuid
			""";

	protected static final String FIND_SAFETY_CONTEXT_PROPOSALS_BY_ORG_AND_STATUS = """
			SELECT * FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org
				AND (CAST(:status AS text) IS NULL OR record_data->>'status' = CAST(:status AS text))
				ORDER BY created_date DESC LIMIT :limit OFFSET :offset
			""";

	protected static final String FIND_SAFETY_CONTEXT_PROPOSALS_BY_ORG_AND_RELEASE = """
			SELECT * FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
				ORDER BY created_date DESC LIMIT :limit OFFSET :offset
			""";

	/**
	 * The newest PENDING proposals uploaded on one release, at most :limit (SAFE-78 3.3), on the org/release
	 * index: the predicate of COUNT_SAFETY_CONTEXT_PROPOSALS_PENDING_SUMMARY_BY_ORG_AND_RELEASE.
	 */
	protected static final String FIND_SAFETY_CONTEXT_PENDING_PROPOSALS_BY_ORG_AND_RELEASE = """
			SELECT * FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
				AND record_data->>'status' = 'PENDING'
				ORDER BY created_date DESC LIMIT :limit
			""";

	protected static final String FIND_SAFETY_CONTEXT_PROPOSALS_BY_ORG_AND_ARTIFACT = """
			SELECT * FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'sourceArtifact' = :artifact
				ORDER BY created_date DESC LIMIT :limit OFFSET :offset
			""";

	protected static final String FIND_SAFETY_CONTEXT_RECORD_ACTIVE_AT_IDENTITY =
			"SELECT * FROM rearm.safety_context_records WHERE " + SAFETY_CONTEXT_IDENTITY
			+ " AND record_data->>'status' = 'ACTIVE'";

	protected static final String FIND_SAFETY_CONTEXT_RECORDS_ACTIVE_AT_COARSE_KEY = """
			SELECT * FROM rearm.safety_context_records
				WHERE record_data->>'org' = :org AND record_data->>'scope' = :scope
				AND COALESCE(record_data->>'scopeUuid', '') = :scopeUuid
				AND record_data->>'componentPurl' = :componentPurl AND record_data->>'schemeKey' = :schemeKey
				AND record_data->>'status' = 'ACTIVE'
			""";

	/**
	 * Records whose scope target covers a release (the release itself, its branch, its component
	 * or the org: the targets a Finding Analysis resolves through) for packages in the release's
	 * inventory. {@code :purls} is one newline-joined string, so a large inventory is one bind
	 * value. Capped; the caller keeps the most specific record per identity.
	 */
	protected static final String FIND_SAFETY_CONTEXT_RECORDS_AT_RELEASE_TARGETS = """
			SELECT * FROM rearm.safety_context_records
				WHERE record_data->>'org' = :org
				AND ((record_data->>'scope' = 'RELEASE' AND record_data->>'scopeUuid' = :release)
					OR (record_data->>'scope' = 'BRANCH' AND record_data->>'scopeUuid' = :branch)
					OR (record_data->>'scope' = 'COMPONENT' AND record_data->>'scopeUuid' = :component)
					OR (record_data->>'scope' = 'ORG' AND record_data->>'scopeUuid' = :org))
				AND record_data->>'componentPurl' = ANY(string_to_array(:purls, chr(10)))
				AND (:includeSuperseded OR record_data->>'status' = 'ACTIVE')
				ORDER BY created_date DESC, uuid LIMIT :cap
			""";

	/*
	 * SAFE-2 package-line reads (V108). The gate's four head reads (EXACT, FAMILY_HEAD,
	 * CHAIN_HEADS, CARRY_HEADS) keep one row per group with DISTINCT ON in the "Latest" order and
	 * have no LIMIT by design: a read returns at most 13 rows per candidate whatever the org holds,
	 * so no comparison is made from a truncated set (F-5). Line and level keys are bound as one
	 * jsonb array, never concatenated into SQL. The package-base expression is V108's index
	 * expression verbatim and equals SafetyContextData.packageBase.
	 */
	static final String SAFETY_CONTEXT_PACKAGE_BASE =
			"regexp_replace(split_part(split_part(r.record_data->>'componentPurl', '#', 1), '?', 1), '@.*$', '')";

	/** The release's chain targets for row alias r ('' never matches a scopeUuid). */
	private static final String SAFETY_CONTEXT_R_AT_CHAIN = """
			((r.record_data->>'scope' = 'RELEASE' AND r.record_data->>'scopeUuid' = :release)
				OR (r.record_data->>'scope' = 'BRANCH' AND r.record_data->>'scopeUuid' = :branch)
				OR (r.record_data->>'scope' = 'COMPONENT' AND r.record_data->>'scopeUuid' = :component)
				OR (r.record_data->>'scope' = 'ORG' AND r.record_data->>'scopeUuid' = :org))
			""";

	/**
	 * "Latest" first: acceptedAt (stored as an ISO-8601 UTC string with 0, 3, 6 or 9 fraction
	 * digits) compared as seconds then the fraction right-padded to nanoseconds, so the order is
	 * Instant's exactly; missing last; then ranked before unranked, higher rank, smaller uuid.
	 */
	private static final String SAFETY_CONTEXT_LATEST_ORDER = """
			(left(r.record_data->>'acceptedAt', 19)
				|| rpad(COALESCE(substring(r.record_data->>'acceptedAt' from '[.]([0-9]+)Z$'), ''), 9, '0'))
				COLLATE "C" DESC NULLS LAST,
			(r.record_data->>'levelRank') IS NULL, (r.record_data->>'levelRank')::int DESC, r.uuid::text COLLATE "C"
			""";

	/** Joins rows to the bound line keys (package base, scheme, blueprint, asset). */
	private static final String SAFETY_CONTEXT_JOIN_LINE_KEYS = """
			FROM rearm.safety_context_records r
			JOIN jsonb_to_recordset(CAST(:lineKeys AS jsonb)) AS k(base text, scheme text, bp text, asset text)
				ON\s""" + SAFETY_CONTEXT_PACKAGE_BASE + """
			 = k.base
				AND r.record_data->>'schemeKey' = k.scheme
				AND COALESCE(r.record_data->>'blueprintRefId', '') = k.bp
				AND COALESCE(r.record_data->>'assetRefId', '') = k.asset
			WHERE r.record_data->>'org' = :org AND r.record_data->>'status' = 'ACTIVE'
			""";

	private static final String SAFETY_CONTEXT_SPECIFICITY_R =
			"CASE r.record_data->>'scope' WHEN 'RELEASE' THEN 4 WHEN 'BRANCH' THEN 3 WHEN 'COMPONENT' THEN 2 ELSE 1 END";

	/*
	 * "Shown for its own version" (CARRY_HEADS): no more specific ACTIVE chain row has the row's
	 * level key (purl, scheme, blueprint, asset). Computed as a window over the rows the read
	 * already selected (a row with the same purl has the same package base, so every row that could
	 * hide it is in the set), not as a correlated NOT EXISTS: with no or stale statistics the
	 * planner turned that into a nested-loop anti join over the line index, 36-140 s at 5001-10000
	 * rows of one scheme (SAFE-2 round 3). A NULL schemeKey or purl never matched the NOT EXISTS,
	 * so such a row is never hidden here either.
	 */
	private static final String SAFETY_CONTEXT_TOP_SPECIFICITY_R = "max(" + SAFETY_CONTEXT_SPECIFICITY_R + """
			) OVER (PARTITION BY r.record_data->>'componentPurl', r.record_data->>'schemeKey',
				COALESCE(r.record_data->>'blueprintRefId', ''), COALESCE(r.record_data->>'assetRefId', ''))
			""";

	private static final String SAFETY_CONTEXT_S_SHOWN_FOR_VERSION =
			"(s.spec = s.top_spec OR s.lk_purl IS NULL OR s.lk_scheme_raw IS NULL)\n";

	/** EXACT: rows at the chain targets with a bound level key; one per (level key, scope). */
	protected static final String FIND_SAFETY_CONTEXT_EXACT_AT_RELEASE_TARGETS_BY_LEVEL_KEYS = """
			SELECT DISTINCT ON (k.purl, k.scheme, k.bp, k.asset, r.record_data->>'scope') r.*
			FROM rearm.safety_context_records r
			JOIN jsonb_to_recordset(CAST(:levelKeys AS jsonb)) AS k(purl text, scheme text, bp text, asset text)
				ON r.record_data->>'componentPurl' = k.purl
				AND r.record_data->>'schemeKey' = k.scheme
				AND COALESCE(r.record_data->>'blueprintRefId', '') = k.bp
				AND COALESCE(r.record_data->>'assetRefId', '') = k.asset
			WHERE r.record_data->>'org' = :org AND r.record_data->>'status' = 'ACTIVE'
			AND\s""" + SAFETY_CONTEXT_R_AT_CHAIN + """
			ORDER BY k.purl, k.scheme, k.bp, k.asset, r.record_data->>'scope',
			""" + SAFETY_CONTEXT_LATEST_ORDER;

	/**
	 * FAMILY_HEAD: the latest row of each bound line in the component's family (ORG-scope rows,
	 * rows uploaded on a release of the component, legacy COMPONENT rows of it) or at the chain
	 * targets; the whole org with :orgWide. One per line key.
	 */
	protected static final String FIND_SAFETY_CONTEXT_FAMILY_HEADS_BY_LINE_KEYS =
			"SELECT DISTINCT ON (k.base, k.scheme, k.bp, k.asset) r.*\n" + SAFETY_CONTEXT_JOIN_LINE_KEYS + """
			AND (:orgWide
				OR r.record_data->>'scope' = 'ORG'
				OR r.record_data->>'releaseComponent' = :component
				OR (r.record_data->>'releaseComponent' IS NULL AND r.record_data->>'scope' = 'COMPONENT'
					AND r.record_data->>'scopeUuid' = :component)
				OR\s""" + SAFETY_CONTEXT_R_AT_CHAIN + """
			)
			ORDER BY k.base, k.scheme, k.bp, k.asset,
			""" + SAFETY_CONTEXT_LATEST_ORDER;

	/** CHAIN_HEADS: the latest row of each bound line at each chain target; one per (line key, scope). */
	protected static final String FIND_SAFETY_CONTEXT_CHAIN_HEADS_BY_LINE_KEYS =
			"SELECT DISTINCT ON (k.base, k.scheme, k.bp, k.asset, r.record_data->>'scope') r.*\n"
			+ SAFETY_CONTEXT_JOIN_LINE_KEYS + "AND " + SAFETY_CONTEXT_R_AT_CHAIN + """
			ORDER BY k.base, k.scheme, k.bp, k.asset, r.record_data->>'scope',
			""" + SAFETY_CONTEXT_LATEST_ORDER;

	/** CARRY_HEADS: as CHAIN_HEADS over the rows shown for their own version. */
	protected static final String FIND_SAFETY_CONTEXT_CARRY_HEADS_BY_LINE_KEYS = """
			SELECT DISTINCT ON (s.k_base, s.k_scheme, s.k_bp, s.k_asset, r.record_data->>'scope') r.*
			FROM (
				SELECT r.uuid, k.base AS k_base, k.scheme AS k_scheme, k.bp AS k_bp, k.asset AS k_asset,
					r.record_data->>'componentPurl' AS lk_purl, r.record_data->>'schemeKey' AS lk_scheme_raw,
					""" + SAFETY_CONTEXT_SPECIFICITY_R + " AS spec,\n" + SAFETY_CONTEXT_TOP_SPECIFICITY_R + " AS top_spec\n"
			+ SAFETY_CONTEXT_JOIN_LINE_KEYS + "AND " + SAFETY_CONTEXT_R_AT_CHAIN + """
			) s
			JOIN rearm.safety_context_records r ON r.uuid = s.uuid
			WHERE\s""" + SAFETY_CONTEXT_S_SHOWN_FOR_VERSION + """
			ORDER BY s.k_base, s.k_scheme, s.k_bp, s.k_asset, r.record_data->>'scope',
			""" + SAFETY_CONTEXT_LATEST_ORDER;

	/**
	 * The release view's carry heads (REQ-215): CARRY_HEADS keyed by the inventory's package bases
	 * ({@code :bases}, newline-joined), keeping whole line keys only: the first {@code :lineCap}
	 * line keys in line-key order, at most 4 rows each.
	 */
	protected static final String FIND_SAFETY_CONTEXT_CARRY_HEADS_BY_PACKAGE_BASES = """
			SELECT r.* FROM rearm.safety_context_records r WHERE r.uuid IN (
				SELECT h.uuid FROM (
					SELECT heads.uuid, dense_rank() OVER (ORDER BY heads.lk_base COLLATE "C", heads.lk_scheme COLLATE "C",
						heads.lk_bp COLLATE "C", heads.lk_asset COLLATE "C") AS line_rank
					FROM (
						SELECT DISTINCT ON (lk_base, lk_scheme, lk_bp, lk_asset, lk_scope) uuid, lk_base, lk_scheme, lk_bp, lk_asset
						FROM (
							SELECT r.uuid, """ + SAFETY_CONTEXT_PACKAGE_BASE + """
			 AS lk_base,
								r.record_data->>'schemeKey' AS lk_scheme,
								COALESCE(r.record_data->>'blueprintRefId', '') AS lk_bp,
								COALESCE(r.record_data->>'assetRefId', '') AS lk_asset,
								r.record_data->>'scope' AS lk_scope,
								r.record_data->>'componentPurl' AS lk_purl,
								r.record_data->>'schemeKey' AS lk_scheme_raw,
								r.record_data AS rd,
								""" + SAFETY_CONTEXT_SPECIFICITY_R + " AS spec,\n" + SAFETY_CONTEXT_TOP_SPECIFICITY_R + """
			 AS top_spec
							FROM rearm.safety_context_records r
							WHERE r.record_data->>'org' = :org AND r.record_data->>'status' = 'ACTIVE'
							AND\s""" + SAFETY_CONTEXT_PACKAGE_BASE + """
			 = ANY(string_to_array(:bases, chr(10)))
							AND\s""" + SAFETY_CONTEXT_R_AT_CHAIN + """
						) s
						WHERE\s""" + SAFETY_CONTEXT_S_SHOWN_FOR_VERSION + """
						ORDER BY lk_base, lk_scheme, lk_bp, lk_asset, lk_scope,
						(left(s.rd->>'acceptedAt', 19)
							|| rpad(COALESCE(substring(s.rd->>'acceptedAt' from '[.]([0-9]+)Z$'), ''), 9, '0'))
							COLLATE "C" DESC NULLS LAST,
						(s.rd->>'levelRank') IS NULL, (s.rd->>'levelRank')::int DESC, s.uuid::text COLLATE "C"
					) heads
				) h WHERE h.line_rank <= :lineCap)
			""";

	protected static final String FIND_SAFETY_CONTEXT_RECORDS_BY_ORG_AND_SCOPE_TARGET = """
			SELECT * FROM rearm.safety_context_records
				WHERE record_data->>'org' = :org AND record_data->>'scope' = :scope
				AND record_data->>'scopeUuid' = :scopeUuid
				AND (:includeSuperseded OR record_data->>'status' = 'ACTIVE')
				ORDER BY created_date DESC LIMIT :limit OFFSET :offset
			""";

	/*
	 * SAFE-3 safety recheck after an SBOM reconcile (architecture 3.7). Every read binds the org
	 * first, except the sweep's, which returns (org, release) pairs for org-bound reads. The
	 * per-release reads use V108's org-release indexes; the sweep its SBOM_PENDING index. No decision read has
	 * a LIMIT: flag pages are keyset pages looped to exhaustion; the sweep's LIMIT only batches.
	 */

	/**
	 * The rematch units of a release: SBOM_PENDING rows, and UNMATCHED rows carrying INVENTORY_NOT_ANALYSABLE
	 * without NOT_IN_RELEASE_INVENTORY (SAFE-36); one per (source artifact, document hash), earliest row first.
	 */
	protected static final String FIND_SAFETY_CONTEXT_SBOM_PENDING_UNITS = """
			SELECT COALESCE(record_data->>'sourceArtifact', '') AS artifact,
				COALESCE(record_data->>'sourceDocumentHash', '') AS documentHash
			FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
				AND record_data->>'status' = 'PENDING'
				AND (record_data->>'matchStatus' = 'SBOM_PENDING'
					OR (record_data->>'matchStatus' = 'UNMATCHED'
						AND record_data->'notes' @> CAST('["INVENTORY_NOT_ANALYSABLE"]' AS jsonb)
						AND NOT record_data->'notes' @> CAST('["NOT_IN_RELEASE_INVENTORY"]' AS jsonb)))
				GROUP BY 1, 2
				ORDER BY min(created_date), 1, 2
			""";

	/**
	 * One unit's rows as lock refs (uuid, purl, scheme); '' stands for a missing artifact or hash. The rows are
	 * those of {@link #FIND_SAFETY_CONTEXT_SBOM_PENDING_UNITS} (SAFE-36).
	 */
	protected static final String FIND_SAFETY_CONTEXT_PROPOSAL_REFS_BY_ARTIFACT_SBOM_PENDING = """
			SELECT uuid AS uuid, record_data->>'componentPurl' AS componentPurl,
				record_data->>'schemeKey' AS schemeKey
			FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
				AND record_data->>'status' = 'PENDING'
				AND (record_data->>'matchStatus' = 'SBOM_PENDING'
					OR (record_data->>'matchStatus' = 'UNMATCHED'
						AND record_data->'notes' @> CAST('["INVENTORY_NOT_ANALYSABLE"]' AS jsonb)
						AND NOT record_data->'notes' @> CAST('["NOT_IN_RELEASE_INVENTORY"]' AS jsonb)))
				AND COALESCE(record_data->>'sourceArtifact', '') = :artifact
				AND COALESCE(record_data->>'sourceDocumentHash', '') = :documentHash
				ORDER BY created_date, uuid
			""";

	/**
	 * A flag page of pending proposals: MATCHED or UNMATCHED, or carrying NOT_IN_RELEASE_INVENTORY or
	 * INVENTORY_NOT_ANALYSABLE; keyset by uuid.
	 */
	protected static final String FIND_SAFETY_CONTEXT_PROPOSAL_REFS_FOR_FLAGS = """
			SELECT uuid AS uuid, record_data->>'componentPurl' AS componentPurl,
				record_data->>'schemeKey' AS schemeKey
			FROM rearm.safety_context_proposals
				WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
				AND record_data->>'status' = 'PENDING'
				AND (record_data->>'matchStatus' IN ('MATCHED', 'UNMATCHED')
					OR record_data->'notes' @> CAST('["NOT_IN_RELEASE_INVENTORY"]' AS jsonb)
					OR record_data->'notes' @> CAST('["INVENTORY_NOT_ANALYSABLE"]' AS jsonb))
				AND uuid > CAST(:after AS uuid)
				ORDER BY uuid LIMIT :limit
			""";

	/** A flag page of ACTIVE records uploaded on the release; keyset by uuid. */
	protected static final String FIND_SAFETY_CONTEXT_RECORD_REFS_BY_RELEASE = """
			SELECT uuid AS uuid, record_data->>'componentPurl' AS componentPurl,
				record_data->>'schemeKey' AS schemeKey
			FROM rearm.safety_context_records
				WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
				AND record_data->>'status' = 'ACTIVE'
				AND uuid > CAST(:after AS uuid)
				ORDER BY uuid LIMIT :limit
			""";

	/**
	 * The sweep (REQ-312): (org, release) pairs with a PENDING SBOM_PENDING proposal older than two
	 * minutes, after the cursor, by release uuid (V108).
	 */
	protected static final String FIND_RELEASES_WITH_SBOM_PENDING = """
			SELECT record_data->>'org' AS org, record_data->>'releaseUuid' AS releaseUuid
			FROM rearm.safety_context_proposals
				WHERE record_data->>'status' = 'PENDING' AND record_data->>'matchStatus' = 'SBOM_PENDING'
				AND record_data->>'releaseUuid' > :cursor
				AND record_data->>'org' IS NOT NULL
				AND created_date < now() - interval '2 minutes'
				GROUP BY record_data->>'releaseUuid', record_data->>'org'
				ORDER BY record_data->>'releaseUuid', record_data->>'org'
				LIMIT :limit
			""";

	protected static final String EXISTS_SAFETY_CONTEXT_ROWS_FOR_ORG = """
			SELECT EXISTS (SELECT 1 FROM rearm.safety_context_proposals WHERE record_data->>'org' = :org)
				OR EXISTS (SELECT 1 FROM rearm.safety_context_records WHERE record_data->>'org' = :org)
			""";

	/** Whether the release has a PENDING proposal (any match status) or an ACTIVE record uploaded on it. */
	protected static final String EXISTS_SAFETY_CONTEXT_ROWS_FOR_RELEASE = """
			SELECT EXISTS (SELECT 1 FROM rearm.safety_context_proposals
					WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
					AND record_data->>'status' = 'PENDING')
				OR EXISTS (SELECT 1 FROM rearm.safety_context_records
					WHERE record_data->>'org' = :org AND record_data->>'releaseUuid' = :release
					AND record_data->>'status' = 'ACTIVE')
			""";

	/** REQ-318: the in-place inventory stamp of an ACTIVE record. */
	protected static final String STAMP_SAFETY_CONTEXT_RECORD_UPLOAD_RELEASE_INVENTORY = """
			UPDATE rearm.safety_context_records
				SET record_data = jsonb_set(record_data, '{uploadReleaseInventory}', to_jsonb(CAST(:value AS text)))
				WHERE uuid = :uuid AND record_data->>'status' = 'ACTIVE'
			""";
	// End of SAFE-3 safety recheck
}
