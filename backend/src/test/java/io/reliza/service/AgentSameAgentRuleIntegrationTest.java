/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentBoardData.BoardPauseLevel;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.HoldLevel;
import io.reliza.model.AgentTaskData.SignOff;
import io.reliza.model.AgentTaskData.StatusChange;
import io.reliza.model.AgentTaskData.StatusTrigger;
import io.reliza.model.AgentTaskData.TaskReturnReason;
import io.reliza.model.AgentTaskRoleConfigData.RoleKind;
import io.reliza.model.AgentTaskRoleConfigData.RoleNecessity;
import io.reliza.repositories.AgentTaskRepository;
import io.reliza.service.AgentSameAgentRuleService.Barred;
import io.reliza.service.AgentSameAgentRuleService.Notice;
import io.reliza.ws.App;

/**
 * The same-agent rule and its way past (task TPF-390, built by TPF-391): the predicate the offer and the assignment
 * share, the notice to the barred agent, the allowance, its record and its end. Rows T-5300 to T-5303 and T-5309 to
 * T-5313. The alert and the read field are in {@code AgentSameAgentAlertIntegrationTest}; the resolvers in
 * {@code AgentSameAgentRuleProgrammaticTest}.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentRuleIntegrationTest extends AgentSameAgentRuleTestBase {

	@Autowired AgentSameAgentRuleService ruleService;
	@Autowired AgentTaskRepository taskRepository;

	List<Notice> noticeFor(SRig r, Who who) {
		List<Barred> barred = agentTaskService.barredTasks(List.of(fresh(r)), who.agentUuid(), who.sessionUuid(), null);
		return ruleService.notices(barred);
	}

	void allow(SRig r, AgentTaskData t, String reason) throws RelizaException {
		agentTaskService.allowSameAgent(t.getUuid(), reason, seatActor(r), new AgentTaskService.Confirmer(r.c().agentUuid(), null), WU);
	}

	SignOff lastSignOff(AgentTaskData t) {
		List<SignOff> all = reload(t).getSignOffs();
		return all.get(all.size() - 1);
	}

	/** T-5300: the rule stands, with the present sentence; the refusal names the key and the verb, and no uuid. */
	@Test
	public void theRuleStandsAndTheRefusalNamesTheKeyAndTheVerb() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "coder");
		passes(r, t, r.a());
		sendTo(r, t, "tester", "to tester");

		RelizaException e = assertThrows(RelizaException.class,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU));
		assertTrue(e.getMessage().startsWith("Role tester requires a distinct agent from the last sign-off"
				+ " (separation of duties)"), e.getMessage());
		assertTrue(e.getMessage().contains(t.keyOrUuid()), e.getMessage());
		assertTrue(e.getMessage().contains("allow-same-agent"), e.getMessage());
		assertFalse(e.getMessage().contains(r.a().agentUuid().toString()), e.getMessage());
		assertFalse(e.getMessage().contains(r.a().sessionUuid().toString()), e.getMessage());
		assertTrue(poll(r, r.a(), ZonedDateTime.now()).isEmpty());

		assertEquals(r.b().agentUuid(), agentTaskService
				.assign(t.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU).task().getAssignment().agent());
	}

	/** T-5301: a hold and a lift that carries an operator's text is no way past the rule. */
	@Test
	public void aHoldAndALiftIsNoWayPast() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		assertTrue(poll(r, r.b(), ZonedDateTime.now()).isEmpty());
		assertThrows(RelizaException.class,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU));

		agentTaskService.hold(t.getUuid(), HoldLevel.OPERATOR, "for the operator", seatActor(r), WU);
		agentTaskService.liftHold(t.getUuid(), HoldLevel.OPERATOR, PERSON, "more testing, please", "tester", WU);

		assertEquals(AgentTaskData.TaskStatus.QUEUED, reload(t).getStatus());
		assertTrue(poll(r, r.b(), ZonedDateTime.now()).isEmpty());
		assertThrows(RelizaException.class,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU));
		assertNull(reload(t).getSameAgentAllowance());
	}

	/** T-5302: what the notice holds, that it names no agent or session, and that it writes nothing. */
	@Test
	public void theNoticeHoldsTheTaskAndWritesNothing() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		SignOff bs = reload(t).getSignOffs().stream().filter(s -> r.b().agentUuid().equals(s.agent())).findFirst().orElseThrow();
		int taskRevision = taskRepository.findById(t.getUuid()).orElseThrow().getRevision();
		int sessionRevision = sessionRevision(r.b().session());
		int events = eventCount(r);

		List<Notice> notice = noticeFor(r, r.b());

		assertEquals(1, notice.size());
		Notice n = notice.get(0);
		assertEquals(t.getUuid(), n.task());
		assertEquals(reload(t).getKey(), n.key());
		assertEquals("tester", n.role());
		assertEquals(AgentSameAgentRuleService.BarReason.SAME_AGENT_AS_LAST_SIGNOFF, n.reason());
		assertEquals("tester", n.lastSignOffRole());
		assertEquals(bs.signedOffAt().toInstant(), n.lastSignOffAt().toInstant());
		assertTrue(n.message().contains("allow-same-agent"), n.message());
		assertFalse(n.toString().contains(r.b().agentUuid().toString()));
		assertFalse(n.toString().contains(r.b().sessionUuid().toString()));
		assertTrue(noticeFor(r, r.a()).isEmpty());
		assertEquals(notice, noticeFor(r, r.b()));
		assertEquals(taskRevision, taskRepository.findById(t.getUuid()).orElseThrow().getRevision());
		assertEquals(sessionRevision, sessionRevision(r.b().session()));
		assertEquals(events, eventCount(r));
	}

	/** T-5303: the notice names only what the rule alone keeps from the agent. */
	@Test
	public void theNoticeIsNotConfusedWithOtherSkips() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		assertEquals(1, noticeFor(r, r.b()).size(), "the baseline");

		assertTrue(ruleService.notices(agentTaskService.barredTasks(List.of(fresh(r)), r.b().agentUuid(),
				r.b().sessionUuid(), List.of("coder"))).isEmpty(), "declared only coder");

		role(fresh(r), "tester", 20, true, RoleKind.AGENTIC);
		agentBoardService.upsertRoleConfig(fresh(r), new AgentBoardService.RoleConfigSpec("tester", "p", 20, null, true,
				false, null, RoleKind.AGENTIC, RoleNecessity.OPTIONAL, null, List.of(), List.of(), null, null), true, WU);
		assertTrue(noticeFor(r, r.b()).isEmpty(), "inactive role");
		role(fresh(r), "tester", 20, true, RoleKind.AGENTIC);
		assertEquals(1, noticeFor(r, r.b()).size(), "active again");

		AgentTaskData other = queuedFor(r, "tester");
		agentTaskService.assign(other.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		agentBoardService.upsertRoleConfig(fresh(r), new AgentBoardService.RoleConfigSpec("tester", "p", 20, 1, true,
				true, null, RoleKind.AGENTIC, RoleNecessity.OPTIONAL, null, List.of(), List.of(), null, null), true, WU);
		assertTrue(noticeFor(r, r.b()).isEmpty(), "role WIP limit reached");
		agentBoardService.upsertRoleConfig(fresh(r), new AgentBoardService.RoleConfigSpec("tester", "p", 20, 5, true,
				true, null, RoleKind.AGENTIC, RoleNecessity.OPTIONAL, null, List.of(), List.of(), null, null), true, WU);
		assertEquals(1, noticeFor(r, r.b()).size(), "limit raised");

		agentBoardService.setPause(r.boardUuid(), BoardPauseLevel.OPERATOR, true, "pause", PERSON, WU);
		assertTrue(noticeFor(r, r.b()).isEmpty(), "board paused");
		agentBoardService.setPause(r.boardUuid(), BoardPauseLevel.OPERATOR, false, null, PERSON, WU);
		assertEquals(1, noticeFor(r, r.b()).size(), "resumed");
		assertEquals(t.getUuid(), noticeFor(r, r.b()).get(0).task());
	}

	/** T-5303, the dependency row: a task waiting on another one is not barred, it waits. */
	@Test
	public void aTaskWithAnUnmetDependencyIsNotInTheNotice() throws Exception {
		SRig r = sameRig();
		AgentTaskData dep = queuedFor(r, "coder");
		AgentTaskData t = tpf361(r);
		assertEquals(1, noticeFor(r, r.b()).size());
		AgentTaskData waiting = reload(t);
		waiting.setDependsOn(List.of(dep.getUuid()));
		agentTaskService.saveData(waiting, WU);
		assertTrue(noticeFor(r, r.b()).isEmpty());
	}

	/** T-5309: the allowance, its history row, the INFO, the offer, the copy on the sign-off, and its end. */
	@Test
	public void anAllowanceIsRecordedUsedAndUsedUp() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		int events = eventCount(r);

		allow(r, t, "the operator wants more testing");

		AgentTaskData after = reload(t);
		assertNotNull(after.getSameAgentAllowance());
		AgentTaskData.SameAgentAllowance al = after.getSameAgentAllowance();
		assertEquals("tester", al.role());
		assertEquals(r.b().agentUuid(), al.agent());
		assertEquals(after.getSignOffs().get(after.getSignOffs().size() - 1).signedOffAt().toInstant(),
				al.againstSignedOffAt().toInstant());
		assertEquals(seatActor(r), al.grantedBy());
		assertEquals("the operator wants more testing", al.reason());
		StatusChange row = after.getStatusHistory().get(after.getStatusHistory().size() - 1);
		assertEquals(AgentTaskData.TaskStatus.QUEUED, row.from());
		assertEquals(AgentTaskData.TaskStatus.QUEUED, row.to());
		assertEquals(StatusTrigger.ALLOW_SAME_AGENT, row.trigger());
		assertEquals(seatActor(r), row.actor());
		assertTrue(row.note().contains("tester") && row.note().contains("the operator wants more testing"), row.note());
		assertEquals(events + 1, eventCount(r));
		assertEquals(1, infosOf(r, t).stream().filter(m -> m.contains("allowed to take tester again")).count());
		assertTrue(noticeFor(r, r.b()).isEmpty());
		assertOffers(r, r.b(), t);

		passes(r, t, r.b());
		SignOff made = lastSignOff(t);
		assertNotNull(made.sameAgentAllowance());
		assertEquals(al.reason(), made.sameAgentAllowance().reason());
		assertFalse(reload(t).allowanceStands(agentBoardService.getRoleConfig(r.boardUuid(), "tester").orElseThrow(),
				r.b().agentUuid()), "used up by its own sign-off");
	}

	/** T-5310: a second reopen bars the agent again; a second grant is a second row and a second copy. */
	@Test
	public void aSecondReopenNeedsASecondAllowance() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		allow(r, t, "first");
		passes(r, t, r.b());
		SignOff first = lastSignOff(t);
		sendTo(r, t, "tester", "again");

		assertTrue(poll(r, r.b(), ZonedDateTime.now()).isEmpty());
		assertThrows(RelizaException.class,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU));
		List<Notice> notice = noticeFor(r, r.b());
		assertEquals(1, notice.size());
		assertEquals(first.signedOffAt().toInstant(), notice.get(0).lastSignOffAt().toInstant());

		allow(r, t, "second");
		assertEquals(2, allowRows(t));
		passes(r, t, r.b());
		assertEquals("second", lastSignOff(t).sameAgentAllowance().reason());
		assertEquals("first", first.sameAgentAllowance().reason());
	}

	/** T-5311: another agent's sign-off clears the rule and ends an unused allowance. */
	@Test
	public void anotherAgentsSignOffClearsTheRuleAndEndsAnUnusedAllowance() throws Exception {
		SRig r = sameRig();
		AgentTaskData a = queuedFor(r, "coder");
		passes(r, a, r.a());
		sendTo(r, a, "tester", "to tester");
		passes(r, a, r.b());
		sendTo(r, a, "coder", "back to coder");
		passes(r, a, r.a());
		sendTo(r, a, "tester", "to tester again");
		assertNull(reload(a).getSameAgentAllowance());
		passes(r, a, r.b());
		assertNull(lastSignOff(a).sameAgentAllowance(), "no allowance, none copied");

		AgentTaskData t = tpf361(r);
		allow(r, t, "for b");
		agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		agentTaskService.signOff(t.getUuid(), r.a().sessionUuid(), AgentTaskData.SignOffOutcome.PASSED, "a tested", WU);
		sendTo(r, t, "tester", "once more");
		assertThrows(RelizaException.class,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU));
		agentTaskService.assign(t.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU);
		agentTaskService.signOff(t.getUuid(), r.b().sessionUuid(), AgentTaskData.SignOffOutcome.PASSED, "b", WU);
		assertNull(lastSignOff(t).sameAgentAllowance(), "the earlier allowance fell with the other agent's sign-off");
	}

	/** T-5312: an allowance is for one role; a returned hop does not use it up. */
	@Test
	public void anAllowanceIsForOneRoleAndAReturnDoesNotUseItUp() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		allow(r, t, "tester only");

		agentTaskService.hold(t.getUuid(), HoldLevel.COORDINATOR, "park", seatActor(r), WU);
		agentTaskService.liftHold(t.getUuid(), HoldLevel.COORDINATOR, seatActor(r), "to qa2", "qa2", WU);
		assertThrows(RelizaException.class,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU));
		assertTrue(poll(r, r.b(), ZonedDateTime.now()).isEmpty());

		agentTaskService.hold(t.getUuid(), HoldLevel.COORDINATOR, "park", seatActor(r), WU);
		agentTaskService.liftHold(t.getUuid(), HoldLevel.COORDINATOR, seatActor(r), "back", "tester", WU);
		agentTaskService.assign(t.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU);
		agentTaskService.returnTask(t.getUuid(), r.b().sessionUuid(), TaskReturnReason.TASK_UNCLEAR, "unclear", WU);
		assertNotNull(reload(t).getSameAgentAllowance());
		sendTo(r, t, "tester", "again after the return");
		agentTaskService.assign(t.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU);
	}

	/** T-5313: the refusals of the verb's first five checks write nothing. */
	@Test
	public void theRefusalsWriteNothing() throws Exception {
		SRig r = sameRig();
		AgentTaskData ready = tpf361(r);
		assertRefused(r, ready, " ", "needs a reason");
		assertRefused(r, ready, "x".repeat(AgentTaskService.DESCRIPTION_MAX + 1), "at most");

		AgentTaskData assigned = tpf361(r);
		allow(r, assigned, "ok");
		agentTaskService.assign(assigned.getUuid(), fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU);
		assertRefused(r, assigned, "why", "lifted on a QUEUED task");

		AgentTaskData held = tpf361(r);
		agentTaskService.hold(held.getUuid(), HoldLevel.COORDINATOR, "park", seatActor(r), WU);
		assertRefused(r, held, "why", "lifted on a QUEUED task");

		AgentTaskData coder = queuedFor(r, "coder");
		assertRefused(r, coder, "why", "does not require a distinct agent");

		AgentTaskData human = queuedFor(r, "signoff");
		assertRefused(r, human, "why", "does not require a distinct agent");

		AgentTaskData none = queuedFor(r, "tester");
		assertRefused(r, none, "why", "has no agent sign-off yet");

		AgentTaskData standing = tpf361(r);
		allow(r, standing, "first");
		assertRefused(r, standing, "second", "already allowed");
	}

	private void assertRefused(SRig r, AgentTaskData t, String reason, String text) {
		AgentTaskData before = reload(t);
		int events = eventCount(r);
		RelizaException e = assertThrows(RelizaException.class, () -> allow(r, t, reason));
		assertTrue(e.getMessage().contains(text), e.getMessage());
		AgentTaskData after = reload(t);
		assertEquals(before.getStatusHistory().size(), after.getStatusHistory().size());
		assertEquals(before.getSameAgentAllowance(), after.getSameAgentAllowance());
		assertEquals(events, eventCount(r));
	}

	/** T-5316: a person's sign-off does not move the reference; an allowance made before it still stands. */
	@Test
	public void aPersonsSignOffDoesNotMoveTheReference() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		sendTo(r, t, "signoff", "to the person");
		agentTaskService.humanSignOff(t.getUuid(), fresh(r), AgentTaskData.SignOffOutcome.PASSED, "fine", PERSON, WU);
		sendTo(r, t, "tester", "back to tester");
		assertTrue(poll(r, r.b(), ZonedDateTime.now()).isEmpty());
		assertEquals(1, noticeFor(r, r.b()).size());

		allow(r, t, "keeps standing");
		AgentTaskData again = reload(t);
		assertTrue(again.allowanceStands(agentBoardService.getRoleConfig(r.boardUuid(), "tester").orElseThrow(), r.b().agentUuid()));
		assertOffers(r, r.b(), t);
	}
}
