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
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextRecordRepository;

/**
 * SAFE-68 architecture section 4, i30 (REQ-805, F-9): within one upload each hold read is made at
 * most once per (org, purl), and the record read only for a purl with a holding rejection. Spies on
 * the two repositories, so this class starts its own Spring context.
 */
class SafetyContextRejectedLevelReadCountIntegrationTest extends SafetyContextRejectedLevelTestBase {

	@MockitoSpyBean SafetyContextProposalRepository spiedProposals;
	@MockitoSpyBean SafetyContextRecordRepository spiedRecords;

	/**
	 * D1m: the rejected pump level on three assets of the pump component, with D2's assumption text,
	 * plus a TLS asset with the same level.
	 */
	static String d1m() {
		return doc(List.of(new Asset("asset-pump", "comp-pump", PUMP, SCHEME, LEVEL),
			new Asset("pump-b", "comp-pump", PUMP, SCHEME, LEVEL),
			new Asset("pump-c", "comp-pump", PUMP, SCHEME, LEVEL),
			new Asset("tls", "comp-tls", TLS, SCHEME, LEVEL)),
			List.of(assumption("The pump controller runs on a shared core")));
	}

	@Test
	void i30_oneUploadReadsEachHoldKeyOnce() throws Exception {
		rejectionAtComponent();
		clearInvocations(spiedProposals, spiedRecords);

		Upload u = wouldAutoAccept(d1m());

		assertEquals(3, u.summary().getProposalsCreated());
		assertEquals(1, u.summary().getProposalsAutoAccepted());
		Map<String, SafetyContextProposalData> byAsset = rowsOf(u).stream()
			.collect(Collectors.toMap(SafetyContextProposalData::getAssetRefId, p -> p));
		for (String asset : List.of("asset-pump", "pump-b", "pump-c")) {
			assertEquals(ProposalStatus.PENDING, byAsset.get(asset).getStatus(), asset);
			assertEquals(GateRule.PREVIOUSLY_REJECTED, byAsset.get(asset).getGateRule(), asset);
		}
		assertEquals(ProposalStatus.ACCEPTED, byAsset.get("tls").getStatus());
		verify(spiedProposals, times(1)).findRejectionsForHoldKey(eq(org.toString()), eq(PUMP), any());
		verify(spiedProposals, times(1)).findRejectionsForHoldKey(eq(org.toString()), eq(TLS), any());
		verify(spiedProposals, times(2)).findRejectionsForHoldKey(anyString(), anyString(), any());
		verify(spiedRecords, times(1)).findManualAcceptancesForHoldKey(eq(org.toString()), eq(PUMP), any());
		verify(spiedRecords, times(1)).findManualAcceptancesForHoldKey(anyString(), anyString(), any());
	}
}
