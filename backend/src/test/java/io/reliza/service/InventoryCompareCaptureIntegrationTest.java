/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Deliverable;
import io.reliza.model.DeliverableData;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.SourceCodeEntry;
import io.reliza.model.SourceCodeEntryData;
import io.reliza.model.SourceCodeEntryData.SCEArtifact;
import io.reliza.model.Variant;
import io.reliza.model.VariantData;
import io.reliza.model.dto.ArtifactDto;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * SAFE-3 q14 (REQ-319 (a)-(d), REQ-321, decision d13, architecture 3.12): each compare that decides
 * a reconcile request takes its before-value before the save method's first setter on the entity.
 *
 * <p>Each case runs in one transaction that first loads the entity through the service getter and
 * keeps the reference, then calls the real writer, which joins the transaction and so saves that
 * same managed instance. Inside the transaction the test asserts the trap is live: the loaded
 * reference is still managed and now carries the new value, so a compare that read the stored row
 * after the save (or a native read, flushed first) would see no change and request nothing. The
 * markers are read after the commit. Every negative case is the same setup with the inventory input
 * unchanged.
 */
class InventoryCompareCaptureIntegrationTest extends InventoryReconcileRequestTestBase {

	@PersistenceContext
	private EntityManager entityManager;

	// ----- (a) saveRelease -----

	@Test
	void saveReleaseComparesTheStoredInputsTakenBeforeItsSetters() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		UUID added = otherArtifact(org);

		inTx(() -> {
			Release loaded = sharedReleaseService.getRelease(r).orElseThrow();
			ReleaseData rd = ReleaseData.dataFromRecord(loaded);
			rd.setArtifacts(new LinkedList<>(List.of(added)));
			ossReleaseService.saveRelease(loaded, rd, WU);
			assertTrue(entityManager.contains(loaded), "the loaded release is the managed instance saved");
			assertEquals(List.of(added), ReleaseData.dataFromRecord(loaded).getArtifacts(),
					"the save changed the loaded instance: a read after it would see the new list");
			return null;
		});
		assertMarked(r, "a changed artifact list requests the release's reconcile");
	}

	@Test
	void saveReleaseOfNotesOnlyRequestsNothing() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);

		inTx(() -> {
			Release loaded = sharedReleaseService.getRelease(r).orElseThrow();
			ReleaseData rd = ReleaseData.dataFromRecord(loaded);
			rd.setNotes("safe3v notes " + UUID.randomUUID());
			ossReleaseService.saveRelease(loaded, rd, WU);
			assertTrue(entityManager.contains(loaded));
			assertEquals(rd.getNotes(), ReleaseData.dataFromRecord(loaded).getNotes());
			return null;
		});
		assertNotMarked(r, "a save that leaves every inventory input as it was requests nothing");
	}

	// ----- (b) clearOutboundDeliverables -----

	@Test
	void clearOutboundDeliverablesRequestsTheReleasesReconcile() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		addOutbound(r, deliverable(c));
		clearMarkers(r);
		UUID variant = variantService.getBaseVariantForRelease(r).getUuid();

		inTx(() -> {
			Variant loaded = variantService.getVariant(variant).orElseThrow();
			variantService.clearOutboundDeliverables(variant, WU);
			assertTrue(entityManager.contains(loaded), "the loaded variant is the managed instance saved");
			assertTrue(VariantData.dataFromRecord(loaded).getOutboundDeliverables().isEmpty(),
					"the save changed the loaded instance: a read after it would see the empty set");
			return null;
		});
		assertMarked(r, "removing the outbound deliverables requests the release's reconcile");
	}

	@Test
	void clearOutboundDeliverablesOfAVariantWithNoneRequestsNothing() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		UUID variant = variantService.getBaseVariantForRelease(r).getUuid();

		inTx(() -> {
			Variant loaded = variantService.getVariant(variant).orElseThrow();
			variantService.clearOutboundDeliverables(variant, WU);
			assertTrue(entityManager.contains(loaded));
			return null;
		});
		assertNotMarked(r, "a variant with no outbound deliverables is not saved and requests nothing");
	}

	// ----- (c) saveDeliverable -----

	@Test
	void saveDeliverableComparesTheStoredArtifactsTakenBeforeItsSetters() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		UUID d = deliverable(c);
		addOutbound(r, d);
		UUID r2 = release(c, b -> b.inboundDeliverables(List.of(d)));
		clearMarkers(r, r2);
		UUID added = otherArtifact(org);

		inTx(() -> {
			Deliverable loaded = getDeliverableService.getDeliverable(d).orElseThrow();
			deliverableService.addArtifact(d, added, WU);
			assertTrue(entityManager.contains(loaded), "the loaded deliverable is the managed instance saved");
			assertTrue(DeliverableData.dataFromRecord(loaded).getArtifacts().contains(added),
					"the save changed the loaded instance: a read after it would see the new artifact");
			return null;
		});
		assertMarked(r, "the release holding the deliverable as outbound is marked");
		assertMarked(r2, "the release holding the deliverable as inbound is marked");
	}

	@Test
	void aStatusOnlyDeliverableSaveRequestsNothing() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		UUID d = deliverable(c);
		addOutbound(r, d);
		UUID r2 = release(c, b -> b.inboundDeliverables(List.of(d)));
		clearMarkers(r, r2);

		inTx(() -> {
			Deliverable loaded = getDeliverableService.getDeliverable(d).orElseThrow();
			deliverableService.archiveDeliverable(d, WU);
			assertTrue(entityManager.contains(loaded));
			assertEquals(StatusEnum.ARCHIVED, DeliverableData.dataFromRecord(loaded).getStatus());
			return null;
		});
		assertNotMarked(r, "archiving leaves the artifact set as it was");
		assertNotMarked(r2, "archiving leaves the artifact set as it was");
	}

	// ----- (d) saveSourceCodeEntry -----

	@Test
	void saveSourceCodeEntryComparesTheStoredArtifactsTakenBeforeItsSetters() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID e = sce(c);
		UUID r = release(c, b -> b.sourceCodeEntry(e));
		UUID r2 = release(c, b -> b.sourceCodeEntry(e));
		UUID added = otherArtifact(org);
		SCEArtifact art = new SCEArtifact(added, c.component());

		inTx(() -> {
			SourceCodeEntry loaded = getSourceCodeEntryService.getSourceCodeEntry(e).orElseThrow();
			sourceCodeEntryService.addArtifact(e, art, WU);
			assertTrue(entityManager.contains(loaded), "the loaded entry is the managed instance saved");
			assertTrue(SourceCodeEntryData.dataFromRecord(loaded).getArtifacts().contains(art),
					"the save changed the loaded instance: a read after it would see the new artifact");
			return null;
		});
		assertMarked(r, "a release referencing the entry is marked");
		assertMarked(r2, "the other release referencing the entry is marked");
	}

	@Test
	void aMergeOfTheSameCommitWithNoNewArtifactRequestsNothing() throws RelizaException {
		UUID org = org();
		String uri = "github.com/example/safe3v-" + UUID.randomUUID();
		Comp c = componentWithVcs(org, uri);
		String commit = randomCommit();
		UUID existing = otherArtifact(org);
		UUID e = populate(c, uri, commit, List.of(new SCEArtifact(existing, c.component())));
		UUID r = release(c, b -> b.sourceCodeEntry(e));
		UUID r2 = release(c, b -> b.sourceCodeEntry(e));

		inTx(() -> {
			SourceCodeEntry loaded = getSourceCodeEntryService.getSourceCodeEntry(e).orElseThrow();
			int revisionBefore = loaded.getRevision();
			assertEquals(e, populate(c, uri, commit, List.of()));
			assertTrue(entityManager.contains(loaded));
			assertEquals(revisionBefore + 1, loaded.getRevision(), "the merge saved the loaded entry");
			assertEquals(List.of(new SCEArtifact(existing, c.component())),
					SourceCodeEntryData.dataFromRecord(loaded).getArtifacts());
			return null;
		});
		assertNotMarked(r, "the merge saved the same artifact set");
		assertNotMarked(r2, "the merge saved the same artifact set");
	}

	// ----- (e) persistArtifact -----

	@Test
	void persistArtifactComparesTheStoredDigestTakenBeforeTheSave() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		InPlaceFixture f = inPlaceFixture(c);
		String newDigest = newDigest();

		inTx(() -> {
			Artifact loaded = sharedArtifactService.getArtifact(f.bom()).orElseThrow();
			artifactTarget().persistArtifact(bomDto(org, f.bom(), newDigest), WU);
			assertTrue(entityManager.contains(loaded), "the loaded artifact is the managed instance saved");
			assertEquals(newDigest, rearmDigest(ArtifactData.dataFromRecord(loaded)),
					"the save changed the loaded instance: a read after it would see the new digest");
			return null;
		});
		assertMarked(f.release(), "the release holding the BOM directly is marked");
		assertMarked(f.inboundHolder(), "the release holding the BOM's deliverable as inbound is marked");
	}

	@Test
	void persistArtifactWithTheSameDigestRequestsNothing() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		InPlaceFixture f = inPlaceFixture(c);

		inTx(() -> {
			Artifact loaded = sharedArtifactService.getArtifact(f.bom()).orElseThrow();
			artifactTarget().persistArtifact(bomDto(org, f.bom(), f.digest()), WU);
			assertTrue(entityManager.contains(loaded));
			return null;
		});
		assertNotMarked(f.release(), "an in-place save with the same REARM digest requests nothing");
		assertNotMarked(f.inboundHolder(), "an in-place save with the same REARM digest requests nothing");
	}

	/**
	 * REQ-321 through SAFE-12's {@code CanonicalContentPolicy} (its F-10 follow-up): a stored record
	 * with two REARM values (AMBIGUOUS) compares by its set of values, never by whichever value a set
	 * happens to yield first. The same two values in another order request nothing; one value changed
	 * requests the holders' reconcile.
	 */
	@Test
	void persistArtifactComparesAnAmbiguousRecordByItsRearmValues() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		String d1 = newDigest();
		String d2 = newDigest();
		InPlaceFixture f = inPlaceFixture(c, rearmRecords(d1, d2));

		inTx(() -> artifactTarget().persistArtifact(bomDto(org, f.bom(), rearmRecords(d2, d1)), WU));
		assertNotMarked(f.release(), "the same REARM values in another order are the same record");
		assertNotMarked(f.inboundHolder(), "the same REARM values in another order are the same record");

		inTx(() -> artifactTarget().persistArtifact(bomDto(org, f.bom(), rearmRecords(d1, newDigest())), WU));
		assertMarked(f.release(), "one REARM value changed is a new version");
		assertMarked(f.inboundHolder(), "one REARM value changed is a new version");
	}

	// ----- helpers -----

	/** A BOM held by {@code release} directly and by deliverable d, which {@code inboundHolder} lists as inbound. */
	private record InPlaceFixture(UUID bom, String digest, UUID release, UUID inboundHolder) {}

	private InPlaceFixture inPlaceFixture(Comp c) throws RelizaException {
		String digest = newDigest();
		InPlaceFixture f = inPlaceFixture(c, rearmRecords(digest));
		return new InPlaceFixture(f.bom(), digest, f.release(), f.inboundHolder());
	}

	private InPlaceFixture inPlaceFixture(Comp c, Set<DigestRecord> records) throws RelizaException {
		UUID bom = inTx(() -> artifactTarget().persistArtifact(bomDto(c.org(), null, records), WU).getUuid());
		UUID r = release(c);
		releaseService.addArtifact(bom, r, WU);
		UUID d = deliverable(c);
		deliverableService.addArtifact(d, bom, WU);
		UUID r2 = release(c, b -> b.inboundDeliverables(List.of(d)));
		clearMarkers(r, r2);
		return new InPlaceFixture(bom, null, r, r2);
	}

	/** REARM-scope digest records with the given values. */
	private static Set<DigestRecord> rearmRecords(String... values) {
		Set<DigestRecord> out = new LinkedHashSet<>();
		for (String v : values) out.add(new DigestRecord(DigestAlgorithm.SHA_256, v, DigestScope.REARM));
		return out;
	}

	/** {@link #bomDto(UUID, UUID, String)} carrying {@code records} as its digest records. */
	private static ArtifactDto bomDto(UUID org, UUID uuid, Set<DigestRecord> records) {
		ArtifactDto dto = bomDto(org, uuid, newDigest());
		dto.setDigestRecords(records);
		return dto;
	}

	private static String rearmDigest(ArtifactData ad) {
		for (DigestRecord dr : ad.getDigestRecords()) {
			if (dr.scope() == DigestScope.REARM) return dr.digest();
		}
		return null;
	}
}
