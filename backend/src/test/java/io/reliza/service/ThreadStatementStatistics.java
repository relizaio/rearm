/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.stat.internal.StatisticsImpl;
import org.hibernate.stat.spi.StatisticsFactory;
import org.hibernate.stat.spi.StatisticsImplementor;

/**
 * Hibernate's statistics, plus a count of the JDBC statements prepared on one armed thread (task FDAW-442), for
 * {@link StatementCounter}. Hibernate counts every prepared statement of a session factory in one counter, from any
 * thread (JdbcEventHandler.jdbcPrepareStatementStart), so work on another thread during a measured block (an
 * after-commit auto-integrate hop, a delayed release finalize, a draft build) was counted as the block's. Test
 * classpath only: Hibernate's StatisticsInitiator finds {@link Factory} through
 * {@code META-INF/services/org.hibernate.stat.spi.StatisticsFactory} when {@code hibernate.stats.factory} is not set.
 * Everything else is {@link StatisticsImpl}'s, unchanged.
 */
public class ThreadStatementStatistics extends StatisticsImpl {

	/** Set only on a thread {@link #arm} armed; every other thread finds null and is not counted. */
	private final ThreadLocal<long[]> armed = new ThreadLocal<>();

	public ThreadStatementStatistics(SessionFactoryImplementor sessionFactory) {
		super(sessionFactory);
	}

	/** Called on the preparing thread, and only while statistics are enabled. */
	@Override
	public void prepareStatement() {
		super.prepareStatement();
		long[] count = armed.get();
		if (null != count) count[0]++;
	}

	/** Counts the statements this thread prepares from now, from zero. */
	void arm() {
		armed.set(new long[1]);
	}

	/** The statements this thread prepared since {@link #arm}. */
	long preparedOnThisThread() {
		long[] count = armed.get();
		if (null == count) throw new IllegalStateException("this thread is not armed");
		return count[0];
	}

	void disarm() {
		armed.remove();
	}

	/** The service Hibernate loads (public, no-argument constructor). */
	public static final class Factory implements StatisticsFactory {
		@Override
		public StatisticsImplementor buildStatistics(SessionFactoryImplementor sessionFactory) {
			return new ThreadStatementStatistics(sessionFactory);
		}
	}
}
