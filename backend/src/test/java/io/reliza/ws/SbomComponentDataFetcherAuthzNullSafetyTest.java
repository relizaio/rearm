/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Map;
import java.util.Set;
import io.reliza.model.OrganizationData;
import io.reliza.model.SupportExportState;
import io.reliza.model.RelizaObject;
import io.reliza.model.SbomSafetyFilter;
import io.reliza.model.SupportAttestationFilter;
import io.reliza.model.SupportGaps;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.repositories.SbomComponentOverlayRepository;
import io.reliza.service.AuthorizationService;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.service.DeviceLifecycleHook;
import io.reliza.service.GetComponentService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.SbomComponentService;
import io.reliza.service.SupportInjectionService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;
import io.reliza.service.oss.OssPerspectiveService;

/**
 * Regression guard for the {@code List.of(ro)} NPE in {@link SbomComponentDataFetcher}'s
 * release-scoped resolvers -- the same latent bug already fixed in {@code AgentDataFetcher},
 * {@code SignatureDataFetcher} and {@code VexStatementProposalDataFetcher}.
 *
 * <p>When the release uuid does not resolve, {@code ro} is null. {@code List.of(null)} throws
 * {@link NullPointerException} BEFORE the authorization check runs, so GraphQL returns an
 * opaque SERVICE_ERROR for what is really an unauthorized-or-absent uuid. That difference is
 * also an existence oracle: an existing-but-forbidden release answers PERMISSION_DENIED while
 * a nonexistent one answers SERVICE_ERROR, which tells an unauthorized caller which release
 * uuids are real.
 *
 * <p>Worth spelling out why the existing service-level test did not catch this. There IS a
 * test asserting an unknown release yields an empty page, and it passes -- but it calls the
 * SERVICE. The resolver in front of it NPE'd on the very input the test names, so the suite
 * read as covering a path that was broken one layer up. This class tests the resolver.
 */
class SbomComponentDataFetcherAuthzNullSafetyTest {

	private AuthorizationService authorizationService;
	private UserService userService;
	private SharedReleaseService sharedReleaseService;
	private SbomComponentService sbomComponentService;
	private GetOrganizationService getOrganizationService;
	private SupportInjectionService supportInjectionService;
	private SbomComponentDataFetcher fetcher;

	@BeforeEach
	void wireMocks() throws Exception {
		authorizationService = mock(AuthorizationService.class);
		userService = mock(UserService.class);
		sharedReleaseService = mock(SharedReleaseService.class);
		sbomComponentService = mock(SbomComponentService.class);

		when(userService.getUserDataByAuth(any(JwtAuthenticationToken.class)))
				.thenReturn(Optional.of(mock(UserData.class)));

		fetcher = new SbomComponentDataFetcher();
		ReflectionTestUtils.setField(fetcher, "sbomComponentOverlayRepository", mock(SbomComponentOverlayRepository.class));
		inject("authorizationService", authorizationService);
		inject("userService", userService);
		inject("sharedReleaseService", sharedReleaseService);
		inject("sbomComponentService", sbomComponentService);
		getOrganizationService = mock(GetOrganizationService.class);
		inject("getOrganizationService", getOrganizationService);
		supportInjectionService = mock(SupportInjectionService.class);
		inject("supportInjectionService", supportInjectionService);
		inject("getComponentService", mock(GetComponentService.class));
		// D7: the device window resolves through DeviceLifecycleHook rather than off the release.
		// Injected because this path TOUCHES it -- deviceLifecycleFor calls it on every graph
		// query, and a method reference evaluates its receiver eagerly, so a null collaborator
		// NPEs even for an empty Optional. This test caught exactly that. (The hook is optional
		// and the caller null-checks it now, which is what CE relies on; a present-but-mocked
		// implementation is the Pro shape, and the one that can still hit the eager receiver.)
		inject("deviceLifecycleHook", mock(DeviceLifecycleHook.class));
		inject("ossPerspectiveService", mock(OssPerspectiveService.class));

		SecurityContext ctx = mock(SecurityContext.class);
		when(ctx.getAuthentication()).thenReturn(mock(JwtAuthenticationToken.class));
		SecurityContextHolder.setContext(ctx);
	}

	private void inject(String field, Object value) throws Exception {
		Field f = SbomComponentDataFetcher.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(fetcher, value);
	}

	private void assertReachedAuthzWithNullScope() throws Exception {
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Collection<RelizaObject>> rosCaptor =
				ArgumentCaptor.forClass(Collection.class);
		verify(authorizationService).isUserAuthorizedForObjectGraphQL(
				any(), any(), any(), any(), rosCaptor.capture(), any());
		Collection<RelizaObject> ros = rosCaptor.getValue();
		assertEquals(1, ros.size(), "authz should receive a single-element scope collection");
		assertNull(ros.iterator().next(),
				"unresolved release must surface as a null scope element, not NPE on List.of(null)");
	}

	/** {@link #assertReachedAuthzWithNullScope()} for one READ check of {@code release} per function, in this order. */
	private void assertReachedAuthzWithNullScope(UUID release, PermissionFunction... functions) throws Exception {
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Collection<RelizaObject>> rosCaptor =
				ArgumentCaptor.forClass(Collection.class);
		ArgumentCaptor<PermissionFunction> functionCaptor = ArgumentCaptor.forClass(PermissionFunction.class);
		verify(authorizationService, times(functions.length)).isUserAuthorizedForObjectGraphQL(
				any(), functionCaptor.capture(), eq(PermissionScope.RELEASE), eq(release), rosCaptor.capture(),
				eq(CallType.READ));
		assertEquals(List.of(functions), functionCaptor.getAllValues(), "the gates, in order");
		for (Collection<RelizaObject> ros : rosCaptor.getAllValues()) {
			assertEquals(1, ros.size(), "authz should receive a single-element scope collection");
			assertNull(ros.iterator().next(), "unresolved release must surface as a null scope element");
		}
	}

	private void denyAuthz() throws Exception {
		doThrow(new AccessDeniedException("Forbidden"))
				.when(authorizationService).isUserAuthorizedForObjectGraphQL(
						any(), any(), any(), any(), any(), any());
	}

	/**
	 * The coverage resolver builds an untyped Map consumed by the default property fetcher
	 * for NON-NULL schema fields. A renamed or dropped key makes the whole
	 * sbomComponentSupportCoverage query return null -- taking total and attested down with
	 * supportExportState -- and nothing else in the suite would notice, because the thing
	 * that was tested was a constant that cannot break while the wiring that can was not.
	 */
	@Test
	void coverageResolverEmitsEveryKeyTheNonNullSchemaFieldsRequire() throws Exception {
		UUID orgUuid = UUID.randomUUID();
		OrganizationData od = mock(OrganizationData.class);
		when(getOrganizationService.getOrganizationData(orgUuid)).thenReturn(Optional.of(od));
		when(sbomComponentService.getSupportCoverage(orgUuid, null))
				.thenReturn(new SbomComponentService.SupportCoverage(12, 5));
		// From the injection service now: the gauge reads the SAME predicate the egress uses,
		// so the two cannot drift. DISABLED rather than PARTIAL because PARTIAL is no longer
		// reachable -- it described injection reaching some egresses and not others.
		when(supportInjectionService.supportExportState(orgUuid))
				.thenReturn(SupportExportState.DISABLED);

		Map<String, Object> dto = fetcher.sbomComponentSupportCoverage(orgUuid, null);
		assertEquals(Set.of("total", "attested", "supportExportState"), dto.keySet(),
				"every non-null field on SbomComponentSupportCoverage needs a key here");
		assertEquals(12, dto.get("total"));
		assertEquals(5, dto.get("attested"));
		// Emitted as the enum NAME: graphql-java coerces a String to an enum value, and a
		// bare enum instance would serialise by toString and drift if that were overridden.
		assertEquals("DISABLED", dto.get("supportExportState"));
	}

	@Test
	void pagedQueryUnresolvedReleaseReachesAuthzWithoutNpe() throws Exception {
		UUID releaseUuid = UUID.randomUUID();
		when(sharedReleaseService.getReleaseData(releaseUuid)).thenReturn(Optional.empty());

		assertDoesNotThrow(() -> fetcher.getReleaseSbomComponentsPage(
				releaseUuid, SupportAttestationFilter.ALL, null, 50, null, null, null, null));
		assertReachedAuthzWithNullScope();
	}

	@Test
	void pagedQueryDenialPropagatesAsAccessDeniedNotServiceError() throws Exception {
		UUID releaseUuid = UUID.randomUUID();
		when(sharedReleaseService.getReleaseData(releaseUuid)).thenReturn(Optional.empty());
		denyAuthz();

		assertThrows(AccessDeniedException.class, () -> fetcher.getReleaseSbomComponentsPage(
				releaseUuid, SupportAttestationFilter.ALL, null, 50, null, null, null, null),
				"a nonexistent release must deny like a forbidden one, or the difference"
						+ " between the two answers is a release-existence oracle");
	}

	/** SAFE-97 F6: a safety filter adds the Finding Analysis gate, reached with a null scope element too. */
	@Test
	void pagedQuerySafetyFilterUnresolvedReleaseReachesBothGatesWithoutNpe() throws Exception {
		UUID releaseUuid = UUID.randomUUID();
		when(sharedReleaseService.getReleaseData(releaseUuid)).thenReturn(Optional.empty());

		Map<String, Object> page = assertDoesNotThrow(() -> fetcher.getReleaseSbomComponentsPage(
				releaseUuid, SupportAttestationFilter.ALL, null, 50, null, null, SbomSafetyFilter.DECLARED, null)).getData();
		assertReachedAuthzWithNullScope(releaseUuid, PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ);
		assertEquals(List.of(), page.get("items"));
		assertEquals(0, page.get("totalCount"));
		verifyNoInteractions(sbomComponentService);
	}

	/** SAFE-97 F6: with a safety filter, a missing release is refused at the Finding Analysis gate as a forbidden one. */
	@Test
	void pagedQuerySafetyFilterDenialAtFindingAnalysisReadPropagates() throws Exception {
		UUID releaseUuid = UUID.randomUUID();
		when(sharedReleaseService.getReleaseData(releaseUuid)).thenReturn(Optional.empty());
		doThrow(new AccessDeniedException("Forbidden"))
				.when(authorizationService).isUserAuthorizedForObjectGraphQL(
						any(), eq(PermissionFunction.FINDING_ANALYSIS_READ), any(), any(), any(), any());

		assertThrows(AccessDeniedException.class, () -> fetcher.getReleaseSbomComponentsPage(
				releaseUuid, SupportAttestationFilter.ALL, null, 50, null, null, SbomSafetyFilter.DECLARED, null));
		assertReachedAuthzWithNullScope(releaseUuid, PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ);
		verifyNoInteractions(sbomComponentService);
	}

	/** FDAW-22 row 11: the gap read reaches the gate with a null scope element, as the page does. */
	@Test
	void supportGapsUnresolvedReleaseReachesAuthzWithoutNpe() throws Exception {
		UUID releaseUuid = UUID.randomUUID();
		when(sharedReleaseService.getReleaseData(releaseUuid)).thenReturn(Optional.empty());

		SupportGaps gaps = assertDoesNotThrow(() -> fetcher.releaseSupportGaps(releaseUuid));
		assertReachedAuthzWithNullScope();
		assertEquals(3, gaps.facts().size(), "a null-org release that passed the gate reads every fact as zero");
		assertTrue(gaps.facts().stream().allMatch(f -> 0 == f.total()));
	}

	/** FDAW-22 row 11: an unknown release is refused by the gap read as the page refuses it. */
	@Test
	void supportGapsDenialPropagatesAsAccessDeniedNotServiceError() throws Exception {
		UUID releaseUuid = UUID.randomUUID();
		when(sharedReleaseService.getReleaseData(releaseUuid)).thenReturn(Optional.empty());
		denyAuthz();

		assertThrows(AccessDeniedException.class, () -> fetcher.releaseSupportGaps(releaseUuid),
				"a nonexistent release must deny like a forbidden one");
	}

	@Test
	void unpagedQueryUnresolvedReleaseReachesAuthzWithoutNpe() throws Exception {
		UUID releaseUuid = UUID.randomUUID();
		when(sharedReleaseService.getReleaseData(releaseUuid)).thenReturn(Optional.empty());

		assertDoesNotThrow(() -> fetcher.getReleaseSbomComponents(releaseUuid));
		assertReachedAuthzWithNullScope();
	}

	@Test
	void graphQueryUnresolvedReleaseReachesAuthzWithoutNpe() throws Exception {
		UUID releaseUuid = UUID.randomUUID();
		when(sharedReleaseService.getReleaseData(releaseUuid)).thenReturn(Optional.empty());

		assertDoesNotThrow(() -> fetcher.getReleaseSbomComponentGraph(releaseUuid, UUID.randomUUID()));
		assertReachedAuthzWithNullScope();
	}
}
