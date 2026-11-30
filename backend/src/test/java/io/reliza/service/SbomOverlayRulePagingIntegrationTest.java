/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.AdvisoryLockKey;

/**
 * FDAW-20 3.5: the rule pass runs over the keys in pages of {@link SbomOverlayRuleService#RULE_PASS_PAGE}, and a
 * page takes the per-key lock of every one of its keys (step 1), not only the first.
 */
class SbomOverlayRulePagingIntegrationTest extends SbomOverlayRuleTestBase {

	@Autowired DataSource dataSource;

	/** {@code count} npm keys of one random stem, in the order the pass sorts them. */
	private static List<String> sortedKeys(int count) {
		String stem = "pkg:npm/p" + random().toString().substring(0, 8) + "-";
		List<String> keys = new ArrayList<>();
		for (int i = 0; i < count; i++) keys.add(stem + String.format("%04d", i) + "@1");
		return keys;
	}

	@Test
	void aPassOverMoreThanOnePageWritesTheRowOfEveryKeyOnBothSidesOfTheBoundary() {
		int count = SbomOverlayRuleService.RULE_PASS_PAGE + 1;
		List<String> keys = sortedKeys(count);
		components(org, null, keys, false);
		supplierRule("npm-paged", 0, typeMatcher("npm"), "RuleCo");
		assertEquals(count, ruleService.applyToKeys(org.getUuid(), keys), "one RULE row written per key");
		for (int i = 0; i < count; i++) {
			assertNotNull(ruleRowOf(keys.get(i)), "RULE row of key " + i + " of " + count);
		}
		assertEquals("RuleCo", ruleRowOf(keys.get(SbomOverlayRuleService.RULE_PASS_PAGE - 1)).getRecordData().supplier(),
				"the last key of the first page");
		assertEquals("RuleCo", ruleRowOf(keys.get(SbomOverlayRuleService.RULE_PASS_PAGE)).getRecordData().supplier(),
				"the first key of the second page");
	}

	/** Another session in an open transaction holding the per-key lock of {@code key}. */
	private Connection holdingKeyLock(String key) throws SQLException {
		Connection c = dataSource.getConnection();
		c.setAutoCommit(false);
		try (PreparedStatement s = c.prepareStatement("SELECT pg_advisory_xact_lock(?, hashtext(?))")) {
			s.setInt(1, AdvisoryLockKey.SBOM_COMPONENT_KEY_WRITE.getQueryVal());
			s.setString(2, org.getUuid() + "|" + key);
			s.execute();
		}
		return c;
	}

	/** FDAW-58 M-2/M-3: a three-key pass waits for the lock of its first, middle and last key alike. */
	@ParameterizedTest(name = "held key {0} of 3")
	@ValueSource(ints = {0, 1, 2})
	void aPageWaitsForTheLockOfEachOfItsKeys(int held) throws Exception {
		List<String> keys = sortedKeys(3);
		components(org, null, keys, false);
		supplierRule("npm-locked", 0, typeMatcher("npm"), "RuleCo");
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection other = holdingKeyLock(keys.get(held))) {
			Future<Integer> pass = pool.submit(() -> ruleService.applyToKeys(org.getUuid(), keys));
			Thread.sleep(500);
			assertFalse(pass.isDone(), "the page waits for the lock of key " + held);
			other.commit();
			assertEquals(3, pass.get(30, TimeUnit.SECONDS));
		} finally {
			pool.shutdownNow();
		}
		for (String key : keys) assertNotNull(ruleRowOf(key));
	}
}
