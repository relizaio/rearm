/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.oss.LicensingConstants;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.SbomProfileData.SbomDependencyDepth;
import io.reliza.model.SbomProfileData.SbomInternalMetadata;
import io.reliza.model.SettingsScope;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.TeaPublishedCollection;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-74 row 7 (3.3, 3.4, REQ-88, REQ-91, REQ-92): a set, changed and cleared displayed version through TEA
 * publications of one release: the serial never moves, a changed value is the next version, an unchanged one
 * reuses it, an earlier version is never rewritten, and a clear gives the content digest of the first version.
 */
class ReleaseSbomDisplayedVersionIntegrationTest extends ReleaseSbomIntegrationTestBase {

	static final String P = "reliza:displayedVersion";
	static final String V1 = "GV-2.4.1 (Build 118)";
	static final String V2 = "GV-2.4.2";

	private record Row(int version, String digest) {}

	private List<Row> rows(UUID serial) {
		return versionRows(serial).stream()
				.map(r -> new Row(((Number) r.get("version")).intValue(), (String) r.get("content_digest"))).toList();
	}

	private JsonNode documentOf(UUID serial, int version) {
		JsonNode d = uploadedVersions.get(serial + ":" + version);
		assertNotNull(d, "no upload of version " + version);
		return d;
	}

	private static List<String> rootList(JsonNode d) {
		List<String> out = new ArrayList<>();
		JsonNode props = d.path("metadata").path("component").get("properties");
		if (null != props) props.forEach(p -> out.add(p.get("name").asText() + "=" + p.get("value").asText()));
		return out;
	}

	private void set(UUID release, String value) throws Exception {
		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(release).displayedVersion(value).build(), WU);
	}

	private UUID onlyHead(UUID release, int latest) {
		List<Map<String, Object>> heads = headRows(release);
		assertEquals(1, heads.size(), heads.toString());
		assertEquals(latest, ((Number) heads.get(0).get("latest_version")).intValue());
		return (UUID) heads.get(0).get("uuid");
	}

	private String sha(UUID serial, int version) {
		return releaseSbomService.pinOf(serial, version).map(ReleaseSbomRef::sha256).orElseThrow();
	}

	@Test
	void aChangedValueIsTheNextVersionUnderTheSameSerialAndAClearReturnsToTheFirstDigest() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World w = componentRelease("pkg:generic/pump@1.0.0");
		UUID release = w.release();

		// 1. not set
		publish(release, TeaPublishMode.PUBLISH);
		UUID serial = onlyHead(release, 1);
		List<Row> r1 = rows(serial);
		assertEquals(1, r1.size());
		String d1 = r1.get(0).digest();
		JsonNode doc1 = documentOf(serial, 1).deepCopy();
		assertFalse(doc1.toString().contains(P));
		String s1 = sha(serial, 1);

		// 2. unchanged
		assertEquals(TeaPublishOutcome.UNCHANGED, publish(release, TeaPublishMode.REPUBLISH).outcome());
		assertEquals(List.of(new Row(1, d1)), rows(serial));

		// 3. set V1
		set(release, V1);
		assertEquals(TeaPublishOutcome.REPUBLISHED, publish(release, TeaPublishMode.REPUBLISH).outcome());
		assertEquals(serial, onlyHead(release, 2));
		List<Row> r3 = rows(serial);
		assertEquals(2, r3.size());
		assertEquals(new Row(1, d1), r3.get(0));
		String d2 = r3.get(1).digest();
		assertNotEquals(d1, d2);
		JsonNode doc2 = documentOf(serial, 2);
		assertEquals(List.of("reliza:displayedVersion=GV-2.4.1 (Build 118)"), rootList(doc2));
		assertEquals("urn:uuid:" + serial, doc2.get("serialNumber").asText());
		assertEquals(2, doc2.get("version").asInt());
		assertEquals(doc1.path("metadata").path("component").get("name"), doc2.path("metadata").path("component").get("name"));
		assertEquals("release-" + release, doc2.path("metadata").path("component").get("name").asText());
		for (JsonNode d : List.of(doc1, doc2)) {
			JsonNode root = d.path("metadata").path("component");
			assertFalse(root.has("version"));
			assertFalse(root.has("purl"));
			assertFalse(root.has("bom-ref"));
		}

		// 4. unchanged
		assertEquals(TeaPublishOutcome.UNCHANGED, publish(release, TeaPublishMode.REPUBLISH).outcome());
		assertEquals(List.of(new Row(1, d1), new Row(2, d2)), rows(serial));

		// 5. the pin of version 1 is not rewritten
		assertEquals(s1, sha(serial, 1));
		assertFalse(documentOf(serial, 1).toString().contains(P));
		assertEquals(doc1, documentOf(serial, 1));

		// 6. set V2
		set(release, V2);
		publish(release, TeaPublishMode.REPUBLISH);
		List<Row> r6 = rows(serial);
		assertEquals(3, r6.size());
		String d3 = r6.get(2).digest();
		assertNotEquals(d1, d3);
		assertNotEquals(d2, d3);
		assertEquals(List.of("reliza:displayedVersion=GV-2.4.2"), rootList(documentOf(serial, 3)));

		// 7. clear: the digest of version 1, no property and no properties member
		set(release, "");
		publish(release, TeaPublishMode.REPUBLISH);
		assertEquals(List.of(new Row(1, d1), new Row(2, d2), new Row(3, d3), new Row(4, d1)), rows(serial));
		JsonNode doc4 = documentOf(serial, 4);
		assertFalse(doc4.toString().contains(P));
		assertFalse(doc4.path("metadata").path("component").has("properties"));

		// 8. four collection versions; the aggregate's entry revision follows the identity's version
		UUID publication = publicationRepository.findByRelease(release).orElseThrow().getUuid();
		UUID aggregate = TeaAggregates.defaultAggregate(TeaPublicationData.dataFromRecord(
				publicationRepository.findByRelease(release).orElseThrow()));
		List<TeaPublishedCollection> versions = collectionRepository.listByPublication(publication);
		assertEquals(4, versions.size());
		assertEquals(1, revisionOf(versions.get(0), aggregate));
		assertEquals(4, revisionOf(versions.get(3), aggregate));

		// control for the identity: a second SBOM profile gives a second head of another serial
		saveSbomProfile(SettingsScope.ORGANIZATION, null, "second", SbomDependencyDepth.FULL, SbomInternalMetadata.EXCLUDE);
		saveOrgProfileNaming(TeaVisibility.PRIVATE, TeaRawArtifacts.NONE, "default", "second");
		publish(release, TeaPublishMode.REPUBLISH);
		List<Map<String, Object>> heads = headRows(release);
		// edition seam: ReARM CE publishes the default SBOM profile only (TeaProfileService.editionProfileNames)
		if (LicensingConstants.isOssEdition()) {
			assertEquals(1, heads.size(), heads.toString());
		} else {
			assertEquals(2, heads.size(), heads.toString());
			assertNotEquals(heads.get(0).get("uuid"), heads.get(1).get("uuid"));
		}
	}

	private static int revisionOf(TeaPublishedCollection c, UUID aggregate) {
		return TeaPublishedCollectionData.dataFromRecord(c).getEntries().stream()
				.filter(e -> aggregate.equals(e.artifact())).findFirst().orElseThrow().revision();
	}
}
