/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static io.reliza.service.SafetyContextImportService.BOUNDED_MAPPER;
import static io.reliza.service.SafetyContextImportService.MAX_ASSETS;
import static io.reliza.service.SafetyContextImportService.MAX_ASSET_JSON_CHARS;
import static io.reliza.service.SafetyContextImportService.MAX_BLUEPRINTS;
import static io.reliza.service.SafetyContextImportService.MAX_DOCUMENT_BYTES;
import static io.reliza.service.SafetyContextImportService.MAX_LEVELS_PER_ASSET;
import static io.reliza.service.SafetyContextImportService.MAX_LEVEL_CHARS;
import static io.reliza.service.SafetyContextImportService.MAX_PURL_CHARS;
import static io.reliza.service.SafetyContextImportService.MAX_REF_CHARS;
import static io.reliza.service.SafetyContextImportService.MESSAGE_VALUE_CHARS;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelKey;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyLevelScale;
import io.reliza.model.cdx.v20.Cdx20Asset;
import io.reliza.model.cdx.v20.Cdx20Blueprint;
import io.reliza.model.cdx.v20.Cdx20Component;
import io.reliza.model.cdx.v20.Cdx20Document;
import io.reliza.model.cdx.v20.Cdx20DocumentReader;
import io.reliza.model.cdx.v20.Cdx20SafetyIntegrityLevel;
import io.reliza.model.cdx.v20.Cdx20SafetyScheme;
import io.reliza.model.cdx.v20.Cdx20Scheme;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * What a SAFETY_CONTEXT document declares, read one way for every caller (SAFE-4 architecture
 * 3.10.4, d17): the import's phase A ({@link SafetyContextImportService}) and the TEA review-state
 * rule ({@link SafetyContextPublicationCheck}) both parse and walk the document here, so they agree
 * by construction on the scheme key, the merged intra-asset conflicts, the assertion hash and the
 * canonical purl of every statement. Pure: no Spring, no reads; it matches nothing against an
 * inventory and knows no scope target.
 */
public final class SafetyContextDocumentStatements {

	static final String REFUSAL_EMPTY_OR_LARGE = "SAFETY_CONTEXT document is empty or larger than "
		+ (MAX_DOCUMENT_BYTES / (1024 * 1024)) + " MB; nothing was imported";
	static final String REFUSAL_NOT_JSON = "SAFETY_CONTEXT document is not readable JSON or exceeds the import limits";
	static final String REFUSAL_NOT_CDX2 = "SAFETY_CONTEXT document is not a CycloneDX 2.x JSON document";
	static final String INTRA_ASSET_CONFLICT_REASON = "The asset declares more than one level for this scheme";

	private static final Pattern CUSTOM_SCHEME_NAME = Pattern.compile("[A-Za-z0-9 ._-]{1,64}");

	private SafetyContextDocumentStatements() {}

	/** The parsed document, or the refusal that stops the import (then every other field is null). */
	public record Parsed(String refusal, String json, JsonNode root, Cdx20Document doc) {
		static Parsed refused(String refusal) {
			return new Parsed(refusal, null, null, null);
		}
	}

	/**
	 * The walk's result, in document order. The walk stops at a refusal, so {@code entries} holds
	 * exactly what came before it.
	 */
	public record Walk(String refusal, List<Entry> entries) {}

	/**
	 * One walk entry: an error ({@code message} set; {@code levels} is how many levels it stands
	 * for, before multiplying by the import's targets) or a statement ({@code proto} set).
	 * {@code intraAssetConflict} marks a statement merged from several levels of one scheme in one
	 * asset, whose proto carries gate rule INTRA_ASSET_CONFLICT.
	 */
	public record Entry(String message, int levels, SafetyContextProposalData proto, boolean intraAssetConflict) {
		static Entry error(String message, int levels) {
			return new Entry(message, levels, null, false);
		}

		public boolean isError() {
			return proto == null;
		}

		/** The statement's level identity without a scope target (null refs read as ""). */
		public LevelKey levelKey() {
			return proto.levelKey();
		}
	}

	/**
	 * Bounds, then a depth-limited parse into a JSON tree and a CycloneDX 2.x document. The
	 * refusal texts are the import's (o1).
	 */
	public static Parsed parse(byte[] content) {
		if (content == null || content.length > MAX_DOCUMENT_BYTES) return Parsed.refused(REFUSAL_EMPTY_OR_LARGE);
		String json = new String(content, StandardCharsets.UTF_8);
		try {
			JsonNode root = BOUNDED_MAPPER.readTree(json);
			Cdx20Document doc = Cdx20DocumentReader.read(json, BOUNDED_MAPPER);
			return new Parsed(null, json, root, doc);
		} catch (JacksonException e) {
			return Parsed.refused(REFUSAL_NOT_JSON);
		} catch (RelizaException e) {
			// The reader's message can quote the document's specVersion; do not echo it.
			return Parsed.refused(REFUSAL_NOT_CDX2);
		}
	}

	/**
	 * The blueprint, asset and level walk: per asset, its level errors in level order, then its
	 * statements (one per scheme) in first-seen order. Each statement's proto carries the scheme
	 * key, the level fields, the component reference and canonical purl, the blueprint and asset
	 * references, the asset JSON and the assertion hash.
	 */
	public static Walk walk(Cdx20Document doc, JsonNode root) {
		List<Entry> entries = new ArrayList<>();
		List<Cdx20Blueprint> blueprints = doc.getBlueprints() == null ? List.of() : doc.getBlueprints();
		if (blueprints.size() > MAX_BLUEPRINTS) return new Walk("Too many blueprints (limit " + MAX_BLUEPRINTS + ")", entries);
		int assetCount = blueprints.stream().mapToInt(b -> b == null || b.getAssets() == null ? 0 : b.getAssets().size()).sum();
		if (assetCount > MAX_ASSETS) return new Walk("Too many assets (limit " + MAX_ASSETS + ")", entries);

		Map<String, List<Cdx20Component>> componentsByRef = new HashMap<>();
		for (Cdx20Component c : doc.allComponents()) {
			if (c.getRefId() != null) componentsByRef.computeIfAbsent(c.getRefId(), k -> new ArrayList<>()).add(c);
		}

		JsonNode blueprintNodes = root.path("blueprints");
		for (int b = 0; b < blueprints.size(); b++) {
			Cdx20Blueprint blueprint = blueprints.get(b);
			if (blueprint == null || blueprint.getAssets() == null) continue;
			JsonNode assetNodes = blueprintNodes.path(b).path("assets");
			for (int a = 0; a < blueprint.getAssets().size(); a++) {
				Cdx20Asset asset = blueprint.getAssets().get(a);
				if (asset == null || asset.getClassification() == null) continue;
				List<Cdx20SafetyIntegrityLevel> levels = asset.getClassification().getSafetyIntegrityLevels();
				if (levels == null || levels.isEmpty()) continue;
				if (levels.size() > MAX_LEVELS_PER_ASSET) {
					return new Walk("Asset " + clip(asset.getRefId()) + " has more than " + MAX_LEVELS_PER_ASSET
						+ " safety integrity levels", entries);
				}
				String assetJson = assetNodes.path(a).toString();
				if (assetJson.length() > MAX_ASSET_JSON_CHARS) {
					return new Walk("Asset " + clip(asset.getRefId()) + " is larger than " + (MAX_ASSET_JSON_CHARS / 1024)
						+ " KB", entries);
				}
				if (tooLong(blueprint.getRefId(), MAX_REF_CHARS) || tooLong(asset.getRefId(), MAX_REF_CHARS)) {
					entries.add(Entry.error("Asset " + clip(asset.getRefId()) + " has a reference id longer than "
						+ MAX_REF_CHARS + " characters; ignored", levels.size()));
					continue;
				}
				// One statement per scheme; an asset declaring several levels for one scheme becomes
				// a single staged conflict carrying all of them.
				Map<String, SafetyContextProposalData> byScheme = new LinkedHashMap<>();
				Map<String, Boolean> merged = new HashMap<>();
				for (Cdx20SafetyIntegrityLevel level : levels) {
					SafetyContextProposalData proto = new SafetyContextProposalData();
					String error = describeLevel(level, proto);
					if (error == null) error = describeComponent(asset, componentsByRef, proto);
					if (error != null) {
						entries.add(Entry.error(error, 1));
						continue;
					}
					SafetyContextProposalData first = byScheme.get(proto.getSchemeKey());
					if (first != null && List.of(first.getLevelRaw().split(" \\| ")).contains(proto.getLevelRaw())) {
						continue; // the same level stated twice is one level
					}
					if (first != null) {
						first.setLevelRaw(first.getLevelRaw() + " | " + proto.getLevelRaw());
						first.setLevelNormalized(null);
						first.setLevelRank(null);
						markIntraAssetConflict(first);
						merged.put(proto.getSchemeKey(), Boolean.TRUE);
						continue;
					}
					proto.setBlueprintRefId(blueprint.getRefId());
					proto.setAssetRefId(asset.getRefId());
					proto.setSourceAssertionJson(assetJson);
					byScheme.put(proto.getSchemeKey(), proto);
				}
				for (SafetyContextProposalData proto : byScheme.values()) {
					proto.setSourceAssertionHash(Utils.sha256Hex(proto.getSchemeKey() + "|" + proto.getLevelRaw() + "|" + assetJson));
					entries.add(new Entry(null, 0, proto, merged.containsKey(proto.getSchemeKey())));
				}
			}
		}
		return new Walk(null, entries);
	}

	/** The gate rule and status reason of a statement merged from several levels of one scheme. */
	static void markIntraAssetConflict(SafetyContextProposalData proto) {
		proto.setGateRule(GateRule.INTRA_ASSET_CONFLICT);
		proto.setStatusReason(INTRA_ASSET_CONFLICT_REASON);
	}

	/** Scheme key and level ranking; returns an error message, or null. */
	private static String describeLevel(Cdx20SafetyIntegrityLevel level, SafetyContextProposalData proto) {
		Cdx20Scheme scheme = level.getScheme();
		String raw = level.getLevel();
		if (scheme == null || raw == null || raw.isBlank()) return "A safety integrity level without scheme or level was ignored";
		if (raw.length() > MAX_LEVEL_CHARS) return "A safety integrity level text longer than " + MAX_LEVEL_CHARS + " characters was ignored";
		Cdx20SafetyScheme predefined = level.predefinedScheme();
		if (predefined != null) {
			proto.setSchemeKey(predefined.value());
		} else if (scheme.getCustomName() != null && CUSTOM_SCHEME_NAME.matcher(scheme.getCustomName()).matches()) {
			proto.setSchemeKey("CUSTOM:" + scheme.getCustomName());
		} else {
			return "Safety integrity scheme " + clip(scheme.getPredefined() != null ? scheme.getPredefined() : scheme.getCustomName())
				+ " is not recognised; the level was ignored";
		}
		SafetyLevelScale.Level ranked = SafetyLevelScale.classify(predefined, raw);
		proto.setLevelRaw(raw);
		proto.setLevelNormalized(ranked.normalized());
		proto.setLevelRank(ranked.rank());
		proto.setLevelNote(ranked.note());
		return null;
	}

	/** Resolves the asset's component purl from the document; returns an error message, or null. */
	private static String describeComponent(Cdx20Asset asset, Map<String, List<Cdx20Component>> componentsByRef,
			SafetyContextProposalData proto) {
		List<Cdx20Component> found = asset.getComponentRef() == null ? null : componentsByRef.get(asset.getComponentRef());
		if (found == null || found.size() != 1) {
			return "Asset " + clip(asset.getRefId()) + " does not reference exactly one component in the document; ignored";
		}
		List<String> purls = found.get(0).purls();
		String canonical = purls.isEmpty() ? null : canonical(purls.get(0));
		if (canonical == null) return "Component " + clip(asset.getComponentRef()) + " has no usable purl; its levels were ignored";
		if (canonical.length() > MAX_PURL_CHARS || tooLong(asset.getComponentRef(), MAX_REF_CHARS)) {
			return "Component " + clip(asset.getComponentRef()) + " has a purl or reference that is too long; ignored";
		}
		proto.setComponentRefId(asset.getComponentRef());
		proto.setComponentPurl(canonical);
		return null;
	}

	/** The canonical form of a purl, or null when it is blank or does not parse. */
	static String canonical(String purl) {
		if (purl == null || purl.isBlank()) return null;
		try {
			return Utils.canonicalizePurl(purl);
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** A short, control-character-free rendering of an uploaded value for a message. */
	static String clip(String value) {
		if (value == null) return "<none>";
		String clean = value.replaceAll("\\p{Cntrl}", "");
		return clean.length() > MESSAGE_VALUE_CHARS ? clean.substring(0, MESSAGE_VALUE_CHARS) + "..." : clean;
	}

	private static boolean tooLong(String value, int max) {
		return value != null && value.length() > max;
	}
}
