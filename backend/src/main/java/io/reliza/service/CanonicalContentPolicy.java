/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;

import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactVersionSnapshot;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;

/**
 * The pure rules of the SBOM canonical identity model (SAFE-12, architecture 3.4): which canonical
 * an artifact's current content maps to, how a REARM digest is read off a record, and which digest
 * a canonical written before V109 was parsed from. No Spring, no database: every input is a fact
 * the caller read, so the same {@link #decide} runs on the unlocked plan facts and again on the
 * facts re-read under the content locks, and only the second one writes.
 */
public final class CanonicalContentPolicy {

	private CanonicalContentPolicy() {}

	/** Prefix of the name a content key is derived from (REQ-1205). */
	static final String CONTENT_KEY_PREFIX = "rearm-sbom-content:";

	/**
	 * Margin before a canonical's first parse (REQ-1211): a version superseded within it is read as
	 * the parsed one, so a wrong guess costs one parse rather than hiding a stale row.
	 */
	static final long LEGACY_PARSE_MARGIN_MINUTES = 10;

	// ------------------------------------------------------------------
	// REARM digest of a record (REQ-1201, REQ-1222)
	// ------------------------------------------------------------------

	public enum RearmDigestState { NONE, SINGLE, AMBIGUOUS }

	/**
	 * The REARM digest a record carries. {@code digest} is the value when SINGLE, null otherwise;
	 * {@code values} are the distinct non-null REARM values, sorted (empty for NONE).
	 */
	public record RearmDigest(RearmDigestState state, String digest, SortedSet<String> values) {
		public static final RearmDigest NONE = new RearmDigest(RearmDigestState.NONE, null,
				Collections.unmodifiableSortedSet(new TreeSet<>()));
	}

	/** The REARM digest of a record's digest records. AMBIGUOUS means two or more distinct values. */
	public static RearmDigest rearmDigest(Collection<DigestRecord> records) {
		if (records == null || records.isEmpty()) return RearmDigest.NONE;
		return rearmDigestOfValues(records.stream()
				.filter(Objects::nonNull)
				.filter(r -> r.scope() == DigestScope.REARM)
				.map(DigestRecord::digest)
				.toList());
	}

	/** As {@link #rearmDigest}, over the REARM values already extracted (a committed-record read). */
	public static RearmDigest rearmDigestOfValues(Collection<String> rearmValues) {
		if (rearmValues == null || rearmValues.isEmpty()) return RearmDigest.NONE;
		TreeSet<String> values = new TreeSet<>();
		for (String v : rearmValues) {
			if (v != null) values.add(v);
		}
		if (values.isEmpty()) return RearmDigest.NONE;
		SortedSet<String> frozen = Collections.unmodifiableSortedSet(values);
		if (values.size() == 1) return new RearmDigest(RearmDigestState.SINGLE, values.first(), frozen);
		return new RearmDigest(RearmDigestState.AMBIGUOUS, null, frozen);
	}

	/** Two records are one committed state when they have the same state and the same distinct values. */
	public static boolean sameRecord(RearmDigest loaded, RearmDigest committed) {
		RearmDigest a = loaded == null ? RearmDigest.NONE : loaded;
		RearmDigest b = committed == null ? RearmDigest.NONE : committed;
		return a.state() == b.state() && a.values().equals(b.values());
	}

	// ------------------------------------------------------------------
	// Content key (REQ-1205)
	// ------------------------------------------------------------------

	/**
	 * The canonical uuid of content {@code digest} in {@code org} when no map row of the org records
	 * it yet: name-based (version 3), so two transactions reaching one content in one org name the
	 * same canonical, different orgs never share one, and it cannot equal a random (version 4)
	 * artifact uuid.
	 */
	public static UUID contentKey(UUID org, String digest) {
		return UUID.nameUUIDFromBytes((CONTENT_KEY_PREFIX + org + ":" + digest).getBytes(StandardCharsets.UTF_8));
	}

	// ------------------------------------------------------------------
	// Legacy derivation (REQ-1211)
	// ------------------------------------------------------------------

	public enum LegacyDigestState { NOT_LEGACY, DERIVED, UNDECIDABLE }

	public enum LegacyUndecidable {
		NO_COMPONENT_ROWS, ARTIFACT_ABSENT, UNATTRIBUTED_SNAPSHOT, NO_REARM_RECORD, AMBIGUOUS_REARM_RECORD
	}

	/** The content digest a canonical written before V109 was parsed from, or why it cannot be told. */
	public record LegacyDigest(LegacyDigestState state, String digest, LegacyUndecidable reason) {
		public static final LegacyDigest NOT_LEGACY = new LegacyDigest(LegacyDigestState.NOT_LEGACY, null, null);

		public static LegacyDigest derived(String digest) {
			return new LegacyDigest(LegacyDigestState.DERIVED, Objects.requireNonNull(digest), null);
		}

		public static LegacyDigest undecidable(LegacyUndecidable reason) {
			return new LegacyDigest(LegacyDigestState.UNDECIDABLE, null, Objects.requireNonNull(reason));
		}
	}

	/**
	 * The digest of the content canonical {@code canonical} was parsed from, read from the canonical
	 * artifact's own versions only: its current record and the snapshots of its
	 * {@code previousVersions} whose {@code originalUuid} is the canonical. The chosen version is
	 * the own snapshot with the earliest {@code versionDate} after {@code t = parsedAt - 10 min} (a
	 * snapshot is written when its version is superseded, so that one was current at {@code t}),
	 * else the current record. A snapshot carried over from a replaced predecessor (another
	 * {@code originalUuid}) is never read; a snapshot with no {@code originalUuid} dated after
	 * {@code t} makes the canonical undecidable, one dated at or before {@code t} is ignored.
	 *
	 * @param parsedAt the earliest {@code parsed_at} of the canonical's component rows, null when
	 *        it has none
	 * @param canonicalArtifact the artifact whose uuid is the canonical, null when absent
	 */
	public static LegacyDigest legacyContentDigest(UUID canonical, Instant parsedAt, ArtifactData canonicalArtifact) {
		if (parsedAt == null) return LegacyDigest.undecidable(LegacyUndecidable.NO_COMPONENT_ROWS);
		if (canonicalArtifact == null || !Objects.equals(canonical, canonicalArtifact.getUuid())) {
			return LegacyDigest.undecidable(LegacyUndecidable.ARTIFACT_ABSENT);
		}
		Instant t = parsedAt.minus(LEGACY_PARSE_MARGIN_MINUTES, ChronoUnit.MINUTES);
		List<ArtifactVersionSnapshot> history = canonicalArtifact.getPreviousVersions();
		ArtifactVersionSnapshot chosen = null;
		if (history != null) {
			for (ArtifactVersionSnapshot s : history) {
				if (s == null) continue;
				if (s.originalUuid() == null) {
					// Cannot be attributed: undecidable when it may have been current at the parse. A
					// snapshot without a date cannot be placed either, so it counts as after t.
					if (s.versionDate() == null || isAfter(s.versionDate(), t)) {
						return LegacyDigest.undecidable(LegacyUndecidable.UNATTRIBUTED_SNAPSHOT);
					}
					continue;
				}
				if (!canonical.equals(s.originalUuid())) continue; // a predecessor's history, never this content
				if (s.versionDate() == null || !isAfter(s.versionDate(), t)) continue;
				if (chosen == null || s.versionDate().toInstant().isBefore(chosen.versionDate().toInstant())) {
					chosen = s;
				}
			}
		}
		RearmDigest rd = rearmDigest(chosen != null ? chosen.digestRecords() : canonicalArtifact.getDigestRecords());
		return switch (rd.state()) {
			case SINGLE -> LegacyDigest.derived(rd.digest());
			case NONE -> LegacyDigest.undecidable(LegacyUndecidable.NO_REARM_RECORD);
			case AMBIGUOUS -> LegacyDigest.undecidable(LegacyUndecidable.AMBIGUOUS_REARM_RECORD);
		};
	}

	private static boolean isAfter(ZonedDateTime date, Instant t) {
		return date.toInstant().isAfter(t);
	}

	// ------------------------------------------------------------------
	// Decision (3.4)
	// ------------------------------------------------------------------

	/**
	 * Outcomes of a resolution (architecture 3.4). O11 and O12 are O9 and O10 when the departure
	 * from the old canonical was the last one; {@link #decide} never returns them, the writer does
	 * after its own last-departure check.
	 */
	public enum CanonicalOutcome { O1, O2, O3, O4, O5, O6, O7, O8, O9, O10, O11, O12, SKIPPED }

	/** Why a resolution was skipped this pass ({@code NONE} when it was not). */
	public enum ResolutionSkip { NONE, FETCH_FAILED, CONTENT_NOT_PROVEN, RETRIES_EXHAUSTED }

	/**
	 * Facts one decision rests on. {@code digest} is {@code d}: the SINGLE value of the artifact's
	 * record, or rebom's attested value for an AMBIGUOUS one, never an AMBIGUOUS record's own values.
	 * {@code ownUuidFree}: no map row of the org names the artifact as canonical and no component row
	 * is keyed by it.
	 */
	public record ResolutionFacts(UUID artifact, UUID org, String digest, UUID rowCanonical, boolean rowPresent,
			String rowDigest, LegacyDigest legacy, UUID existingCanonicalForDigest, boolean ownUuidFree) {}

	public record CanonicalDecision(CanonicalOutcome outcome, UUID target) {}

	public static CanonicalDecision decide(ResolutionFacts f) {
		if (f.digest() == null) {
			return f.rowPresent()
					? new CanonicalDecision(CanonicalOutcome.O1, f.rowCanonical())
					: new CanonicalDecision(CanonicalOutcome.O2, f.artifact());
		}
		UUID joinOrKey = f.existingCanonicalForDigest() != null
				? f.existingCanonicalForDigest() : contentKey(f.org(), f.digest());
		if (!f.rowPresent()) {
			if (f.existingCanonicalForDigest() != null) {
				return new CanonicalDecision(CanonicalOutcome.O3, f.existingCanonicalForDigest());
			}
			return new CanonicalDecision(CanonicalOutcome.O4,
					f.ownUuidFree() ? f.artifact() : contentKey(f.org(), f.digest()));
		}
		if (f.rowDigest() != null) {
			if (f.rowDigest().equals(f.digest())) return new CanonicalDecision(CanonicalOutcome.O5, f.rowCanonical());
			return new CanonicalDecision(f.existingCanonicalForDigest() != null
					? CanonicalOutcome.O9 : CanonicalOutcome.O10, joinOrKey);
		}
		LegacyDigest legacy = f.legacy() == null ? LegacyDigest.NOT_LEGACY : f.legacy();
		return switch (legacy.state()) {
			case DERIVED -> legacy.digest().equals(f.digest())
					? new CanonicalDecision(CanonicalOutcome.O6, f.rowCanonical())
					: new CanonicalDecision(CanonicalOutcome.O7, joinOrKey);
			case UNDECIDABLE -> new CanonicalDecision(CanonicalOutcome.O8, joinOrKey);
			case NOT_LEGACY -> throw new IllegalArgumentException(
					"a row without a recorded digest needs its legacy derivation (artifact " + f.artifact() + ")");
		};
	}

	/** Whether an outcome moves the artifact's row off its canonical. */
	public static boolean isMove(CanonicalOutcome o) {
		return switch (o) {
			case O7, O8, O9, O10, O11, O12 -> true;
			default -> false;
		};
	}
}
