/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.ws.App;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * FDAW-442: {@link StatementCounter} counts the statements of the block's own thread, not those another thread
 * prepares through the same session factory while the block runs.
 */
@SpringBootTest(classes = {App.class})
class StatementCounterThreadScopeTest {

	@Autowired EntityManagerFactory emf;

	/** One native SELECT through an entity manager of its own, on the calling thread. */
	void selectOne() {
		EntityManager em = emf.createEntityManager();
		try {
			em.createNativeQuery("SELECT 1").getSingleResult();
		} finally {
			em.close();
		}
	}

	@Test
	void theTestFactoryUsesTheThreadAwareStatistics() {
		assertInstanceOf(ThreadStatementStatistics.class, emf.unwrap(SessionFactory.class).getStatistics());
	}

	@Test
	void anotherThreadsStatementDuringTheBlockIsNotCounted() throws Exception {
		long counted = StatementCounter.fewest(emf, 3, () -> {
			selectOne();
			Thread other = new Thread(this::selectOne, "fdaw442-other");
			other.start();
			other.join();
		});
		assertEquals(1, counted, "the block's own SELECT counts, the other thread's does not");
	}

	@Test
	void theStatisticsSwitchIsRestored() throws Exception {
		Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
		boolean before = stats.isStatisticsEnabled();
		assertEquals(0, StatementCounter.fewest(emf, 3, () -> {}));
		assertEquals(before, stats.isStatisticsEnabled());
	}
}
