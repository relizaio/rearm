/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.VulnAnalysisData;

/**
 * FDAW-17 / FDAW-73 row 5 (REQ-333), the record each finding resolves to, through the real query:
 * sibling records (F-3), own-scope precedence, a product and its source release (F-4), no record, the
 * split, the cut-off and the order. Every pair is made in both creation orders.
 */
class FindingAssessmentResolverIntegrationTest extends AssessmentIntegrationTestBase {

	@FunctionalInterface
	interface Make {
		VulnAnalysisData make() throws Exception;
	}

	/** The two records made in the order given; returned as {first, second} whatever the order. */
	private static VulnAnalysisData[] made(boolean flip, Make first, Make second) throws Exception {
		if (!flip) {
			VulnAnalysisData a = first.make();
			return new VulnAnalysisData[] {a, second.make()};
		}
		VulnAnalysisData b = second.make();
		return new VulnAnalysisData[] {first.make(), b};
	}

	private ResolvedFinding only(UUID release) throws Exception {
		List<ResolvedFinding> lines = findingAssessmentResolver.resolve(rd(release), null);
		assertEquals(1, lines.size(), lines.toString());
		return lines.get(0);
	}

	private void assertResolves(UUID release, VulnAnalysisData record, AnalysisState state) throws Exception {
		ResolvedFinding l = only(release);
		assertEquals(null == record ? null : record.getUuid(), null == l.record() ? null : l.record().getUuid());
		assertEquals(state, l.effectiveState());
	}

	// ------------------------------------------------------------------ sibling records (F-3)

	@Test
	void aSiblingReleasesRecordAnswersOnlyForItsRelease() throws Exception {
		for (boolean flip : new boolean[] {false, true}) {
			org = testInitializer.obtainOrganization();
			World w = componentRelease(null);
			UUID r2 = releaseOn(w.component(), "main");
			seedFindings(w.release(), finding(P1, CVE_A));
			seedFindings(r2, finding(P1, CVE_A));
			VulnAnalysisData[] rs = made(flip,
					() -> record(AnalysisScope.RELEASE, r2, P1, CVE_A, AnalysisState.EXPLOITABLE),
					() -> record(AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.NOT_AFFECTED));
			assertResolves(w.release(), rs[1], AnalysisState.NOT_AFFECTED);
			assertResolves(r2, rs[0], AnalysisState.EXPLOITABLE);
		}
	}

	@Test
	void aSiblingBranchsRecordAnswersOnlyForItsBranch() throws Exception {
		for (boolean flip : new boolean[] {false, true}) {
			World w = componentRelease(null);
			UUID r3 = releaseOn(w.component(), "feature-" + UUID.randomUUID().toString().substring(0, 6));
			UUID b2 = rd(r3).getBranch();
			seedFindings(w.release(), finding(P1, CVE_A));
			seedFindings(r3, finding(P1, CVE_A));
			VulnAnalysisData[] rs = made(flip,
					() -> record(AnalysisScope.BRANCH, b2, P1, CVE_A, AnalysisState.EXPLOITABLE),
					() -> record(AnalysisScope.COMPONENT, w.component(), P1, CVE_A, AnalysisState.NOT_AFFECTED));
			assertResolves(w.release(), rs[1], AnalysisState.NOT_AFFECTED);
			assertResolves(r3, rs[0], AnalysisState.EXPLOITABLE);
		}
	}

	@Test
	void aSiblingsOnlyRecordLeavesTheReleaseWithoutOne() throws Exception {
		World w = componentRelease(null);
		UUID r2 = releaseOn(w.component(), "main");
		seedFindings(w.release(), finding(P1, CVE_A));
		seedFindings(r2, finding(P1, CVE_A));
		VulnAnalysisData r2Record = record(AnalysisScope.RELEASE, r2, P1, CVE_A, AnalysisState.EXPLOITABLE);
		ResolvedFinding l = only(w.release());
		assertNull(l.record());
		assertNull(l.entry());
		assertResolves(r2, r2Record, AnalysisState.EXPLOITABLE);
	}

	// ------------------------------------------------------------------ own-scope precedence

	@Test
	void theNarrowerOfTwoOwnScopesAnswers() throws Exception {
		for (boolean flip : new boolean[] {false, true}) {
			org = testInitializer.obtainOrganization();
			World w = componentRelease(null);
			UUID r = w.release();
			seedFindings(r, finding(P1, CVE_A), finding(P1, CVE_B), finding(P1, CVE_C), finding(P2, CVE_A));
			VulnAnalysisData[] orgRelease = made(flip,
					() -> record(AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.NOT_AFFECTED),
					() -> record(AnalysisScope.RELEASE, r, P1, CVE_A, AnalysisState.EXPLOITABLE));
			VulnAnalysisData[] branchComponent = made(flip,
					() -> record(AnalysisScope.BRANCH, w.branch(), P1, CVE_B, AnalysisState.EXPLOITABLE),
					() -> record(AnalysisScope.COMPONENT, w.component(), P1, CVE_B, AnalysisState.NOT_AFFECTED));
			VulnAnalysisData[] componentOrg = made(flip,
					() -> record(AnalysisScope.COMPONENT, w.component(), P1, CVE_C, AnalysisState.EXPLOITABLE),
					() -> record(AnalysisScope.ORG, null, P1, CVE_C, AnalysisState.NOT_AFFECTED));
			VulnAnalysisData[] releaseBranch = made(flip,
					() -> record(AnalysisScope.RELEASE, r, P2, CVE_A, AnalysisState.EXPLOITABLE),
					() -> record(AnalysisScope.BRANCH, w.branch(), P2, CVE_A, AnalysisState.NOT_AFFECTED));
			List<ResolvedFinding> lines = findingAssessmentResolver.resolve(rd(r), null);
			// line order: CVE-B/P1, CVE-C/P1, CVE-A/P2, CVE-A/P1 (ids as strings, then purls)
			assertEquals(List.of(branchComponent[0].getUuid(), componentOrg[0].getUuid(), releaseBranch[0].getUuid(),
					orgRelease[1].getUuid()), lines.stream().map(l -> l.record().getUuid()).toList(), "flip " + flip);
		}
	}

	// ------------------------------------------------------------------ a product and its source release (F-4)

	private record Product(UUID product, UUID child, World childWorld) {}

	private Product product() throws Exception {
		World c = componentRelease(null);
		UUID pr = product(List.of(c.release()));
		seedFindings(pr, finding(P1, CVE_A, source(c.release(), null)));
		return new Product(pr, c.release(), c);
	}

	@Test
	void aChildReleasesRecordAnswersBeforeTheOrgRecord() throws Exception {
		for (boolean flip : new boolean[] {false, true}) {
			org = testInitializer.obtainOrganization();
			Product p = product();
			VulnAnalysisData[] rs = made(flip,
					() -> record(AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.NOT_AFFECTED),
					() -> record(AnalysisScope.RELEASE, p.child(), P1, CVE_A, AnalysisState.EXPLOITABLE));
			assertResolves(p.product(), rs[1], AnalysisState.EXPLOITABLE);
		}
	}

	@Test
	void theProductsOwnRecordsAnswerBeforeTheChilds() throws Exception {
		for (boolean flip : new boolean[] {false, true}) {
			org = testInitializer.obtainOrganization();
			Product p = product();
			VulnAnalysisData[] rs = made(flip,
					() -> record(AnalysisScope.RELEASE, p.product(), P1, CVE_A, AnalysisState.NOT_AFFECTED),
					() -> record(AnalysisScope.RELEASE, p.child(), P1, CVE_A, AnalysisState.EXPLOITABLE));
			assertResolves(p.product(), rs[0], AnalysisState.NOT_AFFECTED);
			org = testInitializer.obtainOrganization();
			Product q = product();
			UUID productComponent = rd(q.product()).getComponent();
			VulnAnalysisData[] cs = made(flip,
					() -> record(AnalysisScope.COMPONENT, productComponent, P1, CVE_A, AnalysisState.NOT_AFFECTED),
					() -> record(AnalysisScope.RELEASE, q.child(), P1, CVE_A, AnalysisState.EXPLOITABLE));
			assertResolves(q.product(), cs[0], AnalysisState.NOT_AFFECTED);
		}
	}

	@Test
	void aProductWithOneRecordReadsIt() throws Exception {
		Product p = product();
		VulnAnalysisData orgRecord = record(AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.NOT_AFFECTED);
		assertResolves(p.product(), orgRecord, AnalysisState.NOT_AFFECTED);
		org = testInitializer.obtainOrganization();
		Product q = product();
		VulnAnalysisData child = record(AnalysisScope.RELEASE, q.child(), P1, CVE_A, AnalysisState.EXPLOITABLE);
		assertResolves(q.product(), child, AnalysisState.EXPLOITABLE);
	}

	// ------------------------------------------------------------------ no record, split, cut-off, order

	@Test
	void withoutARecordTheScannerStateIsTheState() throws Exception {
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A), finding(P1, CVE_B, source(UUID.randomUUID(), AnalysisState.NOT_AFFECTED)));
		List<ResolvedFinding> lines = findingAssessmentResolver.resolve(rd(w.release()), null);
		ResolvedFinding none = lines.get(1);
		assertEquals(CVE_A, none.finding().vulnId());
		assertNull(none.record());
		assertNull(none.entry());
		assertNull(none.effectiveState());
		ResolvedFinding scanner = lines.get(0);
		assertEquals(AnalysisState.NOT_AFFECTED, scanner.groupState());
		assertEquals(AnalysisState.NOT_AFFECTED, scanner.effectiveState());
		assertNull(scanner.record());
	}

	@Test
	void aSplitFindingGivesOneLinePerStateInStateOrder() throws Exception {
		World w = componentRelease(null);
		UUID s1 = UUID.randomUUID();
		UUID s2 = UUID.randomUUID();
		UUID s3 = UUID.randomUUID();
		seedFindings(w.release(), finding(P1, CVE_A, source(s1, AnalysisState.NOT_AFFECTED),
				source(s2, AnalysisState.EXPLOITABLE), source(s3, null)));
		List<ResolvedFinding> lines = findingAssessmentResolver.resolve(rd(w.release()), null);
		assertEquals(Arrays.asList(AnalysisState.EXPLOITABLE, AnalysisState.NOT_AFFECTED, null),
				lines.stream().map(ResolvedFinding::groupState).toList());
		assertEquals(List.of(s2), lines.get(0).sources().stream().map(s -> s.release()).toList());
		assertEquals(List.of(s1), lines.get(1).sources().stream().map(s -> s.release()).toList());
		assertEquals(List.of(s3), lines.get(2).sources().stream().map(s -> s.release()).toList());
	}

	@Test
	void theCutOffPicksTheEntryOfItsTime() throws Exception {
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A));
		ZonedDateTime beforeT1 = ZonedDateTime.now().minusSeconds(1);
		VulnAnalysisData r = record(AnalysisScope.RELEASE, w.release(), P1, CVE_A, AnalysisState.IN_TRIAGE);
		Thread.sleep(20);
		ZonedDateTime between = ZonedDateTime.now();
		Thread.sleep(20);
		vulnAnalysisService.updateAnalysisState(r.getUuid(), AnalysisState.EXPLOITABLE, null, null, null, null, WU);
		ResolvedFinding atBetween = findingAssessmentResolver.resolve(rd(w.release()), between).get(0);
		assertEquals(AnalysisState.IN_TRIAGE, atBetween.entry().getState());
		assertEquals(AnalysisState.IN_TRIAGE, atBetween.effectiveState());
		ResolvedFinding before = findingAssessmentResolver.resolve(rd(w.release()), beforeT1).get(0);
		assertNull(before.entry());
		assertEquals(before.groupState(), before.effectiveState());
		assertEquals(AnalysisState.EXPLOITABLE, findingAssessmentResolver.resolve(rd(w.release()), null).get(0).effectiveState());
	}

	@Test
	void linesAreOrderedByIdThenPurlNullFirst() throws Exception {
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_C), finding(P1, CVE_A), finding(P2, CVE_A), finding(null, CVE_A),
				finding(null, CVE_B));
		List<ResolvedFinding> lines = findingAssessmentResolver.resolve(rd(w.release()), null);
		assertEquals(List.of(CVE_B + " null", CVE_C + " " + P1, CVE_A + " null", CVE_A + " " + P2, CVE_A + " " + P1),
				lines.stream().map(l -> l.finding().vulnId() + " " + l.finding().purl()).toList());
		assertFalse(lines.get(0).identified());
		assertNull(lines.get(0).record());
		assertFalse(lines.get(2).identified());
		assertTrue(lines.get(1).identified());
	}

	@Test
	void aReleaseWithoutMetricsHasNoLines() throws Exception {
		World w = componentRelease(null);
		assertTrue(findingAssessmentResolver.resolve(rd(w.release()), null).isEmpty());
	}
}
