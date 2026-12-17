/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentActor;
import io.reliza.model.AgentBoardData;
import io.reliza.model.AgentData;
import io.reliza.model.AgentIdentityCredential.IdentityType;
import io.reliza.model.AgentSessionData;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.HoldLevel;
import io.reliza.model.AgentTaskData.SignOffOutcome;
import io.reliza.model.AgentTaskRoleConfigData.RoleKind;
import io.reliza.model.AgentTaskRoleConfigData.RoleNecessity;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Organization;
import io.reliza.model.User;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.common.CommonVariables.OauthType;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The rig of the same-agent rule tests (task TPF-390, built by TPF-391): roles {@code coder} (no rule), {@code tester}
 * and {@code qa2} (both {@code requireDistinctAgent}) and a HUMAN stage, three agents A, B and C, each on a key of its
 * own with a session, and C's session holding the coordinator seat. Helpers only, no tests.
 */
abstract class AgentSameAgentRuleTestBase extends AgentBoardStalenessTestBase {

	@Autowired ApiKeyService apiKeyService;
	@Autowired AgentIdentityService agentIdentityService;
	@Autowired UserService userService;

	/** An agent with its key, identity and one session. */
	record Who(AgentData agent, AgentSessionData session, ApiKey key, UUID identity) {
		UUID agentUuid() {
			return agent.getUuid();
		}

		UUID sessionUuid() {
			return session.getUuid();
		}
	}

	/** The rig: C holds the coordinator seat; A and B work. */
	record SRig(Organization org, AgentBoardData board, Who a, Who b, Who c) {
		UUID boardUuid() {
			return board.getUuid();
		}
	}

	SRig sameRig() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component target = componentService.createComponent("node_" + UUID.randomUUID(), org.getUuid(),
				ComponentType.PRODUCT, "semver", "Branch.Micro", null, WU);
		AgentBoardData board = agentBoardService.createBoard(org.getUuid(), "same-" + UUID.randomUUID(),
				"same agent", List.of(), "coordinate", 4, null, target.getUuid(), null, WU);
		role(board, "coder", 10, false, RoleKind.AGENTIC);
		role(board, "tester", 20, true, RoleKind.AGENTIC);
		role(board, "qa2", 30, true, RoleKind.AGENTIC);
		role(board, "signoff", 40, false, RoleKind.HUMAN);
		board = agentBoardService.setDocumentsConfig(board.getUuid(), DOCS, null, WU);
		Who a = who(org, "a");
		Who b = who(org, "b");
		Who c = who(org, "c");
		agentBoardService.claimCoordinatorSeat(board.getUuid(), c.sessionUuid(), c.agentUuid(), WU);
		return new SRig(org, agentBoardService.getBoardData(board.getUuid()).orElseThrow(), a, b, c);
	}

	void role(AgentBoardData board, String name, int order, boolean distinct, RoleKind kind) throws RelizaException {
		agentBoardService.upsertRoleConfig(board, new AgentBoardService.RoleConfigSpec(name, name + " prompt", order,
				null, distinct, true, null, kind, RoleNecessity.OPTIONAL, null, List.of(), List.of(), null, null), true, WU);
	}

	/** An agent on a key of its own, with an OPEN session on that key. */
	Who who(Organization org, String name) throws RelizaException {
		ApiKey key = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.FREEFORM, org.getUuid(),
				UUID.randomUUID().toString(), "same agent " + name, WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org.getUuid(),
				PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.READ_WRITE, Set.of(PermissionFunction.AGENT,
				PermissionFunction.BOARD_AGENT, PermissionFunction.BOARD_READ, PermissionFunction.BOARD_WRITE), null)), WU);
		UUID identity = agentIdentityService.findOrRegisterByCredential(org.getUuid(), IdentityType.REARM_API_KEY,
				key.getUuid().toString(), WU).getUuid();
		AgentData agent = agentService.findOrRegisterRootAgent(org.getUuid(), identity, name + "-" + UUID.randomUUID(),
				null, null, null, WU);
		AgentSessionData session = agentSessionService.initialize(org.getUuid(), agent.getUuid(), key.getUuid(),
				name + "-s-" + UUID.randomUUID(), "session", null, null, WU);
		return new Who(agent, session, apiKeyService.getApiKey(key.getUuid()).orElseThrow(), identity);
	}

	/** Another agent row of the same identity, with a session on the same key. */
	Who sameIdentityAs(Organization org, Who w, String name) throws RelizaException {
		AgentData agent = agentService.findOrRegisterRootAgent(org.getUuid(), w.identity(), name + "-" + UUID.randomUUID(),
				null, null, null, WU);
		AgentSessionData session = agentSessionService.initialize(org.getUuid(), agent.getUuid(), w.key().getUuid(),
				name + "-s-" + UUID.randomUUID(), "session", null, null, WU);
		return new Who(agent, session, w.key(), w.identity());
	}

	/** A member of {@code org} who signs in, and a personal key of theirs. */
	User person(Organization org, PermissionType level) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Same " + tag, "same-" + tag + "@sametest.io", true, List.of(org.getUuid()),
				"same-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(), level,
				List.of(), null, WU);
		return u;
	}

	ApiKey personalKey(Organization org, User owner, PermissionType level) throws RelizaException {
		ApiKey ak = apiKeyService.createObjectApiKey(owner.getUuid(), ApiTypeEnum.USER, org.getUuid(),
				UUID.randomUUID().toString(), "same agent test", WU);
		apiKeyService.setPermissionsOnApiKey(ak.getUuid(), level, List.of(), WU);
		return apiKeyService.getApiKey(ak.getUuid()).orElseThrow();
	}

	/** An agent whose identity runs on {@code key}, with a session on that key. */
	Who onKey(Organization org, ApiKey key, String name) throws RelizaException {
		UUID identity = agentIdentityService.findOrRegisterByCredential(org.getUuid(), IdentityType.REARM_API_KEY,
				key.getUuid().toString(), WU).getUuid();
		AgentData agent = agentService.findOrRegisterRootAgent(org.getUuid(), identity, name + "-" + UUID.randomUUID(),
				null, null, null, WU);
		AgentSessionData session = agentSessionService.initialize(org.getUuid(), agent.getUuid(), key.getUuid(),
				name + "-s-" + UUID.randomUUID(), "session", null, null, WU);
		return new Who(agent, session, key, identity);
	}

	AgentBoardData fresh(SRig r) {
		return agentBoardService.getBoardData(r.boardUuid()).orElseThrow();
	}

	AgentActor seatActor(SRig r) {
		return AgentActor.ofSession(r.c().sessionUuid());
	}

	/** A task registered and queued for {@code role}. */
	AgentTaskData queuedFor(SRig r, String role) throws RelizaException {
		AgentTaskData t = agentTaskService.register(fresh(r), null, "same " + UUID.randomUUID(), null, null, null, null,
				null, null, PERSON, true, WU);
		return agentTaskService.authorize(t.getUuid(), fresh(r), role, 10, null, null, null, null, COORD, WU);
	}

	/** {@code who} takes the queued task and passes it. */
	AgentTaskData passes(SRig r, AgentTaskData t, Who who) throws RelizaException {
		agentTaskService.assign(t.getUuid(), fresh(r), who.agentUuid(), who.sessionUuid(), WU);
		return agentTaskService.signOff(t.getUuid(), who.sessionUuid(), SignOffOutcome.PASSED, "done", WU);
	}

	/**
	 * Back to {@code role} by the coordinator seat, with a reason, from wherever the board left the task: a completed
	 * task is reopened, one that waits on the coordinator is authorized, one the board already queued for another role
	 * is held and lifted to this one, and one already queued for this role stays.
	 */
	AgentTaskData sendTo(SRig r, AgentTaskData t, String role, String reason) throws RelizaException {
		AgentTaskData now = reload(t);
		switch (now.getStatus()) {
		case COMPLETED, DELIVERING:
			return agentTaskService.reopen(t.getUuid(), role, reason, seatActor(r), WU);
		case QUEUED:
			if (role.equals(now.getRole())) return now;
			agentTaskService.hold(t.getUuid(), HoldLevel.COORDINATOR, "re-route", seatActor(r), WU);
			return agentTaskService.liftHold(t.getUuid(), HoldLevel.COORDINATOR, seatActor(r), reason, role, WU);
		default:
			return agentTaskService.authorize(t.getUuid(), fresh(r), role, 10, null, null, null, null, reason, seatActor(r), WU);
		}
	}

	/**
	 * The same, as the TPF-361 case went: even a task the board already queued for this role is sent there again with a
	 * hold and a lift, which writes a new row into QUEUED.
	 */
	AgentTaskData sendAgain(SRig r, AgentTaskData t, String role, String reason) throws RelizaException {
		agentTaskService.hold(t.getUuid(), HoldLevel.COORDINATOR, "re-route", seatActor(r), WU);
		return agentTaskService.liftHold(t.getUuid(), HoldLevel.COORDINATOR, seatActor(r), reason, role, WU);
	}

	/** The TPF-361 state: A passes coder, B passes tester, the seat sends the task back to tester. */
	AgentTaskData tpf361(SRig r) throws RelizaException {
		AgentTaskData t = queuedFor(r, "coder");
		passes(r, t, r.a());
		sendTo(r, t, "tester", "to tester");
		passes(r, t, r.b());
		return sendTo(r, t, "tester", "more testing please");
	}

	/** Only the poll of this agent's session, at {@code at}, declaring {@code roles}. */
	void polled(SRig r, Who who, ZonedDateTime at, String... roles) {
		agentSessionService.recordBoardPolls(who.sessionUuid(), List.of(r.boardUuid()), List.of(roles), null, at);
	}

	@Autowired JdbcTemplate jdbc;

	/**
	 * Move the task's same-agent alert stamp into the past: the tests drive the poll clock ahead of the real one, so an
	 * alert posted at a clock ahead would otherwise look younger than the next queued period it is judged against.
	 */
	void backdateAlert(AgentTaskData t, int minutesAgo) {
		jdbc.update("UPDATE rearm.agent_tasks SET record_data = jsonb_set(record_data, '{sameAgentAlertedAt}', "
				+ "to_jsonb(cast(? as numeric))) WHERE uuid = ?",
				AgentSessionService.epochSecondsOf(ZonedDateTime.now().minusMinutes(minutesAgo)), t.getUuid());
	}

	List<String> alertsOf(SRig r, AgentTaskData t) {
		return agentBoardService.recentEvents(r.boardUuid()).stream()
				.filter(e -> e.kind() == AgentBoardData.BoardEventKind.ALERT)
				.map(AgentBoardData.BoardEvent::message).filter(m -> m.contains(t.keyOrUuid())).toList();
	}

	List<String> infosOf(SRig r, AgentTaskData t) {
		return agentBoardService.recentEvents(r.boardUuid()).stream()
				.filter(e -> e.kind() == AgentBoardData.BoardEventKind.INFO)
				.map(AgentBoardData.BoardEvent::message).filter(m -> m.contains(t.keyOrUuid())).toList();
	}

	int eventCount(SRig r) {
		return agentBoardService.recentEvents(r.boardUuid()).size();
	}

	long allowRows(AgentTaskData t) {
		return reload(t).getStatusHistory().stream()
				.filter(h -> AgentTaskData.StatusTrigger.ALLOW_SAME_AGENT == h.trigger()).count();
	}

	/** The poll of {@code who} on the rig's board at the clock {@code at}. */
	Optional<AgentTaskService.WorkerAssignment> poll(SRig r, Who who, ZonedDateTime at) {
		return agentTaskService.next(List.of(fresh(r)), who.agentUuid(), who.sessionUuid(), null, at);
	}

	void assertOffers(SRig r, Who who, AgentTaskData t) {
		assertEquals(t.getUuid(), poll(r, who, ZonedDateTime.now()).orElseThrow().task().getUuid());
	}
}
