/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import tools.jackson.databind.JsonNode;

/**
 * What a release's own merged document states for the nodes of one row, before the overlay seam (FDAW-266
 * 3.2.1): the distinct licences, supplier names and descriptions of the nodes, each list in document order and
 * empty when the nodes carry none. A licence is the SPDX id, the name or the expression as the node states it.
 * The editors show these beside a person's overlay values as "In this release's SBOM". Pure and static.
 */
public record ComponentDocumentValues(List<String> licences, List<String> suppliers, List<String> descriptions) {

	/** No node, or nodes that state none of the three. */
	public static final ComponentDocumentValues NONE = new ComponentDocumentValues(List.of(), List.of(), List.of());

	/** Collects the values of nodes added in document order. */
	public static final class Collector {

		private final Set<String> licences = new LinkedHashSet<>();
		private final Set<String> suppliers = new LinkedHashSet<>();
		private final Set<String> descriptions = new LinkedHashSet<>();

		public Collector add(JsonNode node) {
			if (null == node || !node.isObject()) return this;
			JsonNode licenses = node.get("licenses");
			if (null != licenses && licenses.isArray()) {
				for (JsonNode entry : licenses) {
					JsonNode license = entry.get("license");
					String value = text(entry.get("expression"));
					if (null == value && null != license) {
						value = text(license.get("id"));
						if (null == value) value = text(license.get("name"));
					}
					if (null != value) licences.add(value);
				}
			}
			JsonNode supplier = node.get("supplier");
			if (null != supplier) {
				String name = text(supplier.get("name"));
				if (null != name) suppliers.add(name);
			}
			String description = text(node.get("description"));
			if (null != description) descriptions.add(description);
			return this;
		}

		public ComponentDocumentValues values() {
			return new ComponentDocumentValues(List.copyOf(licences), List.copyOf(suppliers), List.copyOf(descriptions));
		}
	}

	/** A text value as stated, or null when absent, not text, or blank. */
	private static String text(JsonNode value) {
		if (null == value || !value.isString()) return null;
		String s = value.asString();
		return s.isBlank() ? null : s;
	}

	/**
	 * The values of every row key of {@code bom}'s overlay nodes, resolved as the overlay injector resolves them
	 * ({@link OverlayBomInjector#nodesByRowKey}); a key no node resolves to is absent.
	 */
	public static Map<String, ComponentDocumentValues> byRowKey(JsonNode bom, UUID org,
			Function<String, String> rowKeyOf) {
		Map<String, ComponentDocumentValues> out = new LinkedHashMap<>();
		OverlayBomInjector.nodesByRowKey(bom, org, rowKeyOf).forEach((key, nodes) -> {
			Collector c = new Collector();
			nodes.forEach(c::add);
			out.put(key, c.values());
		});
		return out;
	}

	/** The GraphQL {@code ComponentDocumentValues} of this. */
	public Map<String, Object> toDto() {
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("licences", licences);
		dto.put("suppliers", suppliers);
		dto.put("descriptions", descriptions);
		return dto;
	}
}
