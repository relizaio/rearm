/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironmentImpl;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.service.AuthorizationService;
import io.reliza.service.AuthorizationService.FreeformKeyVerification;
import io.reliza.service.AuthorizationService.VerifiedProgrammaticKey;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.TeaPublicationService;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublicationState;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishPreview;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaReleaseWithoutSbom;
import io.reliza.service.UserService;

/**
 * Task TPF-257, design test T-887 (unit part), the fetcher half: the four publish mutations carry the optional
 * {@code noSbom} policy into the service request (absent means REFUSE) and authorize before it, and the
 * {@code TeaPublishPreview.withoutSbom} field resolver answers what the service's walk answers for the release.
 */
class TeaPublicationNoSbomFetcherTest {

	/** The four mutations that take the policy: two on the user surface, two on the API key surface. */
	private enum Mutation {
		PUBLISH_USER(TeaPublishMode.PUBLISH, false),
		REPUBLISH_USER(TeaPublishMode.REPUBLISH, false),
		PUBLISH_KEY(TeaPublishMode.PUBLISH, true),
		REPUBLISH_KEY(TeaPublishMode.REPUBLISH, true);

		final TeaPublishMode mode;
		final boolean programmatic;

		Mutation(TeaPublishMode mode, boolean programmatic) {
			this.mode = mode;
			this.programmatic = programmatic;
		}
	}

	private UserService userService;
	private AuthorizationService authorizationService;
	private SharedReleaseService sharedReleaseService;
	private TeaPublicationService teaPublicationService;
	private TeaPublicationDataFetcher fetcher;

	private final UUID org = UUID.randomUUID();
	private UserData ud;
	private ReleaseData rd;

	@BeforeEach
	void wire() {
		userService = mock(UserService.class);
		authorizationService = mock(AuthorizationService.class);
		sharedReleaseService = mock(SharedReleaseService.class);
		teaPublicationService = mock(TeaPublicationService.class);
		fetcher = new TeaPublicationDataFetcher();
		ReflectionTestUtils.setField(fetcher, "userService", userService);
		ReflectionTestUtils.setField(fetcher, "authorizationService", authorizationService);
		ReflectionTestUtils.setField(fetcher, "sharedReleaseService", sharedReleaseService);
		ReflectionTestUtils.setField(fetcher, "teaPublicationService", teaPublicationService);

		ud = mock(UserData.class);
		UUID userUuid = UUID.randomUUID();
		when(ud.getUuid()).thenReturn(userUuid);
		JwtAuthenticationToken auth = mock(JwtAuthenticationToken.class);
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(auth);
		SecurityContextHolder.setContext(context);
		when(userService.getUserDataByAuth(auth)).thenReturn(Optional.of(ud));

		rd = release(org);
	}

	@AfterEach
	void clear() {
		SecurityContextHolder.clearContext();
	}

	private ReleaseData release(UUID releaseOrg) {
		ReleaseData r = new ReleaseData();
		ReflectionTestUtils.setField(r, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(r, "org", releaseOrg);
		ReflectionTestUtils.setField(r, "component", UUID.randomUUID());
		r.setVersion("1.0.0");
		when(sharedReleaseService.getReleaseData(r.getUuid())).thenReturn(Optional.of(r));
		when(sharedReleaseService.getReleaseData(r.getUuid(), releaseOrg)).thenReturn(Optional.of(r));
		return r;
	}

	private TeaPublishResult result() {
		TeaPublicationData p = new TeaPublicationData();
		p.setUuid(UUID.randomUUID());
		p.setOrg(rd.getOrg());
		p.setRelease(rd.getUuid());
		p.setComponent(rd.getComponent());
		p.setComponentType(ComponentType.COMPONENT);
		p.setState(TeaPublicationState.PUBLISHED);
		p.setLatestVersion(1);
		return new TeaPublishResult(p, null, TeaPublishOutcome.PUBLISHED, List.of(), List.of());
	}

	/** The request context the programmatic filter leaves behind, as the existing fetcher test builds it. */
	private static DgsDataFetchingEnvironment programmatic() {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/programmatic/graphql");
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(Map.of()).build(), mock(ApplicationContext.class));
	}

	private static DgsDataFetchingEnvironment sourced(Object source) {
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getSource()).thenReturn(source);
		return dfe;
	}

	/** A FREEFORM key that verifies, in the release's organisation. Returns the who the key's check answers. */
	private WhoUpdated aKeyWithTheFunction() throws RelizaException {
		AuthHeaderParse ahp = AuthHeaderParse.builder().type(ApiTypeEnum.FREEFORM).objUuid(UUID.randomUUID())
				.apiKeyId("key-id").build();
		when(authorizationService.authenticateProgrammaticWithOrg(any(), any()))
				.thenReturn(new ProgrammaticAuthContext(ahp, org));
		when(authorizationService.verifyProgrammaticKey(ahp)).thenReturn(new VerifiedProgrammaticKey(ahp, org));
		WhoUpdated keyWho = WhoUpdated.getApiWhoUpdated(UUID.randomUUID(), "198.51.100.7");
		when(authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(ahp, PermissionFunction.PUBLISH_EXTERNALLY,
				PermissionScope.RELEASE, rd.getUuid(), List.of(rd), CallType.WRITE))
				.thenReturn(new FreeformKeyVerification(keyWho, org, UUID.randomUUID()));
		return keyWho;
	}

	/** A FREEFORM key that verifies but whose function check throws. */
	private void aKeyWithoutTheFunction() throws RelizaException {
		AuthHeaderParse ahp = AuthHeaderParse.builder().type(ApiTypeEnum.FREEFORM).objUuid(UUID.randomUUID())
				.apiKeyId("key-id").build();
		when(authorizationService.authenticateProgrammaticWithOrg(any(), any()))
				.thenReturn(new ProgrammaticAuthContext(ahp, org));
		when(authorizationService.verifyProgrammaticKey(ahp)).thenReturn(new VerifiedProgrammaticKey(ahp, org));
		when(authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(any(), any(), any(), any(), anyCollection(), any()))
				.thenThrow(new AccessDeniedException("FreeForm key not authorized for this resource"));
	}

	private TeaPublishResult call(Mutation m, TeaNoSbomPolicy policy, DgsDataFetchingEnvironment dfe) throws RelizaException {
		return switch (m) {
			case PUBLISH_USER -> fetcher.publishReleaseOnTea(rd.getUuid(), "c", policy);
			case REPUBLISH_USER -> fetcher.republishReleaseOnTea(rd.getUuid(), "c", policy);
			case PUBLISH_KEY -> fetcher.publishReleaseOnTeaProgrammatic(rd.getUuid(), "c", policy, dfe);
			case REPUBLISH_KEY -> fetcher.republishReleaseOnTeaProgrammatic(rd.getUuid(), "c", policy, dfe);
		};
	}

	static Stream<Arguments> everyMutationAndPolicy() {
		return Stream.of(Mutation.values()).flatMap(m -> Stream.of(
				Arguments.of(m, null, TeaNoSbomPolicy.REFUSE),
				Arguments.of(m, TeaNoSbomPolicy.REFUSE, TeaNoSbomPolicy.REFUSE),
				Arguments.of(m, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE)));
	}

	// ------------------------------------------------------------------ the policy reaches the service request

	@ParameterizedTest(name = "{0} with {1} sends {2}")
	@MethodSource("everyMutationAndPolicy")
	void thePolicyReachesTheServiceRequest(Mutation m, TeaNoSbomPolicy sent, TeaNoSbomPolicy expected) throws Exception {
		TeaPublishResult r = result();
		when(teaPublicationService.publish(any())).thenReturn(r);
		if (m.programmatic) aKeyWithTheFunction();

		assertSame(r, call(m, sent, m.programmatic ? programmatic() : null));

		ArgumentCaptor<TeaPublishRequest> req = ArgumentCaptor.forClass(TeaPublishRequest.class);
		verify(teaPublicationService).publish(req.capture());
		assertEquals(expected, req.getValue().noSbom());
		assertEquals(m.mode, req.getValue().mode());
		assertEquals(rd.getUuid(), req.getValue().release());
	}

	// ------------------------------------------------------------------ the policy needs no permission of its own

	@Test
	void aUserWithoutTheFunctionIsRefusedEvenWhenNamingThePolicy() throws Exception {
		when(authorizationService.isUserAuthorizedForObjectGraphQL(any(), eq(PermissionFunction.PUBLISH_EXTERNALLY), any(),
				any(), anyCollection(), any())).thenThrow(new AccessDeniedException("not authorized"));

		assertThrows(AccessDeniedException.class,
				() -> fetcher.publishReleaseOnTea(rd.getUuid(), null, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE));
		assertThrows(AccessDeniedException.class,
				() -> fetcher.republishReleaseOnTea(rd.getUuid(), null, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE));
		verify(teaPublicationService, never()).publish(any());
		verifyNoInteractions(teaPublicationService);
	}

	@Test
	void aKeyWithoutTheFunctionIsRefusedEvenWhenNamingThePolicy() throws Exception {
		aKeyWithoutTheFunction();
		DgsDataFetchingEnvironment dfe = programmatic();

		assertThrows(AccessDeniedException.class, () -> fetcher.publishReleaseOnTeaProgrammatic(rd.getUuid(), null,
				TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE, dfe));
		assertThrows(AccessDeniedException.class, () -> fetcher.republishReleaseOnTeaProgrammatic(rd.getUuid(), null,
				TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE, dfe));
		verify(authorizationService, times(2)).isFreeformKeyAuthorizedForObjectGraphQL(any(),
				eq(PermissionFunction.PUBLISH_EXTERNALLY), any(), any(), anyCollection(), eq(CallType.WRITE));
		verify(teaPublicationService, never()).publish(any());
		verifyNoInteractions(teaPublicationService);
	}

	// ------------------------------------------------------------------ the withoutSbom field resolver

	private static TeaPublishPreview previewOf(UUID release) {
		return new TeaPublishPreview(release, null, false, null, null, null, null, null, null, null, false, 0, null, null,
				List.of(), List.of(), null);
	}

	@Test
	void withoutSbomAnswersWhatTheServiceWalkAnswersForTheRelease() {
		List<TeaReleaseWithoutSbom> rows = List.of(
				new TeaReleaseWithoutSbom(UUID.randomUUID(), "widget", "1.0.0", List.of("default")),
				new TeaReleaseWithoutSbom(UUID.randomUUID(), "gadget", "2.1.0", List.of("default", "full")));
		when(teaPublicationService.releasesWithoutSbom(rd.getUuid())).thenReturn(rows);

		assertSame(rows, fetcher.previewWithoutSbom(sourced(previewOf(rd.getUuid()))));

		verify(teaPublicationService, times(1)).releasesWithoutSbom(rd.getUuid());
		verify(teaPublicationService, times(1)).releasesWithoutSbom(any());
	}

	@Test
	void withoutSbomOfANullSourceIsEmptyAndWalksNothing() {
		assertEquals(List.of(), fetcher.previewWithoutSbom(sourced(null)));

		verifyNoInteractions(teaPublicationService);
	}

	// ------------------------------------------------------------------ the rest of the request (mutation round)

	@ParameterizedTest(name = "{0} is an interactive act with the callers comment")
	@MethodSource("onePolicyPerMutation")
	void theRequestIsAnInteractiveActWithNoGateAndTheCallersComment(Mutation m, TeaNoSbomPolicy sent) throws Exception {
		when(teaPublicationService.publish(any())).thenReturn(result());
		if (m.programmatic) aKeyWithTheFunction();

		call(m, sent, m.programmatic ? programmatic() : null);

		ArgumentCaptor<TeaPublishRequest> req = ArgumentCaptor.forClass(TeaPublishRequest.class);
		verify(teaPublicationService).publish(req.capture());
		assertEquals(io.reliza.service.TeaPublicationService.TeaActLane.INTERACTIVE, req.getValue().lane());
		assertEquals(null, req.getValue().gate());
		assertEquals("c", req.getValue().comment());
	}

	static Stream<Arguments> onePolicyPerMutation() {
		return Stream.of(Mutation.values()).map(m -> Arguments.of(m, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE));
	}

	@Test
	void withoutSbomOfAPreviewNamingNoReleaseIsEmptyAndWalksNothing() {
		assertEquals(List.of(), fetcher.previewWithoutSbom(sourced(previewOf(null))));

		verifyNoInteractions(teaPublicationService);
	}
}
