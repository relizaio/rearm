/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.InputArgument;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.VersionResponse;
import io.reliza.common.CommonVariables;
import io.reliza.common.SafeRegex;
import io.reliza.common.InputConversion;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Branch;
import io.reliza.model.BranchData;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.ComponentData;
import io.reliza.model.VersionAssignment.VersionTypeEnum;
import io.reliza.model.ReleaseData;
import io.reliza.model.RelizaObject;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.VcsRepositoryData;
import io.reliza.model.VersionAssignment;
import io.reliza.model.UserData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.dto.AuthorizationResponse;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateDependencyRow;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateEvaluation;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateResult;
import io.reliza.model.dto.BranchDto;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.model.dto.AuthorizationResponse.InitType;
import io.reliza.service.AuthorizationService;
import io.reliza.service.AuthorizationService.FreeformKeyVerification;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentService;
import io.reliza.service.DependencyPatternService;
import io.reliza.service.DependencyPatternService.PatternSweep;
import io.reliza.service.DependencyPatternService.PatternSweepOutcome;
import io.reliza.service.GetComponentService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.PullRequestService;
import io.reliza.service.ReleaseService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;
import io.reliza.service.VcsRepositoryService;
import io.reliza.service.VersionAssignmentService;
import io.reliza.versioning.VersionApi.ActionEnum;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@DgsComponent
public class BranchDataFetcher {
	
	@Autowired
	AuthorizationService authorizationService;
	
	@Autowired
	BranchService branchService;
	
	@Autowired
	UserService userService;
	
	@Autowired
	GetComponentService getComponentService;
	
	@Autowired
	ComponentService componentService;
	
	@Autowired
	ReleaseService releaseService;
	
	@Autowired
	SharedReleaseService sharedReleaseService;
	
	@Autowired
	VersionAssignmentService versionAssignmentService;
	
	@Autowired
	VcsRepositoryService vcsRepositoryService;
	
	@Autowired
	DependencyPatternService dependencyPatternService;

	@Autowired
	GetOrganizationService getOrganizationService;

	@Autowired
	PullRequestService pullRequestService;
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "branch")
	public BranchData getBranch(@InputArgument("branchUuid") String branchUuidStr) throws RelizaException {
		UUID branchUuid = UUID.fromString(branchUuidStr);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, List.of(ro), CallType.READ);
		return obd.get();
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "branchesOfComponent")
	public List<BranchData> getBranchesOfComponent(DgsDataFetchingEnvironment dfe,
			@InputArgument("componentUuid") String compUuidStr) throws RelizaException {
		UUID compUuid = UUID.fromString(compUuidStr);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ComponentData> opd = getComponentService.getComponentData(compUuid);
		RelizaObject ro = opd.isPresent() ? opd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, compUuid, List.of(ro), CallType.READ);
		
		return branchService.listBranchDataOfComponent(compUuid, null);
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getNextVersion")
	public String getNextVersion(
			@InputArgument("branchUuid") String branchUuidStr,
			@InputArgument("versionType") String versionTypeStr
		) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID branchUuid = UUID.fromString(branchUuidStr);
		VersionTypeEnum versionType = VersionTypeEnum.DEV;
		if(StringUtils.isNotEmpty(versionTypeStr)){
			
			versionType = VersionTypeEnum.valueOf(versionTypeStr);
		}
		
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, List.of(ro), CallType.READ);
		return versionAssignmentService.getCurrentNextVersion(branchUuid, versionType);
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "createBranch")
	public BranchData createBranch(
			@InputArgument("componentUuid") String compUuidStr,
			@InputArgument("name") String name,
			@InputArgument("versionSchema") String versionSchema) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID compUuid = UUID.fromString(compUuidStr);
		Optional<ComponentData> opd = getComponentService.getComponentData(compUuid);
		RelizaObject ro = opd.isPresent() ? opd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, compUuid, List.of(ro), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		
		try {
			return BranchData.branchDataFromDbRecord(branchService
									.createBranch(name, opd.get(), null, null, versionSchema, null, wu));
		} catch (RelizaException re) {
			throw new RuntimeException(re.getMessage());
		}
	}
	
	/**
	 * Clone a branch / feature set (ported from Reliza Hub): same component, source's
	 * version schema unless overridden, auto-integrate, manual dependencies and
	 * dependency patterns. Write access on the owning component is required.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "cloneBranch")
	public BranchData cloneBranch(
			@InputArgument("branchUuid") String branchUuidStr,
			@InputArgument("name") String name,
			@InputArgument("branchType") BranchType bt,
			@InputArgument("versionSchema") String versionSchema) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID branchUuid = UUID.fromString(branchUuidStr);
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		if (obd.isEmpty()) throw new RelizaException("Branch not found");
		Optional<ComponentData> ocd = getComponentService.getComponentData(obd.get().getComponent());
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT,
				obd.get().getComponent(), List.of(obd.get(), ocd.orElseThrow()), CallType.WRITE);
		if (StringUtils.isBlank(name)) throw new RelizaException("Name of the cloned branch is required");
		if (branchService.findBranchByName(obd.get().getComponent(), name.trim()).isPresent()) {
			throw new RelizaException("A branch named " + name.trim() + " already exists on this component");
		}
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		return BranchData.branchDataFromDbRecord(branchService.cloneBranch(obd.get(), name.trim(), versionSchema, bt, wu));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateBranch")
	public BranchData updateBranch(DgsDataFetchingEnvironment dfe) throws RelizaException{
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Map<String, Object> updateBranchInputMap = dfe.getArgument("branch");
		BranchDto updateBranchInput = InputConversion.convert(updateBranchInputMap, BranchDto.class, "branch");
		
		// Validate dependency patterns; this form has always refused an empty one
		if (updateBranchInput.getDependencyPatterns() != null) {
			for (BranchData.DependencyPattern pattern : updateBranchInput.getDependencyPatterns()) {
				if (pattern != null && StringUtils.isBlank(pattern.getPattern())) {
					throw new RelizaException("Pattern cannot be empty");
				}
			}
		}
		Optional<BranchData> obd = branchService.getBranchData(updateBranchInput.getUuid());
		List<RelizaObject> roList = new LinkedList<>();
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		roList.add(ro);
		if (obd.isPresent() && null != obd.get().getDependencies() && !obd.get().getDependencies().isEmpty()) {
			obd.get().getDependencies().forEach((dep) -> {
				roList.add(getComponentService.getComponentData(dep.getUuid()).orElseThrow());
				roList.add(branchService.getBranchData(dep.getBranch()).orElseThrow());
				if (null != dep.getRelease()) {
					roList.add(sharedReleaseService.getReleaseData(dep.getRelease()).orElseThrow());
				}
			});
		}
		if (null != updateBranchInput.getDependencies() && !updateBranchInput.getDependencies().isEmpty()) {
			updateBranchInput.getDependencies().forEach((dep) -> {
				roList.add(getComponentService.getComponentData(dep.getUuid()).orElseThrow());
				roList.add(branchService.getBranchData(dep.getBranch()).orElseThrow());
				if (null != dep.getRelease()) {
					roList.add(sharedReleaseService.getReleaseData(dep.getRelease()).orElseThrow());
				}
			});
		}
		
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, updateBranchInput.getUuid(), roList, CallType.WRITE);
		// Against the stored patterns, so only new ones are checked; after authorization, so the
		// stored list is never compared for a caller who may not see it.
		DependencyPatternService.validatePatterns(updateBranchInput.getDependencyPatterns(),
				obd.map(BranchData::getDependencyPatterns).orElse(null));
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());

		
		return branchService.updateBranch(updateBranchInput, wu);
		
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "getNewVersionManual")
	public VersionResponse getNewBranchVersion(
			@InputArgument("branchUuid") String branchUuidStr,
			@InputArgument("action") ActionEnum bumpAction) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID branchUuid = UUID.fromString(branchUuidStr);
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, List.of(ro), CallType.WRITE);
		// TODO add WhoUpdated wu = null;
		
		// Check for missing version schema before attempting version generation
		BranchData bd = obd.get();
		ComponentData pd = getComponentService.getComponentData(bd.getComponent()).orElseThrow();
		if (StringUtils.isEmpty(pd.getVersionSchema()) && StringUtils.isEmpty(bd.getVersionSchema())) {
			throw new RelizaException(String.format(
				"Component '%s' (%s) is missing version schema configuration.",
				pd.getName(), pd.getUuid()
			));
		}		
		// The throwing variant, so a contention or refusal reaches the caller with its reason.
		Optional<VersionAssignment> ova = versionAssignmentService.getSetNewVersionWrapper(branchUuid, bumpAction, null, null,
				VersionTypeEnum.DEV, null, false);
		if (ova.isPresent()) {
			return new VersionResponse(ova.get().getVersion(), Utils.dockerTagSafeVersion(ova.get().getVersion()), "");
		} else {
			throw new RelizaException("Could not assign a version on this branch");
		}
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "autoIntegrateFeatureSet")
	public ReleaseData autoIntegrateFeatureSet(@InputArgument("branchUuid") UUID branchUuid) throws RelizaException {
		authorizationService.validateSystemOperational(CallType.WRITE);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, Collections.singletonList(ro), CallType.WRITE);
		return releaseService.autoIntegrateFeatureSetOnDemand(obd.get())
				.flatMap(sharedReleaseService::getReleaseData)
				.orElse(null);
	}

	/** The GraphQL AutoIntegrateResult: the created product release (null when none) and why. */
	public record AutoIntegrateResultView(ReleaseData release, AutoIntegrateEvaluation evaluation) {}

	/**
	 * Dry run of autoIntegrateFeatureSet: BRANCH READ on the feature set, the system gate before any
	 * lookup, unknown and foreign uuids refused alike. Rows of components the caller cannot read are
	 * redacted on the returned copy.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "autoIntegrateFeatureSetPreview")
	public AutoIntegrateEvaluation autoIntegrateFeatureSetPreview(@InputArgument("branchUuid") UUID branchUuid) throws RelizaException {
		authorizationService.validateSystemOperational(CallType.READ);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, Collections.singletonList(ro), CallType.READ);
		return redactUnreadableRows(oud.get(), obd.get(), releaseService.evaluateAutoIntegrate(obd.get()));
	}

	/** autoIntegrateFeatureSet with the explanation beside the result; same gate (BRANCH WRITE). */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "autoIntegrateFeatureSetExplained")
	public AutoIntegrateResultView autoIntegrateFeatureSetExplained(@InputArgument("branchUuid") UUID branchUuid) throws RelizaException {
		authorizationService.validateSystemOperational(CallType.WRITE);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, Collections.singletonList(ro), CallType.WRITE);
		AutoIntegrateResult r = releaseService.autoIntegrateFeatureSetOnDemandExplained(obd.get());
		return new AutoIntegrateResultView(r.release().flatMap(sharedReleaseService::getReleaseData).orElse(null),
				redactUnreadableRows(oud.get(), obd.get(), r.evaluation()));
	}

	/**
	 * A same-organization dependency row shows its release facts only to a caller who can READ the
	 * component. Decided on the evaluator's full data; only the returned copy is redacted. Rows of
	 * another organization are left as the evaluator produced them (already redacted there).
	 */
	private AutoIntegrateEvaluation redactUnreadableRows(UserData ud, BranchData featureSet, AutoIntegrateEvaluation ev) {
		Map<UUID, Boolean> readable = new HashMap<>();
		List<AutoIntegrateDependencyRow> rows = new ArrayList<>(ev.dependencies().size());
		for (AutoIntegrateDependencyRow row : ev.dependencies()) {
			boolean ok = readable.computeIfAbsent(row.component().uuid(), c -> {
				Optional<ComponentData> ocd = getComponentService.getComponentData(c);
				if (ocd.isEmpty()) return false;
				if (!featureSet.getOrg().equals(ocd.get().getOrg())) return true;
				return authorizationService.isUserAuthorizedForObject(ud, PermissionFunction.RESOURCE,
						PermissionScope.COMPONENT, c, List.<RelizaObject>of(ocd.get()), CallType.READ);
			});
			rows.add(ok ? row : row.redacted());
		}
		return ev.withDependencies(Collections.unmodifiableList(rows));
	}
	
	@DgsData(parentType = "Mutation", field = "setNextVersion")
	public boolean setNextVersion (
			@InputArgument("branchUuid") UUID branchUuid,
			@InputArgument("versionString") String versionString,
			@InputArgument("versionType") String versionTypeStr
		) throws RelizaException {
		
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, List.of(ro), CallType.WRITE);
		VersionTypeEnum versionType = VersionTypeEnum.DEV;
		if(StringUtils.isNotEmpty(versionTypeStr)){
			versionType = VersionTypeEnum.valueOf(versionTypeStr);
		}
		try {
			return versionAssignmentService.setNextVesion(branchUuid, versionString, versionType);
		} catch (RelizaException e) {
			log.error("setNextVersion failed for branch {}: {}", branchUuid, e.getMessage());
			throw e;
		}
	}
	
	@DgsData(parentType = "Mutation", field = "synchronizeLiveBranches")
	public Boolean synchronizeLiveBranches(DgsDataFetchingEnvironment dfe) throws RelizaException {
		DgsWebMvcRequestData requestData =  (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		ProgrammaticAuthContext authCtx = authorizationService.authenticateProgrammaticWithOrg(requestData.getHeaders(), servletWebRequest);
		var ahp = authCtx.ahp();
		if (null == ahp ) throw new AccessDeniedException("Invalid authorization type");
		authorizationService.verifyProgrammaticKey(ahp);
		authorizationService.validateSystemOperational(CallType.WRITE);

		Map<String, Object> synchronizeBranchInput = dfe.getArgument("synchronizeBranchInput");

		UUID componentId = componentService.resolveComponentIdFromInput(synchronizeBranchInput, authCtx);

		List<ApiTypeEnum> supportedApiTypes = Arrays.asList(ApiTypeEnum.COMPONENT, ApiTypeEnum.ORGANIZATION_RW);
		Optional<ComponentData> ocd = getComponentService.getComponentData(componentId);
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;
		AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.FORBID);
		if (null != ro) {
			// Accept the historic key types (COMPONENT, ORGANIZATION_RW), or a FREEFORM
			// key whose permissions cover this component. Required for CI flows that
			// drive the action with an org-wide FREEFORM key (init step calls syncbranches
			// right after getversion creates the component).
			if (ahp.isRbacKey()) {
				FreeformKeyVerification fkv = authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
						ahp, PermissionFunction.RESOURCE, PermissionScope.COMPONENT, ro.getUuid(),
						List.of(ro), CallType.WRITE);
				ar = AuthorizationResponse.initialize(InitType.ALLOW);
				ar.setWhoUpdated(fkv.whoUpdated());
			} else {
				ar = authorizationService.isApiKeyAuthorized(ahp, supportedApiTypes, ro.getOrg(), CallType.WRITE, ro);
			}
		}
		
		@SuppressWarnings("unchecked")
		List<String> liveBranches = (List<String>) synchronizeBranchInput.get("liveBranches");
		Set<UUID> deadBranches = branchService.findDeadBranches(componentId, liveBranches);
		for (UUID db : deadBranches) {
			branchService.archiveBranch(db, ar.getWhoUpdated());
		}
		// Close any open PR on this component's VCS whose source branch is no
		// longer in the SCM-live list. CE/SAAS has no GitHub webhook intake
		// for pull_request.closed events, so without this hook PRs accumulate
		// stuck on OPEN forever after their branch is deleted upstream. Best-
		// effort: failures are logged inside closeStalePrsForVcs and never
		// fail the mutation.
		if (ocd.isPresent() && ocd.get().getVcs() != null) {
			try {
				int closedCount = pullRequestService.closeStalePrsForVcs(
						ocd.get().getVcs(), liveBranches, ar.getWhoUpdated());
				if (closedCount > 0) {
					log.info("synchronizeLiveBranches: closed {} stale PR(s) on VCS {} for component {}",
							closedCount, ocd.get().getVcs(), componentId);
				}
			} catch (Exception e) {
				log.warn("synchronizeLiveBranches: stale-PR sweep failed on VCS {} for component {}: {}",
						ocd.get().getVcs(), componentId, e.getMessage());
			}
		}
		return true;
	}
	
	
	/** Subfields **/
	
	@DgsData(parentType = "ChildComponent", field = "componentDetails")
	public ComponentData componentOfChildComponent(DgsDataFetchingEnvironment dfe) {
		ChildComponent cp = dfe.getSource();
		return getComponentService.getComponentData(cp.getUuid()).get();
	}
	
	@DgsData(parentType = "ChildComponent", field = "branchDetails")
	public Optional<BranchData> branchOfChildProject(DgsDataFetchingEnvironment dfe) {
		ChildComponent cp = dfe.getSource();
		Optional<BranchData> obd = Optional.empty();
		if (null != cp.getBranch()) {
			obd = branchService.getBranchData(cp.getBranch());
		}
		return obd;
	}
	
	@DgsData(parentType = "ChildComponent", field = "autoIntegrateInclusion")
	public AutoIntegrateInclusion autoIntegrateInclusionOfChildComponent(DgsDataFetchingEnvironment dfe) {
		ChildComponent cp = dfe.getSource();
		return cp.effectiveAutoIntegrateInclusion();
	}
	
	@DgsData(parentType = "ChildComponent", field = "releaseDetails")
	public Optional<ReleaseData> releaseOfChildProject(DgsDataFetchingEnvironment dfe) {
		ChildComponent cp = dfe.getSource();
		Optional<ReleaseData> ord = Optional.empty();
		if (null != cp.getRelease()) {
			ord = sharedReleaseService.getReleaseData(cp.getRelease());
		}
		return ord;
	}
	
	@DgsData(parentType = "Branch", field = "vcsRepositoryDetails")
	public Optional<VcsRepositoryData> vcsRepoOfProject (DgsDataFetchingEnvironment dfe) {
		Optional<VcsRepositoryData> vrdo = Optional.empty();
		BranchData bd = dfe.getSource();
		UUID vcsRepoUuid = bd.getVcs();
		if (null != vcsRepoUuid) {
			// Scoped to the branch's org: a stored reference to another org's repository
			// (written before updateBranch checked it) resolves to null.
			vrdo = vcsRepositoryService.getVcsRepositoryData(vcsRepoUuid, bd.getOrg());
		}
		return vrdo;
	}
	
	@DgsData(parentType = "Branch", field = "componentDetails")
	public ComponentData projectOfBranch(DgsDataFetchingEnvironment dfe) {
		BranchData bd = dfe.getSource();
		return getComponentService.getComponentData(bd.getComponent()).get();
	}
	
	@DgsData(parentType = "Branch", field = "effectiveDependencies")
	public List<Map<String, Object>> effectiveDependenciesOfBranch(DgsDataFetchingEnvironment dfe) {
		BranchData bd = dfe.getSource();
		List<ChildComponent> effectiveDeps = dependencyPatternService.resolveEffectiveDependencies(bd);
		List<Map<String, Object>> result = new LinkedList<>();
		
		for (ChildComponent cc : effectiveDeps) {
			Map<String, Object> dep = new java.util.HashMap<>();
			dep.put("component", getComponentService.getComponentData(cc.getUuid()).orElse(null));
			dep.put("branch", branchService.getBranchData(cc.getBranch()).orElse(null));
			dep.put("status", cc.getStatus());
			
			// Add release information if present
			if (cc.getRelease() != null) {
				dep.put("release", cc.getRelease());
				dep.put("releaseDetails", sharedReleaseService.getReleaseData(cc.getRelease()).orElse(null));
			} else {
				dep.put("release", null);
				dep.put("releaseDetails", null);
			}
			
			// Add isFollowVersion flag
			dep.put("isFollowVersion", cc.getIsFollowVersion() != null ? cc.getIsFollowVersion() : false);
			dep.put("autoIntegrateInclusion", cc.effectiveAutoIntegrateInclusion());
			
			// Determine source - check if this is from manual dependencies or pattern
			boolean isManual = bd.getDependencies() != null && 
				bd.getDependencies().stream().anyMatch(d -> d.getUuid().equals(cc.getUuid()));
			dep.put("source", isManual ? "MANUAL" : "PATTERN");
			dep.put("sourcePattern", null); // TODO: track which pattern matched
			
			result.add(dep);
		}
		return result;
	}

	/**
	 * Return all feature sets that include the given component (product or component)
	 * as an auto-integrate dependency of any requirement type (REQUIRED, TRANSIENT, JOB, IGNORED),
	 * via explicit dependencies or matching dependency patterns.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "featureSetsUsingComponent")
	public List<BranchData> featureSetsUsingComponent(
			@InputArgument("componentUuid") String compUuidStr) throws RelizaException {
		UUID compUuid = UUID.fromString(compUuidStr);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ComponentData> ocd = getComponentService.getComponentData(compUuid);
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, compUuid, List.of(ro), CallType.READ);
		if (ocd.isEmpty()) return List.of();
		return branchService.findFeatureSetsDependingOnComponent(ocd.get().getOrg(), compUuid);
	}

	/**
	 * Return all feature sets that include the given branch (feature set or base branch)
	 * as an auto-integrate dependency of any requirement type (REQUIRED, TRANSIENT, JOB, IGNORED),
	 * via explicit dependencies or dependency patterns that resolve to this specific branch.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "featureSetsUsingBranch")
	public List<BranchData> featureSetsUsingBranch(
			@InputArgument("branchUuid") String branchUuidStr) throws RelizaException {
		UUID branchUuid = UUID.fromString(branchUuidStr);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, List.of(ro), CallType.READ);
		if (obd.isEmpty()) return List.of();
		BranchData bd = obd.get();
		return branchService.findFeatureSetsDependingOnBranch(bd.getOrg(), bd.getComponent(), branchUuid);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "previewPattern")
	public List<Map<String, Object>> previewPattern(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("pattern") String pattern,
			@InputArgument("targetBranchName") String targetBranchName,
			@InputArgument("defaultStatus") StatusEnum defaultStatus,
			@InputArgument("fallbackToBase") BranchData.FallbackToBase fallbackToBase,
			DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roOrg = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roOrg), CallType.READ);
		
		// Create a temporary pattern
		BranchData.DependencyPattern tempPattern = BranchData.DependencyPattern.builder()
			.uuid(UUID.randomUUID())
			.pattern(pattern)
			.targetBranchName(targetBranchName)
			.defaultStatus(defaultStatus != null ? defaultStatus : StatusEnum.REQUIRED)
			.fallbackToBase(fallbackToBase)
			.build();
		
		// The pattern comes straight from the request (org READ suffices), so it is held to the
		// same checks as a stored one, and a runaway is an error rather than an empty preview.
		SafeRegex.validate(pattern, "Pattern");
		PatternSweep sweep = dependencyPatternService.sweepComponentsByPattern(orgUuid, pattern);
		if (sweep.outcome() == PatternSweepOutcome.ABANDONED) {
			throw new RelizaException("Pattern ran out of match budget on more than " + SafeRegex.MAX_TRIPS_PER_SWEEP
					+ " component names, so it would pull in no components -- it backtracks catastrophically;"
					+ " simplify it");
		}
		if (sweep.outcome() == PatternSweepOutcome.SKIPPED_SOME) {
			throw new RelizaException("Pattern ran out of match budget on some component names, which it would"
					+ " leave out -- it backtracks catastrophically; simplify it");
		}
		List<ComponentData> matchedComponents = sweep.matched();
		
		List<Map<String, Object>> result = new LinkedList<>();
		for (ComponentData comp : matchedComponents) {
			// Find target branch for this component
			UUID branchUuid = null;
			
			// By branch name
			if (tempPattern.getTargetBranchName() != null) {
				Optional<BranchData> branch = branchService.findBranchByComponentAndName(
					comp.getUuid(), tempPattern.getTargetBranchName());
				if (branch.isPresent()) {
					branchUuid = branch.get().getUuid();
				}
				// Branch name specified but not found - check fallback setting
				// Default is ENABLED (fall back to BASE) for backward compatibility
				if (branchUuid == null && tempPattern.getFallbackToBase() == BranchData.FallbackToBase.DISABLED) {
					continue;  // Skip this component
				}
			}
			
			// Default: BASE branch (either no branch name specified, or fallback is enabled)
			if (branchUuid == null) {
				Optional<Branch> baseBranch = branchService.getBaseBranchOfComponent(comp.getUuid());
				if (baseBranch.isPresent()) {
					branchUuid = baseBranch.get().getUuid();
				}
			}
			
			if (branchUuid == null) {
				continue;
			}
			
			// Get branch data
			Optional<BranchData> branchData = branchService.getBranchData(branchUuid);
			if (branchData.isEmpty() || branchData.get().getStatus() == CommonVariables.StatusEnum.ARCHIVED) {
				continue;
			}
			
			Map<String, Object> dep = new java.util.HashMap<>();
			dep.put("component", comp);
			dep.put("branch", branchData.get());
			dep.put("status", tempPattern.getDefaultStatus());
			dep.put("source", "PATTERN");
			dep.put("sourcePattern", tempPattern);
			// a pattern entry carries no setting of its own and reads as included
			dep.put("autoIntegrateInclusion", AutoIntegrateInclusion.ENABLED);
			log.info("Preview pattern: {} - status: {}", tempPattern.getPattern(), tempPattern.getDefaultStatus());
			result.add(dep);
		}
		
		return result;
	}
	
}