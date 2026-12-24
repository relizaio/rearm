/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.opentest4j.AssertionFailedError;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * FDAW-380 4.1: the wait of {@link AutoIntegrateQuiescence} on pools shaped as {@code App.autoIntegrateExecutor}
 * (core 2, max 3, queue 2000), with no Spring context and no database.
 */
class AutoIntegrateQuiescenceTest {

	private final List<ThreadPoolTaskExecutor> pools = new ArrayList<>();

	@AfterEach
	void shutdown() {
		pools.forEach(ThreadPoolTaskExecutor::shutdown);
	}

	private ThreadPoolTaskExecutor pool(int core, int max, int queue) {
		ThreadPoolTaskExecutor p = new ThreadPoolTaskExecutor();
		p.setCorePoolSize(core);
		p.setMaxPoolSize(max);
		p.setQueueCapacity(queue);
		p.setThreadNamePrefix("fdaw380-");
		p.initialize();
		pools.add(p);
		return p;
	}

	private ThreadPoolTaskExecutor autoIntegrateShaped() {
		return pool(2, 3, 2000);
	}

	@Test
	void anIdlePoolReturnsAtOnce() {
		ThreadPoolTaskExecutor pool = autoIntegrateShaped();
		AutoIntegrateQuiescence.await(pool, Duration.ofSeconds(5), "idle");
		assertTrue(pool.getThreadPoolExecutor().getLargestPoolSize() <= 2);
	}

	@Test
	void itWaitsForARunningTaskAndAQueuedOne() throws Exception {
		ThreadPoolTaskExecutor pool = autoIntegrateShaped();
		CountDownLatch release = new CountDownLatch(1);
		AtomicBoolean firstDone = new AtomicBoolean();
		AtomicBoolean secondDone = new AtomicBoolean();
		AtomicBoolean thirdDone = new AtomicBoolean();
		pool.execute(() -> {
			awaitQuietly(release);
			firstDone.set(true);
		});
		pool.execute(() -> {
			awaitQuietly(release);
			secondDone.set(true);
		});
		pool.execute(() -> thirdDone.set(true));
		Thread releaser = new Thread(() -> {
			try {
				Thread.sleep(300);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			release.countDown();
		});
		releaser.start();
		try {
			AutoIntegrateQuiescence.await(pool, Duration.ofSeconds(10), "busy");
			assertTrue(firstDone.get(), "first running task done");
			assertTrue(secondDone.get(), "second running task done");
			assertTrue(thirdDone.get(), "queued task done");
		} finally {
			release.countDown();
			releaser.join();
		}
	}

	@Test
	void aTaskThatNeverEndsFailsNamingTheCaller() {
		ThreadPoolTaskExecutor pool = autoIntegrateShaped();
		CountDownLatch block = new CountDownLatch(1);
		try {
			pool.execute(() -> awaitQuietly(block));
			AssertionFailedError e = assertThrows(AssertionFailedError.class,
					() -> AutoIntegrateQuiescence.await(pool, Duration.ofMillis(300), "the probe"));
			assertTrue(e.getMessage().contains("the probe"), e.getMessage());
			assertTrue(e.getMessage().contains("autoIntegrateExecutor"), e.getMessage());
		} finally {
			block.countDown();
		}
	}

	@Test
	void aPoolThatGrewPastItsCoreFails() throws Exception {
		ThreadPoolTaskExecutor pool = pool(1, 2, 0);
		CountDownLatch block = new CountDownLatch(1);
		Future<?> one = pool.submit(() -> awaitQuietly(block));
		Future<?> two = pool.submit(() -> awaitQuietly(block));
		block.countDown();
		one.get(5, TimeUnit.SECONDS);
		two.get(5, TimeUnit.SECONDS);
		AssertionFailedError e = assertThrows(AssertionFailedError.class,
				() -> AutoIntegrateQuiescence.await(pool, Duration.ofSeconds(2), "grown"));
		assertTrue(e.getMessage().contains("threads at once"), e.getMessage());
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
