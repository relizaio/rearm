/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ReleaseData;
import io.reliza.model.RelizaObject;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.AuthorizationService;

/** FDAW-262: the one answer for an object uuid that names nothing, given before the authorization (FDAW-259 REQ-382). */
public final class UnknownObjectRefusal {

	/** The global admin's answer for an organization uuid that names nothing (no uuid in the text). */
	public static final String ORGANIZATION_NOT_FOUND = "Organization not found";

	/** The global admin's answer for a user group uuid that names nothing (no uuid in the text). */
	public static final String USER_GROUP_NOT_FOUND = "User group not found";

	/** The global admin's answer for a release uuid that names nothing (FDAW-344). */
	public static final String RELEASE_NOT_FOUND = "Release not found";

	private UnknownObjectRefusal() {}

	/**
	 * Returns the object when present. When absent: the authorization's own first check (a sealed or unlicensed
	 * system answers alike for any uuid), then BAD_REQUEST notFoundText for a global admin, who can list every
	 * organization and group anyway, and for everyone else the AccessDeniedException the authorization gives a caller
	 * who cannot administer an existing object ("Not authorized"); its message, logged only, names the operation.
	 */
	public static <T> T requireFound(Optional<T> found, UserData caller, AuthorizationService authz, CallType ct,
			String notFoundText, String operation, UUID id) throws RelizaException {
		if (found.isPresent()) return found.get();
		authz.validateSystemOperational(ct);
		if (caller.isGlobalAdmin()) throw new RelizaException(notFoundText);
		throw new AccessDeniedException(operation + ": " + id + " not found");
	}

	/**
	 * FDAW-344: the readable-release rule. Returns the release when it exists and the caller holds {@code function} at
	 * READ on it (scope RELEASE, the stored release as the only object). A missing release is refused like one the
	 * caller may not read: the system check first, then BAD_REQUEST {@link #RELEASE_NOT_FOUND} for a global admin and an
	 * AccessDeniedException ("Not authorized" on the wire, the text logged only) for everyone else. A release without an
	 * organization is refused the same way to everyone but a global admin, whom the authorization allows every release.
	 * No status or lifecycle filter: an archived or cancelled release is readable as Query.release reads it. The caller
	 * chooses the read (light or full) and passes its result.
	 */
	public static ReleaseData requireReadableRelease(Optional<ReleaseData> found, UserData caller,
			AuthorizationService authz, PermissionFunction function) throws RelizaException {
		ReleaseData rd = null == found ? null : found.orElse(null);
		if (null == rd || (null == rd.getOrg() && !caller.isGlobalAdmin())) {
			authz.validateSystemOperational(CallType.READ);
			if (caller.isGlobalAdmin()) throw new RelizaException(RELEASE_NOT_FOUND);
			throw new AccessDeniedException(RELEASE_NOT_FOUND);
		}
		authz.isUserAuthorizedForObjectGraphQL(caller, function, PermissionScope.RELEASE, rd.getUuid(),
				List.<RelizaObject>of(rd), CallType.READ);
		return rd;
	}
}
