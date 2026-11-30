/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.cyclonedx.Version;
import org.cyclonedx.exception.ParseException;
import org.cyclonedx.parsers.JsonParser;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

import io.reliza.common.Utils;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.SbomComponent;
import io.reliza.model.SupportData;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.service.SupportBomInjector.Attester;
import io.reliza.service.SupportBomInjector.ComponentSupportFacts;
import io.reliza.service.SupportBomInjector.DeclarationContext;

/**
 * FDAW-20 row 22 (REQ-15, 3.9 item 10): a level a support rule wrote says so in both layers, as
 * {@code reliza:support:source:levelOfSupport} = {@code RULE}, and a level of any other source emits nothing new;
 * an uploaded copy never survives. Pure, no Spring / DB; the rows are built with the source as
 * {@code SupportBomInjectorTest.manual} and {@code SupportBomInjectorDeclarationsTest.support} build theirs.
 */
class SupportBomInjectorRuleSourceTest {

	private static final LocalDate ASOF = LocalDate.of(2026, 6, 1);
	private static final String ASSESSED_AT = "2026-01-02T03:04:05Z";
	private static final UUID ATTESTER = UUID.fromString("11111111-2222-3333-4444-555555555555");
	private static final DeclarationContext CTX = new DeclarationContext("Example Devices Inc.",
			Map.of(ATTESTER, new Attester("Dana Rivera", "administrator")));
	private static final OverlayRuleRef REF = new OverlayRuleRef(OverlayRuleField.SUPPORT, UUID.randomUUID(), 1, "r");
	private static final String SOURCE = SupportBomInjector.PROP_LEVEL_SOURCE;

	/** A row of {@code source}; a RULE row names no asserter and carries its ref, any other names ATTESTER. */
	private static SupportData row(SupportSource source, LevelOfSupport level, SupportState state, String assessedAt) {
		boolean rule = SupportSource.RULE == source;
		return new SupportData(level, state, null, source, assessedAt, rule ? null : ATTESTER, null, Map.of(), null,
				null, rule ? REF : null);
	}

	private static JsonNode bom16() {
		return Utils.OM.readTree("""
			{"bomFormat":"CycloneDX","specVersion":"1.6","version":1,
			 "metadata":{"component":{"type":"application","name":"root",
			   "bom-ref":"pkg:oci/app@1.0.0","purl":"pkg:oci/app@1.0.0"}},
			 "components":[{"type":"library","name":"lib","purl":"pkg:maven/org.example/lib@1.2.3"}]}""");
	}

	private static JsonNode withProps(String propsJson) {
		return Utils.OM.readTree("""
			{"bomFormat":"CycloneDX","specVersion":"1.6","version":1,
			 "components":[{"type":"library","name":"lib","purl":"pkg:maven/org.example/lib@1.2.3",
			   "properties":%s}]}""".formatted(propsJson));
	}

	private static Map<String, ComponentSupportFacts> factsFor(JsonNode bom, SupportData support) {
		String key = SupportBomInjector.componentKey(bom.get("components").get(0));
		return Map.of(key, new ComponentSupportFacts(new SbomComponent(), support));
	}

	/** The values of every property named {@code name} on the first component. */
	private static List<String> values(JsonNode bom, String name) {
		List<String> out = new ArrayList<>();
		JsonNode props = bom.get("components").get(0).get("properties");
		if (null == props) return out;
		for (JsonNode p : props) {
			if (name.equals(p.get("name").asText())) out.add(p.get("value").asText());
		}
		return out;
	}

	private static List<String> propertyNames(JsonNode bom) {
		List<String> out = new ArrayList<>();
		JsonNode props = bom.get("components").get(0).get("properties");
		if (null != props) props.forEach(p -> out.add(p.get("name").asText()));
		return out;
	}

	private static List<JsonNode> evidence(JsonNode bom, String propertyName) {
		List<JsonNode> out = new ArrayList<>();
		JsonNode decl = bom.get(SupportBomInjector.NODE_DECLARATIONS);
		if (null == decl || null == decl.get("evidence")) return out;
		for (JsonNode e : decl.get("evidence")) {
			if (propertyName.equals(e.get("propertyName").asText())) out.add(e);
		}
		return out;
	}

	private static String content(JsonNode evidence) {
		return evidence.get("data").get(0).get("contents").get("attachment").get("content").asText();
	}

	private static List<String> schemaErrors(JsonNode bom) throws Exception {
		List<ParseException> errors =
				new JsonParser().validate(bom.toString().getBytes(StandardCharsets.UTF_8), Version.VERSION_16);
		List<String> out = new ArrayList<>();
		errors.forEach(e -> out.add(e.getMessage()));
		return out;
	}

	// Layer A

	@Test
	void aRuleLevelCarriesTheSourceBesideTheLevelAndItsDateOnce() {
		JsonNode bom = bom16();
		SupportBomInjector.inject(bom, factsFor(bom, row(SupportSource.RULE, LevelOfSupport.ACTIVELY_MAINTAINED,
				SupportState.ATTESTED, ASSESSED_AT)), ASOF);
		assertEquals(List.of("actively maintained"), values(bom, SupportBomInjector.PROP_LEVEL));
		assertEquals(List.of(ASSESSED_AT), values(bom, SupportBomInjector.PROP_ASSESSED_AT));
		assertEquals(List.of("RULE"), values(bom, SOURCE));
		List<String> names = propertyNames(bom);
		assertEquals(names.indexOf(SupportBomInjector.PROP_ASSESSED_AT) + 1, names.indexOf(SOURCE),
				"right after assessedAt");
	}

	@Test
	void aRuleRowAssessedWithNoLevelCarriesTheSourceBesideTheDate() {
		JsonNode bom = bom16();
		SupportBomInjector.inject(bom, factsFor(bom, row(SupportSource.RULE, null, SupportState.ATTESTED,
				ASSESSED_AT)), ASOF);
		assertEquals(List.of(), values(bom, SupportBomInjector.PROP_LEVEL));
		assertEquals(List.of(ASSESSED_AT), values(bom, SupportBomInjector.PROP_ASSESSED_AT));
		assertEquals(List.of("RULE"), values(bom, SOURCE));
	}

	@Test
	void aLevelOfAnyOtherSourceEmitsNoSource() {
		for (SupportSource source : List.of(SupportSource.MANUAL, SupportSource.SUPPLIER, SupportSource.ENRICHED)) {
			JsonNode bom = bom16();
			SupportBomInjector.inject(bom, factsFor(bom, row(source, LevelOfSupport.ACTIVELY_MAINTAINED,
					SupportState.ATTESTED, ASSESSED_AT)), ASOF);
			assertEquals(List.of("actively maintained"), values(bom, SupportBomInjector.PROP_LEVEL), source.name());
			assertEquals(List.of(), values(bom, SOURCE), source + " emits no level source");
		}
	}

	@Test
	void aWithdrawnRuleRowEmitsNothing() {
		JsonNode bom = bom16();
		SupportBomInjector.inject(bom, factsFor(bom, row(SupportSource.RULE, LevelOfSupport.ACTIVELY_MAINTAINED,
				SupportState.WITHDRAWN, ASSESSED_AT)), ASOF, null, CTX);
		assertTrue(propertyNames(bom).stream().noneMatch(n -> n.startsWith(SupportBomInjector.RELIZA_SUPPORT_PREFIX)),
				"no support property at all: " + bom);
		assertNull(bom.get(SupportBomInjector.NODE_DECLARATIONS));
	}

	@Test
	void aForgedSourceOnAnUnmatchedNodeIsStripped() {
		JsonNode bom = withProps("[{\"name\":\"reliza:support:source:levelOfSupport\",\"value\":\"RULE\"},"
				+ "{\"name\":\"keep:me\",\"value\":\"ok\"}]");
		SupportBomInjector.inject(bom, Map.of(), ASOF);
		assertEquals(List.of(), values(bom, SOURCE));
		assertEquals(List.of("ok"), values(bom, "keep:me"));
	}

	@Test
	void aForgedSourceOnAMatchedManualNodeIsStripped() {
		JsonNode bom = withProps("[{\"name\":\"reliza:support:source:levelOfSupport\",\"value\":\"RULE\"}]");
		SupportBomInjector.inject(bom, factsFor(bom, row(SupportSource.MANUAL, LevelOfSupport.ACTIVELY_MAINTAINED,
				SupportState.ATTESTED, ASSESSED_AT)), ASOF);
		assertEquals(List.of(), values(bom, SOURCE));
	}

	@Test
	void aForgedManualCopyOnAMatchedRuleNodeEndsAsExactlyOneRule() {
		JsonNode bom = withProps("[{\"name\":\"reliza:support:source:levelOfSupport\",\"value\":\"MANUAL\"}]");
		SupportBomInjector.inject(bom, factsFor(bom, row(SupportSource.RULE, LevelOfSupport.ACTIVELY_MAINTAINED,
				SupportState.ATTESTED, ASSESSED_AT)), ASOF);
		assertEquals(List.of("RULE"), values(bom, SOURCE));
	}

	// Layer B

	@Test
	void aRuleLevelGetsSourceEvidenceDatedAsTheLevelAndNoAuthor() throws Exception {
		JsonNode bom = bom16();
		SupportBomInjector.inject(bom, factsFor(bom, row(SupportSource.RULE, LevelOfSupport.ACTIVELY_MAINTAINED,
				SupportState.ATTESTED, ASSESSED_AT)), ASOF, null, CTX);
		List<JsonNode> level = evidence(bom, SupportBomInjector.PROP_LEVEL);
		List<JsonNode> source = evidence(bom, SOURCE);
		assertEquals(1, level.size());
		assertEquals(1, source.size());
		assertEquals("RULE", content(source.get(0)));
		assertNotNull(level.get(0).get("created"));
		assertEquals(level.get(0).get("created").asText(), source.get(0).get("created").asText());
		assertNull(level.get(0).get("author"), "a rule-written level names no person");
		assertNull(source.get(0).get("author"));
		String ref = source.get(0).get("bom-ref").asText();
		boolean listed = false;
		for (JsonNode claim : bom.get(SupportBomInjector.NODE_DECLARATIONS).get("claims")) {
			for (JsonNode r : claim.get("evidence")) listed |= ref.equals(r.asText());
		}
		assertTrue(listed, "the source evidence is listed in the claim's evidence");
		assertEquals(List.of(), schemaErrors(bom));
	}

	@Test
	void aManualLevelGetsNoSourceEvidence() {
		JsonNode bom = bom16();
		SupportBomInjector.inject(bom, factsFor(bom, row(SupportSource.MANUAL, LevelOfSupport.ACTIVELY_MAINTAINED,
				SupportState.ATTESTED, ASSESSED_AT)), ASOF, null, CTX);
		assertEquals(1, evidence(bom, SupportBomInjector.PROP_LEVEL).size());
		assertEquals(List.of(), evidence(bom, SOURCE));
	}

	@Test
	void anUnparseableAssessedAtEmitsNeitherTheLevelNorTheSourceEvidence() {
		JsonNode bom = bom16();
		SupportBomInjector.inject(bom, factsFor(bom, row(SupportSource.RULE, LevelOfSupport.ACTIVELY_MAINTAINED,
				SupportState.ATTESTED, "not-an-instant")), ASOF, null, CTX);
		assertEquals(List.of(), evidence(bom, SupportBomInjector.PROP_LEVEL));
		assertEquals(List.of(), evidence(bom, SOURCE));
	}

	@Test
	void bothLayersEmitTheSameValueForTheLevelSource() {
		JsonNode bom = bom16();
		SupportBomInjector.inject(bom, factsFor(bom, row(SupportSource.RULE, LevelOfSupport.ACTIVELY_MAINTAINED,
				SupportState.ATTESTED, ASSESSED_AT)), ASOF, null, CTX);
		List<String> layerA = values(bom, SOURCE);
		List<JsonNode> layerB = evidence(bom, SOURCE);
		assertEquals(1, layerA.size());
		assertEquals(1, layerB.size());
		assertEquals(layerA.get(0), content(layerB.get(0)));
		assertEquals("RULE", layerA.get(0));
		assertFalse(bom.toString().contains("Dana Rivera"), "no attester is named for a rule's level");
	}
}
