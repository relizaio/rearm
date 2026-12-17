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

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.model.AgentActor;
import io.reliza.model.AgentBoardData;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.StatusChange;
import io.reliza.repositories.AgentTaskRepository;
import io.reliza.service.AgentSameAgentRuleService.Barred;
import io.reliza.ws.App;
import java.util.Collections;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The ALERT of the same-agent rule at the edges of its clock, and what happens when it cannot be posted (task TPF-390,
 * mutation round of TPF-391): the fifteen minutes, the active-seat window, the repeat after four hours, the stamp the
 * poll writes in place and takes back, the real clock of a real poll. The clock is {@code next}'s {@code now}.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentAlertBoundaryTest extends AgentSameAgentRuleTestBase {

	@Autowired AgentSameAgentRuleService ruleService;
	@Autowired AgentTaskRepository taskRepository;

	ZonedDateTime sinceOf(AgentTaskData t) {
		return BoardStalenessService.inStatusSince(reload(t));
	}

	List<Barred> barredOf(SRig r, Who who) {
		return agentTaskService.barredTasks(List.of(fresh(r)), who.agentUuid(), who.sessionUuid(), null);
	}

	int alerts(SRig r, AgentTaskData t) {
		return alertsOf(r, t).size();
	}

	@Test
	public void theAlertIsDueAtFifteenMinutesToTheNanosecond() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime since = sinceOf(t);

		poll(r, r.b(), since.plusMinutes(14));
		assertEquals(0, alerts(r, t), "14 minutes");
		poll(r, r.b(), since.plusMinutes(15).minusNanos(1));
		assertEquals(0, alerts(r, t), "15 minutes less a nanosecond");
		assertNull(reload(t).getSameAgentAlertedAt(), "nothing stamped before it is due");
		poll(r, r.b(), since.plusMinutes(15));
		assertEquals(1, alerts(r, t), "at 15 minutes");
	}

	@Test
	public void theAlertIsDueAtFifteenMinutesPlusANanosecond() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime since = sinceOf(t);
		poll(r, r.b(), since.plusMinutes(15).plusNanos(1));
		assertEquals(1, alerts(r, t), "15 minutes and a nanosecond");
	}

	@Test
	public void theAlertRepeatsOnlyAfterFourHours() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime first = sinceOf(t).plusMinutes(16);
		poll(r, r.b(), first);
		assertEquals(1, alerts(r, t));
		assertSameInstant(first, reload(t).getSameAgentAlertedAt(), "the stamp is the clock of the poll");

		poll(r, r.b(), first.plusMinutes(239));
		assertEquals(1, alerts(r, t), "239 minutes");
		poll(r, r.b(), first.plusMinutes(240).minusNanos(1));
		assertEquals(1, alerts(r, t), "240 minutes less a nanosecond");
		poll(r, r.b(), first.plusMinutes(240));
		assertEquals(1, alerts(r, t), "exactly 240 minutes: the stamp must be older than that to be taken again");
		poll(r, r.b(), first.plusMinutes(240).plusNanos(1000));
		assertEquals(2, alerts(r, t), "240 minutes and a microsecond");
		assertSameInstant(first.plusMinutes(240).plusNanos(1000), reload(t).getSameAgentAlertedAt(), "the stamp");
		poll(r, r.b(), first.plusMinutes(240).plusNanos(1000).plusMinutes(100));
		assertEquals(2, alerts(r, t), "and the next period of four hours starts at the new stamp");
	}

	@Test
	public void anotherAgentsSeatKeepsTheAlertBackWithinTheWindowOnly() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime clock = sinceOf(t).plusMinutes(16);
		polled(r, r.a(), clock.minusMinutes(15), "tester");
		poll(r, r.b(), clock);
		assertEquals(0, alerts(r, t), "a poll exactly 15 minutes before the clock is still active");

		SRig r2 = sameRig();
		AgentTaskData t2 = tpf361(r2);
		ZonedDateTime clock2 = sinceOf(t2).plusMinutes(16);
		polled(r2, r2.a(), clock2.minusMinutes(15).minusNanos(1), "tester");
		poll(r2, r2.b(), clock2);
		assertEquals(1, alerts(r2, t2), "a poll a nanosecond older than that is not");

		SRig r3 = sameRig();
		AgentTaskData t3 = tpf361(r3);
		ZonedDateTime clock3 = sinceOf(t3).plusMinutes(16);
		polled(r3, r3.a(), clock3.minusMinutes(14), "tester");
		poll(r3, r3.b(), clock3);
		assertEquals(0, alerts(r3, t3), "a poll 14 minutes before");
		SRig r4 = sameRig();
		AgentTaskData t4 = tpf361(r4);
		ZonedDateTime clock4 = sinceOf(t4).plusMinutes(16);
		polled(r4, r4.a(), clock4.plusMinutes(1), "tester");
		poll(r4, r4.b(), clock4);
		assertEquals(0, alerts(r4, t4), "a poll after the clock counts as active too");
	}

	@Test
	public void theSeatFactsAreTheOpenSeatsOfTheWindowAndTheTasksInWork() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		AgentTaskData other = queuedFor(r, "tester");
		agentTaskService.assign(other.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		ZonedDateTime clock = ZonedDateTime.now().plusMinutes(30);
		polled(r, r.a(), clock.minusMinutes(15), "tester", "coder");
		polled(r, r.b(), clock.minusMinutes(15).minusNanos(1));
		polled(r, r.c(), clock, "tester");

		AgentSameAgentRuleService.SeatFacts facts = ruleService.seatFacts(fresh(r), clock);

		assertEquals(1, facts.seats().size(), "A only: B is outside the window and C holds the seat");
		AgentSessionService.PolledSeat a = facts.seats().get(0);
		assertEquals(r.a().sessionUuid(), a.session());
		assertEquals(r.a().agentUuid(), a.agent());
		assertEquals(List.of("tester", "coder"), a.roles());
		assertEquals(List.of(other.getUuid()), facts.assigned().stream().map(AgentTaskData::getUuid).toList(),
				"the tasks in work, not the queued ones");
		assertFalse(facts.assigned().stream().anyMatch(x -> x.getUuid().equals(t.getUuid())));
		ZonedDateTime wide = clock.plusSeconds(1);
		assertEquals(0, ruleService.seatFacts(fresh(r), wide).seats().size(), "a clock a second later: the window moved");
	}

	@Test
	public void anAlertThatCannotBePostedIsTakenBackAndTriedAgain() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime clock = sinceOf(t).plusMinutes(16);
		Barred good = barredOf(r, r.b()).get(0);
		AgentTaskData ghost = reload(t);
		ghost.setBoard(UUID.randomUUID());
		Barred broken = new Barred(good.board(), ghost, good.role());

		assertDoesNotThrow(() -> ruleService.alertBarred(List.of(broken), clock));

		assertEquals(0, alerts(r, t), "no event");
		assertNull(reload(t).getSameAgentAlertedAt(), "the stamp is taken back");
		ruleService.alertBarred(List.of(good), clock);
		assertEquals(1, alerts(r, t), "the next poll tries again");
		assertSameInstant(clock, reload(t).getSameAgentAlertedAt(), "the stamp");
	}

	@Test
	public void aFailureOnOneTaskDoesNotStopTheNextOrFailThePoll() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime clock = sinceOf(t).plusMinutes(16);
		Barred good = barredOf(r, r.b()).get(0);
		Barred noBoard = new Barred(null, reload(t), good.role());

		assertDoesNotThrow(() -> ruleService.alertBarred(List.of(noBoard, good), clock));

		assertEquals(1, alerts(r, t), "the second task is still told");
		assertNotNull(reload(t).getSameAgentAlertedAt());
	}

	@Test
	public void theAlertIsAnAlertFromTheRuleWithTheWholeText() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime clock = sinceOf(t).plusMinutes(16);
		int before = eventCount(r);

		poll(r, r.b(), clock);

		assertEquals(before + 1, eventCount(r), "one event");
		AgentBoardData.BoardEvent event = agentBoardService.recentEvents(r.boardUuid()).stream()
				.filter(e -> e.kind() == AgentBoardData.BoardEventKind.ALERT && e.message().contains(reload(t).keyOrUuid()))
				.findFirst().orElseThrow();
		String key = reload(t).keyOrUuid();
		assertEquals(key + " is queued for tester and no agent may take it: the only active tester seat belongs to the agent"
				+ " that made the task's last sign-off (tester, "
				+ AgentSameAgentRuleService.words(reload(t).lastAgentSignOff().signedOffAt()) + "), and tester requires a"
				+ " distinct agent. Start a tester seat of another agent, or allow it: rearm agent task allow-same-agent "
				+ key + " --session <coordinator session> --reason '<why>'", event.message());
		assertEquals(AgentActor.system("same-agent-rule"), event.actor());
	}

	@Test
	public void aRealPollUsesTheRealClock() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		assertTrue(agentTaskService.next(List.of(fresh(r)), r.b().agentUuid(), r.b().sessionUuid(), null).isEmpty());
		assertEquals(0, alerts(r, t), "a task queued a moment ago is not alerted by a real poll");
		assertNull(reload(t).getSameAgentAlertedAt());

		AgentTaskData td = reload(t);
		List<StatusChange> history = new ArrayList<>(td.getStatusHistory());
		StatusChange last = history.remove(history.size() - 1);
		history.add(new StatusChange(last.from(), last.to(), last.at().minusMinutes(20), last.trigger(), last.actor(),
				last.note(), last.linked()));
		td.setStatusHistory(history);
		agentTaskService.saveData(td, WU);

		assertTrue(agentTaskService.next(List.of(fresh(r)), r.b().agentUuid(), r.b().sessionUuid(), null).isEmpty());
		assertEquals(1, alerts(r, t), "queued twenty minutes ago, the real poll tells the coordinator");
		ZonedDateTime stamped = reload(t).getSameAgentAlertedAt();
		assertTrue(Math.abs(Duration.between(stamped, ZonedDateTime.now()).toMinutes()) < 2, stamped.toString());
	}

	@Test
	public void theClockOfTheOverloadIsTheClockOfTheAlert() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime clock = sinceOf(t).plusMinutes(16);
		agentTaskService.next(List.of(fresh(r)), r.b().agentUuid(), r.b().sessionUuid(), null, clock);
		assertSameInstant(clock, reload(t).getSameAgentAlertedAt(), "the stamp");
		assertEquals(1, alerts(r, t));
	}

	// ---- the stamps, in the repository ----

	/** Task data is read through a map of doubles, so a stamp comes back to about a tenth of a microsecond. */
	static void assertSameInstant(ZonedDateTime expected, ZonedDateTime actual, String message) {
		assertNotNull(actual, message + ": there is no stamp");
		assertTrue(Math.abs(Duration.between(expected, actual).toNanos()) <= 1000, message + ": " + expected + " vs " + actual);
	}

	BigDecimal at(ZonedDateTime t) {
		return AgentSessionService.epochSecondsOf(t);
	}

	@Test
	public void theStampIsTakenOnlyWhileTheTaskIsQueuedAndTheStampAbsentOrOlder() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		AgentTaskData neighbour = tpf361(r);
		ZonedDateTime base = ZonedDateTime.now().plusHours(1);
		int revision = taskRepository.findById(t.getUuid()).orElseThrow().getRevision();
		String title = reload(t).getTitle();

		assertEquals(1, taskRepository.stampSameAgentAlert(t.getUuid(), at(base), at(base.minusMinutes(5))), "none stamped yet");
		assertSameInstant(base, reload(t).getSameAgentAlertedAt(), "the value is the one given as at");
		assertNull(reload(neighbour).getSameAgentAlertedAt(), "no other task is touched");
		assertEquals(revision, taskRepository.findById(t.getUuid()).orElseThrow().getRevision(), "no revision");
		assertEquals(title, reload(t).getTitle());
		assertEquals(AgentTaskData.TaskStatus.QUEUED, reload(t).getStatus());
		assertEquals(0, taskRepository.stampSameAgentAlert(t.getUuid(), at(base.plusMinutes(1)), at(base)), "a stamp equal to stale-before");
		assertEquals(0, taskRepository.stampSameAgentAlert(t.getUuid(), at(base.plusMinutes(1)), at(base.minusNanos(1))), "a newer stamp");
		assertSameInstant(base, reload(t).getSameAgentAlertedAt(), "unchanged by the refusals");
		assertEquals(1, taskRepository.stampSameAgentAlert(t.getUuid(), at(base.plusMinutes(1)), at(base.plusNanos(1))), "an older stamp");
		assertSameInstant(base.plusMinutes(1), reload(t).getSameAgentAlertedAt(), "the stamp");
		assertEquals(0, taskRepository.stampSameAgentAlert(UUID.randomUUID(), at(base), at(base)), "no such task");
	}

	@Test
	public void aTaskThatLeftTheQueueIsNotStamped() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		assertEquals(AgentTaskData.TaskStatus.ASSIGNED, reload(t).getStatus());
		ZonedDateTime base = ZonedDateTime.now().plusHours(1);

		assertEquals(0, taskRepository.stampSameAgentAlert(t.getUuid(), at(base), at(base.minusHours(1))));
		assertNull(reload(t).getSameAgentAlertedAt());
	}

	@Test
	public void theTakeBackRemovesOnlyTheStampOfTheFailedCall() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		AgentTaskData twin = tpf361(r);
		ZonedDateTime base = ZonedDateTime.now().plusHours(1);
		taskRepository.stampSameAgentAlert(t.getUuid(), at(base), at(base.minusHours(1)));
		taskRepository.stampSameAgentAlert(twin.getUuid(), at(base), at(base.minusHours(1)));
		int revision = taskRepository.findById(t.getUuid()).orElseThrow().getRevision();

		assertEquals(0, taskRepository.clearSameAgentAlert(t.getUuid(), at(base.plusNanos(1))), "a later value");
		assertEquals(0, taskRepository.clearSameAgentAlert(t.getUuid(), at(base.minusNanos(1))), "an earlier value");
		assertEquals(0, taskRepository.clearSameAgentAlert(UUID.randomUUID(), at(base)), "another task");
		assertSameInstant(base, reload(t).getSameAgentAlertedAt(), "still there");
		assertEquals(1, taskRepository.clearSameAgentAlert(t.getUuid(), at(base)), "the value it wrote");
		assertNull(reload(t).getSameAgentAlertedAt());
		assertSameInstant(base, reload(twin).getSameAgentAlertedAt(), "a task with the same value is untouched");
		assertEquals(0, taskRepository.clearSameAgentAlert(t.getUuid(), at(base)), "nothing left to take back");
		assertEquals(revision, taskRepository.findById(t.getUuid()).orElseThrow().getRevision(), "no revision");
		assertEquals(AgentTaskData.TaskStatus.QUEUED, reload(t).getStatus());
		assertEquals(1, reload(t).getSignOffs().stream().filter(s -> s.agent().equals(r.b().agentUuid())).count());
	}

	// ---- the equality cases of the Java check, where it and the statement's own guard can part ----

	void plantStamp(AgentTaskData t, BigDecimal stamp) {
		jdbc.update("UPDATE rearm.agent_tasks SET record_data = jsonb_set(record_data, '{sameAgentAlertedAt}', "
				+ "to_jsonb(cast(? as numeric))) WHERE uuid = ?", stamp, t.getUuid());
	}

	/**
	 * A stamp that reads back, to the tenth of a microsecond the double path gives, as exactly four hours before the
	 * poll, though the stored number is a hair under: the Java check says "not yet" only for a stamp strictly after
	 * that, so it must go on to the statement, which compares the stored number and stamps.
	 */
	@Test
	public void aStampReadBackAsExactlyFourHoursOldIsTakenAgainWhenTheStoredNumberIsOlder() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		BigDecimal base = at(sinceOf(t).plusMinutes(16));
		ZonedDateTime read = null;
		boolean found = false;
		for (int k = 0; k < 400 && !found; k++) {
			BigDecimal stored = base.add(BigDecimal.valueOf(k, 9));
			plantStamp(t, stored);
			read = reload(t).getSameAgentAlertedAt();
			found = at(read).compareTo(stored) > 0;
		}
		assertTrue(found, "a stored number that reads back later than it is");
		ZonedDateTime clock = read.plusMinutes(240);

		poll(r, r.b(), clock);

		assertEquals(1, alerts(r, t), "four hours to the tenth of a microsecond: told again");
	}

	/** The same at the other edge: a stamp that reads back as exactly the queued time is the stamp of this queued period. */
	@Test
	public void aStampReadBackAsExactlyTheQueuedTimeBelongsToThisPeriodWhateverTheStoredNumber() throws Exception {
		SRig r = sameRig();
		// A number a little below the queued time reads back as exactly that time for nearly every queued time; for
		// the rare one that has no such number the task is made again, so that the case does not depend on the clock.
		AgentTaskData t = null;
		ZonedDateTime since = null;
		boolean exact = false;
		for (int attempt = 0; attempt < 40 && !exact; attempt++) {
			t = tpf361(r);
			since = sinceOf(t);
			for (int k = 1; k <= 60 && !exact; k++) {
				plantStamp(t, at(since).subtract(BigDecimal.valueOf(k, 9)));
				exact = 0 == Duration.between(since, reload(t).getSameAgentAlertedAt()).compareTo(Duration.ZERO);
			}
		}
		assertTrue(exact, "a stored number below the queued time that reads back as exactly the queued time");

		poll(r, r.b(), since.plusMinutes(16));

		assertEquals(0, alerts(r, t), "this period was told at its start: not again");
	}

	/** Logs of the poll that must not fail it: what is logged, and what is not an error at all. */
	@Test
	public void aFailureOfAnAlertIsLoggedAndAnUndatedTaskIsNotAFailure() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		Logger logger = (Logger) LogManager
				.getLogger(AgentSameAgentRuleService.class);
		Captured seen = new Captured();
		seen.start();
		Level before = logger.getLevel();
		Configurator.setLevel(AgentSameAgentRuleService.class.getName(),
				Level.INFO);
		logger.addAppender(seen);
		try {
			AgentTaskData undated = reload(t);
			ReflectionTestUtils.setField(undated, "statusHistory", new ArrayList<>());
			ReflectionTestUtils.setField(undated, "createdDate", null);
			var rc = agentBoardService.getRoleConfig(r.boardUuid(), "tester").orElseThrow();
			ruleService.alertBarred(List.of(new Barred(fresh(r), undated, rc)), ZonedDateTime.now().plusHours(2));
			assertEquals(0, seen.errors().size(), "a task with no queued time is nothing to alert and no failure: " + seen.errors());

			AgentTaskData old = reload(t);
			assertEquals(null, old.getSameAgentAlertedAt(), "the undated task was not told");
			assertDoesNotThrow(() -> ruleService.alertBarred(List.of(new Barred(null, old, rc)), ZonedDateTime.now().plusHours(2)));
			assertEquals(1, seen.errors().size(), "a failure is logged once: " + seen.errors() + " all: " + seen.all());
			assertTrue(seen.errors().get(0).contains(old.getUuid().toString()), seen.errors().get(0));
		} finally {
			logger.removeAppender(seen);
			Configurator.setLevel(AgentSameAgentRuleService.class.getName(), before);
			seen.stop();
		}
	}

	/** The take-back is for any failure of the post, not only a refusal the board's own code words. */
	@Test
	public void aFailureOfTheKindThatIsNotARefusalTakesTheStampBackToo() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		ZonedDateTime clock = sinceOf(t).plusMinutes(16);
		AgentTaskData brokenCopy = reload(t);
		// a copy whose text cannot be built (it has no sign-off to name): the failure comes after the stamp, inside the post
		ReflectionTestUtils.setField(brokenCopy, "signOffs", new ArrayList<>());
		var rc = agentBoardService.getRoleConfig(r.boardUuid(), "tester").orElseThrow();

		assertDoesNotThrow(() -> ruleService.alertBarred(List.of(new Barred(fresh(r), brokenCopy, rc)), clock));

		assertEquals(0, alerts(r, t), "nothing was posted");
		assertNull(reload(t).getSameAgentAlertedAt(), "and the stamp is not left behind, so the next poll tells it");
		poll(r, r.b(), clock);
		assertEquals(1, alerts(r, t));
	}

	/** Minimal in-memory appender, as in MetricsHandOffTest. */
	private static class Captured extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());

		Captured() {
			super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY);
		}

		@Override
		public void append(LogEvent event) {
			events.add(event.toImmutable());
		}

		List<String> all() {
			synchronized (events) {
				return events.stream().map(e -> e.getLevel() + " " + e.getMessage().getFormattedMessage()).toList();
			}
		}

		List<String> errors() {
			synchronized (events) {
				return events.stream().filter(e -> e.getLevel().isMoreSpecificThan(Level.ERROR))
						.map(e -> e.getMessage().getFormattedMessage()).toList();
			}
		}
	}
}
