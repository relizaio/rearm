/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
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
 * TPF-217 design row T-429 (calls moved to the batch entry by TPF-226): the seams of {@link VulnAnalysisRecomputeDispatcher}, each in isolation,
 * with mocks of the update service and of the transaction manager and the thread's synchronization
 * state set by the test. No Spring context.
 */
class VulnAnalysisRecomputeDispatcherTest {

	private VulnAnalysisUpdateService updateService;
	private PlatformTransactionManager txManager;
	private VulnAnalysisRecomputeDispatcher dispatcher;

	/** A callback of the test's own, standing for the writer's other callbacks. */
	private static final class Recorder implements TransactionSynchronization {
		int afterCommit;

		@Override
		public void afterCommit() {
			afterCommit++;
		}
	}

	@BeforeEach
	void setUp() {
		updateService = mock(VulnAnalysisUpdateService.class);
		txManager = mock(PlatformTransactionManager.class);
		dispatcher = new VulnAnalysisRecomputeDispatcher();
		ReflectionTestUtils.setField(dispatcher, "vulnAnalysisUpdateService", updateService);
		ReflectionTestUtils.setField(dispatcher, "transactionManager", txManager);
	}

	@AfterEach
	void clearThread() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
		TransactionSynchronizationManager.setActualTransactionActive(false);
	}

	private static VulnAnalysisData analysis() {
		UUID release = UUID.randomUUID();
		return VulnAnalysisData.createVulnAnalysisData(UUID.randomUUID(), "pkg:npm/tpf217@1.0.0", null,
				LocationType.PURL, "CVE-2099-217", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE,
				release, release, null, null, AnalysisState.EXPLOITABLE, null, "tpf217", WhoUpdated.getTestWhoUpdated());
	}

	/** The callbacks on the thread that are not {@code own}: the dispatcher's registrations. */
	private static List<TransactionSynchronization> registeredBesides(TransactionSynchronization own) {
		return TransactionSynchronizationManager.getSynchronizations().stream().filter(s -> s != own).toList();
	}

	/** (a) No synchronization: the hand-off happens before analysisWritten returns; no transaction is asked for. */
	@Test
	void a_withoutASynchronizationTheHandOffIsImmediate() {
		VulnAnalysisData va = analysis();

		dispatcher.analysisWritten(va);

		verify(updateService).processVulnAnalysisUpdates(List.of(va));
		verifyNoInteractions(txManager);
	}

	/** (b) A synchronization is active: nothing until afterCommit, then one; a rollback alone gives none. */
	@Test
	void b_withASynchronizationTheHandOffWaitsForTheCommit() {
		VulnAnalysisData va = analysis();
		TransactionSynchronizationManager.initSynchronization();

		dispatcher.analysisWritten(va);

		verifyNoInteractions(updateService);
		List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
		assertEquals(1, registered.size());
		registered.forEach(s -> s.beforeCommit(false));
		registered.forEach(s -> s.beforeCompletion());
		verifyNoInteractions(updateService);
		registered.forEach(TransactionSynchronization::afterCommit);
		verify(updateService, times(1)).processVulnAnalysisUpdates(List.of(va));
		registered.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
		verify(updateService, times(1)).processVulnAnalysisUpdates(List.of(va));
		TransactionSynchronizationManager.clearSynchronization();

		VulnAnalysisData rolledBack = analysis();
		TransactionSynchronizationManager.initSynchronization();
		dispatcher.analysisWritten(rolledBack);
		TransactionSynchronizationManager.getSynchronizations()
				.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
		verify(updateService, never()).processVulnAnalysisUpdates(List.of(rolledBack));
	}

	/**
	 * (c) An actual transaction is bound at the hand-off: the manager is asked for a NOT_SUPPORTED scope
	 * and the call happens inside it. This mock suspends nothing, so the thread's list still holds the
	 * test's callback during the call (a list that is not empty is not cleared) and afterwards.
	 */
	@Test
	void c_aBoundTransactionIsDetachedWithNotSupported() {
		VulnAnalysisData va = analysis();
		TransactionSynchronizationManager.initSynchronization();
		Recorder own = new Recorder();
		TransactionSynchronizationManager.registerSynchronization(own);
		TransactionSynchronizationManager.setActualTransactionActive(true);
		dispatcher.analysisWritten(va);
		List<TransactionSynchronization> registered = registeredBesides(own);
		assertEquals(1, registered.size());
		TransactionStatus scope = new SimpleTransactionStatus(false);
		when(txManager.getTransaction(any())).thenReturn(scope);
		List<Boolean> activeDuring = new ArrayList<>();
		List<Boolean> ownDuring = new ArrayList<>();
		doAnswer(inv -> {
			activeDuring.add(TransactionSynchronizationManager.isSynchronizationActive());
			ownDuring.add(TransactionSynchronizationManager.getSynchronizations().contains(own));
			return null;
		}).when(updateService).processVulnAnalysisUpdates(List.of(va));

		registered.get(0).afterCommit();

		ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
		InOrder order = inOrder(txManager, updateService);
		order.verify(txManager).getTransaction(definition.capture());
		order.verify(updateService).processVulnAnalysisUpdates(List.of(va));
		order.verify(txManager).commit(scope);
		assertEquals(TransactionDefinition.PROPAGATION_NOT_SUPPORTED, definition.getValue().getPropagationBehavior());
		assertEquals(List.of(true), activeDuring, "a list that is not empty stays active");
		assertEquals(List.of(true), ownDuring, "the test's callback was not dropped");
		assertTrue(TransactionSynchronizationManager.getSynchronizations().contains(own), "and is there afterwards");
		assertEquals(2, TransactionSynchronizationManager.getSynchronizations().size());
	}

	/** (d) The update service throws at the hand-off: nothing propagates, in either branch. */
	@Test
	void d_aHandOffThatThrowsDoesNotPropagate() {
		doThrow(new IllegalStateException("tpf217 hand-off")).when(updateService).processVulnAnalysisUpdates(any());

		dispatcher.analysisWritten(analysis());

		TransactionSynchronizationManager.initSynchronization();
		dispatcher.analysisWritten(analysis());
		TransactionSynchronizationManager.setActualTransactionActive(true);
		when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus(false));
		TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
		verify(updateService, times(2)).processVulnAnalysisUpdates(any());
	}

	/**
	 * (e) The mock manager does for the scope what the real one does: getTransaction takes the thread's
	 * callbacks away and leaves a new, empty synchronization; commit and rollback record whether a
	 * synchronization is active and empty, then put the callbacks back. During the call no
	 * synchronization is active; at the completion of the scope an empty one is, also when the call
	 * throws; the test's callbacks are back afterwards.
	 */
	@Test
	void e_theScopesOwnEmptySynchronizationIsOffDuringTheCallAndBackForTheCompletion() {
		TransactionSynchronizationManager.initSynchronization();
		Recorder own = new Recorder();
		TransactionSynchronizationManager.registerSynchronization(own);
		TransactionSynchronizationManager.setActualTransactionActive(true);
		List<TransactionSynchronization> suspended = new ArrayList<>();
		List<Boolean> emptyAtCompletion = new ArrayList<>();
		when(txManager.getTransaction(any())).thenAnswer(inv -> {
			suspended.clear();
			suspended.addAll(TransactionSynchronizationManager.getSynchronizations());
			TransactionSynchronizationManager.clearSynchronization();
			TransactionSynchronizationManager.setActualTransactionActive(false);
			TransactionSynchronizationManager.initSynchronization();
			return new SimpleTransactionStatus(false);
		});
		doAnswer(inv -> {
			emptyAtCompletion.add(TransactionSynchronizationManager.isSynchronizationActive()
					&& TransactionSynchronizationManager.getSynchronizations().isEmpty());
			TransactionSynchronizationManager.clearSynchronization();
			TransactionSynchronizationManager.setActualTransactionActive(true);
			TransactionSynchronizationManager.initSynchronization();
			suspended.forEach(TransactionSynchronizationManager::registerSynchronization);
			return null;
		}).when(txManager).commit(any());
		doAnswer(inv -> {
			emptyAtCompletion.add(TransactionSynchronizationManager.isSynchronizationActive()
					&& TransactionSynchronizationManager.getSynchronizations().isEmpty());
			TransactionSynchronizationManager.clearSynchronization();
			TransactionSynchronizationManager.setActualTransactionActive(true);
			TransactionSynchronizationManager.initSynchronization();
			suspended.forEach(TransactionSynchronizationManager::registerSynchronization);
			return null;
		}).when(txManager).rollback(any());
		List<Boolean> activeDuring = new ArrayList<>();
		VulnAnalysisData ok = analysis();
		VulnAnalysisData failing = analysis();
		doAnswer(inv -> {
			activeDuring.add(TransactionSynchronizationManager.isSynchronizationActive());
			return null;
		}).when(updateService).processVulnAnalysisUpdates(List.of(ok));
		doAnswer(inv -> {
			activeDuring.add(TransactionSynchronizationManager.isSynchronizationActive());
			throw new IllegalStateException("tpf217 hand-off");
		}).when(updateService).processVulnAnalysisUpdates(List.of(failing));

		// one transaction each (TPF-226: the writes of one transaction share one hand-off)
		dispatcher.analysisWritten(ok);
		List<TransactionSynchronization> registeredOk = registeredBesides(own);
		assertEquals(1, registeredOk.size());
		registeredOk.get(0).afterCommit();
		List<TransactionSynchronization> afterOk = TransactionSynchronizationManager.getSynchronizations();
		assertTrue(afterOk.contains(own) && afterOk.containsAll(registeredOk) && 2 == afterOk.size(),
				"the first transaction's callbacks are back: " + afterOk);
		TransactionSynchronizationManager.clearSynchronization();
		TransactionSynchronizationManager.initSynchronization();
		TransactionSynchronizationManager.registerSynchronization(own);
		dispatcher.analysisWritten(failing);
		List<TransactionSynchronization> registered = registeredBesides(own);
		assertEquals(1, registered.size());
		registered.get(0).afterCommit();

		assertEquals(List.of(false, false), activeDuring, "no synchronization during either call");
		assertEquals(List.of(true, true), emptyAtCompletion, "an empty one at each completion");
		verify(txManager).commit(any());
		verify(txManager).rollback(any());
		List<TransactionSynchronization> after = TransactionSynchronizationManager.getSynchronizations();
		assertTrue(after.contains(own), "the test's callback is back");
		assertTrue(after.containsAll(registered), "and so is the dispatcher's own registration");
		assertEquals(2, after.size());
		assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
		assertFalse(own.afterCommit > 0, "the test's callback was never run by the dispatcher");
	}
}
