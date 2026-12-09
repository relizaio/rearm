/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.service.SafetyContextDocumentStatements.Parsed;

/**
 * SAFE-54 architecture 4.1 u10-u12: the specific refusal for a CycloneDX 1.x document and the
 * generic refusal for every other document the 2.x reader does not accept. No Spring.
 */
class SafetyContextCdx1RefusalTest {

	static final String GENERIC = "SAFETY_CONTEXT document is not a CycloneDX 2.x JSON document";

	static String specific(String version) {
		return "This is a CycloneDX " + version + " document; safety context needs a CycloneDX 2.0 draft document with"
			+ " blueprints[].assets[].classification.safetyIntegrityLevels.";
	}

	static Parsed parse(String json) {
		return SafetyContextDocumentStatements.parse(json.getBytes(StandardCharsets.UTF_8));
	}

	static String bom(String version) {
		return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"" + version + "\",\"version\":1,\"components\":[]}";
	}

	/** u10: 1.x versions get the specific text, with bomFormat or specFormat. */
	@Test
	void u10_cycloneDx1xGetsTheSpecificText() {
		for (String v : List.of("1.4", "1.5", "1.6", "1.10")) {
			Parsed p = parse(bom(v));
			assertEquals(specific(v), p.refusal(), v);
			assertNull(p.doc());
		}
		assertEquals("This is a CycloneDX 1.6 document; safety context needs a CycloneDX 2.0 draft document with "
			+ "blueprints[].assets[].classification.safetyIntegrityLevels.", parse(bom("1.6")).refusal());
		Parsed specFormat = parse("{\"specFormat\":\"CycloneDX\",\"specVersion\":\"1.5\"}");
		assertEquals(specific("1.5"), specFormat.refusal());
		assertNull(specFormat.doc());
	}

	/** u11: every other shape the reader refuses gets the generic text. */
	@Test
	void u11_everythingElseGetsTheGenericText() {
		List<String> generic = List.of(
			"{\"foo\":1}",
			"{\"specVersion\":\"1.6\"}",
			"{\"bomFormat\":\"cyclonedx\",\"specVersion\":\"1.6\"}",
			"{\"bomFormat\":\"CycloneDX\",\"specVersion\":1.6}",
			"{\"bomFormat\":\"CycloneDX\"}",
			bom("1.6.1"),
			bom(" 1.6"),
			bom("1.x"),
			bom("1.123"),
			bom("1.6\\u001b[2J"),
			"{\"bomFormat\":\"CycloneDX\",\"specVersion\":{\"v\":\"1.6\"}}",
			"[1]",
			"",
			"{\"specFormat\":\"CycloneDX\",\"specVersion\":\"3.0\"}",
			"{\"bomFormat\":{\"x\":\"CycloneDX\"},\"specVersion\":\"1.6\"}",
			"{\"specFormat\":[\"CycloneDX\"],\"specVersion\":\"1.6\"}",
			"{\"bomFormat\":\"NotCycloneDX\",\"specVersion\":\"1.6\"}",
			"{\"specFormat\":\"CycloneDXExtra\",\"specVersion\":\"1.6\"}");
		for (String json : generic) {
			assertEquals(GENERIC, parse(json).refusal(), json);
		}
	}

	/** u12: a 2.x document parses; the other refusals keep their texts and precedence. */
	@Test
	void u12_otherRefusalsAndTwoXAreUnchanged() {
		String f0 = SafetyContextAssumptionsHashTest.f(SafetyContextAssumptionsHashTest.J, null);
		Parsed ok = parse(f0);
		assertNull(ok.refusal());
		assertNotNull(ok.doc());
		Parsed ok21 = parse(f0.replace("\"specVersion\":\"2.0\"", "\"specVersion\":\"2.1\""));
		assertNull(ok21.refusal());
		assertNotNull(ok21.doc());

		assertEquals("SAFETY_CONTEXT document is not readable JSON or exceeds the import limits", parse("not json {").refusal());
		assertEquals("SAFETY_CONTEXT document is empty or larger than 5 MB; nothing was imported",
			SafetyContextDocumentStatements.parse(null).refusal());
		byte[] tooLarge = new byte[5 * 1024 * 1024 + 1];
		Arrays.fill(tooLarge, (byte) ' ');
		assertEquals("SAFETY_CONTEXT document is empty or larger than 5 MB; nothing was imported",
			SafetyContextDocumentStatements.parse(tooLarge).refusal());
	}

	/** notCdx2Refusal on a missing root (no tree was read). */
	@Test
	void nullRootGetsTheGenericText() {
		assertEquals(GENERIC, SafetyContextDocumentStatements.notCdx2Refusal(null));
	}
}
