/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.dto.ComponentDto;
import io.reliza.model.dto.ReleaseMetricsDto;

/**
 * TPF-307: the kind DOCUMENT is chosen when a component or a product is created and never changed,
 * through the service and through the catalog alike; a DOCUMENT product is not reconciled and is
 * computed from what it pins.
 */
public class DocumentKindRulesIntegrationTest extends TriageRequeueTestBase {

	private static final String DOCUMENT_TEXT = "The DOCUMENT kind is set when a component is created";

	@Autowired private DocumentKindFixtures fx;
	@Autowired private GetComponentService getComponentService;
	@Autowired private ComponentKindPolicy componentKindPolicy;
	@Autowired private DeclarativeConfigService declarativeConfigService;

	private static RearmIdentifier spec(String value) {
		return new RearmIdentifier(RearmIdentifierType.SPECIFICATION, value);
	}

	private void refusedChange(UUID component, ComponentKind asked, String storedKind) {
		int revision = fx.componentRevision(component);
		RelizaException e = assertThrows(RelizaException.class, () -> componentService.updateComponent(
				ComponentDto.builder().uuid(component).kind(asked).build(), WU));
		assertTrue(e.getMessage().startsWith(DOCUMENT_TEXT), e.getMessage());
		assertEquals(storedKind, fx.storedKind(component));
		assertEquals(revision, fx.componentRevision(component), "the refusal writes nothing");
	}

	// T-2120
	@Test
	public void aKindChangeToOrFromDocumentIsRefused() throws RelizaException {
		UUID org = org();
		UUID generic = fx.component(org, ComponentKind.GENERIC, ComponentType.COMPONENT).getUuid();
		refusedChange(generic, ComponentKind.DOCUMENT, "GENERIC");
		UUID doc = fx.documentComponent(org, spec("THREAT_MODEL"));
		refusedChange(doc, ComponentKind.GENERIC, "DOCUMENT");

		componentService.updateComponent(ComponentDto.builder().uuid(doc).kind(ComponentKind.DOCUMENT)
				.identifiers(List.of(spec("SYSTEM_MODEL"))).build(), WU);
		assertEquals("DOCUMENT", fx.storedKind(doc));
		assertEquals(List.of(spec("SYSTEM_MODEL")), getComponentService.getComponentData(doc).orElseThrow().getIdentifiers());

		componentService.updateComponent(ComponentDto.builder().uuid(generic).kind(ComponentKind.HELM).build(), WU);
		assertEquals("HELM", fx.storedKind(generic), "GENERIC to HELM is accepted as before");
	}

	// T-2121
	@Test
	public void aDocumentProductIsNotReconciledAndIsComputedFromItsPins() throws RelizaException {
		UUID org = org();
		UUID product = fx.documentProduct(org);
		assertEquals("DOCUMENT", fx.storedKind(product));
		assertEquals(ComponentType.PRODUCT, getComponentService.getComponentData(product).orElseThrow().getType());
		assertFalse(componentKindPolicy.isScannableComponent(product));

		UUID pinless = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		UUID overDocs = fx.release(org, product, ReleaseLifecycle.DRAFT, pinless);
		ossReleaseService.updateReleaseLifecycle(overDocs, ReleaseLifecycle.ASSEMBLED, WU);
		assertNull(fx.reconcileMarker(overDocs), "a DOCUMENT product's release is not queued for the reconcile");
		assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnRescan(overDocs));
		ReleaseMetricsDto m = metricsOf(overDocs);
		assertNotNull(m.getFirstScanned(), "documents over documents read scanned, as accepted");
		assertTrue(null == m.getVulnerabilityDetails() || m.getVulnerabilityDetails().isEmpty());

		String x = findingId();
		UUID software = leaf(org, x);
		int softwareRevision = fx.metricsRevision(software);
		ReleaseMetricsDto softwareBefore = metricsOf(software);
		UUID overSoftware = fx.release(org, product, ReleaseLifecycle.DRAFT, software);
		ossReleaseService.updateReleaseLifecycle(overSoftware, ReleaseLifecycle.ASSEMBLED, WU);
		assertNull(fx.reconcileMarker(overSoftware));
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(overSoftware);
		assertNotNull(metricsOf(overSoftware).getFirstScanned());
		assertNotNull(rowOf(overSoftware, x), "the pinned software's finding is counted in the DOCUMENT product");
		assertEquals(softwareRevision, fx.metricsRevision(software), "the software release is not written by it");
		assertEquals(softwareBefore.getVulnerabilityDetails(), metricsOf(software).getVulnerabilityDetails());
	}

	private DeclarativeConfigService.ApplyResult apply(UUID org, String name, ComponentType type, ComponentKind kind,
			boolean dryRun) throws RelizaException {
		DeclarativeConfigService.CatalogSpecDto spec = new DeclarativeConfigService.CatalogSpecDto();
		DeclarativeConfigService.CatalogComponentDto c = new DeclarativeConfigService.CatalogComponentDto();
		c.setName(name);
		c.setType(type);
		c.setKind(kind);
		c.setVersionSchema("semver");
		c.setFeatureBranchVersioning("Branch.Micro");
		spec.getComponents().add(c);
		return declarativeConfigService.applyCatalog(org, spec, dryRun, null, WU);
	}

	private void createdByCatalog(UUID org, ComponentType type) throws RelizaException {
		String name = "tpf307-catalog-" + DocumentKindFixtures.suffix();
		DeclarativeConfigService.ApplyResult dry = apply(org, name, type, ComponentKind.DOCUMENT, true);
		assertEquals(0, dry.getErrors(), String.valueOf(dry.getChanges()));
		assertTrue(componentService.findComponentDataByOrgNameType(org, name, type).isEmpty(), "nothing after a dry run");
		DeclarativeConfigService.ApplyResult applied = apply(org, name, type, ComponentKind.DOCUMENT, false);
		assertEquals(0, applied.getErrors(), String.valueOf(applied.getChanges()));
		ComponentData cd = componentService.findComponentDataByOrgNameType(org, name, type).orElseThrow();
		assertEquals(ComponentKind.DOCUMENT, cd.getKind());
		assertEquals(type, cd.getType());
	}

	private void refusedByCatalog(UUID org, ComponentData cur, ComponentKind declared) throws RelizaException {
		int revision = fx.componentRevision(cur.getUuid());
		for (boolean dryRun : new boolean[] {true, false}) {
			DeclarativeConfigService.ApplyResult r = apply(org, cur.getName(), cur.getType(), declared, dryRun);
			assertEquals(1, r.getErrors(), "dry run " + dryRun + ": " + r.getChanges());
			assertTrue(r.getChanges().get(0).getMessage().startsWith(DOCUMENT_TEXT), r.getChanges().get(0).getMessage());
			assertEquals(cur.getKind().name(), fx.storedKind(cur.getUuid()));
			assertEquals(revision, fx.componentRevision(cur.getUuid()));
		}
	}

	// T-2122
	@Test
	public void theCatalogAgreesInTheDryRunAndTheApply() throws RelizaException {
		UUID org = org();
		// (a) and (e): created as DOCUMENT, a component and a product
		createdByCatalog(org, ComponentType.COMPONENT);
		createdByCatalog(org, ComponentType.PRODUCT);
		// (b) an existing GENERIC component declared DOCUMENT
		ComponentData generic = getComponentService.getComponentData(
				fx.component(org, ComponentKind.GENERIC, ComponentType.COMPONENT).getUuid()).orElseThrow();
		refusedByCatalog(org, generic, ComponentKind.DOCUMENT);
		// (c) an existing DOCUMENT component declared GENERIC
		ComponentData doc = getComponentService.getComponentData(fx.documentComponent(org)).orElseThrow();
		refusedByCatalog(org, doc, ComponentKind.GENERIC);
		// (d) an existing DOCUMENT component declared as it is
		for (boolean dryRun : new boolean[] {true, false}) {
			DeclarativeConfigService.ApplyResult r = apply(org, doc.getName(), ComponentType.COMPONENT,
					ComponentKind.DOCUMENT, dryRun);
			assertEquals(0, r.getErrors(), String.valueOf(r.getChanges()));
			assertEquals("DOCUMENT", fx.storedKind(doc.getUuid()));
		}
	}
}
