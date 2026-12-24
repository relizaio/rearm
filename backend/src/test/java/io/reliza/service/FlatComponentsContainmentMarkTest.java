/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.service.FlatComponents.KeptRecord;
import io.reliza.service.FlatComponents.Lifted;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-416 architecture-2 3.10, T-17 and T-18: the mark {@code reliza:export:containmentDependsOn} the FLAT lift writes
 * on each holder it added {@code dependsOn} values to, its fixed JSON encoding, and the keep and put-back helpers the
 * processed download uses.
 */
class FlatComponentsContainmentMarkTest {

	private static final String MARK = SupportBomInjector.CONTAINMENT_DEPENDS_ON_PROPERTY;

	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	private CapturingAppender logs;
	private Level savedLevel;

	private static Logger flatLogger() {
		return (Logger) LogManager.getLogger(FlatComponents.class);
	}

	@BeforeEach
	void attach() {
		logs = new CapturingAppender();
		logs.start();
		flatLogger().addAppender(logs);
		savedLevel = flatLogger().getLevel();
		flatLogger().setLevel(Level.ALL);
	}

	@AfterEach
	void detach() {
		flatLogger().setLevel(savedLevel);
		flatLogger().removeAppender(logs);
		logs.stop();
	}

	/** The WARN lines of skipped holders. */
	private long warns() {
		return logs.events.stream().filter(e -> e.getLevel() == Level.WARN
				&& e.getMessage().getFormattedMessage().startsWith("Flat lift:")).count();
	}

	private static JsonNode doc(String text) {
		return Utils.OM.readTree(text);
	}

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

	private static boolean isMark(JsonNode node) {
		return node instanceof ObjectNode o && o.get("name") != null && MARK.equals(o.get("name").asText(null));
	}

	private static int markCount(JsonNode node) {
		int n = isMark(node) ? 1 : 0;
		for (JsonNode child : node) {
			n += markCount(child);
		}
		return n;
	}

	/** What the reserved sweep does to the name: every entry removed from every properties array. */
	private static void sweep(JsonNode node) {
		if (node instanceof ObjectNode o && o.get("properties") instanceof ArrayNode properties) {
			for (int i = properties.size() - 1; i >= 0; i--) {
				if (isMark(properties.get(i))) {
					properties.remove(i);
				}
			}
		}
		for (JsonNode child : node) {
			sweep(child);
		}
	}

	private static List<String> dependsOn(JsonNode bom, String ref) {
		for (JsonNode e : bom.get("dependencies")) {
			if (ref.equals(e.get("ref").asText())) {
				List<String> out = new ArrayList<>();
				e.get("dependsOn").forEach(v -> out.add(v.asString()));
				return out;
			}
		}
		return List.of();
	}

	/** T-17: hostile bom-refs are encoded by the one fixed rule and read back exactly. */
	@Test
	void theMarkEncodesEveryBomRefExactly() {
		List<String> children = List.of("pkg:npm/b@2.0.0", "my comp", "a,b", "say \"hi\"", "c:\\x", "café-日本",
				"x\ud83d\ude00", "\tt", "\nn", "\ud800");
		ObjectNode bom = Utils.OM.createObjectNode();
		ObjectNode d = bom.putArray("components").addObject();
		d.put("bom-ref", "D");
		ArrayNode nested = d.putArray("components");
		for (String ref : children) {
			nested.addObject().put("bom-ref", ref);
		}
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(new Lifted(1, children.size(), children.size(), 0), lifted);
		List<String> values = marks(top(bom, "D"));
		assertEquals(1, values.size());
		String value = values.get(0);
		assertEquals("[\"pkg:npm/b@2.0.0\",\"my comp\",\"a,b\",\"say \\\"hi\\\"\",\"c:\\\\x\",\"café-日本\","
				+ "\"x\ud83d\ude00\",\"\\u0009t\",\"\\u000an\",\"\\ud800\"]", value);
		assertFalse(value.contains("\\/"));
		JsonNode parsed = Utils.OM.readTree(value);
		assertTrue(parsed.isArray());
		List<String> read = new ArrayList<>();
		for (JsonNode v : parsed) {
			assertTrue(v.isString());
			read.add(v.asString());
		}
		assertEquals(children, read);
		assertEquals(dependsOn(bom, "D"), read);
	}

	/** T-17: the encoder alone, on edge cases: slash as itself, a C0 control, a lone low surrogate, DEL as itself. */
	@Test
	void theEncoderFollowsTheFixedRule() {
		assertEquals("[\"pkg:npm/b@2.0.0\",\"my comp\",\"a,b\",\"say \\\"hi\\\"\",\"c:\\\\x\",\"café-日本\"]",
				FlatComponents.encodeRefs(List.of("pkg:npm/b@2.0.0", "my comp", "a,b", "say \"hi\"", "c:\\x", "café-日本")));
		assertEquals("[\"a/b\",\"\\u001f\",\"\\udc00x\",\"\u007f\"]",
				FlatComponents.encodeRefs(List.of("a/b", "\u001f", "\udc00x", "\u007f")));
		assertEquals("[\"\\ud800\\ud800\ud83d\ude00\"]",
				FlatComponents.encodeRefs(List.of("\ud800\ud800\ud83d\ude00")));
		assertEquals("[]", FlatComponents.encodeRefs(List.of()));
	}

	/** T-18: an existing entry that already names n1: the mark lists only n2. */
	@Test
	void anExistingEdgeIsNotInTheMark() {
		JsonNode bom = doc("""
				{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
				 "components":[
				  {"bom-ref":"D","name":"D","components":[{"bom-ref":"n1","name":"n1"},{"bom-ref":"n2","name":"n2"}]}],
				 "dependencies":[{"ref":"app-root","dependsOn":["D"]},{"ref":"D","dependsOn":["n1"]}]}""");
		FlatComponents.lift(bom);
		assertEquals(List.of("[\"n2\"]"), marks(top(bom, "D")));
		assertEquals(1, markCount(bom));
	}

	/** T-18: deep nesting marks each holder for its own children. */
	@Test
	void eachHolderIsMarkedForItsOwnChildren() {
		JsonNode bom = doc("""
				{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
				 "components":[
				  {"bom-ref":"D","name":"D","components":[
				    {"bom-ref":"n1","name":"n1","components":[{"bom-ref":"n1a","name":"n1a"}]}]},
				  {"bom-ref":"R","name":"R"}],
				 "dependencies":[{"ref":"app-root","dependsOn":["D","R"]}]}""");
		FlatComponents.lift(bom);
		assertEquals(List.of("[\"n1\"]"), marks(top(bom, "D")));
		assertEquals(List.of("[\"n1a\"]"), marks(top(bom, "n1")));
		assertEquals(2, markCount(bom));
		assertEquals(0, warns());
	}

	/** T-18: properties absent (created), an array (appended last, supplier entry kept), an object (no mark, one WARN). */
	@Test
	void theMarkIsCreatedOrAppendedAndNeverOverwritesSupplierData() {
		JsonNode bom = doc("""
				{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
				 "components":[
				  {"bom-ref":"A","name":"A","components":[{"bom-ref":"a1","name":"a1"}]},
				  {"bom-ref":"B","name":"B","properties":[{"name":"supplier:x","value":"1"}],
				   "components":[{"bom-ref":"b1","name":"b1"}]},
				  {"bom-ref":"C","name":"C","properties":{"odd":"object"},"components":[{"bom-ref":"c1","name":"c1"}]}]}""");
		Lifted lifted = FlatComponents.lift(bom);
		assertEquals(new Lifted(3, 3, 3, 0), lifted);
		assertEquals(doc("""
				[{"name":"reliza:export:containmentDependsOn","value":"[\\"a1\\"]"}]"""), top(bom, "A").get("properties"));
		assertEquals(doc("""
				[{"name":"supplier:x","value":"1"},{"name":"reliza:export:containmentDependsOn","value":"[\\"b1\\"]"}]"""),
				top(bom, "B").get("properties"));
		assertEquals(doc("""
				{"odd":"object"}"""), top(bom, "C").get("properties"));
		assertEquals(List.of("c1"), dependsOn(bom, "C"));
		assertEquals(1, warns());
	}

	/** T-18: a child without a bom-ref and a holder without one get no edge and no mark; BASE gets none either. */
	@Test
	void noEdgeMeansNoMark() {
		JsonNode keyless = doc("""
				{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
				 "components":[
				  {"bom-ref":"D","name":"D","components":[{"name":"keyless-child"}]},
				  {"name":"keyless-holder","components":[{"bom-ref":"k","name":"keyed-child"}]}],
				 "dependencies":[{"ref":"app-root","dependsOn":["D"]}]}""");
		FlatComponents.lift(keyless);
		assertEquals(0, markCount(keyless));
		JsonNode base = doc("""
				{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
				 "components":[
				  {"bom-ref":"D","name":"D","components":[{"bom-ref":"n1","name":"n1"},{"bom-ref":"n2","name":"n2"}]}],
				 "dependencies":[{"ref":"app-root","dependsOn":["D"]},{"ref":"D","dependsOn":["n1","n2"]}]}""");
		FlatComponents.lift(base);
		assertEquals(0, markCount(base));
		assertFalse(top(base, "D").has("properties"));
		assertEquals(0, warns());
	}

	/** T-18: a holder that is the release node's bom-ref (FDAW-361 rule 5) is not marked; the root is never edited. */
	@Test
	void theReleaseNodeIsNeverMarked() {
		JsonNode bom = doc("""
				{"metadata":{"component":{"bom-ref":"app-root","name":"app"}},
				 "components":[
				  {"bom-ref":"D","name":"D","components":[
				    {"bom-ref":"app-root","name":"root-copy","components":[{"bom-ref":"y","name":"y"}]}]}],
				 "dependencies":[{"ref":"app-root","dependsOn":["D"]}]}""");
		JsonNode metadata = bom.get("metadata").deepCopy();
		FlatComponents.lift(bom);
		assertEquals(metadata, bom.get("metadata"));
		assertEquals(List.of("D", "y"), dependsOn(bom, "app-root"));
		assertEquals(0, markCount(bom));
		assertEquals(1, warns());
	}

	/** 3.10: the keep and put-back helpers restore only top-level marks of the same nodes, once. */
	@Test
	void theKeptMarksArePutBackOnTheSameTopLevelComponents() {
		JsonNode bom = doc("""
				{"metadata":{"component":{"bom-ref":"app-root","properties":[{"name":"reliza:export:containmentDependsOn","value":"[]"}]}},
				 "components":[
				  {"bom-ref":"D","properties":[{"name":"s","value":"1"},{"name":"reliza:export:containmentDependsOn","value":"[\\"n1\\"]"}]},
				  {"bom-ref":"E","properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"e1\\"]"}]},
				  {"bom-ref":"F","properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"f1\\"]"}]},
				  {"bom-ref":"G","properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"g1\\"]"}],
				   "components":[{"bom-ref":"g1","properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"z\\"]"}]}]}]}""");
		List<KeptRecord> kept = FlatComponents.containmentRecordsOf(bom);
		assertEquals(4, kept.size());
		ObjectNode d = (ObjectNode) bom.get("components").get(0);
		ObjectNode e = (ObjectNode) bom.get("components").get(1);
		ObjectNode f = (ObjectNode) bom.get("components").get(2);
		ObjectNode g = (ObjectNode) bom.get("components").get(3);
		sweep(bom);
		e.remove("properties");
		f.set("properties", Utils.OM.createObjectNode());
		((ArrayNode) bom.get("components")).remove(3);
		assertEquals(2, FlatComponents.restoreContainmentRecords(bom, kept));
		assertEquals(doc("""
				[{"name":"s","value":"1"},{"name":"reliza:export:containmentDependsOn","value":"[\\"n1\\"]"}]"""), d.get("properties"));
		assertEquals(doc("""
				[{"name":"reliza:export:containmentDependsOn","value":"[\\"e1\\"]"}]"""), e.get("properties"));
		assertTrue(f.get("properties").isObject());
		assertEquals(0, markCount(g));
		assertEquals(0, markCount(bom.get("metadata")));
		// once only: a second call finds the marks present and adds nothing
		assertEquals(0, FlatComponents.restoreContainmentRecords(bom, kept));
		assertSame(kept.get(0).component(), d);
		assertEquals(List.of(), FlatComponents.containmentRecordsOf(doc("[1]")));
		assertEquals(List.of(), FlatComponents.containmentRecordsOf(doc("""
				{"components":{}}""")));
		assertEquals(0, FlatComponents.restoreContainmentRecords(bom, List.of()));
	}
}
