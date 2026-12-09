/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.InputArgument;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.InputConversion;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.OrganizationData;
import io.reliza.model.OrganizationData.TeaServing;
import io.reliza.model.OrganizationData.TeaWellKnownHosting;
import io.reliza.model.RelizaObject;
import io.reliza.model.SupportInjectionSetting;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaAutoPublishState;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.TeaProfileInputDto;
import io.reliza.service.AuthorizationService;
import io.reliza.service.GetComponentService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.OrganizationService;
import io.reliza.service.TeaProfileResolver;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaProfileService;
import io.reliza.service.TeaProfileService.TeaCaller;
import io.reliza.service.TeaProfileService.TeaExposureChange;
import io.reliza.service.TeaProfileService.TeaOrgDiscovery;
import io.reliza.service.TeaPublicationService.PublishedCounts;
import io.reliza.service.UserService;
import io.reliza.service.oss.OssPerspectiveService;

/**
 * GraphQL CRUD of TEA profiles (task TEA-2). Reads need READ on the scope's object, writes ADMIN
 * on it, and a write whose path to PUBLIC is not NONE also needs organization ADMIN (task TEA-9):
 * a PUBLIC row at every scope, so a non-admin cannot edit a PUBLIC row at all until an admin makes
 * it PRIVATE, and a FOLLOW or a removal that makes the object resolve PUBLIC. The service decides
 * the path; this class passes the caller's standing. An object of another organization answers
 * "not found", so its uuid reveals nothing.
 */
@DgsComponent
public class TeaProfileDataFetcher {

	@Autowired private UserService userService;
	@Autowired private AuthorizationService authorizationService;
	@Autowired private GetOrganizationService getOrganizationService;
	@Autowired private OrganizationService organizationService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private OssPerspectiveService ossPerspectiveService;
	@Autowired private TeaProfileService teaProfileService;
	@Autowired private TeaProfileResolver teaProfileResolver;

	/** Everything the profile editor needs in one round trip. */
	public record TeaProfileEditorView(TeaProfileData stored, TeaResolvedProfile effective, TeaResolvedProfile parent,
			int publishedReleases, int publishedVersions, SupportInjectionSetting supportInjection) {}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "teaProfile")
	public TeaProfileData teaProfile(@InputArgument("org") UUID org, @InputArgument("scope") TeaProfileScope scope,
			@InputArgument("object") UUID object) throws RelizaException {
		authorize(currentUser(), org, scope, object, CallType.READ);
		return teaProfileService.getProfile(org, scope, object).orElse(null);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "teaProfileEditorView")
	public TeaProfileEditorView teaProfileEditorView(@InputArgument("org") UUID org,
			@InputArgument("scope") TeaProfileScope scope, @InputArgument("object") UUID object) throws RelizaException {
		authorize(currentUser(), org, scope, object, CallType.READ);
		PublishedCounts counts = teaProfileService.countPublishedReleasesResolvingTo(org, scope, object);
		return new TeaProfileEditorView(teaProfileService.getProfile(org, scope, object).orElse(null),
				teaProfileResolver.effectiveOfScope(org, scope, object),
				teaProfileResolver.parentOfScope(org, scope, object),
				counts.releases(), counts.versions(),
				teaProfileResolver.supportInjectionOf(org));
	}

	/**
	 * What the editor shows of publish at shipped (task FDAW-36): derived from the row, never the
	 * stamp, on every TeaProfile the reads above serve (the parent query authorized it).
	 */
	@DgsData(parentType = "TeaProfile", field = "autoPublishState")
	public TeaAutoPublishState autoPublishState(DgsDataFetchingEnvironment dfe) {
		TeaProfileData row = dfe.getSource();
		return teaProfileService.autoPublishState(row);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "teaProfilesOfOrg")
	public List<TeaProfileData> teaProfilesOfOrg(@InputArgument("org") UUID org) throws RelizaException {
		authorize(currentUser(), org, TeaProfileScope.ORGANIZATION, null, CallType.READ);
		return teaProfileService.listProfilesOfOrg(org);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "teaOrgDiscovery")
	public TeaOrgDiscovery teaOrgDiscovery(@InputArgument("org") UUID org) throws RelizaException {
		authorize(currentUser(), org, TeaProfileScope.ORGANIZATION, null, CallType.READ);
		return teaProfileService.orgDiscovery(org);
	}

	/**
	 * What a save (profile given) or a removal (profile null) would do to the effective visibility
	 * of the scope's object; the editor confirms on it. READ suffices, as for the editor view.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "teaProfileExposureChange")
	public TeaExposureChange teaProfileExposureChange(@InputArgument("org") UUID org,
			@InputArgument("scope") TeaProfileScope scope, @InputArgument("object") UUID object,
			@InputArgument("profile") Map<String, Object> profile) throws RelizaException {
		authorize(currentUser(), org, scope, object, CallType.READ);
		if (null == profile) return teaProfileService.assessRemoval(org, scope, object);
		return teaProfileService.assessSave(org, scope, object, input(profile));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "saveTeaProfile")
	public TeaProfileData saveTeaProfile(@InputArgument("org") UUID org, @InputArgument("scope") TeaProfileScope scope,
			@InputArgument("object") UUID object, @InputArgument("profile") Map<String, Object> profile)
			throws RelizaException {
		UserData ud = currentUser();
		authorize(ud, org, scope, object, CallType.ADMIN);
		return teaProfileService.saveProfile(org, scope, object, input(profile), caller(ud, org, scope, object),
				WhoUpdated.getWhoUpdated(ud));
	}

	/**
	 * How the organization is served and whether the instance hosts its .well-known/tea (TPF-142,
	 * architecture D16): organization ADMIN, the gate of saveTeaProfile; answers the discovery after
	 * the write.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setTeaOrgServing")
	public TeaOrgDiscovery setTeaOrgServing(@InputArgument("org") UUID org, @InputArgument("teaServing") TeaServing teaServing,
			@InputArgument("teaWellKnownHosting") TeaWellKnownHosting teaWellKnownHosting) throws RelizaException {
		UserData ud = currentUser();
		authorize(ud, org, TeaProfileScope.ORGANIZATION, null, CallType.ADMIN);
		organizationService.setTeaServing(org, teaServing, teaWellKnownHosting, WhoUpdated.getWhoUpdated(ud));
		return teaProfileService.orgDiscovery(org);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "deleteTeaProfile")
	public Boolean deleteTeaProfile(@InputArgument("org") UUID org, @InputArgument("scope") TeaProfileScope scope,
			@InputArgument("object") UUID object) throws RelizaException {
		UserData ud = currentUser();
		authorize(ud, org, scope, object, CallType.ADMIN);
		return teaProfileService.deleteProfile(org, scope, object, caller(ud, org, scope, object),
				WhoUpdated.getWhoUpdated(ud));
	}

	private static TeaProfileInputDto input(Map<String, Object> profile) {
		return null == profile ? null : InputConversion.convert(profile, TeaProfileInputDto.class, "profile");
	}

	/**
	 * ORG_ADMIN when the user holds organization ADMIN, else SCOPE_PUBLISHER when the user holds
	 * PUBLISH_EXTERNALLY at WRITE on the mutation's object, else SCOPE_ADMIN (the scope ADMIN was
	 * checked before; task FDAW-36).
	 */
	private TeaCaller caller(UserData ud, UUID org, TeaProfileScope scope, UUID object) {
		return authorizationService.teaCaller(ud, org, scope, object);
	}

	private UserData currentUser() throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		return userService.getUserDataByAuth(auth).orElseThrow(() -> new RelizaException("User not found"));
	}

	private OrganizationData organization(UUID org) throws RelizaException {
		if (null == org) throw new RelizaException("org is required");
		return getOrganizationService.getOrganizationData(org)
				.orElseThrow(() -> new RelizaException("Organization not found: " + org));
	}

	/** READ or ADMIN on the scope's object, after checking the object belongs to {@code org}. */
	private void authorize(UserData ud, UUID org, TeaProfileScope scope, UUID object, CallType ct)
			throws RelizaException {
		if (null == scope) throw new RelizaException("scope is required");
		OrganizationData od = organization(org);
		switch (scope) {
			case ORGANIZATION -> authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
					PermissionScope.ORGANIZATION, org, List.of(od), ct);
			case PERSPECTIVE -> {
				if (null == object) throw new RelizaException("object is required for a PERSPECTIVE TEA profile");
				if (!ossPerspectiveService.teaPerspectivesSupported()) {
					throw new RelizaException("PERSPECTIVE TEA profiles need perspectives, which are a ReARM Pro feature");
				}
				Optional<RelizaObject> ro = ossPerspectiveService.teaPerspectiveObject(object);
				if (ro.isEmpty() || !org.equals(ro.get().getOrg())) {
					throw new RelizaException("Perspective not found: " + object);
				}
				authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
						PermissionScope.PERSPECTIVE, object, List.of(ro.get()), ct);
			}
			case COMPONENT -> {
				if (null == object) throw new RelizaException("object is required for a COMPONENT TEA profile");
				ComponentData cd = getComponentService.getComponentData(object)
						.filter(c -> org.equals(c.getOrg()))
						.orElseThrow(() -> new RelizaException("Component not found: " + object));
				authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
						PermissionScope.COMPONENT, object, List.of(cd), ct);
			}
		}
	}
}
