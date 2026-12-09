/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;

/**
 * FDAW-20 row 22 (REQ-12, REQ-14): {@code SupportSource.RULE} and the rule ref round-trip, which rows the rule
 * pass may write ({@link SupportData#ruleOwned}), and the Java twin of the gauge ({@link
 * SupportData#countsAsAttested}).
 */
class SupportDataRuleSourceTest {

	private static final String AT = "2026-01-02T03:04:05Z";
	private static final OverlayRuleRef REF = new OverlayRuleRef(OverlayRuleField.SUPPORT,
			UUID.fromString("00000000-0000-0000-0000-0000000000aa"), 3, "npm maintained");

	private static SupportData row(SupportSource source, Map<SupportMilestoneType, SupportMilestoneFact> milestones,
			Map<JustifiedUnknownField, JustifiedUnknown> unknowns, OverlayRuleRef rule) {
		return new SupportData(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED, null, source, AT, null, null,
				milestones, unknowns, null, rule);
	}

	private static SupportData plain(SupportSource source) {
		return row(source, Map.of(), Map.of(), null);
	}

	private static Map<SupportMilestoneType, SupportMilestoneFact> eol(SupportSource source) {
		return Map.of(SupportMilestoneType.END_OF_LIFE, new SupportMilestoneFact("2030-01-01", source, AT, null, null));
	}

	private static Map<JustifiedUnknownField, JustifiedUnknown> unknown(UUID assertedBy) {
		return Map.of(JustifiedUnknownField.END_OF_SUPPORT, new JustifiedUnknown(
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null, null, assertedBy, AT));
	}

	@Test
	void aRuleRowWithItsRefRoundTrips() throws Exception {
		SupportData sd = row(SupportSource.RULE, Map.of(), Map.of(), REF);
		SupportData back = SupportData.parse(Utils.JSONB_OM.writeValueAsString(sd));
		assertEquals(sd, back);
		assertEquals(SupportSource.RULE, back.assessmentSource());
		assertEquals(REF, back.rule());
	}

	@Test
	void aRowWithoutARuleReadsItNullAndWritesNoKey() throws Exception {
		SupportData back = SupportData.parse("{\"levelOfSupport\":\"ACTIVELY_MAINTAINED\",\"assessmentSource\":\"MANUAL\"}");
		assertNull(back.rule());
		assertFalse(Utils.JSONB_OM.writeValueAsString(plain(SupportSource.MANUAL)).contains("\"rule\""),
				"a row no rule wrote keeps its bytes");
	}

	@Test
	void ruleOwnedIsAbsentOrARuleRowWithNoPersonsPart() {
		assertTrue(SupportData.ruleOwned(null));
		assertTrue(SupportData.ruleOwned(row(SupportSource.RULE, Map.of(), Map.of(), REF)));
		assertTrue(SupportData.ruleOwned(row(SupportSource.RULE, Map.of(), unknown(null), REF)),
				"the rule's own unknown names nobody");
		assertFalse(SupportData.ruleOwned(row(SupportSource.RULE, Map.of(), unknown(UUID.randomUUID()), REF)),
				"an unknown naming a person is a person's part");
		assertFalse(SupportData.ruleOwned(row(SupportSource.RULE, eol(SupportSource.MANUAL), Map.of(), REF)),
				"a milestone of any source is a person's part");
		assertFalse(SupportData.ruleOwned(plain(SupportSource.MANUAL)));
		assertFalse(SupportData.ruleOwned(plain(SupportSource.SUPPLIER)));
		assertFalse(SupportData.ruleOwned(plain(SupportSource.ENRICHED)));
	}

	@Test
	void countsAsAttestedIsManualOrRuleOrAManualMilestone() {
		assertTrue(plain(SupportSource.MANUAL).countsAsAttested());
		assertTrue(plain(SupportSource.RULE).countsAsAttested());
		assertFalse(plain(SupportSource.SUPPLIER).countsAsAttested());
		assertFalse(plain(SupportSource.ENRICHED).countsAsAttested());
		assertTrue(row(SupportSource.SUPPLIER, eol(SupportSource.MANUAL), Map.of(), null).countsAsAttested());
		assertFalse(row(null, Map.of(), Map.of(), null).countsAsAttested());
	}
}
