/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexStatementProposalWebDto;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-5: a VEX proposal carries the discovery method, risk level and controls it
 * would write, round-trips them through its stored map, reads null from a stored proposal without them, and shows
 * them on its web DTO.
 */
public class VexStatementProposalDataAssessmentTest {

	private static final List<RiskControl> CONTROLS = List.of(new RiskControl(RiskControlType.COMPENSATING, "Segmentation"),
			new RiskControl(RiskControlType.PLANNED_UPDATE, "Patch in 2.5"));

	public static VexStatementProposalData typed() {
		return VexStatementProposalData.createVexStatementProposalData(
				UUID.randomUUID(), UUID.randomUUID(), SourceFormat.CDX_VEX, "h", "{}",
				AnalysisScope.RELEASE, UUID.randomUUID(), "pkg:npm/x", "pkg:npm/x@1.0.0", LocationType.PURL,
				"CVE-2026-1", List.of(), FindingType.VULNERABILITY,
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE, "d", VulnerabilitySeverity.HIGH,
				List.of(), null, null, List.of(), IssuerClass.SELF, ImportMode.STAGE, null,
				DiscoveryMethod.SUPPLIER_NOTIFICATION, RiskLevel.LOW, CONTROLS);
	}

	@Test
	void theTypedFieldsRoundTrip() {
		VexStatementProposalData d = typed();
		VexStatementProposalData read = VexStatementProposalData.dataFromMap(d.toRecordData(), d.getUuid());
		assertEquals(DiscoveryMethod.SUPPLIER_NOTIFICATION, read.getDiscoveryMethod());
		assertEquals(RiskLevel.LOW, read.getRiskLevel());
		assertEquals(CONTROLS, read.getControls());
		VexStatementProposalWebDto web = VexStatementProposalWebDto.fromData(read);
		assertEquals(DiscoveryMethod.SUPPLIER_NOTIFICATION, web.getDiscoveryMethod());
		assertEquals(RiskLevel.LOW, web.getRiskLevel());
		assertEquals(CONTROLS, web.getControls());
	}

	@Test
	void aStoredProposalWithoutThemReadsNull() {
		VexStatementProposalData d = typed();
		Map<String, Object> stored = d.toRecordData();
		stored.remove("discoveryMethod");
		stored.remove("riskLevel");
		stored.remove("controls");
		VexStatementProposalData read = VexStatementProposalData.dataFromMap(stored, d.getUuid());
		assertNull(read.getDiscoveryMethod());
		assertNull(read.getRiskLevel());
		assertNull(read.getControls());
		assertEquals("CVE-2026-1", read.getFindingId());
	}

	@Test
	void theOlderFactoryLeavesThemNull() {
		VexStatementProposalData d = VexStatementProposalData.createVexStatementProposalData(
				UUID.randomUUID(), UUID.randomUUID(), SourceFormat.OPENVEX, "h", "{}",
				AnalysisScope.RELEASE, UUID.randomUUID(), "p", "p", LocationType.PURL,
				"CVE-1", List.of(), FindingType.VULNERABILITY,
				AnalysisState.EXPLOITABLE, null, null, null, List.of(), null, null, List.of(), null, null, null);
		assertNull(d.getDiscoveryMethod());
		assertNull(d.getRiskLevel());
		assertNull(d.getControls());
	}
}
