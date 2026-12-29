/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.service.FlatComponents.Lifted;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-361 architecture-2 4.1: {@link FlatComponents#lift}, the FLAT structure of a JSON release SBOM export
 * (3.2 rules 1-10, the algorithm of 3.4).
 */
class FlatComponentsTest {

	/** The FDAW-298 shape: D holding n1 and n2, then R and R2; D's entry already names n1 and n2. */
	private static final String BASE = """
			{"bomFormat":"CycloneDX","specVersion":"1.6",
			 "metadata":{"component":{"bom-ref":"app-root","type":"application","name":"app","version":"1.0.0"}},
			 "components":[
			  {"bom-ref":"D","type":"library","name":"fx-dev","version":"1.0.0","purl":"pkg:npm/fx-dev@1.0.0",
			   "components":[
			    {"bom-ref":"n1","type":"library","name":"fx-dev-n1","version":"1.1.0","purl":"pkg:npm/fx-dev-n1@1.1.0"},
			    {"bom-ref":"n2","type":"library","name":"fx-dev-n2","version":"1.2.0","purl":"pkg:npm/fx-dev-n2@1.2.0"}]},
			  {"bom-ref":"R","type":"library","name":"fx-run","version":"2.0.0","purl":"pkg:npm/fx-run@2.0.0"},
			  {"bom-ref":"R2","type":"library","name":"fx-run-b","version":"3.1.0","purl":"pkg:npm/fx-run-b@3.1.0"}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D","R","R2"]},{"ref":"D","dependsOn":["n1","n2"]}]}""";

	private static final String DEEP = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[
			  {"bom-ref":"D","name":"D","components":[
			    {"bom-ref":"n1","name":"n1","components":[{"bom-ref":"n1a","name":"n1a"}]}]},
			  {"bom-ref":"R","name":"R"}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D","R"]}]}""";

	private static final String PARTIAL_ENTRY = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[
			  {"bom-ref":"D","name":"D","components":[{"bom-ref":"n1","name":"n1"},{"bom-ref":"n2","name":"n2"}]}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D"]},{"ref":"D","dependsOn":["n1"]}]}""";

	private static final String ENTRY_WITHOUT_DEPENDS_ON = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[
			  {"bom-ref":"D","name":"D","components":[{"bom-ref":"n1","name":"n1"},{"bom-ref":"n2","name":"n2"}]}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D"]},{"ref":"D"}]}""";

	private static final String EMPTY_ROOT_MEMBER = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app","components":[]}},
			 "components":[{"bom-ref":"D","name":"D"},{"bom-ref":"R","name":"R"}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D","R"]}]}""";

	private static final String NOTHING_NESTED_NO_DEPENDENCIES = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app",
			   "components":[{"bom-ref":"m1","name":"m1"}]}},
			 "components":[{"bom-ref":"D","name":"D"},{"bom-ref":"R","name":"R"}]}""";

	private static final String EMPTY_MEMBER = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[{"bom-ref":"D","name":"D"},{"bom-ref":"R","name":"R","components":[]}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D","R"]}]}""";

	/** FDAW-416 T-31: D holds n1 (with an empty list) and n2. */
	private static final String NESTED_EMPTY_MEMBER = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[
			  {"bom-ref":"D","name":"D","components":[{"bom-ref":"n1","name":"n1","components":[]},{"bom-ref":"n2","name":"n2"}]}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D"]}]}""";

	private static final String OBJECT_MEMBER = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[{"bom-ref":"D","name":"D"},{"bom-ref":"R","name":"R","components":{}}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D","R"]}]}""";

	private static final String KEYLESS = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[
			  {"bom-ref":"D","name":"D","components":[{"name":"keyless-child"}]},
			  {"name":"keyless-holder","components":[{"bom-ref":"k","name":"keyed-child"}]}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D"]}]}""";

	/** Fixture dup, the 3.4 table. */
	private static final String DUP = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[
			  {"bom-ref":"D","name":"D","components":[
			    {"bom-ref":"n1","name":"n1"},
			    {"bom-ref":"R","name":"R-copy","components":[{"bom-ref":"x","name":"x"}]},
			    {"bom-ref":"app-root","name":"root-copy","components":[{"bom-ref":"y","name":"y"}]},
			    {"bom-ref":"n1","name":"n1-copy"}]},
			  {"bom-ref":"R","name":"R"},
			  {"bom-ref":"R2","name":"R2","components":[]}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D","R","R2"]},{"ref":"D","dependsOn":["n1"]}]}""";

	private static final String TOP_LEVEL_TWICE = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[
			  {"bom-ref":"T","name":"T-first","components":[{"bom-ref":"c","name":"c"}]},
			  {"bom-ref":"T","name":"T-second"}],
			 "dependencies":[{"ref":"app-root","dependsOn":["T"]}]}""";

	private static final String ONE_PURL_TWO_REFS = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
			 "components":[
			  {"bom-ref":"D","name":"D","purl":"pkg:npm/fx-same@1.0.0",
			   "components":[{"bom-ref":"D-again","name":"D","purl":"pkg:npm/fx-same@1.0.0"}]}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D"]}]}""";

	private static final String TOOLS_AND_SERVICES = """
			{"metadata":{"component":{"bom-ref":"app-root","name":"app"},
			   "tools":{"components":[{"bom-ref":"tool","name":"tool",
			     "components":[{"bom-ref":"tool-part","name":"tool-part"}]}]}},
			 "components":[{"bom-ref":"D","name":"D","components":[{"bom-ref":"n1","name":"n1"}]}],
			 "services":[{"bom-ref":"svc","name":"svc","services":[{"bom-ref":"svc-inner","name":"svc-inner"}]}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D"]},{"ref":"D","dependsOn":["n1"]}]}""";

	private static JsonNode doc(String text) {
		return Utils.OM.readTree(text);
	}

	private static JsonNode resource(String name) throws Exception {
		try (InputStream in = FlatComponentsTest.class.getResourceAsStream("/flat-export/" + name)) {
			return Utils.OM.readTree(in);
		}
	}

	private static List<String> refs(JsonNode bom) {
		List<String> out = new ArrayList<>();
		for (JsonNode c : bom.get("components")) {
			out.add(c.has("bom-ref") ? c.get("bom-ref").asText() : "<" + c.get("name").asText() + ">");
		}
		return out;
	}

	/**
	 * No component holds another: a components member is either absent or an empty array (FDAW-416 3.7 keeps an empty
	 * list, the reading of the harness filter in FDAW-416 4.4).
	 */
	private static void assertNothingNested(JsonNode bom) {
		for (JsonNode c : bom.get("components")) {
			JsonNode member = c.get("components");
			boolean holds = member != null && !(member.isArray() && member.isEmpty());
			assertFalse(holds, () -> "still holds components: " + c);
		}
	}

	private static final String MARK = "reliza:export:containmentDependsOn";

	/** The values of every containmentDependsOn entry of {@code component}, in order. */
	private static List<String> marks(JsonNode component) {
		List<String> out = new ArrayList<>();
		if (component.get("properties") instanceof ArrayNode properties) {
			for (JsonNode p : properties) {
				if (MARK.equals(p.path("name").asText(null))) {
					out.add(p.get("value").asText());
				}
			}
		}
		return out;
	}

	private static JsonNode top(JsonNode bom, String ref) {
		for (JsonNode c : bom.get("components")) {
			if (ref.equals(c.path("bom-ref").asText(null))) {
				return c;
			}
		}
		throw new AssertionError("no top-level " + ref);
	}

	/** Whether any node of {@code node} carries a containmentDependsOn entry. */
	private static boolean anyMark(JsonNode node) {
		if (node instanceof ObjectNode object && object.get("name") != null && MARK.equals(object.get("name").asText(null))) {
			return true;
		}
		for (JsonNode child : node) {
			if (anyMark(child)) {
				return true;
			}
		}
		return false;
	}

	private static JsonNode deps(String text) {
		return Utils.OM.readTree(text);
	}

	private static void assertDependencies(String expected, JsonNode bom) {
		assertEquals(deps(expected), bom.get("dependencies"));
	}

	@Test
	void aNestedComponentIsListedRightAfterItsHolder() {
		JsonNode bom = doc(BASE);
		JsonNode before = bom.deepCopy();
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(List.of("D", "n1", "n2", "R", "R2"), refs(bom));
		assertNothingNested(bom);
		assertEquals(before.get("dependencies"), bom.get("dependencies"));
		assertEquals(new Lifted(1, 2, 0, 0), lifted);
		assertEquals(before.get("metadata"), bom.get("metadata"));
	}

	@Test
	void eachMovedComponentKeepsEveryFieldAndIsMovedNotCopied() {
		JsonNode bom = doc(BASE);
		JsonNode n1 = bom.get("components").get(0).get("components").get(0);
		FlatComponents.lift(bom);
		assertSame(n1, bom.get("components").get(1));
		assertEquals(doc("""
				{"bom-ref":"n1","type":"library","name":"fx-dev-n1","version":"1.1.0","purl":"pkg:npm/fx-dev-n1@1.1.0"}"""),
				n1);
	}

	@Test
	void deepNestingIsLiftedInPreOrderAndEachLevelIsNamedUnderItsHolder() {
		JsonNode bom = doc(DEEP);
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(List.of("D", "n1", "n1a", "R"), refs(bom));
		assertNothingNested(bom);
		assertDependencies("""
				[{"ref":"app-root","dependsOn":["D","R"]},{"ref":"D","dependsOn":["n1"]},{"ref":"n1","dependsOn":["n1a"]}]""",
				bom);
		assertEquals(new Lifted(2, 2, 2, 0), lifted);
	}

	@Test
	void anExistingEntryGetsOnlyTheMissingChild() {
		JsonNode bom = doc(PARTIAL_ENTRY);
		Lifted lifted = FlatComponents.lift(bom);
		assertDependencies("""
				[{"ref":"app-root","dependsOn":["D"]},{"ref":"D","dependsOn":["n1","n2"]}]""", bom);
		assertEquals(1, lifted.edgesAdded());
		assertEquals(new Lifted(1, 2, 1, 0), lifted);
	}

	@Test
	void anEntryWithoutDependsOnGetsOne() {
		JsonNode bom = doc(ENTRY_WITHOUT_DEPENDS_ON);
		Lifted lifted = FlatComponents.lift(bom);
		assertDependencies("""
				[{"ref":"app-root","dependsOn":["D"]},{"ref":"D","dependsOn":["n1","n2"]}]""", bom);
		assertEquals(new Lifted(1, 2, 2, 0), lifted);
	}

	/**
	 * F-1, the score pin (architecture-2 3.9, acceptance 4.5 item 10): the release's own parts (m1, m2 under
	 * {@code metadata.component.components}) stay under the root, and the component set the scorer reads is the same
	 * before and after the lift. On the two resources the tester scores with {@code rearm bomutils score}
	 * (fda-premarket, ntia-2021, cisa-2026): both give input.components 4, fda-premarket NOT_READY 80, ntia-2021
	 * READY 100, cisa-2026 NOT_READY 76, reports identical apart from input.sha256.
	 */
	@Test
	void theRootsPartsStayUnderTheRootAndTheScorersSetIsUnchanged() throws Exception {
		JsonNode bom = resource("root-parts.cdx.json");
		JsonNode before = bom.deepCopy();
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(new Lifted(1, 2, 0, 0), lifted);
		assertEquals(resource("root-parts.flat.cdx.json"), bom);
		assertEquals(before.get("metadata").get("component"), bom.get("metadata").get("component"));
		assertEquals(2, bom.get("metadata").get("component").get("components").size());
		assertFalse(refs(bom).contains("m1"));
		assertFalse(refs(bom).contains("m2"));
		ScorerView view = scorerView(bom);
		assertEquals(scorerView(before), view);
		assertEquals(List.of("D", "n1", "n2", "R"), view.components().stream().map(c -> c.get("bom-ref").asText()).toList());
		assertEquals(List.of("app-root", "m1", "m2"), view.subjectRefs());

		// root-parts-no-entry: the same document without the D entry
		JsonNode noEntry = resource("root-parts.cdx.json");
		ArrayNode dependencies = (ArrayNode) noEntry.get("dependencies");
		for (int i = 0; i < dependencies.size(); i++) {
			if ("D".equals(dependencies.get(i).get("ref").asText())) {
				dependencies.remove(i);
				break;
			}
		}
		JsonNode noEntryBefore = noEntry.deepCopy();
		assertEquals(new Lifted(1, 2, 2, 0), FlatComponents.lift(noEntry));
		assertEquals(doc("""
				{"ref":"D","dependsOn":["n1","n2"]}"""), dependencies.get(dependencies.size() - 1));
		// FDAW-416 T-22: the no-entry half now carries the mark on D; the scorer view is compared without it
		assertEquals(List.of("[\"n1\",\"n2\"]"), marks(top(noEntry, "D")));
		assertEquals(scorerView(withoutMarks(noEntryBefore)), scorerView(withoutMarks(noEntry)));
		assertEquals(noEntryBefore.get("metadata"), noEntry.get("metadata"));
	}

	@Test
	void anEmptyComponentsMemberOnTheRootIsLeftAlone() {
		JsonNode bom = doc(EMPTY_ROOT_MEMBER);
		JsonNode before = bom.deepCopy();
		assertSame(Lifted.NONE, FlatComponents.lift(bom));
		assertEquals(before, bom);
		assertTrue(bom.get("metadata").get("component").has("components"));
	}

	@Test
	void aDocumentWithNothingNestedIsLeftUntouched() {
		JsonNode bom = doc(NOTHING_NESTED_NO_DEPENDENCIES);
		JsonNode before = bom.deepCopy();
		Lifted lifted = FlatComponents.lift(bom);
		assertSame(Lifted.NONE, lifted);
		assertFalse(lifted.changed());
		assertEquals(before, bom);
		assertFalse(bom.has("dependencies"));
	}

	@Test
	void aNonObjectOrADocumentWithoutComponentsIsLeftUntouched() {
		assertSame(Lifted.NONE, FlatComponents.lift(null));
		assertSame(Lifted.NONE, FlatComponents.lift(doc("[1,2]")));
		JsonNode noComponents = doc("""
				{"metadata":{"component":{"bom-ref":"app-root","components":[{"bom-ref":"m1"}]}}}""");
		JsonNode before = noComponents.deepCopy();
		assertSame(Lifted.NONE, FlatComponents.lift(noComponents));
		assertEquals(before, noComponents);
	}

	/** FDAW-416 T-31 (3.7): an empty components list under a component is left as it is: no edit, no mark. */
	@Test
	void anEmptyComponentsMemberUnderAComponentIsLeftAlone() {
		JsonNode bom = doc(EMPTY_MEMBER);
		JsonNode before = bom.deepCopy();
		Lifted lifted = FlatComponents.lift(bom);
		assertSame(Lifted.NONE, lifted);
		assertFalse(lifted.changed());
		assertEquals(before, bom);
		assertTrue(bom.get("components").get(1).has("components"));
		assertFalse(anyMark(bom));
	}

	/** FDAW-416 T-31: a moved child keeps its empty list at the top level; its holder loses its non-empty one. */
	@Test
	void aMovedChildKeepsItsEmptyComponentsList() {
		JsonNode bom = doc(NESTED_EMPTY_MEMBER);
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(List.of("D", "n1", "n2"), refs(bom));
		assertFalse(bom.get("components").get(0).has("components"));
		assertEquals(doc("[]"), bom.get("components").get(1).get("components"));
		assertNothingNested(bom);
		assertEquals(new Lifted(1, 2, 2, 0), lifted);
		assertEquals(List.of("[\"n1\",\"n2\"]"), marks(top(bom, "D")));
	}

	@Test
	void aComponentsMemberThatIsNotAnArrayIsRemoved() {
		JsonNode bom = doc(OBJECT_MEMBER);
		JsonNode before = bom.deepCopy();
		Lifted lifted = FlatComponents.lift(bom);
		assertFalse(bom.get("components").get(1).has("components"));
		assertEquals(before.get("dependencies"), bom.get("dependencies"));
		assertEquals(new Lifted(1, 0, 0, 0), lifted);
	}

	@Test
	void aComponentWithoutBomRefIsLiftedWithoutAnEdge() {
		JsonNode bom = doc(KEYLESS);
		JsonNode before = bom.deepCopy();
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(List.of("D", "<keyless-child>", "<keyless-holder>", "k"), refs(bom));
		assertNothingNested(bom);
		assertEquals(before.get("dependencies"), bom.get("dependencies"));
		assertEquals(new Lifted(2, 2, 0, 0), lifted);
	}

	@Test
	void aRepeatedBomRefIsServedOnceAndGetsNoEdge() {
		JsonNode bom = doc(DUP);
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(List.of("D", "n1", "x", "y", "R", "R2"), refs(bom));
		assertEquals("R", bom.get("components").get(4).get("name").asText());
		assertEquals("n1", bom.get("components").get(1).get("name").asText());
		assertNothingNested(bom);
		assertDependencies("""
				[{"ref":"app-root","dependsOn":["D","R","R2","y"]},{"ref":"D","dependsOn":["n1"]},{"ref":"R","dependsOn":["x"]}]""",
				bom);
		// FDAW-416 3.7 (functional review F-6): R2 keeps its empty list, so three members are removed, not four
		assertEquals(doc("[]"), bom.get("components").get(5).get("components"));
		assertEquals(new Lifted(3, 3, 2, 3), lifted);
		// FDAW-416 3.10: R (the first top-level R) is marked for x; the release node is never marked for y
		assertEquals(List.of("[\"x\"]"), marks(bom.get("components").get(4)));
		assertEquals(List.of(), marks(top(bom, "D")));
		assertFalse(anyMark(bom.get("metadata")));
	}

	@Test
	void aTopLevelComponentIsNeverDropped() {
		JsonNode bom = doc(TOP_LEVEL_TWICE);
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(List.of("T", "c", "T"), refs(bom));
		assertEquals("T-first", bom.get("components").get(0).get("name").asText());
		assertEquals("T-second", bom.get("components").get(2).get("name").asText());
		assertDependencies("""
				[{"ref":"app-root","dependsOn":["T"]},{"ref":"T","dependsOn":["c"]}]""", bom);
		assertEquals(0, lifted.duplicatesDropped());
		assertEquals(new Lifted(1, 1, 1, 0), lifted);
	}

	@Test
	void twoComponentsWithOnePurlAndTwoBomRefsBothStay() {
		JsonNode bom = doc(ONE_PURL_TWO_REFS);
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(List.of("D", "D-again"), refs(bom));
		assertEquals(bom.get("components").get(0).get("purl"), bom.get("components").get(1).get("purl"));
		assertDependencies("""
				[{"ref":"app-root","dependsOn":["D"]},{"ref":"D","dependsOn":["D-again"]}]""", bom);
		assertEquals(new Lifted(1, 1, 1, 0), lifted);
	}

	@Test
	void toolsAndServicesAreNotTouched() {
		JsonNode bom = doc(TOOLS_AND_SERVICES);
		JsonNode before = bom.deepCopy();
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(new Lifted(1, 1, 0, 0), lifted);
		assertEquals(List.of("D", "n1"), refs(bom));
		assertEquals(before.get("metadata"), bom.get("metadata"));
		assertEquals("tool-part",
				bom.get("metadata").get("tools").get("components").get(0).get("components").get(0).get("bom-ref").asText());
		assertEquals(before.get("services"), bom.get("services"));
		assertEquals("svc-inner", bom.get("services").get(0).get("services").get(0).get("bom-ref").asText());
	}

	@Test
	void aVeryDeepChainDoesNotOverflowTheStack() {
		int depth = 20_000;
		ObjectNode bom = Utils.OM.createObjectNode();
		ArrayNode top = bom.putArray("components");
		ObjectNode holder = top.addObject();
		holder.put("bom-ref", "c0");
		for (int i = 1; i < depth; i++) {
			ObjectNode child = holder.putArray("components").addObject();
			child.put("bom-ref", "c" + i);
			holder = child;
		}
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(depth - 1, lifted.moved());
		assertEquals(depth - 1, lifted.membersRemoved());
		assertEquals(depth - 1, lifted.edgesAdded());
		JsonNode components = bom.get("components");
		assertEquals(depth, components.size());
		for (int i = 0; i < depth; i++) {
			assertEquals("c" + i, components.get(i).get("bom-ref").asText());
			assertFalse(components.get(i).has("components"));
		}
		assertEquals(depth - 1, bom.get("dependencies").size());
	}

	@Test
	void noEntryGetsASecondRefAndEveryDependsOnValueIsDeclared() throws Exception {
		List<JsonNode> fixtures = new ArrayList<>();
		for (String text : List.of(BASE, DEEP, PARTIAL_ENTRY, ENTRY_WITHOUT_DEPENDS_ON, EMPTY_ROOT_MEMBER, EMPTY_MEMBER,
				OBJECT_MEMBER, KEYLESS, DUP, TOP_LEVEL_TWICE, ONE_PURL_TWO_REFS, TOOLS_AND_SERVICES)) {
			fixtures.add(doc(text));
		}
		fixtures.add(resource("root-parts.cdx.json"));
		for (JsonNode bom : fixtures) {
			FlatComponents.lift(bom);
			Set<String> declared = new HashSet<>();
			collectRefs(bom.get("metadata").get("component"), declared);
			for (JsonNode c : bom.get("components")) {
				collectRefs(c, declared);
			}
			Set<String> seen = new HashSet<>();
			for (JsonNode entry : bom.get("dependencies")) {
				assertTrue(seen.add(entry.get("ref").asText()), () -> "second entry for " + entry + " in " + bom);
				if (entry.has("dependsOn")) {
					for (JsonNode value : entry.get("dependsOn")) {
						assertTrue(declared.contains(value.asText()), () -> "undeclared " + value + " in " + bom);
					}
				}
			}
		}
	}

	/** A copy of {@code bom} without any containmentDependsOn entry (an emptied properties array is removed). */
	private static JsonNode withoutMarks(JsonNode bom) {
		JsonNode copy = bom.deepCopy();
		for (JsonNode c : copy.get("components")) {
			if (c.get("properties") instanceof ArrayNode properties) {
				for (int i = properties.size() - 1; i >= 0; i--) {
					if (MARK.equals(properties.get(i).path("name").asText(null))) {
						properties.remove(i);
					}
				}
				if (properties.isEmpty()) {
					((ObjectNode) c).remove("properties");
				}
			}
		}
		return copy;
	}

	private static void collectRefs(JsonNode node, Set<String> into) {
		if (node == null) {
			return;
		}
		if (node.has("bom-ref")) {
			into.add(node.get("bom-ref").asText());
		}
		if (node.get("components") instanceof ArrayNode children) {
			for (JsonNode child : children) {
				collectRefs(child, into);
			}
		}
	}

	/** What rearm-cli's scorer reads (internal/bomscore/load_cdx.go :113-124, :175-198). */
	private record ScorerView(List<JsonNode> components, List<String> subjectRefs) {
	}

	/**
	 * Mirrors the scorer: the nodes under {@code components[]} at every depth in pre-order, each without its
	 * {@code components} member, and the subject refs: {@code metadata.component}'s bom-ref and every bom-ref under
	 * its {@code components}, pre-order.
	 */
	private static ScorerView scorerView(JsonNode bom) {
		List<JsonNode> components = new ArrayList<>();
		for (JsonNode c : bom.get("components")) {
			addComponents(c, components);
		}
		List<String> subjectRefs = new ArrayList<>();
		addSubjectRefs(bom.get("metadata").get("component"), subjectRefs);
		return new ScorerView(components, subjectRefs);
	}

	private static void addComponents(JsonNode node, List<JsonNode> into) {
		ObjectNode copy = (ObjectNode) node.deepCopy();
		copy.remove("components");
		into.add(copy);
		if (node.get("components") instanceof ArrayNode children) {
			for (JsonNode child : children) {
				addComponents(child, into);
			}
		}
	}

	private static void addSubjectRefs(JsonNode node, List<String> into) {
		if (node.has("bom-ref")) {
			into.add(node.get("bom-ref").asText());
		}
		if (node.get("components") instanceof ArrayNode children) {
			for (JsonNode child : children) {
				addSubjectRefs(child, into);
			}
		}
	}
}
