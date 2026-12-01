/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaPublishedCollectionData.TeaArtifactOrigin;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.tea.TeaCollectionUpdateReasonType;
import io.reliza.model.tea.TeaComponentRef;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaChildOutcome;
import io.reliza.service.TeaPublicationService.TeaChildPublishResult;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.oss.OssReleaseService.AcollectionMode;
import io.reliza.service.tea.TeaTransformerService;
import tools.jackson.databind.JsonNode;

/**
 * Task TPF-257 (design 3.3, 3.8; tests T-880 to T-882 and T-902) against the test database with the real merge: a
 * product publish under PUBLISH_WITHOUT_AGGREGATE publishes its children without an SBOM so the product names their
 * releases; a product with no SBOM anywhere publishes with no aggregate; an SBOM that arrives later is the next
 * version; an SBOM of the same content as a dropped aggregate comes back as the same TEA artifact at the same
 * revision, verbatim and with no upload.
 */
public class TeaPublicationNoSbomIntegrationTest extends TeaPublicationIntegrationTestBase {

	@Autowired TeaTransformerService teaTransformerService;

	private TeaPublishResult publish(UUID release, TeaPublishMode mode, TeaNoSbomPolicy policy) throws Exception {
		return teaPublicationService.publish(new TeaPublishRequest(release, mode, null, WU, TeaActLane.INTERACTIVE,
				null, policy));
	}

	private static TeaChildPublishResult childOf(TeaPublishResult r, UUID release) {
		return r.children().stream().filter(c -> release.equals(c.release())).findFirst().orElseThrow();
	}

	private TeaPublicationData headOf(UUID release) {
		return teaPublicationService.getPublicationOfRelease(release).orElseThrow();
	}

	private TeaPublishedCollectionData version(UUID release, int version) {
		return teaPublicationService.getCollection(headOf(release).getUuid(), version).orElseThrow();
	}

	private TeaPublishedCollectionData latest(UUID release) {
		return teaPublicationService.getLatestCollection(headOf(release).getUuid()).orElseThrow();
	}

	private static List<TeaPublishedEntry> synthetic(TeaPublishedCollectionData c) {
		return c.getEntries().stream().filter(e -> TeaArtifactOrigin.SYNTHETIC == e.origin()).toList();
	}

	/** The release's inventory without {@code artifact}, saved as an edit of the release would save it. */
	private void detach(UUID release, UUID artifact) {
		Release r = sharedReleaseService.getRelease(release).orElseThrow();
		ReleaseData rd = ReleaseData.dataFromRecord(r);
		rd.setArtifacts(new LinkedList<>(rd.getArtifacts().stream().filter(a -> !artifact.equals(a)).toList()));
		ossReleaseService.saveRelease(r, rd, WU, false, AcollectionMode.SKIP);
	}

	/** The serialized frozen entry of TEA id {@code teaUuid} in a stored collection document. */
	private static String frozenArtifact(TeaPublishedCollectionData c, UUID teaUuid) {
		JsonNode doc = Utils.OM.readTree(c.getDocument());
		for (JsonNode a : doc.get("artifacts")) {
			if (teaUuid.toString().equals(a.path("uuid").asText())) return a.toString();
		}
		throw new AssertionError("no artifact " + teaUuid + " in " + c.getDocument());
	}

	private record Rig(World a, World bare, UUID product) {}

	private Rig productOfAAndBare() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World a = componentRelease("pkg:generic/a@1.0.0");
		World bare = componentRelease(null);
		UUID product = product(List.of(a.release(), bare.release()));
		return new Rig(a, bare, product);
	}

	// ---------------------------------------------------------------- T-880

	@Test
	void underThePolicyTheProductNamesBothComponentsWithTheirReleases() throws Exception {
		Rig rig = productOfAAndBare();
		UUID a = rig.a().release();
		UUID bare = rig.bare().release();

		TeaPublishResult r = publish(rig.product(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(), r.withoutAggregate());
		assertEquals(TeaChildOutcome.PUBLISHED, childOf(r, a).outcome());
		assertEquals(List.of(), childOf(r, a).withoutAggregate());
		assertEquals(TeaChildOutcome.PUBLISHED, childOf(r, bare).outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), childOf(r, bare).withoutAggregate());
		// the product's aggregate still leaves the bare child out (TEA-15, case 23)
		List<JsonNode> productAggregates = uploaded.values().stream()
				.filter(d -> ("release-" + rig.product()).equals(d.path("metadata").path("component").path("name").asText()))
				.toList();
		assertEquals(1, productAggregates.size(), uploaded.toString());
		assertFalse(productAggregates.get(0).toString().contains(bare.toString()), productAggregates.get(0).toString());
		assertTrue(mergesOf(bare).isEmpty(), "a component merge with no inputs never calls rebom");
		// the product's TEA object pins a release for both components
		ReleaseData productRd = stored(rig.product());
		ComponentData productCd = getComponentService.getComponentData(productRd.getComponent()).orElseThrow();
		Map<UUID, UUID> refs = teaTransformerService.componentRefs(productRd, productCd, p -> true).stream()
				.collect(Collectors.toMap(TeaComponentRef::getUuid, TeaComponentRef::getRelease));
		UUID aTea = getComponentService.getComponentData(rig.a().component()).orElseThrow().getTeaUuid();
		UUID bareTea = getComponentService.getComponentData(rig.bare().component()).orElseThrow().getTeaUuid();
		assertEquals(Map.of(aTea, headOf(a).getUuid(), bareTea, headOf(bare).getUuid()), refs);
		assertTrue(latest(bare).getEntries().isEmpty(), latest(bare).getEntries().toString());
		assertEquals(TeaCollectionUpdateReasonType.INITIAL_RELEASE, latest(bare).getUpdateReasonType());
	}

	// ---------------------------------------------------------------- T-881

	@Test
	void underThePolicyAProductWithNoSbomAnywhereIsPublishedWithItsChildrenAndNoAggregate() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World bare1 = componentRelease(null);
		World bare2 = componentRelease(null);
		UUID product = product(List.of(bare1.release(), bare2.release()));

		TeaPublishResult r = publish(product, TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), r.withoutAggregate());
		assertEquals(1, headOf(product).getLatestVersion());
		assertTrue(headOf(product).getAggregateArtifacts().isEmpty());
		assertTrue(latest(product).getEntries().isEmpty());
		assertTrue(stored(product).getSyntheticArtifacts().isEmpty(), "no aggregate bound to the product");
		for (World child : List.of(bare1, bare2)) {
			TeaChildPublishResult c = childOf(r, child.release());
			assertEquals(TeaChildOutcome.PUBLISHED, c.outcome());
			assertEquals(List.of(SbomProfileData.DEFAULT_NAME), c.withoutAggregate());
			assertTrue(latest(child.release()).getEntries().isEmpty());
		}
		assertEquals(List.of(), mergeCalls, "nothing had an SBOM, so rebom was never asked to merge");
	}

	// ---------------------------------------------------------------- T-882

	@Test
	void anSbomThatArrivesLaterIsPublishedAsTheNextVersionWithoutAConfirmation() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World w = componentRelease(null);
		publish(w.release(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		String v1Sha = version(w.release(), 1).getDocumentSha256();
		UUID sbom = seedBom("late.cdx.json");
		releaseService.addArtifact(sbom, w.release(), WU);
		mergedPurls.put(w.release(), List.of("pkg:generic/late@1.0.0"));

		TeaPublishResult r = publish(w.release(), TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.REFUSE);

		assertEquals(TeaPublishOutcome.REPUBLISHED, r.outcome());
		assertEquals(List.of(), r.withoutAggregate());
		TeaPublishedCollectionData v2 = latest(w.release());
		assertEquals(2, v2.getVersion());
		assertEquals(TeaCollectionUpdateReasonType.ARTIFACT_ADDED, v2.getUpdateReasonType());
		assertEquals(1, synthetic(v2).size(), v2.getEntries().toString());
		assertEquals(1, synthetic(v2).get(0).revision());
		assertEquals(v1Sha, version(w.release(), 1).getDocumentSha256(), "version 1 is stored unchanged");
		assertTrue(version(w.release(), 1).getEntries().isEmpty());
	}

	// ---------------------------------------------------------------- T-902

	@Test
	void anSbomOfTheSameContentAsTheDroppedAggregateReturnsAtTheSameRevisionVerbatimWithNoUpload() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World w = componentRelease("pkg:generic/same@1.0.0");
		publish(w.release(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE);
		TeaPublishedEntry first = synthetic(version(w.release(), 1)).get(0);
		assertEquals(1, first.revision());
		detach(w.release(), w.inventory());
		TeaPublishResult dropped = publish(w.release(), TeaPublishMode.REPUBLISH,
				TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		assertEquals(2, dropped.publication().getLatestVersion());
		assertTrue(synthetic(version(w.release(), 2)).isEmpty());
		releaseService.addArtifact(w.inventory(), w.release(), WU);
		int uploadedBefore = uploaded.size();
		clearInvocations(rebomService);

		TeaPublishResult r = publish(w.release(), TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.REFUSE);

		assertEquals(TeaPublishOutcome.REPUBLISHED, r.outcome());
		assertEquals(List.of(), r.withoutAggregate());
		TeaPublishedCollectionData v3 = latest(w.release());
		assertEquals(3, v3.getVersion());
		assertEquals(TeaCollectionUpdateReasonType.ARTIFACT_ADDED, v3.getUpdateReasonType());
		List<TeaPublishedEntry> back = synthetic(v3);
		assertEquals(1, back.size(), v3.getEntries().toString());
		assertEquals(first.teaUuid(), back.get(0).teaUuid());
		assertEquals(1, back.get(0).revision());
		assertEquals(first, back.get(0));
		assertEquals(frozenArtifact(version(w.release(), 1), first.teaUuid()), frozenArtifact(v3, first.teaUuid()),
				"the frozen artifact object of version 3 is the one version 1 published, byte for byte");
		assertEquals(uploadedBefore, uploaded.size());
		verify(rebomService, never()).uploadSbom(any(), any(), any(), any(), any());
		assertEquals(1, headOf(w.release()).getAggregateArtifacts().size(), "the head lists the aggregate again");
		assertEquals(first.artifact(), headOf(w.release()).getAggregateArtifacts().get(0).artifact());
	}
}
