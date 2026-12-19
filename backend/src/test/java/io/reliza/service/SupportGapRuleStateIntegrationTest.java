/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.model.SupportGapGroup;
import io.reliza.model.SupportGapGroupKind;
import io.reliza.model.SupportGapRuleState;

/**
 * FDAW-22 row 5 (3.3 item 5): each rule group carries the rule's state now: CURRENT, APPLYING (edited, not yet
 * drained), OLDER_VERSION (a row a person added to, left at the old version), DISABLED; a renamed rule reads its
 * new name.
 */
class SupportGapRuleStateIntegrationTest extends SupportGapTestBase {

	private List<SupportGapGroup> ruleGroups(UUID release, SbomOverlayRule rule) {
		SupportGapFactSummary s = fact(gaps(release), SupportGapFact.SUPPORT_DATA);
		return s.sources().stream()
				.filter(g -> SupportGapGroupKind.RULE == g.kind() && rule.getUuid().equals(g.rule().uuid())).toList();
	}

	private SupportGapGroup one(UUID release, SbomOverlayRule rule) {
		List<SupportGapGroup> g = ruleGroups(release, rule);
		assertEquals(1, g.size(), g.toString());
		return g.get(0);
	}

	@Test
	void eachRuleGroupCarriesTheRulesStateNow() throws Exception {
		UUID release = newRelease();
		String kCurrent = key("gem");
		String kApplying = key("cargo");
		String kKept = key("hex");
		String kMoved = key("hex");
		Map<String, UUID> c = releaseOf(release, kCurrent, kApplying, kKept, kMoved);
		SbomOverlayRule gems = supportRule("gems", typeMatcher("gem"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		SbomOverlayRule crates = supportRule("crates", typeMatcher("cargo"),
				level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		SbomOverlayRule hexes = supportRule("hexes", typeMatcher("hex"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(gems);
		drainUntilApplied(crates);
		drainUntilApplied(hexes);
		assertEquals(SupportGapRuleState.CURRENT, one(release, gems).rule().state());

		// APPLYING: edited, not drained
		edit(crates, level(LevelOfSupport.NO_LONGER_MAINTAINED, "upstream stopped"));
		SupportGapGroup applying = one(release, crates);
		assertEquals(SupportGapRuleState.APPLYING, applying.rule().state());
		assertEquals(1, applying.rule().version(), "the group's version is the row's");

		// OLDER_VERSION: a person's date keeps the row at v1 while the rule moves to v2
		sbomComponentService.setSbomComponentSupport(c.get(kKept), new SupportAttestationRequest(null, null, null, null,
				null, null, null, LocalDate.of(2031, 1, 1), null, Set.of(), null, null, false), random());
		edit(hexes, level(LevelOfSupport.NO_LONGER_MAINTAINED, "upstream stopped"));
		drainUntilApplied(hexes);
		List<SupportGapGroup> hexGroups = ruleGroups(release, hexes);
		assertEquals(2, hexGroups.size(), hexGroups.toString());
		for (SupportGapGroup g : hexGroups) {
			if (1 == g.rule().version()) {
				assertEquals(SupportGapRuleState.OLDER_VERSION, g.rule().state());
				assertEquals(2, g.rule().currentVersion());
				assertEquals(List.of(c.get(kKept)), walk(release, filterOf(SupportGapFact.SUPPORT_DATA, g)));
			} else {
				assertEquals(2, g.rule().version());
				assertEquals(SupportGapRuleState.CURRENT, g.rule().state());
				assertEquals(List.of(c.get(kMoved)), walk(release, filterOf(SupportGapFact.SUPPORT_DATA, g)));
			}
		}

		// DISABLED: the rule-owned row withdraws and leaves SUPPORT_DATA; the person's row stays, DISABLED
		disable(hexes);
		drainUntilApplied(hexes);
		SupportGapGroup disabled = one(release, hexes);
		assertEquals(SupportGapRuleState.DISABLED, disabled.rule().state());
		assertEquals(1, disabled.rule().version());
		assertEquals(1, disabled.count());

		// a renamed rule reads its new name
		rename(gems, "renamed gems");
		assertEquals("renamed gems", one(release, gems).rule().name());
	}
}
