/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.model.UserPermission.PermissionFunction;

/**
 * The board permission each programmatic field of the same-agent rule needs (task TPF-390, mutation round of
 * TPF-391): the notice is an agent verb as the offer is, the seat's allowance a write verb. The classes of the other
 * fields are in {@link ProgrammaticBoardGatesTest}; it checks every class is consistent, these check the two are the
 * ones the design names.
 */
class AgentSameAgentGatesTest {

	@Test
	void theNoticeNeedsWhatTheOfferNeeds() {
		AgentTaskDataFetcher.BoardGate gate = AgentTaskDataFetcher.PROGRAMMATIC_BOARD_GATES.get("agentTasksBarredProgrammatic");
		assertEquals(List.of(PermissionFunction.BOARD_AGENT), gate.functions());
		assertEquals(CallType.ESSENTIAL_READ, gate.callType());
		assertEquals(AgentTaskDataFetcher.PROGRAMMATIC_BOARD_GATES.get("agentTaskNextProgrammatic"), gate);
	}

	@Test
	void theSeatsAllowanceNeedsBoardWrite() {
		AgentTaskDataFetcher.BoardGate gate = AgentTaskDataFetcher.PROGRAMMATIC_BOARD_GATES.get("agentTaskAllowSameAgentProgrammatic");
		assertEquals(List.of(PermissionFunction.BOARD_WRITE), gate.functions());
		assertEquals(CallType.WRITE, gate.callType());
		assertEquals(AgentTaskDataFetcher.PROGRAMMATIC_BOARD_GATES.get("agentTaskLiftHoldProgrammatic"), gate,
				"as the seat's other write verbs");
	}
}
