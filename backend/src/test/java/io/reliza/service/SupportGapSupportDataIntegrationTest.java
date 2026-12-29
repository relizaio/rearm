/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.SupportGapBasis;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationFilter;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportData;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.model.SupportGapGroup;
import io.reliza.model.SupportGapGroupKind;
import io.reliza.model.SupportGapNamespaceForm;
import io.reliza.model.SupportGapRuleState;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.service.SbomComponentService.SupportCoverage;

/**
 * FDAW-22 rows 1 and 2 (REQ-410, REQ-411, REQ-413): the SUPPORT_DATA fact against the gauge and the UNATTESTED
 * page, each source attributed once, and every group's page walking exactly its members, with the F-6 cells of
 * the member rule.
 */
class SupportGapSupportDataIntegrationTest extends SupportGapTestBase {

	record Fixture(UUID release, UUID ruled, UUID bulk, UUID manual, UUID dateOnly, UUID supplierSourced,
			UUID withdrawn, UUID none, UUID dev, UUID scoped, SbomOverlayRule rule, UUID act) {}

	Fixture fixture() throws Exception {
		UUID release = newRelease();
		String kRule = key("gem");
		String kBulk = "pkg:maven/org.acme/bulk@1";
		String kManual = "pkg:maven/org.acme/manual@1";
		String kDate = "pkg:maven/org.acme/date@1";
		String kSupplier = "pkg:npm/%40scope/supplied@1";
		String kWithdrawn = "pkg:npm/withdrawn@1";
		String kNone = "vendored:no-purl-" + random();
		String kDev = "pkg:npm/devtool@1";
		String kScoped = "pkg:npm/%40scope/other@1";
		Map<String, UUID> c = releaseOf(release, kRule, kBulk, kManual, kDate, kSupplier, kWithdrawn, kNone, kDev,
				kScoped);
		components(org, release, List.of("pkg:npm/root-of-release@1"), true);

		SbomOverlayRule rule = supportRule("gems", typeMatcher("gem"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(rule);
		UUID act = sbomComponentService.bulkSetSbomComponentSupportRun(org.getUuid(), List.of(c.get(kBulk)),
				new SupportAttestationRequest(LevelOfSupport.ACTIVELY_MAINTAINED, null, null, "bulk basis", null, null,
						null, null, null, null, null), admin().getUuid(), null).bulkAct();
		sbomComponentService.setSbomComponentSupport(c.get(kManual), new SupportAttestationRequest(
				LevelOfSupport.ACTIVELY_MAINTAINED, null, null, "one by one", null, null, null, null, null, null, null),
				random());
		row(c.get(kDate), kDate, dateOnly(SupportSource.MANUAL, SupportState.ATTESTED));
		row(c.get(kSupplier), kSupplier, new SupportData(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED,
				null, SupportSource.SUPPLIER, now(), null, null, Map.of()));
		SupportData withdrawn = manualLevel(null);
		row(c.get(kWithdrawn), kWithdrawn, new SupportData(withdrawn.levelOfSupport(), SupportState.WITHDRAWN, null,
				SupportSource.MANUAL, now(), random(), null, Map.of()));
		overlayService.setComponentOverlay(c.get(kDev), new SbomComponentOverlayPatch(null, null, null, null, "DEV"),
				"dev tool", random());
		return new Fixture(release, c.get(kRule), c.get(kBulk), c.get(kManual), c.get(kDate), c.get(kSupplier),
				c.get(kWithdrawn), c.get(kNone), c.get(kDev), c.get(kScoped), rule, act);
	}

	/** Row 1: the sources, the missing count, and the three numbers already on the screen. */
	@Test
	void everyCountEqualsTheGaugeAndTheUnattestedPage() throws Exception {
		Fixture f = fixture();
		SupportGapFactSummary s = fact(gaps(f.release()), SupportGapFact.SUPPORT_DATA);

		assertEquals(9, s.total(), "the root is not counted");
		assertEquals(4, s.filled());
		SupportGapGroup rule = only(s.sources(), SupportGapGroupKind.RULE);
		assertEquals(1, rule.count());
		assertEquals(f.rule().getUuid(), rule.rule().uuid());
		assertEquals(1, rule.rule().version());
		assertEquals("gems", rule.rule().name());
		assertEquals(SupportGapRuleState.CURRENT, rule.rule().state());
		assertEquals(1, rule.rule().currentVersion());
		SupportGapGroup bulk = only(s.sources(), SupportGapGroupKind.BULK);
		assertEquals(1, bulk.count());
		assertEquals(f.act(), bulk.bulkAct().uuid());
		assertEquals("EXPLICIT", bulk.bulkAct().form());
		assertNull(bulk.bulkAct().type());
		assertEquals(2, only(s.sources(), SupportGapGroupKind.MANUAL).count(), "a single write and a person's date");
		assertEquals(5, s.missing());
		assertEquals(1, s.missingDev());
		assertEquals(0, s.withdrawn());

		SupportCoverage gauge = sbomComponentService.getSupportCoverage(org.getUuid(), f.release());
		assertEquals(gauge.attested(), s.filled());
		assertEquals(gauge.total(), s.total());
		assertEquals(pageTotal(f.release(), SupportAttestationFilter.UNATTESTED, null), s.missing());

		assertEquals(List.of(3, 1), s.missingByType().stream().map(SupportGapGroup::count).toList(),
				"npm 3, then the keys that are not purls");
		assertEquals("npm", s.missingByType().get(0).type());
		assertNull(s.missingByType().get(1).type());
		assertEquals(Arrays.asList("%40scope", null), s.missingByNamespace().stream().map(SupportGapGroup::namespaceKey)
				.toList(), "count descending: @scope 2, npm without a namespace 1");
		assertEquals("@scope", s.missingByNamespace().get(0).namespace());
		assertEquals(SupportGapNamespaceForm.NO_NAMESPACE, s.missingByNamespace().get(1).namespaceForm());
	}

	/** Row 2: every group's page walks exactly its members; the F-6 cells of the member rule. */
	@Test
	void everyGroupPagesExactlyItsMembers() throws Exception {
		Fixture f = fixture();
		SupportGapFactSummary s = fact(gaps(f.release()), SupportGapFact.SUPPORT_DATA);
		assertEveryGroupRoundTrips(f.release(), SupportGapFact.SUPPORT_DATA, s);

		UUID r = f.release();
		assertEquals(List.of(f.ruled()), walk(r, filterOf(SupportGapFact.SUPPORT_DATA,
				only(s.sources(), SupportGapGroupKind.RULE))));
		assertEquals(List.of(f.bulk()), walk(r, filterOf(SupportGapFact.SUPPORT_DATA,
				only(s.sources(), SupportGapGroupKind.BULK))));
		assertEquals(Set.of(f.manual(), f.dateOnly()), Set.copyOf(walk(r, filterOf(SupportGapFact.SUPPORT_DATA,
				only(s.sources(), SupportGapGroupKind.MANUAL)))));

		// ANDed with UNATTESTED, a missing group is the same set
		for (SupportGapGroup g : everyGroup(s)) {
			if (SupportGapGroupKind.MISSING != g.kind()) continue;
			assertEquals(walk(r, filterOf(SupportGapFact.SUPPORT_DATA, g)),
					walk(r, SupportAttestationFilter.UNATTESTED, null, filterOf(SupportGapFact.SUPPORT_DATA, g)));
		}

		// F-6: TYPE npm takes the namespaced and the no-namespace rows, never the dev one
		assertEquals(Set.of(f.supplierSourced(), f.scoped(), f.withdrawn()), Set.copyOf(walk(r, filter(
				"fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE", "type", "npm"))));
		// TYPE with the type absent is the non-purl group, not every type
		assertEquals(List.of(f.none()), walk(r, filter("fact", "SUPPORT_DATA", "kind", "MISSING",
				"namespaceForm", "TYPE")));
		assertEquals(List.of(f.withdrawn()), walk(r, filter("fact", "SUPPORT_DATA", "kind", "MISSING",
				"namespaceForm", "NO_NAMESPACE", "type", "npm")));
		assertEquals(Set.of(f.supplierSourced(), f.scoped()), Set.copyOf(walk(r, filter("fact", "SUPPORT_DATA",
				"kind", "MISSING", "namespaceForm", "NAMESPACE", "type", "npm", "namespaceKey", "%40scope"))));
		assertEquals(List.of(f.dev()), walk(r, filter("fact", "SUPPORT_DATA", "kind", "MISSING_DEV")));
		assertEquals(List.of(), walk(r, filter("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm",
				"NAMESPACE", "type", "npm", "namespaceKey", "@scope")), "the stored spelling only");
	}

	/** Row 2: END_OF_SUPPORT RULE by basis and reason, and a well-formed impossible combination. */
	@Test
	void anEndOfSupportRuleGroupAndAnImpossibleCombination() throws Exception {
		UUID release = newRelease();
		String k = key("gem");
		UUID c = releaseOf(release, k).get(k);
		SbomOverlayRule rule = supportRule("gems eos", typeMatcher("gem"), withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, "none committed"));
		drainUntilApplied(rule);
		SupportGapFactSummary e = fact(gaps(release), SupportGapFact.END_OF_SUPPORT);
		SupportGapGroup g = only(e.sources(), SupportGapGroupKind.RULE);
		assertEquals(SupportGapBasis.UNKNOWN, g.basis());
		assertEquals(JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, g.reason());
		assertEquals(List.of(c), walk(release, filter("fact", "END_OF_SUPPORT", "kind", "RULE",
				"rule", rule.getUuid().toString(), "ruleVersion", 1, "basis", "UNKNOWN", "reason", "NO_COMMITTED_END_OF_SUPPORT")));
		assertEquals(List.of(), walk(release, filter("fact", "END_OF_SUPPORT", "kind", "STATED",
				"basis", "UNKNOWN", "reason", "COMMUNITY_PROJECT")), "STATED with an unknown matches nothing");
		assertEquals(List.of(), walk(release, filter("fact", "END_OF_SUPPORT", "kind", "RULE",
				"rule", rule.getUuid().toString(), "ruleVersion", 1, "basis", "DATE")), "a rule writes no date");
	}
}
