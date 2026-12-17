/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentActor;
import io.reliza.model.AgentActor.ActorKind;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.SameAgentAllowance;
import io.reliza.model.AgentTaskData.StatusChange;
import io.reliza.model.AgentTaskData.StatusTrigger;
import io.reliza.model.AgentTaskData.TaskStatus;
import io.reliza.model.AgentTaskRoleConfigData.RoleKind;
import io.reliza.model.AgentTaskRoleConfigData.RoleNecessity;
import io.reliza.model.ApiKey;
import io.reliza.model.User;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.AgentTaskService.Confirmer;
import io.reliza.ws.App;

/**
 * The sentences of the same-agent rule, whole and in the order the verb checks them (task TPF-390, mutation round of
 * TPF-391): the refusal of {@code assign}, each refusal of {@code allowSameAgent}, what a grant records (the
 * allowance, the history row, the INFO event), and the order of the seven steps. The coder's classes pin these by
 * what they contain; these pin them whole.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentWordingTest extends AgentSameAgentRuleTestBase {

	String words(ZonedDateTime at) {
		return AgentSameAgentRuleService.words(at);
	}

	RelizaException refused(AgentTaskData t, String reason, AgentActor actor, Confirmer caller) {
		return assertThrows(RelizaException.class, () -> agentTaskService.allowSameAgent(t.getUuid(), reason, actor, caller, WU));
	}

	Confirmer seat(SRig r) {
		return new Confirmer(r.c().agentUuid(), null);
	}

	@Test
	public void theAssignRefusalIsOneWholeSentence() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "coder");
		passes(r, t, r.a());
		sendTo(r, t, "tester", "to tester");
		String key = reload(t).getKey();
		assertNotNull(key);

		RelizaException e = assertThrows(RelizaException.class,
				() -> agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU));

		assertEquals("Role tester requires a distinct agent from the last sign-off (separation of duties): this agent made the"
				+ " last sign-off on " + key + " (coder, " + words(reload(t).lastAgentSignOff().signedOffAt()) + "). The"
				+ " coordinator seat or a person with write access to the board can allow it: rearm agent task"
				+ " allow-same-agent " + key + " --session <coordinator session> --reason '<why>'", e.getMessage());
	}

	@Test
	public void eachRefusalOfTheVerbIsOneWholeSentence() throws Exception {
		SRig r = sameRig();
		AgentTaskData assigned = tpf361(r);
		agentTaskService.assign(assigned.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		assertEquals("The same-agent rule is lifted on a QUEUED task; " + reload(assigned).getKey() + " is ASSIGNED",
				refused(assigned, "why", seatActor(r), seat(r)).getMessage());

		AgentTaskData coder = queuedFor(r, "coder");
		assertEquals("Role coder does not require a distinct agent: there is nothing to allow",
				refused(coder, "why", seatActor(r), seat(r)).getMessage());

		AgentTaskData none = queuedFor(r, "tester");
		assertEquals(reload(none).getKey() + " has no agent sign-off yet: no agent is barred",
				refused(none, "why", seatActor(r), seat(r)).getMessage());

		AgentTaskData ready = tpf361(r);
		assertEquals("A same-agent allowance needs a reason: say why the agent may work the task again",
				refused(ready, "  ", seatActor(r), seat(r)).getMessage());
		assertEquals("A same-agent allowance needs a reason: say why the agent may work the task again",
				refused(ready, null, seatActor(r), seat(r)).getMessage());
		assertEquals("The same-agent rule cannot be lifted by the agent it bars: this seat runs under the same agent or"
				+ " agent identity as the agent that made the last sign-off. A person with write access to the board can"
				+ " allow it on the task page.",
				refused(ready, "why", seatActor(r), new Confirmer(r.b().agentUuid(), null)).getMessage());
		assertNull(reload(ready).getSameAgentAllowance());
	}

	@Test
	public void aStandingAllowanceIsRefusedNamingItsGrantorAndTime() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		agentTaskService.allowSameAgent(t.getUuid(), "first", seatActor(r), seat(r), WU);
		SameAgentAllowance al = reload(t).getSameAgentAllowance();
		String sessionWords = r.c().sessionUuid().toString().substring(0, 8);

		assertEquals("The same agent is already allowed on " + reload(t).getKey() + " for tester (by " + sessionWords + ", "
				+ words(al.grantedAt()) + ")", refused(t, "again", seatActor(r), seat(r)).getMessage());
		assertEquals(1, allowRows(t));
	}

	@Test
	public void theGrantorIsNamedByNameThenByUuidThenAsSomeone() throws Exception {
		AgentActor person = AgentActor.ofUser(UUID.randomUUID(), "ops@acme.example");
		AgentActor blankName = new AgentActor(ActorKind.USER, UUID.fromString("12345678-aaaa-bbbb-cccc-1234567890ab"), "   ");
		AgentActor emptyName = new AgentActor(ActorKind.USER, UUID.fromString("87654321-aaaa-bbbb-cccc-1234567890ab"), "");
		AgentActor nobody = new AgentActor(ActorKind.SYSTEM, null, null);
		AgentActor onlyName = new AgentActor(ActorKind.SYSTEM, null, "the-rule");
		Object[][] cases = {{person, "ops@acme.example"}, {blankName, "12345678"}, {emptyName, "87654321"}, {nobody, "someone"},
				{onlyName, "the-rule"}};
		for (Object[] c : cases) {
			SRig r = sameRig();
			AgentTaskData t = tpf361(r);
			AgentActor actor = (AgentActor) c[0];
			assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t.getUuid(), "go", actor, new Confirmer(null, null), WU));
			SignOffWords w = new SignOffWords(reload(t));
			assertEquals(reload(t).getKey() + ": the agent of the last sign-off (tester, " + w.at + ") is allowed to take tester"
					+ " again, by " + c[1] + ": go", infosOf(r, t).stream().filter(m -> m.contains("allowed to take")).findFirst().orElseThrow(),
					"the INFO names " + c[1]);
			assertEquals("The same agent is already allowed on " + reload(t).getKey() + " for tester (by " + c[1] + ", "
					+ words(reload(t).getSameAgentAllowance().grantedAt()) + ")",
					refused(t, "again", actor, new Confirmer(null, null)).getMessage());
		}
	}


	/** Move the newest sign-off of the task {@code minutesAgo} minutes into the past: its minute is then not this minute. */
	void backdateLastSignOff(AgentTaskData t, int minutesAgo) {
		jdbc.update("UPDATE rearm.agent_tasks SET record_data = jsonb_set(record_data, ARRAY['signOffs', "
				+ "(jsonb_array_length(record_data->'signOffs') - 1)::text, 'signedOffAt'], to_jsonb(cast(? as numeric))) WHERE uuid = ?",
				AgentSessionService.epochSecondsOf(ZonedDateTime.now().minusMinutes(minutesAgo)), t.getUuid());
	}

	void withoutIdentity(Who who) {
		jdbc.update("UPDATE rearm.agents SET record_data = record_data - 'agentIdentity' WHERE uuid = ?", who.agentUuid());
		assertNull(agentService.getAgentData(who.agentUuid()).orElseThrow().getAgentIdentity());
	}

	record SignOffWords(String at) {
		SignOffWords(AgentTaskData t) {
			this(AgentSameAgentRuleService.words(t.lastAgentSignOff().signedOffAt()));
		}
	}

	@Test
	public void aGrantIsRecordedInFull() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		backdateLastSignOff(t, 125);
		AgentTaskData before = reload(t);
		Thread.sleep(30);
		ZonedDateTime from = ZonedDateTime.now().minusNanos(1000);

		agentTaskService.allowSameAgent(t.getUuid(), "  more   testing\n please ", seatActor(r), seat(r), WU);

		ZonedDateTime to = ZonedDateTime.now().plusSeconds(1);
		AgentTaskData after = reload(t);
		SameAgentAllowance al = after.getSameAgentAllowance();
		assertEquals("tester", al.role());
		assertEquals(agentBoardService.getRoleConfig(r.boardUuid(), "tester").orElseThrow().getUuid(), al.roleUuid());
		assertEquals(r.b().agentUuid(), al.agent());
		assertEquals(before.lastAgentSignOff().signedOffAt().toInstant(), al.againstSignedOffAt().toInstant());
		assertEquals(seatActor(r), al.grantedBy());
		assertNotNull(al.grantedAt(), "granted at a time");
		assertTrue(!al.grantedAt().isBefore(from) && !al.grantedAt().isAfter(to), "granted now: " + al.grantedAt());
		assertEquals("more testing please", al.reason(), "trimmed and the white space collapsed");

		StatusChange row = after.getStatusHistory().get(after.getStatusHistory().size() - 1);
		assertEquals(TaskStatus.QUEUED, row.from());
		assertEquals(TaskStatus.QUEUED, row.to());
		assertEquals(StatusTrigger.ALLOW_SAME_AGENT, row.trigger());
		assertEquals(seatActor(r), row.actor());
		assertEquals("tester, same agent as the sign-off of " + words(before.lastAgentSignOff().signedOffAt())
				+ ": more testing please", row.note());
		assertEquals(before.getStatusHistory().size() + 1, after.getStatusHistory().size());

		String info = infosOf(r, t).stream().filter(m -> m.contains("allowed to take")).findFirst().orElseThrow();
		assertEquals(after.getKey() + ": the agent of the last sign-off (tester, " + words(before.lastAgentSignOff().signedOffAt())
				+ ") is allowed to take tester again, by " + r.c().sessionUuid().toString().substring(0, 8)
				+ ": more testing please", info);
	}

	@Test
	public void theSignOffNamedInTheRecordIsTheLastAgentsNotTheTargetRoles() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "coder");
		passes(r, t, r.a());
		sendTo(r, t, "tester", "to tester");
		AgentTaskData before = reload(t);

		agentTaskService.allowSameAgent(t.getUuid(), "go", seatActor(r), seat(r), WU);

		String signed = words(before.lastAgentSignOff().signedOffAt());
		assertEquals(before.getKey() + ": the agent of the last sign-off (coder, " + signed
				+ ") is allowed to take tester again, by " + r.c().sessionUuid().toString().substring(0, 8) + ": go",
				infosOf(r, t).stream().filter(m -> m.contains("allowed to take")).findFirst().orElseThrow());
		assertEquals("tester, same agent as the sign-off of " + signed + ": go", reload(t).getStatusHistory()
				.get(reload(t).getStatusHistory().size() - 1).note());
	}

	@Test
	public void aRoleTheVerbCannotLiftIsRefusedWhateverElseIsTrue() throws Exception {
		SRig r = sameRig();
		role(fresh(r), "gate2", 50, false, RoleKind.HUMAN);
		jdbc.update("UPDATE rearm.agent_task_role_configs SET record_data = jsonb_set(record_data, '{requireDistinctAgent}', 'true'::jsonb)"
				+ " WHERE record_data->>'board' = ? AND record_data->>'name' = 'gate2'", r.boardUuid().toString());
		assertTrue(agentBoardService.getRoleConfig(r.boardUuid(), "gate2").orElseThrow().isRequireDistinctAgent());
		AgentTaskData human = tpf361(r);
		sendTo(r, human, "gate2", "to the gate");
		assertEquals(TaskStatus.QUEUED, reload(human).getStatus());
		assertEquals("Role gate2 does not require a distinct agent: there is nothing to allow",
				refused(human, "why", seatActor(r), seat(r)).getMessage());

		AgentTaskData inactive = tpf361(r);
		agentBoardService.upsertRoleConfig(fresh(r), new AgentBoardService.RoleConfigSpec("tester", "p", 20, null, true, false,
				null, RoleKind.AGENTIC, RoleNecessity.OPTIONAL, null, List.of(), List.of(), null, null), true, WU);
		assertEquals("Role tester does not require a distinct agent: there is nothing to allow",
				refused(inactive, "why", seatActor(r), seat(r)).getMessage());
		role(fresh(r), "tester", 20, true, RoleKind.AGENTIC);

		AgentTaskData ghost = tpf361(r);
		AgentTaskData edited = reload(ghost);
		edited.setRole("ghost");
		agentTaskService.saveData(edited, WU);
		assertEquals("Role ghost does not require a distinct agent: there is nothing to allow",
				refused(ghost, "why", seatActor(r), seat(r)).getMessage());

		AgentTaskData ok = tpf361(r);
		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(ok.getUuid(), "why", seatActor(r), seat(r), WU));
	}

	@Test
	public void theStepsAreCheckedInTheOrderOfTheDesign() throws Exception {
		SRig r = sameRig();
		// 1 before 2: a task in work, in a role without the rule
		AgentTaskData coderInWork = queuedFor(r, "coder");
		agentTaskService.assign(coderInWork.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		assertTrue(refused(coderInWork, " ", seatActor(r), seat(r)).getMessage().startsWith("The same-agent rule is lifted on a QUEUED"));
		// 2 before 3: a role without the rule and no sign-off
		AgentTaskData coder = queuedFor(r, "coder");
		assertTrue(refused(coder, " ", seatActor(r), seat(r)).getMessage().startsWith("Role coder does not require"));
		// 3 before 5: no sign-off and no reason
		AgentTaskData none = queuedFor(r, "tester");
		assertTrue(refused(none, " ", seatActor(r), seat(r)).getMessage().contains("has no agent sign-off yet"));
		// 4 before 5: a standing allowance and no reason
		AgentTaskData standing = tpf361(r);
		agentTaskService.allowSameAgent(standing.getUuid(), "first", seatActor(r), seat(r), WU);
		assertTrue(refused(standing, " ", seatActor(r), seat(r)).getMessage().startsWith("The same agent is already allowed"));
		// 4 before 6: a standing allowance asked by the barred agent itself
		assertTrue(refused(standing, "why", seatActor(r), new Confirmer(r.b().agentUuid(), null)).getMessage()
				.startsWith("The same agent is already allowed"));
		// 5 before 6: no reason, asked by the barred agent itself
		AgentTaskData ready = tpf361(r);
		assertTrue(refused(ready, " ", seatActor(r), new Confirmer(r.b().agentUuid(), null)).getMessage()
				.startsWith("A same-agent allowance needs a reason"));
		// 1 before 6
		AgentTaskData busy = tpf361(r);
		agentTaskService.assign(busy.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		assertTrue(refused(busy, "why", seatActor(r), new Confirmer(r.b().agentUuid(), null)).getMessage()
				.startsWith("The same-agent rule is lifted on a QUEUED"));
	}

	@Test
	public void theSeatsCallerIsItsAgentAndTheOwnerOfAPersonalKey() throws Exception {
		SRig r = sameRig();
		User owner = person(r.org(), PermissionType.ADMIN);
		ApiKey personal = personalKey(r.org(), owner, PermissionType.ADMIN);
		UUID agent = r.c().agentUuid();

		Confirmer onPersonal = assertDoesNotThrow(() -> agentTaskService.seatCaller(agent, personal.getUuid()));
		assertEquals(new Confirmer(agent, owner.getUuid()), onPersonal);
		Confirmer onFreeform = assertDoesNotThrow(() -> agentTaskService.seatCaller(agent, r.c().key().getUuid()));
		assertEquals(new Confirmer(agent, null), onFreeform, "a key that is not personal has no owner to compare");
		Confirmer noKey = assertDoesNotThrow(() -> agentTaskService.seatCaller(agent, null));
		assertEquals(new Confirmer(agent, null), noKey);
		Confirmer unknown = assertDoesNotThrow(() -> agentTaskService.seatCaller(agent, UUID.randomUUID()));
		assertEquals(new Confirmer(agent, null), unknown);
	}

	@Test
	public void aSeatAndAPersonAreComparedByTheirOwnWay() throws Exception {
		SRig base = sameRig();
		User owner = person(base.org(), PermissionType.ADMIN);
		Who b = onKey(base.org(), personalKey(base.org(), owner, PermissionType.ADMIN), "b-owned");
		SRig r = new SRig(base.org(), base.board(), base.a(), b, base.c());
		AgentTaskData t = tpf361(r);
		String self = "The same-agent rule cannot be lifted by the agent it bars";

		assertTrue(refused(t, "x", seatActor(r), new Confirmer(r.c().agentUuid(), owner.getUuid())).getMessage().startsWith(self),
				"the owner of a personal key of the barred identity");
		assertTrue(refused(t, "x", seatActor(r), new Confirmer(null, owner.getUuid())).getMessage().startsWith(self),
				"a person who owns it, with no agent");
		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t.getUuid(), "x", seatActor(r),
				new Confirmer(r.c().agentUuid(), UUID.randomUUID()), WU));
		assertEquals(1, allowRows(t));
	}

	@Test
	public void aCallerWithNoAgentAndNoOwnerIsNotASelfGrant() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t.getUuid(), "x", seatActor(r), new Confirmer(null, null), WU));
		AgentTaskData u = tpf361(r);
		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(u.getUuid(), "x", seatActor(r), null, WU));
		assertEquals(1, allowRows(u));
	}

	@Test
	public void theAgentIdentityOfTheCallerIsComparedWithTheBarredAgents() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		Who twin = sameIdentityAs(r.org(), r.b(), "b-twin");
		Who stranger = who(r.org(), "stranger");

		assertTrue(refused(t, "x", seatActor(r), new Confirmer(twin.agentUuid(), null)).getMessage()
				.startsWith("The same-agent rule cannot be lifted"), "the same identity under another agent row");
		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t.getUuid(), "x", seatActor(r),
				new Confirmer(stranger.agentUuid(), null), WU));
	}

	@Test
	public void theHistoryNoteAndTheEventNameTheSignOffTimeNotTheTimeOfTheGrant() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		backdateLastSignOff(t, 125);
		String signed = words(reload(t).lastAgentSignOff().signedOffAt());
		assertTrue(!signed.equals(words(ZonedDateTime.now())), "the sign-off is two hours old");

		agentTaskService.allowSameAgent(t.getUuid(), "go", seatActor(r), seat(r), WU);

		AgentTaskData after = reload(t);
		assertEquals("tester, same agent as the sign-off of " + signed + ": go",
				after.getStatusHistory().get(after.getStatusHistory().size() - 1).note());
		assertEquals(after.getKey() + ": the agent of the last sign-off (tester, " + signed + ") is allowed to take tester again, by "
				+ r.c().sessionUuid().toString().substring(0, 8) + ": go",
				infosOf(r, t).stream().filter(m -> m.contains("allowed to take")).findFirst().orElseThrow());
	}

	@Test
	public void theAllowanceNamesTheRoleAsTheBoardConfiguresItWhateverCaseTheTaskHoldsAndWhateverItsUuid() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		AgentTaskData edited = reload(t);
		edited.setRole("TESTER");
		edited.setRoleUuid(null);
		agentTaskService.saveData(edited, WU);

		agentTaskService.allowSameAgent(t.getUuid(), "go", seatActor(r), seat(r), WU);

		AgentTaskData after = reload(t);
		assertEquals("tester", after.getSameAgentAllowance().role(), "the configured name, not the task's copy of it");
		assertEquals(agentBoardService.getRoleConfig(r.boardUuid(), "tester").orElseThrow().getUuid(),
				after.getSameAgentAllowance().roleUuid(), "the configured uuid, though the task holds none");
		assertEquals("tester, same agent as the sign-off of " + words(after.lastAgentSignOff().signedOffAt()) + ": go",
				after.getStatusHistory().get(after.getStatusHistory().size() - 1).note());
		assertTrue(infosOf(r, t).stream().anyMatch(m -> m.endsWith(") is allowed to take tester again, by "
				+ r.c().sessionUuid().toString().substring(0, 8) + ": go")), "the INFO names the configured role");
		assertEquals(t.getUuid(), poll(r, r.b(), ZonedDateTime.now()).orElseThrow().task().getUuid(),
				"the allowance stands for the barred agent, so it is offered the task");
		assertEquals("The same agent is already allowed on " + after.getKey() + " for tester (by "
				+ r.c().sessionUuid().toString().substring(0, 8) + ", " + words(after.getSameAgentAllowance().grantedAt()) + ")",
				refused(t, "again", seatActor(r), seat(r)).getMessage(), "the configured name in the refusal as well");
	}

	@Test
	public void anAllowanceThatIsUsedUpDoesNotStopTheNextOne() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t.getUuid(), "first", seatActor(r), seat(r), WU));
		passes(r, t, r.b());
		sendTo(r, t, "tester", "once more");
		assertNotNull(reload(t).getSameAgentAllowance(), "the used-up allowance is still stored");
		assertNull(reload(t).standingAllowance(), "but it does not stand");
		assertTrue(poll(r, r.b(), ZonedDateTime.now()).isEmpty(), "B is barred again");

		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t.getUuid(), "second", seatActor(r), seat(r), WU));

		assertEquals("second", reload(t).getSameAgentAllowance().reason());
		assertEquals(2, allowRows(t));
		assertEquals(t.getUuid(), poll(r, r.b(), ZonedDateTime.now()).orElseThrow().task().getUuid());
	}

	@Test
	public void aCallerWithoutAnAgentIdentityIsStillComparedByAgentAndOwner() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		withoutIdentity(r.b());
		// the barred agent has no identity, and the caller is the barred agent itself: refused on the agent alone
		assertTrue(refused(t, "x", seatActor(r), new Confirmer(r.b().agentUuid(), null)).getMessage()
				.startsWith("The same-agent rule cannot be lifted"), "the same agent row");
		// another agent, with an identity, against a barred agent with none: no match, no failure
		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t.getUuid(), "x", seatActor(r),
				new Confirmer(r.c().agentUuid(), null), WU));
		assertEquals(1, allowRows(t));

		// a caller with none against a barred agent with one: no match, no failure
		SRig r2 = sameRig();
		AgentTaskData t2 = tpf361(r2);
		withoutIdentity(r2.c());
		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t2.getUuid(), "x", seatActor(r2),
				new Confirmer(r2.c().agentUuid(), null), WU));
		assertEquals(1, allowRows(t2));

		// both with none, and they are two agents: no match either
		SRig r3 = sameRig();
		AgentTaskData t3 = tpf361(r3);
		withoutIdentity(r3.b());
		withoutIdentity(r3.c());
		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t3.getUuid(), "x", seatActor(r3),
				new Confirmer(r3.c().agentUuid(), null), WU));
	}

	@Test
	public void aGrantWithNoActorIsWordedAsSomeone() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);

		assertDoesNotThrow(() -> agentTaskService.allowSameAgent(t.getUuid(), "go", null, new Confirmer(null, null), WU));

		assertEquals(reload(t).getKey() + ": the agent of the last sign-off (tester, "
				+ words(reload(t).lastAgentSignOff().signedOffAt()) + ") is allowed to take tester again, by someone: go",
				infosOf(r, t).stream().filter(m -> m.contains("allowed to take")).findFirst().orElseThrow());
		assertEquals("The same agent is already allowed on " + reload(t).getKey() + " for tester (by someone, "
				+ words(reload(t).getSameAgentAllowance().grantedAt()) + ")",
				refused(t, "again", null, new Confirmer(null, null)).getMessage());
	}
}
