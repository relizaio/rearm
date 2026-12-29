/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InOrder;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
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
import io.reliza.exceptions.SubmissionRefusedException;
import io.reliza.model.ComponentData;
import io.reliza.model.FdaDecision;
import io.reliza.model.FdaDocumentationLevel;
import io.reliza.model.FdaSubmissionType;
import io.reliza.model.NewVersionReason;
import io.reliza.model.PackageKind;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseUpdateAction;
import io.reliza.model.ReleaseData.ReleaseUpdateEvent;
import io.reliza.model.ReleaseData.ReleaseUpdateScope;
import io.reliza.model.SubmissionActData;
import io.reliza.model.SubmissionActKind;
import io.reliza.model.SubmissionActResult;
import io.reliza.model.SubmissionData;
import io.reliza.model.SubmissionData.VersionState;
import io.reliza.model.SubmissionDraftData;
import io.reliza.model.SubmissionPreview;
import io.reliza.model.SubmissionRefusal;
import io.reliza.model.SubmissionState;
import io.reliza.model.SubmissionVersionData;
import io.reliza.model.TimelineEntryKind;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.service.AuthorizationService;
import io.reliza.service.AuthorizationService.VerifiedProgrammaticKey;
import io.reliza.service.GetComponentService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.SubmissionHook;
import io.reliza.service.UserService;

/**
 * Task TEA-35, design 4.4 case 10 (M-1, M-2 unit half): the shared fetcher, with the hook present and
 * absent (the CE stub). Root fields read their object by uuid, answer "not found" outside the caller's
 * organization, check, then call the hook with the object's organization; the four child resolvers make
 * no check of their own.
 */
class SubmissionDataFetcherTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final UUID FOREIGN_ORG = UUID.randomUUID();

	private SubmissionDataFetcher fetcher;
	private UserService userService;
	private AuthorizationService auth;
	private SharedReleaseService shared;
	private GetComponentService components;
	private SubmissionHook hook;
	private UserData ud;
	private ReleaseData rd;
	private ComponentData cd;
	private SubmissionData head;

	@BeforeEach
	void rig() {
		fetcher = new SubmissionDataFetcher();
		userService = mock(UserService.class);
		auth = mock(AuthorizationService.class);
		shared = mock(SharedReleaseService.class);
		components = mock(GetComponentService.class);
		hook = mock(SubmissionHook.class);
		ReflectionTestUtils.setField(fetcher, "userService", userService);
		ReflectionTestUtils.setField(fetcher, "authorizationService", auth);
		ReflectionTestUtils.setField(fetcher, "sharedReleaseService", shared);
		ReflectionTestUtils.setField(fetcher, "getComponentService", components);
		ReflectionTestUtils.setField(fetcher, "hook", hook);
		ud = mock(UserData.class);
		when(ud.isInOrganization(ORG)).thenReturn(true);
		cd = new ComponentData();
		cd.setUuid(UUID.randomUUID());
		cd.setOrg(ORG);
		cd.setName("Widget Pro");
		rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(rd, "org", ORG);
		ReflectionTestUtils.setField(rd, "component", cd.getUuid());
		rd.setVersion("1.2.0");
		when(shared.getReleaseData(rd.getUuid())).thenReturn(Optional.of(rd));
		when(shared.getReleaseData(rd.getUuid(), ORG)).thenReturn(Optional.of(rd));
		when(shared.getReleaseDataLight(rd.getUuid())).thenReturn(Optional.of(rd));
		when(components.getComponentData(cd.getUuid())).thenReturn(Optional.of(cd));
		when(components.getComponentData(cd.getUuid(), ORG)).thenReturn(Optional.of(cd));
		head = new SubmissionData();
		head.setUuid(UUID.randomUUID());
		head.setOrg(ORG);
		head.setRelease(rd.getUuid());
		head.setComponent(cd.getUuid());
		head.setKind(PackageKind.FDA_PREMARKET);
		head.setLatestVersion(2);
		when(hook.getSubmission(head.getUuid())).thenReturn(Optional.of(head));
	}

	@AfterEach
	void clear() {
		SecurityContextHolder.clearContext();
	}

	private void denyEverything() throws RelizaException {
		doThrow(new AccessDeniedException("Not authorized")).when(auth).isUserAuthorizedForObjectGraphQL(any(), any(),
				any(), any(), anyList(), any());
		doThrow(new AccessDeniedException("Not authorized")).when(auth).isFreeformKeyAuthorizedForObjectGraphQL(any(),
				any(), any(), any(), anyList(), any());
	}

	private ReleaseData foreignRelease() {
		ReleaseData f = new ReleaseData();
		ReflectionTestUtils.setField(f, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(f, "org", FOREIGN_ORG);
		ReflectionTestUtils.setField(f, "component", UUID.randomUUID());
		when(shared.getReleaseData(f.getUuid())).thenReturn(Optional.of(f));
		return f;
	}

	/** FDAW-93 3.3 item 8: a draft of the rig's release in the organization, as the mocked hook answers it. */
	private SubmissionDraftData draft() {
		SubmissionDraftData d = new SubmissionDraftData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(ORG);
		d.setRelease(rd.getUuid());
		d.setComponent(cd.getUuid());
		d.setKind(PackageKind.FDA_PREMARKET);
		when(hook.getDraft(d.getUuid())).thenReturn(Optional.of(d));
		return d;
	}

	private static void notFound(String what, org.junit.jupiter.api.function.Executable e) {
		RelizaException ex = assertThrows(RelizaException.class, e);
		assertTrue(ex.getMessage().startsWith(what + " not found: "), ex.getMessage());
	}

	// ------------------------------------------------------------------ hook present

	@Test
	void releaseKeyedReadsCheckTheReleaseThenCallTheHookWithItsOrganization() throws Exception {
		when(hook.listOfRelease(ORG, rd.getUuid())).thenReturn(List.of(head));
		assertEquals(List.of(head), fetcher.submissionsOfRelease(ud, rd.getUuid()));
		verify(auth).isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				rd.getUuid(), List.of(rd), CallType.READ);
		verify(hook).listOfRelease(ORG, rd.getUuid());
	}

	@Test
	void aMissingOrForeignObjectIsNotFoundBeforeAnyCheckOrHookAct() throws Exception {
		notFound("Release", () -> fetcher.submissionsOfRelease(ud, UUID.randomUUID()));
		notFound("Release", () -> fetcher.submissionsOfRelease(ud, foreignRelease().getUuid()));
		notFound("Release", () -> fetcher.startDraft(ud, foreignRelease().getUuid(), PackageKind.FDA_PREMARKET,
				NewVersionReason.FIRST_VERSION, null, null, null));
		notFound("Release", () -> fetcher.submissionPreview(ud, UUID.randomUUID(), PackageKind.FDA_PREMARKET));
		notFound("Component", () -> fetcher.submissionsOfComponent(ud, UUID.randomUUID(), null, null));
		ComponentData fc = new ComponentData();
		fc.setUuid(UUID.randomUUID());
		fc.setOrg(FOREIGN_ORG);
		when(components.getComponentData(fc.getUuid())).thenReturn(Optional.of(fc));
		notFound("Component", () -> fetcher.submissionsOfComponent(ud, fc.getUuid(), null, null));
		notFound("Submission", () -> fetcher.submission(ud, UUID.randomUUID()));
		SubmissionData foreign = new SubmissionData();
		foreign.setUuid(UUID.randomUUID());
		foreign.setOrg(FOREIGN_ORG);
		when(hook.getSubmission(foreign.getUuid())).thenReturn(Optional.of(foreign));
		notFound("Submission", () -> fetcher.submission(ud, foreign.getUuid()));
		notFound("Submission", () -> fetcher.submissionVersion(ud, foreign.getUuid(), 1));
		notFound("Submission", () -> fetcher.cancelSubmission(ud, foreign.getUuid(), "r"));
		verifyNoInteractions(auth);
		verify(hook, never()).startDraft(any(), any(), any(), any(), any(), any(), any());
		verify(hook, never()).finalizeDraft(any(), anyInt(), any());
		verify(hook, never()).cancelSubmission(any(), any(), any(), any());
		verify(hook, never()).listOfRelease(any(), any());
		verify(hook, never()).listOfComponent(any(), any(), any(), any());
	}

	/**
	 * FDAW-173 T-8: Change reason is a draft act: a caller without WRITE on the draft's component (a read-only member)
	 * is refused by that check before the hook; a missing draft or one of another organization is "Draft not found".
	 */
	@Test
	void theReasonChangeChecksTheComponentWriteBeforeTheHook() throws Exception {
		UUID d = draft().getUuid();
		when(hook.changeDraftReason(any(), anyInt(), any(), any(), any())).thenReturn(null);
		fetcher.changeDraftReason(ud, d, 3, NewVersionReason.OTHER, "b");
		verify(auth).isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.COMPONENT,
				cd.getUuid(), List.of(cd), CallType.WRITE);
		verify(hook).changeDraftReason(eq(d), eq(3), eq(NewVersionReason.OTHER), eq("b"), any());

		clearInvocations(hook);
		denyEverything();
		assertThrows(AccessDeniedException.class, () -> fetcher.changeDraftReason(ud, d, 3, NewVersionReason.OTHER, "b"));
		SubmissionDraftData foreign = draft();
		foreign.setOrg(FOREIGN_ORG);
		for (UUID x : List.of(UUID.randomUUID(), foreign.getUuid())) {
			SubmissionRefusedException e = assertThrows(SubmissionRefusedException.class,
					() -> fetcher.changeDraftReason(ud, x, 3, NewVersionReason.OTHER, "b"));
			assertEquals(SubmissionRefusal.DRAFT_NOT_FOUND, e.reason());
			assertEquals("Draft not found", e.getMessage());
		}
		verify(hook, never()).changeDraftReason(any(), anyInt(), any(), any(), any());
	}

	/** FDAW-230 T-6: as the reason change; the component WRITE check runs before the hook, and nothing else reaches it. */
	@Test
	void theDocumentationLevelChangeChecksTheComponentWriteBeforeTheHook() throws Exception {
		UUID d = draft().getUuid();
		when(hook.changeDraftDocumentationLevel(any(), anyInt(), any(), any())).thenReturn(null);
		fetcher.changeDraftDocumentationLevel(ud, d, 3, FdaDocumentationLevel.ENHANCED);
		InOrder order = inOrder(auth, hook);
		order.verify(auth).isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.COMPONENT,
				cd.getUuid(), List.of(cd), CallType.WRITE);
		order.verify(hook).changeDraftDocumentationLevel(eq(d), eq(3), eq(FdaDocumentationLevel.ENHANCED), any());
		// null clears: it reaches the hook as null
		fetcher.changeDraftDocumentationLevel(ud, d, 4, null);
		verify(hook).changeDraftDocumentationLevel(eq(d), eq(4), isNull(), any());

		clearInvocations(hook);
		denyEverything();
		assertThrows(AccessDeniedException.class,
				() -> fetcher.changeDraftDocumentationLevel(ud, d, 3, FdaDocumentationLevel.BASIC));
		SubmissionDraftData foreign = draft();
		foreign.setOrg(FOREIGN_ORG);
		for (UUID x : List.of(UUID.randomUUID(), foreign.getUuid())) {
			SubmissionRefusedException e = assertThrows(SubmissionRefusedException.class,
					() -> fetcher.changeDraftDocumentationLevel(ud, x, 3, FdaDocumentationLevel.BASIC));
			assertEquals(SubmissionRefusal.DRAFT_NOT_FOUND, e.reason());
			assertEquals("Draft not found", e.getMessage());
		}
		verify(hook, never()).changeDraftDocumentationLevel(any(), anyInt(), any(), any());

		ReflectionTestUtils.setField(fetcher, "hook", null);
		SubmissionRefusedException e = assertThrows(SubmissionRefusedException.class,
				() -> fetcher.changeDraftDocumentationLevel(ud, d, 3, FdaDocumentationLevel.BASIC));
		assertEquals(SubmissionRefusal.EDITION_UNSUPPORTED, e.reason());
		assertEquals("regulatory submissions are a ReARM Pro feature", e.getMessage());
	}

	@Test
	void anUnauthorizedCallerIsDeniedWithNoHookAct() throws Exception {
		denyEverything();
		assertThrows(AccessDeniedException.class, () -> fetcher.submissionsOfRelease(ud, rd.getUuid()));
		assertThrows(AccessDeniedException.class, () -> fetcher.submissionsOfComponent(ud, cd.getUuid(), null, null));
		assertThrows(AccessDeniedException.class, () -> fetcher.submission(ud, head.getUuid()));
		assertThrows(AccessDeniedException.class, () -> fetcher.submissionVersion(ud, head.getUuid(), 1));
		assertThrows(AccessDeniedException.class,
				() -> fetcher.submissionPreview(ud, rd.getUuid(), PackageKind.FDA_PREMARKET));
		assertThrows(AccessDeniedException.class, () -> fetcher.startDraft(ud, rd.getUuid(), PackageKind.FDA_PREMARKET,
				NewVersionReason.FIRST_VERSION, null, null, null));
		UUID d = draft().getUuid();
		assertThrows(AccessDeniedException.class, () -> fetcher.finalizeDraft(ud, d, 2));
		assertThrows(AccessDeniedException.class, () -> fetcher.cancelSubmission(ud, head.getUuid(), "r"));
		verify(hook, never()).startDraft(any(), any(), any(), any(), any(), any(), any());
		verify(hook, never()).finalizeDraft(any(), anyInt(), any());
		verify(hook, never()).cancelSubmission(any(), any(), any(), any());
		verify(hook, never()).preview(any(), any());
		verify(hook, never()).getVersion(any(), any(), anyInt());
		verify(hook, never()).listOfRelease(any(), any());
	}

	@Test
	void theActsNeedWriteOnTheComponentAndGetTheObjectsOrganization() throws Exception {
		SubmissionActResult res = new SubmissionActResult(head, null, null, null);
		when(hook.startDraft(eq(rd.getUuid()), eq(PackageKind.FDA_PREMARKET), eq(NewVersionReason.CORRECTION), eq("r"),
				isNull(), isNull(), any())).thenReturn(res);
		assertSame(res, fetcher.startDraft(ud, rd.getUuid(), PackageKind.FDA_PREMARKET, NewVersionReason.CORRECTION, "r",
				null, null));
		SubmissionDraftData d = draft();
		fetcher.finalizeDraft(ud, d.getUuid(), 2);
		fetcher.cancelSubmission(ud, head.getUuid(), "done");
		verify(auth, times(3)).isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.WRITE);
		verify(hook).finalizeDraft(eq(d.getUuid()), eq(2), any());
		verify(hook).cancelSubmission(eq(ORG), eq(head.getUuid()), eq("done"), any());
	}

	@Test
	void aRefusalPropagates() throws Exception {
		SubmissionRefusedException refused = new SubmissionRefusedException(SubmissionRefusal.ALREADY_SUBMITTED,
				rd.getUuid(), "Release x: use resubmit");
		when(hook.startDraft(any(), any(), any(), any(), any(), any(), any())).thenThrow(refused);
		assertSame(refused, assertThrows(SubmissionRefusedException.class, () -> fetcher.startDraft(ud, rd.getUuid(),
				PackageKind.FDA_PREMARKET, NewVersionReason.FIRST_VERSION, null, null, null)));
	}

	// ------------------------------------------------------------------ FDAW-10 row 11: the four acts on a Sent version

	/** The four verbs of FDAW-10 3.2 on {@code submission} by {@code user}, each with its own arguments. */
	private List<Executable> sentVerbs(UserData user, UUID submission) {
		return List.of(
				() -> fetcher.recordSubmissionSent(user, submission, 2, "2026-11-15", FdaSubmissionType.PMA, "K263456"),
				() -> fetcher.addFdaNumber(user, submission, "K263456", "why"),
				() -> fetcher.addTimelineEntry(user, submission, TimelineEntryKind.DECISION, "2026-11-15",
						FdaDecision.CLEARED, "note"),
				() -> fetcher.withdrawSubmission(user, submission, "2026-11-15", "pulled"));
	}

	private void verifyNoSentVerbReachedTheHook() throws Exception {
		verify(hook, never()).recordSubmissionSent(any(), any(), anyInt(), any(), any(), any(), any());
		verify(hook, never()).addFdaNumber(any(), any(), any(), any(), any());
		verify(hook, never()).addTimelineEntry(any(), any(), any(), any(), any(), any(), any());
		verify(hook, never()).withdrawSubmission(any(), any(), any(), any(), any());
	}

	@Test
	void withoutAHookTheFourSentVerbsAnswerUnsupported() throws Exception {
		ReflectionTestUtils.setField(fetcher, "hook", null);
		for (Executable verb : sentVerbs(ud, head.getUuid())) {
			SubmissionRefusedException e = assertThrows(SubmissionRefusedException.class, verb);
			assertEquals(SubmissionRefusal.EDITION_UNSUPPORTED, e.reason());
			assertEquals("regulatory submissions are a ReARM Pro feature", e.getMessage());
		}
		verifyNoInteractions(auth, shared, components);
	}

	@Test
	void theFourSentVerbsAnswerNotFoundForAForeignHeadAndAreDeniedToAReader() throws Exception {
		SubmissionData foreign = new SubmissionData();
		foreign.setUuid(UUID.randomUUID());
		foreign.setOrg(FOREIGN_ORG);
		foreign.setComponent(UUID.randomUUID());
		when(hook.getSubmission(foreign.getUuid())).thenReturn(Optional.of(foreign));
		for (Executable verb : sentVerbs(ud, foreign.getUuid())) notFound("Submission", verb);
		for (Executable verb : sentVerbs(ud, UUID.randomUUID())) notFound("Submission", verb);
		verifyNoInteractions(auth);
		denyEverything();
		for (Executable verb : sentVerbs(ud, head.getUuid())) assertThrows(AccessDeniedException.class, verb);
		verify(auth, times(4)).isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.WRITE);
		verifyNoSentVerbReachedTheHook();
	}

	@Test
	void aWriterReachesTheHookWithTheHeadsOrganizationAndUuidOnly() throws Throwable {
		for (Executable verb : sentVerbs(ud, head.getUuid())) verb.execute();
		verify(auth, times(4)).isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.WRITE);
		verify(hook).recordSubmissionSent(eq(ORG), eq(head.getUuid()), eq(2), eq("2026-11-15"),
				eq(FdaSubmissionType.PMA), eq("K263456"), any());
		verify(hook).addFdaNumber(eq(ORG), eq(head.getUuid()), eq("K263456"), eq("why"), any());
		verify(hook).addTimelineEntry(eq(ORG), eq(head.getUuid()), eq(TimelineEntryKind.DECISION), eq("2026-11-15"),
				eq(FdaDecision.CLEARED), eq("note"), any());
		verify(hook).withdrawSubmission(eq(ORG), eq(head.getUuid()), eq("2026-11-15"), eq("pulled"), any());
		// no argument names an organization, a release or a component: the head's org and uuid come from the row
		for (Method m : SubmissionHook.class.getMethods()) {
			if (!Set.of("recordSubmissionSent", "addFdaNumber", "addTimelineEntry", "withdrawSubmission")
					.contains(m.getName())) continue;
			assertEquals(UUID.class, m.getParameterTypes()[0], m.getName() + ": the org first");
			assertEquals(UUID.class, m.getParameterTypes()[1], m.getName() + ": the head second");
			assertEquals(2, Arrays.stream(m.getParameterTypes()).filter(UUID.class::equals).count(),
					m.getName() + ": no other uuid");
		}
	}

	@Test
	void theComponentListThePreviewAndTheSinglesUseTheirScopes() throws Exception {
		fetcher.submissionsOfComponent(ud, cd.getUuid(), PackageKind.FDA_PREMARKET, SubmissionState.FINAL);
		verify(auth).isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.COMPONENT,
				cd.getUuid(), List.of(cd), CallType.READ);
		verify(hook).listOfComponent(ORG, cd.getUuid(), PackageKind.FDA_PREMARKET, SubmissionState.FINAL);
		fetcher.submissionPreview(ud, rd.getUuid(), PackageKind.FDA_PREMARKET);
		verify(hook).preview(rd.getUuid(), PackageKind.FDA_PREMARKET);
		SubmissionVersionData v = new SubmissionVersionData();
		when(hook.getVersion(ORG, head.getUuid(), 1)).thenReturn(Optional.of(v));
		assertSame(head, fetcher.submission(ud, head.getUuid()));
		assertSame(v, fetcher.submissionVersion(ud, head.getUuid(), 1));
		verify(auth, times(2)).isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.RELEASE, rd.getUuid(), List.of(rd), CallType.READ);
	}

	@Test
	void theChildResolversMakeNoCheckAndCallTheHookWithTheParent() {
		fetcher.submissionsOf(rd);
		verify(hook).listOfRelease(ORG, rd.getUuid());
		fetcher.versionsOf(head);
		verify(hook).listVersions(ORG, head.getUuid());
		assertEquals(new SubmissionLatestDataLoader.Key(ORG, head.getUuid(), 2), fetcher.latestKeyOf(head));
		verify(hook, never()).getVersion(any(), any(), anyInt());
		assertEquals("1.2.0", fetcher.releaseVersionOf(head));
		cd.setType(ComponentData.ComponentType.PRODUCT);
		when(hook.regulatoryKindsOfComponent(cd)).thenReturn(List.of(PackageKind.FDA_PREMARKET));
		assertEquals(List.of(PackageKind.FDA_PREMARKET), fetcher.regulatoryKindsOf(cd));
		verify(hook).regulatoryKindsOfComponent(cd);
		SubmissionData empty = new SubmissionData();
		empty.setUuid(UUID.randomUUID());
		empty.setOrg(ORG);
		assertNull(fetcher.latestKeyOf(empty), "no version yet");
		assertNull(fetcher.latestKeyOf(null));
		verify(hook, never()).getVersion(ORG, empty.getUuid(), 0);
		verifyNoInteractions(auth);
	}

	/**
	 * FDAW-8 T-14: versionStates and acts are children of a head the caller already read. They resolve
	 * from the head and the hook with no check of their own; a reader of another component is refused by
	 * the root's RELEASE READ before any child, so the act record is never read for them.
	 */
	@Test
	void theVersionStatesAndTheActsResolveFromTheHeadAndTheHook() throws Exception {
		head.setState(SubmissionState.FINAL);
		SubmissionActData act = new SubmissionActData();
		act.setKind(SubmissionActKind.FINALIZE);
		when(hook.listActs(ORG, head.getUuid())).thenReturn(List.of(act));
		assertEquals(List.of(new VersionState(1, SubmissionState.SUPERSEDED, 2, null, null, null),
				new VersionState(2, SubmissionState.FINAL, null, null, null, null)), fetcher.versionStatesOf(head));
		assertEquals(List.of(act), fetcher.actsOf(head));
		verify(hook).listActs(ORG, head.getUuid());
		verifyNoInteractions(auth);
	}

	@Test
	void aReaderOfAnotherComponentIsRefusedBeforeTheActsAreRead() throws Exception {
		denyEverything();
		assertThrows(AccessDeniedException.class, () -> fetcher.submission(ud, head.getUuid()));
		verify(hook, never()).listActs(any(), any());
	}

	@Test
	void theProgrammaticFieldsVerifyTheKeyBeforeReadingAnything() throws Exception {
		SubmissionDataFetcher spied = spy(fetcher);
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		doThrow(new AccessDeniedException("Invalid authorization")).when(spied).verifiedKey(any(), any());
		assertThrows(AccessDeniedException.class, () -> spied.submissionsOfReleaseProgrammatic(rd.getUuid(), dfe));
		assertThrows(AccessDeniedException.class,
				() -> spied.submissionsOfComponentProgrammatic(cd.getUuid(), null, null, dfe));
		assertThrows(AccessDeniedException.class, () -> spied.submissionProgrammatic(head.getUuid(), dfe));
		assertThrows(AccessDeniedException.class, () -> spied.submissionVersionProgrammatic(head.getUuid(), 1, dfe));
		verifyNoInteractions(shared, components, hook);
	}

	@Test
	void aKeyReadsInItsOwnOrganizationOnly() throws Exception {
		AuthHeaderParse ahp = mock(AuthHeaderParse.class);
		VerifiedProgrammaticKey key = new VerifiedProgrammaticKey(ahp, ORG);
		VerifiedProgrammaticKey foreignKey = new VerifiedProgrammaticKey(ahp, FOREIGN_ORG);
		fetcher.submissionsOfReleaseForKey(key, rd.getUuid());
		verify(auth).isFreeformKeyAuthorizedForObjectGraphQL(ahp, PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				rd.getUuid(), List.of(rd), CallType.READ);
		verify(hook).listOfRelease(ORG, rd.getUuid());
		fetcher.submissionsOfComponentForKey(key, cd.getUuid(), null, null);
		verify(auth).isFreeformKeyAuthorizedForObjectGraphQL(ahp, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.READ);
		assertSame(head, fetcher.submissionForKey(key, head.getUuid()));
		notFound("Release", () -> fetcher.submissionsOfReleaseForKey(foreignKey, rd.getUuid()));
		notFound("Component", () -> fetcher.submissionsOfComponentForKey(foreignKey, cd.getUuid(), null, null));
		notFound("Submission", () -> fetcher.submissionForKey(foreignKey, head.getUuid()));
		notFound("Submission", () -> fetcher.submissionVersionForKey(foreignKey, head.getUuid(), 1));
		verify(hook, never()).getVersion(any(), any(), anyInt());
	}

	/** Design 3.7 for the two programmatic singles: the key's READ on the head's release, then the hook. */
	@Test
	void aKeyWithoutReadOnTheHeadsReleaseIsDeniedOnBothSinglesWithNoVersionRead() throws Exception {
		AuthHeaderParse ahp = mock(AuthHeaderParse.class);
		VerifiedProgrammaticKey key = new VerifiedProgrammaticKey(ahp, ORG);
		SubmissionVersionData v = new SubmissionVersionData();
		when(hook.getVersion(ORG, head.getUuid(), 1)).thenReturn(Optional.of(v));
		assertSame(head, fetcher.submissionForKey(key, head.getUuid()));
		assertSame(v, fetcher.submissionVersionForKey(key, head.getUuid(), 1));
		verify(auth, times(2)).isFreeformKeyAuthorizedForObjectGraphQL(ahp, PermissionFunction.RESOURCE,
				PermissionScope.RELEASE, rd.getUuid(), List.of(rd), CallType.READ);

		clearInvocations(hook);
		denyEverything();
		assertThrows(AccessDeniedException.class, () -> fetcher.submissionForKey(key, head.getUuid()));
		assertThrows(AccessDeniedException.class, () -> fetcher.submissionVersionForKey(key, head.getUuid(), 1));
		verify(hook, never()).getVersion(any(), any(), anyInt());
	}

	/** The request context the programmatic filter leaves behind, as the TEA fetcher tests build it. */
	private static DgsDataFetchingEnvironment programmatic() {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/programmatic/graphql");
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(Map.of()).build(), mock(ApplicationContext.class));
	}

	private VerifiedProgrammaticKey keyOfTheRequest() throws Exception {
		AuthHeaderParse ahp = mock(AuthHeaderParse.class);
		when(auth.authenticateProgrammaticWithOrg(any(), any()))
				.thenReturn(new ProgrammaticAuthContext(ahp, ORG));
		VerifiedProgrammaticKey key = new VerifiedProgrammaticKey(ahp, ORG);
		when(auth.verifyProgrammaticKey(ahp)).thenReturn(key);
		return key;
	}

	/** Design 3.7 (TPF-17 order): credential, key, then the system state for a read; nothing is read when it refuses. */
	@Test
	void aKeyFieldChecksTheSystemStateForAReadAndReadsNothingWhenItRefuses() throws Exception {
		VerifiedProgrammaticKey key = keyOfTheRequest();
		DgsDataFetchingEnvironment dfe = programmatic();
		assertSame(key, fetcher.verifiedKey(dfe, CallType.READ));
		InOrder inOrder = inOrder(auth);
		inOrder.verify(auth).authenticateProgrammaticWithOrg(any(), any());
		inOrder.verify(auth).verifyProgrammaticKey(key.principal());
		inOrder.verify(auth).validateSystemOperational(CallType.READ);

		doThrow(new RelizaException("the system is locked")).when(auth).validateSystemOperational(any());
		for (Executable field : List.<Executable>of(
				() -> fetcher.submissionsOfReleaseProgrammatic(rd.getUuid(), dfe),
				() -> fetcher.submissionsOfComponentProgrammatic(cd.getUuid(), null, null, dfe),
				() -> fetcher.submissionProgrammatic(head.getUuid(), dfe),
				() -> fetcher.submissionVersionProgrammatic(head.getUuid(), 1, dfe))) {
			assertEquals("the system is locked", assertThrows(RelizaException.class, field).getMessage());
		}
		verify(auth, times(5)).validateSystemOperational(CallType.READ);
		verifyNoInteractions(shared, components, hook);
	}

	@Test
	void theKeysComponentListPassesTheKindAndStateFilters() throws Exception {
		keyOfTheRequest();
		DgsDataFetchingEnvironment dfe = programmatic();
		when(hook.listOfComponent(ORG, cd.getUuid(), PackageKind.FDA_PREMARKET, SubmissionState.CANCELLED))
				.thenReturn(List.of(head));
		assertEquals(List.of(head), fetcher.submissionsOfComponentProgrammatic(cd.getUuid(), PackageKind.FDA_PREMARKET,
				SubmissionState.CANCELLED, dfe));
		fetcher.submissionsOfComponentProgrammatic(cd.getUuid(), null, null, dfe);
		verify(hook).listOfComponent(ORG, cd.getUuid(), PackageKind.FDA_PREMARKET, SubmissionState.CANCELLED);
		verify(hook).listOfComponent(ORG, cd.getUuid(), null, null);
	}

	// ------------------------------------------------------------------ hook absent (CE)

	@Test
	void withoutAHookReleaseAndComponentKeyedFieldsStillCheckThenAnswerTheStub() throws Exception {
		ReflectionTestUtils.setField(fetcher, "hook", null);
		assertEquals(List.of(), fetcher.submissionsOfRelease(ud, rd.getUuid()));
		assertEquals(List.of(), fetcher.submissionsOfComponent(ud, cd.getUuid(), null, null));
		SubmissionPreview p = fetcher.submissionPreview(ud, rd.getUuid(), PackageKind.FDA_PREMARKET);
		assertFalse(p.canSubmit());
		assertEquals(SubmissionRefusal.EDITION_UNSUPPORTED, p.refusal());
		assertEquals(0, p.nextVersion());
		assertTrue(p.plan().isEmpty());
		SubmissionRefusedException e = assertThrows(SubmissionRefusedException.class, () -> fetcher.startDraft(ud,
				rd.getUuid(), PackageKind.FDA_PREMARKET, NewVersionReason.FIRST_VERSION, null, null, null));
		assertEquals(SubmissionRefusal.EDITION_UNSUPPORTED, e.reason());
		assertEquals(rd.getUuid(), e.release());
		assertTrue(e.getMessage().contains("regulatory submissions are a ReARM Pro feature"), e.getMessage());
		AuthHeaderParse ahp = mock(AuthHeaderParse.class);
		assertEquals(List.of(), fetcher.submissionsOfReleaseForKey(new VerifiedProgrammaticKey(ahp, ORG), rd.getUuid()));
		assertEquals(List.of(), fetcher.submissionsOfComponentForKey(new VerifiedProgrammaticKey(ahp, ORG), cd.getUuid(),
				null, null));

		notFound("Release", () -> fetcher.submissionsOfRelease(ud, foreignRelease().getUuid()));
		denyEverything();
		assertThrows(AccessDeniedException.class, () -> fetcher.submissionsOfRelease(ud, rd.getUuid()));
		assertThrows(AccessDeniedException.class, () -> fetcher.submissionsOfComponent(ud, cd.getUuid(), null, null));
		assertThrows(AccessDeniedException.class,
				() -> fetcher.submissionPreview(ud, rd.getUuid(), PackageKind.FDA_PREMARKET));
		assertThrows(AccessDeniedException.class, () -> fetcher.startDraft(ud, rd.getUuid(), PackageKind.FDA_PREMARKET,
				NewVersionReason.FIRST_VERSION, null, null, null));
		assertThrows(AccessDeniedException.class,
				() -> fetcher.submissionsOfReleaseForKey(new VerifiedProgrammaticKey(ahp, ORG), rd.getUuid()));
	}

	@Test
	void withoutAHookSubmissionKeyedFieldsAnswerAfterAuthenticationAlone() throws Exception {
		ReflectionTestUtils.setField(fetcher, "hook", null);
		doReturn(Optional.of(ud)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("tea-35").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
		assertNull(fetcher.submission(head.getUuid()));
		assertNull(fetcher.submissionVersion(head.getUuid(), 1));
		for (SubmissionRefusedException e : List.of(
				assertThrows(SubmissionRefusedException.class, () -> fetcher.cancelSubmission(head.getUuid(), "r")))) {
			assertEquals(SubmissionRefusal.EDITION_UNSUPPORTED, e.reason());
			assertNull(e.release());
			assertEquals("regulatory submissions are a ReARM Pro feature", e.getMessage());
		}
		VerifiedProgrammaticKey key = new VerifiedProgrammaticKey(mock(AuthHeaderParse.class), ORG);
		assertNull(fetcher.submissionForKey(key, head.getUuid()));
		assertNull(fetcher.submissionVersionForKey(key, head.getUuid(), 1));
		verify(userService, times(3)).getUserDataByAuth(any());
		verifyNoInteractions(auth, shared, components);
	}

	@Test
	void withoutAHookTheChildResolversAnswerEmptyWithNoCheckAndNoRead() {
		ReflectionTestUtils.setField(fetcher, "hook", null);
		assertEquals(List.of(), fetcher.submissionsOf(rd));
		assertEquals(List.of(), fetcher.versionsOf(head));
		assertNull(fetcher.latestKeyOf(head));
		assertNull(fetcher.releaseVersionOf(head));
		assertEquals(List.of(), fetcher.versionStatesOf(head));
		assertEquals(List.of(), fetcher.actsOf(head));
		assertEquals(List.of(), fetcher.regulatoryKindsOf(cd));
		verifyNoInteractions(auth, shared, components);
	}

	// ------------------------------------------------------------------ FDAW-29 rows 9 and 15

	@Test
	void withoutAHookTheDraftVerbsAnswerUnsupportedAfterWhatTheyCanCheck() throws Exception {
		ReflectionTestUtils.setField(fetcher, "hook", null);
		UUID draft = UUID.randomUUID();
		SubmissionRefusedException start = assertThrows(SubmissionRefusedException.class, () -> fetcher.startDraft(ud,
				rd.getUuid(), PackageKind.FDA_PREMARKET, NewVersionReason.FIRST_VERSION, null, UUID.randomUUID(), 1));
		assertEquals(SubmissionRefusal.EDITION_UNSUPPORTED, start.reason());
		verify(auth).isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.COMPONENT,
				cd.getUuid(), List.of(cd), CallType.WRITE);
		for (Executable verb : List.<Executable>of(
				() -> fetcher.discardDraft(ud, draft, "r"), () -> fetcher.confirmDraft(ud, draft, 0),
				() -> fetcher.finalizeDraft(ud, draft, 0),
				() -> fetcher.returnDraftToEditing(ud, draft, "r"),
				() -> fetcher.changeDraftReason(ud, draft, 0, NewVersionReason.OTHER, "r"),
				() -> fetcher.cancelSubmission(ud, head.getUuid(), "r"))) {
			assertEquals(SubmissionRefusal.EDITION_UNSUPPORTED,
					assertThrows(SubmissionRefusedException.class, verb).reason());
		}
		assertNull(fetcher.draft(ud, draft));
		assertEquals(List.of(), fetcher.draftsOf(rd));
		assertEquals(List.of(), fetcher.submissionsOf(rd));
	}

	/** FDAW-30 row 20 (FDAW-53): without a hook the Rebuild request answers unsupported before any draft read. */
	@Test
	void withoutAHookTheRebuildRequestAnswersUnsupportedBeforeAnyDraftLookup() {
		ReflectionTestUtils.setField(fetcher, "hook", null);
		SubmissionRefusedException e = assertThrows(SubmissionRefusedException.class,
				() -> fetcher.rebuildDraft(ud, UUID.randomUUID()));
		assertEquals(SubmissionRefusal.EDITION_UNSUPPORTED, e.reason());
		verifyNoInteractions(auth, shared, components);
	}

	@Test
	void withoutAHookADeniedCallerIsRefusedBeforeStartAnswers() throws Exception {
		ReflectionTestUtils.setField(fetcher, "hook", null);
		denyEverything();
		assertThrows(AccessDeniedException.class, () -> fetcher.startDraft(ud, rd.getUuid(), PackageKind.FDA_PREMARKET,
				NewVersionReason.FIRST_VERSION, null, null, null));
	}

	private static void signedIn() {
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("fdaw-29").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
	}

	private static void signedInAs(Authentication a) {
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(a);
		SecurityContextHolder.setContext(ctx);
	}

	private List<SubmissionActData> everyKind() {
		List<SubmissionActData> acts = new ArrayList<>();
		for (SubmissionActKind k : SubmissionActKind.values()) {
			SubmissionActData a = new SubmissionActData();
			a.setKind(k);
			acts.add(a);
		}
		when(hook.listActs(ORG, head.getUuid())).thenReturn(acts);
		return acts;
	}

	private static ReleaseUpdateEvent event(ReleaseUpdateScope scope, String oldValue, String newValue) {
		return new ReleaseUpdateEvent(scope, ReleaseUpdateAction.CHANGED, oldValue, newValue, UUID.randomUUID(), "why",
				ZonedDateTime.now(), null);
	}

	@Test
	void aSignedInUserReadsEveryActAndEveryEvent() {
		List<SubmissionActData> acts = everyKind();
		assertEquals(15, acts.size()); // FDAW-230: CHANGE_DRAFT_DOCUMENTATION_LEVEL
		assertTrue(acts.stream().anyMatch(a -> SubmissionActKind.CHANGE_DRAFT_REASON == a.getKind()));
		List<ReleaseUpdateEvent> events = List.of(event(ReleaseUpdateScope.SUBMISSION, null, "FDA_PREMARKET draft"),
				event(ReleaseUpdateScope.LIFECYCLE, "DRAFT", "ASSEMBLED"));
		rd.setUpdateEvents(events);
		signedIn();
		assertEquals(acts, fetcher.actsOf(head));
		assertEquals(events, fetcher.updateEventsOf(rd));
	}

	@Test
	void anyoneElseReadsNoDraftActAndNoDraftEvent() {
		List<SubmissionActData> acts = everyKind();
		List<SubmissionActData> kept = acts.stream()
				.filter(a -> !SubmissionActKind.DRAFT_LANE.contains(a.getKind())).toList();
		assertEquals(9, kept.size());
		assertTrue(kept.stream().noneMatch(a -> SubmissionActKind.CHANGE_DRAFT_REASON == a.getKind()
				|| SubmissionActKind.CHANGE_DRAFT_DOCUMENTATION_LEVEL == a.getKind()));
		ReleaseUpdateEvent lifecycle = event(ReleaseUpdateScope.LIFECYCLE, "DRAFT", "ASSEMBLED");
		ReleaseUpdateEvent created = event(ReleaseUpdateScope.SUBMISSION, null, "FDA_PREMARKET v1");
		ReleaseUpdateEvent cancelled = event(ReleaseUpdateScope.SUBMISSION, "FINAL v1", "CANCELLED");
		ReleaseUpdateEvent notSubmission = event(ReleaseUpdateScope.LIFECYCLE, null, "FDA_PREMARKET draft");
		rd.setUpdateEvents(List.of(lifecycle, event(ReleaseUpdateScope.SUBMISSION, null, "FDA_PREMARKET draft"), created,
				event(ReleaseUpdateScope.SUBMISSION, "FDA_PREMARKET draft", null), cancelled, notSubmission));
		List<Runnable> callers = List.of(SecurityContextHolder::clearContext,
				() -> signedInAs(new UsernamePasswordAuthenticationToken("key", "secret")));
		for (Runnable caller : callers) {
			caller.run();
			assertEquals(kept, fetcher.actsOf(head));
			assertEquals(List.of(lifecycle, created, cancelled, notSubmission), fetcher.updateEventsOf(rd));
		}
		rd.setUpdateEvents(null);
		assertNull(fetcher.updateEventsOf(rd));
	}

	@Test
	void aKeyReadsNoDraftsAndTheHookIsNotAsked() {
		assertEquals(List.of(), fetcher.draftsOf(rd));
		verify(hook, never()).listDraftsOfRelease(any(), any());
	}

	@Test
	void theUserFieldsNeedAUser() {
		when(userService.getUserDataByAuth(isNull())).thenReturn(Optional.empty());
		SecurityContextHolder.clearContext();
		assertThrows(RelizaException.class, () -> fetcher.submissionsOfRelease(rd.getUuid()));
	}
}
