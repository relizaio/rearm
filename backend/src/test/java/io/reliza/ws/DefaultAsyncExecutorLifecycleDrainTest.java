/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.http.client.ReactorResourceFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.reactive.function.client.WebClient;

import com.sun.net.httpserver.HttpServer;

/**
 * TPF-227 design round 1, row T-437 (tester F-1 of run 1): a task of the shared {@code @Async} executor
 * that is inside a WebClient request when the context closes gets its answer, because the lifecycle
 * does not reach the Reactor Netty resources (phase 0) before the drain has ended.
 *
 * <p>Plain JUnit, no Spring test support: Boot's test customizer would switch the global Reactor
 * resources off. The context is built by hand with the executor of {@link App#defaultAsyncExecutor} and
 * a {@link ReactorResourceFactory} on global resources, and closed through its own lifecycle processor.
 * A local server holds its answer behind a gate. The one wait on a clock is the 1 s in which the
 * factory's stop must not be entered; it proves a negative.
 */
class DefaultAsyncExecutorLifecycleDrainTest {

	private static final long WAIT_SECONDS = 30;
	private static final String BODY = "drained";

	/** Records, when its stop is entered, that it was and whether the task had ended by then. */
	private static final class RecordingResourceFactory extends ReactorResourceFactory {
		private final CountDownLatch taskDone;
		private final CountDownLatch stopEntered = new CountDownLatch(1);
		private final AtomicInteger stops = new AtomicInteger();
		private volatile boolean taskDoneAtStop;

		RecordingResourceFactory(CountDownLatch taskDone) {
			this.taskDone = taskDone;
			setShutdownQuietPeriod(Duration.ZERO);
		}

		@Override
		public void stop() {
			taskDoneAtStop = 0 == taskDone.getCount();
			stops.incrementAndGet();
			stopEntered.countDown();
			super.stop();
		}
	}

	@Test
	void t437aTaskInsideAWebClientRequestGetsItsAnswerWhenTheContextCloses() throws Exception {
		CountDownLatch arrived = new CountDownLatch(1);
		CountDownLatch answer = new CountDownLatch(1);
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/held", exchange -> {
			arrived.countDown();
			try {
				answer.await(WAIT_SECONDS, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			byte[] bytes = BODY.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, bytes.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(bytes);
			} catch (IOException e) {
				// the client is gone; the assertions on the task say so
			}
		});
		server.start();

		CountDownLatch taskDone = new CountDownLatch(1);
		RecordingResourceFactory factory = new RecordingResourceFactory(taskDone);
		GenericApplicationContext context = new GenericApplicationContext();
		context.registerBean("defaultAsyncExecutor", ThreadPoolTaskExecutor.class,
				() -> new App().defaultAsyncExecutor(1, 1, 10, Duration.ofSeconds(10)));
		context.registerBean("reactorResourceFactory", ReactorResourceFactory.class, () -> factory);
		Thread closer = new Thread(context::close, "tpf227-closer");
		try {
			context.refresh();
			assertTrue(factory.isUseGlobalResources(), "the factory must use the global resources");

			String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/held";
			AtomicReference<String> body = new AtomicReference<>();
			AtomicReference<Throwable> failure = new AtomicReference<>();
			context.getBean("defaultAsyncExecutor", ThreadPoolTaskExecutor.class).execute(() -> {
				try {
					body.set(WebClient.builder().build().get().uri(url).retrieve().bodyToMono(String.class)
							.block(Duration.ofSeconds(10)));
				} catch (Throwable t) {
					failure.set(t);
				} finally {
					taskDone.countDown();
				}
			});
			assertTrue(arrived.await(WAIT_SECONDS, TimeUnit.SECONDS), "the request never reached the server");

			closer.start();
			assertFalse(factory.stopEntered.await(1, TimeUnit.SECONDS),
					"the Reactor resources were stopped while the task was inside its request");

			answer.countDown();
			closer.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
			assertFalse(closer.isAlive(), "context.close() never returned");

			assertNull(failure.get(), "the task's request failed");
			assertEquals(BODY, body.get(), "the task did not get its answer");
			assertEquals(1, factory.stops.get(), "the factory's stop is entered exactly once");
			assertTrue(factory.taskDoneAtStop, "the task had not ended when the Reactor resources stopped");
		} finally {
			answer.countDown();
			if (closer.isAlive()) {
				closer.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
			}
			if (context.isActive()) {
				context.close();
			}
			server.stop(0);
		}
	}
}
