/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.common;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.dto.UserGroupPermissionDto;

/**
 * Named refusals for permission-list inputs that a grant cannot be made from (task FDAW-296).
 *
 * <p>Every message is fixed vocabulary plus the element's index in the list as sent; it never contains a value the
 * caller sent. Each check throws {@link RelizaException}, which the GraphQL layer answers BAD_REQUEST with the message
 * only. Callers run these after their authorization and before anything reads the elements.
 */
public final class PermissionInputs {

	private PermissionInputs() {}

	/** Refuses an element of a [PermissionInput] list that a grant cannot be made from (task FDAW-296). */
	public static void requireComplete(List<PermissionDto> permissions, UUID org, String path) throws RelizaException {
		if (null == permissions) return;
		int i = 0;
		for (PermissionDto p : permissions) {
			// element by element: the first refused element wins, whichever rule refuses it
			if (null == p) throw requiredElement(path, i);
			String at = path + "[" + i + "]";
			if (null == p.scope()) throw new RelizaException(at + ".scope: required");
			if (null == p.type()) throw new RelizaException(at + ".type: required");
			if (null == p.object()) throw new RelizaException(at + ".object: required");
			requireOrganizationObject(p.scope(), p.object(), org, at + ".object");
			i++;
		}
	}

	/** Refuses a null element of a list input whose elements the schema leaves nullable (task FDAW-296). */
	public static void requireNoNullElement(Collection<?> elements, String path) throws RelizaException {
		if (null == elements) return;
		int i = 0;
		for (Object e : elements) {
			if (null == e) throw requiredElement(path, i);
			i++;
		}
	}

	/** Refuses an element of a [UserGroupPermissionInput] list that a group grant cannot be made from (task FDAW-296). */
	public static void requireCompleteGroup(Collection<UserGroupPermissionDto> permissions, UUID org, String path) throws RelizaException {
		if (null == permissions) return;
		int i = 0;
		for (UserGroupPermissionDto p : permissions) {
			if (null == p) throw requiredElement(path, i);
			requireOrganizationObject(p.getScope(), p.getObjectId(), org, path + "[" + i + "].objectId");
			i++;
		}
	}

	/** Refuses an ORGANIZATION grant whose object is not the organization, naming it by fieldPath (task FDAW-296). */
	public static void requireOrganizationObject(PermissionScope scope, UUID object, UUID org, String fieldPath) throws RelizaException {
		if (scope == PermissionScope.ORGANIZATION && (null == object || !object.equals(org))) {
			throw new RelizaException(fieldPath + ": must be the organization");
		}
	}

	/** The same rule over a [UserGroupPermissionInput] list; a null element is left to the caller (task FDAW-296). */
	public static void requireOrganizationObject(Collection<UserGroupPermissionDto> permissions, UUID org, String path) throws RelizaException {
		if (null == permissions) return;
		int i = 0;
		for (UserGroupPermissionDto p : permissions) {
			if (null != p) requireOrganizationObject(p.getScope(), p.getObjectId(), org, path + "[" + i + "].objectId");
			i++;
		}
	}

	private static RelizaException requiredElement(String path, int i) {
		return new RelizaException(path + "[" + i + "]: required");
	}
}
