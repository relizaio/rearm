/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.JustifiedUnknown;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportData;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;

/**
 * FDAW-20 row 21 (REQ-12), the rule pass over support rows: each branch of 3.9 item 6 on its own key, the requests
 * of item 5 (F-4), and SUPPORT never touching the overlay row (F-9).
 */
class SupportRulePassIntegrationTest extends SupportRuleTestBase {

	private static final String J1 = "upstream archived the repository";

	private SbomComponentSupport machineRow(UUID component, String key, SupportSource source) {
		SbomComponentSupport row = new SbomComponentSupport();
		row.setSbomComponentUuid(component);
		row.setOrg(org.getUuid());
		row.setCanonicalPurl(key);
		row.setSupportData(new SupportData(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED, null, source,
				ZonedDateTime.now().toInstant().toString(), null, null, Map.of()));
		return supportRowRepository.save(row);
	}

	@Test
	void eachBranchOfTheSupportTable() {
		String none = key("pypi");
		String hit = key("npm");
		String manual = key("npm");
		String supplier = key("npm");
		String enriched = key("npm");
		UUID noneC = component(none);
		UUID hitC = component(hit);
		UUID manualC = component(manual);
		UUID supplierC = component(supplier);
		UUID enrichedC = component(enriched);
		sbomComponentService.setSbomComponentSupport(manualC, new SupportAttestationRequest(LevelOfSupport.ABANDONED,
				null, null, "a person's basis", null, null, null, null, null, null, null), random());
		machineRow(supplierC, supplier, SupportSource.SUPPLIER);
		machineRow(enrichedC, enriched, SupportSource.ENRICHED);
		Map<UUID, Snapshot> others = Map.of(manualC, snapshot(manualC), supplierC, snapshot(supplierC), enrichedC,
				snapshot(enrichedC));

		SbomOverlayRule s = supportRule("npm maintained", typeMatcher("npm"), level(LevelOfSupport.ACTIVELY_MAINTAINED,
				null));
		drainUntilApplied(s);
		assertNull(supportRow(noneC), "absent row, no matching rule: no row");
		SupportData sd = supportOf(hitC);
		assertEquals(LevelOfSupport.ACTIVELY_MAINTAINED, sd.levelOfSupport());
		assertEquals(SupportState.ATTESTED, sd.state());
		assertEquals(SupportSource.RULE, sd.assessmentSource());
		assertNull(sd.assertedBy());
		assertNull(sd.justification());
		assertEquals(new OverlayRuleRef(OverlayRuleField.SUPPORT, s.getUuid(), 1, "npm maintained"), sd.rule());
		assertEquals(1, supportAudit(hitC).size());
		assertEquals("rule pass: SUPPORT npm maintained v1", lastSupportAudit(hitC).getReason());
		others.forEach((c, before) -> assertEquals(before, snapshot(c), "a person's or a machine's row is untouched"));

		Snapshot written = snapshot(hitC);
		pass(hit);
		assertEquals(written, snapshot(hitC), "an equal row writes nothing");

		edit(s, level(LevelOfSupport.NO_LONGER_MAINTAINED, J1));
		drainUntilApplied(s);
		sd = supportOf(hitC);
		assertEquals(LevelOfSupport.NO_LONGER_MAINTAINED, sd.levelOfSupport());
		assertEquals(J1, sd.justification());
		assertEquals(2, sd.rule().version());
		assertEquals(SupportState.ATTESTED, sd.state());

		disable(s);
		drainUntilApplied(s);
		sd = supportOf(hitC);
		assertEquals(SupportState.WITHDRAWN, sd.state());
		assertEquals(LevelOfSupport.NO_LONGER_MAINTAINED, sd.levelOfSupport(), "the level is kept");
		assertEquals(J1, sd.justification(), "its basis is kept");
		assertEquals(2, sd.rule().version(), "the ref is kept");
		assertEquals(SupportSource.RULE, sd.assessmentSource());
		assertFalse(payload(hitC).contains("no active rule applies"), "no text of the pass enters support_data");
		assertEquals("rule pass: no active rule applies", lastSupportAudit(hitC).getReason());

		Snapshot withdrawn = snapshot(hitC);
		pass(hit);
		assertEquals(withdrawn, snapshot(hitC), "a withdrawn rule-owned row with no winner writes nothing");
		others.forEach((c, before) -> assertEquals(before, snapshot(c), "untouched after the disable too"));
	}

	@Test
	void aWriteReattestsAWithdrawnRowAndNeverMeetsTheLevelChangeGuard() {
		String k = key("npm");
		UUID c = component(k);
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(s);
		disable(s);
		drainUntilApplied(s);
		assertEquals(SupportState.WITHDRAWN, supportOf(c).state());
		enable(s);
		drainUntilApplied(s);
		SupportData sd = supportOf(c);
		assertEquals(SupportState.ATTESTED, sd.state(), "the write says ATTESTED");
		assertEquals(LevelOfSupport.ACTIVELY_MAINTAINED, sd.levelOfSupport());
		assertEquals(reloaded(s).getVersion(), sd.rule().version());

		edit(s, level(LevelOfSupport.NO_LONGER_MAINTAINED, J1));
		drainUntilApplied(s);
		assertEquals(J1, supportOf(c).justification());
		disable(s);
		drainUntilApplied(s);
		edit(s, level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		enable(s);
		drainUntilApplied(s);
		sd = supportOf(c);
		assertEquals(SupportState.ATTESTED, sd.state());
		assertEquals(LevelOfSupport.ACTIVELY_MAINTAINED, sd.levelOfSupport());
		assertNull(sd.justification(), "\"\" clears the earlier basis; a request without it is refused here");
	}

	@Test
	void theRulesUnknownIsWrittenWithNoAsserterAndRemovedWhenTheRuleDropsIt() {
		String k = key("npm");
		String other = key("cargo");
		UUID c = component(k);
		UUID o = component(other);
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null));
		SbomOverlayRule t = supportRule("t", typeMatcher("cargo"), withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.OTHER, "vendor gave no date"));
		drainUntilApplied(s);
		drainUntilApplied(t);
		JustifiedUnknown u = supportOf(c).endOfSupportUnknown();
		assertEquals(JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, u.code());
		assertNull(u.assertedBy());
		JustifiedUnknown v = supportOf(o).endOfSupportUnknown();
		assertEquals(JustifiedUnknownReason.OTHER, v.code());
		assertEquals("vendor gave no date", v.text());

		edit(s, level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(s);
		assertNull(supportOf(c).endOfSupportUnknown(), "the rule's unknown is removed");
		assertEquals("rule pass: SUPPORT s v2", lastSupportAudit(c).getReason());
	}

	@Test
	void supportNeverTouchesTheOverlayRow() {
		String a = key("npm");
		String b = key("npm");
		UUID ac = component(a);
		UUID bc = component(b);
		SbomOverlayRule r = supplierRule("r", 0, nameMatcher("npm", null, b.substring("pkg:npm/".length(),
				b.indexOf('@'))), "RuleCo");
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(r);
		drainUntilApplied(s);
		assertNoOverlay(a);
		assertEquals(SupportSource.RULE, supportOf(ac).assessmentSource());
		SbomComponentOverlay row = ruleRowOf(b);
		assertEquals(List.of(new OverlayRuleRef(OverlayRuleField.SUPPLIER, r.getUuid(), 1, "r")),
				row.getRecordData().rules());
		assertEquals(List.of(r.getUuid()), row.getRecordData().ruleUuids());
		long bAudits = auditOf(b).size();
		int bSupportRevision = supportRow(bc).getRevision();

		edit(s, level(LevelOfSupport.NO_LONGER_MAINTAINED, J1));
		drainUntilApplied(s);
		assertNoOverlay(a);
		SbomComponentOverlay after = ruleRowOf(b);
		assertEquals(row.getRevision(), after.getRevision(), "the SUPPORT write leaves the overlay row's revision");
		assertEquals(row.getRecordData(), after.getRecordData());
		assertEquals(bAudits, auditOf(b).size());
		assertNotEquals(bSupportRevision, supportRow(bc).getRevision(), "while its support row is written");
		assertEquals(LevelOfSupport.NO_LONGER_MAINTAINED, supportOf(bc).levelOfSupport());

		disable(s);
		drainUntilApplied(s);
		assertNoOverlay(a);
		assertEquals(SupportState.WITHDRAWN, supportOf(ac).state(),
				"the disable reaches the key through the support row's rule though no overlay row names it");
	}

	private void assertNoOverlay(String key) {
		assertNull(overlayRepository.findByOrgAndCanonicalPurlAndProvenance(org.getUuid(), key, OverlayProvenance.RULE)
				.orElse(null), "no overlay RULE row");
		assertEquals(0, auditOf(key).size(), "no overlay audit row");
		assertEquals(List.of("overlay:" + key + "=0"), overlayService.fingerprintLines(org.getUuid(), List.of(key),
				Map.of()));
	}
}
