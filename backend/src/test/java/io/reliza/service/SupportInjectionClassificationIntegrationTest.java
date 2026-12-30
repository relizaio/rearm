/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.Utils;
import io.reliza.model.ComponentClassification;
import io.reliza.model.DevClassifiedMode;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OrganizationData;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleMatcher;
import io.reliza.model.OverlayRuleMatcherForm;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SupportData;
import io.reliza.model.SupportInjectionSetting;
import io.reliza.model.SupportMilestoneFact;
import io.reliza.model.SupportMilestoneType;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-20 row 18 (REQ-10), as FDAW-59 ARCHITECTURE r2 section 4 restates it: the classification drop through the
 * export seam ({@code releaseService.applyExportMetadata}) against a real Postgres, manual outranking rule, the count
 * surviving the internal-metadata strip, forged copies removed, and the consumer of the build. A class of its own beside
 * {@code SupportInjectionServiceIntegrationTest} (which would pass 500 lines); the failure cells are row 26's, in
 * {@code ReleaseServiceForgedSupportStripTest}. Uses a fresh per-test org.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class SupportInjectionClassificationIntegrationTest {

	private static final String PROPERTY = SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY;

	@Autowired private SbomComponentRepository sbomComponentRepository;
	@Autowired private SbomComponentSupportRepository sbomComponentSupportRepository;
	@Autowired private TestInitializer testInitializer;
	@Autowired private PlatformTransactionManager transactionManager;
	@Autowired private OrganizationService organizationService;
	@Autowired private ReleaseService releaseService;
	@Autowired private SbomComponentOverlayService overlayService;
	@Autowired private SbomOverlayRuleService ruleService;
	@Autowired private SupportInjectionService supportInjectionService;

	/** Rows of the org for the doc's three nodes, each with a support row (so the orphan sweep keeps them). */
	private record World(UUID org, String salt, SbomComponent dev, SbomComponent kept, SbomComponent other) {}

	private SbomComponent supported(UUID org, String canonicalPurl, String name) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			SbomComponent sc = new SbomComponent();
			sc.setOrg(org);
			sc.setCanonicalPurl(canonicalPurl);
			Map<String, Object> rd = new HashMap<>();
			rd.put("name", name);
			rd.put("version", "1.0.0");
			sc.setRecordData(rd);
			sc = sbomComponentRepository.save(sc);
			String assessedAt = ZonedDateTime.now().toInstant().toString();
			SbomComponentSupport row = new SbomComponentSupport();
			row.setSbomComponentUuid(sc.getUuid());
			row.setOrg(org);
			row.setCanonicalPurl(canonicalPurl);
			row.setSupportData(new SupportData(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED, null,
					SupportSource.MANUAL, assessedAt, null, null, Map.of(SupportMilestoneType.END_OF_SUPPORT,
							new SupportMilestoneFact(LocalDate.of(2030, 1, 1).toString(), SupportSource.MANUAL, assessedAt,
									null, null))));
			sbomComponentSupportRepository.save(row);
			return sc;
		});
	}

	private World world() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		OrganizationData.Settings s = new OrganizationData.Settings();
		s.setSupportInjection(SupportInjectionSetting.ENABLED);
		organizationService.updateSettings(org, s, WhoUpdated.getTestWhoUpdated());
		String salt = UUID.randomUUID().toString().substring(0, 8);
		return new World(org, salt, supported(org, purl("jest", salt), "jest" + salt),
				supported(org, purl("react", salt), "react" + salt), supported(org, purl("lodash", salt), "lodash" + salt));
	}

	private static String purl(String name, String salt) {
		return "pkg:npm/" + name + salt + "@1.0.0";
	}

	private static JsonNode doc(World w) {
		return Utils.OM.readTree("""
			{"bomFormat":"CycloneDX","specVersion":"1.6","metadata":{"component":{"name":"device","type":"application"}},
			 "components":[
			  {"type":"library","name":"jest","purl":"%s","bom-ref":"%s",
			   "components":[{"type":"library","name":"jest-inner","purl":"pkg:npm/jest-inner%s@1.0.0"}]},
			  {"type":"library","name":"react","purl":"%s","bom-ref":"%s"},
			  {"type":"library","name":"lodash","purl":"%s","bom-ref":"%s"}
			 ],
			 "dependencies":[{"ref":"%s","dependsOn":["%s","%s"]}]}"""
				.formatted(w.dev().getCanonicalPurl(), w.dev().getCanonicalPurl(), w.salt(),
						w.kept().getCanonicalPurl(), w.kept().getCanonicalPurl(),
						w.other().getCanonicalPurl(), w.other().getCanonicalPurl(),
						w.kept().getCanonicalPurl(), w.dev().getCanonicalPurl(), w.other().getCanonicalPurl()));
	}

	private JsonNode exported(UUID org, JsonNode bom) {
		return releaseService.applyExportMetadata(bom, org, UUID.randomUUID(), ExportMetadataOptions.callerSilent(), null);
	}

	private static List<String> purls(JsonNode bom) {
		List<String> out = new ArrayList<>();
		bom.get("components").forEach(c -> out.add(c.get("purl").asText()));
		return out;
	}

	private static String count(JsonNode bom) {
		for (JsonNode p : bom.path("metadata").path("properties")) {
			if (PROPERTY.equals(p.path("name").asText())) return p.path("value").asText();
		}
		return null;
	}

	private void ruleDev(UUID org, String name) {
		ruleService.create(org, "dev-" + name, OverlayRuleField.CLASSIFICATION, 0,
				OverlayRuleMatcher.validated(OverlayRuleMatcherForm.NAME, "npm", null, name),
				OverlayRuleValue.classification(ComponentClassification.DEV), UUID.randomUUID());
	}

	private void pass(World w) {
		ruleService.applyToKeys(w.org(), List.of(w.dev().getCanonicalPurl(), w.kept().getCanonicalPurl(),
				w.other().getCanonicalPurl()));
	}

	private void manual(SbomComponent sc, String supplier, String classification) {
		overlayService.setComponentOverlay(sc.getUuid(), new SbomComponentOverlayPatch(supplier, null, null, null,
				classification), null, UUID.randomUUID());
	}

	// ---- FDAW-280 4.1 S3: the include option through the seam, and classifyOnly for CSV and EXCEL ----

	private static final String INCLUDED = SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY;

	private static String metadataValue(JsonNode bom, String name) {
		for (JsonNode p : bom.path("metadata").path("properties")) {
			if (name.equals(p.path("name").asText())) return p.path("value").asText();
		}
		return null;
	}

	/** A rule DEV on the jest node, whose RULE row also carries a supplier (a RULE supplier fills an empty one). */
	private World ruleDevWithSupplier() throws Exception {
		World w = world();
		ruleDev(w.org(), "jest" + w.salt());
		ruleService.create(w.org(), "supplier-jest" + w.salt(), OverlayRuleField.SUPPLIER, 0,
				OverlayRuleMatcher.validated(OverlayRuleMatcherForm.NAME, "npm", null, "jest" + w.salt()),
				new OverlayRuleValue("RuleCo"), UUID.randomUUID());
		pass(w);
		return w;
	}

	@Test
	void includeKeepsTheRuleDevNodeFillsItsSupplierAndCountsItWithItsChildren() throws Exception {
		World w = ruleDevWithSupplier();
		AtomicReference<List<String>> keys = new AtomicReference<>();

		JsonNode served = releaseService.applyExportMetadata(doc(w), w.org(), UUID.randomUUID(),
				ExportMetadataOptions.fromCallerInput(null, null, true), null, keys::set);

		assertEquals(List.of(w.dev().getCanonicalPurl(), w.kept().getCanonicalPurl(), w.other().getCanonicalPurl()),
				purls(served));
		assertEquals("RuleCo", served.get("components").get(0).get("supplier").get("name").asText(), served.toString());
		assertEquals("2", metadataValue(served, INCLUDED));
		assertNull(count(served));
		assertEquals(List.of(), keys.get());
		assertEquals(List.of(w.dev().getCanonicalPurl(), w.other().getCanonicalPurl()),
				texts(served.get("dependencies").get(0).get("dependsOn")));
	}

	@Test
	void falseAndOmittedLeaveTheRuleDevNodeOutExactlyAsBefore() throws Exception {
		for (ExportMetadataOptions options : List.of(ExportMetadataOptions.fromCallerInput(null, null, false),
				ExportMetadataOptions.fromCallerInput(null, null, null), ExportMetadataOptions.callerSilent())) {
			World w = ruleDevWithSupplier();
			AtomicReference<List<String>> keys = new AtomicReference<>();

			JsonNode served = releaseService.applyExportMetadata(doc(w), w.org(), UUID.randomUUID(), options, null,
					keys::set);

			assertEquals(List.of(w.kept().getCanonicalPurl(), w.other().getCanonicalPurl()), purls(served));
			assertEquals("2", count(served));
			assertNull(metadataValue(served, INCLUDED));
			assertEquals(List.of(w.dev().getCanonicalPurl()), keys.get());
		}
	}

	@Test
	void classifyOnlyLeaveOutRemovesAndCountsButFillsNoKeptNode() throws Exception {
		World w = world();
		manual(w.dev(), null, "DEV");
		ruleService.create(w.org(), "supplier-react" + w.salt(), OverlayRuleField.SUPPLIER, 0,
				OverlayRuleMatcher.validated(OverlayRuleMatcherForm.NAME, "npm", null, "react" + w.salt()),
				new OverlayRuleValue("ReactCo"), UUID.randomUUID());
		pass(w);
		JsonNode bom = doc(w);

		OverlayClassificationExclusion.DevClassified d = supportInjectionService.classifyOnly(bom, w.org(),
				DevClassifiedMode.LEAVE_OUT);

		assertEquals(new OverlayClassificationExclusion.DevClassified(DevClassifiedMode.LEAVE_OUT, 2), d);
		assertEquals(List.of(w.kept().getCanonicalPurl(), w.other().getCanonicalPurl()), purls(bom));
		assertEquals("2", count(bom));
		assertFalse(bom.toString().contains("ReactCo"), bom.toString());
	}

	@Test
	void classifyOnlyIncludeCountsAndFillsNothing() throws Exception {
		World w = ruleDevWithSupplier();
		JsonNode bom = doc(w);

		OverlayClassificationExclusion.DevClassified d = supportInjectionService.classifyOnly(bom, w.org(),
				DevClassifiedMode.INCLUDE);

		assertEquals(new OverlayClassificationExclusion.DevClassified(DevClassifiedMode.INCLUDE, 2), d);
		assertEquals(3, bom.get("components").size());
		assertEquals("2", metadataValue(bom, INCLUDED));
		assertNull(count(bom));
		assertFalse(bom.toString().contains("RuleCo"), bom.toString());
	}

	@Test
	void classifyOnlyWithoutADevRowAnswersZeroAndWritesNoProperty() throws Exception {
		for (DevClassifiedMode mode : DevClassifiedMode.values()) {
			World w = world();
			manual(w.dev(), "Manual", "RUNTIME");
			JsonNode bom = doc(w);
			JsonNode before = bom.deepCopy();

			assertEquals(new OverlayClassificationExclusion.DevClassified(mode, 0),
					supportInjectionService.classifyOnly(bom, w.org(), mode));
			assertEquals(before, bom, mode.name());
		}
	}

	// ---- FDAW-315 row 19: classifyAndFill, the table step of CSV and EXCEL, classifies AND fills ----

	/** A world with a MANUAL DEV row on the jest node and a MANUAL expression licence on the kept node. */
	private World devAndKeptLicence() throws Exception {
		World w = world();
		manual(w.dev(), null, "DEV");
		overlayService.setComponentOverlay(w.kept().getUuid(),
				new SbomComponentOverlayPatch(null, "MIT OR CC0-1.0", null, null, null), null, UUID.randomUUID());
		return w;
	}

	private static JsonNode nodeByPurl(JsonNode bom, String purl) {
		for (JsonNode c : bom.get("components")) {
			if (purl.equals(c.path("purl").asText())) return c;
		}
		return null;
	}

	@Test
	void classifyAndFillLeaveOutRemovesCountsAndFillsTheKeptNode() throws Exception {
		World w = devAndKeptLicence();
		JsonNode bom = doc(w);

		OverlayClassificationExclusion.DevClassified d = supportInjectionService.classifyAndFill(bom, w.org(),
				DevClassifiedMode.LEAVE_OUT);

		assertEquals(new OverlayClassificationExclusion.DevClassified(DevClassifiedMode.LEAVE_OUT, 2), d);
		assertEquals(List.of(w.kept().getCanonicalPurl(), w.other().getCanonicalPurl()), purls(bom));
		assertEquals(Utils.OM.readTree("[{\"expression\":\"MIT OR CC0-1.0\"}]"),
				nodeByPurl(bom, w.kept().getCanonicalPurl()).get("licenses"), bom.toString());
	}

	@Test
	void classifyAndFillIncludeCountsKeepsEveryNodeAndFillsTheKeptNode() throws Exception {
		World w = devAndKeptLicence();
		JsonNode bom = doc(w);

		OverlayClassificationExclusion.DevClassified d = supportInjectionService.classifyAndFill(bom, w.org(),
				DevClassifiedMode.INCLUDE);

		assertEquals(new OverlayClassificationExclusion.DevClassified(DevClassifiedMode.INCLUDE, 2), d);
		assertEquals(3, bom.get("components").size());
		assertEquals(Utils.OM.readTree("[{\"expression\":\"MIT OR CC0-1.0\"}]"),
				nodeByPurl(bom, w.kept().getCanonicalPurl()).get("licenses"), bom.toString());
		assertEquals("2", metadataValue(bom, INCLUDED));
	}

	@Test
	void classifyAndFillFillsTheRuleSupplierUnlikeClassifyOnly() throws Exception {
		World w = ruleDevWithSupplier();
		JsonNode bom = doc(w);

		supportInjectionService.classifyAndFill(bom, w.org(), DevClassifiedMode.INCLUDE);

		assertEquals(Utils.OM.readTree("{\"name\":\"RuleCo\"}"),
				nodeByPurl(bom, w.dev().getCanonicalPurl()).get("supplier"), bom.toString());
	}

	@Test
	void aRuleDevWithNoManualRowRemovesTheNodeItsChildrenAndItsEdgesAndCountsThem() throws Exception {
		World w = world();
		ruleDev(w.org(), "jest" + w.salt());
		pass(w);
		JsonNode served = exported(w.org(), doc(w));
		assertEquals(List.of(w.kept().getCanonicalPurl(), w.other().getCanonicalPurl()), purls(served));
		assertEquals("2", count(served));
		assertEquals(List.of(w.other().getCanonicalPurl()), texts(served.get("dependencies").get(0).get("dependsOn")));
	}

	private static List<String> texts(JsonNode array) {
		List<String> out = new ArrayList<>();
		array.forEach(n -> out.add(n.asText()));
		return out;
	}

	@Test
	void aManualRuntimeOverARuleDevKeepsTheNodeInEitherOrder() throws Exception {
		World w = world();
		ruleDev(w.org(), "jest" + w.salt());
		pass(w);
		manual(w.dev(), null, "RUNTIME");
		JsonNode served = exported(w.org(), doc(w));
		assertEquals(3, served.get("components").size(), served.toString());
		assertNull(count(served));

		World v = world();
		manual(v.dev(), null, "RUNTIME");
		ruleDev(v.org(), "jest" + v.salt());
		pass(v);
		assertEquals(3, exported(v.org(), doc(v)).get("components").size());
	}

	@Test
	void aManualSupplierOnlyRowLetsARuleDevThroughAndTheOtherNodesKeepTheirOverlays() throws Exception {
		World w = world();
		manual(w.dev(), "Manual", null);
		manual(w.kept(), "Kept Inc", null);
		ruleDev(w.org(), "jest" + w.salt());
		pass(w);
		JsonNode served = exported(w.org(), doc(w));
		assertEquals(List.of(w.kept().getCanonicalPurl(), w.other().getCanonicalPurl()), purls(served));
		assertEquals("Kept Inc", served.get("components").get(0).get("supplier").get("name").asText());
		assertFalse(served.toString().contains("\"Manual\""), served.toString());
	}

	@Test
	void theCountSurvivesTheInternalMetadataStrip() throws Exception {
		World w = world();
		manual(w.dev(), null, "DEV");
		JsonNode served = releaseService.applyExportMetadata(doc(w), w.org(), UUID.randomUUID(),
				ExportMetadataOptions.fromCallerInput(null, false), null);
		assertEquals(2, served.get("components").size());
		assertEquals("2", count(served));
	}

	@Test
	void aForgedCountOnAComponentIsRemovedOnANormalPass() throws Exception {
		World w = world();
		JsonNode bom = doc(w);
		((ObjectNode) bom.get("components").get(1)).putArray("properties").addObject()
				.put("name", PROPERTY).put("value", "42");
		JsonNode served = exported(w.org(), bom);
		assertFalse(served.toString().contains(PROPERTY), served.toString());
		assertEquals(3, served.get("components").size());
	}

	@Test
	void theConsumerReceivesTheRowKeysOfTheRemovedNodesAndNothingElse() throws Exception {
		World w = world();
		manual(w.dev(), null, "DEV");
		AtomicReference<List<String>> keys = new AtomicReference<>();
		releaseService.applyExportMetadata(doc(w), w.org(), UUID.randomUUID(), ExportMetadataOptions.callerSilent(), null,
				keys::set);
		assertEquals(List.of(w.dev().getCanonicalPurl()), keys.get());

		World none = world();
		AtomicReference<List<String>> empty = new AtomicReference<>();
		releaseService.applyExportMetadata(doc(none), none.org(), UUID.randomUUID(), ExportMetadataOptions.callerSilent(),
				null, empty::set);
		assertEquals(List.of(), empty.get());
	}
}
