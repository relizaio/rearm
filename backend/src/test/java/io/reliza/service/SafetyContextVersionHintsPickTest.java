/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.ToIntFunction;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.service.SafetyContextTrustPolicy.LevelDecision;
import io.reliza.service.SafetyContextTrustPolicy.Rejection;
import io.reliza.service.SafetyContextVersionHints.RejectedVersionHint;
import io.reliza.service.SafetyContextVersionHints.VersionRejection;

/**
 * SAFE-72 architecture 4.1, u1-u5: the d3 choice of the shown rejection and the count of other versions,
 * on the pure {@link SafetyContextVersionHints#pick}.
 */
class SafetyContextVersionHintsPickTest {

	private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");
	private static final Instant T2 = Instant.parse("2026-12-02T10:00:00Z");
	private static final Instant T3 = Instant.parse("2026-12-03T10:00:00Z");
	private static final ToIntFunction<List<String>> PLAIN = l -> new HashSet<>(l).size();

	static VersionRejection rejection(String version, String level, Instant actedAt, AnalysisScope scope, UUID scopeUuid) {
		LevelDecision d = new LevelDecision("IEC-62304", level, level, 2, actedAt, scope, scopeUuid);
		return new VersionRejection(new Rejection(d, RejectKind.REVIEWED, true, null), null,
			"pkg:maven/acme/pump@" + version, version);
	}

	static VersionRejection rejection(String version, Instant actedAt) {
		return rejection(version, "Class C", actedAt, AnalysisScope.COMPONENT, UUID.randomUUID());
	}

	/** u1: one rejection gives its version, its level and no other version. */
	@Test
	void u1_oneRejection() {
		assertEquals(new RejectedVersionHint("3.2.0", "Class C", 0),
			SafetyContextVersionHints.pick(List.of(rejection("3.2.0", T1)), PLAIN));
	}

	/** u2: the latest decision wins, not the highest version string. */
	@Test
	void u2_latestDecisionWins() {
		assertEquals(new RejectedVersionHint("3.1.0", "Class C", 1),
			SafetyContextVersionHints.pick(List.of(rejection("3.2.0", T1), rejection("3.1.0", T2)), PLAIN));
	}

	/** u3: two rejections of one version at two targets count as one version. */
	@Test
	void u3_distinctVersionsAreCounted() {
		RejectedVersionHint h = SafetyContextVersionHints.pick(List.of(
			rejection("3.2.0", "Class C", T1, AnalysisScope.COMPONENT, UUID.randomUUID()),
			rejection("3.2.0", "Class C", T2, AnalysisScope.RELEASE, UUID.randomUUID()),
			rejection("3.0.0", T1)), PLAIN);
		assertEquals(new RejectedVersionHint("3.2.0", "Class C", 1), h);
	}

	/** u4: equal actedAt is broken by version string order; a rejection without actedAt only when all lack it. */
	@Test
	void u4_tiesAndMissingTimes() {
		assertEquals("3.10.0", SafetyContextVersionHints.pick(List.of(rejection("3.2.0", T1), rejection("3.10.0", T1)),
			PLAIN).version());
		assertEquals("3.2.0", SafetyContextVersionHints.pick(List.of(rejection("3.10.0", null), rejection("3.2.0", T1)),
			PLAIN).version());
		assertEquals("3.10.0", SafetyContextVersionHints.pick(List.of(rejection("3.2.0", null), rejection("3.10.0", null)),
			PLAIN).version());
	}

	/** u5: the count is the counter's answer over the sorted distinct strings, minus one; the counter is asked once. */
	@Test
	void u5_countFromTheCounter() {
		List<VersionRejection> three = List.of(rejection("3.2.0", T1), rejection("3.0", T2), rejection("3.0.0", T3));
		assertEquals(2, SafetyContextVersionHints.pick(three, PLAIN).otherVersionCount());
		List<List<String>> asked = new ArrayList<>();
		RejectedVersionHint h = SafetyContextVersionHints.pick(three, l -> {
			asked.add(l);
			return 2;
		});
		assertEquals(1, h.otherVersionCount());
		assertEquals(List.of(List.of("3.0", "3.0.0", "3.2.0")), asked);
	}

	/** SAFE-72 mutant M-27: the count is never negative, even from a counter that answers below the
	 * distinct count (the real counter never does, but the count is clamped on its own, not by the
	 * caller's contract). */
	@Test
	void u6_negativeCounterAnswerIsClampedToZero() {
		List<VersionRejection> two = List.of(rejection("3.2.0", T1), rejection("3.1.0", T2));
		assertEquals(0, SafetyContextVersionHints.pick(two, l -> 0).otherVersionCount());
	}
}
