/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.exceptions.misusing.DisabledMockException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.support.SpringFactoriesLoader;
import org.springframework.test.context.ContextCustomizerFactory;

/** FDAW-238: a closing test context releases its own Mockito inline mocks, and only its own. */
class InlineMockReleaseContextCustomizerFactoryTest {

	public static class Service {
		public String name() {
			return "real";
		}
	}

	private static GenericApplicationContext contextWith(Object... singletons) {
		GenericApplicationContext ctx = new GenericApplicationContext();
		for (int i = 0; i < singletons.length; i++) {
			ctx.getBeanFactory().registerSingleton("bean" + i, singletons[i]);
		}
		new InlineMockReleaseContextCustomizerFactory().createContextCustomizer(Service.class, List.of())
				.customizeContext(ctx, null);
		ctx.refresh();
		return ctx;
	}

	@Test
	void closingAContextReleasesItsSpiesAndMocks() {
		Service spy = Mockito.spy(new Service());
		Service mock = Mockito.mock(Service.class);
		GenericApplicationContext ctx = contextWith(spy, mock, new Service());
		assertTrue(Mockito.mockingDetails(spy).isMock());
		assertTrue(Mockito.mockingDetails(mock).isMock());

		ctx.close();

		assertReleased(spy);
		assertReleased(mock);
	}

	@Test
	void aSpyBehindAnAopProxyIsReleased() {
		Service spy = Mockito.spy(new Service());
		ProxyFactory pf = new ProxyFactory(spy);
		pf.setProxyTargetClass(true);
		GenericApplicationContext ctx = contextWith(pf.getProxy());

		ctx.close();

		assertReleased(spy);
	}

	@Test
	void anotherContextsMocksStay() {
		Service closing = Mockito.spy(new Service());
		Service cached = Mockito.spy(new Service());
		GenericApplicationContext closingCtx = contextWith(closing);
		GenericApplicationContext cachedCtx = contextWith(cached);
		try {
			closingCtx.close();

			assertReleased(closing);
			assertTrue(Mockito.mockingDetails(cached).isMock(), "a still cached context keeps its spy");
			Mockito.when(cached.name()).thenReturn("stubbed");
			assertEquals("stubbed", cached.name());
		} finally {
			cachedCtx.close();
		}
	}

	@Test
	void aChildContextsCloseDoesNotReleaseTheParentsMocks() {
		Service parentSpy = Mockito.spy(new Service());
		GenericApplicationContext parent = contextWith(parentSpy);
		GenericApplicationContext child = new GenericApplicationContext(parent);
		child.refresh();
		try {
			child.close();
			assertTrue(Mockito.mockingDetails(parentSpy).isMock());
		} finally {
			parent.close();
		}
		assertReleased(parentSpy);
	}

	public static class Closeable extends Service implements DisposableBean {
		static volatile boolean destroyedAsLiveSpy;

		@Override
		public void destroy() {
			// throws DisabledMockException if the spy was released before its destroy callback
			destroyedAsLiveSpy = Mockito.mockingDetails(this).isMock();
		}
	}

	@Test
	void aSpiedBeansDestroyCallbackStillRunsBeforeTheRelease() {
		Closeable.destroyedAsLiveSpy = false;
		Closeable spy = Mockito.spy(new Closeable());
		GenericApplicationContext ctx = new GenericApplicationContext();
		new InlineMockReleaseContextCustomizerFactory().createContextCustomizer(Service.class, List.of())
				.customizeContext(ctx, null);
		ctx.registerBean("closeable", Closeable.class, () -> spy);
		ctx.refresh();

		ctx.close();

		assertTrue(Closeable.destroyedAsLiveSpy, "the destroy callback ran on the live spy");
		assertReleased(spy);
	}

	/** A bean that builds its own pool and never shuts it down, as ReleaseService's metrics pool does. */
	public static class PoolOwner {
		final ExecutorService pool = Executors.newFixedThreadPool(1);
		static final ExecutorService SHARED = Executors.newSingleThreadExecutor();
	}

	@Test
	void aPoolABeanBuiltAndNeverShutDownIsStoppedWhenTheContextCloses() throws Exception {
		PoolOwner owner = new PoolOwner();
		owner.pool.submit(() -> { }).get(); // starts its idle worker thread
		GenericApplicationContext ctx = contextWith(owner);
		assertFalse(owner.pool.isShutdown(), "a cached context's pool runs");

		ctx.close();

		assertTrue(owner.pool.awaitTermination(10, TimeUnit.SECONDS), "the idle worker thread ended");
	}

	@Test
	void aSpiedBeansPoolIsStoppedAndAStaticPoolIsNot() throws Exception {
		PoolOwner spy = Mockito.spy(new PoolOwner());
		spy.pool.submit(() -> { }).get();
		ProxyFactory pf = new ProxyFactory(spy);
		pf.setProxyTargetClass(true);
		GenericApplicationContext ctx = contextWith(pf.getProxy());

		ctx.close();

		assertTrue(spy.pool.awaitTermination(10, TimeUnit.SECONDS));
		assertFalse(PoolOwner.SHARED.isShutdown(), "static fields are never touched");
	}

	@Test
	void anotherContextsPoolStays() {
		PoolOwner closing = new PoolOwner();
		PoolOwner cached = new PoolOwner();
		GenericApplicationContext closingCtx = contextWith(closing);
		GenericApplicationContext cachedCtx = contextWith(cached);
		try {
			closingCtx.close();
			assertTrue(closing.pool.isShutdown());
			assertFalse(cached.pool.isShutdown());
		} finally {
			cachedCtx.close();
		}
	}

	/** A released inline mock is disabled: Mockito dropped its interceptor, which held the spied bean. */
	private static void assertReleased(Object mock) {
		assertThrows(DisabledMockException.class, () -> Mockito.mockingDetails(mock).isMock());
	}

	@Test
	void theFactoryIsRegisteredForEveryTestContext() {
		List<String> names = new ArrayList<>();
		SpringFactoriesLoader.forDefaultResourceLocation(getClass().getClassLoader())
				.load(ContextCustomizerFactory.class).forEach(f -> names.add(f.getClass().getName()));
		assertTrue(names.contains(InlineMockReleaseContextCustomizerFactory.class.getName()), names.toString());
	}

	@Test
	void theCustomizerIsOneConstantSoTheContextCacheKeyDoesNotChange() {
		InlineMockReleaseContextCustomizerFactory f = new InlineMockReleaseContextCustomizerFactory();
		assertEquals(f.createContextCustomizer(Service.class, List.of()),
				f.createContextCustomizer(String.class, List.of()));
		assertEquals(f.createContextCustomizer(Service.class, List.of()).hashCode(),
				f.createContextCustomizer(String.class, List.of()).hashCode());
	}
}
