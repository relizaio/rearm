/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.AgentActor;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.SameAgentAllowance;
import io.reliza.model.AgentTaskData.SignOff;
import io.reliza.model.AgentTaskData.SignOffOutcome;

/**
 * The stored record of the same-agent allowance (task TPF-390, built by TPF-391): redaction for a blind reader (T-5321)
 * and the reading of records written before it (T-5322). No Spring context.
 */
public class AgentSameAgentRecordTest {

	private static SameAgentAllowance allowance() {
		return new SameAgentAllowance("tester", UUID.randomUUID(), UUID.randomUUID(), ZonedDateTime.now(),
				AgentActor.ofSession(UUID.randomUUID()), ZonedDateTime.now(), "more testing");
	}

	private static AgentTaskData taskWithAllowance() {
		SameAgentAllowance al = allowance();
		AgentTaskData td = new AgentTaskData();
		td.setSameAgentAllowance(al);
		td.addSignOff(new SignOff("tester", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), ZonedDateTime.now(),
				ZonedDateTime.now(), SignOffOutcome.PASSED, "worker words", null, null, null, List.of()).withSameAgentAllowance(al));
		td.transitionStatus(AgentTaskData.TaskStatus.QUEUED, AgentTaskData.StatusTrigger.ALLOW_SAME_AGENT,
				AgentActor.ofSession(UUID.randomUUID()), "tester, same agent: more testing");
		return td;
	}

	/** T-5321: a blind reader loses the copy on the sign-off and the task's allowance; the history row stays. */
	@Test
	public void aBlindReaderDoesNotSeeTheAllowance() {
		AgentTaskData unredacted = taskWithAllowance();
		assertNotNull(unredacted.getSameAgentAllowance());
		assertNotNull(unredacted.getSignOffs().get(0).sameAgentAllowance());

		AgentTaskData redacted = AgentTaskService.redactForBlindRole(taskWithAllowance());

		assertNull(redacted.getSameAgentAllowance());
		assertNull(redacted.getSignOffs().get(0).sameAgentAllowance());
		assertEquals(1, redacted.getStatusHistory().size());
		assertEquals(AgentTaskData.StatusTrigger.ALLOW_SAME_AGENT, redacted.getStatusHistory().get(0).trigger());
	}

	/** T-5322: a stored task from before this change reads, has the new fields null, and saves and reads back equal. */
	@Test
	public void recordsFromBeforeTheChangeStillRead() throws Exception {
		UUID agent = UUID.randomUUID();
		Map<String, Object> signOff = Map.of("role", "tester", "agent", agent.toString(), "outcome", "PASSED",
				"signedOffAt", 1765000000.5, "outputs", List.of());
		Map<String, Object> stored = Map.of("title", "old", "status", "QUEUED", "role", "tester",
				"signOffs", List.of(signOff));

		AgentTaskData td = Utils.OM.convertValue(stored, AgentTaskData.class);

		assertNull(td.getSameAgentAllowance());
		assertNull(td.getSameAgentAlertedAt());
		assertNull(td.getSignOffs().get(0).sameAgentAllowance());
		assertEquals(agent, td.lastSignOffAgent());
		AgentTaskData back = Utils.OM.readValue(Utils.OM.writeValueAsString(td), AgentTaskData.class);
		assertEquals(td.getSignOffs(), back.getSignOffs());
		assertNull(back.getSameAgentAllowance());
	}

	/** The allowance and the alert stamp survive a whole-record round trip: they are declared on the class. */
	@Test
	public void theNewFieldsSurviveAWholeRecordSave() throws Exception {
		AgentTaskData td = taskWithAllowance();
		td.setSameAgentAlertedAt(ZonedDateTime.now());

		AgentTaskData back = Utils.OM.readValue(Utils.OM.writeValueAsString(td), AgentTaskData.class);

		assertEquals(td.getSameAgentAllowance().reason(), back.getSameAgentAllowance().reason());
		assertEquals(td.getSameAgentAlertedAt().toInstant(), back.getSameAgentAlertedAt().toInstant());
		assertEquals(td.getSignOffs().get(0).sameAgentAllowance().role(), back.getSignOffs().get(0).sameAgentAllowance().role());
	}
}
