/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ParentRelease;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.dto.ReleaseDto;

/**
 * SAFE-3 q10 and q12 (REQ-319 (a), (b), architecture 3.11): a write to a release's own inventory
 * inputs (its artifacts, source code entry, inbound deliverables, dependencies, or its base
 * variant's outbound deliverables) commits the release's reconcile request in its own transaction;
 * a write that leaves them as they were requests nothing. The merged-SBOM routine is stubbed out,
 * so a marker can only come from the writer's transaction. The holder fan-out of deliverable and
 * entry writes is {@link InventoryHolderReconcileRequestIntegrationTest}.
 */
class InventoryReconcileRequestIntegrationTest extends InventoryReconcileRequestTestBase {

	// ----- q10: updateRelease, createRelease, clearOutboundDeliverables -----

	@Test
	void updateReleaseRemovingAnArtifactMarksTheRelease() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID keep = otherArtifact(org);
		UUID drop = otherArtifact(org);
		UUID r = release(c, b -> b.artifacts(List.of(keep, drop)));

		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(r).artifacts(new LinkedList<>(List.of(keep))).build(), WU);
		assertEquals(List.of(keep), sharedReleaseService.getReleaseData(r).orElseThrow().getArtifacts(), "fixture");
		assertMarked(r, "an artifact removed by updateRelease marks the release");
	}

	@Test
	void updateReleaseChangingTheSourceCodeEntryMarksTheRelease() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID first = sce(c);
		UUID second = sce(c);
		UUID r = release(c, b -> b.sourceCodeEntry(first));

		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(r).sourceCodeEntry(second).build(), WU);
		assertEquals(second, sharedReleaseService.getReleaseData(r).orElseThrow().getSourceCodeEntry(), "fixture");
		assertMarked(r, "a changed source code entry marks the release");
	}

	@Test
	void updateReleaseAddingAnInboundDeliverableMarksTheRelease() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID d = deliverable(c);
		UUID r = release(c);

		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(r).inboundDeliverables(List.of(d)).build(), WU);
		assertEquals(List.of(d), sharedReleaseService.getReleaseData(r).orElseThrow().getInboundDeliverables(), "fixture");
		assertMarked(r, "an added inbound deliverable marks the release");
	}

	@Test
	void updateReleaseAddingOrRemovingADependencyMarksTheProduct() throws RelizaException {
		UUID org = org();
		Comp dep = component(org, ComponentType.COMPONENT);
		UUID c1 = release(dep);
		UUID c2 = release(dep);
		Comp product = component(org, ComponentType.PRODUCT);

		UUID p = release(product, b -> b.parentReleases(parents(c1)));
		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(p).parentReleases(parents(c1, c2)).build(), WU);
		assertEquals(2, sharedReleaseService.getReleaseData(p).orElseThrow().getParentReleases().size(), "fixture");
		assertMarked(p, "an added dependency marks the product");

		UUID p2 = release(product, b -> b.parentReleases(parents(c1, c2)));
		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(p2).parentReleases(parents(c1)).build(), WU);
		assertEquals(1, sharedReleaseService.getReleaseData(p2).orElseThrow().getParentReleases().size(), "fixture");
		assertMarked(p2, "a removed dependency marks the product");
	}

	@Test
	void createReleaseWithInboundDeliverablesOrDependenciesOnlyMarksTheRelease() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID d = deliverable(c);
		UUID withInbound = newRelease(c, b -> b.inboundDeliverables(List.of(d)));
		assertMarked(withInbound, "a new release with inbound deliverables only is marked");

		UUID dep = release(c);
		Comp product = component(org, ComponentType.PRODUCT);
		UUID withDeps = newRelease(product, b -> b.parentReleases(parents(dep)));
		assertMarked(withDeps, "a new product release with dependencies only is marked");

		UUID bare = newRelease(c, b -> {});
		assertNotMarked(bare, "a new release with no inventory input is not marked");
	}

	@Test
	void clearOutboundDeliverablesOnTheBaseVariantMarksTheRelease() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		addOutbound(r, deliverable(c));
		clearMarkers(r);

		variantService.clearOutboundDeliverables(variantService.getBaseVariantForRelease(r).getUuid(), WU);
		assertTrue(variantService.getBaseVariantForRelease(r).getOutboundDeliverables().isEmpty(), "fixture");
		assertMarked(r, "clearing the outbound deliverables marks the release");
	}

	@Test
	void updateReleaseOfNotesAndTagsOnlyMarksNothing() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID held = otherArtifact(org);
		UUID r = release(c, b -> b.artifacts(List.of(held)));
		int revision = sharedReleaseService.getRelease(r).orElseThrow().getRevision();

		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(r).notes("safe3v " + UUID.randomUUID())
				.tags(List.of(new TagRecord("safe3v", "yes", Removable.YES))).build(), WU);
		assertEquals(revision + 1, sharedReleaseService.getRelease(r).orElseThrow().getRevision(), "fixture: saved");
		assertNotMarked(r, "notes and tags are not inventory inputs");
	}

	@Test
	void aSaveThatReordersTheArtifactListMarksNothing() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID a1 = otherArtifact(org);
		UUID a2 = otherArtifact(org);
		UUID r = release(c, b -> b.artifacts(List.of(a1, a2)));

		Release stored = sharedReleaseService.getRelease(r).orElseThrow();
		ReleaseData rd = ReleaseData.dataFromRecord(stored);
		rd.setArtifacts(new LinkedList<>(List.of(a2, a1)));
		ossReleaseService.saveRelease(stored, rd, WU);
		assertEquals(List.of(a2, a1), sharedReleaseService.getReleaseData(r).orElseThrow().getArtifacts(),
				"fixture: the reordered list is stored");
		assertNotMarked(r, "order is not an inventory change");
	}

	// ----- q12: writes that change no inventory, and the documented superset -----

	@Test
	void archivingAHeldDeliverableMarksNothing() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		UUID d = deliverable(c);
		addOutbound(r, d);
		deliverableService.addArtifact(d, otherArtifact(org), WU);
		clearMarkers(r);

		deliverableService.archiveDeliverable(d, WU);
		assertEquals(StatusEnum.ARCHIVED, getDeliverableService.getDeliverableData(d).orElseThrow().getStatus(), "fixture");
		assertNotMarked(r, "a status-only deliverable save is not an inventory change");
	}

	@Test
	void archivingAHeldArtifactMarksNothing() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID a = bomArtifact(org, newDigest());
		UUID r = release(c, b -> b.artifacts(List.of(a)));

		artifactService.archiveArtifact(a, WU);
		assertEquals(StatusEnum.ARCHIVED, artifactService.getArtifactData(a).orElseThrow().getStatus(), "fixture");
		assertNotMarked(r, "archiving an artifact changes no release's inventory list");
	}

	@Test
	void appendingANonBomArtifactToTheReleaseListMarksIt() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		UUID vdr = otherArtifact(org);

		// what ReleaseTriggerService's VDR snapshot does: append to the list and save the release
		Release stored = sharedReleaseService.getRelease(r).orElseThrow();
		ReleaseData rd = ReleaseData.dataFromRecord(stored);
		rd.getArtifacts().add(vdr);
		ossReleaseService.saveRelease(stored, rd, WU);
		assertMarked(r, "any change of the artifact list marks the release (the superset of P8)");
	}

	private static List<ParentRelease> parents(UUID... releases) {
		List<ParentRelease> list = new LinkedList<>();
		for (UUID r : releases) list.add(ParentRelease.minimalParentReleaseFactory(r));
		return list;
	}
}
