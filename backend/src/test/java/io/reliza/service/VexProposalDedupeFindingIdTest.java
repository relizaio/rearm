/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SourceFormat;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.ws.App;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-5 (dedupe, F-5): one statement matching two findings of one package (a CVE line
 * and a GHSA line) gives two proposals of one statement hash, target and location; the finding id is part of the
 * dedupe key, so both stay PENDING. Two proposals of the same finding id supersede as before.
 */
@SpringBootTest(classes = {App.class})
class VexProposalDedupeFindingIdTest extends VexProposalImportTestBase {

	private VexStatementProposalData data(UUID org, UUID artifact, UUID target, String findingId) {
		return VexStatementProposalData.createVexStatementProposalData(
				org, artifact, SourceFormat.CDX_VEX, "one-statement", "{}", AnalysisScope.RELEASE, target,
				"pkg:npm/x", "pkg:npm/x@1.0.0", LocationType.PURL,
				findingId, List.of(), FindingType.VULNERABILITY,
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE,
				"details", VulnerabilitySeverity.MEDIUM, List.of(), null, null, List.of(), null, null, null);
	}

	private ProposalStatus statusOf(UUID uuid) {
		return proposalService.getProposal(uuid).orElseThrow().getStatus();
	}

	@Test
	void twoFindingIdsOfOneStatementBothStayPending() throws Exception {
		UUID org = UUID.randomUUID(), artifact = UUID.randomUUID(), target = UUID.randomUUID();
		VexStatementProposalData cve = proposalService.createProposal(data(org, artifact, target, "CVE-2026-1"), WU);
		VexStatementProposalData ghsa = proposalService.createProposal(data(org, artifact, target, "GHSA-aaaa-bbbb-cccc"),
				WU);
		assertEquals(ProposalStatus.PENDING, statusOf(cve.getUuid()));
		assertEquals(ProposalStatus.PENDING, statusOf(ghsa.getUuid()));
	}

	@Test
	void theSameFindingIdSupersedesTheEarlierAsBefore() throws Exception {
		UUID org = UUID.randomUUID(), artifact = UUID.randomUUID(), target = UUID.randomUUID();
		VexStatementProposalData first = proposalService.createProposal(data(org, artifact, target, "CVE-2026-1"), WU);
		VexStatementProposalData second = proposalService.createProposal(data(org, artifact, target, "CVE-2026-1"), WU);
		assertEquals(ProposalStatus.SUPERSEDED, statusOf(first.getUuid()));
		assertEquals(ProposalStatus.PENDING, statusOf(second.getUuid()));
	}
}
