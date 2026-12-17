/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.common.CommonVariables.PullRequestState;
import io.reliza.common.VcsType;
import io.reliza.model.dto.SceDto;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentActor;
import io.reliza.model.AgentBoardData;
import io.reliza.model.AgentData;
import io.reliza.model.AgentSessionData;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.SignOffOutcome;
import io.reliza.model.AgentTaskData.TaskStatus;
import io.reliza.model.AgentTaskInput.InputScope;
import io.reliza.model.AgentTaskRoleConfigData.ProducedOutput;
import io.reliza.model.AgentTaskRoleConfigData.RoleNecessity;
import io.reliza.model.Branch;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Organization;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.ReleaseData;
import io.reliza.model.WhoUpdated;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * T-5318 (task TPF-390, built by TPF-391, D12): a changed head is not another hand. The tester passes a head, the PR
 * moves past it, the board sends the task back to the tester, and the tester is barred as before; nothing allows it.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AgentSameAgentRuleDeliveryTest {

	@Autowired TestInitializer testInitializer;
	@Autowired AgentBoardService agentBoardService;
	@Autowired AgentTaskService agentTaskService;
	@Autowired AgentDocumentService agentDocumentService;
	@Autowired PullRequestService pullRequestService;
	@Autowired VcsRepositoryService vcsRepositoryService;
	@Autowired ComponentService componentService;
	@Autowired BranchService branchService;
	@Autowired SourceCodeEntryService sourceCodeEntryService;
	@Autowired AgentService agentService;
	@Autowired AgentSessionService agentSessionService;
	@Autowired AgentSameAgentRuleService ruleService;

	static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	static final String SRC = "github:acme/same-agent";
	static final String DOCS_SOURCE = "github:acme/same-agent-docs";
	static final String DOCS = "https://github.com/acme/same-agent-docs";
	static final AgentActor COORD = AgentActor.ofSession(UUID.randomUUID());
	static final AtomicInteger ISSUE = new AtomicInteger(5300);
	static final AtomicInteger PR_NUMBER = new AtomicInteger(5300);
	static final String HEAD_ONE = "aaaaaaa1111111111111111111111111111111aa";
	static final String HEAD_TWO = "bbbbbbb2222222222222222222222222222222bb";

	record Worker(AgentData agent, AgentSessionData session) {}

	@Test
	public void aChangedHeadLeavesTheBarStanding() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component target = componentService.createComponent("node_" + UUID.randomUUID(), org.getUuid(),
				ComponentType.PRODUCT, "semver", "Branch.Micro", null, WU);
		AgentBoardData board = agentBoardService.createBoard(org.getUuid(), "same-del-" + UUID.randomUUID(),
				"same agent delivery", List.of(SRC, DOCS_SOURCE), "coordinate", 4, null, target.getUuid(), null, WU);
		agentBoardService.upsertRoleConfig(board, new AgentBoardService.RoleConfigSpec("coder", "build", 20, null, false,
				true, null, null, RoleNecessity.REQUIRED, null, List.of(), List.of(), null, null), true, WU);
		agentBoardService.upsertRoleConfig(board, new AgentBoardService.RoleConfigSpec("tester", "test", 30, null, true,
				true, null, null, RoleNecessity.REQUIRED, null, List.of(),
				List.of(new ProducedOutput(RearmSpecificationType.BOARD_TEST_REPORT, InputScope.TASK, true)), null, null),
				true, WU);
		AgentBoardData b = agentBoardService.setDocumentsConfig(board.getUuid(), DOCS, null, WU);
		Component app = componentService.createComponent("app_" + UUID.randomUUID(), org.getUuid(),
				ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
		Branch branch = branchService.getBaseBranchOfComponent(app.getUuid()).orElseThrow();
		UUID vcs = vcsRepositoryService.provisionVcsRepository(org.getUuid(),
				"github.com/acme/same-agent-" + UUID.randomUUID(), VcsType.GIT, WU);
		Worker coder = worker(org);
		Worker tester = worker(org);

		String url = "https://github.com/acme/app/pull/" + PR_NUMBER.incrementAndGet();
		pr(org, vcs, branch, url, HEAD_ONE);
		AgentTaskData t = agentTaskService.register(b, SRC + "#" + ISSUE.incrementAndGet(), "work", null, null, null,
				null, null, null, WU);
		agentTaskService.authorize(t.getUuid(), b, "coder", 10, null, null, null, null, COORD, WU);
		agentTaskService.assign(t.getUuid(), b, coder.agent().getUuid(), coder.session().getUuid(), WU);
		agentTaskService.linkPr(t.getUuid(), url, WU);
		agentTaskService.signOff(t.getUuid(), coder.session().getUuid(), SignOffOutcome.PASSED, "done", WU);
		agentTaskService.assign(t.getUuid(), b, tester.agent().getUuid(), tester.session().getUuid(), WU);
		Map<String, Object> idx = new LinkedHashMap<>();
		idx.put("kind", "BOARD_TEST_REPORT");
		idx.put("verdict", "PASSED");
		idx.put("counts", Map.of("passed", 10, "failed", 0, "skipped", 0));
		idx.put("reviewItems", List.of());
		idx.put("tested", List.of(new LinkedHashMap<>(Map.of("pr", url, "head", HEAD_ONE))));
		ReleaseData round = agentDocumentService.publish(tester.session(), new AgentDocumentService.PublishRequest(
				t.getUuid(), RearmSpecificationType.BOARD_TEST_REPORT, null, null, null, null, null, null, idx, null,
				null, null, null, null), WU);
		AgentTaskData delivering = agentTaskService.signOff(t.getUuid(), tester.session().getUuid(),
				SignOffOutcome.PASSED, "tested", List.of(round.getUuid()), WU);
		assertEquals(TaskStatus.DELIVERING, delivering.getStatus());

		pr(org, vcs, branch, url, HEAD_TWO);

		AgentTaskData back = agentTaskService.getTaskData(t.getUuid()).orElseThrow();
		assertEquals(TaskStatus.QUEUED, back.getStatus());
		assertEquals("tester", back.getRole());
		AgentBoardData now = agentBoardService.getBoardData(b.getUuid()).orElseThrow();
		assertTrue(agentTaskService.next(List.of(now), tester.agent().getUuid(), tester.session().getUuid(), null,
				ZonedDateTime.now()).isEmpty());
		assertThrows(RelizaException.class, () -> agentTaskService.assign(t.getUuid(), now, tester.agent().getUuid(),
				tester.session().getUuid(), WU));
		assertNull(back.getSameAgentAllowance());
		assertEquals(1, agentTaskService.barredTasks(List.of(now), tester.agent().getUuid(), tester.session().getUuid(),
				null).size());
	}

	private Worker worker(Organization org) throws RelizaException {
		AgentData w = agentService.findOrRegisterRootAgent(org.getUuid(), UUID.randomUUID(), "w-" + UUID.randomUUID(),
				null, null, null, WU);
		return new Worker(w, agentSessionService.initialize(org.getUuid(), w.getUuid(), null, "s-" + UUID.randomUUID(),
				"worker", null, null, WU));
	}

	/** Register or update a PR the way CI does, at {@code head}. */
	private void pr(Organization org, UUID vcs, Branch branch, String url, String head) throws RelizaException {
		Map<String, Object> in = new HashMap<>();
		String bare = url.replaceAll("/+$", "");
		in.put("identity", bare.substring(bare.lastIndexOf('/') + 1));
		in.put("state", PullRequestState.OPEN.name());
		in.put("endpoint", url);
		in.put("title", "change");
		in.put("targetBranchName", "main");
		UUID sce = sourceCodeEntryService.createSourceCodeEntry(SceDto.builder().branch(branch.getUuid()).vcs(vcs)
				.commit(head).organizationUuid(org.getUuid()).build(), WU).getUuid();
		assertTrue(pullRequestService.applyFromInput(in, org.getUuid(), sce, vcs, WU).isPresent());
	}
}
