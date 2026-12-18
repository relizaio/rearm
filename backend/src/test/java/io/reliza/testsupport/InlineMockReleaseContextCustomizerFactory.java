/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.testsupport;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;

import org.mockito.Mockito;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.DefaultSingletonBeanRegistry;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.support.AbstractApplicationContext;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;
import org.springframework.test.util.AopTestUtils;

/**
 * Releases the Mockito inline mocks of a Spring test context when the context closes, so an evicted
 * context can be garbage collected (FDAW-238).
 *
 * <p>The inline mock maker keeps every mock's interceptor in a static map whose key (the mock) is weak
 * but whose value is strong. For a {@code @MockitoSpyBean} the value holds the spied bean, which holds
 * the context, which holds the spy: the entry is never dropped, and every context with a spy or mock
 * outlives its eviction from the TestContext cache (measured: 37 live contexts with the cache capped
 * at 12). On {@link ContextClosedEvent} this collects each singleton of the closing context that is a
 * Mockito mock or spy (directly or as the target of an AOP proxy), and clears their inline mocks once
 * the context has destroyed its beans: the releaser is the first disposable bean registered, so it is
 * destroyed last, after any destroy callback that may still call a spied bean (a cleared mock throws
 * {@code DisabledMockException} when called). Mocks of other, still cached contexts are untouched.
 *
 * <p>Two more holders kept an evicted context alive (FDAW-238 round 2, heap dump of the full suite at
 * cap 8: 12 live contexts, 6 of them evicted), and are released here as well:
 * <ul>
 * <li>Mocks a test makes itself ({@code mock(..)}, {@code spy(..)}, {@code mock(.., delegatesTo(bean))})
 * sit in the same static map, and their stubbed answers or delegates reach the context's beans.
 * {@link TestMadeMockTracker} hands the mocks made while a test class runs to the releaser of that
 * class's context ({@link ReleaseOnClose#adopt}), which clears them with the beans' mocks.</li>
 * <li>Executors that a bean builds itself and never shuts down (an instance field of an
 * {@code io.reliza} class holding an {@link ExecutorService}, e.g. a pool made in
 * {@code @PostConstruct}) keep their idle threads for the rest of the fork. Mockito's per-thread
 * stubbing state on such a thread holds the last mock it called, and with it that mock's context.
 * Once the context has destroyed its beans, the releaser calls {@code shutdownNow()} on each such
 * executor that is still running, so its idle threads end. An executor that is a bean is shut down by
 * the context itself before that, and a static field is never touched.</li>
 * </ul>
 *
 * <p>Registered for every test context in {@code META-INF/spring.factories}. The customizer is one
 * constant (equal for every test class), so it does not change the context cache key.
 */
public class InlineMockReleaseContextCustomizerFactory implements ContextCustomizerFactory {

	@Override
	public ContextCustomizer createContextCustomizer(Class<?> testClass,
			List<ContextConfigurationAttributes> configAttributes) {
		return Customizer.INSTANCE;
	}

	static final class Customizer implements ContextCustomizer {

		static final Customizer INSTANCE = new Customizer();

		@Override
		public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration mergedConfig) {
			ReleaseOnClose releaser = new ReleaseOnClose(context);
			context.addApplicationListener(releaser);
			if (context.getBeanFactory() instanceof DefaultSingletonBeanRegistry registry) {
				registry.registerDisposableBean(ReleaseOnClose.class.getName(), releaser);
			}
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof Customizer;
		}

		@Override
		public int hashCode() {
			return Customizer.class.hashCode();
		}
	}

	static final class ReleaseOnClose implements ApplicationListener<ContextClosedEvent>, DisposableBean {

		private final ConfigurableApplicationContext context;
		private List<Object> mocks = List.of();
		private List<ExecutorService> executors = List.of();
		private final Set<Object> testMadeMocks = Collections.newSetFromMap(new IdentityHashMap<>());

		ReleaseOnClose(ConfigurableApplicationContext context) {
			this.context = context;
		}

		@Override
		public void onApplicationEvent(ContextClosedEvent event) {
			// a child context's close event reaches the parent's listeners too: only our own close counts
			if (event.getApplicationContext() == context) {
				mocks = mocksOf(context.getBeanFactory());
				executors = ownedExecutorsOf(context.getBeanFactory());
			}
		}

		/**
		 * Takes the mocks a test made while it ran against this context, to clear them when the context
		 * closes; if it is closed already, clears them now.
		 */
		synchronized void adopt(Collection<Object> made) {
			if (context.isActive()) {
				testMadeMocks.addAll(made);
			} else {
				made.forEach(m -> Mockito.framework().clearInlineMock(m));
			}
		}

		/** Runs last in the context's bean destruction (first disposable bean registered). */
		@Override
		public synchronized void destroy() {
			executors.stream().filter(e -> !e.isShutdown()).forEach(ExecutorService::shutdownNow);
			executors = List.of();
			mocks.forEach(m -> Mockito.framework().clearInlineMock(m));
			mocks = List.of();
			testMadeMocks.forEach(m -> Mockito.framework().clearInlineMock(m));
			testMadeMocks.clear();
		}
	}

	/** The releaser of a context, if the customizer registered one. */
	static ReleaseOnClose releaserOf(ApplicationContext context) {
		if (context instanceof AbstractApplicationContext ctx) {
			for (ApplicationListener<?> l : ctx.getApplicationListeners()) {
				if (l instanceof ReleaseOnClose r) {
					return r;
				}
			}
		}
		return null;
	}

	/**
	 * The executors held in instance fields of the context's singletons (or of the targets of AOP proxies)
	 * whose class is in {@code io.reliza}: pools a bean built itself. Bean executors are among them when a
	 * bean holds one, but the context shuts those down itself before the releaser runs.
	 */
	static List<ExecutorService> ownedExecutorsOf(ConfigurableListableBeanFactory beanFactory) {
		Set<ExecutorService> found = Collections.newSetFromMap(new IdentityHashMap<>());
		for (String name : beanFactory.getSingletonNames()) {
			Object bean = beanFactory.getSingleton(name);
			if (bean == null) {
				continue;
			}
			collectExecutors(bean, found);
			if (AopUtils.isAopProxy(bean)) {
				Object target = AopTestUtils.getUltimateTargetObject(bean);
				if (target != bean && target != null) {
					collectExecutors(target, found);
				}
			}
		}
		return new ArrayList<>(found);
	}

	private static void collectExecutors(Object bean, Set<ExecutorService> found) {
		for (Class<?> c = bean.getClass(); c != null && c.getName().startsWith("io.reliza."); c = c.getSuperclass()) {
			for (Field f : c.getDeclaredFields()) {
				if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
					continue;
				}
				try {
					f.setAccessible(true);
					if (f.get(bean) instanceof ExecutorService es) {
						found.add(es);
					}
				} catch (RuntimeException | IllegalAccessException e) {
					// a field that cannot be read holds nothing this releaser can stop
				}
			}
		}
	}

	/** The singletons of the bean factory that are Mockito mocks or spies, or the targets of AOP proxies that are. */
	static List<Object> mocksOf(ConfigurableListableBeanFactory beanFactory) {
		List<Object> found = new ArrayList<>();
		for (String name : beanFactory.getSingletonNames()) {
			Object bean = beanFactory.getSingleton(name);
			if (bean == null) {
				continue;
			}
			if (isMock(bean)) {
				found.add(bean);
			}
			if (AopUtils.isAopProxy(bean)) {
				Object target = AopTestUtils.getUltimateTargetObject(bean);
				if (target != bean && isMock(target)) {
					found.add(target);
				}
			}
		}
		return found;
	}

	private static boolean isMock(Object candidate) {
		return candidate != null && Mockito.mockingDetails(candidate).isMock();
	}
}
