/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static io.reliza.service.SafetyContextImportService.BOUNDED_MAPPER;
import static io.reliza.service.SafetyContextImportService.MAX_ASSETS;
import static io.reliza.service.SafetyContextImportService.MAX_ASSET_JSON_CHARS;
import static io.reliza.service.SafetyContextImportService.MAX_ASSUMPTION_LINKS;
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
import io.reliza.model.cdx.v20.Cdx20Assumption;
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
	/** The refusal for a CycloneDX 1.x document; {@code %s} is the matched {@link #CDX1_VERSION}. */
	static final String REFUSAL_CDX1_TEMPLATE = "This is a CycloneDX %s document; safety context needs a CycloneDX 2.0 draft"
		+ " document with blueprints[].assets[].classification.safetyIntegrityLevels.";
	static final String REFUSAL_ASSUMPTION_LINKS = "Blueprint assumptions apply to too many assets (limit "
		+ MAX_ASSUMPTION_LINKS + " asset-assumption pairs)";
	static final String INTRA_ASSET_CONFLICT_REASON = "The asset declares more than one level for this scheme";
	/** Joins the assumptions digest to the assertion hash input. */
	static final String ASSUMPTIONS_SEPARATOR = "|assumptions|";

	private static final Pattern CUSTOM_SCHEME_NAME = Pattern.compile("[A-Za-z0-9 ._-]{1,64}");
	/** The only specVersion values a refusal repeats: 1.N or 1.NN. */
	private static final Pattern CDX1_VERSION = Pattern.compile("1\\.[0-9]{1,2}");
	private static final String CYCLONEDX = "CycloneDX";
	private static final String FIELD_BOM_FORMAT = "bomFormat";
	private static final String FIELD_SPEC_FORMAT = "specFormat";
	private static final String FIELD_SPEC_VERSION = "specVersion";
	private static final String FIELD_BLUEPRINTS = "blueprints";
	private static final String FIELD_ASSETS = "assets";
	private static final String FIELD_ASSUMPTIONS = "assumptions";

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
		JsonNode root = null;
		try {
			root = BOUNDED_MAPPER.readTree(json);
			Cdx20Document doc = Cdx20DocumentReader.read(json, BOUNDED_MAPPER);
			return new Parsed(null, json, root, doc);
		} catch (JacksonException e) {
			return Parsed.refused(REFUSAL_NOT_JSON);
		} catch (RelizaException e) {
			// The reader's message can quote the document's specVersion; do not echo it.
			return Parsed.refused(notCdx2Refusal(root));
		}
	}

	/**
	 * The refusal for a document the CycloneDX 2.x reader does not accept: the CycloneDX 1.x text
	 * when the root is an object whose {@code bomFormat} or {@code specFormat} is the string
	 * "CycloneDX" and whose {@code specVersion} is a string matching {@link #CDX1_VERSION} in full,
	 * else {@link #REFUSAL_NOT_CDX2}. Only a matched version is repeated in the text.
	 */
	static String notCdx2Refusal(JsonNode root) {
		if (root == null || !root.isObject()) return REFUSAL_NOT_CDX2;
		if (!isStringValue(root.get(FIELD_BOM_FORMAT), CYCLONEDX) && !isStringValue(root.get(FIELD_SPEC_FORMAT), CYCLONEDX)) {
			return REFUSAL_NOT_CDX2;
		}
		JsonNode version = root.get(FIELD_SPEC_VERSION);
		if (version == null || !version.isString() || !CDX1_VERSION.matcher(version.asString()).matches()) {
			return REFUSAL_NOT_CDX2;
		}
		return String.format(REFUSAL_CDX1_TEMPLATE, version.asString());
	}

	private static boolean isStringValue(JsonNode node, String expected) {
		return node != null && node.isString() && expected.equals(node.asString());
	}

	/**
	 * The assertion hash of a statement: SHA-256 over {@code schemeKey|levelRaw|assetJson}, followed
	 * by {@link #ASSUMPTIONS_SEPARATOR} and {@code assumptionsDigest} when blueprint assumptions
	 * apply to the asset ({@code assumptionsDigest} non-null).
	 */
	static String assertionHash(String schemeKey, String levelRaw, String assetJson, String assumptionsDigest) {
		String input = schemeKey + "|" + levelRaw + "|" + assetJson;
		return Utils.sha256Hex(assumptionsDigest == null ? input : input + ASSUMPTIONS_SEPARATOR + assumptionsDigest);
	}

	/**
	 * Which assumptions of one blueprint apply to an asset, and their digest. An assumption whose
	 * {@code relatedAssets} is null, absent or empty applies to every asset of the blueprint; one
	 * that lists entries applies to an asset whose refId equals a non-null entry (exact match), once
	 * however often it is listed; a null assumption applies to nothing. Building the index and
	 * counting compute no digest; {@link #digestFor} computes each assumption's digest (SHA-256 of
	 * its node's compact JSON text) the first time an asset needs it and keeps it for later assets.
	 */
	static final class AssumptionIndex {
		private final JsonNode assumptionNodes;
		/** Ascending indices of the blueprint-wide assumptions. */
		private final List<Integer> wide;
		/** Per relatedAssets entry, the ascending indices of the assumptions that list it. */
		private final Map<String, List<Integer>> byAsset;
		private final Map<Integer, String> digests = new HashMap<>();

		private AssumptionIndex(JsonNode assumptionNodes, List<Integer> wide, Map<String, List<Integer>> byAsset) {
			this.assumptionNodes = assumptionNodes;
			this.wide = wide;
			this.byAsset = byAsset;
		}

		/** The index over the typed assumptions and their JSON nodes, aligned by position. */
		static AssumptionIndex of(List<Cdx20Assumption> assumptions, JsonNode assumptionNodes) {
			List<Integer> wide = new ArrayList<>();
			Map<String, List<Integer>> byAsset = new HashMap<>();
			for (int i = 0; i < assumptions.size(); i++) {
				Cdx20Assumption assumption = assumptions.get(i);
				if (assumption == null) continue;
				List<String> related = assumption.getRelatedAssets();
				if (related == null || related.isEmpty()) {
					wide.add(i);
					continue;
				}
				for (String ref : related) {
					if (ref == null) continue;
					List<Integer> indices = byAsset.computeIfAbsent(ref, k -> new ArrayList<>());
					if (indices.isEmpty() || indices.get(indices.size() - 1).intValue() != i) indices.add(i);
				}
			}
			return new AssumptionIndex(assumptionNodes, wide, byAsset);
		}

		private List<Integer> direct(String assetRefId) {
			if (assetRefId == null) return List.of();
			return byAsset.getOrDefault(assetRefId, List.of());
		}

		/** How many assumptions apply to the asset; computes no digest. */
		int applicableCount(String assetRefId) {
			return wide.size() + direct(assetRefId).size();
		}

		/**
		 * SHA-256 over the concatenated digests of the applicable assumptions in document order, or
		 * null when none applies.
		 */
		String digestFor(String assetRefId) {
			List<Integer> direct = direct(assetRefId);
			if (wide.isEmpty() && direct.isEmpty()) return null;
			StringBuilder joined = new StringBuilder();
			int w = 0;
			int d = 0;
			while (w < wide.size() || d < direct.size()) {
				int next;
				if (d >= direct.size() || (w < wide.size() && wide.get(w) < direct.get(d))) {
					next = wide.get(w++);
				} else {
					next = direct.get(d++);
				}
				joined.append(digests.computeIfAbsent(next, i -> Utils.sha256Hex(assumptionNodes.path(i).toString())));
			}
			return Utils.sha256Hex(joined.toString());
		}

		/** How many assumption digests have been computed so far. */
		int digestsComputed() {
			return digests.size();
		}
	}

	/**
	 * The blueprint, asset and level walk: per asset, its level errors in level order, then its
	 * statements (one per scheme) in first-seen order. Each statement's proto carries the scheme
	 * key, the level fields, the component reference and canonical purl, the blueprint and asset
	 * references, the asset JSON and the assertion hash.
	 */
	public static Walk walk(Cdx20Document doc, JsonNode root) {
		return walk(doc, root, null);
	}

	/**
	 * {@link #walk(Cdx20Document, JsonNode)}; when {@code built} is non-null, each blueprint's
	 * {@link AssumptionIndex} is added to it in blueprint order. Per asset with at least one
	 * statement, the number of applicable assumptions is added to a per-document counter and checked
	 * against {@code MAX_ASSUMPTION_LINKS} before any digest of that asset is computed.
	 */
	static Walk walk(Cdx20Document doc, JsonNode root, List<AssumptionIndex> built) {
		List<Entry> entries = new ArrayList<>();
		List<Cdx20Blueprint> blueprints = doc.getBlueprints() == null ? List.of() : doc.getBlueprints();
		if (blueprints.size() > MAX_BLUEPRINTS) return new Walk("Too many blueprints (limit " + MAX_BLUEPRINTS + ")", entries);
		int assetCount = blueprints.stream().mapToInt(b -> b == null || b.getAssets() == null ? 0 : b.getAssets().size()).sum();
		if (assetCount > MAX_ASSETS) return new Walk("Too many assets (limit " + MAX_ASSETS + ")", entries);

		Map<String, List<Cdx20Component>> componentsByRef = new HashMap<>();
		for (Cdx20Component c : doc.allComponents()) {
			if (c.getRefId() != null) componentsByRef.computeIfAbsent(c.getRefId(), k -> new ArrayList<>()).add(c);
		}

		JsonNode blueprintNodes = root.path(FIELD_BLUEPRINTS);
		int assumptionLinks = 0;
		for (int b = 0; b < blueprints.size(); b++) {
			Cdx20Blueprint blueprint = blueprints.get(b);
			if (blueprint == null || blueprint.getAssets() == null) continue;
			JsonNode assetNodes = blueprintNodes.path(b).path(FIELD_ASSETS);
			AssumptionIndex assumptions = null;
			if (blueprint.getAssumptions() != null) {
				assumptions = AssumptionIndex.of(blueprint.getAssumptions(), blueprintNodes.path(b).path(FIELD_ASSUMPTIONS));
				if (built != null) built.add(assumptions);
			}
			for (int a = 0; a < blueprint.getAssets().size(); a++) {
				int entriesBefore = entries.size();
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
				String assumptionsDigest = null;
				if (!byScheme.isEmpty() && assumptions != null) {
					int applicable = assumptions.applicableCount(asset.getRefId());
					if (applicable > 0) {
						assumptionLinks += applicable;
						if (assumptionLinks > MAX_ASSUMPTION_LINKS) {
							entries.subList(entriesBefore, entries.size()).clear();
							return new Walk(REFUSAL_ASSUMPTION_LINKS, entries);
						}
						assumptionsDigest = assumptions.digestFor(asset.getRefId());
					}
				}
				for (SafetyContextProposalData proto : byScheme.values()) {
					proto.setSourceAssertionHash(assertionHash(proto.getSchemeKey(), proto.getLevelRaw(), assetJson,
						assumptionsDigest));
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
