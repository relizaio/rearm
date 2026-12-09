/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.InputArgument;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.VersionResponse;
import io.reliza.common.InputConversion;
import io.reliza.common.Utils;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.common.VcsType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.BranchArchiveResult;
import io.reliza.model.BranchData;
import io.reliza.model.OrganizationData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ComponentData.EventScope;
import io.reliza.model.UserData;
import io.reliza.model.UserData.OrgUserData;
import io.reliza.model.dto.ReleaseInputEventDto;
import io.reliza.model.dto.ReleaseOutputEventDto;
import io.reliza.model.RelizaObject;
import io.reliza.model.VcsRepository;
import io.reliza.model.VcsRepositoryData;
import io.reliza.model.VersionAssignment.VersionTypeEnum;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ApiKeyForUserDto;
import io.reliza.model.dto.AuthorizationResponse;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.SceDto;
import io.reliza.model.dto.AuthorizationResponse.InitType;
import io.reliza.model.ComponentOwnershipStatus;
import io.reliza.model.DeviceWindowWarning;
import io.reliza.model.dto.ComponentDto;
import io.reliza.model.dto.ComponentOwnership;
import io.reliza.model.dto.ComponentOwnershipReportRow;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.service.ApiKeyService;
import io.reliza.service.AuthorizationService;
import io.reliza.service.AuthorizationService.FreeformKeyVerification;
import io.reliza.service.AuthorizationService.VerifiedProgrammaticKey;
import io.reliza.service.BranchBulkArchiveService;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentService;
import io.reliza.service.ComponentOwnershipService;
import io.reliza.service.ComponentTeamService;
import io.reliza.service.GetComponentService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.OrganizationService;
import io.reliza.service.ReleaseVersionService;
import io.reliza.service.SbomWriteAuthorityService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;
import io.reliza.service.VcsRepositoryService;
import io.reliza.service.VersionAssignmentService.GetNewVersionDto;
import io.reliza.service.oss.OssPerspectiveService;
import io.reliza.service.saas.ApprovalPolicyService;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@DgsComponent
public class ComponentDataFetcher {
	
	@Autowired
	private UserService userService;
	
	@Autowired
	private ComponentService componentService;
	
	@Autowired
	private GetComponentService getComponentService;

	@Autowired
	private ComponentTeamService componentTeamService;

	@Autowired
	private ComponentOwnershipService componentOwnershipService;

	@Autowired
	private BranchService branchService;

	@Autowired
	private BranchBulkArchiveService branchBulkArchiveService;

	@Autowired
	private io.reliza.service.AgentBoardService agentBoardService;

	/** The board a document component belongs to, as its page names it: a pointer, not the board's data. */
	/** {@code readable}: whether the caller may open the board (RD2-9); null when the caller is not a person. */
	public record AgentBoardRef(UUID uuid, String name, String taskPrefix, Boolean readable) {}
	
	@Autowired
	private AuthorizationService authorizationService;
	
	@Autowired
	private GetOrganizationService getOrganizationService;
	
	@Autowired
	private VcsRepositoryService vcsRepositoryService;
	
	@Autowired
	private ApiKeyService apiKeyService;
	
	@Autowired
	private ReleaseVersionService releaseVersionService;

	@Autowired
	private SbomWriteAuthorityService sbomWriteAuthorityService;
	
	@Autowired
	private ApprovalPolicyService approvalPolicyService;

	@Autowired
	private OrganizationService organizationService;

	@Autowired
	private io.reliza.service.ComponentDuplicateRepairService componentDuplicateRepairService;

	@Autowired
	private OssPerspectiveService ossPerspectiveService;

	@Autowired
	private SharedReleaseService sharedReleaseService;

	@Autowired
	private io.reliza.service.PullRequestService pullRequestService;

	@Autowired
	private io.reliza.service.oss.OssPullRequestAggregatorService pullRequestAggregatorService;

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "component")
	public ComponentData getComponent(@InputArgument("componentUuid") String componentUuidStr) throws RelizaException {
		UUID componentUuid = UUID.fromString(componentUuidStr);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ComponentData> opd = getComponentService.getComponentData(componentUuid);
		RelizaObject ro = opd.isPresent() ? opd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, componentUuid, List.of(ro), CallType.READ);
		return opd.get();
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "components")
	public Collection<ComponentData> getComponentsOfType(DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") String orgUuidStr,
			@InputArgument("componentType") ComponentType componentType,
			@InputArgument("perspective") UUID perspectiveUuid,
			@InputArgument("kinds") List<ComponentData.ComponentKind> kinds) throws RelizaException {
		UUID orgUuid = UUID.fromString(orgUuidStr);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var odComps = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roOrg = odComps.isPresent() ? odComps.get() : null;

		if (null != perspectiveUuid) {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).get();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(roOrg, pd), CallType.READ);
			Collection<ComponentData> perspectiveComponents = ComponentData.ofKinds(
					componentService.listComponentDataByOrganizationAndPerspective(orgUuid, perspectiveUuid, componentType), kinds);
			if (dfe.getSelectionSet().contains("effectiveLifecycle")) componentService.populateEffectiveLifecycle(perspectiveComponents);
			return perspectiveComponents;
		}

		// Only the kinds asked for (task 36d0549e): the UI lists software, not a board's document series.
		Collection<ComponentData> resolvedComponents = ComponentData.ofKinds(
				componentService.listComponentDataByOrganization(orgUuid, componentType), kinds);
		// the same cascade the runtime check applies: component grants, granted perspectives, read-level products
		Set<UUID> readable = authorizationService.readableComponentUuids(oud.get(), orgUuid);
		if (readable != null) {
			if (readable.isEmpty()) return List.of();
			resolvedComponents = resolvedComponents.stream().filter(c -> readable.contains(c.getUuid())).toList();
		}
		// Batched pre-compute of the synthetic Component.effectiveLifecycle sub-field —
		// one SQL roundtrip across all components instead of N per-component release fetches.
		// Field resolver below reads from the cache when present. Only when the caller selects the
		// field (TPF-100): the statement scans releases and dominates the list's cost.
		if (dfe.getSelectionSet().contains("effectiveLifecycle")) componentService.populateEffectiveLifecycle(resolvedComponents);
		return resolvedComponents;
	}

	/**
	 * TPF-100 (TPF-74 child 1): the rows of {@link #getComponentsOfType} as light refs. The same parse,
	 * reads, perspective gate and readable-component cascade as components, line for line; the org
	 * branch enumerates candidates through a projection (no component document, no effectiveLifecycle).
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "componentRefs")
	public List<ComponentData.ComponentRef> getComponentRefsOfType(
			@InputArgument("orgUuid") String orgUuidStr,
			@InputArgument("componentType") ComponentType componentType,
			@InputArgument("perspective") UUID perspectiveUuid,
			@InputArgument("kinds") List<ComponentData.ComponentKind> kinds) throws RelizaException {
		UUID orgUuid = UUID.fromString(orgUuidStr);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var odComps = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roOrg = odComps.isPresent() ? odComps.get() : null;

		if (null != perspectiveUuid) {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).get();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(roOrg, pd), CallType.READ);
			return ComponentData.ofKinds(componentService.listComponentDataByOrganizationAndPerspective(
					orgUuid, perspectiveUuid, componentType), kinds)
					.stream().map(ComponentData.ComponentRef::of).toList();
		}

		List<ComponentData.ComponentRef> refs = componentService.listComponentRefsByOrganization(orgUuid, componentType)
				.stream().filter(r -> ComponentData.isOfKinds(r.kind(), kinds)).toList();
		// the same cascade as components: component grants, granted perspectives, read-level products
		Set<UUID> readable = authorizationService.readableComponentUuids(oud.get(), orgUuid);
		if (readable != null) {
			if (readable.isEmpty()) return List.of();
			refs = refs.stream().filter(r -> readable.contains(r.uuid())).toList();
		}
		return refs;
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "createComponent")
	public ComponentData createComponentManual(DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Map<String, Object> createComponentInputMap = dfe.getArgument("component");
		CreateComponentDto cpd = InputConversion.convert(createComponentInputMap, CreateComponentDto.class, "component");
		List<RelizaObject> ros = new LinkedList<>();
		if (null != cpd.getOrganization()) ros.add(getOrganizationService.getOrganizationData(cpd.getOrganization()).orElse(null));
		if (null != cpd.getVcs()) ros.add(vcsRepositoryService.getVcsRepositoryData(cpd.getVcs()).orElseThrow());
		if (null != cpd.getApprovalPolicy() && !cpd.getApprovalPolicy().toString().isEmpty()) {
			ros.add(approvalPolicyService.getApprovalPolicyData(cpd.getApprovalPolicy()).orElseThrow());
		}
		UUID createCompOrg = cpd.getOrganization();
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, createCompOrg, ros, CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());

		return ComponentData.dataFromRecord(componentService
									.createComponent(cpd, wu));
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setComponentApiKey")
	public ApiKeyForUserDto setApiKey(@InputArgument("componentUuid") UUID componentUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ComponentData> opd = getComponentService.getComponentData(componentUuid);
		RelizaObject ro = opd.isPresent() ? opd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, componentUuid, List.of(ro), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		boolean byAdmin = authorizationService.isUserAuthorizedForObject(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION,
				opd.get().getOrg(), List.of(ro), CallType.ADMIN);
		
		String apiKey = apiKeyService.setObjectApiKey(opd.get().getUuid(), ApiTypeEnum.COMPONENT, null, null, null, byAdmin, wu);
		
		ApiKeyForUserDto retKey = ApiKeyForUserDto.builder()
				.apiKey(apiKey)
				.id(ApiTypeEnum.COMPONENT.toString() + "__" + opd.get().getUuid().toString())
				.authorizationHeader("Basic " + HttpHeaders.encodeBasicAuth(ApiTypeEnum.COMPONENT.toString() + "__" + 
				opd.get().getUuid().toString(), apiKey, StandardCharsets.UTF_8))
				.build();
		
		return retKey;
	}
	
	@DgsData(parentType = "Mutation", field = "getNewVersionProgrammatic")
	public VersionResponse getNewVersionProgrammatic(DgsDataFetchingEnvironment dfe) throws IOException, RelizaException, Exception {
		DgsWebMvcRequestData requestData =  (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		ProgrammaticAuthContext authCtx = authorizationService.authenticateProgrammaticWithOrg(requestData.getHeaders(), servletWebRequest);
		var ahp = authCtx.ahp();
		UUID authOrgUuid = authCtx.orgUuid();
		if (null == ahp ) throw new AccessDeniedException("Invalid authorization type");
		VerifiedProgrammaticKey vk = authorizationService.verifyProgrammaticKey(ahp);
		authorizationService.validateSystemOperational(CallType.WRITE);

		Map<String, Object> getNewVersionInput = dfe.getArgument("newVersionInput");

		// Tri-state resolution: creation is legitimate ONLY on NOT_FOUND. The
		// previous catch-based flow treated EVERY resolution failure as "not
		// found" when createComponentIfMissing was set -- including AMBIGUOUS
		// (duplicate registrations for the same VCS + repoPath) -- so once two
		// duplicates existed, every CI run minted another instead of surfacing
		// the operator problem (30+ observed in prod, one per run).
		UUID componentId = null;
		ComponentService.ComponentResolution componentResolution =
				componentService.resolveComponentResolutionFromInput(getNewVersionInput, authCtx);
		switch (componentResolution.status()) {
			case FOUND -> componentId = componentResolution.componentId();
			case AMBIGUOUS -> throw ComponentService.resolutionRefusal(componentResolution);
			case NOT_FOUND -> {
				Boolean createComponentIfMissing = (Boolean) getNewVersionInput.get("createComponentIfMissing");
				if (Boolean.TRUE.equals(createComponentIfMissing)) {
					// Will create component after authorization is established
					ComponentService.logWillCreate(componentResolution);
				} else {
					ComponentService.logResolutionFailed(componentResolution);
					throw ComponentService.resolutionRefusal(componentResolution);
				}
			}
		}

		// Optional perspective for component creation. Only meaningful when the component
		// does not yet exist and createComponentIfMissing=true; otherwise it's ignored.
		String perspectiveStr = (String) getNewVersionInput.get("perspective");
		UUID perspectiveUuid = StringUtils.isNotEmpty(perspectiveStr) ? UUID.fromString(perspectiveStr) : null;

		Optional<ComponentData> ocd = (componentId != null) ? getComponentService.getComponentData(componentId) : Optional.empty();
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;
		AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.FORBID);
		if (null != ro) {
			ar = authorizeForExistingComponent(ahp, ocd.get());
		} else if (perspectiveUuid != null) {
			// Component will be created and assigned to a perspective. Required scope on the
			// API key is WRITE on the perspective (FREEFORM keys), or ORGANIZATION_RW which
			// covers the perspective implicitly. Only real perspectives are accepted.
			if (authOrgUuid == null) throw new AccessDeniedException("Invalid authorization type");
			var pd = ossPerspectiveService.requireAssignablePerspective(authOrgUuid, perspectiveUuid);
			OrganizationData od = getOrganizationService.getOrganizationData(authOrgUuid).get();
			if (ahp.isFederatedIdentity()) {
				// same gate as the no-perspective branch below: own repository and a rule that allows creation
				authorizationService.isFederatedKeyAuthorizedToCreateUnderVcs(
						ahp, authOrgUuid, (String) getNewVersionInput.get("vcsUri"), List.of(od));
			}
			if (ahp.isRbacKey()) {
				FreeformKeyVerification fkv = authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
						ahp, PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid,
						List.of(od, pd), CallType.WRITE);
				ar = AuthorizationResponse.initialize(InitType.ALLOW);
				ar.setWhoUpdated(fkv.whoUpdated());
			} else {
				ar = authorizationService.isApiKeyAuthorized(ahp, List.of(ApiTypeEnum.ORGANIZATION_RW),
						authOrgUuid, CallType.WRITE, od);
			}
			ro = od;
		} else {
			// Component doesn't exist yet, no perspective requested - authorize org-wide for creation.
			// FREEFORM keys carry their org UUID in authCtx.orgUuid(); ahp.getOrgUuid() is
			// only populated for legacy ORGANIZATION_RW / COMPONENT keys, so use authOrgUuid
			// here to avoid NPE on the createcomponent path with FREEFORM keys.
			if (authOrgUuid == null) throw new AccessDeniedException("Invalid authorization type");
			ro = getOrganizationService.getOrganizationData(authOrgUuid).get();
			if (ahp.isFederatedIdentity()) {
				// a federated identity creates components only under the repository its token names
				FreeformKeyVerification fkv = authorizationService.isFederatedKeyAuthorizedToCreateUnderVcs(
						ahp, authOrgUuid, (String) getNewVersionInput.get("vcsUri"), List.of(ro));
				ar = AuthorizationResponse.initialize(InitType.ALLOW);
				ar.setWhoUpdated(fkv.whoUpdated());
			} else if (ahp.isRbacKey()) {
				FreeformKeyVerification fkv = authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
						ahp, PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, authOrgUuid,
						List.of(ro), CallType.WRITE);
				ar = AuthorizationResponse.initialize(InitType.ALLOW);
				ar.setWhoUpdated(fkv.whoUpdated());
			} else {
				ar = authorizationService.isApiKeyAuthorized(ahp, List.of(ApiTypeEnum.ORGANIZATION_RW), authOrgUuid, CallType.WRITE, ro);
			}
		}

		// If component was not resolved, create it now (authorization was done earlier)
		if (componentId == null) {
			// Extract vcsType from sourceCodeEntry if provided
			VcsType vcsType = null;
			@SuppressWarnings("unchecked")
			Map<String, Object> sceInput = (Map<String, Object>) getNewVersionInput.get("sourceCodeEntry");
			if (sceInput != null) {
				String vcsTypeStr = (String) sceInput.get("type");
				if (StringUtils.isNotEmpty(vcsTypeStr)) {
					vcsType = VcsType.resolveStringToType(vcsTypeStr);
				}
			}
			// A refused creation is a client error nothing else logs (TPF-250):
			// log it once with the call's facts and rethrow the same exception.
			ComponentService.AutoCreateResult created;
			try {
				created = componentService.createComponentIfStillMissing(getNewVersionInput, authCtx, perspectiveUuid, vcsType,
						ar.getWhoUpdated());
			} catch (RelizaException e) {
				ComponentService.logAutoCreateFailed(componentResolution, authOrgUuid, e);
				throw e;
			}
			if (created.outcome() == ComponentService.AutoCreateOutcome.FOUND_EXISTING) {
				// Another call created it while this one waited for the lock (TPF-275 D4): authorized
				// to create says nothing about writing a component another call made, so authorize
				// as for any existing component before anything is written; a perspective is ignored.
				ar = authorizeForExistingComponent(ahp, created.component());
			}
			componentId = created.component().getUuid();
			ocd = Optional.of(created.component());
		}
		
		String branchStr = (String) getNewVersionInput.get(CommonVariables.BRANCH_FIELD);
		String modifier = (String) getNewVersionInput.get(CommonVariables.MODIFIER_FIELD);
		String metadata = (String) getNewVersionInput.get(CommonVariables.METADATA_FIELD);
		String action = (String) getNewVersionInput.get(CommonVariables.ACTION_FIELD);
		String setVersionPin = (String) getNewVersionInput.get(CommonVariables.VERSION_SCHEMA_FIELD);
		boolean onlyVersionFlag = getNewVersionInput.containsKey(CommonVariables.ONLY_VERSION_FLAG) ? (boolean) getNewVersionInput.get(CommonVariables.ONLY_VERSION_FLAG) : false;
		String status = (String) getNewVersionInput.get(CommonVariables.LIFECYCLE_FIELD);
		
		ReleaseLifecycle lifecycleResolved = StringUtils.isNotEmpty(status) ? ReleaseLifecycle.valueOf(status) : null;
		if(lifecycleResolved != ReleaseLifecycle.DRAFT)
			lifecycleResolved = ReleaseLifecycle.PENDING;
		
		
		// Lift per-SCE artifact arrays off the input maps BEFORE Jackson
		// converts them to SceDto. The artifacts JSON shape (CycloneDX-style
		// ArtifactInput records — filePath, type, downloadLinks, …) doesn't
		// match SceDto.artifacts (List<SCEArtifact> = uuid + componentUuid),
		// so a straight convertValue silently drops them. Stash the raw maps
		// on SceDto.artifactInputs; the release-service create path uploads
		// them once the resolved version is known (mirrors the addrelease
		// path in ReleaseDatafetcher).
		SceDto sourceCodeEntry = null;
		if (getNewVersionInput.containsKey(CommonVariables.SOURCE_CODE_ENTRY_FIELD)) {
			Map<String, Object> sceMap = (Map<String, Object>) getNewVersionInput.get(CommonVariables.SOURCE_CODE_ENTRY_FIELD);
			@SuppressWarnings("unchecked")
			List<Map<String, Object>> primaryArtMaps = (List<Map<String, Object>>) sceMap.remove(CommonVariables.ARTIFACTS_FIELD);
			sourceCodeEntry = InputConversion.convert(sceMap, SceDto.class, "newVersionInput.sourceCodeEntry");
			if (primaryArtMaps != null && !primaryArtMaps.isEmpty()) {
				sourceCodeEntry.setArtifactInputs(primaryArtMaps);
			}
		}

		List<SceDto> commits = null;
		if (getNewVersionInput.containsKey(CommonVariables.COMMITS_FIELD)) {
			List<Map<String, Object>> commitMaps = (List<Map<String, Object>>) getNewVersionInput.get(CommonVariables.COMMITS_FIELD);
			List<SceDto> commitsPrep = new LinkedList<>();
			for (int j = 0; j < commitMaps.size(); j++) {
				Map<String, Object> commitMap = commitMaps.get(j);
				@SuppressWarnings("unchecked")
				List<Map<String, Object>> commitArtMaps = (List<Map<String, Object>>) commitMap.remove(CommonVariables.ARTIFACTS_FIELD);
				SceDto dto = InputConversion.convert(commitMap, SceDto.class, "newVersionInput.commits[" + j + "]");
				if (commitArtMaps != null && !commitArtMaps.isEmpty()) {
					dto.setArtifactInputs(commitArtMaps);
				}
				commitsPrep.add(dto);
			}
			commits = commitsPrep;
		}

		Boolean rebuildFlag = (Boolean) getNewVersionInput.get("rebuild");

		GetNewVersionDto getNewVersionDto = new GetNewVersionDto(componentId, branchStr, modifier, action, metadata,
				setVersionPin, lifecycleResolved, onlyVersionFlag, sourceCodeEntry, commits, VersionTypeEnum.DEV,
				rebuildFlag);

		// Rule B reads the calling key's own rights on the SCE uploads (SCORE-52 ADR-2).
		VersionResponse vr = releaseVersionService.getNewVersionWrapper(getNewVersionDto,
				sbomWriteAuthorityService.forKey(vk.principal(), ocd.get().getOrg()), ar.getWhoUpdated());

		// PR upsert at getNewVersion: gated on (PR input present AND
		// SCE-or-commits input present AND onlyVersion=false). When all
		// three hold, getNewVersionWrapper has just persisted an SCE and
		// created/matched a release that owns it — we resolve the
		// release by (component, version) and advance the PR head to its
		// SCE. Without those preconditions the upsert is silently skipped
		// (defer to the addrelease path).
		@SuppressWarnings("unchecked")
		Map<String, Object> prInput = (Map<String, Object>) getNewVersionInput.get("pullRequest");
		boolean hasSceInput = sourceCodeEntry != null || (commits != null && !commits.isEmpty());
		if (prInput != null && hasSceInput && !onlyVersionFlag) {
			Optional<io.reliza.model.Release> oRel =
					sharedReleaseService.findReleaseByComponentAndVersion(componentId, vr.version());
			UUID headSce = oRel
					.map(io.reliza.model.ReleaseData::dataFromRecord)
					.map(io.reliza.model.ReleaseData::getSourceCodeEntry)
					.orElse(null);
			UUID componentVcsFallback = ocd.map(ComponentData::getVcs).orElse(null);
			WhoUpdated wuPr = ar.getWhoUpdated();
			Optional<io.reliza.model.PullRequestData> oPrd = pullRequestService.applyFromInput(prInput,
					ocd.get().getOrg(), headSce, componentVcsFallback, wuPr);
			// Recompute aggregation now that the head has been advanced —
			// saveRelease's hook ran before commits[] was updated.
			oPrd.ifPresent(prd -> pullRequestAggregatorService.recomputeForPr(
					prd.getUuid(), wuPr));
		}

		return vr;
	}
	
	/**
	 * Authorize a programmatic write to an existing component: an RBAC key by RESOURCE / COMPONENT /
	 * WRITE on it, any other key by the historic types (COMPONENT, ORGANIZATION_RW). Called for a
	 * component the first resolution found, and for one the second resolution under the creation
	 * lock found (TPF-275 D4).
	 */
	private AuthorizationResponse authorizeForExistingComponent(AuthHeaderParse ahp, ComponentData cd) throws RelizaException {
		if (ahp.isRbacKey()) {
			FreeformKeyVerification fkv = authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
					ahp, PermissionFunction.RESOURCE, PermissionScope.COMPONENT, cd.getUuid(),
					List.of(cd), CallType.WRITE);
			AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.ALLOW);
			ar.setWhoUpdated(fkv.whoUpdated());
			return ar;
		}
		return authorizationService.isApiKeyAuthorized(ahp, List.of(ApiTypeEnum.COMPONENT, ApiTypeEnum.ORGANIZATION_RW),
				cd.getOrg(), CallType.WRITE, cd);
	}

	@DgsData(parentType = "Mutation", field = "createComponentProgrammatic")
	public ComponentDto createComponentProgrammatic(DgsDataFetchingEnvironment dfe) throws RelizaException {
		DgsWebMvcRequestData requestData =  (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		ProgrammaticAuthContext authCtx = authorizationService.authenticateProgrammaticWithOrg(requestData.getHeaders(), servletWebRequest);
		var ahp = authCtx.ahp();
		// FREEFORM keys carry their org UUID on authCtx; ahp.getOrgUuid() is only
		// populated for legacy ORGANIZATION_RW / COMPONENT keys, so source from
		// authCtx so both key types work.
		UUID orgUuid = authCtx.orgUuid();
		if (null == ahp || null == orgUuid) throw new AccessDeniedException("Invalid authorization type");
		authorizationService.verifyProgrammaticKey(ahp);
		authorizationService.validateSystemOperational(CallType.WRITE);

		Map<String, Object> createComponentInputMap = dfe.getArgument("component");
		CreateComponentDto cpd = InputConversion.convert(createComponentInputMap, CreateComponentDto.class, "component");
		cpd.setOrganization(orgUuid);

		if (cpd.getType() != ComponentType.COMPONENT && cpd.getType() != ComponentType.PRODUCT) {
			throw new RelizaException("Component type not allowed, must be COMPONENT or PRODUCT");
		}

		List<RelizaObject> ros = new LinkedList<>();
		Optional<OrganizationData> ood = getOrganizationService.getOrganizationData(orgUuid);
		ros.add(ood.orElse(null));
		if (null != cpd.getApprovalPolicy() && !cpd.getApprovalPolicy().toString().isEmpty()) {
			ros.add(approvalPolicyService.getApprovalPolicyData(cpd.getApprovalPolicy()).orElseThrow());
		}
		if (null != cpd.getVcs()) {
			ros.add(vcsRepositoryService.getVcsRepositoryData(cpd.getVcs()).orElseThrow());
		}
		UUID orgCheckUuid = authorizationService.getMatchingOrg(ros);
		if (null == orgCheckUuid) throw new AccessDeniedException("Not authorized");

		RelizaObject ro = ood.isPresent() ? ood.get() : null;
		AuthorizationResponse ar;
		if (ahp.isFederatedIdentity()) {
			// a federated identity creates components only under the repository its token names
			String requestedVcsUri = null;
			if (cpd.getVcs() != null) {
				requestedVcsUri = vcsRepositoryService.getVcsRepositoryData(cpd.getVcs()).map(v -> v.getUri()).orElse(null);
			} else if (cpd.getVcsRepository() != null) {
				requestedVcsUri = cpd.getVcsRepository().getUri();
			}
			FreeformKeyVerification fkv = authorizationService.isFederatedKeyAuthorizedToCreateUnderVcs(ahp, orgUuid, requestedVcsUri, ros);
			ar = AuthorizationResponse.initialize(InitType.ALLOW);
			ar.setWhoUpdated(fkv.whoUpdated());
		} else if (ahp.isRbacKey()) {
			FreeformKeyVerification fkv = authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
					ahp, PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid,
					ros, CallType.WRITE);
			ar = AuthorizationResponse.initialize(InitType.ALLOW);
			ar.setWhoUpdated(fkv.whoUpdated());
		} else {
			List<ApiTypeEnum> supportedApiTypes = Arrays.asList(ApiTypeEnum.ORGANIZATION_RW);
			ar = authorizationService.isApiKeyAuthorized(ahp, supportedApiTypes, orgUuid, CallType.WRITE, ro);
		}

		Optional<VcsRepository> vcsRepo = Optional.empty();
		
		if (cpd.getType() == ComponentType.COMPONENT) {
			if (null != cpd.getVcs()) {
				vcsRepo = vcsRepositoryService.getVcsRepository(cpd.getVcs());
			} else if (null != cpd.getVcsRepository()) {
				String vcsUri = cpd.getVcsRepository().getUri();
				if (vcsRepo.isEmpty() && vcsUri != null) {
					vcsRepo = vcsRepositoryService.getVcsRepositoryByUri(orgUuid, vcsUri, null, null, false, ar.getWhoUpdated());
				}
			
				if (vcsRepo.isEmpty() && vcsUri != null) {
					// Derive name from URI, but allow override from input
					String vcsName = Utils.deriveVcsNameFromUri(vcsUri);
					if (StringUtils.isNotEmpty(cpd.getVcsRepository().getName())) {
						vcsName = cpd.getVcsRepository().getName();
					}
					
					// Determine VCS type - default to GIT for known providers
					VcsType vcsType = VcsType.GIT;
					if (null != cpd.getVcsRepository().getType()) {
						String vcsTypeStr = StringUtils.capitalize((cpd.getVcsRepository().getType().toString().toLowerCase()));
						vcsType = VcsType.resolveStringToType(vcsTypeStr);
					}
					
					if (vcsName != null) {
						vcsRepo = Optional.of(vcsRepositoryService.createVcsRepository(vcsName, orgUuid, vcsUri, vcsType, ar.getWhoUpdated()));
					}
				}
			
				if (vcsRepo.isEmpty()) {
					throw new RelizaException("Vcs repository not found");
				}
				cpd.setVcs(vcsRepo.get().getUuid());
			}
		}

		// a RelizaException of the service (a refused licence, URL or supplier, a missing version
		// schema) propagates, so GraphQLExceptionHandlers serves its message (SCORE-41 ADR-8)
		var componentData = ComponentData.dataFromRecord(componentService
				.createComponent(cpd, ar.getWhoUpdated()));
		ComponentDto componentDto = Utils.OM.convertValue(componentData, ComponentDto.class);
		if (null != cpd.getIncludeApi() && cpd.getIncludeApi()) {
			String apiKeyId = ApiTypeEnum.COMPONENT.toString() + "__" + componentData.getUuid().toString();
			// a new component has no key row yet, so there is no administrator's kill switch to keep
			String apiKey = apiKeyService.setObjectApiKey(componentData.getUuid(), ApiTypeEnum.COMPONENT, null, null, null, false, ar.getWhoUpdated());
			componentDto.setApiKeyId(apiKeyId);
			componentDto.setApiKey(apiKey);
		}
		return componentDto;
	}
	
	@PreAuthorize("isAuthenticated()")
	@Transactional
	@DgsData(parentType = "Mutation", field = "archiveBranch")
	public Boolean archiveBranch(@InputArgument("branchUuid") UUID branchUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);		
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, List.of(ro), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		Boolean archived = false;
		try {
			archived = branchService.archiveBranch(branchUuid, wu);
		} catch (RelizaException re) {
			throw new RuntimeException(re.getMessage());
		}
		return archived;
	}

	/**
	 * Archive many branches (or feature sets), reporting per branch. No {@code @Transactional}:
	 * each write runs in its own REQUIRES_NEW transaction, and an outer one would be suspended
	 * and resumed per item while holding its connection for the whole loop.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "archiveBranches")
	public Map<String, Object> archiveBranches(@InputArgument("branchUuids") List<UUID> branchUuids)
			throws RelizaException {
		// An empty call writes nothing, so there is nothing to authorize or gate.
		if (null == branchUuids || branchUuids.isEmpty()) {
			return archiveBulkDto(List.of());
		}
		// Bounded before the user, the gate or any repository is touched, and counted as sent:
		// 201 copies of one uuid are still 201 ids on the wire.
		if (branchUuids.size() > BranchBulkArchiveService.BULK_ARCHIVE_MAX_IDS) {
			throw new RelizaException("archiveBranches is limited to "
					+ BranchBulkArchiveService.BULK_ARCHIVE_MAX_IDS + " branches per call; "
					+ branchUuids.size() + " were supplied; split the selection");
		}
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		// Not rewrapped: the sealed-system or licence refusal is the mutation's error, served by
		// GraphQLExceptionHandlers as the single mutation's refusal is.
		return archiveBulkDto(branchBulkArchiveService.archiveBranches(branchUuids, oud.get(), wu));
	}

	/** The per-branch list plus counts derived FROM that list, so the two cannot disagree. */
	private static Map<String, Object> archiveBulkDto(List<BranchArchiveResult> results) {
		List<Map<String, Object>> items = new ArrayList<>(results.size());
		int archived = 0;
		int skipped = 0;
		int failed = 0;
		for (BranchArchiveResult r : results) {
			Map<String, Object> dto = new LinkedHashMap<>();
			dto.put("branchUuid", r.branchUuid());
			dto.put("outcome", r.outcome().name());
			dto.put("message", r.message());
			items.add(dto);
			switch (r.outcome()) {
				case ARCHIVED -> archived++;
				case SKIPPED_BASE, SKIPPED_ARCHIVED -> skipped++;
				case NOT_FOUND, FORBIDDEN, FAILED -> failed++;
			}
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("results", items);
		out.put("archivedCount", archived);
		out.put("skippedCount", skipped);
		out.put("failedCount", failed);
		return out;
	}
	
	@PreAuthorize("isAuthenticated()")
	@Transactional
	@DgsData(parentType = "Mutation", field = "archiveComponent")
	public Boolean archiveComponent(DgsDataFetchingEnvironment dfe,
			@InputArgument("componentUuid") UUID componentUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);		
		Optional<ComponentData> ocd = getComponentService.getComponentData(componentUuid);
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, componentUuid, List.of(ro), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		Boolean archived = false;
		try {
			archived = componentService.archiveComponent(componentUuid, wu);
		} catch (RelizaException re) {
			throw new RuntimeException(re.getMessage());
		}
		return archived;
	}

/* Sub-fields */
	
	/**
	 * The board a BOARD_DOCUMENT component belongs to (board-documents.md §5, task 36d0549e): the board whose
	 * document component map holds it; null for every other kind and for a document nobody owns. Read
	 * under the component's own permission (board-permissions.md D18); the board page it points to
	 * checks the board's.
	 */
	@DgsData(parentType = "Component", field = "agentBoard")
	public AgentBoardRef componentAgentBoard(DgsDataFetchingEnvironment dfe) {
		ComponentData cd = dfe.getSource();
		if (null == cd || ComponentData.ComponentKind.BOARD_DOCUMENT != cd.getKind()) return null;
		return agentBoardService.boardOfDocumentComponent(cd.getOrg(), cd.getUuid())
				.map(bd -> new AgentBoardRef(bd.getUuid(), bd.getName(), bd.getTaskPrefix(), readableBy(bd))).orElse(null);
	}

	/**
	 * Whether the signed-in person holds BOARD_READ on the board (RD2-9), so the component page links
	 * to it only when the link opens -- the component is read under its own permission, the board under
	 * the board's. Null for a caller that is not a person, where there is no page to link from.
	 */
	private Boolean readableBy(io.reliza.model.AgentBoardData bd) {
		if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken auth)) return null;
		var oud = userService.getUserDataByAuth(auth);
		if (oud.isEmpty()) return null;
		return authorizationService.boardPermission(oud.get(), bd.getOrg(), bd.getUuid(),
				io.reliza.model.UserPermission.PermissionFunction.BOARD_READ, CallType.READ);
	}

	@DgsData(parentType = "Component", field = "effectiveLifecycle")
	public ReleaseLifecycle effectiveLifecycle(DgsDataFetchingEnvironment dfe) {
		// Synthetic — derived from the component's releases at read time.
		// Rules (per user spec):
		//   if every release lc is ≤ GA → return max(lc) over those
		//                                  (most-advanced pre/at-GA state)
		//   else                          → return min(lc) over releases
		//                                  whose lc is ≥ GA
		//                                  (sub-GA releases ignored once
		//                                   any release has reached GA)
		ComponentData cd = dfe.getSource();
		if (cd == null) return null;
		// Fast path: the components-list datafetcher pre-computes effectiveLifecycle for
		// every ComponentData in its result via a single batched SQL query
		// (ComponentService.populateEffectiveLifecycle). When that ran, the cache flag is
		// set and we just return the cached value — null included, because null is a valid
		// answer for "no releases yet".
		if (cd.isEffectiveLifecycleCached()) return cd.getCachedEffectiveLifecycle();
		// Fallback: single-component fetches (Query.component / Query.componentDetails)
		// don't go through the list datafetcher. Reuse the same batched helper with a
		// 1-element set rather than re-implementing the bucket logic.
		return componentService.effectiveLifecyclesForComponents(java.util.Set.of(cd.getUuid()))
				.get(cd.getUuid());
	}

	@DgsData(parentType = "Component", field = "releaseInputTriggers")
	public List<ReleaseInputEventDto> releaseInputTriggersWithScope(DgsDataFetchingEnvironment dfe) {
		ComponentData cd = dfe.getSource();
		if (null == cd.getReleaseInputTriggers()) return null;
		return cd.getReleaseInputTriggers().stream()
				.map(e -> ReleaseInputEventDto.fromData(e, EventScope.LOCAL))
				.toList();
	}

	@DgsData(parentType = "Component", field = "outputTriggers")
	public List<ReleaseOutputEventDto> outputTriggersWithScope(DgsDataFetchingEnvironment dfe) {
		ComponentData cd = dfe.getSource();
		if (null == cd.getOutputTriggers()) return null;
		return cd.getOutputTriggers().stream()
				.map(e -> ReleaseOutputEventDto.fromData(e, EventScope.LOCAL))
				.toList();
	}

	@DgsData(parentType = "Component", field = "vcsRepositoryDetails")
	public VcsRepositoryData vcsRepoOfProject (DgsDataFetchingEnvironment dfe) {
		VcsRepositoryData vrd = null;
		UUID vcsRepoUuid = null;
		UUID componentOrg = null;
		UUID componentUuid = null;
		if (dfe.getSource() instanceof ComponentData) {
			ComponentData cd = dfe.getSource();
			vcsRepoUuid = cd.getVcs();
			componentOrg = cd.getOrg();
			componentUuid = cd.getUuid();
		} else if (dfe.getSource() instanceof ComponentDto) {
			ComponentDto cd = dfe.getSource();
			vcsRepoUuid = cd.getVcs();
			componentUuid = cd.getUuid();
			ComponentData cData = getComponentService.getComponentData(componentUuid).get();
			componentOrg = cData.getOrg();
		}
		if (null != vcsRepoUuid) {
			var vrdo = vcsRepositoryService.getVcsRepositoryData(vcsRepoUuid);
			if (vrdo.isPresent()) {
				if (!componentOrg.equals(vrdo.get().getOrg())) {
					log.error("SECURITY: Mismatch org for vcs for component = " + componentUuid);
					throw new AccessDeniedException("Error loading component, please contact support");
				}
				vrd = vrdo.get();
			}

		}
		return vrd;
	}

	// team / approvers / leadDetails are sub-field resolvers on Component: they
	// only ever fire for a ComponentData the caller was already authorized to
	// load via the parent query (Query.component / componentDetails / components
	// all gate on COMPONENT-scope auth), same trust model as effectiveLifecycle
	// and vcsRepositoryDetails above. They surface org-user details (name/email)
	// scoped to the component's own org via convertUserDataToOrgUserData, so an
	// authorized org member sees only users already visible to them in that org.

	@DgsData(parentType = "Component", field = "leadDetails")
	public List<OrgUserData> leadDetails (DgsDataFetchingEnvironment dfe) {
		ComponentData cd = dfe.getSource();
		if (null == cd || null == cd.getLeads() || cd.getLeads().isEmpty()) return List.of();
		return cd.getLeads().stream()
				.map(leadUuid -> userService.getUserDataWithOrg(leadUuid, cd.getOrg()))
				.filter(Optional::isPresent)
				.map(Optional::get)
				.map(ud -> UserData.convertUserDataToOrgUserData(ud, cd.getOrg()))
				.filter(Objects::nonNull)
				.toList();
	}

	@DgsData(parentType = "Component", field = "team")
	public List<OrgUserData> team (DgsDataFetchingEnvironment dfe) {
		ComponentData cd = dfe.getSource();
		if (null == cd) return List.of();
		return toOrgUserData(componentTeamService.deriveTeam(cd), cd.getOrg());
	}

	@DgsData(parentType = "Component", field = "approvers")
	public List<OrgUserData> approvers (DgsDataFetchingEnvironment dfe) {
		ComponentData cd = dfe.getSource();
		if (null == cd) return List.of();
		return toOrgUserData(componentTeamService.deriveApprovers(cd), cd.getOrg());
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "componentOwnershipReport")
	public List<ComponentOwnershipReportRow> componentOwnershipReport (
			@InputArgument("orgUuid") String orgUuidStr) throws RelizaException {
		UUID orgUuid = UUID.fromString(orgUuidStr);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var odOrg = getOrganizationService.getOrganizationData(orgUuid);
		if (odOrg.isEmpty()) {
			// Reject a missing org with a clean BAD_REQUEST rather than the NPE
			// List.of(null) would throw inside the authz call. Fails closed either
			// way (no data), but this is the legible error.
			throw new RelizaException("Organization not found");
		}
		RelizaObject roOrg = odOrg.get();
		// Governance surface -> org ADMIN, mirroring the org-wide integration admin
		// ops. Throws AccessDenied when the caller is not an org admin.
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, orgUuid, List.of(roOrg), CallType.ADMIN);
		List<ComponentData> comps = componentService.listComponentDataByOrganization(orgUuid, ComponentType.ANY);
		return componentOwnershipService.ownershipReport(orgUuid, comps);
	}

	@DgsData(parentType = "Component", field = "owner")
	public ComponentData.ComponentOwner owner (DgsDataFetchingEnvironment dfe) {
		ComponentData cd = dfe.getSource();
		return null == cd ? null : cd.getOwner();
	}

	// Same trust model as team/approvers: fires only for a ComponentData the
	// caller was already authorized to load. Pure read (resolveOwnership has no
	// side effects); a non-OWNED status is informational and never blocks anything.
	@DgsData(parentType = "Component", field = "ownership")
	public ComponentOwnership ownership (DgsDataFetchingEnvironment dfe) {
		ComponentData cd = dfe.getSource();
		// Defensive parity with the sibling resolvers: DGS never fires a child
		// resolver on a null parent, but this field is non-null (ComponentOwnership!),
		// so we must not return null -- yield a well-defined ORPHANED rather than NPE.
		if (null == cd) {
			return new ComponentOwnership(null, null, false, ComponentOwnershipStatus.ORPHANED, false,
					"No component context");
		}
		return componentOwnershipService.resolveOwnership(cd);
	}

	// Derived on read, never stored (FDAW-3, B3): one rule for the component's window and the
	// batch override, which is the same Java class (ShippedProductData.deviceSupportWindow), so
	// this one resolver serves both parents and rides the object either save already returns.
	// Pure: fires only on a window the caller was already authorized to load. A parent of any
	// other shape answers no warning rather than failing the field.
	@DgsData(parentType = "DeviceSupportWindow", field = "warnings")
	public List<DeviceWindowWarning> deviceWindowWarnings (DgsDataFetchingEnvironment dfe) {
		Object source = dfe.getSource();
		return source instanceof ComponentData.DeviceSupportWindow w ? DeviceWindowWarning.of(w) : List.of();
	}

	private static List<OrgUserData> toOrgUserData (List<UserData> uds, UUID org) {
		return uds.stream()
				.map(ud -> UserData.convertUserDataToOrgUserData(ud, org))
				.filter(Objects::nonNull)
				.toList();
	}
	/**
	 * Org-ADMIN on-demand repair of duplicate component registrations. Same
	 * routine the enforceUniqueComponents startup sweep runs, scoped to one org
	 * -- lets an operator repair a known-affected org without a restart, and
	 * lets e2e tests drive the sweep deterministically.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "repairDuplicateComponents")
	public io.reliza.service.ComponentDuplicateRepairService.RepairSummary repairDuplicateComponents(
			@InputArgument("orgUuid") UUID orgUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.ADMIN);
		return componentDuplicateRepairService.repairOrganization(orgUuid, WhoUpdated.getWhoUpdated(oud.get()));
	}

}
