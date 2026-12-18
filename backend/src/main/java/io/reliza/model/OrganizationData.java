/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.ApprovalRole;
import io.reliza.common.CommonVariables.BranchSuffixMode;
import io.reliza.common.CommonVariables.SidPurlMode;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.Utils;
import io.reliza.model.UserPermission.PermissionType;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@JsonIgnoreProperties(ignoreUnknown = true)
public class OrganizationData extends RelizaDataParent implements RelizaObject {
	
	public static final String DEFAULT_FEATURE_SET_LABEL = "Feature Set";
	public static final int MAX_TERMINOLOGY_LENGTH = 50;
	/** Priority levels a review item index may use when the org has not set its own. */
	public static final int DEFAULT_REVIEW_ITEM_PRIORITY_LEVELS = 3;
	/** Upper bound on {@code reviewItemPriorityLevels}; the lower bound is 1. Enforced on every settings write. */
	public static final int MAX_REVIEW_ITEM_PRIORITY_LEVELS = 10;
	
	@Data
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Terminology {
		@JsonProperty
		private String featureSetLabel = DEFAULT_FEATURE_SET_LABEL;
		
		public static Terminology getDefault() {
			return new Terminology();
		}
	}

	/**
	 * UI views the dashboard and component pages can show. Mirrors the GraphQL
	 * enum DashboardView; stored by name in the org settings JSONB.
	 */
	public enum DashboardView {
		SECURITY,
		DEVOPS
	}

	public enum DeclarativePruneMode {
		LEAVE,
		ARCHIVE
	}

	@Data
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Settings {
		/**
		 * Org-wide default UI view for users with no per-browser choice.
		 * Nullable so that settings patches can distinguish "leave unchanged" (null)
		 * from "explicitly set"; treated as SECURITY when null.
		 */
		@JsonProperty
		private DashboardView defaultView;
		/**
		 * Org-wide prune mode for declarative applies: rows absent from an authoritative
		 * spec are archived (ARCHIVE) or only reported (LEAVE). Null is treated as LEAVE.
		 * Deliberately not part of any spec: the file cannot widen its own blast radius.
		 */
		@JsonProperty
		private DeclarativePruneMode declarativePrune;
		/**
		 * Guards declared once for the organization, each picking the components it applies to
		 * by name pattern -- the same shape the organization's approval-policy rules use. They
		 * accumulate with whatever a component declares for itself.
		 */
		@JsonProperty
		private List<ActionGuard> actionGuards;

		/**
		 * Whether justification is mandatory for vulnerability analysis.
		 * Nullable so that settings patches can distinguish "leave unchanged" (null) from
		 * "explicitly set". Treated as false when null.
		 */
		@JsonProperty
		private Boolean justificationMandatory;

		/**
		 * Controls whether non-base branches append a branch-derived suffix
		 * to semver, four-part, and calver versions.
		 * Nullable; null is treated as APPEND at resolution time.
		 * INHERIT is not a valid value for organization-level settings.
		 */
		@JsonProperty
		@JsonAlias("branchPrefixMode")
		private BranchSuffixMode branchSuffixMode;

		/**
		 * VEX compliance framework to enforce on vulnerability analysis create/update.
		 * Nullable; treated as {@link VexComplianceFramework#NONE} (pure CycloneDX baseline,
		 * no extra validation) when null. Layers on top of {@link #justificationMandatory},
		 * which remains independently enforced for {@code NOT_AFFECTED} regardless of framework.
		 */
		@JsonProperty
		private VexComplianceFramework vexComplianceFramework;

		/**
		 * Whether this org's exports carry its support attestations (FDA-Readiness-1 7g).
		 *
		 * <p>NULL MEANS DISABLED, per decision D3 -- support properties do not appear unless
		 * asked for. Read through {@link #getSupportInjectionOrDefault()} rather than
		 * directly, so an unset org and an explicitly-disabled one cannot diverge.
		 *
		 * <p>It governs INJECTION only. The forged-provenance strip runs on every egress
		 * whatever this says: a security control and a content choice are not the same switch.
		 */
		@JsonProperty
		private SupportInjectionSetting supportInjection;

		/**
		 * Whether a package needs a second confirmer (FDAW-1 O4): a stored null is off, read through
		 * {@link #isSubmissionSecondConfirmerOn()}.
		 */
		@JsonProperty
		private Boolean submissionSecondConfirmer;

		/**
		 * The organization level of the FDA premarket (preview) switch (FDAW-164 3.1): absent or null is off,
		 * read through {@link #isFdaPremarketSwitchedOn()}. Written only by
		 * {@code OrganizationService.setFdaPremarketOn} (org ADMIN, {@code setFdaPremarketSwitch}); a settings
		 * patch never copies it.
		 */
		@JsonProperty
		private Boolean fdaPremarketOn;

		/**
		 * The organization level of the package registry hash lookups (FDAW-168 3.7): absent is off with no skip
		 * patterns. Written only by {@code OrganizationService.setRegistryHashSettings} (org ADMIN,
		 * {@code setRegistryHashSettings}); a settings patch never copies it.
		 */
		@JsonProperty
		private RegistryHashOrgSettings registryHashes;

		/**
		 * SSO users whose groups claim matches no SSO-connected user group and who hold no pending
		 * invitation (TPF-167, TPF-165 D6). Read from the DEFAULT organization only; null is REFUSE.
		 * Read through {@link #getSsoUsersWithoutRoleOrDefault()}.
		 */
		@JsonProperty
		private SsoUsersWithoutRole ssoUsersWithoutRole;

		/** Null is treated as {@link SidPurlMode#DISABLED} at resolution time. */
		@JsonProperty
		private SidPurlMode sidPurlMode;

		/**
		 * Decoded authority segments. First is the authority (domain or registered name);
		 * subsequent are publisher/BU/product-line. Required when ENABLED_STRICT; optional
		 * under ENABLED_FLEXIBLE; must be null/empty when DISABLED.
		 */
		@JsonProperty
		private List<String> sidAuthoritySegments;

		/**
		 * How long notification rows (outbox events, deliveries and their
		 * read marks) are kept before the daily retention sweep deletes
		 * them. Nullable for the patch idiom; resolved via
		 * {@link #getNotificationRetentionDaysOrDefault()}. Bounds enforced
		 * at update time: the minimum keeps comfortably clear of the email
		 * digest's maximum parking window (P7D) plus the delivery retry
		 * curve, so the sweep can never delete a row that is still
		 * scheduled to go out.
		 */
		@JsonProperty
		private Integer notificationRetentionDays;

		/**
		 * Hours an agent session may go without a call before the idle sweep closes it (task
		 * 6e7fe6fe). Null is {@link #AGENT_SESSION_IDLE_CLOSE_HOURS_DEFAULT}; bounded at update time.
		 * A session holding a task or a coordinator seat is given twice this.
		 */
		@JsonProperty
		private Integer agentSessionIdleCloseHours;
		/**
		 * How many of a branch's recent releases the {@code branch.*} rule variables look back
		 * over. All lifecycles count -- a rejected release holds exactly the commits those rules
		 * exist to catch.
		 */
		@JsonProperty
		private Integer branchHistoryHorizon;

		/**
		 * FDA-Readiness-1 section 7f. Manufacturer-authored prose that the generated
		 * submission documents render. Org-level because all four say something about how
		 * THIS manufacturer assesses and supports, not about one device.
		 *
		 * <p>Nullable throughout, and null is a real state rather than a default to paper
		 * over: a document with an empty required slot is BLOCKED rather than generated with
		 * the section missing. On a submission a reviewer expects gaps, but on the
		 * patient-facing Device Support Statement a silent gap is itself the misleading
		 * thing under 502(a)(1).
		 *
		 * <p>There is deliberately NO product-shipped default text for any of them. These
		 * are the manufacturer's own commitments; shipping wording they did not write and
		 * then putting it over their name is the failure this feature exists to avoid.
		 */
		@JsonProperty
		private String fdaAssessmentNarrative;

		/** Statement that patches/updates may cease at end of support (labeling VI.A.2). */
		@JsonProperty
		private String fdaPatchesMayCeaseStatement;

		/**
		 * REFERENCE to the controlled risk-transfer process (labeling VI.A.3) -- an
		 * identifier or URL, not the process itself. Plans and processes are
		 * design-history-file records; pasting one into a generated artifact creates a
		 * second, unversioned copy that drifts from the controlled original.
		 */
		@JsonProperty
		private String fdaRiskTransferProcessRef;

		/** Notice that end-user cybersecurity risk increases over time (labeling VI.A.4). */
		@JsonProperty
		private String fdaRiskIncreasesNotice;

		/**
		 * The organization's default declared licence, a canonical SPDX expression (SCORE-39
		 * ADR-1): what ReARM writes on the SBOM nodes it makes for a release whose component and
		 * release declare none. Null when unset. Read through {@code DeclaredLicenses.forRelease}.
		 */
		@JsonProperty
		private String defaultLicenseExpression;

		/** The URL of {@link #defaultLicenseExpression}, an http or https URL; null when unset. */
		@JsonProperty
		private String defaultLicenseUrl;

		public static final int NOTIFICATION_RETENTION_DAYS_DEFAULT = 90;
		public static final int BRANCH_HISTORY_HORIZON_DEFAULT = 10;
		/** Hard cap: the window is read per rule evaluation, so it is not an unbounded knob. */
		public static final int BRANCH_HISTORY_HORIZON_MAX = 50;

		public int getBranchHistoryHorizonOrDefault() {
			if (branchHistoryHorizon == null || branchHistoryHorizon < 1) return BRANCH_HISTORY_HORIZON_DEFAULT;
			return Math.min(branchHistoryHorizon, BRANCH_HISTORY_HORIZON_MAX);
		}

		public static final int NOTIFICATION_RETENTION_DAYS_MIN = 14;
		public static final int NOTIFICATION_RETENTION_DAYS_MAX = 730;

		public static final int AGENT_SESSION_IDLE_CLOSE_HOURS_DEFAULT = 24;
		public static final int AGENT_SESSION_IDLE_CLOSE_HOURS_MIN = 1;
		public static final int AGENT_SESSION_IDLE_CLOSE_HOURS_MAX = 720;

		/** @return the configured idle window in hours, or 24 when unset. */
		@JsonIgnore
		public int getAgentSessionIdleCloseHoursOrDefault() {
			return agentSessionIdleCloseHours != null
					? Math.max(AGENT_SESSION_IDLE_CLOSE_HOURS_MIN, agentSessionIdleCloseHours)
					: AGENT_SESSION_IDLE_CLOSE_HOURS_DEFAULT;
		}

		/**
		 * Org-level "watchers" lever for the component notification audience.
		 * When true, read-only ({@code >= READ_ONLY}) component members are also
		 * an audience for that component's release notifications ("if you can see
		 * it, you hear about it"). Default (null/false) = only the write-team
		 * ({@code >= READ_WRITE}) plus the durable owner are the audience, so a
		 * read-only viewer is neither on the Team display nor auto-notified. Never
		 * lowers the floor below READ_ONLY (ESSENTIAL_READ/NONE stay excluded), and
		 * never affects who may OPEN the inbox -- only which component-arm
		 * deliveries populate it. See {@code NotificationDataFetcher} audience floor.
		 */
		@JsonProperty
		private Boolean notifyComponentWatchers;

		/**
		 * @return true iff read-only component watchers are in the notification audience; default false.
		 *         Named {@code ...Enabled} (not {@code isNotifyComponentWatchers}) so it does not shadow
		 *         Lombok's raw {@code getNotifyComponentWatchers()} accessor -- preserving the
		 *         null-vs-explicitly-set distinction the patch idiom relies on (see
		 *         {@link #isFindingChangeRetentionEnabled()}).
		 */
		public boolean isNotifyComponentWatchersEnabled() {
			return notifyComponentWatchers != null && notifyComponentWatchers;
		}

		/**
		 * How long {@code finding_change_events} rows (the re-scan-driven "Finding changes over time"
		 * diff table, board task #38) are kept before the daily retention sweep deletes them, age-based
		 * on {@code change_date}. Resolved via {@link #isFindingChangeRetentionEnabled()} +
		 * {@link #getFindingChangeRetentionDays()}.
		 *
		 * <p>DEFAULT = FULL HISTORY (no purge). Unset (null) -- the default -- OR a non-positive value
		 * means retention is DISABLED: rows are never purged and the over-time / posture-reconstruction
		 * reads never clamp their lower bound. The Finding Changes history (esp. resolved findings, whose
		 * only record is this table) is the org's remediation track record, so completeness is the
		 * default; a POSITIVE value opts an org into a bounded window (both a shorter row lifetime AND a
		 * shorter changelog lookback) -- only for a tenant that explicitly wants to cap this table's disk.
		 *
		 * <p>The physical purge sweep was retired with the v1/v2 tables (V64); this value now solely bounds
		 * the over-time / posture-reconstruction reads -- {@code FindingComparisonService} clamps the query
		 * lower bound to {@code now - findingChangeRetentionDays} when enabled (a windowed org simply does
		 * not surface older v3 rows; they are retained).
		 */
		@JsonProperty
		private Integer findingChangeRetentionDays;

		/**
		 * How many priority levels a review item index may use, 1 being highest. Default
		 * {@link #DEFAULT_REVIEW_ITEM_PRIORITY_LEVELS}, bounded 1..{@link #MAX_REVIEW_ITEM_PRIORITY_LEVELS}.
		 *
		 * <p>A per-org setting rather than a fixed enum so an org that wants five levels does not
		 * need a schema change. Validated at PUBLISH only: lowering the count later leaves
		 * historical indexes carrying priorities above it, and every reader treats such a value as
		 * a plain integer rather than refusing the document. Refusing to read history because a
		 * setting moved would lose the review items, which is worse than a group labelled 4 on a
		 * three-level board.
		 */
		@JsonProperty
		private Integer reviewItemPriorityLevels;

		// The pre-v3 (v1/v2) backfill watermark fields that used to live here
		// (findingChangeBackfillCompletedAt/VocabVersion, findingChangeV2Backfill*) were
		// removed with the legacy certification writers: nothing reads or writes them
		// anymore, and Settings is @JsonIgnoreProperties(ignoreUnknown = true), so the
		// stale keys still present in pre-decommission orgs' settings JSONB are simply
		// ignored on deserialization.

		/**
		 * Watermark set when the org's BRANCH-GRAIN {@code finding_change_events_v3} (events-lite, fact-row
		 * dedup) backfill completes. v3 is the SOLE finding-change store (v1/v2 dropped in V64). Null = the
		 * org's v3 table is not yet fully populated, so historical windows read whatever v3 rows exist so far
		 * (there is no v1/v2 fallback); the boot backfill + daily repair sweep converge it.
		 */
		@JsonProperty
		private ZonedDateTime findingChangeV3BackfillCompletedAt;

		/**
		 * The {@code FindingDimKey.KEY_VERSION} the org's v3 fact was backfilled at (v3 shares the v2
		 * {@code finding_dim}). Null -> version 1. A re-key de-certifies the org so the v3 backfill re-runs
		 * before its reads are trusted -- the same self-heal pattern as v2.
		 */
		@JsonProperty
		private Integer findingChangeV3BackfillKeyVersion;

		/** @return true once the branch-grain v3 backfill has completed for this org. */
		public boolean isFindingChangeV3BackfillComplete() {
			return findingChangeV3BackfillCompletedAt != null;
		}

		/** @return the dimension key version the org's v3 was backfilled at; 1 for pre-versioning marks. */
		public int getFindingChangeV3BackfillKeyVersionOrDefault() {
			return findingChangeV3BackfillKeyVersion != null ? findingChangeV3BackfillKeyVersion : 1;
		}

		public static Settings getDefault() {
			return new Settings();
		}

		/**
		 * @return the configured retention, or 90 days if unset.
		 */
		public int getNotificationRetentionDaysOrDefault() {
			return notificationRetentionDays != null
					? notificationRetentionDays : NOTIFICATION_RETENTION_DAYS_DEFAULT;
		}

		/**
		 * @return true when the org has opted into a BOUNDED finding-change window (a positive
		 *         {@code findingChangeRetentionDays}). False -- the default -- means FULL history: the
		 *         purge is skipped and reads never clamp. Callers must guard their read of the raw
		 *         {@code getFindingChangeRetentionDays()} value with this (it is null / non-positive when
		 *         disabled). Deliberately NOT a {@code getXxx} name: a getter matching the bean property
		 *         would shadow Lombok's raw accessor and make Jackson serialize a coerced value, erasing
		 *         the null-vs-explicitly-set distinction the patch idiom relies on.
		 */
		public boolean isFindingChangeRetentionEnabled() {
			return findingChangeRetentionDays != null && findingChangeRetentionDays > 0;
		}

		/**
		 * @return the configured framework, or {@link VexComplianceFramework#NONE} if unset.
		 */
		public VexComplianceFramework getVexComplianceFrameworkOrDefault() {
			return vexComplianceFramework != null ? vexComplianceFramework : VexComplianceFramework.NONE;
		}

		/**
		 * @return the configured injection setting, or {@link SupportInjectionSetting#DISABLED}
		 *         if unset. Unset and explicitly-off are the same answer by design (D3).
		 */
		public SupportInjectionSetting getSupportInjectionOrDefault() {
			return supportInjection != null ? supportInjection : SupportInjectionSetting.DISABLED;
		}

		/** @return whether the organization uses a second confirmer; unset and off are the same answer. */
		@JsonIgnore
		public boolean isSubmissionSecondConfirmerOn() {
			return Boolean.TRUE.equals(submissionSecondConfirmer);
		}

		/** @return whether the organization switched FDA premarket on (FDAW-164); unset and off are the same answer. */
		@JsonIgnore
		public boolean isFdaPremarketSwitchedOn() {
			return Boolean.TRUE.equals(fdaPremarketOn);
		}

		/** @return the configured value, or {@link SsoUsersWithoutRole#REFUSE} if unset (existing orgs too). */
		public SsoUsersWithoutRole getSsoUsersWithoutRoleOrDefault() {
			return ssoUsersWithoutRole != null ? ssoUsersWithoutRole : SsoUsersWithoutRole.REFUSE;
		}

		/**
		 * @return the configured sid PURL mode, or {@link SidPurlMode#DISABLED} if unset.
		 */
		public SidPurlMode getSidPurlModeOrDefault() {
			return sidPurlMode != null ? sidPurlMode : SidPurlMode.DISABLED;
		}
	}

	@Data
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class IgnoreViolation {
		@JsonProperty
		private List<String> licenseViolationRegexIgnore = new LinkedList<>();
		@JsonProperty
		private List<String> securityViolationRegexIgnore = new LinkedList<>();
		@JsonProperty
		private List<String> operationalViolationRegexIgnore = new LinkedList<>();
	}
	
	/**
	 * Org-wide PR-validation trigger rule. When a VCS repository in this
	 * org has no per-repo {@code outputTriggers} set, the resolver walks
	 * this list in order and the first rule whose {@code uriPattern}
	 * fully matches the repo's URI contributes its {@link #trigger} as
	 * the effective EXTERNAL_VALIDATION trigger. Per-repo triggers
	 * always win when present. The list itself is the priority order --
	 * earlier rules win over later ones, and the loser names are
	 * surfaced in the per-VCS provenance UI so operators can clean up
	 * accidental overlap.
	 *
	 * SAAS-only feature: the resolver and write paths live in
	 * {@code service.saas.*}. The model field stays in this shared
	 * class so CE doesn't fork the schema; CE rows simply carry an
	 * empty list.
	 */
	@Data
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class GlobalPrValidationTriggerRule {
		/** Display name; unique within the org. */
		@JsonProperty
		private String name;
		/**
		 * Java regex matched against {@code VcsRepositoryData.uri} via
		 * {@code Pattern.matcher(uri).matches()} -- fully anchored, same
		 * convention as {@code DependencyPatternService}. Operators
		 * write {@code github.com/myorg/.*} (no leading {@code ^},
		 * no trailing {@code $}) and the engine anchors automatically.
		 */
		@JsonProperty
		private String uriPattern;
		/**
		 * Trigger spec. Same shape as a per-VCS trigger; must be of
		 * type {@code EXTERNAL_VALIDATION} and reference an existing
		 * GITHUB integration with the {@code PR_VALIDATE} capability.
		 * Validation happens in {@code OrgValidationTriggerService}
		 * on write.
		 */
		@JsonProperty
		private ComponentData.ReleaseOutputEvent trigger;
	}

	/**
	 * Org-wide approval-policy assignment rule. When a component in this
	 * org has no per-component {@code approvalPolicy} set (or its
	 * per-component reference points to an archived/missing policy),
	 * the resolver walks this list in order and the first rule whose
	 * {@code namePattern} fully matches the component's name AND whose
	 * {@code componentType} filter accepts the component's
	 * {@code type} contributes its {@link #approvalPolicy} as the
	 * effective approval policy. Per-component references always win
	 * when the referenced policy still exists.
	 *
	 * The filter {@code componentType} value {@code ANY} matches both
	 * {@code COMPONENT} and {@code PRODUCT} (there is no {@code ANY}-
	 * typed component entity itself -- it's only a rule-side filter
	 * value).
	 *
	 * SAAS-only feature: the resolver and write paths live in
	 * {@code service.saas.*}. The model field stays in this shared
	 * class so CE doesn't fork the schema; CE rows simply carry an
	 * empty list.
	 */
	@Data
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class GlobalApprovalPolicyRule {
		/** Display name; unique within the org. */
		@JsonProperty
		private String name;
		/**
		 * Java regex matched against {@code ComponentData.name} via
		 * {@code Pattern.matcher(name).matches()} -- fully anchored,
		 * same convention as {@code DependencyPatternService}.
		 * Operators write {@code frontend-.*} (no leading {@code ^},
		 * no trailing {@code $}) and the engine anchors automatically.
		 */
		@JsonProperty
		private String namePattern;
		/**
		 * Type filter. {@code COMPONENT} / {@code PRODUCT} restrict
		 * the match; {@code ANY} (the default when null) matches both
		 * concrete types.
		 */
		@JsonProperty
		private ComponentData.ComponentType componentType;
		/**
		 * Referenced approval policy UUID. Validation rejects rules
		 * whose target policy doesn't exist or doesn't belong to this
		 * org at write time; the resolver re-checks at read time and
		 * surfaces a stale marker on the per-component UI.
		 */
		@JsonProperty
		private UUID approvalPolicy;
	}

	/**
	 * Org-wide team-assignment rule: assign a durable owner team to every
	 * component whose name matches a pattern, instead of picking one by hand on
	 * each component (RFC Phase 5 / T2). Deliberately shaped after
	 * {@link GlobalApprovalPolicyRule} -- same anchoring, same type filter, same
	 * first-match-wins contract -- so operators learn one rule model, not two.
	 *
	 * <p>A matching rule SETS the component's durable owner (DECIDED 2026-07-29):
	 * there is exactly one answer to "who owns this", and a per-component owner
	 * always wins over a rule. Deliberately NOT a second "assigned team" field --
	 * two fields both answering that question is the ambiguity retiring
	 * {@code leads} removed.
	 *
	 * <p>Resolution happens at READ time in
	 * {@code ComponentOwnershipService.resolveOwnership}; nothing is written onto
	 * the component. So editing a pattern takes effect immediately, a rule and a
	 * stored value can never drift apart, and no bulk write can corrupt an
	 * inventory. The resulting {@code ComponentOwnership} carries
	 * {@code derived=true} plus the rule name in its reason, which is how the UI
	 * distinguishes "someone chose this" from "a pattern matched".
	 *
	 * <p>The filter {@code componentType} value {@code ANY} matches both
	 * {@code COMPONENT} and {@code PRODUCT} (there is no {@code ANY}-typed
	 * component entity itself -- it's only a rule-side filter value).
	 */
	@Data
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class GlobalTeamAssignmentRule {
		/** Display name; unique within the org. */
		@JsonProperty
		private String name;
		/**
		 * Java regex matched against {@code ComponentData.name} via
		 * {@code Pattern.matcher(name).matches()} -- fully anchored, same
		 * convention as {@code DependencyPatternService} and
		 * {@link GlobalApprovalPolicyRule}. Operators write {@code frontend-.*}
		 * (no leading {@code ^}, no trailing {@code $}).
		 */
		@JsonProperty
		private String namePattern;
		/**
		 * Type filter. {@code COMPONENT} / {@code PRODUCT} restrict the match;
		 * {@code ANY} (the default when null) matches both concrete types.
		 */
		@JsonProperty
		private ComponentData.ComponentType componentType;
		/**
		 * Referenced owner team ({@code UserGroup}) UUID. Validation rejects
		 * rules whose team doesn't exist or belongs to another org at write
		 * time; the resolver re-checks at read time, so a team deleted later
		 * degrades the component to ORPHANED rather than silently vanishing.
		 */
		@JsonProperty
		private UUID ownerTeam;
	}

	/**
	 * What a first SSO sign-in does when the groups claim matches no SSO-connected user group of the
	 * default organization and no invitation is pending (TPF-167, TPF-165 D6): refuse it (no account,
	 * NO_ROLE), or create the account without a role (NONE, no seat).
	 */
	public enum SsoUsersWithoutRole {
		REFUSE,
		CREATE_WITHOUT_ROLE
	}

	public static class InvitedObject {
		@JsonProperty(CommonVariables.SECRET_FIELD)
		private String secret;
		@JsonProperty(CommonVariables.TYPE_FIELD)
		private PermissionType type; // read only, read write
		@JsonProperty(CommonVariables.EMAIL_FIELD)
		private String email;
		@JsonProperty(CommonVariables.WHO_INVITED_FIELD)
		private UUID whoInvited;
		@JsonProperty
		private ZonedDateTime challengeExpiry;
		
		public PermissionType getType () {
			return type;
		}
		
		public String getEmail () {
			return email;
		}
		
		public UUID getWhoInvited () {
			return whoInvited;
		}
		
		public ZonedDateTime getChallengeExpiry() {
			return challengeExpiry;
		}
	}

	@JsonProperty
	private UUID uuid;
	@JsonProperty(CommonVariables.NAME_FIELD)
	private String name;
	@JsonProperty(CommonVariables.INVITEES_FIELD)
	private Set<InvitedObject> invitees = new LinkedHashSet<>();
	@JsonProperty(CommonVariables.STATUS_FIELD)
	private StatusEnum status;
	@JsonProperty
	private List<ApprovalRole> approvalRoles = new LinkedList<>();
	@JsonProperty
	private Terminology terminology;
	@JsonProperty
	private IgnoreViolation ignoreViolation;
	@JsonProperty
	private Settings settings;
	/**
	 * The organization's TEA-facing id (task TEA-2): the TEA API base is {@code <host>/tea/<teaUuid>}.
	 * Minted once by the server ({@code OrganizationService.ensureTeaUuid}) on the first of: an ENABLED
	 * TEA profile save, a TEA publication, an external key, a TEA serving mode other than NONE
	 * (TPF-149); never editable, and never on an input.
	 */
	@JsonProperty
	private UUID teaUuid;

	/** How the organization's TEA surface is served (TPF-142). Absent on the record = NONE: nothing is served. */
	public enum TeaServing { NONE, LEGACY_UUID, DOMAIN }
	/**
	 * Where the instance hosts the organization's /.well-known/tea (TPF-142): nowhere (the organization
	 * hosts it on its TEI domain, as before) or on its assigned domain. Absent = NONE.
	 */
	public enum TeaWellKnownHosting { NONE, DOMAIN }
	/** The record keys of the two TPF-142 enums. */
	public static final String TEA_SERVING_FIELD = "teaServing";
	public static final String TEA_WELL_KNOWN_HOSTING_FIELD = "teaWellKnownHosting";

	/**
	 * TPF-142: written only by OrganizationService.setTeaServing; every other whole-record save carries
	 * the stored value forward under the row lock (withStoredTeaServing). Absent = NONE, no backfill:
	 * an organization with a teaUuid from before TPF-142 is dark until its administrator picks a mode.
	 */
	@JsonProperty(TEA_SERVING_FIELD)
	private TeaServing teaServing;
	/** TPF-142: as {@link #teaServing}. */
	@JsonProperty(TEA_WELL_KNOWN_HOSTING_FIELD)
	private TeaWellKnownHosting teaWellKnownHosting;

	/** The stored serving mode, NONE when absent. */
	public TeaServing effectiveTeaServing() {
		return null == teaServing ? TeaServing.NONE : teaServing;
	}

	/** The stored well-known hosting, NONE when absent. */
	public TeaWellKnownHosting effectiveTeaWellKnownHosting() {
		return null == teaWellKnownHosting ? TeaWellKnownHosting.NONE : teaWellKnownHosting;
	}

	/**
	 * The record with the row's stored TEA serving enums in place of whatever the caller's copy carried
	 * (TPF-142, the withStoredTotals shape): every whole-record save but setTeaServing's keeps them, so a
	 * save from a copy read before a NONE write or an unassign cannot carry DOMAIN back. Each present
	 * stored value is put under its key, each absent one removes the key. The values are the texts of
	 * {@code record_data->>'teaServing'} and {@code ->>'teaWellKnownHosting'} read FOR UPDATE.
	 */
	public static Map<String, Object> withStoredTeaServing(Map<String, Object> recordData, Optional<String> storedServing,
			Optional<String> storedHosting) {
		Map<String, Object> out = new LinkedHashMap<>(recordData);
		if (storedServing.isPresent()) {
			out.put(TEA_SERVING_FIELD, storedServing.get());
		} else {
			out.remove(TEA_SERVING_FIELD);
		}
		if (storedHosting.isPresent()) {
			out.put(TEA_WELL_KNOWN_HOSTING_FIELD, storedHosting.get());
		} else {
			out.remove(TEA_WELL_KNOWN_HOSTING_FIELD);
		}
		return out;
	}
	/**
	 * Org-wide PR-validation trigger rules -- see
	 * {@link GlobalPrValidationTriggerRule}. Empty/null means "no
	 * org-wide rules"; per-repo triggers behave exactly as before.
	 * The list itself is the priority order (first match wins).
	 */
	@JsonProperty
	private List<GlobalPrValidationTriggerRule> globalPrValidationTriggerRules = new LinkedList<>();
	/**
	 * Org-wide approval-policy assignment rules -- see
	 * {@link GlobalApprovalPolicyRule}. Empty/null means "no org-wide
	 * assignments"; per-component approvalPolicy references behave
	 * exactly as before. List order is the priority order (first match
	 * wins).
	 */
	@JsonProperty
	private List<GlobalApprovalPolicyRule> globalApprovalPolicyRules = new LinkedList<>();
	/**
	 * Org-wide team-assignment rules -- see {@link GlobalTeamAssignmentRule}.
	 * Empty/null means "no org-wide assignments"; per-component owners behave
	 * exactly as before. List order is the priority order (first match wins).
	 */
	@JsonProperty
	private List<GlobalTeamAssignmentRule> globalTeamAssignmentRules = new LinkedList<>();

	/**
	 * Every task-key prefix any board of the organization has held (board-documents.md D9), with
	 * the board that claimed it. Claimed under the org's AGENT_TASK_PREFIXES advisory lock and never
	 * removed -- not when the board renames its prefix, is archived or is deleted -- so a key once
	 * printed names one task for good.
	 */
	@JsonProperty
	private Map<String, TaskPrefixClaim> agentTaskPrefixes = new java.util.LinkedHashMap<>();

	/** Which board holds a task-key prefix, and since when. */
	public static record TaskPrefixClaim(UUID board, ZonedDateTime claimedAt) implements java.io.Serializable {}

	/**
	 * TPF-139 / TPF-141: the Statistics totals of the four tables that grow with release volume,
	 * counted once a night (OrgTotalsCacheService) and written in place by
	 * OrganizationRepository.stampTotal, one cell per table keyed by OrgTotalsTable.getMapKey().
	 * Bookkeeping, never on an input: every whole-record save carries the stored cells forward
	 * (withStoredTotals), so a user edit can neither erase nor set them. A missing cell, a missing
	 * key or a null count reads as pending (never counted successfully).
	 */
	@JsonProperty(CommonVariables.TOTALS_FIELD)
	private Map<String, TotalsCell> totals = new LinkedHashMap<>();

	/** One nightly count and the UTC instant it was taken (ISO-8601, microseconds, trailing Z). */
	public static record TotalsCell(Long count, ZonedDateTime countedAt) implements Serializable {}

	/** The cached count of {@code table}, or null while pending. */
	public Long totalsCount(OrgTotalsTable table) {
		TotalsCell cell = null == totals ? null : totals.get(table.getMapKey());
		return null == cell ? null : cell.count();
	}

	/**
	 * The oldest instant among the tables whose count is non-null (the TPF-139 oldestCountedAt
	 * rule): "as of" this instant is true of every cached number shown. Empty when none is present.
	 */
	public Optional<ZonedDateTime> oldestTotalsCountedAt() {
		if (null == totals) return Optional.empty();
		return Stream.of(OrgTotalsTable.values())
				.map(t -> totals.get(t.getMapKey()))
				.filter(c -> null != c && null != c.count() && null != c.countedAt())
				.map(TotalsCell::countedAt)
				.min((x, y) -> x.toInstant().compareTo(y.toInstant()));
	}

	/**
	 * The record with the row's stored totals in place of whatever the caller's copy carried
	 * (the withStoredTeaUuid / keepArchived rule): a whole-record save is never a writer of the
	 * totals key, so it cannot erase or revert a nightly stamp that committed after the caller's
	 * read, nor introduce or alter a count. A row without stored totals leaves the key out.
	 * {@code stored} is the text of {@code record_data->>'totals'} read FOR UPDATE (an object's
	 * JSON text, or empty when the key is absent or JSON null).
	 */
	public static Map<String, Object> withStoredTotals(Map<String, Object> recordData, Optional<String> stored) {
		Map<String, Object> out = new LinkedHashMap<>(recordData);
		if (stored.isPresent()) {
			@SuppressWarnings("unchecked")
			Map<String, Object> storedTotals = Utils.OM.readValue(stored.get(), LinkedHashMap.class);
			out.put(CommonVariables.TOTALS_FIELD, storedTotals);
		} else {
			out.remove(CommonVariables.TOTALS_FIELD);
		}
		return out;
	}

	public void removeInvitee(String email, UUID whoInvited){
		boolean found = false;
		Iterator<InvitedObject> invIter = invitees.iterator();
		while (!found && invIter.hasNext()) {
			InvitedObject curInv = invIter.next();
			if (email.equalsIgnoreCase(curInv.email)) {
				invitees.remove(curInv);
				found = true;
			}
		}
	}

	public void addInvitee (String secret, PermissionType type, String email, UUID whoInvited) {
		// check if this email (key) is already registered - if so, simply update secret and type
		boolean found = false;
		Iterator<InvitedObject> invIter = invitees.iterator();
		while (!found && invIter.hasNext()) {
			InvitedObject curInv = invIter.next();
			if (email.equalsIgnoreCase(curInv.email)) {
				curInv.secret = secret;
				curInv.type = type;
				curInv.whoInvited = whoInvited;
				curInv.challengeExpiry = ZonedDateTime.now().plusHours(48);
				found = true;
			}
		}
		// otherwise, create new invitee
		if (!found) {
			InvitedObject invObj = new InvitedObject();
			invObj.secret = secret;
			invObj.type = type;
			invObj.email = email;
			invObj.whoInvited = whoInvited;
			invObj.challengeExpiry = ZonedDateTime.now().plusHours(48);
			invitees.add(invObj);
		}
	}
	
	/**
	 * Scans existing invitees by secret and if present, returns permission type and email.
	 * And also deletes this invitee object from organization data
	 * @param secret
	 */
	public Optional<InvitedObject> resolveInvitee (String secret) {
		// TODO proper locking
		
		Argon2PasswordEncoder encoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
		Optional<InvitedObject> resolvedInvObject = Optional.empty();
		// scan invitees by secret
		Iterator<InvitedObject> invIter = invitees.iterator();
		while (resolvedInvObject.isEmpty() && invIter.hasNext()) {
			InvitedObject curInv = invIter.next();
			if (encoder.matches(secret, curInv.secret)) {
				resolvedInvObject = Optional.of(curInv);
				invIter.remove();
			}
		}
		return resolvedInvObject;
	}
	
	@Override
	@JsonIgnore
	public UUID getOrg() {
		return uuid;
	}
	
	public static OrganizationData orgDataFromDbRecord (Organization org) {
		if (org.getSchemaVersion() != 0) { // we'll be adding new schema versions later as required, if schema version is not supported, throw exception
			throw new IllegalStateException("Organization schema version is " + org.getSchemaVersion() + ", which is not currently supported");
		}
		Map<String,Object> recordData = org.getRecordData();
		OrganizationData od = Utils.OM.convertValue(recordData, OrganizationData.class);
		od.setCreatedDate(org.getCreatedDate());
		od.setUuid(org.getUuid());
		return od;
	}

	/** The record with status ARCHIVED when the stored row is archived (TPF-48), otherwise unchanged:
	 *  no whole-record save clears ARCHIVED. */
	public static Map<String, Object> keepArchived(Map<String, Object> recordData, Optional<String> storedStatus) {
		if (storedStatus.isEmpty() || !StatusEnum.ARCHIVED.name().equals(storedStatus.get())) return recordData;
		Map<String, Object> out = new LinkedHashMap<>(recordData);
		out.put(CommonVariables.STATUS_FIELD, StatusEnum.ARCHIVED.name());
		return out;
	}
	
	@JsonIgnore
	@Override
	public UUID getResourceGroup() {
		// TODO Auto-generated method stub
		return null;
	}
	
	/**
	 * Returns terminology with defaults if not set
	 */
	@JsonIgnore
	public Terminology getTerminologyWithDefaults() {
		return terminology != null ? terminology : Terminology.getDefault();
	}
	
	/**
	 * Returns settings with defaults if not set
	 */
	@JsonIgnore
	public Settings getSettingsWithDefaults() {
		return settings != null ? settings : Settings.getDefault();
	}

	/**
	 * Whether this organization holds a non-expired invitation for the email, compared without case
	 * (TPF-167, TPF-165 D6: a pending invitation counts as a role at a first SSO sign-in).
	 */
	public boolean hasPendingInvitationFor(String email) {
		if (null == email || null == invitees) return false;
		ZonedDateTime now = ZonedDateTime.now();
		for (InvitedObject io : invitees) {
			if (null != io && null != io.getEmail() && io.getEmail().equalsIgnoreCase(email)
					&& (null == io.getChallengeExpiry() || io.getChallengeExpiry().isAfter(now))) {
				return true;
			}
		}
		return false;
	}
	
	/**
	 * Pattern for allowed characters in terminology: ASCII letters, numbers, spaces, hyphens, underscores
	 */
	private static final java.util.regex.Pattern ALLOWED_CHARS = 
		java.util.regex.Pattern.compile("[^a-zA-Z0-9\\s\\-_]");
	
	/**
	 * Sanitizes and validates terminology input.
	 * Only allows ASCII letters (a-z, A-Z), numbers, spaces, hyphens, and underscores.
	 * @param input the raw input string
	 * @return sanitized string or null if invalid/empty
	 */
	public static String sanitizeTerminologyInput(String input) {
		if (input == null || input.isBlank()) {
			return null;
		}
		String sanitized = ALLOWED_CHARS.matcher(input.trim()).replaceAll("")
			.replaceAll("\\s+", " "); // normalize multiple spaces to single
		if (sanitized.length() > MAX_TERMINOLOGY_LENGTH) {
			sanitized = sanitized.substring(0, MAX_TERMINOLOGY_LENGTH).trim();
		}
		return sanitized.isBlank() ? null : sanitized;
	}
	
}