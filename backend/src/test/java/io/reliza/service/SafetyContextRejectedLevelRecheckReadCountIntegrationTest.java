/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextRecordRepository;

/**
 * SAFE-68 architecture section 4, k4 (REQ-805, F-9): within one recheck unit each hold read is made
 * at most once per (org, purl), and the record read only for a purl with a holding rejection. Spies
 * on the two repositories, so this class starts its own Spring context.
 */
class SafetyContextRejectedLevelRecheckReadCountIntegrationTest extends SafetyContextRecheckTestBase {

	@MockitoSpyBean SafetyContextProposalRepository spiedProposals;
	@MockitoSpyBean SafetyContextRecordRepository spiedRecords;

	@Test
	void k4_oneRecheckUnitReadsEachHoldKeyOnce() throws Exception {
		World w = world(newOrg());
		Principal p = fawUser(w);
		settle(w, PUMP, TLS);
		upload(w, p, SafetyContextRejectedLevelRecheckIntegrationTest.pumpDoc("dedicated core"), AnalysisScope.COMPONENT,
			ArtifactBelongsTo.RELEASE, ImportMode.STAGE, UUID.randomUUID());
		safetyContextService.reject(rowOf(w, PUMP).getUuid(), "not this level",
			SafetyContextRejectedLevelRecheckIntegrationTest.REVIEWER);

		pending(w, PUMP, TLS);
		String d1m = SafetyContextRejectedLevelRecheckIntegrationTest.withAssumption(doc(
			new Level("asset-pump", PUMP, IEC_62304, "class-c"), new Level("pump-b", PUMP, IEC_62304, "class-c"),
			new Level("pump-c", PUMP, IEC_62304, "class-c"), new Level("tls", TLS, IEC_62304, "class-c")), "shared core");
		UUID artifact = UUID.randomUUID();
		upload(w, p, d1m, AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE, null, artifact);
		List<SafetyContextProposalData> waiting = safetyContextService.listProposalsForArtifact(w.org(), artifact, 100, 0);
		assertEquals(4, waiting.size());
		waiting.forEach(SafetyContextRecheckTestBase::assertWaiting);
		clearInvocations(spiedProposals, spiedRecords);

		settle(w, PUMP, TLS);
		recheck.afterReconcile(w.release());

		Map<String, SafetyContextProposalData> byAsset = waiting.stream().map(this::reread)
			.collect(Collectors.toMap(SafetyContextProposalData::getAssetRefId, r -> r));
		for (String asset : List.of("asset-pump", "pump-b", "pump-c")) {
			assertEquals(ProposalStatus.PENDING, byAsset.get(asset).getStatus(), asset);
			assertEquals(GateRule.PREVIOUSLY_REJECTED, byAsset.get(asset).getGateRule(), asset);
		}
		assertEquals(ProposalStatus.ACCEPTED, byAsset.get("tls").getStatus());
		String org = w.org().toString();
		verify(spiedProposals, times(1)).findRejectionsForHoldKey(eq(org), eq(PUMP), any());
		verify(spiedProposals, times(1)).findRejectionsForHoldKey(eq(org), eq(TLS), any());
		verify(spiedProposals, times(2)).findRejectionsForHoldKey(anyString(), anyString(), any());
		verify(spiedRecords, times(1)).findManualAcceptancesForHoldKey(eq(org), eq(PUMP), any());
		verify(spiedRecords, times(1)).findManualAcceptancesForHoldKey(anyString(), anyString(), any());
	}
}
