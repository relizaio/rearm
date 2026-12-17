/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironmentImpl;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentBoardData;
import io.reliza.model.AgentTaskData;
import io.reliza.model.ApiKey;
import io.reliza.model.Organization;
import io.reliza.model.User;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.AgentSameAgentRuleService.Notice;
import io.reliza.ws.AgentTaskDataFetcher;
import io.reliza.ws.App;
import io.reliza.ws.ProgrammaticAuthenticationFilter;
import io.reliza.ws.ProgrammaticGraphQlConfig;
import com.netflix.graphql.dgs.DgsQueryExecutor;
import io.reliza.model.AgentTaskRoleConfigData;
import io.reliza.model.ComponentData;
import io.reliza.model.UserPermission;
import jakarta.persistence.EntityManagerFactory;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The resolvers of the same-agent rule, called as the programmatic filter leaves the request (task TPF-390, mutation
 * round of TPF-391): which boards and roles the notice covers, the refusals each layer of a verb gives, and what a
 * blank reason and an unknown task are told. The coder's class of the same rig pins who may call; these pin what they
 * are told when they may not.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentResolverTest extends AgentSameAgentRuleTestBase {

	static final String IP = "198.51.100.19";

	@Autowired AgentTaskDataFetcher fetcher;
	@Autowired LicenseStatus licenseStatus;
	@Autowired ApplicationContext applicationContext;

	private boolean wasSealed;
	private boolean wasLicensed;

	@BeforeEach
	void operational() {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
	}

	@AfterEach
	void restore() {
		SecurityContextHolder.clearContext();
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
	}

	DgsDataFetchingEnvironment as(ApiKey key) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setRemoteAddr(IP);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE, AuthHeaderParse.fromVerifiedKey(key, 1, IP));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(Map.of()).build(), applicationContext);
	}

	/** A second board of the rig's organization, with the roles of the rig and the seat held by the rig's seat session. */
	AgentBoardData secondBoard(SRig r) throws RelizaException {
		var target = componentService.createComponent("node2_" + UUID.randomUUID(), r.org().getUuid(),
				ComponentData.ComponentType.PRODUCT, "semver", "Branch.Micro", null, WU);
		AgentBoardData board = agentBoardService.createBoard(r.org().getUuid(), "same2-" + UUID.randomUUID(), "same agent",
				List.of(), "coordinate", 4, null, target.getUuid(), null, WU);
		role(board, "coder", 10, false, AgentTaskRoleConfigData.RoleKind.AGENTIC);
		role(board, "tester", 20, true, AgentTaskRoleConfigData.RoleKind.AGENTIC);
		role(board, "qa2", 30, true, AgentTaskRoleConfigData.RoleKind.AGENTIC);
		agentBoardService.setDocumentsConfig(board.getUuid(), DOCS, null, WU);
		agentBoardService.claimCoordinatorSeat(board.getUuid(), r.c().sessionUuid(), r.c().agentUuid(), WU);
		return agentBoardService.getBoardData(board.getUuid()).orElseThrow();
	}

	/** B signs off a coder task on the board and the seat sends it to tester: B is barred from it. */
	AgentTaskData barredForB(SRig r, AgentBoardData board) throws RelizaException {
		AgentTaskData t = agentTaskService.register(board, null, "second " + UUID.randomUUID(), null, null, null, null, null,
				null, PERSON, true, WU);
		agentTaskService.authorize(t.getUuid(), board, "coder", 10, null, null, null, null, COORD, WU);
		agentTaskService.assign(t.getUuid(), board, r.b().agentUuid(), r.b().sessionUuid(), WU);
		agentTaskService.signOff(t.getUuid(), r.b().sessionUuid(), AgentTaskData.SignOffOutcome.PASSED, "done", WU);
		return sendTo(r, t, "tester", "to tester");
	}

	@Test
	public void theNoticeListsEveryBoardTheKeyCoversAndOnlyTheRolesTheSessionDeclared() throws Exception {
		SRig r = sameRig();
		AgentBoardData second = secondBoard(r);
		AgentTaskData first = tpf361(r);
		AgentTaskData other = barredForB(r, second);

		List<Notice> all = fetcher.agentTasksBarredProgrammatic(r.b().sessionUuid(), null, null, as(r.b().key()));
		assertEquals(2, all.size(), "one on each board: " + all);
		assertEquals(Set.of(first.getUuid(), other.getUuid()), all.stream().map(Notice::task).collect(Collectors.toSet()));
		assertEquals(List.of(first.getUuid()), fetcher.agentTasksBarredProgrammatic(r.b().sessionUuid(), r.boardUuid(), null,
				as(r.b().key())).stream().map(Notice::task).toList(), "the board it was asked for only");

		assertEquals(0, fetcher.agentTasksBarredProgrammatic(r.b().sessionUuid(), null, List.of("qa2"), as(r.b().key())).size(),
				"a session that declared another role is not offered, and is not told of, a tester task");
		assertEquals(2, fetcher.agentTasksBarredProgrammatic(r.b().sessionUuid(), null, List.of("TESTER"), as(r.b().key())).size(),
				"the role declared by name in any case");
		assertEquals(2, fetcher.agentTasksBarredProgrammatic(r.b().sessionUuid(), null, List.of("coder", "tester"),
				as(r.b().key())).size());
	}

	@Test
	public void theNoticeSaysWhyItRefusesAForeignKeyAndABoardOfAnotherOrg() throws Exception {
		SRig r = sameRig();
		tpf361(r);
		Organization other = testInitializer.obtainOrganization();
		Who foreign = who(other, "foreign");

		AccessDeniedException board = assertThrows(AccessDeniedException.class,
				() -> fetcher.agentTasksBarredProgrammatic(foreign.sessionUuid(), r.boardUuid(), null, as(foreign.key())));
		assertEquals("Board is not in the calling org", board.getMessage());
		RelizaException missing = assertThrows(RelizaException.class,
				() -> fetcher.agentTasksBarredProgrammatic(r.b().sessionUuid(), UUID.randomUUID(), null, as(r.b().key())));
		assertTrue(missing.getMessage().startsWith("Board not found: "), missing.getMessage());
	}

	@Test
	public void theSeatsAllowanceSaysWhyItRefusesATaskOfAnotherOrgAndAnUnknownOne() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		Organization other = testInitializer.obtainOrganization();
		Who foreign = who(other, "foreign");

		AccessDeniedException foreignTask = assertThrows(AccessDeniedException.class,
				() -> fetcher.agentTaskAllowSameAgentProgrammatic(t.getUuid(), foreign.sessionUuid(), "x", as(foreign.key())));
		assertEquals("Task is not in the calling key's org", foreignTask.getMessage());
		UUID nobody = UUID.randomUUID();
		RelizaException unknown = assertThrows(RelizaException.class,
				() -> fetcher.agentTaskAllowSameAgentProgrammatic(nobody, r.c().sessionUuid(), "x", as(r.c().key())));
		assertEquals("Task not found: " + nobody, unknown.getMessage());
		assertEquals(0, allowRows(t));
	}

	@Test
	public void aBlankReasonIsRefusedByTheResolverAsByTheService() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);

		for (String blank : new String[] {"", "   ", null}) {
			RelizaException e = assertThrows(RelizaException.class,
					() -> fetcher.agentTaskAllowSameAgentProgrammatic(t.getUuid(), r.c().sessionUuid(), blank, as(r.c().key())));
			assertEquals("A same-agent allowance needs a reason: say why the agent may work the task again", e.getMessage());
		}
		assertEquals(0, allowRows(t));
	}

	@Test
	public void aPersonsAllowanceSaysWhyItRefusesAnUnknownTaskAndAnUnreadySystem() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		User writer = person(r.org(), PermissionType.ADMIN);
		ApiKey writerKey = personalKey(r.org(), writer, PermissionType.ADMIN);
		UUID nobody = UUID.randomUUID();

		RelizaException unknown = assertThrows(RelizaException.class,
				() -> fetcher.agentTaskAllowSameAgent(nobody, "x", as(writerKey)));
		assertEquals("Task not found: " + nobody, unknown.getMessage());

		licenseStatus.setSystemSealed(true);
		assertThrows(Exception.class, () -> fetcher.agentTaskAllowSameAgent(t.getUuid(), "x", as(writerKey)),
				"a sealed system takes no write");
		licenseStatus.setSystemSealed(false);
		assertEquals(0, allowRows(t));

		ApiKey freeform = r.c().key();
		assertThrows(Exception.class, () -> fetcher.agentTaskAllowSameAgent(t.getUuid(), "x", as(freeform)),
				"a key that is not a person's");
		// a caller that is not a person is told so before the lookup: it learns nothing of the task's existence
		RelizaException notAPerson = assertThrows(RelizaException.class,
				() -> fetcher.agentTaskAllowSameAgent(nobody, "x", as(freeform)));
		assertTrue(notAPerson.getMessage().startsWith("This is a person's action"), notAPerson.getMessage());
		licenseStatus.setSystemSealed(true);
		Exception sealed = assertThrows(Exception.class, () -> fetcher.agentTaskAllowSameAgent(nobody, "x", as(writerKey)));
		licenseStatus.setSystemSealed(false);
		assertTrue(!("Task not found: " + nobody).equals(sealed.getMessage()), "a sealed system answers before the lookup: " + sealed.getMessage());
		assertEquals(0, allowRows(t));
		assertEquals(1, allowRows(fetcher.agentTaskAllowSameAgent(t.getUuid(), "x", as(writerKey))), "and then the person's own");
	}

	@Autowired DgsQueryExecutor dgsQueryExecutor;
	@Autowired EntityManagerFactory emf;

	@SuppressWarnings("unchecked")
	Map<String, Object> read(ApiKey key, String query, UUID task) {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE, AuthHeaderParse.fromVerifiedKey(key, 1, IP));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		graphql.ExecutionResult er = dgsQueryExecutor.execute(query, Map.of("t", task.toString()), Map.of(), headers, null,
				new ServletWebRequest(request));
		assertTrue(er.getErrors().isEmpty(), er.getErrors().toString());
		return (Map<String, Object>) ((Map<String, Object>) er.getData()).get("agentTaskProgrammatic");
	}

	@Test
	public void aKeyScopedToOneBoardIsToldOfThatBoardAloneThoughTheSameAgentIsBarredOnBoth() throws Exception {
		SRig base = sameRig();
		AgentBoardData second = secondBoard(base);
		ApiKey key = apiKeyService.createObjectApiKey(base.org().getUuid(), ApiKey.ApiTypeEnum.FREEFORM, base.org().getUuid(),
				UUID.randomUUID().toString(), "one board", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(
				new UserPermission.PermissionDto(base.org().getUuid(),
						UserPermission.PermissionScope.ORGANIZATION, base.org().getUuid(),
						PermissionType.READ_ONLY, Set.of(UserPermission.PermissionFunction.AGENT), null),
				new UserPermission.PermissionDto(base.org().getUuid(),
						UserPermission.PermissionScope.BOARD, base.boardUuid(), PermissionType.READ_WRITE,
						Set.of(UserPermission.PermissionFunction.BOARD_AGENT,
								UserPermission.PermissionFunction.BOARD_READ), null)), WU);
		Who scoped = onKey(base.org(), apiKeyService.getApiKey(key.getUuid()).orElseThrow(), "scoped");
		SRig r = new SRig(base.org(), base.board(), base.a(), scoped, base.c());
		AgentTaskData onFirst = tpf361(r);
		AgentTaskData onSecond = barredForB(r, second);

		List<Notice> got = fetcher.agentTasksBarredProgrammatic(scoped.sessionUuid(), null, null, as(scoped.key()));

		assertEquals(List.of(onFirst.getUuid()), got.stream().map(Notice::task).toList(), "the board it covers");
		assertEquals(2, agentTaskService.barredTasks(List.of(fresh(r), second), scoped.agentUuid(), scoped.sessionUuid(), null).size(),
				"the agent is barred on both");
		assertTrue(onSecond.getUuid() != null);
	}

	@Test
	public void aTaskThatIsNotQueuedCostsTheReadNoLoaderStatements() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = queuedFor(r, "coder");
		agentTaskService.assign(t.getUuid(), fresh(r), r.a().agentUuid(), r.a().sessionUuid(), WU);
		String with = "query($t: ID!) { agentTaskProgrammatic(taskUuid: $t) { status notTaken { reason } } }";
		String without = "query($t: ID!) { agentTaskProgrammatic(taskUuid: $t) { status } }";
		assertEquals("ASSIGNED", read(r.c().key(), with, t.getUuid()).get("status"));
		assertEquals(null, read(r.c().key(), with, t.getUuid()).get("notTaken"));

		long asked = StatementCounter.fewest(emf, 3, () -> read(r.c().key(), with, t.getUuid()));
		long notAsked = StatementCounter.fewest(emf, 3, () -> read(r.c().key(), without, t.getUuid()));

		assertEquals(notAsked, asked, "asking for notTaken of an assigned task reads nothing more");
	}
}
