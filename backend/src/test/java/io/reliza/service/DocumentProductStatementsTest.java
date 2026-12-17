/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.dto.ReleaseMetricsDto;
import tools.jackson.databind.JsonNode;

/**
 * TPF-307: the vulnerability statements of a release of a not-scanned kind that pins software, and of a
 * scanned product above it, carry the pinned software's findings, because both store them (the rollup of
 * a release that pins, whatever its kind). A release that pins only documents keeps an empty statement.
 */
public class DocumentProductStatementsTest extends TriageRequeueTestBase {

	@Autowired private DocumentKindFixtures fx;
	@Autowired private OpenVexService openVexService;

	private ReleaseData data(UUID release) {
		return sharedReleaseService.getReleaseData(release).orElseThrow();
	}

	/** The ids of the VDR's vulnerabilities; empty when the array is absent. */
	private Set<String> vdrIds(UUID release) throws Exception {
		String vdr = releaseService.generateVdr(data(release), false, null, null);
		JsonNode vulns = Utils.OM.readTree(vdr).get("vulnerabilities");
		Set<String> out = new HashSet<>();
		if (null != vulns) vulns.forEach(v -> out.add(v.get("id").asString()));
		return out;
	}

	/** A computed ASSEMBLED release of a fresh DOCUMENT product that pins {@code pins}. */
	private UUID documentProductRelease(UUID org, UUID... pins) throws Exception {
		UUID r = fx.release(org, fx.documentProduct(org), ReleaseLifecycle.ASSEMBLED, pins);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);
		return r;
	}

	private static boolean noFindings(ReleaseMetricsDto m) {
		return null == m.getVulnerabilityDetails() || m.getVulnerabilityDetails().isEmpty();
	}

	// T-2155
	@Test
	public void aDocumentProductThatPinsSoftwareStatesItsFindings() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID a = leaf(org, x);
		UUID m = documentProductRelease(org, a);
		assertTrue(vdrIds(m).contains(x));
		assertNotNull(releaseService.generateCdxVex(data(m), false, false, null, null));
		assertNotNull(openVexService.generateOpenVex(data(m), false, false, null, null));
		assertNotNull(metricsOf(m).getFirstScanned());
		assertNotNull(rowOf(m, x));
	}

	// T-2156
	@Test
	public void aReleaseThatPinsOnlyDocumentsKeepsAnEmptyStatement() throws Exception {
		UUID org = org();
		UUID dd = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(dd);
		UUID o = documentProductRelease(org, dd);
		assertTrue(vdrIds(o).isEmpty());
		assertTrue(vdrIds(dd).isEmpty());
	}

	// T-2157
	@Test
	public void deeperPinsCyclesAndPinsThatDoNotResolve() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID a = leaf(org, x);
		// (a) one level deeper
		UUID middle = documentProductRelease(org, a);
		UUID n = documentProductRelease(org, middle);
		assertTrue(vdrIds(n).contains(x));

		// (b) a cycle written past the writers' checks: pending at both ends, and every call returns
		UUID c1 = fx.release(org, fx.documentProduct(org), ReleaseLifecycle.ASSEMBLED);
		UUID c2 = fx.release(org, fx.documentProduct(org), ReleaseLifecycle.ASSEMBLED);
		mergeReleaseRecord(c1, "{\"parentReleases\": [{\"release\": \"" + c2 + "\", \"deliverables\": []}]}");
		mergeReleaseRecord(c2, "{\"parentReleases\": [{\"release\": \"" + c1 + "\", \"deliverables\": []},"
				+ " {\"release\": \"" + a + "\", \"deliverables\": []}]}");
		for (int i = 0; i < 2; i++) {
			releaseMetricsComputeService.computeReleaseMetricsOnRescan(c1);
			releaseMetricsComputeService.computeReleaseMetricsOnRescan(c2);
		}
		assertNull(metricsOf(c1).getFirstScanned());
		assertNull(metricsOf(c2).getFirstScanned());
		assertNotNull(releaseService.generateCdxVex(data(c1), false, false, null, null));

		// (c) a pin that does not resolve: the no-BOM anchor
		UUID dangling = fx.release(org, fx.documentProduct(org), ReleaseLifecycle.ASSEMBLED);
		mergeReleaseRecord(dangling, "{\"parentReleases\": [{\"release\": \"" + UUID.randomUUID() + "\", \"deliverables\": []}]}");
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(dangling);
		assertNotNull(metricsOf(dangling).getFirstScanned());
		assertTrue(noFindings(metricsOf(dangling)));
		assertNotNull(releaseService.generateVdr(data(dangling), false, null, null));
	}

	// T-2161
	@Test
	public void aScannedProductAboveADocumentProductStatesWhatItPins() throws Exception {
		UUID org = org();
		String x = findingId();
		String y = findingId();
		UUID a = leaf(org, x);
		UUID b = leaf(org, y);
		UUID m = documentProductRelease(org, a);
		UUID p = product(org, m, b);
		assertEquals(Set.of(x, y), vdrIds(p));
		assertNotNull(rowOf(p, x));
		assertNotNull(rowOf(p, y));

		UUID dd = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		UUID o = documentProductRelease(org, dd);
		UUID p0 = product(org, o, b);
		Set<String> control = vdrIds(p0);
		assertTrue(control.contains(y));
		assertFalse(control.contains(x), "X on P comes through M");
	}
}
