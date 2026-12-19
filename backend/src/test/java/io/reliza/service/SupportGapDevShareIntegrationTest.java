/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentClassification;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationFilter;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.model.SupportGapGroup;

/**
 * FDAW-22 row 6 (REQ-412): a missing component whose effective classification is DEV (manual before rule) is
 * counted in {@code missingDev} and in no type or namespace group, and {@code missing} still equals the
 * UNATTESTED total; the classification agrees with {@code OverlayResolution} on each key.
 */
class SupportGapDevShareIntegrationTest extends SupportGapTestBase {

	@Test
	void theDevShareIsCountedApartAndAgreesWithTheResolution() throws Exception {
		UUID release = newRelease();
		String kManualDev = key("npm");
		String kRuleDev = key("gem");
		String kRuntimeOverRule = key("gem");
		String kPlain = key("npm");
		Map<String, UUID> c = releaseOf(release, kManualDev, kRuleDev, kRuntimeOverRule, kPlain);
		overlayService.setComponentOverlay(c.get(kManualDev), classification("DEV"), "dev tool", random());
		SbomOverlayRule devGems = ruleService.create(org.getUuid(), "dev gems", OverlayRuleField.CLASSIFICATION, 0,
				typeMatcher("gem"), OverlayRuleValue.classification(ComponentClassification.DEV), random());
		drainUntilApplied(devGems);
		overlayService.setComponentOverlay(c.get(kRuntimeOverRule), classification("RUNTIME"), "ships", random());

		for (SupportGapFact f : SupportGapFact.values()) {
			SupportGapFactSummary s = fact(gaps(release), f);
			assertEquals(2, s.missingDev(), f.name());
			assertEquals(4, s.missing(), f.name());
			assertEquals(List.of("gem", "npm"), s.missingByType().stream().map(SupportGapGroup::type).toList(), f.name());
			assertEquals(List.of(1, 1), s.missingByType().stream().map(SupportGapGroup::count).toList(), f.name());
			assertEquals(Set.of(c.get(kManualDev), c.get(kRuleDev)),
					Set.copyOf(walk(release, filter("fact", f.name(), "kind", "MISSING_DEV"))), f.name());
		}
		assertEquals(4L, pageTotal(release, SupportAttestationFilter.UNATTESTED, null));

		Map<String, SbomComponentOverlay> effective = overlayService.effectiveOverlaysFor(org.getUuid(),
				List.of(kManualDev, kRuleDev, kRuntimeOverRule, kPlain));
		assertEquals(ComponentClassification.DEV, effective.get(kManualDev).getRecordData().classification());
		assertEquals(ComponentClassification.DEV, effective.get(kRuleDev).getRecordData().classification());
		assertEquals(ComponentClassification.RUNTIME,
				effective.get(kRuntimeOverRule).getRecordData().classification());
		assertEquals(null, effective.get(kPlain));
	}

	private static SbomComponentOverlayPatch classification(String c) {
		return new SbomComponentOverlayPatch(null, null, null, null, c);
	}
}
