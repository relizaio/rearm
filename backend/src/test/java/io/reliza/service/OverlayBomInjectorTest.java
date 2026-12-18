/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.common.VendoredIdentifier;
import io.reliza.model.OverlayKind;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.service.OverlayBomInjector.Overlaid;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-15 row 4 (REQ-4) and FDAW-98 rows 2 to 4: the overlay injector's key and fill rules and the walk's
 * vendored candidates, over two maps; FDAW-277 (FDAW-266 D-2, O-1 answered C): a MANUAL licence, supplier and
 * description replace the node's, a RULE supplier fills only an empty one. No Spring, no database.
 */
class OverlayBomInjectorTest {

	private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-000000000002");
	private static final String KEY = VendoredIdentifier.mint(ORG, "libdosecalc", "2.3");

	private final Map<String, SbomComponentOverlay> rows = new LinkedHashMap<>();
	private final Map<String, String> rowKeys = new HashMap<>();
	private final List<Set<String>> lookups = new ArrayList<>();
	/** The row keys whose supplier is a RULE value; every other row's is a MANUAL one. */
	private final Set<String> ruleSuppliers = new HashSet<>();

	private static SbomComponentOverlay overlay(OverlayKind kind, String supplier, String licence, String description) {
		SbomComponentOverlay o = new SbomComponentOverlay();
		o.setKind(kind);
		o.setRecordData(new SbomComponentOverlayData(supplier, licence, description, "origin stays here", null, null, null,
				null, null));
		return o;
	}

	private static ObjectNode bom() {
		ObjectNode bom = Utils.OM.createObjectNode().put("bomFormat", "CycloneDX");
		bom.putObject("metadata").putObject("component").put("name", "libdosecalc").put("version", "2.3");
		bom.putArray("components");
		return bom;
	}

	private static ObjectNode add(ObjectNode bom, String name, String version) {
		ObjectNode n = ((ArrayNode) bom.get("components")).addObject().put("type", "library").put("name", name);
		if (null != version) n.put("version", version);
		return n;
	}

	private Overlaid apply(JsonNode bom) {
		Function<String, String> rowKeyOf = k -> rowKeys.getOrDefault(k, k);
		return OverlayBomInjector.apply(bom, ORG, rowKeyOf, keys -> {
			lookups.add(keys);
			Map<String, SbomComponentOverlay> found = new HashMap<>();
			keys.forEach(k -> {
				if (rows.containsKey(k)) found.put(k, rows.get(k));
			});
			return found;
		}, k -> !ruleSuppliers.contains(k));
	}

	@Test
	void aDescribedKeylessNodeIsKeyedAndFilledAndItsBomRefLeftAlone() {
		rows.put(KEY, overlay(OverlayKind.VENDORED, "Acme", "MIT", "dose calculation"));
		ObjectNode bom = bom();
		ObjectNode n = add(bom, "libdosecalc", "2.3").put("bom-ref", "assigned-1");

		assertEquals(new Overlaid(1, 1, 3), apply(bom));

		assertEquals(VendoredIdentifier.exportPurl(KEY), n.get("purl").asText());
		// FDAW-151 T-2: the readable namespace, no organization uuid
		assertEquals("pkg:generic/vendored/libdosecalc@2.3?vendored=true", n.get("purl").asText());
		assertEquals(KEY, SupportBomInjector.componentKey(n));
		assertEquals("Acme", n.get("supplier").get("name").asText());
		assertEquals("MIT", n.get("licenses").get(0).get("license").get("id").asText());
		assertEquals(1, n.get("licenses").size());
		assertEquals("dose calculation", n.get("description").asText());
		assertEquals("assigned-1", n.get("bom-ref").asText());
		assertFalse(bom.toString().contains("reliza:"));
		assertFalse(bom.toString().contains("origin stays here"));
	}

	/** FDAW-21 row 31: the node carries a supplier only when its supplier is exactly the name-only object. */
	@Test
	void carriesSupplierIsTheNameOnlyObjectExactly() {
		assertTrue(OverlayBomInjector.carriesSupplier(Utils.OM.readTree("{\"supplier\":{\"name\":\"Acme\"}}"), "Acme"));
		assertFalse(OverlayBomInjector.carriesSupplier(
				Utils.OM.readTree("{\"supplier\":{\"name\":\"Acme\",\"url\":[\"x\"]}}"), "Acme"));
		assertFalse(OverlayBomInjector.carriesSupplier(Utils.OM.readTree("{\"name\":\"a\"}"), "Acme"));
	}

	@Test
	void aLicenceThatIsNotOneListedIdIsAnExpression() {
		String second = VendoredIdentifier.mint(ORG, "b", "1");
		rows.put(KEY, overlay(OverlayKind.VENDORED, null, "MIT OR Apache-2.0", null));
		rows.put(second, overlay(OverlayKind.VENDORED, null, "LicenseRef-Acme", null));
		ObjectNode bom = bom();
		ObjectNode a = add(bom, "libdosecalc", "2.3");
		ObjectNode b = add(bom, "b", "1");
		apply(bom);
		assertEquals("MIT OR Apache-2.0", a.get("licenses").get(0).get("expression").asText());
		assertEquals("LicenseRef-Acme", b.get("licenses").get(0).get("expression").asText());
	}

	@Test
	void aNodeIsMatchedByItsNormalisedNameAndVersion() {
		String key = VendoredIdentifier.mint(ORG, "libdosecalc", null);
		rows.put(key, overlay(OverlayKind.VENDORED, "Acme", null, null));
		ObjectNode bom = bom();
		ObjectNode n = add(bom, " libdosecalc", "");
		apply(bom);
		assertEquals(VendoredIdentifier.exportPurl(key), n.get("purl").asText());
	}

	@Test
	void aKeylessNodeWithoutAVendoredRowIsUntouched() {
		String other = VendoredIdentifier.mint(ORG, "componentrow", "1");
		rows.put(other, overlay(OverlayKind.COMPONENT, "Acme", "MIT", null));
		ObjectNode bom = bom();
		ObjectNode none = add(bom, "norow", "1");
		ObjectNode component = add(bom, "componentrow", "1");
		String before = bom.toString();
		assertEquals(new Overlaid(2, 0, 0), apply(bom));
		assertEquals(before, bom.toString());
		assertNull(none.get("purl"));
		assertNull(component.get("purl"));
	}

	@Test
	void aNodeWithAnUploadedUnparseablePurlIsNeverKeyedOrFilled() {
		rows.put(KEY, overlay(OverlayKind.VENDORED, "Acme", "MIT", "d"));
		ObjectNode bom = bom();
		add(bom, "libdosecalc", "2.3").put("purl", "libdosecalc");
		add(bom, "libdosecalc", "2.3").put("purl", "pkg:");
		String before = bom.toString();
		assertEquals(new Overlaid(2, 0, 0), apply(bom));
		assertEquals(before, bom.toString());
	}

	@Test
	void aKeyedNodeReadsTheChosenRowsOverlayAndTheLookupSeesOnlyMappedKeys() {
		String plus = "pkg:deb/debian/libfoo@1.2+dfsg-1";
		String encoded = "pkg:deb/debian/libfoo@1.2%2Bdfsg-1";
		String spaced = "pkg:generic/acme/my%20lib@1";
		String legacy = "pkg:generic/acme/my%2520lib@1";
		rowKeys.put(plus, encoded);
		rowKeys.put(spaced, legacy);
		rows.put(encoded, overlay(OverlayKind.COMPONENT, "Debian", null, null));
		rows.put(legacy, overlay(OverlayKind.COMPONENT, "Legacy", null, null));
		ObjectNode bom = bom();
		ObjectNode a = add(bom, "libfoo", "1.2+dfsg-1").put("purl", plus);
		ObjectNode b = add(bom, "my lib", "1").put("purl", spaced);

		assertEquals(new Overlaid(2, 0, 2), apply(bom));

		assertEquals("Debian", a.get("supplier").get("name").asText());
		assertEquals("Legacy", b.get("supplier").get("name").asText());
		assertEquals(plus, a.get("purl").asText());
		assertEquals(1, lookups.size());
		assertEquals(Set.of(encoded, legacy), lookups.get(0));
	}

	/**
	 * FDAW-277 (FDAW-266 3.2, option C): a MANUAL value fills an empty field and replaces a stated one, the supplier
	 * object by one that holds the name only (the uploaded url and contact are dropped), the licences by the one
	 * stored licence; a node that already states exactly the MANUAL values is left as it is and not counted.
	 */
	@Test
	void aManualLicenceSupplierAndDescriptionReplaceTheNodesAndFillEmptyOnes() {
		String key = "pkg:npm/x@1";
		rows.put(key, overlay(OverlayKind.COMPONENT, "Acme", "MIT", "d"));
		ObjectNode bom = bom();
		ObjectNode empty = add(bom, "x", "1").put("purl", key).put("description", " ");
		empty.putObject("supplier").put("name", " ");
		empty.putArray("licenses");
		ObjectNode named = add(bom, "x", "1").put("purl", key).put("description", "uploaded");
		named.putObject("supplier").put("name", "Uploaded").putArray("url").add("https://uploaded.example");
		((ObjectNode) named.get("supplier")).putArray("contact").addObject().put("email", "a@uploaded.example");
		ArrayNode namedLicenses = named.putArray("licenses");
		namedLicenses.addObject().putObject("license").put("id", "Apache-2.0");
		namedLicenses.addObject().put("expression", "GPL-2.0-only");
		ObjectNode urlOnly = add(bom, "x", "1").put("purl", key);
		urlOnly.putObject("supplier").putArray("url").add("https://uploaded.example");
		ObjectNode same = add(bom, "x", "1").put("purl", key).put("description", "d");
		same.putObject("supplier").put("name", "Acme");
		same.putArray("licenses").addObject().putObject("license").put("id", "MIT");
		String sameBefore = same.toString();

		assertEquals(new Overlaid(4, 0, 9), apply(bom));

		for (ObjectNode n : List.of(empty, named, urlOnly, same)) {
			assertEquals("{\"name\":\"Acme\"}", n.get("supplier").toString(), n.toString());
			assertEquals("[{\"license\":{\"id\":\"MIT\"}}]", n.get("licenses").toString(), n.toString());
			assertEquals("d", n.get("description").asText(), n.toString());
			assertEquals(key, n.get("purl").asText());
		}
		assertEquals(sameBefore, same.toString());
		assertFalse(bom.toString().contains("uploaded.example"), bom.toString());
	}

	/**
	 * FDAW-277: a RULE supplier stays a gap filler, written only where the node has no supplier name, url or
	 * contact; beside it a MANUAL licence of the same row still replaces the node's.
	 */
	@Test
	void aRuleSupplierFillsOnlyAnEmptySupplierWhileAManualLicenceBesideItReplaces() {
		String key = "pkg:npm/y@1";
		ruleSuppliers.add(key);
		rows.put(key, overlay(OverlayKind.COMPONENT, "RuleCo", "MIT", null));
		ObjectNode bom = bom();
		ObjectNode named = add(bom, "y", "1").put("purl", key);
		named.putObject("supplier").put("name", "Uploaded");
		named.putArray("licenses").addObject().putObject("license").put("id", "Apache-2.0");
		ObjectNode urlOnly = add(bom, "y", "1").put("purl", key);
		urlOnly.putObject("supplier").putArray("url").add("https://uploaded.example");
		ObjectNode empty = add(bom, "y", "1").put("purl", key);
		String urlOnlySupplier = urlOnly.get("supplier").toString();

		assertEquals(new Overlaid(3, 0, 4), apply(bom));

		assertEquals("Uploaded", named.get("supplier").get("name").asText());
		assertEquals(urlOnlySupplier, urlOnly.get("supplier").toString());
		assertEquals("RuleCo", empty.get("supplier").get("name").asText());
		for (ObjectNode n : List.of(named, urlOnly, empty)) {
			assertEquals("MIT", n.get("licenses").get(0).get("license").get("id").asText(), n.toString());
			assertEquals(1, n.get("licenses").size());
		}
	}

	/** FDAW-266 3.2.1: the nodes by the row key the injector looks each one up by, in document order. */
	@Test
	void theNodesByRowKeyAreTheNodesTheInjectorLooksUpByThatKey() {
		String plus = "pkg:deb/debian/libfoo@1.2+dfsg-1";
		String encoded = "pkg:deb/debian/libfoo@1.2%2Bdfsg-1";
		rowKeys.put(plus, encoded);
		ObjectNode bom = bom();
		ObjectNode a = add(bom, "libfoo", "1.2+dfsg-1").put("purl", plus);
		ObjectNode keyless = add(bom, "libdosecalc", "2.3");
		ObjectNode b = add(bom, "libfoo", "1.2+dfsg-1").put("purl", encoded);
		add(bom, "nameless-sibling", null).remove("name");

		Map<String, List<ObjectNode>> byKey = OverlayBomInjector.nodesByRowKey(bom, ORG,
				k -> rowKeys.getOrDefault(k, k));

		assertEquals(List.of(encoded, KEY), List.copyOf(byKey.keySet()));
		assertEquals(2, byKey.get(encoded).size());
		assertTrue(byKey.get(encoded).get(0) == a && byKey.get(encoded).get(1) == b);
		assertTrue(byKey.get(KEY).get(0) == keyless);
	}

	/** FDAW-98 row 3 (c): a keyless marked node is a candidate, so it is visited and keyed (REQ-138). */
	@Test
	void theReleasesOwnNodeIsNeverVisitedAndAKeylessMissingSbomNodeAndNestedNodesAre() {
		rows.put(KEY, overlay(OverlayKind.VENDORED, "Acme", null, null));
		ObjectNode bom = bom();
		ObjectNode missing = add(bom, "libdosecalc", "2.3");
		missing.putArray("properties").addObject().put("name", "reliza:sbom:missing").put("value", "true");
		ObjectNode parent = add(bom, "parent", "1");
		ObjectNode nested = parent.putArray("components").addObject().put("name", "libdosecalc").put("version", "2.3");

		assertEquals(new Overlaid(3, 2, 2), apply(bom));

		assertNull(bom.get("metadata").get("component").get("purl"));
		assertEquals(VendoredIdentifier.exportPurl(KEY), missing.get("purl").asText());
		assertEquals(VendoredIdentifier.exportPurl(KEY), nested.get("purl").asText());
	}

	private static final String MISSING = ",\"properties\":[{\"name\":\"reliza:sbom:missing\",\"value\":\"NO_SBOM_ARTIFACT\"}]}";

	private static ObjectNode n(String json) {
		return (ObjectNode) Utils.OM.readTree(json);
	}

	private static ObjectNode bom(ObjectNode... nodes) {
		ObjectNode bom = bom();
		ArrayNode components = (ArrayNode) bom.get("components");
		for (ObjectNode node : nodes) components.add(node);
		return bom;
	}

	/** The fetcher's fold over the service's filter: candidates folded by stripped name and version, first wins. */
	private static List<String> offered(JsonNode bom) {
		Map<String, String> out = new LinkedHashMap<>();
		for (ObjectNode node : OverlayBomInjector.overlayNodes(bom)) {
			if (!VendoredIdentifier.candidate(node)) continue;
			VendoredIdentifier.Vendored v = VendoredIdentifier.ofNode(ORG, node).orElse(null);
			if (null == v) continue;
			out.putIfAbsent(v.name() + "\u0000" + (null == v.version() ? "" : v.version()),
					v.name() + "|" + v.version() + "|" + v.key());
		}
		return new ArrayList<>(out.values());
	}

	private static String row(String name, String version) {
		return name + "|" + version + "|" + VendoredIdentifier.mint(ORG, name, version);
	}

	private static void namesAndPurls(JsonNode components, List<String> out) {
		if (null == components) return;
		for (JsonNode c : components) {
			out.add(c.get("name").asText() + "=" + (null == c.get("purl") ? null : c.get("purl").asText()));
			namesAndPurls(c.get("components"), out);
		}
	}

	/** FDAW-98 row 2 (REQ-137, REQ-139): every identifier combination on a library. */
	@Test
	void identifiersDecideWhichLibrariesAreOffered() {
		ObjectNode bom = bom(
				n("{\"type\":\"library\",\"name\":\"bare\",\"version\":\"1\"}"),
				n("{\"type\":\"library\",\"name\":\"hashed\",\"version\":\"1\",\"hashes\":[{\"alg\":\"SHA-256\",\"content\":\"52cdd559dc8ae38a17b56615e3c7137d9b01470271112525b40373de470bb005\"}]}"),
				n("{\"type\":\"library\",\"name\":\"swid\",\"version\":\"1\",\"swid\":{\"tagId\":\"acme-swid-1\",\"name\":\"swid\"}}"),
				n("{\"type\":\"library\",\"name\":\"releaseref\",\"version\":\"1\",\"bom-ref\":\"urn:rearm:release:00000000-0000-4000-8000-0000000000f9\"}"),
				n("{\"type\":\"library\",\"name\":\"stdlib\",\"version\":\"v1.26.10\",\"bom-ref\":\"pkg:golang/stdlib@v1.26.10\"}"),
				n("{\"type\":\"library\",\"name\":\"cpe\",\"version\":\"1\",\"cpe\":\"cpe:2.3:a:acme:cpe:1:*:*:*:*:*:*:*\"}"),
				n("{\"type\":\"library\",\"name\":\"purl\",\"version\":\"1\",\"purl\":\"pkg:npm/purl@1\"}"),
				n("{\"type\":\"library\",\"name\":\"blankpurl\",\"version\":\"1\",\"purl\":\"  \"}"),
				n("{\"type\":\"library\",\"name\":\"badpurl\",\"version\":\"1\",\"purl\":\"badpurl\"}"),
				n("{\"type\":\"library\",\"name\":\"badref\",\"version\":\"1\",\"bom-ref\":\"pkg:not a purl\"}"));
		assertEquals(List.of(row("bare", "1"), row("hashed", "1"), row("swid", "1"), row("releaseref", "1"),
				row("blankpurl", "1"), row("badref", "1")), offered(bom));
		assertEquals("pkg:golang/stdlib@v1.26.10", SupportBomInjector.componentKey(bom.get("components").get(4)));
	}

	/**
	 * FDAW-98 row 3 (REQ-138, REQ-139, REQ-140): placeholders, nesting, pedigree, folds, and stored rows of
	 * excluded nodes, in one document of 18 nodes.
	 */
	@Test
	void placeholdersNestingPedigreeFoldsAndStoredRowsOfExcludedNodes() {
		ObjectNode bom = bom(
				n("{\"type\":\"library\",\"name\":\"zot\",\"version\":\"2.1.18\",\"bom-ref\":\"urn:rearm:release:00000000-0000-4000-8000-0000000000f2\"" + MISSING),
				n("{\"type\":\"library\",\"name\":\"keyed-missing\",\"version\":\"1\",\"purl\":\"pkg:generic/acme/keyed-missing@1\",\"bom-ref\":\"urn:rearm:release:00000000-0000-4000-8000-0000000000f4\"" + MISSING),
				n("{\"type\":\"file\",\"name\":\"file-missing\",\"version\":\"1\",\"bom-ref\":\"urn:rearm:release:00000000-0000-4000-8000-0000000000f5\"" + MISSING),
				n("{\"type\":\"library\",\"name\":\"marked-upload\",\"version\":\"4\",\"bom-ref\":\"comp-17\"" + MISSING),
				n("{\"type\":\"application\",\"name\":\"missing-with-child\",\"version\":\"1\",\"purl\":\"pkg:generic/acme/mwc@1\",\"components\":["
						+ "{\"type\":\"library\",\"name\":\"child-of-keyed-missing\",\"version\":\"3\"}]"
						+ ",\"properties\":[{\"name\":\"reliza:sbom:missing\",\"value\":\"COVERAGE_EXCLUDED\"}]}"),
				n("{\"type\":\"file\",\"name\":\"archive.tar\",\"purl\":\"pkg:generic/archive.tar\",\"components\":["
						+ "{\"type\":\"library\",\"name\":\"inside-file\",\"version\":\"1\"},"
						+ "{\"type\":\"data\",\"name\":\"inside-data\",\"version\":\"1\"}]}"),
				n("{\"type\":\"cryptographic-asset\",\"name\":\"store\",\"components\":["
						+ "{\"type\":\"library\",\"name\":\"inside-crypto\",\"version\":\"2\"}]}"),
				n("{\"type\":\"library\",\"name\":\"forked\",\"version\":\"1\",\"purl\":\"pkg:npm/forked@1\",\"pedigree\":{\"ancestors\":["
						+ "{\"type\":\"library\",\"name\":\"ancestor\",\"version\":\"0.9\"}]}}"),
				n("{\"type\":\"cryptographic-asset\",\"name\":\"RSA\"}"),
				n("{\"type\":\"library\",\"name\":\"RSA\"}"),
				n("{\"type\":\"library\",\"group\":\"other\",\"name\":\" zot \",\"version\":\"2.1.18\"}"),
				n("{\"type\":\"library\",\"name\":\"dup\",\"version\":\"1\"}"),
				n("{\"type\":\"data\",\"name\":\"dup\",\"version\":\"1\"}"),
				n("{\"type\":\"library\",\"name\":\"dup\",\"version\":\"1\"}"));
		// (a) the list
		assertEquals(List.of(row("zot", "2.1.18"), row("marked-upload", "4"), row("child-of-keyed-missing", "3"),
				row("inside-file", "1"), row("inside-crypto", "2"), row("RSA", null), row("dup", "1")), offered(bom));

		// (b) the export over the same document: every listed key and every excluded one holds a VENDORED row
		for (String[] nv : new String[][] {{"zot", "2.1.18"}, {"RSA", null}, {"dup", "1"}, {"file-missing", "1"},
				{"inside-data", "1"}, {"store", null}, {"ancestor", "0.9"}, {"keyed-missing", "1"}}) {
			rows.put(VendoredIdentifier.mint(ORG, nv[0], nv[1]), overlay(OverlayKind.VENDORED, "Acme", null, null));
		}
		rows.put("pkg:generic/acme/keyed-missing@1", overlay(OverlayKind.COMPONENT, "Acme", null, null));
		String keyedMissingBefore = bom.get("components").get(1).toString();

		assertEquals(new Overlaid(15, 5, 5), apply(bom));

		List<String> purls = new ArrayList<>();
		namesAndPurls(bom.get("components"), purls);
		String zot = VendoredIdentifier.exportPurl(VendoredIdentifier.mint(ORG, "zot", "2.1.18"));
		String rsa = VendoredIdentifier.exportPurl(VendoredIdentifier.mint(ORG, "RSA", null));
		String dup = VendoredIdentifier.exportPurl(VendoredIdentifier.mint(ORG, "dup", "1"));
		assertEquals(List.of("zot=" + zot, "keyed-missing=pkg:generic/acme/keyed-missing@1", "file-missing=null",
				"marked-upload=null", "missing-with-child=pkg:generic/acme/mwc@1", "child-of-keyed-missing=null",
				"archive.tar=pkg:generic/archive.tar", "inside-file=null", "inside-data=null", "store=null",
				"inside-crypto=null", "forked=pkg:npm/forked@1", "RSA=null", "RSA=" + rsa, " zot =" + zot, "dup=" + dup,
				"dup=null", "dup=" + dup), purls);
		assertEquals(keyedMissingBefore, bom.get("components").get(1).toString());
		assertNull(bom.get("components").get(7).get("pedigree").get("ancestors").get(0).get("purl"));
	}

	/** FDAW-98 row 4 (REQ-137 to REQ-139): the reduced ReARM Pro reference SBOM offers the three binaries only. */
	@Test
	void theReducedReferenceOffersTheThreeKeylessBinariesInOrder() throws Exception {
		JsonNode bom;
		try (InputStream in = getClass().getResourceAsStream("/fdaw98/pro-reduced.cdx.json")) {
			bom = Utils.OM.readTree(in);
		}
		assertEquals(13, bom.get("components").size());
		assertEquals(List.of(row("Redgate Flyway", "11.20.3"), row("zot", "2.1.18"), row("httpd", "2.4.68")),
				offered(bom));
	}

	@Test
	void twoNodesOfOneNameAndVersionAreBothFilledAndANamelessNodeIsSkipped() {
		rows.put(KEY, overlay(OverlayKind.VENDORED, "Acme", null, null));
		ObjectNode bom = bom();
		ObjectNode a = add(bom, "libdosecalc", "2.3");
		ObjectNode b = add(bom, "libdosecalc", "2.3");
		ObjectNode nameless = ((ArrayNode) bom.get("components")).addObject().put("type", "library");

		assertEquals(new Overlaid(3, 2, 2), apply(bom));

		assertEquals(a.get("purl"), b.get("purl"));
		assertEquals(1, nameless.size());
		assertEquals(1, lookups.size());
		assertEquals(Set.of(KEY), lookups.get(0));
	}

	/**
	 * FDAW-277: a node uploaded with the export purl is keyed already and reads the vendored row like any keyed
	 * node, so the description's MANUAL supplier replaces the uploaded one (before option C it kept its own).
	 */
	@Test
	void anUploadedNodeCarryingTheExportPurlTakesTheDescriptionsSupplier() {
		rows.put(KEY, overlay(OverlayKind.VENDORED, "Acme", null, null));
		ObjectNode bom = bom();
		ObjectNode n = add(bom, "libdosecalc", "2.3").put("purl", VendoredIdentifier.exportPurl(KEY));
		n.putObject("supplier").put("name", "Uploaded");
		assertEquals(new Overlaid(1, 0, 1), apply(bom));
		assertEquals("{\"name\":\"Acme\"}", n.get("supplier").toString());
		assertEquals(VendoredIdentifier.exportPurl(KEY), n.get("purl").asText());
		assertTrue(lookups.get(0).contains(KEY));
	}

	/** FDAW-277: a vendored node's MANUAL description replaces the description the document states. */
	@Test
	void aVendoredNodesDescriptionReplacesTheDocumentsOwn() {
		rows.put(KEY, overlay(OverlayKind.VENDORED, null, null, "dose calculation"));
		ObjectNode bom = bom();
		ObjectNode n = add(bom, "libdosecalc", "2.3").put("description", "uploaded text");
		assertEquals(new Overlaid(1, 1, 1), apply(bom));
		assertEquals("dose calculation", n.get("description").asText());
	}
}
