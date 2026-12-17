/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.service.AgentSessionService.PolledSeat;
import io.reliza.ws.App;

/**
 * The read the same-agent alert makes of the seats that polled a board (task TPF-390, mutation round of TPF-391):
 * which sessions it serves, the window it keeps them in, and what it does with a row it cannot read. The rows planted
 * here are keyed by the board of the test's own rig and taken out again.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentSeatReaderTest extends AgentSameAgentRuleTestBase {

	static final ZonedDateTime T = ZonedDateTime.now().withNano(123456789);

	Map<UUID, PolledSeat> seats(SRig r, ZonedDateTime since) {
		return agentSessionService.seatsPolledSince(r.boardUuid(), since).stream()
				.collect(Collectors.toMap(PolledSeat::session, Function.identity()));
	}

	/** Take the planted activity of the board off the session again. */
	/** Takes the planted state off a session: the board's activity, and the agent put back as the session was made with it. */
	void unplant(SRig r, Who who) {
		jdbc.update("UPDATE rearm.agent_sessions SET record_data = record_data #- ARRAY['boardActivity', ?] WHERE uuid = ?",
				r.boardUuid().toString(), who.sessionUuid());
		if (null != who.agentUuid()) {
			jdbc.update("UPDATE rearm.agent_sessions SET record_data = jsonb_set(record_data, '{agent}', to_jsonb(?::text)) WHERE uuid = ?",
					who.agentUuid().toString(), who.sessionUuid());
		}
	}

	@Test
	public void anOpenSessionIsServedWithItsOwnSessionAgentAndRoles() throws Exception {
		SRig r = sameRig();
		polled(r, r.a(), T, "tester", "qa2");
		polled(r, r.b(), T.plusSeconds(1));

		Map<UUID, PolledSeat> seen = seats(r, T.minusMinutes(1));

		assertEquals(Map.of(r.a().sessionUuid(), new PolledSeat(r.a().sessionUuid(), r.a().agentUuid(), List.of("tester", "qa2")),
				r.b().sessionUuid(), new PolledSeat(r.b().sessionUuid(), r.b().agentUuid(), List.of())), seen,
				"A with the roles it declared, B with none (any role), C never polled");
	}

	@Test
	public void theWindowOpensAtTheInstantAndNotASecondOrFiveMinutesEitherSide() throws Exception {
		SRig r = sameRig();
		polled(r, r.a(), T, "tester");

		assertEquals(1, seats(r, T).size(), "a poll at exactly the start of the window is in it");
		assertEquals(1, seats(r, T.minusNanos(1)).size());
		assertEquals(1, seats(r, T.minusHours(1)).size(), "an older start keeps a newer poll");
		assertEquals(0, seats(r, T.plusNanos(1)).size(), "a poll a nanosecond before the window is out");
		assertEquals(0, seats(r, T.plusSeconds(1)).size());
		assertEquals(0, seats(r, T.plusMinutes(4)).size());
		assertEquals(0, seats(r, T.plusMinutes(6)).size());
		assertEquals(1, seats(r, T.minusMinutes(6)).size());
	}

	@Test
	public void aClosedSessionAndABlockedOneAreNotSeats() throws Exception {
		SRig r = sameRig();
		polled(r, r.a(), T);
		polled(r, r.b(), T);
		Who blocked = who(r.org(), "blocked");
		polled(r, blocked, T);
		agentSessionService.close(r.a().sessionUuid(), WU);
		jdbc.update("UPDATE rearm.agent_sessions SET record_data = jsonb_set(record_data, '{status}', '\"BLOCKED\"') WHERE uuid = ?",
				blocked.sessionUuid());

		try {
			assertEquals(List.of(r.b().sessionUuid()), List.copyOf(seats(r, T.minusMinutes(1)).keySet()),
					"only the open session");
		} finally {
			jdbc.update("UPDATE rearm.agent_sessions SET record_data = jsonb_set(record_data, '{status}', '\"CLOSED\"') WHERE uuid = ?",
					blocked.sessionUuid());
		}
	}

	@Test
	public void aPollOfAnotherBoardIsNotASeatOfThisOne() throws Exception {
		SRig r = sameRig();
		SRig other = sameRig();
		polled(r, r.a(), T);
		polled(other, r.b(), T);

		assertEquals(List.of(r.a().sessionUuid()), List.copyOf(seats(r, T.minusMinutes(1)).keySet()));
		assertEquals(List.of(r.b().sessionUuid()), List.copyOf(seats(other, T.minusMinutes(1)).keySet()));
	}

	@Test
	public void aSessionWithoutAnAgentIsServedWithNoneAndARowThatCannotBeReadDropsOnlyItself() throws Exception {
		SRig r = sameRig();
		Who noAgent = who(r.org(), "no-agent");
		Who garbled = who(r.org(), "garbled");
		Who notANumber = who(r.org(), "not-a-number");
		polled(r, r.a(), T, "tester");
		polled(r, noAgent, T);
		polled(r, garbled, T);
		polled(r, notANumber, T);
		jdbc.update("UPDATE rearm.agent_sessions SET record_data = record_data - 'agent' WHERE uuid = ?", noAgent.sessionUuid());
		jdbc.update("UPDATE rearm.agent_sessions SET record_data = jsonb_set(record_data, '{agent}', '\"not-a-uuid\"') WHERE uuid = ?",
				garbled.sessionUuid());
		jdbc.update("UPDATE rearm.agent_sessions SET record_data = jsonb_set(record_data, ARRAY['boardActivity', ?, 'lastPollAt'],"
				+ " '\"yesterday\"') WHERE uuid = ?", r.boardUuid().toString(), notANumber.sessionUuid());
		try {
			Map<UUID, PolledSeat> seen = assertDoesNotThrow(() -> seats(r, T.minusMinutes(1)));

			assertEquals(new PolledSeat(r.a().sessionUuid(), r.a().agentUuid(), List.of("tester")), seen.get(r.a().sessionUuid()),
					"a good row beside bad ones");
			assertEquals(new PolledSeat(noAgent.sessionUuid(), null, List.of()), seen.get(noAgent.sessionUuid()),
					"no agent is a seat without one");
			assertNull(seen.get(garbled.sessionUuid()), "an agent that is not a uuid: that row only is dropped");
			assertNull(seen.get(notANumber.sessionUuid()), "a poll time that is not a number is no poll");
			assertEquals(2, seen.size());
		} finally {
			unplant(r, noAgent);
			unplant(r, garbled);
			unplant(r, notANumber);
		}
	}

	@Test
	public void aSessionThatPolledWithoutRolesHasTheEmptyListAndOneThatNeverStoredRolesTheSame() throws Exception {
		SRig r = sameRig();
		polled(r, r.a(), T);
		polled(r, r.b(), T, "tester");
		jdbc.update("UPDATE rearm.agent_sessions SET record_data = record_data #- ARRAY['boardActivity', ?, 'roles'] WHERE uuid = ?",
				r.boardUuid().toString(), r.b().sessionUuid());
		try {
			Map<UUID, PolledSeat> seen = seats(r, T.minusMinutes(1));
			assertEquals(List.of(), seen.get(r.a().sessionUuid()).roles());
			assertEquals(List.of(), seen.get(r.b().sessionUuid()).roles(), "no roles key reads as any role");
		} finally {
			unplant(r, r.b());
		}
	}
}
