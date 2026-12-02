/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.UserStatus;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKeyData;
import io.reliza.model.ApiKeyData.ApiKeyStatus;
import io.reliza.model.ApiKeyData.ApiKeySecret;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * SAFE-3 4.2 i6 to i9 and 4.4 k1 to k3 (threats 1 to 3): the recheck auto-accepts only when the
 * authority recorded at upload is YES and the recorded credential can still act and holds Finding
 * Analysis write at the row's target now (REQ-307, REQ-308, REQ-322). Every principal is real; each
 * case whose stage comes from a change between upload and recheck has a control that differs in that
 * change only.
 */
class SafetyContextRecheckAuthorityIntegrationTest extends SafetyContextRecheckTestBase {

	/** i6, k1 (REQ-307, O8): a FREEFORM key without FAW uploads SELF while pending: staged, never accepted. */
	@Test
	void i6_k1_noWritePermissionStaysStaged() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		ApiKey key = usableFreeformKey(w, componentGrant(w, PermissionFunction.RESOURCE));
		upload(w, principal("key without FAW", w, key), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		assertWaiting(row);
		assertEquals(ImportPrincipal.FREEFORM_KEY, row.getUploadCredentialKind());
		assertEquals(key.getUuid(), row.getUploadCredential());
		assertEquals(ImportAuthorityCheck.NO, row.getUploadFawAtTarget(), "SBOM_PENDING hid the authority rule");

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		assertStagedForAuthorityByRecheck(row, "no FAW at upload");
		assertEquals(LevelChange.NEW, reread(row).getLevelChange(), "levelChange is still computed");
	}

	/** i7, k3 (REQ-307, O9): a key holding FAW at upload loses the grant before the recheck. Control: kept. */
	@Test
	void i7_k3_grantRevokedBetweenUploadAndRecheckStages() throws Exception {
		World revoked = pendingWorld(newOrg(), PUMP);
		ApiKey key = usableFreeformKey(revoked, componentFaw(revoked));
		upload(revoked, principal("revoked key", revoked, key), doc(pumpAt("class-c")));
		World kept = pendingWorld(newOrg(), PUMP);
		ApiKey keptKey = usableFreeformKey(kept, componentFaw(kept));
		upload(kept, principal("kept key", kept, keptKey), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(revoked, PUMP);
		assertEquals(ImportAuthorityCheck.YES, row.getUploadFawAtTarget());

		grant(key, componentGrant(revoked, PermissionFunction.RESOURCE));
		settle(revoked, PUMP);
		settle(kept, PUMP);
		recheck.afterReconcile(revoked.release());
		recheck.afterReconcile(kept.release());

		assertStagedForAuthorityByRecheck(row, "grant revoked");
		assertAcceptedByRecheck(rowOf(kept, PUMP), AcceptedVia.AUTO_SELF, componentOf(kept, PUMP));
	}

	/**
	 * i7 (a), k3 (REQ-322, O9): a person holding FAW at the component uploads, then is deactivated
	 * (status INACTIVE, every grant kept). Control: a second organization's identical setup without the
	 * deactivation accepts, so the stage comes from the status.
	 */
	@Test
	void i7a_userDeactivatedBetweenUploadAndRecheckStages() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		UserData u = componentFawUser(w);
		upload(w, principal("component FAW user", w, u), doc(pumpAt("class-c")));
		World control = pendingWorld(newOrg(), PUMP);
		UserData cu = componentFawUser(control);
		upload(control, principal("control user", control, cu), doc(pumpAt("class-c")));

		SafetyContextProposalData row = rowOf(w, PUMP);
		assertEquals(ImportPrincipal.USER, row.getUploadCredentialKind());
		assertEquals(u.getUuid(), row.getUploadCredential());
		assertEquals(ImportAuthorityCheck.YES, row.getUploadFawAtTarget());

		Set<UserPermission> grantsBefore = userService.getUserData(u.getUuid()).orElseThrow().getOrgPermissions(w.org());
		userService.softDeleteUser(u.getUuid(), WU);
		UserData after = userService.getUserData(u.getUuid()).orElseThrow();
		assertEquals(UserStatus.INACTIVE, after.getStatus());
		assertEquals(grantsBefore, after.getOrgPermissions(w.org()), "only the status differs");

		settle(w, PUMP);
		settle(control, PUMP);
		recheck.afterReconcile(w.release());
		recheck.afterReconcile(control.release());

		assertStagedForAuthorityByRecheck(row, "user deactivated");
		assertAcceptedByRecheck(rowOf(control, PUMP), AcceptedVia.AUTO_SELF, componentOf(control, PUMP));
	}

	/**
	 * i7 (b), k3 (REQ-322, O9): a FREEFORM key with FAW at the component, no holder and no bound trust
	 * rule, uploads; then every secret is deleted (the key stays ACTIVE with its grants): it can no
	 * longer authenticate, so the recheck stages.
	 */
	@Test
	void i7b_keyThatCannotAuthenticateStages() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		ApiKey key = usableFreeformKey(w, componentFaw(w));
		upload(w, principal("FAW key", w, key), doc(pumpAt("class-c")));
		deleteEverySecret(key);

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		assertStagedForAuthorityByRecheck(rowOf(w, PUMP), "no usable secret, no holder, no rule");
	}

	/**
	 * i7 (c) (REQ-322): as (b), but the key has a holder who is an ACTIVE member of the organization: the
	 * key can still act through its holder's CLI login (TPF-174 way (c)), so the recheck accepts.
	 */
	@Test
	void i7c_keyHeldByAnAdmittedMemberStillAccepts() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		ApiKey key = usableFreeformKey(w, componentFaw(w));
		UserData holder = user(w.org(), PermissionScope.ORGANIZATION, w.org(), PermissionType.READ_ONLY);
		apiKeyService.setApiKeyHolder(key.getUuid(), holder.getUuid(), WU);
		upload(w, principal("held FAW key", w, key), doc(pumpAt("class-c")));
		deleteEverySecret(key);

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		assertAcceptedByRecheck(rowOf(w, PUMP), AcceptedVia.AUTO_SELF, componentOf(w, PUMP));
	}

	/**
	 * i8, k2 (REQ-308, threat 3): a USER key whose ceiling lacks FAW, owned by a person with org-wide
	 * FAW, is judged as the key at upload and at recheck.
	 */
	@Test
	void i8_k2_userKeyIsJudgedAsTheKeyNotItsOwner() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		UserData owner = orgFawUser(w.org());
		ApiKey key = userKey(w, owner, componentGrant(w, PermissionFunction.RESOURCE));
		apiKeyService.addApiKeySecret(key.getUuid(), null, WU);
		upload(w, principal("USER key", w, key), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		assertEquals(ImportPrincipal.USER_KEY, row.getUploadCredentialKind());
		assertEquals(key.getUuid(), row.getUploadCredential(), "the key's own uuid");
		assertNotEquals(owner.getUuid(), row.getUploadCredential(), "never the owner's");
		assertEquals(ImportAuthorityCheck.NO, row.getUploadFawAtTarget());

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		assertStagedForAuthorityByRecheck(row, "USER key without FAW");
	}

	/** i9 (O10): a waiting row without REQ-308's fields (written before SAFE-3) stages. */
	@Test
	void i9_legacyRowWithoutRecordedAuthorityStages() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		SafetyContextProposalData legacy = reread(rowOf(w, PUMP));
		legacy.setUploadCredentialKind(null);
		legacy.setUploadCredential(null);
		legacy.setUploadFawAtTarget(null);
		safetyContextService.saveProposal(legacy, WU);
		SafetyContextProposalData stored = reread(legacy);
		assertNull(stored.getUploadCredentialKind());
		assertNull(stored.getUploadFawAtTarget());

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		assertStagedForAuthorityByRecheck(stored, "no recorded authority");
	}

	/** Deletes every secret slot of the key; asserts the key is still ACTIVE with the same grants. */
	private void deleteEverySecret(ApiKey key) throws Exception {
		ApiKey before = apiKeyService.getApiKey(key.getUuid()).orElseThrow();
		Object grantsBefore = before.getRecordData().get("permissions");
		List<ApiKeySecret> secrets = ApiKeyData.dataFromRecord(before).effectiveSecrets(before.getApiKey());
		assertFalse(secrets.isEmpty(), "the key had a usable secret at upload");
		for (ApiKeySecret s : secrets) apiKeyService.deleteApiKeySecret(key.getUuid(), s.getSlot(), WU);
		ApiKey after = apiKeyService.getApiKey(key.getUuid()).orElseThrow();
		ApiKeyData akd = ApiKeyData.dataFromRecord(after);
		assertTrue(akd.effectiveSecrets(after.getApiKey()).isEmpty(), "no secret left");
		assertEquals(ApiKeyStatus.ACTIVE, akd.getStatus(), "the key is still ACTIVE");
		assertEquals(grantsBefore, after.getRecordData().get("permissions"), "its grants are kept");
	}
}
