/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomOverlayRule;

/**
 * FDAW-20 row 8 (REQ-5): the drain applies a pending rule after commit and marks only the version it read;
 * a narrowed or disabled rule clears what it wrote; two passes at once end as one; the drain's own lock 54.
 */
class SbomOverlayRuleDrainIntegrationTest extends SbomOverlayRuleTestBase {

	@Autowired DataSource dataSource;

	/** Whether a session-level advisory lock on the key is held by anyone (SchedulerIsolationTest's probe). */
	private boolean advisoryLockHeld(AdvisoryLockKey alk) throws SQLException {
		String sql = """
				SELECT EXISTS (SELECT 1 FROM pg_locks
				               WHERE locktype = 'advisory' AND granted AND objsubid = 1
				                 AND database = (SELECT oid FROM pg_database WHERE datname = current_database())
				                 AND ((classid::bigint << 32) | objid::bigint) = ?)
				""";
		try (Connection conn = dataSource.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
			stmt.setLong(1, alk.getQueryVal());
			try (ResultSet rs = stmt.executeQuery()) {
				rs.next();
				return rs.getBoolean(1);
			}
		}
	}

	private static void lockSql(Connection conn, String fn) throws SQLException {
		try (PreparedStatement stmt = conn.prepareStatement("SELECT " + fn + "(?)")) {
			stmt.setLong(1, AdvisoryLockKey.OVERLAY_RULE_DRAIN.getQueryVal());
			stmt.execute();
		}
	}

	@Test
	void aCreatedRuleIsPendingUntilTheDrainAppliesIt() {
		String hit = key("npm");
		String miss = key("pypi");
		components(org, null, List.of(hit, miss), false);
		SbomOverlayRule r = supplierRule("drained", 0, typeMatcher("npm"), "RuleCo");
		assertEquals(0, reloaded(r).getAppliedVersion());
		assertNull(ruleRowOf(hit));
		drainUntilApplied(r);
		assertEquals(1, reloaded(r).getAppliedVersion());
		assertEquals("RuleCo", ruleRowOf(hit).getRecordData().supplier());
		assertNull(ruleRowOf(miss));
	}

	@Test
	void aNarrowedMatcherRemovesTheRowsItNoLongerMatchesAndKeepsTheOthers() {
		String kept = "pkg:npm/%40acme/kept@1";
		String dropped = "pkg:npm/other@1";
		components(org, null, List.of(kept, dropped), false);
		SbomOverlayRule r = supplierRule("narrowed", 0, typeMatcher("npm"), "RuleCo");
		drainUntilApplied(r);
		int keptRevision = ruleRowOf(kept).getRevision();
		assertNotNull(ruleRowOf(dropped));
		SbomOverlayRule s = reloaded(r);
		ruleService.update(s.getUuid(), s.getVersion(), s.getName(), OverlayRuleField.SUPPLIER, 0,
				namespaceMatcher("npm", "@acme"), new OverlayRuleValue("RuleCo"), random());
		drainUntilApplied(r);
		assertNull(ruleRowOf(dropped));
		assertTrue(lastAudit(dropped).isRemoved());
		assertNotNull(ruleRowOf(kept));
		assertEquals(keptRevision + 1, ruleRowOf(kept).getRevision(), "the ref names version 2 now");
		assertEquals(2, ruleRowOf(kept).getRecordData().rules().get(0).version());
	}

	@Test
	void aDisabledRuleRemovesItsRowsAndALowerRuleTakesTheKeysItMatches() {
		String both = key("npm");
		String onlyHigh = key("pypi");
		components(org, null, List.of(both, onlyHigh), false);
		SbomOverlayRule high = supplierRule("high", 5, typeMatcher("npm"), "High");
		SbomOverlayRule highPypi = supplierRule("high-pypi", 5, typeMatcher("pypi"), "High");
		SbomOverlayRule low = supplierRule("low", 0, typeMatcher("npm"), "Low");
		drainUntilApplied(high);
		drainUntilApplied(highPypi);
		drainUntilApplied(low);
		assertEquals("high", ruleRowOf(both).getRecordData().rules().get(0).name());
		for (SbomOverlayRule r : List.of(high, highPypi)) {
			SbomOverlayRule s = reloaded(r);
			ruleService.setStatus(s.getUuid(), s.getVersion(), OverlayRuleStatus.DISABLED, random());
			drainUntilApplied(r);
		}
		assertNull(ruleRowOf(onlyHigh));
		assertEquals("low", ruleRowOf(both).getRecordData().rules().get(0).name());
		assertEquals("Low", ruleRowOf(both).getRecordData().supplier());
	}

	@Test
	void aSaveDuringThePassLeavesTheRulePending() {
		String key = key("npm");
		components(org, null, List.of(key), false);
		SbomOverlayRule r = supplierRule("raced", 0, typeMatcher("npm"), "RuleCo");
		AtomicBoolean saved = new AtomicBoolean();
		for (int i = 0; i < MAX_DRAINS && !saved.get(); i++) {
			ruleService.drain(rule -> {
				if (!rule.getUuid().equals(r.getUuid()) || saved.getAndSet(true)) return;
				SbomOverlayRule s = reloaded(r);
				ruleService.update(s.getUuid(), s.getVersion(), s.getName(), OverlayRuleField.SUPPLIER, 0, s.getMatcher(),
						new OverlayRuleValue("RuleCo2"), random());
			});
		}
		assertTrue(saved.get());
		SbomOverlayRule stored = reloaded(r);
		assertEquals(2, stored.getVersion());
		assertEquals(1, stored.getAppliedVersion(), "the pass marked the version it read");
		assertEquals("RuleCo", ruleRowOf(key).getRecordData().supplier());
		drainUntilApplied(r);
		assertEquals("RuleCo2", ruleRowOf(key).getRecordData().supplier());
	}

	@Test
	void twoPassesAtOnceEndAsOnePassAndANoOp() throws Exception {
		List<String> keys = List.of(key("npm"), key("npm"), key("npm"));
		components(org, null, keys, false);
		supplierRule("together", 0, typeMatcher("npm"), "RuleCo");
		together(() -> ruleService.applyToKeys(org.getUuid(), keys), () -> ruleService.applyToKeys(org.getUuid(),
				keys.reversed()));
		for (String key : keys) {
			assertEquals(1, ruleRowOf(key).getRevision(), key);
			assertEquals(1, auditCount(key, OverlayProvenance.RULE), key);
		}
		assertEquals(0, ruleService.applyToKeys(org.getUuid(), keys));
	}

	@Test
	void markAppliedNeverMovesTheAppliedVersionBack() {
		SbomOverlayRule r = supplierRule("marked", 0, typeMatcher("npm"), "RuleCo");
		assertEquals(1, ruleRepository.markApplied(r.getUuid(), 2), "a newer pass marks its version");
		assertEquals(0, ruleRepository.markApplied(r.getUuid(), 1), "a slower pass of an older version");
		assertEquals(2, reloaded(r).getAppliedVersion());
	}

	@Test
	void theDrainPassesOnlyThePendingRulesOfAnOrganization() {
		components(org, null, List.of(key("npm")), false);
		SbomOverlayRule applied = supplierRule("applied", 0, typeMatcher("npm"), "RuleCo");
		drainUntilApplied(applied);
		SbomOverlayRule pending = supplierRule("pending", 0, typeMatcher("pypi"), "Other");
		Set<UUID> passed = ConcurrentHashMap.newKeySet();
		for (int i = 0; i < MAX_DRAINS && reloaded(pending).getAppliedVersion() < 1; i++) {
			ruleService.drain(rule -> passed.add(rule.getUuid()));
		}
		assertTrue(passed.contains(pending.getUuid()));
		assertFalse(passed.contains(applied.getUuid()), "an applied rule is not passed again");
	}

	@Test
	void aFailingRuleStaysPendingAndTheDrainGoesOnToTheNextRule() {
		String key = key("npm");
		components(org, null, List.of(key), false);
		SbomOverlayRule failing = supplierRule("failing", 0, typeMatcher("pypi"), "Failing");
		SbomOverlayRule next = supplierRule("next", 0, typeMatcher("npm"), "RuleCo");
		AtomicBoolean failed = new AtomicBoolean();
		for (int i = 0; i < MAX_DRAINS && reloaded(next).getAppliedVersion() < 1; i++) {
			ruleService.drain(rule -> {
				if (!rule.getUuid().equals(failing.getUuid())) return;
				failed.set(true);
				throw new CannotAcquireLockException("injected pass failure: deadlock detected");
			});
		}
		assertTrue(failed.get());
		assertEquals(0, reloaded(failing).getAppliedVersion(), "a failed rule is not marked applied");
		assertEquals(1, reloaded(next).getAppliedVersion(), "the failure did not stop the org's next rule");
		assertEquals("RuleCo", ruleRowOf(key).getRecordData().supplier());
		drainUntilApplied(failing);
		assertEquals(1, reloaded(failing).getAppliedVersion());
	}

	@Test
	void theDrainTakesLock54AndWaitsForIt() throws Exception {
		assertEquals(54, AdvisoryLockKey.OVERLAY_RULE_DRAIN.getQueryVal());
		String key = key("npm");
		components(org, null, List.of(key), false);
		SbomOverlayRule r = supplierRule("locked", 0, typeMatcher("npm"), "RuleCo");
		try (Connection other = dataSource.getConnection()) {
			other.setAutoCommit(true);
			lockSql(other, "pg_advisory_lock");
			try {
				schedulingService.drainOverlayRules();
				assertEquals(0, reloaded(r).getAppliedVersion());
				assertNull(ruleRowOf(key));
			} finally {
				lockSql(other, "pg_advisory_unlock");
			}
		}
		drainUntilApplied(r);
		assertNotNull(ruleRowOf(key));
		assertFalse(advisoryLockHeld(AdvisoryLockKey.OVERLAY_RULE_DRAIN));
	}
}
