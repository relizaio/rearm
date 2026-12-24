/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.LogSafe;
import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.ReleaseData;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.VulnAnalysisData;

/**
 * FDAW-227 T-23 (3.8 6b, round 4): {@link FindingAssessmentResolver#wouldHideUncontrolledRisk} over stored data, for
 * an {@code in_triage} statement: the ORG path and the source path, the gate, fail closed and the bound, and an
 * unrelated release.
 * FDAW-380: every release is built through {@link #quietRelease}, so no auto-integrate hop
 * is inside the spy while a case stubs or verifies it.
 */
class FindingAssessmentResolverUncontrolledShadowIntegrationTest extends AssessmentIntegrationTestBase {

	@MockitoSpyBean SharedReleaseService releaseSpy;

	private static final String LOCATION = Utils.minimizePurl(P1);

	/** The key's rows, as the import reads them. */
	private List<VulnAnalysisData> keyRows() {
		return vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(org.getUuid(), LOCATION, CVE_A,
				FindingType.VULNERABILITY);
	}

	/**
	 * FDAW-380: a component release, once its after-commit auto-integrate hop has returned. The hop calls
	 * {@code releaseSpy.getReleaseData} on its own thread (OssReleaseService.processQueuedRelease), and Mockito files a
	 * stub against whatever call last reached the spy, so no case stubs, clears or verifies the spy before this.
	 */
	private World quietRelease() throws Exception {
		World w = componentRelease(null);
		awaitAutoIntegrateQuiet();
		return w;
	}

	private boolean hides(AnalysisScope scope, UUID scopeUuid, AnalysisState state) {
		return findingAssessmentResolver.wouldHideUncontrolledRisk(org.getUuid(), LOCATION, CVE_A, scope, scopeUuid,
				state, keyRows());
	}

	/** EXPLOITABLE with NOT_ACCEPTABLE at the scope given (an ORG one seeded as legacy data, as T-8). */
	private VulnAnalysisData uncontrolled(AnalysisScope scope, UUID scopeUuid) throws Exception {
		return record(org, scope, scopeUuid, P1, CVE_A, AnalysisState.EXPLOITABLE, null, REACHABLE, null,
				DiscoveryMethod.SBOM_ANALYSIS, null, null, ResidualRiskAcceptability.NOT_ACCEPTABLE, RESIDUAL,
				"RMF-227");
	}

	private void verifyNoWalk() throws Exception {
		verify(releaseSpy, never()).listReleaseDataOfBranch(any(), anyInt(), anyBoolean());
		verify(releaseSpy, never()).listReleaseDatasOfComponent(any(), anyInt(), anyInt());
		verify(releaseSpy, never()).locateAllProductsOfRelease(any(), any(), any());
	}

	@Test
	void theOrgPath() throws Exception {
		uncontrolled(AnalysisScope.ORG, null);
		World r = quietRelease();
		seedFindings(r.release(), finding(P1, CVE_A));
		assertTrue(hides(AnalysisScope.RELEASE, r.release(), AnalysisState.IN_TRIAGE));
		assertTrue(hides(AnalysisScope.COMPONENT, r.component(), AnalysisState.IN_TRIAGE));
		// FDAW-250 round 1 (T-2), the tester's probe r3: an exploitable write at an empty narrower slot carries no
		// conclusion and would answer first
		assertTrue(hides(AnalysisScope.RELEASE, r.release(), AnalysisState.EXPLOITABLE));
	}

	/** FDAW-250 round 1 (T-2): the slot's record carries NOT_ACCEPTABLE, so the write keeps it; the gate stops it. */
	@Test
	void anExploitableWriteOverASlotThatKeepsNotAcceptableIsNotWalked() throws Exception {
		uncontrolled(AnalysisScope.ORG, null);
		World r = quietRelease();
		seedFindings(r.release(), finding(P1, CVE_A));
		VulnAnalysisData own = uncontrolled(AnalysisScope.RELEASE, r.release());
		vulnAnalysisService.updateAnalysisState(own.getUuid(), AnalysisState.IN_TRIAGE, null, null, null, null, WU);
		List<VulnAnalysisData> rows = keyRows();
		assertTrue(rows.stream().anyMatch(v -> AnalysisScope.RELEASE == v.getScope()
				&& AnalysisState.IN_TRIAGE == v.getAnalysisState()
				&& ResidualRiskAcceptability.NOT_ACCEPTABLE == v.getResidualRiskAcceptability()));
		clearInvocations(releaseSpy);
		assertFalse(findingAssessmentResolver.wouldHideUncontrolledRisk(org.getUuid(), LOCATION, CVE_A,
				AnalysisScope.RELEASE, r.release(), AnalysisState.EXPLOITABLE, rows));
		verify(releaseSpy, never()).getReleaseData(any(UUID.class));
		verifyNoWalk();
	}

	@Test
	void theSourcePath() throws Exception {
		World x = quietRelease();
		uncontrolled(AnalysisScope.RELEASE, x.release());
		World p = quietRelease();
		seedFindings(p.release(), finding(P1, CVE_A, source(x.release(), null)));
		assertTrue(hides(AnalysisScope.RELEASE, p.release(), AnalysisState.IN_TRIAGE));
		assertTrue(hides(AnalysisScope.COMPONENT, p.component(), AnalysisState.IN_TRIAGE));
	}

	@Test
	void withNoUncontrolledRecordNothingIsWalked() throws Exception {
		record(org, AnalysisScope.ORG, null, P1, CVE_A, AnalysisState.EXPLOITABLE, null, REACHABLE, null,
				DiscoveryMethod.SBOM_ANALYSIS, null, null, ResidualRiskAcceptability.ACCEPTABLE, RESIDUAL, null);
		World r = quietRelease();
		seedFindings(r.release(), finding(P1, CVE_A));
		clearInvocations(releaseSpy);
		assertFalse(hides(AnalysisScope.RELEASE, r.release(), AnalysisState.IN_TRIAGE));
		assertFalse(hides(AnalysisScope.COMPONENT, r.component(), AnalysisState.IN_TRIAGE));
		verifyNoWalk();
	}

	@Test
	void anOrgScopeStatementIsNotWalked() throws Exception {
		uncontrolled(AnalysisScope.ORG, null);
		World r = quietRelease();
		seedFindings(r.release(), finding(P1, CVE_A));
		clearInvocations(releaseSpy);
		assertFalse(hides(AnalysisScope.ORG, org.getUuid(), AnalysisState.IN_TRIAGE));
		verifyNoWalk();
	}

	@Test
	void aListThatFailsStagesTheStatement() throws Exception {
		uncontrolled(AnalysisScope.ORG, null);
		World r = quietRelease();
		seedFindings(r.release(), finding(P1, CVE_A));
		doThrow(new RuntimeException("the list failed")).when(releaseSpy).listReleaseDatasOfComponent(eq(r.component()),
				anyInt(), anyInt());
		assertTrue(hides(AnalysisScope.COMPONENT, r.component(), AnalysisState.IN_TRIAGE));
	}

	@Test
	void tooManyReleasesStagesWithoutAProductWalk() throws Exception {
		uncontrolled(AnalysisScope.ORG, null);
		World r = quietRelease();
		ReleaseData one = rd(r.release());
		List<ReleaseData> many = new ArrayList<>();
		for (int i = 0; i <= FindingAssessmentResolver.MAX_SHADOW_COVERED; i++) many.add(one);
		doReturn(many).when(releaseSpy).listReleaseDatasOfComponent(eq(r.component()), anyInt(), anyInt());
		clearInvocations(releaseSpy);
		assertTrue(hides(AnalysisScope.COMPONENT, r.component(), AnalysisState.IN_TRIAGE));
		verify(releaseSpy, never()).locateAllProductsOfRelease(any(), any(), any());
	}

	@Test
	void anUnrelatedReleaseIsNotHidden() throws Exception {
		uncontrolled(AnalysisScope.ORG, null);
		World r = quietRelease();
		seedFindings(r.release(), finding(P1, CVE_A));
		World u = quietRelease();
		seedFindings(u.release(), finding(P2, CVE_B));
		assertFalse(hides(AnalysisScope.RELEASE, u.release(), AnalysisState.IN_TRIAGE));
	}

	/**
	 * FDAW-250 round 2 (security F-2): the read-failure warning writes the key and the exception message only through
	 * {@code LogSafe.text}, the release as its uuid, and no throwable.
	 */
	@Test
	void theReadFailureWarningIsInert() throws Exception {
		String id = "CVE-2099-1\r\nFORGED \u202E" + "x".repeat(300);
		String msg = "read failed\r\nFORGED \u202E" + "y".repeat(300);
		record(org, AnalysisScope.ORG, null, P1, id, AnalysisState.EXPLOITABLE, null, REACHABLE, null,
				DiscoveryMethod.SBOM_ANALYSIS, null, null, ResidualRiskAcceptability.NOT_ACCEPTABLE, RESIDUAL, "RMF-227");
		World r = quietRelease();
		seedFindings(r.release(), finding(P1, id));
		List<VulnAnalysisData> rows = vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(org.getUuid(),
				LOCATION, id, FindingType.VULNERABILITY);
		assertEquals(1, rows.size());
		doThrow(new RuntimeException(msg)).when(releaseSpy).getReleaseData(r.release());
		try (FaultLogCapture capture = new FaultLogCapture(FindingAssessmentResolver.class)) {
			assertTrue(findingAssessmentResolver.wouldHideUncontrolledRisk(org.getUuid(), LOCATION, id,
					AnalysisScope.RELEASE, r.release(), AnalysisState.IN_TRIAGE, rows));
			List<LogEvent> hits = capture.hits("Uncontrolled risk check of");
			assertEquals(1, hits.size());
			String line = hits.get(0).getMessage().getFormattedMessage();
			assertTrue(line.contains(LogSafe.text(ReleaseService.computeAnalysisKey(LOCATION, id))), line);
			assertTrue(line.contains(LogSafe.text(msg)), line);
			assertTrue(line.contains(r.release().toString()), line);
			assertTrue(line.chars().allMatch(c -> c >= 0x20 && c <= 0x7E), line);
			assertFalse(line.contains(id));
			assertFalse(line.contains(msg));
			assertNull(hits.get(0).getThrown());
		}
	}
}
