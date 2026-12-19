/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * What a merged SBOM records of the dependency links ReARM inferred (FDAW-160 3.3). Pure. rebom's merge writes
 * {@link SupportBomInjector#DEPENDENCIES_INFERRED_PROPERTY} on each node it linked components under, and the count
 * {@link SupportBomInjector#ORPHAN_COMPONENTS_LINKED_PROPERTY} on the document; rebom removes an uploaded copy of the
 * node record, so what this reads is ReARM's own.
 */
public final class InferredDependencies {

	/** A value that counts: a positive decimal integer of at most nine digits. Anything else is ignored. */
	private static final Pattern POSITIVE = Pattern.compile("[1-9][0-9]{0,8}");
	/** The metadata count: a non-negative decimal integer of at most nine digits. */
	private static final Pattern NON_NEGATIVE = Pattern.compile("[0-9]{1,9}");

	/**
	 * One node whose dependency list ReARM made up: its label and its count. The label is the component text and the
	 * version as MissingInformationPartGenerator.row builds them ("group:name", or name, or group; then " " + version
	 * when there is one). Not a MissingInformationPartGenerator.Row: it carries no key and no reason.
	 */
	public record Node(String label, int linked) {}

	private static final Comparator<Node> LABEL_ORDER = Comparator.comparing(n -> n.label().toLowerCase(Locale.ROOT));

	private InferredDependencies() {}

	/**
	 * The nodes carrying DEPENDENCIES_INFERRED_PROPERTY with a positive integer value, collected metadata.component
	 * first, then components depth first in document order, then sorted stably by label lower-cased (Locale.ROOT). A
	 * node the SBOM lists twice is listed twice.
	 */
	public static List<Node> nodesOf(JsonNode sbom) {
		List<Node> out = new ArrayList<>();
		if (null == sbom || !sbom.isObject()) return out;
		JsonNode metadata = sbom.get("metadata");
		if (null != metadata && metadata.isObject()) visit(metadata.get("component"), out);
		walk(sbom.get("components"), out);
		out.sort(LABEL_ORDER);
		return List.copyOf(out);
	}

	/**
	 * The sum of nodesOf's counts (long, capped at Integer.MAX_VALUE) when some node carries the record; otherwise the
	 * metadata count reliza:export:orphanComponentsLinked when it is a non-negative integer; otherwise null.
	 */
	public static Integer linksOf(JsonNode sbom) {
		List<Node> nodes = nodesOf(sbom);
		if (!nodes.isEmpty()) {
			long sum = 0;
			for (Node n : nodes) sum += n.linked();
			return (int) Math.min(sum, Integer.MAX_VALUE);
		}
		if (null == sbom || !sbom.isObject()) return null;
		JsonNode metadata = sbom.get("metadata");
		if (null == metadata || !metadata.isObject()) return null;
		String value = propertyValue(metadata, SupportBomInjector.ORPHAN_COMPONENTS_LINKED_PROPERTY);
		return null != value && NON_NEGATIVE.matcher(value).matches() ? Integer.valueOf(value) : null;
	}

	private static void walk(JsonNode components, List<Node> out) {
		if (null == components || !components.isArray()) return;
		for (JsonNode c : components) visit(c, out);
	}

	private static void visit(JsonNode node, List<Node> out) {
		if (null == node || !node.isObject()) return;
		String value = propertyValue(node, SupportBomInjector.DEPENDENCIES_INFERRED_PROPERTY);
		if (null != value && POSITIVE.matcher(value).matches()) out.add(new Node(labelOf(node), Integer.parseInt(value)));
		walk(node.get("components"), out);
	}

	/** The first entry of {@code name} in the node's properties whose value is a string; null when none is. */
	private static String propertyValue(JsonNode node, String name) {
		JsonNode props = node.get("properties");
		if (null == props || !props.isArray()) return null;
		for (JsonNode p : props) {
			if (!p.isObject()) continue;
			JsonNode n = p.get("name");
			JsonNode v = p.get("value");
			if (null != n && n.isString() && name.equals(n.asString()) && null != v && v.isString()) return v.asString();
		}
		return null;
	}

	private static String labelOf(JsonNode n) {
		String group = text(n, "group");
		String name = text(n, "name");
		String component = null != group && null != name ? group + ":" + name : null != name ? name : group;
		String version = text(n, "version");
		String c = null == component ? "" : component;
		return null == version ? c : c + " " + version;
	}

	/** A string field, null when absent, not a string or blank. */
	private static String text(JsonNode node, String field) {
		JsonNode v = node.get(field);
		String s = null != v && v.isString() ? v.asString() : null;
		return null == s || s.isBlank() ? null : s;
	}
}
