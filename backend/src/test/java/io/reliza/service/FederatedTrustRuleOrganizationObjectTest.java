/**
* Copyright 2019 - 2026 Reliza Incorporated. Licensed under MIT License.
* https://reliza.io
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.FederatedGrant;
import io.reliza.model.FederatedGrant.GrantType;
import io.reliza.model.FederatedGrant.StaticPermission;
import io.reliza.model.FederatedMatcher;
import io.reliza.model.FederatedTrustRule;
import io.reliza.model.FederatedTrustRule.Provider;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.FederatedTrustRuleRepository;

/**
 * A TEMPLATE rule's static ORGANIZATION permission must name the rule's organization (task FDAW-296,
 * architecture-4 section 3.7, cases 26-30): it is evaluated as an org-wide grant for every identity the rule
 * admits, so another object is refused by name before anything is saved.
 */
@ExtendWith(MockitoExtension.class)
class FederatedTrustRuleOrganizationObjectTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	@Mock private FederatedTrustRuleRepository repository;
	@Mock private ApiKeyService apiKeyService;
	@InjectMocks private FederatedTrustRuleService service;

	private final UUID org = UUID.randomUUID();
	private final UUID ruleUuid = UUID.randomUUID();

	private static FederatedMatcher matcher() {
		FederatedMatcher m = new FederatedMatcher();
		m.setOwner("relizaio");
		return m;
	}

	private static StaticPermission sp(PermissionScope scope, UUID object, PermissionType type) {
		StaticPermission p = new StaticPermission();
		p.setScope(scope);
		p.setObject(object);
		p.setType(type);
		return p;
	}

	private static FederatedGrant template(StaticPermission... permissions) {
		FederatedGrant g = new FederatedGrant();
		g.setType(GrantType.TEMPLATE);
		g.setOrgPermission(PermissionType.NONE);
		g.setPermissions(new ArrayList<>(List.of(permissions)));
		return g;
	}

	private void savesAsGiven() {
		lenient().when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
	}

	private void assertMessageNamesNoUuid(String message, UUID... uuids) {
		for (UUID u : uuids) assertFalse(message.contains(u.toString()), message);
		assertFalse(message.contains("Exception") || message.contains("io.reliza"), message);
	}

	// case 26
	@Test
	void createRefusesAnOrganizationPermissionOnAnotherObject() {
		UUID c = UUID.randomUUID();
		UUID other = UUID.randomUUID();
		RelizaException e = assertThrows(RelizaException.class, () -> service.create(org, "r", Provider.GITHUB_ACTIONS,
				null, matcher(), template(sp(PermissionScope.COMPONENT, c, PermissionType.READ_ONLY),
						sp(PermissionScope.ORGANIZATION, other, PermissionType.ADMIN)), null, WU));
		assertEquals("grant.permissions[1].object: must be the organization", e.getMessage());
		assertMessageNamesNoUuid(e.getMessage(), org, c, other);
		verify(repository, never()).save(any());
	}

	// case 27
	@Test
	void updateRefusesItAndLeavesTheStoredRuleAsItWas() {
		FederatedTrustRule stored = new FederatedTrustRule();
		stored.setOrg(org);
		stored.setName("legacy");
		stored.setMatcherOf(matcher());
		UUID board = UUID.randomUUID();
		stored.setGrantOf(template(sp(PermissionScope.BOARD, board, PermissionType.READ_ONLY)));
		int version = stored.getVersion();
		Map<String, Object> grantBefore = stored.getGrantSpec();
		when(repository.findById(ruleUuid)).thenReturn(Optional.of(stored));

		UUID other = UUID.randomUUID();
		RelizaException e = assertThrows(RelizaException.class, () -> service.update(ruleUuid, "renamed", matcher(),
				template(sp(PermissionScope.ORGANIZATION, other, PermissionType.READ_ONLY)), null, WU));
		assertEquals("grant.permissions[0].object: must be the organization", e.getMessage());
		assertMessageNamesNoUuid(e.getMessage(), org, other);
		verify(repository, never()).save(any());
		assertEquals(version, stored.getVersion());
		assertEquals(grantBefore, stored.getGrantSpec());
		assertEquals("legacy", stored.getName());
	}

	// case 28
	@Test
	void anOrganizationPermissionOnTheOrganizationIsSaved() throws RelizaException {
		savesAsGiven();
		UUID board = UUID.randomUUID();
		FederatedTrustRule saved = service.create(org, "r", Provider.GITHUB_ACTIONS, null, matcher(),
				template(sp(PermissionScope.ORGANIZATION, org, PermissionType.READ_ONLY),
						sp(PermissionScope.BOARD, board, PermissionType.READ_WRITE)), null, WU);
		List<StaticPermission> kept = saved.grantOf().getPermissions();
		assertEquals(2, kept.size());
		assertEquals(PermissionScope.ORGANIZATION, kept.get(0).getScope());
		assertEquals(org, kept.get(0).getObject());
		assertEquals(PermissionScope.BOARD, kept.get(1).getScope());
		assertEquals(board, kept.get(1).getObject());
	}

	// case 29
	@Test
	void theNullCheckStaysFirst() {
		RelizaException e = assertThrows(RelizaException.class, () -> service.create(org, "r", Provider.GITHUB_ACTIONS,
				null, matcher(), template(sp(PermissionScope.ORGANIZATION, null, PermissionType.ADMIN)), null, WU));
		assertEquals("Each extra permission needs scope, object and type", e.getMessage());
		verify(repository, never()).save(any());
	}

	// case 30
	@Test
	void aKeyRulesStaticListIsNotChecked() throws RelizaException {
		savesAsGiven();
		UUID keyUuid = UUID.randomUUID();
		ApiKey key = new ApiKey();
		key.setObjectType(ApiTypeEnum.FREEFORM);
		key.setOrg(org);
		when(apiKeyService.getApiKey(keyUuid)).thenReturn(Optional.of(key));
		FederatedGrant g = template(sp(PermissionScope.ORGANIZATION, UUID.randomUUID(), PermissionType.ADMIN));
		g.setType(GrantType.KEY);
		g.setKeyUuid(keyUuid);
		FederatedTrustRule saved = service.create(org, "r", Provider.GITHUB_ACTIONS, null, matcher(), g, null, WU);
		assertEquals(GrantType.KEY, saved.grantOf().getType());
		verify(repository).save(any());
	}
}
