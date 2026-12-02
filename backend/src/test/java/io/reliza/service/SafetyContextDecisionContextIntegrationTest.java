/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.dto.SafetyContextDecisionContextWebDto.BaselineDetail;
import io.reliza.model.dto.SafetyContextEntryWebDto.Kind;
import io.reliza.model.dto.SafetyContextEntryWebDto.SourceReleaseState;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;

/**
 * SAFE-8 decision context (architecture-5 section 4.2, i8 to i12): the dialog's baseline is the one
 * accept recomputes now, shown in full to a caller who may read it, with a token accept checks.
 */
class SafetyContextDecisionContextIntegrationTest extends SafetyContextDecisionContextTestBase {

	private static final String CHANGED = "The current level changed since you opened this proposal; review it again";

	/**
	 * i8 (REQ-801, REQ-802, REQ-811): a COMPONENT-scope Class C accepted MANUAL by user A with
	 * comment "c", and a RELEASE-scope Class B staged as DOWNGRADE: an org-wide reader sees DOWNGRADE
	 * against the level shown on the release, the full record, and its source release. i26: the
	 * baseline has sourceRedacted false, and every entry has NOT_VISIBLE exactly when sourceRedacted.
	 */
	@Test
	void i8ComponentBaselineInFull() throws Exception {
		Line line = componentOverRelease();
		World w = line.world();
		UserData reader = w.user(PermissionScope.ORGANIZATION, w.orgUuid, READ);

		Map<String, Object> ctx = contextOf(context(reader, line.proposal().getUuid()));
		assertEquals(LevelChange.DOWNGRADE.name(), ctx.get("levelChange"));
		assertEquals(ComparedWith.SHOWN_ON_RELEASE.name(), ctx.get("comparedWith"));
		assertEquals(BaselineDetail.FULL.name(), ctx.get("baselineDetail"));
		@SuppressWarnings("unchecked")
		Map<String, Object> proposal = (Map<String, Object>) ctx.get("proposal");
		assertEquals(line.proposal().getUuid().toString(), proposal.get("uuid"));
		assertEquals(ProposalStatus.PENDING.name(), proposal.get("proposalStatus"));

		Map<String, Object> b = baselineOf(ctx);
		assertEquals(line.baseline().getUuid().toString(), b.get("uuid"));
		assertEquals(Kind.RECORD.name(), b.get("kind"));
		assertEquals("Class C", b.get("levelNormalized"));
		assertEquals(AnalysisScope.COMPONENT.name(), b.get("scope"));
		assertEquals(RecordStatus.ACTIVE.name(), b.get("recordStatus"));
		assertEquals(AcceptedVia.MANUAL.name(), b.get("acceptedVia"));
		assertEquals(line.acceptor().getUuid().toString(), b.get("acceptedBy"));
		assertEquals(line.acceptor().getName(), b.get("acceptedByName"));
		assertEquals(line.baseline().getAcceptedAt().toString(), b.get("acceptedAt"));
		assertEquals("c", b.get("acceptComment"));
		assertEquals(line.baselineRelease().getUuid().toString(), b.get("releaseUuid"));
		assertEquals(componentName(w.component), b.get("sourceComponentName"));
		assertEquals(line.baselineRelease().getVersion(), b.get("sourceReleaseVersion"));
		assertEquals(SourceReleaseState.AVAILABLE.name(), b.get("sourceReleaseState"));
		// i26: the FULL baseline is not redacted, and both entries carry one signal.
		assertEquals(Boolean.FALSE, b.get("sourceRedacted"));
		assertOneSignal(b, "i8 baseline");
		assertOneSignal(proposal, "i8 proposal");
	}

	/**
	 * i9 (REQ-801): the next version of the package on another release of the component: the
	 * baseline is the latest level of the package line, the record uploaded on the other release.
	 */
	@Test
	void i9NextVersionComparesWithTheOtherRelease() throws Exception {
		Line line = nextVersion();
		World w = line.world();
		UserData reader = w.user(PermissionScope.ORGANIZATION, w.orgUuid, READ);

		Map<String, Object> ctx = contextOf(context(reader, line.proposal().getUuid()));
		assertEquals(LevelChange.DOWNGRADE.name(), ctx.get("levelChange"));
		assertEquals(ComparedWith.LATEST_FOR_PACKAGE.name(), ctx.get("comparedWith"));
		assertEquals(BaselineDetail.FULL.name(), ctx.get("baselineDetail"));
		Map<String, Object> b = baselineOf(ctx);
		assertEquals(line.baseline().getUuid().toString(), b.get("uuid"));
		assertEquals(PUMP, b.get("componentPurl"));
		assertEquals(line.baselineRelease().getUuid().toString(), b.get("releaseUuid"));
		assertNotEquals(line.proposalRelease().getUuid().toString(), b.get("releaseUuid"));
		assertEquals(line.baselineRelease().getVersion(), b.get("sourceReleaseVersion"));
		assertEquals(SourceReleaseState.AVAILABLE.name(), b.get("sourceReleaseState"));
	}

	/**
	 * i10 (REQ-801, REQ-803): no level of the line exists: NEW, no baseline and no detail, and the
	 * token of NONE.
	 */
	@Test
	void i10NewHasNoBaseline() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0", PUMP);
		SafetyContextProposalData p = stage(w, r, AnalysisScope.RELEASE, r.getUuid(), PUMP, "class-b");
		UserData reader = w.user(PermissionScope.ORGANIZATION, w.orgUuid, READ);

		Map<String, Object> ctx = contextOf(context(reader, p.getUuid()));
		assertEquals(LevelChange.NEW.name(), ctx.get("levelChange"));
		assertNull(ctx.get("comparedWith"));
		assertNull(ctx.get("baseline"));
		assertNull(ctx.get("baselineDetail"));
		String token = (String) ctx.get("baselineToken");
		assertEquals(Utils.sha256Hex(p.getUuid() + "|NONE|NEW"), token);
		assertTrue(token.matches("[0-9a-f]{64}"), token);
	}

	/**
	 * i11 (REQ-801, d1): for the worlds of i8 and i9, the context's levelChange, comparedWith and
	 * baseline uuid equal what accept then stores on the proposal.
	 */
	@Test
	void i11TheDialogEqualsAccept() throws Exception {
		for (Line line : List.of(componentOverRelease(), nextVersion())) {
			World w = line.world();
			UserData writer = w.orgWriter();
			UUID p = line.proposal().getUuid();
			Map<String, Object> ctx = contextOf(context(writer, p));
			String baselineUuid = (String) baselineOf(ctx).get("uuid");
			assertEquals(line.baseline().getUuid().toString(), baselineUuid);

			ExecutionResult r = acceptAs(writer, p, "reviewed against the current level", (String) ctx.get("baselineToken"));
			assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
			SafetyContextProposalData stored = stored(p);
			assertEquals(ProposalStatus.ACCEPTED, stored.getStatus());
			assertEquals(ctx.get("levelChange"), stored.getLevelChange().name());
			assertEquals(ctx.get("comparedWith"), stored.getComparedWith().name());
			assertEquals(baselineUuid, stored.getComparedRecordUuid().toString());
		}
	}

	/**
	 * i12 (REQ-803): the context of P is opened (token t); another proposal of the line is accepted,
	 * raising the level; accepting P with t is refused with the REQ-803 text and writes nothing;
	 * with the new token it succeeds. A null token skips the check.
	 */
	@Test
	void i12StaleTokenIsRefused() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0", PUMP);
		UserData writer = w.orgWriter();
		SafetyContextProposalData p = stage(w, r, AnalysisScope.RELEASE, r.getUuid(), PUMP, "class-b");
		SafetyContextProposalData q = stage(w, r, AnalysisScope.COMPONENT, w.component, PUMP, "class-c");
		SafetyContextProposalData n = stage(w, r, AnalysisScope.BRANCH, r.getBranch(), PUMP, "class-a");

		Map<String, Object> opened = contextOf(context(writer, p.getUuid()));
		assertEquals(LevelChange.NEW.name(), opened.get("levelChange"));
		String t = (String) opened.get("baselineToken");

		ExecutionResult raise = acceptAs(writer, q.getUuid(), null, null);
		assertTrue(raise.getErrors().isEmpty(), raise.getErrors().toString());
		int revision = revision(p.getUuid());

		ExecutionResult stale = acceptAs(writer, p.getUuid(), "accepting below the component level", t);
		assertEquals(CHANGED, refusal(stale, "acceptSafetyContextProposal"));
		assertEquals(ProposalStatus.PENDING, stored(p.getUuid()).getStatus());
		assertEquals(revision, revision(p.getUuid()), "nothing written");

		Map<String, Object> reopened = contextOf(context(writer, p.getUuid()));
		assertEquals(LevelChange.DOWNGRADE.name(), reopened.get("levelChange"));
		String t2 = (String) reopened.get("baselineToken");
		assertNotEquals(t, t2);
		ExecutionResult fresh = acceptAs(writer, p.getUuid(), "accepting below the component level", t2);
		assertTrue(fresh.getErrors().isEmpty(), fresh.getErrors().toString());
		assertEquals(ProposalStatus.ACCEPTED, stored(p.getUuid()).getStatus());

		ExecutionResult unchecked = acceptAs(writer, n.getUuid(), "accepted without a token", null);
		assertTrue(unchecked.getErrors().isEmpty(), unchecked.getErrors().toString());
		assertEquals(ProposalStatus.ACCEPTED, stored(n.getUuid()).getStatus());
	}
}
