/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.SafetyContextRecord;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.repositories.SafetyContextRecordRepository;

/**
 * SAFE-2 round 3: the two CARRY_HEADS reads decide "shown for its own version" with a window over
 * specificity instead of a correlated NOT EXISTS (which planned as a nested-loop anti join, 36-140 s,
 * when the table had no or stale statistics). The window keeps exactly the rows the NOT EXISTS kept,
 * and the reads stay fast right after a bulk insert.
 */
class SafetyContextCarryHeadsWindowIntegrationTest extends SafetyContextImportTestBase {

	private static final int FLOOD = 5001;
	/** Generous against the 0.2-1 s the window takes; the anti-join plan took 36 s and more. */
	private static final Duration READ_LIMIT = Duration.ofSeconds(15);
	private static final String Y_BASE = "pkg:generic/acme/y";

	@Autowired private SafetyContextRecordRepository recordRepository;

	private void seed(List<SafetyContextRecordData> rows) {
		List<SafetyContextRecord> entities = new ArrayList<>();
		for (SafetyContextRecordData d : rows) {
			SafetyContextRecord e = new SafetyContextRecord();
			e.setUuid(d.getUuid());
			e.setRecordData(d.toRecordData());
			entities.add(e);
		}
		recordRepository.saveAll(entities);
	}

	private static Set<UUID> uuids(List<SafetyContextRecord> rows) {
		return rows.stream().map(SafetyContextRecord::getUuid).collect(Collectors.toSet());
	}

	private static Set<UUID> uuidsOf(SafetyContextRecordData... rows) {
		return Stream.of(rows).map(SafetyContextRecordData::getUuid).collect(Collectors.toSet());
	}

	private static String lineKeys(String... bpAssetPairs) throws Exception {
		List<Map<String, String>> keys = new ArrayList<>();
		for (int i = 0; i < bpAssetPairs.length; i += 2) {
			keys.add(Map.of("base", SafetyBaselineWorld.X_BASE, "scheme", SafetyBaselineWorld.SCHEME,
				"bp", bpAssetPairs[i], "asset", bpAssetPairs[i + 1]));
		}
		return Utils.OM.writeValueAsString(keys);
	}

	private List<SafetyContextRecord> byBases(SafetyBaselineWorld w, String bases, int lineCap) {
		return recordRepository.findCarryHeadsByPackageBases(w.org.toString(), w.r.toString(), w.bm.toString(),
			w.k.toString(), bases, lineCap);
	}

	@Test
	void theWindowKeepsTheRowsTheNotExistsFormKept() throws Exception {
		SafetyBaselineWorld w = new SafetyBaselineWorld();
		List<SafetyContextRecordData> rows = new ArrayList<>();
		// x@1.0: a RELEASE override hides the COMPONENT and ORG rows of the same level key.
		SafetyContextRecordData comp10 = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.0"), "C", 1);
		SafetyContextRecordData rel10 = w.row(AnalysisScope.RELEASE, w.r, w.k, SafetyBaselineWorld.x("1.0"), "B", 2);
		SafetyContextRecordData org10 = w.row(AnalysisScope.ORG, w.org, null, SafetyBaselineWorld.x("1.0"), "C", 3);
		// x@1.1: a BRANCH row hides the ORG row.
		SafetyContextRecordData br11 = w.row(AnalysisScope.BRANCH, w.bm, w.k, SafetyBaselineWorld.x("1.1"), "C", 4);
		SafetyContextRecordData org11 = w.row(AnalysisScope.ORG, w.org, null, SafetyBaselineWorld.x("1.1"), "A", 5);
		// Another release's override is off the chain and hides nothing.
		SafetyContextRecordData otherRelease = w.row(AnalysisScope.RELEASE, w.r2, w.k, SafetyBaselineWorld.x("1.1"), "A", 6);
		// A null scopeUuid is on no chain.
		SafetyContextRecordData nullTarget = w.row(AnalysisScope.COMPONENT, null, w.k, SafetyBaselineWorld.x("1.2"), "A", 7);
		// x@1.2: a SUPERSEDED RELEASE row hides nothing.
		SafetyContextRecordData superseded = w.row(AnalysisScope.RELEASE, w.r, w.k, SafetyBaselineWorld.x("1.2"), "A", 8);
		superseded.setStatus(RecordStatus.SUPERSEDED);
		SafetyContextRecordData comp12 = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.2"), "C", 9);
		// Blank blueprint and asset: null and '' are one level key.
		SafetyContextRecordData blankBranch = w.row(AnalysisScope.BRANCH, w.bm, w.k, SafetyBaselineWorld.x("1.3"), "B", 10);
		blankBranch.setBlueprintRefId(null);
		blankBranch.setAssetRefId(null);
		SafetyContextRecordData blankComp = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.3"), "C", 11);
		blankComp.setBlueprintRefId("");
		blankComp.setAssetRefId("");
		// A NULL schemeKey never matched the NOT EXISTS, so neither row hides the other.
		SafetyContextRecordData nullSchemeOrg = w.row(AnalysisScope.ORG, w.org, null, SafetyBaselineWorld.x("1.4"), "C", 12);
		nullSchemeOrg.setSchemeKey(null);
		SafetyContextRecordData nullSchemeComp = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.4"), "A", 13);
		nullSchemeComp.setSchemeKey(null);
		List<SafetyContextRecordData> ys = new ArrayList<>();
		for (int i = 1; i <= 3; i++) {
			ys.add(w.row(AnalysisScope.COMPONENT, w.k, w.k, Y_BASE + i + "@1.0", "B", 20 + i));
		}
		rows.addAll(List.of(comp10, rel10, org10, br11, org11, otherRelease, nullTarget, superseded, comp12,
			blankBranch, blankComp, nullSchemeOrg, nullSchemeComp));
		rows.addAll(ys);
		seed(rows);
		// A stored scopeUuid of '' matches no chain target.
		SafetyContextRecordData emptyTarget = w.row(AnalysisScope.RELEASE, w.r, w.k, SafetyBaselineWorld.x("1.2"), "A", 30);
		SafetyContextRecord e = new SafetyContextRecord();
		e.setUuid(emptyTarget.getUuid());
		Map<String, Object> data = emptyTarget.toRecordData();
		data.put("scopeUuid", "");
		e.setRecordData(data);
		recordRepository.save(e);

		String bases = String.join("\n", SafetyBaselineWorld.X_BASE, Y_BASE + "1", Y_BASE + "2", Y_BASE + "3");
		// Lines in line-key order: x ('', ''), x (bp-1, a1), x (NULL scheme), then the three ys.
		assertEquals(Set.of(rel10.getUuid(), br11.getUuid(), comp12.getUuid(), blankBranch.getUuid(),
			nullSchemeOrg.getUuid(), nullSchemeComp.getUuid(), ys.get(0).getUuid(), ys.get(1).getUuid(),
			ys.get(2).getUuid()), uuids(byBases(w, bases, 13)), "by package bases, cap 13");
		assertEquals(uuidsOf(rel10, br11, comp12, blankBranch, nullSchemeOrg, nullSchemeComp),
			uuids(byBases(w, bases, 3)), "by package bases, cap 3 keeps whole lines");

		List<SafetyContextRecord> byLines = recordRepository.findCarryHeads(w.org.toString(), w.r.toString(),
			w.bm.toString(), w.k.toString(), lineKeys("bp-1", "a1", "", ""));
		assertEquals(uuidsOf(rel10, br11, comp12, blankBranch), uuids(byLines), "by line keys");
		// The Java reference agrees on the rows it can represent (a level key needs a scheme).
		List<SafetyContextRecordData> withScheme = rows.stream().filter(r -> r.getSchemeKey() != null).toList();
		List<SafetyContextRecordData> java = SafetyContextTrustPolicy.heads(
			List.of(w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("1.9"), "B")),
			w.chain(w.r), w.k, false, withScheme).carryHeads();
		assertEquals(uuidsOf(rel10, br11, comp12),
			java.stream().map(SafetyContextRecordData::getUuid).collect(Collectors.toSet()), "java reference");
	}

	/**
	 * The window partitions by the whole level key (purl, scheme, blueprint, asset), not just the
	 * purl: a row of one scheme or one asset/blueprint pair must never be hidden by a more specific
	 * row of a different scheme or a different asset/blueprint pair sharing the same purl.
	 */
	@Test
	void theWindowPartitionsByTheWholeLevelKeyNotJustThePurl() throws Exception {
		SafetyBaselineWorld w = new SafetyBaselineWorld();
		String v = SafetyBaselineWorld.x("2.0");
		// Same purl and version, same bp/asset, different scheme: each scheme is its own level key
		// and keeps its own most-specific row, even though the IEC-62304 row here is more specific
		// (RELEASE) than the custom-scheme row (COMPONENT).
		SafetyContextRecordData iecRelease = w.row(AnalysisScope.RELEASE, w.r, w.k, v, "B", 1);
		SafetyContextRecordData customComponent = w.customRow(AnalysisScope.COMPONENT, w.k, w.k, v, "tier-2", 2);
		// Same purl, version and scheme, different bp/asset pairs: each pair is its own level key and
		// keeps its own most-specific row, even though the first pair's row is more specific
		// (RELEASE) than the second pair's (COMPONENT). Distinct bp/asset pairs from the scheme pair
		// above so every row here is its own (base, scheme, bp, asset, scope) line.
		SafetyContextRecordData bpTwoRelease = w.row(AnalysisScope.RELEASE, w.r, w.k, v, "B", 3);
		bpTwoRelease.setBlueprintRefId("bp-2");
		bpTwoRelease.setAssetRefId("a2");
		SafetyContextRecordData bpThreeComponent = w.row(AnalysisScope.COMPONENT, w.k, w.k, v, "C", 4);
		bpThreeComponent.setBlueprintRefId("bp-3");
		bpThreeComponent.setAssetRefId("a3");
		seed(List.of(iecRelease, customComponent, bpTwoRelease, bpThreeComponent));

		String bases = SafetyBaselineWorld.X_BASE;
		assertEquals(uuidsOf(iecRelease, customComponent, bpTwoRelease, bpThreeComponent),
			uuids(byBases(w, bases, 13)),
			"a more specific row of a different scheme or asset/blueprint pair must not hide this one");
	}

	@Test
	void theCarryReadsStayFastRightAfterABulkInsert() throws Exception {
		SafetyBaselineWorld w = new SafetyBaselineWorld();
		SafetyContextRecordData c = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("1.0"), "C", 0);
		SafetyContextRecordData rel = w.row(AnalysisScope.RELEASE, w.r, w.k, SafetyBaselineWorld.x("1.0"), "B", 1);
		List<SafetyContextRecordData> rows = new ArrayList<>(List.of(c, rel));
		// One scheme, one package base: every flood row is a candidate for the specificity check.
		for (int i = 1; i <= FLOOD; i++) {
			SafetyContextRecordData d = w.row(AnalysisScope.COMPONENT, w.k, w.k,
				SafetyBaselineWorld.x(i % 2 == 0 ? "1.0" : "1.1"), "A", 10 + i);
			d.setAssetRefId("flood-" + i);
			rows.add(d);
		}
		seed(rows);

		long t0 = System.nanoTime();
		List<SafetyContextRecord> heads = byBases(w, SafetyBaselineWorld.X_BASE, 13);
		Duration basesTook = Duration.ofNanos(System.nanoTime() - t0);
		assertTrue(basesTook.compareTo(READ_LIMIT) < 0, "carry heads by package bases took " + basesTook);
		assertTrue(uuids(heads).contains(rel.getUuid()) && !uuids(heads).contains(c.getUuid()),
			"the RELEASE override hides the COMPONENT row");

		t0 = System.nanoTime();
		List<SafetyContextRecord> byLines = recordRepository.findCarryHeads(w.org.toString(), w.r.toString(),
			w.bm.toString(), w.k.toString(), lineKeys("bp-1", "a1"));
		Duration linesTook = Duration.ofNanos(System.nanoTime() - t0);
		assertTrue(linesTook.compareTo(READ_LIMIT) < 0, "carry heads by line keys took " + linesTook);
		assertEquals(Set.of(rel.getUuid()), uuids(byLines));
	}
}
