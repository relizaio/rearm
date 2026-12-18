/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.AgentActor;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.SameAgentAllowance;
import io.reliza.model.AgentTaskData.SignOff;
import io.reliza.model.AgentTaskData.SignOffOutcome;
import io.reliza.model.AgentTaskData.StatusChange;
import io.reliza.model.AgentTaskData.StatusTrigger;
import io.reliza.model.AgentTaskData.TaskAssignment;
import io.reliza.model.AgentTaskData.TaskStatus;
import io.reliza.model.AgentTaskRoleConfigData;
import io.reliza.model.AgentTaskRoleConfigData.RoleKind;
import io.reliza.service.AgentSameAgentRuleService.Barred;
import io.reliza.service.AgentSameAgentRuleService.BarReason;
import io.reliza.service.AgentSameAgentRuleService.NotTaken;
import io.reliza.service.AgentSameAgentRuleService.NotTakenReason;
import io.reliza.service.AgentSameAgentRuleService.Notice;
import io.reliza.service.AgentSameAgentRuleService.SeatFacts;
import io.reliza.service.AgentSessionService.PolledSeat;

/**
 * What the board says of the same-agent rule, without a database (task TPF-390, mutation round of TPF-391): the
 * entries of the notice, who counts as an active seat, and the read field {@code notTaken} with its clock at the
 * edges of the fifteen minutes. Nothing here reads a repository: the service is built plain and handed the facts.
 */
public class AgentSameAgentNoticeUnitTest {

	static final ZonedDateTime T0 = ZonedDateTime.of(2026, 12, 1, 10, 0, 0, 0, ZoneOffset.UTC);
	final AgentSameAgentRuleService service = new AgentSameAgentRuleService();
	final UUID agentX = UUID.randomUUID();
	final UUID agentY = UUID.randomUUID();
	final UUID roleUuid = UUID.randomUUID();
	final UUID board = UUID.randomUUID();

	AgentTaskRoleConfigData role(String name, boolean distinct) {
		AgentTaskRoleConfigData rc = new AgentTaskRoleConfigData();
		ReflectionTestUtils.setField(rc, "uuid", roleUuid);
		rc.setName(name);
		rc.setRequireDistinctAgent(distinct);
		return rc;
	}

	SignOff signOff(String role, UUID agent, ZonedDateTime at) {
		return new SignOff(role, roleUuid, agent, UUID.randomUUID(), at.minusMinutes(5), at, SignOffOutcome.PASSED, "note",
				null, null, null, List.of());
	}

	/** A QUEUED task for tester, queued since {@code since}, whose agent sign-offs are given. */
	AgentTaskData task(String key, ZonedDateTime since, SignOff... all) {
		AgentTaskData td = new AgentTaskData();
		ReflectionTestUtils.setField(td, "uuid", UUID.randomUUID());
		td.setKey(key);
		td.setBoard(board);
		td.setStatus(TaskStatus.QUEUED);
		td.setRole("tester");
		td.setRoleUuid(roleUuid);
		td.setSignOffs(new ArrayList<>(List.of(all)));
		List<StatusChange> history = new ArrayList<>();
		if (null != since) {
			history.add(new StatusChange(TaskStatus.AWAITING_COORDINATOR, TaskStatus.QUEUED, since, StatusTrigger.AUTHORIZE,
					null, null));
		}
		td.setStatusHistory(history);
		return td;
	}

	SeatFacts seats(List<PolledSeat> polled, TaskAssignment... held) {
		List<AgentTaskData> assigned = new ArrayList<>();
		for (TaskAssignment a : held) {
			AgentTaskData td = new AgentTaskData();
			td.setAssignment(a);
			assigned.add(td);
		}
		return new SeatFacts(polled, assigned);
	}

	PolledSeat seat(UUID agent, String... declared) {
		return new PolledSeat(UUID.randomUUID(), agent, List.of(declared));
	}

	TaskAssignment holding(UUID agent, String role) {
		return new TaskAssignment(UUID.randomUUID(), agent, role, roleUuid, T0, null);
	}

	NotTaken notTaken(AgentTaskData td, AgentTaskRoleConfigData rc, SeatFacts facts, ZonedDateTime now) {
		return assertDoesNotThrow(() -> service.notTaken(td, rc, facts, now));
	}

	// ---- notTaken ----

	@Test
	public void theOnlySeatOfTheBarredAgentIsTold() {
		ZonedDateTime signedAt = T0.minusMinutes(30).withNano(900);
		ZonedDateTime since = T0.minusMinutes(2);
		AgentTaskData td = task("TPF-9", since, signOff("coder", agentY, signedAt.minusHours(1)), signOff("tester", agentX, signedAt));
		ZonedDateTime alerted = T0.minusMinutes(1);
		td.setSameAgentAlertedAt(alerted);

		NotTaken n = notTaken(td, role("tester", true), seats(List.of(seat(agentX))), T0);

		assertNotNull(n);
		assertEquals(NotTakenReason.SAME_AGENT_BARRED, n.reason());
		assertEquals("tester", n.role());
		assertEquals(since, n.queuedSince());
		assertTrue(n.barStands());
		assertEquals("tester", n.lastSignOffRole());
		assertEquals(signedAt, n.lastSignOffAt());
		assertEquals(alerted, n.alertedAt());
		assertEquals("Not being taken: the only active tester seat belongs to the agent that made the last sign-off"
				+ " (tester, " + AgentSameAgentRuleService.words(signedAt) + "), and tester requires a distinct agent."
				+ " The coordinator seat or a person with write access to the board can allow it"
				+ " (rearm agent task allow-same-agent), or a seat of another agent can take it.", n.message());
	}

	@Test
	public void anotherAgentsActiveSeatKeepsTheBarredStateBack() {
		AgentTaskData td = task("TPF-9", T0.minusMinutes(2), signOff("tester", agentX, T0.minusHours(1)));
		AgentTaskRoleConfigData rc = role("tester", true);
		assertNull(notTaken(td, rc, seats(List.of(seat(agentX), seat(agentY))), T0), "two agents, one of them the barred");
		assertNull(notTaken(td, rc, seats(List.of(seat(agentY))), T0), "only another agent");
		assertNull(notTaken(td, rc, seats(List.of(seat(agentX)), holding(agentY, "tester")), T0), "another agent holds a task of the role");
		assertNotNull(notTaken(td, rc, seats(List.of(seat(agentX)), holding(agentX, "tester")), T0), "the barred agent holds one");
		assertNotNull(notTaken(td, rc, seats(List.of(seat(agentX)), holding(agentY, "coder")), T0), "another agent holds a task of another role");
		assertNotNull(notTaken(td, rc, seats(List.of(seat(agentX), seat(agentX))), T0), "two seats of the one agent");
		assertNotNull(notTaken(td, rc, seats(List.of(seat(agentX), seat(agentY, "coder"))), T0), "a seat of another role does not count");
	}

	@Test
	public void noBarredStateWithoutTheBarOrWithAnAllowance() {
		AgentTaskData td = task("TPF-9", T0.minusMinutes(2), signOff("tester", agentX, T0.minusHours(1)));
		AgentTaskRoleConfigData rc = role("tester", true);
		assertNull(notTaken(td, role("tester", false), seats(List.of(seat(agentX))), T0), "a role without the flag");
		td.setSameAgentAllowance(new SameAgentAllowance("tester", roleUuid, agentX, T0.minusHours(1),
				AgentActor.ofSession(UUID.randomUUID()), T0.minusMinutes(1), "why"));
		assertNull(notTaken(td, rc, seats(List.of(seat(agentX))), T0), "an allowance stands");
		AgentTaskData another = task("TPF-9", T0.minusMinutes(2), signOff("tester", agentY, T0.minusHours(1)));
		assertNull(notTaken(another, rc, seats(List.of(seat(agentX))), T0), "the only seat is not the last signer's");
	}

	@Test
	public void noActiveSeatIsToldAtFifteenMinutesAndNotBefore() {
		AgentTaskData td = task("TPF-9", T0, signOff("tester", agentX, T0.minusHours(1)));
		AgentTaskRoleConfigData rc = role("tester", true);
		SeatFacts none = seats(List.of());
		assertNull(notTaken(td, rc, none, T0), "at once");
		assertNull(notTaken(td, rc, none, T0.plusMinutes(5)));
		assertNull(notTaken(td, rc, none, T0.plusMinutes(15).minusNanos(1)), "one nanosecond before");
		NotTaken at = notTaken(td, rc, none, T0.plusMinutes(15));
		assertNotNull(at, "at fifteen minutes");
		assertEquals(NotTakenReason.NO_ACTIVE_SEAT, at.reason());
		assertNotNull(notTaken(td, rc, none, T0.plusMinutes(15).plusNanos(1)), "one nanosecond after");
		assertNotNull(notTaken(td, rc, none, T0.plusDays(2)));
		assertNull(notTaken(td, rc, none, T0.minusMinutes(30)), "a clock before the queueing");
	}

	@Test
	public void noActiveSeatTellsWhetherTheBarStandsAndKeepsTheFacts() {
		ZonedDateTime signedAt = T0.minusMinutes(40).withNano(1);
		ZonedDateTime since = T0.minusMinutes(20);
		AgentTaskData barred = task("TPF-9", since, signOff("coder", agentX, signedAt));
		ZonedDateTime alerted = T0.minusMinutes(3);
		barred.setSameAgentAlertedAt(alerted);
		NotTaken yes = notTaken(barred, role("tester", true), seats(List.of()), T0);
		assertNotNull(yes, "twenty minutes queued and no seat: told");
		assertEquals(NotTakenReason.NO_ACTIVE_SEAT, yes.reason());
		assertTrue(yes.barStands());
		assertEquals("tester", yes.role());
		assertEquals(since, yes.queuedSince());
		assertEquals("coder", yes.lastSignOffRole());
		assertEquals(signedAt, yes.lastSignOffAt());
		assertEquals(alerted, yes.alertedAt());
		assertEquals("Not being taken: no tester seat has polled this board in the last 15 minutes. The agent that made the"
				+ " last sign-off (coder, " + AgentSameAgentRuleService.words(signedAt) + ") may not take it unless allowed"
				+ " (rearm agent task allow-same-agent).", yes.message());

		AgentTaskData free = task("TPF-9", since);
		NotTaken no = notTaken(free, role("tester", true), seats(List.of()), T0);
		assertEquals(NotTakenReason.NO_ACTIVE_SEAT, no.reason());
		assertFalse(no.barStands());
		assertNull(no.lastSignOffRole());
		assertNull(no.lastSignOffAt());
		assertNull(no.alertedAt());
		assertEquals("Not being taken: no tester seat has polled this board in the last 15 minutes.", no.message());

		NotTaken flagOff = notTaken(barred, role("tester", false), seats(List.of()), T0);
		assertFalse(flagOff.barStands(), "a role without the flag");
		assertEquals("Not being taken: no tester seat has polled this board in the last 15 minutes.", flagOff.message());
	}

	@Test
	public void aSeatOfAnotherRoleIsNoSeatOfThisOne() {
		AgentTaskData td = task("TPF-9", T0.minusMinutes(30), signOff("tester", agentY, T0.minusHours(1)));
		NotTaken n = notTaken(td, role("tester", true), seats(List.of(seat(agentX, "coder"))), T0);
		assertNotNull(n, "the only seat declares coder");
		assertEquals(NotTakenReason.NO_ACTIVE_SEAT, n.reason());
		assertNull(notTaken(td, role("tester", true), seats(List.of(seat(agentX, "TESTER"))), T0), "a seat of the role by name, any case");
	}

	@Test
	public void noReasonForATaskTheBoardCannotExplain() {
		AgentTaskRoleConfigData rc = role("tester", true);
		SeatFacts none = seats(List.of());
		AgentTaskData td = task("TPF-9", T0.minusMinutes(30), signOff("tester", agentX, T0.minusHours(1)));
		assertNotNull(notTaken(td, rc, none, T0));
		assertNull(notTaken(null, rc, none, T0), "no task");
		assertNull(notTaken(td, null, none, T0), "no role");
		for (TaskStatus s : TaskStatus.values()) {
			if (TaskStatus.QUEUED == s) continue;
			AgentTaskData other = task("TPF-9", T0.minusMinutes(30), signOff("tester", agentX, T0.minusHours(1)));
			other.setStatus(s);
			other.getStatusHistory().add(new StatusChange(TaskStatus.QUEUED, s, T0.minusMinutes(30), StatusTrigger.ASSIGN, null, null));
			assertNull(notTaken(other, rc, none, T0), "a task in " + s);
		}
		AgentTaskRoleConfigData inactive = role("tester", true);
		inactive.setActive(false);
		assertNull(notTaken(td, inactive, none, T0), "an inactive role");
		AgentTaskRoleConfigData human = role("tester", true);
		human.setKind(RoleKind.HUMAN);
		assertNull(notTaken(td, human, none, T0), "a HUMAN role");
		AgentTaskData unqueued = task("TPF-9", null, signOff("tester", agentX, T0.minusHours(1)));
		assertDoesNotThrow(() -> service.notTaken(unqueued, rc, none, T0));
	}

	// ---- who is an active seat ----

	@Test
	public void theAgentsOfARoleAreTheDeclaringSeatsAndTheHoldersOfItsTasks() {
		AgentTaskRoleConfigData rc = role("tester", true);
		assertEquals(Set.of(agentX), assertDoesNotThrow(() -> seats(List.of(seat(agentX))).agentsOf(rc)), "declares nothing");
		assertEquals(Set.of(agentX), seats(List.of(seat(agentX, "tester"))).agentsOf(rc));
		assertEquals(Set.of(agentX), seats(List.of(seat(agentX, "TeStEr"))).agentsOf(rc), "any case");
		assertEquals(Set.of(agentX), seats(List.of(seat(agentX, roleUuid.toString().toUpperCase()))).agentsOf(rc), "by the role's uuid");
		assertEquals(Set.of(agentX), seats(List.of(seat(agentX, roleUuid.toString()))).agentsOf(rc), "by the role's uuid, lower case");
		assertEquals(Set.of(agentX), seats(List.of(seat(agentX, "coder", "tester"))).agentsOf(rc), "one of two");
		assertEquals(Set.of(), seats(List.of(seat(agentX, "coder"))).agentsOf(rc), "another role");
		assertEquals(Set.of(), seats(List.of(seat(agentX, "coder", "qa"))).agentsOf(rc), "two other roles");
		assertEquals(Set.of(), seats(List.of(new PolledSeat(UUID.randomUUID(), null, List.of()))).agentsOf(rc), "a seat of no agent");
		assertEquals(Set.of(agentX, agentY), seats(List.of(seat(agentX), seat(agentY, "tester"))).agentsOf(rc));
		assertEquals(Set.of(agentY), seats(List.of(), holding(agentY, "tester")).agentsOf(rc), "a holder");
		assertEquals(Set.of(agentY), seats(List.of(), holding(agentY, "TESTER")).agentsOf(rc), "a holder, the role in another case");
		assertEquals(Set.of(), seats(List.of(), holding(agentY, "coder")).agentsOf(rc), "a holder of another role");
		assertEquals(Set.of(), seats(List.of(), holding(null, "tester")).agentsOf(rc), "an assignment of no agent");
		assertEquals(Set.of(agentX, agentY), seats(List.of(seat(agentX)), holding(agentY, "tester")).agentsOf(rc), "both kinds");
		SeatFacts noAssignment = new SeatFacts(List.of(), List.of(new AgentTaskData()));
		assertEquals(Set.of(), assertDoesNotThrow(() -> noAssignment.agentsOf(rc)), "a task without an assignment");
	}

	@Test
	public void aDeclarationNamesTheRoleOrIsEmpty() {
		AgentTaskRoleConfigData rc = role("tester", true);
		assertTrue(assertDoesNotThrow(() -> SeatFacts.declares(null, rc)), "no declaration at all");
		assertTrue(SeatFacts.declares(List.of(), rc));
		assertTrue(SeatFacts.declares(List.of("tester"), rc));
		assertTrue(SeatFacts.declares(List.of("TESTER"), rc));
		assertTrue(SeatFacts.declares(List.of("coder", "tester"), rc));
		assertTrue(SeatFacts.declares(List.of(roleUuid.toString()), rc));
		assertTrue(SeatFacts.declares(List.of(roleUuid.toString().toUpperCase()), rc));
		assertFalse(SeatFacts.declares(List.of("coder"), rc));
		assertFalse(SeatFacts.declares(List.of("testers"), rc));
		assertFalse(SeatFacts.declares(List.of(UUID.randomUUID().toString()), rc));
		assertFalse(SeatFacts.declares(List.of("coder", UUID.randomUUID().toString()), rc));
	}

	// ---- the notice ----

	Barred barred(AgentTaskData td, String roleName) {
		return new Barred(null, td, role(roleName, true));
	}

	@Test
	public void theNoticeHoldsEachFieldAndTheWholeMessage() {
		ZonedDateTime signedAt = T0.minusHours(1).withNano(7);
		ZonedDateTime since = T0.minusMinutes(3);
		AgentTaskData td = task("TPF-9", since, signOff("coder", agentY, signedAt.minusHours(1)), signOff("tester", agentX, signedAt));
		AgentTaskRoleConfigData rc = role("qa2", true);
		ReflectionTestUtils.setField(rc, "uuid", UUID.randomUUID());

		List<Notice> out = service.notices(List.of(new Barred(null, td, rc)));

		assertEquals(1, out.size());
		Notice n = out.get(0);
		assertEquals(td.getUuid(), n.task());
		assertEquals("TPF-9", n.key());
		assertEquals(board, n.board());
		assertEquals("qa2", n.role());
		assertEquals(rc.getUuid(), n.roleUuid());
		assertEquals(BarReason.SAME_AGENT_AS_LAST_SIGNOFF, n.reason());
		assertEquals("tester", n.lastSignOffRole());
		assertEquals(signedAt, n.lastSignOffAt());
		assertEquals(since, n.queuedSince());
		assertEquals("TPF-9 is queued for qa2, but this agent made the task's last sign-off (tester, "
				+ AgentSameAgentRuleService.words(signedAt) + ") and qa2 requires a distinct agent. This seat can do nothing"
				+ " about it: the coordinator seat or a person with write access to the board can allow it with 'rearm agent"
				+ " task allow-same-agent', or a seat of another agent can take the task.", n.message());
	}

	@Test
	public void aTaskWithoutAKeyIsNamedByItsUuidInTheMessage() {
		AgentTaskData td = task(null, T0, signOff("tester", agentX, T0.minusHours(1)));
		Notice n = service.notices(List.of(barred(td, "tester"))).get(0);
		assertNull(n.key());
		assertTrue(n.message().startsWith(td.getUuid() + " is queued for tester, but"), n.message());
	}

	@Test
	public void theNoticeListsTheOldestQueuedFirstAndNoMoreThanTwenty() {
		List<Barred> all = new ArrayList<>();
		for (int i = 0; i < 25; i++) {
			all.add(barred(task("T-" + i, T0.minusMinutes(100 - ((7 * i) % 25)), signOff("tester", agentX, T0.minusDays(1))), "tester"));
		}
		List<Barred> sorted = new ArrayList<>(all);
		sorted.sort((a, b) -> a.task().getStatusHistory().get(0).at().compareTo(b.task().getStatusHistory().get(0).at()));

		List<Notice> out = assertDoesNotThrow(() -> service.notices(all));

		assertEquals(20, out.size(), "at most twenty of twenty-five");
		for (int i = 0; i < 20; i++) {
			assertEquals(sorted.get(i).task().getKey(), out.get(i).key(), "place " + i);
		}
		assertEquals(20, service.notices(all.subList(0, 20)).size(), "exactly twenty");
		assertEquals(19, service.notices(all.subList(0, 19)).size(), "nineteen");
		assertEquals(20, service.notices(all.subList(0, 21)).size(), "twenty-one are cut to twenty");
		assertEquals(List.of(), service.notices(List.of()));
	}

	@Test
	public void aTaskWithNoQueueTimeComesLast() {
		AgentTaskData old = task("OLD", T0.minusDays(3), signOff("tester", agentX, T0.minusDays(4)));
		AgentTaskData mid = task("MID", T0.minusDays(1), signOff("tester", agentX, T0.minusDays(4)));
		AgentTaskData undated = task("UNDATED", null, signOff("tester", agentX, T0.minusDays(4)));
		ReflectionTestUtils.setField(undated, "createdDate", null);
		List<Notice> out = service.notices(List.of(barred(undated, "tester"), barred(mid, "tester"), barred(old, "tester")));
		assertEquals(List.of("OLD", "MID", "UNDATED"), out.stream().map(Notice::key).toList());
	}

	// ---- the wording of a time ----

	@Test
	public void aTimeIsWordedAsTheUtcInstantToTheMinute() {
		assertEquals("2026-12-01T10:05:00Z", AgentSameAgentRuleService.words(T0.plusMinutes(5).plusSeconds(59).plusNanos(5)));
		assertEquals("2026-12-01T05:30:00Z", AgentSameAgentRuleService.words(
				ZonedDateTime.of(2026, 12, 1, 11, 0, 40, 0, ZoneId.of("Asia/Kolkata"))), "another zone: the same instant in UTC");
		assertEquals("2026-12-01T10:00:00Z", AgentSameAgentRuleService.words(T0));
		assertEquals("?", assertDoesNotThrow(() -> AgentSameAgentRuleService.words(null)));
		assertEquals(Duration.ofMinutes(15), AgentSameAgentRuleService.SEAT_ACTIVE);
		assertEquals(Duration.ofMinutes(15), AgentSameAgentRuleService.ALERT_AFTER);
		assertEquals(Duration.ofMinutes(240), AgentSameAgentRuleService.ALERT_REPEAT);
		assertEquals(20, AgentSameAgentRuleService.NOTICE_LIMIT);
	}
}
