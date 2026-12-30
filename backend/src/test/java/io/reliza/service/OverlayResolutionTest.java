/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentClassification;
import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;

/**
 * FDAW-20 row 10 (REQ-6): manual outranks rule, field by field, and the rows are grouped by provenance; the C2b
 * cells (FDAW-59, REQ-9): the classification resolves as the supplier does.
 */
class OverlayResolutionTest {

	private static final String KEY = "pkg:npm/x@1";
	private static final UUID ORG = UUID.randomUUID();

	private static SbomComponentOverlay manual(String key, String supplier, String licence) {
		SbomComponentOverlay o = new SbomComponentOverlay();
		o.setOrg(ORG);
		o.setCanonicalPurl(key);
		o.setKind(OverlayKind.COMPONENT);
		o.setRecordData(new SbomComponentOverlayData(supplier, licence, null, null, null, null, UUID.randomUUID(),
				"2026-11-10T00:00:00Z", null));
		return o;
	}

	private static SbomComponentOverlay rule(String key, String supplier) {
		SbomComponentOverlay o = new SbomComponentOverlay();
		o.setOrg(ORG);
		o.setCanonicalPurl(key);
		o.setKind(OverlayKind.COMPONENT);
		o.setProvenance(OverlayProvenance.RULE);
		UUID r = UUID.randomUUID();
		o.setRecordData(new SbomComponentOverlayData(supplier, null, null, null, null, null, null, "2026-11-10T00:00:00Z",
				null, List.of(new OverlayRuleRef(OverlayRuleField.SUPPLIER, r, 1, "r")), List.of(r)));
		return o;
	}

	@Test
	void bothNullIsNull() {
		assertNull(OverlayResolution.effective(null, null));
	}

	@Test
	void aManualRowAloneAnswersItsFields() {
		SbomComponentOverlay m = manual(KEY, "Manual", "MIT");
		SbomComponentOverlay e = OverlayResolution.effective(m, null);
		assertEquals(m.getRecordData(), e.getRecordData());
		assertEquals(OverlayKind.COMPONENT, e.getKind());
	}

	@Test
	void aRuleRowAloneAnswersItsSupplierAsAComponentWithNoLicence() {
		SbomComponentOverlay e = OverlayResolution.effective(null, rule(KEY, "RuleCo"));
		assertEquals("RuleCo", e.getRecordData().supplier());
		assertEquals(OverlayKind.COMPONENT, e.getKind());
		assertNull(e.getRecordData().licence());
	}

	/**
	 * FDAW-277 (FDAW-266 D-2): the keys whose effective supplier is a MANUAL value, read from the rows; a key whose
	 * MANUAL row states only a licence resolves the RULE supplier, which is not one of them.
	 */
	@Test
	void theManualSupplierKeysAreTheKeysWhoseManualRowStatesASupplier() {
		String licenceOnly = "pkg:npm/licence-only@1";
		String ruleOnly = "pkg:npm/rule-only@1";
		List<SbomComponentOverlay> rows = List.of(rule(KEY, "RuleCo"), manual(KEY, "Manual", null),
				manual(licenceOnly, null, "MIT"), rule(licenceOnly, "RuleCo"), rule(ruleOnly, "RuleCo"));
		assertEquals(Set.of(KEY), OverlayResolution.manualSupplierKeys(rows));
		assertEquals("RuleCo", OverlayResolution.effectiveByKey(rows).get(licenceOnly).getRecordData().supplier());
		assertEquals(Set.of(), OverlayResolution.manualSupplierKeys(List.of()));
	}

	@Test
	void aStoredManualSupplierOutranksTheRule() {
		assertEquals("Manual", OverlayResolution.effective(manual(KEY, "Manual", null), rule(KEY, "RuleCo"))
				.getRecordData().supplier());
	}

	@Test
	void aClearedManualSupplierLetsTheRuleThrough() {
		assertEquals("RuleCo", OverlayResolution.effective(manual(KEY, null, "MIT"), rule(KEY, "RuleCo"))
				.getRecordData().supplier());
	}

	@Test
	void theManualLicenceIsKeptWithARulePresent() {
		SbomComponentOverlay e = OverlayResolution.effective(manual(KEY, null, "MIT"), rule(KEY, "RuleCo"));
		assertEquals("MIT", e.getRecordData().licence());
		assertEquals("RuleCo", e.getRecordData().supplier());
	}

	@Test
	void everyOtherManualFieldAndTheManualKindAreKeptWithARulePresent() {
		SbomComponentOverlay m = manual(KEY, null, "MIT");
		m.setKind(OverlayKind.VENDORED);
		UUID act = UUID.randomUUID();
		m.setRecordData(new SbomComponentOverlayData(null, "MIT", "A described lib", "in-house", "libx", "2.0",
				UUID.randomUUID(), "2026-11-10T00:00:00Z", act));
		SbomComponentOverlay e = OverlayResolution.effective(m, rule(KEY, "RuleCo"));
		SbomComponentOverlayData d = m.getRecordData();
		assertEquals(new SbomComponentOverlayData("RuleCo", d.licence(), d.description(), d.origin(), d.name(),
				d.version(), d.assertedBy(), d.assertedAt(), d.supplierBulkAct()), e.getRecordData());
		assertEquals(OverlayKind.VENDORED, e.getKind());
		assertEquals(OverlayProvenance.MANUAL, e.getProvenance());
		assertEquals(OverlayProvenance.RULE, OverlayResolution.effective(null, rule(KEY, "RuleCo")).getProvenance());
	}

	private static SbomComponentOverlay classified(SbomComponentOverlay o, ComponentClassification c) {
		SbomComponentOverlayData d = o.getRecordData();
		o.setRecordData(new SbomComponentOverlayData(d.supplier(), d.licence(), d.description(), d.origin(), d.name(),
				d.version(), d.assertedBy(), d.assertedAt(), d.supplierBulkAct(), d.rules(), d.ruleUuids(), c));
		return o;
	}

	private static ComponentClassification classificationOf(SbomComponentOverlay manual, SbomComponentOverlay rule) {
		SbomComponentOverlay e = OverlayResolution.effective(manual, rule);
		return null == e ? null : e.getRecordData().classification();
	}

	@Test
	void aStoredManualClassificationOutranksTheRuleAndANullOneLetsTheRuleThrough() {
		assertEquals(ComponentClassification.RUNTIME, classificationOf(
				classified(manual(KEY, null, null), ComponentClassification.RUNTIME),
				classified(rule(KEY, null), ComponentClassification.DEV)));
		assertEquals(ComponentClassification.DEV, classificationOf(
				classified(manual(KEY, null, null), ComponentClassification.DEV),
				classified(rule(KEY, null), ComponentClassification.RUNTIME)));
		assertEquals(ComponentClassification.DEV, classificationOf(manual(KEY, "Manual", null),
				classified(rule(KEY, null), ComponentClassification.DEV)));
		assertNull(classificationOf(manual(KEY, "Manual", null), rule(KEY, "RuleCo")));
		assertEquals(ComponentClassification.DEV, classificationOf(null,
				classified(rule(KEY, null), ComponentClassification.DEV)));
	}

	@Test
	void theClassificationResolvesTheSameWithTheRuleRowFirst() {
		SbomComponentOverlay r = classified(rule(KEY, null), ComponentClassification.DEV);
		assertEquals(ComponentClassification.RUNTIME, OverlayResolution.effectiveByKey(List.of(r,
				classified(manual(KEY, null, null), ComponentClassification.RUNTIME))).get(KEY).getRecordData()
				.classification());
		assertEquals(ComponentClassification.DEV, OverlayResolution.effectiveByKey(List.of(
				classified(rule(KEY, null), ComponentClassification.RUNTIME),
				classified(manual(KEY, null, null), ComponentClassification.DEV))).get(KEY).getRecordData()
				.classification());
		assertEquals(ComponentClassification.DEV, OverlayResolution.effectiveByKey(List.of(r,
				manual(KEY, "Manual", null))).get(KEY).getRecordData().classification());
		assertNull(OverlayResolution.effectiveByKey(List.of(rule(KEY, "RuleCo"), manual(KEY, "Manual", null))).get(KEY)
				.getRecordData().classification());
	}

	@Test
	void theRowsOfAKeyResolveTheSameInEitherOrder() {
		SbomComponentOverlay r = rule(KEY, "RuleCo");
		SbomComponentOverlay m = manual(KEY, "Manual", null);
		assertEquals("Manual", OverlayResolution.effectiveByKey(List.of(r, m)).get(KEY).getRecordData().supplier());
		assertEquals("Manual", OverlayResolution.effectiveByKey(List.of(m, r)).get(KEY).getRecordData().supplier());
	}

	@Test
	void aKeyWithOnlyARuleRowAnswersItsSupplier() {
		assertEquals("RuleCo", OverlayResolution.effectiveByKey(List.of(rule(KEY, "RuleCo"))).get(KEY).getRecordData()
				.supplier());
	}

	@Test
	void twoKeysAnswerTwoEntriesEachFromItsOwnRows() {
		String other = "pkg:npm/y@1";
		Map<String, SbomComponentOverlay> byKey = OverlayResolution.effectiveByKey(List.of(rule(KEY, "RuleCo"),
				manual(other, "Other", null), rule(other, "RuleOther")));
		assertEquals(2, byKey.size());
		assertEquals("RuleCo", byKey.get(KEY).getRecordData().supplier());
		assertEquals("Other", byKey.get(other).getRecordData().supplier());
	}
}
