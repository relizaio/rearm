/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * SAFE-4 test e12 (REQ-413): the SAFETY_CONTEXT row of the upgrade-notes artifact type ledger names the
 * TEA review-state rule and its rollback consequence. The ledger is in ai-agents/, which the backend
 * image build context does not carry, so the check runs where the repository checkout is present (a
 * local or CI test run from backend/) and is skipped elsewhere.
 */
class UpgradeNotesLedgerTextTest {

	private static final Path TEMPLATE = Path.of("../ai-agents/upgrade-notes-template.md");

	static final String SAFE4_RULE = "SAFE-4 TEA review state (a SAFETY_CONTEXT document rides along on TEA only when "
			+ "every level it declares is the level ReARM applies to the release; SKIPPED_SAFETY_NOT_ACCEPTED)";

	@Test
	void e12SafetyContextRowNamesTheTeaReviewStateAndRollback() throws IOException {
		assumeTrue(Files.isRegularFile(TEMPLATE), "ai-agents/upgrade-notes-template.md is not in this checkout");
		List<String> rows = Files.readAllLines(TEMPLATE, StandardCharsets.UTF_8).stream()
				.filter(l -> l.startsWith("| SAFETY_CONTEXT |")).toList();
		assertTrue(rows.size() == 1, rows.toString());
		String row = rows.get(0);
		assertTrue(row.contains(SAFE4_RULE), row);
		assertTrue(row.contains("at least the first release carrying SAFE-4"), row);
		assertTrue(!row.contains("SAFE-4 TEA review state, when it ships"), row);
	}
}
