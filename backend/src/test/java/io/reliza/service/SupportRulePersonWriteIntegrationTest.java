/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.JustifiedUnknownInput;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportData;
import io.reliza.model.SupportMilestoneFact;
import io.reliza.model.SupportMilestoneType;
import io.reliza.model.SupportParty;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;

/**
 * FDAW-20 row 21 (REQ-12), a person's part (F-5, 3.9 items 4 and 7): each write on a row the pass wrote from a
 * rule, then an edit of the rule's level and a drain, then a disable and a drain. A write that leaves the level
 * claim keeps it the rule's and the pass then leaves the row; a write carrying a level, a justification, a party or
 * a state takes the row over.
 */
class SupportRulePersonWriteIntegrationTest extends SupportRuleTestBase {

	private static final LocalDate EOL = LocalDate.of(2031, 1, 1);

	private static SupportAttestationRequest request(LevelOfSupport level, SupportState state, SupportParty party,
			String justification, LocalDate eol, JustifiedUnknownInput unknown, boolean clearUnknown, String reason) {
		return new SupportAttestationRequest(level, state, party, justification, null, null, null, eol, null, Set.of(),
				reason, unknown, clearUnknown);
	}

	@Test
	void aPersonsPartKeepsTheRulesClaimOrTakesTheRowOverAndThePassLeavesItEitherWay() {
		String unknownOnly = key("npm");
		String dateOnly = key("npm");
		String levelWrite = key("npm");
		String justificationOnly = key("npm");
		String partyOnly = key("npm");
		String stateOnly = key("npm");
		Map<String, UUID> c = new LinkedHashMap<>();
		for (String k : new String[] {unknownOnly, dateOnly, levelWrite, justificationOnly, partyOnly, stateOnly}) {
			c.put(k, component(k));
		}
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(s);
		SupportData ruleWritten = supportOf(c.get(dateOnly));
		UUID p = random();

		sbomComponentService.setSbomComponentSupport(c.get(unknownOnly), request(null, null, null, null, null,
				new JustifiedUnknownInput(JustifiedUnknownReason.COMMUNITY_PROJECT, null), false, null), p);
		SupportData sd = supportOf(c.get(unknownOnly));
		assertEquals(SupportSource.RULE, sd.assessmentSource());
		assertNull(sd.assertedBy());
		assertEquals(p, sd.endOfSupportUnknown().assertedBy());

		sbomComponentService.setSbomComponentSupport(c.get(dateOnly), request(null, null, null, null, EOL, null, false,
				null), p);
		sd = supportOf(c.get(dateOnly));
		assertEquals(SupportSource.RULE, sd.assessmentSource());
		assertNull(sd.assertedBy());
		assertEquals(ruleWritten.assessedAt(), sd.assessedAt());
		assertEquals(ruleWritten.rule(), sd.rule());
		SupportMilestoneFact eol = sd.milestones().get(SupportMilestoneType.END_OF_LIFE);
		assertEquals(SupportSource.MANUAL, eol.source());
		assertEquals(p, eol.assertedBy());
		assertEquals(p, lastSupportAudit(c.get(dateOnly)).getAssertedBy());

		sbomComponentService.setSbomComponentSupport(c.get(levelWrite), request(LevelOfSupport.ACTIVELY_MAINTAINED,
				null, null, null, null, null, false, null), p);
		sbomComponentService.setSbomComponentSupport(c.get(justificationOnly), request(null, null, null,
				"a person's basis", null, null, false, null), p);
		sbomComponentService.setSbomComponentSupport(c.get(partyOnly), request(null, null, SupportParty.THIRD_PARTY,
				null, null, null, false, null), p);
		sbomComponentService.setSbomComponentSupport(c.get(stateOnly), request(null, SupportState.WITHDRAWN, null, null,
				null, null, false, "withdrawn by a person"), p);
		for (String k : new String[] {levelWrite, justificationOnly, partyOnly, stateOnly}) {
			sd = supportOf(c.get(k));
			assertEquals(SupportSource.MANUAL, sd.assessmentSource(), k);
			assertEquals(p, sd.assertedBy(), k);
			assertNull(sd.rule(), k);
		}
		assertEquals(SupportState.WITHDRAWN, supportOf(c.get(stateOnly)).state());

		Map<UUID, Snapshot> before = new LinkedHashMap<>();
		c.values().forEach(u -> before.put(u, snapshot(u)));
		edit(s, level(LevelOfSupport.NO_LONGER_MAINTAINED, "upstream stopped"));
		drainUntilApplied(s);
		before.forEach((u, snap) -> assertEquals(snap, snapshot(u), "the level edit's drain leaves a person's row"));
		disable(s);
		drainUntilApplied(s);
		before.forEach((u, snap) -> assertEquals(snap, snapshot(u), "and so does the disable's"));
		assertEquals(SupportState.ATTESTED, supportOf(c.get(unknownOnly)).state());
		assertEquals(LevelOfSupport.ACTIVELY_MAINTAINED, supportOf(c.get(dateOnly)).levelOfSupport());
	}

	@Test
	void onAManualRowADateOnlyWriteNamesItsWriter() {
		UUID c = component(key("npm"));
		UUID a = random();
		UUID b = random();
		sbomComponentService.setSbomComponentSupport(c, request(LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null,
				null, null, false, null), a);
		sbomComponentService.setSbomComponentSupport(c, request(null, null, null, null, EOL, null, false, null), b);
		SupportData sd = supportOf(c);
		assertEquals(SupportSource.MANUAL, sd.assessmentSource());
		assertEquals(b, sd.assertedBy(), "the clause needs a RULE row");
	}

	@Test
	void aPersonsClearOfTheRulesUnknownIsWrittenAgainByTheNextPass() {
		String k = key("npm");
		UUID c = component(k);
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null));
		drainUntilApplied(s);
		OverlayRuleRef ref = supportOf(c).rule();
		sbomComponentService.setSbomComponentSupport(c, request(null, null, null, null, null, null, true,
				"not what upstream says"), random());
		assertNull(supportOf(c).endOfSupportUnknown());
		assertEquals(ref, supportOf(c).rule(), "an unknown-only clear keeps the rule's claim");
		pass(k);
		assertNotNull(supportOf(c).endOfSupportUnknown(), "the row is still rule-owned, so the pass writes it again");
		assertEquals(JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, supportOf(c).endOfSupportUnknown().code());
	}
}
