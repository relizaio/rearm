/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.reliza.model.ReleaseData;
import io.reliza.model.dto.ReleaseMetricsDto;

/**
 * TPF-272 hand-off contract, no database and no Spring context: the containing-product push
 * (T-1345, T-1348) and the TPF-68 nudge (T-1346) run after the commit only, nothing on a rollback, at
 * once without a transaction; a locked product goes to the push executor once per product; failures
 * are contained and logged once at ERROR. Synchronization is driven by hand as in TxUtilsTest, and
 * the service is built with new as in KevReadSurfaceStampingTest.
 */
class MetricsHandOffTest {

	// Ascending: the hand-off pushes in uuid order.
	private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
	private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

	private final UUID org = UUID.randomUUID();
	private final UUID child = UUID.randomUUID();
	private ReleaseMetricsComputeService service;
	private ReleaseMetricsTouchService touch;
	private List<Runnable> tasks;
	private CapturingAppender computeLog;
	private Level levelBefore;

	@BeforeEach
	void wire() {
		service = new ReleaseMetricsComputeService();
		touch = mock(ReleaseMetricsTouchService.class);
		ReflectionTestUtils.setField(service, "releaseMetricsTouchService", touch);
		tasks = new ArrayList<>();
		ReflectionTestUtils.setField(service, "productPushExecutor", (Executor) tasks::add);
		computeLog = new CapturingAppender();
		computeLog.start();
		computeLogger().addAppender(computeLog);
		// Without a Spring context the logger may sit above INFO; the nudge line is INFO.
		levelBefore = computeLogger().getLevel();
		Configurator.setLevel(ReleaseMetricsComputeService.class.getName(), Level.INFO);
	}

	@AfterEach
	void unwire() {
		computeLogger().removeAppender(computeLog);
		computeLog.stop();
		Configurator.setLevel(ReleaseMetricsComputeService.class.getName(), levelBefore);
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	// ---- T-1345: the push's hand-off ----

	@Test
	void t1345_thePushRunsOnAfterCommitOnly_inUuidOrder() {
		when(touch.findProductsToRequeue(org, child)).thenReturn(List.of(A, B));
		when(touch.tryRequeueProductAfterChildCommit(any())).thenReturn(true);
		List<TransactionSynchronization> syncs = inTransaction(this::push);
		verifyNoInteractions(touch);
		syncs.forEach(TransactionSynchronization::afterCommit);
		InOrder order = inOrder(touch);
		order.verify(touch).findProductsToRequeue(org, child);
		order.verify(touch).tryRequeueProductAfterChildCommit(A);
		order.verify(touch).tryRequeueProductAfterChildCommit(B);
		assertTrue(tasks.isEmpty(), "nothing handed to the executor: every row was free");
	}

	@Test
	void t1345_aRollbackPushesNothing() {
		List<TransactionSynchronization> syncs = inTransaction(this::push);
		syncs.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
		verifyNoInteractions(touch);
		assertTrue(tasks.isEmpty());
	}

	@Test
	void t1345_withoutATransactionThePushRunsAtOnce() {
		when(touch.findProductsToRequeue(org, child)).thenReturn(List.of(A, B));
		when(touch.tryRequeueProductAfterChildCommit(any())).thenReturn(true);
		push();
		InOrder order = inOrder(touch);
		order.verify(touch).findProductsToRequeue(org, child);
		order.verify(touch).tryRequeueProductAfterChildCommit(A);
		order.verify(touch).tryRequeueProductAfterChildCommit(B);
	}

	@Test
	void t1345_aFailedTryIsLoggedAndHandedToTheExecutor_andTheNextIsStillTried() {
		when(touch.findProductsToRequeue(org, child)).thenReturn(List.of(A, B));
		when(touch.tryRequeueProductAfterChildCommit(A)).thenThrow(new IllegalStateException("try failed"));
		when(touch.tryRequeueProductAfterChildCommit(B)).thenReturn(true);
		List<TransactionSynchronization> syncs = inTransaction(this::push);
		assertDoesNotThrow(() -> syncs.forEach(TransactionSynchronization::afterCommit));
		verify(touch).tryRequeueProductAfterChildCommit(B);
		List<LogEvent> errors = errors();
		assertEquals(1, errors.size(), "one ERROR line: " + messages(errors));
		String line = errors.get(0).getMessage().getFormattedMessage();
		assertTrue(line.contains(A.toString()) && line.contains(child.toString()), line);
		assertNotNull(errors.get(0).getThrown(), "the throwable is logged");
		assertEquals(1, tasks.size(), "the failed product is handed to the executor");
		tasks.get(0).run();
		verify(touch).requeueProductAfterChildCommit(A);
		verify(touch, never()).requeueProductAfterChildCommit(B);
	}

	@Test
	void t1345_aFailedFinderIsLogged_andNothingIsTried() {
		when(touch.findProductsToRequeue(org, child)).thenThrow(new IllegalStateException("finder failed"));
		List<TransactionSynchronization> syncs = inTransaction(this::push);
		assertDoesNotThrow(() -> syncs.forEach(TransactionSynchronization::afterCommit));
		verify(touch, never()).tryRequeueProductAfterChildCommit(any());
		List<LogEvent> errors = errors();
		assertEquals(1, errors.size(), "one ERROR line: " + messages(errors));
		assertTrue(errors.get(0).getMessage().getFormattedMessage().contains(child.toString()));
		assertNotNull(errors.get(0).getThrown());
		assertTrue(tasks.isEmpty());
	}

	// ---- T-1348: the hand-over of a locked product to the push executor ----

	@Test
	void t1348_aLockedProductIsHandedToTheExecutor() {
		when(touch.findProductsToRequeue(org, child)).thenReturn(List.of(A, B));
		when(touch.tryRequeueProductAfterChildCommit(A)).thenReturn(false);
		when(touch.tryRequeueProductAfterChildCommit(B)).thenReturn(true);
		List<TransactionSynchronization> syncs = inTransaction(this::push);
		syncs.forEach(TransactionSynchronization::afterCommit);
		assertEquals(1, tasks.size(), "one task, for A only");
		verify(touch, never()).requeueProductAfterChildCommit(any());
		tasks.get(0).run();
		verify(touch, times(1)).requeueProductAfterChildCommit(A);
		verify(touch, never()).requeueProductAfterChildCommit(B);
	}

	@Test
	void t1348_onePendingTaskPerProduct_untilItStarts() {
		when(touch.findProductsToRequeue(org, child)).thenReturn(List.of(A));
		when(touch.tryRequeueProductAfterChildCommit(A)).thenReturn(false);
		push();
		push();
		assertEquals(1, tasks.size(), "a second child's skip of A joins the pending task");
		tasks.get(0).run();
		assertFalse(pendingProductPushes().contains(A), "the started task removed its entry");
		push();
		assertEquals(2, tasks.size(), "a skip after the task started queues a new one");
	}

	@Test
	void t1348_aFullExecutorIsLogged_andTheNextProductIsStillTried() {
		ReflectionTestUtils.setField(service, "productPushExecutor", (Executor) r -> {
			throw new RejectedExecutionException("full");
		});
		when(touch.findProductsToRequeue(org, child)).thenReturn(List.of(A, B));
		when(touch.tryRequeueProductAfterChildCommit(A)).thenReturn(false);
		when(touch.tryRequeueProductAfterChildCommit(B)).thenReturn(true);
		List<TransactionSynchronization> syncs = inTransaction(this::push);
		assertDoesNotThrow(() -> syncs.forEach(TransactionSynchronization::afterCommit));
		verify(touch).tryRequeueProductAfterChildCommit(B);
		List<LogEvent> errors = errors();
		assertEquals(1, errors.size(), "one ERROR line: " + messages(errors));
		String line = errors.get(0).getMessage().getFormattedMessage();
		assertTrue(line.contains(A.toString()) && line.contains(child.toString()), line);
		assertFalse(pendingProductPushes().contains(A), "the refused entry is removed");
	}

	@Test
	void t1348_aFailedExecutorPushIsLogged_andNothingEscapesTheTask() {
		when(touch.findProductsToRequeue(org, child)).thenReturn(List.of(A));
		when(touch.tryRequeueProductAfterChildCommit(A)).thenReturn(false);
		doThrow(new IllegalStateException("lock wait timed out"))
				.when(touch).requeueProductAfterChildCommit(A);
		push();
		assertEquals(1, tasks.size());
		assertDoesNotThrow(() -> tasks.get(0).run());
		List<LogEvent> errors = errors();
		assertEquals(1, errors.size(), "one ERROR line: " + messages(errors));
		assertTrue(errors.get(0).getMessage().getFormattedMessage().contains(A.toString()));
		assertNotNull(errors.get(0).getThrown());
	}

	// ---- T-1346: the nudge's hand-off and its once-per-child-per-hour limit ----

	// Ascending children for the nudge; the scanned one is never a candidate.
	private static final UUID C1 = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID C2 = UUID.fromString("00000000-0000-0000-0000-0000000000c2");
	private static final UUID SCANNED = UUID.fromString("00000000-0000-0000-0000-0000000000c3");
	private final UUID product = UUID.randomUUID();

	@Test
	void t1346_theNudgeRunsOnAfterCommitOnly_inUuidOrder() {
		when(touch.findSettledUnscannedAmong(List.of(C1, C2))).thenReturn(List.of(C1, C2));
		when(touch.tryNudgeChild(any())).thenReturn(true);
		long before = childNudges();
		List<TransactionSynchronization> syncs = inTransaction(() -> nudge(C2, SCANNED, C1));
		verifyNoInteractions(touch);
		syncs.forEach(TransactionSynchronization::afterCommit);
		InOrder order = inOrder(touch);
		order.verify(touch).findSettledUnscannedAmong(List.of(C1, C2));
		order.verify(touch).tryNudgeChild(C1);
		order.verify(touch).tryNudgeChild(C2);
		assertEquals(before + 2, childNudges());
		assertTrue(recentChildNudges().keySet().containsAll(Set.of(C1, C2)), "both children are recorded");
		assertEquals(2, nudgeLines().size(), String.valueOf(messages(computeLog.events)));
	}

	@Test
	void t1346_aRollbackNudgesNothing() {
		List<TransactionSynchronization> syncs = inTransaction(() -> nudge(C1, C2));
		syncs.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
		verifyNoInteractions(touch);
	}

	@Test
	void t1346_withoutATransactionTheNudgeRunsAtOnce() {
		when(touch.findSettledUnscannedAmong(List.of(C1, C2))).thenReturn(List.of(C1, C2));
		when(touch.tryNudgeChild(any())).thenReturn(true);
		nudge(C1, C2, SCANNED);
		verify(touch).tryNudgeChild(C1);
		verify(touch).tryNudgeChild(C2);
	}

	@Test
	void t1346_aFailedTouchIsLogged_andTheNextChildIsStillNudged() {
		when(touch.findSettledUnscannedAmong(List.of(C1, C2))).thenReturn(List.of(C1, C2));
		when(touch.tryNudgeChild(C1)).thenThrow(new IllegalStateException("touch failed"));
		when(touch.tryNudgeChild(C2)).thenReturn(true);
		long before = childNudges();
		List<TransactionSynchronization> syncs = inTransaction(() -> nudge(C1, C2));
		assertDoesNotThrow(() -> syncs.forEach(TransactionSynchronization::afterCommit));
		verify(touch).tryNudgeChild(C2);
		assertEquals(before + 1, childNudges());
		List<LogEvent> errors = errors();
		assertEquals(1, errors.size(), "one ERROR line: " + messages(errors));
		assertTrue(errors.get(0).getMessage().getFormattedMessage().contains(C1.toString()));
		assertNotNull(errors.get(0).getThrown());
		assertFalse(recentChildNudges().containsKey(C1), "a failed nudge records nothing");
	}

	@Test
	void t1346_aChildNudgedTenMinutesAgoIsNotACandidate() {
		recentChildNudges().put(C1, Instant.now().minus(Duration.ofMinutes(10)));
		when(touch.findSettledUnscannedAmong(List.of(C2))).thenReturn(List.of(C2));
		when(touch.tryNudgeChild(any())).thenReturn(true);
		nudge(C1, C2);
		verify(touch).findSettledUnscannedAmong(List.of(C2));
		verify(touch, never()).tryNudgeChild(C1);
	}

	@Test
	void t1346_whenEveryCandidateWasNudgedWithinTheHour_nothingIsRegistered() {
		recentChildNudges().put(C1, Instant.now().minus(Duration.ofMinutes(10)));
		List<TransactionSynchronization> syncs = inTransaction(() -> nudge(C1));
		assertTrue(syncs.isEmpty(), "no synchronization registered");
		verifyNoInteractions(touch);
	}

	@Test
	void t1346_aChildNudgedTwoHoursAgoIsNudgedAgain() {
		recentChildNudges().put(C1, Instant.now().minus(Duration.ofHours(2)));
		when(touch.findSettledUnscannedAmong(List.of(C1))).thenReturn(List.of(C1));
		when(touch.tryNudgeChild(C1)).thenReturn(true);
		long before = childNudges();
		nudge(C1);
		verify(touch).tryNudgeChild(C1);
		assertEquals(before + 1, childNudges());
	}

	@Test
	void t1346_aLockedChildCountsNothing_andRecordsNothing() {
		when(touch.findSettledUnscannedAmong(List.of(C1))).thenReturn(List.of(C1));
		when(touch.tryNudgeChild(C1)).thenReturn(false);
		long before = childNudges();
		nudge(C1);
		assertEquals(before, childNudges());
		assertTrue(nudgeLines().isEmpty(), String.valueOf(messages(computeLog.events)));
		assertFalse(recentChildNudges().containsKey(C1));
	}

	// ---- helpers ----

	private void push() {
		ReleaseData rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", child);
		ReflectionTestUtils.setField(rd, "org", org);
		ReflectionTestUtils.invokeMethod(service, "markContainingProductsStale", rd);
	}

	/** The product's nudge over {@code children}; {@link #SCANNED} carries firstScanned, the others do not. */
	private void nudge(UUID... children) {
		ReleaseData p = new ReleaseData();
		ReflectionTestUtils.setField(p, "uuid", product);
		ReflectionTestUtils.setField(p, "org", org);
		List<ReleaseData> scanned = new ArrayList<>();
		for (UUID c : children) {
			ReleaseData rd = new ReleaseData();
			ReflectionTestUtils.setField(rd, "uuid", c);
			ReflectionTestUtils.setField(rd, "org", org);
			ReleaseMetricsDto m = new ReleaseMetricsDto();
			if (SCANNED.equals(c)) m.setFirstScanned(ZonedDateTime.now());
			rd.setMetrics(m);
			scanned.add(rd);
		}
		ReflectionTestUtils.invokeMethod(service, "nudgeSettledUnscannedChildren", p, scanned);
	}

	/** Runs {@code body} with a synchronization active and returns what it registered. */
	private static List<TransactionSynchronization> inTransaction(Runnable body) {
		TransactionSynchronizationManager.initSynchronization();
		try {
			body.run();
			return List.copyOf(TransactionSynchronizationManager.getSynchronizations());
		} finally {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	private long childNudges() {
		return ((AtomicLong) ReflectionTestUtils.getField(service, "childNudges")).get();
	}

	@SuppressWarnings("unchecked")
	private Map<UUID, Instant> recentChildNudges() {
		return (Map<UUID, Instant>) ReflectionTestUtils.getField(service, "recentChildNudges");
	}

	@SuppressWarnings("unchecked")
	private Set<UUID> pendingProductPushes() {
		return (Set<UUID>) ReflectionTestUtils.getField(service, "pendingProductPushes");
	}

	private List<LogEvent> errors() {
		synchronized (computeLog.events) {
			return computeLog.events.stream().filter(e -> e.getLevel() == Level.ERROR).collect(Collectors.toList());
		}
	}

	private List<String> nudgeLines() {
		synchronized (computeLog.events) {
			return computeLog.events.stream()
					.filter(e -> e.getLevel() == Level.INFO)
					.map(e -> e.getMessage().getFormattedMessage())
					.filter(m -> m.contains("[METRICS-NUDGE]") && m.contains(product.toString()))
					.collect(Collectors.toList());
		}
	}

	private static List<String> messages(List<LogEvent> events) {
		synchronized (events) {
			return events.stream().map(e -> e.getMessage().getFormattedMessage()).collect(Collectors.toList());
		}
	}

	/** Minimal in-memory appender, as in ProductChildNudgeIntegrationTest. */
	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new LinkedList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	private static Logger computeLogger() {
		return (Logger) LogManager.getLogger(ReleaseMetricsComputeService.class);
	}
}
