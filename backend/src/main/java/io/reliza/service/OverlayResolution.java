/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;

/**
 * Manual outranks rule (FDAW-20 3.6): the effective overlay of a key from its MANUAL and RULE rows, field by
 * field. Pure and static; the rows are grouped by their provenance, never chosen by their position.
 */
public final class OverlayResolution {

	private OverlayResolution() {}

	/**
	 * Null when both rows are null; otherwise a detached row (never saved) with the manual row's kind
	 * (COMPONENT when there is none) whose supplier is the manual supplier when one is stored, else the
	 * rule's, and whose every other field is the manual row's: a rule sets none of them. A manual field
	 * cleared with {@code ""} is stored null and lets the rule through.
	 */
	public static SbomComponentOverlay effective(SbomComponentOverlay manual, SbomComponentOverlay rule) {
		if (null == manual && null == rule) return null;
		SbomComponentOverlayData m = null == manual ? SbomComponentOverlayData.empty() : manual.getRecordData();
		SbomComponentOverlayData r = null == rule ? SbomComponentOverlayData.empty() : rule.getRecordData();
		SbomComponentOverlay out = new SbomComponentOverlay();
		SbomComponentOverlay source = null == manual ? rule : manual;
		out.setOrg(source.getOrg());
		out.setCanonicalPurl(source.getCanonicalPurl());
		out.setKind(null == manual ? OverlayKind.COMPONENT : manual.getKind());
		out.setProvenance(null == manual ? OverlayProvenance.RULE : OverlayProvenance.MANUAL);
		out.setRecordData(new SbomComponentOverlayData(null != m.supplier() ? m.supplier() : r.supplier(), m.licence(),
				m.description(), m.origin(), m.name(), m.version(), m.assertedBy(), m.assertedAt(), m.supplierBulkAct()));
		return out;
	}

	/** {@link #effective} of each key's MANUAL and RULE rows among {@code rows}, by key. */
	public static Map<String, SbomComponentOverlay> effectiveByKey(Collection<SbomComponentOverlay> rows) {
		Map<String, SbomComponentOverlay> manual = new HashMap<>();
		Map<String, SbomComponentOverlay> rule = new HashMap<>();
		Set<String> keys = new LinkedHashSet<>();
		for (SbomComponentOverlay o : rows) {
			(OverlayProvenance.RULE == o.getProvenance() ? rule : manual).put(o.getCanonicalPurl(), o);
			keys.add(o.getCanonicalPurl());
		}
		Map<String, SbomComponentOverlay> out = new LinkedHashMap<>();
		for (String key : keys) out.put(key, effective(manual.get(key), rule.get(key)));
		return out;
	}
}
