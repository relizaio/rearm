/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsQueryExecutor;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentActor;
import io.reliza.model.AgentBoardData;
import io.reliza.model.AgentData;
import io.reliza.model.AgentIdentityCredential.IdentityType;
import io.reliza.model.AgentSessionData;
import io.reliza.model.AgentSessionUsage;
import io.reliza.model.AgentTaskData;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ModelOntologyData;
import io.reliza.model.Organization;
import io.reliza.model.PricingEntry;
import io.reliza.model.PricingEntry.PricingSelector;
import io.reliza.model.PricingEntry.PricingUnit;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.SessionUsageHosting;
import io.reliza.model.SessionUsageSource;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.AgentSessionUsageRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.AgentBoardService;
import io.reliza.service.AgentBudgetService;
import io.reliza.service.AgentIdentityService;
import io.reliza.service.AgentService;
import io.reliza.service.AgentSessionService;
import io.reliza.service.AgentTaskGroupService;
import io.reliza.service.AgentTaskGroupService.GroupInput;
import io.reliza.service.AgentTaskService;
import io.reliza.service.ApiKeyService;
import io.reliza.service.ComponentService;
import io.reliza.service.LicenseStatus;
import io.reliza.service.ModelOntologyService;
import io.reliza.service.SharedReleaseService;
import io.reliza.ws.oss.TestInitializer;

/**
 * The boards the board-snapshot read tests share (TPF-279): helpers only, no tests. Release rows and usage rows
 * are written straight to their repositories where a service cannot produce them in the shape or the number a
 * test needs (a release whose document is missing or JSON null, a hand-set {@code supersededBy}, a 300-task
 * board, a row dated in the past); the release record is the minimum the snapshot and the oracle read. The
 * oracles are today's algorithms, which the change leaves in the code base: the per-release loop over
 * {@code SharedReleaseService.getReleaseData} for the documents, and {@code AgentBudgetService.boardSpend} and
 * {@code spentOnTask} for the spend.
 */
abstract class BoardSnapshotTestBase {

	static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	static final AgentActor COORD = AgentActor.ofSession(UUID.randomUUID());
	static final AtomicLong SEQ = new AtomicLong(1);

	@Autowired DgsQueryExecutor dgsQueryExecutor;
	@Autowired TestInitializer testInitializer;
	@Autowired AgentBoardService agentBoardService;
	@Autowired AgentTaskService agentTaskService;
	@Autowired AgentTaskGroupService agentTaskGroupService;
	@Autowired ComponentService componentService;
	@Autowired ApiKeyService apiKeyService;
	@Autowired AgentIdentityService agentIdentityService;
	@Autowired AgentService agentService;
	@Autowired AgentSessionService agentSessionService;
	@Autowired AgentBudgetService budgetService;
	@Autowired ModelOntologyService modelOntologyService;
	@Autowired SharedReleaseService sharedReleaseService;
	@Autowired ReleaseRepository releaseRepository;
	@Autowired AgentSessionUsageRepository usageRepository;
	@Autowired LicenseStatus licenseStatus;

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

	/** An organisation, a board on it with a coder role, and one agent with a session that may hold its tasks. */
	record Rig(Organization org, AgentBoardData board, AgentData agent, AgentSessionData session) {}

	Rig rig() throws RelizaException {
		return rig(testInitializer.obtainOrganization());
	}

	/** A board on this organisation; boards of one organisation share the caller's authentication cost. */
	Rig rig(Organization org) throws RelizaException {
		Component target = componentService.createComponent("snap_" + UUID.randomUUID(), org.getUuid(),
				ComponentType.PRODUCT, "semver", "Branch.Micro", null, WU);
		AgentBoardData board = agentBoardService.createBoard(org.getUuid(), "snap-" + UUID.randomUUID(), "snapshot",
				List.of(), "coordinate", 50, null, target.getUuid(), null, WU);
		agentBoardService.upsertRoleConfig(board, AgentBoardService.RoleConfigSpec.ofBasics("coder", "build it", 10,
				null, false, true, null), true, WU);
		AgentData agent = agentService.findOrRegisterRootAgent(org.getUuid(), UUID.randomUUID(),
				"snap-" + UUID.randomUUID(), null, null, null, WU);
		AgentSessionData session = agentSessionService.initialize(org.getUuid(), agent.getUuid(), null,
				"snap-" + UUID.randomUUID(), "snapshot", null, null, WU);
		return new Rig(org, board(board.getUuid()), agent, session);
	}

	AgentBoardData board(UUID uuid) {
		return agentBoardService.getBoardData(uuid).orElseThrow();
	}

	AgentBoardData board(Rig r) {
		return board(r.board().getUuid());
	}

	AgentTaskData reload(AgentTaskData t) {
		return agentTaskService.getTaskData(t.getUuid()).orElseThrow();
	}

	/** A task registered on the board (PENDING_INTAKE), in a group when one is named. */
	AgentTaskData task(Rig r, String group) throws RelizaException {
		return agentTaskService.register(board(r), null, "snap " + UUID.randomUUID(), null, null, null, null, null,
				null, null, COORD, false, group, null, WU);
	}

	AgentTaskData queued(Rig r) throws RelizaException {
		AgentTaskData t = task(r, null);
		return agentTaskService.authorize(t.getUuid(), board(r), "coder", 10, null, null, null, null, COORD, WU);
	}

	/** A task authorized for the coder and held by the rig's session. */
	AgentTaskData held(Rig r) throws RelizaException {
		AgentTaskData t = queued(r);
		agentTaskService.assign(t.getUuid(), board(r), r.agent().getUuid(), r.session().getUuid(), WU);
		return reload(t);
	}

	void group(Rig r, String key, String... dependsOn) throws RelizaException {
		agentTaskGroupService.setGroup(r.board().getUuid(), new GroupInput(null, key, "Group " + key, null, null,
				List.of(dependsOn), null, false, null), WU);
	}

	/** The task's releases list replaced by {@code releases}, saved through the task funnel. */
	AgentTaskData link(AgentTaskData t, List<UUID> releases) {
		AgentTaskData td = reload(t);
		td.setReleases(new ArrayList<>(releases));
		return agentTaskService.saveData(td, WU);
	}

	// ---------- releases ----------

	/** A release record with a document of this type, superseded by {@code supersededBy} when it is not null. */
	static Release documentRelease(Rig r, RearmSpecificationType spec, UUID supersededBy) {
		Map<String, Object> doc = new LinkedHashMap<>();
		doc.put("specification", null == spec ? null : spec.name());
		doc.put("path", "snap/" + UUID.randomUUID() + ".md");
		doc.put("round", 1);
		if (null != supersededBy) doc.put("supersededBy", supersededBy.toString());
		Map<String, Object> rec = baseRecord(r);
		rec.put("document", doc);
		return release(rec);
	}

	/** A release with no {@code document} key at all. */
	static Release plainRelease(Rig r) {
		return release(baseRecord(r));
	}

	/** A release whose {@code document} is stored as JSON null. */
	static Release nullDocumentRelease(Rig r) {
		Map<String, Object> rec = baseRecord(r);
		rec.put("document", null);
		return release(rec);
	}

	private static Map<String, Object> baseRecord(Rig r) {
		Map<String, Object> rec = new LinkedHashMap<>();
		rec.put("org", r.org().getUuid().toString());
		// releases_component_version is unique: a component of its own per row.
		rec.put("component", UUID.randomUUID().toString());
		rec.put("version", "1");
		return rec;
	}

	private static Release release(Map<String, Object> rec) {
		Release rel = new Release();
		rel.setRecordData(rec);
		return rel;
	}

	UUID save(Release rel) {
		return releaseRepository.save(rel).getUuid();
	}

	UUID document(Rig r, RearmSpecificationType spec) {
		return save(documentRelease(r, spec, null));
	}

	UUID superseded(Rig r, RearmSpecificationType spec) {
		return save(documentRelease(r, spec, UUID.randomUUID()));
	}

	/** Today's loop of {@code latestDocumentReleases}, one full release read per entry: the documents oracle. */
	List<UUID> documentsOracle(AgentTaskData td) {
		Map<RearmSpecificationType, UUID> newest = new LinkedHashMap<>();
		for (UUID r : td.getReleases()) {
			sharedReleaseService.getReleaseData(r).ifPresent(rd -> {
				ReleaseData.DocumentRef d = rd.getDocument();
				if (null != d && !d.superseded()) newest.put(d.specification(), rd.getUuid());
			});
		}
		return List.copyOf(newest.values());
	}

	// ---------- models and usage ----------

	/** A model of this test's own, priced by the entries given (none: a model without a price). */
	ModelOntologyData model(Rig r, PricingEntry... entries) throws RelizaException {
		ModelOntologyData m = modelOntologyService.resolve(r.org().getUuid(), "snap-model-" + UUID.randomUUID(),
				null, WU).model();
		for (PricingEntry e : entries) modelOntologyService.addModelPricing(m.getUuid(), e, WU);
		return modelOntologyService.getModelOntologyData(m.getUuid()).orElseThrow();
	}

	/** A price entry per million tokens, open-ended from {@code from}. */
	static PricingEntry price(ZonedDateTime from, ZonedDateTime to, Long input, Long output, Long cacheRead,
			Long reasoning, PricingSelector appliesTo) {
		return new PricingEntry(null, from, to, "USD", PricingUnit.PER_MILLION_TOKENS, input, output, cacheRead, 0L,
				reasoning, appliesTo, null, null, null, null);
	}

	static PricingEntry price(Long input, Long output, Long cacheRead, Long reasoning, PricingSelector appliesTo) {
		return price(ZonedDateTime.now().minusDays(1), null, input, output, cacheRead, reasoning, appliesTo);
	}

	/** A usage row as {@code AgentSessionUsageService.insertLine} writes one, raw payload included. */
	AgentSessionUsage usageRow(Rig r, UUID task, UUID model) {
		AgentSessionUsage row = new AgentSessionUsage();
		row.setOrg(r.org().getUuid());
		row.setSession(r.session().getUuid());
		row.setAgent(r.session().getAgent());
		row.setTask(task);
		row.setBoard(r.board().getUuid());
		row.setModel(model);
		row.setSource(SessionUsageSource.TRANSCRIPT);
		row.setHosting(SessionUsageHosting.DIRECT);
		row.setClientSeq(SEQ.incrementAndGet());
		row.setRequests(1);
		row.setTurns(1);
		Map<String, Object> rd = new LinkedHashMap<>();
		rd.put("modelDeclared", "snap");
		rd.put("reasoningLevel", null);
		rd.put("reasoningTokens", null);
		rd.put("attribution", "EXPLICIT");
		rd.put("raw", Map.of("payload", "x".repeat(64)));
		row.setRecordData(rd);
		return row;
	}

	/** {@code boardSpend} and {@code spentOnTask}, the two unchanged paths: both must give {@code expected}. */
	void assertOracles(AgentBoardData board, AgentTaskData td, long expected, String what) {
		AgentTaskData fresh = reload(td);
		assertEquals(expected, budgetService.boardSpend(board).spentOn(fresh),
				what + ": boardSpend");
		assertEquals(expected, budgetService.spentOnTask(fresh),
				what + ": spentOnTask");
	}

	// ---------- the programmatic endpoint ----------

	record Caller(ApiKey key, AgentData agent, AgentSessionData session) {}

	/** A key on the organisation with these functions, its agent identity, and a session opened through it. */
	Caller caller(Organization org, PermissionFunction... fns) throws RelizaException {
		ApiKey key = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.FREEFORM, org.getUuid(),
				UUID.randomUUID().toString(), "snapshot", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org.getUuid(),
				PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.READ_WRITE, Set.of(fns), null)), WU);
		UUID identity = agentIdentityService.findOrRegisterByCredential(org.getUuid(), IdentityType.REARM_API_KEY,
				key.getUuid().toString(), WU).getUuid();
		AgentData agent = agentService.findOrRegisterRootAgent(org.getUuid(), identity, "snapk-" + UUID.randomUUID(),
				null, null, null, WU);
		AgentSessionData s = agentSessionService.initialize(org.getUuid(), agent.getUuid(), key.getUuid(),
				"snapk-" + UUID.randomUUID(), "snapshot", null, null, WU);
		return new Caller(key, agent, s);
	}

	ExecutionResult asKey(ApiKey key, String query, Map<String, Object> vars) {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE,
				AuthHeaderParse.fromVerifiedKey(key, 1, "198.51.100.12"));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		return dgsQueryExecutor.execute(query, vars, Map.of(), headers, null, new ServletWebRequest(request));
	}

	@SuppressWarnings("unchecked")
	static <T> T data(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return (T) ((Map<String, Object>) r.getData()).get(field);
	}
}
