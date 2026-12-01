/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.model.Organization;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SbomProfileData;
import io.reliza.model.TeaProfileData.TeaComponentProfileMode;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.service.TeaProfileService.TeaCaller;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaChildOutcome;
import io.reliza.service.TeaPublicationService.TeaChildPublishResult;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaReleaseWithoutSbom;
import io.reliza.service.oss.OssReleaseService.AcollectionMode;

/**
 * Task TPF-257 (design 3.6; tests T-884 and T-885) against the test database: the preview's walk lists exactly the
 * releases a confirmed act then publishes without an aggregate, with the same names, through the cascade's own gates,
 * and writes nothing; it answers nothing for a release the act would refuse for another reason.
 */
public class TeaPublicationNoSbomWalkIntegrationTest extends TeaPublicationIntegrationTestBase {

	@Autowired private JdbcTemplate jdbcTemplate;

	private TeaPublishResult publish(UUID release, TeaPublishMode mode, TeaNoSbomPolicy policy) throws Exception {
		return teaPublicationService.publish(new TeaPublishRequest(release, mode, null, WU, TeaActLane.INTERACTIVE,
				null, policy));
	}

	private static Map<UUID, List<String>> byRelease(List<TeaReleaseWithoutSbom> rows) {
		Map<UUID, List<String>> m = new LinkedHashMap<>();
		rows.forEach(r -> m.put(r.release(), r.profiles()));
		return m;
	}

	/** What the act did: each release of the act whose row names a name it was published without, in act order. */
	private static Map<UUID, List<String>> withoutAggregateOf(UUID release, TeaPublishResult r) {
		Map<UUID, List<String>> m = new LinkedHashMap<>();
		if (!r.withoutAggregate().isEmpty()) m.put(release, r.withoutAggregate());
		for (TeaChildPublishResult c : r.children()) {
			if (!c.withoutAggregate().isEmpty()) m.put(c.release(), c.withoutAggregate());
		}
		return m;
	}

	private int publicationRows() {
		return jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.tea_publications WHERE org = CAST(? AS uuid)",
				Integer.class, org.getUuid().toString());
	}

	private void appendForeignParent(UUID product, UUID foreignRelease) {
		// main refuses a foreign parent release at createRelease; the row is written as one stored before that check
		jdbcTemplate.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{parentReleases}', "
				+ "COALESCE(record_data->'parentReleases', '[]'::jsonb) || jsonb_build_array(jsonb_build_object("
				+ "'release', CAST(? AS text), 'deliverables', '[]'::jsonb))) WHERE uuid = CAST(? AS uuid)",
				foreignRelease.toString(), product.toString());
	}

	private void detach(UUID release, UUID artifact) {
		Release r = sharedReleaseService.getRelease(release).orElseThrow();
		ReleaseData rd = ReleaseData.dataFromRecord(r);
		rd.setArtifacts(new LinkedList<>(rd.getArtifacts().stream().filter(a -> !artifact.equals(a)).toList()));
		ossReleaseService.saveRelease(r, rd, WU, false, AcollectionMode.SKIP);
	}

	// ---------------------------------------------------------------- T-884

	@Test
	void theWalkListsExactlyWhatTheConfirmedActPublishesWithoutAnAggregateAndWritesNothing() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World withSbom = componentRelease("pkg:generic/full@1.0.0");
		World bare = componentRelease(null);
		World hidden = componentRelease(null);
		publish(hidden.release(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		teaPublicationService.hide(hidden.release(), null, WU);
		World direct = componentRelease(null);
		publish(direct.release(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		World low = componentRelease(null);
		teaProfileService.saveProfile(org.getUuid(), TeaProfileScope.COMPONENT, low.component(),
				profileInput(TeaPublishing.ENABLED, TeaVisibility.PRIVATE, TeaRawArtifacts.NONE,
						TeaProductComponents.PUBLISH_WITH_PRODUCT).mode(TeaComponentProfileMode.OVERRIDE)
						.minimumLifecycle(ReleaseLifecycle.READY_TO_SHIP).build(), TeaCaller.ORG_ADMIN, WU);
		Organization other = testInitializer.obtainOrganization();
		World foreign = componentReleaseIn(other, null);
		World nestedBare = componentRelease(null);
		World nestedFull = componentRelease("pkg:generic/nested-full@1.0.0");
		UUID nested = product(List.of(nestedBare.release(), nestedFull.release()));
		UUID product = product(List.of(withSbom.release(), bare.release(), hidden.release(), direct.release(),
				low.release(), nested));
		appendForeignParent(product, foreign.release());

		int rowsBefore = publicationRows();
		int mergesBefore = mergeCalls.size();
		int uploadsBefore = uploaded.size();
		clearInvocations(rebomService);
		List<TeaReleaseWithoutSbom> walk = teaPublicationService.releasesWithoutSbom(product);
		assertEquals(mergesBefore, mergeCalls.size(), "the walk runs no merge");
		assertEquals(rowsBefore, publicationRows(), "the walk writes no publication row");
		assertEquals(uploadsBefore, uploaded.size());
		verify(rebomService, never()).uploadSbom(any(), any(), any(), any(), any());
		verify(rebomService, never()).mergeAndStoreBoms(any(), any(), any());
		for (World w : List.of(withSbom, bare, low, nestedBare, nestedFull, foreign)) {
			assertNull(getComponentService.getComponentData(w.component()).orElseThrow().getTeaUuid(),
					"the walk mints no TEA id for " + w.component());
		}
		assertNull(getComponentService.getComponentData(stored(nested).getComponent()).orElseThrow().getTeaUuid());

		Map<UUID, List<String>> listed = byRelease(walk);
		assertEquals(Map.of(bare.release(), List.of(SbomProfileData.DEFAULT_NAME), nestedBare.release(),
				List.of(SbomProfileData.DEFAULT_NAME)), listed);
		assertEquals(List.of(bare.release(), nestedBare.release()), List.copyOf(listed.keySet()), "cascade order");
		TeaReleaseWithoutSbom bareRow = walk.get(0);
		assertEquals(getComponentService.getComponentData(bare.component()).orElseThrow().getName(),
				bareRow.componentName());
		assertEquals(stored(bare.release()).getVersion(), bareRow.version());

		TeaPublishResult r = publish(product, TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(listed, withoutAggregateOf(product, r));
		Map<UUID, TeaChildOutcome> outcomes = new LinkedHashMap<>();
		r.children().forEach(c -> outcomes.put(c.release(), c.outcome()));
		assertEquals(TeaChildOutcome.SKIPPED_HIDDEN, outcomes.get(hidden.release()));
		assertEquals(TeaChildOutcome.SKIPPED_DIRECT, outcomes.get(direct.release()));
		assertEquals(TeaChildOutcome.REFUSED, outcomes.get(low.release()));
		assertEquals(TeaChildOutcome.REFUSED, outcomes.get(foreign.release()));
		assertEquals(TeaChildOutcome.PUBLISHED, outcomes.get(bare.release()));
		assertEquals(TeaChildOutcome.PUBLISHED, outcomes.get(nestedBare.release()));
	}

	// ---------------------------------------------------------------- T-885

	@Test
	void aReleaseWhosePublishingIsDisabledListsNothing() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World bare = componentRelease(null);
		saveComponentProfile(bare.component(), TeaPublishing.DISABLED, TeaVisibility.PRIVATE, TeaRawArtifacts.NONE);

		assertEquals(List.of(), teaPublicationService.releasesWithoutSbom(bare.release()));
	}

	@Test
	void aPublishedReleaseWhoseSbomWasRemovedIsListed() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World w = componentRelease("pkg:generic/gone@1.0.0");
		publish(w.release(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE);
		detach(w.release(), w.inventory());

		List<TeaReleaseWithoutSbom> walk = teaPublicationService.releasesWithoutSbom(w.release());

		assertEquals(1, walk.size(), walk.toString());
		assertEquals(w.release(), walk.get(0).release());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), walk.get(0).profiles());
	}

	@Test
	void aBareReleaseWithNoPublicationIsListedAndCanStillBePublished() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World bare = componentRelease(null);

		List<TeaReleaseWithoutSbom> walk = teaPublicationService.releasesWithoutSbom(bare.release());

		assertEquals(1, walk.size(), walk.toString());
		assertEquals(bare.release(), walk.get(0).release());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), walk.get(0).profiles());
		assertTrue(teaPublicationService.preview(bare.release()).canPublish(), "a bare release can be published");
	}

	@Test
	void aReleaseWithAnSbomListsNothing() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World full = componentRelease("pkg:generic/full@1.0.0");

		assertEquals(List.of(), teaPublicationService.releasesWithoutSbom(full.release()));
	}
}
