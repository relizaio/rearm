/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;

import jakarta.persistence.EntityManagerFactory;

/**
 * How many JDBC statements a block of code prepares (task TPF-69), counted on the block's own thread only (task
 * FDAW-442): statements other threads prepare meanwhile through the same session factory are not counted. The
 * reading is the smallest of a few runs of the same block, which drops one-off work of the block's own thread (a
 * first-run cache fill). Statistics are switched on for the measurement and back to what they were after.
 */
public final class StatementCounter {

	private StatementCounter() {}

	/** A block that may throw. */
	@FunctionalInterface
	public interface Block {
		void run() throws Exception;
	}

	/** The fewest statements {@code block} prepared on the calling thread over {@code runs} runs. */
	public static long fewest(EntityManagerFactory emf, int runs, Block block) throws Exception {
		Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
		if (!(stats instanceof ThreadStatementStatistics own)) {
			throw new IllegalStateException("StatementCounter needs " + ThreadStatementStatistics.class.getName()
					+ " as the session factory's statistics (META-INF/services/org.hibernate.stat.spi.StatisticsFactory "
					+ "on the test classpath), found " + stats.getClass().getName());
		}
		boolean was = stats.isStatisticsEnabled();
		stats.setStatisticsEnabled(true);
		try {
			long fewest = Long.MAX_VALUE;
			for (int i = 0; i < runs; i++) {
				stats.clear();
				own.arm();
				try {
					block.run();
					fewest = Math.min(fewest, own.preparedOnThisThread());
				} finally {
					own.disarm();
				}
			}
			return fewest;
		} finally {
			stats.setStatisticsEnabled(was);
		}
	}
}
