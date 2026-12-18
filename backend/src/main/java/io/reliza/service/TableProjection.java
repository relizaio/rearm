/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.List;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What ReARM sends rebom to render a CSV or EXCEL export after the classification step (FDAW-280 3.4): one object per
 * top-level object entry of {@code components}, in order, holding only the members rebom's {@code bomToCsv} and
 * {@code bomToExcel} read, values copied unchanged. Those renderers list top-level components only, so the projection
 * renders the same rows as the full document while sending far less. Not a document anyone keeps.
 */
public final class TableProjection {

	/** The members the table renderers read. */
	static final List<String> MEMBERS = List.of("name", "group", "version", "purl", "author", "publisher", "licenses");

	private TableProjection() {}

	/** {@code {"components":[...]}} for {@code bom}; an empty list when it has no components array. */
	public static ObjectNode of(JsonNode bom) {
		ObjectNode projection = Utils.OM.createObjectNode();
		ArrayNode out = projection.putArray("components");
		JsonNode components = null == bom ? null : bom.get("components");
		if (null == components || !components.isArray()) return projection;
		for (JsonNode c : components) {
			if (!c.isObject()) continue;
			ObjectNode row = out.addObject();
			for (String member : MEMBERS) {
				JsonNode value = c.get(member);
				if (null != value) row.set(member, value.deepCopy());
			}
		}
		return projection;
	}
}
