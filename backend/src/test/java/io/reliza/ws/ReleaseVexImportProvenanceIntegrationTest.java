/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.reliza.model.dto.VulnAnalysisWebDto;
import java.time.ZonedDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ConfirmedFrom;
import io.reliza.model.FindingType;
import io.reliza.model.ImportedFrom;
import io.reliza.model.LocationType;
import io.reliza.model.UserData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-4 and FDAW-211 r3's T-4 addition: the two provenances of a history entry. A
 * create with {@link ConfirmedFrom} and one with {@link ImportedFrom} each set only their own field on the first
 * entry; the two-argument create sets neither; an update after an import adds an entry without provenance.
 */
class ReleaseVexImportProvenanceIntegrationTest extends ReleaseVexImportTestBase {

	private CreateVulnAnalysisDto dto(World w, String c) {
		CreateVulnAnalysisDto d = new CreateVulnAnalysisDto();
		d.setOrg(w.orgUuid());
		d.setLocation(w.purl());
		d.setLocationType(LocationType.PURL);
		d.setFindingId(c);
		d.setFindingType(FindingType.VULNERABILITY);
		d.setScope(AnalysisScope.RELEASE);
		d.setScopeUuid(w.release());
		d.setState(AnalysisState.IN_TRIAGE);
		return d;
	}

	@Test
	void eachCreateOverloadSetsOnlyItsOwnProvenance() throws Exception {
		World w = world();
		ConfirmedFrom cf = new ConfirmedFrom(UUID.randomUUID(), ZonedDateTime.parse("2026-11-01T00:00:00Z"));
		ImportedFrom imf = new ImportedFrom(UUID.randomUUID(), UUID.randomUUID());
		VulnAnalysisData.AnalysisHistory confirmed = vulnAnalysisService.createVulnAnalysis(dto(w, cve()), WU, cf)
				.getAnalysisHistory().get(0);
		assertEquals(cf.analysis(), confirmed.getConfirmedFrom().analysis());
		assertNull(confirmed.getImportedFrom());
		VulnAnalysisData.AnalysisHistory imported = vulnAnalysisService.createVulnAnalysis(dto(w, cve()), WU, imf)
				.getAnalysisHistory().get(0);
		assertEquals(imf, imported.getImportedFrom());
		assertNull(imported.getConfirmedFrom());
		VulnAnalysisData.AnalysisHistory plain = vulnAnalysisService.createVulnAnalysis(dto(w, cve()), WU)
				.getAnalysisHistory().get(0);
		assertNull(plain.getImportedFrom());
		assertNull(plain.getConfirmedFrom());
	}

	@Test
	void anUpdateAfterAnImportAddsAnEntryWithoutProvenance() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c = cve();
		seedFindings(w.release(), finding(w.purl(), c, VulnerabilitySeverity.HIGH));
		ReleaseVexImportResult r = previewAndApply(u, w, cdxDoc(entry(c, notAffectedAnalysis(), "high", w.purl())),
				AnalysisScope.RELEASE, "AUTO_ACCEPT");
		VulnAnalysisData va = storedAnalysis(w, w.purl(), c, AnalysisScope.RELEASE);
		assertNotNull(va.getAnalysisHistory().get(0).getImportedFrom());
		assertEquals(r.artifact(), va.getAnalysisHistory().get(0).getImportedFrom().artifact());
		VulnAnalysisData after = vulnAnalysisService.updateAnalysisState(va.getUuid(), AnalysisState.EXPLOITABLE, null,
				"Reassessed by hand", null, VulnerabilitySeverity.HIGH, WU);
		assertEquals(2, after.getAnalysisHistory().size());
		assertNull(after.getAnalysisHistory().get(1).getImportedFrom());
		assertNotNull(after.getAnalysisHistory().get(0).getImportedFrom(), "the imported entry keeps it");
		// The web DTO exposes the provenance of each entry.
		VulnAnalysisWebDto web = VulnAnalysisWebDto.fromVulnAnalysisData(after);
		assertEquals(r.artifact(), web.getAnalysisHistory().get(0).getImportedFromArtifact());
		assertEquals(va.getAnalysisHistory().get(0).getImportedFrom().proposal(),
				web.getAnalysisHistory().get(0).getImportedFromProposal());
		assertNull(web.getAnalysisHistory().get(1).getImportedFromArtifact());
	}
}
