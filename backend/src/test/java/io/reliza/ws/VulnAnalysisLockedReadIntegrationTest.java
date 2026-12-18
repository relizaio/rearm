/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.IssuerClass;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;

/**
 * FDAW-211 round 2, T-1: a write to a finding analysis that waited for the row lock builds on the record as committed,
 * even when its transaction read the record before it took the lock. One transaction holds the lock (a conclusion
 * withdrawal or a person's update) while the other, which has already loaded the record, waits; the first commits,
 * and the second must append after it rather than save the history it read before over it.
 *
 * <p>Covers the paths that read before the lock: a person's accept of a staged import proposal (the FDAW-219 accept
 * path), the release import's apply (its match reads every record of the document first), and a withdrawal whose
 * transaction read the record first.
 */
class VulnAnalysisLockedReadIntegrationTest extends ReleaseVexImportTestBase {

	@Autowired private PlatformTransactionManager txm;
	@Autowired private JdbcTemplate jdbc;

	private ExecutorService ex;
	private TransactionTemplate tt;
	private World w;
	private UserData importer;
	private UserData admin;

	@BeforeEach
	void rig() throws Exception {
		ex = Executors.newFixedThreadPool(2);
		tt = new TransactionTemplate(txm);
		w = world();
		importer = user(w, PermissionScope.ORGANIZATION, w.orgUuid(), PermissionType.READ_WRITE,
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ,
				PermissionFunction.FINDING_ANALYSIS_WRITE);
		admin = user(w, PermissionScope.ORGANIZATION, w.orgUuid(), PermissionType.ADMIN);
	}

	@AfterEach
	void stop() {
		ex.shutdownNow();
	}

	@Test
	void anAcceptThatWaitedForAWithdrawalKeepsIt() throws Exception {
		String c = cve();
		VulnAnalysisData v = concluded(c);
		VexStatementProposalData p = pending(c);
		race(() -> withdraw(v, "Withdrawn under lock"), () -> {
			acceptByHand(importer, p.getUuid(), null);
			return null;
		});
		assertWithdrawalKeptUnderImport(read(v));
	}

	@Test
	void anAcceptThatWaitedForAPersonsUpdateKeepsIt() throws Exception {
		String c = cve();
		VulnAnalysisData v = concluded(c);
		VexStatementProposalData p = pending(c);
		race(() -> personUpdates(v), () -> {
			acceptByHand(importer, p.getUuid(), null);
			return null;
		});
		VulnAnalysisData fin = read(v);
		List<VulnAnalysisData.AnalysisHistory> h = fin.getAnalysisHistory();
		assertEquals(3, h.size(), history(fin));
		assertEquals("Person's update", h.get(1).getDetails(), history(fin));
		assertNotNull(h.get(2).getImportedFrom(), history(fin));
	}

	@Test
	void aReleaseImportApplyThatWaitedForAWithdrawalKeepsIt() throws Exception {
		String c = cve();
		seedFindings(w.release(), finding(w.purl(), c, VulnerabilitySeverity.HIGH));
		VulnAnalysisData v = concluded(c);
		String doc = cdxDoc(entry(c, exploitableAnalysis("Imported by apply"), "high", w.purl()));
		ReleaseVexImportPreview preview = preview(importer, w, doc, AnalysisScope.RELEASE);
		ReleaseVexImportResult r = race(() -> withdraw(v, "Withdrawn under lock"),
				() -> apply(importer, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", preview.documentDigest(),
						preview.rows()));
		assertEquals(1, r.applied());
		VulnAnalysisData fin = read(v);
		assertWithdrawalKeptUnderImport(fin);
		assertEquals("Imported by apply", newest(fin).getDetails(), history(fin));
	}

	@Test
	void aWithdrawalThatReadTheRecordFirstKeepsAPersonsUpdate() throws Exception {
		String c = cve();
		VulnAnalysisData v = concluded(c);
		race(() -> personUpdates(v), () -> tt.execute(s -> {
			vulnAnalysisService.getVulnAnalysis(v.getUuid()).orElseThrow();
			return withdraw(v, "Withdrawn after a read");
		}));
		VulnAnalysisData fin = read(v);
		List<VulnAnalysisData.AnalysisHistory> h = fin.getAnalysisHistory();
		assertEquals(3, h.size(), history(fin));
		assertEquals("Person's update", h.get(1).getDetails(), history(fin));
		assertNotNull(h.get(2).getConclusionWithdrawal(), history(fin));
		assertNull(fin.getResidualRiskAcceptability());
	}

	// ---- the race ------------------------------------------------------------------------------

	/**
	 * Runs {@code holder} in a transaction that keeps the row lock it took until {@code waiter} is waiting for it in
	 * the database, then commits it, and returns what {@code waiter} returned.
	 */
	private <T> T race(Callable<?> holder, Callable<T> waiter) throws Exception {
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		Future<?> held = ex.submit(() -> tt.executeWithoutResult(s -> {
			try {
				holder.call();
				locked.countDown();
				release.await(60, TimeUnit.SECONDS);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}));
		assertTrue(locked.await(60, TimeUnit.SECONDS), "the holder took the lock");
		Future<T> waiting = ex.submit(waiter);
		awaitALockWaiter(waiting);
		release.countDown();
		held.get(60, TimeUnit.SECONDS);
		return waiting.get(60, TimeUnit.SECONDS);
	}

	/** Until a statement on vuln_analysis waits for a lock in this database (the waiter reached the locked read). */
	private void awaitALockWaiter(Future<?> waiting) throws Exception {
		long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (System.nanoTime() < until) {
			Integer n = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
					+ " AND wait_event_type = 'Lock' AND query ILIKE '%vuln_analysis%'", Integer.class);
			if (n != null && n > 0) return;
			if (waiting.isDone()) {
				waiting.get();
				fail("the waiter finished without waiting for the row lock");
			}
			Thread.sleep(50);
		}
		fail("the waiter never waited for the row lock");
	}

	// ---- records -------------------------------------------------------------------------------

	private VulnAnalysisData concluded(String c) throws Exception {
		return createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c, d -> {
			d.setState(AnalysisState.EXPLOITABLE);
			d.setSeverity(VulnerabilitySeverity.HIGH);
			d.setDetails("Stored");
			d.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
			d.setResidualRiskRationale("Rationale");
			d.setRiskFileReference("RMF-1");
			d.setPatchDisposition(PatchDisposition.REGULAR_CYCLE);
		});
	}

	/** A PENDING proposal for {@code c}: THIRD_PARTY stages every statement. */
	private VexStatementProposalData pending(String c) throws Exception {
		VexStatementProposalData p = proposal(manualUpload(importer, w, vex(w.purl(), exploitable(c)),
				AnalysisScope.RELEASE, IssuerClass.THIRD_PARTY), c);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		return p;
	}

	private VulnAnalysisData withdraw(VulnAnalysisData v, String reason) {
		try {
			return vulnAnalysisService.clearConclusion(v.getUuid(), reason, admin, WhoUpdated.getWhoUpdated(admin));
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private VulnAnalysisData personUpdates(VulnAnalysisData v) throws Exception {
		return vulnAnalysisService.updateAnalysisState(v.getUuid(), AnalysisState.EXPLOITABLE, null,
				"Person's update", null, null, null, null, null, AssessmentFields.NONE, WU);
	}

	private VulnAnalysisData read(VulnAnalysisData v) {
		return vulnAnalysisService.getVulnAnalysisData(v.getUuid()).orElseThrow();
	}

	private static VulnAnalysisData.AnalysisHistory newest(VulnAnalysisData v) {
		return v.getAnalysisHistory().get(v.getAnalysisHistory().size() - 1);
	}

	/** Created, withdrawn, then imported: the withdrawal stays and the import does not bring the conclusion back. */
	private static void assertWithdrawalKeptUnderImport(VulnAnalysisData fin) {
		List<VulnAnalysisData.AnalysisHistory> h = fin.getAnalysisHistory();
		assertEquals(3, h.size(), history(fin));
		assertNotNull(h.get(1).getConclusionWithdrawal(), history(fin));
		assertNotNull(h.get(2).getImportedFrom(), history(fin));
		assertNull(fin.getResidualRiskAcceptability(), history(fin));
		assertNull(fin.getPatchDisposition(), history(fin));
	}

	private static String history(VulnAnalysisData v) {
		StringBuilder b = new StringBuilder("history:");
		for (VulnAnalysisData.AnalysisHistory e : v.getAnalysisHistory()) {
			b.append(" [").append(e.getState()).append(" '").append(e.getDetails()).append("' acc=")
					.append(e.getResidualRiskAcceptability())
					.append(e.getConclusionWithdrawal() != null ? " WITHDRAWAL" : "")
					.append(e.getImportedFrom() != null ? " IMPORTED" : "").append(']');
		}
		return b.append(" record acc=").append(v.getResidualRiskAcceptability()).append(" plan=")
				.append(v.getPatchDisposition()).toString();
	}
}
