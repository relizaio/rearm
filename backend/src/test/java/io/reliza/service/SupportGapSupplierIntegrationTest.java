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

import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportBulkSelectorForm;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.model.SupportGapGroup;
import io.reliza.model.SupportGapGroupKind;
import io.reliza.model.SupportGapNamespaceForm;

/**
 * FDAW-22 row 4 (REQ-410, REQ-411): SUPPLIER held in ReARM follows the supplier sweep's skip test, manual
 * outranking rule: a person's supplier, a release-scoped sweep's (BULK), a rule's (RULE), a blank manual row
 * over a rule's (RULE), a person's over a rule's (MANUAL), none (missing).
 */
class SupportGapSupplierIntegrationTest extends SupportGapTestBase {

	@Test
	void manualOutranksRuleAndASweepIsItsAct() throws Exception {
		UUID release = newRelease();
		String kManual = key("npm/%40own");
		String kSwept = key("npm/%40sweep");
		String kRule = key("gem");
		String kBlank = key("gem");
		String kOver = key("gem");
		String kNone = key("npm/%40none");
		String kNoNs = key("npm");
		Map<String, UUID> c = releaseOf(release, kManual, kSwept, kRule, kBlank, kOver, kNone, kNoNs);

		overlayService.setComponentOverlay(c.get(kManual), supplier("Own Co"), "entered", random());
		UUID act = overlayService.bulkSetSupplierBySelector(org.getUuid(),
				SupportBulkSelector.validated(SupportBulkSelectorForm.NAMESPACE, "npm", "@sweep"), release,
				Set.copyOf(c.values()), "Sweep Co", "sweep", random()).bulkAct();
		SbomOverlayRule rule = supplierRule("gems", 0, typeMatcher("gem"), "Rule Co");
		drainUntilApplied(rule);
		overlayService.setComponentOverlay(c.get(kBlank), licence("MIT"), "licence only", random());
		overlayService.setComponentOverlay(c.get(kOver), supplier("Mine"), "over the rule", random());

		SupportGapFactSummary s = fact(gaps(release), SupportGapFact.SUPPLIER);
		assertEquals(7, s.total());
		assertEquals(5, s.filled());
		assertEquals(2, only(s.sources(), SupportGapGroupKind.MANUAL).count(), "a person's, and a person's over a rule");
		SupportGapGroup bulk = only(s.sources(), SupportGapGroupKind.BULK);
		assertEquals(1, bulk.count());
		assertEquals(act, bulk.bulkAct().uuid());
		assertEquals("NAMESPACE", bulk.bulkAct().form());
		assertEquals("npm", bulk.bulkAct().type());
		assertEquals("@sweep", bulk.bulkAct().namespace());
		SupportGapGroup ruled = only(s.sources(), SupportGapGroupKind.RULE);
		assertEquals(2, ruled.count(), "a rule's, and a rule's under a manual row with no supplier");
		assertEquals(rule.getUuid(), ruled.rule().uuid());
		assertEquals(1, ruled.rule().version());
		assertEquals(2, s.missing());
		assertEquals(List.of(2), s.missingByType().stream().map(SupportGapGroup::count).toList());
		assertEquals(List.of(SupportGapNamespaceForm.NO_NAMESPACE, SupportGapNamespaceForm.NAMESPACE),
				s.missingByNamespace().stream().map(SupportGapGroup::namespaceForm).toList());
		assertEquals("%40none", s.missingByNamespace().get(1).namespaceKey());
		assertEveryGroupRoundTrips(release, SupportGapFact.SUPPLIER, s);
		assertEquals(Set.of(c.get(kRule), c.get(kBlank)), Set.copyOf(walk(release, filterOf(SupportGapFact.SUPPLIER,
				ruled))));
		assertEquals(Set.of(c.get(kManual), c.get(kOver)), Set.copyOf(walk(release, filterOf(SupportGapFact.SUPPLIER,
				only(s.sources(), SupportGapGroupKind.MANUAL)))));
	}
}
