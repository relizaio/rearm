/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;


import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.InputArgument;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.OrganizationData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.service.AuthorizationService;
import io.reliza.service.BrandedEmailText;
import io.reliza.service.BrandedEmailText.EmailText;
import io.reliza.service.BrandingService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.LicenseStatus;
import io.reliza.service.ReleaseFinalizerService;
import io.reliza.service.UserService;
import io.reliza.service.SystemInfoService.SystemInfoDto;
import io.reliza.service.SystemInfoService;
import io.reliza.service.TeaHostAssignmentService;
import io.reliza.service.TeaHostAssignmentService.TeaHostAssignment;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@DgsComponent
public class AdminDataFetcher {
	
	@Autowired
	private AuthorizationService authorizationService;

	@Autowired
	private GetOrganizationService getOrganizationService;
	
	@Autowired
	private UserService userService;

	@Autowired
	private SystemInfoService systemInfoService;

	@Autowired
	private ReleaseFinalizerService releaseFinalizerService;

	@Autowired
	private LicenseStatus licenseStatus;

	@Autowired
	private io.reliza.service.EmailService emailService;

	@Autowired
	private BrandingService brandingService;

	@Autowired
	private TeaHostAssignmentService teaHostAssignmentService;

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSystemInfoIsSet")
	public SystemInfoDto getSystemInfoIsSet() throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		authorizationService.authorize(oud.get(), CallType.GLOBAL_ADMIN);
		return systemInfoService.getSystemInfoIsSet();
	}
	
	/** Every assignable TEA host with its assignment (TPF-142, architecture D16). Global administrators only. */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "teaHostAssignments")
	public List<TeaHostAssignment> teaHostAssignments() throws RelizaException {
		globalAdmin();
		return teaHostAssignmentService.list();
	}

	/** Assign a TEA host to an organization (TPF-142). Global administrators only. */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "assignTeaHost")
	public TeaHostAssignment assignTeaHost(@InputArgument("host") String host, @InputArgument("org") UUID org)
			throws RelizaException {
		UserData admin = globalAdmin();
		return teaHostAssignmentService.assign(host, org, admin);
	}

	/** Clear a TEA host's assignment (TPF-142). Global administrators only. */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "unassignTeaHost")
	public Boolean unassignTeaHost(@InputArgument("host") String host) throws RelizaException {
		UserData admin = globalAdmin();
		return teaHostAssignmentService.unassign(host, admin);
	}

	/** The gate of getSystemInfoIsSet: the caller must be a global administrator. */
	private UserData globalAdmin() throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		authorizationService.authorize(oud.get(), CallType.GLOBAL_ADMIN);
		return oud.get();
	}

	// Global setVulnCheckKevToken mutation removed in V54 KEV per-org
	// refactor. Use the org-scoped IntegrationDataFetcher.setVulnCheckKevToken
	// (org-admin scope) instead — the token now lives on a per-org
	// VULNCHECK_KEV Integration row.

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "finalizeAllReleases")
	public Boolean finalizeAllReleases() throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		authorizationService.authorize(oud.get(), CallType.GLOBAL_ADMIN);
		releaseFinalizerService.finalizeAllReleases();
		return true;
	}

	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "inactivateUser")
	public UserData inactivateUser(@InputArgument("userUuid") UUID userUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		authorizeDefaultOrgAdmin(oud.get());
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		UserData result = userService.softDeleteUser(userUuid, wu);
		if (result == null) throw new RuntimeException("User not found");
		return result;
	}

	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "reactivateUser")
	public UserData reactivateUser(@InputArgument("userUuid") UUID userUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		authorizeDefaultOrgAdmin(oud.get());
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		UserData result = userService.reactivateUser(userUuid, wu);
		if (result == null) throw new RuntimeException("User not found");
		return result;
	}

	/**
	 * ADMIN of the stored default organization when it exists, else a global admin (FDAW-386, the gate of
	 * SaaSDataFetcher.authorizeDefaultOrgAdmin): a stored default organization that no longer exists falls back to the
	 * gate used when none is set, which is never wider than the gate with the organization present.
	 */
	private void authorizeDefaultOrgAdmin(UserData ud) throws RelizaException {
		UUID defaultOrg = systemInfoService.getDefaultOrg();
		Optional<OrganizationData> od = null == defaultOrg ? Optional.empty() : getOrganizationService.getOrganizationData(defaultOrg);
		if (od.isPresent()) {
			authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION,
					defaultOrg, List.of(od.get()), CallType.ADMIN);
		} else {
			if (null != defaultOrg) log.warn("Stored default organization {} does not exist; the gate falls back to global admin", defaultOrg);
			authorizationService.authorize(ud, CallType.GLOBAL_ADMIN);
		}
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "unSealSystem")
	public Boolean unSealSystem(DgsDataFetchingEnvironment dfe,
			@InputArgument("secret") String secret) throws RuntimeException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		try {
			UserData ud = userService.resolveUser(auth);
			systemInfoService.unSealSystem(secret, ud);
			licenseStatus.setSystemSealed(false);
			return true;
		} catch (RelizaException re) {
			throw new AccessDeniedException(re.getMessage());
		}
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "sendTestEmail")
	public Boolean sendTestEmail() throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		authorizationService.authorize(oud.get(), CallType.GLOBAL_ADMIN);
		
		String email = oud.get().getEmail();
		EmailText test = BrandedEmailText.testEmail(brandingService.current().values());
		return emailService.sendEmail(List.of(email), test.subject(), "text/html", test.body());
	}
}