/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import graphql.ExecutionResult;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironmentImpl;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentActor;
import io.reliza.model.AgentTaskData;
import io.reliza.model.ApiKey;
import io.reliza.model.Organization;
import io.reliza.model.User;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.AgentSameAgentRuleService.Notice;
import io.reliza.ws.AgentTaskDataFetcher;
import io.reliza.ws.App;
import io.reliza.ws.ProgrammaticAuthenticationFilter;
import io.reliza.ws.ProgrammaticGraphQlConfig;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * The two allowance mutations, the notice query and the read fields through the real resolvers, with the principal the
 * programmatic filter leaves on the request (task TPF-390, built by TPF-391). Rows T-5304, T-5314, T-5315, T-5320.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentRuleProgrammaticTest extends AgentSameAgentRuleTestBase {

	static final String IP = "198.51.100.18";

	@Autowired AgentTaskDataFetcher fetcher;
	@Autowired LicenseStatus licenseStatus;
	@Autowired ApplicationContext applicationContext;
	@Autowired DgsQueryExecutor dgsQueryExecutor;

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

	/** The programmatic request environment, after the filter, for {@code key}. */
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

	/** The request environment of a browser session: no key principal on the request. */
	DgsDataFetchingEnvironment asBrowser() {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setRemoteAddr(IP);
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), new HttpHeaders(), new ServletWebRequest(request)))
				.accept(context);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(Map.of()).build(), applicationContext);
	}

	/** The seat moves to {@code who}: the rig's seat holder closes, and the other's session claims it. */
	void seatTo(SRig r, Who who) throws RelizaException {
		agentSessionService.close(r.c().sessionUuid(), WU);
		agentBoardService.claimCoordinatorSeat(r.boardUuid(), who.sessionUuid(), who.agentUuid(), WU);
	}

	AgentTaskData allowAs(SRig r, AgentTaskData t, Who caller, String reason) throws Exception {
		return fetcher.agentTaskAllowSameAgentProgrammatic(t.getUuid(), caller.sessionUuid(), reason, as(caller.key()));
	}

	void assertNothingWritten(SRig r, AgentTaskData t, int events) {
		assertNull(reload(t).getSameAgentAllowance());
		assertEquals(0, allowRows(t));
		assertEquals(events, eventCount(r));
	}

	static final String SELF_GRANT = "The same-agent rule cannot be lifted by the agent it bars";

	/** T-5314 (a), (b): the seat's agent is the barred agent, or runs under its identity. */
	@Test
	public void theBarredAgentsOwnSeatCannotAllowIt() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		seatTo(r, r.b());
		int events = eventCount(r);
		RelizaException a = assertThrows(RelizaException.class, () -> allowAs(r, t, r.b(), "mine"));
		assertTrue(a.getMessage().startsWith(SELF_GRANT), a.getMessage());
		assertNothingWritten(r, t, events);

		SRig r2 = sameRig();
		AgentTaskData t2 = tpf361(r2);
		Who sameIdentity = sameIdentityAs(r2.org(), r2.b(), "b2");
		seatTo(r2, sameIdentity);
		int events2 = eventCount(r2);
		RelizaException b = assertThrows(RelizaException.class, () -> allowAs(r2, t2, sameIdentity, "same hand"));
		assertTrue(b.getMessage().startsWith(SELF_GRANT), b.getMessage());
		assertNothingWritten(r2, t2, events2);
	}

	/** T-5314 (c): a seat on a personal key whose owner owns a personal key of the barred agent's identity. */
	@Test
	public void theOwnerOfTheBarredAgentsKeyCannotAllowFromTheSeat() throws Exception {
		SRig base = sameRig();
		User owner = person(base.org(), PermissionType.ADMIN);
		Who b = onKey(base.org(), personalKey(base.org(), owner, PermissionType.ADMIN), "b-personal");
		Who seat = onKey(base.org(), personalKey(base.org(), owner, PermissionType.ADMIN), "seat-personal");
		SRig r = new SRig(base.org(), base.board(), base.a(), b, base.c());
		AgentTaskData t = tpf361(r);
		seatTo(r, seat);
		int events = eventCount(r);

		RelizaException e = assertThrows(RelizaException.class, () -> allowAs(r, t, seat, "the owner"));

		assertTrue(e.getMessage().startsWith(SELF_GRANT), e.getMessage());
		assertNothingWritten(r, t, events);
	}

	/** T-5314 (d) to (g): a worker session, the other worker, a foreign key refused; the seat granted. */
	@Test
	public void onlyTheSeatOfTheBoardsOrgAllows() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		int events = eventCount(r);

		AccessDeniedException d = assertThrows(AccessDeniedException.class, () -> allowAs(r, t, r.b(), "x"));
		assertTrue(d.getMessage().contains("Session does not hold the coordinator seat"), d.getMessage());
		AccessDeniedException e = assertThrows(AccessDeniedException.class, () -> allowAs(r, t, r.a(), "x"));
		assertTrue(e.getMessage().contains("Session does not hold the coordinator seat"), e.getMessage());
		Organization other = testInitializer.obtainOrganization();
		Who foreign = who(other, "foreign");
		assertThrows(Exception.class, () -> allowAs(r, t, foreign, "x"));
		assertNothingWritten(r, t, events);

		AgentTaskData granted = allowAs(r, t, r.c(), "the operator asked for more testing");
		assertNotNull(granted.getSameAgentAllowance());
		assertEquals(AgentActor.ofSession(r.c().sessionUuid()), granted.getSameAgentAllowance().grantedBy());
		assertEquals(1, allowRows(t));
	}

	/** T-5315: the person mutation. */
	@Test
	public void aPersonWithBoardWriteAllows() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		int events = eventCount(r);

		User reader = person(r.org(), PermissionType.READ_ONLY);
		ApiKey readerKey = personalKey(r.org(), reader, PermissionType.READ_ONLY);
		Exception readerRefused = assertThrows(Exception.class, () -> fetcher.agentTaskAllowSameAgent(t.getUuid(), "x", as(readerKey)));
		assertEquals("Not authorized: this needs BOARD_WRITE on board " + r.board().getName(), readerRefused.getMessage(),
				"a reader is refused for want of the board's write, not later for another reason");
		Organization other = testInitializer.obtainOrganization();
		User outsider = person(other, PermissionType.ADMIN);
		ApiKey outsiderKey = personalKey(other, outsider, PermissionType.ADMIN);
		assertThrows(Exception.class, () -> fetcher.agentTaskAllowSameAgent(t.getUuid(), "x", as(outsiderKey)));
		assertNothingWritten(r, t, events);

		User writer = person(r.org(), PermissionType.ADMIN);
		ApiKey writerKey = personalKey(r.org(), writer, PermissionType.ADMIN);
		AgentTaskData granted = fetcher.agentTaskAllowSameAgent(t.getUuid(), "the operator", as(writerKey));
		assertEquals(writer.getUuid(), granted.getSameAgentAllowance().grantedBy().uuid(), "given as the person");
		assertEquals(AgentActor.ActorKind.USER, granted.getSameAgentAllowance().grantedBy().kind());
	}

	/** T-5315, the owner row: a personal key whose owner owns a personal key of the barred agent's identity. */
	@Test
	public void theOwnerOfTheBarredAgentsKeyCannotAllowWithAnotherKey() throws Exception {
		SRig base = sameRig();
		User owner = person(base.org(), PermissionType.ADMIN);
		Who b = onKey(base.org(), personalKey(base.org(), owner, PermissionType.ADMIN), "b-owned");
		SRig r = new SRig(base.org(), base.board(), base.a(), b, base.c());
		AgentTaskData t = tpf361(r);
		int events = eventCount(r);
		ApiKey second = personalKey(r.org(), owner, PermissionType.ADMIN);

		RelizaException e = assertThrows(RelizaException.class,
				() -> fetcher.agentTaskAllowSameAgent(t.getUuid(), "x", as(second)));

		assertTrue(e.getMessage().startsWith(SELF_GRANT), e.getMessage());
		assertNothingWritten(r, t, events);
	}

	/** T-5315, the browser row: a person in the browser is the operator and is not compared. */
	@Test
	public void aPersonInTheBrowserAllows() throws Exception {
		SRig base = sameRig();
		String sub = "same-browser-" + UUID.randomUUID();
		String email = "browser-" + UUID.randomUUID().toString().substring(0, 8) + "@sametest.io";
		User owner = userService.createUser("Browser owner", email, true, List.of(base.org().getUuid()), sub,
				OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(owner.getUuid(), base.org().getUuid(), PermissionScope.ORGANIZATION,
				base.org().getUuid(), PermissionType.ADMIN, List.of(), null, WU);
		Who b = onKey(base.org(), personalKey(base.org(), owner, PermissionType.ADMIN), "b-browser");
		SRig r = new SRig(base.org(), base.board(), base.a(), b, base.c());
		AgentTaskData t = tpf361(r);
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("t").header("alg", "none").subject(sub)
				.claim("sub", sub).claim("email", email).claim("name", "Browser owner").build()));
		SecurityContextHolder.setContext(ctx);

		AgentTaskData granted = assertDoesNotThrow(
				() -> fetcher.agentTaskAllowSameAgent(t.getUuid(), "from the page", asBrowser()));

		assertEquals(owner.getUuid(), granted.getSameAgentAllowance().grantedBy().uuid());
	}

	List<Notice> notice(ApiKey key, Who who, UUID board) throws Exception {
		return fetcher.agentTasksBarredProgrammatic(who.sessionUuid(), board, null, as(key));
	}

	/** T-5304: the notice is authorized and scoped as the offer is. */
	@Test
	public void theNoticeIsAuthorizedAsTheOfferIs() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		assertEquals(1, notice(r.b().key(), r.b(), r.boardUuid()).size());
		assertEquals(1, notice(r.b().key(), r.b(), null).stream().filter(n -> n.task().equals(t.getUuid())).count());

		Organization other = testInitializer.obtainOrganization();
		Who foreign = who(other, "foreign");
		assertThrows(Exception.class, () -> notice(foreign.key(), r.b(), r.boardUuid()));
		assertThrows(Exception.class, () -> notice(foreign.key(), foreign, r.boardUuid()));
		assertThrows(AccessDeniedException.class, () -> notice(r.a().key(), r.b(), r.boardUuid()));

		ApiKey readOnly = apiKeyService.createObjectApiKey(r.org().getUuid(), ApiKey.ApiTypeEnum.FREEFORM, r.org().getUuid(),
				UUID.randomUUID().toString(), "no board agent", WU);
		apiKeyService.setPermissionsOnApiKey(readOnly.getUuid(), null, List.of(new PermissionDto(r.org().getUuid(),
				PermissionScope.ORGANIZATION, r.org().getUuid(), PermissionType.READ_ONLY,
				Set.of(PermissionFunction.AGENT, PermissionFunction.BOARD_READ), null)), WU);
		Who weak = onKey(r.org(), apiKeyService.getApiKey(readOnly.getUuid()).orElseThrow(), "weak");
		assertThrows(Exception.class, () -> notice(weak.key(), weak, r.boardUuid()));
	}

	/** T-5304, the board set: a key scoped to one board lists that board's task and is refused the other board. */
	@Test
	public void aKeyScopedToOneBoardListsOnlyThatBoard() throws Exception {
		SRig base = sameRig();
		ApiKey key = apiKeyService.createObjectApiKey(base.org().getUuid(), ApiKey.ApiTypeEnum.FREEFORM,
				base.org().getUuid(), UUID.randomUUID().toString(), "one board", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(
				new PermissionDto(base.org().getUuid(), PermissionScope.ORGANIZATION, base.org().getUuid(),
						PermissionType.READ_ONLY, Set.of(PermissionFunction.AGENT), null),
				new PermissionDto(base.org().getUuid(), PermissionScope.BOARD, base.boardUuid(),
						PermissionType.READ_WRITE, Set.of(PermissionFunction.BOARD_AGENT, PermissionFunction.BOARD_READ), null)),
				WU);
		Who scoped = onKey(base.org(), apiKeyService.getApiKey(key.getUuid()).orElseThrow(), "b-scoped");
		SRig covered = new SRig(base.org(), base.board(), base.a(), scoped, base.c());
		AgentTaskData t = tpf361(covered);
		SRig hidden = sameRig();
		tpf361(hidden);

		List<Notice> all = notice(scoped.key(), scoped, null);
		assertEquals(List.of(t.getUuid()), all.stream().map(Notice::task).toList());
		assertThrows(Exception.class, () -> notice(scoped.key(), scoped, hidden.boardUuid()));
	}

	@SuppressWarnings("unchecked")
	Map<String, Object> read(ApiKey key, String query, UUID task) {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE, AuthHeaderParse.fromVerifiedKey(key, 1, IP));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		ExecutionResult er = dgsQueryExecutor.execute(query, Map.of("t", task.toString()), Map.of(), headers, null,
				new ServletWebRequest(request));
		assertTrue(er.getErrors().isEmpty(), er.getErrors().toString());
		return (Map<String, Object>) ((Map<String, Object>) er.getData()).get("agentTaskProgrammatic");
	}

	static final String READ = "query($t: ID!) { agentTaskProgrammatic(taskUuid: $t) { notTaken { reason role queuedSince"
			+ " barStands lastSignOffRole lastSignOffAt alertedAt message } sameAgentAllowance { role roleUuid agent"
			+ " againstSignedOffAt grantedBy { kind uuid } grantedAt reason } signOffs { sameAgentAllowance { role reason } }"
			+ " statusHistory { trigger } } }";

	/** T-5320: the three fields and the trigger through the schema; the answer holds no agent or session uuid. */
	@SuppressWarnings("unchecked")
	@Test
	public void theReadServesNotTakenAndTheAllowance() throws Exception {
		SRig r = sameRig();
		AgentTaskData t = tpf361(r);
		polled(r, r.b(), ZonedDateTime.now().minusMinutes(2));

		Map<String, Object> task = read(r.c().key(), READ, t.getUuid());
		Map<String, Object> nt = (Map<String, Object>) task.get("notTaken");
		assertNotNull(nt, "the task says why it is not taken: " + task.keySet());
		assertEquals("SAME_AGENT_BARRED", nt.get("reason"));
		assertEquals("tester", nt.get("role"));
		assertEquals(Boolean.TRUE, nt.get("barStands"));
		assertTrue(((String) nt.get("message")).startsWith("Not being taken: the only active tester seat"), nt.toString());
		assertFalse(nt.toString().contains(r.b().agentUuid().toString()));
		assertFalse(nt.toString().contains(r.b().sessionUuid().toString()));
		assertNull(task.get("sameAgentAllowance"));

		allowAs(r, t, r.c(), "go ahead");
		Map<String, Object> standing = (Map<String, Object>) read(r.c().key(), READ, t.getUuid()).get("sameAgentAllowance");
		assertNotNull(standing, "the allowance that stands is served");
		assertEquals("go ahead", standing.get("reason"), "standing while it stands");
		passes(r, t, r.b());
		assertNull(read(r.c().key(), READ, t.getUuid()).get("sameAgentAllowance"), "used up by its sign-off");
		sendTo(r, t, "tester", "later");
		allowAs(r, t, r.c(), "once more");
		Map<String, Object> later = read(r.c().key(), READ, t.getUuid());
		Map<String, Object> al = (Map<String, Object>) later.get("sameAgentAllowance");
		assertNotNull(al, "the standing allowance is served");
		assertEquals("once more", al.get("reason"));
		assertEquals(r.b().agentUuid().toString(), al.get("agent"));
		assertEquals(Map.of("kind", "SESSION", "uuid", r.c().sessionUuid().toString()), al.get("grantedBy"));
		List<Map<String, Object>> signOffs = (List<Map<String, Object>>) later.get("signOffs");
		assertTrue(signOffs.stream().anyMatch(s -> null != s.get("sameAgentAllowance")), signOffs.toString());
		assertTrue(((List<Map<String, Object>>) later.get("statusHistory")).stream()
				.anyMatch(h -> "ALLOW_SAME_AGENT".equals(h.get("trigger"))));
	}

	private static String schema() throws IOException {
		try (InputStream in = AgentSameAgentRuleProgrammaticTest.class.getResourceAsStream("/schema/schema.graphqls")) {
			assertNotNull(in);
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static String declared(String schema, String type, String field) {
		Matcher m = Pattern.compile("(?m)^type " + type + " \\{\\n(.*?)\\n\\}", Pattern.DOTALL).matcher(schema);
		assertTrue(m.find(), type);
		Matcher f = Pattern.compile("(?m)^\\t" + field + ": (\\S+)$").matcher(m.group(1));
		assertTrue(f.find(), type + "." + field);
		return f.group(1);
	}

	/** T-5320, the schema: the three new fields are nullable and the trigger is in the enum. */
	@Test
	public void theNewFieldsAreNullableAndTheTriggerIsInTheEnum() throws IOException {
		String schema = schema();
		assertEquals("AgentTaskNotTaken", declared(schema, "AgentTask", "notTaken"));
		assertEquals("AgentTaskSameAgentAllowance", declared(schema, "AgentTask", "sameAgentAllowance"));
		assertEquals("AgentTaskSameAgentAllowance", declared(schema, "AgentTaskSignOff", "sameAgentAllowance"));
		Matcher m = Pattern.compile("(?s)enum AgentStatusTrigger \\{(.*?)\\n\\}").matcher(schema);
		assertTrue(m.find());
		assertTrue(m.group(1).contains("ALLOW_SAME_AGENT"));
	}
}
