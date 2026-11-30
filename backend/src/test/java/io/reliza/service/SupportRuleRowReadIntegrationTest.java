/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportData;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;

/**
 * FDAW-20 row 21 (REQ-12), how the rule pass reads a page's support rows (3.9 items 4 and 5): a stored row is
 * written through its own component even where the key has no SUPPORT winner (a root), and an unreadable stored row
 * is skipped without failing the page.
 */
class SupportRuleRowReadIntegrationTest extends SupportRuleTestBase {

	private UUID ruleRow(UUID component, String key) {
		SbomComponentSupport row = new SbomComponentSupport();
		row.setSbomComponentUuid(component);
		row.setOrg(org.getUuid());
		row.setCanonicalPurl(key);
		row.setSupportData(new SupportData(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED, null,
				SupportSource.RULE, AT, null, null, Map.of()));
		supportRowRepository.save(row);
		return component;
	}

	@Test
	void aRootsRuleOwnedRowHasNoWinnerSoTheMatchingRuleWithdrawsIt() {
		String root = key("npm");
		UUID c = ruleRow(components(org, null, List.of(root), true).get(0).getUuid(), root);
		supportRule("s", typeMatcher("npm"), level(LevelOfSupport.NO_LONGER_MAINTAINED, "upstream stopped"));
		pass(root);
		SupportData sd = supportOf(c);
		assertEquals(SupportState.WITHDRAWN, sd.state(), "a root has no SUPPORT winner, so its rule-owned row is"
				+ " withdrawn through its own component");
		assertEquals(LevelOfSupport.ACTIVELY_MAINTAINED, sd.levelOfSupport(), "and is not given the rule's level");
		assertEquals("rule pass: no active rule applies", lastSupportAudit(c).getReason());
	}

	@Test
	void anUnreadableRowIsLeftAsItIsAndTheRestOfThePageIsWritten() {
		String bad = key("npm");
		String good = key("npm");
		UUID b = ruleRow(component(bad), bad);
		jdbc.update("UPDATE rearm.sbom_component_support SET support_data = CAST(? AS jsonb)"
				+ " WHERE sbom_component_uuid = ?", "{\"assessmentSource\":\"FROM_A_NEWER_BUILD\"}", b);
		String unreadable = payload(b);
		UUID g = component(good);
		supportRule("s", typeMatcher("npm"), level(LevelOfSupport.NO_LONGER_MAINTAINED, "upstream stopped"));
		pass(bad, good);
		assertEquals(unreadable, payload(b), "a newer build may read it, so the pass leaves it");
		assertEquals(LevelOfSupport.NO_LONGER_MAINTAINED, supportOf(g).levelOfSupport(),
				"and the page's other key is written");
	}
}
