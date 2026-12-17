/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.repositories.ReleaseRepository.MetricsComputeCandidate;

/**
 * TPF-329: the row states and reads the claim tests share. Every state is written with SQL on the
 * test's own rows; the clock of every condition is the database's {@code now()}, and the tests move the
 * stored instant, never the clock.
 */
final class ReleaseMetricsClaimTestSupport {

	private ReleaseMetricsClaimTestSupport() {}

	/**
	 * The state a process that died during a compute leaves (architecture section 4): the two claim keys,
	 * the instant ten minutes ahead, and nothing else.
	 */
	static void writeDiedState(JdbcTemplate jdbc, UUID release, int unfinishedCount) {
		jdbc.update("UPDATE rearm.releases SET flow_control = coalesce(flow_control, '{}'::jsonb)"
				+ " || jsonb_build_object('metricsComputeClaimedUntil', (now() + interval '10 minutes')::text,"
				+ " 'metricsComputeUnfinishedCount', ?) WHERE uuid = ?", unfinishedCount, release);
	}

	/** Moves the stored claim instant into the past: the hold has passed. */
	static void lapseClaim(JdbcTemplate jdbc, UUID release) {
		jdbc.update("UPDATE rearm.releases SET flow_control = jsonb_set(flow_control, '{metricsComputeClaimedUntil}',"
				+ " to_jsonb((now() - interval '1 second')::text)) WHERE uuid = ?", release);
	}

	/** Sets the stored claim instant {@code seconds} ahead of now. */
	static void claimUntilIn(JdbcTemplate jdbc, UUID release, int seconds) {
		jdbc.update("UPDATE rearm.releases SET flow_control = jsonb_set(flow_control, '{metricsComputeClaimedUntil}',"
				+ " to_jsonb((now() + (? || ' seconds')::interval)::text)) WHERE uuid = ?", seconds, release);
	}

	/** The stored flow_control as text (null when SQL null). */
	static String flowControlText(JdbcTemplate jdbc, UUID release) {
		return jdbc.queryForObject("SELECT flow_control::text FROM rearm.releases WHERE uuid = ?", String.class, release);
	}

	static String claimedUntilText(JdbcTemplate jdbc, UUID release) {
		return jdbc.queryForObject("SELECT flow_control->>'metricsComputeClaimedUntil' FROM rearm.releases WHERE uuid = ?",
				String.class, release);
	}

	static Integer unfinishedCount(JdbcTemplate jdbc, UUID release) {
		return jdbc.queryForObject("SELECT (flow_control->>'metricsComputeUnfinishedCount')::int FROM rearm.releases"
				+ " WHERE uuid = ?", Integer.class, release);
	}

	static Integer failureCount(JdbcTemplate jdbc, UUID release) {
		return jdbc.queryForObject("SELECT (flow_control->>'metricsComputeFailureCount')::int FROM rearm.releases"
				+ " WHERE uuid = ?", Integer.class, release);
	}

	static boolean hasClaimKey(JdbcTemplate jdbc, UUID release) {
		return Boolean.TRUE.equals(jdbc.queryForObject("SELECT (flow_control->'metricsComputeClaimedUntil') IS NOT NULL"
				+ " OR (flow_control->'metricsComputeUnfinishedCount') IS NOT NULL FROM rearm.releases WHERE uuid = ?",
				Boolean.class, release));
	}

	/** Seconds from the database's now() to the stored instant of {@code key}, cast to timestamptz. */
	static double secondsAhead(JdbcTemplate jdbc, UUID release, String key) {
		return jdbc.queryForObject("SELECT extract(epoch from (flow_control->>?)::timestamptz - now())"
				+ " FROM rearm.releases WHERE uuid = ?", Double.class, key, release);
	}

	/**
	 * n pool releases of the org in one statement, oldest-created first: created_date and
	 * last_updated_date are now() minus the given intervals plus g seconds (g = 1..n); no lastScanned,
	 * so every row is in the pool (the fixture of ReleaseMetricsRecentFinderQueryTest).
	 */
	static List<UUID> seedEligibleReleases(JdbcTemplate jdbc, UUID orgUuid, int n, String createdAgo,
			String lastUpdatedAgo) {
		return jdbc.queryForList("WITH ins AS (INSERT INTO rearm.releases (uuid, revision, schema_version, metrics_revision,"
				+ " created_date, last_updated_date, record_data, metrics)"
				+ " SELECT gen_random_uuid(), 0, 0, 0, now() - ?::interval + (g || ' seconds')::interval,"
				+ " now() - ?::interval + (g || ' seconds')::interval,"
				+ " jsonb_build_object('org', ?::text, 'lifecycle', 'ASSEMBLED', 'artifacts', '[]'::jsonb,"
				+ " 'parentReleases', '[]'::jsonb), '{}'::jsonb FROM generate_series(1, ?) g RETURNING uuid, created_date)"
				+ " SELECT uuid FROM ins ORDER BY created_date",
				UUID.class, createdAgo, lastUpdatedAgo, orgUuid.toString(), n);
	}

	/**
	 * Sets last_updated_date of the given rows to two hours ago minus their 1-based position in seconds:
	 * older-touched than any leftover a suite run of under two hours leaves, distinct and in a known order
	 * (the first row the youngest of them, the last the oldest).
	 */
	static void touchedLongAgo(JdbcTemplate jdbc, List<UUID> uuids) {
		jdbc.update("UPDATE rearm.releases r SET last_updated_date = now() - interval '2 hours' - (t.ord || ' seconds')::interval"
				+ " FROM unnest(?::uuid[]) WITH ORDINALITY AS t(id, ord) WHERE r.uuid = t.id",
				(Object) uuids.toArray(new UUID[0]));
	}

	static List<UUID> uuids(List<MetricsComputeCandidate> candidates) {
		List<UUID> out = new ArrayList<>(candidates.size());
		for (MetricsComputeCandidate c : candidates) out.add(c.getUuid());
		return out;
	}
}
