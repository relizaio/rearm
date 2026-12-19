/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpServletResponse;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.lang.NonNull;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.keygen.KeyGenerators;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.AuthorizationStatus;
import io.reliza.common.CommonVariables.BranchSuffixMode;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.InstallationType;
import io.reliza.common.CommonVariables.SidPurlMode;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TableName;
import io.reliza.common.CommonVariables.UserStatus;
import io.reliza.common.EditedListValidation;
import io.reliza.common.EmailAddresses;
import io.reliza.common.SafeRegex;
import io.reliza.common.SidPurlUtils;
import io.reliza.common.TxUtils;
import io.reliza.exceptions.RelizaException;
import io.reliza.common.Utils;
import io.reliza.model.BrandingPreset;
import io.reliza.model.MetricsAudit;
import io.reliza.model.Organization;
import io.reliza.model.OrgTotalsTable;
import io.reliza.model.FdaProse;
import io.reliza.model.SupportInjectionSetting;
import io.reliza.model.OrganizationData;
import io.reliza.model.RegistryHashOrgSettings;
import io.reliza.model.OrganizationData.InvitedObject;
import io.reliza.model.OrganizationData.TeaServing;
import io.reliza.model.OrganizationData.TeaWellKnownHosting;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.UserGroupData;
import io.reliza.model.WhoUpdated;
import io.reliza.service.BrandedEmailText.EmailText;
import io.reliza.service.UserRoleRules.RoleLevel;
import io.reliza.repositories.OrganizationRepository;
import io.reliza.ws.RelizaConfigProps;

@Service
public class OrganizationService {

	/**
	 * Most patterns one ignoreViolation list may hold. Every pattern is matched against every
	 * violation of every Dependency-Track sync, each under the full match budget, so the length of
	 * the list multiplies the worst case of a sync; real lists hold a handful.
	 */
	public static final int MAX_IGNORE_VIOLATION_PATTERNS = 100;

	@PersistenceContext
	private EntityManager entityManager;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
    private AuditService auditService;
	
	@Autowired
    private EmailService emailService;

	@Autowired
	private BrandingService brandingService;
	
	@Autowired
	@Lazy
    private UserService userService;
	
	@Autowired
    private EncryptionService encryptionService;
	
	@Autowired
    private GetOrganizationService getOrganizationService;
	
	@Autowired
    private UserGroupService userGroupService;

	@Autowired
	private SystemInfoService systemInfoService;

	@Autowired
	private TeaHostAssignmentService teaHostAssignmentService;

	@Autowired
	@Lazy
	private SeatGate seatGate;

	private final OrganizationRepository repository;
	
	private static final Logger log = LoggerFactory.getLogger(OrganizationService.class);
	
	private RelizaConfigProps relizaConfigProps;
	
	@Autowired
    public void setProps(RelizaConfigProps relizaConfigProps) {
        this.relizaConfigProps = relizaConfigProps;
    }
	
	OrganizationService(OrganizationRepository repository) {
	    this.repository = repository;
	}
	
	/**
	 * Whether a whole-record save writes the TPF-142 serving enums the caller's data carries
	 * (WRITE_REQUESTED, setTeaServing only) or keeps the stored ones under the row lock (KEEP_STORED,
	 * every other caller).
	 */
	public enum TeaServingWrite { KEEP_STORED, WRITE_REQUESTED }

	@Transactional
	private Organization saveOrganization (Organization org, Map<String,Object> recordData, WhoUpdated wu) {
		return saveOrganization(org, recordData, wu, TeaServingWrite.KEEP_STORED);
	}

	@Transactional
	private Organization saveOrganization (Organization org, Map<String,Object> recordData, WhoUpdated wu,
			TeaServingWrite teaServingWrite) {
		if (null == recordData || recordData.isEmpty() ||  StringUtils.isEmpty((String) recordData.get(CommonVariables.NAME_FIELD))) {
			throw new IllegalStateException("Organization must have name in record data");
		}
		Optional<Organization> oo = getOrganizationService.getOrganization(org.getUuid());
		if (oo.isPresent()) {
			recordData = Utils.withStoredTeaUuid(recordData, repository.currentTeaUuidForUpdate(org.getUuid()));
			recordData = OrganizationData.keepArchived(recordData, repository.currentStatusForUpdate(org.getUuid()));
			recordData = OrganizationData.withStoredTotals(recordData, repository.currentTotalsForUpdate(org.getUuid()));
			if (TeaServingWrite.KEEP_STORED == teaServingWrite) {
				recordData = OrganizationData.withStoredTeaServing(recordData, repository.currentTeaServingForUpdate(org.getUuid()),
						repository.currentTeaWellKnownHostingForUpdate(org.getUuid()));
			}
			auditService.createAndSaveAuditRecord(TableName.ORGANIZATIONS, org);
			org.setRevision(org.getRevision() + 1);
			org.setLastUpdatedDate(ZonedDateTime.now());
		}
		org.setRecordData(recordData);
		org = (Organization) WhoUpdated.injectWhoUpdatedData(org, wu);
		return repository.save(org);
	}

	public void saveOrg(Organization org){
		repository.save(org);
	}

	static final String NO_TEA_DOMAIN_ASSIGNED = "No TEA domain is assigned to this organization; a global administrator assigns one";
	static final String WELL_KNOWN_NEEDS_DOMAIN = "The instance hosts /.well-known/tea on the domain only while TEA serving is DOMAIN";

	/**
	 * How the organization's TEA surface is served and whether the instance hosts its
	 * /.well-known/tea on its assigned domain (TPF-142, architecture D7). Takes the system_info row
	 * lock first (TeaHostAssignmentService.lockedAssignments) for every requested mode, so it
	 * serialises with assign and unassign and checks "DOMAIN needs an assigned host" on the locked
	 * map; then writes through the audited funnel (content a person changed), the only writer of the
	 * two keys.
	 *
	 * <p>A mode other than NONE on an organization without a TEA id mints one through
	 * {@link #ensureTeaUuid} in the same transaction (TPF-149), after every refusal (a checked
	 * RelizaException commits what was written before it) and before the funnel save, which carries
	 * the minted id forward from the row under its lock; this method never writes the id itself.
	 * NONE never mints and never clears an id.
	 *
	 * <p>Lock order: the system_info row, then the TEA_ID_MINT advisory lock of the organization,
	 * then the organization row. assign and unassign take system_info before the organization row,
	 * and every other mint caller takes the mint lock before the organization row, so this order
	 * closes no cycle; minting after the funnel save would invert against those mint callers.
	 */
	@Transactional
	public OrganizationData setTeaServing(UUID orgUuid, TeaServing serving, TeaWellKnownHosting hosting, WhoUpdated wu)
			throws RelizaException {
		if (null == orgUuid || null == serving || null == hosting) {
			throw new RelizaException("org, teaServing and teaWellKnownHosting are required");
		}
		Map<String, String> map = teaHostAssignmentService.lockedAssignments();
		Optional<String> assignedHost = teaHostAssignmentService.hostOfOrg(map, orgUuid);
		Organization org = getOrganizationService.getOrganization(orgUuid)
				.orElseThrow(() -> new RelizaException(TeaHostAssignmentService.ORGANIZATION_NOT_FOUND));
		OrganizationData od = OrganizationData.orgDataFromDbRecord(org);
		if (StatusEnum.ARCHIVED == od.getStatus()) throw new RelizaException(TeaHostAssignmentService.ORGANIZATION_NOT_FOUND);
		if (TeaServing.DOMAIN == serving && assignedHost.isEmpty()) throw new RelizaException(NO_TEA_DOMAIN_ASSIGNED);
		if (TeaWellKnownHosting.DOMAIN == hosting && TeaServing.DOMAIN != serving) throw new RelizaException(WELL_KNOWN_NEEDS_DOMAIN);
		// after every refusal, before the funnel save: system_info -> TEA_ID_MINT(org) -> org row
		if (TeaServing.NONE != serving && null == od.getTeaUuid()) ensureTeaUuid(orgUuid, wu);
		od.setTeaServing(serving);
		od.setTeaWellKnownHosting(hosting);
		Organization saved = saveOrganization(org, Utils.dataToRecord(od), wu, TeaServingWrite.WRITE_REQUESTED);
		log.info("TEA serving of organization {} set to {} / {}", orgUuid, serving, hosting);
		return OrganizationData.orgDataFromDbRecord(saved);
	}

	/**
	 * The organization's TEA-facing id, minted on the first call and returned unchanged after that
	 * (task TEA-2). Called on the first of: an ENABLED TEA profile save ({@code TeaProfileService}),
	 * a TEA publication ({@code TeaPublicationService}), an external key creation
	 * ({@code ExternalApiKeyService}) and a TEA serving mode other than NONE ({@link #setTeaServing},
	 * TPF-149, which holds the system_info row lock when it calls this).
	 *
	 * <p>Under a transaction lock keyed on the org: two concurrent first saves must not mint two
	 * ids and hand the loser's to a caller. The unique index on {@code teaUuid} prevents duplicates
	 * across orgs, not a double mint of one org. The lock comes before the read the decision is
	 * made from, and the row is refreshed after it, because a caller that read the org earlier in
	 * the same transaction would otherwise be handed its pre-lock copy.
	 */
	@Transactional
	public UUID ensureTeaUuid(UUID orgUuid, WhoUpdated wu) throws RelizaException {
		repository.lockTeaIdMint(AdvisoryLockKey.TEA_ID_MINT.getQueryVal(), orgUuid.toString());
		Organization org = repository.findById(orgUuid)
				.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
		if (null != entityManager) entityManager.refresh(org);
		UUID existing = OrganizationData.orgDataFromDbRecord(org).getTeaUuid();
		if (null != existing) return existing;
		// one conditional single-key statement (TEA-5 round 4, decision 24): no revision bump, no
		// audit row, never the funnel, which carries the stored id forward under the row lock
		UUID teaUuid = UUID.randomUUID();
		int updated;
		try {
			updated = repository.mintTeaUuid(orgUuid, teaUuid.toString());
		} catch (DataIntegrityViolationException e) {
			log.error("The TEA id of organization " + orgUuid + " could not be assigned", e);
			throw new RelizaException("the TEA id of organization " + orgUuid + " could not be assigned: "
					+ e.getMostSpecificCause().getMessage());
		}
		// the request's or the transaction's managed instance must read the id from here on
		if (null != entityManager) entityManager.refresh(org);
		if (1 == updated) {
			log.info("TEA id minted for organization " + orgUuid + ": " + teaUuid);
			return teaUuid;
		}
		UUID stored = OrganizationData.orgDataFromDbRecord(org).getTeaUuid();
		if (null != stored) return stored;
		throw new RelizaException("Organization not found: " + orgUuid);
	}

	/**
	 * Replace the org's global PR-validation trigger rule list. Persistence-only:
	 * the caller is responsible for validating each rule (regex compile, name
	 * uniqueness, integration scope/capability) -- typically the SAAS-only
	 * {@code OrgValidationTriggerService.setRules}, which handles those checks
	 * before delegating here. Lives on the shared service so the data field
	 * round-trip stays in one place; the validation that gates writes lives in
	 * the SAAS layer per the {@code saas <- oss <- shared} layering rule.
	 */
	@Transactional
	public OrganizationData setGlobalPrValidationTriggerRules(UUID orgUuid,
			List<OrganizationData.GlobalPrValidationTriggerRule> validatedRules, WhoUpdated wu)
			throws RelizaException {
		Organization org = getOrganizationService.getOrganization(orgUuid)
				.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
		OrganizationData od = OrganizationData.orgDataFromDbRecord(org);
		od.setGlobalPrValidationTriggerRules(validatedRules == null ? new java.util.LinkedList<>() : validatedRules);
		Organization saved = saveOrganization(org, Utils.dataToRecord(od), wu);
		return OrganizationData.orgDataFromDbRecord(saved);
	}

	/**
	 * Replace the org's global approval-policy assignment rule list.
	 * Persistence-only: the caller is responsible for validating each
	 * rule (regex compile, name uniqueness, policy exists in same org) --
	 * typically the SAAS-only {@code OrgApprovalPolicyService.setRules},
	 * which handles those checks before delegating here. Lives on the
	 * shared service so the data field round-trip stays in one place;
	 * the validation that gates writes lives in the SAAS layer per the
	 * {@code saas <- oss <- shared} layering rule.
	 */
	@Transactional
	public OrganizationData setGlobalApprovalPolicyRules(UUID orgUuid,
			List<OrganizationData.GlobalApprovalPolicyRule> validatedRules, WhoUpdated wu)
			throws RelizaException {
		Organization org = getOrganizationService.getOrganization(orgUuid)
				.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
		OrganizationData od = OrganizationData.orgDataFromDbRecord(org);
		od.setGlobalApprovalPolicyRules(validatedRules == null ? new java.util.LinkedList<>() : validatedRules);
		Organization saved = saveOrganization(org, Utils.dataToRecord(od), wu);
		return OrganizationData.orgDataFromDbRecord(saved);
	}

	/**
	 * Replace the org's action-guard list. Persistence-only, same division as the
	 * approval-policy rules above: validation (regex, CEL, name uniqueness) lives in the SAAS
	 * layer because guards are a Pro feature, while the data field round-trip stays here.
	 */
	@Transactional
	public OrganizationData setActionGuards(UUID orgUuid, List<io.reliza.model.ActionGuard> validatedGuards,
			WhoUpdated wu) throws RelizaException {
		Organization org = getOrganizationService.getOrganization(orgUuid)
				.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
		OrganizationData od = OrganizationData.orgDataFromDbRecord(org);
		OrganizationData.Settings settings = od.getSettings() == null
				? new OrganizationData.Settings() : od.getSettings();
		settings.setActionGuards(validatedGuards == null ? new java.util.LinkedList<>() : validatedGuards);
		od.setSettings(settings);
		Organization saved = saveOrganization(org, Utils.dataToRecord(od), wu);
		return OrganizationData.orgDataFromDbRecord(saved);
	}

	/**
	 * Record a task-key prefix claim (board-documents.md D9). Persistence only: the caller holds
	 * the org's AGENT_TASK_PREFIXES lock and read the registry under it, fresh (TPF-35). One
	 * statement on the one registry key, put-if-absent ({@link OrganizationRepository#recordTaskPrefixClaim}),
	 * so it can erase neither a committed claim nor any other organization field; no revision, no
	 * audit row, and {@code wu} is not written (the claim carries its own board and date; the board
	 * row records the prefix with its own who-updated). The request's managed copy of the
	 * organization is refreshed afterwards, so every later reader, and any later whole-record save
	 * in the request, sees the claim.
	 */
	@Transactional
	public void recordTaskPrefixClaim(UUID orgUuid, String prefix, UUID board, WhoUpdated wu) throws RelizaException {
		String claim = Utils.OM.writeValueAsString(new OrganizationData.TaskPrefixClaim(board, ZonedDateTime.now()));
		if (0 == repository.recordTaskPrefixClaim(orgUuid, prefix, claim)) {
			throw new RelizaException("Organization not found: " + orgUuid);
		}
		Organization org = entityManager.find(Organization.class, orgUuid);
		if (null != org) entityManager.refresh(org);
	}

	/** Persist validated team-assignment rules (T2). Validation lives in
	 *  {@code OrgTeamAssignmentRuleService}; this only stores. */
	@Transactional
	public OrganizationData setGlobalTeamAssignmentRules(UUID orgUuid,
			List<OrganizationData.GlobalTeamAssignmentRule> validatedRules, WhoUpdated wu)
			throws RelizaException {
		Organization org = getOrganizationService.getOrganization(orgUuid)
				.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
		OrganizationData od = OrganizationData.orgDataFromDbRecord(org);
		od.setGlobalTeamAssignmentRules(validatedRules == null ? new LinkedList<>() : validatedRules);
		Organization saved = saveOrganization(org, Utils.dataToRecord(od), wu);
		return OrganizationData.orgDataFromDbRecord(saved);
	}

	/**
	 * Orgs with no BRANCH-GRAIN v3 watermark AND no {@code RELEASE} metrics_audit history -- vacuously
	 * complete (no re-scan transitions ever happened), eligible for immediate v3 certification by the
	 * repair sweep. A never-re-scanned org that still carries a stale legacy v1/v2 watermark in its
	 * settings JSONB is eligible too (the gate reads only the v3 watermark).
	 */
	public List<UUID> listOrgsEligibleForVacuousFindingChangeV3Certification(MetricsAudit.MetricsEntityType entityType) {
		return repository.findOrgsEligibleForVacuousFindingChangeV3Certification(entityType.name());
	}

	/**
	 * Certifies the org's BRANCH-GRAIN {@code finding_change_events_v3} (events-lite) backfill watermark at
	 * the CURRENT {@link io.reliza.service.FindingDimKey#KEY_VERSION} (v3 shares the {@code finding_dim}
	 * dimension). Called only when a full v3 backfill of the org completed with no per-release failures.
	 * Overwrites on re-run so a re-key backfill re-certifies at the new version.
	 */
	@Transactional
	public void certifyFindingChangeV3Backfill(UUID orgUuid, ZonedDateTime completedAt) {
		repository.certifyFindingChangeV3Backfill(orgUuid, completedAt.toInstant().toString(),
				FindingDimKey.KEY_VERSION);
	}
	
	private List<Organization> listAllOrganizations() {
		return repository.findAll();
	}
	
	public List<OrganizationData> listAllOrganizationData() {
		List<Organization> orgList = listAllOrganizations();
		return new ArrayList<>(transformOrgToOrgData(orgList));
	}
	
	private List<Organization> listOrganizationsById(Iterable<UUID> ids) {
		return (List<Organization>) repository.findAllById(ids);
	}
	
	public Collection<OrganizationData> listMyOrganizationData(UserData ud) {
		var orgList = ud.getOrganizations();
		return transformOrgToOrgData(listOrganizationsById(orgList));
	}
	
	private Collection<OrganizationData> transformOrgToOrgData (Collection<Organization> orgs) {
		return orgs.stream()
				.map(OrganizationData::orgDataFromDbRecord)
				.filter(od -> od.getStatus()== null || !od.getStatus().equals(StatusEnum.ARCHIVED))
				.collect(Collectors.toList());
	}

	public Optional<OrganizationData> getOrganizationDataFromEncryptedUUID(String encryptedUuidStr){
		String uuidStr = encryptionService.decrypt(encryptedUuidStr);
		UUID orgUUID = UUID.fromString(uuidStr);
		return getOrganizationService.getOrganizationData(orgUUID);
	}

	@Transactional
	public void removeNonAdminUsersFromOrg(UUID orgUuid, WhoUpdated wu) {
		List<UserData> users = userService.listUserDataByOrg(orgUuid);
		users.stream()
			.filter(ud -> !UserData.isOrgAdmin(ud, orgUuid))
			.forEach(u -> {
				Boolean thisUserRemoved	= userService.removeUserFromOrg(orgUuid, u.getUuid(), wu);
				if(!thisUserRemoved){
					log.error("Could not remove user " + u.getUuid().toString() + " from organization " + orgUuid.toString());
				}
			});
	}
	
	/**
	 * TPF-70: run one totals read in its own read-only transaction with the planner told to take
	 * the index paths of the org totals indexes migration (SET LOCAL enable_seqscan = off: the cost
	 * model does not see the detoasting a sequential scan pays when the organization owns most of a
	 * table), JIT off (the inflated estimate buys LLVM emission for a one-row result) and a 30 s
	 * statement timeout below the global one. SET LOCAL reverts at commit, so the pooled connection
	 * returns clean. Package-private so a test can read the settings through it.
	 */
	<T> T inTotalsReadTransaction(Supplier<T> read) {
		TransactionTemplate tx = new TransactionTemplate(transactionManager);
		tx.setReadOnly(true);
		return tx.execute(status -> {
			entityManager.createNativeQuery("SET LOCAL enable_seqscan = off").executeUpdate();
			entityManager.createNativeQuery("SET LOCAL jit = off").executeUpdate();
			entityManager.createNativeQuery("SET LOCAL statement_timeout = '30s'").executeUpdate();
			return read.get();
		});
	}

	/**
	 * The Statistics totals of the organization (TPF-139, store TPF-141): the five live counts through
	 * the TPF-70 wrapper, then the four nightly counts from the organization's own record data (the
	 * OrganizationData the caller already loaded: no second query). A cached count is null while
	 * pending; counted_at is the oldest instant of the non-null cached counts as an ISO-8601 UTC
	 * instant, or null when none is present. Never counts the four cached tables.
	 */
	public Map<String,Object> getNumericAnalytics(OrganizationData org) {
		UUID orgUuid = org.getUuid();
		Map<String, Object> analytics = new HashMap<>(
				inTotalsReadTransaction(() -> repository.getLiveNumericAnalytics(orgUuid.toString())));
		for (OrgTotalsTable table : OrgTotalsTable.values()) {
			analytics.put(table.getMapKey(), org.totalsCount(table));
		}
		analytics.put(OrgTotalsTable.COUNTED_AT_KEY, org.oldestTotalsCountedAt()
				.map(at -> DateTimeFormatter.ISO_INSTANT.format(at.toInstant())).orElse(null));

		// The three user figures add up to the organization's distinct ACTIVE members, each person counted
		// once at their highest level (UserRoleRules). The per-org rule does not promote a global
		// administrator, so one with no role here is users_without_role here.
		Map<String, RoleLevel> levelByPerson = orgUserLevels(orgUuid, userService.listUsersByOrg(orgUuid, false),
				userGroupService.getUserGroupsByOrganization(orgUuid));
		long writeUsers = levelByPerson.values().stream().filter(l -> l == RoleLevel.WRITE).count();
		long readUsers = levelByPerson.values().stream().filter(l -> l == RoleLevel.READ).count();
		long noRoleUsers = levelByPerson.values().stream().filter(l -> l == RoleLevel.NONE).count();
		
		analytics.put("admin_and_write_users", BigInteger.valueOf(writeUsers));
		analytics.put("read_only_users", BigInteger.valueOf(readUsers));
		analytics.put("users_without_role", BigInteger.valueOf(noRoleUsers));
		return analytics;
	}

	/**
	 * The role level of each person among the ACTIVE members of {@code org}, keyed by
	 * {@link UserRoleRules#personKey}: the highest level of a person's records ({@link #activeMembers}). Pure.
	 */
	public static Map<String, RoleLevel> orgUserLevels(UUID org, Collection<User> users, Collection<UserGroupData> groups) {
		Map<String, RoleLevel> levelByPerson = new HashMap<>();
		for (ActiveMember<User> m : activeMembers(org, users, UserData::dataFromRecord, groups)) {
			levelByPerson.merge(UserRoleRules.personKey(m.data()), UserRoleRules.levelOf(m.effective()), RoleLevel::max);
		}
		return levelByPerson;
	}

	/** An ACTIVE member of an organization: the caller's record, its data and its effective org permissions. */
	public record ActiveMember<T>(T source, UserData data, Set<UserPermission> effective) {}

	/**
	 * The ACTIVE members of {@code org} among {@code users}, each with their own permissions merged with
	 * their groups' ({@link #combinePermissions}), in the order given. Every per-person count of an
	 * organization's members by role walks its members through this. Pure.
	 */
	public static <T> List<ActiveMember<T>> activeMembers(UUID org, Collection<T> users, Function<T, UserData> dataOf,
			Collection<UserGroupData> groups) {
		Map<UUID, List<Set<UserPermission>>> groupSetsByUser = new HashMap<>();
		if (null != groups) {
			for (UserGroupData g : groups) {
				Set<UUID> members = g.getAllUsers();
				if (null == members) continue;
				for (UUID u : members) groupSetsByUser.computeIfAbsent(u, k -> new ArrayList<>()).add(g.getOrgPermissions(org));
			}
		}
		List<ActiveMember<T>> out = new ArrayList<>();
		if (null == users) return out;
		for (T u : users) {
			UserData ud = dataOf.apply(u);
			if (ud.getStatus() != null && ud.getStatus() != UserStatus.ACTIVE) continue;
			Set<UserPermission> effective = combinePermissions(ud.getOrgPermissions(org), org,
					groupSetsByUser.getOrDefault(ud.getUuid(), List.of())).getOrgPermissionsAsSet(org);
			out.add(new ActiveMember<>(u, ud, effective));
		}
		return out;
	}

	public Optional<UserPermission> obtainUserOrgPermission(UserData ud, UUID org) {
		Optional<UserPermission> oup = ud.getPermission(org, PermissionScope.ORGANIZATION, org);
		Set<String> approvals = (oup.isPresent() && null != oup.get().getApprovals()) ? new HashSet<>(oup.get().getApprovals()) : new HashSet<>();
		if (!(oup.isPresent() && oup.get().getType() == PermissionType.ADMIN)) {
			var userGroups = userGroupService.getUserGroupsByUserAndOrg(ud.getUuid(), org);
			if (null != userGroups && !userGroups.isEmpty()) {
				var ugIter = userGroups.iterator();
				while (ugIter.hasNext() && (oup.isEmpty() || oup.get().getType() != PermissionType.ADMIN)) {
					var ugd = ugIter.next();
					Optional<UserPermission> oupFromGroup = ugd.getPermission(PermissionScope.ORGANIZATION, org);
					if (oupFromGroup.isPresent() && null != oupFromGroup.get().getApprovals()) approvals.addAll(oupFromGroup.get().getApprovals());
					if (oupFromGroup.isPresent() && (oup.isEmpty() || oupFromGroup.get().getType().ordinal() > oup.get().getType().ordinal())) {
						oup = oupFromGroup;
					}
				}
			}
		}
		return oup;
	}
	
	/**
	 * Returns combined permissions for a user in an org, merging user's own permissions
	 * with permissions inherited from user groups.
	 * When the same scope/object exists in multiple sources, the higher permission type wins
	 * and functions/approvals are merged (union).
	 * @param ud user data
	 * @param org organization UUID
	 * @return merged Permissions object
	 */
	public UserPermission.Permissions obtainCombinedUserOrgPermissions(UserData ud, UUID org) {
		var userGroups = userGroupService.getUserGroupsByUserAndOrg(ud.getUuid(), org);
		return obtainCombinedUserOrgPermissions(ud, org, userGroups);
	}

	private UserPermission.Permissions obtainCombinedUserOrgPermissions(UserData ud, UUID org,
			Collection<UserGroupData> preloadedUserGroups) {
		List<Set<UserPermission>> groupSets = null == preloadedUserGroups ? List.of()
				: preloadedUserGroups.stream().map(g -> g.getOrgPermissions(org)).toList();
		return combinePermissions(ud.getOrgPermissions(org), org, groupSets);
	}

	/**
	 * The one merge loop for effective permissions (TPF-91): seeds with {@code own}, then for every
	 * permission of every group set on the same (org, scope, object) the higher {@code PermissionType}
	 * wins and functions and approvals are unioned; a permission no earlier source holds is added.
	 * Users merge their user groups through it; FREEFORM API keys merge their API key groups
	 * (AuthorizationService.keyPermissions, the declarative demand side and the approval vote).
	 * The inputs are not modified: every entry of the result is a new permission.
	 * @param own the holder's own permissions (null is read as none)
	 * @param org organization UUID (kept for the call shape; entries carry their own org)
	 * @param groupSets the permission sets of the holder's groups (null is read as none)
	 * @return merged Permissions object
	 */
	public static UserPermission.Permissions combinePermissions(Set<UserPermission> own, UUID org,
			Collection<Set<UserPermission>> groupSets) {
		UserPermission.Permissions combined = new UserPermission.Permissions();
		// seed with the holder's own permissions for this org
		if (null != own) {
			for (UserPermission up : own) {
				combined.setPermission(up.getOrg(), up.getScope(), up.getObject(), up.getType(), up.getFunctions(), up.getApprovals());
			}
		}
		// merge in permissions from groups
		if (null != groupSets && !groupSets.isEmpty()) {
			for (Set<UserPermission> groupPermissions : groupSets) {
				if (null == groupPermissions) continue;
				for (UserPermission gp : groupPermissions) {
					var existing = combined.getPermission(gp.getOrg(), gp.getScope(), gp.getObject());
					if (existing.isPresent()) {
						var ex = existing.get();
						// take the higher permission type
						var higherType = ex.getType().ordinal() >= gp.getType().ordinal()
								? ex.getType() : gp.getType();
						// merge functions
						Set<UserPermission.PermissionFunction> mergedFunctions = new LinkedHashSet<>();
						if (null != ex.getFunctions()) mergedFunctions.addAll(ex.getFunctions());
						if (null != gp.getFunctions()) mergedFunctions.addAll(gp.getFunctions());
						// merge approvals
						Set<String> mergedApprovals = new LinkedHashSet<>();
						if (null != ex.getApprovals()) mergedApprovals.addAll(ex.getApprovals());
						if (null != gp.getApprovals()) mergedApprovals.addAll(gp.getApprovals());
						combined.setPermission(gp.getOrg(), gp.getScope(), gp.getObject(), higherType, mergedFunctions, mergedApprovals);
					} else {
						combined.setPermission(gp.getOrg(), gp.getScope(), gp.getObject(), gp.getType(), gp.getFunctions(), gp.getApprovals());
					}
				}
			}
		}
		return combined;
	}
	
	/**
	 * The refusal when the invitation committed but the email to the invitee was not confirmed as sent
	 * (FDAW-262, REQ-394); tests compare against it.
	 */
	public static final String INVITE_MAIL_NOT_SENT = "The invitation was saved, but the email to the invitee could not be confirmed as sent. "
			+ "The pending invitation stays usable until it expires: check the email settings and send the invitation again, or cancel it.";

	/** What the committed write of inviteUserToOrganization hands to the sends after commit (FDAW-262). */
	private record InviteWrite (OrganizationData od, String orgName, String urlSafeKey, List<String> adminEmails) {}

	/**
	 * Adds email to the list of invitees for organization
	 * Email must be pre-validated before passing to this method
	 * Then sends actual email to invitee with full secret.
	 * FDAW-262: the invitation is written in its own REQUIRES_NEW transaction and mailed only after it has
	 * committed; when the invitee mail cannot be built or is not confirmed as sent the call answers
	 * INVITE_MAIL_NOT_SENT with the invitation kept pending, and the admin notice is best effort.
	 * Must not be called while holding the seat lock (LicenseSeatService: a REQUIRES_NEW transaction opened
	 * while the lock is held must never reach beginSeatChange).
	 * @param org - organization uuid
	 * @param userEmail
	 * @param type - PermissionType
	 * @param wu - WhoUpdated
	 * @return modified OrganizationData with new invitee or updated previous invitee record
	 * @throws RelizaException INVITE_MAIL_NOT_SENT when the invitation is saved but its email is not confirmed as sent
	 */
	public OrganizationData inviteUserToOrganization (UUID org, String userEmail, PermissionType type, WhoUpdated wu) throws RelizaException {
		TransactionTemplate tx = new TransactionTemplate(transactionManager);
		tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		InviteWrite w = tx.execute(status -> writeInvitation(org, userEmail, type, wu));
		// part B, after the commit: every step that can throw is inside the invitee try (failure: named refusal)
		// or the notice try (failure: WARN, the call succeeds); no log line carries an address or the secret
		BrandingPreset branding = null;
		boolean sent;
		try {
			branding = brandingService.current().values();
			EmailText invite = BrandedEmailText.invite(branding, relizaConfigProps.getBaseuri(), w.orgName(), w.urlSafeKey());
			sent = emailService.sendEmail(List.of(userEmail), invite.subject(), "text/html", invite.body());
		} catch (RuntimeException e) {
			log.error("Invitation email for org {} could not be built or sent: {}", w.od().getUuid(), e.getClass().getName());
			sent = false;
		}
		if (!sent) {
			log.error("Invitation for org {} saved, email to the invitee not confirmed as sent; the invitation stays pending", w.od().getUuid());
			throw new RelizaException(INVITE_MAIL_NOT_SENT);
		}
		// FDAW-259: the admin notice is a courtesy copy; FDAW-262: best effort, never fails the invitation
		if (!w.adminEmails().isEmpty()) {
			try {
				EmailText notice = BrandedEmailText.adminInviteNotice(branding, w.orgName(), wu.getLastUpdatedBy(), type);
				if (!emailService.sendEmail(w.adminEmails(), notice.subject(), "text/html", notice.body())) {
					log.warn("Invitation admin notice for org {} not confirmed as sent", w.od().getUuid());
				}
			} catch (RuntimeException e) {
				log.warn("Invitation admin notice for org {} could not be built or sent: {}", w.od().getUuid(), e.getClass().getName());
			}
		}
		return w.od();
	}

	/** Part A of inviteUserToOrganization, inside its REQUIRES_NEW transaction: the seat check, the write and the admin addresses; no mail. */
	private InviteWrite writeInvitation (UUID org, String userEmail, PermissionType type, WhoUpdated wu) {
		// license seats (TPF-167, P8): the lock first, then the invitee judged as max(current, type) before the
		// org row UPDATE; outside the catch-all below so the refusal reaches the inviting admin as it is.
		// An invitation reserves no seat: the join judges again.
		SeatGate.Change seats = seatGate.beginSeatChange();
		seatGate.assertWouldFit(seats, null == userEmail ? null : userEmail.toLowerCase(Locale.ROOT), type);
		// we generate secret first, then store hash in the database
		try {
			OrganizationData od = getOrganizationService.getOrganizationData(org).get();

			StringBuilder keyBuilder = new StringBuilder();
			for (int i=0; i<2; i++) {
				keyBuilder.append(KeyGenerators.string().generateKey());
			}
			String key = keyBuilder.toString();
			// encrypt org uuid and attach to the key
			String orgUuidStr = od.getUuid().toString();
			key = encryptionService.encrypt(orgUuidStr) + CommonVariables.JOIN_SECRET_SEPARATOR + key;
			String urlSafeKey = URLEncoder.encode(key, StandardCharsets.UTF_8.toString());
			Argon2PasswordEncoder encoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
			String secret = encoder.encode(urlSafeKey);
			od.addInvitee(secret, type, userEmail, wu.getLastUpdatedBy());
			Organization o = saveOrganization(getOrganizationService.getOrganization(od.getUuid()).get(), Utils.dataToRecord(od), wu);
			// FDAW-259: an admin address the check refuses is skipped (count only in the log, never an address),
			// and an empty list is not sent
			List<String> allAdminEmails = userService.listOrgAdminUsersDataByOrg(od.getUuid()).stream()
					.map(admin -> admin.getEmail()).toList();
			List<String> adminEmails = allAdminEmails.stream().filter(EmailAddresses::isAcceptable).toList();
			if (adminEmails.size() < allAdminEmails.size()) {
				log.warn("Invitation admin notice for org {}: {} admin address(es) skipped, not a valid email address",
						od.getUuid(), allAdminEmails.size() - adminEmails.size());
			}
			return new InviteWrite(OrganizationData.orgDataFromDbRecord(o), od.getName(), urlSafeKey, adminEmails);
		} catch (Exception e) {
			log.error("Exception when inviting user to organization", e);
			throw new RuntimeException("could not invite user to organization");
		}
	}
	
	@Transactional
	public Optional<UserData> joinUserToOrganization (String secret, UserData ud) throws RelizaException {
		Optional<UserData> oud = Optional.empty();
		// resolve org uuid from secret
		String[] splitSecret = secret.split(CommonVariables.JOIN_SECRET_SEPARATOR);
		String orgUuidStr = encryptionService.decrypt(splitSecret[0]);
		UUID orgUuid = UUID.fromString(orgUuidStr);
		// license seats (TPF-167, P9): the lock before the org row lock (D4 lock order, F-3);
		// injectNewOrgDetailsToUser reuses the handle and judges the membership after its save
		seatGate.beginSeatChange();
		// TPF-48: the row locked and refreshed, so a join that read before an archive committed waits
		// for it and sees ARCHIVED, and the save below writes from the committed row
		Optional<Organization> oorg = repository.findByIdWriteLocked(orgUuid);
		if (oorg.isPresent()) {
			Organization org = oorg.get();
			entityManager.refresh(org);
			OrganizationData od = OrganizationData.orgDataFromDbRecord(org);
			if (StatusEnum.ARCHIVED == od.getStatus()) throw new RelizaException("Invitation expired");
			Optional<InvitedObject> oio = od.resolveInvitee(secret);
			if (oio.isPresent()) {
				if (ZonedDateTime.now().isAfter(oio.get().getChallengeExpiry())) {
					throw new RelizaException("Invitation expired");
				}
				if (!(oio.get().getEmail().equalsIgnoreCase(ud.getEmail()))) {
					throw new RelizaException("Please log in with invited account or ask to resend invitation to your primary account email");
				}
				UserData whoInvitedUserData = userService.getUserData(oio.get().getWhoInvited()).get();
				ud = userService.injectNewOrgDetailsToUser(ud, oio.get(), org.getUuid(), WhoUpdated.getWhoUpdated(whoInvitedUserData));
				// now need to save organization data to persist that invitee object was consumed
				// set modifier to the invited user this time, not to the one who invited
				saveOrganization(org, Utils.dataToRecord(od), WhoUpdated.getWhoUpdated(ud));
				oud = Optional.of(ud);

				userService.sendEmailToOrgAdminsOnUserJoined(od, ud.getUuid(), oio.get().getType());
			}
		}
		return oud;
	}
	
	/**
	 * Removes email from the list of invitees for organization
	 * Email must be pre-validated before passing to this method
	 * @param org - organization UUID, not null
	 * @param userEmail
	 * @param wu - WhoUpdated
	 * @return modified OrganizationData updated invitee record
	 */
	@Transactional
	public OrganizationData removeInvitedUserFromOrganization (@NonNull UUID org, @NonNull String userEmail, @NonNull WhoUpdated wu) {
		try {
			OrganizationData od = getOrganizationService.getOrganizationData(org).get();
			od.removeInvitee(userEmail, wu.getLastUpdatedBy());
			Organization o = saveOrganization(getOrganizationService.getOrganization(od.getUuid()).get(), Utils.dataToRecord(od), wu);
			od = OrganizationData.orgDataFromDbRecord(o);
			return od;
		} catch (Exception e) {
			log.error("Exception when removing invited user from organization", e);
			throw new RuntimeException("could not remove user from organization");
		}
	}


	public Boolean isBomDiffAlertEnabled(UUID org) {
		return true;
	}
	
	/**
	 * Updates organization terminology settings
	 * @param orgUuid organization UUID
	 * @param featureSetLabel custom label for Feature Set (null to use default)
	 * @param wu who updated
	 * @return updated OrganizationData
	 */
	@Transactional
	public OrganizationData updateTerminology(@NonNull UUID orgUuid, String featureSetLabel, @NonNull WhoUpdated wu) {
		try {
			OrganizationData od = getOrganizationService.getOrganizationData(orgUuid)
					.orElseThrow(() -> new IllegalArgumentException("Organization not found: " + orgUuid));
			
			// Get or create terminology object
			OrganizationData.Terminology terminology = od.getTerminology();
			if (terminology == null) {
				terminology = new OrganizationData.Terminology();
			}
			
			// Sanitize and set feature set label
			String sanitizedLabel = OrganizationData.sanitizeTerminologyInput(featureSetLabel);
			if (sanitizedLabel != null) {
				terminology.setFeatureSetLabel(sanitizedLabel);
			} else {
				// Reset to default if null/empty input
				terminology.setFeatureSetLabel(OrganizationData.DEFAULT_FEATURE_SET_LABEL);
			}
			
			od.setTerminology(terminology);
			
			Organization org = getOrganizationService.getOrganization(orgUuid)
					.orElseThrow(() -> new IllegalStateException("Organization entity not found: " + orgUuid));
			Organization savedOrg = saveOrganization(org, Utils.dataToRecord(od), wu);
			return OrganizationData.orgDataFromDbRecord(savedOrg);
		} catch (IllegalArgumentException e) {
			throw e;
		} catch (Exception e) {
			log.error("Exception when updating organization terminology", e);
			throw new RuntimeException("Could not update organization terminology");
		}
	}

	/**
	 * Updates the ignore violation settings for an organization.
	 * Validates that all provided patterns are valid Java regex. Each list is a
	 * patch: null leaves the stored list unchanged, an empty list clears it.
	 * 
	 * @param orgUuid organization UUID
	 * @param licenseViolationRegexIgnore list of regex patterns for license violations to ignore; null = unchanged
	 * @param securityViolationRegexIgnore list of regex patterns for security violations to ignore; null = unchanged
	 * @param operationalViolationRegexIgnore list of regex patterns for operational violations to ignore; null = unchanged
	 * @param wu who updated
	 * @return updated OrganizationData
	 */
	@Transactional
	public OrganizationData updateIgnoreViolation(@NonNull UUID orgUuid, 
			List<String> licenseViolationRegexIgnore,
			List<String> securityViolationRegexIgnore,
			List<String> operationalViolationRegexIgnore,
			@NonNull WhoUpdated wu) {
		try {
			OrganizationData od = getOrganizationService.getOrganizationData(orgUuid)
					.orElseThrow(() -> new IllegalArgumentException("Organization not found: " + orgUuid));
			
			if (null == licenseViolationRegexIgnore && null == securityViolationRegexIgnore
					&& null == operationalViolationRegexIgnore) {
				return od; // nothing to change: no write, no revision
			}

			// Validate the regex patterns that are new against the stored lists
			try {
				validateIgnoreViolation(licenseViolationRegexIgnore, securityViolationRegexIgnore,
						operationalViolationRegexIgnore, od.getIgnoreViolation());
			} catch (RelizaException e) {
				throw new IllegalArgumentException(e.getMessage());
			}
			
			// Get or create ignoreViolation object
			OrganizationData.IgnoreViolation ignoreViolation = od.getIgnoreViolation();
			if (ignoreViolation == null) {
				ignoreViolation = new OrganizationData.IgnoreViolation();
			}
			
			// Null leaves the stored list unchanged; an empty list clears it
			if (null != licenseViolationRegexIgnore) {
				ignoreViolation.setLicenseViolationRegexIgnore(licenseViolationRegexIgnore);
			}
			if (null != securityViolationRegexIgnore) {
				ignoreViolation.setSecurityViolationRegexIgnore(securityViolationRegexIgnore);
			}
			if (null != operationalViolationRegexIgnore) {
				ignoreViolation.setOperationalViolationRegexIgnore(operationalViolationRegexIgnore);
			}
			
			od.setIgnoreViolation(ignoreViolation);
			
			Organization org = getOrganizationService.getOrganization(orgUuid)
					.orElseThrow(() -> new IllegalStateException("Organization entity not found: " + orgUuid));
			Organization savedOrg = saveOrganization(org, Utils.dataToRecord(od), wu);
			return OrganizationData.orgDataFromDbRecord(savedOrg);
		} catch (IllegalArgumentException e) {
			throw e;
		} catch (Exception e) {
			log.error("Exception when updating organization ignore violation settings", e);
			throw new RuntimeException("Could not update organization ignore violation settings");
		}
	}

	/**
	 * Writes the organization level of the FDA premarket (preview) switch (FDAW-164 3.2): the plain
	 * read-modify-save of {@link #updateSettings}, and the transition logged after the commit with the actor's
	 * uuid only, as the second confirmer's is. The instance level is checked by the caller
	 * ({@code FdaPremarketSwitchService.setOn}).
	 *
	 * @return the updated organization
	 */
	@Transactional
	public OrganizationData setFdaPremarketOn(@NonNull UUID orgUuid, boolean on, @NonNull WhoUpdated wu)
			throws RelizaException {
		OrganizationData od = getOrganizationService.getOrganizationData(orgUuid)
				.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
		OrganizationData.Settings settings = null == od.getSettings() ? new OrganizationData.Settings()
				: od.getSettings();
		boolean wasOn = settings.isFdaPremarketSwitchedOn();
		settings.setFdaPremarketOn(on);
		od.setSettings(settings);
		Organization org = getOrganizationService.getOrganization(orgUuid)
				.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
		Organization savedOrg = saveOrganization(org, Utils.dataToRecord(od), wu);
		if (wasOn != on) {
			TxUtils.afterCommitOrNow(() -> log.info("FDA_PREMARKET_ON changed for org {}: {} -> {} by user {}",
					orgUuid, wasOn, on, wu.getLastUpdatedBy()));
		}
		return OrganizationData.orgDataFromDbRecord(savedOrg);
	}

	/**
	 * Writes the organization's package registry hash setting (FDAW-168 3.7): the plain read-modify-save of
	 * {@link #setFdaPremarketOn}, the transition logged after the commit with the actor's uuid only. The instance
	 * switch and the patterns are checked by the caller ({@code RegistryHashService.setSettings}).
	 *
	 * @return the updated organization
	 */
	@Transactional
	public OrganizationData setRegistryHashSettings(@NonNull UUID orgUuid, @NonNull RegistryHashOrgSettings value,
			@NonNull WhoUpdated wu) throws RelizaException {
		OrganizationData od = getOrganizationService.getOrganizationData(orgUuid)
				.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
		OrganizationData.Settings settings = null == od.getSettings() ? new OrganizationData.Settings()
				: od.getSettings();
		boolean wasOn = null != settings.getRegistryHashes() && settings.getRegistryHashes().isOn();
		settings.setRegistryHashes(value);
		od.setSettings(settings);
		Organization org = getOrganizationService.getOrganization(orgUuid)
				.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
		Organization savedOrg = saveOrganization(org, Utils.dataToRecord(od), wu);
		boolean on = value.isOn();
		int patterns = value.patternsOrEmpty().size();
		TxUtils.afterCommitOrNow(() -> log.info("REGISTRY_HASHES changed for org {}: {} -> {}, {} skip patterns, by user {}",
				orgUuid, wasOn, on, patterns, wu.getLastUpdatedBy()));
		return OrganizationData.orgDataFromDbRecord(savedOrg);
	}

	/**
	 * Updates organization settings from the given patch. Null fields on the patch are ignored
	 * (leave the existing value unchanged). INHERIT on branchSuffixMode is invalid here.
	 *
	 * @param orgUuid organization UUID
	 * @param settingsPatch settings patch; must be non-null (use an empty Settings for a no-op)
	 * @param wu who updated
	 * @return updated OrganizationData
	 */
	@Transactional
	public OrganizationData updateSettings(@NonNull UUID orgUuid, @NonNull OrganizationData.Settings settingsPatch,
			@NonNull WhoUpdated wu) throws RelizaException {
		try {
			BranchSuffixMode branchSuffixMode = settingsPatch.getBranchSuffixMode();
			if (branchSuffixMode == BranchSuffixMode.INHERIT) {
				throw new RelizaException("INHERIT is not a valid branchSuffixMode for organization settings");
			}
			OrganizationData od = getOrganizationService.getOrganizationData(orgUuid)
					.orElseThrow(() -> new IllegalArgumentException("Organization not found: " + orgUuid));

			// Get or create settings object
			OrganizationData.Settings settings = od.getSettings();
			if (settings == null) {
				settings = new OrganizationData.Settings();
			}

			if (settingsPatch.getJustificationMandatory() != null) {
				settings.setJustificationMandatory(settingsPatch.getJustificationMandatory());
			}

			if (branchSuffixMode != null) {
				settings.setBranchSuffixMode(branchSuffixMode);
			}

			if (settingsPatch.getVexComplianceFramework() != null) {
				settings.setVexComplianceFramework(settingsPatch.getVexComplianceFramework());
			}

			if (settingsPatch.getDeclarativePrune() != null) {
				settings.setDeclarativePrune(settingsPatch.getDeclarativePrune());
			}
			// PATCH, same as every field above and same as the attestation write: omitted
			// leaves the stored value alone, supplied-blank clears it to null.
			applyProse(settingsPatch.getFdaAssessmentNarrative(), settings::setFdaAssessmentNarrative,
					"fdaAssessmentNarrative");
			applyProse(settingsPatch.getFdaPatchesMayCeaseStatement(), settings::setFdaPatchesMayCeaseStatement,
					"fdaPatchesMayCeaseStatement");
			applyProse(settingsPatch.getFdaRiskTransferProcessRef(), settings::setFdaRiskTransferProcessRef,
					"fdaRiskTransferProcessRef");
			applyProse(settingsPatch.getFdaRiskIncreasesNotice(), settings::setFdaRiskIncreasesNotice,
					"fdaRiskIncreasesNotice");
			applyDeclaredLicense(settingsPatch, settings);

			if (settingsPatch.getDefaultView() != null) {
				settings.setDefaultView(settingsPatch.getDefaultView());
			}

			Integer retentionDays = settingsPatch.getNotificationRetentionDays();
			if (retentionDays != null) {
				if (retentionDays < OrganizationData.Settings.NOTIFICATION_RETENTION_DAYS_MIN
						|| retentionDays > OrganizationData.Settings.NOTIFICATION_RETENTION_DAYS_MAX) {
					throw new RelizaException("notificationRetentionDays must be between "
							+ OrganizationData.Settings.NOTIFICATION_RETENTION_DAYS_MIN + " and "
							+ OrganizationData.Settings.NOTIFICATION_RETENTION_DAYS_MAX + " days");
				}
				settings.setNotificationRetentionDays(retentionDays);
			}

			Integer idleHours = settingsPatch.getAgentSessionIdleCloseHours();
			if (idleHours != null) {
				if (idleHours < OrganizationData.Settings.AGENT_SESSION_IDLE_CLOSE_HOURS_MIN
						|| idleHours > OrganizationData.Settings.AGENT_SESSION_IDLE_CLOSE_HOURS_MAX) {
					throw new RelizaException("agentSessionIdleCloseHours must be between "
							+ OrganizationData.Settings.AGENT_SESSION_IDLE_CLOSE_HOURS_MIN + " and "
							+ OrganizationData.Settings.AGENT_SESSION_IDLE_CLOSE_HOURS_MAX + " hours");
				}
				settings.setAgentSessionIdleCloseHours(idleHours);
			}

			// Bounded here rather than in the data fetcher so every write path validates. Zero or a
			// negative count would make every review item index unpublishable, with the refusal
			// pointing at the document rather than at the setting that caused it; the upper bound is
			// arbitrary but keeps a typo from turning a priority scale into something no reviewer
			// can reason about.
			Integer priorityLevels = settingsPatch.getReviewItemPriorityLevels();
			if (priorityLevels != null) {
				if (priorityLevels < 1 || priorityLevels > OrganizationData.MAX_REVIEW_ITEM_PRIORITY_LEVELS) {
					throw new RelizaException("reviewItemPriorityLevels must be between 1 and "
							+ OrganizationData.MAX_REVIEW_ITEM_PRIORITY_LEVELS + ", got " + priorityLevels);
				}
				settings.setReviewItemPriorityLevels(priorityLevels);
			}

			// PATCH-shaped like the prose slots: null leaves the stored value alone, a supplied
			// value sets it. There is no "clear" -- the enum's two members already express
			// both states, and null on the wire means "not part of this patch".
			//
			// Logged explicitly, old -> new. Org changes are audited by snapshotting the whole
			// prior row (saveOrganization -> createAndSaveAuditRecord), so the history IS
			// recoverable -- but recovering it means diffing two JSONB blobs, and this is a
			// content control on what leaves the system. Someone asking "when did exports
			// start carrying attestations, and who turned them on" should find one line.
			if (null != settingsPatch.getSupportInjection()) {
				SupportInjectionSetting was = settings.getSupportInjectionOrDefault();
				SupportInjectionSetting now = settingsPatch.getSupportInjection();
				// Written UNCONDITIONALLY once supplied, matching branchSuffixMode,
				// vexComplianceFramework and applySidPurlPatch above. An earlier revision
				// guarded the write on was != now, which meant an operator explicitly sending
				// DISABLED to an org that had never set the field got no write AND no log
				// line -- because null already reads as DISABLED. Harmless for behaviour,
				// but it silently declined to record a deliberate action.
				settings.setSupportInjection(now);
				// Logged only on a real transition, and only the ACTOR'S UUID: WhoUpdated is a
				// Lombok @Data, so logging it whole renders lastUpdatedIp into the log. The
				// one actor-logging precedent in this tree logs the uuid alone. Written after the
				// commit, so a rolled-back change leaves no line (FDAW-18, F-19).
				if (was != now) {
					TxUtils.afterCommitOrNow(() -> log.info("SUPPORT_INJECTION changed for org {}: {} -> {} by user {}",
							orgUuid, was, now, wu.getLastUpdatedBy()));
				}
			}

			// The second confirmer of a package (FDAW-1 O4): a patch that omits it leaves it alone, and
			// the transition is logged as the support injection's is, after the commit, actor's uuid only.
			if (null != settingsPatch.getSubmissionSecondConfirmer()) {
				boolean wasOn = settings.isSubmissionSecondConfirmerOn();
				boolean nowOn = settingsPatch.getSubmissionSecondConfirmer();
				settings.setSubmissionSecondConfirmer(nowOn);
				if (wasOn != nowOn) {
					TxUtils.afterCommitOrNow(() -> log.info("SUBMISSION_SECOND_CONFIRMER changed for org {}: {} -> {} by user {}",
							orgUuid, wasOn, nowOn, wu.getLastUpdatedBy()));
				}
			}

			applySidPurlPatch(settings, settingsPatch);

			// TPF-167 (TPF-165 D6): PATCH-shaped; null leaves the stored value, read on the default org only.
			if (null != settingsPatch.getSsoUsersWithoutRole()) {
				settings.setSsoUsersWithoutRole(settingsPatch.getSsoUsersWithoutRole());
			}


			od.setSettings(settings);
			
			Organization org = getOrganizationService.getOrganization(orgUuid)
					.orElseThrow(() -> new IllegalStateException("Organization entity not found: " + orgUuid));
			Organization savedOrg = saveOrganization(org, Utils.dataToRecord(od), wu);
			return OrganizationData.orgDataFromDbRecord(savedOrg);
		} catch (RelizaException e) {
			throw e;
		} catch (IllegalArgumentException | IllegalStateException e) {
			// Preserve the specific message (e.g. "Organization not found: <uuid>") so
			// operators see the actual problem instead of the generic catch-all below.
			throw new RelizaException(e.getMessage());
		} catch (Exception e) {
			log.error("Exception when updating organization settings", e);
			throw new RelizaException("Could not update organization settings");
		}
	}

	/**
	 * One prose field of the FDA document set, under this codebase's existing PATCH
	 * contract: OMITTED (null) leaves the stored value alone, SUPPLIED-BLANK is a
	 * deliberate CLEAR, and anything else is trimmed and stored.
	 *
	 * <p>Same BLANK-VS-OMITTED rule as the attestation write
	 * ({@code SbomComponentService.applySupport}, via {@code blankToNull}); this one also
	 * strips, which that one does not. Deliberately not a second idiom for the same thing --
	 * an earlier revision here refused blanks and reserved clearing for a future
	 * {@code clearFdaProse} list, which is one contract too many for one codebase.
	 *
	 * <p>Blank normalises to NULL rather than to an empty string, so storage never holds
	 * whitespace that a later reader would have to re-check. That keeps the document
	 * generator's "required slot is missing" test a null test.
	 *
	 * <p>Refusing a blank was also worse for the operator: someone who empties a wrong
	 * risk-transfer reference and saves would be told nothing while the stale value
	 * survived -- and the generator would later ship it into a patient-facing document.
	 * That is precisely the fabrication the empty-slot block exists to prevent.
	 */
	private static void applyProse(String value, Consumer<String> setter,
			String fieldName) throws RelizaException {
		if (null == value) return;
		// Bound and blank-to-null live in FdaProse, which the per-release narrative override
		// shares. The OMITTED check stays here because it is what decides whether the setter
		// runs at all -- FdaProse returns null both for "omitted" and for "cleared", and only
		// this caller knows those must behave differently.
		setter.accept(FdaProse.normalize(value, fieldName));
	}

	/**
	 * The organization's default declared licence (SCORE-39 ADR-1), PATCH as the prose fields:
	 * omitted leaves each value alone, blank clears it (clearing the expression clears the URL),
	 * anything else is validated and stored in canonical form; a URL needs an expression at the
	 * organization level. A refusal names the field and stores nothing.
	 */
	private static void applyDeclaredLicense(OrganizationData.Settings patch, OrganizationData.Settings settings)
			throws RelizaException {
		if (null == patch.getDefaultLicenseExpression() && null == patch.getDefaultLicenseUrl()) return;
		DeclaredLicenses.LicensePatch applied = DeclaredLicenses.patch(settings.getDefaultLicenseExpression(),
				settings.getDefaultLicenseUrl(), patch.getDefaultLicenseExpression(), patch.getDefaultLicenseUrl(),
				"defaultLicenseExpression", "defaultLicenseUrl");
		settings.setDefaultLicenseExpression(applied.expression());
		settings.setDefaultLicenseUrl(applied.url());
	}

	/**
	 * Apply the sid-PURL slice of an org settings patch.
	 * STRICT requires non-empty valid segments; FLEXIBLE accepts segments as optional
	 * fallback; DISABLED clears segments. Patch fields are independently nullable
	 * (null = leave unchanged).
	 */
	private void applySidPurlPatch(OrganizationData.Settings settings, OrganizationData.Settings patch) throws RelizaException {
		SidPurlMode patchMode = patch.getSidPurlMode();
		List<String> patchSegments = patch.getSidAuthoritySegments();

		SidPurlMode effectiveMode = patchMode != null ? patchMode : settings.getSidPurlMode();
		List<String> effectiveSegments = patchSegments != null ? patchSegments : settings.getSidAuthoritySegments();

		// Validate any non-empty patch segments -- otherwise invalid values could be
		// persisted while sid is off and "go live" later when an admin flips the mode.
		if (patchSegments != null && !patchSegments.isEmpty()) {
			SidPurlUtils.ValidationResult vr = SidPurlUtils.validateAuthoritySegments(patchSegments);
			if (!vr.valid()) {
				throw new RelizaException("sidAuthoritySegments invalid: " + vr.error());
			}
		}
		// ENABLED_STRICT additionally requires the effective segments to be non-empty.
		if (effectiveMode == SidPurlMode.ENABLED_STRICT) {
			SidPurlUtils.ValidationResult vr = SidPurlUtils.validateAuthoritySegments(effectiveSegments);
			if (!vr.valid()) {
				throw new RelizaException("sidPurlMode=ENABLED_STRICT requires valid sidAuthoritySegments: "
						+ vr.error());
			}
		}

		if (patchMode != null) {
			settings.setSidPurlMode(patchMode);
		}
		if (patchSegments != null) {
			// Normalize empty list to null for symmetry with ComponentService
			// (ComponentService.java:~372) and PerspectiveService.updateSidPurl -- stored
			// shape is consistently `null` for "no segments", never `[]`.
			settings.setSidAuthoritySegments(patchSegments.isEmpty() ? null : patchSegments);
		}

		// DISABLED means no segments -- clear so stale data can't go live on a future toggle.
		if (settings.getSidPurlModeOrDefault() == SidPurlMode.DISABLED) {
			settings.setSidAuthoritySegments(null);
		}
	}

	/**
	 * Write-time check of the three ignoreViolation lists about to replace {@code stored} (null if
	 * the org has none yet), shared by the mutation and {@link #updateIgnoreViolation}; see
	 * {@link #validateIgnoreViolationPatterns}.
	 */
	public static void validateIgnoreViolation(List<String> licenseViolationRegexIgnore,
			List<String> securityViolationRegexIgnore, List<String> operationalViolationRegexIgnore,
			OrganizationData.IgnoreViolation stored) throws RelizaException {
		validateIgnoreViolationPatterns(licenseViolationRegexIgnore,
				null == stored ? null : stored.getLicenseViolationRegexIgnore(), "licenseViolationRegexIgnore");
		validateIgnoreViolationPatterns(securityViolationRegexIgnore,
				null == stored ? null : stored.getSecurityViolationRegexIgnore(), "securityViolationRegexIgnore");
		validateIgnoreViolationPatterns(operationalViolationRegexIgnore,
				null == stored ? null : stored.getOperationalViolationRegexIgnore(), "operationalViolationRegexIgnore");
	}

	/**
	 * Write-time check of one ignoreViolation list: each new entry must pass
	 * {@link SafeRegex#validate}, and the list is held to {@link #MAX_IGNORE_VIOLATION_PATTERNS};
	 * see {@link EditedListValidation} for which entries count as new and how a list already over
	 * the cap is treated. Blank entries are accepted, as they always were -- the settings form
	 * saves empty rows -- and match only an empty purl.
	 */
	public static void validateIgnoreViolationPatterns(List<String> patterns, List<String> stored, String fieldName)
			throws RelizaException {
		EditedListValidation.validateNewEntries(patterns, stored, fieldName, MAX_IGNORE_VIOLATION_PATTERNS,
				(pattern, i) -> SafeRegex.validate(pattern, fieldName + "[" + i + "]"));
	}

}