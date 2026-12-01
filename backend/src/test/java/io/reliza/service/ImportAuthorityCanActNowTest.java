/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.FederatedGrant;
import io.reliza.model.FederatedGrant.GrantType;
import io.reliza.model.FederatedIdentity;
import io.reliza.model.FederatedMatcher;
import io.reliza.model.FederatedTrustRule;
import io.reliza.model.FederatedTrustRule.Provider;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.Organization;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.repositories.SystemInfoRepository;

/**
 * SAFE-3 REQ-322 (design 3.13, 4.5 g7): {@link ImportAuthorityService#checkStoredCredentialCanActNow} answers NO
 * when the recorded credential cannot act in the org now, and otherwise what
 * {@link ImportAuthorityService#checkStoredCredential} answers. One test per row of 3.13; each changes one
 * condition against a control, and where the act test is the only thing that changes, the control shows that
 * {@code checkStoredCredential} alone still answers YES.
 */
class ImportAuthorityCanActNowTest extends ImportAuthorityTestBase {

	@Autowired private CliSessionService cliSessionService;
	@Autowired private SystemInfoRepository systemInfoRepository;
	@Autowired private PlatformTransactionManager transactionManager;

	private static ImportTarget onA(World w) {
		return new ImportTarget(AnalysisScope.COMPONENT, w.a().getUuid());
	}

	private ImportAuthorityCheck now(ImportPrincipal kind, UUID credential, World w) {
		return importAuthorityService.checkStoredCredentialCanActNow(new ImportCredential(kind, credential),
				w.org().getUuid(), onA(w));
	}

	private ImportAuthorityCheck holds(ImportPrincipal kind, UUID credential, World w) {
		return importAuthorityService.checkStoredCredential(new ImportCredential(kind, credential), w.org().getUuid(),
				onA(w));
	}

	private UserData fawOnA(Organization org, World w) throws Exception {
		return member(org, PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, FAW);
	}

	private void makeGlobalAdmin(UserData u) {
		new TransactionTemplate(transactionManager)
				.executeWithoutResult(s -> systemInfoRepository.makeUserGlobalAdmin(u.getUuid()));
	}

	private ApiKey fawKey(World w) throws Exception {
		return freeform(w.org(), null, grant(PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, FAW));
	}

	private FederatedTrustRule ruleBoundTo(World w, ApiKey key) throws Exception {
		FederatedMatcher m = new FederatedMatcher();
		m.setOwner("safe3");
		FederatedGrant g = new FederatedGrant();
		g.setType(GrantType.KEY);
		g.setKeyUuid(key.getUuid());
		return federatedTrustRuleService.create(w.org().getUuid(), "safe3-rule-" + UUID.randomUUID(), null, null, m, g,
				null, WU);
	}

	// ---- USER (a person) ----

	@Test
	void aDeactivatedUserCannotActThoughTheyKeepTheirGrants() throws Exception {
		World w = world();
		UserData u = fawOnA(w.org(), w);
		assertEquals(ImportAuthorityCheck.YES, now(ImportPrincipal.USER, u.getUuid(), w), "ACTIVE member with FAW");

		userService.softDeleteUser(u.getUuid(), WU);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.USER, u.getUuid(), w), "deactivated");
		assertEquals(ImportAuthorityCheck.YES, holds(ImportPrincipal.USER, u.getUuid(), w),
				"control: the grants alone still answer YES");
	}

	@Test
	void aUserRemovedFromTheOrganizationCannotAct() throws Exception {
		World w = world();
		UserData u = fawOnA(w.org(), w);
		UserData stays = fawOnA(w.org(), w);
		userService.removeUserFromOrg(w.org().getUuid(), u.getUuid(), WU);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.USER, u.getUuid(), w), "removed from the org");
		assertEquals(ImportAuthorityCheck.YES, now(ImportPrincipal.USER, stays.getUuid(), w), "control: still a member");
	}

	@Test
	void admissionNeedsMembershipOfTheOrganizationAskedAbout() throws Exception {
		World w = world();
		World other = world();
		UserData u = fawOnA(w.org(), w);
		assertTrue(cliSessionService.admittedMember(u.getUuid(), w.org().getUuid()).isPresent());
		assertFalse(cliSessionService.admittedMember(u.getUuid(), other.org().getUuid()).isPresent(),
				"not a member of the other org");
		assertFalse(cliSessionService.admittedMember(UUID.randomUUID(), w.org().getUuid()).isPresent(), "no such user");
		assertFalse(cliSessionService.admittedMember(null, w.org().getUuid()).isPresent());
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.USER, UUID.randomUUID(), w),
				"a user who is gone cannot act (checkStoredCredential alone would say UNKNOWN)");
		assertEquals(ImportAuthorityCheck.UNKNOWN, holds(ImportPrincipal.USER, UUID.randomUUID(), w));
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.USER, null, w));
	}

	@Test
	void aGlobalAdminWhoIsNotAMemberActsUntilDeactivated() throws Exception {
		World w = world();
		World elsewhere = world();
		UserData ga = member(elsewhere.org(), PermissionScope.ORGANIZATION, elsewhere.org().getUuid(),
				PermissionType.READ_ONLY, NO_FAW);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.USER, ga.getUuid(), w),
				"control: before the global admin flag, a non-member");
		makeGlobalAdmin(ga);
		assertEquals(ImportAuthorityCheck.YES, now(ImportPrincipal.USER, ga.getUuid(), w), "global admin, not a member");

		userService.softDeleteUser(ga.getUuid(), WU);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.USER, ga.getUuid(), w), "global admin, INACTIVE");
		assertEquals(ImportAuthorityCheck.YES, holds(ImportPrincipal.USER, ga.getUuid(), w),
				"control: what a global admin holds ignores the status");
	}

	// ---- USER_KEY ----

	@Test
	void aUserKeyActsWhileItsOwnerCouldSignIn() throws Exception {
		World w = world();
		UserData owner = fawOnA(w.org(), w);
		ApiKey key = userKey(w.org(), owner, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, FAW));
		assertEquals(ImportAuthorityCheck.YES, now(ImportPrincipal.USER_KEY, key.getUuid(), w), "ACTIVE owner");

		userService.softDeleteUser(owner.getUuid(), WU);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.USER_KEY, key.getUuid(), w), "owner INACTIVE");
		assertEquals(ImportAuthorityCheck.NO, holds(ImportPrincipal.USER_KEY, key.getUuid(), w),
				"no test of its own: storedKeyAuthorizes already needs a backer");
	}

	// ---- FREEFORM_KEY ----

	@Test
	void aFreeFormKeyActsThroughAUsableSecretOnly() throws Exception {
		World w = world();
		ApiKey key = fawKey(w);
		apiKeyService.addApiKeySecret(key.getUuid(), null, WU);
		assertEquals(ImportAuthorityCheck.YES, now(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w), "a usable secret");

		apiKeyService.deleteApiKeySecret(key.getUuid(), 1, WU);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w),
				"every secret deleted, no holder, no rule");
		assertEquals(ImportAuthorityCheck.YES, holds(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w),
				"control: it still holds its grants");
	}

	@Test
	void aSecretlessFreeFormKeyActsThroughAnAdmittedHolder() throws Exception {
		World w = world();
		ApiKey key = fawKey(w);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w), "control: no holder");
		UserData holder = member(w.org(), PermissionScope.ORGANIZATION, w.org().getUuid(), PermissionType.READ_ONLY,
				NO_FAW);
		apiKeyService.setApiKeyHolder(key.getUuid(), holder.getUuid(), WU);
		assertEquals(ImportAuthorityCheck.YES, now(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w),
				"an ACTIVE member holds it");

		userService.softDeleteUser(holder.getUuid(), WU);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w),
				"its holder deactivated");
	}

	@Test
	void aSecretlessFreeFormKeyActsThroughABoundUsableTrustRule() throws Exception {
		World w = world();
		ApiKey key = fawKey(w);
		FederatedTrustRule rule = ruleBoundTo(w, key);
		assertEquals(ImportAuthorityCheck.YES, now(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w),
				"a usable rule bound to it, no holder");

		federatedTrustRuleService.setStatus(rule.getUuid(), FederatedTrustRule.Status.DISABLED, WU);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w), "rule disabled");
	}

	@Test
	void aFreeFormKeyThatCanActButLostTheGrantAnswersNo() throws Exception {
		World w = world();
		ApiKey key = fawKey(w);
		apiKeyService.addApiKeySecret(key.getUuid(), null, WU);
		assertEquals(ImportAuthorityCheck.YES, now(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w), "control");
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(grant(PermissionScope.COMPONENT,
				w.a().getUuid(), PermissionType.READ_WRITE, NO_FAW)), WU);
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.FREEFORM_KEY, key.getUuid(), w),
				"REQ-317's answer passed through");
	}

	@Test
	void aMissingFreeFormKeyStaysUnknown() throws Exception {
		World w = world();
		assertEquals(ImportAuthorityCheck.UNKNOWN, now(ImportPrincipal.FREEFORM_KEY, UUID.randomUUID(), w));
		assertEquals(ImportAuthorityCheck.UNKNOWN, now(ImportPrincipal.FREEFORM_KEY, null, w));
	}

	// ---- kinds the act test does not judge ----

	@Test
	void unjudgedKindsAnswerWhatCheckStoredCredentialAnswers() throws Exception {
		World w = world();
		FederatedIdentity fi = new FederatedIdentity();
		fi.setProvider(Provider.GITHUB_ACTIONS);
		fi.setIssuer("https://token.actions.githubusercontent.com");
		fi.setOwner("safe3");
		fi.setRepository("safe3/repo-" + UUID.randomUUID());
		ApiKey identity = apiKeyService.ensureFederatedIdentity(w.org().getUuid(), fi, WU);
		assertEquals(ImportAuthorityCheck.UNKNOWN, now(ImportPrincipal.FEDERATED_KEY, identity.getUuid(), w));
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.COMPONENT_KEY, componentKey(w.org(), w.a()).getUuid(), w));
		assertEquals(ImportAuthorityCheck.NO, now(ImportPrincipal.ORGANIZATION_RW_KEY, orgRwKey(w.org()).getUuid(), w));
		assertEquals(ImportAuthorityCheck.UNKNOWN, now(ImportPrincipal.OTHER_KEY, UUID.randomUUID(), w));
		assertEquals(ImportAuthorityCheck.UNKNOWN, now(ImportPrincipal.NONE, null, w));
		assertEquals(ImportAuthorityCheck.UNKNOWN, importAuthorityService.checkStoredCredentialCanActNow(
				ImportCredential.NONE, w.org().getUuid(), onA(w)));
		assertEquals(ImportAuthorityCheck.UNKNOWN, importAuthorityService.checkStoredCredentialCanActNow(null,
				w.org().getUuid(), onA(w)), "nothing recorded");
		assertEquals(ImportAuthorityCheck.UNKNOWN, now(null, UUID.randomUUID(), w));
	}
}
