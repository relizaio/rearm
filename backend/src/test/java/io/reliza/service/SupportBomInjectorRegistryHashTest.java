/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.RegistryHashData.Hash;
import io.reliza.service.registryhash.RegistryHashFacts;
import io.reliza.service.registryhash.RegistryHashFacts.Fact;
import io.reliza.service.registryhash.RegistryHosts;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-168 T-4 (built as FDAW-208; architecture 3.6, threat model 4 and 5): the seam writes a FOUND package registry
 * hash with its marks only on a hashless node that is not the release's root or the organization's own entry, never
 * beside a hash justification; every sweep removes a marked node's {@code hashes} with the marks, so a registry hash
 * never leaves without its mark; re-serving the output is idempotent. Property names are the design's literal text.
 * Pure, no Spring, no database.
 */
class SupportBomInjectorRegistryHashTest {

	static final LocalDate ASOF = LocalDate.of(2026, 12, 3);
	static final String SHA256 = "a1".repeat(32);
	static final String SHA512 = "b2".repeat(64);
	static final String FETCHED = "2026-11-30T10:15:00Z";
	static final String LEFT_PAD = "pkg:npm/left-pad@1.3.0";
	static final String OWN_HASH = "c3".repeat(32);

	static Fact fact(boolean mirror) {
		return new Fact(List.of(new Hash("SHA-256", SHA256), new Hash("SHA-512", SHA512)), "npm", mirror,
				"left-pad-1.3.0.tgz", FETCHED);
	}

	static RegistryHashFacts facts(boolean mirror, List<String> skipPatterns) {
		return new RegistryHashFacts(Map.of("npm:left-pad@1.3.0", fact(mirror), "npm:is-number@7.0.0", fact(mirror),
				"npm:own@1.0.0", fact(mirror), "npm:root@1.0.0", fact(mirror)), skipPatterns, RegistryHosts.defaults());
	}

	/** A root, one hashless npm node, one with its own hash, one marked by rebom as the organization's own release. */
	static JsonNode bom() {
		return Utils.OM.readTree("""
			{"bomFormat":"CycloneDX","specVersion":"1.6",
			 "metadata":{"component":{"type":"application","name":"root","purl":"pkg:npm/root@1.0.0"}},
			 "components":[
			  {"type":"library","name":"left-pad","version":"1.3.0","purl":"pkg:npm/left-pad@1.3.0"},
			  {"type":"library","name":"is-number","version":"7.0.0","purl":"pkg:npm/is-number@7.0.0",
			   "hashes":[{"alg":"SHA-256","content":"%s"}]},
			  {"type":"library","name":"own","version":"1.0.0","purl":"pkg:npm/own@1.0.0",
			   "properties":[{"name":"reliza:export:releaseNode","value":"true"}]}]}""".formatted(OWN_HASH));
	}

	static JsonNode node(JsonNode bom, String purl) {
		for (JsonNode c : bom.get("components")) if (purl.equals(c.path("purl").asString(null))) return c;
		throw new AssertionError(purl + " not in " + bom);
	}

	static List<String> names(JsonNode node) {
		List<String> out = new ArrayList<>();
		node.path("properties").forEach(p -> out.add(p.path("name").asString()));
		return out;
	}

	static String value(JsonNode node, String name) {
		for (JsonNode p : node.path("properties")) if (name.equals(p.path("name").asString(null))) return p.path("value").asString();
		return null;
	}

	static List<String> hashNames(JsonNode node) {
		return names(node).stream().filter(n -> n.startsWith("reliza:support:hash")).toList();
	}

	static JsonNode inject(JsonNode bom, Map<String, JustifiedUnknownReason> codes, RegistryHashFacts facts) {
		return SupportBomInjector.inject(bom, Map.of(), ASOF, null, null, codes, facts);
	}

	static Map<String, JustifiedUnknownReason> justifiedLeftPad() {
		JsonNode n = node(bom(), LEFT_PAD);
		return Map.of(SupportBomInjector.componentKey(n), JustifiedUnknownReason.PUBLISHED_HASH_NOT_CAPTURED);
	}

	static String json(JsonNode n) {
		return Utils.OM.writeValueAsString(n);
	}

	/** (a) hashes SHA-256 then SHA-512 and the four marks in order, no justification though one is stored. */
	@Test
	void aHashlessNodeWithAFoundFactGetsTheHashesAndTheMarksAndNoJustification() {
		JsonNode out = inject(bom(), justifiedLeftPad(), facts(false, List.of()));
		JsonNode n = node(out, LEFT_PAD);
		assertEquals("[{\"alg\":\"SHA-256\",\"content\":\"" + SHA256 + "\"},{\"alg\":\"SHA-512\",\"content\":\"" + SHA512
				+ "\"}]", json(n.get("hashes")));
		assertEquals(List.of("reliza:support:hashOrigin", "reliza:support:hashRegistry", "reliza:support:hashFile",
				"reliza:support:hashFetchedAt"), names(n));
		assertEquals("PACKAGE_REGISTRY", value(n, "reliza:support:hashOrigin"));
		assertEquals("npm", value(n, "reliza:support:hashRegistry"));
		assertEquals("left-pad-1.3.0.tgz", value(n, "reliza:support:hashFile"));
		assertEquals(FETCHED, value(n, "reliza:support:hashFetchedAt"));
		assertNull(value(n, "reliza:support:justifiedUnknown:hash"));

		JsonNode mirrored = node(inject(bom(), Map.of(), facts(true, List.of())), LEFT_PAD);
		assertEquals(List.of("reliza:support:hashOrigin", "reliza:support:hashRegistry", "reliza:support:hashMirror",
				"reliza:support:hashFile", "reliza:support:hashFetchedAt"), names(mirrored));
		assertEquals("true", value(mirrored, "reliza:support:hashMirror"));
		assertFalse(json(mirrored).contains("http"), "no mirror URL is written: " + json(mirrored));

		// the control: without the fact the stored justification is written
		JsonNode without = node(inject(bom(), justifiedLeftPad(), RegistryHashFacts.none()), LEFT_PAD);
		assertEquals("PUBLISHED_HASH_NOT_CAPTURED", value(without, "reliza:support:justifiedUnknown:hash"));
		assertFalse(without.has("hashes"));
	}

	/** (b) a node with its own hash keeps it byte for byte and gets no mark. */
	@Test
	void aNodeWithItsOwnHashKeepsItAndGetsNoMark() {
		String before = json(node(bom(), "pkg:npm/is-number@7.0.0").get("hashes"));
		JsonNode n = node(inject(bom(), Map.of(), facts(true, List.of())), "pkg:npm/is-number@7.0.0");
		assertEquals(before, json(n.get("hashes")));
		assertEquals(List.of(), hashNames(n));
	}

	/** (c) the root and the organization's own entry get nothing, though a fact exists for both keys. */
	@Test
	void theRootAndTheOwnEntryGetNothing() {
		JsonNode out = inject(bom(), Map.of(), facts(false, List.of()));
		JsonNode root = out.path("metadata").path("component");
		assertFalse(root.has("hashes"), json(root));
		assertEquals(List.of(), hashNames(root));
		JsonNode own = node(out, "pkg:npm/own@1.0.0");
		assertEquals("true", value(own, SupportBomInjector.PROP_SELF));
		assertFalse(own.has("hashes"), json(own));
		assertEquals(List.of(), hashNames(own));
	}

	/** An uploaded node with its own hash that carries {@code extra} marks. */
	static JsonNode forged(String extraProperties) {
		return Utils.OM.readTree("""
			{"bomFormat":"CycloneDX","specVersion":"1.6","metadata":{"component":{"type":"application","name":"root"}},
			 "components":[{"type":"library","name":"left-pad","version":"1.3.0","purl":"pkg:npm/left-pad@1.3.0",
			   "hashes":[{"alg":"SHA-1","content":"%s"}],
			   "properties":[%s,{"name":"some:other","value":"kept"}]}]}""".formatted("d4".repeat(20), extraProperties));
	}

	static final String FORGED_ORIGIN = "{\"name\":\"reliza:support:hashOrigin\",\"value\":\"PACKAGE_REGISTRY\"},"
			+ "{\"name\":\"reliza:support:hashRegistry\",\"value\":\"npm\"}";

	/** (d) a forged origin mark costs the node its own hashes on every sweep; a registry name alone does not. */
	@Test
	void aForgedOriginMarkRemovesTheNodesHashesOnEverySweep() {
		JsonNode injected = node(inject(forged(FORGED_ORIGIN), justifiedLeftPad(), RegistryHashFacts.none()), LEFT_PAD);
		assertFalse(injected.has("hashes"), json(injected));
		assertEquals(List.of(), hashNames(injected));
		assertEquals("PUBLISHED_HASH_NOT_CAPTURED", value(injected, "reliza:support:justifiedUnknown:hash"),
				"then justified like any hashless node");
		for (JsonNode swept : List.of(SupportBomInjector.stripOnly(forged(FORGED_ORIGIN)),
				SupportBomInjector.stripSilently(forged(FORGED_ORIGIN)))) {
			JsonNode n = node(swept, LEFT_PAD);
			assertFalse(n.has("hashes"), json(n));
			assertEquals(List.of("some:other"), names(n));
		}

		String registryAlone = "{\"name\":\"reliza:support:hashRegistry\",\"value\":\"npm\"}";
		String own = json(node(forged(registryAlone), LEFT_PAD).get("hashes"));
		for (JsonNode swept : List.of(inject(forged(registryAlone), Map.of(), RegistryHashFacts.none()),
				SupportBomInjector.stripOnly(forged(registryAlone)), SupportBomInjector.stripSilently(forged(registryAlone)))) {
			JsonNode n = node(swept, LEFT_PAD);
			assertEquals(own, json(n.get("hashes")));
			assertEquals(List.of(), hashNames(n));
		}
	}

	/** (e) no fact: the document the existing overload writes, byte for byte. */
	@Test
	void anEmptyFactsMapLeavesTheDocumentAsTheExistingOverloadDoes() {
		Map<String, JustifiedUnknownReason> codes = justifiedLeftPad();
		String existing = json(SupportBomInjector.inject(bom(), Map.of(), ASOF, null, null, codes));
		assertEquals(existing, json(inject(bom(), codes, RegistryHashFacts.none())));
		assertEquals(existing, json(inject(bom(), codes, new RegistryHashFacts(Map.of(), List.of(), RegistryHosts.defaults()))));
		assertEquals(existing, json(inject(bom(), codes, null)));
	}

	/** (f) a skip pattern added after the fetch stops the hash being written (case-insensitive substring). */
	@Test
	void aSkipPatternStopsTheHashBeingWritten() {
		JsonNode n = node(inject(bom(), justifiedLeftPad(), facts(false, List.of("LEFT-PAD"))), LEFT_PAD);
		assertFalse(n.has("hashes"), json(n));
		assertEquals(List.of(), hashNames(n));
		assertEquals("PUBLISHED_HASH_NOT_CAPTURED", value(n, "reliza:support:justifiedUnknown:hash"));
	}

	/** (g) re-serving: idempotent with the fact; hash and marks gone together without it; kept by the internal strip. */
	@Test
	void reServingTheOutputIsIdempotentAndNeverLeavesAHashWithoutItsMark() {
		String first = json(inject(bom(), Map.of(), facts(true, List.of())));
		assertEquals(first, json(inject(Utils.OM.readTree(first), Map.of(), facts(true, List.of()))));

		for (JsonNode again : List.of(SupportBomInjector.stripOnly(Utils.OM.readTree(first)),
				SupportBomInjector.stripSilently(Utils.OM.readTree(first)),
				inject(Utils.OM.readTree(first), Map.of(), RegistryHashFacts.none()))) {
			JsonNode n = node(again, LEFT_PAD);
			assertFalse(n.has("hashes"), json(n));
			assertEquals(List.of(), hashNames(n));
			// the node's own hash elsewhere is untouched
			assertEquals("[{\"alg\":\"SHA-256\",\"content\":\"" + OWN_HASH + "\"}]",
					json(node(again, "pkg:npm/is-number@7.0.0").get("hashes")));
		}

		JsonNode internal = node(SupportBomInjector.stripInternalMarkers(Utils.OM.readTree(first)), LEFT_PAD);
		assertTrue(internal.has("hashes"), json(internal));
		assertEquals(5, hashNames(internal).size(), json(internal));
	}

	@Test
	void theConstantsAreTheDesignsNames() {
		assertEquals("reliza:support:hashOrigin", SupportBomInjector.PROP_HASH_ORIGIN);
		assertEquals("PACKAGE_REGISTRY", SupportBomInjector.HASH_ORIGIN_PACKAGE_REGISTRY);
		assertEquals("reliza:support:hashRegistry", SupportBomInjector.PROP_HASH_REGISTRY);
		assertEquals("reliza:support:hashMirror", SupportBomInjector.PROP_HASH_MIRROR);
		assertEquals("reliza:support:hashFile", SupportBomInjector.PROP_HASH_FILE);
		assertEquals("reliza:support:hashFetchedAt", SupportBomInjector.PROP_HASH_FETCHED_AT);
	}
}
