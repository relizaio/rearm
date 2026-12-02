/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.FederatedContext;
import io.reliza.common.CommonVariables.UserGroupStatus;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKeyGroupData;
import io.reliza.model.Component;
import io.reliza.model.FederatedIdentity;
import io.reliza.model.FederatedTrustRule.Provider;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.Organization;
import io.reliza.model.UserData;
import io.reliza.model.UserGroupData;
import io.reliza.model.UserPermission;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.CreateApiKeyGroupDto;
import io.reliza.model.dto.CreateUserGroupDto;
import io.reliza.model.dto.UpdateApiKeyGroupDto;
import io.reliza.model.dto.UpdateUserGroupDto;
import io.reliza.model.dto.UserGroupPermissionDto;

/**
 * SAFE-1 design 4.2 item 7: {@link ImportAuthorityService}, one case per principal of REQ-100, each
 * asked FINDING_ANALYSIS_WRITE at RELEASE r1 (of component A), the BRANCH of A, COMPONENT A,
 * COMPONENT B and the ORG, with the REQ-101 mapping (BRANCH and ORG on the organization).
 * Authority cases use component- and release-scope holders, not only organization ones.
 */
class ImportAuthorityServiceTest extends ImportAuthorityTestBase {

	@Autowired private UserGroupService userGroupService;
	@Autowired private ApiKeyGroupService apiKeyGroupService;

	/** The answers at r1, the branch of A, A, B and the org, in that order. */
	private static void assertAt(ImportAuthority a, World w, boolean r1, boolean branch, boolean compA, boolean compB,
			boolean org) {
		String who = a.describe();
		assertEquals(r1, a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.RELEASE, w.r1())), who + " RELEASE r1");
		assertEquals(branch, a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.BRANCH, w.branchA())),
				who + " BRANCH of A");
		assertEquals(compA, a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.COMPONENT, w.a().getUuid())),
				who + " COMPONENT A");
		assertEquals(compB, a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.COMPONENT, w.b().getUuid())),
				who + " COMPONENT B");
		assertEquals(org, a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.ORG, w.org().getUuid())),
				who + " ORG");
	}

	private static void assertNowhere(ImportAuthority a, World w) {
		assertAt(a, w, false, false, false, false, false);
	}

	// case 1
	@Test
	void anOrganizationWriterWithFindingAnalysisWriteHoldsItEverywhere() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.ORGANIZATION, w.org().getUuid(), PermissionType.READ_WRITE, FAW);
		assertAt(forUser(w, u), w, true, true, true, true, true);
	}

	// case 2
	@Test
	void aComponentGrantWithFindingAnalysisWriteHoldsItOnTheComponentAndItsRelease() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, FAW);
		assertAt(forUser(w, u), w, true, false, true, false, false);
	}

	// case 3
	@Test
	void aReleaseGrantWithFindingAnalysisWriteHoldsItOnTheReleaseOnly() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.RELEASE, w.r1(), PermissionType.READ_WRITE, FAW);
		assertAt(forUser(w, u), w, true, false, false, false, false);
	}

	// case 4
	@Test
	void aComponentWriterWithoutFindingAnalysisWriteHoldsItNowhere() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, NO_FAW);
		assertNowhere(forUser(w, u), w);
	}

	// case 5
	@Test
	void findingAnalysisWriteThroughAUserGroupOnlyCounts() throws Exception {
		World w = world();
		UUID org = w.org().getUuid();
		UserData plain = member(w.org(), PermissionScope.ORGANIZATION, org, PermissionType.READ_ONLY, NO_FAW);
		assertNowhere(forUser(w, plain), w);
		UserGroupData group = userGroupService.createUserGroup(CreateUserGroupDto.builder()
				.name("safe1-group-" + UUID.randomUUID()).org(org).build(), WU);
		userGroupService.updateUserGroupComprehensive(UpdateUserGroupDto.builder().groupId(group.getUuid())
				.manualUsers(Set.of(plain.getUuid())).status(UserGroupStatus.ACTIVE)
				.permissions(List.of(UserGroupPermissionDto.builder().scope(PermissionScope.COMPONENT)
						.objectId(w.a().getUuid()).type(PermissionType.READ_WRITE)
						.functions(List.copyOf(FAW)).build()))
				.build(), WU);
		assertAt(forUser(w, reload(plain)), w, true, false, true, false, false);
	}

	// case 6
	@Test
	void aUserKeyWithoutFindingAnalysisWriteInItsCeilingHoldsItNowhereEvenForAnOrgAdminOwner() throws Exception {
		World w = world();
		UserData owner = orgAdmin(w.org());
		ApiKey key = userKey(w.org(), owner, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, NO_FAW));
		assertNowhere(forKey(w, key), w);
	}

	// case 7
	@Test
	void aUserKeyHoldsFindingAnalysisWriteOnlyWhereCeilingAndOwnerBothDo() throws Exception {
		World w = world();
		UserData owner = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, NO_FAW);
		ApiKey key = userKey(w.org(), owner, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, FAW));
		assertNowhere(forKey(w, key), w);

		userService.setUserPermission(owner.getUuid(), w.org().getUuid(), PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, FAW, null, WU);
		assertAt(forKey(w, key), w, true, false, true, false, false);
	}

	// case 8
	@Test
	void aFreeFormKeyHoldsFindingAnalysisWriteFromItsGrantsAndItsActiveGroups() throws Exception {
		World w = world();
		ApiKey own = freeform(w.org(), null, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, FAW));
		assertAt(forKey(w, own), w, true, false, true, false, false);

		ApiKey grouped = freeform(w.org(), null);
		assertNowhere(forKey(w, grouped), w);
		ApiKeyGroupData group = apiKeyGroupService.createApiKeyGroup(CreateApiKeyGroupDto.builder()
				.name("safe1-akg-" + UUID.randomUUID()).org(w.org().getUuid()).build(), WU);
		apiKeyGroupService.updateApiKeyGroup(UpdateApiKeyGroupDto.builder().groupId(group.getUuid())
				.apiKeys(Set.of(grouped.getUuid()))
				.permissions(List.of(UserGroupPermissionDto.builder().scope(PermissionScope.COMPONENT)
						.objectId(w.a().getUuid()).type(PermissionType.READ_WRITE)
						.functions(List.copyOf(FAW)).build()))
				.build(), WU);
		assertAt(forKey(w, grouped), w, true, false, true, false, false);
	}

	// case 9 (REQ-109)
	@Test
	void legacyComponentAndOrganizationReadWriteKeysHoldItNowhere() throws Exception {
		World w = world();
		assertNowhere(forKey(w, componentKey(w.org(), w.a())), w);
		assertNowhere(forKey(w, orgRwKey(w.org())), w);
	}

	// case 10 (REQ-100: the actor is not read)
	@Test
	void aCliSessionIsJudgedOnItsBoundKeyNotOnItsActor() throws Exception {
		World w = world();
		UserData admin = orgAdmin(w.org());
		ApiKey key = freeform(w.org(), PermissionType.READ_WRITE);
		AuthHeaderParse session = AuthHeaderParse.fromVerifiedSession(key, admin.getUuid(), IP);
		assertNowhere(importAuthorityService.forKey(session, w.org().getUuid()), w);
		// the actor alone would hold it everywhere
		assertAt(forUser(w, admin), w, true, true, true, true, true);
	}

	// case 11
	@Test
	void aFederatedPrincipalFollowsItsTrustRules() throws Exception {
		World w = world();
		UUID org = w.org().getUuid();
		FederatedIdentity fi = new FederatedIdentity();
		fi.setProvider(Provider.GITHUB_ACTIONS);
		fi.setIssuer("https://token.actions.githubusercontent.com");
		fi.setOwner("safe1");
		fi.setRepository("safe1/repo-" + UUID.randomUUID());
		ApiKey identity = apiKeyService.ensureFederatedIdentity(org, fi, WU);
		FederatedContext ctx = new FederatedContext(List.of(UUID.randomUUID()), "GITHUB_ACTIONS", fi.getIssuer(),
				"safe1", fi.getRepository(), null, null, null, null, null, null, null, null);
		doReturn(Set.of(UserPermission.permissionFactory(org, PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, List.copyOf(FAW), null)))
				.when(federatedTrustRuleService).permissionsFor(eq(org), any());

		ImportAuthority federated = importAuthorityService.forKey(
				AuthHeaderParse.fromVerifiedFederation(identity, ctx, IP), org);
		assertAt(federated, w, true, false, true, false, false);
		assertEquals(new ImportCredential(ImportPrincipal.FEDERATED_KEY, identity.getUuid()), federated.credential());
		// the identity row without its exchange never authenticates
		assertNowhere(forKey(w, identity), w);
	}

	// case 12
	@Test
	void theAuthorityIsBoundToItsOrganization() throws Exception {
		World w = world();
		Organization other = testInitializer.obtainOrganization();
		Component foreign = component(other);
		UUID foreignRelease = release(other, foreign);
		UUID foreignBranch = branchService.getBaseBranchOfComponent(foreign.getUuid()).orElseThrow().getUuid();

		UserData globalAdmin = member(w.org(), PermissionScope.ORGANIZATION, w.org().getUuid(),
				PermissionType.READ_ONLY, NO_FAW);
		ReflectionTestUtils.setField(globalAdmin, "globalAdmin", true);
		ApiKey adminKey = freeform(w.org(), PermissionType.ADMIN);

		for (ImportAuthority a : List.of(forUser(w, globalAdmin), forKey(w, adminKey))) {
			// both hold it at home, so a false below is the binding, not a missing grant
			assertAt(a, w, true, true, true, true, true);
			String who = a.describe();
			assertFalse(a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.RELEASE, foreignRelease)),
					who + " release of another org");
			assertFalse(a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.COMPONENT, foreign.getUuid())),
					who + " component of another org");
			assertFalse(a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.BRANCH, foreignBranch)),
					who + " branch of another org");
			assertFalse(a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.ORG, other.getUuid())),
					who + " ORG target of another uuid");
			assertFalse(a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.ORG, UUID.randomUUID())),
					who + " ORG target of a random uuid");
			assertFalse(a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.RESOURCE_GROUP, UUID.randomUUID())),
					who + " RESOURCE_GROUP");
			assertFalse(a.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.RESOURCE_GROUP, null)),
					who + " RESOURCE_GROUP without uuid");
		}
	}

	// case 12a (mutation guard: BRANCH must map to ORGANIZATION, never to COMPONENT on its own uuid)
	@Test
	void aBranchTargetIsNeverAuthorizedByAComponentGrantOnTheBranchsOwnUuid() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.COMPONENT, w.branchA(), PermissionType.READ_WRITE, FAW);
		assertFalse(forUser(w, u).holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.BRANCH, w.branchA())),
				"a COMPONENT-scope grant on the branch's own uuid must not authorize the BRANCH target, which maps to ORGANIZATION");
	}

	// case 13 (regression of the rbacKeyAuthorizes refactor)
	@Test
	void rbacKeyWritesStillAnswersAsBefore() throws Exception {
		World w = world();
		UUID org = w.org().getUuid();
		ApiKey ff = freeform(w.org(), null, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, NO_FAW));
		assertTrue(authorizationService.rbacKeyWrites(principal(ff), org, PermissionScope.COMPONENT, w.a().getUuid()));
		assertFalse(authorizationService.rbacKeyWrites(principal(ff), org, PermissionScope.COMPONENT, w.b().getUuid()));

		UserData owner = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, NO_FAW);
		ApiKey personal = userKey(w.org(), owner, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, NO_FAW));
		assertTrue(authorizationService.rbacKeyWrites(principal(personal), org, PermissionScope.COMPONENT,
				w.a().getUuid()));
		assertFalse(authorizationService.rbacKeyWrites(principal(personal), org, PermissionScope.COMPONENT,
				w.b().getUuid()));
		userService.setUserPermission(owner.getUuid(), org, PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_ONLY, NO_FAW, null, WU);
		assertFalse(authorizationService.rbacKeyWrites(principal(personal), org, PermissionScope.COMPONENT,
				w.a().getUuid()), "the owner lowered to read caps the key");
	}

	// case 14 (REQ-115)
	@Test
	void theCredentialIsTheCallerItself() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, FAW);
		assertEquals(new ImportCredential(ImportPrincipal.USER, u.getUuid()), forUser(w, u).credential());

		UserData owner = orgAdmin(w.org());
		ApiKey personal = userKey(w.org(), owner, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionType.READ_WRITE, NO_FAW));
		ImportCredential userKeyCredential = forKey(w, personal).credential();
		assertEquals(new ImportCredential(ImportPrincipal.USER_KEY, personal.getUuid()), userKeyCredential);
		assertNotEquals(owner.getUuid(), userKeyCredential.uuid(), "the key, not its owner");

		UserData actor = orgAdmin(w.org());
		ApiKey bound = freeform(w.org(), PermissionType.READ_WRITE);
		ImportCredential sessionCredential = importAuthorityService.forKey(
				AuthHeaderParse.fromVerifiedSession(bound, actor.getUuid(), IP), w.org().getUuid()).credential();
		assertEquals(new ImportCredential(ImportPrincipal.FREEFORM_KEY, bound.getUuid()), sessionCredential);
		assertNotEquals(actor.getUuid(), sessionCredential.uuid(), "the bound key, not the actor");

		ApiKey compKey = componentKey(w.org(), w.a());
		assertEquals(new ImportCredential(ImportPrincipal.COMPONENT_KEY, compKey.getUuid()),
				forKey(w, compKey).credential());

		assertEquals(ImportCredential.NONE, importAuthorityService.forUser(null, w.org().getUuid()).credential());
		assertEquals(ImportCredential.NONE, ImportAuthority.NONE.credential());
	}
}
