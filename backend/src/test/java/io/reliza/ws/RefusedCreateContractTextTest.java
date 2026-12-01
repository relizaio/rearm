/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * FDAW-87 (ARCHITECTURE round 3, 3.9 and section 4 row 12): the descriptions of the two programmatic
 * create mutations say what a refused call does not recall. The sentences are written out here, not
 * read from a constant; each assertion carries a kept neighbour on both sides, so a sentence that is
 * missing, altered or put on another field fails it. No Spring context, no database.
 */
class RefusedCreateContractTextTest {

	private static final String SINGLE_NOTE = "Actions that rules fire when the release is saved (integration"
			+ " triggers, external validations, emails, pull request comments, VDR snapshots) and the pull request"
			+ " check run are sent at that point and are not recalled when the call is refused afterwards.";
	private static final String BATCH_NOTE = "Actions that rules fire when a release is saved (integration triggers,"
			+ " external validations, emails, pull request comments, VDR snapshots) and the pull request check run are"
			+ " sent as each release is saved and are not recalled when a later release of the batch is refused.";

	private static String folded(Path p) throws IOException {
		return Files.readString(p, StandardCharsets.UTF_8).replaceAll("[ \\t]*\\n[ \\t]*", " ");
	}

	@Test
	void theSchemaSaysWhatARefusedCreateDoesNotRecall() throws IOException {
		String schema = folded(Path.of("src/main/resources/schema/programmatic.graphqls"));
		assertTrue(schema.contains(SINGLE_NOTE + " \"\"\" addReleaseProgrammatic(release: ReleaseInputProg!): Release"),
				"addReleaseProgrammatic should carry SINGLE_NOTE as the end of its description");
		assertTrue(schema.contains("if any entry fails, none are persisted. " + BATCH_NOTE
				+ " Auto-integration of products"),
				"addReleasesProgrammatic should carry BATCH_NOTE between its two kept sentences");
	}
}
