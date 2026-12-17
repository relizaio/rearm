/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.model.AgentActor;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.SameAgentAllowance;
import io.reliza.model.AgentTaskData.SignOff;
import io.reliza.model.AgentTaskData.SignOffOutcome;
import io.reliza.model.AgentTaskRoleConfigData;

/**
 * The pure predicates of the same-agent rule on {@link AgentTaskData} (task TPF-390, mutation round of TPF-391): the
 * newest agent sign-off, when an allowance stands, what is served as standing, the one predicate that bars. No
 * Spring context. Calls that may meet a null are wrapped, so a null pointer reads as a failed assertion.
 */
public class AgentSameAgentPredicateTest {

	static final ZonedDateTime T0 = ZonedDateTime.of(2026, 12, 1, 10, 0, 0, 500, ZoneOffset.UTC);
	final UUID agentX = UUID.randomUUID();
	final UUID agentY = UUID.randomUUID();
	final UUID roleR = UUID.randomUUID();
	final UUID roleQ = UUID.randomUUID();

	AgentTaskRoleConfigData role(UUID uuid, boolean distinct) {
		AgentTaskRoleConfigData rc = new AgentTaskRoleConfigData();
		ReflectionTestUtils.setField(rc, "uuid", uuid);
		rc.setName("tester");
		rc.setRequireDistinctAgent(distinct);
		return rc;
	}

	SignOff signOff(String role, UUID agent, ZonedDateTime at, AgentActor reviewer) {
		return new SignOff(role, roleR, agent, UUID.randomUUID(), null == at ? null : at.minusMinutes(5), at, SignOffOutcome.PASSED, "note",
				null, reviewer, null, List.of());
	}

	SameAgentAllowance allowance(UUID roleUuid, UUID agent, ZonedDateTime against) {
		return new SameAgentAllowance("tester", roleUuid, agent, against, AgentActor.ofSession(UUID.randomUUID()), T0.plusHours(1),
				"why");
	}

	/** A task whose sign-offs are given oldest first, with role R. */
	AgentTaskData task(SignOff... all) {
		AgentTaskData td = new AgentTaskData();
		td.setRoleUuid(roleR);
		td.setSignOffs(new ArrayList<>(List.of(all)));
		return td;
	}

	@Test
	public void theNewestAgentSignOffIsFoundAmongPeopleAndAgents() {
		AgentTaskData none = new AgentTaskData();
		assertNull(assertDoesNotThrow(none::lastAgentSignOff));
		none.setSignOffs(null);
		assertNull(assertDoesNotThrow(none::lastAgentSignOff), "a null list");
		AgentActor person = AgentActor.ofUser(UUID.randomUUID(), "ops@example.com");
		SignOff one = signOff("coder", agentX, T0, null);
		SignOff two = signOff("tester", agentY, T0.plusMinutes(10), null);
		SignOff byPerson = signOff("signoff", null, T0.plusMinutes(20), person);

		assertSame(one, task(one).lastAgentSignOff(), "the only one");
		assertSame(two, task(one, two).lastAgentSignOff(), "the newest, not the oldest");
		assertSame(two, task(one, two, byPerson).lastAgentSignOff(), "a person's is skipped at the end");
		assertSame(two, task(byPerson, one, two, byPerson).lastAgentSignOff(), "and around");
		assertSame(one, task(one, byPerson).lastAgentSignOff(), "a person's after the only agent's");
		assertNull(task(byPerson).lastAgentSignOff(), "people only");
		assertSame(one, task(one, byPerson, byPerson).lastAgentSignOff());
		assertEquals(agentY, task(one, two, byPerson).lastSignOffAgent());
	}

	@Test
	public void theFirstSignOffIsReachedWhenTheOthersAreSkipped() {
		AgentActor person = AgentActor.ofUser(UUID.randomUUID(), "ops@example.com");
		SignOff first = signOff("coder", agentX, T0, null);
		AgentTaskData td = task(first, signOff("signoff", null, T0.plusMinutes(1), person),
				signOff("signoff", null, T0.plusMinutes(2), person));
		assertSame(first, td.lastAgentSignOff());
	}

	/** The fixture of a standing allowance: X made the newest agent sign-off at T0, the allowance is against it. */
	AgentTaskData withStanding() {
		AgentTaskData td = task(signOff("tester", agentX, T0, null));
		td.setSameAgentAllowance(allowance(roleR, agentX, T0));
		return td;
	}

	boolean stands(AgentTaskData td, UUID roleUuid, UUID agent) {
		return assertDoesNotThrow(() -> td.allowanceStands(roleUuid, agent));
	}

	@Test
	public void anAllowanceStandsOnlyForItsRoleAgentAndSignOff() {
		AgentTaskData td = withStanding();
		assertTrue(stands(td, roleR, agentX), "the baseline");
		assertTrue(assertDoesNotThrow(() -> td.allowanceStands(role(roleR, true), agentX)), "by the config");
		assertFalse(stands(td, roleQ, agentX), "another role");
		assertFalse(stands(td, roleR, agentY), "another agent");
		assertFalse(stands(td, null, agentX), "no role");
		assertFalse(stands(td, roleR, null), "no agent");
		assertFalse(assertDoesNotThrow(() -> td.allowanceStands((AgentTaskRoleConfigData) null, agentX)), "no config");
		assertFalse(assertDoesNotThrow(() -> td.allowanceStands(role(roleQ, true), agentX)), "a config of another role");
		assertTrue(assertDoesNotThrow(() -> td.allowanceStands(role(roleR, false), agentX)), "the flag is not read here");
	}

	@Test
	public void anAllowanceStandsOnlyWhileItsSignOffIsTheNewest() {
		AgentTaskData td = withStanding();
		assertTrue(stands(td, roleR, agentX));
		td.addSignOff(signOff("tester", agentX, T0.plusMinutes(1), null));
		assertFalse(stands(td, roleR, agentX), "used up by a newer sign-off of the same agent");

		AgentTaskData other = withStanding();
		other.addSignOff(signOff("coder", agentY, T0.plusMinutes(1), null));
		assertFalse(stands(other, roleR, agentX), "fallen with another agent's sign-off");
		assertFalse(stands(other, roleR, agentY), "and not for the other agent either");

		AgentTaskData person = withStanding();
		person.addSignOff(signOff("signoff", null, T0.plusMinutes(1), AgentActor.ofUser(UUID.randomUUID(), "ops@example.com")));
		assertTrue(stands(person, roleR, agentX), "a person's sign-off does not move the reference");

		AgentTaskData bare = new AgentTaskData();
		bare.setSameAgentAllowance(allowance(roleR, agentX, T0));
		assertFalse(stands(bare, roleR, agentX), "no agent sign-off at all");
	}

	@Test
	public void theSignOffTimeIsComparedAsAnInstantToTheNanosecond() {
		AgentTaskData older = task(signOff("tester", agentX, T0, null));
		older.setSameAgentAllowance(allowance(roleR, agentX, T0.minusNanos(1)));
		assertFalse(stands(older, roleR, agentX), "against a sign-off 1 ns older");
		AgentTaskData newer = task(signOff("tester", agentX, T0, null));
		newer.setSameAgentAllowance(allowance(roleR, agentX, T0.plusNanos(1)));
		assertFalse(stands(newer, roleR, agentX), "against a time 1 ns newer");
		AgentTaskData earlier = task(signOff("tester", agentX, T0, null));
		earlier.setSameAgentAllowance(allowance(roleR, agentX, T0.minusDays(1)));
		assertFalse(stands(earlier, roleR, agentX), "against a much older time");
		AgentTaskData later = task(signOff("tester", agentX, T0, null));
		later.setSameAgentAllowance(allowance(roleR, agentX, T0.plusDays(1)));
		assertFalse(stands(later, roleR, agentX), "against a much newer time");
		AgentTaskData sameSecond = task(signOff("tester", agentX, T0.withNano(100), null));
		sameSecond.setSameAgentAllowance(allowance(roleR, agentX, T0.withNano(900)));
		assertFalse(stands(sameSecond, roleR, agentX), "the same second, other nanoseconds");
		AgentTaskData zone = task(signOff("tester", agentX, T0, null));
		zone.setSameAgentAllowance(allowance(roleR, agentX, T0.withZoneSameInstant(ZoneId.of("Asia/Kolkata"))));
		assertTrue(stands(zone, roleR, agentX), "the same instant in another zone");
		AgentTaskData reversed = task(signOff("tester", agentX, T0.withZoneSameInstant(ZoneId.of("America/Los_Angeles")), null));
		reversed.setSameAgentAllowance(allowance(roleR, agentX, T0));
		assertTrue(stands(reversed, roleR, agentX), "the same instant, the sign-off in another zone");
	}

	@Test
	public void anIncompleteAllowanceOrSignOffNeverStands() {
		AgentTaskData noRole = task(signOff("tester", agentX, T0, null));
		noRole.setSameAgentAllowance(allowance(null, agentX, T0));
		assertFalse(stands(noRole, roleR, agentX), "an allowance with no role");
		AgentTaskData noAgent = task(signOff("tester", agentX, T0, null));
		noAgent.setSameAgentAllowance(allowance(roleR, null, T0));
		assertFalse(stands(noAgent, roleR, agentX), "an allowance with no agent");
		AgentTaskData noTime = task(signOff("tester", agentX, T0, null));
		noTime.setSameAgentAllowance(allowance(roleR, agentX, null));
		assertFalse(stands(noTime, roleR, agentX), "an allowance against no time");
		AgentTaskData noStamp = task(signOff("tester", agentX, null, null));
		noStamp.setSameAgentAllowance(allowance(roleR, agentX, T0));
		assertFalse(stands(noStamp, roleR, agentX), "a sign-off with no time");
		AgentTaskData unset = task(signOff("tester", agentX, T0, null));
		assertFalse(stands(unset, roleR, agentX), "no allowance");
		AgentTaskData noneAtAll = new AgentTaskData();
		assertFalse(stands(noneAtAll, roleR, agentX));
	}

	@Test
	public void anAllowanceOfTheLastAgentNamesTheLastAgentOnly() {
		AgentTaskData td = task(signOff("coder", agentY, T0.minusMinutes(5), null), signOff("tester", agentX, T0, null));
		td.setSameAgentAllowance(allowance(roleR, agentY, T0));
		assertFalse(stands(td, roleR, agentY), "the allowance names Y but X signed last");
		assertFalse(stands(td, roleR, agentX), "and it does not name X");
		td.setSameAgentAllowance(allowance(roleR, agentX, T0));
		assertTrue(stands(td, roleR, agentX));
		assertFalse(stands(td, roleR, agentY));
	}

	@Test
	public void theStandingAllowanceIsServedOnlyForTheTasksOwnRole() {
		AgentTaskData td = withStanding();
		assertSame(td.getSameAgentAllowance(), assertDoesNotThrow(td::standingAllowance));
		td.setRoleUuid(roleQ);
		assertNull(assertDoesNotThrow(td::standingAllowance), "the task moved to another role");
		td.setRoleUuid(roleR);
		td.addSignOff(signOff("tester", agentX, T0.plusMinutes(1), null));
		assertNull(td.standingAllowance(), "used up");
		AgentTaskData fell = withStanding();
		fell.addSignOff(signOff("coder", agentY, T0.plusMinutes(1), null));
		assertNull(fell.standingAllowance(), "fallen");
		AgentTaskData none = task(signOff("tester", agentX, T0, null));
		assertNull(assertDoesNotThrow(none::standingAllowance), "none stored");
		AgentTaskData wrongAgent = task(signOff("coder", agentY, T0.minusMinutes(5), null), signOff("tester", agentX, T0, null));
		wrongAgent.setSameAgentAllowance(allowance(roleR, agentY, T0));
		assertNull(wrongAgent.standingAllowance(), "an allowance of the agent that did not sign last");
	}

	boolean barred(AgentTaskData td, boolean distinct, UUID agent) {
		return assertDoesNotThrow(() -> td.barredBySameAgentRule(role(roleR, distinct), agent));
	}

	@Test
	public void theRuleBarsTheLastAgentOfARoleThatRequiresADistinctAgent() {
		AgentTaskData td = task(signOff("coder", agentY, T0.minusMinutes(5), null), signOff("tester", agentX, T0, null));
		assertTrue(barred(td, true, agentX), "the last agent");
		assertTrue(barred(td, true, new UUID(agentX.getMostSignificantBits(), agentX.getLeastSignificantBits())),
				"an equal uuid that is another object");
		assertFalse(barred(td, true, agentY), "an earlier agent");
		assertFalse(barred(td, true, UUID.randomUUID()), "a stranger");
		assertFalse(barred(td, true, null), "no agent");
		assertFalse(barred(td, false, agentX), "a role without the flag");
		assertFalse(barred(new AgentTaskData(), true, agentX), "a task with no sign-off");
		assertFalse(barred(task(signOff("signoff", null, T0, AgentActor.ofUser(UUID.randomUUID(), "o@e.com"))), true, agentX),
				"a person's sign-off only");
		AgentTaskData byPersonLast = task(signOff("tester", agentX, T0, null),
				signOff("signoff", null, T0.plusMinutes(1), AgentActor.ofUser(UUID.randomUUID(), "o@e.com")));
		assertTrue(barred(byPersonLast, true, agentX), "a person's sign-off does not clear it");
	}

	@Test
	public void aStandingAllowanceLiftsTheBarForItsAgentOnly() {
		AgentTaskData td = withStanding();
		assertFalse(barred(td, true, agentX), "allowed");
		AgentTaskData used = withStanding();
		used.addSignOff(signOff("tester", agentX, T0.plusMinutes(1), null));
		assertTrue(barred(used, true, agentX), "used up: barred again");
		AgentTaskData wrongRole = withStanding();
		wrongRole.setSameAgentAllowance(allowance(roleQ, agentX, T0));
		assertTrue(barred(wrongRole, true, agentX), "an allowance for another role");
		AgentTaskData againstOld = withStanding();
		againstOld.setSameAgentAllowance(allowance(roleR, agentX, T0.minusNanos(1)));
		assertTrue(barred(againstOld, true, agentX), "an allowance against an older sign-off");
		AgentTaskData other = task(signOff("coder", agentY, T0.minusMinutes(5), null), signOff("tester", agentX, T0, null));
		other.setSameAgentAllowance(allowance(roleR, agentY, T0));
		assertTrue(barred(other, true, agentX), "an allowance for the other agent");
	}

	@Test
	public void theCopiesOfASignOffKeepOrSetTheAllowance() {
		SameAgentAllowance al = allowance(roleR, agentX, T0);
		SignOff plain = signOff("tester", agentX, T0, null);
		assertNull(plain.sameAgentAllowance(), "the compatibility constructor");
		SignOff withIt = plain.withSameAgentAllowance(al);
		assertSame(al, withIt.sameAgentAllowance());
		assertNull(withIt.withSameAgentAllowance(null).sameAgentAllowance(), "replaced by nothing");
		SameAgentAllowance other = allowance(roleQ, agentY, T0);
		assertSame(other, withIt.withSameAgentAllowance(other).sameAgentAllowance(), "replaced by another");
		assertSame(al, withIt.withUsage(null).sameAgentAllowance(), "withUsage");
		assertSame(al, withIt.withAnswered(UUID.randomUUID()).sameAgentAllowance(), "withAnswered");
		assertSame(al, withIt.withPromotions(List.of()).sameAgentAllowance(), "withPromotions with none");
		assertSame(al, withIt.withPromotions(null).sameAgentAllowance(), "withPromotions with null");
		assertEquals(plain.agent(), withIt.agent());
		assertEquals(plain.signedOffAt(), withIt.signedOffAt());
	}

	@Test
	public void theStoredShapeHoldsTheNewFieldsOnlyWhereTheyAreWritten() throws Exception {
		AgentTaskData td = withStanding();
		td.setSameAgentAlertedAt(T0);
		String json = Utils.OM.writeValueAsString(td);
		assertTrue(json.contains("\"sameAgentAllowance\""), json);
		assertTrue(json.contains("\"sameAgentAlertedAt\""), json);
		assertFalse(json.contains("lastAgentSignOff"), "a pure method is no stored property");
		assertFalse(json.contains("standingAllowance"), "a pure method is no stored property");

		AgentTaskData plain = task(signOff("tester", agentX, T0, null));
		String plainJson = Utils.OM.writeValueAsString(plain.getSignOffs().get(0));
		assertFalse(plainJson.contains("sameAgentAllowance"), "a sign-off with none writes no key: " + plainJson);
		String withJson = Utils.OM.writeValueAsString(plain.getSignOffs().get(0).withSameAgentAllowance(allowance(roleR, agentX, T0)));
		assertTrue(withJson.contains("sameAgentAllowance"), withJson);

		AgentTaskData back = Utils.OM.readValue(json, AgentTaskData.class);
		assertNotNull(back.getSameAgentAllowance());
		assertEquals(T0.toInstant(), back.getSameAgentAlertedAt().toInstant());
		assertEquals(td.getSameAgentAllowance().reason(), back.getSameAgentAllowance().reason());
	}

	@Test
	public void anAllowanceReadsWithKeysThisBuildDoesNotKnow() throws Exception {
		String json = "{\"role\":\"tester\",\"roleUuid\":\"" + roleR + "\",\"agent\":\"" + agentX
				+ "\",\"reason\":\"why\",\"someFutureKey\":{\"a\":1}}";
		SameAgentAllowance read = assertDoesNotThrow(() -> Utils.OM.readValue(json, SameAgentAllowance.class));
		assertEquals("why", read.reason());
		assertEquals(agentX, read.agent());
		assertEquals(roleR, read.roleUuid());
		assertNull(read.againstSignedOffAt());
	}
}
