/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.common.Utils;
import io.reliza.common.VersRanges;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextVersionRejectionRow;
import io.reliza.repositories.SafetyContextRecordRepository;
import io.reliza.service.SafetyContextTrustPolicy.LevelDecision;
import io.reliza.service.SafetyContextTrustPolicy.Rejection;
import lombok.extern.slf4j.Slf4j;

/**
 * SAFE-72 (D5 a): the hint a proposal list shows on a PENDING or ACCEPTED proposal P, "level X was
 * rejected on version Y", from reviewers' rejections of the same level on earlier versions of the
 * same package. SAFE-68's per-version hold is not changed: this class only reads.
 *
 * <p>A REJECTED proposal R counts for P (architecture d1) when it is in P's org and has P's package
 * base; its purl differs from P's and its version ({@link VersRanges#versionOf(String)}, an rpm or
 * deb epoch qualifier folded in) orders strictly below P's under P's version scheme
 * ({@link VersRanges#ascending}, d2); it has P's scheme match key; it is a person's rejection
 * ({@link SafetyContextTrustPolicy#countsAsReviewerRejection}); its level is P's level strictly
 * ({@link SafetyContextTrustPolicy#sameLevel}); and it still holds on its own purl
 * ({@link SafetyContextTrustPolicy#rejectionHolds}, SAFE-68's clearing rule). Of the qualifying
 * rejections the caller may read (the caller's predicate, d5), the most recently decided gives Y and
 * X, and the count is the number of other distinct earlier versions (d3, {@link #pick}). The caller
 * decides readability; this class is not given the user.
 *
 * <p>It writes nothing and takes no lock: a rejection decided while a list is read may or may not
 * be shown. Per call it makes at most one rejection read and one acceptance read, each batched over
 * the candidates' package bases, and asks the caller to preload the releases it needs in one batch.
 */
@Slf4j
@Service
public class SafetyContextVersionHints {

	/** The hint of one proposal: the version (epoch folded in) and level of the shown rejection, and the other versions. */
	public record RejectedVersionHint(String version, String level, int otherVersionCount) {}

	/** One qualifying rejection: its row, upload release, purl and version (epoch folded in). */
	public record VersionRejection(Rejection rejection, UUID releaseUuid, String componentPurl, String version) {}

	/** The caller's per-response light release memo: filled once in bulk, then read. */
	public interface ReleaseLookup {
		/** Loads, in one batch read, those of {@code releases} in {@code org} the memo does not hold yet. */
		void preload(UUID org, Set<UUID> releases);

		/** The release from the memo, in {@code org}; empty when it did not load. */
		Optional<ReleaseData> release(UUID org, UUID release);
	}

	/** The d3 order: latest actedAt first (missing last), then version, then scope target. */
	private static final Comparator<VersionRejection> MOST_RECENT_FIRST = Comparator
		.comparing((VersionRejection r) -> r.rejection().decision().decidedAt(),
			Comparator.nullsLast(Comparator.<Instant>reverseOrder()))
		.thenComparing(VersionRejection::version)
		.thenComparing(r -> r.rejection().decision().scope() == null ? "" : r.rejection().decision().scope().name())
		.thenComparing(r -> Objects.toString(r.rejection().decision().scopeUuid(), ""));

	@Autowired private SafetyContextProposalRepository proposalRepository;
	@Autowired private SafetyContextRecordRepository recordRepository;

	/** A candidate proposal with what the rules read of it. */
	private record Candidate(SafetyContextProposalData proposal, String base, String scheme, String version) {}

	/**
	 * The hint of each PENDING or ACCEPTED proposal of {@code org} among {@code proposals} that has
	 * one, by proposal uuid; proposals without a hint are absent. {@code releases} is the caller's
	 * light release memo, {@code readable} its d5 predicate (memoized by the caller).
	 */
	public Map<UUID, RejectedVersionHint> hintsFor(UUID org, List<SafetyContextProposalData> proposals,
			ReleaseLookup releases, Predicate<VersionRejection> readable) {
		// 1. candidates
		List<Candidate> candidates = new ArrayList<>();
		for (SafetyContextProposalData p : proposals) {
			if (org == null || !org.equals(p.getOrg())) continue;
			if (p.getStatus() != ProposalStatus.PENDING && p.getStatus() != ProposalStatus.ACCEPTED) continue;
			String base = SafetyContextData.packageBase(p.getComponentPurl());
			String version = VersRanges.versionOf(p.getComponentPurl());
			if (p.getSchemeKey() == null || base == null || version == null) continue;
			candidates.add(new Candidate(p, base, SafetyContextData.schemeMatchKey(p.getSchemeKey()), version));
		}
		if (candidates.isEmpty()) return Map.of();

		// 2. one rejection read over the candidates' package bases
		Set<String> bases = new TreeSet<>();
		for (Candidate c : candidates) bases.add(c.base());
		Map<String, List<VersionRejection>> byBase = new HashMap<>();
		for (SafetyContextVersionRejectionRow row : proposalRepository.findRejectionsForPackageBases(org.toString(),
				Utils.OM.writeValueAsString(bases), RejectKind.UPLOAD_UNDONE.name())) {
			SafetyContextHoldReads.RejectionRow parsed = SafetyContextService.rejectionRow(row);
			Rejection r = parsed.rejection();
			if (!SafetyContextTrustPolicy.countsAsReviewerRejection(r.kind(), r.hasActor())) continue;
			String version = VersRanges.versionOf(row.getComponentPurl());
			if (version == null) {
				log.debug("Safety context version hint: rejection purl without a readable version skipped: purl={}",
					row.getComponentPurl());
				continue;
			}
			byBase.computeIfAbsent(SafetyContextData.packageBase(row.getComponentPurl()), b -> new ArrayList<>())
				.add(new VersionRejection(r, parsed.releaseUuid(), row.getComponentPurl(), version));
		}

		// 3. per candidate: scheme, level, then purl and version (cheapest first)
		Map<List<String>, Boolean> earlierMemo = new HashMap<>();
		Map<Candidate, List<VersionRejection>> kept = new IdentityHashMap<>();
		Map<VersionRejection, Boolean> allKept = new IdentityHashMap<>();
		for (Candidate c : candidates) {
			List<VersionRejection> rows = byBase.getOrDefault(c.base(), List.of()).stream()
				.filter(r -> Objects.equals(c.scheme(), SafetyContextData.schemeMatchKey(r.rejection().decision().schemeKey())))
				.filter(r -> SafetyContextTrustPolicy.sameLevel(r.rejection().decision(), c.proposal()))
				.filter(r -> !r.componentPurl().equals(c.proposal().getComponentPurl()))
				.filter(r -> earlierMemo.computeIfAbsent(List.of(c.base(), c.version(), r.version()),
					k -> earlier(c.proposal().getComponentPurl(), c.version(), r.version())))
				.toList();
			if (rows.isEmpty()) continue;
			kept.put(c, rows);
			for (VersionRejection r : rows) allKept.put(r, Boolean.TRUE);
		}
		if (kept.isEmpty()) return Map.of();

		// 3a. one release preload for every release steps 5 and 6 can ask for
		Set<UUID> toLoad = new TreeSet<>();
		for (VersionRejection r : allKept.keySet()) {
			if (r.releaseUuid() != null) toLoad.add(r.releaseUuid());
			LevelDecision d = r.rejection().decision();
			if (d.scope() == AnalysisScope.RELEASE && d.scopeUuid() != null) toLoad.add(d.scopeUuid());
		}
		if (!toLoad.isEmpty()) releases.preload(org, toLoad);

		// 4. one acceptance read over the kept rows' package bases, grouped by purl
		Set<String> keptBases = new TreeSet<>();
		for (VersionRejection r : allKept.keySet()) keptBases.add(SafetyContextData.packageBase(r.componentPurl()));
		Map<String, List<LevelDecision>> acceptancesByPurl = new HashMap<>();
		recordRepository.findManualAcceptancesForPackageBases(org.toString(), Utils.OM.writeValueAsString(keptBases),
				AcceptedVia.MANUAL.name())
			.forEach(row -> acceptancesByPurl.computeIfAbsent(row.getComponentPurl(), u -> new ArrayList<>())
				.add(SafetyContextService.levelDecision(row)));

		// 5-7. per candidate: still holds, readable, then the hint
		Map<VersionRejection, Rejection> withChain = new IdentityHashMap<>();
		Map<VersionRejection, Boolean> readableMemo = new IdentityHashMap<>();
		Map<List<Object>, Integer> countMemo = new HashMap<>();
		Map<UUID, RejectedVersionHint> out = new HashMap<>();
		for (Map.Entry<Candidate, List<VersionRejection>> e : kept.entrySet()) {
			Candidate c = e.getKey();
			SafetyContextProposalData p = c.proposal();
			List<VersionRejection> qualifying = new ArrayList<>();
			for (VersionRejection r : e.getValue()) {
				List<LevelDecision> acceptances = acceptancesByPurl.getOrDefault(r.componentPurl(), List.of());
				Rejection rejection = r.rejection();
				// The chain is needed only where an acceptance passes the level and time conditions.
				if (acceptances.stream().anyMatch(a ->
						SafetyContextTrustPolicy.clearsOnLevelAndTime(a, r.rejection().decision(), p))) {
					rejection = withChain.computeIfAbsent(r, x -> chained(org, x, releases));
				}
				if (!SafetyContextTrustPolicy.rejectionHolds(p, List.of(rejection), acceptances)) continue;
				if (!readableMemo.computeIfAbsent(r, readable::test)) continue;
				qualifying.add(r);
			}
			if (qualifying.isEmpty()) continue;
			String purl = p.getComponentPurl();
			out.put(p.getUuid(), pick(qualifying, strings -> countMemo.computeIfAbsent(List.of(c.base(), strings),
				k -> VersRanges.ascending(purl, strings).map(List::size).orElse(strings.size()))));
		}
		return out;
	}

	/** {@code r}'s rejection with the chain of its upload release (SAFE-68's fallback when it names none or it is gone). */
	private static Rejection chained(UUID org, VersionRejection r, ReleaseLookup releases) {
		Rejection x = r.rejection();
		Optional<ReleaseData> release = r.releaseUuid() == null ? Optional.empty() : releases.release(org, r.releaseUuid());
		return new Rejection(x.decision(), x.kind(), x.hasActor(),
			SafetyContextService.chainOf(org, x.decision().scope(), x.decision().scopeUuid(), release));
	}

	/**
	 * Whether {@code vR} is strictly earlier than {@code vP} under the version scheme of {@code purlP}:
	 * {@link VersRanges#ascending} returns two versions with {@code vR} first. An empty result (a version
	 * the scheme cannot read or order), one version (the same version) or {@code vR} second is false.
	 */
	static boolean earlier(String purlP, String vP, String vR) {
		Optional<List<String>> order = VersRanges.ascending(purlP, List.of(vP, vR));
		return order.isPresent() && order.get().size() == 2 && order.get().get(0).equals(vR);
	}

	/**
	 * The d3 hint of {@code qualifying} (not empty): the most recently decided rejection's version and
	 * level label, and the number of distinct versions among all of them minus one, where
	 * {@code distinctVersions} counts the sorted distinct version strings (asked only for two or more).
	 */
	static RejectedVersionHint pick(List<VersionRejection> qualifying, ToIntFunction<List<String>> distinctVersions) {
		VersionRejection shown = qualifying.stream().min(MOST_RECENT_FIRST).orElseThrow();
		Set<String> strings = new TreeSet<>();
		for (VersionRejection r : qualifying) strings.add(r.version());
		int distinct = strings.size() < 2 ? strings.size() : distinctVersions.applyAsInt(List.copyOf(strings));
		LevelDecision d = shown.rejection().decision();
		return new RejectedVersionHint(shown.version(), SafetyContextTrustPolicy.label(d.levelNormalized(), d.levelRaw()),
			Math.max(0, distinct - 1));
	}
}
