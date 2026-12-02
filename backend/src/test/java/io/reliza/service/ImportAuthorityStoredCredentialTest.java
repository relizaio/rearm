/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * SAFE-3 REQ-317 (design 4.5 g6): {@link ImportAuthorityService#checkStoredCredential} answers what a stored
 * credential holds at a target now, per recorded kind, as the import authority report's Judge did before the
 * decision moved. Each case has a control that differs in the one thing the case is about. It answers what the
 * credential holds, not whether it can still act: a secretless FREEFORM key with the grant reads YES here.
 */
class ImportAuthorityStoredCredentialTest extends ImportAuthorityTestBase {

	private ImportAuthorityCheck check(ImportPrincipal kind, UUID credential, World w, ImportTarget target) {
		return importAuthorityService.checkStoredCredential(new ImportCredential(kind, credential), w.org().getUuid(),
				target);
	}

	private static ImportTarget onA(World w) {
		return new ImportTarget(AnalysisScope.COMPONENT, w.a().getUuid());
	}

	private static ImportTarget onB(World w) {
		return new ImportTarget(AnalysisScope.COMPONENT, w.b().getUuid());
	}

	@Test
	void aUserIsJudgedOnTheirCurrentGrantsAtTheTarget() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, FAW);
		assertEquals(ImportAuthorityCheck.YES, check(ImportPrincipal.USER, u.getUuid(), w, onA(w)));
		assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.USER, u.getUuid(), w, onB(w)),
				"the same user where the grant does not reach");
		assertEquals(ImportAuthorityCheck.UNKNOWN, check(ImportPrincipal.USER, UUID.randomUUID(), w, onA(w)),
				"a user who is not there");
		assertEquals(ImportAuthorityCheck.UNKNOWN, check(ImportPrincipal.USER, null, w, onA(w)), "no user recorded");
	}

	@Test
	void aUserWithoutFindingAnalysisWriteAnswersNo() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, NO_FAW);
		assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.USER, u.getUuid(), w, onA(w)));
		userService.setUserPermission(u.getUuid(), w.org().getUuid(), PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, FAW, null, WU);
		assertEquals(ImportAuthorityCheck.YES, check(ImportPrincipal.USER, u.getUuid(), w, onA(w)),
				"control: the grant now carries the function");
	}

	@Test
	void aUserKeyIsItsCeilingIntersectedWithItsOwner() throws Exception {
		World w = world();
		UserData owner = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, NO_FAW);
		ApiKey key = userKey(w.org(), owner, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, FAW));
		assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.USER_KEY, key.getUuid(), w, onA(w)),
				"the owner lacks the function");
		userService.setUserPermission(owner.getUuid(), w.org().getUuid(), PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, FAW, null, WU);
		assertEquals(ImportAuthorityCheck.YES, check(ImportPrincipal.USER_KEY, key.getUuid(), w, onA(w)));
		assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.USER_KEY, key.getUuid(), w, onB(w)));
		assertEquals(ImportAuthorityCheck.UNKNOWN, check(ImportPrincipal.USER_KEY, UUID.randomUUID(), w, onA(w)),
				"a missing key");
		assertEquals(ImportAuthorityCheck.UNKNOWN, check(ImportPrincipal.USER_KEY, null, w, onA(w)));
	}

	@Test
	void aFreeFormKeyIsJudgedOnItsGrantsWhateverItsSecrets() throws Exception {
		World w = world();
		ApiKey key = freeform(w.org(), null, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, FAW));
		// created without a secret, a holder or a trust rule: it holds the grant, though it could not call
		assertEquals(ImportAuthorityCheck.YES, check(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w, onA(w)));
		assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w, onB(w)));
		assertEquals(ImportAuthorityCheck.UNKNOWN, check(ImportPrincipal.FREEFORM_KEY, UUID.randomUUID(), w, onA(w)),
				"a missing key");
		assertEquals(ImportAuthorityCheck.NO, importAuthorityService.checkStoredCredential(
				new ImportCredential(ImportPrincipal.FREEFORM_KEY, key.getUuid()), world().org().getUuid(), onA(w)),
				"a key of another organization holds nothing there");
	}

	@Test
	void legacyKeysAnswerNoAndUnjudgedKindsUnknown() throws Exception {
		World w = world();
		ApiKey comp = componentKey(w.org(), w.a());
		ApiKey orgRw = orgRwKey(w.org());
		assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.COMPONENT_KEY, comp.getUuid(), w, onA(w)));
		assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.ORGANIZATION_RW_KEY, orgRw.getUuid(), w, onA(w)));
		assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.COMPONENT_KEY, null, w, onA(w)),
				"a legacy kind answers NO without a read");
		ApiKey full = freeform(w.org(), PermissionType.ADMIN);
		for (ImportPrincipal kind : new ImportPrincipal[] { ImportPrincipal.FEDERATED_KEY, ImportPrincipal.OTHER_KEY,
				ImportPrincipal.NONE }) {
			assertEquals(ImportAuthorityCheck.UNKNOWN, check(kind, full.getUuid(), w, onA(w)),
					kind + " is not judged, even on a key that holds everything");
		}
		assertEquals(ImportAuthorityCheck.UNKNOWN, check(null, full.getUuid(), w, onA(w)));
		assertEquals(ImportAuthorityCheck.UNKNOWN, importAuthorityService.checkStoredCredential(null,
				w.org().getUuid(), onA(w)), "no credential recorded");
		assertEquals(ImportAuthorityCheck.UNKNOWN, importAuthorityService.checkStoredCredential(ImportCredential.NONE,
				w.org().getUuid(), onA(w)));
	}

	@Test
	void anUnresolvableTargetHoldsNothing() throws Exception {
		World w = world();
		UserData admin = orgAdmin(w.org());
		ApiKey key = freeform(w.org(), PermissionType.ADMIN);
		ImportTarget group = new ImportTarget(AnalysisScope.RESOURCE_GROUP, UUID.randomUUID());
		ImportTarget foreign = new ImportTarget(AnalysisScope.COMPONENT, world().a().getUuid());
		for (ImportTarget t : new ImportTarget[] { group, foreign, null }) {
			assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.USER, admin.getUuid(), w, t));
			assertEquals(ImportAuthorityCheck.NO, check(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w, t));
		}
		assertEquals(ImportAuthorityCheck.YES, check(ImportPrincipal.USER, admin.getUuid(), w, onA(w)), "control");
		assertEquals(ImportAuthorityCheck.YES, check(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w, onA(w)), "control");
	}
}
