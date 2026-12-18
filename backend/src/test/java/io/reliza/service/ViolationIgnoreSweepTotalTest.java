/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.OrganizationData.IgnoreViolation;
import io.reliza.model.dto.ReleaseMetricsDto.ViolationType;

/**
 * The total of one sweep of an ignore list: the character reads of all its matches together. A sweep whose
 * reads reach the total runs no further match, ignores nothing, and gives back everything it held, whichever
 * pattern ignored it. A sweep without a total counts and never stops.
 */
class ViolationIgnoreSweepTotalTest {

	private static final String CHEAP = "pkg:oci/img00@.*";
	private static final String COSTLY_Z = ".*@.*.*z";
	/** Reads a good deal on every purl, the first alternative failing at its end, and then matches by the second. */
	private static final String COSTLY_THEN_MATCHING = ".*@.*.*z|pkg:oci/.*";
	private static final List<String> PATTERNS = List.of(CHEAP, COSTLY_Z, ".*@.*.*y", ".*@.*.*x");

	private final UUID org = UUID.randomUUID();

	/** Forty purls of the checked form and of one length; the hex holds no x, y or z. */
	private static List<String> purls() {
		List<String> out = new ArrayList<>();
		for (int i = 0; i < 40; i++) {
			out.add(String.format("pkg:oci/img%02d@sha256:%s", i, (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "")));
		}
		return out;
	}

	private static IgnoreViolation operational(List<String> patterns) {
		IgnoreViolation iv = new IgnoreViolation();
		iv.setOperationalViolationRegexIgnore(new ArrayList<>(patterns));
		return iv;
	}

	/** The reads of one costly pattern on one of the purls, measured by a sweep without a total. */
	private long readsOfOneCostlyMatch(String purl) {
		ViolationIgnoreSweep<String> probe = new ViolationIgnoreSweep<>(operational(List.of(COSTLY_Z)), org);
		assertFalse(probe.ignore(purl, ViolationType.OPERATIONAL, purl));
		assertFalse(probe.isRetired(ViolationType.OPERATIONAL, COSTLY_Z), "the measure must not come from a retired pattern");
		long r = probe.reads();
		assertTrue(r >= 1_000 && r < 200_000, "r within one match budget and costly: " + r);
		return r;
	}

	/** T-2322 (a): the control, without a total. */
	@Test
	void withoutATotalEveryMatchRuns() {
		List<String> purls = purls();
		readsOfOneCostlyMatch(purls.get(1));
		ViolationIgnoreSweep<String> sweep = new ViolationIgnoreSweep<>(operational(PATTERNS), org);
		List<String> ignored = new ArrayList<>();
		for (String purl : purls) {
			if (sweep.ignore(purl, ViolationType.OPERATIONAL, purl)) ignored.add(purl);
		}
		assertEquals(List.of(purls.get(0)), ignored);
		assertEquals(157, sweep.matchRuns(), "one for img00, four for each of the other 39");
		assertFalse(sweep.totalSpent());
		assertEquals(List.of(), sweep.releaseRetired());
	}

	/** T-2322 (b): a total of ten costly matches. */
	@Test
	void aSpentTotalStopsMatchingAndGivesEverythingBack() {
		List<String> purls = purls();
		long r = readsOfOneCostlyMatch(purls.get(1));
		ViolationIgnoreSweep<String> sweep = new ViolationIgnoreSweep<>(operational(PATTERNS), org, 10 * r);
		assertTrue(sweep.ignore(purls.get(0), ViolationType.OPERATIONAL, purls.get(0)), "the cheap pattern ignores img00");
		boolean spentSeen = false;
		int runsWhenSpent = -1;
		for (String purl : purls.subList(1, purls.size())) {
			boolean ignored = sweep.ignore(purl, ViolationType.OPERATIONAL, purl);
			assertFalse(ignored, purl);
			if (spentSeen) {
				assertEquals(runsWhenSpent, sweep.matchRuns(), "no match runs once the total is spent");
			} else if (sweep.totalSpent()) {
				spentSeen = true;
				runsWhenSpent = sweep.matchRuns();
			}
		}
		assertTrue(sweep.totalSpent());
		assertTrue(sweep.reads() >= 10 * r && sweep.reads() < 10 * r + 200_000, "reads " + sweep.reads() + " of total " + 10 * r);
		assertTrue(sweep.matchRuns() <= 15, "ten costly runs on at most five purls: " + sweep.matchRuns());
		assertFalse(sweep.ignore(purls.get(0), ViolationType.OPERATIONAL, "again"), "a spent sweep ignores nothing, cached or not");
		assertEquals(List.of(purls.get(0)), sweep.releaseRetired(), "what the cheap pattern held is given back");
		assertEquals(List.of(), sweep.releaseRetired(), "and only once");
	}

	/** T-2322 (c): a total of zero runs nothing and ignores nothing. */
	@Test
	void aTotalOfZeroRunsNothing() {
		ViolationIgnoreSweep<String> sweep = new ViolationIgnoreSweep<>(operational(PATTERNS), org, 0);
		for (String purl : purls()) {
			assertFalse(sweep.ignore(purl, ViolationType.OPERATIONAL, purl));
		}
		assertEquals(0, sweep.matchRuns());
		assertEquals(0, sweep.reads());
		assertTrue(sweep.totalSpent());
		assertEquals(List.of(), sweep.releaseRetired());
	}

	/** The total is compared to the reads to the character: a total the reads have reached is spent, one more is not. */
	@Test
	void aTotalEqualToTheReadsSoFarIsSpentAndOneMoreIsNot() {
		List<String> two = purls().subList(0, 2);
		List<String> patterns = List.of(COSTLY_THEN_MATCHING);
		ViolationIgnoreSweep<String> probe = new ViolationIgnoreSweep<>(operational(patterns), org);
		assertTrue(probe.ignore(two.get(0), ViolationType.OPERATIONAL, two.get(0)), "it ignores in the end");
		long r = probe.reads();
		assertTrue(r >= 1_000 && r < 200_000, "r within one match budget and costly: " + r);

		ViolationIgnoreSweep<String> atTotal = new ViolationIgnoreSweep<>(operational(patterns), org, r);
		assertTrue(atTotal.ignore(two.get(0), ViolationType.OPERATIONAL, two.get(0)));
		assertFalse(atTotal.totalSpent());
		assertFalse(atTotal.ignore(two.get(1), ViolationType.OPERATIONAL, two.get(1)), "the reads have reached the total");
		assertTrue(atTotal.totalSpent());
		assertEquals(r, atTotal.reads());
		assertEquals(1, atTotal.matchRuns());
		assertEquals(List.of(two.get(0)), atTotal.releaseRetired());

		ViolationIgnoreSweep<String> oneMore = new ViolationIgnoreSweep<>(operational(patterns), org, r + 1);
		assertTrue(oneMore.ignore(two.get(0), ViolationType.OPERATIONAL, two.get(0)));
		assertTrue(oneMore.ignore(two.get(1), ViolationType.OPERATIONAL, two.get(1)), "one read short of the total");
		assertFalse(oneMore.totalSpent());
		assertEquals(2, oneMore.matchRuns());
		assertEquals(List.of(), oneMore.releaseRetired());
	}

	/**
	 * A spent sweep ignores nothing, also where a later pattern of the list has a match in the cache (the cache is
	 * shared by the violation types): the first match that is not cached ends the check.
	 */
	@Test
	void aSpentSweepIgnoresNothingWhereALaterPatternHasACachedMatch() {
		String purl = purls().get(1);
		String matching = "pkg:oci/.*";
		IgnoreViolation iv = new IgnoreViolation();
		iv.setLicenseViolationRegexIgnore(new ArrayList<>(List.of(matching)));
		iv.setOperationalViolationRegexIgnore(new ArrayList<>(List.of(COSTLY_Z, matching)));
		ViolationIgnoreSweep<String> probe = new ViolationIgnoreSweep<>(iv, org);
		assertTrue(probe.ignore(purl, ViolationType.LICENSE, purl));
		long c = probe.reads();
		assertTrue(c > 0);

		ViolationIgnoreSweep<String> sweep = new ViolationIgnoreSweep<>(iv, org, c);
		assertTrue(sweep.ignore(purl, ViolationType.LICENSE, purl));
		assertFalse(sweep.totalSpent());
		assertFalse(sweep.ignore(purl, ViolationType.OPERATIONAL, purl), "spent before the costly pattern is run");
		assertTrue(sweep.totalSpent());
		assertEquals(1, sweep.matchRuns());
		assertEquals(List.of(purl), sweep.releaseRetired());
	}

	/** A total that is never reached changes nothing against the control; a result from the cache reads nothing. */
	@Test
	void aTotalNotReachedChangesNothing() {
		List<String> purls = purls();
		ViolationIgnoreSweep<String> sweep = new ViolationIgnoreSweep<>(operational(PATTERNS), org, Long.MAX_VALUE - 1);
		for (String purl : purls) sweep.ignore(purl, ViolationType.OPERATIONAL, purl);
		long reads = sweep.reads();
		int runs = sweep.matchRuns();
		assertEquals(157, runs);
		assertTrue(sweep.ignore(purls.get(0), ViolationType.OPERATIONAL, "second"), "the cached match still ignores");
		assertFalse(sweep.ignore(purls.get(1), ViolationType.OPERATIONAL, "second"));
		assertEquals(reads, sweep.reads(), "cached results read nothing");
		assertEquals(runs, sweep.matchRuns());
		assertFalse(sweep.totalSpent());
		assertEquals(List.of(), sweep.releaseRetired());
	}

	/** A spent sweep gives back what every pattern held, live or tripped, and the purls after it are reported. */
	@Test
	void aSpentTotalGivesBackWhatEveryPatternHeld() {
		// Each tripping purl costs a whole match budget on the first pattern before the second ignores it; the
		// third such purl spends the total before the second pattern runs on it.
		String sometimes = "pkg:oci/good@.*|(.*a){20}";
		IgnoreViolation iv = operational(List.of(sometimes, ".*"));
		ViolationIgnoreSweep<String> sweep = new ViolationIgnoreSweep<>(iv, org, 600_000);
		String good = "pkg:oci/good@sha256:1";
		assertTrue(sweep.ignore(good, ViolationType.OPERATIONAL, "good"));
		List<String> held = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			String tripping = "a".repeat(40 + i) + "!";
			if (sweep.ignore(tripping, ViolationType.OPERATIONAL, tripping)) held.add(tripping);
		}
		assertEquals(2, held.size(), "two tripping purls were ignored by the second pattern before the total was spent");
		assertTrue(sweep.totalSpent());
		assertFalse(sweep.isRetired(ViolationType.OPERATIONAL, sometimes), "three trips do not retire it: the total stopped it");
		List<String> released = sweep.releaseRetired();
		List<String> expected = new ArrayList<>(held);
		expected.add("good");
		assertEquals(expected.stream().sorted().toList(), released.stream().sorted().toList());
		assertEquals(List.of(), sweep.releaseRetired());
	}
}
