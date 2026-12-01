/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import io.reliza.model.AnalysisScope;
import io.reliza.model.IssuerClass;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelKey;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.service.SafetyContextTrustPolicy.ReleaseChain;

/**
 * The world of SAFE-2 architecture 3.10, for the pure baseline tests and the SQL-equals-Java
 * integration test: org O; component K with branch Bm (releases R and R1) and branch Bx (release
 * R2); component L with branch BL (release RL). Levels are IEC 62304 classes of package X for
 * blueprint bp-1 and asset a1 unless a test says otherwise.
 */
final class SafetyBaselineWorld {

	static final String SCHEME = "IEC-62304";
	static final String CUSTOM_SCHEME = "CUSTOM:acme-hazard-tier";
	static final String X_BASE = "pkg:generic/acme/x";
	static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");

	final UUID org;
	final UUID k = UUID.randomUUID();
	final UUID l = UUID.randomUUID();
	final UUID bm = UUID.randomUUID();
	final UUID bx = UUID.randomUUID();
	final UUID bl = UUID.randomUUID();
	final UUID r = UUID.randomUUID();
	final UUID r1 = UUID.randomUUID();
	final UUID r2 = UUID.randomUUID();
	final UUID rl = UUID.randomUUID();

	SafetyBaselineWorld() {
		this(UUID.randomUUID());
	}

	SafetyBaselineWorld(UUID org) {
		this.org = org;
	}

	static String x(String version) {
		return X_BASE + "@" + version;
	}

	ReleaseChain chain(UUID release) {
		if (release.equals(r) || release.equals(r1)) return new ReleaseChain(org, release, bm, k);
		if (release.equals(r2)) return new ReleaseChain(org, release, bx, k);
		if (release.equals(rl)) return new ReleaseChain(org, release, bl, l);
		throw new IllegalArgumentException("not a release of this world");
	}

	/** The scope target of {@code scope} on {@code release}'s chain. */
	UUID target(AnalysisScope scope, UUID release) {
		ReleaseChain c = chain(release);
		return switch (scope) {
			case RELEASE -> c.release();
			case BRANCH -> c.branch();
			case COMPONENT -> c.component();
			case ORG -> org;
			default -> throw new IllegalArgumentException(scope.name());
		};
	}

	/** An ACTIVE IEC 62304 record; {@code level} is A, B or C; accepted {@code t} seconds after T0. */
	SafetyContextRecordData row(AnalysisScope scope, UUID scopeUuid, UUID releaseComponent, String purl, String level,
			long t) {
		SafetyContextRecordData d = new SafetyContextRecordData();
		fill(d, scope, scopeUuid, purl, level);
		d.setReleaseComponent(releaseComponent);
		d.setAcceptedAt(T0.plusSeconds(t));
		d.setStatus(RecordStatus.ACTIVE);
		return d;
	}

	/** A custom-scheme (unranked) record with label {@code label}. */
	SafetyContextRecordData customRow(AnalysisScope scope, UUID scopeUuid, UUID releaseComponent, String purl,
			String label, long t) {
		SafetyContextRecordData d = row(scope, scopeUuid, releaseComponent, purl, "A", t);
		custom(d, label);
		return d;
	}

	/** A SELF candidate uploaded on {@code release} at {@code scope}. */
	SafetyContextProposalData candidate(AnalysisScope scope, UUID release, String purl, String level) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		fill(d, scope, target(scope, release), purl, level);
		d.setReleaseUuid(release);
		d.setReleaseComponent(chain(release).component());
		d.setIssuerClassEffective(IssuerClass.SELF);
		return d;
	}

	SafetyContextProposalData customCandidate(AnalysisScope scope, UUID release, String purl, String label) {
		SafetyContextProposalData d = candidate(scope, release, purl, "A");
		custom(d, label);
		return d;
	}

	private void fill(SafetyContextData d, AnalysisScope scope, UUID scopeUuid, String purl, String level) {
		d.setUuid(UUID.randomUUID());
		d.setOrg(org);
		d.setScope(scope);
		d.setScopeUuid(scopeUuid);
		d.setComponentPurl(purl);
		d.setSchemeKey(SCHEME);
		d.setBlueprintRefId("bp-1");
		d.setAssetRefId("a1");
		d.setLevelRaw("class-" + level.toLowerCase());
		d.setLevelNormalized("Class " + level);
		d.setLevelRank("ABC".indexOf(level));
		d.setLevelNote(LevelNote.OK);
	}

	private static void custom(SafetyContextData d, String label) {
		d.setSchemeKey(CUSTOM_SCHEME);
		d.setLevelRaw(label);
		d.setLevelNormalized(null);
		d.setLevelRank(null);
		d.setLevelNote(LevelNote.CUSTOM_SCHEME);
	}

	/**
	 * Round 2's carry over full rows, kept as the oracle: among ACTIVE rows at the chain targets
	 * with the key's line and another purl, per purl the most specific, then the latest; none when
	 * the key's own level key has a chain row.
	 */
	static Optional<SafetyContextRecordData> oracleCarried(SafetyContextData key, ReleaseChain chain,
			List<SafetyContextRecordData> rows) {
		List<SafetyContextRecordData> onChain = rows.stream()
			.filter(x -> x.getStatus() == RecordStatus.ACTIVE && SafetyContextTrustPolicy.onChain(x, chain)).toList();
		LevelKey level = key.levelKey();
		if (onChain.stream().anyMatch(x -> level.equals(x.levelKey()))) return Optional.empty();
		Map<String, SafetyContextRecordData> perPurl = new HashMap<>();
		for (SafetyContextRecordData x : onChain) {
			if (!key.lineKey().equals(x.lineKey())) continue;
			perPurl.merge(x.getComponentPurl(), x, (a, b) -> SafetyContextTrustPolicy.specificity(a.getScope())
				>= SafetyContextTrustPolicy.specificity(b.getScope()) ? a : b);
		}
		return perPurl.values().stream().min(SafetyContextTrustPolicy.LATEST);
	}

	/** The latest ACTIVE row of the key's line in the family or on the chain, over full rows. */
	static Optional<SafetyContextRecordData> oracleFamilyLatest(SafetyContextData key, ReleaseChain chain,
			UUID component, boolean orgWide, List<SafetyContextRecordData> rows) {
		return rows.stream()
			.filter(x -> x.getStatus() == RecordStatus.ACTIVE && key.lineKey().equals(x.lineKey()))
			.filter(x -> SafetyContextTrustPolicy.inFamily(x, component, orgWide)
				|| SafetyContextTrustPolicy.onChain(x, chain))
			.min(SafetyContextTrustPolicy.LATEST);
	}

	/** One multi-row cell of 3.10 Part 2: the existing rows, the candidate and the expected baseline. */
	record Cell(String name, List<SafetyContextRecordData> rows, SafetyContextProposalData candidate, UUID release,
			LevelChange outcome, ComparedWith comparedWith, SafetyContextRecordData record) {}

	/** 3.10 Part 2, s1 to s18 ("t0 < t1 < t2" as seconds 0, 1, 2 after T0). */
	List<Cell> part2() {
		List<Cell> out = new ArrayList<>();
		AnalysisScope rel = AnalysisScope.RELEASE;
		AnalysisScope br = AnalysisScope.BRANCH;
		AnalysisScope comp = AnalysisScope.COMPONENT;
		AnalysisScope o = AnalysisScope.ORG;
		SafetyContextRecordData c;
		SafetyContextRecordData b;
		SafetyContextRecordData a;

		c = row(comp, k, k, x("1.0"), "C", 1);
		b = row(rel, r1, k, x("1.0"), "B", 2);
		out.add(new Cell("s1", List.of(c, b), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.LATEST_ON_CHAIN, c));
		c = row(comp, k, k, x("1.0"), "C", 1);
		b = row(br, bx, k, x("1.0"), "B", 2);
		out.add(new Cell("s2", List.of(c, b), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.LATEST_ON_CHAIN, c));
		c = row(comp, k, k, x("1.0"), "C", 1);
		b = row(rel, r1, k, x("1.0"), "B", 2);
		out.add(new Cell("s3", List.of(c, b), candidate(comp, r1, x("1.1"), "B"), r1,
			LevelChange.DOWNGRADE, ComparedWith.LATEST_ON_CHAIN, c));
		a = row(o, org, k, x("1.1"), "A", 0);
		c = row(comp, k, k, x("1.0"), "C", 1);
		b = row(rel, r1, k, x("1.0"), "B", 2);
		out.add(new Cell("s4", List.of(a, c, b), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.LATEST_ON_CHAIN, c));
		a = row(o, org, k, x("1.1"), "A", 0);
		c = row(comp, k, k, x("1.0"), "C", 1);
		out.add(new Cell("s5", List.of(a, c), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.LATEST_FOR_PACKAGE, c));
		c = row(comp, k, k, x("1.0"), "C", 0);
		a = row(o, org, k, x("1.1"), "A", 1);
		out.add(new Cell("s6", List.of(c, a), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.UPGRADE, ComparedWith.SHOWN_ON_RELEASE, a));
		c = row(comp, k, k, x("1.0"), "C", 1);
		a = row(o, org, k, x("1.0"), "A", 2);
		out.add(new Cell("s7", List.of(c, a), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.CARRIED_ON_RELEASE, c));
		c = row(comp, k, k, x("1.0"), "C", 1);
		b = row(comp, k, k, x("2.0"), "B", 2);
		out.add(new Cell("s8", List.of(c, b), candidate(comp, r, x("2.1"), "B"), r,
			LevelChange.UNCHANGED, ComparedWith.LATEST_FOR_PACKAGE, b));
		c = row(rel, r1, k, x("1.0"), "C", 1);
		b = row(comp, k, k, x("2.0"), "B", 2);
		out.add(new Cell("s9", List.of(c, b), candidate(comp, r, x("2.1"), "B"), r,
			LevelChange.UNCHANGED, ComparedWith.LATEST_FOR_PACKAGE, b));
		c = row(rel, r1, k, x("1.0"), "C", 1);
		b = row(rel, r2, k, x("2.0"), "B", 2);
		out.add(new Cell("s10", List.of(c, b), candidate(rel, r, x("2.1"), "B"), r,
			LevelChange.UNCHANGED, ComparedWith.LATEST_FOR_PACKAGE, b));
		c = row(rel, r1, k, x("1.0"), "C", 1);
		out.add(new Cell("s11", List.of(c), candidate(rel, r, x("1.1"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.LATEST_FOR_PACKAGE, c));
		c = row(br, bm, k, x("1.0"), "C", 1);
		b = row(br, bx, k, x("1.0"), "B", 2);
		SafetyContextRecordData c11 = row(rel, r, k, x("1.1"), "C", 0);
		out.add(new Cell("s12", List.of(c, b, c11), candidate(br, r, x("1.1"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.LATEST_ON_CHAIN, c));
		c = row(br, bm, k, x("1.0"), "C", 1);
		b = row(br, bx, k, x("1.0"), "B", 2);
		out.add(new Cell("s13", List.of(c, b), candidate(br, r2, x("1.1"), "B"), r2,
			LevelChange.UNCHANGED, ComparedWith.LATEST_FOR_PACKAGE, b));
		c = row(br, bm, k, x("1.0"), "C", 0);
		b = row(comp, k, k, x("1.0"), "B", 1);
		out.add(new Cell("s14", List.of(c, b), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.CARRIED_ON_RELEASE, c));
		a = row(o, org, k, x("0.9"), "A", 0);
		c = row(rel, r1, k, x("1.0"), "C", 1);
		out.add(new Cell("s15", List.of(a, c), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.LATEST_FOR_PACKAGE, c));
		c = row(rel, r1, k, x("1.0"), "C", 0);
		a = row(o, org, k, x("0.9"), "A", 1);
		out.add(new Cell("s16", List.of(c, a), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.UPGRADE, ComparedWith.LATEST_FOR_PACKAGE, a));
		c = row(rel, r, k, x("1.0"), "C", 0);
		out.add(new Cell("s17", List.of(c), candidate(comp, r, x("1.0"), "B"), r,
			LevelChange.DOWNGRADE, ComparedWith.LATEST_FOR_PACKAGE, c));
		c = row(rel, r1, k, x("1.0"), "C", 1);
		b = row(rel, r2, k, x("1.0"), "B", 2);
		out.add(new Cell("s18", List.of(c, b), candidate(comp, r, x("1.1"), "B"), r,
			LevelChange.UNCHANGED, ComparedWith.LATEST_FOR_PACKAGE, b));
		return out;
	}
}
