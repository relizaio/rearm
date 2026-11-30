/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;

import jakarta.persistence.EntityManagerFactory;

/**
 * TPF-227 (TPF-217 section 3.11, row T-435): the drain of the shared {@code @Async} executor at
 * shutdown is useful only while the persistence beans its tasks need are still up. Spring destroys
 * singletons in the reverse order of their creation, so the executor must be created after the
 * EntityManagerFactory and the DataSource. Extends {@link TriageRequeueTestBase} for its context only
 * (the same context key, no new context).
 */
class DefaultAsyncExecutorDestructionOrderTest extends TriageRequeueTestBase {

	private static final String EXECUTOR = "defaultAsyncExecutor";

	@Autowired
	private ConfigurableApplicationContext context;

	@Test
	void t435executorIsCreatedAfterThePersistenceBeans() {
		List<String> created = Arrays.asList(context.getBeanFactory().getSingletonNames());
		int executorAt = created.indexOf(EXECUTOR);
		assertTrue(executorAt >= 0, "no singleton named " + EXECUTOR);

		String[] factories = context.getBeanNamesForType(EntityManagerFactory.class);
		String[] dataSources = context.getBeanNamesForType(DataSource.class);
		assertTrue(factories.length > 0, "no EntityManagerFactory bean");
		assertTrue(dataSources.length > 0, "no DataSource bean");
		for (String name : factories) {
			assertCreatedBefore(created, name, executorAt);
		}
		for (String name : dataSources) {
			assertCreatedBefore(created, name, executorAt);
		}
	}

	private static void assertCreatedBefore(List<String> created, String name, int executorAt) {
		int at = created.indexOf(name);
		assertTrue(at >= 0, name + " is not a created singleton");
		assertTrue(at < executorAt, name + " (at " + at + ") must be created before " + EXECUTOR
				+ " (at " + executorAt + ") so that it is destroyed after it");
	}

	/** The key in backend/application.yaml reaches the bean: a 20 s drain that waits for its tasks. */
	@Test
	void executorWaitsForItsTasksForTheConfiguredBound() {
		ThreadPoolTaskExecutor ex = context.getBean(EXECUTOR, ThreadPoolTaskExecutor.class);
		assertEquals(20_000L, ReflectionTestUtils.getField(ex, "awaitTerminationMillis"));
		assertEquals(Boolean.TRUE, ReflectionTestUtils.getField(ex, "waitForTasksToCompleteOnShutdown"));
		assertFalse(ex.getThreadPoolExecutor().isShutdown());
	}
}
