/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;
import org.mockito.Mockito;
import org.mockito.exceptions.misusing.DisabledMockException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.AttributeAccessorSupport;
import org.springframework.core.io.support.SpringFactoriesLoader;
import org.springframework.test.annotation.DirtiesContext.HierarchyMode;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/** FDAW-238 round 2: the mocks a test class makes are released when its context closes, not before. */
class TestMadeMockTrackerTest {

	public static class Service {
		public String name() {
			return "real";
		}
	}

	/** The parts of a TestContext the tracker uses: attributes and the context, if one was loaded. */
	static final class StubTestContext extends AttributeAccessorSupport implements TestContext {
		private static final long serialVersionUID = 1L;
		private final transient ApplicationContext context;

		StubTestContext(ApplicationContext context) {
			this.context = context;
		}

		@Override
		public boolean hasApplicationContext() {
			return context != null;
		}

		@Override
		public ApplicationContext getApplicationContext() {
			if (context == null) {
				throw new IllegalStateException("no context");
			}
			return context;
		}

		@Override
		public Class<?> getTestClass() {
			return TestMadeMockTrackerTest.class;
		}

		@Override
		public Object getTestInstance() {
			return null;
		}

		@Override
		public Method getTestMethod() {
			return null;
		}

		@Override
		public Throwable getTestException() {
			return null;
		}

		@Override
		public void markApplicationContextDirty(HierarchyMode hierarchyMode) {
		}

		@Override
		public void updateState(Object testInstance, Method testMethod, Throwable testException) {
		}
	}

	private final TestMadeMockTracker tracker = new TestMadeMockTracker();
	private final List<GenericApplicationContext> open = new ArrayList<>();

	private GenericApplicationContext customizedContext() {
		GenericApplicationContext ctx = new GenericApplicationContext();
		new InlineMockReleaseContextCustomizerFactory().createContextCustomizer(Service.class, List.of())
				.customizeContext(ctx, null);
		ctx.refresh();
		open.add(ctx);
		return ctx;
	}

	@AfterEach
	void closeContexts() {
		open.forEach(GenericApplicationContext::close);
		assertFalse(TestMadeMockTracker.recording(), "no recorder is left on the thread");
	}

	@Test
	void aMockMadeDuringAClassStaysUsableUntilItsContextClosesAndIsThenReleased() {
		GenericApplicationContext ctx = customizedContext();
		Service real = new Service();
		TestContext tc = new StubTestContext(ctx);

		tracker.beforeTestClass(tc);
		Service delegating = Mockito.mock(Service.class, AdditionalAnswers.delegatesTo(real));
		Service spy = Mockito.spy(new Service());
		tracker.afterTestClass(tc);

		assertEquals("real", delegating.name(), "a cached context may still hold the mock in a bean");
		Mockito.when(spy.name()).thenReturn("stubbed");
		assertEquals("stubbed", spy.name());

		ctx.close();

		assertReleased(delegating);
		assertReleased(spy);
	}

	@Test
	void aMockMadeOutsideTheClassIsNotTaken() {
		GenericApplicationContext ctx = customizedContext();
		Service before = Mockito.mock(Service.class);
		TestContext tc = new StubTestContext(ctx);

		tracker.beforeTestClass(tc);
		tracker.afterTestClass(tc);
		Service after = Mockito.mock(Service.class);
		ctx.close();

		assertTrue(Mockito.mockingDetails(before).isMock());
		assertTrue(Mockito.mockingDetails(after).isMock());
	}

	@Test
	void aNestedClassTakesItsOwnMocksAndTheOuterClassTheRest() {
		GenericApplicationContext outerCtx = customizedContext();
		GenericApplicationContext nestedCtx = customizedContext();
		TestContext outer = new StubTestContext(outerCtx);
		TestContext nested = new StubTestContext(nestedCtx);

		tracker.beforeTestClass(outer);
		Service outerMock = Mockito.mock(Service.class);
		tracker.beforeTestClass(nested);
		Service nestedMock = Mockito.mock(Service.class);
		tracker.afterTestClass(nested);
		assertTrue(TestMadeMockTracker.recording(), "the outer class still records");
		tracker.afterTestClass(outer);

		nestedCtx.close();
		assertReleased(nestedMock);
		assertTrue(Mockito.mockingDetails(outerMock).isMock());

		outerCtx.close();
		assertReleased(outerMock);
	}

	@Test
	void aClassThatLoadedNoContextLeavesItsMocksAlone() {
		TestContext tc = new StubTestContext(null);

		tracker.beforeTestClass(tc);
		Service made = Mockito.mock(Service.class);
		tracker.afterTestClass(tc);

		assertTrue(Mockito.mockingDetails(made).isMock());
		// the recorder was removed: a new class can register again without Mockito's redundant-listener error
		tracker.beforeTestClass(tc);
		tracker.afterTestClass(tc);
	}

	@Test
	void mocksHandedToAnAlreadyClosedContextAreReleasedAtOnce() {
		GenericApplicationContext ctx = customizedContext();
		TestContext tc = new StubTestContext(ctx);

		tracker.beforeTestClass(tc);
		Service made = Mockito.mock(Service.class);
		ctx.close();
		tracker.afterTestClass(tc);

		assertReleased(made);
	}

	@Test
	void aMockMadeOnAnotherThreadIsTakenWhenHandedOver() throws Exception {
		GenericApplicationContext ctx = customizedContext();
		TestContext tc = new StubTestContext(ctx);

		tracker.beforeTestClass(tc);
		ExecutorService worker = Executors.newSingleThreadExecutor();
		Service handedOver;
		Service notHandedOver;
		try {
			handedOver = worker.submit(() -> TestMadeMockTracker.track(Mockito.mock(Service.class))).get();
			notHandedOver = worker.submit(() -> Mockito.mock(Service.class)).get();
		} finally {
			worker.shutdownNow();
		}
		tracker.afterTestClass(tc);
		ctx.close();

		assertReleased(handedOver);
		assertTrue(Mockito.mockingDetails(notHandedOver).isMock(), "the per-thread listener does not see other threads");
	}

	@Test
	void trackOutsideASpringTestClassDoesNothing() {
		Service made = TestMadeMockTracker.track(Mockito.mock(Service.class));
		assertTrue(Mockito.mockingDetails(made).isMock());
		assertFalse(TestMadeMockTracker.recording());
	}

	@Test
	void theTrackerIsRegisteredAsADefaultTestExecutionListener() {
		List<String> names = new ArrayList<>();
		SpringFactoriesLoader.forDefaultResourceLocation(getClass().getClassLoader())
				.load(TestExecutionListener.class).forEach(l -> names.add(l.getClass().getName()));
		assertTrue(names.contains(TestMadeMockTracker.class.getName()), names.toString());
	}

	private static void assertReleased(Object mock) {
		assertThrows(DisabledMockException.class, () -> Mockito.mockingDetails(mock).isMock());
	}
}
