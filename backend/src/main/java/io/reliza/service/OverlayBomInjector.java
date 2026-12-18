/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

import io.reliza.common.CdxLicenseUtil;
import io.reliza.common.VendoredIdentifier;
import io.reliza.model.OverlayKind;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.service.SupportBomInjector.ComponentSupportFacts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Applies the overlays to a merged document (FDAW-15 3.4), before the support injector. A pure tree edit
 * over the functions it is given. It keys a described keyless node and writes the standard fields by the fact
 * precedence of FDAW-266 D-2 (O-1 answered C): a person's MANUAL value wins over the document's for the
 * licence, the supplier and the description, so the node's licences, its supplier object (replaced by one that
 * holds the name only) and its description are replaced; a RULE supplier stays a gap filler, written only where
 * the node has no supplier name, url or contact. It never adds a node, reads or writes a {@code bom-ref}, or
 * writes a {@code reliza:} property. It runs after rebom's one strip pass, so nothing
 * sweeps what it writes: the supplier content rule of {@code SupportTextBounds} keeps the document's
 * {@code reliza:export:personalDataStripped} record true, and this class edits no value.
 */
public final class OverlayBomInjector {

	private static final String SBOM_MISSING_PROPERTY = "reliza:sbom:missing";

	/** What one pass did. */
	public record Overlaid(int nodesVisited, int vendoredKeyed, int fieldsFilled) {}

	private record Keyed(ObjectNode node, String rowKey) {}

	private OverlayBomInjector() {}

	/**
	 * The overlay key of a component key (F-1): the {@code canonical_purl} of the row the support resolver
	 * chose for it, or the key itself when it chose none. The fingerprint readers use the same mapping.
	 */
	public static Function<String, String> rowKeyOf(Map<String, ComponentSupportFacts> facts) {
		return key -> {
			ComponentSupportFacts f = facts.get(key);
			return null == f || null == f.component() ? key : f.component().getCanonicalPurl();
		};
	}

	/**
	 * Every node the overlay considers, in document order: under {@code components[]} at any depth, without
	 * {@code metadata.component} (the release's own node). A {@code reliza:sbom:missing} node is walked only
	 * when it is a vendored candidate (FDAW-98 REQ-138): a marked node with a key stays out, as before.
	 */
	public static List<ObjectNode> overlayNodes(JsonNode bom) {
		if (null == bom || !bom.isObject()) return List.of();
		List<ObjectNode> all = new ArrayList<>();
		SupportBomInjector.collectComponentNodes(bom.get("components"), all);
		return all.stream().filter(n -> !carriesSbomMissing(n) || VendoredIdentifier.candidate(n)).toList();
	}

	/**
	 * The row keys of every overlay node, in document order, distinct: a keyed node's {@code rowKeyOf} its key, a
	 * keyless node's minted vendored key when it has one (FDAW-59 3.4). Exactly the keys {@link #apply} looks up.
	 */
	public static Set<String> rowKeysOf(JsonNode bom, UUID org, Function<String, String> rowKeyOf) {
		Set<String> rowKeys = new LinkedHashSet<>();
		keyed(overlayNodes(bom), org, rowKeyOf).forEach(k -> rowKeys.add(k.rowKey()));
		return rowKeys;
	}

	/**
	 * The overlay nodes of {@code bom} grouped by the row key {@link #apply} looks each one up by, keys and nodes in
	 * document order (FDAW-266 3.2.1: the nodes whose values the editors show beside a row's overlay).
	 */
	public static Map<String, List<ObjectNode>> nodesByRowKey(JsonNode bom, UUID org, Function<String, String> rowKeyOf) {
		Map<String, List<ObjectNode>> out = new LinkedHashMap<>();
		keyed(overlayNodes(bom), org, rowKeyOf).forEach(k -> out.computeIfAbsent(k.rowKey(), x -> new ArrayList<>())
				.add(k.node()));
		return out;
	}

	// A list, not a map: two nodes of one name and version are equal JsonNodes, and each is filled.
	private static List<Keyed> keyed(List<ObjectNode> nodes, UUID org, Function<String, String> rowKeyOf) {
		List<Keyed> keyed = new ArrayList<>();
		for (ObjectNode node : nodes) {
			String key = SupportBomInjector.componentKey(node);
			String rowKey = null != key ? rowKeyOf.apply(key)
					: VendoredIdentifier.ofNode(org, node).map(VendoredIdentifier.Vendored::key).orElse(null);
			if (null != rowKey) keyed.add(new Keyed(node, rowKey));
		}
		return keyed;
	}

	/**
	 * Edits {@code bom} in place. {@code lookup} is called once, with the mapped keys, and answers the effective
	 * rows by key; {@code manualSupplier} says which row keys' effective supplier is a MANUAL value
	 * ({@link OverlayResolution#manualSupplierKeys}), the others' being a RULE value. {@code fieldsFilled} counts the
	 * fields the pass changed: a MANUAL value the node already states exactly is not counted.
	 */
	public static Overlaid apply(JsonNode bom, UUID org, Function<String, String> rowKeyOf,
			Function<Set<String>, Map<String, SbomComponentOverlay>> lookup, Predicate<String> manualSupplier) {
		List<ObjectNode> nodes = overlayNodes(bom);
		List<Keyed> keyed = keyed(nodes, org, rowKeyOf);
		if (keyed.isEmpty()) return new Overlaid(nodes.size(), 0, 0);
		Set<String> rowKeys = new LinkedHashSet<>();
		keyed.forEach(k -> rowKeys.add(k.rowKey()));
		Map<String, SbomComponentOverlay> rows = lookup.apply(rowKeys);

		int vendoredKeyed = 0;
		int fieldsFilled = 0;
		for (Keyed k : keyed) {
			ObjectNode node = k.node();
			SbomComponentOverlay row = rows.get(k.rowKey());
			if (null == row) continue;
			if (null == SupportBomInjector.componentKey(node)) {
				if (OverlayKind.VENDORED != row.getKind()) continue;
				node.put("purl", VendoredIdentifier.exportPurl(k.rowKey()));
				vendoredKeyed++;
			}
			fieldsFilled += fill(node, row.getRecordData(), manualSupplier.test(k.rowKey()));
		}
		return new Overlaid(nodes.size(), vendoredKeyed, fieldsFilled);
	}

	private static int fill(ObjectNode node, SbomComponentOverlayData data, boolean manualSupplier) {
		int filled = 0;
		if (null != data.supplier()) {
			ObjectNode supplier = node.objectNode().put("name", data.supplier());
			if (manualSupplier) {
				if (replaced(node, "supplier", supplier)) filled++;
			} else if (supplierEmpty(node.get("supplier"))) {
				node.set("supplier", supplier);
				filled++;
			}
		}
		// Only a MANUAL row carries a licence or a description (a RULE row never does), so both replace.
		if (null != data.licence() && replaced(node, "licenses", licensesOf(node, data.licence()))) filled++;
		if (null != data.description() && replaced(node, "description", node.stringNode(data.description()))) filled++;
		return filled;
	}

	/**
	 * Whether {@code node}'s supplier is exactly the name-only object {@link #apply} writes for {@code supplier}
	 * (FDAW-21 3.3, F-2): the value snapshot's test of whether the pinned SBOM carries an overlay supplier.
	 */
	public static boolean carriesSupplier(JsonNode node, String supplier) {
		if (null == node || !node.isObject() || null == supplier) return false;
		return ((ObjectNode) node).objectNode().put("name", supplier).equals(node.get("supplier"));
	}

	/** The licences array of a stored licence: one listed SPDX id as {@code license.id}, anything else as an expression. */
	private static ArrayNode licensesOf(ObjectNode node, String licence) {
		ArrayNode licenses = node.arrayNode();
		Optional<String> id = CdxLicenseUtil.canonicalSpdxId(licence);
		if (id.isPresent()) licenses.addObject().putObject("license").put("id", id.get());
		else licenses.addObject().put("expression", licence);
		return licenses;
	}

	/** Sets {@code field} to {@code value} unless the node already holds exactly that; true when it changed. */
	private static boolean replaced(ObjectNode node, String field, JsonNode value) {
		if (value.equals(node.get(field))) return false;
		node.set(field, value);
		return true;
	}

	private static boolean absent(JsonNode field) {
		return null == field || field.isNull();
	}

	private static boolean supplierEmpty(JsonNode supplier) {
		if (absent(supplier)) return true;
		if (!supplier.isObject()) return false;
		JsonNode name = supplier.get("name");
		boolean blankName = absent(name) || (name.isTextual() && name.asText().isBlank());
		return blankName && emptyOrAbsent(supplier.get("url")) && emptyOrAbsent(supplier.get("contact"));
	}

	private static boolean emptyOrAbsent(JsonNode field) {
		return absent(field) || (field.isArray() && field.isEmpty());
	}

	static boolean carriesSbomMissing(JsonNode node) {
		JsonNode properties = node.get("properties");
		if (null == properties || !properties.isArray()) return false;
		for (JsonNode p : properties) {
			JsonNode name = p.get("name");
			if (null != name && SBOM_MISSING_PROPERTY.equals(name.asText())) return true;
		}
		return false;
	}
}
