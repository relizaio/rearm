/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.util.Collections;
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
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseFdaCheck;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.AuthorizationService;
import io.reliza.service.ReleaseFdaCheckService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;

/**
 * {@code releaseFdaCheck} (FDAW-197 3.5): the fda readiness check of a release's newest versioned release SBOM, run
 * now, writing nothing. Behind ARTIFACT_DOWNLOAD on the release, as {@code releaseSbomScore}; an unknown release is
 * refused as one the caller may not read.
 */
@DgsComponent
public class ReleaseFdaCheckDataFetcher {

	/** The longest profile name the field reads (bounded input, threat model T-5). */
	static final int PROFILE_NAME_MAX = 255;
	static final String PROFILE_NAME_TOO_LONG = "Profile name is too long";

	@Autowired
	private UserService userService;

	@Autowired
	private SharedReleaseService sharedReleaseService;

	@Autowired
	private AuthorizationService authorizationService;

	@Autowired
	private ReleaseFdaCheckService releaseFdaCheckService;

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releaseFdaCheck")
	public ReleaseFdaCheck releaseFdaCheck(@InputArgument("release") UUID releaseUuid,
			@InputArgument("profileName") String profileName) throws RelizaException {
		if (null != profileName && profileName.length() > PROFILE_NAME_MAX) {
			throw new RelizaException(PROFILE_NAME_TOO_LONG);
		}
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		UserData ud = userService.getUserDataByAuth(auth).orElseThrow();
		ReleaseData rd = null == releaseUuid ? null : sharedReleaseService.getReleaseData(releaseUuid).orElse(null);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.ARTIFACT_DOWNLOAD,
				PermissionScope.RELEASE, releaseUuid, Collections.singletonList(rd), CallType.READ);
		if (null == rd) {
			// Only a global administrator gets here for a release that does not exist.
			throw new RelizaException("Release not found");
		}
		return releaseFdaCheckService.check(rd, profileName);
	}
}
