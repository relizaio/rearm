/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.SignOffOutcome;
import io.reliza.model.AgentTaskInput.InputScope;
import io.reliza.model.AgentTaskRoleConfigData.ProducedOutput;
import io.reliza.model.AgentTaskRoleConfigData.RoleNecessity;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.service.AgentBoardService;

/**
 * The snapshot still redacts per caller (TPF-279, T-1431; threat model row 1): the blind reviewer's key reads its
 * task without the earlier hop's account, another key reads it whole before and after, in one JVM, and the
 * request context the snapshot seeds carries nothing from one caller to the next.
 */
@SpringBootTest(classes = {App.class})
public class BoardSnapshotBlindReaderIntegrationTest extends BoardSnapshotTestBase {

	private static final String SNAPSHOT_WITH_SIGN_OFFS = """
			query($boardUuid: ID!) { agentBoardSnapshotProgrammatic(boardUuid: $boardUuid) {
				tasks {
					task { uuid status group { key } waitingOnGroups effectiveWorkLevel signOffs { note session } }
					spentMicros
				}
			} }
			""";

	@SuppressWarnings("unchecked")
	private static Map<String, Object> taskOf(Map<String, Object> snap, AgentTaskData t) {
		return ((List<Map<String, Object>>) snap.get("tasks")).stream()
				.map(e -> (Map<String, Object>) e.get("task"))
				.filter(x -> t.getUuid().toString().equals(x.get("uuid"))).findFirst().orElseThrow();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> firstSignOff(Map<String, Object> task) {
		return ((List<Map<String, Object>>) task.get("signOffs")).get(0);
	}

	@Test
	public void theSnapshotRedactsForTheBlindReviewerOnlyOnItsOwnRequest() throws Exception {
		Rig r = rig();
		agentBoardService.upsertRoleConfig(board(r), new AgentBoardService.RoleConfigSpec("reviewer", "review it", 20,
				null, false, true, null, null, RoleNecessity.REQUIRED, null, List.of(),
				List.of(new ProducedOutput(RearmSpecificationType.BOARD_REVIEW_ITEMS, InputScope.TASK, false)),
				null, null, true), true, WU);
		Caller reviewer = caller(r.org(), PermissionFunction.AGENT, PermissionFunction.BOARD_READ);
		Caller other = caller(r.org(), PermissionFunction.AGENT, PermissionFunction.BOARD_READ);

		AgentTaskData t = held(r);
		agentTaskService.signOff(t.getUuid(), r.session().getUuid(), SignOffOutcome.PASSED, "built", WU);
		assertEquals("reviewer", reload(t).getRole(), "the coder's pass hands it to the reviewer");
		agentTaskService.assign(t.getUuid(), board(r), reviewer.agent().getUuid(), reviewer.session().getUuid(), WU);
		AgentTaskData second = held(r);
		agentTaskService.signOff(second.getUuid(), r.session().getUuid(), SignOffOutcome.PASSED, "second built", WU);

		Map<String, Object> vars = Map.of("boardUuid", r.board().getUuid().toString());
		Map<String, Object> before = data(asKey(other.key(), SNAPSHOT_WITH_SIGN_OFFS, vars),
				"agentBoardSnapshotProgrammatic");
		Map<String, Object> blind = data(asKey(reviewer.key(), SNAPSHOT_WITH_SIGN_OFFS, vars),
				"agentBoardSnapshotProgrammatic");
		Map<String, Object> after = data(asKey(other.key(), SNAPSHOT_WITH_SIGN_OFFS, vars),
				"agentBoardSnapshotProgrammatic");

		Map<String, Object> hidden = firstSignOff(taskOf(blind, t));
		assertNull(hidden.get("note"), "the blind reviewer does not read the coder's note");
		assertNull(hidden.get("session"), "nor its session");
		for (Map<String, Object> whole : List.of(before, after)) {
			Map<String, Object> so = firstSignOff(taskOf(whole, t));
			assertEquals("built", so.get("note"), "another key reads it whole");
			assertEquals(r.session().getUuid().toString(), so.get("session"));
		}
		// a task the reviewer does not hold is whole for both keys
		for (Map<String, Object> snap : List.of(before, blind, after)) {
			assertEquals("second built", firstSignOff(taskOf(snap, second)).get("note"));
		}
		assertEquals("built", firstSignOff(taskOf(data(asKey(other.key(), SNAPSHOT_WITH_SIGN_OFFS, vars),
				"agentBoardSnapshotProgrammatic"), t)).get("note"), "and still whole after the blind read");
	}
}
