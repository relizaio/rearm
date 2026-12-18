/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.InputArgument;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.OrganizationData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.service.AuthorizationService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.UserService;
import io.reliza.service.registryhash.RegistryHashService;

/**
 * The package registry hash setting of an organization (FDAW-168 3.7): the query needs READ on the organization,
 * the mutation ADMIN on it, the authorization {@code updateOrganizationSettings} uses. User session only. The lookup
 * mutation and the per-component state are in {@link ReleaseSbomJustificationDataFetcher}.
 */
@DgsComponent
public class RegistryHashDataFetcher {

	@Autowired private UserService userService;
	@Autowired private AuthorizationService authorizationService;
	@Autowired private GetOrganizationService getOrganizationService;
	@Autowired private RegistryHashService registryHashService;

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "registryHashSettings")
	public RegistryHashService.Settings registryHashSettings(@InputArgument("orgUuid") UUID org)
			throws RelizaException {
		authorize(currentUser(), org, CallType.READ);
		return registryHashService.settings(org);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setRegistryHashSettings")
	public RegistryHashService.Settings setRegistryHashSettings(@InputArgument("orgUuid") UUID org,
			@InputArgument("enabled") Boolean enabled, @InputArgument("skipPatterns") List<String> skipPatterns)
			throws RelizaException {
		UserData ud = currentUser();
		authorize(ud, org, CallType.ADMIN);
		if (null == enabled) throw new RelizaException("enabled is required");
		return registryHashService.setSettings(org, enabled, skipPatterns, WhoUpdated.getWhoUpdated(ud));
	}

	private void authorize(UserData ud, UUID org, CallType ct) throws RelizaException {
		if (null == org) throw new RelizaException("orgUuid is required");
		OrganizationData od = getOrganizationService.getOrganizationData(org).orElse(null);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, org, Collections.singletonList(od), ct);
	}

	private UserData currentUser() throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		return userService.getUserDataByAuth(auth).orElseThrow(() -> new RelizaException("User not found"));
	}
}
