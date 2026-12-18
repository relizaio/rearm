/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.ComponentClassification;
import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.repositories.SbomComponentOverlayRepository;

/**
 * FDAW-280 D-3 / 3.2: {@code includeDevClassifiedComponents} on the user {@code releaseSbomScore}, through the
 * GraphQL layer as the UI calls it. The organization classifies one component of the merged document DEV (a RULE
 * row); the score hands rebom the document with that component only when the argument is {@code true}, and without it
 * when the argument is {@code false} or omitted. The programmatic twin is in
 * {@link ReleaseSbomDevClassifiedProgrammaticIntegrationTest}.
 */
class SbomScoreReleaseDevClassifiedGraphqlIntegrationTest extends SbomScoreGraphqlTestBase {

	private static final String SCORE_DEV = "query($r: ID!, $dc: Boolean, $p: [String!]!) {"
			+ " releaseSbomScore(release: $r, includeDevClassifiedComponents: $dc, profiles: $p) }";

	@Autowired private SbomComponentOverlayRepository overlayRepository;

	private String devPurl(Fixture f) {
		String purl = "pkg:npm/fdaw282-score-" + UUID.randomUUID().toString().substring(0, 8) + "@1.0.0";
		SbomComponentOverlay row = new SbomComponentOverlay();
		row.setOrg(f.org().getUuid());
		row.setCanonicalPurl(purl);
		row.setKind(OverlayKind.COMPONENT);
		row.setProvenance(OverlayProvenance.RULE);
		row.setRecordData(new SbomComponentOverlayData(null, null, null, null, null, null, null, null, null, null, null,
				ComponentClassification.DEV));
		overlayRepository.save(row);
		String doc = DOC.replace("\"components\":[", "\"components\":[{\"type\":\"library\","
				+ "\"name\":\"fdaw282-dev\",\"version\":\"1.0.0\",\"purl\":\"" + purl + "\"},");
		when(rebomService.findBomByIdJson(any(), any())).thenAnswer(inv -> Utils.OM.readTree(doc));
		return purl;
	}

	/** The document the user release score handed to rebom; {@code dc} null sends the argument as absent. */
	private String scored(Fixture f, Boolean dc) {
		clearInvocations(rebomService);
		Map<String, Object> vars = null == dc ? releaseVars(f.release()) : releaseVars(f.release(), "dc", dc);
		data(as(f.downloader(), SCORE_DEV, withProfiles(vars, PROFILES)), "releaseSbomScore");
		ArgumentCaptor<String> bom = ArgumentCaptor.forClass(String.class);
		verify(rebomService).scoreBom(bom.capture(), any());
		return bom.getValue();
	}

	@Test
	void theUserScoreScoresTheDevComponentOnlyWhenAskedTo() throws Exception {
		Fixture f = fixture();
		String purl = devPurl(f);

		String included = scored(f, true);
		assertTrue(included.contains(purl), included);
		assertTrue(included.contains("reliza:export:devClassifiedIncluded"), included);

		for (Boolean dc : Arrays.asList(false, null)) {
			String leftOut = scored(f, dc);
			assertFalse(leftOut.contains(purl), "dc " + dc + ": " + leftOut);
			assertTrue(leftOut.contains("reliza:export:devClassifiedExcluded"), "dc " + dc + ": " + leftOut);
		}
	}
}
