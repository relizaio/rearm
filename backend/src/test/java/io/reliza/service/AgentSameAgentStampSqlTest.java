/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.AgentTaskData;
import io.reliza.repositories.AgentTaskRepository;
import io.reliza.ws.App;

/**
 * The two statements that guard the same-agent alert (task TPF-390, mutation round of TPF-391), each against the
 * rows it must and must not touch: the stamp that lets two polls post one alert, and the take-back of a stamp whose
 * alert could not be posted. Read back from the row, as the statements wrote it.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentStampSqlTest extends AgentSameAgentRuleTestBase {

	@Autowired AgentTaskRepository taskRepository;
	@Autowired TransactionTemplate tx;

	static final BigDecimal AT = new BigDecimal("1800000000.123456789");
	static final BigDecimal STALE = new BigDecimal("1799999000.5");

	BigDecimal stampOf(AgentTaskData t) {
		String s = jdbc.queryForObject("SELECT record_data->>'sameAgentAlertedAt' FROM rearm.agent_tasks WHERE uuid = ?",
				String.class, t.getUuid());
		return null == s ? null : new BigDecimal(s);
	}

	void plant(AgentTaskData t, BigDecimal stamp) {
		jdbc.update("UPDATE rearm.agent_tasks SET record_data = jsonb_set(record_data, '{sameAgentAlertedAt}', to_jsonb(cast(? as numeric))) WHERE uuid = ?",
				stamp, t.getUuid());
	}

	void unplant(AgentTaskData t) {
		jdbc.update("UPDATE rearm.agent_tasks SET record_data = record_data - 'sameAgentAlertedAt' WHERE uuid = ?", t.getUuid());
	}

	void assertStamp(BigDecimal expected, AgentTaskData t, String why) {
		BigDecimal got = stampOf(t);
		if (null == expected) assertNull(got, why);
		else assertEquals(0, expected.compareTo(got), why + ": " + got);
	}

	@Test
	public void aQueuedTaskWithNoStampTakesItOnceAndNoOtherTaskIsTouched() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "tester");
		AgentTaskData other = queuedFor(r, "tester");

		assertEquals(1, taskRepository.stampSameAgentAlert(t.getUuid(), AT, STALE));

		assertStamp(AT, t, "the stamp is the time of the alert, under its own key");
		assertStamp(null, other, "no other task is stamped");
		assertEquals(0, taskRepository.stampSameAgentAlert(t.getUuid(), AT.add(BigDecimal.ONE), STALE),
				"a second poll at the same moment finds a stamp newer than the window");
		assertStamp(AT, t, "and leaves it");
	}

	@Test
	public void aTaskThatLeftTheQueueIsNotStamped() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "coder");
		agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);

		assertEquals(0, taskRepository.stampSameAgentAlert(t.getUuid(), AT, STALE));
		assertStamp(null, t, "an assigned task");

		AgentTaskData queued = queuedFor(r, "coder");
		assertEquals(1, taskRepository.stampSameAgentAlert(queued.getUuid(), AT, STALE));
	}

	@Test
	public void aStampIsReplacedOnlyWhenStrictlyOlderThanTheWindow() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "tester");

		plant(t, STALE.subtract(new BigDecimal("0.000001")));
		assertEquals(1, taskRepository.stampSameAgentAlert(t.getUuid(), AT, STALE), "older than the window: told again");
		assertStamp(AT, t, "replaced");

		plant(t, STALE);
		assertEquals(0, taskRepository.stampSameAgentAlert(t.getUuid(), AT, STALE), "exactly at the window: not yet");
		assertStamp(STALE, t, "kept");

		plant(t, STALE.add(new BigDecimal("0.000001")));
		assertEquals(0, taskRepository.stampSameAgentAlert(t.getUuid(), AT, STALE), "newer than the window");
		assertStamp(STALE.add(new BigDecimal("0.000001")), t, "kept");

		plant(t, new BigDecimal("1900000000"));
		assertEquals(0, taskRepository.stampSameAgentAlert(t.getUuid(), AT, STALE), "far newer");
	}

	@Test
	public void aStampThatIsNotANumberIsTreatedAsNoStamp() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "tester");
		jdbc.update("UPDATE rearm.agent_tasks SET record_data = jsonb_set(record_data, '{sameAgentAlertedAt}', '\"yesterday\"') WHERE uuid = ?",
				t.getUuid());
		try {
			assertEquals(1, assertDoesNotThrow(() -> taskRepository.stampSameAgentAlert(t.getUuid(), AT, STALE)));
			assertStamp(AT, t, "a stamp that is not a number is replaced");
		} finally {
			unplant(t);
		}
	}

	@Test
	public void theTakeBackRemovesExactlyTheStampTheFailedCallWrote() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "tester");
		AgentTaskData same = queuedFor(r, "tester");
		plant(t, AT);
		plant(same, AT);

		assertEquals(0, taskRepository.clearSameAgentAlert(t.getUuid(), AT.subtract(new BigDecimal("0.000000001"))),
				"a stamp a nanosecond newer than the one asked for stays");
		assertStamp(AT, t, "newer stays");
		assertEquals(0, taskRepository.clearSameAgentAlert(t.getUuid(), AT.add(new BigDecimal("0.000000001"))),
				"a stamp a nanosecond older than the one asked for stays");
		assertStamp(AT, t, "older stays");
		assertEquals(0, taskRepository.clearSameAgentAlert(t.getUuid(), new BigDecimal("1")), "a far older request");

		assertEquals(1, taskRepository.clearSameAgentAlert(t.getUuid(), AT), "the same stamp goes");
		assertStamp(null, t, "removed, key and all");
		assertStamp(AT, same, "another task with the same stamp keeps it");
		assertEquals(0, taskRepository.clearSameAgentAlert(t.getUuid(), AT), "nothing left to take back");
		unplant(same);
	}

	@Test
	public void theTakeBackIgnoresAStampThatIsNotANumber() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "tester");
		jdbc.update("UPDATE rearm.agent_tasks SET record_data = jsonb_set(record_data, '{sameAgentAlertedAt}', '\"yesterday\"') WHERE uuid = ?",
				t.getUuid());
		try {
			assertEquals(0, assertDoesNotThrow(() -> taskRepository.clearSameAgentAlert(t.getUuid(), AT)));
			assertEquals(0, assertDoesNotThrow(() -> taskRepository.clearSameAgentAlert(UUID.randomUUID(), AT)));
		} finally {
			unplant(t);
		}
	}

	@Test
	public void theStampSeesTheTaskTheCallerHasNotFlushedYet() throws Exception {
		SRig r = sameRig();
		UUID[] made = new UUID[1];
		int stamped = tx.execute(status -> {
			try {
				AgentTaskData t = queuedFor(r, "tester");
				made[0] = t.getUuid();
				return taskRepository.stampSameAgentAlert(t.getUuid(), AT, STALE);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});

		assertEquals(1, stamped, "the task written in this transaction is there for the statement");
		assertEquals(0, AT.compareTo(new BigDecimal(jdbc.queryForObject(
				"SELECT record_data->>'sameAgentAlertedAt' FROM rearm.agent_tasks WHERE uuid = ?", String.class, made[0]))));
	}
}
