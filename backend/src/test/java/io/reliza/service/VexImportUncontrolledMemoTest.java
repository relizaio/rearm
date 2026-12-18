/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.model.dto.VexImportResult;
import io.reliza.service.VexImportService.UncontrolledCheckMemo;
import io.reliza.service.VexImportService.UncontrolledCheckMemo.Key;

/**
 * FDAW-227 T-25 (3.8 6b, round 6 F-8): one memo per import run shares one walk per key and slot, forgets a key when
 * the import accepts a statement of it, and bounds the walks of the run at
 * {@link UncontrolledCheckMemo#MAX_SHADOW_WALKS_PER_IMPORT}, past which a check that passes the gate stages with no
 * walk.
 */
class VexImportUncontrolledMemoTest {

	static final UUID S1 = new UUID(0L, 1L);
	static final UUID S2 = new UUID(0L, 2L);

	static final class Walk implements BooleanSupplier {
		final AtomicInteger runs = new AtomicInteger();
		final boolean answer;

		Walk(boolean answer) {
			this.answer = answer;
		}

		@Override
		public boolean getAsBoolean() {
			runs.incrementAndGet();
			return answer;
		}
	}

	// ------------------------------------------------------------------ the memo alone

	@Test
	void oneWalkPerKeyThenTheCachedAnswer() {
		for (boolean answer : new boolean[] { true, false }) {
			UncontrolledCheckMemo memo = new UncontrolledCheckMemo();
			Walk w = new Walk(answer);
			Key k = new Key("pkg:npm/a@1", "CVE-1", AnalysisScope.COMPONENT, S1);
			assertEquals(answer, memo.answer(k, w));
			assertEquals(answer, memo.answer(k, w));
			assertEquals(1, w.runs.get());
			assertEquals(1, memo.walks());
		}
	}

	@Test
	void keysDifferingInAnyPartWalkOnceEach() {
		UncontrolledCheckMemo memo = new UncontrolledCheckMemo();
		Walk w = new Walk(false);
		List<Key> keys = List.of(new Key("pkg:npm/a@1", "CVE-1", AnalysisScope.COMPONENT, S1),
				new Key("pkg:npm/b@1", "CVE-1", AnalysisScope.COMPONENT, S1),
				new Key("pkg:npm/a@1", "CVE-2", AnalysisScope.COMPONENT, S1),
				new Key("pkg:npm/a@1", "CVE-1", AnalysisScope.RELEASE, S1),
				new Key("pkg:npm/a@1", "CVE-1", AnalysisScope.COMPONENT, S2));
		for (Key k : keys) memo.answer(k, w);
		for (Key k : keys) memo.answer(k, w);
		assertEquals(5, w.runs.get());
	}

	@Test
	void forgetDropsThatKeyAtEverySlotOnly() {
		UncontrolledCheckMemo memo = new UncontrolledCheckMemo();
		Walk w = new Walk(false);
		Key a1 = new Key("pkg:npm/a@1", "CVE-1", AnalysisScope.COMPONENT, S1);
		Key a2 = new Key("pkg:npm/a@1", "CVE-1", AnalysisScope.RELEASE, S2);
		Key b = new Key("pkg:npm/b@1", "CVE-1", AnalysisScope.COMPONENT, S1);
		memo.answer(a1, w);
		memo.answer(a2, w);
		memo.answer(b, w);
		memo.forget("pkg:npm/a@1", "CVE-1");
		memo.answer(a1, w);
		memo.answer(a2, w);
		memo.answer(b, w);
		assertEquals(5, w.runs.get(), "a1 and a2 walk again, b is cached");
	}

	@Test
	void pastTheBoundANewKeyStagesWithoutAWalkAndACachedOneKeepsItsAnswer() {
		UncontrolledCheckMemo memo = new UncontrolledCheckMemo();
		Walk w = new Walk(false);
		Key first = new Key("pkg:npm/a@1", "CVE-0", AnalysisScope.COMPONENT, S1);
		memo.answer(first, w);
		for (int i = 1; i < UncontrolledCheckMemo.MAX_SHADOW_WALKS_PER_IMPORT; i++) {
			memo.answer(new Key("pkg:npm/a@1", "CVE-" + i, AnalysisScope.COMPONENT, S1), w);
		}
		assertEquals(20, UncontrolledCheckMemo.MAX_SHADOW_WALKS_PER_IMPORT);
		assertEquals(20, memo.walks());
		assertTrue(memo.answer(new Key("pkg:npm/a@1", "CVE-new", AnalysisScope.COMPONENT, S1), w));
		assertEquals(20, w.runs.get());
		assertEquals(20, memo.walks());
		assertFalse(memo.answer(first, w));
	}

	// ------------------------------------------------------------------ through processStatement

	private static VexImportUncontrolledRig rigWith(FindingAssessmentResolver resolver) throws Exception {
		VexImportUncontrolledRig rig = new VexImportUncontrolledRig();
		rig.svc.findingAssessmentResolver = resolver;
		rig.rows(List.of(rig.uncontrolledOrgRow()));
		return rig;
	}

	@Test
	void threeStatementsOfOneKeyAndSlotShareOneWalkUntilOneIsAccepted() throws Exception {
		FindingAssessmentResolver yes = mock(FindingAssessmentResolver.class);
		when(yes.wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
		VexImportUncontrolledRig rig = rigWith(yes);
		List<CdxVexStatement> three = List.of(rig.statement("CVE-2099-1", AnalysisState.IN_TRIAGE, "one"),
				rig.statement("CVE-2099-1", AnalysisState.IN_TRIAGE, "two"),
				rig.statement("CVE-2099-1", AnalysisState.IN_TRIAGE, "three"));
		VexImportResult r = rig.run(three);
		assertEquals(3, r.getProposalsCreated());
		rig.proposals().forEach(p -> assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(),
				p.getDemotionReason()));
		verify(yes, times(1)).wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any());

		FindingAssessmentResolver no = mock(FindingAssessmentResolver.class);
		VexImportUncontrolledRig rig2 = rigWith(no);
		VexImportResult r2 = rig2.run(List.of(rig2.statement("CVE-2099-1", AnalysisState.IN_TRIAGE, "one"),
				rig2.statement("CVE-2099-1", AnalysisState.IN_TRIAGE, "two"),
				rig2.statement("CVE-2099-1", AnalysisState.IN_TRIAGE, "three")));
		assertEquals(3, r2.getProposalsAutoAccepted());
		verify(no, times(3)).wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any());
	}

	@Test
	void aStatementMatchingTwoComponentsWalksTwice() throws Exception {
		FindingAssessmentResolver no = mock(FindingAssessmentResolver.class);
		VexImportUncontrolledRig rig = rigWith(no);
		when(rig.matcher.match(any(), any(), any(), any())).thenReturn(List.of(
				new MatchCandidate(AnalysisScope.COMPONENT, rig.component),
				new MatchCandidate(AnalysisScope.COMPONENT, rig.otherComponent)));
		rig.run(List.of(rig.statement("CVE-2099-1", AnalysisState.IN_TRIAGE, "one")));
		verify(no, times(2)).wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any());
	}

	private static List<CdxVexStatement> distinct(VexImportUncontrolledRig rig, int n) {
		List<CdxVexStatement> out = new ArrayList<>();
		for (int i = 0; i < n; i++) out.add(rig.statement("CVE-2099-" + (100 + i), AnalysisState.IN_TRIAGE, "s" + i));
		return out;
	}

	@Test
	void theTwentyFirstWalkIsStagedWithoutACall() throws Exception {
		FindingAssessmentResolver no = mock(FindingAssessmentResolver.class);
		VexImportUncontrolledRig rig = rigWith(no);
		VexImportResult r = rig.run(distinct(rig, 21));
		assertEquals(20, r.getProposalsAutoAccepted());
		assertEquals(1, r.getProposalsCreated());
		for (int i = 0; i < 20; i++) assertNull(rig.proposals().get(i).getDemotionReason());
		assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), rig.proposals().get(20).getDemotionReason());
		verify(no, times(20)).wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any());
	}

	@Test
	void aStatementTheGateLetsGoCostsNoWalk() throws Exception {
		FindingAssessmentResolver no = mock(FindingAssessmentResolver.class);
		VexImportUncontrolledRig rig = rigWith(no);
		// FDAW-250 round 1 (T-2): an exploitable statement now passes the gate over the ORG row, so this statement's
		// key gets no rows: the gate answers false, no walk
		when(rig.vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(any(), any(), eq("CVE-2099-099"), any()))
				.thenReturn(List.of());
		List<CdxVexStatement> statements = new ArrayList<>();
		statements.add(rig.statement("CVE-2099-099", AnalysisState.EXPLOITABLE, "gate"));
		statements.addAll(distinct(rig, 21));
		VexImportResult r = rig.run(statements);
		assertEquals(21, r.getProposalsAutoAccepted());
		assertEquals(1, r.getProposalsCreated());
		verify(no, times(20)).wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any());
	}

	/** FDAW-250 round 1 (T-2): one walk per key and slot whatever the state; the memo key does not change. */
	@Test
	void anInTriageAndAnExploitableStatementOfOneKeyAndSlotShareOneWalk() throws Exception {
		FindingAssessmentResolver yes = mock(FindingAssessmentResolver.class);
		when(yes.wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
		VexImportUncontrolledRig rig = rigWith(yes);
		VexImportResult r = rig.run(List.of(rig.statement("CVE-2099-1", AnalysisState.IN_TRIAGE, "one"),
				rig.statement("CVE-2099-1", AnalysisState.EXPLOITABLE, "two")));
		assertEquals(2, r.getProposalsCreated());
		rig.proposals().forEach(p -> assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(),
				p.getDemotionReason()));
		verify(yes, times(1)).wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any());
	}
}
