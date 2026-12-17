/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;


import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.CommonVariables.SidPurlMode;
import io.reliza.common.CommonVariables.SidPurlOverride;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TableName;
import io.reliza.common.CommonVariables.VisibilitySetting;
import io.reliza.common.LogSafe;
import io.reliza.common.Utils;
import io.reliza.common.VcsType;
import io.reliza.exceptions.ComponentCreationContendedException;
import io.reliza.exceptions.ComponentRevisionConflictException;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ApiKeyData;
import io.reliza.model.ResourceGroupData;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.Component;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentLock;
import io.reliza.model.ComponentData.DeclaredSafetyClass;
import io.reliza.model.DeclaredSafetyClasses;
import io.reliza.model.SupportTextBounds;
import io.reliza.model.DeclarativeProvenance;
import io.reliza.model.ComponentData.DefaultBranchName;
import io.reliza.model.DeliverableData.BelongsToOrganization;
import io.reliza.model.OrganizationData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.VersionAssignment.VersionTypeEnum;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.VcsRepository;
import io.reliza.model.VcsRepositoryData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ComponentDto;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.repositories.ComponentRepository;
import io.reliza.service.oss.OssPerspectiveService;
import lombok.NonNull;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import tools.jackson.core.JacksonException;


@Service
public class ComponentService {

	@PersistenceContext
	private EntityManager entityManager;

	/**
	 * The read-only guarantee of the ingested snapshot (TPF-182 design 3.9, TPF-195). Absent in CE, where nothing is
	 * ingested and every check is skipped.
	 */
	@Autowired(required = false)
	private UpstreamSnapshotGuard upstreamSnapshotGuard;
	
	@Autowired
    private AuditService auditService;
	
	@Autowired
    private ResourceGroupService resourceGroupService;
	
	@Autowired
    private BranchService branchService;
	
	@Autowired
    private GetComponentService getComponentService;
	
	@Autowired
    private VcsRepositoryService vcsRepositoryService;
	
	@Autowired
    private ApiKeyService apiKeyService;

	@Autowired
	private GetOrganizationService getOrganizationService;

	@Autowired
	private SidPurlResolver sidPurlResolver;

	@Autowired
	private OssPerspectiveService ossPerspectiveService;

	@Autowired
	private io.reliza.repositories.ReleaseRepository releaseRepository;

	@Autowired
	private PackageRetentionGuard packageRetentionGuard;

	// @Lazy breaks a construction cycle: ComponentService -> ComponentOwnershipService
	// -> UserService -> ComponentService. Only used at runtime in updateComponent.
	@Autowired
	@Lazy
	private ComponentOwnershipService componentOwnershipService;

	// @Lazy breaks a construction cycle: ReleaseService reaches components through
	// GetComponentService. Only used at runtime in updateComponent (SCORE-71 ADR-9).
	@Autowired
	@Lazy
	private ReleaseService releaseService;

	// The TEA membership gate of the perspective writers (task TEA-14); @Lazy, as TeaProfileService reads components.
	@Autowired
	@Lazy
	private TeaProfileService teaProfileService;

	// The bean's own proxy, so the transaction of lockResolveAndCreate applies when
	// createComponentIfStillMissing calls it (TPF-275 3.3, D13).
	@Autowired
	@Lazy
	private ComponentService self;

	private static final Logger log = LoggerFactory.getLogger(ComponentService.class);
			
	private final ComponentRepository repository;

	ComponentService(
		ComponentRepository repository,
		@Value("${relizaprops.baseuri}") String baseUri
	) {
	    this.repository = repository;
	}
	
	public Optional<Component> getComponentByParent (UUID parentUuid, UUID myorg) {
		return repository.findComponentByParent(parentUuid.toString(), myorg.toString());
	}
	
	public Optional<ComponentData> getComponentDataByParent (UUID parentUuid, UUID myorg) {
		Optional<ComponentData> pData = Optional.empty();
		Optional<Component> p = getComponentByParent(parentUuid, myorg);
		if (p.isPresent()) {
			pData = Optional
							.of(
								ComponentData
									.dataFromRecord(p
										.get()
								));
		}
		return pData;
	}

	public Optional<Component> findComponentByOrgNameType (UUID orgUuid, String ComponentName, ComponentType type) {
		return repository.findComponentByOrgNameType(orgUuid.toString(), ComponentName, type.toString());
	}
	
	public Optional<ComponentData> findComponentDataByOrgNameType (UUID orgUuid, String ComponentName, ComponentType type) {
		Optional<ComponentData> pData = Optional.empty();
		var p = findComponentByOrgNameType(orgUuid, ComponentName, type);
		if (p.isPresent()) {
			pData = Optional
							.of(
								ComponentData
									.dataFromRecord(p
										.get()
								));
		}
		return pData;
	}
	
	private List<Component> listAllComponents() {
		return repository.findAll();
	}
	
	public Collection<ComponentData> listAllComponentData() {
		List<Component> ComponentList = listAllComponents();
		return transformComponentToComponentData(ComponentList);
	}
	
	public List<Component> listComponentsByOrganization(UUID orgUuid, ComponentType pt) {
		List<Component> components = null;
		if (null == pt || pt == ComponentType.ANY) {
			components = repository.findComponentsByOrganization(orgUuid.toString());
		} else {
			components = repository.findComponentsByOrganization(orgUuid
												.toString(), pt.toString());
		}
		return components;
	}

	/** TPF-100: the list rows without the documents; the same branch on type as listComponentsByOrganization. */
	public List<ComponentData.ComponentRef> listComponentRefsByOrganization(UUID orgUuid, ComponentType pt) {
		List<Object[]> rows = (null == pt || pt == ComponentType.ANY)
				? repository.findComponentRefsByOrganization(orgUuid.toString())
				: repository.findComponentRefsByOrganization(orgUuid.toString(), pt.toString());
		return rows.stream().map(ComponentData.ComponentRef::fromRow).toList();
	}
	
	/**
	 * Resolve a component or product of the org by name for programmatic callers
	 * that identify it by name rather than uuid (CLI --component / --product).
	 * Matching is case-insensitive on the trimmed name over the org's active
	 * components and products; exactly one hit is required.
	 *
	 * @throws RelizaException when the name matches nothing or more than one
	 */
	public UUID resolveUniqueComponentUuidByName(UUID orgUuid, String name) throws RelizaException {
		List<ComponentData> candidates = listComponentDataByOrganization(orgUuid, ComponentType.COMPONENT, ComponentType.PRODUCT);
		return pickUniqueByName(candidates, name).getUuid();
	}

	/**
	 * Pure selection behind {@link #resolveUniqueComponentUuidByName}: exactly one
	 * non-archived candidate whose name equals {@code name} ignoring case and
	 * surrounding whitespace.
	 */
	static ComponentData pickUniqueByName(Collection<ComponentData> candidates, String name) throws RelizaException {
		List<ComponentData> hits = selectByName(candidates, name);
		if (hits.isEmpty()) {
			throw new RelizaException(unknownNameText(name));
		}
		if (hits.size() > 1) {
			throw ambiguousName(name, hits);
		}
		return hits.get(0);
	}

	/**
	 * The selection behind {@link #pickUniqueByName} and the name branch of
	 * {@link #resolveComponentResolutionFromInput} (TPF-275 3.1): the blank refusal
	 * first, then every non-archived candidate whose trimmed name equals the trimmed
	 * {@code name} ignoring case. Never throws for the number of hits.
	 */
	static List<ComponentData> selectByName(Collection<ComponentData> candidates, String name) throws RelizaException {
		if (StringUtils.isBlank(name)) throw new RelizaException("Component name must not be empty");
		String wanted = name.trim();
		return candidates.stream()
				.filter(c -> c.getStatus() != StatusEnum.ARCHIVED)
				.filter(c -> null != c.getName() && c.getName().trim().equalsIgnoreCase(wanted))
				.collect(Collectors.toList());
	}

	private static String unknownNameText(String name) {
		return "No active component or product named '" + name.trim() + "' in this organization";
	}

	private static RelizaException ambiguousName(String name, List<ComponentData> hits) {
		return new RelizaException("Component name '" + name.trim() + "' is ambiguous: " + hits.size()
				+ " active components or products carry it (" + hits.stream().map(c -> c.getUuid().toString()).collect(Collectors.joining(", "))
				+ "); use the uuid");
	}

	/**
	 * Programmatic component reference: a uuid, or -- for organization-scoped
	 * keys (ORGANIZATION, ORGANIZATION_RW, FREEFORM) -- the unique name of an
	 * active component or product in the org (see {@link #pickUniqueByName}).
	 * Component-scoped keys already identify their component; a name is not
	 * accepted for them. Delegates the uuid case to
	 * {@link Utils#resolveProgrammaticComponentId} so the key / component
	 * mismatch rules are unchanged.
	 */
	public UUID resolveComponentReference(String reference, CommonVariables.AuthHeaderParse ahp, UUID orgUuid) throws RelizaException {
		if (isNameReference(reference)) {
			refuseNameLookupWithout(ahp, orgUuid);
			return resolveUniqueComponentUuidByName(orgUuid, reference);
		}
		return Utils.resolveProgrammaticComponentId(reference, ahp);
	}

	/** The two refusals of a name reference before any lookup: a component-scoped key, and no organization. */
	private static void refuseNameLookupWithout(CommonVariables.AuthHeaderParse ahp, UUID orgUuid) throws RelizaException {
		if (null == ahp || ApiTypeEnum.COMPONENT == ahp.getType()) {
			throw new RelizaException("A component name cannot be used with a component-scoped API key; pass the uuid or omit it");
		}
		if (null == orgUuid) {
			throw new RelizaException("Component name lookup requires an organization-scoped API key");
		}
	}

	/**
	 * A programmatic component reference that is a name: not empty and not a uuid. A reference
	 * of spaces only is a name (and refused as a blank one by the name selection).
	 */
	public static boolean isNameReference(String reference) {
		return StringUtils.isNotEmpty(reference) && !isUuidReference(reference);
	}

	/**
	 * The strict repository check of a component against a {@code vcsUri} the caller sent
	 * (TPF-275 D9, D12): refused when the component has no VCS repository (a component created
	 * without one, or a product), when {@code vcsUri} names no registered repository of the
	 * component's organization, and when it names another one than the component's.
	 */
	public void requireVcsUriOfComponent(ComponentData cd, String vcsUri) throws RelizaException {
		if (null == cd.getVcs()) throw vcsUriMismatch();
		Optional<VcsRepositoryData> vcsRepoData = vcsRepositoryService.getVcsRepositoryDataByUri(cd.getOrg(), vcsUri);
		if (vcsRepoData.isEmpty() || !vcsRepoData.get().getUuid().equals(cd.getVcs())) {
			throw vcsUriMismatch();
		}
	}

	private static RelizaException vcsUriMismatch() {
		return new RelizaException("VCS URI does not match component's VCS repository");
	}

	static boolean isUuidReference(String reference) {
		try {
			UUID.fromString(reference.trim());
			return true;
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	public List<ComponentData> listComponentDataByOrganization(UUID orgUuid, ComponentType... pts) {
		List<ComponentData> globalListOfComponentData = new LinkedList<>();
		for (ComponentType pt: pts) {
			List<Component> componentList = listComponentsByOrganization(orgUuid, pt);
			var pdList = transformComponentToComponentData(componentList);
			globalListOfComponentData.addAll(pdList);
		}
		return globalListOfComponentData;
	}

	/**
	 * Compute the synthetic {@code effectiveLifecycle} for many components in a single
	 * round-trip. Replaces the per-component release fetch that surfaced as an N+1 in the
	 * {@code Component.effectiveLifecycle} GraphQL resolver (84 components ≈ 3.5s before).
	 *
	 * <p>Bucket logic — unchanged from the legacy per-component path
	 * (see {@code ComponentDataFetcher.effectiveLifecycle}):
	 * <ul>
	 *   <li>If any release has lifecycle &gt; GA, return the min of those (most-recent-only
	 *       post-GA state).</li>
	 *   <li>Else return the max of releases at lifecycle &le; GA (most-advanced pre-or-at-GA
	 *       state).</li>
	 *   <li>Component with no releases (or only releases lacking a lifecycle): key absent
	 *       from the returned map.</li>
	 * </ul>
	 *
	 * <p>Empty input is short-circuited; otherwise one native query of shape
	 * {@code (component_uuid, lifecycle)} runs and the bucketing happens in-process.
	 */
	public Map<UUID, ReleaseLifecycle> effectiveLifecyclesForComponents(Collection<UUID> componentUuids) {
		if (componentUuids == null || componentUuids.isEmpty()) return Map.of();
		List<String> componentUuidsAsStrings = componentUuids.stream()
				.filter(java.util.Objects::nonNull)
				.map(UUID::toString)
				.toList();
		if (componentUuidsAsStrings.isEmpty()) return Map.of();
		List<Object[]> rows = releaseRepository.findReleaseLifecyclesByComponents(componentUuidsAsStrings);
		final int gaOrd = ReleaseLifecycle.GENERAL_AVAILABILITY.ordinal();
		Map<UUID, ReleaseLifecycle> minPostGa = new java.util.HashMap<>();
		Map<UUID, ReleaseLifecycle> maxPreOrAtGa = new java.util.HashMap<>();
		for (Object[] row : rows) {
			UUID componentUuid;
			ReleaseLifecycle lc;
			try {
				componentUuid = UUID.fromString((String) row[0]);
				lc = ReleaseLifecycle.valueOf((String) row[1]);
			} catch (IllegalArgumentException | NullPointerException e) {
				// Skip rows with malformed/unknown lifecycle values rather than throw —
				// the GraphQL response should keep coming for the other components.
				continue;
			}
			if (lc.ordinal() > gaOrd) {
				ReleaseLifecycle existing = minPostGa.get(componentUuid);
				if (existing == null || lc.ordinal() < existing.ordinal()) minPostGa.put(componentUuid, lc);
			} else {
				ReleaseLifecycle existing = maxPreOrAtGa.get(componentUuid);
				if (existing == null || lc.ordinal() > existing.ordinal()) maxPreOrAtGa.put(componentUuid, lc);
			}
		}
		// post-GA bucket wins when present (matches the per-component path: "sub-GA releases
		// ignored once any release has reached GA").
		Map<UUID, ReleaseLifecycle> out = new java.util.HashMap<>();
		for (UUID cu : componentUuids) {
			if (cu == null) continue;
			ReleaseLifecycle post = minPostGa.get(cu);
			if (post != null) {
				out.put(cu, post);
			} else {
				ReleaseLifecycle pre = maxPreOrAtGa.get(cu);
				if (pre != null) out.put(cu, pre);
			}
		}
		return out;
	}

	/**
	 * Convenience: pre-populate the {@code cachedEffectiveLifecycle} field on each ComponentData
	 * so the GraphQL sub-field resolver can read straight from the source object instead of
	 * running the per-component release lookup. Sets {@code effectiveLifecycleCached=true} on
	 * every component so the resolver can distinguish "not cached" from "cached, but null".
	 */
	public void populateEffectiveLifecycle(Collection<ComponentData> components) {
		if (components == null || components.isEmpty()) return;
		Set<UUID> uuids = components.stream()
				.map(ComponentData::getUuid)
				.filter(java.util.Objects::nonNull)
				.collect(Collectors.toSet());
		Map<UUID, ReleaseLifecycle> lifecycles = effectiveLifecyclesForComponents(uuids);
		for (ComponentData cd : components) {
			if (cd == null || cd.getUuid() == null) continue;
			cd.setCachedEffectiveLifecycle(lifecycles.get(cd.getUuid()));
			cd.setEffectiveLifecycleCached(true);
		}
	}
	
	public List<ComponentData> listComponentDataByOrganizationAndPerspective(UUID orgUuid, UUID perspectiveUuid, ComponentType... pts) {
		// A member of another organization is dropped, never shown and never thrown on (task TEA-8,
		// D11): one stale foreign row must not deny the organization its own listing.
		List<ComponentData> components = getComponentService.listComponentsByPerspective(perspectiveUuid).stream()
				.filter(cd -> {
					boolean own = orgUuid.equals(cd.getOrg());
					if (!own) log.error("Component {} (UUID: {}) belongs to organization {} but was listed for organization {}: dropped",
							cd.getName(), cd.getUuid(), cd.getOrg(), orgUuid);
					return own;
				}).collect(Collectors.toList());
		
		// Filter by type if needed
		if (pts != null && pts.length > 0) {
			java.util.Set<ComponentType> typeSet = new java.util.HashSet<>(java.util.Arrays.asList(pts));
			if (!typeSet.contains(ComponentType.ANY)) {
				components = components.stream()
						.filter(cd -> typeSet.contains(cd.getType()))
						.collect(Collectors.toList());
			}
		} else {
			// Maintain original behavior: if no types specified, return empty list
			components = new LinkedList<>();
		}
		
		return components;
	}
	
	public List<Component> listComponentsByApprovalPolicy(UUID approvalPolicyUuid) {
		return repository.findComponentsByApprovalPolicy(approvalPolicyUuid.toString());
	}
	
	private List<ComponentData> transformComponentToComponentData (Collection<Component> Components) {
		return Components.stream()
				.map(ComponentData::dataFromRecord)
				.collect(Collectors.toList());
	}

	public Component createComponent (String name, UUID orgUuid, ComponentType pt, String versionSchema, String featureBranchVersioning, UUID vcsRepoUuid, WhoUpdated wu) throws RelizaException {
		var cpd = CreateComponentDto.builder()
					.name(name)
					.organization(orgUuid)
					.type(pt)
					.versionSchema(versionSchema)
					.featureBranchVersioning(featureBranchVersioning)
					.vcs(vcsRepoUuid)
					.kind(ComponentKind.GENERIC)
					.build();
		return createComponent(cpd, wu);
	}
	
	/**
	 * Create a component of any kind but BOARD_DOCUMENT. A BOARD_DOCUMENT component is a board's document series
	 * (board-documents.md D1): only the board makes one, through {@link #createBoardDocumentComponent},
	 * so a catalog file, the provider or a form cannot create one that belongs to no board.
	 *
	 * <p>No TEA wiring check (task TEA-7, round 3, T-6): the dto carries no action, rule, ref or
	 * effective policy (approvalPolicy is ignored here). A component created under a name an
	 * organization rule maps to a policy carrying TEA_PUBLISH or TEA_HIDE is enrolled by that rule,
	 * by design: the rule is the organization admin's standing choice. A field added here that
	 * can carry wiring needs the check of OssComponentDataFetcher.authorizeAndStampTeaWiring.
	 */
	public Component createComponent (CreateComponentDto cpd, WhoUpdated wu) throws RelizaException {
		refuseBoardDocumentKind(cpd.getKind());
		return createComponentOfKind(cpd, wu);
	}

	/**
	 * The refusal for BOARD_DOCUMENT on create, before anything is written (task fceb1e57 T-5). Every
	 * other kind, DOCUMENT included, may be chosen when a component or a product is created.
	 */
	public static void refuseBoardDocumentKind(ComponentKind kind) throws RelizaException {
		if (ComponentKind.BOARD_DOCUMENT == kind) {
			throw new RelizaException("Boards set the BOARD_DOCUMENT kind: a component cannot be created with it; "
					+ "a board creates its own document components when it publishes");
		}
	}

	/**
	 * A kind that holds documents is fixed when the component is made (TPF-307): a change to or from
	 * BOARD_DOCUMENT or DOCUMENT is refused, before anything is written. No kind asked, or the stored
	 * one, passes; a component stored without a kind is GENERIC. GENERIC and HELM change freely.
	 */
	public static void refuseKindChange(ComponentKind stored, ComponentKind asked) throws RelizaException {
		ComponentKind current = null == stored ? ComponentKind.GENERIC : stored;
		if (null == asked || asked == current) return;
		if (ComponentKind.BOARD_DOCUMENT == asked || ComponentKind.BOARD_DOCUMENT == current) {
			throw new RelizaException("Boards set the BOARD_DOCUMENT kind: a component's kind cannot be changed to or from it");
		}
		if (asked.holdsDocuments() || current.holdsDocuments()) {
			throw new RelizaException("The DOCUMENT kind is set when a component is created: "
					+ "a component's kind cannot be changed to or from it");
		}
	}

	/** A board's document component: the one path that creates kind BOARD_DOCUMENT. */
	Component createBoardDocumentComponent (CreateComponentDto cpd, WhoUpdated wu) throws RelizaException {
		if (ComponentKind.BOARD_DOCUMENT != cpd.getKind()) {
			throw new IllegalArgumentException("createBoardDocumentComponent makes BOARD_DOCUMENT components only");
		}
		return createComponentOfKind(cpd, wu);
	}

	private Component createComponentOfKind (CreateComponentDto cpd, WhoUpdated wu) throws RelizaException {
		boundMedicalProfile(cpd.getMedicalProfile()); // FDAW-163: before any side effect
		Component p = new Component();
		
		// Validate component name
		if (StringUtils.isBlank(cpd.getName())) {
			throw new RelizaException("Component name cannot be empty");
		}
		
		// Validate version schema configuration
		if (StringUtils.isEmpty(cpd.getVersionSchema())) {
			log.error("Component creation failed: Version schema is required for component '{}'", cpd.getName());
			throw new RelizaException("Version schema is required. Please specify a version schema (e.g., 'semver')");
		}
		
		if (cpd.getType() == ComponentType.COMPONENT && StringUtils.isEmpty(cpd.getFeatureBranchVersioning())) {
			log.error("Component creation failed: Feature branch versioning is required for component '{}'", cpd.getName());
			throw new RelizaException("Feature branch versioning is required. Please specify feature branch versioning (e.g., 'Branch.Micro')");
		}
		
		// Set default version type if not provided
		if (null == cpd.getVersionType()) {
			cpd.setVersionType(VersionTypeEnum.DEV);
			log.debug("Version type not specified, defaulting to DEV for component: {}", cpd.getName());
		}
		
		log.info("Creating component '{}' with versionSchema='{}', featureBranchVersioning='{}', versionType='{}'", 
			LogSafe.text(cpd.getName()), LogSafe.text(cpd.getVersionSchema()),
			LogSafe.text(cpd.getFeatureBranchVersioning()), cpd.getVersionType());
		
		// The factory cannot refuse, so the declared licence and supplier are validated here,
		// before anything this method writes, the inline VCS repository below included
		// (SCORE-39 ADR-1). A repository named by cpd.getVcs() may already be committed:
		// createComponentFromVcsUri provisions it in its own transaction before calling here.
		DeclaredComponentFields declared = DeclaredComponentFields.patch(null, cpd.getLicenseExpression(),
				cpd.getLicenseUrl(), cpd.getSupplierName());

		// validate vcs repository
		if (null != cpd.getVcs()) {
			var vcsRepoOpt = vcsRepositoryService.getVcsRepository(cpd.getVcs());
			UUID vcsOrg = null;
			if (vcsRepoOpt.isPresent()) {
				var vcd = VcsRepositoryData.dataFromRecord(vcsRepoOpt.get());
				vcsOrg = vcd.getOrg();
			}
			if (null == vcsOrg || !vcsOrg.equals(cpd.getOrganization())) {
				log.error("SECURITY: submitted wrong vcs id = " + cpd.getVcs() + " for org = " + cpd.getOrganization() + ", Component name = " + cpd.getName());
				throw new RelizaException("VCS not found");
			}
		}
		if (null == cpd.getVcs() && null != cpd.getVcsRepository() && StringUtils.isNotEmpty(cpd.getVcsRepository().getUri())) {
			VcsRepository vcsrepo = vcsRepositoryService.createVcsRepository(cpd.getVcsRepository().getName(),
					cpd.getOrganization(), cpd.getVcsRepository().getUri(), 
					cpd.getVcsRepository().getType(), wu);
			cpd.setVcs(vcsrepo.getUuid());
		}
		
		if (null == cpd.getKind()) cpd.setKind(ComponentKind.GENERIC);

		validateSidOverrideAgainstOrg(cpd.getOrganization(), cpd.getSidPurlOverride());

		ComponentData cd = ComponentData.componentDataFactory(cpd);
		cd.setUuid(p.getUuid());
		declared.applyTo(cd);

		// sidPurl collision check before any side-effecting work (branch creation, save) so
		// a rejected create leaves no orphan rows behind.
		checkSidCollision(cd, null);

		// when creating a Component, always create a base branch
		DefaultBranchName dbn = DefaultBranchName.MAIN;
		if (cpd.getDefaultBranch() != null) {
			dbn = cpd.getDefaultBranch();
		}
		
		// create base branch
		if (cpd.getType() == ComponentType.COMPONENT) {
			branchService.createBranch(dbn.toString().toLowerCase(), cd, BranchType.BASE, null, null, null, null, wu);
		} else {
			branchService.createBranch(CommonVariables.BASE_FEATURE_SET_NAME, cd, BranchType.BASE, null, null, null, null, wu);
		}
		
		Map<String,Object> ComponentData = Utils.dataToRecord(cd);
		return saveComponent(p, ComponentData, wu);
	}
	
	/**
	 * Record the last declarative apply on a component, in place (TPF-71 / TPF-108): no other field changes,
	 * no revision, no audit row, no who-updated keys. {@code wu} is kept for the callers; the stamp does not
	 * write it (the who-updated keys stay the last content change's).
	 */
	@Transactional
	public void stampDeclarativeProvenance(UUID componentUuid, DeclarativeProvenance provenance, WhoUpdated wu) throws RelizaException {
		Objects.requireNonNull(provenance, "provenance");
		lockedComponentRow(componentUuid).orElseThrow(() -> new RelizaException("Component not found: " + componentUuid));
		String json;
		try {
			json = Utils.OM.writeValueAsString(provenance);
		} catch (JacksonException e) {
			throw new IllegalStateException("Could not serialize the declarative provenance of component " + componentUuid, e);
		}
		if (repository.stampDeclarativeProvenance(componentUuid, json) == 0) {
			throw new RelizaException("Component not found: " + componentUuid);
		}
		Component m = repository.findById(componentUuid).orElseThrow(() -> new RelizaException("Component not found: " + componentUuid));
		if (null != entityManager) entityManager.refresh(m); // a fresh read by uuid, then the refresh (TPF-108 4.6)
	}

	/**
	 * A component's declared licence and supplier name after a patch (SCORE-39 ADR-1, ADR-3).
	 */
	record DeclaredComponentFields(String licenseExpression, String licenseUrl, String supplierName) {

		/**
		 * What {@code stored} (null on create) holds after the patch, PATCH: a null value leaves the
		 * stored one alone, a blank one clears it (clearing the expression clears the URL), anything
		 * else is validated, the expression stored in canonical form and the supplier name trimmed. A
		 * URL needs an expression on the component; the supplier name is checked by
		 * {@link SbomSupplierNames#validName}.
		 *
		 * @throws RelizaException naming the field, before anything is changed
		 */
		static DeclaredComponentFields patch(ComponentData stored, String expression, String url,
				String supplierName) throws RelizaException {
			DeclaredLicenses.LicensePatch applied = DeclaredLicenses.patch(
					null == stored ? null : stored.getLicenseExpression(), null == stored ? null : stored.getLicenseUrl(),
					expression, url, "licenseExpression", "licenseUrl");
			String supplier = null == stored ? null : stored.getSupplierName();
			if (null != supplierName) supplier = SbomSupplierNames.validName(supplierName);
			return new DeclaredComponentFields(applied.expression(), applied.url(), supplier);
		}

		void applyTo(ComponentData cd) {
			cd.setLicenseExpression(licenseExpression);
			cd.setLicenseUrl(licenseUrl);
			cd.setSupplierName(supplierName);
		}
	}

	/**
	 * The component row locked FOR UPDATE until the caller's transaction ends, then read fresh
	 * (task TEA-7, round 5, T-13): the read a wiring save checks against. The managed instance is
	 * refreshed because a read earlier in the transaction may have loaded it before the lock was
	 * granted. Empty when the row is gone.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<ComponentData> lockForWiringSave(UUID uuid) {
		return lockAndRefresh(uuid).map(ComponentData::dataFromRecord);
	}

	/**
	 * The row locked through {@link #lockedComponentRow} (TPF-38's bounded wait) and refreshed after:
	 * the one locked read of the funnel and the action-users scrub (task TEA-7, round 8, F-3).
	 */
	private Optional<Component> lockAndRefresh(UUID uuid) {
		return lockedComponentRow(uuid);
	}

	/**
	 * The one writer of a component's name, approval policy and wiring lists (the funnel). Its
	 * first read is the row locked for the save (task TEA-7, round 5, T-13), so every caller holds
	 * the row from the read to the commit, and it saves in {@link WiringWrite#WRITE} mode.
	 */
	@Transactional
	public Component updateComponent (ComponentDto cdto, WhoUpdated wu) throws RelizaException {
		boundMedicalProfile(cdto.getMedicalProfile()); // FDAW-163: before the lock and any write
		Optional<Component> op = lockAndRefresh(cdto.getUuid());
		return op.isPresent() ? applyUpdateToLockedRow(op.get(), cdto, wu) : null;
	}

	/**
	 * The GUDID strings of an incoming profile bounded in place (FDAW-163, architecture 3.2) by
	 * {@link SupportTextBounds#boundedGudidDefaults}; a refusal is a {@code RelizaException}, whose message the
	 * caller is served (an {@code IllegalArgumentException} would be answered as an internal error).
	 */
	private static void boundMedicalProfile (ComponentData.MedicalProfile mp) throws RelizaException {
		if (null == mp || null == mp.getGudidDefaults()) return;
		try {
			mp.setGudidDefaults(SupportTextBounds.boundedGudidDefaults(mp.getGudidDefaults()));
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
	}

	/** What {@link #updateDeviceAnswersIfChanged} did: the component row, and whether it was written. */
	public record DeviceAnswersWrite(Component component, boolean written) {}

	/**
	 * The device answers of the Medical device setup save (FDAW-18, 3.4): {@code cdto} carries the uuid and
	 * only {@code deviceClass}, {@code medicalProfile}, {@code deviceSupportWindow} /
	 * {@code clearDeviceSupportWindow} and {@code expectedRevision}. Compared with the row after taking its
	 * lock (F-11): when every device field already equals the request nothing is written, no revision is
	 * checked or bumped and the row is answered as stored; otherwise the rest of {@link #updateComponent}'s
	 * body runs, the same method, so merge, clear, retraction and warning semantics are identical.
	 */
	@Transactional
	public DeviceAnswersWrite updateDeviceAnswersIfChanged (ComponentDto cdto, WhoUpdated wu) throws RelizaException {
		boundMedicalProfile(cdto.getMedicalProfile()); // FDAW-163: before the lock and the diff
		Component locked = lockAndRefresh(cdto.getUuid())
				.orElseThrow(() -> new RelizaException("Component not found"));
		if (!deviceAnswersDiffer(ComponentData.dataFromRecord(locked), cdto)) return new DeviceAnswersWrite(locked, false);
		return new DeviceAnswersWrite(applyUpdateToLockedRow(locked, cdto, wu), true);
	}

	/**
	 * Whether the device answers of {@code cdto} would change the stored component: the device class, the
	 * medical profile without its window (only when the request carries one; null leaves it alone), and the
	 * window as {@link #applyDeviceSupportWindowPatch} and {@link #retractWindowOnDeviceClassNone} would leave it.
	 */
	static boolean deviceAnswersDiffer (ComponentData stored, ComponentDto cdto) {
		if (null != cdto.getDeviceClass() && cdto.getDeviceClass() != stored.getDeviceClass()) return true;
		ComponentData.MedicalProfile sp = stored.getMedicalProfile();
		ComponentData.MedicalProfile rp = cdto.getMedicalProfile();
		if (null != rp) {
			if (null == sp) return true;
			if (rp.getIssuingAgency() != sp.getIssuingAgency() || rp.isUdiBearing() != sp.isUdiBearing()
					|| !Objects.equals(rp.getGudidDefaults(), sp.getGudidDefaults())) {
				return true;
			}
		}
		ComponentData.DeviceSupportWindow storedWindow = null == sp ? null : sp.getDeviceSupportWindow();
		if (ComponentData.DeviceClass.NONE == cdto.getDeviceClass() && null != storedWindow) return true;
		if (Boolean.TRUE.equals(cdto.getClearDeviceSupportWindow())) return null != storedWindow;
		ComponentData.DeviceSupportWindow patch = cdto.getDeviceSupportWindow();
		if (null == patch) return false;
		if (null == storedWindow) return true;
		LocalDate eos = null == patch.getEos() ? storedWindow.getEos() : patch.getEos();
		LocalDate eol = null == patch.getEol() ? storedWindow.getEol() : patch.getEol();
		return !Objects.equals(eos, storedWindow.getEos()) || !Objects.equals(eol, storedWindow.getEol());
	}

	/** The body of {@link #updateComponent} after the row lock, shared with {@link #updateDeviceAnswersIfChanged}. */
	private Component applyUpdateToLockedRow (Component comp, ComponentDto cdto, WhoUpdated wu) throws RelizaException {
		// TPF-61: a save prepared from an older read is refused and nothing is written. Compared with the row
		// lockAndRefresh just locked and refreshed: only there is the stored revision the committed one.
		assertExpectedRevision(comp, cdto.getExpectedRevision());
		ComponentData cd = ComponentData.dataFromRecord(comp);
		// The classification, type and TEA identifiers of a followed item are its upstream source's (TPF-195, path
		// 11), refused before the first field is set. The engine's one call (an adoption's identifiers) runs before
		// the item row exists, so it is not refused here (UpstreamMappingService.adopt).
		if (null != upstreamSnapshotGuard) {
			upstreamSnapshotGuard.refuseOwnedItemChange(cd.getOrg(), comp.getUuid(),
					new UpstreamSnapshotGuard.ItemChange(cd.getType(), cdto.getType(), cdto.getIsInternal(),
							cd.getIdentifiers(), cdto.getIdentifiers()));
		}
		if (StringUtils.isNotEmpty(cdto.getName())) {
			String previousName = cd.getName();
			if (!cdto.getName().equals(previousName)) {
				// Auto-record the rename so the component's CLE history
				// surfaces a componentRenamed event at the TEA layer. Done
				// here (not in saveComponent) so non-rename updates don't
				// pollute the audit list. Idempotent — equal-string updates
				// are skipped above.
				cd.addUpdateEvent(new ComponentData.ComponentUpdateEvent(
						ComponentData.ComponentUpdateScope.NAME,
						ComponentData.ComponentUpdateAction.CHANGED,
						previousName,
						cdto.getName(),
						java.time.ZonedDateTime.now(),
						wu));
			}
			cd.setName(cdto.getName());
		}
		if (null != cdto.getVersionSchema()) {
			cd.setVersionSchema(cdto.getVersionSchema());
		}
		if (null != cdto.getFeatureBranchVersioning()) {
			cd.setFeatureBranchVersioning(cdto.getFeatureBranchVersioning());
		}
		if (null != cdto.getVcs()) {
			cd.setVcs(cdto.getVcs());
		}
		if (null != cdto.getRepoPath()) {
			cd.setRepoPath(cdto.getRepoPath());
		}
		if (null != cdto.getKind()) {
			// BOARD_DOCUMENT marks a board's document series (board-documents.md D1) and DOCUMENT a
			// person's documents (TPF-307): both are set when the component is made, and nothing turns
			// one kind into the other afterwards.
			refuseKindChange(cd.getKind(), cdto.getKind());
			cd.setKind(cdto.getKind());
		}
		if (null != cdto.getAuthentication()) {
			cd.setAuthentication(cdto.getAuthentication());
		}
		if (null != cdto.getDefaultConfig()) {
			cd.setDefaultConfig(cdto.getDefaultConfig());
		}
		if(null != cdto.getVersionType()){
			cd.setVersionType(cdto.getVersionType());
		}
		if(null != cdto.getMarketingVersionSchema()){
			cd.setMarketingVersionSchema(cdto.getMarketingVersionSchema());
		}
		if (null != cdto.getApprovalPolicy()) {
			// Setting a per-component policy that differs from what's
			// stored: stale per-rule refs (disables / output-overrides)
			// target the previous policy's rule UUIDs and have no meaning
			// under the new one. Drop them rather than orphan them. This
			// covers manual→manual switches and the org-rule→manual
			// transition (cd.approvalPolicy null prior). The refs block
			// further down will reapply explicitly if cdto carries them.
			if (!cdto.getApprovalPolicy().equals(cd.getApprovalPolicy())) {
				cd.setGlobalInputEventRefs(null);
			}
			cd.setApprovalPolicy(cdto.getApprovalPolicy());
		} else if (Boolean.TRUE.equals(cdto.getClearApprovalPolicy()) && null != cd.getApprovalPolicy()) {
			// Explicit clear path — UI sends this flag when the operator
			// hits the clearable X on the policy dropdown. Drop the refs
			// alongside, since they're tied to the cleared policy's rules.
			cd.setGlobalInputEventRefs(null);
			cd.setApprovalPolicy(null);
		}
		// Every uuid a rule names resolves to exactly one action, and every rule uuid to one
		// rule: a list carrying a uuid twice is refused for every caller (task TEA-7, round 3,
		// T-5). This is the one writer of both lists.
		if (null != cdto.getReleaseInputTriggers()) {
			cdto.getReleaseInputTriggers().forEach(t -> {
				if (null == t.getUuid()) t.setUuid(UUID.randomUUID());
			});
			Utils.requireDistinctUuids(cdto.getReleaseInputTriggers().stream().map(ComponentData.ReleaseInputEvent::getUuid)
					.toList(), "Rule", "component");
			cd.setReleaseInputTriggers(cdto.getReleaseInputTriggers());
		}
		if (null != cdto.getOutputTriggers()) {
			cdto.getOutputTriggers().forEach(t -> {
				if (null == t.getUuid()) t.setUuid(UUID.randomUUID());
			});
			Utils.requireDistinctUuids(cdto.getOutputTriggers().stream().map(ComponentData.ReleaseOutputEvent::getUuid)
					.toList(), "Output event", "component");
			cd.setOutputTriggers(cdto.getOutputTriggers());
		}
		if (null != cdto.getGlobalInputEventRefs()) {
			// one ref per global rule (task TEA-7, round 5, rule A extended): the engine and the
			// stamps read refs by the rule's uuid
			Utils.requireDistinctUuids(cdto.getGlobalInputEventRefs().stream().filter(java.util.Objects::nonNull)
					.map(ComponentData.GlobalInputEventRef::getUuid).toList(), "Global rule ref", "component");
			cd.setGlobalInputEventRefs(cdto.getGlobalInputEventRefs());
		}
		if (null != cdto.getStatus()) {
			// FDAW-12 D4: an archive through an update asks the package retention guard. No input sets the status
			// today; a caller that ever does must take packageRetentionGuard.lock(org) before this row lock.
			if (StatusEnum.ARCHIVED == cdto.getStatus() && StatusEnum.ARCHIVED != cd.getStatus()) {
				packageRetentionGuard.assertComponentArchivable(cd);
			}
			cd.setStatus(cdto.getStatus());
		}
		if (null != cdto.getIdentifiers()) cd.setIdentifiers(cdto.getIdentifiers());
		if (null != cdto.getNature()) cd.setNature(cdto.getNature());
		if (null != cdto.getActionGuards()) cd.setActionGuards(cdto.getActionGuards());
		if (null != cdto.getDeviceClass()) {
			// Setting deviceClass to NONE retracts the device window with it. Left behind,
			// the window stays RESOLVABLE -- the resolver reads the profile, not the class
			// -- so a component that is no longer a device would keep stamping a device
			// commitment onto its releases' exports. Recorded as a REMOVED event rather
			// than deleted quietly: withdrawing a regulatory claim is itself a fact.
			retractWindowOnDeviceClassNone(cd, cdto.getDeviceClass(), wu);
			cd.setDeviceClass(cdto.getDeviceClass());
		}
		if (null != cdto.getMedicalProfile()) {
			// CARRY THE WINDOW ACROSS THE PROFILE REPLACEMENT. MedicalProfileInput has no
			// deviceSupportWindow field, so this assignment replaces the whole profile with
			// one that cannot carry it: without this, toggling udiBearing would silently
			// retract a declared regulatory commitment. Exactly the failure
			// ShippedProductService.update guards against on the batch side.
			ComponentData.DeviceSupportWindow carried = (null == cd.getMedicalProfile())
					? null : cd.getMedicalProfile().getDeviceSupportWindow();
			cd.setMedicalProfile(cdto.getMedicalProfile());
			if (null != carried && null == cd.getMedicalProfile().getDeviceSupportWindow()) {
				cd.getMedicalProfile().setDeviceSupportWindow(carried);
			}
		}
		applyDeviceSupportWindowPatch(cd, cdto, wu);
		if (null != cdto.getBranchSuffixMode()) {
			// INHERIT clears the override (defers to org setting) — store as null for a cleaner record
			cd.setBranchSuffixMode(cdto.getBranchSuffixMode() == io.reliza.common.CommonVariables.BranchSuffixMode.INHERIT
					? null : cdto.getBranchSuffixMode());
		}
		if (null != cdto.getSidPurlOverride()) {
			SidPurlOverride incoming = cdto.getSidPurlOverride();
			// Normalize INHERIT → null so we can compare against the stored value, which
			// the factory and update path both keep null-canonicalized.
			SidPurlOverride normalized = incoming == SidPurlOverride.INHERIT ? null : incoming;
			// Only enforce org-mode policy when the override is actually changing.
			// Otherwise a saved-when-FLEXIBLE component can never be edited again
			// after the org flips to STRICT/DISABLED — the dto sends the stored override
			// on every save, and validateSidOverrideAgainstOrg would reject it.
			if (!java.util.Objects.equals(normalized, cd.getSidPurlOverride())) {
				validateSidOverrideAgainstOrg(cd.getOrg(), incoming);
			}
			cd.setSidPurlOverride(normalized);
		}
		if (null != cdto.getSidAuthoritySegments()) {
			List<String> segments = cdto.getSidAuthoritySegments();
			// Validate non-empty segments (symmetry with applySidPurlPatch and
			// PerspectiveService.updateSidPurl); empty list clears.
			if (!segments.isEmpty()
					&& !segments.equals(cd.getSidAuthoritySegments())) {
				var vr = io.reliza.common.SidPurlUtils.validateAuthoritySegments(segments);
				if (!vr.valid()) {
					throw new RelizaException("sidAuthoritySegments invalid: " + vr.error());
				}
			}
			cd.setSidAuthoritySegments(segments.isEmpty() ? null : segments);
		}
		if (null != cdto.getIsInternal()) cd.setIsInternal(cdto.getIsInternal());
		// Read before the patch: a PRODUCT component's supplier change invalidates (SCORE-71 ADR-9).
		String supplierBefore = cd.getSupplierName();
		DeclaredComponentFields.patch(cd, cdto.getLicenseExpression(), cdto.getLicenseUrl(), cdto.getSupplierName())
				.applyTo(cd);
		if (null != cdto.getLeads()) cd.setLeads(cdto.getLeads());
		// Durable owner (RFC Phase 4b): validate the ref synchronously (no DB
		// FK backs it) against the component's org before storing. Null = no
		// change; an invalid ref throws before any save.
		// clearOwner wins over owner: an explicit "remove it" should not be
		// silently ignored because a stale owner object rode along in the
		// same payload.
		if (Boolean.TRUE.equals(cdto.getClearOwner())) {
			cd.setOwner(null);
		} else if (null != cdto.getOwner()) {
			componentOwnershipService.validateOwner(cdto.getOwner(), cd.getOrg());
			cd.setOwner(cdto.getOwner());
		}
		// Contacts are operator free text rendered back into the team UI, so
		// HTML-sanitize at this chokepoint (covers every updateComponent caller,
		// not just the GraphQL boundary) before they hit the JSONB record.
		if (null != cdto.getContacts()) cd.setContacts(ComponentData.sanitizeContacts(cdto.getContacts()));
		// sidPurl collision check after all field mutations have been applied so the
		// candidate {cd} reflects exactly what would be saved (name, sidPurlOverride,
		// sidAuthoritySegments, isInternal). Pass cd.getUuid() as excludeUuid so the
		// candidate's own pre-update DB row isn't compared against itself.
		checkSidCollision(cd, cd.getUuid());
		Map<String,Object> componentData = Utils.dataToRecord(cd);
		comp = saveComponent(comp, componentData, wu, WiringWrite.WRITE);
		// The supplier is in every release's node facts; a nested product row rebuilt alone
		// after it would be written apart in the products above (SCORE-71 ADR-9).
		if (ComponentType.PRODUCT == cd.getType() && !Objects.equals(supplierBefore, cd.getSupplierName())) {
			releaseService.invalidateMergedSbomRowsOfComponent(cd);
		}
		return comp;
	}
	
	/**
	 * {@link #handleRemoveUserFromTriggers} in a transaction of its own, for a caller whose own
	 * write must not depend on it (deactivating a user). Joining the caller's transaction, a
	 * RuntimeException here -- one component of the org that cannot be saved -- would mark that
	 * transaction rollback-only even if the caller catches it, and its commit would fail. Here it
	 * rolls back this org's scrub alone. Call it on the Spring proxy, from another bean: a call
	 * from inside this class would run in the caller's transaction.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void handleRemoveUserFromTriggersInNewTransaction (UUID org, UUID user, final WhoUpdated wu) {
		handleRemoveUserFromTriggers(org, user, wu);
	}

	@Transactional
	public void handleRemoveUserFromTriggers (UUID org, UUID user, final WhoUpdated wu) {
		// The org listing is an unlocked scan for candidates only; the removal is decided again on
		// the row read under its lock, and that fresh copy is what gets saved.
		var comps = listComponentDataByOrganization(org, ComponentType.ANY);
		comps.forEach(cd -> {
			boolean names = null != cd.getOutputTriggers() && cd.getOutputTriggers().stream()
					.anyMatch(t -> null != t && null != t.getUsers() && t.getUsers().contains(user));
			if (names) {
				try {
					removeUserFromActions(cd.getUuid(), user, wu);
				} catch (RelizaException e) {
					log.error("Error updating triggers on user delete for comp = " + cd.getUuid(), e);
				}
			}
		});
	}

	/**
	 * Apply the device support window patch (D7), with the clear flag idiom eos/eol already
	 * use on releases: OMITTED leaves the stored value alone, {@code clearDeviceSupportWindow}
	 * removes it, and an EMPTY OBJECT IS NOT A CLEAR.
	 *
	 * <p>That last rule is the one worth stating. An empty window is a serialization accident
	 * waiting to happen -- a UI that binds two date pickers and posts whatever they hold sends
	 * {@code {}} the moment both are blank, and if that meant "clear" then opening the form and
	 * saving anything else would silently retract a regulatory commitment. Clearing has to be
	 * asked for.
	 *
	 * @throws RelizaException when a window is declared on a component without a device class
	 */
	static void applyDeviceSupportWindowPatch (ComponentData cd, ComponentDto cdto, WhoUpdated wu)
			throws RelizaException {
		if (Boolean.TRUE.equals(cdto.getClearDeviceSupportWindow())) {
			if (null != cd.getMedicalProfile()
					&& null != cd.getMedicalProfile().getDeviceSupportWindow()) {
				recordWindowEvent(cd, cd.getMedicalProfile().getDeviceSupportWindow(), null, wu);
				cd.getMedicalProfile().setDeviceSupportWindow(null);
			}
			return;
		}
		ComponentData.DeviceSupportWindow patch = cdto.getDeviceSupportWindow();
		if (null == patch) return;

		// Only meaningful on a device. Rejected rather than stored-and-ignored: a support
		// window recorded against a component that is not a device would be read back by the
		// resolver, reach a generated document, and describe a device that does not exist.
		if (null == cd.getDeviceClass() || ComponentData.DeviceClass.NONE == cd.getDeviceClass()) {
			throw new RelizaException("A device support window can only be declared on a"
					+ " component with a device class. Set deviceClass first, or clear the"
					+ " window.");
		}
		// A PATCH, MERGED OVER WHAT IS STORED -- not a replacement. eos and eol are
		// independently optional on the input, so posting {eos} alone used to store {eos, null}
		// and silently retract a declared end of sale: a regulatory commitment withdrawn by
		// omission, which is precisely what clearDeviceSupportWindow exists to make explicit.
		// Same rule the batch override follows in ShippedProductService.update.
		ComponentData.DeviceSupportWindow stored = null == cd.getMedicalProfile()
				? null : cd.getMedicalProfile().getDeviceSupportWindow();
		if (null != stored) {
			if (null == patch.getEos()) patch.setEos(stored.getEos());
			if (null == patch.getEol()) patch.setEol(stored.getEol());
		}
		// No order rule here (FDAW-3, B3). Under IMDRF N70 end of life is the last sale date and
		// normally precedes end of support, so any pair of dates is stored as declared; the odd
		// order (eos before eol) is a derived warning on read, DeviceWindowWarning.of, never a
		// refusal.
		// PROVENANCE IS SERVER-SET, always. The input type deliberately omits assertedBy and
		// source, because a caller that could attribute a regulatory claim to someone else is a
		// caller that can forge one. assessedAt stays caller-supplied so earlier work can be
		// recorded honestly -- the same split the component attestations use -- and defaults to
		// the time of the write, which is what the schema promises.
		patch.setAssertedBy(null == wu ? null : wu.getLastUpdatedBy());
		patch.setSource(null == wu || null == wu.getCreatedType()
				? ProgrammaticType.MANUAL : wu.getCreatedType());
		if (null == patch.getAssessedAt() || patch.getAssessedAt().isBlank()) {
			patch.setAssessedAt(DateTimeFormatter.ISO_INSTANT.format(
					ZonedDateTime.now(ZoneOffset.UTC).toInstant()));
		}
		if (null == cd.getMedicalProfile()) cd.setMedicalProfile(new ComponentData.MedicalProfile());
		ComponentData.DeviceSupportWindow previous = stored;
		recordWindowEvent(cd, previous, patch, wu);
		cd.getMedicalProfile().setDeviceSupportWindow(patch);
	}

	/**
	 * Retract the device window when a component stops being a device.
	 *
	 * <p>Left behind, the window stays RESOLVABLE: {@code DeviceLifecycleResolver} reads the
	 * medical profile, not the device class, so a component that is no longer a device would
	 * keep stamping a device commitment onto its releases' exports. Recorded as a REMOVED event
	 * rather than deleted quietly -- withdrawing a regulatory claim is itself a fact.
	 *
	 * <p>Package-private for the same reason {@code applyDeviceSupportWindowPatch} is: the rule
	 * is worth a test of its own, and burying it inline in updateComponent would leave it
	 * covered only by whatever happened to exercise that method.
	 */
	static void retractWindowOnDeviceClassNone (ComponentData cd, ComponentData.DeviceClass incoming,
			WhoUpdated wu) {
		if (ComponentData.DeviceClass.NONE != incoming) return;
		if (null == cd.getMedicalProfile() || null == cd.getMedicalProfile().getDeviceSupportWindow()) return;
		recordWindowEvent(cd, cd.getMedicalProfile().getDeviceSupportWindow(), null, wu);
		cd.getMedicalProfile().setDeviceSupportWindow(null);
	}

	/** One update event per window change, so the commitment's history is on the record. */
	private static void recordWindowEvent (ComponentData cd, ComponentData.DeviceSupportWindow before,
			ComponentData.DeviceSupportWindow after, WhoUpdated wu) {
		String oldValue = describeWindow(before);
		String newValue = describeWindow(after);
		if (java.util.Objects.equals(oldValue, newValue)) return;
		ComponentData.ComponentUpdateAction action = (null == before)
				? ComponentData.ComponentUpdateAction.ADDED
				: (null == after ? ComponentData.ComponentUpdateAction.REMOVED
						: ComponentData.ComponentUpdateAction.CHANGED);
		cd.addUpdateEvent(new ComponentData.ComponentUpdateEvent(
				ComponentData.ComponentUpdateScope.DEVICE_SUPPORT_WINDOW,
				action, oldValue, newValue, ZonedDateTime.now(ZoneOffset.UTC), wu));
	}

	/** The window as one comparable line. "not declared" is a value, not an absence. */
	private static String describeWindow (ComponentData.DeviceSupportWindow w) {
		if (null == w) return null;
		return "eos=" + (null == w.getEos() ? "null" : w.getEos())
				+ ", eol=" + (null == w.getEol() ? "null" : w.getEol());
	}

	@Transactional
	public Component updateComponentResourceGroup (@NonNull UUID ComponentId, @NonNull UUID appId, WhoUpdated wu) throws RelizaException {
		Component proj = null;
		Optional<Component> op = lockedComponentRow(ComponentId);
		if (op.isPresent()) {
			proj = op.get();
			ComponentData pd = ComponentData.dataFromRecord(proj);
			
			// verify that app exists and belongs to same org
			Optional<ResourceGroupData> optApp = Optional.empty();
			if (!CommonVariables.DEFAULT_RESOURCE_GROUP.equals(appId)) {
				optApp = resourceGroupService.getResourceGroupData(appId, pd.getOrg());
			}
			if (!CommonVariables.DEFAULT_RESOURCE_GROUP.equals(appId) && optApp.isEmpty()) {
				throw new RelizaException("Wrong resourceGroup = " + appId);
			} else {
				pd.setResourceGroup(appId);
				Map<String,Object> ComponentData = Utils.dataToRecord(pd);
				proj = saveComponent(proj, ComponentData, wu);
			}
		}
		return proj;
	}
	
	@Transactional
	public Component setComponentVersion (UUID ComponentUuid, String versionSchema, WhoUpdated wu) throws RelizaException {
		Component p = lockedComponentRow(ComponentUuid).get();
		ComponentData pd = ComponentData.dataFromRecord(p);
		pd.setVersionSchema(versionSchema);
		return saveComponent(p, Utils.dataToRecord(pd), wu);
	}
	
	/**
	 * The component's data read under a row write lock, for a caller about to modify a JSONB list
	 * on it.
	 *
	 * <p>The lock belongs before the read the decision is made from, not before the write. Two
	 * concurrent lock releases that each read the list unlocked would both see the lock active,
	 * both write a LOCK_RELEASE attestation, and only then serialize on the overwrite -- a race
	 * with an audit trail claiming it happened twice. Callers hold the lock across the whole
	 * read-check-write because it is their transaction.
	 */
	@Transactional
	public ComponentData getComponentDataWriteLocked(UUID componentUuid) throws RelizaException {
		// The lock statement locks the row; it does not refresh an instance the session already
		// holds. A caller that scanned this row before taking the lock -- which is exactly what
		// looking a lock up by uuid does -- would otherwise get the pre-lock copy handed back and
		// decide from it, which is the race the lock was taken to close. Same idiom as
		// OssReleaseService.addApprovals; lockedComponentRow does both steps.
		Component c = lockedComponentRow(componentUuid)
				.orElseThrow(() -> new RelizaException("Component not found: " + componentUuid));
		return ComponentData.dataFromRecord(c);
	}

	/**
	 * The component row for a read-modify-write: locked, then re-read. The lock statement locks the row
	 * but hands back an instance this persistence context already holds (open-in-view: the request's
	 * authorization read), so the refresh is what makes the writer decide from the row as committed.
	 * Call it inside the writer's transaction, before anything is decided from the row: outside one the
	 * lock ends with its query and the refresh throws. A caller that wrote rows that come before the
	 * component in the lock order (advisory locks; user, board, task, release rows; then the component;
	 * then its branches) flushes them first.
	 *
	 * <p>The lock query is JPQL on Component, so Hibernate's AUTO flush writes this transaction's own
	 * pending component changes before it runs, and the refresh re-reads a row that already holds them
	 * (two writers of one component in one transaction, e.g. a declarative entry's update then stamp).
	 * Plain reads are not blocked: a row lock never blocks a plain SELECT in Postgres.
	 */
	private Optional<Component> lockedComponentRow(UUID componentUuid) {
		Optional<Component> c = repository.findByIdWriteLocked(componentUuid);
		c.ifPresent(entityManager::refresh);
		return c;
	}

	/**
	 * TPF-61: refuse a save prepared from another revision than the stored one. {@code lockedRow} must be
	 * the row {@link #lockAndRefresh} or {@link #lockedComponentRow} returned (both lock the same way):
	 * every committed save adds exactly one to the revision
	 * under that lock, so equality there means nothing changed since the caller read. Null skips the check
	 * (declarative applies, the CLI, the Terraform provider and older pages send none).
	 */
	private static void assertExpectedRevision(Component lockedRow, Integer expectedRevision)
			throws ComponentRevisionConflictException {
		if (null == expectedRevision || expectedRevision.intValue() == lockedRow.getRevision()) return;
		ComponentData stored = ComponentData.dataFromRecord(lockedRow);
		Object actor = lockedRow.getRecordData().get(CommonVariables.LAST_UPDATED_ACTOR_FIELD);
		throw new ComponentRevisionConflictException(expectedRevision, lockedRow.getRevision(),
				stored.getLastUpdatedBy(), stored.getCreatedType(),
				null == actor ? null : UUID.fromString(actor.toString()), lockedRow.getLastUpdatedDate());
	}
	
	/**
	 * Replace the component's lock list. Persistence only: which locks may be raised or released,
	 * and by whom, is {@code ComponentLockService}'s business -- this keeps the row round-trip in
	 * the one place that owns component rows.
	 */
	@Transactional
	public ComponentData setLocks(UUID componentUuid, List<ComponentLock> locks, WhoUpdated wu)
			throws RelizaException {
		Component c = lockedComponentRow(componentUuid)
				.orElseThrow(() -> new RelizaException("Component not found: " + componentUuid));
		ComponentData cd = ComponentData.dataFromRecord(c);
		cd.setLocks(locks == null ? new LinkedList<>() : locks);
		return ComponentData.dataFromRecord(saveComponent(c, Utils.dataToRecord(cd), wu));
	}

	static final String SAFETY_CLASS_BOARD_DOCUMENT = "A board document has no safety class";
	static final String SAFETY_CLASS_ARCHIVED = "This component is archived: its safety class cannot be declared";
	static final String SAFETY_CLASS_CAP = "This component already has " + DeclaredSafetyClasses.MAX_DECLARATIONS
			+ " safety class declarations, the most it can hold";

	/**
	 * Appends one manufacturer declaration of a safety class (SAFE-58 3.3) under the component's row lock:
	 * earlier entries are kept unchanged; a board document, an archived component and a component that
	 * already holds {@link DeclaredSafetyClasses#MAX_DECLARATIONS} entries are refused with nothing written.
	 * {@code declaredBy} is the caller and {@code declaredAt} the server's UTC instant; neither is an input.
	 * The one save that writes the list ({@link SafetyClassWrite#WRITE}); authorisation is the caller's.
	 */
	@Transactional
	public ComponentData declareSafetyClass(UUID componentUuid, DeclaredSafetyClasses.Validated v, UUID declaredBy,
			WhoUpdated wu) throws RelizaException {
		Component c = lockedComponentRow(componentUuid)
				.orElseThrow(() -> new RelizaException("Component not found"));
		ComponentData cd = ComponentData.dataFromRecord(c);
		if (ComponentKind.BOARD_DOCUMENT == cd.getKind()) throw new RelizaException(SAFETY_CLASS_BOARD_DOCUMENT);
		if (StatusEnum.ARCHIVED == cd.getStatus()) throw new RelizaException(SAFETY_CLASS_ARCHIVED);
		List<DeclaredSafetyClass> list = new ArrayList<>(cd.getDeclaredSafetyClasses());
		if (list.size() >= DeclaredSafetyClasses.MAX_DECLARATIONS) throw new RelizaException(SAFETY_CLASS_CAP);
		list.add(new DeclaredSafetyClass(v.scheme().key(), v.level(), v.reason(), v.riskFileReference(), declaredBy,
				DateTimeFormatter.ISO_INSTANT.format(Instant.now().truncatedTo(ChronoUnit.MILLIS))));
		cd.setDeclaredSafetyClasses(list);
		return ComponentData.dataFromRecord(saveComponent(c, Utils.dataToRecord(cd), wu, WiringWrite.CARRY,
				SafetyClassWrite.WRITE));
	}

	/**
	 * The component's TEA-facing id, minted on the first call and returned unchanged after that
	 * (task TEA-2). Its production caller is the first TEA publication of the component (task
	 * TEA-5). Under the {@code TEA_ID_MINT} transaction lock, then the row refreshed, as
	 * {@code OrganizationService.ensureTeaUuid}. The mint is one conditional single-key statement
	 * (TEA-5 round 4, decision 24): no revision bump, no audit row, never the whole-record funnel,
	 * so it neither erases nor is erased by a concurrent {@link #saveComponent}, which carries the
	 * stored id forward under the row lock.
	 */
	@Transactional
	public UUID ensureTeaUuid(UUID componentUuid, WhoUpdated wu) throws RelizaException {
		repository.lockTeaIdMint(AdvisoryLockKey.TEA_ID_MINT.getQueryVal(), componentUuid.toString());
		Component c = repository.findById(componentUuid)
				.orElseThrow(() -> new RelizaException("Component not found: " + componentUuid));
		if (null != entityManager) entityManager.refresh(c);
		UUID existing = ComponentData.dataFromRecord(c).getTeaUuid();
		if (null != existing) return existing;
		UUID teaUuid = UUID.randomUUID();
		int updated;
		try {
			updated = repository.mintTeaUuid(componentUuid, teaUuid.toString());
		} catch (DataIntegrityViolationException e) {
			log.error("The TEA id of component " + componentUuid + " could not be assigned", e);
			throw new RelizaException("the TEA id of component " + componentUuid + " could not be assigned: "
					+ e.getMostSpecificCause().getMessage());
		}
		// the request's or the transaction's managed instance must read the id from here on
		if (null != entityManager) entityManager.refresh(c);
		if (1 == updated) {
			log.info("TEA id minted for component " + componentUuid + ": " + teaUuid);
			return teaUuid;
		}
		UUID stored = ComponentData.dataFromRecord(c).getTeaUuid();
		if (null != stored) return stored;
		throw new RelizaException("Component not found: " + componentUuid);
	}

	/**
	 * Removes the user from the recipients of the component's actions, on the row locked for the
	 * save. The one writer of an action list besides {@link #updateComponent}: it writes the
	 * stored list it read under the lock with only the recipients changed, so it saves in
	 * {@link WiringWrite#WRITE} mode (the stamps of TEA-7 round 5 do not cover recipients).
	 */
	private void removeUserFromActions(UUID componentUuid, UUID user, WhoUpdated wu) throws RelizaException {
		Optional<Component> oc = lockAndRefresh(componentUuid);
		if (oc.isEmpty()) return;
		ComponentData cd = ComponentData.dataFromRecord(oc.get());
		if (null == cd.getOutputTriggers()) return;
		boolean changed = false;
		for (ComponentData.ReleaseOutputEvent t : cd.getOutputTriggers()) {
			if (null != t && null != t.getUsers() && t.getUsers().contains(user)) {
				LinkedHashSet<UUID> cleanedUsers = new LinkedHashSet<>(t.getUsers());
				cleanedUsers.remove(user);
				t.setUsers(cleanedUsers);
				changed = true;
			}
		}
		if (changed) saveComponent(oc.get(), Utils.dataToRecord(cd), wu, WiringWrite.WRITE);
	}

	/**
	 * How a whole-record save treats the five keys {@link #updateComponent} alone writes (task
	 * TEA-7, round 5, T-13): {@code CARRY} writes the stored name, approval policy, actions, rules
	 * and global-rule refs back over the caller's record (a stale copy restores nothing), {@code
	 * WRITE} writes the caller's. Both carry the stored TEA id.
	 */
	enum WiringWrite { CARRY, WRITE }

	/**
	 * How a whole-record save treats the manufacturer's declared safety classes (SAFE-58 3.3): {@code CARRY}
	 * writes the locked row's list back over the caller's record (absent stays absent), so a save prepared
	 * from a stale copy cannot drop or rewrite a declaration; {@code WRITE} writes the caller's list and is
	 * used only by {@link #declareSafetyClass}.
	 */
	enum SafetyClassWrite { CARRY, WRITE }

	/** The keys {@link WiringWrite#CARRY} writes back from the locked row. */
	static final List<String> WIRING_KEYS = List.of(CommonVariables.NAME_FIELD, "approvalPolicy", "outputTriggers",
			"releaseInputTriggers", "globalInputEventRefs");

	@Transactional
	private Component saveComponent (Component p, Map<String,Object> recordData, WhoUpdated wu) throws RelizaException {
		return saveComponent(p, recordData, wu, WiringWrite.CARRY, SafetyClassWrite.CARRY);
	}

	@Transactional
	private Component saveComponent (Component p, Map<String,Object> recordData, WhoUpdated wu, WiringWrite mode)
			throws RelizaException {
		return saveComponent(p, recordData, wu, mode, SafetyClassWrite.CARRY);
	}

	@Transactional
	private Component saveComponent (Component p, Map<String,Object> recordData, WhoUpdated wu, WiringWrite mode,
			SafetyClassWrite safetyClassMode) throws RelizaException {
		// let's add some validation here
		// per schema version 0 we require that schema version 0 has name and organization
		if (null == recordData || recordData.isEmpty() || 
				null == recordData.get(CommonVariables.NAME_FIELD) ||
				null == recordData.get(CommonVariables.ORGANIZATION_FIELD) ||
				null == recordData.get(CommonVariables.TYPE_FIELD)) {
			throw new IllegalStateException("Component must have name, type and organization in record data");
		}
		
		Optional<Component> op = getComponentService.getComponent(p.getUuid());
		if (op.isPresent()) {
			recordData = withStoredKeys(recordData, repository.lockRowForUpdate(p.getUuid()), mode, safetyClassMode);
			auditService.createAndSaveAuditRecord(TableName.COMPONENTS, p);
			p.setRevision(p.getRevision() + 1);
			p.setLastUpdatedDate(ZonedDateTime.now());
		}
		p.setRecordData(recordData);
		p = (Component) WhoUpdated.injectWhoUpdatedData(p, wu);
		return repository.save(p);
	}

	/**
	 * The caller's record with the locked row's TEA id, in {@link WiringWrite#CARRY} mode its
	 * five wiring keys, and in {@link SafetyClassWrite#CARRY} mode its declared safety classes, in
	 * place of the caller's (absent stays absent). A row that is gone leaves the record as the
	 * caller sent it, without a TEA id.
	 */
	@SuppressWarnings("unchecked")
	static Map<String, Object> withStoredKeys(Map<String, Object> recordData, Optional<String> storedJson,
			WiringWrite mode, SafetyClassWrite safetyClassMode) {
		Map<String, Object> stored = storedJson.map(json -> (Map<String, Object>) Utils.OM.readValue(json, Map.class))
				.orElse(Map.of());
		Object teaUuid = stored.get(CommonVariables.TEA_UUID_FIELD);
		Map<String, Object> out = Utils.withStoredTeaUuid(recordData,
				Optional.ofNullable(null == teaUuid ? null : teaUuid.toString()));
		if (WiringWrite.CARRY == mode && storedJson.isPresent()) {
			for (String key : WIRING_KEYS) {
				if (stored.containsKey(key)) out.put(key, stored.get(key));
				else out.remove(key);
			}
		}
		if (SafetyClassWrite.CARRY == safetyClassMode && storedJson.isPresent()) {
			if (stored.containsKey(DeclaredSafetyClasses.RECORD_KEY)) {
				out.put(DeclaredSafetyClasses.RECORD_KEY, stored.get(DeclaredSafetyClasses.RECORD_KEY));
			} else {
				out.remove(DeclaredSafetyClasses.RECORD_KEY);
			}
		}
		return out;
	}

	public void saveAll(List<Component> Components){
		repository.saveAll(Components);
	}
	
	/**
	 * This method aggregates dependencies from all branches of specific Component
	 * and presents them as a single list of Component dependencies of this Component
	 * @param ComponentUuid UUID of the Component for which we are computing dependencies
	 * @return List of ComponentData - those are dependencies of this Component
	 */
	/*
	public List<ComponentData> listComponentDependencies (UUID ComponentUuid) {
		List<ComponentData> dependencyList = new LinkedList<>();
		// First, get collect all branches of the Component
		Collection<BranchData> branchDataList = branchService.listBranchDataOfComponent(ComponentUuid, StatusEnum.ACTIVE);
		Set<UUID> dependencyBranchUuidSet = new LinkedHashSet<>();
		branchDataList.forEach(bd -> {
			dependencyBranchUuidSet.addAll(bd.getComponents());
		});
		
		Iterable<Component> dependencyComponents = repository.findAllById(dependencyUuidSet);
		dependencyComponents.forEach(dp -> {
			ComponentData projData = ComponentData.dataFromRecord(dp);
			dependencyList.add(projData);
		});
		return dependencyList;
	}
	*/
	
	/**
	 * Get Component by sce UUID
	 * @param branchUuid - UUID of sce for which we're locating parent product
	 * @return Optional of Component
	 */
	private Optional<Component> getComponentBySourceCodeEntry (UUID sceUuid) {
		Optional<Component> proj = Optional.empty();
		List<Component> Components = repository.findComponentsBySce(sceUuid.toString());
		if (!Components.isEmpty()) {
			proj = Optional.of(Components.get(0));
		}
		return proj;
	}
	
	public Optional<ComponentData> getComponentDataBySourceCodeEntry (UUID sceUuid) {
		Optional<ComponentData> opd = Optional.empty();
		Optional<Component> proj = getComponentBySourceCodeEntry(sceUuid);
		if (proj.isPresent()) {
			opd = Optional.of(ComponentData.dataFromRecord(proj.get()));
		}
		return opd;
	}

	/**
	 * Set the component's VCS repository. Only {@code vcs} is taken from the caller: the rest of the
	 * record is the row as committed, read under the row lock, and the fresh data is returned.
	 */
	@Transactional
	public ComponentData updateComponentVcsRepo(ComponentData componentData, UUID vcsUuid, WhoUpdated wu) throws RelizaException {
		// verify that vcs repo exists
		Optional<VcsRepository> vcsRepo = vcsRepositoryService.getVcsRepository(vcsUuid);
		if (vcsRepo.isPresent()) {
			Component c = lockedComponentRow(componentData.getUuid()).get();
			ComponentData fresh = ComponentData.dataFromRecord(c);
			fresh.setVcs(vcsUuid);
			saveComponent(c, Utils.dataToRecord(fresh), wu);
			return fresh;
		}
		return componentData;
	}
	
	@Transactional
	public Boolean archiveComponent(UUID ComponentUuid, WhoUpdated wu) throws RelizaException {
		Boolean archived = false;
		// FDAW-12 3.6: the organisation's retention lock before the row lock (a component never changes
		// organisation, so the unlocked read names the right one); the guard asks under both
		getComponentService.getComponentData(ComponentUuid).ifPresent(c -> packageRetentionGuard.lock(c.getOrg()));
		Optional<Component> op = lockedComponentRow(ComponentUuid);
		if (op.isPresent()) {
			ComponentData pd = ComponentData.dataFromRecord(op.get());
			if (StatusEnum.ARCHIVED != pd.getStatus()) packageRetentionGuard.assertComponentArchivable(pd);
			pd.setStatus(StatusEnum.ARCHIVED);
			Map<String,Object> recordData = Utils.dataToRecord(pd);
			saveComponent(op.get(), recordData, wu);
			
			// Archive all branches of this component
			branchService.archiveAllBranchesOfComponent(ComponentUuid, wu);
			
			for (ApiKeyData apiKey : apiKeyService.listApiKeyDataByObjUuidAndType(ComponentUuid, ApiTypeEnum.COMPONENT, pd.getOrg())) {
				apiKeyService.deleteApiKey(apiKey.getUuid(), wu);
			}
			archived = true;
		}
		return archived;
	}
	
	public UUID resolveProductIdFromProductString(String inputProduct, UUID org) {
		UUID productId = null;
		if (StringUtils.isNotEmpty(inputProduct)) {
			if (Utils.isStringUuid(inputProduct)) {
				productId = UUID.fromString(inputProduct);
			} else {
				var product = listComponentDataByOrganization(org, ComponentType.PRODUCT).stream()
						.filter(prod -> {
							return prod.getName().equalsIgnoreCase(inputProduct);
						}).findAny().orElse(null);
				if (null != product) productId = product.getUuid();
			}
		}
		return productId;
	}
	
	@Transactional
	public Component setComponentVisibility (UUID ComponentUuid, VisibilitySetting visibility, WhoUpdated wu) throws RelizaException {
		Component p = lockedComponentRow(ComponentUuid).get();
		ComponentData pd = ComponentData.dataFromRecord(p);
		pd.setVisibilitySetting(visibility);
		return saveComponent(p, Utils.dataToRecord(pd), wu);
	}
	
	/**
	 * The creation form: the perspectives of a component a create-in-perspective path has just made
	 * (ComponentDataFetcher, ReleaseDatafetcher, SaasComponentDataFetcher). Not gated: creating into a
	 * PUBLIC perspective is accepted (TEA-9 round 2; a new component has no profile row and no
	 * publication). No membership path of an existing component may call it: those take a
	 * {@link TeaProfileService.TeaCaller} through the gated overloads below (task TEA-14).
	 */
	@Transactional
	public Component setPerspectives (UUID componentUuid, Collection<UUID> perspectiveUuids, WhoUpdated wu) throws RelizaException {
		Component c = lockedComponentRow(componentUuid).get();
		return writePerspectives(c, perspectiveUuids, wu);
	}

	/**
	 * Set the component's perspectives to exactly these, under the row lock: the TEA-8 sweep, then
	 * the TEA gate on the swept set with the caller's standing (task TEA-9, moved under the lock by
	 * TEA-14: an archived component never gains ENABLED or PUBLIC, and a change that makes the
	 * component resolve PUBLIC needs an organization admin), then the write. The gate throws before
	 * anything is written. Plain {@code @Transactional}: the transaction owner above is
	 * {@code rollbackFor = RelizaException.class}.
	 */
	@Transactional
	public Component setPerspectives (UUID componentUuid, Collection<UUID> perspectiveUuids,
			TeaProfileService.TeaCaller caller, WhoUpdated wu) throws RelizaException {
		Component c = lockedComponentRow(componentUuid)
				.orElseThrow(() -> new RelizaException("Component not found: " + componentUuid));
		ComponentData locked = ComponentData.dataFromRecord(c);
		List<UUID> swept = ossPerspectiveService.assignablePerspectiveUuids(locked.getOrg(),
				new LinkedHashSet<>(perspectiveUuids));
		teaProfileService.requireMembershipAllowed(locked, swept, caller);
		return writePerspectives(c, swept, wu);
	}

	/**
	 * Add and remove perspectives on a component, the delta applied to the stored set under the row
	 * lock: a removal or an addition another writer committed first is kept. The TEA gate judges the
	 * set as it will be written ({@code stored + add - remove}, read under the lock) with the
	 * caller's standing, so a concurrent add and remove, or a profile change between a check and the
	 * write, cannot write a set the gate never saw (task TEA-14, decision 3). A missing component, or
	 * a delta that changes nothing, writes nothing and asks no gate. A SYSTEM join that widens the
	 * component to PUBLIC is written with a WARN line, its only trace; a SYSTEM change that starts
	 * publish at shipped on an eligible component is refused by the gate before the write, with the
	 * membership text (task FDAW-36, 3.3a (ii)). Plain {@code @Transactional}:
	 * the transaction owner above is {@code rollbackFor = RelizaException.class}.
	 */
	@Transactional
	public void changePerspectives (UUID componentUuid, Collection<UUID> add, Collection<UUID> remove,
			TeaProfileService.TeaCaller caller, WhoUpdated wu) throws RelizaException {
		Optional<Component> oc = lockedComponentRow(componentUuid);
		if (oc.isEmpty()) return;
		Component c = oc.get();
		ComponentData locked = ComponentData.dataFromRecord(c);
		Set<UUID> stored = locked.getPerspectives();
		Set<UUID> current = new LinkedHashSet<>(null == stored ? Set.of() : stored);
		Set<UUID> next = new LinkedHashSet<>(current);
		if (null != add) next.addAll(add);
		if (null != remove) next.removeAll(remove);
		if (next.equals(current)) return;
		TeaProfileService.TeaExposureChange x = teaProfileService.requireMembershipAllowed(locked, next, caller);
		if (TeaProfileService.TeaCaller.SYSTEM == caller && null != x
				&& TeaProfileService.TeaPublicPath.NONE != x.path()) {
			log.warn("Component {} joins the perspectives of its board and resolves to the PUBLIC TEA profile of {}",
					locked.getUuid(), teaProfileService.sourceLabelOf(x));
		}
		writePerspectives(c, next, wu);
	}

	private Component writePerspectives (Component c, Collection<UUID> perspectiveUuids, WhoUpdated wu) throws RelizaException {
		ComponentData cd = ComponentData.dataFromRecord(c);
		// Sweep (task TEA-8): only assignable perspectives are stored. A deleted (ARCHIVED),
		// foreign or unknown perspective is a stale membership and is dropped on every save,
		// whoever saves; the board writer carries the current set forward, so this is tolerant
		// rather than a refusal (the mutation refuses before it gets here).
		Set<UUID> wanted = new LinkedHashSet<>(perspectiveUuids);
		List<UUID> assignable = ossPerspectiveService.assignablePerspectiveUuids(cd.getOrg(), wanted);
		Set<UUID> stale = new LinkedHashSet<>(wanted);
		stale.removeAll(assignable);
		if (!stale.isEmpty()) {
			log.warn("Component {}: dropping stale perspective memberships {} (deleted, foreign or unknown perspectives)",
					cd.getUuid(), stale);
		}
		cd.setPerspectives(new LinkedHashSet<>(assignable));
		// sidPurl collision check: perspective changes can flip resolver enablement and/or
		// authority segments under ENABLED_FLEXIBLE, so the new perspective set has to
		// pass the same (segments, name) uniqueness gate the create/update paths use.
		checkSidCollision(cd, cd.getUuid());
		return saveComponent(c, Utils.dataToRecord(cd), wu);
	}
	
	/**
	 * Outcome of VCS-based component resolution, modeled as data rather than
	 * exceptions so callers that may CREATE on absence can tell the three cases
	 * apart without catch-based control flow. The prod failure mode this
	 * prevents: a caller holding createComponentIfMissing caught EVERY
	 * resolution exception as "not found" -- including AMBIGUOUS -- so once two
	 * duplicate registrations existed, every CI run minted another (30+
	 * observed, one per run). AMBIGUOUS is an operator problem to surface,
	 * never a license to create component N+1.
	 */
	public static enum ComponentResolutionStatus { FOUND, NOT_FOUND, AMBIGUOUS }

	/**
	 * {@code lookup} carries the facts of the VCS lookup behind a result that is
	 * not FOUND, so the caller that decides whether a not-found is a failure can
	 * log it (TPF-250); null when no VCS lookup was made.
	 */
	public static record ComponentResolution(ComponentResolutionStatus status, UUID componentId, String detail,
			VcsLookup lookup, ResolvedBy resolvedBy) {
		/**
		 * The organization, the vcsUri as the lookup was given it (already
		 * normalized, no user part of an http(s) URI), the repoPath, and the VCS
		 * repository uuid (null when the repository is not registered).
		 */
		public static record VcsLookup(UUID orgUuid, String vcsUri, String repoPath, UUID vcsUuid) {}

		/**
		 * Which lookup produced the outcome (TPF-275 3.1): a name reference, the
		 * repository and path lookup, or anything else (a uuid, no lookup at all).
		 * {@link ComponentService#resolutionRefusal} answers a not-found by NAME
		 * unprefixed.
		 */
		public static enum ResolvedBy { NAME, VCS_PATH, OTHER }

		public static ComponentResolution found(UUID componentId) {
			return new ComponentResolution(ComponentResolutionStatus.FOUND, componentId, null, null, ResolvedBy.OTHER);
		}
		public static ComponentResolution foundByName(UUID componentId) {
			return new ComponentResolution(ComponentResolutionStatus.FOUND, componentId, null, null, ResolvedBy.NAME);
		}
		public static ComponentResolution foundByVcsPath(UUID componentId) {
			return new ComponentResolution(ComponentResolutionStatus.FOUND, componentId, null, null, ResolvedBy.VCS_PATH);
		}
		public static ComponentResolution notFound(String detail) {
			return new ComponentResolution(ComponentResolutionStatus.NOT_FOUND, null, detail, null, ResolvedBy.OTHER);
		}
		public static ComponentResolution notFoundByName(String detail) {
			return new ComponentResolution(ComponentResolutionStatus.NOT_FOUND, null, detail, null, ResolvedBy.NAME);
		}
		public static ComponentResolution notFoundByVcsPath(String detail) {
			return new ComponentResolution(ComponentResolutionStatus.NOT_FOUND, null, detail, null, ResolvedBy.VCS_PATH);
		}
		public static ComponentResolution ambiguous(String detail) {
			return new ComponentResolution(ComponentResolutionStatus.AMBIGUOUS, null, detail, null, ResolvedBy.OTHER);
		}
		public static ComponentResolution ambiguousByVcsPath(String detail) {
			return new ComponentResolution(ComponentResolutionStatus.AMBIGUOUS, null, detail, null, ResolvedBy.VCS_PATH);
		}
		public ComponentResolution withLookup(VcsLookup vcsLookup) {
			return new ComponentResolution(status, componentId, detail, vcsLookup, resolvedBy);
		}
	}

	/**
	 * The exception a resolver throws for a resolution that fails its call (TPF-275 3.1, D1):
	 * a not-found by NAME carries the unknown-name text as it is, every other not-found or
	 * ambiguous outcome today's {@code Component cannot be resolved: <detail>}.
	 */
	public static RelizaException resolutionRefusal(ComponentResolution r) {
		if (r.status() == ComponentResolutionStatus.NOT_FOUND && r.resolvedBy() == ComponentResolution.ResolvedBy.NAME) {
			return new RelizaException(r.detail());
		}
		return new RelizaException("Component cannot be resolved: " + r.detail());
	}

	/**
	 * The one ERROR of a VCS not-found that fails the call, written by the caller
	 * right before its throw (TPF-250). Writes nothing for AMBIGUOUS (the inner
	 * lookup logs it once) or for a not-found without a VCS lookup.
	 */
	public static void logResolutionFailed(ComponentResolution r) {
		if (r.status() != ComponentResolutionStatus.NOT_FOUND || null == r.lookup()) return;
		ComponentResolution.VcsLookup l = r.lookup();
		log.error("Component resolution failed : vcsUri={}, repoPath={}, vcsUuid={}, orgUuid={}, error={}",
				LogSafe.text(l.vcsUri()), LogSafe.text(l.repoPath()), l.vcsUuid(), l.orgUuid(), LogSafe.text(r.detail()));
	}

	/** The one DEBUG line of a not-found the caller creates for (createComponentIfMissing, TPF-250). */
	public static void logWillCreate(ComponentResolution r) {
		if (!log.isDebugEnabled()) return;
		ComponentResolution.VcsLookup l = r.lookup();
		log.debug("Component not found, will create due to createComponentIfMissing flag : vcsUri={}, repoPath={}, vcsUuid={}, orgUuid={}, detail={}",
				LogSafe.text(null == l ? null : l.vcsUri()), LogSafe.text(null == l ? null : l.repoPath()),
				null == l ? null : l.vcsUuid(), null == l ? null : l.orgUuid(), LogSafe.text(r.detail()));
	}

	/**
	 * The one ERROR of an auto-create (createComponentIfMissing) the creation
	 * refused with a client error, which nothing else logs (TPF-250); the caller
	 * rethrows the same exception.
	 */
	public static void logAutoCreateFailed(ComponentResolution r, UUID orgUuid, RelizaException e) {
		ComponentResolution.VcsLookup l = r.lookup();
		log.error("Component auto-create failed : vcsUri={}, repoPath={}, vcsUuid={}, orgUuid={}",
				LogSafe.text(null == l ? null : l.vcsUri()), LogSafe.text(null == l ? null : l.repoPath()),
				null == l ? null : l.vcsUuid(), orgUuid, e);
	}

	/**
	 * Tri-state component lookup by VCS repository UUID and repo path within an
	 * organization. Never throws for a resolution outcome.
	 */
	private ComponentResolution componentResolutionByVcsAndPath(UUID vcsUuid, UUID orgUuid, String repoPath) {
		List<Component> components = repository.findAllComponentsByVcsAndPath(vcsUuid.toString(), orgUuid.toString(), repoPath);

		log.debug("Found {} components for vcsUuid={}, orgUuid={}, repoPath={}", components.size(), vcsUuid, orgUuid, repoPath);

		if (components.isEmpty()) {
			return ComponentResolution.notFoundByVcsPath(String.format(
				"Component not found for VCS UUID '%s' and repo path '%s'", vcsUuid, repoPath));
		}

		if (components.size() > 1) {
			String componentIds = components.stream()
				.map(c -> c.getUuid().toString())
				.collect(java.util.stream.Collectors.joining(", "));
			log.error("Multiple components found (ambiguous): vcsUuid={}, orgUuid={}, repoPath={}, count={}, componentIds={}", 
				vcsUuid, orgUuid, repoPath, components.size(), componentIds);
			return ComponentResolution.ambiguousByVcsPath(String.format(
				"Multiple components found for VCS UUID '%s' and repo path '%s'. Component IDs: %s. Please use component UUID instead.", 
				vcsUuid, repoPath, componentIds));
		}

		return ComponentResolution.foundByVcsPath(components.get(0).getUuid());
	}

	/**
	 * Every live (non-archived) component of the org that is bound to a VCS
	 * repository -- the candidate universe for duplicate-registration repair.
	 */
	public List<Component> listLiveVcsComponentsOfOrg(UUID orgUuid) {
		return repository.findLiveVcsComponentsOfOrg(orgUuid.toString());
	}

	/**
	 * Throwing convenience over {@link #componentResolutionByVcsAndPath} for
	 * callers with no create-on-missing semantics (e.g. versionFeatureSet
	 * override resolution): NOT_FOUND and AMBIGUOUS both surface as errors.
	 */
	public ComponentData findComponentDataByVcsAndPath(UUID vcsUuid, UUID orgUuid, String repoPath) throws RelizaException {
		ComponentResolution resolution = componentResolutionByVcsAndPath(vcsUuid, orgUuid, repoPath);
		if (resolution.status() != ComponentResolutionStatus.FOUND) {
			throw new RelizaException(resolution.detail());
		}
		return getComponentService.getComponentData(resolution.componentId())
				.orElseThrow(() -> new RelizaException("Component " + resolution.componentId() + " not found"));
	}
	
	/**
	 * Resolve component ID from input map, supporting both VCS-based and traditional resolution.
	 * This is a convenience method for GraphQL datafetchers that handles both resolution strategies.
	 * Takes a {@link ProgrammaticAuthContext} so the resolved org is available for VCS-based
	 * lookups even with key types whose auth header does not embed it (FREEFORM).
	 *
	 * @param inputMap Map containing component resolution parameters (vcsUri, repoPath, component)
	 * @param authCtx Programmatic auth context (parsed AHP + resolved org)
	 * @return UUID of the resolved component
	 * @throws RelizaException if component resolution fails
	 */
	public UUID resolveComponentIdFromInput(Map<String, Object> inputMap, ProgrammaticAuthContext authCtx) throws RelizaException {
		ComponentResolution resolution = resolveComponentResolutionFromInput(inputMap, authCtx);
		if (resolution.status() == ComponentResolutionStatus.FOUND) return resolution.componentId();
		logResolutionFailed(resolution);
		throw new RelizaException(resolution.detail());
	}

	/**
	 * Tri-state variant of {@link #resolveComponentIdFromInput} for callers that
	 * may CREATE the component when it does not exist (addRelease / getNewVersion
	 * with {@code createComponentIfMissing}). Resolution outcomes come back as
	 * data -- creation is only legitimate on {@code NOT_FOUND}, and {@code
	 * AMBIGUOUS} (duplicate registrations for the same VCS + repoPath) must fail
	 * the call rather than mint another duplicate. Genuine errors that are not
	 * resolution outcomes (wrong key type, VCS/component mismatch) still throw.
	 *
	 * <p>A name reference (TPF-275 3.1): the two refusals of {@link #resolveComponentReference},
	 * then the name selection (the blank refusal first). No hit is a NOT_FOUND by NAME with the
	 * unknown-name text, so a creating caller may create under that name; more than one hit
	 * throws the ambiguity text and never creates. With {@code vcsUri} the one hit must be a
	 * component of that repository, one with no repository and a product included (D12,
	 * {@link #requireVcsUriOfComponent}). A uuid keeps today's check, which compares only when
	 * the component has a repository.
	 */
	public ComponentResolution resolveComponentResolutionFromInput(Map<String, Object> inputMap, ProgrammaticAuthContext authCtx) throws RelizaException {
		CommonVariables.AuthHeaderParse ahp = authCtx == null ? null : authCtx.ahp();
		UUID orgUuid = authCtx == null ? null : authCtx.orgUuid();
		String vcsUri = Utils.normalizeVcsUri((String) inputMap.get("vcsUri"));
		String repoPath = (String) inputMap.get("repoPath");
		String reference = (String) inputMap.get(CommonVariables.COMPONENT_FIELD);

		if (isNameReference(reference)) {
			refuseNameLookupWithout(ahp, orgUuid);
			List<ComponentData> hits = selectByName(
					listComponentDataByOrganization(orgUuid, ComponentType.COMPONENT, ComponentType.PRODUCT), reference);
			if (hits.isEmpty()) return ComponentResolution.notFoundByName(unknownNameText(reference));
			if (hits.size() > 1) throw ambiguousName(reference, hits);
			if (vcsUri != null) requireVcsUriOfComponent(hits.get(0), vcsUri);
			return ComponentResolution.foundByName(hits.get(0).getUuid());
		}

		UUID componentId = Utils.resolveProgrammaticComponentId(reference, ahp);

		if (null == componentId &&
			!(ApiTypeEnum.ORGANIZATION_RW == ahp.getType()
				|| ApiTypeEnum.ORGANIZATION == ahp.getType()
				|| ahp.isRbacKey())) {
			throw new RelizaException("Wrong Key Type");
		}

		// If componentId is already resolved, use it directly
		if (null != componentId) {
			// If vcsUri is also provided, validate it matches the component's VCS; for a uuid
			// only when the component has one (a uuid cannot be given to something else).
			if (vcsUri != null) {
				Optional<ComponentData> ocd = getComponentService.getComponentData(componentId);
				if (ocd.isPresent() && ocd.get().getVcs() != null) {
					requireVcsUriOfComponent(ocd.get(), vcsUri);
				}
			}
			return ComponentResolution.found(componentId);
		}

		// Only attempt VCS-based resolution if componentId is not provided
		if (vcsUri != null) {
			if (orgUuid == null) return ComponentResolution.notFound("Component not found");
			return resolveComponentResolutionByVcsUriAndPath(orgUuid, vcsUri, repoPath);
		}

		return ComponentResolution.notFound("Component not found");
	}
	
	/**
	 * Create a component from VCS URI and optional repository path.
	 * This method will auto-create the VCS repository if it doesn't exist.
	 * 
	 * @param orgUuid Organization UUID
	 * @param vcsUri VCS repository URI
	 * @param repoPath Repository path (can be null for root)
	 * @param vcsDisplayName Display name for VCS repository (optional, used when creating new VCS)
	 * @param vcsType VCS type (optional, defaults to GIT)
	 * @param versionSchema Version schema for the component
	 * @param featureBranchVersionSchema Feature branch version schema
	 * @param wu WhoUpdated tracking
	 * @return ComponentData for the newly created component
	 * @throws RelizaException if creation fails
	 */
	@Transactional
	public ComponentData createComponentFromVcsUri(UUID orgUuid, String vcsUri, String repoPath, String vcsDisplayName, VcsType vcsType,
			String versionSchema, String featureBranchVersionSchema, WhoUpdated wu) throws RelizaException {
		return createComponentFromVcsUri(orgUuid, vcsUri, repoPath, vcsDisplayName, vcsType, versionSchema, featureBranchVersionSchema, null, wu);
	}

	public ComponentData createComponentFromVcsUri(UUID orgUuid, String vcsUri, String repoPath, String vcsDisplayName, VcsType vcsType,
			String versionSchema, String featureBranchVersionSchema, String componentNameOverride, WhoUpdated wu) throws RelizaException {
		// Full canonical form (scheme, user@, git@, trailing .git, scp colon): the
		// VCS row is stored in this form, and deriving the component NAME from a
		// lesser form leaked '.git' into names (e.g. 'repo.git-alpha').
		String cleanVcsUri = Utils.cleanVcsUri(Utils.normalizeVcsUri(vcsUri));
		UUID vcsUuid = provisionVcsRepositoryForCreation(orgUuid, cleanVcsUri, vcsDisplayName, vcsType, wu);
		return createComponentOnRepository(orgUuid, vcsUuid, cleanVcsUri, repoPath, componentNameOverride,
				versionSchema, featureBranchVersionSchema, wu);
	}

	/**
	 * Find or create the VCS repository, committed in its own transaction: the source code entry
	 * the caller records next is created in a REQUIRES_NEW transaction that validates the
	 * repository and cannot see a row still uncommitted in the caller's (PFA-1). The display name
	 * names a new row only.
	 *
	 * <p>TPF-275 D8: two first builds on one unregistered repository provision it at once; the
	 * loser's insert fails on the unique index inside its own transaction, which has already
	 * rolled back when the exception gets here, and one more call finds the row the other one
	 * committed. A second violation propagates.
	 */
	private UUID provisionVcsRepositoryForCreation(UUID orgUuid, String cleanVcsUri, String vcsDisplayName, VcsType vcsType,
			WhoUpdated wu) {
		VcsType effectiveVcsType = (vcsType != null) ? vcsType : VcsType.GIT;
		try {
			return vcsRepositoryService.provisionVcsRepository(orgUuid, cleanVcsUri, vcsDisplayName, effectiveVcsType, wu);
		} catch (DataIntegrityViolationException e) {
			log.error("VCS repository provisioning collided with a concurrent one, provisioning once more : orgUuid={}", orgUuid, e);
			return vcsRepositoryService.provisionVcsRepository(orgUuid, cleanVcsUri, vcsDisplayName, effectiveVcsType, wu);
		}
	}

	/** The creation of an auto-created component on a provisioned repository (name override, else the derived name). */
	private ComponentData createComponentOnRepository(UUID orgUuid, UUID vcsUuid, String cleanVcsUri, String repoPath,
			String componentNameOverride, String versionSchema, String featureBranchVersionSchema, WhoUpdated wu)
			throws RelizaException {
		// Create component (use override name if provided, otherwise resolve from VCS URI)
		String componentName = StringUtils.isNotEmpty(componentNameOverride)
			? componentNameOverride
			: resolveComponentNameFromVcsUri(cleanVcsUri, repoPath);
		
		CreateComponentDto cpd = CreateComponentDto.builder()
				.organization(orgUuid)
				.name(componentName)
				.type(ComponentType.COMPONENT)
				.vcs(vcsUuid)
				.repoPath(repoPath)
				.versionSchema(versionSchema)
				.featureBranchVersioning(featureBranchVersionSchema)
				.build();
		
		Component component = createComponent(cpd, wu);
		return ComponentData.dataFromRecord(component);
	}

	/** What {@link #createComponentIfStillMissing} did: created the component, or found one another call created. */
	public static enum AutoCreateOutcome {
		CREATED,
		/**
		 * The second resolution under the lock found a component: another call created it
		 * meanwhile. The caller authorizes the call for it as for any existing component before
		 * it writes anything (TPF-275 D4); the creation authorization does not carry over.
		 */
		FOUND_EXISTING
	}

	public static record AutoCreateResult(AutoCreateOutcome outcome, ComponentData component) {}

	/** The text of a lock wait that ended without the lock (TPF-275 3.3.3). */
	public static final String AUTO_CREATE_CONTENDED_TEXT =
			"Component creation for this name or repository path is in progress in another request; retry";

	/** TPF-275 D7: how long a creating call waits for the lock of its lookup key; never "0" (no bound for Postgres). */
	static final String AUTO_CREATE_LOCK_TIMEOUT = "30s";

	private volatile String autoCreateLockTimeout = AUTO_CREATE_LOCK_TIMEOUT;

	/**
	 * Tests only: shorten the lock wait of {@link #lockResolveAndCreate}, and set it back with
	 * {@link #AUTO_CREATE_LOCK_TIMEOUT}. A blank value and any value that reads as zero are
	 * refused: for Postgres zero means no bound.
	 */
	public void setAutoCreateLockTimeoutForTests(String timeout) {
		if (StringUtils.isBlank(timeout) || timeout.trim().matches("0+\\s*[a-zA-Z]*")) {
			throw new IllegalArgumentException("the auto-create lock wait must be bounded");
		}
		this.autoCreateLockTimeout = timeout.trim();
	}

	public String getAutoCreateLockTimeout() {
		return autoCreateLockTimeout;
	}

	/**
	 * The lock key of a creating call's lookup (TPF-275 3.3.1): two calls the lookup would answer
	 * with the same component always build the same key. A name reference is
	 * {@code <org>|name|<folded name>}, the name trimmed and folded code point by code point the
	 * way {@link String#equalsIgnoreCase} compares; otherwise {@code <org>|path|<repository>|<path>}
	 * with the repository canonical and in lower case and a null, empty or {@code .} path as the
	 * empty text. Never logged.
	 */
	public static String autoCreateLockKey(UUID org, String reference, String vcsUri, String repoPath) {
		if (isNameReference(reference)) {
			StringBuilder folded = new StringBuilder();
			reference.trim().codePoints()
					.map(cp -> Character.toLowerCase(Character.toUpperCase(cp)))
					.forEach(folded::appendCodePoint);
			return org + "|name|" + folded;
		}
		String repository = StringUtils.isBlank(vcsUri) ? "" : Utils.canonicalVcsUri(vcsUri).toLowerCase(Locale.ROOT);
		String path = (null == repoPath || repoPath.isEmpty() || ".".equals(repoPath)) ? "" : repoPath;
		return org + "|path|" + repository + "|" + path;
	}

	/**
	 * The only place {@code getNewVersionProgrammatic}, {@code addReleaseProgrammatic} and
	 * {@code addReleasesProgrammatic} create a component (TPF-275 3.3), called by a caller already
	 * authorized to create after its first resolution found nothing. Not transactional:
	 * <ol>
	 * <li>the refusals before anything is written: a reference of spaces only, a creation without
	 * {@code vcsUri} (D3), a {@code createComponentName} other than the name reference (D2);</li>
	 * <li>the repository is provisioned, with the retry of D8, before the lock and outside the
	 * transaction that takes it (D13), so on the {@code getNewVersionProgrammatic} path a creating
	 * call uses one pooled connection from start to end, holding the lock or waiting for it;</li>
	 * <li>{@link #lockResolveAndCreate} through the bean's proxy: lock, second resolution, create
	 * only if still missing.</li>
	 * </ol>
	 * Never call it from a {@code REQUIRES_NEW} transaction nested in a request that may already
	 * hold the lock: the inner connection would wait for the outer one, which Postgres cannot see
	 * as a deadlock.
	 */
	public AutoCreateResult createComponentIfStillMissing(Map<String, Object> inputMap, ProgrammaticAuthContext authCtx,
			UUID perspectiveUuid, VcsType vcsType, WhoUpdated wu) throws RelizaException {
		UUID orgUuid = null == authCtx ? null : authCtx.orgUuid();
		if (null == orgUuid) throw new IllegalArgumentException("a component is created in the organization of the key");
		String reference = (String) inputMap.get(CommonVariables.COMPONENT_FIELD);
		String vcsUri = (String) inputMap.get("vcsUri");
		boolean byName = isNameReference(reference);
		if (byName && StringUtils.isBlank(reference)) throw new RelizaException("Component name must not be empty");
		if (StringUtils.isBlank(vcsUri)) {
			throw new RelizaException("createComponentIfMissing needs vcsUri: a component is created on a repository");
		}
		String createComponentName = (String) inputMap.get("createComponentName");
		if (byName && StringUtils.isNotBlank(createComponentName)
				&& !createComponentName.trim().equalsIgnoreCase(reference.trim())) {
			throw new RelizaException("createComponentName '" + createComponentName + "' does not match the component reference '"
					+ reference.trim() + "': a component created through a name reference takes the reference as its name");
		}
		String cleanVcsUri = Utils.cleanVcsUri(Utils.normalizeVcsUri(vcsUri));
		UUID vcsUuid = provisionVcsRepositoryForCreation(orgUuid, cleanVcsUri, (String) inputMap.get("vcsDisplayName"), vcsType, wu);
		return self.lockResolveAndCreate(inputMap, authCtx, vcsUuid, perspectiveUuid, wu);
	}

	/**
	 * Steps 3 and 4 of {@link #createComponentIfStillMissing}, called only by it through the
	 * bean's proxy. Begins the transaction on the {@code getNewVersionProgrammatic} path, where
	 * component, base branch and perspective then commit together and the commit releases the
	 * lock; joins the release transaction of {@code addReleaseProgrammatic} and
	 * {@code addReleasesProgrammatic}, which holds the lock to its end (D6).
	 *
	 * <p>Takes the advisory lock of the call's lookup key with a bounded wait (30 seconds, D7),
	 * the transaction's previous {@code lock_timeout} set back once the lock is held; a wait that
	 * ends without the lock is {@link ComponentCreationContendedException}. The same transaction
	 * may take one key twice (re-entrant); a batch naming one new component twice finds it on its
	 * second input's first resolution and does not get here. Then resolves again with
	 * {@link #resolveComponentResolutionFromInput} (native lookups, so a component another call
	 * committed is seen): FOUND answers {@link AutoCreateOutcome#FOUND_EXISTING}, AMBIGUOUS throws,
	 * NOT_FOUND creates on {@code vcsUuid}. Provisions nothing.
	 */
	@Transactional(rollbackFor = RelizaException.class)
	public AutoCreateResult lockResolveAndCreate(Map<String, Object> inputMap, ProgrammaticAuthContext authCtx,
			UUID vcsUuid, UUID perspectiveUuid, WhoUpdated wu) throws RelizaException {
		UUID orgUuid = authCtx.orgUuid();
		String reference = (String) inputMap.get(CommonVariables.COMPONENT_FIELD);
		String vcsUri = (String) inputMap.get("vcsUri");
		String repoPath = (String) inputMap.get("repoPath");
		String previousLockTimeout = repository.currentLockTimeout();
		repository.setLocalLockTimeout(autoCreateLockTimeout);
		try {
			repository.lockAutoCreate(AdvisoryLockKey.COMPONENT_AUTO_CREATE.getQueryVal(),
					autoCreateLockKey(orgUuid, reference, vcsUri, repoPath));
		} catch (PessimisticLockingFailureException e) {
			// the transaction is aborted: no statement, the restore included, can run in it any more
			throw new ComponentCreationContendedException(AUTO_CREATE_CONTENDED_TEXT, e);
		}
		repository.setLocalLockTimeout(previousLockTimeout);

		ComponentResolution resolution = resolveComponentResolutionFromInput(inputMap, authCtx);
		switch (resolution.status()) {
			case FOUND -> {
				ComponentData existing = getComponentService.getComponentData(resolution.componentId())
						.orElseThrow(() -> new RelizaException("Component " + resolution.componentId() + " not found"));
				return new AutoCreateResult(AutoCreateOutcome.FOUND_EXISTING, existing);
			}
			case AMBIGUOUS -> throw resolutionRefusal(resolution);
			default -> { /* NOT_FOUND: create below */ }
		}
		String componentName = isNameReference(reference) ? reference.trim() : (String) inputMap.get("createComponentName");
		ComponentData created = createComponentOnRepository(orgUuid, vcsUuid, Utils.cleanVcsUri(Utils.normalizeVcsUri(vcsUri)),
				repoPath, componentName, (String) inputMap.get("createComponentVersionSchema"),
				(String) inputMap.get("createComponentFeatureBranchVersionSchema"), wu);
		if (null != perspectiveUuid) setPerspectives(created.getUuid(), List.of(perspectiveUuid), wu);
		ComponentData stored = getComponentService.getComponentData(created.getUuid())
				.orElseThrow(() -> new RelizaException("Component " + created.getUuid() + " not found"));
		return new AutoCreateResult(AutoCreateOutcome.CREATED, stored);
	}
	
		
	/**
	 * Resolve component name from VCS URI and repoPath.
	 */
	private String resolveComponentNameFromVcsUri(String vcsUri, String repoPath) {
		String[] segments = vcsUri.split("/");
		String componentName = segments[segments.length - 1];
		
		if (StringUtils.isNotEmpty(repoPath) && !".".equals(repoPath)) {
			String[] pathSegments = repoPath.split("/");
			componentName += "-" + pathSegments[pathSegments.length - 1];
		}		
		return componentName;
	}
	
	/**
	 * Resolve component by VCS URI and repository path within an organization.
	 * This is a comprehensive method that handles VCS lookup and component resolution.
	 * 
	 * @param orgUuid Organization UUID (from API key context)
	 * @param vcsUri VCS repository URI
	 * @param repoPath Repository path (can be null for root)
	 * @return ComponentData matching the VCS URI and repoPath
	 * @throws RelizaException if VCS not found, component not found, or multiple components found
	 */
	public ComponentResolution resolveComponentResolutionByVcsUriAndPath(UUID orgUuid, String vcsUri, String repoPath) {
		// Full canonicalization happens inside getVcsRepositoryDataByUri, matching
		// the form rows are stored in (see that method for the prod incident this
		// alignment fixes -- the resolve side used to canonicalize LESS than the
		// create side, so '.git'-suffixed CI URIs never resolved and re-created).
		String cleanVcsUri = Utils.cleanVcsUri(Utils.normalizeVcsUri(vcsUri));

		log.debug("VCS-based component resolution : vcsUri={}, repoPath={}, orgUuid={}", cleanVcsUri, repoPath, orgUuid);

		// Find VCS repository within organization
		// A not-found is logged by the caller, which alone knows whether it fails
		// the call or the component is created (TPF-250): the result carries the facts.
		Optional<VcsRepositoryData> vcsRepoData = vcsRepositoryService.getVcsRepositoryDataByUri(orgUuid, cleanVcsUri);
		if (!vcsRepoData.isPresent()) {
			return ComponentResolution.notFoundByVcsPath("VCS repository " + cleanVcsUri + " not found in this organization")
					.withLookup(new ComponentResolution.VcsLookup(orgUuid, vcsUri, repoPath, null));
		}

		log.debug("VCS repository found : uuid={}, name={}", 
		 vcsRepoData.get().getUuid(), vcsRepoData.get().getName());

		ComponentResolution resolution = componentResolutionByVcsAndPath(vcsRepoData.get().getUuid(), orgUuid, repoPath);
		if (resolution.status() != ComponentResolutionStatus.FOUND) {
			resolution = resolution.withLookup(new ComponentResolution.VcsLookup(orgUuid, vcsUri, repoPath, vcsRepoData.get().getUuid()));
		}
		return resolution;
	}

	/**
	 * sidPurl read-side collision check: reject the write if {@code candidate} would, once
	 * saved, resolve to the same {@code (segments, name)} sid identity as some other
	 * active component in the same org. Excludes EXTERNAL components and any component
	 * whose resolver policy is disabled (no collision possible unless both sides would
	 * actually emit a platform sid PURL).
	 *
	 * <p>{@code excludeUuid} is the candidate's own UUID on update/perspective-set so
	 * the candidate doesn't collide with its own pre-save row; pass {@code null} on create.
	 *
	 * <p>Race window is accepted (design §6, item 1) — two concurrent creates against
	 * the same {@code (segments, name)} can both pass this check. Closed later with a
	 * Postgres advisory lock if it leaks in production.
	 */
	private void checkSidCollision(ComponentData candidate, UUID excludeUuid) throws RelizaException {
		if (candidate.getIsInternalOrDefault() != BelongsToOrganization.INTERNAL) {
			return;
		}
		Optional<OrganizationData> orgOpt = getOrganizationService.getOrganizationData(candidate.getOrg());
		if (orgOpt.isEmpty()) {
			return;
		}
		OrganizationData org = orgOpt.get();
		SidPurlResolver.ResolvedSidPolicy candidatePolicy = sidPurlResolver.resolveForComponent(candidate, org);
		if (!candidatePolicy.enabled()) {
			return;
		}
		List<String> candidateSegments = candidatePolicy.authoritySegments();
		String candidateName = candidate.getName();
		if (candidateSegments == null || candidateSegments.isEmpty() || candidateName == null) {
			// Resolver said enabled but produced no segments — orchestrator's
			// validateAuthoritySegments will reject at release-create time. No
			// collision check possible; let the downstream gate surface the error.
			return;
		}

		// Pre-filter siblings by name (cheap string equality) before paying the
		// per-sibling resolve cost. Same-org names that don't match the candidate
		// can never collide on (segments, name).
		List<ComponentData> siblings = listComponentDataByOrganization(candidate.getOrg(), ComponentType.ANY);
		for (ComponentData sibling : siblings) {
			if (excludeUuid != null && excludeUuid.equals(sibling.getUuid())) {
				continue;
			}
			if (sibling.getStatus() != StatusEnum.ACTIVE) {
				continue;
			}
			if (sibling.getIsInternalOrDefault() != BelongsToOrganization.INTERNAL) {
				continue;
			}
			if (!candidateName.equals(sibling.getName())) {
				continue;
			}
			SidPurlResolver.ResolvedSidPolicy siblingPolicy = sidPurlResolver.resolveForComponent(sibling, org);
			if (!siblingPolicy.enabled()) {
				continue;
			}
			if (!candidateSegments.equals(siblingPolicy.authoritySegments())) {
				continue;
			}
			throw new RelizaException("sid PURL collision: component " + sibling.getUuid()
					+ " (\"" + sibling.getName() + "\") already resolves to pkg:sid/"
					+ String.join("/", candidateSegments) + "/" + candidateName
					+ " in this organization. Rename one of the components or change the "
					+ "authority segments to disambiguate.");
		}
	}

	/**
	 * Reject ENABLE/DISABLE component-level overrides unless the org is in
	 * {@link SidPurlMode#ENABLED_FLEXIBLE}. INHERIT/null are always allowed —
	 * they express no override.
	 */
	private void validateSidOverrideAgainstOrg(UUID orgUuid, SidPurlOverride override) throws RelizaException {
		if (override == null || override == SidPurlOverride.INHERIT) {
			return;
		}
		var od = getOrganizationService.getOrganizationData(orgUuid);
		SidPurlMode mode = od.isPresent() && od.get().getSettings() != null
				? od.get().getSettings().getSidPurlModeOrDefault()
				: SidPurlMode.DISABLED;
		if (mode != SidPurlMode.ENABLED_FLEXIBLE) {
			throw new RelizaException("sidPurlOverride=" + override
					+ " requires org sidPurlMode=ENABLED_FLEXIBLE (current: " + mode + ")");
		}
	}
}
