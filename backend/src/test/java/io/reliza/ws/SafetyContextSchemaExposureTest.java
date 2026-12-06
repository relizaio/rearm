/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * SAFE-8 i27 (d16): the decision context, release summary and bulk reject are on the user schema
 * only; the programmatic schema (API keys) declares none of them. SAFE-56 b11 (REQ-5605): the release
 * view's package counts and creation instant are declared on the user schema only.
 */
class SafetyContextSchemaExposureTest {

	private static final List<String> FIELDS = List.of("getSafetyContextDecisionContext",
		"getSafetyContextReleaseSummary", "rejectSafetyContextProposals", "componentSafetyClasses",
		"componentSafetyClassesOfRelease", "declareComponentSafetyClass");

	/** SAFE-58 (S2-5): the types the manufacturer safety class adds, user schema only. */
	private static final List<String> SAFETY_CLASS_TYPES = List.of("DeclaredSafetyClass", "ComponentSafetyClasses",
		"SafetyClassDeclarationInput", "DeclaredSafetyScheme");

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

	@Test
	void b11ReleaseViewCountsAndCreationInstantAreOnTheUserSchemaOnly() throws IOException {
		String user = schema("user.graphqls");
		int start = user.indexOf("type SafetyContextReleaseView {");
		assertTrue(start >= 0, "type SafetyContextReleaseView is declared");
		int end = user.indexOf("\n}", start);
		assertTrue(end > start, "type SafetyContextReleaseView is closed");
		String type = user.substring(start, end + 1);
		for (String decl : List.of("inventoryComponentCount: Int\n", "undeclaredComponentCount: Int\n",
				"releaseCreatedAt: String\n")) {
			assertEquals(1, occurrences(type, "\t" + decl), decl.trim() + " declared once in SafetyContextReleaseView");
		}
		String programmatic = schema("programmatic.graphqls");
		for (String name : List.of("inventoryComponentCount", "undeclaredComponentCount", "releaseCreatedAt")) {
			assertFalse(programmatic.contains(name), name + " must not be on the programmatic schema");
		}
	}

	private static int occurrences(String text, String part) {
		int n = 0;
		for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) n++;
		return n;
	}

	@Test
	void safetyClassTypesAreNotInTheProgrammaticBundle() throws IOException {
		String bundle = new ProgrammaticSchemaRegistry().bundleSdl();
		String user = schema("user.graphqls");
		for (String type : SAFETY_CLASS_TYPES) {
			assertFalse(bundle.contains(type), type + " must not be in the programmatic bundle");
			assertTrue(user.contains(type), type + " is on the user schema");
		}
	}
}
