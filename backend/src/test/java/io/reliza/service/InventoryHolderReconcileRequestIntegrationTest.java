/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import io.reliza.common.CdxType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.SourceCodeEntryData.SCEArtifact;

/**
 * SAFE-3 q11 (REQ-319 (c), (d), REQ-320): a change of a deliverable's or a source code entry's
 * artifacts marks, in the writer's transaction, every release of the writer's organization whose
 * inventory reads it (a variant's outbound list, a release's inbound list, a release referencing the
 * entry), and no release of another organization. The merged-SBOM routine is stubbed out.
 */
class InventoryHolderReconcileRequestIntegrationTest extends InventoryReconcileRequestTestBase {

	@Test
	void anArtifactAddedToADeliverableMarksItsOutboundAndInboundHolders() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		UUID d = deliverable(c);
		addOutbound(r, d);
		UUID r2 = release(c, b -> b.inboundDeliverables(List.of(d)));
		UUID unrelated = release(c);
		clearMarkers(r, r2);

		deliverableService.addArtifact(d, otherArtifact(org), WU);
		assertMarked(r, "the release whose variant lists the deliverable is marked");
		assertMarked(r2, "the release listing the deliverable as inbound is marked");
		assertNotMarked(unrelated, "a release not holding the deliverable is not marked");
	}

	@Test
	void aReusedDeliverableMarksTheReleaseAlreadyHoldingIt() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		String digest = "b".repeat(32) + UUID.randomUUID().toString().replace("-", "");
		List<UUID> created = deliverableService.prepareListofDeliverables(
				new ArrayList<>(List.of(deliverableInput(digest, List.of()))), c.branch(), "1.0.0",
				SbomWriteAuthority.NO_PRINCIPAL, WU);
		assertEquals(1, created.size(), "fixture");
		UUID d = created.get(0);
		UUID r = release(c);
		addOutbound(r, d);
		clearMarkers(r);

		// a later build of the same digest (a new release R4 of the component) reuses d and adds an artifact
		UUID uploaded = otherArtifact(org);
		doReturn(uploaded).when(artifactService).uploadArtifact(any(), any(), any(), any(), any());
		List<UUID> reused = deliverableService.prepareListofDeliverables(
				new ArrayList<>(List.of(deliverableInput(digest, List.of(fileArtifact())))), c.branch(), "1.0.1",
				SbomWriteAuthority.NO_PRINCIPAL, WU);
		assertEquals(List.of(d), reused, "fixture: the deliverable is reused");
		assertTrue(getDeliverableService.getDeliverableData(d).orElseThrow().getArtifacts().contains(uploaded), "fixture");
		assertMarked(r, "the release already holding the reused deliverable is marked, not only the new one");
	}

	@Test
	void anArtifactAddedToAnEntryMarksEveryReleaseOnIt() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID e = sce(c);
		UUID r = release(c, b -> b.sourceCodeEntry(e));
		UUID r2 = release(c, b -> b.sourceCodeEntry(e));
		UUID otherEntry = sce(c);
		UUID unrelated = release(c, b -> b.sourceCodeEntry(otherEntry));

		sourceCodeEntryService.addArtifact(e, new SCEArtifact(otherArtifact(org), c.component()), WU);
		assertMarked(r, "a release referencing the entry is marked");
		assertMarked(r2, "the other release referencing the entry is marked");
		assertNotMarked(unrelated, "a release on another entry is not marked");
	}

	@Test
	void aSecondBuildOfACommitMergingANewArtifactMarksTheReleaseOnTheEntry() throws RelizaException {
		UUID org = org();
		String uri = "github.com/example/safe3v-" + UUID.randomUUID();
		Comp c = componentWithVcs(org, uri);
		String commit = randomCommit();
		UUID e = populate(c, uri, commit, List.of());
		UUID r = release(c, b -> b.sourceCodeEntry(e));

		UUID added = otherArtifact(org);
		assertEquals(e, populate(c, uri, commit, List.of(new SCEArtifact(added, c.component()))), "fixture: merged");
		assertEquals(List.of(new SCEArtifact(added, c.component())),
				getSourceCodeEntryService.getSourceCodeEntryData(e).orElseThrow().getArtifacts(), "fixture");
		assertMarked(r, "the release already on the entry is marked by the merge");
	}

	@Test
	void aDeliverableWriteNeverMarksAReleaseOfAnotherOrganization() throws RelizaException {
		UUID orgA = org();
		Comp a = component(orgA, ComponentType.COMPONENT);
		UUID ra = release(a);
		UUID d = deliverable(a);
		addOutbound(ra, d);
		UUID orgB = org();
		UUID rb = release(component(orgB, ComponentType.COMPONENT));
		// written through the database, past every validation: org B's release lists org A's deliverable
		jdbcTemplate.update("update rearm.releases set record_data = jsonb_set(record_data, '{inboundDeliverables}', "
				+ "jsonb_build_array(cast(? as text))) where uuid = ?", d.toString(), rb);
		clearMarkers(ra, rb);

		deliverableService.addArtifact(d, otherArtifact(orgA), WU);
		assertMarked(ra, "control: org A's holder is marked");
		assertNotMarked(rb, "org A's write does not mark org B's release");
	}

	// ----- helpers -----

	/** A deliverable item of an addrelease input, carrying a SHA-256 software digest. */
	private static Map<String, Object> deliverableInput(String digest, List<Map<String, Object>> artifacts) {
		Map<String, Object> rec = new LinkedHashMap<>();
		rec.put("algo", DigestAlgorithm.SHA_256);
		rec.put("digest", digest);
		rec.put("scope", DigestScope.ORIGINAL_FILE);
		Map<String, Object> softwareMetadata = new LinkedHashMap<>();
		softwareMetadata.put("digestRecords", new ArrayList<>(List.of(rec)));
		Map<String, Object> d = new LinkedHashMap<>();
		d.put("displayIdentifier", "safe3v-reused-" + digest.substring(0, 8));
		d.put("type", CdxType.FILE.name());
		d.put("softwareMetadata", softwareMetadata);
		d.put("artifacts", new ArrayList<>(artifacts));
		return d;
	}

	private static Map<String, Object> fileArtifact() {
		Map<String, Object> artifact = new LinkedHashMap<>();
		artifact.put("type", ArtifactType.OTHER.name());
		artifact.put("displayIdentifier", "safe3v-upload-" + UUID.randomUUID());
		artifact.put("file", new MockMultipartFile("file", "safe3v.txt", "text/plain",
				"safe3v".getBytes(StandardCharsets.UTF_8)));
		return artifact;
	}
}
