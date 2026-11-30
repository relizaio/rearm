/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportData;
import io.reliza.model.SupportState;

/**
 * FDAW-20 row 21 (REQ-12), "equal" in 3.9 item 6: a rule-owned row is left alone only when it holds the winner's
 * state (ATTESTED), level, justification, unknown and rule ref (uuid and version); a row that differs on any of
 * them is written. The differing rows are made in the database: no writer but the pass leaves a row rule-owned
 * with another value.
 */
class SupportRuleEqualRowIntegrationTest extends SupportRuleTestBase {

	private static final String J = "upstream stopped";

	@Test
	void aNewWinnerWithTheSameValueAndVersionStillTakesTheRowOver() {
		String k = key("npm");
		UUID c = component(k);
		SbomOverlayRule a = supportRule("a", typeMatcher("npm"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(a);
		assertEquals(a.getUuid(), supportOf(c).rule().rule());
		SbomOverlayRule b = ruleService.create(org.getUuid(), "b", OverlayRuleField.SUPPORT, 5, typeMatcher("npm"),
				level(LevelOfSupport.ACTIVELY_MAINTAINED, null), random());
		drainUntilApplied(b);
		assertEquals(new OverlayRuleRef(OverlayRuleField.SUPPORT, b.getUuid(), 1, "b"), supportOf(c).rule(),
				"the row names the rule that now wins it, though both are at version 1 with one value");
		assertEquals("rule pass: SUPPORT b v1", lastSupportAudit(c).getReason());
	}

	@Test
	void aRuleOwnedRowWhoseStateLevelBasisOrUnknownDiffersFromTheWinnersIsWrittenBack() {
		String stateKey = key("npm");
		String levelKey = key("npm");
		String basisKey = key("npm");
		String textKey = key("cargo");
		String codeKey = key("cargo");
		UUID w = component(stateKey);
		UUID l = component(levelKey);
		UUID j = component(basisKey);
		UUID t = component(textKey);
		UUID o = component(codeKey);
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), level(LevelOfSupport.NO_LONGER_MAINTAINED, J));
		SbomOverlayRule u = supportRule("u", typeMatcher("cargo"), withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.OTHER, "vendor gave no date"));
		drainUntilApplied(s);
		drainUntilApplied(u);
		jdbc.update("UPDATE rearm.sbom_component_support SET support_data = jsonb_set(support_data,"
				+ " '{unknowns,END_OF_SUPPORT,text}', '\"another text\"') WHERE sbom_component_uuid = ?", t);
		assertEquals("another text", supportOf(t).endOfSupportUnknown().text());
		jdbc.update("UPDATE rearm.sbom_component_support SET support_data = jsonb_set(support_data,"
				+ " '{unknowns,END_OF_SUPPORT,code}', '\"COMMUNITY_PROJECT\"') WHERE sbom_component_uuid = ?", o);
		assertEquals(JustifiedUnknownReason.COMMUNITY_PROJECT, supportOf(o).endOfSupportUnknown().code());
		jdbc.update("UPDATE rearm.sbom_component_support SET support_data = jsonb_set(support_data,"
				+ " '{state}', '\"WITHDRAWN\"') WHERE sbom_component_uuid = ?", w);
		assertEquals(SupportState.WITHDRAWN, supportOf(w).state());
		jdbc.update("UPDATE rearm.sbom_component_support SET support_data = jsonb_set(support_data,"
				+ " '{levelOfSupport}', '\"ABANDONED\"') WHERE sbom_component_uuid = ?", l);
		jdbc.update("UPDATE rearm.sbom_component_support SET support_data = jsonb_set(support_data,"
				+ " '{justification}', '\"another basis\"') WHERE sbom_component_uuid = ?", j);
		assertEquals(LevelOfSupport.ABANDONED, supportOf(l).levelOfSupport());
		assertEquals("another basis", supportOf(j).justification());

		pass(stateKey, levelKey, basisKey);
		assertEquals(SupportState.ATTESTED, supportOf(w).state(), "a withdrawn row is written back ATTESTED");
		pass(textKey, codeKey);
		assertEquals(JustifiedUnknownReason.OTHER, supportOf(o).endOfSupportUnknown().code(),
				"a differing unknown code is written back");
		assertEquals("vendor gave no date", supportOf(t).endOfSupportUnknown().text(),
				"a differing unknown text is written back");
		SupportData sl = supportOf(l);
		SupportData sj = supportOf(j);
		assertEquals(LevelOfSupport.NO_LONGER_MAINTAINED, sl.levelOfSupport(), "a differing level is written back");
		assertEquals(J, sj.justification(), "a differing basis is written back");
		assertEquals(s.getUuid(), sl.rule().rule());
		assertEquals(s.getUuid(), sj.rule().rule());
	}
}
