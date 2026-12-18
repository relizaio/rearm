/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.exceptions.SubmissionRefusedException;
import io.reliza.model.ComponentData;
import io.reliza.model.FdaDecision;
import io.reliza.model.FdaDocumentationLevel;
import io.reliza.model.FdaPremarketSwitch;
import io.reliza.model.FdaSubmissionType;
import io.reliza.model.NewVersionReason;
import io.reliza.model.PackageKind;
import io.reliza.model.ReleaseData;
import io.reliza.model.SubmissionData;
import io.reliza.model.SubmissionDraftData;
import io.reliza.model.SubmissionPreview;
import io.reliza.model.SubmissionRefusal;
import io.reliza.model.TimelineEntryKind;
import io.reliza.model.UserData;
import io.reliza.service.AuthorizationService;
import io.reliza.service.FdaPremarketGate;
import io.reliza.service.GetComponentService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.SubmissionHook;
import io.reliza.service.UserService;

/**
 * FDAW-164 B-9, the fetcher half: while the gate refuses, each of the eleven acts throws FDA_PREMARKET_OFF with the
 * gate's text for the object's organization and never reaches the hook; the Prepare view answers it; a caller the
 * authorization refuses gets that refusal first. The Release and Component switch fields answer the gate's state, and
 * all false with no gate (CE).
 */
class SubmissionDataFetcherFdaPremarketGateTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final String OFF = "FDA premarket (preview) is switched off for this organization.";

	private SubmissionDataFetcher fetcher;
	private AuthorizationService auth;
	private SubmissionHook hook;
	private FdaPremarketGate gate;
	private UserData ud;
	private ReleaseData rd;
	private SubmissionData head;
	private SubmissionDraftData draft;

	@BeforeEach
	void rig() {
		fetcher = new SubmissionDataFetcher();
		auth = mock(AuthorizationService.class);
		SharedReleaseService shared = mock(SharedReleaseService.class);
		GetComponentService components = mock(GetComponentService.class);
		hook = mock(SubmissionHook.class);
		gate = mock(FdaPremarketGate.class);
		ReflectionTestUtils.setField(fetcher, "userService", mock(UserService.class));
		ReflectionTestUtils.setField(fetcher, "authorizationService", auth);
		ReflectionTestUtils.setField(fetcher, "sharedReleaseService", shared);
		ReflectionTestUtils.setField(fetcher, "getComponentService", components);
		ReflectionTestUtils.setField(fetcher, "hook", hook);
		ReflectionTestUtils.setField(fetcher, "fdaPremarketGate", gate);
		when(gate.refusalText(ORG)).thenReturn(Optional.of(OFF));
		ud = mock(UserData.class);
		when(ud.isInOrganization(ORG)).thenReturn(true);
		ComponentData cd = new ComponentData();
		cd.setUuid(UUID.randomUUID());
		cd.setOrg(ORG);
		cd.setName("Widget Pro");
		rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(rd, "org", ORG);
		ReflectionTestUtils.setField(rd, "component", cd.getUuid());
		when(shared.getReleaseData(rd.getUuid())).thenReturn(Optional.of(rd));
		when(components.getComponentData(cd.getUuid())).thenReturn(Optional.of(cd));
		head = new SubmissionData();
		head.setUuid(UUID.randomUUID());
		head.setOrg(ORG);
		head.setRelease(rd.getUuid());
		head.setComponent(cd.getUuid());
		head.setKind(PackageKind.FDA_PREMARKET);
		when(hook.getSubmission(head.getUuid())).thenReturn(Optional.of(head));
		draft = new SubmissionDraftData();
		draft.setUuid(UUID.randomUUID());
		draft.setOrg(ORG);
		draft.setRelease(rd.getUuid());
		draft.setComponent(cd.getUuid());
		draft.setKind(PackageKind.FDA_PREMARKET);
		when(hook.getDraft(draft.getUuid())).thenReturn(Optional.of(draft));
	}

	private List<Executable> acts() {
		UUID d = draft.getUuid();
		UUID s = head.getUuid();
		return List.of(
				() -> fetcher.startDraft(ud, rd.getUuid(), PackageKind.FDA_PREMARKET, NewVersionReason.FIRST_VERSION, null,
						null, null),
				() -> fetcher.rebuildDraft(ud, d),
				() -> fetcher.confirmDraft(ud, d, 1),
				() -> fetcher.finalizeDraft(ud, d, 1),
				() -> fetcher.discardDraft(ud, d, "why"),
				() -> fetcher.returnDraftToEditing(ud, d, "why"),
				() -> fetcher.changeDraftReason(ud, d, 1, NewVersionReason.OTHER, "why"),
				() -> fetcher.changeDraftDocumentationLevel(ud, d, 1, FdaDocumentationLevel.BASIC),
				() -> fetcher.cancelSubmission(ud, s, "why"),
				() -> fetcher.recordSubmissionSent(ud, s, 1, "2026-11-14", FdaSubmissionType.K510_TRADITIONAL, null),
				() -> fetcher.addFdaNumber(ud, s, "K261234", "why"),
				() -> fetcher.addTimelineEntry(ud, s, TimelineEntryKind.DECISION, "2026-11-14", FdaDecision.CLEARED,
						null),
				() -> fetcher.withdrawSubmission(ud, s, "2026-11-14", "why"));
	}

	@Test
	void everyActIsRefusedWithTheGatesTextBeforeTheHook() throws Exception {
		List<Executable> acts = acts();
		assertEquals(13, acts.size());
		for (Executable act : acts) {
			SubmissionRefusedException e = assertThrows(SubmissionRefusedException.class, act);
			assertEquals(SubmissionRefusal.FDA_PREMARKET_OFF, e.reason());
			assertEquals(OFF, e.getMessage());
			assertEquals(rd.getUuid(), e.release());
		}
		// the hook was asked only for the objects (getDraft, getSubmission), never for an act
		org.mockito.Mockito.verify(hook, org.mockito.Mockito.never()).startDraft(any(), any(), any(), any(), any(),
				any(), any());
		org.mockito.Mockito.verify(hook, org.mockito.Mockito.never()).rebuildDraft(any(), any());
		org.mockito.Mockito.verify(hook, org.mockito.Mockito.never()).changeDraftReason(any(), org.mockito.ArgumentMatchers.anyInt(),
				any(), any(), any());
		org.mockito.Mockito.verify(hook, org.mockito.Mockito.never()).changeDraftDocumentationLevel(any(),
				org.mockito.ArgumentMatchers.anyInt(), any(), any());
		org.mockito.Mockito.verify(hook, org.mockito.Mockito.never()).withdrawSubmission(any(), any(), any(), any(),
				any());
	}

	@Test
	void thePrepareViewAnswersTheGatesRefusal() throws Exception {
		SubmissionPreview p = fetcher.submissionPreview(ud, rd.getUuid(), PackageKind.FDA_PREMARKET);
		assertFalse(p.canSubmit());
		assertEquals(SubmissionRefusal.FDA_PREMARKET_OFF, p.refusal());
		assertEquals(OFF, p.message());
		org.mockito.Mockito.verify(hook, org.mockito.Mockito.never()).preview(any(), any());
	}

	@Test
	void anUnauthorizedCallerGetsTheAuthorizationRefusalFirst() throws Exception {
		doThrow(new AccessDeniedException("Not authorized")).when(auth).isUserAuthorizedForObjectGraphQL(any(), any(),
				any(), any(), anyList(), any());
		for (Executable act : acts()) assertThrows(AccessDeniedException.class, act);
		assertThrows(AccessDeniedException.class, () -> fetcher.submissionPreview(ud, rd.getUuid(),
				PackageKind.FDA_PREMARKET));
		verifyNoInteractions(gate);
	}

	@Test
	void theSwitchFieldsAnswerTheGateAndAllFalseWithoutOne() {
		FdaPremarketSwitch on = new FdaPremarketSwitch(true, true, true, "PREVIEW - not validated for submission");
		when(gate.state(ORG)).thenReturn(on);
		assertEquals(on, fetcher.switchOf(ORG));
		assertEquals(FdaPremarketSwitch.NONE, fetcher.switchOf(null));
		ReflectionTestUtils.setField(fetcher, "fdaPremarketGate", null);
		assertEquals(new FdaPremarketSwitch(false, false, false, null), fetcher.switchOf(ORG));
	}
}
