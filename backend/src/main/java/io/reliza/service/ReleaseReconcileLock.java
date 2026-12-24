/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.common.AdvisoryLockKey;
import lombok.extern.slf4j.Slf4j;

/**
 * FDAW-448 3.3.2: keeps two SBOM reconcile passes of one release from overlapping, across threads and replicas: the
 * drain's tick and a draft build's inventory catch-up. Both passes delete and insert the release's index rows.
 *
 * <p>A Postgres session-level advisory lock in the two-key form, {@link AdvisoryLockKey#SBOM_RECONCILE_RELEASE} plus
 * {@code hashtext} of the release, on a dedicated autocommit connection held for the pass (a pass runs several short
 * transactions). Unlike {@link SyntheticOrgLock}, a database error is logged and answered as "not acquired", so
 * neither the drain nor a build fails on it.
 */
@Service
@Slf4j
public class ReleaseReconcileLock {

	static final Duration POLL_INTERVAL = Duration.ofMillis(250);

	@Autowired private DataSource dataSource;

	/**
	 * Takes the release's lock if it is free.
	 *
	 * @return the held lock, or null when another session holds it or the database could not be asked.
	 */
	public Lease tryAcquire(UUID release) {
		Connection conn = null;
		try {
			conn = dataSource.getConnection();
			conn.setAutoCommit(true);
			try (PreparedStatement stmt = conn.prepareStatement("SELECT pg_try_advisory_lock(?, hashtext(?))")) {
				stmt.setInt(1, AdvisoryLockKey.SBOM_RECONCILE_RELEASE.getQueryVal());
				stmt.setString(2, release.toString());
				try (ResultSet rs = stmt.executeQuery()) {
					if (rs.next() && rs.getBoolean(1)) {
						Lease lease = new Lease(conn, release);
						conn = null; // now owned by the lease
						return lease;
					}
					return null;
				}
			}
		} catch (SQLException e) {
			log.warn("Could not take the SBOM reconcile lock of release {}: {}", release, e.getMessage());
			return null;
		} finally {
			closeQuietly(conn);
		}
	}

	/**
	 * Takes the release's lock, polling every {@link #POLL_INTERVAL} until it is free or {@code maxWait} runs out.
	 *
	 * @return the held lock, or null at the deadline (or when the thread is interrupted).
	 */
	public Lease acquire(UUID release, Duration maxWait) {
		Instant deadline = Instant.now().plus(maxWait);
		while (true) {
			Lease lease = tryAcquire(release);
			if (lease != null) return lease;
			if (!Instant.now().isBefore(deadline)) return null;
			try {
				Thread.sleep(POLL_INTERVAL.toMillis());
			} catch (InterruptedException ie) {
				Thread.currentThread().interrupt();
				return null;
			}
		}
	}

	private static void closeQuietly(Connection conn) {
		if (conn == null) return;
		try {
			conn.close();
		} catch (SQLException e) {
			log.warn("Failed to close an SBOM reconcile lock connection: {}", e.getMessage());
		}
	}

	/** A held release lock. Closing it unlocks and returns the connection. */
	public static final class Lease implements AutoCloseable {
		private final Connection conn;
		private final UUID release;

		/** A null connection makes a lease that holds nothing, for tests. */
		Lease(Connection conn, UUID release) {
			this.conn = conn;
			this.release = release;
		}

		/** A lease that holds nothing, for unit tests of the lock's callers. */
		public static Lease none(UUID release) {
			return new Lease(null, release);
		}

		@Override
		public void close() {
			if (conn == null) return;
			try (PreparedStatement stmt = conn.prepareStatement("SELECT pg_advisory_unlock(?, hashtext(?))")) {
				stmt.setInt(1, AdvisoryLockKey.SBOM_RECONCILE_RELEASE.getQueryVal());
				stmt.setString(2, release.toString());
				try (ResultSet rs = stmt.executeQuery()) {
					if (rs.next() && !rs.getBoolean(1)) {
						log.error("The SBOM reconcile lock of release {} was no longer held at release", release);
					}
				}
			} catch (SQLException e) {
				// close() would hand the pooled session, lock included, to the next borrower: abort the physical
				// connection instead, so the pool evicts it and Postgres drops the lock with the session.
				log.error("Failed to release the SBOM reconcile lock of release {}, aborting its connection", release, e);
				try {
					conn.abort(Runnable::run);
				} catch (SQLException abortFailure) {
					log.error("Failed to abort the SBOM reconcile lock connection of release {}", release, abortFailure);
				}
			} finally {
				closeQuietly(conn);
			}
		}
	}
}
