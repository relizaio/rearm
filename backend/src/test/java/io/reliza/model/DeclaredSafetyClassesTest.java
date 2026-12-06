/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import io.reliza.model.ComponentData.DeclaredSafetyClass;

/**
 * SAFE-61 (SAFE-58 4.1 u1-u4): the bounds of one declaration with their exact texts, the stored
 * normalisation, current and history, and the banned-word check over every new server string.
 */
class DeclaredSafetyClassesTest {

	static final Pattern BANNED = Pattern.compile("\\b(approved|signed|certified)\\b", Pattern.CASE_INSENSITIVE);

	private static final DeclaredSafetyScheme IEC_62304 = DeclaredSafetyScheme.IEC_62304;
	private static final String OK_REASON = "RA-12 section 4";

	private static String refusal(Executable e) {
		return assertThrows(IllegalArgumentException.class, e).getMessage();
	}

	/** Every input row of the 3.4 outcome table: (scheme, level, reason, reference, expected text). */
	private static List<Object[]> inputRefusals() {
		List<Object[]> rows = new ArrayList<>();
		rows.add(new Object[] { null, "C", OK_REASON, null, "scheme is required" });
		rows.add(new Object[] { IEC_62304, "", OK_REASON, null, "level is required" });
		rows.add(new Object[] { IEC_62304, "   ", OK_REASON, null, "level is required" });
		rows.add(new Object[] { IEC_62304, null, OK_REASON, null, "level is required" });
		rows.add(new Object[] { IEC_62304, "D", OK_REASON, null,
			"level is not a level of IEC-62304; use one of: Class A, Class B, Class C" });
		rows.add(new Object[] { DeclaredSafetyScheme.IEC_61508, "SIL 0", OK_REASON, null,
			"level is not a level of IEC-61508; use one of: SIL 1, SIL 2, SIL 3, SIL 4" });
		rows.add(new Object[] { DeclaredSafetyScheme.ISO_26262, "B(D)", OK_REASON, null,
			"level is not a level of ISO-26262; use one of: QM, ASIL A, ASIL B, ASIL C, ASIL D" });
		rows.add(new Object[] { IEC_62304, "C".repeat(65), OK_REASON, null, "level is longer than 64 characters" });
		rows.add(new Object[] { IEC_62304, "C", "", null, "reason is required" });
		rows.add(new Object[] { IEC_62304, "C", "  ", null, "reason is required" });
		rows.add(new Object[] { IEC_62304, "C", null, null, "reason is required" });
		rows.add(new Object[] { IEC_62304, "C", "r".repeat(2049), null, "reason is longer than 2048 characters" });
		rows.add(new Object[] { IEC_62304, "C", "bell \u0007 here", null, "reason holds a control character" });
		rows.add(new Object[] { IEC_62304, "C", "rtl \u202E here", null, "reason holds a control character" });
		rows.add(new Object[] { IEC_62304, "C", "see https://u:p@files.example/ra", null,
			"reason holds a URL credential" });
		rows.add(new Object[] { IEC_62304, "C", OK_REASON, "f".repeat(513),
			"risk file reference is longer than 512 characters" });
		rows.add(new Object[] { IEC_62304, "C", OK_REASON, "line one\nline two",
			"risk file reference holds a control character" });
		rows.add(new Object[] { IEC_62304, "C", OK_REASON, "https://u:p@files.example/ra",
			"risk file reference holds a URL credential" });
		return rows;
	}

	@Test
	void u1_everyInputRefusalHasItsExactText() {
		for (Object[] row : inputRefusals()) {
			String text = refusal(() -> DeclaredSafetyClasses.validated((DeclaredSafetyScheme) row[0], (String) row[1],
				(String) row[2], (String) row[3]));
			assertEquals(row[4], text, "row " + Arrays.toString(row));
		}
	}

	@Test
	void u1_theFirstFailureWins() {
		assertEquals("scheme is required", refusal(() -> DeclaredSafetyClasses.validated(null, "", "", "\n")));
		assertEquals("level is required", refusal(() -> DeclaredSafetyClasses.validated(IEC_62304, "", "", "\n")));
		assertEquals("reason is required", refusal(() -> DeclaredSafetyClasses.validated(IEC_62304, "C", "", "\n")));
	}

	@Test
	void u1_aReasonWithALineFeedIsKept() {
		assertEquals("first\nsecond", DeclaredSafetyClasses.validated(IEC_62304, "C", "first\nsecond", null).reason());
	}

	@Test
	void u2_theStoredValuesAreNormalised() {
		assertEquals("Class C", DeclaredSafetyClasses.validated(IEC_62304, "c", OK_REASON, null).level());
		assertEquals("Class B", DeclaredSafetyClasses.validated(IEC_62304, "CLASS-b", OK_REASON, null).level());
		assertEquals("ASIL B",
			DeclaredSafetyClasses.validated(DeclaredSafetyScheme.ISO_26262, "asil-b", OK_REASON, null).level());
		assertEquals("QM", DeclaredSafetyClasses.validated(DeclaredSafetyScheme.ISO_26262, "qm", OK_REASON, null).level());
		assertEquals("SIL 2",
			DeclaredSafetyClasses.validated(DeclaredSafetyScheme.IEC_61508, "sil 2", OK_REASON, null).level());
		DeclaredSafetyClasses.Validated v = DeclaredSafetyClasses.validated(IEC_62304, "C", "  x\n y  ", "   ");
		assertEquals("x\n y", v.reason());
		assertNull(v.riskFileReference());
		assertEquals(IEC_62304, v.scheme());
		assertEquals("RA-12 file", DeclaredSafetyClasses.validated(IEC_62304, "C", OK_REASON, "  RA-12 file ")
			.riskFileReference());
	}

	@Test
	void u2_everyOfferedLevelIsAccepted() {
		for (DeclaredSafetyScheme s : DeclaredSafetyScheme.values()) {
			for (String level : s.levels()) {
				assertEquals(level, DeclaredSafetyClasses.validated(s, level, OK_REASON, null).level(), s + " " + level);
			}
		}
	}

	private static DeclaredSafetyClass entry(String scheme, String level) {
		return new DeclaredSafetyClass(scheme, level, "why " + level, null, UUID.randomUUID(), "2026-12-01T10:00:00Z");
	}

	@Test
	void u3_currentIsTheLastPerSchemeInSchemeOrderAndHistoryIsReversed() {
		DeclaredSafetyClass a = entry("IEC-62304", "Class A");
		DeclaredSafetyClass sil1 = entry("IEC-61508", "SIL 1");
		DeclaredSafetyClass c = entry("IEC-62304", "Class C");
		DeclaredSafetyClass dal = entry("DO-178C", "DAL A");
		List<DeclaredSafetyClass> stored = List.of(a, sil1, c, dal);
		assertEquals(List.of(c, sil1, dal), DeclaredSafetyClasses.current(stored));
		assertEquals(List.of(dal, c, sil1, a), DeclaredSafetyClasses.history(stored));
		assertEquals(List.of(), DeclaredSafetyClasses.current(null));
		assertEquals(List.of(), DeclaredSafetyClasses.history(null));
		assertEquals(List.of(), DeclaredSafetyClasses.current(List.of()));
		assertEquals(List.of(), DeclaredSafetyClasses.history(List.of()));
	}

	@Test
	void u3_currentOrdersKnownSchemesByEnumThenOthersByName() {
		DeclaredSafetyClass iso = entry("ISO-26262", "QM");
		DeclaredSafetyClass zeta = entry("ZETA", "1");
		DeclaredSafetyClass sil = entry("IEC-61508", "SIL 2");
		DeclaredSafetyClass alpha = entry("ALPHA", "1");
		DeclaredSafetyClass cls = entry("IEC-62304", "Class B");
		assertEquals(List.of(cls, sil, iso, alpha, zeta),
			DeclaredSafetyClasses.current(List.of(iso, zeta, sil, alpha, cls)));
	}

	// ---- u4: banned words ----------------------------------------------------------------------

	@Test
	void u4_theBannedWordHelperCanFailAndPass() {
		for (String ok : List.of("Safety class (manufacturer-assigned)",
				"The manufacturer-assigned safety classes of a component", "the class you assigned")) {
			assertFalse(BANNED.matcher(ok).find(), ok);
		}
		for (String bad : List.of("the file was signed today", "Approved.", "CERTIFIED class")) {
			assertTrue(BANNED.matcher(bad).find(), bad);
		}
	}

	@Test
	void u4_noNewServerTextHoldsABannedWord() throws IOException {
		List<String> texts = new ArrayList<>();
		for (Object[] row : inputRefusals()) {
			texts.add(refusal(() -> DeclaredSafetyClasses.validated((DeclaredSafetyScheme) row[0], (String) row[1],
				(String) row[2], (String) row[3])));
		}
		texts.add("A board document has no safety class");
		texts.add("This component is archived: its safety class cannot be declared");
		texts.add("This component already has 50 safety class declarations, the most it can hold");
		texts.addAll(addedSchemaDescriptions());
		assertTrue(texts.size() > inputRefusals().size() + 3 + 10, "the schema descriptions were read: " + texts);
		for (String t : texts) {
			assertFalse(BANNED.matcher(t).find(), t);
		}
	}

	/** Every description string of the three fields and four types the safety class adds to the user schema. */
	static List<String> addedSchemaDescriptions() throws IOException {
		String user;
		try (InputStream in = DeclaredSafetyClassesTest.class.getResourceAsStream("/schema/user.graphqls")) {
			user = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		List<String> blocks = new ArrayList<>();
		for (String field : List.of("componentSafetyClasses(", "componentSafetyClassesOfRelease(",
				"declareComponentSafetyClass(")) {
			int at = user.indexOf("\t" + field);
			assertTrue(at > 0, field);
			int lineStart = user.lastIndexOf('\n', user.lastIndexOf('\n', at - 1) - 1);
			blocks.add(user.substring(lineStart, at));
		}
		int types = user.indexOf("\"The schemes a manufacturer can declare a safety class in.\"");
		assertTrue(types > 0);
		int end = user.indexOf("\n}\n", user.indexOf("type DeclaredSafetyClass {", types));
		blocks.add(user.substring(types, end));
		List<String> out = new ArrayList<>();
		Matcher m = Pattern.compile("\"([^\"\\n]*)\"").matcher(String.join("\n", blocks));
		while (m.find()) out.add(m.group(1));
		return out;
	}
}
