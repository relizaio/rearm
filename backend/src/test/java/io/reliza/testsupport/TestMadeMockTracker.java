/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.testsupport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.mockito.Mockito;
import org.mockito.listeners.MockCreationListener;
import org.mockito.mock.MockCreationSettings;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * Hands the Mockito mocks a Spring test class makes itself to the releaser of its test context, so they
 * are released when that context closes (FDAW-238 round 2).
 *
 * <p>A mock or spy made in a test ({@code mock(..)}, {@code spy(..)}, {@code mock(.., delegatesTo(bean))})
 * is held by the inline mock maker's static map just like a bean override, and its stubbed answers,
 * delegate or spied instance often reach the context's beans: the full-suite heap dump at cap 8 showed an
 * evicted context held by a {@code delegatesTo} repository and one held through a {@code doAnswer} lambda
 * that captured the test instance. Such a mock may also have been put into a bean of the context, so it
 * must stay usable while the context is cached; it is cleared only when the context closes, by
 * {@link InlineMockReleaseContextCustomizerFactory.ReleaseOnClose}.
 *
 * <p>From {@code beforeTestClass} to {@code afterTestClass} a {@link MockCreationListener} records the
 * mocks made on the test's thread (Mockito's listeners are per thread); a {@code @Nested} class records
 * into the same listener and takes its own part. At {@code afterTestClass} the mocks go to the context the
 * class ran against, if it loaded one; a class that never loaded a context drops them untouched.
 *
 * <p>A mock made on another thread (a test's own executor or barrier actor) is not seen by that listener:
 * hand it over with {@link #track(Object)}, as {@code SbomCanonicalContentTestBase.drain} does (the
 * round-2 acceptance dump found one evicted context held by such a mock).
 *
 * <p>Registered in {@code META-INF/spring.factories}, so it joins Spring's default listeners. It runs first
 * before a class and last after it.
 */
public class TestMadeMockTracker implements TestExecutionListener, Ordered {

	static final String START = TestMadeMockTracker.class.getName() + ".start";

	private static final ThreadLocal<Recorder> RECORDER = new ThreadLocal<>();

	/** The recorder of the test class running now (surefire runs one class at a time), for {@link #track}. */
	private static volatile Recorder running;

	/** Records the mocks made on one thread while a Spring test class runs there. */
	static final class Recorder implements MockCreationListener {
		final List<Object> made = Collections.synchronizedList(new ArrayList<>());
		int depth;

		@Override
		public void onMockCreated(Object mock, MockCreationSettings settings) {
			made.add(mock);
		}
	}

	@Override
	public int getOrder() {
		return Ordered.HIGHEST_PRECEDENCE;
	}

	@Override
	public void beforeTestClass(TestContext testContext) {
		Recorder recorder = RECORDER.get();
		if (recorder == null) {
			recorder = new Recorder();
			Mockito.framework().addListener(recorder);
			RECORDER.set(recorder);
			running = recorder;
		}
		recorder.depth++;
		testContext.setAttribute(START, recorder.made.size());
	}

	@Override
	public void afterTestClass(TestContext testContext) {
		Recorder recorder = RECORDER.get();
		Object start = testContext.removeAttribute(START);
		if (recorder == null || !(start instanceof Integer from)) {
			return;
		}
		List<Object> mine;
		synchronized (recorder.made) {
			List<Object> tail = recorder.made.subList(Math.min(from, recorder.made.size()), recorder.made.size());
			mine = new ArrayList<>(tail);
			tail.clear();
		}
		if (--recorder.depth <= 0) {
			Mockito.framework().removeListener(recorder);
			RECORDER.remove();
			if (running == recorder) {
				running = null;
			}
		}
		if (mine.isEmpty() || !testContext.hasApplicationContext()) {
			return;
		}
		InlineMockReleaseContextCustomizerFactory.ReleaseOnClose releaser =
				InlineMockReleaseContextCustomizerFactory.releaserOf(testContext.getApplicationContext());
		if (releaser != null) {
			releaser.adopt(mine);
		}
	}

	/**
	 * Hands over a mock made on a thread other than the test's own, so it is released with the context of
	 * the test class running now, like the mocks the listener records. Outside a Spring test class it does
	 * nothing. Returns the mock.
	 */
	public static <T> T track(T mock) {
		Recorder recorder = running;
		if (recorder != null && mock != null) {
			recorder.made.add(mock);
		}
		return mock;
	}

	/** For tests: whether a recorder is active on this thread. */
	static boolean recording() {
		return RECORDER.get() != null;
	}
}
