/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.UserGroupPermissionDto;

/**
 * The permission-input refusals of task FDAW-296 (architecture-4 section 4.1): the exact message per rule, the first
 * refused element and rule win, and no message carries a value that was sent.
 */
class PermissionInputsTest {

	private final UUID org = UUID.randomUUID();
	private final UUID other = UUID.randomUUID();
	private final UUID another = UUID.randomUUID();
	private final UUID object = UUID.randomUUID();

	private static PermissionDto perm(PermissionScope scope, UUID object, PermissionType type) {
		return new PermissionDto(null, scope, object, type, null, null);
	}

	private static UserGroupPermissionDto group(PermissionScope scope, UUID objectId, PermissionType type) {
		return UserGroupPermissionDto.builder().scope(scope).objectId(objectId).type(type).build();
	}

	/** A list that may hold null elements, as the DTOs hold the GraphQL list. */
	@SafeVarargs
	private static <T> List<T> list(T... elements) {
		return new ArrayList<>(Arrays.asList(elements));
	}

	/** Refused with exactly that message, as a RelizaException that names none of the uuids at hand. */
	private void refused(String message, Executable call) {
		RelizaException e = assertThrows(RelizaException.class, call);
		assertEquals(message, e.getMessage());
		for (UUID u : List.of(org, other, another, object)) {
			assertFalse(e.getMessage().contains(u.toString()), "the message echoes a uuid: " + e.getMessage());
		}
	}

	// ---------- requireComplete ----------

	@Test
	void requireComplete_nullAndEmptyListPass() {
		assertDoesNotThrow(() -> PermissionInputs.requireComplete(null, org, "permissions"));
		assertDoesNotThrow(() -> PermissionInputs.requireComplete(List.of(), org, "permissions"));
	}

	@Test
	void requireComplete_aCompleteElementPassesWithFunctionsApprovalsAndOrgNull() {
		assertDoesNotThrow(() -> PermissionInputs.requireComplete(
				List.of(new PermissionDto(org, PermissionScope.COMPONENT, object, PermissionType.READ_ONLY, null, null)),
				org, "permissions"));
		assertDoesNotThrow(() -> PermissionInputs.requireComplete(
				List.of(perm(PermissionScope.COMPONENT, object, PermissionType.READ_ONLY)), org, "permissions"));
	}

	@Test
	void requireComplete_aNullElementIsRequired() {
		refused("permissions[1]: required", () -> PermissionInputs.requireComplete(
				list(perm(PermissionScope.COMPONENT, object, PermissionType.READ_ONLY), null), org, "permissions"));
	}

	@Test
	void requireComplete_eachMissingFieldIsNamed() {
		PermissionDto complete = perm(PermissionScope.COMPONENT, object, PermissionType.READ_ONLY);
		refused("permissions[1].scope: required", () -> PermissionInputs.requireComplete(
				list(complete, perm(null, object, PermissionType.READ_ONLY)), org, "permissions"));
		refused("permissions[1].type: required", () -> PermissionInputs.requireComplete(
				list(complete, perm(PermissionScope.COMPONENT, object, null)), org, "permissions"));
		refused("permissions[1].object: required", () -> PermissionInputs.requireComplete(
				list(complete, perm(PermissionScope.COMPONENT, null, PermissionType.READ_ONLY)), org, "permissions"));
	}

	@Test
	void requireComplete_scopeIsCheckedBeforeType() {
		refused("permissions[0].scope: required", () -> PermissionInputs.requireComplete(
				list(perm(null, object, null)), org, "permissions"));
	}

	@Test
	void requireComplete_organizationElementOnTheOrganizationAndOtherScopesPass() {
		assertDoesNotThrow(() -> PermissionInputs.requireComplete(
				List.of(perm(PermissionScope.ORGANIZATION, org, PermissionType.READ_ONLY)), org, "permissions"));
		assertDoesNotThrow(() -> PermissionInputs.requireComplete(
				List.of(perm(PermissionScope.COMPONENT, other, PermissionType.READ_ONLY)), org, "permissions"));
	}

	@Test
	void requireComplete_organizationElementOnAnotherObjectIsRefused() {
		refused("permissions[1].object: must be the organization", () -> PermissionInputs.requireComplete(
				list(perm(PermissionScope.PERSPECTIVE, object, PermissionType.READ_ONLY),
						perm(PermissionScope.ORGANIZATION, other, PermissionType.ADMIN)), org, "permissions"));
	}

	@Test
	void requireComplete_nullObjectRuleWinsOverTheOrganizationRule() {
		refused("permissions[0].object: required", () -> PermissionInputs.requireComplete(
				list(perm(PermissionScope.ORGANIZATION, null, PermissionType.ADMIN)), org, "permissions"));
	}

	@Test
	void requireComplete_firstRefusedElementWins() {
		refused("permissions[0].object: must be the organization", () -> PermissionInputs.requireComplete(
				list(perm(PermissionScope.ORGANIZATION, other, PermissionType.ADMIN), null), org, "permissions"));
	}

	// ---------- requireNoNullElement ----------

	@Test
	void requireNoNullElement_nullEmptyAndFullListsPass() {
		assertDoesNotThrow(() -> PermissionInputs.requireNoNullElement(null, "userGroup.permissions"));
		assertDoesNotThrow(() -> PermissionInputs.requireNoNullElement(List.of(), "userGroup.permissions"));
		assertDoesNotThrow(() -> PermissionInputs.requireNoNullElement(List.of("a", "b"), "userGroup.permissions"));
	}

	@Test
	void requireNoNullElement_namesTheFirstNull() {
		refused("userGroup.permissions[1]: required",
				() -> PermissionInputs.requireNoNullElement(list("x", null, null), "userGroup.permissions"));
	}

	@Test
	void requireNoNullElement_answersTheSameTextAsRequireComplete() {
		RelizaException plain = assertThrows(RelizaException.class,
				() -> PermissionInputs.requireNoNullElement(list((Object) null), "permissions"));
		RelizaException complete = assertThrows(RelizaException.class,
				() -> PermissionInputs.requireComplete(list((PermissionDto) null), org, "permissions"));
		assertEquals("permissions[0]: required", plain.getMessage());
		assertEquals(plain.getMessage(), complete.getMessage());
	}

	// ---------- requireCompleteGroup ----------

	@Test
	void requireCompleteGroup_nullEmptyAndValidListsPass() {
		assertDoesNotThrow(() -> PermissionInputs.requireCompleteGroup(null, org, "userGroup.permissions"));
		assertDoesNotThrow(() -> PermissionInputs.requireCompleteGroup(List.of(), org, "userGroup.permissions"));
		assertDoesNotThrow(() -> PermissionInputs.requireCompleteGroup(
				List.of(group(PermissionScope.ORGANIZATION, org, PermissionType.READ_ONLY),
						group(PermissionScope.PERSPECTIVE, other, PermissionType.READ_ONLY)),
				org, "userGroup.permissions"));
	}

	@Test
	void requireCompleteGroup_organizationElementOnAnotherObjectIsRefused() {
		refused("userGroup.permissions[1].objectId: must be the organization", () -> PermissionInputs.requireCompleteGroup(
				list(group(PermissionScope.PERSPECTIVE, object, PermissionType.READ_ONLY),
						group(PermissionScope.ORGANIZATION, other, PermissionType.ADMIN)),
				org, "userGroup.permissions"));
	}

	@Test
	void requireCompleteGroup_aNullElementIsRequiredWithRequireNoNullElementsText() {
		List<UserGroupPermissionDto> l = list(group(PermissionScope.PERSPECTIVE, object, PermissionType.READ_ONLY), null);
		refused("userGroup.permissions[1]: required",
				() -> PermissionInputs.requireCompleteGroup(l, org, "userGroup.permissions"));
		RelizaException plain = assertThrows(RelizaException.class,
				() -> PermissionInputs.requireNoNullElement(l, "userGroup.permissions"));
		assertEquals("userGroup.permissions[1]: required", plain.getMessage());
	}

	@Test
	void requireCompleteGroup_firstRefusedElementWins() {
		refused("userGroup.permissions[0].objectId: must be the organization", () -> PermissionInputs.requireCompleteGroup(
				list(group(PermissionScope.ORGANIZATION, other, PermissionType.ADMIN), null), org, "userGroup.permissions"));
	}

	// ---------- requireOrganizationObject (scalar) ----------

	@Test
	void requireOrganizationObject_passesTheOrganizationAndOtherScopes() {
		assertDoesNotThrow(() -> PermissionInputs.requireOrganizationObject(PermissionScope.ORGANIZATION, org, org,
				"grant.permissions[2].object"));
		assertDoesNotThrow(() -> PermissionInputs.requireOrganizationObject(PermissionScope.COMPONENT, other, org,
				"grant.permissions[2].object"));
		assertDoesNotThrow(() -> PermissionInputs.requireOrganizationObject(PermissionScope.BOARD, null, org,
				"grant.permissions[2].object"));
	}

	@Test
	void requireOrganizationObject_refusesAnotherOrNoObject() {
		refused("grant.permissions[2].object: must be the organization", () -> PermissionInputs.requireOrganizationObject(
				PermissionScope.ORGANIZATION, other, org, "grant.permissions[2].object"));
		refused("grant.permissions[2].object: must be the organization", () -> PermissionInputs.requireOrganizationObject(
				PermissionScope.ORGANIZATION, null, org, "grant.permissions[2].object"));
	}

	// ---------- requireOrganizationObject (group list) ----------

	@Test
	void requireOrganizationObjectList_nullEmptyAndNullElementsPass() {
		assertDoesNotThrow(() -> PermissionInputs.requireOrganizationObject((List<UserGroupPermissionDto>) null, org,
				"apiKeyGroup.permissions"));
		assertDoesNotThrow(() -> PermissionInputs.requireOrganizationObject(List.<UserGroupPermissionDto>of(), org,
				"apiKeyGroup.permissions"));
		assertDoesNotThrow(() -> PermissionInputs.requireOrganizationObject(
				list(null, group(PermissionScope.ORGANIZATION, org, PermissionType.READ_ONLY), null), org,
				"apiKeyGroup.permissions"));
	}

	@Test
	void requireOrganizationObjectList_theIndexCountsANullElement() {
		refused("apiKeyGroup.permissions[2].objectId: must be the organization",
				() -> PermissionInputs.requireOrganizationObject(list(null,
						group(PermissionScope.PERSPECTIVE, object, PermissionType.READ_ONLY),
						group(PermissionScope.ORGANIZATION, other, PermissionType.ADMIN)), org, "apiKeyGroup.permissions"));
	}

	@Test
	void requireOrganizationObjectList_firstRefusedElementWins() {
		refused("apiKeyGroup.permissions[0].objectId: must be the organization",
				() -> PermissionInputs.requireOrganizationObject(list(
						group(PermissionScope.ORGANIZATION, other, PermissionType.ADMIN),
						group(PermissionScope.ORGANIZATION, another, PermissionType.ADMIN)), org, "apiKeyGroup.permissions"));
	}
}
