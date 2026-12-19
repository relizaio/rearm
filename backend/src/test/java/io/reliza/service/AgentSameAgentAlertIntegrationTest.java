/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskRoleConfigData;
import io.reliza.repositories.AgentTaskRepository;
import io.reliza.service.AgentSameAgentRuleService.Barred;
import io.reliza.service.AgentSameAgentRuleService.NotTaken;
import io.reliza.service.AgentSameAgentRuleService.NotTakenReason;
import io.reliza.ws.App;
import java.util.ArrayList;

/**
 * The ALERT "every active seat of the role is barred" and the read field {@code notTaken} (task TPF-390, built by
 * TPF-391, D8, D10, D11): rows T-5305 to T-5308 and T-5319. The clock is {@code next}'s {@code now}, as the staleness
 * tests drive {@code sweepBoard}.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentAlertIntegrationTest extends AgentSameAgentRuleTestBase {

	@Autowired AgentSameAgentRuleService ruleService;
	@Autowired AgentTaskRepository taskRepository;

	/** T-5305: one alert 15 minutes after the queueing, none before, the same one while it stands, again after 240. */
	@Test
	public void theCoordinatorIsToldOnceAndAgain() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		int revision = taskRepository.findById(t.getUuid()).orElseThrow().getRevision();

		poll(r, r.b(), in(5));
		assertEquals(0, alertsOf(r, t).size());
		poll(r, r.b(), in(16));
		List<String> alerts = alertsOf(r, t);
		assertEquals(1, alerts.size());
		assertTrue(alerts.get(0).contains("tester") && alerts.get(0).contains("allow-same-agent"), alerts.get(0));
		assertFalse(alerts.get(0).contains(r.b().agentUuid().toString()), alerts.get(0));
		assertFalse(alerts.get(0).contains(r.b().sessionUuid().toString()), alerts.get(0));
		poll(r, r.b(), in(17));
		poll(r, r.b(), in(200));
		assertEquals(1, alertsOf(r, t).size());
		poll(r, r.b(), in(257));
		assertEquals(2, alertsOf(r, t).size());

		AgentTaskData after = reload(t);
		assertNotNull(after.getSameAgentAlertedAt());
		assertEquals(revision, taskRepository.findById(t.getUuid()).orElseThrow().getRevision(),
				"the stamp writes no revision");
	}

	/** D8: the alert is judged in the barred seat's own poll, also when that poll offers the seat another task. */
	@Test
	public void aPollThatFindsOtherWorkStillAlertsTheCoordinator() throws Exception {
		SRig r = sameRig();
		AgentTaskData barred = tpf361(r);
		AgentTaskData other = queuedFor(r, "coder");

		var offered = poll(r, r.b(), in(16));

		assertTrue(offered.isPresent(), "the poll found the coder task");
		assertEquals(other.getUuid(), offered.get().task().getUuid());
		assertEquals(1, alertsOf(r, barred).size(), "and the barred task was alerted all the same");
	}

	private int alertsAfter(BiConsumer<SRig, AgentTaskData> variation) throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		variation.accept(r, t);
		poll(r, r.b(), in(16));
		return alertsOf(r, t).size();
	}

	/** T-5306: what an active seat is, so what keeps the alert back and what does not. */
	@Test
	public void anActiveSeatOfAnotherAgentKeepsTheAlertBack() throws Exception {
		assertEquals(0, alertsAfter((r, t) -> polled(r, r.a(), in(6))), "polled, declaring nothing");
		assertEquals(0, alertsAfter((r, t) -> polled(r, r.a(), in(6), "tester")), "polled, declaring tester");
		assertEquals(1, alertsAfter((r, t) -> polled(r, r.a(), in(6), "coder")), "declaring only coder");
		assertEquals(1, alertsAfter((r, t) -> polled(r, r.a(), in(-4), "tester")), "polled 20 minutes ago");
		assertEquals(1, alertsAfter((r, t) -> {
			polled(r, r.a(), in(6), "tester");
			try {
				agentSessionService.close(r.a().sessionUuid(), WU);
			} catch (RelizaException e) {
				throw new IllegalStateException(e);
			}
		}), "closed after polling");
		assertEquals(0, alertsAfter((r, t) -> {
			try {
				AgentTaskData other = queuedFor(r, "tester");
				agentTaskService.assign(other.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
			} catch (RelizaException e) {
				throw new IllegalStateException(e);
			}
		}), "A holds another task in tester");
		assertEquals(1, alertsAfter((r, t) -> { }), "only the coordinator seat is open");
	}

	/** T-5307: a new queued period alerts again; an allowance ends the alerts. */
	@Test
	public void aNewQueuedPeriodAlertsAgainAndAnAllowanceEndsIt() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		poll(r, r.b(), in(16));
		assertEquals(1, alertsOf(r, t).size());
		backdateAlert(t, 60);

		sendAgain(r, t, "tester", "once more");
		poll(r, r.b(), in(10));
		assertEquals(1, alertsOf(r, t).size());
		poll(r, r.b(), in(16));
		assertEquals(2, alertsOf(r, t).size());

		agentTaskService.allowSameAgent(t.getUuid(), "go", seatActor(r),
				new AgentTaskService.Confirmer(r.c().agentUuid(), null), WU);
		poll(r, r.b(), in(300));
		assertEquals(2, alertsOf(r, t).size());
	}

	/** T-5308: one alert from a concurrent pair, and none from the evaluation that is not a real poll. */
	@Test
	public void aConcurrentPairPostsOneAndAnAssignPathPostsNone() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		List<Barred> barred = agentTaskService.barredTasks(List.of(fresh(r)), r.b().agentUuid(), r.b().sessionUuid(), null);
		assertEquals(1, barred.size());
		ZonedDateTime clock = in(16);
		CyclicBarrier gate = new CyclicBarrier(2);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			List<Future<?>> done = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				done.add(pool.submit(() -> {
					gate.await(10, TimeUnit.SECONDS);
					ruleService.alertBarred(barred, clock);
					return null;
				}));
			}
			for (Future<?> f : done) f.get(30, TimeUnit.SECONDS);
		} finally {
			pool.shutdownNow();
		}
		assertEquals(1, alertsOf(r, t).size());

		SRig other = sameRig();
		AgentTaskData fresh = tpf361(other);
		agentTaskService.next(List.of(fresh(other)), other.b().agentUuid(), other.b().sessionUuid(), null, false, in(16));
		assertEquals(0, alertsOf(other, fresh).size());
		assertNull(reload(fresh).getSameAgentAlertedAt());
	}

	private NotTaken notTaken(SRig r, AgentTaskData t, ZonedDateTime now) {
		AgentTaskRoleConfigData rc = agentBoardService.getRoleConfig(r.boardUuid(), reload(t).getRole()).orElseThrow();
		return ruleService.notTaken(reload(t), rc, ruleService.seatFacts(fresh(r), now), now);
	}

	/** T-5319: notTaken, the service method with a clock. */
	@Test
	public void notTakenSaysWhyAQueuedTaskWaits() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime now = ZonedDateTime.now();

		assertNull(notTaken(r, t, in(5)), "nobody polled, 5 minutes");
		NotTaken none = notTaken(r, t, in(16));
		assertEquals(NotTakenReason.NO_ACTIVE_SEAT, none.reason());
		assertTrue(none.barStands());
		assertTrue(none.message().contains("no tester seat has polled this board in the last 15 minutes"), none.message());
		assertTrue(none.message().contains("allow-same-agent"), none.message());

		polled(r, r.b(), now.minusMinutes(2));
		NotTaken barred = notTaken(r, t, now);
		assertEquals(NotTakenReason.SAME_AGENT_BARRED, barred.reason());
		assertTrue(barred.barStands());
		assertEquals("tester", barred.role());
		assertTrue(barred.message().startsWith("Not being taken: the only active tester seat belongs to the agent that"
				+ " made the last sign-off (tester, "), barred.message());

		polled(r, r.a(), now.minusMinutes(2), "tester");
		assertNull(notTaken(r, t, now), "a seat of another agent is active");

		SRig r2 = sameRig();
		AgentTaskData t2 = tpf361(r2);
		polled(r2, r2.b(), now.minusMinutes(2));
		assertEquals(NotTakenReason.SAME_AGENT_BARRED, notTaken(r2, t2, now).reason());
		agentTaskService.allowSameAgent(t2.getUuid(), "go", seatActor(r2),
				new AgentTaskService.Confirmer(r2.c().agentUuid(), null), WU);
		assertNull(notTaken(r2, t2, now), "after a grant");
		agentTaskService.assign(t2.getUuid(), fresh(r2), r2.b().agentUuid(), r2.b().sessionUuid(), WU);
		assertNull(notTaken(r2, t2, now), "the task is assigned");

		SRig r3 = sameRig();
		AgentTaskData t3 = queuedFor(r3, "tester");
		polled(r3, r3.b(), now.minusMinutes(2));
		assertNull(notTaken(r3, t3, now), "a fresh task with no sign-off");
	}
}
