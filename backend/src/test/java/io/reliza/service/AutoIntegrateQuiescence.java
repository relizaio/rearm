/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * FDAW-380: returns once the {@code autoIntegrateExecutor} has run every task handed to it before the call. A release
 * that reaches ASSEMBLED inside a transaction queues an after-commit hop there ({@code OssReleaseService
 * .autoIntegrateProducts}); the hop calls ReleaseService, OssReleaseService, SharedReleaseService, BranchService and
 * GetComponentService on its own thread. Mockito files a stub against whatever call last reached the mock, from any
 * thread, so a test that stubs, clears or verifies one of those spies after making such a release waits here first.
 *
 * <p>One sentinel per core thread, each waiting for all the others: they can all run at once only when every pool
 * thread has finished what it had and the FIFO queue holds nothing older. A poll of the active count and the queue
 * can read idle while a worker holds a task it has not locked yet; one sentinel proves nothing on a pool of two.
 */
public final class AutoIntegrateQuiescence {

	private AutoIntegrateQuiescence() {}

	public static void await(TaskExecutor executor, Duration max, String after) {
		ThreadPoolTaskExecutor tpe = (ThreadPoolTaskExecutor) executor;
		ThreadPoolExecutor pool = tpe.getThreadPoolExecutor();
		int threads = pool.getCorePoolSize();
		grewPastCore(pool, threads, after);
		CountDownLatch together = new CountDownLatch(threads);
		List<Future<Boolean>> sentinels = new ArrayList<>();
		for (int i = 0; i < threads; i++) {
			sentinels.add(tpe.submit(() -> {
				together.countDown();
				return together.await(max.toMillis(), TimeUnit.MILLISECONDS);
			}));
		}
		long deadline = System.nanoTime() + max.toNanos();
		try {
			for (Future<Boolean> s : sentinels) {
				if (!s.get(Math.max(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
					sentinels.forEach(o -> o.cancel(true));
					fail("autoIntegrateExecutor's threads never ran the wait together " + max.toMillis() + " ms after "
							+ after + ": active=" + pool.getActiveCount() + ", queued=" + pool.getQueue().size());
				}
			}
		} catch (TimeoutException e) {
			sentinels.forEach(s -> s.cancel(true));
			fail("autoIntegrateExecutor not idle " + max.toMillis() + " ms after " + after + ": active="
					+ pool.getActiveCount() + ", queued=" + pool.getQueue().size()
					+ "; an auto-integrate hop is still running or waiting");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			fail("interrupted while waiting for autoIntegrateExecutor after " + after, e);
		} catch (ExecutionException e) {
			fail("the wait's own task failed on autoIntegrateExecutor after " + after, e.getCause());
		}
		grewPastCore(pool, threads, after);
	}

	private static void grewPastCore(ThreadPoolExecutor pool, int threads, String after) {
		if (pool.getLargestPoolSize() > threads) {
			fail("autoIntegrateExecutor ran " + pool.getLargestPoolSize() + " threads at once (seen after " + after
					+ "), more than its " + threads + " core threads: the wait no longer proves the pool idle");
		}
	}
}
