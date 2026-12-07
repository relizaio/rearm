/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import graphql.ExecutionResult;
import io.reliza.model.AgentBoardData;
import io.reliza.model.AgentSessionUsage;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.TaskStatus;
import io.reliza.model.ModelOntologyData;
import io.reliza.model.Organization;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.Release;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.service.AgentBudgetService;
import io.reliza.service.AgentTaskService.BoardSnapshot;
import io.reliza.service.StatementCounter;
import jakarta.persistence.EntityManagerFactory;

/**
 * What one board snapshot costs (TPF-279, T-1429 and T-1430): a fixed number of statements whatever the board's
 * tasks, releases and usage rows, through the operation the CLI sends and at the service. The count is printed
 * for the implementation notes.
 */
@SpringBootTest(classes = {App.class})
public class BoardSnapshotStatementCountIntegrationTest extends BoardSnapshotTestBase {

	/**
	 * The operation rearm-client-go sends (operations/boards.graphql 841-853 at ce2f163, with the ActorFields
	 * fragment of its line 9), copied as it is: every CLI 26.11.x reads this shape.
	 */
	static final String CLI_SNAPSHOT = """
			query AgentBoardSnapshotProgrammatic($boardUuid: ID!) { agentBoardSnapshotProgrammatic(boardUuid: $boardUuid) {
				board { uuid name status }
				tasks {
					task { key number uuid externalRef title description status role roleUuid workLevel effectiveWorkLevel orderIndex hold { level kind } group { key } tags { key } waitingOnGroups }
					holder { ...ActorFields }
					heldSince
					dependsOn { task externalRef title status }
					latestDocuments { uuid version lifecycle document { specification path round } }
					waitingOn { askingRole askingSession askingAgent questionsRelease answeringRole askedAt }
					spentMicros
					budgetMicros
				}
			} }
			fragment ActorFields on AgentActor { kind uuid name }
			""";

	private static final Set<String> ENTRY_KEYS = Set.of("task", "holder", "heldSince", "dependsOn",
			"latestDocuments", "waitingOn", "spentMicros", "budgetMicros");
	private static final Set<String> TASK_KEYS = Set.of("key", "number", "uuid", "externalRef", "title",
			"description", "status", "role", "roleUuid", "workLevel", "effectiveWorkLevel", "orderIndex", "hold",
			"group", "tags", "waitingOnGroups");

	private static final RearmSpecificationType X = RearmSpecificationType.ARCHITECTURE;
	private static final RearmSpecificationType Y = RearmSpecificationType.THREAT_MODEL;

	@Autowired private EntityManagerFactory emf;

	private record Models(ModelOntologyData a, ModelOntologyData b) {}

	private Models models(Rig r) throws Exception {
		return new Models(model(r, price(1_000_000L, 2_000_000L, 300_000L, null, null)),
				model(r, price(2_000_000L, 1_000_000L, 0L, null, null)));
	}

	private void usage(Rig r, UUID task, ModelOntologyData m, List<AgentSessionUsage> into) {
		AgentSessionUsage u = usageRow(r, task, m.getUuid());
		u.setInputTokens(1000 + into.size());
		u.setCacheReadTokens(3);
		into.add(u);
	}

	/** Status, group and releases of a task set in one save, as the board's writers would have left them. */
	private void settle(AgentTaskData t, TaskStatus status, List<UUID> releases) {
		AgentTaskData td = reload(t);
		if (null != status) td.setStatus(status);
		td.setReleases(new ArrayList<>(releases));
		agentTaskService.saveData(td, WU);
	}

	private AgentTaskData assigned(Rig r, String group) throws Exception {
		AgentTaskData t = task(r, group);
		agentTaskService.authorize(t.getUuid(), board(r), "coder", 10, null, null, null, null, COORD, WU);
		agentTaskService.assign(t.getUuid(), board(r), r.agent().getUuid(), r.session().getUuid(), WU);
		return reload(t);
	}

	private AgentTaskData queuedIn(Rig r, String group) throws Exception {
		AgentTaskData t = task(r, group);
		return agentTaskService.authorize(t.getUuid(), board(r), "coder", 10, null, null, null, null, COORD, WU);
	}

	/**
	 * The big board: 300 tasks, most COMPLETED, five QUEUED (one of them in the first group), one
	 * PENDING_INTAKE and two ASSIGNED; five releases each (two types, one superseded round) and a release
	 * without a document on ten of them (1510 linked); three usage rows each over two priced models and 20
	 * coordinator rows; two groups of ten tasks, the second waiting on the first.
	 */
	private Rig bigBoard(Organization org, Models m) throws Exception {
		Rig r = rig(org);
		group(r, "first");
		group(r, "second", "first");
		List<Release> releases = new ArrayList<>();
		List<AgentSessionUsage> rows = new ArrayList<>();
		for (int i = 0; i < 300; i++) {
			String grp = i < 10 ? "first" : i < 20 ? "second" : null;
			AgentTaskData t;
			TaskStatus status;
			if (0 == i || (i >= 22 && i < 26)) {
				t = queuedIn(r, grp);
				status = null;
			} else if (20 == i || 21 == i) {
				t = assigned(r, grp);
				status = null;
			} else if (26 == i) {
				t = task(r, grp);
				status = null;
			} else {
				t = task(r, grp);
				status = TaskStatus.COMPLETED;
			}
			List<Release> mine = new ArrayList<>(List.of(documentRelease(r, X, null), documentRelease(r, Y, null),
					documentRelease(r, X, UUID.randomUUID()), documentRelease(r, X, null), documentRelease(r, Y, null)));
			if (i % 30 == 5) mine.add(plainRelease(r));
			releases.addAll(mine);
			settle(t, status, mine.stream().map(Release::getUuid).toList());
			usage(r, t.getUuid(), m.a(), rows);
			usage(r, t.getUuid(), m.b(), rows);
			usage(r, t.getUuid(), m.a(), rows);
		}
		for (int i = 0; i < 20; i++) usage(r, null, m.a(), rows);
		releaseRepository.saveAll(releases);
		usageRepository.saveAll(rows);
		assertEquals(1510, releases.size());
		return r;
	}

	/** The small board: three tasks, one release and one usage row each, the same groups, two ASSIGNED. */
	private Rig smallBoard(Organization org, Models m) throws Exception {
		Rig r = rig(org);
		group(r, "first");
		group(r, "second", "first");
		List<Release> releases = new ArrayList<>();
		List<AgentSessionUsage> rows = new ArrayList<>();
		AgentTaskData[] tasks = {assigned(r, "first"), task(r, "second"), assigned(r, null)};
		for (int i = 0; i < tasks.length; i++) {
			Release rel = documentRelease(r, X, null);
			releases.add(rel);
			settle(tasks[i], null, List.of(rel.getUuid()));
			usage(r, tasks[i].getUuid(), 1 == i ? m.b() : m.a(), rows);
		}
		releaseRepository.saveAll(releases);
		usageRepository.saveAll(rows);
		return r;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> entries(ExecutionResult res) {
		Map<String, Object> snap = data(res, "agentBoardSnapshotProgrammatic");
		return (List<Map<String, Object>>) snap.get("tasks");
	}

	/** T-1429: the CLI's operation, the same shape and figures, and the same count for a big and a small board. */
	@SuppressWarnings("unchecked")
	@Test
	public void theCliOperationCostsTheSameStatementsWhateverTheBoardSize() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Rig seed = rig(org);
		Models m = models(seed);
		long built = System.nanoTime();
		Rig big = bigBoard(org, m);
		Rig small = smallBoard(org, m);
		System.out.println("TPF-279 T-1429 fixture built in " + (System.nanoTime() - built) / 1_000_000 + " ms");
		Caller key = caller(org, PermissionFunction.AGENT, PermissionFunction.BOARD_READ);
		Map<String, Object> bigVars = Map.of("boardUuid", big.board().getUuid().toString());
		Map<String, Object> smallVars = Map.of("boardUuid", small.board().getUuid().toString());

		// (1) no errors, every entry with exactly the selected keys, figures as today's paths give them
		List<Map<String, Object>> served = entries(asKey(key.key(), CLI_SNAPSHOT, bigVars));
		assertEquals(300, served.size());
		AgentBudgetService.BoardSpend spend = budgetService.boardSpend(board(big));
		Map<String, AgentTaskData> byUuid = new LinkedHashMap<>();
		agentTaskService.listByBoard(big.board().getUuid(), null).forEach(t -> byUuid.put(t.getUuid().toString(), t));
		String secondGroupTask = null;
		for (Map<String, Object> e : served) {
			assertEquals(ENTRY_KEYS, e.keySet());
			Map<String, Object> task = (Map<String, Object>) e.get("task");
			assertEquals(TASK_KEYS, task.keySet());
			AgentTaskData td = byUuid.get((String) task.get("uuid"));
			assertEquals(documentsOracle(td).size(), ((List<Object>) e.get("latestDocuments")).size(),
					"documents of " + td.getUuid());
			assertEquals(spend.spentOn(td), ((Number) e.get("spentMicros")).longValue(), "spend of " + td.getUuid());
			Map<String, Object> grp = (Map<String, Object>) task.get("group");
			if (null != grp && "second".equals(grp.get("key"))) {
				secondGroupTask = td.getUuid().toString();
				assertEquals(List.of("first"), task.get("waitingOnGroups"), "the second group waits on the first");
			}
		}
		assertTrue(null != secondGroupTask, "a task of the second group was served");

		// (2) the fewest statements of three runs are equal for the big and the small board; (3) below 300
		long smallCount = StatementCounter.fewest(emf, 3, () -> entries(asKey(key.key(), CLI_SNAPSHOT, smallVars)));
		long bigCount = StatementCounter.fewest(emf, 3, () -> entries(asKey(key.key(), CLI_SNAPSHOT, bigVars)));
		long started = System.nanoTime();
		entries(asKey(key.key(), CLI_SNAPSHOT, bigVars));
		long wallMs = (System.nanoTime() - started) / 1_000_000;
		System.out.println("TPF-279 T-1429 statements per CLI snapshot: big board " + bigCount + ", small board "
				+ smallCount + "; one big-board snapshot " + wallMs + " ms");
		assertEquals(smallCount, bigCount, "the count does not grow with tasks, releases or usage rows");
		assertTrue(bigCount < 300, "big board: " + bigCount);
	}

	/** T-1430: the service alone reads tasks, usage, one model per model and the marks; nothing more. */
	@Test
	public void theServiceReadsAFixedNumberOfStatements() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Rig seed = rig(org);
		Models m = models(seed);
		Rig big = bigBoard(org, m);
		Rig bare = rig(org);
		task(bare, null);
		queuedIn(bare, null);

		AgentBoardData bigBoard = board(big);
		AgentBoardData bareBoard = board(bare);
		BoardSnapshot snap = agentTaskService.snapshot(bigBoard);
		assertEquals(300, snap.tasks().size());
		long bigCount = StatementCounter.fewest(emf, 3, () -> agentTaskService.snapshot(bigBoard));
		long bareCount = StatementCounter.fewest(emf, 3, () -> agentTaskService.snapshot(bareBoard));
		System.out.println("TPF-279 T-1430 statements per service snapshot: big board " + bigCount
				+ ", board without releases and usage " + bareCount);
		assertEquals(5, bigCount, "tasks, usage projection, two models, marks");
		assertEquals(2, bareCount, "tasks, usage projection; no marks statement for no release");
	}
}
