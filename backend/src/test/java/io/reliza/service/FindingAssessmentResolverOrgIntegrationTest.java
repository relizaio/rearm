/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.Organization;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;

/**
 * FDAW-17 / FDAW-73 row 5, another organisation's release (F-7, REQ-346) and a failed read (rule 8): a
 * finding source that names a release of another organisation is skipped before any query, and a read that
 * fails throws to the caller instead of letting another record answer.
 */
class FindingAssessmentResolverOrgIntegrationTest extends AssessmentIntegrationTestBase {

	@MockitoSpyBean VulnAnalysisService analysisSpy;

	private Organization org2;
	private UUID foreign;

	/** In org2, for (CVE-A, P1): a RELEASE record on F and an ORG record, both NOT_AFFECTED and complete. */
	@BeforeEach
	void anotherOrganisation() throws Exception {
		org2 = testInitializer.obtainOrganization();
		foreign = componentReleaseIn(org2, null).release();
		record(org2, AnalysisScope.RELEASE, foreign, P1, CVE_A, AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_PRESENT, "Not shipped.", null, DiscoveryMethod.SBOM_ANALYSIS, null, null);
		record(org2, AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_PRESENT, "Not shipped.", null, DiscoveryMethod.SBOM_ANALYSIS, null, null);
	}

	private UUID releaseWithSources(UUID... sourceReleases) throws Exception {
		UUID pr = componentRelease(null).release();
		FindingSourceDto[] sources = new FindingSourceDto[sourceReleases.length];
		for (int i = 0; i < sourceReleases.length; i++) sources[i] = source(sourceReleases[i], null);
		seedFindings(pr, finding(P1, CVE_A, sources));
		clearInvocations(analysisSpy);
		return pr;
	}

	private ResolvedFinding only(UUID release) throws Exception {
		List<ResolvedFinding> lines = findingAssessmentResolver.resolve(rd(release), null);
		assertEquals(1, lines.size());
		return lines.get(0);
	}

	@Test
	void aForeignSourceIsNeverRead() throws Exception {
		// (x1)
		UUID pr = releaseWithSources(foreign);
		ResolvedFinding l = only(pr);
		assertNull(l.record());
		assertNull(l.entry());
		assertNull(l.effectiveState());
		verify(analysisSpy, never()).findAllVulnAnalysisAffectingRelease(foreign);
	}

	@Test
	void aForeignReleaseRecordDoesNotOutrankTheOwnOrgRecord() throws Exception {
		// (x2)
		VulnAnalysisData own = record(AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.EXPLOITABLE);
		UUID pr = releaseWithSources(foreign);
		ResolvedFinding l = only(pr);
		assertEquals(own.getUuid(), l.record().getUuid());
		assertEquals(AnalysisState.EXPLOITABLE, l.effectiveState());
	}

	@Test
	void aChildOfTheSameOrganisationIsReadOnce() throws Exception {
		// (x3), the control
		UUID child = componentRelease(null).release();
		VulnAnalysisData childRecord = record(org, AnalysisScope.RELEASE, child, P1, CVE_A, AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_PRESENT, "Not shipped.", null, DiscoveryMethod.SBOM_ANALYSIS, null, null);
		UUID pr = releaseWithSources(child);
		ResolvedFinding l = only(pr);
		assertEquals(childRecord.getUuid(), l.record().getUuid());
		assertEquals(AnalysisState.NOT_AFFECTED, l.effectiveState());
		verify(analysisSpy).findAllVulnAnalysisAffectingRelease(child);
		// a second source that names the release itself: the same result, and the release is read once
		UUID pr2 = componentRelease(null).release();
		seedFindings(pr2, finding(P1, CVE_A, source(child, null), source(pr2, null)));
		clearInvocations(analysisSpy);
		assertEquals(childRecord.getUuid(), only(pr2).record().getUuid());
		verify(analysisSpy, times(1)).findAllVulnAnalysisAffectingRelease(pr2);
	}

	@Test
	void aForeignSourceBesideAChildLeavesTheChildsRecord() throws Exception {
		// (x4)
		UUID child = componentRelease(null).release();
		VulnAnalysisData childRecord = record(AnalysisScope.RELEASE, child, P1, CVE_A, AnalysisState.NOT_AFFECTED);
		UUID pr = releaseWithSources(foreign, child);
		assertEquals(childRecord.getUuid(), only(pr).record().getUuid());
		verify(analysisSpy, never()).findAllVulnAnalysisAffectingRelease(foreign);
	}

	@Test
	void aSourceNamingNoReleaseIsSkipped() throws Exception {
		// (x5)
		VulnAnalysisData own = record(AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.EXPLOITABLE);
		UUID pr = releaseWithSources(UUID.randomUUID());
		assertEquals(own.getUuid(), only(pr).record().getUuid());
	}

	@Test
	void aFailedReadOfTheReleaseThrows() throws Exception {
		record(AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.EXPLOITABLE);
		UUID pr = releaseWithSources();
		RuntimeException boom = new RuntimeException("the read failed");
		doThrow(boom).when(analysisSpy).findAllVulnAnalysisAffectingRelease(pr);
		assertSame(boom, assertThrows(RuntimeException.class, () -> findingAssessmentResolver.resolve(rd(pr), null)));
		assertSame(boom, assertThrows(RuntimeException.class, () -> findingAssessmentResolver.snapshot(rd(pr))));
		assertSame(boom, assertThrows(RuntimeException.class, () -> releaseService.generateVdr(rd(pr), true, null, null)));
	}

	@Test
	void aFailedReadOfAKeptSourceThrows() throws Exception {
		UUID child = componentRelease(null).release();
		record(AnalysisScope.RELEASE, child, P1, CVE_A, AnalysisState.NOT_AFFECTED);
		record(AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.EXPLOITABLE);
		UUID pr = releaseWithSources(child);
		RuntimeException boom = new RuntimeException("the read failed");
		doThrow(boom).when(analysisSpy).findAllVulnAnalysisAffectingRelease(child);
		assertSame(boom, assertThrows(RuntimeException.class, () -> findingAssessmentResolver.resolve(rd(pr), null)));
		assertSame(boom, assertThrows(RuntimeException.class, () -> findingAssessmentResolver.snapshot(rd(pr))));
		assertSame(boom, assertThrows(RuntimeException.class, () -> releaseService.generateVdr(rd(pr), true, null, null)));
	}
}
