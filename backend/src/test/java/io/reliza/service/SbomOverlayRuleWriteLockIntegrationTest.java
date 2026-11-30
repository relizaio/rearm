/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomOverlayRule;

/**
 * FDAW-58 departure 2: the rule verbs of one organization are serialised by the transaction lock on
 * {@code (52, hashtext(<org>|rules))}, and a verb re-reads the rule once it holds it. Another session holds the
 * lock in an open transaction and saves; the verb waits, then sees that save: a stale version is refused, a
 * taken name is refused with its text (not a unique violation).
 */
class SbomOverlayRuleWriteLockIntegrationTest extends SbomOverlayRuleTestBase {

	private static final String NO_REFUSAL = "no refusal";

	@Autowired DataSource dataSource;

	/** Another session in an open transaction holding the organization's rule-write lock. */
	private Connection holdingRuleLock() throws SQLException {
		Connection c = dataSource.getConnection();
		c.setAutoCommit(false);
		try (PreparedStatement s = c.prepareStatement("SELECT pg_advisory_xact_lock(?, hashtext(?))")) {
			s.setInt(1, AdvisoryLockKey.SBOM_COMPONENT_KEY_WRITE.getQueryVal());
			s.setString(2, org.getUuid() + "|rules");
			s.execute();
		}
		return c;
	}

	private static String refusalOf(Runnable verb) {
		try {
			verb.run();
			return NO_REFUSAL;
		} catch (IllegalArgumentException e) {
			return e.getMessage();
		}
	}

	@Test
	void anUpdateWaitsForTheLockAndIsStaleAfterTheSaveItWaitedFor() throws Exception {
		SbomOverlayRule r = supplierRule("raced-update", 0, typeMatcher("npm"), "Acme");
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection other = holdingRuleLock()) {
			try (PreparedStatement s = other.prepareStatement(
					"UPDATE rearm.sbom_overlay_rules SET version = 2, value_spec = '{\"supplier\":\"Saved\"}'::jsonb"
							+ " WHERE uuid = ?")) {
				s.setObject(1, r.getUuid());
				s.executeUpdate();
			}
			Future<String> update = pool.submit(() -> refusalOf(() -> ruleService.update(r.getUuid(), 1, "raced-update",
					OverlayRuleField.SUPPLIER, 0, typeMatcher("npm"), new OverlayRuleValue("Stale"), random())));
			Thread.sleep(300);
			assertFalse(update.isDone(), "the update waits for the organization's rule-write lock");
			other.commit();
			assertEquals(SbomOverlayRuleService.RULE_STALE, update.get(30, TimeUnit.SECONDS));
		} finally {
			pool.shutdownNow();
		}
		SbomOverlayRule stored = reloaded(r);
		assertEquals(2, stored.getVersion());
		assertEquals("Saved", stored.getValueSpec().supplier());
	}

	@Test
	void aCreateWaitsForTheLockAndThenRefusesTheNameTheOtherSessionTook() throws Exception {
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection other = holdingRuleLock()) {
			try (PreparedStatement s = other.prepareStatement(
					"INSERT INTO rearm.sbom_overlay_rules (org, name, field, status, matcher, value_spec)"
							+ " VALUES (?, 'raced-name', 'SUPPLIER', 'ACTIVE', '{\"form\":\"TYPE\",\"type\":\"npm\"}'::jsonb,"
							+ " '{\"supplier\":\"Other\"}'::jsonb)")) {
				s.setObject(1, org.getUuid());
				s.executeUpdate();
			}
			Future<String> create = pool.submit(() -> refusalOf(() -> supplierRule("raced-name", 0, typeMatcher("npm"),
					"Acme")));
			Thread.sleep(300);
			assertFalse(create.isDone(), "the create waits for the organization's rule-write lock");
			other.commit();
			assertEquals(SbomOverlayRuleService.DUPLICATE_NAME, create.get(30, TimeUnit.SECONDS));
		} finally {
			pool.shutdownNow();
		}
		assertEquals("Other", ruleRepository.findByOrgAndName(org.getUuid(), "raced-name").orElseThrow().getValueSpec()
				.supplier());
	}
}
