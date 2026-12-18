/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.VexImportResult;

/**
 * FDAW-227 T-24 (3.8 6b at the call site, round 5 F-7): the gate {@code UncontrolledRisks.uncontrolledElsewhere} is
 * evaluated at the call site, so {@code findingAssessmentResolver} is touched only past it; a hand-built service with
 * the field null never reaches it.
 */
class VexImportUncontrolledGateTest {

	static final String CVE = "CVE-2099-0227001";

	@Test
	void aNotAffectedStatementWithTheResolverFieldNullIsAccepted() throws Exception {
		for (boolean withRow : new boolean[] { false, true }) {
			VexImportUncontrolledRig rig = new VexImportUncontrolledRig();
			rig.svc.findingAssessmentResolver = null;
			rig.rows(withRow ? List.of(rig.row(rig.org, AnalysisScope.COMPONENT, rig.otherComponent,
					AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.ACCEPTABLE)) : List.of());
			VexImportResult r = rig.run(List.of(rig.statement(CVE, AnalysisState.NOT_AFFECTED, "Not shipped.")));
			assertEquals(1, r.getProposalsAutoAccepted(), "withRow " + withRow);
			assertEquals(0, r.getProposalsCreated());
			assertNull(rig.proposals().get(0).getDemotionReason());
		}
	}

	@Test
	void anInTriageStatementPastTheGateAsksTheResolverOnce() throws Exception {
		for (boolean hides : new boolean[] { true, false }) {
			VexImportUncontrolledRig rig = new VexImportUncontrolledRig();
			FindingAssessmentResolver resolver = mock(FindingAssessmentResolver.class);
			rig.svc.findingAssessmentResolver = resolver;
			List<VulnAnalysisData> rows = List.of(rig.uncontrolledOrgRow());
			rig.rows(rows);
			when(resolver.wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any())).thenReturn(hides);
			VexImportResult r = rig.run(List.of(rig.statement(CVE, AnalysisState.IN_TRIAGE, "Looking at it.")));
			if (hides) {
				assertEquals(1, r.getProposalsCreated());
				assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), rig.proposals().get(0).getDemotionReason());
			} else {
				assertEquals(1, r.getProposalsAutoAccepted());
				assertNull(rig.proposals().get(0).getDemotionReason());
			}
			verify(resolver, times(1)).wouldHideUncontrolledRisk(eq(rig.org), eq(Utils.minimizePurl(rig.purl)), eq(CVE),
					eq(AnalysisScope.COMPONENT), eq(rig.component), eq(AnalysisState.IN_TRIAGE), eq(rows));
		}
	}

	@Test
	void withNoUncontrolledRowTheResolverIsNeverTouched() throws Exception {
		VexImportUncontrolledRig rig = new VexImportUncontrolledRig();
		FindingAssessmentResolver resolver = mock(FindingAssessmentResolver.class);
		rig.svc.findingAssessmentResolver = resolver;
		rig.rows(List.of());
		VexImportResult r = rig.run(List.of(rig.statement(CVE, AnalysisState.IN_TRIAGE, "Looking at it.")));
		assertEquals(1, r.getProposalsAutoAccepted());
		verifyNoInteractions(resolver);
	}

	@Test
	void theHelperDirectlyWithTheFieldNull() {
		VexImportService svc = new VexImportService();
		VexImportService.UncontrolledCheckMemo memo = new VexImportService.UncontrolledCheckMemo();
		assertFalse(svc.uncontrolledRiskCheck(memo, UUID.randomUUID(), "pkg:npm/a@1", CVE, AnalysisScope.COMPONENT,
				UUID.randomUUID(), AnalysisState.IN_TRIAGE, List.of()).wouldHide());
		assertEquals(0, memo.walks());
	}

	/** FDAW-250 round 1 (T-2): an exploitable statement passes the gate and asks the resolver, with its own state. */
	@Test
	void anExploitableStatementPastTheGateAsksTheResolverOnce() throws Exception {
		for (boolean hides : new boolean[] { true, false }) {
			VexImportUncontrolledRig rig = new VexImportUncontrolledRig();
			FindingAssessmentResolver resolver = mock(FindingAssessmentResolver.class);
			rig.svc.findingAssessmentResolver = resolver;
			List<VulnAnalysisData> rows = List.of(rig.uncontrolledOrgRow());
			rig.rows(rows);
			when(resolver.wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any())).thenReturn(hides);
			VexImportResult r = rig.run(List.of(rig.statement(CVE, AnalysisState.EXPLOITABLE, "Reachable in the app.")));
			if (hides) {
				assertEquals(1, r.getProposalsCreated());
				assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), rig.proposals().get(0).getDemotionReason());
			} else {
				assertEquals(1, r.getProposalsAutoAccepted());
				assertNull(rig.proposals().get(0).getDemotionReason());
			}
			verify(resolver, times(1)).wouldHideUncontrolledRisk(eq(rig.org), eq(Utils.minimizePurl(rig.purl)), eq(CVE),
					eq(AnalysisScope.COMPONENT), eq(rig.component), eq(AnalysisState.EXPLOITABLE), eq(rows));
		}
	}

	/** FDAW-250 round 1 (T-2): the statement's own slot keeps NOT_ACCEPTABLE, so the write re-raises the flag. */
	@Test
	void anExploitableStatementOverASlotThatKeepsNotAcceptableIsAcceptedUnasked() throws Exception {
		VexImportUncontrolledRig rig = new VexImportUncontrolledRig();
		FindingAssessmentResolver resolver = mock(FindingAssessmentResolver.class);
		rig.svc.findingAssessmentResolver = resolver;
		rig.rows(List.of(rig.uncontrolledOrgRow(), rig.row(rig.org, AnalysisScope.COMPONENT, rig.component,
				AnalysisState.IN_TRIAGE, ResidualRiskAcceptability.NOT_ACCEPTABLE)));
		VexImportResult r = rig.run(List.of(rig.statement(CVE, AnalysisState.EXPLOITABLE, "Reachable in the app.")));
		assertEquals(1, r.getProposalsAutoAccepted());
		assertNull(rig.proposals().get(0).getDemotionReason());
		verifyNoInteractions(resolver);
	}

	/** FDAW-250 round 1 (T-2): with no row the gate answers false, so the null field is never read. */
	@Test
	void anExploitableStatementWithTheResolverFieldNullAndNoRowIsAccepted() throws Exception {
		VexImportUncontrolledRig rig = new VexImportUncontrolledRig();
		rig.svc.findingAssessmentResolver = null;
		rig.rows(List.of());
		VexImportResult r = rig.run(List.of(rig.statement(CVE, AnalysisState.EXPLOITABLE, "Reachable in the app.")));
		assertEquals(1, r.getProposalsAutoAccepted());
		assertNull(rig.proposals().get(0).getDemotionReason());
	}
}
