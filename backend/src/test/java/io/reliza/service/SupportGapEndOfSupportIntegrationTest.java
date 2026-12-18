/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.JustifiedUnknownInput;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportBulkActKind;
import io.reliza.model.SupportBulkOutcome;
import io.reliza.model.SupportBulkResult;
import io.reliza.model.SupportData;
import io.reliza.model.SupportGapBasis;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.model.SupportGapGroup;
import io.reliza.model.SupportGapGroupKind;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;

/**
 * FDAW-22 row 3 (REQ-410, REQ-411): END_OF_SUPPORT follows the end-of-support sweep's skip test, by basis and
 * source, with withdrawn rows in their own bucket; the sweep over the missing group applies to each.
 */
class SupportGapEndOfSupportIntegrationTest extends SupportGapTestBase {

	@Test
	void theGroupsFollowTheSweepsSkipTestWithWithdrawnApart() throws Exception {
		UUID release = newRelease();
		String kDate = key("maven/org.acme");
		String kStated = key("maven/org.acme");
		String kBulk = key("npm");
		String kRule = key("gem");
		String kSingle = key("npm");
		String kBoth = key("maven/org.acme");
		String kWithdrawn = key("cargo");
		String kNone = key("pypi");
		Map<String, UUID> c = releaseOf(release, kDate, kStated, kBulk, kRule, kSingle, kBoth, kWithdrawn, kNone);

		row(c.get(kDate), kDate, dateOnly(SupportSource.MANUAL, SupportState.ATTESTED));
		row(c.get(kStated), kStated, dateOnly(SupportSource.SUPPLIER, SupportState.ATTESTED));
		UUID act = act(SupportBulkActKind.END_OF_SUPPORT_UNKNOWN, Map.of("form", "TYPE", "type", "npm"), random());
		row(c.get(kBulk), kBulk, unknownOnly(JustifiedUnknownReason.COMMUNITY_PROJECT, act, random()));
		SbomOverlayRule gems = supportRule("gems", typeMatcher("gem"), withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null));
		drainUntilApplied(gems);
		row(c.get(kSingle), kSingle, unknownOnly(JustifiedUnknownReason.SUPPLIER_PUBLISHES_NO_DATE, null, random()));
		SupportData both = dateOnly(SupportSource.MANUAL, SupportState.ATTESTED);
		SupportData unknown = unknownOnly(JustifiedUnknownReason.COMMUNITY_PROJECT, null, random());
		row(c.get(kBoth), kBoth, new SupportData(null, SupportState.ATTESTED, null, null, now(), null, null,
				both.milestones(), unknown.unknowns(), null));
		SbomOverlayRule crates = supportRule("crates", typeMatcher("cargo"),
				withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED, JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null));
		drainUntilApplied(crates);
		disable(crates);
		drainUntilApplied(crates);
		assertEquals(SupportState.WITHDRAWN, supportOf(c.get(kWithdrawn)).state());

		SupportGapFactSummary e = fact(gaps(release), SupportGapFact.END_OF_SUPPORT);
		assertEquals(8, e.total());
		assertEquals(6, e.filled());
		assertEquals(1, e.withdrawn());
		assertEquals(1, e.missing());
		assertEquals(e.total(), e.filled() + e.withdrawn() + e.missing());
		assertEquals(List.of(1), e.withdrawnGroups().stream().map(SupportGapGroup::count).toList());
		assertEquals(SupportGapBasis.UNKNOWN, e.withdrawnGroups().get(0).basis());

		SupportGapGroup dated = e.sources().get(0);
		assertEquals(List.of(SupportGapGroupKind.MANUAL, SupportGapBasis.DATE, 2),
				List.of(dated.kind(), dated.basis(), dated.count()), "a date and an unknown count as DATE");
		assertEquals(1, group(e, SupportGapGroupKind.STATED, SupportGapBasis.DATE, null).count());
		assertEquals(act, group(e, SupportGapGroupKind.BULK, SupportGapBasis.UNKNOWN,
				JustifiedUnknownReason.COMMUNITY_PROJECT).bulkAct().uuid());
		SupportGapGroup ruled = group(e, SupportGapGroupKind.RULE, SupportGapBasis.UNKNOWN,
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT);
		assertEquals(gems.getUuid(), ruled.rule().uuid());
		assertEquals(1, group(e, SupportGapGroupKind.MANUAL, SupportGapBasis.UNKNOWN,
				JustifiedUnknownReason.SUPPLIER_PUBLISHES_NO_DATE).count());
		assertEquals("pypi", only(e.missingByType(), SupportGapGroupKind.MISSING).type());
		assertEveryGroupRoundTrips(release, SupportGapFact.END_OF_SUPPORT, e);
		assertEquals(List.of(c.get(kWithdrawn)), walk(release, filter("fact", "END_OF_SUPPORT", "kind", "WITHDRAWN",
				"basis", "UNKNOWN")));

		// the end-of-support sweep: every missing component applies, every filled or withdrawn one does not
		List<UUID> missing = walk(release, filterOf(SupportGapFact.END_OF_SUPPORT, e.missingByType().get(0)));
		List<UUID> all = new ArrayList<>(c.values());
		SupportAttestationRequest unknownOnly = new SupportAttestationRequest(null, null, null, null, null, null, null,
				null, null, null, null, new JustifiedUnknownInput(JustifiedUnknownReason.COMMUNITY_PROJECT, null), false);
		List<SupportBulkResult> results = sbomComponentService.bulkSetSbomComponentSupportRun(org.getUuid(), all,
				unknownOnly, admin().getUuid(), null).results();
		for (SupportBulkResult r : results) {
			if (missing.contains(r.sbomComponentUuid())) {
				assertEquals(SupportBulkOutcome.APPLIED, r.outcome(), "missing: " + r);
			} else {
				assertNotEquals(SupportBulkOutcome.APPLIED, r.outcome(), "filled or withdrawn: " + r);
			}
		}
		assertEquals(Set.of(c.get(kNone)), Set.copyOf(missing));
	}

	static SupportGapGroup group(SupportGapFactSummary e, SupportGapGroupKind kind, SupportGapBasis basis,
			JustifiedUnknownReason reason) {
		List<SupportGapGroup> of = e.sources().stream()
				.filter(g -> kind == g.kind() && basis == g.basis() && reason == g.reason()).toList();
		assertEquals(1, of.size(), kind + " " + basis + " " + reason + " in " + e.sources());
		return of.get(0);
	}
}
