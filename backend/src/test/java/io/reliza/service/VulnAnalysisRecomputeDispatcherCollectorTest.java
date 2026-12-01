/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;

/**
 * TPF-226 (TPF-217 design 3.6): the collector of {@link VulnAnalysisRecomputeDispatcher}, with a mock
 * update service and the thread's synchronization state set by the test. The writes of one
 * transaction are handed off together at its commit, in the order of their first write, a later
 * write of the same analysis replacing the copy; a transaction suspended for another keeps its own
 * collector. No actual transaction is bound here, so the transaction manager is never asked (the
 * detach is T-429's). No Spring context.
 */
class VulnAnalysisRecomputeDispatcherCollectorTest {

	private VulnAnalysisUpdateService updateService;
	private PlatformTransactionManager txManager;
	private VulnAnalysisRecomputeDispatcher dispatcher;

	@BeforeEach
	void setUp() {
		updateService = mock(VulnAnalysisUpdateService.class);
		txManager = mock(PlatformTransactionManager.class);
		dispatcher = dispatcher(updateService);
	}

	private VulnAnalysisRecomputeDispatcher dispatcher(VulnAnalysisUpdateService service) {
		VulnAnalysisRecomputeDispatcher d = new VulnAnalysisRecomputeDispatcher();
		ReflectionTestUtils.setField(d, "vulnAnalysisUpdateService", service);
		ReflectionTestUtils.setField(d, "transactionManager", txManager);
		return d;
	}

	@AfterEach
	void clearThread() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	private static VulnAnalysisData analysis(UUID uuid, AnalysisState state) {
		UUID release = UUID.randomUUID();
		VulnAnalysisData va = VulnAnalysisData.createVulnAnalysisData(UUID.randomUUID(), "pkg:npm/tpf226@1.0.0",
				"pkg:npm/tpf226@1.0.0", LocationType.PURL, "CVE-2099-226", List.of(), FindingType.VULNERABILITY,
				AnalysisScope.RELEASE, release, release, null, null, state, null, "tpf226", WhoUpdated.getTestWhoUpdated());
		ReflectionTestUtils.setField(va, "uuid", uuid);
		return va;
	}

	private static VulnAnalysisData analysis() {
		return analysis(UUID.randomUUID(), AnalysisState.EXPLOITABLE);
	}

	/** Runs every callback on the thread's list as a commit does. */
	private static void commit() {
		new ArrayList<>(TransactionSynchronizationManager.getSynchronizations())
				.forEach(TransactionSynchronization::afterCommit);
	}

	@SuppressWarnings("unchecked")
	private List<List<VulnAnalysisData>> handedOff(int times) {
		ArgumentCaptor<List<VulnAnalysisData>> lists = ArgumentCaptor.forClass(List.class);
		verify(updateService, times(times)).processVulnAnalysisUpdates(lists.capture());
		return lists.getAllValues();
	}

	/** Three writes in one transaction: one registration, nothing before the commit, one hand-off with all three. */
	@Test
	void theWritesOfOneTransactionAreHandedOffTogetherAtItsCommit() {
		TransactionSynchronizationManager.initSynchronization();
		VulnAnalysisData first = analysis();
		VulnAnalysisData second = analysis();
		VulnAnalysisData third = analysis();

		dispatcher.analysisWritten(first);
		dispatcher.analysisWritten(second);
		dispatcher.analysisWritten(third);

		assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size(), "one collector");
		verifyNoInteractions(updateService);
		commit();
		assertEquals(List.of(List.of(first, second, third)), handedOff(1));
		verifyNoInteractions(txManager);
	}

	/** The same analysis written twice: the later copy is handed off, at the place of the first write. */
	@Test
	void aLaterWriteOfTheSameAnalysisReplacesItsCopy() {
		TransactionSynchronizationManager.initSynchronization();
		UUID uuid = UUID.randomUUID();
		VulnAnalysisData triage = analysis(uuid, AnalysisState.IN_TRIAGE);
		VulnAnalysisData other = analysis();
		VulnAnalysisData exploitable = analysis(uuid, AnalysisState.EXPLOITABLE);

		dispatcher.analysisWritten(triage);
		dispatcher.analysisWritten(other);
		dispatcher.analysisWritten(exploitable);
		commit();

		List<VulnAnalysisData> list = handedOff(1).get(0);
		assertEquals(2, list.size());
		assertSame(exploitable, list.get(0), "the later copy, where the first write put it");
		assertSame(other, list.get(1));
	}

	/**
	 * A transaction suspended for another (the list swapped as Spring does for REQUIRES_NEW): the inner
	 * one gets a collector of its own and hands off at its own commit; a write after the resume joins
	 * the outer one's.
	 */
	@Test
	void anInnerTransactionHasItsOwnCollector() {
		TransactionSynchronizationManager.initSynchronization();
		VulnAnalysisData outerFirst = analysis();
		VulnAnalysisData inner = analysis();
		VulnAnalysisData outerSecond = analysis();
		dispatcher.analysisWritten(outerFirst);
		List<TransactionSynchronization> suspended = TransactionSynchronizationManager.getSynchronizations();
		TransactionSynchronizationManager.clearSynchronization();
		TransactionSynchronizationManager.initSynchronization();

		dispatcher.analysisWritten(inner);
		assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
		commit();
		assertEquals(List.of(List.of(inner)), handedOff(1), "the inner one at its own commit");
		TransactionSynchronizationManager.clearSynchronization();
		TransactionSynchronizationManager.initSynchronization();
		suspended.forEach(TransactionSynchronizationManager::registerSynchronization);
		dispatcher.analysisWritten(outerSecond);
		assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size(), "joined the outer collector");
		commit();

		List<List<VulnAnalysisData>> lists = handedOff(2);
		assertEquals(List.of(outerFirst, outerSecond), lists.get(1));
	}

	/** Another dispatcher's collector on the same list is not joined. */
	@Test
	void aCollectorIsTheDispatchersOwn() {
		VulnAnalysisUpdateService otherService = mock(VulnAnalysisUpdateService.class);
		VulnAnalysisRecomputeDispatcher other = dispatcher(otherService);
		TransactionSynchronizationManager.initSynchronization();
		VulnAnalysisData mine = analysis();
		VulnAnalysisData theirs = analysis();

		dispatcher.analysisWritten(mine);
		other.analysisWritten(theirs);
		commit();

		assertEquals(2, TransactionSynchronizationManager.getSynchronizations().size());
		assertEquals(List.of(List.of(mine)), handedOff(1));
		verify(otherService).processVulnAnalysisUpdates(List.of(theirs));
	}

	/** Without a synchronization every write is handed off at once, with a list of one. */
	@Test
	void withoutASynchronizationEachWriteIsHandedOffAtOnce() {
		VulnAnalysisData first = analysis();
		VulnAnalysisData second = analysis();

		dispatcher.analysisWritten(first);
		verify(updateService).processVulnAnalysisUpdates(List.of(first));
		dispatcher.analysisWritten(second);

		assertEquals(List.of(List.of(first), List.of(second)), handedOff(2));
		verify(updateService, times(2)).processVulnAnalysisUpdates(any());
	}

	/** The failure line names each analysis by its identifiers, at most 20, and counts the rest. */
	@Test
	void theFailureLineNamesAtMostTwentyAnalysesAndCountsTheRest() {
		VulnAnalysisData a = analysis();
		VulnAnalysisData b = analysis();
		assertEquals("analysis=" + a.getUuid() + " scope=RELEASE scopeUuid=" + a.getScopeUuid() + ", analysis="
				+ b.getUuid() + " scope=RELEASE scopeUuid=" + b.getScopeUuid(),
				VulnAnalysisRecomputeDispatcher.identifiers(List.of(a, b)));

		List<VulnAnalysisData> many = IntStream.range(0, 25).mapToObj(i -> analysis()).toList();
		String line = VulnAnalysisRecomputeDispatcher.identifiers(many);
		for (int i = 0; i < 20; i++) {
			assertTrue(line.contains("analysis=" + many.get(i).getUuid()), "named: " + i);
		}
		for (int i = 20; i < 25; i++) {
			assertFalse(line.contains(many.get(i).getUuid().toString()), "counted, not named: " + i);
		}
		assertTrue(line.endsWith(" and 5 more of 25 analyses"), line);
		List<VulnAnalysisData> twenty = many.subList(0, 20);
		assertFalse(VulnAnalysisRecomputeDispatcher.identifiers(twenty).contains("more"), "twenty are all named");
	}
}
