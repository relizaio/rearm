/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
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
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentTaskData;
import io.reliza.repositories.AgentTaskRepository;
import io.reliza.ws.App;

/**
 * Concurrent grants of the same-agent allowance (task TPF-391, tester item F-1): each caller has already loaded the
 * task into its persistence context, as the resolver does through the org check with open-in-view on, and then all
 * start together. The grant runs under the task lock on the re-read task: exactly one succeeds, the others get the
 * "already allowed" refusal, the task keeps one ALLOW_SAME_AGENT row and the board gets one INFO event.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentGrantRaceTest extends AgentSameAgentRuleTestBase {

	@Autowired AgentTaskRepository taskRepository;
	@Autowired PlatformTransactionManager transactionManager;

	private static final int CALLERS = 3;

	private boolean grant(AgentTaskData t, SRig r, CyclicBarrier loaded) {
		try {
			taskRepository.findById(t.getUuid()).orElseThrow();
			loaded.await(20, TimeUnit.SECONDS);
			agentTaskService.allowSameAgent(t.getUuid(), "more testing", seatActor(r),
					new AgentTaskService.Confirmer(r.c().agentUuid(), null), WU);
			return true;
		} catch (RelizaException e) {
			return false;
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	public void threeGrantsAtOnceWriteOneAllowanceAndOneEvent() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		int events = eventCount(r);
		CyclicBarrier loaded = new CyclicBarrier(CALLERS);
		ExecutorService pool = Executors.newFixedThreadPool(CALLERS);
		try {
			List<Future<Boolean>> results = new ArrayList<>();
			for (int i = 0; i < CALLERS; i++) {
				Callable<Boolean> call = () -> {
					// a refused grant marks the caller's transaction rollback-only, as the resolver's does: that is a refusal here
					try {
						return new TransactionTemplate(transactionManager).execute(s -> grant(t, r, loaded));
					} catch (UnexpectedRollbackException e) {
						return false;
					}
				};
				results.add(pool.submit(call));
			}

			int granted = 0;
			for (Future<Boolean> f : results) {
				if (f.get(60, TimeUnit.SECONDS)) granted++;
			}
			assertEquals(1, granted, "exactly one grant succeeds");
		} finally {
			pool.shutdownNow();
		}
		assertEquals(1, allowRows(t), "one ALLOW_SAME_AGENT row");
		assertEquals(events + 1, eventCount(r), "one INFO event");
	}
}
