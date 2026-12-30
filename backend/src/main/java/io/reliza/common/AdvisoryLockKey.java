/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.common;

public enum AdvisoryLockKey {
	REJECT_PENDING_RELEASE(1),
	RESOLVE_DEPENDENCY_TRACK_STATUS(7),
	COMPUTE_ANALYTICS_METRICS(8),
	CLEANUP_DEPENDENCY_TRACK_PROJECTS(17),
	WEBHOOK_DELIVERY_PRUNE(18),
	PURGE_OLD_API_KEY_ACCESS(19),
	AUTOCLOSE_IDLE_AGENT_SESSIONS(20),
	SYNC_DEPENDENCY_TRACK_DATA(9),
	DRAIN_NOTIFICATION_OUTBOX(21),
	DRAIN_NOTIFICATION_DELIVERIES(22),
	FLUSH_EMAIL_DIGESTS(23),
	PURGE_NOTIFICATION_ROWS(24),
	SYNC_KEV_CATALOG(25),
	REFRESH_TODAY_ANALYTICS(28),
	BACKFILL_FINDING_CHANGE_V3(30),
	SWEEP_INSTANCE_DEPLOYMENT_FAILURES(31),
	ENRICHMENT_PULL(32),
	FLUSH_INSTANCE_DEPLOYMENT_COALESCE(33),
	PURGE_CLI_SESSIONS(34),
	AGENT_TASK_DELIVERY(35),
	/** 39 and 45 since main merged in: main took 36-38, 43 and 44 meanwhile. */
	AGENT_TASK_QUEUE_AGE(39),
	AGENT_BOARD_EVENT_RETENTION(45),
	/**
	 * Namespace of the per-organization transaction lock over the task-key prefix registry
	 * (board-documents.md D9), taken with the two-key form whose second key is the org; not a
	 * scheduler lock.
	 */
	AGENT_TASK_PREFIXES(40),
	/** The model catalogue's daily re-resolve and fold by canonical id (task RD2-26). */
	MODEL_CATALOGUE_DEDUP(41),
	/** The staleness sweep over boards that set any staleness threshold (task RD3-4). */
	AGENT_BOARD_STALENESS(42),
	RECOMPUTE_VULNERABILITY_RECORDS(36),
	REDETECT_DTRACK_VERSIONS(43),
	/**
	 * Namespace of the per-record transaction lock on vulnerability_records
	 * (VulnerabilityRecordRepository.lockRecord), taken with the two-key form
	 * whose second key is the record; unlike the others it is not a
	 * scheduler lock.
	 */
	VULNERABILITY_RECORD_WRITE(37),
	LATEST_VERSION_REFRESH(38),
	/**
	 * Namespace of the per-component transaction lock that serializes version assignment on one
	 * component (VersionAssignmentRepository.lockVersionAssignmentOfComponent), two-key form like
	 * VULNERABILITY_RECORD_WRITE; not a scheduler lock.
	 */
	VERSION_ASSIGNMENT(44),
	/**
	 * Namespace of the per-org session lock around one org's synthetic
	 * Dependency-Track cycle (SyntheticOrgLock), taken with the two-key form
	 * whose second key is the org; not a scheduler lock.
	 */
	SYNTHETIC_ORG_CYCLE(46),
	/**
	 * Namespace of the per-object transaction lock around the one-time mint of a TEA-facing id
	 * (OrganizationService.ensureTeaUuid, ComponentService.ensureTeaUuid; task TEA-2), taken with
	 * the two-key form whose second key is the organization or component; not a scheduler lock.
	 * ArtifactService.ensureTeaUuid takes it too, with the artifact as the second key (task TEA-5).
	 */
	TEA_ID_MINT(47),
	/**
	 * Namespace of the per-release session-level lease held across a whole TEA publish or hide
	 * (TeaPublishLock; task TEA-5), taken with the two-key form whose second key is the release, on
	 * a dedicated pooled connection; not a scheduler lock. No transaction-level lock on this key
	 * exists: a transaction asking for the key the lease holds on another connection would wait for
	 * itself.
	 */
	TEA_PUBLISH(48),
	/**
	 * The per-minute drain of the TEA act queue (SaasSchedulingService.drainTeaActs; task TEA-7).
	 * Its own scheduler lock, not the Dependency-Track tick's: that tick runs minutes of SBOM work
	 * and a queued publish must not wait behind it.
	 */
	TEA_ACT_DRAIN(49),
	/**
	 * The per-minute drain of the draft Rebuild queue (SaasSchedulingService.drainDraftBuilds; task
	 * FDAW-30 3.5). Its own scheduler lock, as the TEA act drain's: a requested build must not wait
	 * behind another tick's work.
	 */
	DRAFT_BUILD_DRAIN(50),
	/**
	 * Namespace of the per-organization transaction lock around a Rebuild request's cap check and write
	 * (SubmissionService.rebuildDraft; task FDAW-30 3.3), taken with the two-key form whose second key is
	 * the organization, so two requests of one organization count and write one after the other; not a
	 * scheduler lock.
	 */
	DRAFT_BUILD_ORG_CAP(51),
	/**
	 * Namespace of the per-key transaction lock of every overlay write and vendored component create
	 * (SbomComponentOverlayService, SbomComponentService.ensureVendoredComponent; task FDAW-15 3.3),
	 * taken with the two-key form whose second key is the hash of the org and the canonical purl; not a
	 * scheduler lock.
	 */
	SBOM_COMPONENT_KEY_WRITE(52),
	/**
	 * The one instance-wide transaction lock over license seats (TPF-167, TPF-165 D4), taken with the
	 * two-key form whose second key is hashtext('license-seats') through UserRepository.lockLicenseSeats.
	 * Always the FIRST lock of a granting transaction, before any row lock; not a scheduler lock.
	 * 53, not the 50 the design named: 50 and 51 are claimed by FDAW-30 and 52 by FDAW-15/50 on their
	 * own branches.
	 */
	LICENSE_SEATS(53),
	/**
	 * The per-minute drain of pending overlay rules (SchedulingService.drainOverlayRules; task FDAW-20 3.5).
	 * Its own scheduler lock: one replica drains at a time. 53 is LICENSE_SEATS on main;
	 * 50 and 51 are FDAW-30's.
	 */
	OVERLAY_RULE_DRAIN(54),
	/**
	 * Namespace of the per-organization transaction lock of the upstream follow limits (TPF-182 design 3.13:
	 * pending and hourly preparations, follows, manual runs, and the claim of a run), taken with the two-key
	 * form whose second key is hashtext of the organization; not a scheduler lock. The first statement of its
	 * transaction. 55, the next number free on main and on every branch: 50 to 52 and 54 are claimed on the
	 * FDA board's branch.
	 */
	UPSTREAM_ORG_LIMITS(55),
	/**
	 * The minute tick of the upstream ingestion engine (TPF-182 design 3.7): hands over what may start and deletes
	 * expired preparations; a scheduler lock. 56, the next number free on main and on every branch.
	 */
	UPSTREAM_RUN_DRAIN(56),
	/**
	 * The drain of the package registry hash lookups (FDAW-168 3.5, built as FDAW-207): taken on the
	 * {@code registry-hashes-} executor thread by {@code SchedulingService}, so one drain runs per installation;
	 * a scheduler lock. 59: main uses 60 and 61 (SAFE), and 59 is free on main and on every branch. Placed here, not
	 * after 58, so the enum's end stays as other branches append to it.
	 */
	REGISTRY_HASH_FETCH(59),
	/** FDAW-12: per organisation; shared by the six commits that write an act naming a version, exclusive in the doors. */
	PACKAGE_RETENTION(57),
	/**
	 * The minute tick of the supplier VEX importer (TPF-184 design 3.2 d); a scheduler lock. 58, not the 57 the design
	 * named: 57 is claimed by PACKAGE_RETENTION on the FDA board's branch, and 58 is free on main and on every branch.
	 */
	UPSTREAM_VEX_IMPORT(58),
	/**
	 * Serialises SAFETY_CONTEXT imports and manual accepts that touch the same line lock key (org,
	 * package base, scheme), and the import's per-release pending cap key, so the ACTIVE-record
	 * upsert and the downgrade check see a stable baseline across scopes and package versions and two
	 * uploads to one release cannot both pass the pending cap. Two-key form. 60: 54 to 57 are claimed
	 * on other branches.
	 */
	SAFETY_CONTEXT(60),
	/**
	 * SBOM canonical content keys (SAFE-12): serialises every transaction that makes an
	 * artifact_canonical_map row record a content digest or stop recording it, writes or deletes a
	 * canonical's component rows, re-keys its index rows, or rebuilds a release's index over it.
	 * Two-key form, second key the folded value {@code (hashtext(org) & -16) | (hashtext(key) & 15)}
	 * (ArtifactCanonicalMapRepository.contentLockValues): one of 16 slots of the org's band, so one
	 * transaction holds at most 16 of these whatever the number of keys. Always the FIRST locks of a
	 * SAFE-12 transaction, all taken at its start in ascending lock value, before any row lock
	 * (CanonicalContentLocks); not a scheduler lock. 61: 59 is left alone in case another branch
	 * holds it.
	 */
	SBOM_CANONICAL_CONTENT(61),
	/**
	 * Auto-created components (TPF-275 3.3.1): serialises check-and-create of a component that
	 * getNewVersionProgrammatic, addReleaseProgrammatic and addReleasesProgrammatic create when
	 * their lookup finds nothing. Two-key form, second key hashtext of
	 * ComponentService.autoCreateLockKey (the organization and the name, or the organization,
	 * repository and path). Transaction-level, taken only by a call authorized to create, with a
	 * 30 second wait; on the release path held to the end of the release transaction. Not a
	 * scheduler lock. 62: 61 was the highest on every branch.
	 */
	COMPONENT_AUTO_CREATE(62),
	/**
	 * The drain of the instance metrics documents (TPF-291 3.11): computes the instances whose stale marker
	 * offers them, one node at a time; a scheduler lock. 63: 62 was the highest on every branch.
	 */
	INSTANCE_METRICS_DRAIN(63),
	/**
	 * The daily re-request of every instance that is not archived (TPF-291 3.12); a scheduler lock of its own,
	 * so a drain tick in progress does not make the day's sweep skip. 64, the next after the drain.
	 */
	INSTANCE_METRICS_REREQUEST(64),
	/**
	 * One release's SBOM reconcile pass (FDAW-448 3.3.2): the drain and a draft build's catch-up never run two
	 * passes of one release at once, since both delete and insert its index rows. Two-key form, second key
	 * hashtext of the release; session-level on a dedicated connection (ReleaseReconcileLock); not a scheduler
	 * lock. 65, the next after the instance metrics re-request.
	 */
	SBOM_RECONCILE_RELEASE(65);
	
	private int queryVal;
	
	private AdvisoryLockKey(int queryVal) {
		this.queryVal = queryVal;
	}
	
	public int getQueryVal() {
		return this.queryVal;
	}
}
