/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.util.Optional;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.UserData;
import io.reliza.service.AuthorizationService;

/** FDAW-262: the one answer for an object uuid that names nothing, given before the authorization (FDAW-259 REQ-382). */
public final class UnknownObjectRefusal {

	/** The global admin's answer for an organization uuid that names nothing (no uuid in the text). */
	public static final String ORGANIZATION_NOT_FOUND = "Organization not found";

	/** The global admin's answer for a user group uuid that names nothing (no uuid in the text). */
	public static final String USER_GROUP_NOT_FOUND = "User group not found";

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
}
