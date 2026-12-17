/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentTaskData;
import io.reliza.service.AgentSameAgentRuleService.Barred;
import io.reliza.service.AgentTaskGroupService.GroupInput;
import io.reliza.ws.App;
import io.reliza.model.AgentBoardData;
import io.reliza.model.AgentTaskRoleConfigData;
import jakarta.persistence.EntityManagerFactory;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * What the offer and the notice walk before they reach the same-agent rule (task TPF-390, mutation round of TPF-391):
 * the per-agent WIP limit, the role's WIP limit, the dependencies, the groups, the role's declaration and the board's
 * state. The walk is shared, so each of these decides at once what the poll offers and what the notice lists.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentOfferWalkTest extends AgentSameAgentRuleTestBase {

	@Autowired AgentTaskGroupService agentTaskGroupService;

	/** The task A passed in coder and the seat sent on to tester: A is barred from it. */
	AgentTaskData barredForA(SRig r) throws RelizaException {
		AgentTaskData t = queuedFor(r, "coder");
		passes(r, t, r.a());
		return sendTo(r, t, "tester", "to tester");
	}

	List<Barred> notice(SRig r, Who who) {
		return notice(r, who, null);
	}

	List<Barred> notice(SRig r, Who who, List<String> roles) {
		return assertDoesNotThrow(() -> agentTaskService.barredTasks(List.of(fresh(r)), who.agentUuid(), who.sessionUuid(), roles));
	}

	/** The task the poll offers {@code who}, or null: an offer that fails is a failure of the test, not an error in it. */
	UUID offeredTo(SRig r, Who who) {
		return assertDoesNotThrow(() -> poll(r, who, ZonedDateTime.now())).map(w -> w.task().getUuid()).orElse(null);
	}

	List<UUID> noticeTasks(SRig r, Who who) {
		return notice(r, who).stream().map(b -> b.task().getUuid()).toList();
	}

	/** A coder task in work with {@code who}. */
	void inWork(SRig r, Who who) throws RelizaException {
		AgentTaskData t = queuedFor(r, "coder");
		agentTaskService.assign(t.getUuid(), fresh(r), who.agentUuid(), who.sessionUuid(), WU);
	}

	@Test
	public void theAgentThatMadeTheLastSignOffIsBarredAndEveryOtherAgentIsOffered() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);

		assertEquals(null, offeredTo(r, r.a()), "A is not offered it");
		assertEquals(List.of(t.getUuid()), noticeTasks(r, r.a()), "and is told");
		assertEquals(t.getUuid(), offeredTo(r, r.b()), "B is offered it");
		assertEquals(List.of(), noticeTasks(r, r.b()), "and is told nothing");
	}

	@Test
	public void theNoticeAndTheOfferStopAtTheAgentsOwnWipLimitAndOnlyAtItsOwn() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);
		int limit = fresh(r).getPerAgentWipLimit();
		assertEquals(4, limit, "the rig's board");

		// another agent at the limit does not count against A
		for (int i = 0; i < limit; i++) inWork(r, r.b());
		assertEquals(List.of(t.getUuid()), noticeTasks(r, r.a()), "B's work is not A's");

		for (int i = 0; i < limit - 1; i++) inWork(r, r.a());
		assertEquals(List.of(t.getUuid()), noticeTasks(r, r.a()), "one below the limit: walked");

		inWork(r, r.a());
		assertEquals(List.of(), noticeTasks(r, r.a()), "at the limit: not walked");
		assertEquals(null, offeredTo(r, r.a()));
	}

	@Test
	public void aTaskWaitingOnAGroupIsNeitherOfferedNorListedUntilTheGroupIsDone() throws Exception {
		SRig r = sameRig();
		agentTaskGroupService.setGroup(r.boardUuid(), new GroupInput(null, "up", "Up", null, null, List.of(), null, false, null), WU);
		agentTaskGroupService.setGroup(r.boardUuid(), new GroupInput(null, "down", "Down", null, null, List.of("up"), null, false, null), WU);
		AgentTaskData t = agentTaskService.register(fresh(r), null, "grouped " + UUID.randomUUID(), null, null, null, null, null,
				null, null, PERSON, true, "down", null, WU);
		agentTaskService.authorize(t.getUuid(), fresh(r), "coder", 10, null, null, null, null, COORD, WU);
		passes(r, t, r.a());
		sendTo(r, t, "tester", "to tester");
		assertEquals(List.of(t.getUuid()), noticeTasks(r, r.a()), "nothing upstream is open");

		AgentTaskData upstream = agentTaskService.register(fresh(r), null, "upstream " + UUID.randomUUID(), null, null, null, null,
				null, null, null, PERSON, true, "up", null, WU);

		assertEquals(List.of(), noticeTasks(r, r.a()), "the task waits on the group 'up'");
		assertEquals(null, offeredTo(r, r.b()), "and B is not offered it either");

		agentTaskService.cancel(upstream.getUuid(), "not needed", COORD, WU);
		assertEquals(List.of(t.getUuid()), noticeTasks(r, r.a()), "the group is done");
		assertEquals(t.getUuid(), offeredTo(r, r.b()));
	}

	@Test
	public void aBoardWithoutGroupsIsWalkedAsOneWithNoGroupDependencies() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);
		jdbc.update("UPDATE rearm.agent_boards SET record_data = jsonb_set(record_data, '{groups}', 'null'::jsonb) WHERE uuid = ?", r.boardUuid());
		try {
			assertEquals(null, fresh(r).getGroups(), "a board written before groups");

			assertEquals(List.of(t.getUuid()), assertDoesNotThrow(() -> noticeTasks(r, r.a())));
			assertEquals(t.getUuid(), offeredTo(r, r.b()));
		} finally {
			jdbc.update("UPDATE rearm.agent_boards SET record_data = jsonb_set(record_data, '{groups}', '[]'::jsonb) WHERE uuid = ?", r.boardUuid());
		}
	}

	/** The tester role with a WIP limit of its own; the rest of its configuration as the rig made it. */
	void testerLimit(SRig r, Integer limit) throws RelizaException {
		agentBoardService.upsertRoleConfig(fresh(r), new AgentBoardService.RoleConfigSpec("tester", "tester prompt", 20, limit,
				true, true, null, AgentTaskRoleConfigData.RoleKind.AGENTIC,
				AgentTaskRoleConfigData.RoleNecessity.OPTIONAL, null, List.of(), List.of(), null, null), true, WU);
	}

	/** A tester task B holds: it counts against the tester role's WIP. */
	AgentTaskData testerInWorkWithB(SRig r) throws RelizaException {
		AgentTaskData held = barredForA(r);
		agentTaskService.assign(held.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU);
		return held;
	}

	@Test
	public void aRoleWipLimitStopsTheWalkAtItsLimitAndZeroMeansNoLimit() throws Exception {
		SRig r = sameRig();
		AgentTaskData waiting = barredForA(r);
		testerInWorkWithB(r);

		testerLimit(r, 1);
		assertEquals(List.of(), noticeTasks(r, r.a()), "one tester task in work and a limit of one: not walked");
		testerLimit(r, 2);
		assertEquals(List.of(waiting.getUuid()), noticeTasks(r, r.a()), "one in work and a limit of two: walked");
		for (int stored : new int[] {0, -1}) {
			jdbc.update("UPDATE rearm.agent_task_role_configs SET record_data = jsonb_set(record_data, '{wipLimit}', to_jsonb(?::int))"
					+ " WHERE record_data->>'board' = ? AND record_data->>'name' = 'tester'", stored, r.boardUuid().toString());
			assertEquals(stored, agentBoardService.getRoleConfig(r.boardUuid(), "tester").orElseThrow().getWipLimit());
			assertEquals(List.of(waiting.getUuid()), noticeTasks(r, r.a()), "a limit of " + stored + " is no limit");
		}
		testerLimit(r, null);
		assertEquals(List.of(waiting.getUuid()), noticeTasks(r, r.a()), "no limit");
		testerLimit(r, 1);
		assertEquals(List.of(), noticeTasks(r, r.a()), "back at the limit");
	}

	@Test
	public void onlyTasksInTheRolesOwnNameCountAgainstItsLimit() throws Exception {
		SRig r = sameRig();
		AgentTaskData waiting = barredForA(r);
		testerLimit(r, 1);
		AgentTaskData coderInWork = queuedFor(r, "coder");
		agentTaskService.assign(coderInWork.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU);
		assertEquals(List.of(waiting.getUuid()), noticeTasks(r, r.a()), "a coder task in work is not tester work");

		SRig r2 = sameRig();
		AgentTaskData waiting2 = barredForA(r2);
		testerLimit(r2, 1);
		AgentTaskData held = testerInWorkWithB(r2);
		assertEquals(List.of(), noticeTasks(r2, r2.a()), "a tester task in work");
		jdbc.update("UPDATE rearm.agent_tasks SET record_data = jsonb_set(record_data, '{assignment,role}', '\"TESTER\"') WHERE uuid = ?",
				held.getUuid());
		assertEquals("TESTER", reload(held).getAssignment().role());
		assertEquals(List.of(waiting2.getUuid()), noticeTasks(r2, r2.a()), "the role is counted by its name, as written");
	}

	@Test
	public void aTaskForARoleTheBoardDoesNotConfigureIsNeitherWalkedNorAFailure() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);
		AgentTaskData edited = reload(t);
		edited.setRole("ghost");
		agentTaskService.saveData(edited, WU);

		assertEquals(List.of(), assertDoesNotThrow(() -> noticeTasks(r, r.a())));
		assertEquals(null, offeredTo(r, r.b()), "and it is offered to no one");
	}

	@Test
	public void aTaskInAHumanStageIsNeverOfferedOrListedWhateverItsRoleFlagSays() throws Exception {
		SRig r = sameRig();
		jdbc.update("UPDATE rearm.agent_task_role_configs SET record_data = jsonb_set(record_data, '{requireDistinctAgent}', 'true'::jsonb)"
				+ " WHERE record_data->>'board' = ? AND record_data->>'name' = 'signoff'", r.boardUuid().toString());
		assertTrue(agentBoardService.getRoleConfig(r.boardUuid(), "signoff").orElseThrow().isRequireDistinctAgent());
		AgentTaskData t = queuedFor(r, "coder");
		passes(r, t, r.a());
		sendTo(r, t, "signoff", "to the person");
		assertEquals(AgentTaskData.TaskStatus.QUEUED, reload(t).getStatus());

		assertEquals(List.of(), noticeTasks(r, r.a()), "the last signer is not told of a person's stage");
		assertEquals(null, offeredTo(r, r.b()), "and no other agent is offered it");
	}

	@Test
	public void aTaskWithNoRuleInItsRoleIsOfferedAndNeverListed() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "coder");

		assertEquals(t.getUuid(), offeredTo(r, r.a()));
		assertEquals(List.of(), noticeTasks(r, r.a()));
		passes(r, t, r.a());
		sendTo(r, t, "coder", "again");
		assertEquals(t.getUuid(), offeredTo(r, r.a()),
				"the agent of the last sign-off is offered a role without the rule");
		assertEquals(List.of(), noticeTasks(r, r.a()));
	}

	@Test
	public void anArchivedBoardAndTheSeatHoldersOwnSessionAreNotWalked() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);
		assertEquals(List.of(t.getUuid()), noticeTasks(r, r.a()));

		assertEquals(List.of(), agentTaskService.barredTasks(List.of(fresh(r)), r.a().agentUuid(), r.c().sessionUuid(), null),
				"the session that holds the seat gets no notice");
		assertTrue(agentTaskService.next(List.of(fresh(r)), r.b().agentUuid(), r.c().sessionUuid(), null).isEmpty(),
				"and is offered nothing");

		jdbc.update("UPDATE rearm.agent_boards SET record_data = jsonb_set(record_data, '{status}', '\"ARCHIVED\"') WHERE uuid = ?",
				r.boardUuid());
		assertEquals(AgentBoardData.BoardStatus.ARCHIVED, fresh(r).getStatus());
		assertEquals(List.of(), noticeTasks(r, r.a()), "an archived board is not walked");
		assertEquals(null, offeredTo(r, r.b()));
	}

	@Test
	public void theRefusalNamesTheRoleAsConfiguredWhateverCaseTheTaskHolds() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);
		AgentTaskData edited = reload(t);
		edited.setRole("TESTER");
		agentTaskService.saveData(edited, WU);

		RelizaException e = assertThrows(RelizaException.class,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU));

		assertTrue(e.getMessage().startsWith("Role tester requires a distinct agent from the last sign-off"), e.getMessage());
	}

	@Test
	public void anAllowanceIsRecordedOnlyOnTheHopOfTheAgentItCovers() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);
		agentTaskService.allowSameAgent(t.getUuid(), "go", seatActor(r), new AgentTaskService.Confirmer(r.c().agentUuid(), null), WU);
		assertEquals(r.a().agentUuid(), reload(t).getSameAgentAllowance().agent(), "it covers A");

		AgentTaskData signed = passes(r, t, r.b());

		assertEquals(null, signed.getSignOffs().get(signed.getSignOffs().size() - 1).sameAgentAllowance(),
				"B was never barred: the hop of another agent carries no allowance");

		SRig r2 = sameRig();
		AgentTaskData t2 = barredForA(r2);
		agentTaskService.allowSameAgent(t2.getUuid(), "go", seatActor(r2), new AgentTaskService.Confirmer(r2.c().agentUuid(), null), WU);
		AgentTaskData own = passes(r2, t2, r2.a());
		assertNotNull(own.getSignOffs().get(own.getSignOffs().size() - 1).sameAgentAllowance(),
				"the hop of the agent it covers carries it");
		assertEquals(r2.a().agentUuid(), own.getSignOffs().get(own.getSignOffs().size() - 1).sameAgentAllowance().agent());
	}

	@Autowired EntityManagerFactory emf;

	@Test
	public void aBoardWithNothingQueuedCostsTheOneReadOfItsQueue() throws Exception {
		SRig r = sameRig();
		AgentTaskData assigned = queuedFor(r, "coder");
		agentTaskService.assign(assigned.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		var board = fresh(r);

		long queueRead = StatementCounter.fewest(emf, 3, () -> agentTaskService.listByBoard(r.boardUuid(), "QUEUED"));
		long walk = StatementCounter.fewest(emf, 3,
				() -> assertDoesNotThrow(() -> agentTaskService.barredTasks(List.of(board), r.b().agentUuid(), r.b().sessionUuid(), null)));

		assertEquals(List.of(), agentTaskService.listByBoard(r.boardUuid(), "QUEUED"));
		assertTrue(queueRead > 0);
		assertEquals(queueRead, walk, "nothing queued: the board's other tasks are not read");
	}

	@Test
	public void theAlertAndTheNoticeNameTheRoleOfTheLastSignOffAndNotTheRoleOfTheTask() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);
		AgentTaskData now = reload(t);
		ZonedDateTime clock = BoardStalenessService.inStatusSince(now).plusMinutes(16);
		String signed = AgentSameAgentRuleService.words(now.lastAgentSignOff().signedOffAt());
		assertEquals("coder", now.lastAgentSignOff().role());

		assertDoesNotThrow(() -> poll(r, r.a(), clock));

		assertEquals(List.of(now.keyOrUuid() + " is queued for tester and no agent may take it: the only active tester seat"
				+ " belongs to the agent that made the task's last sign-off (coder, " + signed + "), and tester requires a"
				+ " distinct agent. Start a tester seat of another agent, or allow it: rearm agent task allow-same-agent "
				+ now.keyOrUuid() + " --session <coordinator session> --reason '<why>'"), alertsOf(r, t));
		assertEquals(now.keyOrUuid() + " is queued for tester, but this agent made the task's last sign-off (coder, " + signed
				+ ") and tester requires a distinct agent. This seat can do nothing about it: the coordinator seat or a person"
				+ " with write access to the board can allow it with 'rearm agent task allow-same-agent', or a seat of another"
				+ " agent can take the task.", new AgentSameAgentRuleService().notices(notice(r, r.a())).get(0).message());
	}

	@Test
	public void theAllowanceOfAHopIsJudgedInTheRoleTheAssignmentWasMadeFor() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);
		agentTaskService.allowSameAgent(t.getUuid(), "go", seatActor(r), new AgentTaskService.Confirmer(r.c().agentUuid(), null), WU);
		agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		assertEquals("tester", reload(t).getAssignment().role());
		AgentTaskData edited = reload(t);
		edited.setRole("coder");
		agentTaskService.saveData(edited, WU);

		AgentTaskData signed = agentTaskService.signOff(t.getUuid(), r.a().sessionUuid(),
				AgentTaskData.SignOffOutcome.PASSED, "done", WU);

		var hop = signed.getSignOffs().get(signed.getSignOffs().size() - 1);
		assertEquals("tester", hop.role());
		assertNotNull(hop.sameAgentAllowance(), "the allowance made for tester covers the tester hop");
		assertEquals(r.a().agentUuid(), hop.sameAgentAllowance().agent());
	}

	@Test
	public void theAssignmentRefusesTheAgentOfTheLastSignOffAndNoOneElseUnlessAllowed() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = barredForA(r);

		RelizaException refused = assertThrows(RelizaException.class,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU));
		assertTrue(refused.getMessage().startsWith("Role tester requires a distinct agent from the last sign-off"), refused.getMessage());
		assertEquals(AgentTaskData.TaskStatus.QUEUED, reload(t).getStatus());
		assertDoesNotThrow(() -> agentTaskService.assign(t.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU));
		assertEquals(r.b().agentUuid(), reload(t).getAssignment().agent(), "another agent takes it");

		AgentTaskData noHistory = queuedFor(r, "tester");
		assertDoesNotThrow(() -> agentTaskService.assign(noHistory.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU));

		AgentTaskData allowed = barredForA(r);
		agentTaskService.allowSameAgent(allowed.getUuid(), "go", seatActor(r), new AgentTaskService.Confirmer(r.c().agentUuid(), null), WU);
		assertDoesNotThrow(() -> agentTaskService.assign(allowed.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU));
		assertEquals(r.a().agentUuid(), reload(allowed).getAssignment().agent(), "the allowed agent takes it");
	}
}
