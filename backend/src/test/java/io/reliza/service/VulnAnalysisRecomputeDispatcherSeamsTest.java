/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;

/**
 * TPF-217 mutation round: the seams of {@link VulnAnalysisRecomputeDispatcher} that T-429 leaves
 * open, each asked on its own with mocks of the update service and of the transaction manager and
 * the thread's state set by the test: the line a failed hand-off writes (level, once, words, the
 * identifiers and nothing else, the throwable), what the one catch lets through, the two conditions
 * of the detach asked apart, and what the scope keeps while the call runs. No Spring context.
 */
class VulnAnalysisRecomputeDispatcherSeamsTest {

	private static final String LINE_START = "The recompute after the analysis write could not be handed off; ";

	private VulnAnalysisUpdateService updateService;
	private PlatformTransactionManager txManager;
	private VulnAnalysisRecomputeDispatcher dispatcher;
	private Logger dispatcherLog;
	private CapturingAppender logged;
	private Level loggerLevel;

	/** In-memory appender on the dispatcher's own logger. */
	private static final class CapturingAppender extends AbstractAppender {
		final List<LogEvent> list = Collections.synchronizedList(new ArrayList<>());

		CapturingAppender() {
			super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY);
		}

		@Override
		public void append(LogEvent event) {
			list.add(event.toImmutable());
		}
	}

	/** The first appender added to a logger is not seen by the class's own logger: add and remove one first. */
	@BeforeAll
	static void startLogging() {
		Logger logger = (Logger) LogManager.getLogger(VulnAnalysisRecomputeDispatcher.class);
		CapturingAppender warmUp = new CapturingAppender();
		warmUp.start();
		logger.addAppender(warmUp);
		logger.removeAppender(warmUp);
		warmUp.stop();
	}

	@BeforeEach
	void setUp() {
		updateService = mock(VulnAnalysisUpdateService.class);
		txManager = mock(PlatformTransactionManager.class);
		dispatcher = new VulnAnalysisRecomputeDispatcher();
		ReflectionTestUtils.setField(dispatcher, "vulnAnalysisUpdateService", updateService);
		ReflectionTestUtils.setField(dispatcher, "transactionManager", txManager);
		dispatcherLog = (Logger) LogManager.getLogger(VulnAnalysisRecomputeDispatcher.class);
		logged = new CapturingAppender();
		logged.start();
		loggerLevel = dispatcherLog.getLevel();
		dispatcherLog.setLevel(Level.ALL);
		dispatcherLog.addAppender(logged);
		// FDAW-312 (design 3.4.1b): the build logs tests at WARN; show that this capture receives TRACE events
		// (Level.ALL, set above) before any test asserts that a line is absent. The canary is dropped again.
		String canary = "fdaw312-canary-" + UUID.randomUUID();
		LogManager.getLogger(VulnAnalysisRecomputeDispatcher.class).trace(canary);
		assertTrue(logged.list.removeIf(e -> canary.equals(e.getMessage().getFormattedMessage())),
				"no TRACE event reaches the capture on VulnAnalysisRecomputeDispatcher");
	}

	@AfterEach
	void clearThread() {
		dispatcherLog.removeAppender(logged);
		logged.stop();
		dispatcherLog.setLevel(loggerLevel);
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
		TransactionSynchronizationManager.setActualTransactionActive(false);
		TransactionSynchronizationManager.setCurrentTransactionName(null);
	}

	/** An analysis whose identifiers all differ: org, uuid, scope uuid, release and branch. */
	private static VulnAnalysisData analysis() {
		return VulnAnalysisData.createVulnAnalysisData(UUID.randomUUID(), "pkg:npm/seams217@1.0.0", null,
				LocationType.PURL, "CVE-2099-SEAMS", List.of(), FindingType.VULNERABILITY, AnalysisScope.BRANCH,
				UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, AnalysisState.EXPLOITABLE, null,
				"seams217-details-text", WhoUpdated.getTestWhoUpdated());
	}

	/** The thread as a writer's open transaction leaves it: a synchronization and an actual transaction. */
	private static void openTransaction() {
		TransactionSynchronizationManager.initSynchronization();
		TransactionSynchronizationManager.setActualTransactionActive(true);
	}

	/** Runs the callbacks the dispatcher registered, as the commit does. */
	private static void commit() {
		new ArrayList<>(TransactionSynchronizationManager.getSynchronizations())
				.forEach(TransactionSynchronization::afterCommit);
	}

	private void assertOneErrorLine(VulnAnalysisData va, String thrown) {
		assertEquals(1, logged.list.size(), "one line, once: " + logged.list);
		LogEvent line = logged.list.get(0);
		assertEquals(Level.ERROR, line.getLevel());
		String text = line.getMessage().getFormattedMessage();
		assertEquals(LINE_START + "analysis=" + va.getUuid() + " scope=BRANCH scopeUuid=" + va.getScopeUuid(), text);
		assertTrue(line.getThrown() != null, "the throwable is attached");
		assertEquals(thrown, line.getThrown().getMessage());
		for (String content : List.of(va.getOrg().toString(), va.getRelease().toString(), va.getBranch().toString(),
				"CVE-2099-SEAMS", "seams217")) {
			assertFalse(text.contains(content), "no other content of the analysis in the line: " + content);
		}
	}

	/** The line of a hand-off that throws with no transaction around the write. */
	@Test
	void aFailedImmediateHandOffIsLoggedOnceAtErrorWithItsIdentifiers() {
		VulnAnalysisData va = analysis();
		doThrow(new TaskRejectedException("seams217 immediate")).when(updateService).processVulnAnalysisUpdates(List.of(va));

		assertDoesNotThrow(() -> dispatcher.analysisWritten(va));

		assertOneErrorLine(va, "seams217 immediate");
	}

	/** The same line, from the after-commit callback and from inside the detached scope. */
	@Test
	void aFailedHandOffAfterTheCommitIsLoggedOnceAtErrorWithItsIdentifiers() {
		VulnAnalysisData va = analysis();
		doThrow(new IllegalArgumentException("seams217 after commit")).when(updateService).processVulnAnalysisUpdates(List.of(va));
		openTransaction();
		when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus(false));
		dispatcher.analysisWritten(va);
		assertEquals(0, logged.list.size(), "nothing is logged before the commit");

		assertDoesNotThrow(VulnAnalysisRecomputeDispatcherSeamsTest::commit);

		assertOneErrorLine(va, "seams217 after commit");
	}

	/** A failure of the detach itself is the same kind of failure: contained and logged. */
	@Test
	void aFailureOfTheScopeItselfIsLoggedLikeAFailedHandOff() {
		VulnAnalysisData va = analysis();
		openTransaction();
		when(txManager.getTransaction(any())).thenThrow(new IllegalStateException("seams217 scope"));
		dispatcher.analysisWritten(va);

		assertDoesNotThrow(VulnAnalysisRecomputeDispatcherSeamsTest::commit);

		verify(updateService, never()).processVulnAnalysisUpdates(any());
		assertOneErrorLine(va, "seams217 scope");
	}

	/**
	 * A failing hand-off does not stop the callbacks after it, nor the next hand-off. TPF-226: the
	 * writes of one transaction share one hand-off, so the next one is another transaction's.
	 */
	@Test
	void aFailedHandOffDoesNotStopTheNextOne() {
		VulnAnalysisData first = analysis();
		VulnAnalysisData second = analysis();
		doThrow(new IllegalStateException("seams217 first")).when(updateService)
				.processVulnAnalysisUpdates(List.of(first));
		openTransaction();
		when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus(false));
		dispatcher.analysisWritten(first);
		int[] after = new int[1];
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				after[0]++;
			}
		});

		assertDoesNotThrow(VulnAnalysisRecomputeDispatcherSeamsTest::commit);
		assertEquals(1, after[0], "the callback registered after the failed hand-off ran");
		TransactionSynchronizationManager.clearSynchronization();
		openTransaction();
		dispatcher.analysisWritten(second);
		assertDoesNotThrow(VulnAnalysisRecomputeDispatcherSeamsTest::commit);

		InOrder order = inOrder(updateService);
		order.verify(updateService).processVulnAnalysisUpdates(List.of(first));
		order.verify(updateService).processVulnAnalysisUpdates(List.of(second));
		assertEquals(1, logged.list.size(), "only the failed one is logged");
	}

	/** The one catch is for runtime exceptions: an Error and a checked exception thrown in a sneaky way go through. */
	@Test
	void anErrorAndACheckedExceptionAreNotSwallowed() {
		VulnAnalysisData asError = analysis();
		VulnAnalysisData asChecked = analysis();
		doThrow(new AssertionError("seams217 error")).when(updateService).processVulnAnalysisUpdates(List.of(asError));
		doAnswer(inv -> {
			throw SeamsHelper.<RuntimeException>sneaky(new IOException("seams217 checked"));
		}).when(updateService).processVulnAnalysisUpdates(List.of(asChecked));

		AssertionError error = assertThrows(AssertionError.class, () -> dispatcher.analysisWritten(asError));
		IOException checked = assertThrows(IOException.class, () -> dispatcher.analysisWritten(asChecked));

		assertEquals("seams217 error", error.getMessage());
		assertEquals("seams217 checked", checked.getMessage());
		assertEquals(0, logged.list.size(), "neither is a hand-off failure the dispatcher logs");
	}

	/** Throws any throwable without declaring it. */
	private static final class SeamsHelper {
		@SuppressWarnings("unchecked")
		static <E extends Throwable> E sneaky(Throwable t) throws E {
			throw (E) t;
		}
	}

	/**
	 * A synchronization is active and no actual transaction is bound (a scope that does not run in a
	 * transaction): nothing is suspended, the call is made as it is, the manager is not asked.
	 */
	@Test
	void aSynchronizationWithoutAnActualTransactionIsNotDetached() {
		VulnAnalysisData va = analysis();
		TransactionSynchronizationManager.initSynchronization();
		dispatcher.analysisWritten(va);
		verifyNoInteractions(updateService);

		commit();

		verify(updateService, times(1)).processVulnAnalysisUpdates(List.of(va));
		verifyNoInteractions(txManager);
	}

	/**
	 * An actual transaction is bound and no synchronization is active: the hand-off is at once and
	 * still made in the NOT_SUPPORTED scope, so the bound transaction is suspended around the call.
	 */
	@Test
	void anActualTransactionWithoutASynchronizationIsDetached() {
		VulnAnalysisData va = analysis();
		TransactionSynchronizationManager.setActualTransactionActive(true);
		SimpleTransactionStatus scope = new SimpleTransactionStatus(false);
		when(txManager.getTransaction(any())).thenReturn(scope);

		dispatcher.analysisWritten(va);

		ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
		InOrder order = inOrder(txManager, updateService);
		order.verify(txManager).getTransaction(definition.capture());
		order.verify(updateService).processVulnAnalysisUpdates(List.of(va));
		order.verify(txManager).commit(scope);
		assertEquals(TransactionDefinition.PROPAGATION_NOT_SUPPORTED, definition.getValue().getPropagationBehavior());
	}

	/**
	 * A manager whose scope carries no synchronization (the manager is set to synchronize on actual
	 * transactions only): the scope is not asked about a list it does not have, and the call is made.
	 */
	@Test
	void aScopeWithoutASynchronizationStillGetsTheCall() {
		VulnAnalysisData va = analysis();
		openTransaction();
		List<TransactionSynchronization> suspended = new ArrayList<>();
		when(txManager.getTransaction(any())).thenAnswer(inv -> {
			suspended.addAll(TransactionSynchronizationManager.getSynchronizations());
			TransactionSynchronizationManager.clearSynchronization();
			TransactionSynchronizationManager.setActualTransactionActive(false);
			return new SimpleTransactionStatus(false);
		});
		doAnswer(inv -> {
			TransactionSynchronizationManager.setActualTransactionActive(true);
			TransactionSynchronizationManager.initSynchronization();
			suspended.forEach(TransactionSynchronizationManager::registerSynchronization);
			return null;
		}).when(txManager).commit(any());
		dispatcher.analysisWritten(va);

		commit();

		verify(updateService, times(1)).processVulnAnalysisUpdates(List.of(va));
		assertEquals(0, logged.list.size(), "nothing failed: " + logged.list);
	}

	/**
	 * The scope's own characteristics are the manager's: its transaction name is still there during
	 * the call, and the scope is completed as it was left, not marked rollback-only.
	 */
	@Test
	void theScopeKeepsTheStateTheManagerGaveItAndIsNotMarkedRollbackOnly() {
		VulnAnalysisData va = analysis();
		openTransaction();
		SimpleTransactionStatus scope = new SimpleTransactionStatus(false);
		when(txManager.getTransaction(any())).thenAnswer(inv -> {
			TransactionSynchronizationManager.clearSynchronization();
			TransactionSynchronizationManager.setActualTransactionActive(false);
			TransactionSynchronizationManager.initSynchronization();
			TransactionSynchronizationManager.setCurrentTransactionName("seams217-scope");
			return scope;
		});
		doAnswer(inv -> {
			TransactionSynchronizationManager.clearSynchronization();
			TransactionSynchronizationManager.setCurrentTransactionName(null);
			TransactionSynchronizationManager.setActualTransactionActive(true);
			TransactionSynchronizationManager.initSynchronization();
			return null;
		}).when(txManager).commit(any());
		List<String> nameDuring = new ArrayList<>();
		List<Boolean> rollbackOnlyDuring = new ArrayList<>();
		doAnswer(inv -> {
			nameDuring.add(TransactionSynchronizationManager.getCurrentTransactionName());
			rollbackOnlyDuring.add(scope.isRollbackOnly());
			return null;
		}).when(updateService).processVulnAnalysisUpdates(List.of(va));
		dispatcher.analysisWritten(va);

		commit();

		assertEquals(List.of("seams217-scope"), nameDuring);
		assertEquals(List.of(false), rollbackOnlyDuring);
		assertFalse(scope.isRollbackOnly());
		verify(txManager).commit(scope);
	}
}
