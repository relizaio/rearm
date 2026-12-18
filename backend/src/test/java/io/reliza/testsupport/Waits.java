/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.testsupport;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Waits for the condition a concurrency test is about, instead of sleeping a fixed time and then
 * checking that a thread is still running.
 *
 * <p>A fixed sleep proves less than it seems and costs every run its full length: a step that is
 * merely slow passes it as "blocked", and a step that is blocked still costs the whole sleep. These
 * helpers poll for the state that defines "it waits" -- a Postgres backend blocked by the holder's
 * backend, or a thread parked inside the method that waits -- every few milliseconds, with an upper
 * bound that only a failing test reaches.
 */
public final class Waits {

	/** The upper bound of every wait here; a passing test returns long before it. */
	public static final Duration MAX = Duration.ofSeconds(30);

	private static final long POLL_MILLIS = 10;

	private Waits() {
	}

	/**
	 * The backend pid of the connection the calling thread's transaction is bound to. Call it inside the
	 * transaction that holds the lock.
	 */
	public static int backendPid(JdbcTemplate jdbc) {
		return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
	}

	/**
	 * Whether some backend comes to wait on a lock that backend {@code holderPid} holds (a row lock, a
	 * table lock or an advisory lock) while {@code worker} is still running.
	 *
	 * @return true as soon as Postgres reports the block; false when {@code worker} ends first (it did
	 *         not wait) or {@link #MAX} passes
	 */
	public static boolean blockedBy(JdbcTemplate jdbc, int holderPid, Thread worker) throws InterruptedException {
		return until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
				"SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY (pg_blocking_pids(pid)))",
				Boolean.class, holderPid)), () -> !worker.isAlive());
	}

	/**
	 * Whether the thread {@code thread} supplies comes to be parked (WAITING or TIMED_WAITING: on a lock, a
	 * latch or a sleep between polls) with {@code owner.method} as its innermost {@code io.reliza} frame.
	 *
	 * @param thread supplies the thread once it has started, null before
	 * @param done true once the work on that thread has finished: it did not wait
	 * @return true as soon as the thread is seen parked there; false when the work finishes first or
	 *         {@link #MAX} passes
	 */
	public static boolean parkedIn(Supplier<Thread> thread, Class<?> owner, String method, BooleanSupplier done)
			throws InterruptedException {
		return until(() -> isParkedIn(thread.get(), owner.getName(), method), done);
	}

	/**
	 * Parked, and {@code owner.method} is the innermost application frame: the park is that method's own
	 * wait (its lock, or its sleep between polls), not a wait further in, such as a connection pool that
	 * ran dry under a call the method makes.
	 */
	private static boolean isParkedIn(Thread t, String owner, String method) {
		if (null == t) return false;
		Thread.State state = t.getState();
		if (Thread.State.WAITING != state && Thread.State.TIMED_WAITING != state) return false;
		for (StackTraceElement frame : t.getStackTrace()) {
			if (!frame.getClassName().startsWith(APPLICATION_PACKAGE)) continue;
			return owner.equals(frame.getClassName()) && method.equals(frame.getMethodName());
		}
		return false;
	}

	private static final String APPLICATION_PACKAGE = "io.reliza.";

	/** {@code work}, recording the thread it runs on into {@code into} first, for {@link #parkedIn}. */
	public static <T> Callable<T> recordingThread(AtomicReference<Thread> into, Callable<T> work) {
		return () -> {
			into.set(Thread.currentThread());
			return work.call();
		};
	}

	/** Polls {@code reached} until it holds (true), {@code gaveUp} holds or {@link #MAX} passes (false). */
	private static boolean until(BooleanSupplier reached, BooleanSupplier gaveUp) throws InterruptedException {
		long deadline = System.nanoTime() + MAX.toNanos();
		while (true) {
			if (reached.getAsBoolean()) return true;
			if (gaveUp.getAsBoolean()) return reached.getAsBoolean();
			if (System.nanoTime() - deadline > 0) return false;
			Thread.sleep(POLL_MILLIS);
		}
	}
}
