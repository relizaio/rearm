/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.service.SafetyContextTrustPolicy.LevelDecision;
import io.reliza.service.SafetyContextTrustPolicy.Rejection;
import io.reliza.service.SafetyContextTrustPolicy.ReleaseChain;

/**
 * SAFE-68 architecture section 4, u1-u34: the rejected-level hold rules of
 * {@link SafetyContextTrustPolicy} (counted rejections, holding, clearing per rejection scope) and the
 * scheme match key. Unless a test says otherwise: scheme IEC-62304, a ranked Class C candidate, one
 * counted rejection R of Class C at COMPONENT X with the chain (release r, branch b, component X,
 * org o), and an acceptance is a MANUAL Class C decision at R's target.
 */
class SafetyContextTrustPolicyRejectedLevelTest {

	private static final String SCHEME = "IEC-62304";
	private static final String CUSTOM = "CUSTOM:Hazard Class";
	private static final String PURL = "pkg:generic/acme/acme-pump-firmware@3.2.0";
	private static final UUID O = UUID.fromString("00000000-0000-0000-0000-00000000000a");
	private static final UUID R = UUID.fromString("00000000-0000-0000-0000-00000000001a");
	private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000002a");
	private static final UUID B2 = UUID.fromString("00000000-0000-0000-0000-00000000002b");
	private static final UUID X = UUID.fromString("00000000-0000-0000-0000-00000000003a");
	private static final UUID Y = UUID.fromString("00000000-0000-0000-0000-00000000003b");
	private static final ReleaseChain CHAIN = new ReleaseChain(O, R, B, X);
	private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
	private static final Instant T1 = Instant.parse("2026-12-01T11:00:00Z");
	private static final Instant T2 = Instant.parse("2026-12-01T12:00:00Z");
	private static final Instant T3 = Instant.parse("2026-12-01T13:00:00Z");

	private static SafetyContextProposalData candidate(String scheme, String raw, String normalized, Integer rank) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setOrg(O);
		d.setComponentPurl(PURL);
		d.setSchemeKey(scheme);
		d.setLevelRaw(raw);
		d.setLevelNormalized(normalized);
		d.setLevelRank(rank);
		return d;
	}

	/** A ranked Class C candidate. */
	private static SafetyContextProposalData classC() {
		return candidate(SCHEME, "class-c", "Class C", 2);
	}

	/** An unranked IEC-62304 candidate with level text {@code raw}. */
	private static SafetyContextProposalData unranked(String raw) {
		return candidate(SCHEME, raw, null, null);
	}

	private static LevelDecision decision(String scheme, String raw, String normalized, Integer rank, Instant at,
			AnalysisScope scope, UUID target) {
		return new LevelDecision(scheme, raw, normalized, rank, at, scope, target);
	}

	private static LevelDecision classCAt(Instant at, AnalysisScope scope, UUID target) {
		return decision(SCHEME, "Class C", "Class C", 2, at, scope, target);
	}

	private static Rejection reviewed(LevelDecision d, ReleaseChain chain) {
		return new Rejection(d, RejectKind.REVIEWED, true, chain);
	}

	/** R: Class C rejected at COMPONENT X at t1. */
	private static Rejection r() {
		return reviewed(classCAt(T1, AnalysisScope.COMPONENT, X), CHAIN);
	}

	private static boolean held(SafetyContextData c, List<Rejection> rejections, List<LevelDecision> acceptances) {
		return SafetyContextTrustPolicy.rejectionHolds(c, rejections, acceptances);
	}

	/** Whether R (at {@code rScope} on {@code rTarget}, chain {@code chain}) holds after one acceptance after it. */
	private static boolean heldAfterAcceptanceAt(AnalysisScope rScope, UUID rTarget, ReleaseChain chain,
			AnalysisScope aScope, UUID aTarget) {
		return held(classC(), List.of(reviewed(classCAt(T1, rScope, rTarget), chain)),
			List.of(classCAt(T2, aScope, aTarget)));
	}

	@Test
	void u1_noRejectionsHoldNothing() {
		assertFalse(held(classC(), List.of(), List.of()));
	}

	@Test
	void u2_aRejectionWithoutAcceptanceHolds() {
		assertTrue(held(classC(), List.of(r()), List.of()));
	}

	@Test
	void u3_aRejectionOfAnotherRankDoesNotHold() {
		Rejection classB = reviewed(decision(SCHEME, "Class B", "Class B", 1, T1, AnalysisScope.COMPONENT, X), CHAIN);
		assertFalse(held(classC(), List.of(classB), List.of()));
	}

	@Test
	void u4_customSchemeLevelsAreHeldWhateverTheSpelling() {
		Rejection tier2 = reviewed(decision(CUSTOM, "Tier-2", null, null, T1, AnalysisScope.COMPONENT, X), CHAIN);
		assertTrue(held(candidate(CUSTOM, "tier 2", null, null), List.of(tier2), List.of()));
	}

	@Test
	void u5_anAcceptanceAfterTheRejectionAtItsTargetClears() {
		assertFalse(held(classC(), List.of(r()), List.of(classCAt(T2, AnalysisScope.COMPONENT, X))));
	}

	@Test
	void u6_anAcceptanceBeforeTheRejectionDoesNotClear() {
		assertTrue(held(classC(), List.of(r()), List.of(classCAt(T0, AnalysisScope.COMPONENT, X))));
	}

	@Test
	void u7_anAcceptanceAtTheRejectionInstantDoesNotClear() {
		assertTrue(held(classC(), List.of(r()), List.of(classCAt(T1, AnalysisScope.COMPONENT, X))));
	}

	@Test
	void u8_theNewerOfTwoRejectionsStaysUncleared() {
		Rejection newer = reviewed(classCAt(T3, AnalysisScope.COMPONENT, X), CHAIN);
		assertTrue(held(classC(), List.of(r(), newer), List.of(classCAt(T2, AnalysisScope.COMPONENT, X))));
	}

	@Test
	void u9_aRejectionWithoutTimeIsNeverCleared() {
		Rejection timeless = reviewed(classCAt(null, AnalysisScope.COMPONENT, X), CHAIN);
		assertTrue(held(classC(), List.of(timeless), List.of(classCAt(T3, AnalysisScope.COMPONENT, X))));
	}

	@Test
	void u10_anAcceptanceWithoutTimeClearsNothing() {
		assertTrue(held(classC(), List.of(r()), List.of(classCAt(null, AnalysisScope.COMPONENT, X))));
	}

	@Test
	void u11_anAcceptanceOfAnotherLevelDoesNotClear() {
		LevelDecision classB = decision(SCHEME, "Class B", "Class B", 1, T2, AnalysisScope.COMPONENT, X);
		assertTrue(held(classC(), List.of(r()), List.of(classB)));
	}

	@Test
	void u12_anUnrankedCandidateIsHeld() {
		assertTrue(held(unranked("Class C (rev 2)"), List.of(r()), List.of()));
	}

	@Test
	void u13_aNoBreakSpaceCandidateIsHeld() {
		assertTrue(held(unranked("Class\u00A0C"), List.of(r()), List.of()));
	}

	@Test
	void u14_aZeroWidthSpaceCandidateIsHeld() {
		assertTrue(held(unranked("Class\u200BC"), List.of(r()), List.of()));
	}

	@Test
	void u15_aHomoglyphCandidateIsHeld() {
		assertTrue(held(unranked("Class \u0421"), List.of(r()), List.of()));
	}

	@Test
	void u16_anUnrankedRejectionHoldsARankedCandidateOfAnEqualLabel() {
		Rejection unrankedR = reviewed(decision(SCHEME, "class c", null, null, T1, AnalysisScope.COMPONENT, X), CHAIN);
		assertTrue(held(classC(), List.of(unrankedR), List.of()));
	}

	@Test
	void u17_anUnrankedRejectionDoesNotHoldARankedCandidateOfAnotherLabel() {
		Rejection unrankedR = reviewed(decision(SCHEME, "class c", null, null, T1, AnalysisScope.COMPONENT, X), CHAIN);
		assertFalse(held(candidate(SCHEME, "class-b", "Class B", 1), List.of(unrankedR), List.of()));
	}

	@Test
	void u18_aCustomSchemeRejectionHoldsAnotherCustomLevel() {
		Rejection tier2 = reviewed(decision(CUSTOM, "Tier-2", null, null, T1, AnalysisScope.COMPONENT, X), CHAIN);
		assertTrue(held(candidate(CUSTOM, "Tier-3", null, null), List.of(tier2), List.of()));
	}

	@Test
	void u19_onlyAPersonsRejectionCounts() {
		assertTrue(SafetyContextTrustPolicy.countsAsReviewerRejection(RejectKind.REVIEWED, true));
		assertTrue(SafetyContextTrustPolicy.countsAsReviewerRejection(RejectKind.REVIEWED, false));
		assertTrue(SafetyContextTrustPolicy.countsAsReviewerRejection(null, true));
		assertFalse(SafetyContextTrustPolicy.countsAsReviewerRejection(null, false));
		assertFalse(SafetyContextTrustPolicy.countsAsReviewerRejection(RejectKind.UPLOAD_UNDONE, true));
	}

	@Test
	void u20_aKindlessRejectionWithoutActorDoesNotHold() {
		Rejection importMode = new Rejection(classCAt(T1, AnalysisScope.COMPONENT, X), null, false, CHAIN);
		assertFalse(held(classC(), List.of(importMode), List.of()));
	}

	@Test
	void u21_aKindlessRejectionWithActorHolds() {
		Rejection old = new Rejection(classCAt(T1, AnalysisScope.COMPONENT, X), null, true, CHAIN);
		assertTrue(held(classC(), List.of(old), List.of()));
	}

	@Test
	void u22_anOrgAcceptanceClearsAComponentRejection() {
		assertFalse(held(classC(), List.of(r()), List.of(classCAt(T2, AnalysisScope.ORG, O))));
	}

	@Test
	void u23_anAcceptanceOnAnotherComponentDoesNotClear() {
		assertTrue(held(classC(), List.of(r()), List.of(classCAt(T2, AnalysisScope.COMPONENT, Y))));
	}

	@Test
	void u24_aNarrowerReleaseAcceptanceDoesNotClearAComponentRejection() {
		assertTrue(held(classC(), List.of(r()), List.of(classCAt(T2, AnalysisScope.RELEASE, R))));
	}

	@Test
	void u25_aReleaseRejectionIsClearedAtItsBranchOnly() {
		assertFalse(heldAfterAcceptanceAt(AnalysisScope.RELEASE, R, CHAIN, AnalysisScope.BRANCH, B));
		assertTrue(heldAfterAcceptanceAt(AnalysisScope.RELEASE, R, CHAIN, AnalysisScope.BRANCH, B2));
	}

	@Test
	void u26_aReleaseRejectionWhoseReleaseIsGoneUsesItsOwnTargetAndTheOrg() {
		ReleaseChain fallback = new ReleaseChain(O, R, null, null);
		assertTrue(heldAfterAcceptanceAt(AnalysisScope.RELEASE, R, fallback, AnalysisScope.BRANCH, B));
		assertFalse(heldAfterAcceptanceAt(AnalysisScope.RELEASE, R, fallback, AnalysisScope.ORG, O));
	}

	@Test
	void u27_aRankedAcceptanceDoesNotClearAnUnrankedCandidate() {
		assertTrue(held(unranked("Class\u00A0C"), List.of(r()), List.of(classCAt(T2, AnalysisScope.COMPONENT, X))));
	}

	@Test
	void u28_onlyRowsOfTheCandidatesSchemeMatchKeyCount() {
		Rejection otherScheme = reviewed(decision("IEC-61508", "Class C", "Class C", 2, T1, AnalysisScope.COMPONENT, X),
			CHAIN);
		assertFalse(held(classC(), List.of(otherScheme), List.of()));
		LevelDecision otherSchemeAcceptance = decision("IEC-61508", "Class C", "Class C", 2, T2, AnalysisScope.COMPONENT, X);
		assertTrue(held(classC(), List.of(r()), List.of(otherSchemeAcceptance)));
	}

	@Test
	void u29_schemeMatchKeySquashesCustomNamesOnly() {
		String a = SafetyContextData.schemeMatchKey("CUSTOM:Hazard Class");
		assertEquals(a, SafetyContextData.schemeMatchKey("CUSTOM:hazard-class"));
		assertEquals(a, SafetyContextData.schemeMatchKey("CUSTOM:HAZARD_CLASS"));
		assertEquals("IEC-62304", SafetyContextData.schemeMatchKey("IEC-62304"));
		assertNotEquals(a, SafetyContextData.schemeMatchKey("CUSTOM:Hazard Klass"));
		assertNull(SafetyContextData.schemeMatchKey(null));
	}

	@Test
	void u30_customSpellingsOfOneSchemeShareTheLineLock() {
		SafetyContextProposalData a = candidate("CUSTOM:Hazard Class", "Tier-2", null, null);
		SafetyContextProposalData b = candidate("CUSTOM:hazard_class", "Tier-2", null, null);
		b.setComponentPurl("pkg:generic/acme/acme-pump-firmware@3.3.0");
		assertEquals(SafetyContextData.lineLockKey(a), SafetyContextData.lineLockKey(b));
		assertEquals(O + "|pkg:generic/acme/acme-pump-firmware|IEC-62304", SafetyContextData.lineLockKey(classC()),
			"a predefined scheme's lock key is unchanged");
	}

	@Test
	void u31_aBranchRejectionIsClearedOnlyAtTheBranchOrTheOrg() {
		assertTrue(heldAfterAcceptanceAt(AnalysisScope.BRANCH, B, CHAIN, AnalysisScope.COMPONENT, X));
		assertTrue(heldAfterAcceptanceAt(AnalysisScope.BRANCH, B, CHAIN, AnalysisScope.RELEASE, R));
		assertTrue(heldAfterAcceptanceAt(AnalysisScope.BRANCH, B, CHAIN, AnalysisScope.BRANCH, B2));
		assertFalse(heldAfterAcceptanceAt(AnalysisScope.BRANCH, B, CHAIN, AnalysisScope.BRANCH, B));
		assertFalse(heldAfterAcceptanceAt(AnalysisScope.BRANCH, B, CHAIN, AnalysisScope.ORG, O));
	}

	@Test
	void u32_aBranchAcceptanceDoesNotClearAComponentRejection() {
		assertTrue(heldAfterAcceptanceAt(AnalysisScope.COMPONENT, X, CHAIN, AnalysisScope.BRANCH, B));
	}

	@Test
	void u33_anOrgRejectionIsClearedOnlyAtTheOrg() {
		assertTrue(heldAfterAcceptanceAt(AnalysisScope.ORG, O, CHAIN, AnalysisScope.COMPONENT, X));
		assertTrue(heldAfterAcceptanceAt(AnalysisScope.ORG, O, CHAIN, AnalysisScope.BRANCH, B));
		assertTrue(heldAfterAcceptanceAt(AnalysisScope.ORG, O, CHAIN, AnalysisScope.RELEASE, R));
		assertFalse(heldAfterAcceptanceAt(AnalysisScope.ORG, O, CHAIN, AnalysisScope.ORG, O));
	}

	@Test
	void u34_clearingScopesPerRejectionScope() {
		assertEquals(EnumSet.of(AnalysisScope.RELEASE, AnalysisScope.BRANCH, AnalysisScope.COMPONENT, AnalysisScope.ORG),
			SafetyContextTrustPolicy.clearingScopes(AnalysisScope.RELEASE));
		assertEquals(EnumSet.of(AnalysisScope.BRANCH, AnalysisScope.ORG),
			SafetyContextTrustPolicy.clearingScopes(AnalysisScope.BRANCH));
		assertEquals(EnumSet.of(AnalysisScope.COMPONENT, AnalysisScope.ORG),
			SafetyContextTrustPolicy.clearingScopes(AnalysisScope.COMPONENT));
		assertEquals(EnumSet.of(AnalysisScope.ORG), SafetyContextTrustPolicy.clearingScopes(AnalysisScope.ORG));
		assertTrue(SafetyContextTrustPolicy.clearingScopes(AnalysisScope.RESOURCE_GROUP).isEmpty());
		assertTrue(SafetyContextTrustPolicy.clearingScopes(null).isEmpty());
	}
}
