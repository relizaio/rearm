/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelKey;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextData.LineKey;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.TrustAction;

/**
 * Trust decisions for SAFETY_CONTEXT imports, pure so every row is unit-testable.
 *
 * <p>Issuer policy, shared with VEX ({@link ImportIssuerPolicy}, SAFE-1 REQ-103): an upload's
 * {@code userIssuerClassOverride} that lowers trust is always honoured; one that raises trust is
 * honoured only when the uploading credential holds FINDING_ANALYSIS_WRITE at the import's target,
 * otherwise the binding-derived class applies.
 *
 * <p>Gate, first matching row wins (ranks compare only within one scheme):
 * <ol start="0">
 * <li>a lower rank than the baseline stages for every issuer, and so does a different level that
 * cannot be ranked against it (unmapped text or a custom scheme), so an unrankable level never
 * silently replaces an accepted one. The baseline is the strictest comparison with every source of
 * {@link ComparedWith} (see {@link #baseline}), not only the record at the same identity;</li>
 * <li>THIRD_PARTY stages;</li>
 * <li>SELF auto-accepts, its scheme's bottom level included;</li>
 * <li>VENDOR stages a custom scheme, an unmapped level, an ISO 26262 decomposition, or the
 * scheme's bottom level (IEC 62304 Class A included);</li>
 * <li>VENDOR otherwise auto-accepts.</li>
 * </ol>
 *
 * <p>After the import mode, an automatic acceptance of a level a reviewer rejected stages instead
 * ({@code PREVIOUSLY_REJECTED}, SAFE-68; {@link #rejectionHolds}).
 */
public final class SafetyContextTrustPolicy {

	/** The effective issuer after the override rule. */
	public record Issuer(IssuerClass effective, boolean overrideHonoured, boolean elevatedByOverride,
			boolean overrideIgnored) {}

	/** One gate outcome. */
	public record Gate(TrustAction action, GateRule rule) {}

	/**
	 * The scope chain of a release: the release, its branch, its component, the org. A null
	 * member is no target (a decision without a release knows only part of the chain).
	 */
	public record ReleaseChain(UUID org, UUID release, UUID branch, UUID component) {}

	/** A candidate's baseline: the strictest outcome and the source that gave it (record and source null with NEW). */
	public record Baseline(LevelChange levelChange, SafetyContextRecordData record, ComparedWith comparedWith) {}

	/**
	 * The four head reads of one upload or one proposal, rows of all its lines together: EXACT,
	 * rows at the chain targets with a candidate's level key, one per (level key, scope);
	 * FAMILY_HEAD, the latest line row in the family or at the chain targets, one per line key;
	 * CHAIN_HEADS, the latest line row per chain target; CARRY_HEADS, the latest line row shown for
	 * its version per chain target.
	 */
	public record BaselineInput(List<SafetyContextRecordData> exact, List<SafetyContextRecordData> familyHeads,
			List<SafetyContextRecordData> chainHeads, List<SafetyContextRecordData> carryHeads) {}

	/**
	 * One row of the release view: the record, the nearest broader ACTIVE record of the same level
	 * key it hides (null when none), and whether it is carried from another version of the package
	 * for {@code shownForPurl}.
	 */
	public record AppliedLevel(SafetyContextRecordData record, SafetyContextRecordData overrides, boolean carried,
			String shownForPurl) {}

	/**
	 * "Latest" first: the greatest {@code acceptedAt} (a row without one is oldest); on a tie a
	 * ranked level before an unranked one, then the higher rank, then the smaller uuid string. The
	 * head reads in {@code VariableQueries} order the same way.
	 */
	public static final Comparator<SafetyContextRecordData> LATEST = Comparator
		.comparing(SafetyContextRecordData::getAcceptedAt, Comparator.nullsLast(Comparator.reverseOrder()))
		.thenComparing(r -> r.getLevelRank() == null)
		.thenComparing(SafetyContextRecordData::getLevelRank, Comparator.nullsLast(Comparator.reverseOrder()))
		.thenComparing(r -> String.valueOf(r.getUuid()));

	private SafetyContextTrustPolicy() {}

	/** Release over branch over component over org, as Finding Analysis resolves. */
	public static int specificity(AnalysisScope scope) {
		if (scope == null) return 0;
		return switch (scope) {
			case RELEASE -> 4;
			case BRANCH -> 3;
			case COMPONENT -> 2;
			case ORG -> 1;
			default -> 0;
		};
	}

	/**
	 * Family of component {@code component}: ORG-scope rows, rows uploaded on a release of the
	 * component, and, for a row without {@code releaseComponent}, a COMPONENT-scope row of the
	 * component. With {@code orgWide} (an ORG-scope candidate) every row of the org.
	 */
	public static boolean inFamily(SafetyContextRecordData r, UUID component, boolean orgWide) {
		if (orgWide || r.getScope() == AnalysisScope.ORG) return true;
		if (component == null) return false;
		if (r.getReleaseComponent() != null) return component.equals(r.getReleaseComponent());
		return r.getScope() == AnalysisScope.COMPONENT && component.equals(r.getScopeUuid());
	}

	/** Whether the row's scope target is one of the chain's targets. */
	public static boolean onChain(SafetyContextData r, ReleaseChain chain) {
		return onChain(r.getScope(), r.getScopeUuid(), chain);
	}

	/** Whether the scope target ({@code scope}, {@code scopeUuid}) is one of the chain's targets. */
	public static boolean onChain(AnalysisScope scope, UUID scopeUuid, ReleaseChain chain) {
		if (scope == null || scopeUuid == null) return false;
		UUID target = switch (scope) {
			case RELEASE -> chain.release();
			case BRANCH -> chain.branch();
			case COMPONENT -> chain.component();
			case ORG -> chain.org();
			default -> null;
		};
		return scopeUuid.equals(target);
	}

	/*
	 * SAFE-68: the rejected-level hold (decision C). Hold key (org, componentPurl, scheme match key);
	 * the reads filter by org and purl, the rules below by scheme match key, level and place.
	 */

	/**
	 * One decided level of a hold key as the hold reads it: a rejection's {@code decidedAt} is its
	 * {@code actedAt}, an acceptance's its {@code acceptedAt}. A value that could not be read is null.
	 */
	public record LevelDecision(String schemeKey, String levelRaw, String levelNormalized, Integer levelRank,
			Instant decidedAt, AnalysisScope scope, UUID scopeUuid) {}

	/**
	 * A REJECTED proposal of the hold key: its level and place, its reject kind (null when absent),
	 * whether it names an actor, and the chain of its upload release (null until resolved; R's own
	 * target and the org when the release is gone).
	 */
	public record Rejection(LevelDecision decision, RejectKind kind, boolean hasActor, ReleaseChain chain) {}

	/**
	 * Whether a REJECTED proposal is a person's rejection that holds its level: kind REVIEWED, or
	 * no kind and an actor (a row from before rejectKind). UPLOAD_UNDONE, and the recheck's
	 * import-mode rejection (no kind, no actor), never count.
	 */
	public static boolean countsAsReviewerRejection(RejectKind kind, boolean hasActor) {
		return kind == RejectKind.REVIEWED || (kind == null && hasActor);
	}

	/**
	 * Whether {@code rejection} holds {@code candidate}'s level: the candidate cannot be ranked, or
	 * {@link #levelChange} of the rejection against it is UNCHANGED (equal rank, or equal labels when
	 * either side is unranked). Schemes are not compared here.
	 */
	public static boolean holds(LevelDecision rejection, SafetyContextData candidate) {
		if (candidate.getLevelRank() == null) return true;
		return sameLevel(rejection, candidate);
	}

	/**
	 * The scopes at which a MANUAL acceptance can clear a rejection made at {@code rejectionScope}:
	 * the targets whose Finding Analysis write gate implies the rejection's and whose place covers
	 * it. RELEASE (gate: a grant on the release, its component or a perspective holding it, or the
	 * org): the release, its branch, its component, the org. BRANCH (gate: the org): the branch, the
	 * org. COMPONENT (gate: a grant on the component or a perspective holding it, or the org): the
	 * component, the org. ORG (gate: the org): the org. RESOURCE_GROUP and a missing scope: none.
	 */
	public static Set<AnalysisScope> clearingScopes(AnalysisScope rejectionScope) {
		if (rejectionScope == null) return EnumSet.noneOf(AnalysisScope.class);
		return switch (rejectionScope) {
			case RELEASE -> EnumSet.of(AnalysisScope.RELEASE, AnalysisScope.BRANCH, AnalysisScope.COMPONENT,
				AnalysisScope.ORG);
			case BRANCH -> EnumSet.of(AnalysisScope.BRANCH, AnalysisScope.ORG);
			case COMPONENT -> EnumSet.of(AnalysisScope.COMPONENT, AnalysisScope.ORG);
			case ORG -> EnumSet.of(AnalysisScope.ORG);
			case RESOURCE_GROUP -> EnumSet.noneOf(AnalysisScope.class);
		};
	}

	/**
	 * Whether the MANUAL {@code acceptance} clears {@code rejection} for {@code candidate}: the
	 * acceptance's level is the candidate's ({@link #levelChange} UNCHANGED, strictly), it was
	 * accepted strictly after the rejection, and its target is in the rejection's
	 * {@link #clearingScopes} and on the rejection's chain. A missing time, scope target or chain
	 * clears nothing.
	 */
	public static boolean clears(LevelDecision acceptance, Rejection rejection, SafetyContextData candidate) {
		return clearsOnLevelAndTime(acceptance, rejection.decision(), candidate)
			&& rejection.chain() != null
			&& clearingScopes(rejection.decision().scope()).contains(acceptance.scope())
			&& onChain(acceptance.scope(), acceptance.scopeUuid(), rejection.chain());
	}

	/**
	 * The first two conditions of {@link #clears}, which need no chain: the acceptance's level is the
	 * candidate's, and it was accepted strictly after the rejection (a missing time is never after).
	 */
	public static boolean clearsOnLevelAndTime(LevelDecision acceptance, LevelDecision rejection,
			SafetyContextData candidate) {
		Instant rejectedAt = rejection.decidedAt();
		return sameLevel(acceptance, candidate) && rejectedAt != null && acceptance.decidedAt() != null
			&& acceptance.decidedAt().isAfter(rejectedAt);
	}

	/**
	 * Whether {@code candidate} is held: some rejection with the candidate's scheme match key counts
	 * ({@link #countsAsReviewerRejection}), holds it ({@link #holds}) and is cleared by no acceptance
	 * with the candidate's scheme match key ({@link #clears}). {@code manualAcceptances} are the
	 * MANUAL records (ACTIVE or SUPERSEDED) of the hold key.
	 */
	public static boolean rejectionHolds(SafetyContextData candidate, List<Rejection> rejections,
			List<LevelDecision> manualAcceptances) {
		String scheme = SafetyContextData.schemeMatchKey(candidate.getSchemeKey());
		for (Rejection r : rejections) {
			if (!Objects.equals(scheme, SafetyContextData.schemeMatchKey(r.decision().schemeKey()))) continue;
			if (!countsAsReviewerRejection(r.kind(), r.hasActor()) || !holds(r.decision(), candidate)) continue;
			boolean cleared = manualAcceptances.stream()
				.anyMatch(a -> Objects.equals(scheme, SafetyContextData.schemeMatchKey(a.schemeKey()))
					&& clears(a, r, candidate));
			if (!cleared) return true;
		}
		return false;
	}

	/** {@link #levelChange} of {@code decided} against {@code candidate} is UNCHANGED. */
	private static boolean sameLevel(LevelDecision decided, SafetyContextData candidate) {
		return levelChange(true, decided.levelRank(), label(decided.levelNormalized(), decided.levelRaw()),
			candidate.getLevelRank(), label(candidate.getLevelNormalized(), candidate.getLevelRaw())) == LevelChange.UNCHANGED;
	}

	/**
	 * The Java reference of the four head reads over a full list of ACTIVE rows. Production reads
	 * the heads in SQL ({@code SafetyContextService.readBaselineInput}); the tests build every
	 * world through this and hold the SQL reads equal to it.
	 */
	public static BaselineInput heads(List<? extends SafetyContextData> candidates, ReleaseChain chain, UUID component,
			boolean orgWide, List<SafetyContextRecordData> active) {
		Set<LevelKey> levelKeys = new HashSet<>();
		Set<LineKey> lineKeys = new HashSet<>();
		for (SafetyContextData c : candidates) {
			levelKeys.add(c.levelKey());
			lineKeys.add(c.lineKey());
		}
		List<SafetyContextRecordData> rows = active.stream()
			.filter(r -> r.getStatus() == RecordStatus.ACTIVE && chain.org().equals(r.getOrg()))
			.filter(r -> lineKeys.contains(r.lineKey()))
			.toList();
		List<SafetyContextRecordData> chainRows = rows.stream().filter(r -> onChain(r, chain)).toList();
		List<SafetyContextRecordData> exact = headsBy(chainRows.stream()
			.filter(r -> levelKeys.contains(r.levelKey())).toList(), r -> List.of(r.levelKey(), r.getScope()));
		List<SafetyContextRecordData> family = headsBy(rows.stream()
			.filter(r -> inFamily(r, component, orgWide) || onChain(r, chain)).toList(), SafetyContextData::lineKey);
		List<SafetyContextRecordData> chainHeads = headsBy(chainRows, r -> List.of(r.lineKey(), r.getScope()));
		List<SafetyContextRecordData> carryHeads = headsBy(shownForVersion(chainRows),
			r -> List.of(r.lineKey(), r.getScope()));
		return new BaselineInput(exact, family, chainHeads, carryHeads);
	}

	/** The rows the exact view shows for their own version: no ACTIVE chain row of the same level key is more specific. */
	static List<SafetyContextRecordData> shownForVersion(List<SafetyContextRecordData> chainRows) {
		Map<LevelKey, Integer> mostSpecific = new LinkedHashMap<>();
		for (SafetyContextRecordData r : chainRows) {
			if (r.getStatus() != RecordStatus.ACTIVE) continue;
			mostSpecific.merge(r.levelKey(), specificity(r.getScope()), Math::max);
		}
		return chainRows.stream()
			.filter(r -> r.getStatus() == RecordStatus.ACTIVE
				&& specificity(r.getScope()) == mostSpecific.get(r.levelKey()))
			.toList();
	}

	private static List<SafetyContextRecordData> headsBy(List<SafetyContextRecordData> rows,
			Function<SafetyContextRecordData, Object> group) {
		Map<Object, SafetyContextRecordData> heads = new LinkedHashMap<>();
		for (SafetyContextRecordData r : rows) {
			heads.merge(group.apply(r), r, (a, b) -> LATEST.compare(a, b) <= 0 ? a : b);
		}
		return heads.values().stream().sorted(LATEST).toList();
	}

	/**
	 * The row the release shows carried for {@code key}'s purl: none when {@code exact} has an
	 * ACTIVE row with the key's exact level key; else the latest carry head of the key's line.
	 */
	public static Optional<SafetyContextRecordData> carried(SafetyContextData key, List<SafetyContextRecordData> exact,
			List<SafetyContextRecordData> carryHeads) {
		LevelKey level = key.levelKey();
		if (exact.stream().anyMatch(r -> r.getStatus() == RecordStatus.ACTIVE && level.equals(r.levelKey()))) {
			return Optional.empty();
		}
		LineKey line = key.lineKey();
		return carryHeads.stream()
			.filter(r -> r.getStatus() == RecordStatus.ACTIVE && line.equals(r.lineKey())
				&& !level.equals(r.levelKey()))
			.min(LATEST);
	}

	/**
	 * The baseline of {@code candidate} at {@code scope}: the strictest outcome over
	 * SHOWN_ON_RELEASE (the most specific exact row at {@code scope} or broader), LATEST_FOR_PACKAGE
	 * (the family head of the line), LATEST_ON_CHAIN (the latest chain head of the line at
	 * {@code scope} or broader) and CARRIED_ON_RELEASE ({@link #carried}). Outcome order: DOWNGRADE,
	 * UNCOMPARABLE, UNCHANGED, UPGRADE; on equal outcomes the first source in {@link ComparedWith}
	 * order is named. NEW when no source exists.
	 */
	public static Baseline baseline(SafetyContextData candidate, AnalysisScope scope, BaselineInput in) {
		Baseline best = new Baseline(LevelChange.NEW, null, null);
		String label = label(candidate.getLevelNormalized(), candidate.getLevelRaw());
		for (Map.Entry<ComparedWith, SafetyContextRecordData> e : sources(candidate, scope, in).entrySet()) {
			SafetyContextRecordData r = e.getValue();
			LevelChange change = levelChange(true, r.getLevelRank(), label(r.getLevelNormalized(), r.getLevelRaw()),
				candidate.getLevelRank(), label);
			if (best.record() == null || strictness(change) > strictness(best.levelChange())) {
				best = new Baseline(change, r, e.getKey());
			}
		}
		return best;
	}

	/**
	 * A token of one proposal's decision baseline (SAFE-8 REQ-803): lower-case hex SHA-256 of the
	 * proposal uuid, the baseline record uuid (NONE without one) and the level change, joined by a
	 * pipe. Record uuids are random, so the token reveals none.
	 */
	public static String baselineToken(UUID proposal, Baseline b) {
		return Utils.sha256Hex(String.join("|", proposal.toString(),
			b.record() == null ? "NONE" : b.record().getUuid().toString(), b.levelChange().name()));
	}

	/** The present comparison sources of {@link #baseline}, in {@link ComparedWith} order. */
	static Map<ComparedWith, SafetyContextRecordData> sources(SafetyContextData candidate, AnalysisScope scope,
			BaselineInput in) {
		int s = specificity(scope);
		LevelKey level = candidate.levelKey();
		LineKey line = candidate.lineKey();
		Map<ComparedWith, SafetyContextRecordData> sources = new TreeMap<>();
		in.exact().stream()
			.filter(r -> r.getStatus() == RecordStatus.ACTIVE && level.equals(r.levelKey())
				&& specificity(r.getScope()) <= s)
			.max(Comparator.comparingInt((SafetyContextRecordData r) -> specificity(r.getScope())))
			.ifPresent(r -> sources.put(ComparedWith.SHOWN_ON_RELEASE, r));
		in.familyHeads().stream()
			.filter(r -> r.getStatus() == RecordStatus.ACTIVE && line.equals(r.lineKey()))
			.min(LATEST)
			.ifPresent(r -> sources.put(ComparedWith.LATEST_FOR_PACKAGE, r));
		in.chainHeads().stream()
			.filter(r -> r.getStatus() == RecordStatus.ACTIVE && line.equals(r.lineKey())
				&& specificity(r.getScope()) <= s)
			.min(LATEST)
			.ifPresent(r -> sources.put(ComparedWith.LATEST_ON_CHAIN, r));
		carried(candidate, in.exact(), in.carryHeads())
			.ifPresent(r -> sources.put(ComparedWith.CARRIED_ON_RELEASE, r));
		return sources;
	}

	/** DOWNGRADE, then UNCOMPARABLE, then UNCHANGED, then UPGRADE; NEW least. */
	static int strictness(LevelChange change) {
		return switch (change) {
			case DOWNGRADE -> 4;
			case UNCOMPARABLE -> 3;
			case UNCHANGED -> 2;
			case UPGRADE -> 1;
			case NEW -> 0;
		};
	}

	/**
	 * The release view: per level key the most specific ACTIVE row of {@code chainRows} (the rows
	 * at the release's chain targets for its inventory), naming the nearest broader ACTIVE row it
	 * hides; superseded rows pass through unchanged. Then, for each inventory purl and each line of
	 * {@code carryHeads} with the purl's package base, the {@link #carried} row when the purl has no
	 * exact row, marked carried. {@code carryComplete} false (the exact read was cut at its cap) gives
	 * no carried rows; a line missing from {@code carryHeads} gets none either.
	 */
	public static List<AppliedLevel> applied(Set<String> inventoryPurls, List<SafetyContextRecordData> chainRows,
			List<SafetyContextRecordData> carryHeads, boolean carryComplete) {
		Map<LevelKey, List<SafetyContextRecordData>> activeByKey = new LinkedHashMap<>();
		for (SafetyContextRecordData r : chainRows) {
			if (r.getStatus() == RecordStatus.ACTIVE) activeByKey.computeIfAbsent(r.levelKey(), k -> new ArrayList<>()).add(r);
		}
		List<AppliedLevel> out = new ArrayList<>();
		for (SafetyContextRecordData r : chainRows) {
			if (r.getStatus() != RecordStatus.ACTIVE) {
				out.add(new AppliedLevel(r, null, false, null));
				continue;
			}
			int mine = specificity(r.getScope());
			List<SafetyContextRecordData> same = activeByKey.get(r.levelKey());
			if (same.stream().anyMatch(o -> specificity(o.getScope()) > mine)) continue;
			SafetyContextRecordData overrides = same.stream()
				.filter(o -> specificity(o.getScope()) < mine)
				.max(Comparator.comparingInt((SafetyContextRecordData o) -> specificity(o.getScope())))
				.orElse(null);
			out.add(new AppliedLevel(r, overrides, false, null));
		}
		if (!carryComplete) return out;
		List<SafetyContextRecordData> exactActive = chainRows.stream()
			.filter(r -> r.getStatus() == RecordStatus.ACTIVE).toList();
		Map<String, List<LineKey>> linesByBase = new TreeMap<>();
		for (SafetyContextRecordData h : carryHeads) {
			List<LineKey> lines = linesByBase.computeIfAbsent(h.lineKey().packageBase(), b -> new ArrayList<>());
			if (!lines.contains(h.lineKey())) lines.add(h.lineKey());
		}
		for (String purl : inventoryPurls.stream().sorted().toList()) {
			List<LineKey> lines = linesByBase.get(SafetyContextData.packageBase(purl));
			if (lines == null) continue;
			for (LineKey line : lines) {
				SafetyContextRecordData key = new SafetyContextRecordData();
				key.setComponentPurl(purl);
				key.setSchemeKey(line.schemeKey());
				key.setBlueprintRefId(line.blueprintRefId());
				key.setAssetRefId(line.assetRefId());
				carried(key, exactActive, carryHeads)
					.ifPresent(c -> out.add(new AppliedLevel(c, null, true, purl)));
			}
		}
		return out;
	}

	/**
	 * The effective issuer from {@link ImportIssuerPolicy#decide}: honoured when the override lowered
	 * or raised trust, elevated when it raised it, ignored when a raise lacked the permission.
	 */
	public static Issuer effectiveIssuer(IssuerClass derived, IssuerClass override, boolean fawAtTarget) {
		ImportIssuerPolicy.IssuerDecision d = ImportIssuerPolicy.decide(derived, override, fawAtTarget);
		ImportOverrideOutcome o = d.outcome();
		return new Issuer(d.effective(), o == ImportOverrideOutcome.LOWERED || o == ImportOverrideOutcome.RAISED,
				o == ImportOverrideOutcome.RAISED, o == ImportOverrideOutcome.IGNORED);
	}

	public static Gate gate(IssuerClass issuer, LevelNote note, Integer rank, LevelChange change) {
		if (change == LevelChange.DOWNGRADE) return new Gate(TrustAction.STAGE, GateRule.DOWNGRADE);
		if (change == LevelChange.UNCOMPARABLE) return new Gate(TrustAction.STAGE, GateRule.UNCOMPARABLE);
		if (issuer == IssuerClass.THIRD_PARTY || issuer == null) {
			return new Gate(TrustAction.STAGE, GateRule.THIRD_PARTY_STAGE);
		}
		if (issuer == IssuerClass.SELF) return new Gate(TrustAction.AUTO_ACCEPT, GateRule.SELF_AUTO);
		if (note == LevelNote.CUSTOM_SCHEME) return new Gate(TrustAction.STAGE, GateRule.VENDOR_CUSTOM);
		if (note == LevelNote.DECOMPOSITION) return new Gate(TrustAction.STAGE, GateRule.VENDOR_DECOMPOSITION);
		if (note != LevelNote.OK || rank == null) return new Gate(TrustAction.STAGE, GateRule.VENDOR_UNMAPPED);
		if (rank == 0) return new Gate(TrustAction.STAGE, GateRule.VENDOR_BOTTOM);
		return new Gate(TrustAction.AUTO_ACCEPT, GateRule.VENDOR_AUTO);
	}

	/**
	 * The level compared with the ACTIVE record at the same identity. Unranked levels compare by
	 * their normalized label, else by their raw text ignoring case and separators.
	 */
	public static LevelChange levelChange(boolean activeExists, Integer activeRank, String activeLabel,
			Integer rank, String label) {
		if (!activeExists) return LevelChange.NEW;
		if (rank == null || activeRank == null) {
			return label != null && sameLabel(label, activeLabel) ? LevelChange.UNCHANGED : LevelChange.UNCOMPARABLE;
		}
		int cmp = Integer.compare(rank, activeRank);
		return cmp == 0 ? LevelChange.UNCHANGED : cmp > 0 ? LevelChange.UPGRADE : LevelChange.DOWNGRADE;
	}

	/** The label a level compares by: its normalized form, else its raw text. */
	public static String label(String normalized, String raw) {
		return normalized != null ? normalized : raw;
	}

	private static boolean sameLabel(String a, String b) {
		return b != null && SafetyContextData.squashLabel(a).equals(SafetyContextData.squashLabel(b));
	}
}
