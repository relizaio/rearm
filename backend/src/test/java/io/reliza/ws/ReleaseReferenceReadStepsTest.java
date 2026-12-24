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
import static org.mockito.ArgumentMatchers.anyInt;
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
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.dto.ReleaseReferencePage;
import io.reliza.service.AuthorizationService;
import io.reliza.service.ComponentReadFilter;
import io.reliza.service.GetComponentService;
import io.reliza.service.ReleaseReferenceService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;

/**
 * Release references, the steps of the three query fetchers on their own (TPF-306, design 3.5; mutation round): the
 * collaborators are recorded fakes, so that the order of the steps, the call type of each check, the object and the
 * scope each permission is asked on and every argument of the service are assertions on what was called. K2 comes
 * before K3, K3 before any argument is converted, K4 before the user is read, K5 before any object, K7 before the
 * permission; each refusal is the one thing wrong with the call.
 */
class ReleaseReferenceReadStepsTest {

	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID OTHER_ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
	private static final UUID RELEASE = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID COMPONENT = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID BRANCH = UUID.fromString("00000000-0000-0000-0000-0000000000d1");

	private static final String NO_RELEASE = UnknownObjectRefusal.RELEASE_NOT_FOUND;
	private static final String NO_RELEASE_OR_COMPONENT = "release reference: the release or its component is missing";
	private static final String RELEASE_ORGS = "release reference: the release and its component are of different organizations";
	private static final String NO_COMPONENT = "release reference: the component is missing";
	private static final String NO_USER = "release reference: no user for the token";
	private static final String NOT_USER_TOKEN = "release reference: not a signed-in user";

	private final ReleaseReferenceDataFetcher fetcher = new ReleaseReferenceDataFetcher();
	private final AuthorizationService authorization = mock(AuthorizationService.class);
	private final UserService users = mock(UserService.class);
	private final GetComponentService components = mock(GetComponentService.class);
	private final SharedReleaseService releases = mock(SharedReleaseService.class);
	private final ReleaseReferenceService service = mock(ReleaseReferenceService.class);
	private final UserData user = mock(UserData.class);
	private final ReleaseData release = mock(ReleaseData.class);
	private final ComponentData component = mock(ComponentData.class);
	/** What was asked of the collaborators, in order. */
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
		ReflectionTestUtils.setField(fetcher, "sharedReleaseService", releases);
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
		when(releases.getReleaseDataLight(any())).thenAnswer(i -> {
			events.add("release");
			return RELEASE.equals(i.getArgument(0)) ? Optional.of(release) : Optional.empty();
		});
		when(components.getComponentData(any())).thenAnswer(i -> {
			events.add("component");
			if (null == i.getArgument(0)) throw new IllegalArgumentException("The given id must not be null");
			return COMPONENT.equals(i.getArgument(0)) ? Optional.of(component) : Optional.empty();
		});
		when(release.getUuid()).thenReturn(RELEASE);
		when(release.getOrg()).thenReturn(ORG);
		when(release.getComponent()).thenReturn(COMPONENT);
		when(release.getBranch()).thenReturn(BRANCH);
		when(release.getVersion()).thenReturn("1.5.0");
		when(component.getUuid()).thenReturn(COMPONENT);
		when(component.getOrg()).thenReturn(ORG);
		when(service.ofSource(any(), any(), any(), any(), any(), any())).thenAnswer(i -> {
			events.add("service");
			served.add(i.getArguments());
			return List.of();
		});
		when(service.toRelease(any(), any(), any(), any(), any(), any())).thenAnswer(i -> {
			events.add("service");
			served.add(i.getArguments());
			return List.of();
		});
		when(service.toComponent(any(), any(), any(), anyInt(), anyInt(), any())).thenAnswer(i -> {
			events.add("service");
			served.add(i.getArguments());
			return new ReleaseReferencePage(List.of(), false);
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

	private static DgsDataFetchingEnvironment dfe(Map<String, Object> arguments) {
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument(any())).thenAnswer(i -> arguments.get(i.<String>getArgument(0)));
		return dfe;
	}

	private static Map<String, Object> args(Object... kv) {
		Map<String, Object> m = new HashMap<>();
		for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return m;
	}

	private void ofSource(Map<String, Object> a) throws Exception {
		fetcher.releaseReferencesOfSource(dfe(a));
	}

	private void toRelease(Map<String, Object> a) throws Exception {
		fetcher.releaseReferencesToRelease(dfe(a));
	}

	private void toComponent(Map<String, Object> a) throws Exception {
		fetcher.releaseReferencesToComponent(dfe(a));
	}

	private interface Call {
		void run() throws Exception;
	}

	private List<Call> good() {
		return List.of(() -> ofSource(args("releaseUuid", RELEASE.toString())),
				() -> toRelease(args("releaseUuid", RELEASE.toString(), "type", "DESCRIBES")),
				() -> toComponent(args("componentUuid", COMPONENT.toString(), "type", "DESCRIBES")));
	}

	private String refused(Call c) {
		return assertThrows(AccessDeniedException.class, c::run).getMessage();
	}

	// ---------- K2 and K3 ----------

	@Test
	void anAuthenticationThatIsNotAUsersTokenIsRefusedBeforeTheStateOfTheSystemIsAsked() {
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new UsernamePasswordAuthenticationToken("someone", "x", List.of()));
		SecurityContextHolder.setContext(ctx);
		sealed = true;
		for (Call c : good()) assertEquals(NOT_USER_TOKEN, refused(c));
		assertEquals(List.of(), events, "nothing was asked of anything");
	}

	@Test
	void theStateOfTheSystemIsAskedAsAReadBeforeAnyArgumentIsConverted() {
		sealed = true;
		List<Map<String, Object>> bad = List.of(args("releaseUuid", "not a uuid"),
				args("releaseUuid", "not a uuid", "type", "not a type"),
				args("componentUuid", "not a uuid", "type", "DESCRIBES", "limit", "x"));
		List<Call> calls = List.of(() -> ofSource(bad.get(0)), () -> toRelease(bad.get(1)), () -> toComponent(bad.get(2)));
		for (Call c : calls) {
			RelizaException e = assertThrows(RelizaException.class, c::run);
			assertTrue(e.getMessage().startsWith("System is sealed"), e.getMessage());
		}
		assertEquals(List.of("operational READ", "operational READ", "operational READ"), events);
	}

	// ---------- K4 ----------

	@Test
	void aStatusThatIsNotGivenIsActiveAndAGivenOneIsKept() throws Exception {
		ofSource(args("releaseUuid", RELEASE.toString()));
		ofSource(args("releaseUuid", RELEASE.toString(), "status", "ARCHIVED"));
		ofSource(args("releaseUuid", RELEASE.toString(), "status", "ACTIVE"));
		assertEquals(List.of(ReleaseReferenceStatus.ACTIVE, ReleaseReferenceStatus.ARCHIVED, ReleaseReferenceStatus.ACTIVE),
				served.stream().map(a -> a[4]).toList());
	}

	@Test
	void aPageLimitAndOffsetThatAreNotGivenAreFiftyAndZeroAndTheBoundsAreExact() throws Exception {
		Map<String, Object> base = args("componentUuid", COMPONENT.toString(), "type", "DESCRIBES");
		toComponent(base);
		toComponent(args("componentUuid", COMPONENT.toString(), "type", "DESCRIBES", "limit", 1, "offset", 0));
		toComponent(args("componentUuid", COMPONENT.toString(), "type", "DESCRIBES", "limit", 200, "offset", 10000));
		assertEquals(List.of(List.of(50, 0), List.of(1, 0), List.of(200, 10000)),
				served.stream().map(a -> List.of(a[3], a[4])).toList());
		events.clear();
		for (int limit : new int[] { 0, 201, -1 }) {
			RelizaException e = assertThrows(RelizaException.class,
					() -> toComponent(args("componentUuid", COMPONENT.toString(), "type", "DESCRIBES", "limit", limit)));
			assertEquals("limit must be from 1 to 200", e.getMessage());
		}
		for (int offset : new int[] { -1, 10001 }) {
			RelizaException e = assertThrows(RelizaException.class,
					() -> toComponent(args("componentUuid", COMPONENT.toString(), "type", "DESCRIBES", "offset", offset)));
			assertEquals("offset must be from 0 to 10000", e.getMessage());
		}
		assertEquals(List.of("operational READ", "operational READ", "operational READ", "operational READ",
				"operational READ"), events, "the bounds are checked before the user is read");
	}

	// ---------- K5 ----------

	@Test
	void aTokenWithNoUserIsRefusedBeforeAnyObjectIsRead() {
		knownUser = false;
		for (Call c : good()) assertEquals(NO_USER, refused(c));
		assertEquals(List.of("operational READ", "user", "operational READ", "user", "operational READ", "user"), events);
	}

	// ---------- K6 and K7 ----------

	@Test
	void aReleaseOfASourceListThatIsMissingOrWithoutAnOrganizationIsRefused() {
		assertEquals(NO_RELEASE, refused(() -> ofSource(args("releaseUuid", UUID.randomUUID().toString()))));
		assertEquals(NO_RELEASE, refused(() -> ofSource(args())));
		when(release.getOrg()).thenReturn(null);
		assertEquals(NO_RELEASE, refused(() -> ofSource(args("releaseUuid", RELEASE.toString()))));
		assertEquals(List.of(), authorizations);
		assertEquals(List.of(), served);
	}

	/**
	 * FDAW-344 4(c): a global administrator reads BAD_REQUEST Release not found for an unknown release, and for a
	 * release without an organization too (the filter before the helper: ofSource needs the organization).
	 */
	@Test
	void aGlobalAdministratorReadsReleaseNotFoundForAMissingReleaseOrOneWithoutAnOrganization() {
		when(user.isGlobalAdmin()).thenReturn(true);
		RelizaException unknown = assertThrows(RelizaException.class,
				() -> ofSource(args("releaseUuid", UUID.randomUUID().toString())));
		assertEquals("Release not found", unknown.getMessage());
		when(release.getOrg()).thenReturn(null);
		RelizaException noOrg = assertThrows(RelizaException.class,
				() -> ofSource(args("releaseUuid", RELEASE.toString())));
		assertEquals("Release not found", noOrg.getMessage());
		assertEquals(List.of(), authorizations);
		assertEquals(List.of(), served);
	}

	@Test
	void aReleaseOfAReleaseListWhoseReleaseOrComponentIsMissingOrOfAnotherOrganizationIsRefusedBeforeAnyPermission() {
		Map<String, Object> ok = args("releaseUuid", RELEASE.toString(), "type", "DESCRIBES");
		assertEquals(NO_RELEASE_OR_COMPONENT, refused(() -> toRelease(args("releaseUuid", UUID.randomUUID().toString(), "type", "DESCRIBES"))));
		assertEquals(NO_RELEASE_OR_COMPONENT, refused(() -> toRelease(args("type", "DESCRIBES"))));
		when(release.getComponent()).thenReturn(UUID.randomUUID());
		assertEquals(NO_RELEASE_OR_COMPONENT, refused(() -> toRelease(ok)));
		when(release.getComponent()).thenReturn(null);
		assertEquals(NO_RELEASE_OR_COMPONENT, refused(() -> toRelease(ok)));
		when(release.getComponent()).thenReturn(COMPONENT);
		when(release.getOrg()).thenReturn(OTHER_ORG);
		assertEquals(RELEASE_ORGS, refused(() -> toRelease(ok)));
		when(release.getOrg()).thenReturn(null);
		assertEquals(RELEASE_ORGS, refused(() -> toRelease(ok)));
		when(release.getOrg()).thenReturn(ORG);
		when(component.getOrg()).thenReturn(OTHER_ORG);
		assertEquals(RELEASE_ORGS, refused(() -> toRelease(ok)));
		when(component.getOrg()).thenReturn(null);
		assertEquals(RELEASE_ORGS, refused(() -> toRelease(ok)));
		assertEquals(List.of(), authorizations, "the organizations are checked before the permission");
		assertEquals(List.of(), served);
	}

	@Test
	void aComponentOfAPageThatIsMissingOrWithoutAnOrganizationIsRefused() {
		assertEquals(NO_COMPONENT, refused(() -> toComponent(args("componentUuid", UUID.randomUUID().toString(), "type", "DESCRIBES"))));
		assertEquals(NO_COMPONENT, refused(() -> toComponent(args("type", "DESCRIBES"))));
		when(component.getOrg()).thenReturn(null);
		assertEquals(NO_COMPONENT, refused(() -> toComponent(args("componentUuid", COMPONENT.toString(), "type", "DESCRIBES"))));
		assertEquals(List.of(), authorizations);
		assertEquals(List.of(), served);
	}

	// ---------- K8 and the service ----------

	@Test
	void theReleaseIsReadOnAsAReleaseAndTheComponentOfAPageAsAComponentEachAsARead() throws Exception {
		for (Call c : good()) c.run();
		assertEquals(3, authorizations.size());
		for (int i = 0; i < 2; i++) {
			Object[] a = authorizations.get(i);
			assertSame(user, a[0]);
			assertEquals(PermissionFunction.RESOURCE, a[1]);
			assertEquals(PermissionScope.RELEASE, a[2]);
			assertEquals(RELEASE, a[3]);
			assertEquals(List.of(release), a[4]);
			assertEquals(CallType.READ, a[5]);
		}
		Object[] c = authorizations.get(2);
		assertSame(user, c[0]);
		assertEquals(PermissionFunction.RESOURCE, c[1]);
		assertEquals(PermissionScope.COMPONENT, c[2]);
		assertEquals(COMPONENT, c[3]);
		assertEquals(List.of(component), c[4]);
		assertEquals(CallType.READ, c[5]);
	}

	@Test
	void aRefusedPermissionStopsTheCallBeforeTheFilterAndTheService() {
		denied = true;
		for (Call c : good()) assertEquals("denied", refused(c));
		assertEquals(List.of(), served);
		assertFalse(events.stream().anyMatch(e -> e.startsWith("readable") || e.equals("service")), events.toString());
	}

	@Test
	void theServiceIsAskedWithTheOrganizationOfTheObjectTheStatusAndOneFilterOfTheReadersComponents() throws Exception {
		ofSource(args("releaseUuid", RELEASE.toString(), "status", "ARCHIVED"));
		toRelease(args("releaseUuid", RELEASE.toString(), "type", "DERIVED_FROM"));
		toComponent(args("componentUuid", COMPONENT.toString(), "type", "DERIVED_FROM", "limit", 7, "offset", 11));
		Object[] a = served.get(0);
		assertEquals(List.of(ORG, RELEASE, BRANCH, COMPONENT, ReleaseReferenceStatus.ARCHIVED),
				List.of(a[0], a[1], a[2], a[3], a[4]), "the release's own branch is asked for too");
		Object[] b = served.get(1);
		assertEquals(List.of(ORG, RELEASE, "1.5.0", ReleaseReferenceType.DERIVED_FROM), List.of(b[0], b[1], b[2], b[4]));
		assertSame(component, b[3]);
		Object[] c = served.get(2);
		assertEquals(List.of(ORG, COMPONENT, ReleaseReferenceType.DERIVED_FROM, 7, 11), List.of(c[0], c[1], c[2], c[3], c[4]));
		for (Object[] x : List.of(a, b, c)) {
			ComponentReadFilter f = (ComponentReadFilter) x[x.length - 1];
			assertFalse(f.isAll());
			assertTrue(f.covers(COMPONENT));
			assertFalse(f.covers(UUID.randomUUID()));
		}
		assertEquals(List.of("readable " + ORG), events.stream().filter(e -> e.startsWith("readable")).distinct().toList());
		assertEquals(3, events.stream().filter(e -> e.startsWith("readable")).count(), "one filter per request");
	}

	@Test
	void aReaderOfEveryComponentGetsTheFilterOfEveryComponentAndAnotherOrganizationIsAskedAsItsOwn() throws Exception {
		readable = null;
		when(component.getOrg()).thenReturn(OTHER_ORG);
		when(release.getOrg()).thenReturn(OTHER_ORG);
		for (Call c : good()) c.run();
		for (Object[] x : served) {
			assertTrue(((ComponentReadFilter) x[x.length - 1]).isAll());
			assertEquals(OTHER_ORG, x[0]);
		}
		assertEquals(List.of("readable " + OTHER_ORG), events.stream().filter(e -> e.startsWith("readable")).distinct().toList());
	}

	@Test
	void theStepsRunInOrderForEachQuery() throws Exception {
		ofSource(args("releaseUuid", RELEASE.toString()));
		assertEquals(List.of("operational READ", "user", "release", "authorize", "readable " + ORG, "service"), events);
		events.clear();
		toRelease(args("releaseUuid", RELEASE.toString(), "type", "DESCRIBES"));
		assertEquals(List.of("operational READ", "user", "release", "component", "authorize", "readable " + ORG, "service"),
				events);
		events.clear();
		toComponent(args("componentUuid", COMPONENT.toString(), "type", "DESCRIBES"));
		assertEquals(List.of("operational READ", "user", "component", "authorize", "readable " + ORG, "service"), events);
	}
}
