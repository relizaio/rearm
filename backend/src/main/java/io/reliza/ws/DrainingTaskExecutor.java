/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.time.Duration;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.concurrent.ExecutorConfigurationSupport;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * The shared {@code @Async} executor ({@link App#defaultAsyncExecutor}): a {@link ThreadPoolTaskExecutor}
 * that drains its running and queued tasks in a lifecycle phase of its own when the context stops
 * (TPF-227, design section 3.11).
 *
 * <p>Why the wait is in {@link #stop(Runnable)}. With {@code waitForTasksToCompleteOnShutdown} Spring's
 * own lifecycle stop returns at once and the tasks are awaited only at the destruction of the bean. By
 * then the lifecycle has stopped everything in the lower phases, among them the global Reactor Netty
 * resources of the {@code ReactorResourceFactory} (phase 0), so a task inside a WebClient request lost
 * its connection. Here the lifecycle processor's thread blocks in this executor's phase, below the
 * scheduler and the other executors and above phase 0, until the pool has no running and no queued
 * task, or the bound is reached: everything the tasks use is still up during the wait. The processor
 * calls the members of a phase in its own thread before its timed wait starts, so the phase timeout
 * does not cut this wait; the bound does.
 *
 * <p>The pool is not shut down by the drain: a task handed over during it (by a scheduled task that
 * just ended, or by a task of this pool) is accepted and waited for too. Idle means no active thread
 * and an empty queue on two looks in a row with the same completed-task count: for an instant a worker
 * has taken a task from the queue and is not yet counted as active, and an unchanged count between the
 * two looks shows that nothing was taken and finished unseen.
 *
 * <p>One budget: after the drain the wait at destruction gets only what is left of the bound, so the
 * two waits together never exceed it. At the bound one WARN line with the counts and the shutdown goes
 * on. {@link #start()} puts the full bound back for a context that is paused and started again.
 */
class DrainingTaskExecutor extends ThreadPoolTaskExecutor {

	private static final long serialVersionUID = 1L;

	/** Below the default phase of the scheduler and the other executors, above the Reactor resources (0). */
	static final int DRAIN_PHASE = ExecutorConfigurationSupport.DEFAULT_PHASE - 1024;

	private static final long LOOK_MILLIS = 50L;

	private static final Logger log = LoggerFactory.getLogger(DrainingTaskExecutor.class);

	private final long boundMillis;

	DrainingTaskExecutor(Duration bound) {
		this.boundMillis = bound.toMillis();
		setPhase(DRAIN_PHASE);
		setWaitForTasksToCompleteOnShutdown(true);
		setAwaitTerminationMillis(this.boundMillis);
	}

	@Override
	public void start() {
		setAwaitTerminationMillis(this.boundMillis);
		super.start();
	}

	@Override
	public void stop(Runnable callback) {
		try {
			drain();
		} finally {
			super.stop(callback);
		}
	}

	private void drain() {
		ThreadPoolExecutor pool = getThreadPoolExecutor();
		if (pool.getPoolSize() == 0 && pool.getQueue().isEmpty()) {
			return;
		}
		long started = System.nanoTime();
		long deadline = started + TimeUnit.MILLISECONDS.toNanos(this.boundMillis);
		long idleAtCompleted = -1L;
		try {
			while (true) {
				long completed = pool.getCompletedTaskCount();
				boolean idle = pool.getActiveCount() == 0 && pool.getQueue().isEmpty();
				if (idle && completed == idleAtCompleted) {
					break;
				}
				idleAtCompleted = idle ? completed : -1L;
				long left = deadline - System.nanoTime();
				if (left <= 0) {
					log.warn("defaultAsyncExecutor: shutdown drain reached its bound of {} ms with {} task(s) running and {} queued",
							this.boundMillis, pool.getActiveCount(), pool.getQueue().size());
					break;
				}
				Thread.sleep(Math.min(LOOK_MILLIS, Math.max(1L, TimeUnit.NANOSECONDS.toMillis(left))));
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		long used = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
		setAwaitTerminationMillis(Math.max(0L, this.boundMillis - used));
	}
}
