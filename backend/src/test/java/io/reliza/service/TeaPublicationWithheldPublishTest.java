/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaRideAlongStatus;

/**
 * TPF-184 design 3.5 c (TPF-205), unit, over the publication's own ride-along step with a mocked
 * {@link UpstreamSnapshotGuard}: what the step asks the seam (once, the publishing organization, the whole inventory),
 * when it does not ask (profile NONE, no seam), what it leaves out and as silently (no outcome row, no TEA id, no
 * entry), what it still publishes (an analysed SBOM, a document the source does not withhold), and the one INFO line
 * with the count that is written only when something was left out.
 */
class TeaPublicationWithheldPublishTest extends TeaPublicationServiceTestBase {

	private static final String LEFT_OUT = " ingested documents left out, as their upstream source's"
			+ " re-serve setting says";

	private UpstreamSnapshotGuard guard;
	private Set<UUID> withheldBySource;
	private UUID suppliedDoc;
	private UUID suppliedNotes;
	private UUID ownDoc;
	private UUID unanalysedBom;
	private CapturingAppender infoLines;
	private Level levelBefore;

	@BeforeEach
	void seam() {
		guard = mock(UpstreamSnapshotGuard.class);
		withheldBySource = new java.util.HashSet<>();
		when(guard.withheldFromPublication(any(), any())).thenAnswer(inv -> Set.copyOf(withheldBySource));
		ReflectionTestUtils.setField(service, "upstreamSnapshotGuard", guard);
		suppliedDoc = document("supplier-manual.pdf", ArtifactType.USER_DOCUMENT);
		suppliedNotes = document("supplier-attestation.json", ArtifactType.ATTESTATION);
		ownDoc = document("own-manual.pdf", ArtifactType.USER_DOCUMENT);
		unanalysedBom = document("supplier-unanalysed.cdx.json", ArtifactType.BOM);
		setInventory(release, List.of(inventoryBom, suppliedDoc, suppliedNotes, ownDoc, unanalysedBom));
		profile.setRawArtifacts(TeaRawArtifacts.ALL);

		infoLines = new CapturingAppender();
		infoLines.start();
		org.apache.logging.log4j.core.Logger logger = (org.apache.logging.log4j.core.Logger) LogManager
				.getLogger(TeaPublicationService.class);
		levelBefore = logger.getLevel();
		Configurator.setLevel(TeaPublicationService.class.getName(), Level.INFO);
		logger.addAppender(infoLines);
	}

	@AfterEach
	void unseam() {
		((org.apache.logging.log4j.core.Logger) LogManager.getLogger(TeaPublicationService.class))
				.removeAppender(infoLines);
		Configurator.setLevel(TeaPublicationService.class.getName(), levelBefore);
		infoLines.stop();
	}

	/** A REARM-stored document with the checksum of its file, so that it can ride along. */
	private UUID document(String name, ArtifactType type) {
		UUID id = artifact(type, name, "2", StoredIn.REARM, false, null);
		artifacts.get(id).getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "BB22", DigestScope.ORIGINAL_FILE));
		artifacts.get(id).getTags().add(new TagRecord(CommonVariables.MEDIA_TYPE_FIELD, "application/octet-stream",
				Removable.NO));
		return id;
	}

	private Map<UUID, TeaRideAlongStatus> statuses(TeaPublishResult r) {
		Map<UUID, TeaRideAlongStatus> m = new HashMap<>();
		r.artifacts().forEach(o -> m.put(o.artifact(), o.status()));
		return m;
	}

	private List<String> leftOutLines() {
		synchronized (infoLines.events) {
			return infoLines.events.stream().filter(e -> Level.INFO == e.getLevel())
					.map(e -> e.getMessage().getFormattedMessage()).filter(m -> m.contains("left out")).toList();
		}
	}

	@Test
	void whatTheSourceWithholdsIsLeftOutSilentlyAndTheRestStillRidesAlong() throws Exception {
		withheldBySource.addAll(Set.of(suppliedDoc, suppliedNotes, inventoryBom, unanalysedBom));

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		Map<UUID, TeaRideAlongStatus> s = statuses(r);
		assertFalse(s.containsKey(suppliedDoc), "a withheld document has no outcome row: " + s);
		assertFalse(s.containsKey(suppliedNotes), "a withheld attestation has no outcome row: " + s);
		assertFalse(s.containsKey(unanalysedBom), "a withheld BOM that was not analysed has no outcome row: " + s);
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(inventoryBom), "an analysed SBOM is never left out");
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(ownDoc), "a document the source does not withhold rides along");
		assertEquals(2, s.size(), s.toString());
		List<UUID> entries = r.collection().getEntries().stream().map(TeaPublishedEntry::artifact).toList();
		assertTrue(entries.contains(inventoryBom) && entries.contains(ownDoc), entries.toString());
		assertFalse(entries.contains(suppliedDoc) || entries.contains(suppliedNotes) || entries.contains(unanalysedBom),
				entries.toString());
		verify(artifactService, never()).ensureTeaUuid(eq(suppliedDoc), any());
		verify(artifactService, never()).ensureTeaUuid(eq(suppliedNotes), any());
		verify(artifactService, never()).ensureTeaUuid(eq(unanalysedBom), any());
		verify(artifactService).ensureTeaUuid(eq(ownDoc), any());
	}

	@Test
	void theSeamIsAskedOnceWithThePublishingOrganizationAndTheWholeInventory() throws Exception {
		withheldBySource.add(suppliedDoc);

		publish(TeaPublishMode.PUBLISH);

		verify(guard, times(1)).withheldFromPublication(any(), any());
		verify(guard).withheldFromPublication(ORG, List.of(inventoryBom, suppliedDoc, suppliedNotes, ownDoc, unanalysedBom));
	}

	@Test
	void nothingWithheldLeavesNothingOutAndWritesNoLine() throws Exception {
		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		Map<UUID, TeaRideAlongStatus> s = statuses(r);
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(inventoryBom));
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(suppliedDoc));
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(suppliedNotes));
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(ownDoc));
		assertTrue(s.containsKey(unanalysedBom), s.toString());
		assertEquals(List.of(), leftOutLines());
	}

	@Test
	void anAnalysedSbomAloneIsNeverLeftOutAndWritesNoLine() throws Exception {
		withheldBySource.add(inventoryBom);

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		assertEquals(TeaRideAlongStatus.PUBLISHED, statuses(r).get(inventoryBom));
		assertEquals(List.of(), leftOutLines());
	}

	@Test
	void oneInfoLineWithTheReleaseAndTheCountWhenSomethingWasLeftOut() throws Exception {
		withheldBySource.addAll(Set.of(suppliedDoc, suppliedNotes, inventoryBom));

		publish(TeaPublishMode.PUBLISH);

		List<String> lines = leftOutLines();
		assertEquals(1, lines.size(), lines.toString());
		assertEquals("TEA publication of release " + component.getName() + " " + release.getVersion() + " ("
				+ release.getUuid() + "): 2" + LEFT_OUT, lines.get(0));
		for (String banned : List.of("licen", "redistribut", "rights", "permitted", "allowed")) {
			assertFalse(lines.get(0).toLowerCase().contains(banned), banned);
		}
	}

	@Test
	void theCountIsOfTheDocumentsLeftOutNotOfTheOnesTheProfileAlreadyNarrowed() throws Exception {
		profile.setRawArtifacts(TeaRawArtifacts.NON_BOM);
		withheldBySource.addAll(Set.of(suppliedDoc, unanalysedBom));

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		Map<UUID, TeaRideAlongStatus> s = statuses(r);
		assertFalse(s.containsKey(unanalysedBom), "a BOM-typed row is narrowed by the profile");
		assertFalse(s.containsKey(inventoryBom), "a BOM-typed row is narrowed by the profile");
		assertFalse(s.containsKey(suppliedDoc));
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(ownDoc));
		List<String> lines = leftOutLines();
		assertEquals(1, lines.size(), lines.toString());
		assertTrue(lines.get(0).contains("): 1" + LEFT_OUT), lines.get(0));
	}

	@Test
	void aProfileThatPublishesNoRawArtifactsDoesNotAskTheSeam() throws Exception {
		profile.setRawArtifacts(TeaRawArtifacts.NONE);
		withheldBySource.add(suppliedDoc);

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		verify(guard, never()).withheldFromPublication(any(), any());
		assertEquals(Map.of(), statuses(r));
		assertEquals(List.of(), leftOutLines());
	}

	@Test
	void withoutTheSeamNothingIsLeftOutAndNothingFails() throws Exception {
		ReflectionTestUtils.setField(service, "upstreamSnapshotGuard", null);

		TeaPublishResult r = assertDoesNotThrow(() -> publish(TeaPublishMode.PUBLISH));

		Map<UUID, TeaRideAlongStatus> s = statuses(r);
		assertNotNull(s.get(suppliedDoc), s.toString());
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(suppliedDoc));
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(suppliedNotes));
		assertEquals(TeaRideAlongStatus.PUBLISHED, s.get(ownDoc));
		assertEquals(List.of(), leftOutLines());
		verify(guard, never()).withheldFromPublication(any(), any());
		List<UUID> asked = new ArrayList<>(s.keySet());
		assertTrue(asked.containsAll(List.of(inventoryBom, suppliedDoc, suppliedNotes, ownDoc)), asked.toString());
	}
}
