/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecord;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.repositories.SafetyContextRecordRepository;
import io.reliza.service.SafetyContextTrustPolicy.BaselineInput;
import io.reliza.service.SafetyContextTrustPolicy.ReleaseChain;

/**
 * SAFE-2 head reads against a real database: SQL and Java agree on the four head reads (ties included), and flooding a package base with newer rows of other lines
 * does not push the older higher level out of the comparison (F-5).
 */
class SafetyContextHeadReadsIntegrationTest extends SafetyContextImportTestBase {

	private static final int FLOOD = 5001;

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

	/** The four SQL head reads return exactly the Java reference's rows, group by group. */
	private void assertSqlHeadsEqualJava(SafetyBaselineWorld w, List<SafetyContextRecordData> rows,
			SafetyContextProposalData candidate, UUID release, boolean orgWide, String msg) {
		ReleaseChain chain = w.chain(release);
		BaselineInput sql = service.readBaselineInput(chain, chain.component(), orgWide, List.of(candidate));
		BaselineInput java = SafetyContextTrustPolicy.heads(List.of(candidate), chain, chain.component(), orgWide, rows);
		assertEquals(uuids(java.exact()), uuids(sql.exact()), msg + " exact");
		assertEquals(uuids(java.familyHeads()), uuids(sql.familyHeads()), msg + " family heads");
		assertEquals(uuids(java.chainHeads()), uuids(sql.chainHeads()), msg + " chain heads");
		assertEquals(uuids(java.carryHeads()), uuids(sql.carryHeads()), msg + " carry heads");
		SafetyContextTrustPolicy.Baseline fromSql = SafetyContextTrustPolicy.baseline(candidate, candidate.getScope(), sql);
		SafetyContextTrustPolicy.Baseline fromJava = SafetyContextTrustPolicy.baseline(candidate, candidate.getScope(), java);
		assertEquals(fromJava.levelChange(), fromSql.levelChange(), msg);
		assertEquals(fromJava.comparedWith(), fromSql.comparedWith(), msg);
		assertEquals(fromJava.record() == null ? null : fromJava.record().getUuid(),
			fromSql.record() == null ? null : fromSql.record().getUuid(), msg);
	}

	private static Set<UUID> uuids(List<SafetyContextRecordData> rows) {
		return rows.stream().map(SafetyContextRecordData::getUuid).collect(Collectors.toSet());
	}

	@Test
	void sqlHeadsEqualTheJavaReference() {
		for (String name : List.of("s1", "s7", "s12", "s14", "s16")) {
			SafetyBaselineWorld w = new SafetyBaselineWorld();
			SafetyBaselineWorld.Cell cell = w.part2().stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
			List<SafetyContextRecordData> rows = new ArrayList<>(cell.rows());
			// A legacy BRANCH row on R's branch with no releaseComponent is still a chain (so family) row.
			SafetyContextRecordData legacy = w.row(AnalysisScope.BRANCH, w.bm, null, SafetyBaselineWorld.x("0.5"), "C", 5);
			rows.add(legacy);
			seed(rows);
			assertSqlHeadsEqualJava(w, rows, cell.candidate(), cell.release(), false, name);
			SafetyContextProposalData wide = w.candidate(AnalysisScope.ORG, cell.release(),
				cell.candidate().getComponentPurl(), "B");
			assertSqlHeadsEqualJava(w, rows, wide, cell.release(), true, name + " orgWide");
		}
	}

	@Test
	void sqlHeadsBreakTiesLikeJava() {
		SafetyBaselineWorld w = new SafetyBaselineWorld();
		List<SafetyContextRecordData> rows = new ArrayList<>();
		// Ranked before unranked at the same acceptedAt.
		rows.add(w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("2.0"), "A", 50));
		SafetyContextRecordData unranked = w.row(AnalysisScope.BRANCH, w.bm, w.k, SafetyBaselineWorld.x("2.0"), "C", 50);
		unranked.setLevelRank(null);
		unranked.setLevelNormalized(null);
		unranked.setLevelNote(LevelNote.UNMAPPED);
		rows.add(unranked);
		// Higher rank first at the same acceptedAt.
		rows.add(w.row(AnalysisScope.ORG, w.org, w.k, SafetyBaselineWorld.x("2.0"), "B", 50));
		rows.add(w.row(AnalysisScope.RELEASE, w.r, w.k, SafetyBaselineWorld.x("2.0"), "C", 50));
		// Same rank: the smaller uuid string.
		rows.add(w.row(AnalysisScope.RELEASE, w.r1, w.k, SafetyBaselineWorld.x("2.1"), "C", 50));
		rows.add(w.row(AnalysisScope.RELEASE, w.r2, w.k, SafetyBaselineWorld.x("2.2"), "C", 50));
		seed(rows);
		for (AnalysisScope scope : List.of(AnalysisScope.COMPONENT, AnalysisScope.RELEASE, AnalysisScope.BRANCH)) {
			assertSqlHeadsEqualJava(w, rows, w.candidate(scope, w.r, SafetyBaselineWorld.x("2.3"), "B"), w.r, false,
				"ties " + scope);
			assertSqlHeadsEqualJava(w, rows, w.candidate(scope, w.r, SafetyBaselineWorld.x("2.0"), "B"), w.r, false,
				"ties exact " + scope);
		}
	}

	@Test
	void sqlOrdersAcceptedAtAsAnInstant() {
		// Instant.toString drops trailing zero fraction groups: "...01Z" sorts after "...01.5Z" as text.
		SafetyBaselineWorld w = new SafetyBaselineWorld();
		SafetyContextRecordData whole = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("3.0"), "C", 0);
		whole.setAcceptedAt(Instant.parse("2026-11-01T00:00:01Z"));
		SafetyContextRecordData half = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("3.1"), "A", 0);
		half.setAcceptedAt(Instant.parse("2026-11-01T00:00:01.5Z"));
		SafetyContextRecordData nano = w.row(AnalysisScope.COMPONENT, w.k, w.k, SafetyBaselineWorld.x("3.2"), "A", 0);
		nano.setAcceptedAt(Instant.parse("2026-11-01T00:00:01.000000001Z"));
		List<SafetyContextRecordData> rows = List.of(whole, half, nano);
		seed(rows);
		SafetyContextProposalData c = w.candidate(AnalysisScope.COMPONENT, w.r, SafetyBaselineWorld.x("3.3"), "B");
		BaselineInput sql = service.readBaselineInput(w.chain(w.r), w.k, false, List.of(c));
		assertEquals(half.getUuid(), sql.familyHeads().get(0).getUuid());
		assertSqlHeadsEqualJava(w, rows, c, w.r, false, "fractions");
	}

	/** {@link #FLOOD} ACTIVE rows newer than the C, alternately X@1.0 and X@1.1, under other assets or other schemes. */
	private void flood(SafetyContextRecordData c, boolean otherSchemes) {
		List<SafetyContextRecordData> rows = new ArrayList<>();
		Instant after = c.getAcceptedAt().plusSeconds(1);
		for (int i = 1; i <= FLOOD; i++) {
			SafetyContextRecordData d = new SafetyContextRecordData();
			d.setUuid(UUID.randomUUID());
			d.setOrg(org);
			d.setScope(AnalysisScope.COMPONENT);
			d.setScopeUuid(component);
			d.setComponentPurl(i % 2 == 0 ? PUMP : PUMP_NEXT);
			d.setSchemeKey(otherSchemes ? "CUSTOM:flood-" + i : "IEC-62304");
			d.setBlueprintRefId("bp-1");
			d.setAssetRefId(otherSchemes ? "asset-pump" : "flood-" + i);
			d.setLevelRaw("class-a");
			d.setLevelNormalized("Class A");
			d.setLevelRank(0);
			d.setLevelNote(LevelNote.OK);
			d.setReleaseUuid(release);
			d.setReleaseComponent(component);
			d.setAcceptedVia(AcceptedVia.AUTO_SELF);
			d.setAcceptedAt(after.plusMillis(i));
			rows.add(d);
		}
		seed(rows);
	}

	private void floodingDoesNotHideTheOlderLevel(boolean otherSchemes) throws Exception {
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextRecordData c = active().stream().filter(r -> PUMP.equals(r.getComponentPurl())).findFirst().orElseThrow();
		flood(c, otherSchemes);
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		uploadAt(rd2, AnalysisScope.COMPONENT, pump(PUMP_NEXT, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		List<SafetyContextProposalData> pending = pending().stream()
			.filter(p -> component.equals(p.getReleaseComponent())).toList();
		assertEquals(1, pending.size());
		SafetyContextProposalData p = pending.get(0);
		assertEquals(GateRule.DOWNGRADE, p.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(ComparedWith.LATEST_FOR_PACKAGE, p.getComparedWith());
		assertEquals(c.getUuid(), p.getComparedRecordUuid());
		assertTrue(service.recordsApplyingTo(org, rd2.getUuid(), branch, component, Set.of(PUMP_NEXT), false, 100, 0)
			.stream().noneMatch(r -> PUMP_NEXT.equals(r.getComponentPurl()) && "asset-pump".equals(r.getAssetRefId())
				&& "IEC-62304".equals(r.getSchemeKey())), "no new ACTIVE row for asset-pump");

		BaselineInput in = service.readBaselineInput(new ReleaseChain(org, rd2.getUuid(), branch, component), component,
			false, List.of(p));
		assertEquals(1, in.familyHeads().size());
		assertEquals(c.getUuid(), in.familyHeads().get(0).getUuid());
		assertTrue(in.chainHeads().size() <= 4 && in.carryHeads().size() <= 4 && in.exact().size() <= 4);
		for (List<SafetyContextRecordData> part : List.of(in.exact(), in.familyHeads(), in.chainHeads(), in.carryHeads())) {
			assertTrue(part.stream().allMatch(r -> "asset-pump".equals(r.getAssetRefId()) && "IEC-62304".equals(r.getSchemeKey())),
				"no flooding row is a head");
		}

		RelizaException refused = assertThrows(RelizaException.class, () -> service.accept(p.getUuid(), null, null, reviewer));
		assertTrue(refused.getMessage().contains("needs a comment"));
		SafetyContextProposalData accepted = service.accept(p.getUuid(), null, "re-assessed for 3.3.0", reviewer);
		assertEquals(LevelChange.DOWNGRADE, accepted.getLevelChange());
		assertEquals(c.getUuid(), accepted.getComparedRecordUuid());
	}

	@Test
	void floodingOtherAssetsDoesNotHideTheOlderLevel() throws Exception {
		floodingDoesNotHideTheOlderLevel(false);
	}

	@Test
	void floodingOtherSchemesDoesNotHideTheOlderLevel() throws Exception {
		floodingDoesNotHideTheOlderLevel(true);
	}
}
