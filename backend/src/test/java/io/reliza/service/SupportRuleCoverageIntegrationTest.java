/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationFilter;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportBulkOutcome;
import io.reliza.model.SupportBulkResult;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportBulkSelectorForm;
import io.reliza.model.SupportData;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.service.SbomComponentService.SupportBulkRun;
import io.reliza.service.SbomComponentService.SupportCoverage;

/**
 * FDAW-20 row 21 (REQ-14), coverage (F-3, 3.9 item 9): a rule-written ATTESTED row counts in the gauge, org-wide and
 * per release, and in the release page's ATTESTED filter; WITHDRAWN it counts in neither; a bulk level sweep
 * reports it {@code SKIPPED_ATTESTED} as it does a person's, and writes a SUPPLIER-written row.
 */
class SupportRuleCoverageIntegrationTest extends SupportRuleTestBase {

	@Test
	void aRuleWrittenLevelCountsAsAttestedUntilItIsWithdrawn() throws Exception {
		UUID release = componentReleaseIn(org, null).release();
		String k = key("npm");
		UUID c = components(org, release, List.of(k), false).get(0).getUuid();
		assertEquals(0, sbomComponentService.getSupportCoverage(org.getUuid()).attested());
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(s);
		assertEquals(SupportSource.RULE, supportOf(c).assessmentSource());

		assertEquals(new SupportCoverage(1, 1), sbomComponentService.getSupportCoverage(org.getUuid()));
		assertEquals(new SupportCoverage(1, 1), sbomComponentService.getSupportCoverage(org.getUuid(), release));
		assertEquals(List.of(c), sbomComponentService.listReleaseSbomComponentPage(org.getUuid(), release,
				SupportAttestationFilter.ATTESTED, null, 50, null).componentUuids());

		disable(s);
		drainUntilApplied(s);
		assertEquals(SupportState.WITHDRAWN, supportOf(c).state());
		assertEquals(0, sbomComponentService.getSupportCoverage(org.getUuid()).attested());
		assertEquals(0, sbomComponentService.getSupportCoverage(org.getUuid(), release).attested());
		assertEquals(List.of(), sbomComponentService.listReleaseSbomComponentPage(org.getUuid(), release,
				SupportAttestationFilter.ATTESTED, null, 50, null).componentUuids());
	}

	@Test
	void aLevelSweepSkipsARuleWrittenRowAndWritesASupplierWrittenOne() throws Exception {
		String ruled = key("npm");
		String supplied = key("npm");
		UUID r = component(ruled);
		UUID sup = component(supplied);
		SbomComponentSupport row = new SbomComponentSupport();
		row.setSbomComponentUuid(sup);
		row.setOrg(org.getUuid());
		row.setCanonicalPurl(supplied);
		row.setSupportData(new SupportData(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED, null,
				SupportSource.SUPPLIER, ZonedDateTime.now().toInstant().toString(), null, null, Map.of()));
		supportRowRepository.save(row);
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(s);
		Snapshot ruleRow = snapshot(r);

		SupportBulkRun run = sbomComponentService.bulkSetSbomComponentSupportBySelector(org.getUuid(),
				SupportBulkSelector.validated(SupportBulkSelectorForm.TYPE, "npm", null), null, null,
				new SupportAttestationRequest(LevelOfSupport.NO_LONGER_MAINTAINED, null, null, "swept basis", null, null,
						null, null, null, null, null), admin().getUuid());
		Map<UUID, SupportBulkOutcome> outcomes = new HashMap<>();
		for (SupportBulkResult res : run.results()) outcomes.put(res.sbomComponentUuid(), res.outcome());
		assertEquals(SupportBulkOutcome.SKIPPED_ATTESTED, outcomes.get(r));
		assertEquals(SupportBulkOutcome.APPLIED, outcomes.get(sup));
		assertEquals(ruleRow, snapshot(r), "the sweep never overwrites a rule-written row");
		assertEquals(SupportSource.MANUAL, supportOf(sup).assessmentSource());
		assertTrue(run.results().stream().map(SupportBulkResult::sbomComponentUuid).toList().contains(sup));
	}
}
