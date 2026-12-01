/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.http.client.ReactorResourceFactory;
import org.springframework.scheduling.concurrent.ExecutorConfigurationSupport;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * TPF-227 (TPF-217 section 3.11, row T-434; TPF-227 design round 1, row T-436): the shared
 * {@code @Async} executor at shutdown. Plain JUnit, no Spring context: the bean is built by its own
 * factory method, given an application context so it answers the close event of that context, and
 * started the way Spring starts it. Every task blocks on a latch the test holds; nothing here sleeps.
 * The T-434 arms call the close event and {@code destroy()} only; the T-436 arms call the lifecycle
 * stop, {@code stop(Runnable)}, the way the lifecycle processor does.
 */
class DefaultAsyncExecutorShutdownTest {

	private static final long WAIT_SECONDS = 30;

	private final List<ThreadPoolTaskExecutor> built = new ArrayList<>();
	private final List<CountDownLatch> gates = new ArrayList<>();
	private final GenericApplicationContext context = new GenericApplicationContext();

	@AfterEach
	void release() {
		gates.forEach(CountDownLatch::countDown);
		built.forEach(ThreadPoolTaskExecutor::shutdown);
	}

	/** One core thread, one max thread, a queue of ten: the first task holds the only thread. */
	private ThreadPoolTaskExecutor executor(Duration bound) {
		ThreadPoolTaskExecutor ex = new App().defaultAsyncExecutor(1, 1, 10, bound);
		ex.setApplicationContext(context);
		ex.afterPropertiesSet();
		built.add(ex);
		return ex;
	}

	private CountDownLatch gate() {
		CountDownLatch gate = new CountDownLatch(1);
		gates.add(gate);
		return gate;
	}

	/** A task that records that it ran, on which thread, and whether it was interrupted. */
	private static final class Probe implements Runnable {
		private final CountDownLatch gate;
		private final CountDownLatch started = new CountDownLatch(1);
		private final CountDownLatch done = new CountDownLatch(1);
		private final AtomicReference<Thread> ranOn = new AtomicReference<>();
		private volatile boolean interrupted;

		Probe(CountDownLatch gate) {
			this.gate = gate;
		}

		@Override
		public void run() {
			ranOn.set(Thread.currentThread());
			started.countDown();
			try {
				if (null != gate && !gate.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
					fail("the test never opened the gate");
				}
			} catch (InterruptedException e) {
				interrupted = true;
				Thread.currentThread().interrupt();
			} finally {
				done.countDown();
			}
		}

		boolean ran() {
			return 0 == done.getCount();
		}

		void awaitStarted() throws InterruptedException {
			assertTrue(started.await(WAIT_SECONDS, TimeUnit.SECONDS), "task never started");
		}

		void awaitDone() throws InterruptedException {
			assertTrue(done.await(WAIT_SECONDS, TimeUnit.SECONDS), "task never finished");
		}
	}

	private static void awaitShutdown(ThreadPoolTaskExecutor ex) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
		while (!ex.getThreadPoolExecutor().isShutdown()) {
			if (System.nanoTime() > deadline) {
				fail("the pool never reported isShutdown()");
			}
			Thread.onSpinWait();
		}
	}

	@Test
	void t434arm1TaskSubmittedAfterTheCloseEventRuns() throws Exception {
		ThreadPoolTaskExecutor ex = executor(Duration.ofSeconds(10));
		CountDownLatch gate = gate();
		Probe first = new Probe(gate);
		Probe second = new Probe(null);
		Probe third = new Probe(null);
		ex.execute(first);
		first.awaitStarted();
		ex.execute(second);
		ex.execute(third);

		ex.onApplicationEvent(new ContextClosedEvent(context));
		assertFalse(ex.getThreadPoolExecutor().isShutdown(),
				"the close event must not shut the pool down early");
		Probe fourth = new Probe(null);
		ex.execute(fourth);

		gate.countDown();
		ex.destroy();

		assertTrue(first.ran(), "task 1");
		assertTrue(second.ran(), "task 2");
		assertTrue(third.ran(), "task 3");
		assertTrue(fourth.ran(), "task 4, submitted after the close event");
		assertFalse(first.interrupted);
	}

	@Test
	void t434arm2QueuedTasksRunAtDestructionAndNothingIsInterrupted() throws Exception {
		ThreadPoolTaskExecutor ex = executor(Duration.ofSeconds(10));
		CountDownLatch gate = gate();
		Probe first = new Probe(gate);
		Probe second = new Probe(null);
		Probe third = new Probe(null);
		ex.execute(first);
		first.awaitStarted();
		ex.execute(second);
		ex.execute(third);

		CountDownLatch destroyed = new CountDownLatch(1);
		AtomicReference<Throwable> destroyFailure = new AtomicReference<>();
		Thread destroyer = new Thread(() -> {
			try {
				ex.destroy();
			} catch (Throwable t) {
				destroyFailure.set(t);
			} finally {
				destroyed.countDown();
			}
		}, "tpf227-destroyer");
		destroyer.start();

		awaitShutdown(ex);
		assertFalse(first.ran(), "task 1 must still be running when the pool is shut down");
		gate.countDown();
		assertTrue(destroyed.await(WAIT_SECONDS, TimeUnit.SECONDS), "destroy() never returned");
		assertNull(destroyFailure.get());

		assertTrue(first.ran(), "task 1");
		assertTrue(second.ran(), "task 2, queued at destruction");
		assertTrue(third.ran(), "task 3, queued at destruction");
		assertFalse(first.interrupted, "task 1 was interrupted");
		assertFalse(second.interrupted);
		assertFalse(third.interrupted);
	}

	@Test
	void t434arm3TheWaitEndsAtTheBoundWithoutInterrupting() throws Exception {
		ThreadPoolTaskExecutor ex = executor(Duration.ofMillis(200));
		CountDownLatch gate = gate();
		Probe first = new Probe(gate);
		ex.execute(first);
		first.awaitStarted();

		ex.destroy();
		assertFalse(first.ran(), "destroy() must return at the bound while task 1 is still blocked");

		gate.countDown();
		first.awaitDone();
		assertFalse(first.interrupted, "task 1 was interrupted");
	}

	@Test
	void t434arm4OverflowRunsOnTheCallerAndADiscardAfterShutdownDoesNotThrow() throws Exception {
		ThreadPoolTaskExecutor ex = executor(Duration.ofSeconds(10));
		CountDownLatch gate = gate();
		Probe first = new Probe(gate);
		ex.execute(first);
		first.awaitStarted();
		List<Probe> queued = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			Probe p = new Probe(null);
			queued.add(p);
			ex.execute(p);
		}
		assertEquals(10, ex.getThreadPoolExecutor().getQueue().size(), "the queue is full");

		Probe overflow = new Probe(null);
		ex.execute(overflow);
		assertTrue(overflow.ran(), "the overflow task ran before execute returned");
		assertSame(Thread.currentThread(), overflow.ranOn.get(), "the overflow task ran on the caller");

		gate.countDown();
		ex.destroy();
		queued.forEach(p -> assertTrue(p.ran(), "a queued task"));

		Probe late = new Probe(null);
		ex.execute(late);
		assertFalse(late.ran(), "a task submitted after destroy() is discarded");
		assertNull(late.ranOn.get());
	}

	private static long awaitTerminationMillis(ThreadPoolTaskExecutor ex) {
		return (Long) ReflectionTestUtils.getField(ex, "awaitTerminationMillis");
	}

	/** The lifecycle callback: counts its calls and records, when it runs, which probes had run. */
	private static final class Callback implements Runnable {
		private final AtomicInteger calls = new AtomicInteger();
		private final List<Probe> watched;
		private final List<Boolean> ranAtCallback = new ArrayList<>();

		Callback(List<Probe> watched) {
			this.watched = watched;
		}

		@Override
		public void run() {
			calls.incrementAndGet();
			synchronized (ranAtCallback) {
				watched.forEach(p -> ranAtCallback.add(p.ran()));
			}
		}
	}

	/** Waits until the thread is in a timed wait (the drain between two looks) or has ended. */
	private static void awaitTimedWaitOrEnd(Thread thread) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
		while (thread.isAlive() && Thread.State.TIMED_WAITING != thread.getState()) {
			if (System.nanoTime() > deadline) {
				fail("the stopping thread never waited");
			}
			Thread.onSpinWait();
		}
	}

	@Test
	void t436arm1TheLifecycleStopWaitsForRunningQueuedAndHandedOverTasks() throws Exception {
		ThreadPoolTaskExecutor ex = executor(Duration.ofSeconds(10));
		CountDownLatch gate = gate();
		Probe first = new Probe(gate);
		Probe handedOver = new Probe(null);
		Probe second = new Probe(null);
		Probe late = new Probe(null);
		ex.execute(() -> {
			first.run();
			ex.execute(handedOver);
		});
		first.awaitStarted();
		ex.execute(second);

		ex.onApplicationEvent(new ContextClosedEvent(context));
		Callback callback = new Callback(List.of(first, second, handedOver, late));
		AtomicReference<Throwable> stopFailure = new AtomicReference<>();
		Thread stopper = new Thread(() -> {
			try {
				ex.stop(callback);
			} catch (Throwable t) {
				stopFailure.set(t);
			}
		}, "tpf227-stopper");
		stopper.start();

		awaitTimedWaitOrEnd(stopper);
		assertEquals(0, callback.calls.get(), "the callback ran while task 1 was still running");
		assertTrue(stopper.isAlive(), "stop(callback) returned while task 1 was still running");
		ex.execute(late);
		assertFalse(ex.getThreadPoolExecutor().isShutdown(), "the drain must not shut the pool down");
		assertFalse(late.ran(), "the late task is queued behind task 1");

		gate.countDown();
		stopper.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
		assertFalse(stopper.isAlive(), "stop(callback) never returned");
		assertNull(stopFailure.get());

		assertEquals(1, callback.calls.get(), "the callback runs exactly once");
		assertEquals(List.of(true, true, true, true), callback.ranAtCallback,
				"tasks 1, 2, H and L had all run before the callback (in that order)");
		assertFalse(first.interrupted);
		assertFalse(second.interrupted);
		assertFalse(handedOver.interrupted);
		assertFalse(late.interrupted);
		assertFalse(ex.getThreadPoolExecutor().isShutdown(), "the drain must not shut the pool down");

		ex.destroy();
		assertTrue(ex.getThreadPoolExecutor().isTerminated(), "destroy() leaves the pool terminated");
	}

	@Test
	void t436arm2TheDrainEndsAtTheBoundAndTheDestructionGetsNothingMore() throws Exception {
		ThreadPoolTaskExecutor ex = executor(Duration.ofMillis(300));
		CountDownLatch gate = gate();
		Probe first = new Probe(gate);
		ex.execute(first);
		first.awaitStarted();

		ex.onApplicationEvent(new ContextClosedEvent(context));
		Callback callback = new Callback(List.of(first));
		long called = System.nanoTime();
		ex.stop(callback);
		long tookMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - called);

		assertTrue(tookMillis >= 300, "stop(callback) returned after " + tookMillis + " ms, before the bound");
		assertEquals(1, callback.calls.get(), "the callback had run when stop(callback) returned");
		assertFalse(first.ran(), "task 1 is still blocked");
		assertFalse(first.interrupted, "task 1 was interrupted");
		assertEquals(0L, awaitTerminationMillis(ex), "the wait at destruction gets what is left of the bound");

		ex.destroy();
		assertFalse(first.ran(), "destroy() must return at once while task 1 is still blocked");
		assertFalse(first.interrupted, "task 1 was interrupted by destroy()");
	}

	@Test
	void t436arm3AnIdleExecutorCostsNothingAndARestartedOneHasItsBoundBack() throws Exception {
		ThreadPoolTaskExecutor unused = executor(Duration.ofSeconds(10));
		Callback unusedCallback = new Callback(List.of());
		unused.stop(unusedCallback);
		assertEquals(1, unusedCallback.calls.get(), "the callback ran before stop(callback) returned");
		assertEquals(10_000L, awaitTerminationMillis(unused), "an executor that never ran a task keeps its bound");

		ThreadPoolTaskExecutor used = executor(Duration.ofSeconds(10));
		Probe once = new Probe(null);
		used.execute(once);
		once.awaitDone();
		Callback usedCallback = new Callback(List.of(once));
		used.stop(usedCallback);
		assertEquals(1, usedCallback.calls.get(), "the callback ran before stop(callback) returned");
		used.start();
		assertEquals(10_000L, awaitTerminationMillis(used), "start() puts the full bound back");
		assertTrue(used.isRunning(), "the executor runs again after start()");
		Probe again = new Probe(null);
		used.execute(again);
		again.awaitDone();
		assertTrue(again.ran(), "a task after start() runs");
	}

	@Test
	void t436arm4TheDrainPhaseIsBetweenTheSchedulerAndTheReactorResources() {
		ThreadPoolTaskExecutor ex = executor(Duration.ofSeconds(10));
		assertEquals(ExecutorConfigurationSupport.DEFAULT_PHASE - 1024, ex.getPhase());
		assertTrue(ex.getPhase() < new ThreadPoolTaskScheduler().getPhase(),
				"the drain must stop after the scheduler and the other executors");
		assertTrue(ex.getPhase() > new ReactorResourceFactory().getPhase(),
				"the drain must end before the Reactor Netty resources stop");
	}
}
