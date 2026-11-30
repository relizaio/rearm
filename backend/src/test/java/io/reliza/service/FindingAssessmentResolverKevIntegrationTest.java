/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.AssessmentSnapshot;
import io.reliza.model.IntegrationData.IntegrationType;
import io.reliza.model.KevSource;
import io.reliza.model.Organization;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasType;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.service.kev.KevCatalogStateService;

/**
 * FDAW-17 / FDAW-73 row 5, live KEV (k1) to (k9) (REQ-343) and the snapshot (rule 8): whether a finding is
 * KEV is read from the organisation's KEV assertions of every source when it is resolved, never from the
 * stored flag, and resolving writes nothing.
 */
class FindingAssessmentResolverKevIntegrationTest extends AssessmentIntegrationTestBase {

	@Autowired KevCatalogStateService kevCatalogStateService;

	private boolean kevOf(UUID release, String cve) throws Exception {
		for (ResolvedFinding l : findingAssessmentResolver.resolve(rd(release), null)) {
			if (cve.equals(l.finding().vulnId())) return l.knownExploited();
		}
		throw new AssertionError(cve + " not resolved");
	}

	@Test
	void aListedCveIsKevWhateverTheStoredFlagAndNothingIsWritten() throws Exception {
		// (k1)
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A, false));
		listInKev(org.getUuid(), CVE_A);
		assertTrue(kevOf(w.release(), CVE_A));
		assertEquals(Boolean.FALSE, rd(w.release()).getMetrics().getVulnerabilityDetails().get(0).knownExploited());
		// (k5) the listing is later revoked: still KEV
		listInKev(org.getUuid(), CVE_Z);
		assertTrue(kevOf(w.release(), CVE_A));
	}

	@Test
	void anUnlistedCveIsNotKevWhateverTheStoredFlag() throws Exception {
		// (k2), (k3)
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A, true), finding(P2, CVE_B, (Boolean) null));
		listInKev(org.getUuid(), CVE_Z);
		assertFalse(kevOf(w.release(), CVE_A));
		assertFalse(kevOf(w.release(), CVE_B));
	}

	@Test
	void aListedAliasMakesTheFindingKev() throws Exception {
		// (k4)
		World w = componentRelease(null);
		VulnerabilityDto ghsa = new VulnerabilityDto(P1, "GHSA-aaaa-bbbb-cccc", ReleaseMetricsDto.VulnerabilitySeverity.HIGH,
				Set.of(new VulnerabilityAliasDto(VulnerabilityAliasType.CVE, CVE_A)), Set.of(), Set.of(), null, null, ATTRIBUTED, null, null,
				null, null, null, null);
		seedFindings(w.release(), ghsa);
		listInKev(org.getUuid(), CVE_A);
		assertTrue(kevOf(w.release(), "GHSA-aaaa-bbbb-cccc"));
	}

	@Test
	void onlyTheReleasesOrganisationsCatalogCounts() throws Exception {
		// (k6)
		Organization org2 = testInitializer.obtainOrganization();
		listInKev(org2.getUuid(), CVE_B);
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A), finding(P1, CVE_B));
		listInKev(org.getUuid(), CVE_A);
		assertTrue(kevOf(w.release(), CVE_A));
		assertFalse(kevOf(w.release(), CVE_B));
	}

	@Test
	void anOrganisationWithoutACatalogRowHasNoKevFinding() throws Exception {
		// (k7)
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A, true));
		assertFalse(kevOf(w.release(), CVE_A));
	}

	@Test
	void aListingOfASourceTurnedOffStaysKev() throws Exception {
		// (k8)
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A));
		listIn(org.getUuid(), KevSource.CISA, CVE_A);
		integrationService.upsertKevIntegration(org.getUuid(), IntegrationType.CISA_KEV, false, null, WU);
		assertTrue(kevOf(w.release(), CVE_A));
	}

	@Test
	void aListingOfASourceOtherThanTheCatalogStateNamesIsKev() throws Exception {
		// (k9)
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A));
		usableCatalog(org.getUuid());
		listIn(org.getUuid(), KevSource.VULNCHECK, CVE_A);
		integrationService.upsertKevIntegration(org.getUuid(), IntegrationType.VULNCHECK_KEV, false,
				"tok-" + UUID.randomUUID(), WU);
		assertEquals(KevSource.CISA, kevCatalogStateService.forOrg(org.getUuid()).orElseThrow().source());
		assertTrue(kevOf(w.release(), CVE_A));
	}

	@Test
	void theSnapshotIsTheResolvedFindingsAndTheCatalogState() throws Exception {
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A), finding(P2, CVE_B));
		listInKev(org.getUuid(), CVE_A);
		// an organisation made by createOrganization has CISA KEV enabled and never synchronized
		AssessmentSnapshot unsynced = findingAssessmentResolver.snapshot(rd(w.release()));
		assertEquals(w.release(), unsynced.release());
		assertEquals(findingAssessmentResolver.resolve(rd(w.release()), null), unsynced.findings());
		assertEquals(kevCatalogStateService.forOrg(org.getUuid()), unsynced.catalog());
		assertNull(unsynced.catalog().orElseThrow().syncedAt());
		usableCatalog(org.getUuid());
		AssessmentSnapshot usable = findingAssessmentResolver.snapshot(rd(w.release()));
		assertEquals(kevCatalogStateService.forOrg(org.getUuid()), usable.catalog());
		assertNotNull(usable.catalog().orElseThrow().syncedAt());
		assertEquals(List.of(false, true), usable.findings().stream().map(ResolvedFinding::knownExploited).toList());
	}
}
