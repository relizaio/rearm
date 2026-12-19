/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentSessionData;
import io.reliza.model.AgentTask;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.HoldLevel;
import io.reliza.model.AgentTaskData.TaskStatus;
import io.reliza.repositories.AgentTaskRepository;
import io.reliza.ws.App;

/**
 * A writer that locks a task reads it as it is after the lock (task TPF-391, tester items F-1 and F-2), also when its
 * persistence context already holds the task from before. The two-writer tests keep the first writer's transaction open
 * until the second one is seen waiting for the row lock (or has finished without waiting), so the order does not depend
 * on timing.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentTaskLockedReadTest extends AgentSameAgentRuleTestBase {

	@Autowired AgentTaskRepository taskRepository;
	@Autowired PlatformTransactionManager transactionManager;

	/** A write made by a second writer while the first one's transaction is open; it says what it was told. */
	@FunctionalInterface
	private interface Write {
		void run() throws RelizaException;
	}

	private TransactionTemplate newTransaction() {
		TransactionTemplate tx = new TransactionTemplate(transactionManager);
		tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		return tx;
	}

	private static void run(Write write) {
		try {
			write.run();
		} catch (RelizaException e) {
			throw new IllegalStateException(e);
		}
	}

	private boolean aBackendWaitsForALock() {
		return jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
				+ " AND wait_event_type = 'Lock'", Integer.class) > 0;
	}

	/**
	 * The second writer loads the task, then the first one writes it and keeps its transaction open while the second
	 * writes. Returns what the second one was refused with, or "" when it was not refused.
	 */
	private String secondWriterWhileTheFirstHoldsTheTask(AgentTaskData t, Write first, Write second) throws Exception {
		CountDownLatch secondLoaded = new CountDownLatch(1);
		CountDownLatch firstWrote = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<String> loser = pool.submit(() -> {
				StringBuilder refusal = new StringBuilder();
				try {
					newTransaction().executeWithoutResult(s -> {
						// as the resolver's org check does: the context holds the task from before the lock
						taskRepository.findById(t.getUuid()).orElseThrow();
						secondLoaded.countDown();
						await(firstWrote);
						try {
							second.run();
						} catch (RelizaException e) {
							refusal.append(e.getMessage());
						}
					});
				} catch (UnexpectedRollbackException e) {
					// the refused call marked the transaction rollback-only, as the resolver's does
				}
				return refusal.toString();
			});
			Future<?> winner = pool.submit(() -> {
				await(secondLoaded);
				newTransaction().executeWithoutResult(s -> {
					run(first);
					firstWrote.countDown();
					await(release);
				});
			});
			await(firstWrote);
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
			while (!loser.isDone() && !aBackendWaitsForALock() && System.nanoTime() < deadline) Thread.sleep(20);
			release.countDown();
			// a second writer that did not wait has committed first, so the first one's commit is what fails
			assertDoesNotThrow(() -> winner.get(30, TimeUnit.SECONDS), "the first writer's write stands");
			return assertDoesNotThrow(() -> loser.get(30, TimeUnit.SECONDS), "the second writer is refused, not failed");
		} finally {
			release.countDown();
			pool.shutdownNow();
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			assertTrue(latch.await(30, TimeUnit.SECONDS), "the other writer got there");
		} catch (InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	public void aSecondGrantWaitsForTheFirstAndIsToldItIsAlreadyAllowed() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		int events = eventCount(r);
		AgentTaskService.Confirmer seat = new AgentTaskService.Confirmer(r.c().agentUuid(), null);

		String refusal = secondWriterWhileTheFirstHoldsTheTask(t,
				() -> agentTaskService.allowSameAgent(t.getUuid(), "the first grant", seatActor(r), seat, WU),
				() -> agentTaskService.allowSameAgent(t.getUuid(), "the second grant", seatActor(r), seat, WU));

		AgentTaskData after = reload(t);
		AgentTaskData.SameAgentAllowance standing = after.getSameAgentAllowance();
		assertTrue(refusal.startsWith("The same agent is already allowed on " + t.keyOrUuid() + " for tester (by "),
				refusal);
		assertTrue(refusal.endsWith(", " + AgentSameAgentRuleService.words(standing.grantedAt()) + ")"), refusal);
		assertEquals("the first grant", standing.reason(), "the first write is kept");
		assertEquals(1, allowRows(t), "one ALLOW_SAME_AGENT row");
		assertEquals(events + 1, eventCount(r), "one INFO event");
	}

	@Test
	public void aSecondAssignWaitsForTheFirstAndIsRefused() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "coder");
		AgentSessionData other = agentSessionService.initialize(r.org().getUuid(), r.a().agentUuid(),
				r.a().key().getUuid(), "a-second-" + System.nanoTime(), "session", null, null, WU);

		String refusal = secondWriterWhileTheFirstHoldsTheTask(t,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU),
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), other.getUuid(), WU));

		assertEquals("Task " + t.getUuid() + " is ASSIGNED; operation requires [QUEUED]", refusal);
		assertEquals(r.a().sessionUuid(), reload(t).getAssignment().session(), "the first one holds it");
	}

	@Test
	public void theLockedReadReplacesTheCopyThePersistenceContextHeld() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "coder");

		AgentTaskData read = newTransaction().execute(s -> {
			taskRepository.findById(t.getUuid()).orElseThrow();
			newTransaction().executeWithoutResult(other -> run(() -> agentTaskService.hold(t.getUuid(),
					HoldLevel.COORDINATOR, "written by another transaction", seatActor(r), WU)));
			return locked(t);
		});

		assertEquals(TaskStatus.ON_HOLD, read.getStatus());
		assertEquals(reload(t).getStatusHistory(), read.getStatusHistory());
		assertEquals(reload(t).getHold(), read.getHold());
	}

	@Test
	public void theLockedReadKeepsWhatItsOwnTransactionChangedBefore() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "coder");

		AgentTaskData read = newTransaction().execute(s -> {
			AgentTask row = taskRepository.findById(t.getUuid()).orElseThrow();
			Map<String, Object> changed = new HashMap<>(row.getRecordData());
			changed.put("title", "changed and not yet written");
			row.setRecordData(changed);
			return locked(t);
		});

		assertEquals("changed and not yet written", read.getTitle());
		assertEquals("changed and not yet written", reload(t).getTitle());
	}

	private AgentTaskData locked(AgentTaskData t) {
		try {
			return agentTaskService.lockedTask(t.getUuid());
		} catch (RelizaException e) {
			throw new IllegalStateException(e);
		}
	}
}
