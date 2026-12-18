/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import io.reliza.common.Utils;
import io.reliza.model.BuildCheck;
import io.reliza.model.EngineCheck;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.service.readiness.rules.EngineCheckRule;
import io.reliza.service.readiness.rules.EngineCheckRules;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Reads a CHECK_REPORT part into the build's {@link BuildCheck} (FDAW-16 3.3), pure. It takes the engine report's
 * profile that the given check profile names (its key or a former key; not the first) and from its checks exactly the ten
 * REQUIRED ids of the rules, in their order. It throws {@link IllegalArgumentException} when the part is not such a
 * document, the profile is absent, an id is absent or present twice, or the profile's verdict is not READY while none
 * of the ten fails or errs: that is an engine with a REQUIRED check this code does not know. An absent
 * {@code justified} reads 0; an absent {@code inferredDependencyLinks} (a report written before FDAW-160) reads null.
 */
public final class CheckReportReader {

	static final String READY = "READY";

	private CheckReportReader() {}

	/**
	 * An engine scoring profile as a package kind asks for it (FDAW-264 D-1): the key ReARM asks the engine for, and
	 * the keys it had before, which a stored report may still carry. The key is non-blank, no former key equals it,
	 * and the former keys are an unmodifiable copy.
	 */
	public record CheckProfile(String key, List<String> formerKeys) {
		public CheckProfile {
			Objects.requireNonNull(key, "key");
			Objects.requireNonNull(formerKeys, "formerKeys");
			if (key.isBlank()) throw new IllegalArgumentException("a check profile key is blank");
			formerKeys = List.copyOf(formerKeys);
			if (formerKeys.contains(key)) {
				throw new IllegalArgumentException("the check profile " + key + " lists itself as a former key");
			}
		}

		/** Whether {@code k} is this profile's key or one of its former keys: exact and case-sensitive; null is false. */
		public boolean names(String k) {
			return null != k && (key.equals(k) || formerKeys.contains(k));
		}
	}

	/**
	 * Reads {@code part} with the engine report's profile that {@code profile} names (its key or a former key). A null
	 * {@code profile} is a programming error and throws {@link NullPointerException}.
	 */
	public static BuildCheck read(CheckProfile profile, byte[] part) {
		Objects.requireNonNull(profile, "profile");
		String name = profile.key();
		JsonNode root;
		try {
			root = null == part ? null : Utils.OM.readTree(part);
		} catch (JacksonException e) {
			throw new IllegalArgumentException("the check report is not JSON", e);
		}
		if (null == root || !root.isObject()) throw new IllegalArgumentException("the check report is not an object");
		JsonNode report = root.path("engineReport");
		JsonNode scored = null;
		for (JsonNode p : report.path("profiles")) {
			if (profile.names(p.path("key").asString(null))) {
				if (null != scored) throw new IllegalArgumentException("the engine report has two " + name + " profiles");
				scored = p;
			}
		}
		if (null == scored) throw new IllegalArgumentException("the engine report has no " + name + " profile");

		List<EngineCheck> checks = new ArrayList<>(EngineCheckRules.ENGINE_IDS.size());
		boolean failing = false;
		for (String id : EngineCheckRules.ENGINE_IDS) {
			JsonNode found = null;
			for (JsonNode c : scored.path("checks")) {
				if (id.equals(c.path("id").asString(null))) {
					if (null != found) throw new IllegalArgumentException("the " + name + " profile holds " + id + " twice");
					found = c;
				}
			}
			if (null == found) throw new IllegalArgumentException("the " + name + " profile holds no " + id);
			String status = found.path("status").asString(null);
			if (EngineCheckRule.FAIL.equals(status) || EngineCheckRule.ERROR.equals(status)) failing = true;
			checks.add(new EngineCheck(id, status, found.path("passed").asInt(0), found.path("total").asInt(0),
					found.path("justified").asInt(0)));
		}
		String verdict = scored.path("verdict").asString(null);
		if (!READY.equals(verdict) && !failing) {
			throw new IllegalArgumentException("the " + name + " verdict is " + verdict + " while none of the ten checks fails");
		}

		JsonNode score = scored.path("score");
		return new BuildCheck(checkerOf(report), scored.path("key").asString(), instantOf(root.path("ranAt")), verdict,
				score.isNumber() ? score.asInt() : null, List.copyOf(checks), intOrNull(root.path("unidentifiedComponents")),
				intOrNull(root.path("describableComponents")), pinOf(root.path("releaseSbom")),
				intOrNull(root.path("inferredDependencyLinks")));
	}

	/**
	 * The checker of an engine report: {@code <engine.name> <engine.version>}, stripped; empty when the report names
	 * no engine.
	 */
	public static String checkerOf(JsonNode report) {
		JsonNode engine = null == report ? null : report.path("engine");
		if (null == engine) return "";
		return (engine.path("name").asString("") + " " + engine.path("version").asString("")).strip();
	}

	private static Integer intOrNull(JsonNode n) {
		return n.isNumber() ? n.asInt() : null;
	}

	private static ZonedDateTime instantOf(JsonNode n) {
		if (!n.isString()) return null;
		try {
			return Instant.parse(n.asString()).atZone(ZoneOffset.UTC);
		} catch (DateTimeParseException e) {
			throw new IllegalArgumentException("the check report's ranAt is not an instant", e);
		}
	}

	private static ReleaseSbomRef pinOf(JsonNode n) {
		if (!n.isObject()) return null;
		try {
			return new ReleaseSbomRef(UUID.fromString(n.path("serial").asString()), n.path("version").asInt(),
					n.path("sha256").asString(null), UUID.fromString(n.path("artifact").asString()));
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("the check report's releaseSbom is not a pin", e);
		}
	}
}
