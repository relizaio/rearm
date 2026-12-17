/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.BranchData;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.AuthorizationService;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentReadFilter;
import io.reliza.service.GetComponentService;
import io.reliza.service.ReleaseReferenceService;
import io.reliza.service.UserService;

/**
 * The steps of the fetcher of releaseReferencesOfSourceBranch on their own (TPF-352, design 3.5; mutation round 1):
 * the collaborators are recorded fakes, so that the order of the steps, the call type of the system check, the
 * object, the scope and the function of the permission and every argument of the service are assertions on what was
 * called, in the manner of ReleaseReferenceReadStepsTest for the three older queries.
 */
class ReleaseReferenceBranchStepsTest {

	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID OTHER_ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
	private static final UUID COMPONENT = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID BRANCH = UUID.fromString("00000000-0000-0000-0000-0000000000d1");

	private static final String NO_BRANCH = "release reference: the branch or its component is missing";
	private static final String BRANCH_ORGS = "release reference: the branch and its component are of different organizations";
	private static final String NO_USER = "release reference: no user for the token";
	private static final String NOT_USER_TOKEN = "release reference: not a signed-in user";

	private final ReleaseReferenceDataFetcher fetcher = new ReleaseReferenceDataFetcher();
	private final AuthorizationService authorization = mock(AuthorizationService.class);
	private final UserService users = mock(UserService.class);
	private final GetComponentService components = mock(GetComponentService.class);
	private final BranchService branches = mock(BranchService.class);
	private final ReleaseReferenceService service = mock(ReleaseReferenceService.class);
	private final UserData user = mock(UserData.class);
	private final BranchData branch = mock(BranchData.class);
	private final ComponentData component = mock(ComponentData.class);
	private final List<String> events = new ArrayList<>();
	private final List<Object[]> authorizations = new ArrayList<>();
	private final List<Object[]> served = new ArrayList<>();
	private boolean sealed;
	private boolean denied;
	private boolean knownUser = true;
	private Set<UUID> readable = Set.of(COMPONENT);

	@BeforeEach
	void wire() throws Exception {
		ReflectionTestUtils.setField(fetcher, "authorizationService", authorization);
		ReflectionTestUtils.setField(fetcher, "userService", users);
		ReflectionTestUtils.setField(fetcher, "getComponentService", components);
		ReflectionTestUtils.setField(fetcher, "branchService", branches);
		ReflectionTestUtils.setField(fetcher, "releaseReferenceService", service);
		doAnswer(i -> {
			events.add("operational " + i.getArgument(0));
			if (sealed) throw new RelizaException("System is sealed. Please unseal the system first.");
			return null;
		}).when(authorization).validateSystemOperational(any());
		when(authorization.isUserAuthorizedForObjectGraphQL(any(), any(), any(), any(), any(), any())).thenAnswer(i -> {
			events.add("authorize");
			authorizations.add(i.getArguments());
			if (denied) throw new AccessDeniedException("denied");
			return null;
		});
		when(authorization.readableComponentUuids(any(), any())).thenAnswer(i -> {
			events.add("readable " + i.getArgument(1));
			return readable;
		});
		when(users.getUserDataByAuth(any())).thenAnswer(i -> {
			events.add("user");
			return knownUser ? Optional.of(user) : Optional.empty();
		});
		when(branches.getBranchData(any())).thenAnswer(i -> {
			events.add("branch");
			return BRANCH.equals(i.getArgument(0)) ? Optional.of(branch) : Optional.empty();
		});
		when(components.getComponentData(any())).thenAnswer(i -> {
			events.add("component");
			if (null == i.getArgument(0)) throw new IllegalArgumentException("The given id must not be null");
			return COMPONENT.equals(i.getArgument(0)) ? Optional.of(component) : Optional.empty();
		});
		when(branch.getUuid()).thenReturn(BRANCH);
		when(branch.getOrg()).thenReturn(ORG);
		when(branch.getComponent()).thenReturn(COMPONENT);
		when(component.getUuid()).thenReturn(COMPONENT);
		when(component.getOrg()).thenReturn(ORG);
		when(service.ofSourceBranch(any(), any(), any(), any(), any())).thenAnswer(i -> {
			events.add("service");
			served.add(i.getArguments());
			return List.of();
		});
		signIn();
	}

	@AfterEach
	void clear() {
		SecurityContextHolder.clearContext();
	}

	private static void signIn() {
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("t").header("alg", "none").subject("s").build(),
				List.of()));
		SecurityContextHolder.setContext(ctx);
	}

	private static Map<String, Object> args(Object... kv) {
		Map<String, Object> m = new HashMap<>();
		for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return m;
	}

	private void ofBranch(Map<String, Object> a) throws Exception {
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument(any())).thenAnswer(i -> a.get(i.<String>getArgument(0)));
		fetcher.releaseReferencesOfSourceBranch(dfe);
	}

	private String refused(Map<String, Object> a) {
		return assertThrows(AccessDeniedException.class, () -> ofBranch(a)).getMessage();
	}

	@Test
	void anAuthenticationThatIsNotAUsersTokenIsRefusedBeforeTheStateOfTheSystemIsAsked() {
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new UsernamePasswordAuthenticationToken("someone", "x", List.of()));
		SecurityContextHolder.setContext(ctx);
		sealed = true;
		assertEquals(NOT_USER_TOKEN, refused(args("branchUuid", BRANCH.toString())));
		assertEquals(List.of(), events, "nothing was asked of anything");
	}

	@Test
	void theStateOfTheSystemIsAskedAsAReadBeforeAnyArgumentIsConverted() {
		sealed = true;
		RelizaException e = assertThrows(RelizaException.class,
				() -> ofBranch(args("branchUuid", "not a uuid", "status", "not a status")));
		assertTrue(e.getMessage().startsWith("System is sealed"), e.getMessage());
		assertEquals(List.of("operational READ"), events);
	}

	@Test
	void aStatusThatIsNotGivenIsActiveAndAGivenOneIsKept() throws Exception {
		ofBranch(args("branchUuid", BRANCH.toString()));
		ofBranch(args("branchUuid", BRANCH.toString(), "status", null));
		ofBranch(args("branchUuid", BRANCH.toString(), "status", "ARCHIVED"));
		ofBranch(args("branchUuid", BRANCH.toString(), "status", "ACTIVE"));
		assertEquals(List.of(ReleaseReferenceStatus.ACTIVE, ReleaseReferenceStatus.ACTIVE, ReleaseReferenceStatus.ARCHIVED,
				ReleaseReferenceStatus.ACTIVE), served.stream().map(a -> a[3]).toList());
	}

	@Test
	void aTokenWithNoUserIsRefusedBeforeAnyObjectIsRead() {
		knownUser = false;
		assertEquals(NO_USER, refused(args("branchUuid", BRANCH.toString())));
		assertEquals(List.of("operational READ", "user"), events);
	}

	@Test
	void aBranchThatIsNotGivenIsMissingOrHasNoComponentIsRefusedWithoutAPermission() {
		assertEquals(NO_BRANCH, refused(args()));
		assertEquals(List.of("operational READ", "user"), events, "no branch was read for a branch that is not named");
		assertEquals(NO_BRANCH, refused(args("branchUuid", UUID.randomUUID().toString())));
		when(branch.getComponent()).thenReturn(null);
		assertEquals(NO_BRANCH, refused(args("branchUuid", BRANCH.toString())));
		when(branch.getComponent()).thenReturn(UUID.randomUUID());
		assertEquals(NO_BRANCH, refused(args("branchUuid", BRANCH.toString())));
		assertEquals(List.of(), authorizations);
		assertEquals(List.of(), served);
	}

	@Test
	void aBranchWhoseOrganizationIsMissingOrNotItsComponentsIsRefusedBeforeThePermission() {
		Map<String, Object> ok = args("branchUuid", BRANCH.toString());
		when(branch.getOrg()).thenReturn(OTHER_ORG);
		assertEquals(BRANCH_ORGS, refused(ok));
		when(branch.getOrg()).thenReturn(null);
		assertEquals(BRANCH_ORGS, refused(ok));
		when(branch.getOrg()).thenReturn(ORG);
		when(component.getOrg()).thenReturn(OTHER_ORG);
		assertEquals(BRANCH_ORGS, refused(ok));
		when(component.getOrg()).thenReturn(null);
		assertEquals(BRANCH_ORGS, refused(ok));
		assertEquals(List.of(), authorizations, "the organizations are checked before the permission");
		assertEquals(List.of(), served);
	}

	@Test
	void theBranchIsReadOnAsABranchAsARead() throws Exception {
		ofBranch(args("branchUuid", BRANCH.toString()));
		assertEquals(1, authorizations.size());
		Object[] a = authorizations.get(0);
		assertSame(user, a[0]);
		assertEquals(PermissionFunction.RESOURCE, a[1]);
		assertEquals(PermissionScope.BRANCH, a[2]);
		assertEquals(BRANCH, a[3]);
		assertEquals(List.of(branch), a[4]);
		assertEquals(CallType.READ, a[5]);
	}

	@Test
	void aRefusedPermissionStopsTheCallBeforeTheFilterAndTheService() {
		denied = true;
		assertEquals("denied", refused(args("branchUuid", BRANCH.toString())));
		assertEquals(List.of(), served);
		assertFalse(events.stream().anyMatch(e -> e.startsWith("readable") || e.equals("service")), events.toString());
	}

	@Test
	void theServiceIsAskedWithTheBranchOrganizationTheBranchTheComponentTheStatusAndTheFilterOfTheReadersComponents()
			throws Exception {
		ofBranch(args("branchUuid", BRANCH.toString(), "status", "ARCHIVED"));
		Object[] a = served.get(0);
		assertEquals(List.of(ORG, BRANCH, COMPONENT, ReleaseReferenceStatus.ARCHIVED), List.of(a[0], a[1], a[2], a[3]));
		ComponentReadFilter f = (ComponentReadFilter) a[4];
		assertFalse(f.isAll());
		assertTrue(f.covers(COMPONENT));
		assertFalse(f.covers(UUID.randomUUID()));
		assertEquals(List.of("readable " + ORG), events.stream().filter(e -> e.startsWith("readable")).toList(),
				"one filter, asked as the branch's organization");
	}

	@Test
	void aReaderOfEveryComponentGetsTheFilterOfEveryComponent() throws Exception {
		readable = null;
		ofBranch(args("branchUuid", BRANCH.toString()));
		assertTrue(((ComponentReadFilter) served.get(0)[4]).isAll());
	}

	@Test
	void theStepsRunInOrder() throws Exception {
		ofBranch(args("branchUuid", BRANCH.toString()));
		assertEquals(List.of("operational READ", "user", "branch", "component", "authorize", "readable " + ORG, "service"),
				events);
	}
}
