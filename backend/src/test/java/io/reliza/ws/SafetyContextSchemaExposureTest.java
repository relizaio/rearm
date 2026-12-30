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
 * view's package counts and creation instant are declared on the user schema only; SAFE-69 (REQ-6902) adds
 * the self counts and the summary entry's {@code fromOwnEntryOnly} to that list, and SAFE-70 to SAFE-78 the SBOM row
 * safety and its filters, the version hint and the Safety impact report.
 */
class SafetyContextSchemaExposureTest {

	private static final List<String> FIELDS = List.of("getSafetyContextDecisionContext",
		"getSafetyContextReleaseSummary", "rejectSafetyContextProposals", "componentSafetyClasses",
		"componentSafetyClassesOfRelease", "declareComponentSafetyClass");

	/** SAFE-58 (S2-5): the types the manufacturer safety class adds, user schema only. */
	private static final List<String> SAFETY_CLASS_TYPES = List.of("DeclaredSafetyClass", "ComponentSafetyClasses",
		"SafetyClassDeclarationInput", "DeclaredSafetyScheme");

	/** SAFE-70 to SAFE-78: the queries, fields and types they add, user schema only. */
	private static final List<String> SAFE70_TO_78_NAMES = List.of("safetyImpactReport", "safetyImpactReportJson",
		"rejectedOnOtherVersion", "safetyIncompleteReasons", "SbomSafetyFilter", "SbomFindingsFilter",
		"SafetyPackageState", "SafetyImpact");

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
				"releaseCreatedAt: String\n", "selfComponentCount: Int\n", "selfUndeclaredComponentCount: Int\n")) {
			assertEquals(1, occurrences(type, "\t" + decl), decl.trim() + " declared once in SafetyContextReleaseView");
		}
		// SAFE-69 (REQ-6902): the self counts above and the summary entry's own-entry flag.
		int summaryStart = user.indexOf("type SafetyLevelSummary {");
		assertTrue(summaryStart >= 0, "type SafetyLevelSummary is declared");
		String summary = user.substring(summaryStart, user.indexOf("\n}", summaryStart) + 1);
		assertEquals(1, occurrences(summary, "\tfromOwnEntryOnly: Boolean\n"),
			"fromOwnEntryOnly declared once in SafetyLevelSummary");
		assertEquals(1, occurrences(user, "fromOwnEntryOnly: Boolean\n"), "fromOwnEntryOnly declared once");
		String programmatic = schema("programmatic.graphqls");
		for (String name : List.of("inventoryComponentCount", "undeclaredComponentCount", "releaseCreatedAt",
				"selfComponentCount", "selfUndeclaredComponentCount", "fromOwnEntryOnly")) {
			assertFalse(programmatic.contains(name), name + " must not be on the programmatic schema");
		}
	}

	@Test
	void safe70To78NamesAreNotProgrammatic() throws IOException {
		String programmatic = schema("programmatic.graphqls");
		String bundle = new ProgrammaticSchemaRegistry().bundleSdl();
		String user = schema("user.graphqls");
		for (String name : SAFE70_TO_78_NAMES) {
			assertFalse(programmatic.contains(name), name + " must not be on the programmatic schema");
			assertFalse(bundle.contains(name), name + " must not be in the programmatic bundle");
			assertTrue(user.contains(name), name + " is on the user schema");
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
