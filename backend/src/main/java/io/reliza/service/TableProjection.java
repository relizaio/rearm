/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What ReARM sends rebom to render a CSV or EXCEL export after the classification step (FDAW-280 3.4): one object per
 * object entry of components at every depth, nested as in the document, holding only the members rebom's bomToCsv and
 * bomToExcel read (FDAW-416), values copied unchanged. rebom computes the rows and the 'contained in' holders from the
 * tree, so the projection renders the same rows as the full document while sending far less. Not a document anyone
 * keeps. The walk uses an explicit deque, no recursion: the tree comes from uploads.
 */
public final class TableProjection {

	/** The members the table renderers read; {@code bom-ref} for the row rule and the label fallback (FDAW-416). */
	static final List<String> MEMBERS = List.of("name", "group", "version", "purl", "author", "publisher", "licenses",
			"bom-ref");

	private TableProjection() {}

	private record Pending(JsonNode source, ObjectNode target) {}

	/** {@code {"components":[...]}} for {@code bom}; an empty list when it has no components array. */
	public static ObjectNode of(JsonNode bom) {
		ObjectNode projection = Utils.OM.createObjectNode();
		ArrayNode out = projection.putArray("components");
		JsonNode components = null == bom ? null : bom.get("components");
		if (null == components || !components.isArray()) return projection;
		Deque<Pending> pending = new ArrayDeque<>();
		for (JsonNode c : components) {
			if (!c.isObject()) continue;
			pending.push(new Pending(c, out.addObject()));
		}
		while (!pending.isEmpty()) {
			Pending p = pending.pop();
			for (String member : MEMBERS) {
				JsonNode value = p.source().get(member);
				if (null != value) p.target().set(member, value.deepCopy());
			}
			JsonNode children = p.source().get("components");
			if (null != children && children.isArray()) {
				ArrayNode nested = p.target().putArray("components");
				for (JsonNode child : children) {
					if (!child.isObject()) continue;
					pending.push(new Pending(child, nested.addObject()));
				}
			}
		}
		return projection;
	}
}
