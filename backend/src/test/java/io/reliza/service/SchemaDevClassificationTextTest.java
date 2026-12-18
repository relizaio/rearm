/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * FDAW-334 M12: the descriptions of the DEV classification and of includeDevClassifiedComponents say where DEV
 * components go, in one phrasing, and a score description names no media type. Plain text checks of the SDL.
 */
class SchemaDevClassificationTextTest {

	private static final Path USER = Paths.get("src/main/resources/schema/user.graphqls");
	private static final Path PROGRAMMATIC = Paths.get("src/main/resources/schema/programmatic.graphqls");

	private static final String OUT_OF_SBOM = "out of the SBOM of TEA publications and FDA packages";
	private static final String VDR_PART = "also a package's VDR part";

	private static String collapsed(Path p) throws Exception {
		return Files.readString(p).replaceAll("\\s+", " ");
	}

	/** The description block (between the two triple quotes) that sits right before the field. */
	private static String blockBefore(Path p, String field) throws Exception {
		String text = Files.readString(p);
		int at = text.indexOf("\n\t" + field + "(");
		assertTrue(at > 0, field + " not found in " + p);
		int end = text.lastIndexOf("\"\"\"", at);
		int start = text.lastIndexOf("\"\"\"", end - 1);
		return text.substring(start, end).replaceAll("\\s+", " ");
	}

	private static String classificationComment() throws Exception {
		for (String line : Files.readAllLines(USER)) {
			if (line.contains("# DEV or RUNTIME; DEV components are left out")) {
				return line;
			}
		}
		throw new AssertionError("the classification comment line is missing");
	}

	@Test
	void noSchemaFileSaysEveryMergedExport() throws Exception {
		assertFalse(collapsed(USER).contains("left out of every merged export"));
		assertFalse(collapsed(PROGRAMMATIC).contains("left out of every merged export"));
	}

	@Test
	void scoreDescriptionsNameNoMediaType() throws Exception {
		for (String[] f : new String[][] { { "user", "releaseSbomScore" },
				{ "programmatic", "releaseSbomScoreProgrammatic" } }) {
			String block = blockBefore("user".equals(f[0]) ? USER : PROGRAMMATIC, f[1]);
			assertTrue(block.contains("left out of the scored document"), f[1]);
			assertFalse(block.contains("About sheet"), f[1]);
			assertFalse(block.contains("a CSV has no place"), f[1]);
			assertFalse(block.contains("every media type"), f[1]);
		}
	}

	@Test
	void classificationCommentSaysWhenDevIsLeftOut() throws Exception {
		assertTrue(classificationComment().contains("unless includeDevClassifiedComponents is true"));
	}

	@Test
	void onePhrasingEverywhere() throws Exception {
		String[] blocks = {
				classificationComment(),
				blockBefore(USER, "releaseSbomScore"),
				blockBefore(PROGRAMMATIC, "releaseSbomScoreProgrammatic"),
				blockBefore(USER, "releaseSbomExport"),
				blockBefore(PROGRAMMATIC, "releaseSbomExportProgrammatic") };
		for (String b : blocks) {
			assertTrue(b.contains(OUT_OF_SBOM), b);
			assertTrue(b.contains(VDR_PART), b);
		}
	}

	@Test
	void theOldSentencesAreGone() throws Exception {
		for (Path p : new Path[] { USER, PROGRAMMATIC }) {
			String t = collapsed(p);
			assertFalse(t.contains("FDA packages always leave them out"), p.toString());
			assertFalse(t.contains("always out of TEA publications"), p.toString());
		}
	}

	/** The # comment lines right above enum ComponentClassification, joined. */
	private static String enumComment() throws Exception {
		java.util.List<String> lines = Files.readAllLines(USER);
		int at = lines.indexOf("enum ComponentClassification {");
		assertTrue(at > 0, "enum ComponentClassification not found");
		StringBuilder sb = new StringBuilder();
		for (int i = at - 1; i >= 0 && lines.get(i).startsWith("#"); i--) {
			sb.insert(0, lines.get(i).substring(1).trim() + " ");
		}
		assertTrue(sb.length() > 0, "the ComponentClassification comment is missing");
		return sb.toString().trim();
	}

	/** Round 5 (T-3): the enum comment takes the one phrasing and the fail-open sentence, and says no always. */
	@Test
	void enumCommentTakesTheOnePhrasing() throws Exception {
		String c = enumComment();
		assertTrue(c.contains("unless includeDevClassifiedComponents is true"), c);
		assertTrue(c.contains("out of the SBOM of TEA publications and FDA packages whatever the request asks"), c);
		assertTrue(c.contains(VDR_PART), c);
		assertTrue(c.contains("nothing is left out and the server logs an error"), c);
		assertFalse(c.contains("always"), c);
	}

	private static final Path TAXONOMY = Paths.get("cyclonedx-taxonomy.md");

	/** Round 4 (c4): no "always out of"; the whatever-the-request-asks and fail-open sentences everywhere. */
	@Test
	void roundFourPhrasingAndFailOpenSentence() throws Exception {
		assertFalse(collapsed(USER).contains("always out of the SBOM of TEA publications"));
		assertFalse(collapsed(PROGRAMMATIC).contains("always out of the SBOM of TEA publications"));
		String[] blocks = {
				classificationComment(),
				blockBefore(USER, "releaseSbomScore"),
				blockBefore(PROGRAMMATIC, "releaseSbomScoreProgrammatic"),
				blockBefore(USER, "releaseSbomExport"),
				blockBefore(PROGRAMMATIC, "releaseSbomExportProgrammatic") };
		for (String b : blocks) {
			assertTrue(b.contains("out of the SBOM of TEA publications and FDA packages whatever the request asks"), b);
			assertTrue(b.contains("nothing is left out and the server logs an error"), b);
		}
	}

	/** Round 4 (d): the taxonomy row of devClassifiedExcluded. */
	@Test
	void taxonomyRowOfDevClassifiedExcluded() throws Exception {
		String file = Files.readString(TAXONOMY);
		String row = null;
		for (String line : file.split("\n")) {
			if (line.startsWith("| `reliza:export:devClassifiedExcluded`")) {
				row = line;
			}
		}
		assertTrue(row != null, "the devClassifiedExcluded row is missing");
		assertTrue(row.contains("the SBOM of TEA publications and FDA packages leaves them out whatever the request asks"));
		assertTrue(row.contains("also a package's VDR part"));
		assertTrue(row.contains("nothing is left out, this property is absent and the server logs an error"));
		assertFalse(row.contains("always do"));
		assertFalse(row.contains("always out of"));
		assertFalse(file.contains("TEA publications and FDA packages always do"));
	}
}
