/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * TPF-307: a DOCUMENT component a person creates is kept out of scanning at every entry point that
 * reads a release's own artifacts (the reconcile enqueue and drain, the metrics compute of a release
 * that pins nothing, the product rollup, the forced reconcile), and a software component beside it
 * still goes through each of them.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class DocumentKindScanSkipIntegrationTest {

	private static final RearmIdentifier SYSTEM_MODEL = new RearmIdentifier(RearmIdentifierType.SPECIFICATION, "SYSTEM_MODEL");
	/** 2096-10-30: a first scan no compute of today can have written. */
	private static final double FAR_FUTURE_EPOCH = 4.0e9;

	@Autowired private TestInitializer testInitializer;
	@Autowired private DocumentKindFixtures fx;
	@Autowired private GetComponentService getComponentService;
	@Autowired private OssReleaseService ossReleaseService;
	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private SbomComponentService sbomComponentService;
	@Autowired private ReleaseMetricsComputeService releaseMetricsComputeService;
	@Autowired private ComponentKindPolicy componentKindPolicy;
	@Autowired private ReleaseArtifactIndexRepository releaseArtifactIndexRepository;

	private UUID org() {
		return testInitializer.obtainOrganization().getUuid();
	}

	private Release row(UUID uuid) {
		return releaseRepository.findById(uuid).orElseThrow();
	}

	private static Object metric(Release r, String key) {
		Map<String, Object> m = r.getMetrics();
		return null == m ? null : m.get(key);
	}

	// T-2110
	@Test
	public void aDocumentComponentIsCreatedAndIsNotScanned() throws RelizaException {
		UUID org = org();
		UUID doc = fx.documentComponent(org, SYSTEM_MODEL);
		assertEquals("DOCUMENT", fx.storedKind(doc));
		ComponentData cd = getComponentService.getComponentData(doc).orElseThrow();
		assertEquals(List.of(SYSTEM_MODEL), cd.getIdentifiers());
		assertFalse(componentKindPolicy.isScannableComponent(doc));
		assertTrue(componentKindPolicy.isScannableComponent(fx.softwareComponent(org, ComponentType.COMPONENT)));
	}

	// T-2111
	@Test
	public void aDocumentReleaseIsNeverQueuedForTheReconcile() throws RelizaException {
		UUID org = org();
		UUID doc = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.DRAFT);
		ossReleaseService.updateReleaseLifecycle(doc, ReleaseLifecycle.ASSEMBLED, DocumentKindFixtures.WU);
		assertNull(fx.reconcileMarker(doc), "a document release reaching ASSEMBLED is not queued");
		UUID bom = fx.bomArtifact(org);
		fx.attach(doc, bom);
		sbomComponentService.requestReconcile(doc);
		assertNull(fx.reconcileMarker(doc), "nor when a BOM is attached and the reconcile asked for");
		fx.map(org, bom);

		UUID sw = fx.release(org, fx.softwareComponent(org, ComponentType.COMPONENT), ReleaseLifecycle.DRAFT);
		ossReleaseService.updateReleaseLifecycle(sw, ReleaseLifecycle.ASSEMBLED, DocumentKindFixtures.WU);
		assertNotNull(fx.reconcileMarker(sw), "a software release still is");
	}

	// T-2112
	@Test
	public void aQueuedDocumentReleaseIsDroppedOnDequeue() throws RelizaException {
		UUID org = org();
		UUID doc = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		UUID sw = fx.release(org, fx.softwareComponent(org, ComponentType.COMPONENT), ReleaseLifecycle.ASSEMBLED);
		releaseRepository.markSbomReconcileRequested(doc);
		releaseRepository.markSbomReconcileRequested(sw);
		assertTrue(sbomComponentService.dropIfNotScannable(doc));
		assertNull(fx.reconcileMarker(doc));
		assertFalse(sbomComponentService.dropIfNotScannable(sw));
		assertNotNull(fx.reconcileMarker(sw), "a software release stays queued");
	}

	// T-2113
	@Test
	public void aDocumentReleaseThatPinsNothingIsSettledWithoutMetrics() throws RelizaException {
		UUID org = org();
		UUID doc = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		UUID bom = fx.bomArtifact(org);
		fx.attach(doc, bom);
		int revision = fx.metricsRevision(doc);

		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(doc));
		Release after = row(doc);
		assertNull(metric(after, "firstScanned"));
		assertNotNull(metric(after, "lastScanned"), "only the finder's watermark moves");
		assertEquals(revision, after.getMetricsRevision());
		assertEquals(0, fx.auditRows(doc));
		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnNonRescan(row(doc)));
		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(doc), "a second compute writes nothing either");
		assertEquals(revision, fx.metricsRevision(doc));
		assertEquals(0, fx.auditRows(doc));
		fx.map(org, bom);
	}

	// T-2114
	@Test
	public void aDocumentChildThatPinsNothingNeitherHoldsNorFeedsItsProduct() throws RelizaException {
		UUID org = org();
		UUID doc = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		// The state a rollup must not read: a first scan far in the future, stored on the document child.
		Release docRow = row(doc);
		Map<String, Object> seeded = new HashMap<>();
		seeded.put("firstScanned", FAR_FUTURE_EPOCH);
		docRow.setMetrics(seeded);
		releaseRepository.save(docRow);
		UUID sw = fx.release(org, fx.softwareComponent(org, ComponentType.COMPONENT), ReleaseLifecycle.ASSEMBLED);
		UUID product = fx.release(org, fx.softwareComponent(org, ComponentType.PRODUCT), ReleaseLifecycle.ASSEMBLED, doc, sw);

		releaseMetricsComputeService.computeReleaseMetricsOnRescan(product);
		assertNull(metric(row(product), "firstScanned"), "the unscanned software child holds the product");
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(sw);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(product);
		Object first = metric(row(product), "firstScanned");
		assertNotNull(first, "the document child does not hold it");
		assertTrue(((Number) first).doubleValue() < 3.8e9, "and the document child's stored first scan is not read: " + first);
		assertTrue(ZonedDateTime.now().plusDays(1).toEpochSecond() > ((Number) first).doubleValue());
	}

	// T-2116
	@Test
	public void aForcedReconcileMapsNothingOfADocumentRelease() throws RelizaException {
		UUID org = org();
		UUID d = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		UUID a = fx.bomArtifact(org);
		fx.attach(d, a);
		UUID p = fx.release(org, fx.softwareComponent(org, ComponentType.PRODUCT), ReleaseLifecycle.ASSEMBLED, d);
		UUID s = fx.release(org, fx.softwareComponent(org, ComponentType.COMPONENT), ReleaseLifecycle.ASSEMBLED);
		UUID b = fx.bomArtifact(org);
		fx.attach(s, b);
		UUID q = fx.release(org, fx.documentProduct(org), ReleaseLifecycle.ASSEMBLED, d, s);

		for (UUID forced : List.of(d, p)) {
			sbomComponentService.forceReconcileWithDeps(forced);
			assertFalse(fx.mapped(a), "no map row for the document's BOM after forcing " + forced);
			assertTrue(releaseArtifactIndexRepository.findByOrgAndReleaseUuid(org, d).isEmpty(),
					"no index row for the document release after forcing " + forced);
		}
		sbomComponentService.forceReconcileWithDeps(q);
		assertFalse(fx.mapped(a), "the DOCUMENT product's cascade leaves the document child alone");
		assertTrue(fx.mapped(b), "and still reconciles its scanned child");
		assertTrue(releaseArtifactIndexRepository.findByOrgAndReleaseUuid(org, q).isEmpty(),
				"the DOCUMENT product release itself is not reconciled");
		fx.map(org, a);
	}
}
