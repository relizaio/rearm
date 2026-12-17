/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.SignOffOutcome;
import io.reliza.model.AgentTaskData.TaskStatus;
import io.reliza.model.AgentTaskRoleConfigData.RoleNecessity;
import io.reliza.model.ReleaseData;
import io.reliza.ws.App;

/**
 * T-5317 (task TPF-390, built by TPF-391): a role passed over by its condition leaves no sign-off, so it does not clear
 * the same-agent rule. On the conditional-role board, with {@code tester} requiring a distinct agent and a conditional
 * role after it.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentRuleConditionalTest extends AgentConditionalRoleTestBase {

	/** B passes tester, the next role is passed over by its condition, the task returns to tester: B is barred as today. */
	@Test
	public void aRolePassedOverLeavesTheBarStanding() throws RelizaException {
		CRig c = conditional(mutantDef(TAGGED_MUTATION, List.of(assembled(DD)), List.of()),
				testerDef(List.of(input(DD)), List.of(produces(BTR))),
				new RoleDef("mutant_after", 60, RoleNecessity.OPTIONAL, List.of(), List.of(), TAGGED_MUTATION));
		agentBoardService.upsertRoleConfig(c.rig().board(), new AgentBoardService.RoleConfigSpec("tester", null, null,
				null, Boolean.TRUE, null, null, null, null, null, null, null, null, null), true, WU);
		AgentTaskData t = designAndCode(c, task(c, "passed over"));
		assign(c.rig(), t, c.rig().tester());
		ReleaseData report = passingReport(c.rig().tester(), t);
		signOff(c.rig().tester(), t, SignOffOutcome.PASSED, "tested", List.of(report.getUuid()));
		assertEquals(TaskStatus.COMPLETED, reload(t).getStatus(), "the role after tester was passed over");
		assertTrue(skips(t).stream().anyMatch(s -> s.toString().contains("mutant_after")), skips(t).toString());

		agentTaskService.reopen(t.getUuid(), "tester", "more testing", COORD, WU);

		assertQueuedFor(t, "tester");
		var board = agentBoardService.getBoardData(c.rig().board().getUuid()).orElseThrow();
		assertTrue(agentTaskService.next(List.of(board), c.rig().tester().agentUuid(), c.rig().tester().sessionUuid(), null,
				ZonedDateTime.now()).isEmpty());
		assertThrows(RelizaException.class, () -> agentTaskService.assign(t.getUuid(), board,
				c.rig().tester().agentUuid(), c.rig().tester().sessionUuid(), WU));
		assertEquals(1, agentTaskService.barredTasks(List.of(board), c.rig().tester().agentUuid(),
				c.rig().tester().sessionUuid(), null).size());
	}
}
