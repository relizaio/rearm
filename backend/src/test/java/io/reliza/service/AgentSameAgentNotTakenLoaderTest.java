/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.model.AgentTaskData;
import io.reliza.service.AgentSameAgentRuleService.NotTaken;
import io.reliza.service.AgentSameAgentRuleService.NotTakenReason;
import io.reliza.ws.AgentTaskDataFetcher.TaskNotTakenBatchLoader;
import io.reliza.ws.AgentTaskDataFetcher.TaskStaleKey;
import io.reliza.ws.App;
import jakarta.persistence.EntityManagerFactory;
import java.util.ArrayList;

/**
 * The batch loader behind {@code AgentTask.notTaken} (task TPF-390, mutation round of TPF-391), called as the GraphQL
 * engine calls it: one answer for each key, in the order of the keys, read once for each board and at the clock of the
 * call.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentNotTakenLoaderTest extends AgentSameAgentRuleTestBase {

	@Autowired TaskNotTakenBatchLoader loader;
	@Autowired EntityManagerFactory emf;

	/** An answer that is not there is a failed assertion, not an error. */
	static NotTaken told(Optional<NotTaken> answer) {
		assertTrue(answer.isPresent(), "an answer was expected");
		return answer.get();
	}

	List<Optional<NotTaken>> load(List<TaskStaleKey> keys) {
		return assertDoesNotThrow(() -> loader.load(keys).toCompletableFuture().get());
	}

	TaskStaleKey key(SRig r, AgentTaskData t) {
		return new TaskStaleKey(r.boardUuid(), t.getUuid());
	}

	/** The task queued {@code minutes} minutes ago: its newest status row moved back. */
	void queuedAgo(AgentTaskData t, int minutes) {
		jdbc.update("UPDATE rearm.agent_tasks SET record_data = jsonb_set(record_data, ARRAY['statusHistory', "
				+ "(jsonb_array_length(record_data->'statusHistory') - 1)::text, 'at'], to_jsonb(cast(? as numeric))) WHERE uuid = ?",
				AgentSessionService.epochSecondsOf(ZonedDateTime.now().minusMinutes(minutes)), t.getUuid());
	}

	@Test
	public void eachKeyGetsItsOwnTasksAnswerInTheOrderOfTheKeys() throws Exception {
		SRig r = sameRig();
		AgentTaskData barred = tpf361(r);
		AgentTaskData fresh = queuedFor(r, "tester");
		AgentTaskData coder = queuedFor(r, "coder");
		queuedAgo(barred, 20);
		queuedAgo(fresh, 20);
		queuedAgo(coder, 20);
		polled(r, r.b(), ZonedDateTime.now().minusMinutes(1));

		List<Optional<NotTaken>> got = load(List.of(key(r, fresh), key(r, barred), key(r, coder)));

		assertEquals(3, got.size());
		assertEquals(Optional.empty(), got.get(0), "a tester task with no sign-off: nobody is barred and B is a seat");
		assertEquals(NotTakenReason.SAME_AGENT_BARRED, told(got.get(1)).reason());
		assertEquals(Optional.empty(), got.get(2), "a coder task: no rule");
		List<Optional<NotTaken>> reversed = load(List.of(key(r, coder), key(r, barred), key(r, fresh), key(r, barred)));
		assertEquals(List.of(false, true, false, true), reversed.stream().map(Optional::isPresent).toList());
	}

	@Test
	public void aBoardThatIsGoneAnswersNothingAndTheOthersAreStillAnswered() throws Exception {
		SRig r = sameRig();
		AgentTaskData barred = tpf361(r);
		AgentTaskData lost = tpf361(r);
		polled(r, r.b(), ZonedDateTime.now().minusMinutes(1));

		List<Optional<NotTaken>> got = load(List.of(new TaskStaleKey(UUID.randomUUID(), lost.getUuid()), key(r, barred),
				new TaskStaleKey(r.boardUuid(), UUID.randomUUID())));

		assertEquals(Optional.empty(), got.get(0), "the task under a board that is not there");
		assertEquals(NotTakenReason.SAME_AGENT_BARRED, told(got.get(1)).reason());
		assertEquals(Optional.empty(), got.get(2), "a task that is not there");
	}

	@Test
	public void theTwoReasonsAreToldAtTheClockOfTheCall() throws Exception {
		SRig r = sameRig();
		AgentTaskData waiting = tpf361(r);
		queuedAgo(waiting, 20);
		SRig seated = sameRig();
		AgentTaskData barred = tpf361(seated);
		queuedAgo(barred, 20);
		polled(seated, seated.b(), ZonedDateTime.now().minusMinutes(2));
		SRig young = sameRig();
		AgentTaskData fresh = tpf361(young);

		NotTaken none = told(load(List.of(key(r, waiting))).get(0));
		assertEquals(NotTakenReason.NO_ACTIVE_SEAT, none.reason(), "twenty minutes queued and no seat has polled");
		assertTrue(none.barStands());
		NotTaken seat = told(load(List.of(key(seated, barred))).get(0));
		assertEquals(NotTakenReason.SAME_AGENT_BARRED, seat.reason(), "a seat polled two minutes ago is still a seat");
		assertEquals(Optional.empty(), load(List.of(key(young, fresh))).get(0), "queued a moment ago: too early to say");
	}

	@Test
	public void theBoardsFactsAreReadOnceAndNotOncePerTask() throws Exception {
		SRig r = sameRig();
		AgentTaskData first = tpf361(r);
		polled(r, r.b(), ZonedDateTime.now().minusMinutes(1));
		List<AgentTaskData> more = new ArrayList<>(List.of(first));
		for (int i = 0; i < 3; i++) more.add(tpf361(r));
		AgentSameAgentRuleService rules = ruleService;
		ZonedDateTime now = ZonedDateTime.now();
		List<TaskStaleKey> one = List.of(key(r, first));
		List<TaskStaleKey> four = more.stream().map(t -> key(r, t)).toList();

		long facts = StatementCounter.fewest(emf, 3, () -> rules.seatFacts(fresh(r), now));
		long role = StatementCounter.fewest(emf, 3, () -> agentBoardService.getRoleConfig(r.boardUuid(), "tester"));
		long few = StatementCounter.fewest(emf, 3, () -> load(one));
		long many = StatementCounter.fewest(emf, 3, () -> load(four));

		assertTrue(facts > 0, "the facts cost statements: " + facts);
		assertEquals(few + 3 * role, many, "three more tasks cost their role reads and not another read of the board's facts"
				+ " (facts " + facts + ", role " + role + ", one task " + few + ", four " + many + ")");
	}

	@Autowired AgentSameAgentRuleService ruleService;
}
