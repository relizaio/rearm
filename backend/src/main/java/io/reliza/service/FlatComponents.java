/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-361 and FDAW-416: the FLAT structure of a JSON release SBOM export and of a publication (TEA aggregate, FDA
 * package SBOM) (FDAW-361 architecture-2 3.2).
 *
 * <p>Every inventory component (the {@code components[]} array and everything nested in it) is
 * served at the top level, in pre-order: each top-level component stays where it is and is followed
 * by the components it held, depth-first, in their order. Each moved component keeps every field and
 * is named under its holder in {@code dependencies} (an entry is added or extended only where the
 * graph did not already say so; nothing is removed from the graph). {@code metadata.component} and
 * its own {@code components} (the release's own parts) are not read, moved or edited, nor is
 * {@code metadata.tools}. A document in which nothing under {@code components[]} carries a {@code components}
 * member that is a non-empty array or not an array is left untouched.
 *
 * <p>FDAW-416 3.10: on each holder the lift appended {@code dependsOn} values to, the first top-level component with
 * the holder's bom-ref gets one property {@link SupportBomInjector#CONTAINMENT_DEPENDS_ON_PROPERTY} whose value is a
 * JSON array of strings (written by {@link #encodeRefs}, no library) naming exactly those values, in append order.
 * A holder no top-level component carries (the release node), or whose {@code properties} is not an array, is not
 * marked; those are counted and logged once per lift. {@link #containmentRecordsOf} and
 * {@link #restoreContainmentRecords} let the processed download of a document ReARM made put its own marks back
 * after the reserved sweep.
 *
 * <p>The walk is iterative with an explicit deque, O(n) time and memory and no recursion: the tree
 * comes from uploaded SBOMs.
 */
final class FlatComponents {

	private static final Logger log = LoggerFactory.getLogger(FlatComponents.class);

	private static final String COMPONENTS = "components";
	private static final String BOM_REF = "bom-ref";
	private static final String DEPENDENCIES = "dependencies";
	private static final String REF = "ref";
	private static final String DEPENDS_ON = "dependsOn";
	private static final String PROPERTIES = "properties";
	private static final String NAME = "name";
	private static final String VALUE = "value";

	private FlatComponents() {
	}

	/**
	 * What one lift did: components members removed under components[] (a non-empty array or not an array; an empty
	 * array is left as it is, FDAW-416 3.7), components moved up and served, dependsOn values added, defensive
	 * duplicates not served.
	 */
	record Lifted(int membersRemoved, int moved, int edgesAdded, int duplicatesDropped) {
		static final Lifted NONE = new Lifted(0, 0, 0, 0);

		/** True exactly when the document was edited: a components member was removed. */
		boolean changed() {
			return membersRemoved > 0;
		}
	}

	private record Frame(JsonNode node, String holderRef, boolean isTop) {
	}

	/** One mark entry of a top-level component, captured before the reserved sweep (FDAW-416 3.10). */
	record KeptRecord(ObjectNode component, ObjectNode entry) {
	}

	/** Lifts in place; returns the counts. A non-object, or a document with nothing nested, is left untouched. */
	static Lifted lift(JsonNode bom) {
		if (!(bom instanceof ObjectNode doc)) {
			return Lifted.NONE;
		}
		JsonNode components = doc.get(COMPONENTS);
		if (!(components instanceof ArrayNode topLevel)) {
			return Lifted.NONE;
		}

		// Already served: the root's ref and every top-level ref, before the walk. The root's own parts
		// (metadata.component.components) are not read (3.2 rules 5 and 10).
		Set<String> served = new HashSet<>();
		JsonNode metadata = doc.get("metadata");
		if (metadata instanceof ObjectNode) {
			String rootRef = refOf(metadata.get("component"));
			if (rootRef != null) {
				served.add(rootRef);
			}
		}
		for (JsonNode top : topLevel) {
			String ref = refOf(top);
			if (ref != null) {
				served.add(ref);
			}
		}

		Map<String, List<String>> edges = new LinkedHashMap<>();
		ArrayNode out = doc.arrayNode();
		int membersRemoved = 0;
		int moved = 0;
		int duplicatesDropped = 0;

		Deque<Frame> stack = new ArrayDeque<>();
		for (JsonNode top : topLevel) {
			stack.push(new Frame(top, null, true));
			while (!stack.isEmpty()) {
				Frame frame = stack.pop();
				JsonNode node = frame.node();
				if (!(node instanceof ObjectNode object)) {
					out.add(node);
					continue;
				}
				String ref = refOf(object);
				boolean keep = frame.isTop() || ref == null || served.add(ref);
				if (keep) {
					out.add(object);
					if (!frame.isTop()) {
						moved++;
						if (ref != null && frame.holderRef() != null) {
							edges.computeIfAbsent(frame.holderRef(), k -> new ArrayList<>()).add(ref);
						}
					}
				} else {
					duplicatesDropped++;
				}
				JsonNode member = object.get(COMPONENTS);
				// FDAW-416 3.7: an empty array is left as it is; a non-empty array or any other value is removed
				if (object.has(COMPONENTS) && !(member instanceof ArrayNode emptyCheck && emptyCheck.isEmpty())) {
					JsonNode children = object.remove(COMPONENTS);
					membersRemoved++;
					if (children instanceof ArrayNode childArray && !childArray.isEmpty()) {
						for (int i = childArray.size() - 1; i >= 0; i--) {
							stack.push(new Frame(childArray.get(i), ref, false));
						}
					}
				}
			}
		}

		if (membersRemoved == 0) {
			return Lifted.NONE;
		}
		doc.set(COMPONENTS, out);

		int edgesAdded = edges.isEmpty() ? 0 : addEdges(doc, edges);
		return new Lifted(membersRemoved, moved, edgesAdded, duplicatesDropped);
	}

	private static int addEdges(ObjectNode doc, Map<String, List<String>> edges) {
		JsonNode existing = doc.get(DEPENDENCIES);
		ArrayNode dependencies;
		if (existing == null || existing.isNull() || existing.isMissingNode()) {
			dependencies = doc.putArray(DEPENDENCIES);
		} else if (existing instanceof ArrayNode array) {
			dependencies = array;
		} else {
			log.warn("Flat export: dependencies is not an array, {} containment edges not added",
					edges.values().stream().mapToInt(List::size).sum());
			return 0;
		}

		Map<String, ObjectNode> entries = new HashMap<>();
		for (JsonNode entry : dependencies) {
			if (entry instanceof ObjectNode object) {
				String ref = textOf(object.get(REF));
				if (ref != null) {
					entries.putIfAbsent(ref, object);
				}
			}
		}

		int edgesAdded = 0;
		Map<String, List<String>> addedByHolder = new LinkedHashMap<>();
		for (Map.Entry<String, List<String>> holder : edges.entrySet()) {
			ObjectNode entry = entries.get(holder.getKey());
			if (entry == null) {
				entry = dependencies.addObject();
				entry.put(REF, holder.getKey());
				entry.putArray(DEPENDS_ON);
				entries.put(holder.getKey(), entry);
			}
			ArrayNode dependsOn;
			if (entry.get(DEPENDS_ON) instanceof ArrayNode array) {
				dependsOn = array;
			} else {
				dependsOn = entry.putArray(DEPENDS_ON);
			}
			Set<String> present = new HashSet<>();
			for (JsonNode value : dependsOn) {
				String text = textOf(value);
				if (text != null) {
					present.add(text);
				}
			}
			for (String child : holder.getValue()) {
				if (present.add(child)) {
					dependsOn.add(child);
					edgesAdded++;
					addedByHolder.computeIfAbsent(holder.getKey(), k -> new ArrayList<>()).add(child);
				}
			}
		}
		if (!addedByHolder.isEmpty()) {
			mark(doc, addedByHolder);
		}
		return edgesAdded;
	}

	/**
	 * FDAW-416 3.10: one {@code reliza:export:containmentDependsOn} entry per holder on the first top-level component
	 * with the holder's bom-ref, appended last to its {@code properties} (created when absent or null). No target, or
	 * a {@code properties} that is not an array, leaves the holder unmarked; those are logged once.
	 */
	private static void mark(ObjectNode doc, Map<String, List<String>> addedByHolder) {
		Map<String, ObjectNode> firstTop = new HashMap<>();
		if (doc.get(COMPONENTS) instanceof ArrayNode top) {
			for (JsonNode c : top) {
				String ref = refOf(c);
				if (ref != null) {
					firstTop.putIfAbsent(ref, (ObjectNode) c);
				}
			}
		}
		int skipped = 0;
		for (Map.Entry<String, List<String>> holder : addedByHolder.entrySet()) {
			ObjectNode target = firstTop.get(holder.getKey());
			if (target == null) {
				skipped++;
				continue;
			}
			JsonNode properties = target.get(PROPERTIES);
			ArrayNode array;
			if (properties == null || properties.isNull()) {
				array = target.putArray(PROPERTIES);
			} else if (properties instanceof ArrayNode existing) {
				array = existing;
			} else {
				skipped++;
				continue;
			}
			ObjectNode entry = array.addObject();
			entry.put(NAME, SupportBomInjector.CONTAINMENT_DEPENDS_ON_PROPERTY);
			entry.put(VALUE, encodeRefs(holder.getValue()));
		}
		if (skipped > 0) {
			log.warn("Flat lift: {} holders not marked (no top-level component carries the holder's bom-ref, or its properties is not an array)",
					skipped);
		}
	}

	/**
	 * FDAW-416 3.10: the JSON array of strings, by one fixed rule and no library: {@code "} and {@code \} escaped,
	 * U+0000 to U+001F and lone surrogates as a lower-case backslash-u escape with four hex digits, every other character (a valid surrogate
	 * pair included) as itself; no spaces.
	 */
	static String encodeRefs(List<String> refs) {
		StringBuilder out = new StringBuilder("[");
		for (int r = 0; r < refs.size(); r++) {
			if (r > 0) {
				out.append(',');
			}
			String ref = refs.get(r);
			out.append('"');
			for (int i = 0; i < ref.length(); i++) {
				char c = ref.charAt(i);
				if (c == '"') {
					out.append("\\\"");
				} else if (c == '\\') {
					out.append("\\\\");
				} else if (c < 0x20) {
					appendUnicodeEscape(out, c);
				} else if (Character.isHighSurrogate(c)) {
					if (i + 1 < ref.length() && Character.isLowSurrogate(ref.charAt(i + 1))) {
						out.append(c).append(ref.charAt(++i));
					} else {
						appendUnicodeEscape(out, c);
					}
				} else if (Character.isLowSurrogate(c)) {
					appendUnicodeEscape(out, c);
				} else {
					out.append(c);
				}
			}
			out.append('"');
		}
		return out.append(']').toString();
	}

	private static void appendUnicodeEscape(StringBuilder out, char c) {
		String hex = Integer.toHexString(c);
		out.append("\\u");
		for (int pad = hex.length(); pad < 4; pad++) {
			out.append('0');
		}
		out.append(hex);
	}

	/**
	 * FDAW-416 3.10: every {@code reliza:export:containmentDependsOn} entry (an object with that name) on an object of
	 * the top-level {@code components} array, in order; empty for a non-object document or a non-array
	 * {@code components}. Only the top level is read: the lift writes nowhere else.
	 */
	static List<KeptRecord> containmentRecordsOf(JsonNode bom) {
		List<KeptRecord> kept = new ArrayList<>();
		if (!(bom instanceof ObjectNode doc) || !(doc.get(COMPONENTS) instanceof ArrayNode top)) {
			return kept;
		}
		for (JsonNode c : top) {
			if (c instanceof ObjectNode component && component.get(PROPERTIES) instanceof ArrayNode properties) {
				for (JsonNode p : properties) {
					if (p instanceof ObjectNode entry && isMark(entry)) {
						kept.add(new KeptRecord(component, entry));
					}
				}
			}
		}
		return kept;
	}

	/**
	 * FDAW-416 3.10: puts the captured entries back, unchanged and last, on each captured component that is still an
	 * element of the served top-level {@code components} array (identity) and now holds no entry of that name;
	 * {@code properties} is created when absent or null, and a component whose {@code properties} is not an array is
	 * skipped. Returns the number of entries put back.
	 */
	static int restoreContainmentRecords(JsonNode bom, List<KeptRecord> kept) {
		if (kept == null || kept.isEmpty() || !(bom instanceof ObjectNode doc)
				|| !(doc.get(COMPONENTS) instanceof ArrayNode top)) {
			return 0;
		}
		Set<JsonNode> served = Collections.newSetFromMap(new IdentityHashMap<>());
		for (JsonNode c : top) {
			served.add(c);
		}
		Map<ObjectNode, List<ObjectNode>> byComponent = new IdentityHashMap<>();
		List<ObjectNode> order = new ArrayList<>();
		for (KeptRecord record : kept) {
			List<ObjectNode> entries = byComponent.get(record.component());
			if (entries == null) {
				entries = new ArrayList<>();
				byComponent.put(record.component(), entries);
				order.add(record.component());
			}
			entries.add(record.entry());
		}
		int restored = 0;
		int skipped = 0;
		for (ObjectNode component : order) {
			if (!served.contains(component)) {
				continue;
			}
			JsonNode properties = component.get(PROPERTIES);
			ArrayNode array;
			if (properties == null || properties.isNull()) {
				array = component.putArray(PROPERTIES);
			} else if (properties instanceof ArrayNode existing) {
				boolean present = false;
				for (JsonNode p : existing) {
					if (p instanceof ObjectNode entry && isMark(entry)) {
						present = true;
						break;
					}
				}
				if (present) {
					continue;
				}
				array = existing;
			} else {
				skipped++;
				continue;
			}
			for (ObjectNode entry : byComponent.get(component)) {
				array.add(entry);
				restored++;
			}
		}
		log.debug("Containment records put back: {}, components skipped (properties not an array): {}", restored,
				skipped);
		return restored;
	}

	private static boolean isMark(ObjectNode entry) {
		return SupportBomInjector.CONTAINMENT_DEPENDS_ON_PROPERTY.equals(textOf(entry.get(NAME)));
	}

	/** The textual non-empty bom-ref of an object node, else null. */
	private static String refOf(JsonNode node) {
		if (!(node instanceof ObjectNode)) {
			return null;
		}
		return textOf(node.get(BOM_REF));
	}

	private static String textOf(JsonNode node) {
		if (node == null || !node.isString()) {
			return null;
		}
		String text = node.asString();
		return text.isEmpty() ? null : text;
	}
}
