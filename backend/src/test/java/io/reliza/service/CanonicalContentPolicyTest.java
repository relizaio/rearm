/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactVersionSnapshot;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.DigestAlgorithm;
import io.reliza.service.CanonicalContentPolicy.CanonicalDecision;
import io.reliza.service.CanonicalContentPolicy.CanonicalOutcome;
import io.reliza.service.CanonicalContentPolicy.LegacyDigest;
import io.reliza.service.CanonicalContentPolicy.LegacyDigestState;
import io.reliza.service.CanonicalContentPolicy.LegacyUndecidable;
import io.reliza.service.CanonicalContentPolicy.RearmDigest;
import io.reliza.service.CanonicalContentPolicy.RearmDigestState;
import io.reliza.service.CanonicalContentPolicy.ResolutionFacts;

/**
 * SAFE-12 architecture 4.1 (p1 to p10): the pure rules of the canonical identity model, the REARM
 * digest read off a record, the content key and the legacy derivation.
 */
class CanonicalContentPolicyTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final UUID ARTIFACT = UUID.randomUUID();
	private static final UUID ROW_CANONICAL = UUID.randomUUID();
	private static final UUID EXISTING = UUID.randomUUID();
	private static final String D = "digest-new";
	private static final String D_OLD = "digest-old";

	private static ResolutionFacts facts(String digest, boolean rowPresent, String rowDigest, LegacyDigest legacy,
			UUID existing, boolean ownUuidFree) {
		return new ResolutionFacts(ARTIFACT, ORG, digest, rowPresent ? ROW_CANONICAL : null, rowPresent, rowDigest,
				legacy, existing, ownUuidFree);
	}

	private static DigestRecord rearm(String digest) {
		return new DigestRecord(DigestAlgorithm.SHA_256, digest, DigestScope.REARM);
	}

	private static DigestRecord original(String digest) {
		return new DigestRecord(DigestAlgorithm.SHA_256, digest, DigestScope.ORIGINAL_FILE);
	}

	// ---------------------------------------------------------------- p1 to p6, p9: decide

	@Test
	void p1NullDigestKeepsTheRowOrCreatesTheArtifactsOwn() {
		CanonicalDecision kept = CanonicalContentPolicy.decide(facts(null, true, D_OLD, LegacyDigest.NOT_LEGACY, EXISTING, false));
		assertEquals(new CanonicalDecision(CanonicalOutcome.O1, ROW_CANONICAL), kept);
		CanonicalDecision created = CanonicalContentPolicy.decide(facts(null, false, null, LegacyDigest.NOT_LEGACY, EXISTING, false));
		assertEquals(new CanonicalDecision(CanonicalOutcome.O2, ARTIFACT), created);
	}

	@Test
	void p2CreationJoinsTheRecordedCanonicalElseTheArtifactOrTheContentKey() {
		assertEquals(new CanonicalDecision(CanonicalOutcome.O3, EXISTING),
				CanonicalContentPolicy.decide(facts(D, false, null, LegacyDigest.NOT_LEGACY, EXISTING, true)));
		assertEquals(new CanonicalDecision(CanonicalOutcome.O4, ARTIFACT),
				CanonicalContentPolicy.decide(facts(D, false, null, LegacyDigest.NOT_LEGACY, null, true)));
	}

	@Test
	void p3RowRecordingTheDigestIsKept() {
		assertEquals(new CanonicalDecision(CanonicalOutcome.O5, ROW_CANONICAL),
				CanonicalContentPolicy.decide(facts(D, true, D, LegacyDigest.NOT_LEGACY, EXISTING, false)));
	}

	@Test
	void p4LegacyRowsStampMoveOrMoveUndecided() {
		CanonicalDecision stamp = CanonicalContentPolicy.decide(facts(D, true, null, LegacyDigest.derived(D), null, false));
		// O6 names only the resolved row's own canonical: the writer gets no other artifact
		assertEquals(new CanonicalDecision(CanonicalOutcome.O6, ROW_CANONICAL), stamp);
		assertEquals(new CanonicalDecision(CanonicalOutcome.O7, CanonicalContentPolicy.contentKey(ORG, D)),
				CanonicalContentPolicy.decide(facts(D, true, null, LegacyDigest.derived(D_OLD), null, false)));
		assertEquals(new CanonicalDecision(CanonicalOutcome.O7, EXISTING),
				CanonicalContentPolicy.decide(facts(D, true, null, LegacyDigest.derived(D_OLD), EXISTING, false)));
		assertEquals(new CanonicalDecision(CanonicalOutcome.O8, CanonicalContentPolicy.contentKey(ORG, D)),
				CanonicalContentPolicy.decide(facts(D, true, null,
						LegacyDigest.undecidable(LegacyUndecidable.ARTIFACT_ABSENT), null, false)));
		assertThrows(IllegalArgumentException.class,
				() -> CanonicalContentPolicy.decide(facts(D, true, null, LegacyDigest.NOT_LEGACY, null, false)));
	}

	@Test
	void p5ChangedContentMovesToTheExistingCanonicalElseTheContentKey() {
		assertEquals(new CanonicalDecision(CanonicalOutcome.O9, EXISTING),
				CanonicalContentPolicy.decide(facts(D, true, D_OLD, LegacyDigest.NOT_LEGACY, EXISTING, false)));
		assertEquals(new CanonicalDecision(CanonicalOutcome.O10, CanonicalContentPolicy.contentKey(ORG, D)),
				CanonicalContentPolicy.decide(facts(D, true, D_OLD, LegacyDigest.NOT_LEGACY, null, false)));
	}

	@Test
	void p6DecideHasNoLastDepartureInputAndReturnsTheO9OrO10Target() {
		// ResolutionFacts carries no last-departure field: the record's components are the whole input
		assertEquals(9, ResolutionFacts.class.getRecordComponents().length);
		for (var c : ResolutionFacts.class.getRecordComponents()) {
			assertFalse(c.getName().toLowerCase().contains("depart"), c.getName());
		}
		CanonicalDecision o11 = CanonicalContentPolicy.decide(facts(D, true, D_OLD, LegacyDigest.NOT_LEGACY, EXISTING, false));
		CanonicalDecision o12 = CanonicalContentPolicy.decide(facts(D, true, D_OLD, LegacyDigest.NOT_LEGACY, null, false));
		assertEquals(CanonicalOutcome.O9, o11.outcome());
		assertEquals(CanonicalOutcome.O10, o12.outcome());
	}

	@Test
	void p9SameFactsSameDecisionAndOwnUuidFreeSelectsTheCreationTarget() {
		ResolutionFacts f = facts(D, false, null, LegacyDigest.NOT_LEGACY, null, false);
		assertEquals(CanonicalContentPolicy.decide(f), CanonicalContentPolicy.decide(f));
		assertEquals(new CanonicalDecision(CanonicalOutcome.O4, CanonicalContentPolicy.contentKey(ORG, D)),
				CanonicalContentPolicy.decide(f));
		assertEquals(new CanonicalDecision(CanonicalOutcome.O4, ARTIFACT),
				CanonicalContentPolicy.decide(facts(D, false, null, LegacyDigest.NOT_LEGACY, null, true)));
	}

	// ---------------------------------------------------------------- p7: content key

	@Test
	void p7ContentKeyIsDeterministicPerOrgAndDigestAndNameBased() {
		UUID k = CanonicalContentPolicy.contentKey(ORG, D);
		assertEquals(k, CanonicalContentPolicy.contentKey(ORG, D));
		assertNotEquals(k, CanonicalContentPolicy.contentKey(UUID.randomUUID(), D));
		assertNotEquals(k, CanonicalContentPolicy.contentKey(ORG, D_OLD));
		assertEquals(3, k.version());
		assertNotEquals(k, ARTIFACT);
		assertNotEquals(k, ROW_CANONICAL);
		assertEquals(4, ARTIFACT.version());
	}

	// ---------------------------------------------------------------- p8: legacy derivation

	private static final Instant PARSED_AT = Instant.parse("2026-06-01T12:00:00Z");
	private static final UUID CANONICAL = UUID.randomUUID();
	private static final UUID PREDECESSOR = UUID.randomUUID();

	private static ArtifactData canonicalArtifact(Set<DigestRecord> current, ArtifactVersionSnapshot... history) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", CANONICAL);
		ad.setDigestRecords(new LinkedHashSet<>(current));
		List<ArtifactVersionSnapshot> h = new ArrayList<>(List.of(history));
		ReflectionTestUtils.setField(ad, "previousVersions", h);
		return ad;
	}

	private static ArtifactVersionSnapshot snapshot(UUID originalUuid, Instant versionDate, DigestRecord... records) {
		return new ArtifactVersionSnapshot(originalUuid, versionDate.atZone(ZoneOffset.UTC), "v", null, null, null,
				null, null, null, null, new LinkedHashSet<>(List.of(records)), null, null, null, null, null, null);
	}

	private static LegacyDigest derive(ArtifactData ad) {
		return CanonicalContentPolicy.legacyContentDigest(CANONICAL, PARSED_AT, ad);
	}

	private static Instant at(long minutesFromParse) {
		return PARSED_AT.plus(minutesFromParse, ChronoUnit.MINUTES);
	}

	@Test
	void p8UndecidableWithoutRowsOrArtifact() {
		assertEquals(LegacyDigest.undecidable(LegacyUndecidable.NO_COMPONENT_ROWS),
				CanonicalContentPolicy.legacyContentDigest(CANONICAL, null, canonicalArtifact(Set.of(rearm("cur")))));
		assertEquals(LegacyDigest.undecidable(LegacyUndecidable.ARTIFACT_ABSENT),
				CanonicalContentPolicy.legacyContentDigest(CANONICAL, PARSED_AT, null));
		ArtifactData other = canonicalArtifact(Set.of(rearm("cur")));
		ReflectionTestUtils.setField(other, "uuid", UUID.randomUUID());
		assertEquals(LegacyDigest.undecidable(LegacyUndecidable.ARTIFACT_ABSENT),
				CanonicalContentPolicy.legacyContentDigest(CANONICAL, PARSED_AT, other));
	}

	@Test
	void p8OwnSnapshotsPickTheVersionCurrentAtTheParse() {
		assertEquals(LegacyDigest.derived("cur"), derive(canonicalArtifact(Set.of(rearm("cur"), original("f")))));
		assertEquals(LegacyDigest.derived("old"),
				derive(canonicalArtifact(Set.of(rearm("cur")), snapshot(CANONICAL, at(60), rearm("old")))));
		assertEquals(LegacyDigest.derived("cur"),
				derive(canonicalArtifact(Set.of(rearm("cur")), snapshot(CANONICAL, at(-60), rearm("older")))));
		// inside the 10-minute margin: read as the parsed version
		assertEquals(LegacyDigest.derived("margin"),
				derive(canonicalArtifact(Set.of(rearm("cur")), snapshot(CANONICAL, at(-5), rearm("margin")))));
		// two own snapshots after the parse: the earlier one was current at the parse
		assertEquals(LegacyDigest.derived("first"), derive(canonicalArtifact(Set.of(rearm("cur")),
				snapshot(CANONICAL, at(120), rearm("second")), snapshot(CANONICAL, at(60), rearm("first")))));
		assertEquals(LegacyDigest.undecidable(LegacyUndecidable.NO_REARM_RECORD),
				derive(canonicalArtifact(Set.of(rearm("cur")), snapshot(CANONICAL, at(60), original("x")))));
		assertEquals(LegacyDigest.undecidable(LegacyUndecidable.NO_REARM_RECORD),
				derive(canonicalArtifact(Set.of(original("only-file")))));
	}

	@Test
	void p8TransferredPredecessorHistoryIsNeverRead() {
		// transferVersionHistory: the predecessor's history and its own snapshot, dated at the replace
		ArtifactVersionSnapshot yOld = snapshot(PREDECESSOR, at(-600), rearm("y-old"));
		ArtifactVersionSnapshot yAtReplace = snapshot(PREDECESSOR, at(2), rearm("y"));
		assertEquals(LegacyDigest.derived("cur"), derive(canonicalArtifact(Set.of(rearm("cur")), yOld, yAtReplace)));
		assertEquals(LegacyDigest.derived("own"), derive(canonicalArtifact(Set.of(rearm("cur")), yOld, yAtReplace,
				snapshot(CANONICAL, at(60), rearm("own")))));
		assertEquals(LegacyDigest.derived("own"), derive(canonicalArtifact(Set.of(rearm("cur")),
				snapshot(PREDECESSOR, at(30), rearm("y-between")), snapshot(CANONICAL, at(60), rearm("own")))));
	}

	@Test
	void p8UnattributedSnapshotAfterTheWindowIsUndecidableBeforeItIsIgnored() {
		assertEquals(LegacyDigest.undecidable(LegacyUndecidable.UNATTRIBUTED_SNAPSHOT), derive(canonicalArtifact(
				Set.of(rearm("cur")), snapshot(CANONICAL, at(60), rearm("own")), snapshot(null, at(30), rearm("n")))));
		assertEquals(LegacyDigest.undecidable(LegacyUndecidable.UNATTRIBUTED_SNAPSHOT),
				derive(canonicalArtifact(Set.of(rearm("cur")), snapshot(null, at(-5), rearm("n")))));
		// dated an hour before t: as without it
		assertEquals(LegacyDigest.derived("cur"),
				derive(canonicalArtifact(Set.of(rearm("cur")), snapshot(null, at(-70), rearm("n")))));
		assertEquals(LegacyDigest.derived("own"), derive(canonicalArtifact(Set.of(rearm("cur")),
				snapshot(null, at(-70), rearm("n")), snapshot(CANONICAL, at(60), rearm("own")))));
	}

	@Test
	void p8TwoRearmValuesOnTheChosenVersionAreUndecidable() {
		assertEquals(LegacyDigest.undecidable(LegacyUndecidable.AMBIGUOUS_REARM_RECORD),
				derive(canonicalArtifact(Set.of(rearm("a"), rearm("b")))));
		assertEquals(LegacyDigest.undecidable(LegacyUndecidable.AMBIGUOUS_REARM_RECORD), derive(canonicalArtifact(
				Set.of(rearm("cur")), snapshot(CANONICAL, at(60), rearm("a"), rearm("b")))));
		// same value twice: one value
		assertEquals(LegacyDigest.derived("a"), derive(canonicalArtifact(Set.of(
				new DigestRecord(DigestAlgorithm.SHA_256, "a", DigestScope.REARM),
				new DigestRecord(DigestAlgorithm.SHA_512, "a", DigestScope.REARM)))));
		assertEquals(LegacyDigestState.DERIVED, derive(canonicalArtifact(Set.of(rearm("a")))).state());
	}

	// ---------------------------------------------------------------- p10: rearmDigest, sameRecord

	@Test
	void p10RearmDigestStates() {
		assertEquals(RearmDigest.NONE, CanonicalContentPolicy.rearmDigest(null));
		assertEquals(RearmDigest.NONE, CanonicalContentPolicy.rearmDigest(Set.of()));
		assertEquals(RearmDigestState.NONE, CanonicalContentPolicy.rearmDigest(Set.of(original("f"))).state());
		assertEquals(RearmDigestState.NONE, CanonicalContentPolicy.rearmDigest(Set.of(rearm(null))).state());
		RearmDigest single = CanonicalContentPolicy.rearmDigest(Set.of(rearm("d1"), original("f")));
		assertEquals(RearmDigestState.SINGLE, single.state());
		assertEquals("d1", single.digest());
		RearmDigest sameTwice = CanonicalContentPolicy.rearmDigest(Set.of(rearm("d1"),
				new DigestRecord(DigestAlgorithm.SHA_512, "d1", DigestScope.REARM)));
		assertEquals(RearmDigestState.SINGLE, sameTwice.state());

		LinkedHashSet<DigestRecord> ab = new LinkedHashSet<>(List.of(rearm("d1"), rearm("d2")));
		LinkedHashSet<DigestRecord> ba = new LinkedHashSet<>(List.of(rearm("d2"), rearm("d1")));
		RearmDigest amb1 = CanonicalContentPolicy.rearmDigest(ab);
		RearmDigest amb2 = CanonicalContentPolicy.rearmDigest(ba);
		assertEquals(RearmDigestState.AMBIGUOUS, amb1.state());
		assertNull(amb1.digest());
		assertEquals(new TreeSet<>(Set.of("d1", "d2")), amb1.values());
		assertEquals(amb1, amb2);
	}

	@Test
	void p10SameRecordComparesStateAndDistinctValues() {
		RearmDigest a = CanonicalContentPolicy.rearmDigestOfValues(List.of("d1", "d2"));
		RearmDigest b = CanonicalContentPolicy.rearmDigestOfValues(List.of("d2", "d1", "d2"));
		assertTrue(CanonicalContentPolicy.sameRecord(a, b));
		assertTrue(CanonicalContentPolicy.sameRecord(RearmDigest.NONE, CanonicalContentPolicy.rearmDigestOfValues(List.of())));
		assertFalse(CanonicalContentPolicy.sameRecord(CanonicalContentPolicy.rearmDigestOfValues(List.of("d1")), a));
		assertFalse(CanonicalContentPolicy.sameRecord(a, CanonicalContentPolicy.rearmDigestOfValues(List.of("d1", "d3"))));
		assertFalse(CanonicalContentPolicy.sameRecord(CanonicalContentPolicy.rearmDigestOfValues(List.of("d1")),
				CanonicalContentPolicy.rearmDigestOfValues(List.of("d2"))));
	}
}
