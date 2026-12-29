/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import io.reliza.model.ComponentClassification;
import io.reliza.model.DevClassifiedMode;
import io.reliza.model.SbomComponentOverlay;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The drop of DEV-classified components at the export seam (FDAW-20 3.8 item 5, FDAW-59 3.4), after the merge and
 * before the overlays fill. Pure and static, in two steps so the removed keys are known before the document is
 * edited: {@link #plan} reads only, {@link #remove} edits.
 *
 * <p>It visits the nodes {@link OverlayBomInjector#overlayNodes} visits (under {@code components[]} at any depth,
 * never {@code metadata.component}) except a {@code reliza:sbom:missing} node and a node stamped
 * {@code reliza:export:releaseNode} = {@code true}. A visited node whose component key maps, through
 * {@code rowKeyOf}, to an effective overlay with classification DEV is removed with its nested components (which are
 * not visited again); a keyless node is never classified. Dependency entries of removed refs go, and removed refs
 * leave every {@code dependsOn} and {@code provides} (rebom's rule, not re-evaluated transitively). Every copy of
 * {@link SupportBomInjector#DEV_CLASSIFIED_EXCLUDED_PROPERTY} and of
 * {@link SupportBomInjector#DEV_CLASSIFIED_INCLUDED_PROPERTY} is removed, then the count of removed nodes is
 * appended to {@code metadata.properties} when it is above zero.
 *
 * <p>{@link #include} (FDAW-280 3.3) is the other mode, for a release SBOM export that asked to list the DEV
 * components: it strips the forged copies of both names the same way, edits no node and no edge, and records how
 * many nodes of the planned subtrees the document lists in {@code reliza:export:devClassifiedIncluded}.
 */
public final class OverlayClassificationExclusion {

	/** What the drop will remove: the top nodes, in document order, and their row keys (distinct, document order). */
	public record Plan(List<ObjectNode> nodes, List<String> keys) {

		public static final Plan NONE = new Plan(List.of(), List.of());
	}

	/** What the drop removed: the row keys, and every node of the removed subtrees, counted once. */
	public record Excluded(List<String> keys, int nodes) {

		public static final Excluded NONE = new Excluded(List.of(), 0);
	}

	/** What the classification step did in a mode: the nodes left out, or the nodes listed although DEV. */
	public record DevClassified(DevClassifiedMode mode, int nodes) {}

	private static final Set<String> STATEMENT_NAMES = Set.of(SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY,
			SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY,
			SupportBomInjector.DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY);

	private OverlayClassificationExclusion() {}

	/**
	 * Reads only (FDAW-369 3.2, row 2): the names of every node of the planned subtrees, the top node and its nested
	 * components as {@link #remove} and {@link #include} count them, each from the node's string fields (the merged
	 * document's purls are already credential-stripped), through {@link ExclusionNames.NameList#of}.
	 */
	public static ExclusionNames.NameList namesOf(Plan plan) {
		List<ExclusionNames.RemovedComponent> names = new ArrayList<>();
		if (null != plan) {
			for (ObjectNode top : plan.nodes()) {
				List<ObjectNode> subtree = new ArrayList<>();
				subtree.add(top);
				SupportBomInjector.collectComponentNodes(top.get("components"), subtree);
				for (ObjectNode n : subtree) {
					names.add(new ExclusionNames.RemovedComponent(text(n, "group"), text(n, "name"), text(n, "version"),
							text(n, "purl")));
				}
			}
		}
		return ExclusionNames.NameList.of(names);
	}

	private static String text(ObjectNode node, String field) {
		JsonNode value = node.get(field);
		return null != value && value.isString() ? value.asString() : null;
	}

	/** Reads only: the top nodes a DEV classification removes and their row keys. */
	public static Plan plan(JsonNode bom, Function<String, String> rowKeyOf,
			Map<String, SbomComponentOverlay> effective) {
		if (null == bom || !bom.isObject()) return Plan.NONE;
		List<ObjectNode> nodes = new ArrayList<>();
		Set<String> keys = new LinkedHashSet<>();
		visit(bom.get("components"), rowKeyOf, effective, nodes, keys);
		return nodes.isEmpty() ? Plan.NONE : new Plan(List.copyOf(nodes), List.copyOf(keys));
	}

	private static void visit(JsonNode components, Function<String, String> rowKeyOf,
			Map<String, SbomComponentOverlay> effective, List<ObjectNode> nodes, Set<String> keys) {
		if (null == components || !components.isArray()) return;
		for (JsonNode c : components) {
			if (!c.isObject()) continue;
			ObjectNode node = (ObjectNode) c;
			String rowKey = classifiable(node) ? rowKeyOfNode(node, rowKeyOf) : null;
			if (null != rowKey && isDev(effective.get(rowKey))) {
				nodes.add(node);
				keys.add(rowKey);
				continue;
			}
			visit(node.get("components"), rowKeyOf, effective, nodes, keys);
		}
	}

	private static boolean classifiable(ObjectNode node) {
		return !OverlayBomInjector.carriesSbomMissing(node) && !SupportBomInjector.carriesReleaseNodeStamp(node);
	}

	private static String rowKeyOfNode(ObjectNode node, Function<String, String> rowKeyOf) {
		String key = SupportBomInjector.componentKey(node);
		return null == key ? null : rowKeyOf.apply(key);
	}

	private static boolean isDev(SbomComponentOverlay row) {
		return null != row && null != row.getRecordData()
				&& ComponentClassification.DEV == row.getRecordData().classification();
	}

	/** Edits {@code bom} in place: removes the planned nodes and their edges, then writes the count. */
	public static Excluded remove(JsonNode bom, Plan plan) {
		if (null == bom || !bom.isObject()) return Excluded.NONE;
		SupportBomInjector.stripPropertiesNamedEverywhere(bom, STATEMENT_NAMES);
		if (plan.nodes().isEmpty()) return Excluded.NONE;
		Set<ObjectNode> planned = Collections.newSetFromMap(new IdentityHashMap<>());
		planned.addAll(plan.nodes());
		List<ObjectNode> removed = new ArrayList<>();
		removeFrom(bom.get("components"), planned, removed);
		if (removed.isEmpty()) return Excluded.NONE;
		Set<String> refs = new LinkedHashSet<>();
		int count = 0;
		for (ObjectNode top : removed) {
			List<ObjectNode> subtree = new ArrayList<>();
			subtree.add(top);
			SupportBomInjector.collectComponentNodes(top.get("components"), subtree);
			count += subtree.size();
			for (ObjectNode n : subtree) {
				JsonNode ref = n.get("bom-ref");
				if (null != ref && ref.isTextual()) refs.add(ref.asText());
			}
		}
		dropEdges(bom.get("dependencies"), refs);
		SupportBomInjector.appendProperty(metadataOf((ObjectNode) bom),
				SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY, Integer.toString(count));
		return new Excluded(plan.keys(), count);
	}

	/**
	 * Edits only {@code metadata.properties} of {@code bom}: strips every copy of both statement names, then, when the
	 * plan is not empty, appends {@code reliza:export:devClassifiedIncluded} = the number of nodes of the planned
	 * subtrees (each top node plus its nested components, counted as {@link #remove} counts them). No component and
	 * no dependency entry changes.
	 *
	 * @return that number; 0 (and no property) for an empty plan
	 */
	public static int include(JsonNode bom, Plan plan) {
		if (null == bom || !bom.isObject()) return 0;
		SupportBomInjector.stripPropertiesNamedEverywhere(bom, STATEMENT_NAMES);
		if (plan.nodes().isEmpty()) return 0;
		int count = 0;
		for (ObjectNode top : plan.nodes()) {
			List<ObjectNode> subtree = new ArrayList<>();
			subtree.add(top);
			SupportBomInjector.collectComponentNodes(top.get("components"), subtree);
			count += subtree.size();
		}
		SupportBomInjector.appendProperty(metadataOf((ObjectNode) bom),
				SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY, Integer.toString(count));
		return count;
	}

	/** Removes every copy of the mark that arrived in a document; the seam alone writes it (FDAW-385). */
	public static void stripUnavailable(JsonNode bom) {
		if (null == bom || !bom.isObject()) return;
		SupportBomInjector.stripPropertiesNamedEverywhere(bom,
				Set.of(SupportBomInjector.DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY));
	}

	/** Marks a document whose classification step or overlay fill failed: no other statement of the step stays. */
	public static void markUnavailable(JsonNode bom) {
		if (null == bom || !bom.isObject()) return;
		SupportBomInjector.stripPropertiesNamedEverywhere(bom, STATEMENT_NAMES);
		SupportBomInjector.appendProperty(metadataOf((ObjectNode) bom),
				SupportBomInjector.DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY, "true");
	}

	/** Whether the document carries the mark in its own metadata. */
	public static boolean isUnavailable(JsonNode bom) {
		if (null == bom) return false;
		for (JsonNode p : bom.path("metadata").path("properties")) {
			if (SupportBomInjector.DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY.equals(p.path("name").asString(null))) return true;
		}
		return false;
	}

	private static ObjectNode metadataOf(ObjectNode root) {
		JsonNode metadata = root.get("metadata");
		return null != metadata && metadata.isObject() ? (ObjectNode) metadata : root.putObject("metadata");
	}

	private static void removeFrom(JsonNode components, Set<ObjectNode> planned, List<ObjectNode> removed) {
		if (null == components || !components.isArray()) return;
		Iterator<JsonNode> it = ((ArrayNode) components).iterator();
		List<Integer> drop = new ArrayList<>();
		int i = 0;
		while (it.hasNext()) {
			JsonNode c = it.next();
			if (c.isObject() && planned.contains(c)) {
				drop.add(i);
				removed.add((ObjectNode) c);
			} else {
				removeFrom(c.get("components"), planned, removed);
			}
			i++;
		}
		for (int j = drop.size() - 1; j >= 0; j--) ((ArrayNode) components).remove(drop.get(j));
	}

	private static void dropEdges(JsonNode dependencies, Set<String> refs) {
		if (null == dependencies || !dependencies.isArray() || refs.isEmpty()) return;
		ArrayNode deps = (ArrayNode) dependencies;
		for (int i = deps.size() - 1; i >= 0; i--) {
			JsonNode d = deps.get(i);
			JsonNode ref = null == d ? null : d.get("ref");
			if (null != ref && ref.isTextual() && refs.contains(ref.asText())) {
				deps.remove(i);
				continue;
			}
			if (null != d && d.isObject()) {
				dropRefs(d.get("dependsOn"), refs);
				dropRefs(d.get("provides"), refs);
			}
		}
	}

	private static void dropRefs(JsonNode array, Set<String> refs) {
		if (null == array || !array.isArray()) return;
		ArrayNode a = (ArrayNode) array;
		for (int i = a.size() - 1; i >= 0; i--) {
			JsonNode r = a.get(i);
			if (null != r && r.isTextual() && refs.contains(r.asText())) a.remove(i);
		}
	}
}
