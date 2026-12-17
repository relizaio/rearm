/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.SignOff;
import io.reliza.model.AgentTaskData.StatusChange;
import io.reliza.model.AgentTaskData.TaskStatus;
import io.reliza.model.AgentTaskRoleConfigData;
import io.reliza.service.AgentSameAgentRuleService.BarReason;
import io.reliza.service.AgentSameAgentRuleService.NotTaken;
import io.reliza.service.AgentSameAgentRuleService.NotTakenReason;
import io.reliza.service.AgentSameAgentRuleService.Notice;
import io.reliza.ws.App;

/**
 * The sentences that name "the last sign-off" when a person has signed off after the agent (task TPF-390, mutation
 * round 2 of TPF-391): the notice, the alert, {@code notTaken} and the refusal at assign all name the agent's
 * sign-off, the one that bars, and not the person's newer one.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentPersonSignOffSentenceTest extends AgentSameAgentRuleTestBase {

	@Autowired AgentSameAgentRuleService ruleService;

	@Test
	public void everySentenceNamesTheAgentsSignOffNotThePersonsNewerOne() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		sendTo(r, t, "signoff", "to the person");
		agentTaskService.humanSignOff(t.getUuid(), fresh(r), AgentTaskData.SignOffOutcome.PASSED, "fine", PERSON, WU);
		sendTo(r, t, "tester", "back to tester");

		AgentTaskData queued = reload(t);
		List<SignOff> signOffs = queued.getSignOffs();
		SignOff persons = signOffs.get(signOffs.size() - 1);
		SignOff agents = signOffs.get(signOffs.size() - 2);
		assertEquals("signoff", persons.role(), "the newest sign-off is the person's");
		assertEquals("tester", agents.role());
		assertEquals(r.b().agentUuid(), agents.agent());
		List<StatusChange> history = queued.getStatusHistory();
		StatusChange last = history.get(history.size() - 1);
		assertEquals(TaskStatus.QUEUED, last.to());
		ZonedDateTime since = last.at();
		AgentTaskRoleConfigData rc = agentBoardService.getRoleConfig(r.boardUuid(), "tester").orElseThrow();
		String key = queued.keyOrUuid();
		String named = "(tester, " + AgentSameAgentRuleService.words(agents.signedOffAt()) + ")";

		List<Notice> notice = ruleService.notices(agentTaskService.barredTasks(List.of(fresh(r)), r.b().agentUuid(),
				r.b().sessionUuid(), null));
		assertEquals(List.of(new Notice(t.getUuid(), queued.getKey(), r.boardUuid(), "tester", rc.getUuid(),
				BarReason.SAME_AGENT_AS_LAST_SIGNOFF, "tester", agents.signedOffAt(), since,
				key + " is queued for tester, but this agent made the task's last sign-off " + named
						+ " and tester requires a distinct agent. This seat can do nothing about it: the coordinator"
						+ " seat or a person with write access to the board can allow it with 'rearm agent task"
						+ " allow-same-agent', or a seat of another agent can take the task.")), notice);

		RelizaException refused = assertThrows(RelizaException.class, () -> agentTaskService.assign(t.getUuid(),
				fresh(r), r.b().agentUuid(), r.b().sessionUuid(), WU));
		assertEquals("Role tester requires a distinct agent from the last sign-off (separation of duties): this agent"
				+ " made the last sign-off on " + key + " " + named + ". The coordinator seat or a person with write"
				+ " access to the board can allow it: rearm agent task allow-same-agent " + key
				+ " --session <coordinator session> --reason '<why>'", refused.getMessage());

		ZonedDateTime clock = in(16);
		poll(r, r.b(), clock);
		assertEquals(List.of(key + " is queued for tester and no agent may take it: the only active tester seat belongs"
				+ " to the agent that made the task's last sign-off " + named + ", and tester requires a distinct agent."
				+ " Start a tester seat of another agent, or allow it: rearm agent task allow-same-agent " + key
				+ " --session <coordinator session> --reason '<why>'"), alertsOf(r, t));

		polled(r, r.b(), clock);
		AgentTaskData alerted = reload(t);
		NotTaken notTaken = ruleService.notTaken(alerted, rc, ruleService.seatFacts(fresh(r), clock), clock);
		assertEquals(new NotTaken(NotTakenReason.SAME_AGENT_BARRED, "tester", since, true, "tester",
				agents.signedOffAt(), alerted.getSameAgentAlertedAt(),
				"Not being taken: the only active tester seat belongs to the agent that made the last sign-off " + named
						+ ", and tester requires a distinct agent. The coordinator seat or a person with write access"
						+ " to the board can allow it (rearm agent task allow-same-agent), or a seat of another agent"
						+ " can take it."), notTaken);
	}
}
