/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.Utils;
import io.reliza.common.VendoredIdentifier;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleMatcher;
import io.reliza.model.OverlayRuleMatcherForm;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-20 row 11 (REQ-6), through the export seam ({@code applyExportMetadata}): manual outranks rule field
 * by field whatever order the two rows were written in, an uploaded value outranks a RULE row (a MANUAL row
 * outranks it since FDAW-277, {@code OverlayFactPrecedenceExportIntegrationTest}), and a RULE row never keys a
 * keyless node. A class of its own beside {@code SupportInjectionServiceIntegrationTest}, with its
 * {@code bareRow} and {@code exported} rig.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
class SupportInjectionRuleOverlayIntegrationTest {

	@Autowired private SbomComponentRepository sbomComponentRepository;
	@Autowired private TestInitializer testInitializer;
	@Autowired private PlatformTransactionManager transactionManager;
	@Autowired private ReleaseService releaseService;
	@Autowired private SbomComponentOverlayService overlayService;
	@Autowired private SbomOverlayRuleService ruleService;

	private SbomComponent bareRow(UUID org, String canonicalPurl) {
		SbomComponent sc = new SbomComponent();
		sc.setOrg(org);
		sc.setCanonicalPurl(canonicalPurl);
		Map<String, Object> rd = new HashMap<>();
		rd.put("name", canonicalPurl);
		sc.setRecordData(rd);
		return new TransactionTemplate(transactionManager).execute(status -> sbomComponentRepository.save(sc));
	}

	private JsonNode exported(UUID org, JsonNode bom) {
		return releaseService.applyExportMetadata(bom, org, UUID.randomUUID(), ExportMetadataOptions.callerSilent(), null);
	}

	private SbomOverlayRule npmRule(UUID org) {
		return ruleService.create(org, "npm-" + UUID.randomUUID(), OverlayRuleField.SUPPLIER, 0,
				OverlayRuleMatcher.validated(OverlayRuleMatcherForm.TYPE, "npm", null, null), new OverlayRuleValue("RuleCo"),
				UUID.randomUUID());
	}

	private void manual(SbomComponent row, SbomComponentOverlayPatch patch) {
		overlayService.setComponentOverlay(row.getUuid(), patch, null, UUID.randomUUID());
	}

	private static String supplierOf(JsonNode node) {
		JsonNode s = node.get("supplier");
		return null == s ? null : s.get("name").asText();
	}

	@Test
	void eachKeyResolvesItsTwoRowsByProvenanceWhateverOrderTheyWereWrittenIn() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String salt = UUID.randomUUID().toString().substring(0, 8);
		String ruleOnly = "pkg:npm/rule-only-" + salt + "@1";
		String manualFirst = "pkg:npm/manual-first-" + salt + "@1";
		String ruleFirst = "pkg:npm/rule-first-" + salt + "@1";
		String split = "pkg:npm/split-" + salt + "@1";
		String uploaded = "pkg:npm/uploaded-" + salt + "@1";
		SbomComponent manualFirstRow = bareRow(org, manualFirst);
		SbomComponent ruleFirstRow = bareRow(org, ruleFirst);
		SbomComponent splitRow = bareRow(org, split);
		bareRow(org, ruleOnly);
		bareRow(org, uploaded);
		List<String> keys = List.of(ruleOnly, manualFirst, ruleFirst, split, uploaded);

		manual(manualFirstRow, new SbomComponentOverlayPatch("Manual", null, null, null));
		npmRule(org);
		ruleService.applyToKeys(org, keys);
		manual(ruleFirstRow, new SbomComponentOverlayPatch("Manual", null, null, null));
		manual(splitRow, new SbomComponentOverlayPatch(null, "MIT", null, null));

		JsonNode served = exported(org, Utils.OM.readTree("""
			{"bomFormat":"CycloneDX","specVersion":"1.6","components":[
			  {"type":"library","name":"a","version":"1","purl":"%s"},
			  {"type":"library","name":"b","version":"1","purl":"%s"},
			  {"type":"library","name":"c","version":"1","purl":"%s"},
			  {"type":"library","name":"d","version":"1","purl":"%s"},
			  {"type":"library","name":"e","version":"1","purl":"%s","supplier":{"name":"Uploaded"}}
			]}""".formatted(ruleOnly, manualFirst, ruleFirst, split, uploaded)));
		JsonNode c = served.get("components");
		assertEquals("RuleCo", supplierOf(c.get(0)), served.toString());
		assertEquals("Manual", supplierOf(c.get(1)), served.toString());
		assertEquals("Manual", supplierOf(c.get(2)), "a first-row-wins lookup keeps the older RULE row here");
		assertEquals("RuleCo", supplierOf(c.get(3)), served.toString());
		assertEquals("MIT", c.get(3).get("licenses").get(0).get("license").get("id").asText(), served.toString());
		assertEquals("Uploaded", supplierOf(c.get(4)), "an uploaded value outranks a RULE row");
	}

	/**
	 * FDAW-20 3.6: {@code overlaysFor} (the FDA collector's and the overlay fetcher's read) answers MANUAL rows only;
	 * {@code effectiveOverlaysFor} resolves both, manual outranking rule.
	 */
	@Test
	void overlaysForAnswersTheManualRowAndEffectiveOverlaysForResolvesBoth() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String salt = UUID.randomUUID().toString().substring(0, 8);
		String ruleOnly = "pkg:npm/for-rule-only-" + salt + "@1";
		String manualFirst = "pkg:npm/for-manual-first-" + salt + "@1";
		String ruleFirst = "pkg:npm/for-rule-first-" + salt + "@1";
		SbomComponent manualFirstRow = bareRow(org, manualFirst);
		SbomComponent ruleFirstRow = bareRow(org, ruleFirst);
		bareRow(org, ruleOnly);
		List<String> keys = List.of(ruleOnly, manualFirst, ruleFirst);
		manual(manualFirstRow, new SbomComponentOverlayPatch("Manual", null, null, null));
		npmRule(org);
		ruleService.applyToKeys(org, keys);
		manual(ruleFirstRow, new SbomComponentOverlayPatch("Manual", null, null, null));

		Map<String, SbomComponentOverlay> overlays = overlayService.overlaysFor(org, keys);
		assertEquals(Set.of(manualFirst, ruleFirst), overlays.keySet(), "a RULE row alone is no manual overlay");
		for (String key : List.of(manualFirst, ruleFirst)) {
			assertEquals(OverlayProvenance.MANUAL, overlays.get(key).getProvenance(), key);
			assertEquals("Manual", overlays.get(key).getRecordData().supplier(), key);
		}
		Map<String, SbomComponentOverlay> effective = overlayService.effectiveOverlaysFor(org, keys);
		assertEquals(Set.of(ruleOnly, manualFirst, ruleFirst), effective.keySet());
		assertEquals("RuleCo", effective.get(ruleOnly).getRecordData().supplier());
		assertEquals(OverlayProvenance.RULE, effective.get(ruleOnly).getProvenance());
		assertEquals("Manual", effective.get(manualFirst).getRecordData().supplier());
		assertEquals("Manual", effective.get(ruleFirst).getRecordData().supplier());
	}

	@Test
	void aRuleRowNeverKeysAKeylessNode() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String name = "libkeyless-" + UUID.randomUUID().toString().substring(0, 8);
		String minted = VendoredIdentifier.mint(org, name, "2.3");
		UUID rule = UUID.randomUUID();
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> overlayService.writeRuleRow(org, minted,
				new SbomComponentOverlayData("RuleCo", null, null, null, null, null, null, "2026-11-10T00:00:00Z", null,
						List.of(new OverlayRuleRef(OverlayRuleField.SUPPLIER, rule, 1, "r")), List.of(rule)),
				"rule pass: SUPPLIER r v1"));
		JsonNode served = exported(org, Utils.OM.readTree("""
			{"bomFormat":"CycloneDX","specVersion":"1.6","components":[{"type":"library","name":"%s","version":"2.3"}]}
			""".formatted(name)));
		JsonNode node = served.get("components").get(0);
		assertNull(node.get("purl"), served.toString());
		assertNull(node.get("supplier"), served.toString());
		assertFalse(served.toString().contains(minted), served.toString());
	}
}
