/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * SAFE-8 i27 (d16): the decision context, release summary and bulk reject are on the user schema
 * only; the programmatic schema (API keys) declares none of them.
 */
class SafetyContextSchemaExposureTest {

	private static final List<String> FIELDS = List.of("getSafetyContextDecisionContext",
		"getSafetyContextReleaseSummary", "rejectSafetyContextProposals");

	private static String schema(String name) throws IOException {
		try (InputStream in = SafetyContextSchemaExposureTest.class.getResourceAsStream("/schema/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	@Test
	void reviewerDecisionFieldsAreNotProgrammatic() throws IOException {
		String programmatic = schema("programmatic.graphqls");
		String user = schema("user.graphqls");
		for (String field : FIELDS) {
			assertFalse(programmatic.contains(field), field + " must not be on the programmatic schema");
			assertTrue(user.contains(field + "("), field + " is on the user schema");
		}
	}
}
