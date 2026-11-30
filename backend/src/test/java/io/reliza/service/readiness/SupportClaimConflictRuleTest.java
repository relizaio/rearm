/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.JustifiedUnknown;
import io.reliza.model.JustifiedUnknownField;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.SupportData;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.service.readiness.rules.SupportClaimConflictRule;

/** FDAW-161 3.5, architecture test 5: the support claim rule over the draft's support facts. */
class SupportClaimConflictRuleTest {

	static final String AT = "2026-11-28T00:00:00Z";

	static ReadinessSupportFact fact(String name, SupportData sd, UUID supportRow) {
		return new ReadinessSupportFact("pkg:npm/" + name + "@1.0.0", name, "1.0.0", UUID.randomUUID(), supportRow, sd);
	}

	/** A live (or withdrawn) attestation; {@code bulkLevel} / {@code bulkUnknown}: a bulk act wrote that half. */
	static SupportData support(LevelOfSupport level, JustifiedUnknownReason reason, SupportState state,
			boolean bulkLevel, boolean bulkUnknown) {
		Map<JustifiedUnknownField, JustifiedUnknown> unknowns = null == reason ? Map.of()
				: Map.of(JustifiedUnknownField.END_OF_SUPPORT, new JustifiedUnknown(reason, null,
						bulkUnknown ? UUID.randomUUID() : null, UUID.randomUUID(), AT));
		return new SupportData(level, state, null, SupportSource.MANUAL, AT, UUID.randomUUID(), null, Map.of(),
				unknowns, bulkLevel ? UUID.randomUUID() : null);
	}

	static ReadinessSupportFact facts(String name, SupportData sd) {
		return fact(name, sd, UUID.randomUUID());
	}

	static ReadinessSupportFact pair(String name, boolean bulkLevel, boolean bulkUnknown) {
		return facts(name, support(LevelOfSupport.ACTIVELY_MAINTAINED, JustifiedUnknownReason.COMMUNITY_PROJECT,
				SupportState.ATTESTED, bulkLevel, bulkUnknown));
	}

	static ReadinessRow evaluated(Collection<ReadinessSupportFact> facts) {
		return new SupportClaimConflictRule().evaluate(new ReadinessContext(null, null, null, null, 0,
				ReadinessFixtures.noFindings(null), facts));
	}

	@Test
	void noFactsPass() {
		assertEquals(new ReadinessRow("SUPPORT_CLAIM_CONFLICT", ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
				"Support claims agree: Pass", null, List.of(), false), evaluated(List.of()));
		// facts without a contradiction, and a component without an attestation
		assertEquals(ReadinessOutcome.PASS, evaluated(List.of(facts("a", support(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, SupportState.ATTESTED, false, false)),
				fact("b", null, null))).outcome());
	}

	@Test
	void oneSingleWriteContradiction() {
		assertEquals(new ReadinessRow("SUPPORT_CLAIM_CONFLICT", ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 1, null,
				"1 component says actively maintained with the end-of-support reason \"community project, no support"
						+ " commitment\"; check each project and correct the level or the reason",
				ReadinessVerbs.ASSESS_SUPPORT, List.of(new ReadinessItem("pkg:npm/left-pad@1.0.0", "left-pad 1.0.0", null)),
				false), evaluated(List.of(pair("left-pad", false, false))));
	}

	@Test
	void bulkHalvesAreNamed() {
		ReadinessRow r = evaluated(List.of(pair("b", true, false), pair("a", false, true)));
		assertEquals(2, r.count());
		assertEquals("2 components say actively maintained with the end-of-support reason \"community project, no"
				+ " support commitment\"; check each project and correct the level or the reason (2 entered in bulk)",
				r.text());
		assertEquals(List.of(new ReadinessItem("pkg:npm/a@1.0.0", "a 1.0.0", "entered in bulk"),
				new ReadinessItem("pkg:npm/b@1.0.0", "b 1.0.0", "entered in bulk")), r.items());
	}

	@Test
	void twoKeysOfOneSupportRowCountOnce() {
		SupportData sd = support(LevelOfSupport.ACTIVELY_MAINTAINED, JustifiedUnknownReason.COMMUNITY_PROJECT,
				SupportState.ATTESTED, false, false);
		UUID row = UUID.randomUUID();
		ReadinessRow r = evaluated(List.of(fact("a", sd, row), fact("a", sd, row)));
		assertEquals(1, r.count());
		assertEquals(1, r.items().size());
	}

	@Test
	void aWithdrawnRowIsNotCounted() {
		assertEquals(ReadinessOutcome.PASS, evaluated(List.of(facts("a", support(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.COMMUNITY_PROJECT, SupportState.WITHDRAWN, false, false)))).outcome());
	}

	@Test
	void moreThanAHundredRowsAreCut() {
		List<ReadinessSupportFact> facts = new ArrayList<>();
		for (int i = 0; i < 101; i++) facts.add(pair(String.format("c%03d", i), false, false));
		ReadinessRow r = evaluated(facts);
		assertEquals(101, r.count());
		assertEquals(100, r.items().size());
		assertTrue(r.itemsTruncated());
		assertEquals("pkg:npm/c000@1.0.0", r.items().get(0).key());
		assertFalse(r.text().contains("entered in bulk"));
	}
}
