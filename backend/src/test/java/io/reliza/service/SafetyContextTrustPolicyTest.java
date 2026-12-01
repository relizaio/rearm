/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.IssuerClass;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.TrustAction;

class SafetyContextTrustPolicyTest {

	private static void assertGate(TrustAction action, GateRule rule, SafetyContextTrustPolicy.Gate gate) {
		assertEquals(action, gate.action());
		assertEquals(rule, gate.rule());
	}

	/** A scope-less row ranks below every real scope: release over branch over component over org. */
	@Test
	void specificityOfNullScopeIsZero() {
		assertEquals(0, SafetyContextTrustPolicy.specificity(null));
		assertTrue(SafetyContextTrustPolicy.specificity(AnalysisScope.ORG) > SafetyContextTrustPolicy.specificity(null));
	}

	/** {@link SafetyContextTrustPolicy#strictness}: DOWNGRADE highest, then UNCOMPARABLE, UNCHANGED, UPGRADE, NEW lowest. */
	@Test
	void strictnessOrdersOutcomesDowngradeFirstUpgradeLast() {
		assertEquals(4, SafetyContextTrustPolicy.strictness(LevelChange.DOWNGRADE));
		assertEquals(3, SafetyContextTrustPolicy.strictness(LevelChange.UNCOMPARABLE));
		assertEquals(2, SafetyContextTrustPolicy.strictness(LevelChange.UNCHANGED));
		assertEquals(1, SafetyContextTrustPolicy.strictness(LevelChange.UPGRADE));
		assertEquals(0, SafetyContextTrustPolicy.strictness(LevelChange.NEW));
	}

	/**
	 * p1 (SAFE-8 REQ-803): the staleness token is equal for equal inputs, differs when the record,
	 * NONE vs a record, the level change or the proposal differ, and is 64 lower-case hex characters.
	 */
	@Test
	void baselineToken() {
		UUID proposal = UUID.randomUUID();
		SafetyContextRecordData r = new SafetyContextRecordData();
		r.setUuid(UUID.randomUUID());
		SafetyContextRecordData other = new SafetyContextRecordData();
		other.setUuid(UUID.randomUUID());
		SafetyContextTrustPolicy.Baseline b = new SafetyContextTrustPolicy.Baseline(LevelChange.DOWNGRADE, r,
			ComparedWith.SHOWN_ON_RELEASE);
		String t = SafetyContextTrustPolicy.baselineToken(proposal, b);
		assertTrue(t.matches("[0-9a-f]{64}"), t);
		SafetyContextRecordData sameUuid = new SafetyContextRecordData();
		sameUuid.setUuid(r.getUuid());
		assertEquals(t, SafetyContextTrustPolicy.baselineToken(proposal,
			new SafetyContextTrustPolicy.Baseline(LevelChange.DOWNGRADE, sameUuid, ComparedWith.LATEST_FOR_PACKAGE)),
			"equal inputs (proposal, record uuid, level change) give one token");
		assertEquals(Utils.sha256Hex(proposal + "|" + r.getUuid() + "|DOWNGRADE"), t);
		Set<String> tokens = Set.of(t,
			SafetyContextTrustPolicy.baselineToken(proposal,
				new SafetyContextTrustPolicy.Baseline(LevelChange.DOWNGRADE, other, ComparedWith.SHOWN_ON_RELEASE)),
			SafetyContextTrustPolicy.baselineToken(proposal, new SafetyContextTrustPolicy.Baseline(LevelChange.NEW, null, null)),
			SafetyContextTrustPolicy.baselineToken(proposal,
				new SafetyContextTrustPolicy.Baseline(LevelChange.UPGRADE, r, ComparedWith.SHOWN_ON_RELEASE)),
			SafetyContextTrustPolicy.baselineToken(UUID.randomUUID(), b));
		assertEquals(5, tokens.size(), "record, NONE, level change and proposal each change the token");
		assertEquals(Utils.sha256Hex(proposal + "|NONE|NEW"),
			SafetyContextTrustPolicy.baselineToken(proposal, new SafetyContextTrustPolicy.Baseline(LevelChange.NEW, null, null)));
	}

	/**
	 * VENDOR_UNMAPPED fires on an unmapped note alone (rank present) and on a missing rank alone
	 * (note OK), not only when both hold together.
	 */
	@Test
	void unmappedNoteOrMissingRankEachStageAloneAsVendorUnmapped() {
		assertGate(TrustAction.STAGE, GateRule.VENDOR_UNMAPPED,
			SafetyContextTrustPolicy.gate(IssuerClass.VENDOR, LevelNote.UNMAPPED, 5, LevelChange.NEW));
		SafetyContextTrustPolicy.Gate g = assertDoesNotThrow(() ->
			SafetyContextTrustPolicy.gate(IssuerClass.VENDOR, LevelNote.OK, null, LevelChange.NEW));
		assertGate(TrustAction.STAGE, GateRule.VENDOR_UNMAPPED, g);
	}

	/**
	 * SAFE-2: the downgrade gate's baseline (REQ-200), the head reads' Java reference (REQ-214)
	 * and the release view (REQ-204, REQ-205, REQ-215), in the world of architecture 3.10.
	 */
	@Nested
	class Baseline {

		private final SafetyBaselineWorld w = new SafetyBaselineWorld();

		private SafetyContextTrustPolicy.BaselineInput heads(SafetyContextData candidate, UUID release,
				List<SafetyContextRecordData> rows) {
			return SafetyContextTrustPolicy.heads(List.of(candidate), w.chain(release), w.chain(release).component(),
				candidate.getScope() == AnalysisScope.ORG, rows);
		}

		private SafetyContextTrustPolicy.Baseline baseline(SafetyContextData candidate, UUID release,
				List<SafetyContextRecordData> rows) {
			return SafetyContextTrustPolicy.baseline(candidate, candidate.getScope(), heads(candidate, release, rows));
		}

		/** REQ-213: never less strict than R's carried row, nor than the family's latest row of the line. */
		private void assertReq213(SafetyContextData c, UUID release, List<SafetyContextRecordData> rows,
				SafetyContextTrustPolicy.Baseline got, String msg) {
			boolean orgWide = c.getScope() == AnalysisScope.ORG;
			for (Optional<SafetyContextRecordData> ref : List.of(
					SafetyBaselineWorld.oracleCarried(c, w.chain(release), rows),
					SafetyBaselineWorld.oracleFamilyLatest(c, w.chain(release), w.chain(release).component(), orgWide, rows))) {
				if (ref.isEmpty()) continue;
				LevelChange vs = SafetyContextTrustPolicy.levelChange(true, ref.get().getLevelRank(),
					SafetyContextTrustPolicy.label(ref.get().getLevelNormalized(), ref.get().getLevelRaw()),
					c.getLevelRank(), SafetyContextTrustPolicy.label(c.getLevelNormalized(), c.getLevelRaw()));
				assertTrue(SafetyContextTrustPolicy.strictness(got.levelChange()) >= SafetyContextTrustPolicy.strictness(vs),
					msg + ": REQ-213, " + got.levelChange() + " is less strict than " + vs);
			}
		}

		/** 3.10 Part 1: cell, candidate scope, placement of the one existing row, version, sources, comparedWith. */
		static Stream<Arguments> part1() {
			String[] rows = {
				"b1 RELEASE ORG SAME AFG SHOWN_ON_RELEASE",
				"b2 RELEASE ORG PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b3 RELEASE COMPONENT_K SAME AFG SHOWN_ON_RELEASE",
				"b4 RELEASE COMPONENT_K PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b5 RELEASE COMPONENT_L SAME - -",
				"b6 RELEASE COMPONENT_L PREVIOUS - -",
				"b7 RELEASE BRANCH_R SAME AFG SHOWN_ON_RELEASE",
				"b8 RELEASE BRANCH_R PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b9 RELEASE BRANCH_OTHER_K SAME F LATEST_FOR_PACKAGE",
				"b10 RELEASE BRANCH_OTHER_K PREVIOUS F LATEST_FOR_PACKAGE",
				"b11 RELEASE BRANCH_L SAME - -",
				"b12 RELEASE BRANCH_L PREVIOUS - -",
				"b13 RELEASE RELEASE_R SAME AFG SHOWN_ON_RELEASE",
				"b14 RELEASE RELEASE_R PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b15 RELEASE RELEASE_OTHER_K SAME F LATEST_FOR_PACKAGE",
				"b16 RELEASE RELEASE_OTHER_K PREVIOUS F LATEST_FOR_PACKAGE",
				"b17 RELEASE RELEASE_L SAME - -",
				"b18 RELEASE RELEASE_L PREVIOUS - -",
				"b19 BRANCH ORG SAME AFG SHOWN_ON_RELEASE",
				"b20 BRANCH ORG PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b21 BRANCH COMPONENT_K SAME AFG SHOWN_ON_RELEASE",
				"b22 BRANCH COMPONENT_K PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b23 BRANCH COMPONENT_L SAME - -",
				"b24 BRANCH COMPONENT_L PREVIOUS - -",
				"b25 BRANCH BRANCH_R SAME AFG SHOWN_ON_RELEASE",
				"b26 BRANCH BRANCH_R PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b27 BRANCH BRANCH_OTHER_K SAME F LATEST_FOR_PACKAGE",
				"b28 BRANCH BRANCH_OTHER_K PREVIOUS F LATEST_FOR_PACKAGE",
				"b29 BRANCH BRANCH_L SAME - -",
				"b30 BRANCH BRANCH_L PREVIOUS - -",
				"b31 BRANCH RELEASE_R SAME F LATEST_FOR_PACKAGE",
				"b32 BRANCH RELEASE_R PREVIOUS FC LATEST_FOR_PACKAGE",
				"b33 BRANCH RELEASE_OTHER_K SAME F LATEST_FOR_PACKAGE",
				"b34 BRANCH RELEASE_OTHER_K PREVIOUS F LATEST_FOR_PACKAGE",
				"b35 BRANCH RELEASE_L SAME - -",
				"b36 BRANCH RELEASE_L PREVIOUS - -",
				"b37 COMPONENT ORG SAME AFG SHOWN_ON_RELEASE",
				"b38 COMPONENT ORG PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b39 COMPONENT COMPONENT_K SAME AFG SHOWN_ON_RELEASE",
				"b40 COMPONENT COMPONENT_K PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b41 COMPONENT COMPONENT_L SAME - -",
				"b42 COMPONENT COMPONENT_L PREVIOUS - -",
				"b43 COMPONENT BRANCH_R SAME F LATEST_FOR_PACKAGE",
				"b44 COMPONENT BRANCH_R PREVIOUS FC LATEST_FOR_PACKAGE",
				"b45 COMPONENT BRANCH_OTHER_K SAME F LATEST_FOR_PACKAGE",
				"b46 COMPONENT BRANCH_OTHER_K PREVIOUS F LATEST_FOR_PACKAGE",
				"b47 COMPONENT BRANCH_L SAME - -",
				"b48 COMPONENT BRANCH_L PREVIOUS - -",
				"b49 COMPONENT RELEASE_R SAME F LATEST_FOR_PACKAGE",
				"b50 COMPONENT RELEASE_R PREVIOUS FC LATEST_FOR_PACKAGE",
				"b51 COMPONENT RELEASE_OTHER_K SAME F LATEST_FOR_PACKAGE",
				"b52 COMPONENT RELEASE_OTHER_K PREVIOUS F LATEST_FOR_PACKAGE",
				"b53 COMPONENT RELEASE_L SAME - -",
				"b54 COMPONENT RELEASE_L PREVIOUS - -",
				"b55 ORG ORG SAME AFG SHOWN_ON_RELEASE",
				"b56 ORG ORG PREVIOUS FGC LATEST_FOR_PACKAGE",
				"b57 ORG COMPONENT_K SAME F LATEST_FOR_PACKAGE",
				"b58 ORG COMPONENT_K PREVIOUS FC LATEST_FOR_PACKAGE",
				"b59 ORG COMPONENT_L SAME F LATEST_FOR_PACKAGE",
				"b60 ORG COMPONENT_L PREVIOUS F LATEST_FOR_PACKAGE",
				"b61 ORG BRANCH_R SAME F LATEST_FOR_PACKAGE",
				"b62 ORG BRANCH_R PREVIOUS FC LATEST_FOR_PACKAGE",
				"b63 ORG BRANCH_OTHER_K SAME F LATEST_FOR_PACKAGE",
				"b64 ORG BRANCH_OTHER_K PREVIOUS F LATEST_FOR_PACKAGE",
				"b65 ORG BRANCH_L SAME F LATEST_FOR_PACKAGE",
				"b66 ORG BRANCH_L PREVIOUS F LATEST_FOR_PACKAGE",
				"b67 ORG RELEASE_R SAME F LATEST_FOR_PACKAGE",
				"b68 ORG RELEASE_R PREVIOUS FC LATEST_FOR_PACKAGE",
				"b69 ORG RELEASE_OTHER_K SAME F LATEST_FOR_PACKAGE",
				"b70 ORG RELEASE_OTHER_K PREVIOUS F LATEST_FOR_PACKAGE",
				"b71 ORG RELEASE_L SAME F LATEST_FOR_PACKAGE",
				"b72 ORG RELEASE_L PREVIOUS F LATEST_FOR_PACKAGE",
			};
			List<Arguments> out = new ArrayList<>();
			for (String row : rows) {
				String[] f = row.split(" ");
				for (String existing : List.of("C", "B", "A", "custom")) {
					// "The other release of K stands for R1 and R2 alike."
					List<String> others = f[2].equals("RELEASE_OTHER_K") ? List.of("R1", "R2") : List.of("-");
					for (String other : others) {
						out.add(Arguments.of(f[0], AnalysisScope.valueOf(f[1]), f[2], f[3].equals("PREVIOUS"), f[4],
							f[5].equals("-") ? null : ComparedWith.valueOf(f[5]), existing, other));
					}
				}
			}
			return out.stream();
		}

		private SafetyContextRecordData placed(String placement, String other, String purl, String existing) {
			AnalysisScope scope;
			UUID target;
			UUID rc;
			switch (placement) {
				case "ORG" -> { scope = AnalysisScope.ORG; target = w.org; rc = w.k; }
				case "COMPONENT_K" -> { scope = AnalysisScope.COMPONENT; target = w.k; rc = w.k; }
				case "COMPONENT_L" -> { scope = AnalysisScope.COMPONENT; target = w.l; rc = w.l; }
				case "BRANCH_R" -> { scope = AnalysisScope.BRANCH; target = w.bm; rc = w.k; }
				case "BRANCH_OTHER_K" -> { scope = AnalysisScope.BRANCH; target = w.bx; rc = w.k; }
				case "BRANCH_L" -> { scope = AnalysisScope.BRANCH; target = w.bl; rc = w.l; }
				case "RELEASE_R" -> { scope = AnalysisScope.RELEASE; target = w.r; rc = w.k; }
				case "RELEASE_OTHER_K" -> { scope = AnalysisScope.RELEASE; target = other.equals("R1") ? w.r1 : w.r2; rc = w.k; }
				case "RELEASE_L" -> { scope = AnalysisScope.RELEASE; target = w.rl; rc = w.l; }
				default -> throw new IllegalArgumentException(placement);
			}
			return existing.equals("custom") ? w.customRow(scope, target, rc, purl, "tier-1", 1)
				: w.row(scope, target, rc, purl, existing, 1);
		}

		@ParameterizedTest(name = "{0} {1} over {2} previous={3} existing={6} other={7}")
		@MethodSource("part1")
		void p1BaselineGrid(String cell, AnalysisScope scope, String placement, boolean previous, String sources,
				ComparedWith comparedWith, String existing, String other) {
			SafetyContextRecordData row = placed(placement, other, SafetyBaselineWorld.x("1.0"), existing);
			String purl = SafetyBaselineWorld.x(previous ? "1.1" : "1.0");
			SafetyContextProposalData c = existing.equals("custom") ? w.customCandidate(scope, w.r, purl, "tier-2")
				: w.candidate(scope, w.r, purl, "B");
			List<SafetyContextRecordData> rows = List.of(row);
			SafetyContextTrustPolicy.BaselineInput in = heads(c, w.r, rows);
			SafetyContextTrustPolicy.Baseline got = SafetyContextTrustPolicy.baseline(c, scope, in);
			LevelChange expected = comparedWith == null ? LevelChange.NEW : switch (existing) {
				case "C" -> LevelChange.DOWNGRADE;
				case "B" -> LevelChange.UNCHANGED;
				case "A" -> LevelChange.UPGRADE;
				default -> LevelChange.UNCOMPARABLE;
			};
			assertEquals(expected, got.levelChange(), cell);
			assertEquals(comparedWith, got.comparedWith(), cell);
			assertEquals(comparedWith == null ? null : row.getUuid(), got.record() == null ? null : got.record().getUuid(), cell);
			Map<ComparedWith, SafetyContextRecordData> present = SafetyContextTrustPolicy.sources(c, scope, in);
			Set<ComparedWith> expectedSources = EnumSet.noneOf(ComparedWith.class);
			for (char letter : sources.replace("-", "").toCharArray()) {
				expectedSources.add(switch (letter) {
					case 'A' -> ComparedWith.SHOWN_ON_RELEASE;
					case 'F' -> ComparedWith.LATEST_FOR_PACKAGE;
					case 'G' -> ComparedWith.LATEST_ON_CHAIN;
					case 'C' -> ComparedWith.CARRIED_ON_RELEASE;
					default -> throw new IllegalArgumentException(sources);
				});
			}
			assertEquals(expectedSources, present.keySet(), cell + " sources holding the row");
			assertTrue(present.values().stream().allMatch(r -> r.getUuid().equals(row.getUuid())), cell);
			TrustAction action = SafetyContextTrustPolicy.gate(IssuerClass.SELF, c.getLevelNote(), c.getLevelRank(),
				got.levelChange()).action();
			assertEquals(expected == LevelChange.DOWNGRADE || expected == LevelChange.UNCOMPARABLE
				? TrustAction.STAGE : TrustAction.AUTO_ACCEPT, action, cell);
			assertReq213(c, w.r, rows, got, cell);
		}

		static Stream<String> part2Names() {
			return new SafetyBaselineWorld().part2().stream().map(SafetyBaselineWorld.Cell::name);
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("part2Names")
		void p10MultiRowCases(String name) {
			SafetyBaselineWorld.Cell cell = w.part2().stream().filter(x -> x.name().equals(name)).findFirst().orElseThrow();
			SafetyContextTrustPolicy.Baseline got = baseline(cell.candidate(), cell.release(), cell.rows());
			assertEquals(cell.outcome(), got.levelChange(), name);
			assertEquals(cell.comparedWith(), got.comparedWith(), name);
			assertEquals(cell.record().getUuid(), got.record().getUuid(), name);
			assertReq213(cell.candidate(), cell.release(), cell.rows(), got, name);
		}

		@Test
		void p3NextVersion() {
			List<SafetyContextRecordData> rows = List.of(w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.0"), "C", 1));
			String x11 = SafetyBaselineWorld.x("1.1");
			SafetyContextTrustPolicy.Baseline compB = baseline(w.candidate(AnalysisScope.COMPONENT, w.r, x11, "B"), w.r, rows);
			assertEquals(LevelChange.DOWNGRADE, compB.levelChange());
			assertEquals(ComparedWith.LATEST_FOR_PACKAGE, compB.comparedWith());
			SafetyContextTrustPolicy.Baseline relB = baseline(w.candidate(AnalysisScope.RELEASE, w.r, x11, "B"), w.r, rows);
			assertEquals(LevelChange.DOWNGRADE, relB.levelChange());
			assertEquals(ComparedWith.LATEST_FOR_PACKAGE, relB.comparedWith());
			SafetyContextProposalData sameC = w.candidate(AnalysisScope.COMPONENT, w.r, x11, "C");
			SafetyContextTrustPolicy.Baseline compC = baseline(sameC, w.r, rows);
			assertEquals(LevelChange.UNCHANGED, compC.levelChange());
			assertEquals(TrustAction.AUTO_ACCEPT, SafetyContextTrustPolicy.gate(IssuerClass.SELF, LevelNote.OK, 2,
				compC.levelChange()).action());
		}

		@Test
		void p4LineBeatsAnOlderExactRow() {
			SafetyContextRecordData orgA = w.row(AnalysisScope.ORG, w.org, w.k, SafetyBaselineWorld.x("1.1"), "A", 0);
			SafetyContextRecordData compC = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.0"), "C", 1);
			SafetyContextProposalData c = w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("1.1"), "B");
			SafetyContextTrustPolicy.Baseline first = baseline(c, w.r, List.of(orgA, compC));
			assertEquals(LevelChange.DOWNGRADE, first.levelChange());
			assertEquals(ComparedWith.LATEST_FOR_PACKAGE, first.comparedWith());
			assertEquals(compC.getUuid(), first.record().getUuid());

			orgA.setAcceptedAt(SafetyBaselineWorld.T0.plusSeconds(2));
			SafetyContextTrustPolicy.Baseline second = baseline(c, w.r, List.of(orgA, compC));
			assertEquals(LevelChange.UPGRADE, second.levelChange());
			assertEquals(ComparedWith.SHOWN_ON_RELEASE, second.comparedWith());
			assertEquals(orgA.getUuid(), second.record().getUuid());
		}

		@Test
		void p5LatestWins() {
			SafetyContextRecordData c10 = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.0"), "C", 1);
			SafetyContextRecordData b11 = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.1"), "B", 2);
			SafetyContextProposalData cand = w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("1.2"), "B");
			assertEquals(LevelChange.UNCHANGED, baseline(cand, w.r, List.of(c10, b11)).levelChange());
			c10.setAcceptedAt(SafetyBaselineWorld.T0.plusSeconds(3));
			assertEquals(LevelChange.DOWNGRADE, baseline(cand, w.r, List.of(c10, b11)).levelChange());
			c10.setAcceptedAt(b11.getAcceptedAt());
			SafetyContextTrustPolicy.Baseline tie = baseline(cand, w.r, List.of(c10, b11));
			assertEquals(LevelChange.DOWNGRADE, tie.levelChange(), "equal times pick the higher rank");
			assertEquals(c10.getUuid(), tie.record().getUuid());
		}

		@Test
		void p6LineKey() {
			String x10 = SafetyBaselineWorld.x("1.0");
			SafetyContextProposalData cand = w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("1.1"), "B");
			SafetyContextRecordData otherAsset = w.row(AnalysisScope.COMPONENT, w.k, w.k, x10, "C", 1);
			otherAsset.setAssetRefId("a2");
			SafetyContextRecordData otherBlueprint = w.row(AnalysisScope.COMPONENT, w.k, w.k, x10, "C", 1);
			otherBlueprint.setBlueprintRefId("bp-2");
			SafetyContextRecordData otherScheme = w.row(AnalysisScope.COMPONENT, w.k, w.k, x10, "C", 1);
			otherScheme.setSchemeKey("IEC-61508");
			for (SafetyContextRecordData r : List.of(otherAsset, otherBlueprint, otherScheme)) {
				assertEquals(LevelChange.NEW, baseline(cand, w.r, List.of(r)).levelChange());
			}
			SafetyContextRecordData qualifier = w.row(AnalysisScope.COMPONENT, w.k, w.k, x10 + "?arch=arm", "C", 1);
			SafetyContextTrustPolicy.Baseline got = baseline(cand, w.r, List.of(qualifier));
			assertEquals(LevelChange.DOWNGRADE, got.levelChange());
			assertEquals(qualifier.getUuid(), got.record().getUuid());
		}

		@Test
		void p7Family() {
			SafetyContextRecordData onL = w.row(AnalysisScope.RELEASE, w.rl, w.l, SafetyBaselineWorld.x("1.0"), "C", 1);
			String x11 = SafetyBaselineWorld.x("1.1");
			assertEquals(LevelChange.NEW, baseline(w.candidate(AnalysisScope.COMPONENT, w.r, x11, "B"), w.r, List.of(onL))
				.levelChange());
			assertEquals(LevelChange.DOWNGRADE, baseline(w.candidate(AnalysisScope.ORG, w.r, x11, "B"), w.r, List.of(onL))
				.levelChange());
			SafetyContextRecordData legacyK = w.row(AnalysisScope.COMPONENT, w.k, null, SafetyBaselineWorld.x("1.0"), "C", 1);
			assertTrue(SafetyContextTrustPolicy.inFamily(legacyK, w.k, false));
			SafetyContextRecordData legacyL = w.row(AnalysisScope.COMPONENT, w.l, null, SafetyBaselineWorld.x("1.0"), "C", 1);
			assertFalse(SafetyContextTrustPolicy.inFamily(legacyL, w.k, false));
			SafetyContextRecordData legacyRelease = w.row(AnalysisScope.RELEASE, w.r1, null, SafetyBaselineWorld.x("1.0"), "C", 1);
			assertFalse(SafetyContextTrustPolicy.inFamily(legacyRelease, w.k, false),
				"a legacy RELEASE row off the chain has no component to belong to");
			assertTrue(SafetyContextTrustPolicy.inFamily(legacyL, w.k, true), "org-wide takes every row");
			assertTrue(SafetyContextTrustPolicy.inFamily(onL, w.k, true));
			assertFalse(SafetyContextTrustPolicy.inFamily(onL, w.k, false));
			assertFalse(SafetyContextTrustPolicy.inFamily(legacyK, null, false));
		}

		@Test
		void p8PackageBase() {
			assertEquals("pkg:npm/%40acme/pump", SafetyContextData.packageBase("pkg:npm/%40acme/pump@1.1.0"));
			assertEquals("pkg:maven/g/a", SafetyContextData.packageBase("pkg:maven/g/a@1.0?type=jar"));
			assertEquals("pkg:generic/a", SafetyContextData.packageBase("pkg:generic/a@1#sub/dir"));
			assertEquals("pkg:generic/a", SafetyContextData.packageBase("pkg:generic/a"));
			assertEquals("pkg:deb/debian/curl", SafetyContextData.packageBase("pkg:deb/debian/curl@7.0%2B1?arch=amd64"));
			assertEquals("pkg:generic/a", SafetyContextData.packageBase("pkg:generic/a#sub@x?y"));
		}

		/** Each cut's own boundary: a separator at index 0, and the raw '@' must be the first one, not the last. */
		@Test
		void p8bPackageBaseBoundaries() {
			assertEquals("", SafetyContextData.packageBase("#justfragment"), "a leading # cuts to empty, not the whole string");
			assertEquals("", SafetyContextData.packageBase("?x=1"), "a leading ? cuts to empty, not the whole string");
			assertEquals("", SafetyContextData.packageBase("@1.0"), "a leading @ cuts to empty, not the whole string");
			assertEquals("pkg:generic/a", SafetyContextData.packageBase("pkg:generic/a?x=1"),
				"a qualifier with no version must still be cut, even though # does not occur");
			assertEquals("a", SafetyContextData.packageBase("a@b@c"), "the first raw @ is the version separator, not the last");
		}

		@Test
		void lineLockKeyIsOrgPackageBaseScheme() {
			SafetyContextProposalData c = w.candidate(AnalysisScope.RELEASE, w.r, SafetyBaselineWorld.x("1.1") + "?arch=x", "B");
			assertEquals(w.org + "|" + SafetyBaselineWorld.X_BASE + "|" + SafetyBaselineWorld.SCHEME,
				SafetyContextData.lineLockKey(c));
			SafetyContextProposalData other = w.candidate(AnalysisScope.ORG, w.r, SafetyBaselineWorld.x("2.0"), "C");
			other.setAssetRefId("a9");
			assertEquals(SafetyContextData.lineLockKey(c), SafetyContextData.lineLockKey(other),
				"every scope, version and asset of one package and scheme takes the same lock");
		}

		private List<SafetyContextTrustPolicy.AppliedLevel> view(Set<String> inventory, List<SafetyContextRecordData> rows,
				boolean carryComplete) {
			SafetyContextTrustPolicy.ReleaseChain chain = w.chain(w.r);
			List<SafetyContextRecordData> chainRows = rows.stream()
				.filter(x -> SafetyContextTrustPolicy.onChain(x, chain) && inventory.contains(x.getComponentPurl())).toList();
			SafetyContextProposalData lineOfX = w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("0"), "A");
			List<SafetyContextRecordData> carryHeads = SafetyContextTrustPolicy.heads(List.of(lineOfX), chain, w.k, false,
				rows).carryHeads();
			return SafetyContextTrustPolicy.applied(inventory, chainRows, carryHeads, carryComplete);
		}

		@Test
		void p9Applied() {
			String x10 = SafetyBaselineWorld.x("1.0");
			String x11 = SafetyBaselineWorld.x("1.1");
			SafetyContextRecordData compB = w.row(AnalysisScope.COMPONENT, w.k, w.k, x10, "B", 1);
			SafetyContextRecordData orgA = w.row(AnalysisScope.ORG, w.org, w.k, x10, "A", 0);
			List<SafetyContextTrustPolicy.AppliedLevel> two = view(Set.of(x10), List.of(compB, orgA), true);
			assertEquals(1, two.size());
			assertEquals(compB.getUuid(), two.get(0).record().getUuid());
			assertEquals(orgA.getUuid(), two.get(0).overrides().getUuid());
			assertFalse(two.get(0).carried());

			SafetyContextRecordData relC = w.row(AnalysisScope.RELEASE, w.r, w.k, x10, "C", 2);
			List<SafetyContextTrustPolicy.AppliedLevel> three = view(Set.of(x10), List.of(compB, orgA, relC), true);
			assertEquals(1, three.size(), "one row per level key");
			assertEquals(relC.getUuid(), three.get(0).record().getUuid());
			assertEquals(compB.getUuid(), three.get(0).overrides().getUuid(), "the nearest broader row");

			List<SafetyContextTrustPolicy.AppliedLevel> next = view(Set.of(x11), List.of(compB), true);
			assertEquals(1, next.size());
			assertTrue(next.get(0).carried());
			assertEquals(compB.getUuid(), next.get(0).record().getUuid());
			assertEquals(x11, next.get(0).shownForPurl());
			assertNull(next.get(0).overrides());

			List<SafetyContextTrustPolicy.AppliedLevel> both = view(Set.of(x10, x11), List.of(compB), true);
			assertEquals(2, both.size());
			assertEquals(1, both.stream().filter(SafetyContextTrustPolicy.AppliedLevel::carried).count());

			SafetyContextRecordData superseded = w.row(AnalysisScope.RELEASE, w.r, w.k, x10, "A", 0);
			superseded.setStatus(RecordStatus.SUPERSEDED);
			List<SafetyContextTrustPolicy.AppliedLevel> history = view(Set.of(x10), List.of(compB, orgA, superseded), true);
			SafetyContextTrustPolicy.AppliedLevel old = history.stream()
				.filter(a -> a.record().getUuid().equals(superseded.getUuid())).findFirst().orElseThrow();
			assertNull(old.overrides());
			assertFalse(old.carried());
			assertEquals(compB.getUuid(), history.stream().filter(a -> a.record().getStatus() == RecordStatus.ACTIVE)
				.findFirst().orElseThrow().record().getUuid(), "a superseded row hides nothing");

			// F-3: X@1.0 shows the COMPONENT C on R, so the C is carried, not the later ORG A.
			SafetyContextRecordData c1 = w.row(AnalysisScope.COMPONENT, w.k, w.k, x10, "C", 1);
			SafetyContextRecordData a2 = w.row(AnalysisScope.ORG, w.org, w.k, x10, "A", 2);
			assertEquals(c1.getUuid(), view(Set.of(x11), List.of(c1, a2), true).get(0).record().getUuid());

			// Newest version: the ORG B for X@1.2 is the latest row shown for its version.
			SafetyContextRecordData b12 = w.row(AnalysisScope.ORG, w.org, w.k, SafetyBaselineWorld.x("1.2"), "B", 2);
			assertEquals(b12.getUuid(), view(Set.of(x11), List.of(c1, b12), true).get(0).record().getUuid());

			// Another release's RELEASE-scope row is never carried.
			SafetyContextRecordData onR1 = w.row(AnalysisScope.RELEASE, w.r1, w.k, x10, "A", 1);
			assertTrue(view(Set.of(x11), List.of(onR1), true).isEmpty());

			// carried(...) on heads(...) of the same rows gives the same row.
			SafetyContextProposalData forX11 = w.candidate(AnalysisScope.COMPONENT, w.r, x11, "B");
			SafetyContextTrustPolicy.BaselineInput in = heads(forX11, w.r, List.of(c1, a2));
			assertEquals(c1.getUuid(), SafetyContextTrustPolicy.carried(forX11, in.exact(), in.carryHeads()).orElseThrow().getUuid());

			// REQ-215: an incomplete exact read, or a line missing from the carry heads, carries nothing.
			assertTrue(view(Set.of(x11), List.of(compB), false).isEmpty());
			assertTrue(SafetyContextTrustPolicy.applied(Set.of(x11), List.of(), List.of(), true).isEmpty());
			SafetyContextRecordData otherLine = w.row(AnalysisScope.COMPONENT, w.k, w.k, "pkg:generic/acme/y@1.0", "C", 1);
			assertTrue(SafetyContextTrustPolicy.applied(Set.of(x11), List.of(), List.of(otherLine), true).isEmpty(),
				"never another line's row");
		}

		@Test
		void p11HeadsSummariseWithoutLoss() {
			List<SafetyContextRecordData> rows = new ArrayList<>();
			int t = 0;
			for (String v : List.of("0.8", "0.9", "1.0", "1.2")) {
				rows.add(w.row(AnalysisScope.ORG, w.org, w.k, SafetyBaselineWorld.x(v), "A", t++));
				rows.add(w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x(v), "C", t++));
				rows.add(w.row(AnalysisScope.BRANCH, w.bm, w.k, SafetyBaselineWorld.x(v), "B", t++));
				rows.add(w.row(AnalysisScope.RELEASE, w.r, w.k, SafetyBaselineWorld.x(v), "C", t++));
				rows.add(w.row(AnalysisScope.RELEASE, w.r1, w.k, SafetyBaselineWorld.x(v), "A", t++));
				rows.add(w.row(AnalysisScope.BRANCH, w.bx, w.k, SafetyBaselineWorld.x(v), "A", t++));
			}
			for (int i = 0; i < 200; i++) {
				SafetyContextRecordData noise = w.row(AnalysisScope.COMPONENT, w.k, w.k,
					i % 3 == 2 ? "pkg:generic/acme/other-" + i + "@1.0" : SafetyBaselineWorld.x("1." + i), "A", 1000 + i);
				if (i % 3 == 0) noise.setAssetRefId("noise-" + i);
				if (i % 3 == 1) noise.setSchemeKey("CUSTOM:noise-" + i);
				rows.add(noise);
			}
			Set<UUID> noiseUuids = rows.subList(rows.size() - 200, rows.size()).stream()
				.map(SafetyContextRecordData::getUuid).collect(Collectors.toSet());
			for (AnalysisScope scope : List.of(AnalysisScope.COMPONENT, AnalysisScope.RELEASE)) {
				SafetyContextProposalData c = w.candidate(scope, w.r, SafetyBaselineWorld.x("1.1"), "B");
				SafetyContextTrustPolicy.BaselineInput in = heads(c, w.r, rows);
				assertTrue(in.familyHeads().size() <= 1);
				assertTrue(in.chainHeads().size() <= 4);
				assertTrue(in.carryHeads().size() <= 4);
				assertTrue(in.exact().size() <= 4);
				for (List<SafetyContextRecordData> part : List.of(in.exact(), in.familyHeads(), in.chainHeads(), in.carryHeads())) {
					assertTrue(part.stream().noneMatch(x -> noiseUuids.contains(x.getUuid())), "no other-line row is a head");
				}
				assertEquals(SafetyBaselineWorld.oracleCarried(c, w.chain(w.r), rows).map(SafetyContextRecordData::getUuid),
					SafetyContextTrustPolicy.carried(c, in.exact(), in.carryHeads()).map(SafetyContextRecordData::getUuid));
				assertEquals(SafetyBaselineWorld.oracleFamilyLatest(c, w.chain(w.r), w.k, false, rows)
					.map(SafetyContextRecordData::getUuid), in.familyHeads().stream().findFirst().map(SafetyContextRecordData::getUuid));
			}

			// Ties on acceptedAt: ranked before unranked, then the higher rank, then the smaller uuid.
			SafetyContextRecordData ranked = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("2.0"), "A", 50);
			SafetyContextRecordData unranked = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("2.1"), "C", 50);
			unranked.setLevelRank(null);
			unranked.setLevelNormalized(null);
			assertEquals(ranked.getUuid(), familyHead(List.of(unranked, ranked)).getUuid());
			SafetyContextRecordData higher = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("2.1"), "C", 50);
			assertEquals(higher.getUuid(), familyHead(List.of(ranked, higher)).getUuid());
			SafetyContextRecordData sameRank = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("2.2"), "A", 50);
			ranked.setUuid(UUID.fromString("00000000-0000-0000-0000-00000000000a"));
			sameRank.setUuid(UUID.fromString("00000000-0000-0000-0000-00000000000b"));
			assertEquals(ranked.getUuid(), familyHead(List.of(sameRank, ranked)).getUuid());
			SafetyContextRecordData noTime = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("2.3"), "C", 0);
			noTime.setAcceptedAt(null);
			assertEquals(ranked.getUuid(), familyHead(List.of(noTime, ranked)).getUuid(), "a row without acceptedAt is oldest");

			// The carry from heads equals the oracle on every p1 and p10 world.
			for (SafetyBaselineWorld.Cell cell : w.part2()) {
				SafetyContextTrustPolicy.BaselineInput in = heads(cell.candidate(), cell.release(), cell.rows());
				assertEquals(SafetyBaselineWorld.oracleCarried(cell.candidate(), w.chain(cell.release()), cell.rows())
						.map(SafetyContextRecordData::getUuid),
					SafetyContextTrustPolicy.carried(cell.candidate(), in.exact(), in.carryHeads())
						.map(SafetyContextRecordData::getUuid), cell.name());
			}
			part1().forEach(args -> {
				Object[] a = args.get();
				SafetyContextRecordData row = placed((String) a[2], (String) a[7], SafetyBaselineWorld.x("1.0"), (String) a[6]);
				String purl = SafetyBaselineWorld.x((Boolean) a[3] ? "1.1" : "1.0");
				SafetyContextProposalData c = ((String) a[6]).equals("custom")
					? w.customCandidate((AnalysisScope) a[1], w.r, purl, "tier-2")
					: w.candidate((AnalysisScope) a[1], w.r, purl, "B");
				SafetyContextTrustPolicy.BaselineInput in = heads(c, w.r, List.of(row));
				assertEquals(SafetyBaselineWorld.oracleCarried(c, w.chain(w.r), List.of(row)).map(SafetyContextRecordData::getUuid),
					SafetyContextTrustPolicy.carried(c, in.exact(), in.carryHeads()).map(SafetyContextRecordData::getUuid),
					(String) a[0]);
			});
		}

		private SafetyContextRecordData familyHead(List<SafetyContextRecordData> rows) {
			SafetyContextProposalData c = w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("9.9"), "B");
			List<SafetyContextRecordData> heads = heads(c, w.r, rows).familyHeads();
			assertEquals(1, heads.size());
			return heads.get(0);
		}

		/**
		 * {@code onChain} must short-circuit to false on a null scope or a null scopeUuid alone,
		 * without ever reaching the switch on scope (which throws on null), whichever field is null.
		 */
		@Test
		void onChainReturnsFalseEitherFieldIsNullAlone() {
			SafetyContextTrustPolicy.ReleaseChain chain = w.chain(w.r);
			SafetyContextRecordData nullScope = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.0"), "C", 0);
			nullScope.setScope(null);
			assertFalse(assertDoesNotThrow(() -> SafetyContextTrustPolicy.onChain(nullScope, chain)),
				"a null scope alone must short-circuit to false, not fall into the switch on scope");

			SafetyContextRecordData nullScopeUuid = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.0"), "C", 0);
			nullScopeUuid.setScopeUuid(null);
			assertFalse(assertDoesNotThrow(() -> SafetyContextTrustPolicy.onChain(nullScopeUuid, chain)),
				"a null scopeUuid alone must short-circuit to false, not compare it against the chain target");
		}

		/**
		 * {@code heads} only ever lets through rows that are both ACTIVE and of the chain's own org;
		 * a SUPERSEDED row of this org, and an ACTIVE row of another org, must each stay out alone.
		 */
		@Test
		void headsExcludesARowThatFailsEitherOfActiveOrSameOrgAlone() {
			SafetyContextProposalData candidate = w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("1.1"), "B");

			SafetyContextRecordData supersededButRightOrg = w.row(AnalysisScope.COMPONENT, w.k, w.k,
				SafetyBaselineWorld.x("1.0"), "C", 1);
			supersededButRightOrg.setStatus(RecordStatus.SUPERSEDED);
			SafetyContextTrustPolicy.BaselineInput fromSuperseded = heads(candidate, w.r, List.of(supersededButRightOrg));
			assertTrue(fromSuperseded.familyHeads().isEmpty(), "a SUPERSEDED row of the right org must not become a head");

			SafetyContextRecordData activeButOtherOrg = w.row(AnalysisScope.COMPONENT, w.k, w.k,
				SafetyBaselineWorld.x("1.0"), "C", 1);
			activeButOtherOrg.setOrg(UUID.randomUUID());
			SafetyContextTrustPolicy.BaselineInput fromOtherOrg = heads(candidate, w.r, List.of(activeButOtherOrg));
			assertTrue(fromOtherOrg.familyHeads().isEmpty(), "an ACTIVE row of another org must not become a head");
		}

		/** On a true tie under {@code LATEST} (same acceptedAt, rank and uuid), the first row wins, not the last. */
		@Test
		void headsBreaksATrueLatestTieByKeepingTheFirstRowInOrder() {
			UUID sameUuid = UUID.randomUUID();
			SafetyContextRecordData first = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.0"), "C", 5);
			first.setUuid(sameUuid);
			SafetyContextRecordData second = w.row(AnalysisScope.ORG, w.org, w.k, SafetyBaselineWorld.x("1.0"), "C", 5);
			second.setUuid(sameUuid);
			SafetyContextProposalData candidate = w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("1.1"), "B");
			SafetyContextTrustPolicy.BaselineInput in = heads(candidate, w.r, List.of(first, second));
			assertEquals(1, in.familyHeads().size());
			assertEquals(AnalysisScope.COMPONENT, in.familyHeads().get(0).getScope(),
				"on a true LATEST tie (same acceptedAt, rank and uuid), the first row in iteration order is kept");
		}

		/** SHOWN_ON_RELEASE is the most specific exact row at or under the candidate's scope, not the least. */
		@Test
		void sourcesPicksTheMostSpecificExactRowNotTheLeast() {
			SafetyContextRecordData rowOrg = w.row(AnalysisScope.ORG, w.org, w.k, SafetyBaselineWorld.x("1.0"), "C", 1);
			SafetyContextRecordData rowComp = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.0"), "B", 2);
			SafetyContextProposalData candidate = w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("1.0"), "A");
			SafetyContextTrustPolicy.BaselineInput in = heads(candidate, w.r, List.of(rowOrg, rowComp));
			Map<ComparedWith, SafetyContextRecordData> present = SafetyContextTrustPolicy.sources(candidate,
				AnalysisScope.COMPONENT, in);
			assertEquals(rowComp.getUuid(), present.get(ComparedWith.SHOWN_ON_RELEASE).getUuid(),
				"the broader ORG row must not win over the more specific COMPONENT row at the same level key");
		}
	}

	@Test
	void downgradeStagesForEveryIssuer() {
		for (IssuerClass issuer : IssuerClass.values()) {
			assertGate(TrustAction.STAGE, GateRule.DOWNGRADE,
				SafetyContextTrustPolicy.gate(issuer, LevelNote.OK, 1, LevelChange.DOWNGRADE));
		}
	}

	@Test
	void thirdPartyStages() {
		assertGate(TrustAction.STAGE, GateRule.THIRD_PARTY_STAGE,
			SafetyContextTrustPolicy.gate(IssuerClass.THIRD_PARTY, LevelNote.OK, 3, LevelChange.NEW));
	}

	@Test
	void selfAutoAcceptsIncludingBottomAndCustom() {
		assertGate(TrustAction.AUTO_ACCEPT, GateRule.SELF_AUTO,
			SafetyContextTrustPolicy.gate(IssuerClass.SELF, LevelNote.OK, 0, LevelChange.NEW));
		assertGate(TrustAction.AUTO_ACCEPT, GateRule.SELF_AUTO,
			SafetyContextTrustPolicy.gate(IssuerClass.SELF, LevelNote.CUSTOM_SCHEME, null, LevelChange.NEW));
	}

	@Test
	void vendorRows() {
		assertGate(TrustAction.STAGE, GateRule.VENDOR_CUSTOM,
			SafetyContextTrustPolicy.gate(IssuerClass.VENDOR, LevelNote.CUSTOM_SCHEME, null, LevelChange.NEW));
		assertGate(TrustAction.STAGE, GateRule.VENDOR_DECOMPOSITION,
			SafetyContextTrustPolicy.gate(IssuerClass.VENDOR, LevelNote.DECOMPOSITION, null, LevelChange.NEW));
		assertGate(TrustAction.STAGE, GateRule.VENDOR_UNMAPPED,
			SafetyContextTrustPolicy.gate(IssuerClass.VENDOR, LevelNote.UNMAPPED, null, LevelChange.NEW));
		assertGate(TrustAction.STAGE, GateRule.VENDOR_BOTTOM,
			SafetyContextTrustPolicy.gate(IssuerClass.VENDOR, LevelNote.OK, 0, LevelChange.NEW));
		assertGate(TrustAction.AUTO_ACCEPT, GateRule.VENDOR_AUTO,
			SafetyContextTrustPolicy.gate(IssuerClass.VENDOR, LevelNote.OK, 2, LevelChange.UPGRADE));
	}

	@Test
	void levelChangeAgainstActive() {
		assertEquals(LevelChange.NEW, SafetyContextTrustPolicy.levelChange(false, null, null, 2, "Class C"));
		assertEquals(LevelChange.UNCHANGED, SafetyContextTrustPolicy.levelChange(true, 2, "Class C", 2, "Class C"));
		assertEquals(LevelChange.UPGRADE, SafetyContextTrustPolicy.levelChange(true, 1, "Class B", 2, "Class C"));
		assertEquals(LevelChange.DOWNGRADE, SafetyContextTrustPolicy.levelChange(true, 2, "Class C", 1, "Class B"));
		// Unranked on either side cannot be compared, so the downgrade row never fires for it.
		assertEquals(LevelChange.UNCOMPARABLE, SafetyContextTrustPolicy.levelChange(true, null, null, 1, "SIL 1"));
		assertEquals(LevelChange.UNCOMPARABLE, SafetyContextTrustPolicy.levelChange(true, 1, "SIL 1", null, null));
	}

	@Test
	void raisingNeedsFindingAnalysisWriteAtTheTarget() {
		// SAFE-1 REQ-103: a raise without FAW at the target is ignored, with it honoured and elevated.
		SafetyContextTrustPolicy.Issuer ignored = SafetyContextTrustPolicy.effectiveIssuer(
			IssuerClass.THIRD_PARTY, IssuerClass.SELF, false);
		assertEquals(IssuerClass.THIRD_PARTY, ignored.effective());
		assertTrue(ignored.overrideIgnored());
		assertFalse(ignored.overrideHonoured());
		assertFalse(ignored.elevatedByOverride());

		SafetyContextTrustPolicy.Issuer honoured = SafetyContextTrustPolicy.effectiveIssuer(
			IssuerClass.THIRD_PARTY, IssuerClass.SELF, true);
		assertEquals(IssuerClass.SELF, honoured.effective());
		assertTrue(honoured.overrideHonoured());
		assertTrue(honoured.elevatedByOverride());
		assertFalse(honoured.overrideIgnored());
	}

	@Test
	void loweringIsHonouredWithoutWrite() {
		// SAFE-1 REQ-103: lowering only makes the import more cautious, so it needs no permission.
		for (boolean faw : new boolean[] {false, true}) {
			SafetyContextTrustPolicy.Issuer lowered = SafetyContextTrustPolicy.effectiveIssuer(
				IssuerClass.SELF, IssuerClass.VENDOR, faw);
			assertEquals(IssuerClass.VENDOR, lowered.effective());
			assertTrue(lowered.overrideHonoured());
			assertFalse(lowered.elevatedByOverride());
			assertFalse(lowered.overrideIgnored());
		}
		SafetyContextTrustPolicy.Issuer toThirdParty = SafetyContextTrustPolicy.effectiveIssuer(
			IssuerClass.SELF, IssuerClass.THIRD_PARTY, false);
		assertEquals(IssuerClass.THIRD_PARTY, toThirdParty.effective());
		assertTrue(toThirdParty.overrideHonoured());
	}

	@Test
	void noOverrideKeepsTheBinding() {
		SafetyContextTrustPolicy.Issuer none = SafetyContextTrustPolicy.effectiveIssuer(IssuerClass.VENDOR, null, false);
		assertEquals(IssuerClass.VENDOR, none.effective());
		assertFalse(none.overrideHonoured());
		assertFalse(none.overrideIgnored());
	}

	@Test
	void overrideEqualToDerivedIsANoOpWithoutWarning() {
		SafetyContextTrustPolicy.Issuer same = SafetyContextTrustPolicy.effectiveIssuer(
			IssuerClass.SELF, IssuerClass.SELF, false);
		assertEquals(IssuerClass.SELF, same.effective());
		assertFalse(same.overrideIgnored());
		assertFalse(same.overrideHonoured());
	}

	@Test
	void uncomparableChangeStagesForEveryIssuer() {
		for (IssuerClass issuer : IssuerClass.values()) {
			assertGate(TrustAction.STAGE, GateRule.UNCOMPARABLE,
				SafetyContextTrustPolicy.gate(issuer, LevelNote.UNMAPPED, null, LevelChange.UNCOMPARABLE));
		}
	}

	@Test
	void unrankedLevelsCompareByText() {
		assertEquals(LevelChange.UNCHANGED, SafetyContextTrustPolicy.levelChange(true, null, "Tier-2", null, "tier 2"));
		assertEquals(LevelChange.UNCOMPARABLE, SafetyContextTrustPolicy.levelChange(true, null, "tier-2", null, "tier-3"));
	}
}
