/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static io.reliza.service.tea.TeaOpenApiSchemas.assertConforms;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.net.http.HttpResponse;
import java.util.LinkedList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.exceptions.TeaPublishRefusedException;
import io.reliza.exceptions.TeaPublishRefusedException.TeaPublishRefusal;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaPublishedCollectionData.TeaArtifactOrigin;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.tea.TeaCollectionUpdateReasonType;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.oss.OssReleaseService.AcollectionMode;
import tools.jackson.databind.JsonNode;

/**
 * Task TPF-257 (design 1.3 fact 4, 3.8; tests T-879 and T-883) end to end through the public TEA surface: a release
 * published under PUBLISH_WITHOUT_AGGREGATE serves version 1 with an empty artifacts array that conforms to the TEA
 * collection schema; a release whose SBOM was removed keeps its aggregate until a confirmed re-publish drops it, the
 * earlier version and the aggregate's revision stay served, and a returning SBOM of other content continues the same
 * TEA artifact at its next revision.
 */
public class TeaPublicationNoSbomSurfaceIntegrationTest extends TeaSurfaceIntegrationTestBase {

	private TeaPublishResult publish(UUID release, TeaPublishMode mode, TeaNoSbomPolicy policy) throws Exception {
		return teaPublicationService.publish(new TeaPublishRequest(release, mode, null, WU, TeaActLane.INTERACTIVE,
				null, policy));
	}

	private TeaPublicationData headOf(UUID release) {
		return teaPublicationService.getPublicationOfRelease(release).orElseThrow();
	}

	private TeaPublishedCollectionData version(UUID release, int version) {
		return teaPublicationService.getCollection(headOf(release).getUuid(), version).orElseThrow();
	}

	private static List<TeaPublishedEntry> synthetic(TeaPublishedCollectionData c) {
		return c.getEntries().stream().filter(e -> TeaArtifactOrigin.SYNTHETIC == e.origin()).toList();
	}

	private String base() {
		String teaOrg = getOrganizationService.getOrganizationData(org.getUuid()).orElseThrow().getTeaUuid().toString();
		return root() + "/tea/" + teaOrg + "/v1.0.0";
	}

	private void detach(UUID release, UUID artifact) {
		Release r = sharedReleaseService.getRelease(release).orElseThrow();
		ReleaseData rd = ReleaseData.dataFromRecord(r);
		rd.setArtifacts(new LinkedList<>(rd.getArtifacts().stream().filter(a -> !artifact.equals(a)).toList()));
		ossReleaseService.saveRelease(r, rd, WU, false, AcollectionMode.SKIP);
	}

	// ---------------------------------------------------------------- T-879

	@Test
	void aBareReleasePublishedUnderThePolicyServesAnEmptyFirstCollection() throws Exception {
		saveOrgProfile(TeaVisibility.PUBLIC, TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World w = componentRelease(null);

		TeaPublishResult r = publish(w.release(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), r.withoutAggregate());
		TeaPublicationData head = headOf(w.release());
		assertEquals(1, head.getLatestVersion());
		TeaPublishedCollectionData v1 = version(w.release(), 1);
		assertConforms(v1.getDocument(), "collection");
		JsonNode doc = Utils.OM.readTree(v1.getDocument());
		assertTrue(doc.has("artifacts") && doc.get("artifacts").isArray(), v1.getDocument());
		assertEquals(0, doc.get("artifacts").size(), v1.getDocument());
		assertEquals("INITIAL_RELEASE", doc.path("updateReason").path("type").asText(), v1.getDocument());
		assertTrue(stored(w.release()).getSyntheticArtifacts().isEmpty(), "no synthetic artifact bound");

		String path = base() + "/componentRelease/" + head.getUuid();
		HttpResponse<String> object = get(path, null);
		assertEquals(200, object.statusCode(), object.body());
		assertConforms(object.body(), "component-release-with-collection");
		for (String which : List.of("/collection/latest", "/collection/1")) {
			HttpResponse<String> c = get(path + which, null);
			assertEquals(200, c.statusCode(), which + ": " + c.body());
			assertEquals(v1.getDocument(), c.body(), which);
			assertConforms(c.body(), "collection");
		}
	}

	// ---------------------------------------------------------------- T-883

	@Test
	void aRemovedSbomKeepsTheAggregateUntilAConfirmedRepublishAndAReturningOneContinuesItsId() throws Exception {
		saveOrgProfile(TeaVisibility.PUBLIC, TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World w = componentRelease("pkg:generic/removed@1.0.0");
		publish(w.release(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE);
		TeaPublishedEntry aggregate = synthetic(version(w.release(), 1)).get(0);
		assertEquals(1, aggregate.revision());
		String v1Sha = version(w.release(), 1).getDocumentSha256();
		detach(w.release(), w.inventory());

		// (a) without the policy: refused, the latest version still lists the aggregate
		TeaPublishRefusedException e = assertThrows(TeaPublishRefusedException.class,
				() -> publish(w.release(), TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.REFUSE));
		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS, e.reason());
		assertEquals(1, headOf(w.release()).getLatestVersion());
		assertEquals(List.of(aggregate), synthetic(version(w.release(), 1)));

		// (b) with it: version 2 drops the aggregate; version 1 and the revision stay served
		TeaPublishResult b = publish(w.release(), TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		assertEquals(TeaPublishOutcome.REPUBLISHED, b.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), b.withoutAggregate());
		TeaPublishedCollectionData v2 = version(w.release(), 2);
		assertEquals(TeaCollectionUpdateReasonType.ARTIFACT_REMOVED, v2.getUpdateReasonType());
		assertTrue(synthetic(v2).isEmpty(), v2.getEntries().toString());
		assertEquals("removed: " + SbomProfileData.DEFAULT_NAME + " (" + aggregate.teaUuid() + "); no aggregate SBOM for "
				+ SbomProfileData.DEFAULT_NAME + ": the release has no SBOM", v2.getUpdateReasonComment());
		assertTrue(headOf(w.release()).getAggregateArtifacts().isEmpty());
		String path = base() + "/componentRelease/" + headOf(w.release()).getUuid();
		HttpResponse<String> v1Served = get(path + "/collection/1", null);
		assertEquals(200, v1Served.statusCode(), v1Served.body());
		assertEquals(version(w.release(), 1).getDocument(), v1Served.body());
		HttpResponse<String> revision = get(base() + "/artifact/" + aggregate.teaUuid() + "/1", null);
		assertEquals(200, revision.statusCode(), revision.body());
		assertConforms(revision.body(), "artifact");

		// (c) an SBOM of other content: version 3, the same TEA artifact at revision 2, one upload
		releaseService.addArtifact(w.inventory(), w.release(), WU);
		mergedPurls.put(w.release(), List.of("pkg:generic/removed@2.0.0"));
		clearInvocations(rebomService);
		TeaPublishResult c = publish(w.release(), TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.REFUSE);
		assertEquals(TeaPublishOutcome.REPUBLISHED, c.outcome());
		assertEquals(List.of(), c.withoutAggregate());
		TeaPublishedCollectionData v3 = version(w.release(), 3);
		assertEquals(TeaCollectionUpdateReasonType.ARTIFACT_ADDED, v3.getUpdateReasonType());
		List<TeaPublishedEntry> back = synthetic(v3);
		assertEquals(1, back.size(), v3.getEntries().toString());
		assertEquals(aggregate.teaUuid(), back.get(0).teaUuid());
		assertEquals(2, back.get(0).revision());
		verify(rebomService, times(1)).uploadSbom(any(), any(), any(), any(), any());
		assertEquals(1, headOf(w.release()).getAggregateArtifacts().size(), "the head lists the aggregate again");
		assertEquals(List.of(aggregate), synthetic(version(w.release(), 1)), "version 1 still lists revision 1");
		assertEquals(v1Sha, version(w.release(), 1).getDocumentSha256(), "version 1 is stored unchanged");
	}
}
