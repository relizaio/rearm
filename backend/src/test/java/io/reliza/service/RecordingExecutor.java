/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * An executor for one test (TPF-217, design 4.1): runs each task inline, on one pool thread of its
 * own, or rejects it. On each submission it first evaluates the optional probe on the submitting
 * thread and records the answer (or what the probe threw), then counts the submission; a task that
 * ran is counted as completed. {@link #awaitIdle} is the only waiting the rows do.
 */
public final class RecordingExecutor implements Executor, AutoCloseable {

	private static final long IDLE_TIMEOUT_MILLIS = 30_000L;

	private enum Mode { INLINE, POOL, REJECT }

	private final Mode mode;
	private final Supplier<?> probe;
	private final ExecutorService pool;
	private final List<Object> answers = new ArrayList<>();
	private int submitted;
	private int completed;

	private RecordingExecutor(Mode mode, Supplier<?> probe) {
		this.mode = mode;
		this.probe = probe;
		this.pool = Mode.POOL == mode
				? Executors.newSingleThreadExecutor(r -> new Thread(r, "tpf217-recording-pool"))
				: null;
	}

	/** Runs every task on the submitting thread, before {@code execute} returns. */
	public static RecordingExecutor inline() {
		return new RecordingExecutor(Mode.INLINE, null);
	}

	public static RecordingExecutor inline(Supplier<?> probe) {
		return new RecordingExecutor(Mode.INLINE, probe);
	}

	/** Runs every task on one pool thread of its own. */
	public static RecordingExecutor pool() {
		return new RecordingExecutor(Mode.POOL, null);
	}

	/** Rejects every task with {@link RejectedExecutionException}; the submission is still counted. */
	public static RecordingExecutor rejecting() {
		return new RecordingExecutor(Mode.REJECT, null);
	}

	public static RecordingExecutor rejecting(Supplier<?> probe) {
		return new RecordingExecutor(Mode.REJECT, probe);
	}

	@Override
	public void execute(Runnable task) {
		if (null != probe) {
			Object answer;
			try {
				answer = probe.get();
			} catch (Throwable t) {
				answer = t;
			}
			synchronized (this) {
				answers.add(answer);
			}
		}
		synchronized (this) {
			submitted++;
		}
		switch (mode) {
			case INLINE -> run(task);
			case POOL -> pool.execute(() -> run(task));
			case REJECT -> throw new RejectedExecutionException("tpf217 rejecting executor");
		}
	}

	private void run(Runnable task) {
		try {
			task.run();
		} finally {
			synchronized (this) {
				completed++;
				notifyAll();
			}
		}
	}

	/** Blocks until every submitted task has completed; fails the test after 30 s. */
	public synchronized void awaitIdle() throws InterruptedException {
		long deadline = System.currentTimeMillis() + IDLE_TIMEOUT_MILLIS;
		while (completed < submitted) {
			long left = deadline - System.currentTimeMillis();
			if (left <= 0) {
				fail("the recording executor is not idle after 30 s: " + completed + " of " + submitted + " completed");
			}
			wait(left);
		}
	}

	public synchronized int submitted() {
		return submitted;
	}

	public synchronized int completed() {
		return completed;
	}

	/** The probe's answers, one per submission, in order. */
	public synchronized List<Object> answers() {
		return new ArrayList<>(answers);
	}

	@Override
	public void close() {
		if (null != pool) {
			pool.shutdownNow();
		}
	}
}
