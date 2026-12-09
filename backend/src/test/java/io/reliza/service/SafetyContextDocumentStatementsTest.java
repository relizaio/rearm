/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.service.SafetyContextDocumentStatements.Entry;
import io.reliza.service.SafetyContextDocumentStatements.Parsed;
import io.reliza.service.SafetyContextDocumentStatements.Walk;

/**
 * u7 (SAFE-4 architecture 3.10.4, REQ-419): the pure parse and asset walk the SAFETY_CONTEXT
 * import and the TEA review-state rule share. No Spring.
 */
class SafetyContextDocumentStatementsTest {

	private static final String PUMP = "pkg:generic/acme/acme-pump-firmware@3.2.0";
	private static final String TLS = "pkg:maven/com.globex/globex-tls@1.4.2";
	/** Qualifiers out of order: the canonical form differs from the uploaded one. */
	private static final String UNSORTED = "pkg:maven/com.globex/globex-core@2.0.0?type=jar&classifier=dist";

	/** One component of the document. */
	private record Comp(String refId, String purl) {}

	/** One asset with any number of levels, each given as {"scheme", "level"}. */
	private record Asset(String refId, String componentRef, List<String[]> levels) {}

	private static String[] lvl(String scheme, String level) {
		return new String[] {scheme, level};
	}

	private static Asset asset(String refId, String componentRef, String[]... levels) {
		return new Asset(refId, componentRef, Arrays.asList(levels));
	}

	private static String doc(List<Comp> comps, List<Asset> assets) {
		String compJson = comps.stream().map(c -> """
			{"refId":"%s","type":"firmware","name":"%s","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}"""
			.formatted(c.refId(), c.refId(), c.purl())).collect(Collectors.joining(","));
		return """
			{"specFormat":"CycloneDX","specVersion":"2.0","serialNumber":"urn:uuid:5d1c7a3e-2b4f-4c6a-9e8d-1f2a3b4c5d6e",
			 "version":1,"definitions":{"components":[%s]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[%s]}]}"""
			.formatted(compJson, assetsJson(assets));
	}

	private static String assetsJson(List<Asset> assets) {
		return assets.stream().map(a -> {
			String levels = a.levels().stream().map(l -> "{\"scheme\":\"" + l[0] + "\",\"level\":\"" + l[1] + "\"}")
				.collect(Collectors.joining(","));
			return """
				{"refId":"%s","name":"n","componentRef":"%s","classification":{"safetyIntegrityLevels":[%s]}}"""
				.formatted(a.refId(), a.componentRef(), levels);
		}).collect(Collectors.joining(","));
	}

	private static Parsed parsed(String json) {
		Parsed p = SafetyContextDocumentStatements.parse(json.getBytes(StandardCharsets.UTF_8));
		assertNull(p.refusal(), "fixture must parse");
		assertNotNull(p.doc());
		return p;
	}

	private static Walk walk(String json) {
		Parsed p = parsed(json);
		return SafetyContextDocumentStatements.walk(p.doc(), p.root());
	}

	private static List<Entry> statements(Walk w) {
		return w.entries().stream().filter(e -> !e.isError()).toList();
	}

	@Test
	void twoLevelsOfOneSchemeMergeIntoOneIntraAssetConflict() {
		Walk w = walk(doc(List.of(new Comp("comp-pump", PUMP)),
			List.of(asset("asset-pump", "comp-pump", lvl("IEC-62304", "Class A"), lvl("IEC-62304", "Class C")))));
		assertNull(w.refusal());
		assertEquals(1, w.entries().size());
		Entry e = w.entries().get(0);
		assertFalse(e.isError());
		assertTrue(e.intraAssetConflict());
		SafetyContextProposalData proto = e.proto();
		assertEquals("IEC-62304", proto.getSchemeKey());
		assertEquals("Class A | Class C", proto.getLevelRaw());
		assertEquals(GateRule.INTRA_ASSET_CONFLICT, proto.getGateRule());
		assertNull(proto.getLevelNormalized(), "a merged conflict has no single normalized level");
		assertNull(proto.getLevelRank());
		assertEquals("The asset declares more than one level for this scheme", proto.getStatusReason());
	}

	@Test
	void theSameLevelTwiceIsOneStatement() {
		Walk w = walk(doc(List.of(new Comp("comp-pump", PUMP)),
			List.of(asset("asset-pump", "comp-pump", lvl("IEC-62304", "Class C"), lvl("IEC-62304", "Class C")))));
		assertNull(w.refusal());
		assertEquals(1, w.entries().size());
		Entry e = w.entries().get(0);
		assertFalse(e.isError());
		assertFalse(e.intraAssetConflict());
		assertEquals("Class C", e.proto().getLevelRaw());
		assertNull(e.proto().getGateRule());
		assertEquals("Class C", e.proto().getLevelNormalized());
	}

	@Test
	void anUnknownSchemeIsOneErrorBetweenTheStatementsAroundIt() {
		Walk w = walk(doc(List.of(new Comp("comp-pump", PUMP), new Comp("comp-tls", TLS)),
			List.of(asset("asset-before", "comp-pump", lvl("IEC-62304", "Class C")),
				asset("asset-unknown", "comp-pump", lvl("FOO-123", "x")),
				asset("asset-after", "comp-tls", lvl("IEC-61508", "SIL 2")))));
		assertNull(w.refusal());
		assertEquals(3, w.entries().size());
		assertFalse(w.entries().get(0).isError());
		assertEquals("asset-before", w.entries().get(0).proto().getAssetRefId());
		Entry error = w.entries().get(1);
		assertTrue(error.isError());
		assertEquals(1, error.levels());
		assertEquals("Safety integrity scheme FOO-123 is not recognised; the level was ignored", error.message());
		assertFalse(w.entries().get(2).isError());
		assertEquals("asset-after", w.entries().get(2).proto().getAssetRefId());
	}

	@Test
	void anOverLongAssetReferenceIsOneErrorForAllItsLevels() {
		String longRef = "r".repeat(257);
		Walk w = walk(doc(List.of(new Comp("comp-pump", PUMP), new Comp("comp-tls", TLS)),
			List.of(asset(longRef, "comp-pump", lvl("IEC-62304", "Class C"), lvl("IEC-61508", "SIL 2"),
				lvl("ISO-26262", "ASIL B")),
				asset("asset-tls", "comp-tls", lvl("IEC-61508", "SIL 2")))));
		assertNull(w.refusal());
		assertEquals(2, w.entries().size());
		Entry error = w.entries().get(0);
		assertTrue(error.isError());
		assertEquals(3, error.levels(), "the error stands for every level of the asset");
		assertEquals("Asset " + "r".repeat(40) + "... has a reference id longer than 256 characters; ignored", error.message());
		assertFalse(w.entries().get(1).isError());
	}

	/** The bound is exclusive: exactly {@code MAX_LEVELS_PER_ASSET} (8) levels on one asset are all read. */
	@Test
	void eightLevelsOnOneAssetAreAllAccepted() {
		String[][] eight = new String[8][];
		for (int i = 0; i < 8; i++) eight[i] = lvl("IEC-62304", "Class " + (char) ('A' + i));
		Walk w = walk(doc(List.of(new Comp("comp-pump", PUMP)), List.of(asset("asset-pump", "comp-pump", eight))));
		assertNull(w.refusal());
		assertEquals(1, w.entries().size(), "eight levels of one scheme merge into one statement");
		assertFalse(w.entries().get(0).isError());
	}

	@Test
	void fiftyBlueprintsAreAllAccepted() {
		String firstAsset = assetsJson(List.of(asset("asset-pump", "comp-pump", lvl("IEC-62304", "Class C"))));
		List<String> blueprints = new ArrayList<>();
		for (int i = 0; i < 50; i++) {
			blueprints.add("{\"refId\":\"bp-" + i + "\",\"name\":\"bp\",\"modelTypes\":[\"safety\"],\"assets\":["
				+ (i == 0 ? firstAsset : "") + "]}");
		}
		String json = """
			{"specFormat":"CycloneDX","specVersion":"2.0","definitions":{"components":[
			 {"refId":"comp-pump","type":"firmware","name":"p","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}]},
			 "blueprints":[%s]}""".formatted(PUMP, String.join(",", blueprints));
		Walk w = walk(json);
		assertNull(w.refusal());
		assertEquals(1, w.entries().size());
	}

	@Test
	void fiftyOneBlueprintsAreRefusedWithNoEntries() {
		String firstAsset = assetsJson(List.of(asset("asset-pump", "comp-pump", lvl("IEC-62304", "Class C"))));
		List<String> blueprints = new ArrayList<>();
		for (int i = 0; i < 51; i++) {
			blueprints.add("{\"refId\":\"bp-" + i + "\",\"name\":\"bp\",\"modelTypes\":[\"safety\"],\"assets\":["
				+ (i == 0 ? firstAsset : "") + "]}");
		}
		String json = """
			{"specFormat":"CycloneDX","specVersion":"2.0","definitions":{"components":[
			 {"refId":"comp-pump","type":"firmware","name":"p","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}]},
			 "blueprints":[%s]}""".formatted(PUMP, String.join(",", blueprints));
		Walk w = walk(json);
		assertEquals("Too many blueprints (limit 50)", w.refusal());
		assertTrue(w.entries().isEmpty());
	}

	@Test
	void theAssertionHashAndPurlAreTheImportsForms() {
		String json = doc(List.of(new Comp("comp-core", UNSORTED), new Comp("comp-pump", PUMP)),
			List.of(asset("asset-core", "comp-core", lvl("IEC-61508", "SIL 3")),
				asset("asset-pump", "comp-pump", lvl("IEC-62304", "Class A"), lvl("IEC-62304", "Class C"))));
		Parsed p = parsed(json);
		Walk w = SafetyContextDocumentStatements.walk(p.doc(), p.root());
		List<Entry> statements = statements(w);
		assertEquals(2, statements.size());
		for (int i = 0; i < statements.size(); i++) {
			SafetyContextProposalData proto = statements.get(i).proto();
			String assetJson = p.root().path("blueprints").path(0).path("assets").path(i).toString();
			assertEquals(assetJson, proto.getSourceAssertionJson());
			assertEquals(Utils.sha256Hex(proto.getSchemeKey() + "|" + proto.getLevelRaw() + "|" + assetJson),
				proto.getSourceAssertionHash());
			assertEquals("bp-1", proto.getBlueprintRefId());
		}
		SafetyContextProposalData core = statements.get(0).proto();
		assertEquals(Utils.canonicalizePurl(UNSORTED), core.getComponentPurl());
		assertEquals("comp-core", core.getComponentRefId());
		assertEquals("IEC-61508", core.getSchemeKey());
		SafetyContextProposalData pump = statements.get(1).proto();
		assertEquals(Utils.canonicalizePurl(PUMP), pump.getComponentPurl());
		assertEquals("Class A | Class C", pump.getLevelRaw(), "the hash is over the merged levelRaw");
	}

	@Test
	void parseRefusesWithTheImportsTexts() {
		assertEquals("SAFETY_CONTEXT document is not a CycloneDX 2.x JSON document",
			SafetyContextDocumentStatements.parse(new byte[0]).refusal(), "empty bytes");

		byte[] tooLarge = new byte[5 * 1024 * 1024 + 1];
		Arrays.fill(tooLarge, (byte) ' ');
		Parsed large = SafetyContextDocumentStatements.parse(tooLarge);
		assertEquals("SAFETY_CONTEXT document is empty or larger than 5 MB; nothing was imported", large.refusal());
		assertNull(large.json());
		assertNull(large.root());
		assertNull(large.doc());

		assertEquals("SAFETY_CONTEXT document is not readable JSON or exceeds the import limits",
			SafetyContextDocumentStatements.parse("not json {".getBytes(StandardCharsets.UTF_8)).refusal());

		String cdx16 = """
			{"bomFormat":"CycloneDX","specVersion":"1.6","serialNumber":"urn:uuid:3e671687-395b-41f5-a30f-a58921a69b79",
			 "version":1,"components":[{"type":"library","name":"x","purl":"pkg:npm/x@1.0.0"}]}""";
		assertEquals("This is a CycloneDX 1.6 document; safety context needs a CycloneDX 2.0 draft document with "
			+ "blueprints[].assets[].classification.safetyIntegrityLevels.",
			SafetyContextDocumentStatements.parse(cdx16.getBytes(StandardCharsets.UTF_8)).refusal());

		byte[] ok = doc(List.of(new Comp("comp-pump", PUMP)),
			List.of(asset("asset-pump", "comp-pump", lvl("IEC-62304", "Class C")))).getBytes(StandardCharsets.UTF_8);
		Parsed parsed = SafetyContextDocumentStatements.parse(ok);
		assertNull(parsed.refusal());
		assertArrayEquals(ok, parsed.json().getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void parseRefusesNullAsTooLarge() {
		assertEquals("SAFETY_CONTEXT document is empty or larger than 5 MB; nothing was imported",
			SafetyContextDocumentStatements.parse(null).refusal());
	}

	/** The bound is exclusive: content of exactly {@code MAX_DOCUMENT_BYTES} parses, one byte more is refused. */
	@Test
	void parseAcceptsContentExactlyAtTheSizeBoundButRefusesOneByteMore() {
		int maxBytes = 5 * 1024 * 1024;
		String padded = padded(maxBytes);
		assertEquals(maxBytes, padded.getBytes(StandardCharsets.UTF_8).length);
		assertNull(SafetyContextDocumentStatements.parse(padded.getBytes(StandardCharsets.UTF_8)).refusal(),
			"exactly at the bound parses");

		assertEquals("SAFETY_CONTEXT document is empty or larger than 5 MB; nothing was imported",
			SafetyContextDocumentStatements.parse(padded(maxBytes + 1).getBytes(StandardCharsets.UTF_8)).refusal(),
			"one byte more is refused");
	}

	/** A valid, statement-free document padded with an unused field to exactly {@code totalBytes}. */
	private static String padded(int totalBytes) {
		String base = doc(List.of(), List.of());
		String withoutLastBrace = base.substring(0, base.length() - 1);
		int overhead = ",\"pad\":\"\"}".getBytes(StandardCharsets.UTF_8).length;
		int padNeeded = totalBytes - (withoutLastBrace.getBytes(StandardCharsets.UTF_8).length + overhead);
		return withoutLastBrace + ",\"pad\":\"" + "x".repeat(Math.max(0, padNeeded)) + "\"}";
	}
}
