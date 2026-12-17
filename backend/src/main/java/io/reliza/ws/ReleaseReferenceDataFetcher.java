/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.InputConversion;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.BranchData;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseReferenceData;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.RelizaObject;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.model.dto.ReleaseReferencePage;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.service.AuthorizationService;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentReadFilter;
import io.reliza.service.GetComponentService;
import io.reliza.service.ReleaseReferenceService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;

/**
 * Release references (TPF-306): the root fields for signed-in users. Declared in {@code user.graphqls} only, so the
 * programmatic endpoint refuses them before a fetcher runs; here every field also requires a
 * {@link JwtAuthenticationToken}.
 *
 * <p>Every field runs the steps of design 3.5 in order: (K1) authenticated, (K2) a signed-in user's token, (K3) the
 * system state, before any argument is converted or any row is read, so a sealed or unlicensed instance answers
 * every argument the same, (K4) the arguments, (K5) the user, (K6) the named objects, (K7) one organization for all
 * of them, a check of its own so that it binds a global administrator too, (K8) the permission on each, (K9) the
 * service. K5 to K8 all answer {@code Not authorized}: a missing end, a foreign end and a missing permission are one
 * answer. The three queries then serve only the links whose two components the caller reads, through one
 * {@link ComponentReadFilter} per request.
 */
@DgsComponent
public class ReleaseReferenceDataFetcher {

	@Autowired private AuthorizationService authorizationService;
	@Autowired private UserService userService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private BranchService branchService;
	@Autowired private ReleaseReferenceService releaseReferenceService;

	/**
	 * Creates a link from a release, or from a branch or feature set (TPF-352), to a release (a pin) or to a range of
	 * a component's releases; with {@code replaces}, archives the live link it replaces in the same transaction.
	 * Write on the source's component (the source release's, or the branch's) and write on the target component.
	 * The shape of the source is checked at K4, before anything is loaded.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "createReleaseReference")
	public ReleaseReferenceView createReleaseReference(DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = signedInUser();
		authorizationService.validateSystemOperational(CallType.WRITE);
		ReleaseReferenceInput in = InputConversion.convert(dfe.getArgument("input"), ReleaseReferenceInput.class,
				"input");
		ReleaseReferenceService.requireOneSource(in);
		UserData user = userOf(auth);
		UUID sourceOrg;
		UUID sourceComponentUuid;
		if (null != in.sourceBranch()) {
			BranchData branch = branchService.getBranchData(in.sourceBranch()).orElse(null);
			sourceOrg = null == branch ? null : branch.getOrg();
			sourceComponentUuid = null == branch ? null : branch.getComponent();
		} else {
			ReleaseData release = sharedReleaseService.getReleaseDataLight(in.sourceRelease()).orElse(null);
			sourceOrg = null == release ? null : release.getOrg();
			sourceComponentUuid = null == release ? null : release.getComponent();
		}
		ComponentData sourceComponent = null == sourceComponentUuid ? null
				: getComponentService.getComponentData(sourceComponentUuid).orElse(null);
		ComponentData targetComponent = null == in.targetComponent() ? null
				: getComponentService.getComponentData(in.targetComponent()).orElse(null);
		if (null == sourceComponent || null == targetComponent) {
			throw new AccessDeniedException("release reference: an end of the link is missing");
		}
		if (null == sourceOrg || !sourceOrg.equals(sourceComponent.getOrg())
				|| !sourceOrg.equals(targetComponent.getOrg())) {
			throw new AccessDeniedException("release reference: the ends of the link are of different organizations");
		}
		authorizeWrite(user, sourceComponent);
		authorizeWrite(user, targetComponent);
		return releaseReferenceService.create(sourceOrg, in, sourceComponent.getUuid(), WhoUpdated.getWhoUpdated(user));
	}

	/**
	 * Archives a link. Write on both of its stored components; an archived link is answered as it is.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "archiveReleaseReference")
	public ReleaseReferenceView archiveReleaseReference(DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = signedInUser();
		authorizationService.validateSystemOperational(CallType.WRITE);
		UUID uuid = InputConversion.convert(dfe.getArgument("uuid"), UUID.class, "uuid");
		UserData user = userOf(auth);
		ReleaseReferenceData link = releaseReferenceService.getReleaseReferenceData(uuid).orElse(null);
		ComponentData sourceComponent = null == link || null == link.getSourceComponent() ? null
				: getComponentService.getComponentData(link.getSourceComponent()).orElse(null);
		ComponentData targetComponent = null == link || null == link.getTargetComponent() ? null
				: getComponentService.getComponentData(link.getTargetComponent()).orElse(null);
		if (null == link || null == sourceComponent || null == targetComponent) {
			throw new AccessDeniedException("release reference: the link or an end of it is missing");
		}
		if (null == link.getOrg() || !Objects.equals(link.getOrg(), sourceComponent.getOrg())
				|| !Objects.equals(link.getOrg(), targetComponent.getOrg())) {
			throw new AccessDeniedException("release reference: the link and its ends are of different organizations");
		}
		authorizeWrite(user, sourceComponent);
		authorizeWrite(user, targetComponent);
		return releaseReferenceService.archive(link.getUuid(), sourceComponent.getUuid(), targetComponent.getUuid(),
				WhoUpdated.getWhoUpdated(user));
	}

	/**
	 * Read (a): the links of a source release with a status (ACTIVE by default), a live one with its scope. Read on
	 * the release.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releaseReferencesOfSource")
	public List<ReleaseReferenceView> releaseReferencesOfSource(DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = signedInUser();
		authorizationService.validateSystemOperational(CallType.READ);
		UUID releaseUuid = InputConversion.convert(dfe.getArgument("releaseUuid"), UUID.class, "releaseUuid");
		ReleaseReferenceStatus status = InputConversion.convert(dfe.getArgument("status"), ReleaseReferenceStatus.class,
				"status");
		if (null == status) status = ReleaseReferenceStatus.ACTIVE;
		UserData user = userOf(auth);
		ReleaseData release = readableRelease(user, releaseUuid);
		return releaseReferenceService.ofSource(release.getOrg(), release.getUuid(), release.getBranch(),
				release.getComponent(), status, filterOf(user, release.getOrg()));
	}

	/**
	 * Read (d), TPF-352: the links of a source branch or feature set with a status (ACTIVE by default), a live one
	 * with its scope, its resolved release and its supersession. Read on the branch. A missing branch, one of another
	 * organization and one the caller cannot read are one answer.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releaseReferencesOfSourceBranch")
	public List<ReleaseReferenceView> releaseReferencesOfSourceBranch(DgsDataFetchingEnvironment dfe)
			throws RelizaException {
		JwtAuthenticationToken auth = signedInUser();
		authorizationService.validateSystemOperational(CallType.READ);
		UUID branchUuid = InputConversion.convert(dfe.getArgument("branchUuid"), UUID.class, "branchUuid");
		ReleaseReferenceStatus status = InputConversion.convert(dfe.getArgument("status"), ReleaseReferenceStatus.class,
				"status");
		if (null == status) status = ReleaseReferenceStatus.ACTIVE;
		UserData user = userOf(auth);
		BranchData branch = null == branchUuid ? null : branchService.getBranchData(branchUuid).orElse(null);
		ComponentData component = null == branch || null == branch.getComponent() ? null
				: getComponentService.getComponentData(branch.getComponent()).orElse(null);
		if (null == branch || null == component) {
			throw new AccessDeniedException("release reference: the branch or its component is missing");
		}
		if (null == branch.getOrg() || !branch.getOrg().equals(component.getOrg())) {
			throw new AccessDeniedException("release reference: the branch and its component are of different organizations");
		}
		authorizationService.isUserAuthorizedForObjectGraphQL(user, PermissionFunction.RESOURCE, PermissionScope.BRANCH,
				branch.getUuid(), List.<RelizaObject>of(branch), CallType.READ);
		return releaseReferenceService.ofSourceBranch(branch.getOrg(), branch.getUuid(), component.getUuid(), status,
				filterOf(user, branch.getOrg()));
	}

	/**
	 * Read (b): the live links of a type that reach a release, as pins on it or as ranges of its component that hold
	 * its version. Read on the release.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releaseReferencesToRelease")
	public List<ReleaseReferenceView> releaseReferencesToRelease(DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = signedInUser();
		authorizationService.validateSystemOperational(CallType.READ);
		UUID releaseUuid = InputConversion.convert(dfe.getArgument("releaseUuid"), UUID.class, "releaseUuid");
		ReleaseReferenceType type = InputConversion.convert(dfe.getArgument("type"), ReleaseReferenceType.class, "type");
		UserData user = userOf(auth);
		ReleaseData release = null == releaseUuid ? null
				: sharedReleaseService.getReleaseDataLight(releaseUuid).orElse(null);
		ComponentData component = null == release || null == release.getComponent() ? null
				: getComponentService.getComponentData(release.getComponent()).orElse(null);
		if (null == release || null == component) {
			throw new AccessDeniedException("release reference: the release or its component is missing");
		}
		if (null == release.getOrg() || !release.getOrg().equals(component.getOrg())) {
			throw new AccessDeniedException("release reference: the release and its component are of different organizations");
		}
		authorizeReadRelease(user, release);
		return releaseReferenceService.toRelease(release.getOrg(), release.getUuid(), release.getVersion(), component,
				type, filterOf(user, release.getOrg()));
	}

	/**
	 * Read (c): one page of the live links of a type that target a component, each with its scope. Read on the
	 * component. {@code limit} 1 to 200 (default 50), {@code offset} 0 to 10,000.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releaseReferencesToComponent")
	public ReleaseReferencePage releaseReferencesToComponent(DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = signedInUser();
		authorizationService.validateSystemOperational(CallType.READ);
		UUID componentUuid = InputConversion.convert(dfe.getArgument("componentUuid"), UUID.class, "componentUuid");
		ReleaseReferenceType type = InputConversion.convert(dfe.getArgument("type"), ReleaseReferenceType.class, "type");
		Integer limitArgument = InputConversion.convert(dfe.getArgument("limit"), Integer.class, "limit");
		Integer offsetArgument = InputConversion.convert(dfe.getArgument("offset"), Integer.class, "offset");
		int limit = null == limitArgument ? ReleaseReferenceService.PAGE_LIMIT_DEFAULT : limitArgument;
		int offset = null == offsetArgument ? 0 : offsetArgument;
		if (limit < ReleaseReferenceService.PAGE_LIMIT_MIN || limit > ReleaseReferenceService.PAGE_LIMIT_MAX) {
			throw new RelizaException("limit must be from " + ReleaseReferenceService.PAGE_LIMIT_MIN + " to "
					+ ReleaseReferenceService.PAGE_LIMIT_MAX);
		}
		if (offset < 0 || offset > ReleaseReferenceService.PAGE_OFFSET_MAX) {
			throw new RelizaException("offset must be from 0 to " + ReleaseReferenceService.PAGE_OFFSET_MAX);
		}
		UserData user = userOf(auth);
		ComponentData component = null == componentUuid ? null
				: getComponentService.getComponentData(componentUuid).orElse(null);
		if (null == component || null == component.getOrg()) {
			throw new AccessDeniedException("release reference: the component is missing");
		}
		authorizationService.isUserAuthorizedForObjectGraphQL(user, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, component.getUuid(), List.<RelizaObject>of(component), CallType.READ);
		return releaseReferenceService.toComponent(component.getOrg(), component.getUuid(), type, limit, offset,
				filterOf(user, component.getOrg()));
	}

	/** K6 to K8 for a release: loaded, of an organization, and readable by the user. */
	private ReleaseData readableRelease(UserData user, UUID releaseUuid) throws RelizaException {
		ReleaseData release = null == releaseUuid ? null
				: sharedReleaseService.getReleaseDataLight(releaseUuid).orElse(null);
		if (null == release || null == release.getOrg()) {
			throw new AccessDeniedException("release reference: the release is missing");
		}
		authorizeReadRelease(user, release);
		return release;
	}

	/** K8: read on a release, the check of {@code Query.release}. */
	private void authorizeReadRelease(UserData user, ReleaseData release) throws RelizaException {
		authorizationService.isUserAuthorizedForObjectGraphQL(user, PermissionFunction.RESOURCE,
				PermissionScope.RELEASE, release.getUuid(), List.<RelizaObject>of(release), CallType.READ);
	}

	/** The caller's readable components in the organization, once per request. */
	private ComponentReadFilter filterOf(UserData user, UUID org) {
		return ComponentReadFilter.of(authorizationService.readableComponentUuids(user, org));
	}

	/** K2: a signed-in user's token; any other authentication is refused, not cast. */
	private static JwtAuthenticationToken signedInUser() {
		Authentication a = SecurityContextHolder.getContext().getAuthentication();
		if (a instanceof JwtAuthenticationToken jwt) return jwt;
		throw new AccessDeniedException("release reference: not a signed-in user");
	}

	/** K5: the user of the token; an empty answer is refused. */
	private UserData userOf(JwtAuthenticationToken auth) {
		return userService.getUserDataByAuth(auth)
				.orElseThrow(() -> new AccessDeniedException("release reference: no user for the token"));
	}

	/** K8: write on a component (or product), the check of the component edits. */
	private void authorizeWrite(UserData user, ComponentData component) throws RelizaException {
		authorizationService.isUserAuthorizedForObjectGraphQL(user, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, component.getUuid(), List.<RelizaObject>of(component), CallType.WRITE);
	}
}
