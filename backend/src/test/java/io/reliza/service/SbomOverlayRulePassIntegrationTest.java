/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.VendoredIdentifier;
import io.reliza.model.ComponentClassification;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayAudit;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.repositories.SbomComponentSupportRepository;

/**
 * FDAW-20 rows 6 and 7 (REQ-4): the rule pass writes only RULE rows, each branch of 3.5 item 4 audited once,
 * from the winning ACTIVE rule; the MANUAL row of every key is never touched; revisions never repeat. Row 7's C2b
 * cell (FDAW-59, REQ-9): the CLASSIFICATION winner rides the same RULE row beside the SUPPLIER winner.
 */
class SbomOverlayRulePassIntegrationTest extends SbomOverlayRuleTestBase {

	@Autowired SbomComponentSupportRepository supportRowRepository;

	/** The MANUAL row's revision, record and audit count, compared before and after a case. */
	private record ManualState(int revision, Object record, long audits) {}

	private ManualState manualState(String key) {
		SbomComponentOverlay m = overlayOf(key);
		return new ManualState(m.getRevision(), m.getRecordData(), auditCount(key, OverlayProvenance.MANUAL));
	}

	/** A component row of the key with a MANUAL row holding supplier {@code Manual}. */
	private String withManual(String key) {
		var sc = components(org, null, List.of(key), false).get(0);
		overlayService.setComponentOverlay(sc.getUuid(), supplier("Manual"), null, random());
		return key;
	}

	private SbomOverlayRule disable(SbomOverlayRule r) {
		SbomOverlayRule s = reloaded(r);
		return ruleService.setStatus(s.getUuid(), s.getVersion(), OverlayRuleStatus.DISABLED, random());
	}

	private SbomOverlayRule editSupplier(SbomOverlayRule r, String supplier) {
		SbomOverlayRule s = reloaded(r);
		return ruleService.update(s.getUuid(), s.getVersion(), s.getName(), OverlayRuleField.SUPPLIER, s.getPriority(),
				s.getMatcher(), new OverlayRuleValue(supplier), random());
	}

	@Test
	void noWinnerAndNoRowWritesNothing() {
		String key = withManual(key("npm"));
		ManualState before = manualState(key);
		supplierRule("pypi-only", 0, typeMatcher("pypi"), "RuleCo");
		assertEquals(0, ruleService.applyToKeys(org.getUuid(), List.of(key)), "no row written or removed");
		assertNull(ruleRowOf(key));
		assertEquals(0, auditCount(key, OverlayProvenance.RULE));
		assertEquals(before, manualState(key));
	}

	@Test
	void aMatchingRuleCreatesTheRowAndASecondPassWritesNothing() {
		String key = withManual(key("npm"));
		ManualState before = manualState(key);
		SbomOverlayRule r = supplierRule("npm-co", 0, typeMatcher("npm"), "RuleCo");
		assertEquals(1, ruleService.applyToKeys(org.getUuid(), List.of(key)), "one row written");
		SbomComponentOverlay row = ruleRowOf(key);
		assertNotNull(row);
		assertEquals(OverlayProvenance.RULE, row.getProvenance());
		assertEquals(OverlayKind.COMPONENT, row.getKind());
		assertEquals("RuleCo", row.getRecordData().supplier());
		assertEquals(List.of(new OverlayRuleRef(OverlayRuleField.SUPPLIER, r.getUuid(), 1, "npm-co")),
				row.getRecordData().rules());
		assertEquals(List.of(r.getUuid()), row.getRecordData().ruleUuids());
		assertNull(row.getRecordData().assertedBy());
		assertEquals(1, auditCount(key, OverlayProvenance.RULE));
		SbomComponentOverlayAudit audit = lastAudit(key);
		assertEquals(OverlayProvenance.RULE, audit.getProvenance());
		assertEquals("rule pass: SUPPLIER npm-co v1", audit.getReason());
		assertEquals(row.getRevision(), audit.getRevision());
		assertEquals(before, manualState(key));

		assertEquals(0, ruleService.applyToKeys(org.getUuid(), List.of(key)), "an equal row is left alone");
		assertEquals(row.getRevision(), ruleRowOf(key).getRevision());
		assertEquals(1, auditCount(key, OverlayProvenance.RULE));
		assertEquals(before, manualState(key));
	}

	@Test
	void anEditedRuleRewritesTheRowOnce() {
		String key = withManual(key("npm"));
		ManualState before = manualState(key);
		SbomOverlayRule r = supplierRule("npm-edit", 0, typeMatcher("npm"), "RuleCo");
		pass(key);
		int revision = ruleRowOf(key).getRevision();
		editSupplier(r, "RuleCo2");
		pass(key);
		SbomComponentOverlay row = ruleRowOf(key);
		assertEquals(revision + 1, row.getRevision());
		assertEquals("RuleCo2", row.getRecordData().supplier());
		assertEquals(2, row.getRecordData().rules().get(0).version());
		assertEquals(2, auditCount(key, OverlayProvenance.RULE));
		assertEquals("rule pass: SUPPLIER npm-edit v2", lastAudit(key).getReason());
		assertEquals(before, manualState(key));
	}

	@Test
	void aDisabledRuleRemovesItsRowWithOneAuditRow() {
		String key = withManual(key("npm"));
		ManualState before = manualState(key);
		SbomOverlayRule r = supplierRule("npm-off", 0, typeMatcher("npm"), "RuleCo");
		pass(key);
		SbomComponentOverlay row = ruleRowOf(key);
		disable(r);
		pass(key);
		assertNull(ruleRowOf(key));
		SbomComponentOverlayAudit removal = lastAudit(key);
		assertTrue(removal.isRemoved());
		assertEquals(row.getRevision() + 1, removal.getRevision());
		assertEquals(OverlayProvenance.RULE, removal.getProvenance());
		assertEquals("rule pass: no active rule applies", removal.getReason());
		assertEquals("RuleCo", removal.getRecordData().supplier());
		assertEquals(2, auditCount(key, OverlayProvenance.RULE));
		assertEquals(before, manualState(key));
	}

	// ---- row 7, C2b: the CLASSIFICATION winner ---------------------------------------------------

	private SbomOverlayRule classificationRule(String name, int priority, ComponentClassification c) {
		return ruleService.create(org.getUuid(), name, OverlayRuleField.CLASSIFICATION, priority, typeMatcher("npm"),
				OverlayRuleValue.classification(c), random());
	}

	@Test
	void theSupplierAndClassificationWinnersShareOneRuleRowAndLeaveItFieldByField() {
		String key = withManual(key("npm"));
		ManualState before = manualState(key);
		SbomOverlayRule a = supplierRule("a", 0, typeMatcher("npm"), "RuleCo");
		SbomOverlayRule b = classificationRule("b", 0, ComponentClassification.DEV);
		assertEquals(1, ruleService.applyToKeys(org.getUuid(), List.of(key)), "one row written");
		SbomComponentOverlay row = ruleRowOf(key);
		assertEquals("RuleCo", row.getRecordData().supplier());
		assertEquals(ComponentClassification.DEV, row.getRecordData().classification());
		assertEquals(List.of(new OverlayRuleRef(OverlayRuleField.SUPPLIER, a.getUuid(), 1, "a"),
				new OverlayRuleRef(OverlayRuleField.CLASSIFICATION, b.getUuid(), 1, "b")), row.getRecordData().rules());
		assertEquals(List.of(a.getUuid(), b.getUuid()), row.getRecordData().ruleUuids());
		assertEquals(1, auditCount(key, OverlayProvenance.RULE));
		assertEquals("rule pass: SUPPLIER a v1, CLASSIFICATION b v1", lastAudit(key).getReason());
		assertEquals(before, manualState(key));

		drainUntilApplied(disable(b));
		row = ruleRowOf(key);
		assertEquals("RuleCo", row.getRecordData().supplier());
		assertNull(row.getRecordData().classification());
		assertEquals(List.of(new OverlayRuleRef(OverlayRuleField.SUPPLIER, a.getUuid(), 1, "a")),
				row.getRecordData().rules());
		assertEquals(2, auditCount(key, OverlayProvenance.RULE));
		assertEquals(before, manualState(key));

		drainUntilApplied(disable(a));
		assertNull(ruleRowOf(key));
		assertTrue(lastAudit(key).isRemoved());
		assertEquals("rule pass: no active rule applies", lastAudit(key).getReason());
		assertEquals(3, auditCount(key, OverlayProvenance.RULE));
		assertEquals(before, manualState(key));
	}

	@Test
	void twoClassificationRulesOnOneKeyAreDecidedByTheWinnerOrder() {
		String key = withManual(key("npm"));
		ManualState before = manualState(key);
		classificationRule("dev-low", 5, ComponentClassification.DEV);
		SbomOverlayRule high = classificationRule("runtime-high", 10, ComponentClassification.RUNTIME);
		pass(key);
		SbomComponentOverlay row = ruleRowOf(key);
		assertNull(row.getRecordData().supplier());
		assertEquals(ComponentClassification.RUNTIME, row.getRecordData().classification());
		assertEquals(List.of(new OverlayRuleRef(OverlayRuleField.CLASSIFICATION, high.getUuid(), 1, "runtime-high")),
				row.getRecordData().rules());
		assertEquals("rule pass: CLASSIFICATION runtime-high v1", lastAudit(key).getReason());
		assertEquals(before, manualState(key));
	}

	@Test
	void aRootAKeyWithNoComponentAndAVendoredKeyGetNoRuleRow() throws Exception {
		String root = key("npm");
		components(org, null, List.of(root), true);
		String absent = key("npm");
		ReleaseData rd = releaseOfOrg();
		String name = "libvendored-" + random();
		String vendored = VendoredIdentifier.mint(org.getUuid(), name, "1");
		overlayService.describeVendored(rd, name, "1", new SbomComponentOverlayPatch(null, null, "d", null), null, random());
		overlayService.saveVendoredSupport(rd, name, "1", new SupportAttestationRequest(LevelOfSupport.ACTIVELY_MAINTAINED,
				null, null, null, null, null, null, null, null, Set.of(), null), random());
		assertEquals(Set.of(vendored), Set.copyOf(ruleService.matchingKeys(org.getUuid(), typeMatcher("generic"))),
				"the vendored key's component row matches the TYPE generic rule");
		supplierRule("npm-all", 0, typeMatcher("npm"), "RuleCo");
		supplierRule("generic-all", 0, typeMatcher("generic"), "RuleCo");
		pass(root, absent, vendored);
		assertNull(ruleRowOf(root));
		assertNull(ruleRowOf(absent));
		assertNull(ruleRowOf(vendored));
		assertEquals(OverlayKind.VENDORED, overlayOf(vendored).getKind());
	}

	/** FDAW-151 T-8: a key of the minted form with a random name, as an uploaded export of any ReARM org carries. */
	private static String vendoredFormKey(String prefix) {
		return "pkg:generic/vendored/" + prefix + "-" + random().toString().substring(0, 12) + "@1";
	}

	private static String nameOf(String vendoredFormKey) {
		return vendoredFormKey.substring("pkg:generic/vendored/".length(), vendoredFormKey.length() - "@1".length());
	}

	/** The ACTIVE SUPPLIER and SUPPORT rules on {@code generic} of T-8. */
	private void genericRules() {
		supplierRule("generic-supplier", 0, typeMatcher("generic"), "RuleCo");
		ruleService.create(org.getUuid(), "generic-support", OverlayRuleField.SUPPORT, 0, typeMatcher("generic"),
				OverlayRuleValue.support(LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null), random());
	}

	private SbomComponentSupport supportRowOf(UUID component) {
		return supportRowRepository.findBySbomComponentUuid(component).orElse(null);
	}

	private boolean ruleOwnedSupport(UUID component) {
		SbomComponentSupport row = supportRowOf(component);
		return null != row && null != row.getSupportData().rule();
	}

	private long references(UUID component) {
		return count("artifact_sbom_components", "sbom_component_uuid = ?", component);
	}

	/**
	 * FDAW-151 T-8 (i), (iii) and (vi): an uploaded {@code pkg:generic/vendored/...} node the organization never
	 * described is an ordinary key for the rules; describing it makes it minted at the verb ((a) alone, the row is
	 * referenced), and removing the description returns it to the rules at the verb, although the audit keeps a
	 * {@code VENDORED} row.
	 */
	@Test
	void anUploadedNodeOfTheMintedFormIsRuledUntilDescribedAndAgainOnceTheDescriptionIsRemoved() throws Exception {
		genericRules();
		String uploaded = vendoredFormKey("upx");
		UUID up = components(org, null, List.of(uploaded), false).get(0).getUuid();
		assertEquals(1, references(up));
		pass(uploaded);
		assertEquals("RuleCo", ruleRowOf(uploaded).getRecordData().supplier(), "(i): the rules reach it");
		assertTrue(ruleOwnedSupport(up), "(i): a rule-owned support row");
		assertEquals(Set.of(), overlayService.mintedKeysOf(org.getUuid(), List.of(uploaded)));

		String described = vendoredFormKey("upd");
		UUID desc = components(org, null, List.of(described), false).get(0).getUuid();
		pass(described);
		assertNotNull(ruleRowOf(described));
		assertEquals(1, references(desc), "(iii): referenced, so (b) is false");
		ReleaseData rd = releaseOfOrg();
		overlayService.describeVendored(rd, nameOf(described), "1", new SbomComponentOverlayPatch(null, null, "d", null),
				null, random());
		assertEquals(described, VendoredIdentifier.mint(org.getUuid(), nameOf(described), "1"));
		assertNull(ruleRowOf(described), "(iii): the verb's after-commit pass removed the RULE row");
		assertEquals(Set.of(described), overlayService.mintedKeysOf(org.getUuid(), List.of(described)));

		overlayService.removeVendoredDescription(rd, nameOf(described), "1", "not ours", random());
		assertTrue(auditOf(described).stream().anyMatch(a -> OverlayKind.VENDORED == a.getKind()),
				"(vi): the audit keeps the description's rows");
		assertEquals(Set.of(), overlayService.mintedKeysOf(org.getUuid(), List.of(described)));
		assertEquals("RuleCo", ruleRowOf(described).getRecordData().supplier(), "(vi): the rules reach it again");
		assertTrue(ruleOwnedSupport(desc), "(vi): a rule-owned support row");
	}

	/**
	 * FDAW-151 T-8 (iv) and (v): a born row whose description is removed and which then gets a supplier (live row
	 * MANUAL COMPONENT) stays minted by (b) alone; another organization's rows make nothing minted here, and a key
	 * without the form is dropped before any read.
	 */
	@Test
	void aBornRowStaysMintedWithoutItsDescriptionAndOnlyTheOrganizationsRowsCount() throws Exception {
		genericRules();
		ReleaseData rd = releaseOfOrg();
		String name = "libborn-" + random();
		String born = VendoredIdentifier.mint(org.getUuid(), name, "1");
		overlayService.describeVendored(rd, name, "1", new SbomComponentOverlayPatch(null, null, "d", null), null, random());
		UUID row = overlayService.saveVendoredSupport(rd, name, "1", new SupportAttestationRequest(
				LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null, null, Set.of(), null), random());
		overlayService.removeVendoredDescription(rd, name, "1", "wrong", random());
		overlayService.setComponentOverlay(row, supplier("Manual"), null, random());
		assertEquals(OverlayKind.COMPONENT, overlayOf(born).getKind(), "(iv): no live VENDORED row, so (a) is false");
		assertEquals(0, references(row));
		pass(born);
		assertNull(ruleRowOf(born));
		assertFalse(ruleOwnedSupport(row));
		assertEquals(Set.of(born), overlayService.mintedKeysOf(org.getUuid(), List.of(born)));

		String uploaded = vendoredFormKey("upx");
		components(org, null, List.of(uploaded), false);
		UUID other = testInitializer.obtainOrganization().getUuid();
		assertEquals(Set.of(), overlayService.mintedKeysOf(other, List.of(uploaded, born)), "(v): another org");
		// every collaborator null: a read would throw
		assertEquals(Set.of(), new SbomComponentOverlayService().mintedKeysOf(org.getUuid(), List.of("pkg:npm/x@1")));
	}

	@Test
	void aReCreatedRuleRowStartsAboveEveryRevisionTheKeyHeld() {
		String key = withManual(key("npm"));
		var sc = sbomComponentRepository.findByOrgAndCanonicalPurl(org.getUuid(), key).orElseThrow();
		overlayService.setComponentOverlay(sc.getUuid(), licence("MIT"), null, random());
		overlayService.setComponentOverlay(sc.getUuid(), supplier("Manual2"), null, random());
		assertEquals(3, overlayOf(key).getRevision());
		SbomOverlayRule r = supplierRule("npm-again", 0, typeMatcher("npm"), "RuleCo");
		pass(key);
		assertEquals(4, ruleRowOf(key).getRevision());
		editSupplier(r, "RuleCo2");
		pass(key);
		assertEquals(5, ruleRowOf(key).getRevision());
		disable(r);
		pass(key);
		assertEquals(6, lastAudit(key).getRevision());
		SbomOverlayRule off = reloaded(r);
		ruleService.setStatus(off.getUuid(), off.getVersion(), OverlayRuleStatus.ACTIVE, random());
		pass(key);
		assertEquals(7, ruleRowOf(key).getRevision());
		assertEquals(3, overlayOf(key).getRevision());
	}

	// ---- row 7: the winner order -------------------------------------------------------------

	private String winnerOf(String key) {
		pass(key);
		return ruleRowOf(key).getRecordData().rules().get(0).name();
	}

	@Test
	void priorityComesFirst() {
		String key = "pkg:pypi/pytest@7.4.0";
		components(org, null, List.of(key), false);
		supplierRule("name-low", 0, nameMatcher("pypi", null, "pytest"), "Low");
		supplierRule("type-high", 5, typeMatcher("pypi"), "High");
		assertEquals("type-high", winnerOf(key));
		assertEquals("High", ruleRowOf(key).getRecordData().supplier());
	}

	@Test
	void atEqualPriorityNameBeatsNamespace() {
		String key = "pkg:npm/%40acme/x@1";
		components(org, null, List.of(key), false);
		supplierRule("namespace", 0, namespaceMatcher("npm", "@acme"), "Namespace");
		supplierRule("name", 0, nameMatcher("npm", "@acme", "x"), "Name");
		assertEquals("name", winnerOf(key));
	}

	@Test
	void atEqualPriorityNamespaceBeatsType() {
		String key = "pkg:npm/%40acme/x@1";
		components(org, null, List.of(key), false);
		supplierRule("namespace", 0, namespaceMatcher("npm", "@acme"), "Namespace");
		supplierRule("type", 0, typeMatcher("npm"), "Type");
		assertEquals("namespace", winnerOf(key));
	}

	@Test
	void atEqualPriorityAndFormTheSmallerUuidWins() {
		String key = key("npm");
		components(org, null, List.of(key), false);
		UUID a = rid();
		UUID b = rid();
		UUID smaller = a.toString().compareTo(b.toString()) < 0 ? a : b;
		UUID larger = smaller == a ? b : a;
		for (UUID u : List.of(larger, smaller)) {
			SbomOverlayRule r = new SbomOverlayRule();
			r.setUuid(u);
			r.setOrg(org.getUuid());
			r.setName("fixed-" + u);
			r.setField(OverlayRuleField.SUPPLIER);
			r.setStatus(OverlayRuleStatus.ACTIVE);
			r.setMatcher(typeMatcher("npm"));
			r.setValueSpec(new OverlayRuleValue("S-" + u));
			r.setValueChangedDate(r.getCreatedDate());
			ruleRepository.save(r);
		}
		assertEquals("fixed-" + smaller, winnerOf(key));
	}

	@Test
	void aDisabledRuleOfHigherPriorityNeverWins() {
		String key = key("npm");
		components(org, null, List.of(key), false);
		SbomOverlayRule high = supplierRule("high", 9, typeMatcher("npm"), "High");
		supplierRule("low", 0, typeMatcher("npm"), "Low");
		disable(high);
		assertEquals("low", winnerOf(key));
		assertFalse(ruleRowOf(key).getRecordData().ruleUuids().contains(high.getUuid()));
	}
}
