/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.BuildCheck;
import io.reliza.model.EngineCheck;
import io.reliza.model.ReleaseSbomRef;

/**
 * FDAW-16 row 1: the reader takes the profile keyed fda-premarket or its older name fda, not the first, and exactly
 * the ten REQUIRED ids in the order of 3.5; it refuses an absent or doubled id and a verdict no failing check
 * explains; an absent justified reads 0.
 */
class CheckReportReaderTest {

	static final UUID SERIAL = UUID.fromString("11111111-1111-4111-8111-111111111111");
	static final UUID ARTIFACT = UUID.fromString("22222222-2222-4222-8222-222222222222");
	static final ReleaseSbomRef PIN = new ReleaseSbomRef(SERIAL, 3, "ab".repeat(32), ARTIFACT);

	/** The ten ids of 3.5 rows 1 to 10, in that order. */
	static final List<String> TEN = List.of("fda.baseline.author-name", "fda.baseline.timestamp",
			"fda.baseline.supplier-name", "fda.baseline.component-name", "fda.baseline.version-string",
			"fda.baseline.component-hash", "fda.baseline.unique-identifier", "fda.baseline.relationship",
			"fda.component.support-level", "fda.component.end-of-support");

	/** A check object of the engine's report; {@code justified} null leaves the key out. */
	static String check(String id, String status, int passed, int total, Integer justified) {
		return "{\"id\":\"" + id + "\",\"level\":\"REQUIRED\",\"status\":\"" + status + "\",\"passed\":" + passed
				+ ",\"total\":" + total + (null == justified ? "" : ",\"justified\":" + justified) + "}";
	}

	/** The fda profile's checks: the ten, PASS 4 of 4 with justified 0, supplier FAIL 1 of 3 with justified 1. */
	static String fdaChecks(List<String> ids, boolean withJustified) {
		StringBuilder sb = new StringBuilder();
		for (String id : ids) {
			boolean supplier = "fda.baseline.supplier-name".equals(id);
			sb.append(check(id, supplier ? "FAIL" : "PASS", supplier ? 1 : 4, supplier ? 3 : 4,
					withJustified ? (supplier ? 1 : 0) : null)).append(',');
		}
		sb.append("{\"id\":\"fda.document.vulnerabilities\",\"level\":\"INFO\",\"status\":\"NOT_ASSESSED\",\"passed\":0,"
				+ "\"total\":0}");
		return sb.toString();
	}

	/** A part whose engine report has a cisa-2026 profile first, with other numbers, then the fda profile. */
	static byte[] part(String verdict, String fdaChecks) {
		StringBuilder cisa = new StringBuilder();
		for (String id : TEN) cisa.append(check(id, "PASS", 9, 9, 0)).append(',');
		String report = "{\"reportVersion\":1,\"engine\":{\"name\":\"rearm-cli\",\"version\":\"26.10.15\"},\"profiles\":["
				+ "{\"key\":\"cisa-2026\",\"verdict\":\"READY\",\"score\":100,\"checks\":["
				+ cisa.substring(0, cisa.length() - 1) + "]},"
				+ "{\"key\":\"fda\",\"verdict\":\"" + verdict + "\",\"score\":72,\"checks\":[" + fdaChecks + "]}]}";
		return ("{\"checkReportVersion\":1,\"ranAt\":\"2026-11-14T09:30:00Z\",\"rearmVersion\":\"26.11.1\","
				+ "\"releaseSbom\":{\"serial\":\"" + SERIAL + "\",\"version\":3,\"sha256\":\"" + "ab".repeat(32)
				+ "\",\"artifact\":\"" + ARTIFACT + "\"},\"unidentifiedComponents\":2,\"describableComponents\":1,"
				+ "\"engineReport\":" + report + "}").getBytes(StandardCharsets.UTF_8);
	}

	@Test
	void aTheWholeCheckOfTheFdaProfile() {
		List<EngineCheck> checks = TEN.stream().map(id -> "fda.baseline.supplier-name".equals(id)
				? new EngineCheck(id, "FAIL", 1, 3, 1) : new EngineCheck(id, "PASS", 4, 4, 0)).toList();
		BuildCheck expected = new BuildCheck("rearm-cli 26.10.15", "fda",
				ZonedDateTime.of(2026, 11, 14, 9, 30, 0, 0, ZoneOffset.UTC), "NOT_READY", 72, checks, 2, 1, PIN, null);
		assertEquals(expected, CheckReportReader.read(part("NOT_READY", fdaChecks(TEN, true))));
	}

	/** FDAW-160 3.4 (architecture test 9): the key is read by name; a report written before it reads null. */
	@Test
	void aInferredDependencyLinksIsReadAndItsAbsenceIsNull() {
		String withKey = new String(part("NOT_READY", fdaChecks(TEN, true)), StandardCharsets.UTF_8)
				.replace("\"describableComponents\":1,", "\"describableComponents\":1,\"inferredDependencyLinks\":5,");
		assertEquals(5, CheckReportReader.read(withKey.getBytes(StandardCharsets.UTF_8)).inferredDependencyLinks());
		String nullKey = withKey.replace("\"inferredDependencyLinks\":5,", "\"inferredDependencyLinks\":null,");
		assertEquals(null, CheckReportReader.read(nullKey.getBytes(StandardCharsets.UTF_8)).inferredDependencyLinks());
		assertEquals(null, CheckReportReader.read(part("NOT_READY", fdaChecks(TEN, true))).inferredDependencyLinks());
	}

	@Test
	void bOneIdAbsentThrows() {
		assertThrows(IllegalArgumentException.class, () -> CheckReportReader.read(
				part("NOT_READY", fdaChecks(TEN.subList(0, 9), true))));
	}

	@Test
	void cOneIdTwiceThrows() {
		String twice = fdaChecks(TEN, true) + "," + check("fda.baseline.timestamp", "PASS", 1, 1, 0);
		assertThrows(IllegalArgumentException.class, () -> CheckReportReader.read(part("NOT_READY", twice)));
	}

	@Test
	void dNotReadyWithTenPassingThrowsAndOneFailingParses() {
		StringBuilder allPass = new StringBuilder();
		for (String id : TEN) allPass.append(check(id, "PASS", 1, 1, 0)).append(',');
		String tenPass = allPass.substring(0, allPass.length() - 1);
		assertThrows(IllegalArgumentException.class, () -> CheckReportReader.read(part("NOT_READY", tenPass)));
		// control: the same verdict with one of the ten failing is what the engine answers, and parses
		assertEquals("NOT_READY", CheckReportReader.read(part("NOT_READY", fdaChecks(TEN, true))).verdict());
	}

	@Test
	void eAnAbsentJustifiedReadsZero() {
		BuildCheck c = CheckReportReader.read(part("NOT_READY", fdaChecks(TEN, false)));
		assertEquals(new EngineCheck("fda.baseline.supplier-name", "FAIL", 1, 3, 0), c.checks().get(2));
		assertEquals(10, c.checks().size());
	}

	@Test
	void fNullOrNonObjectPartIsNotAnObject() {
		assertThrows(IllegalArgumentException.class, () -> CheckReportReader.read(null));
		assertThrows(IllegalArgumentException.class,
				() -> CheckReportReader.read("[]".getBytes(StandardCharsets.UTF_8)));
	}

	@Test
	void gNoFdaProfileAtAllThrows() {
		byte[] bytes = ("{\"checkReportVersion\":1,\"ranAt\":\"2026-11-14T09:30:00Z\",\"rearmVersion\":\"26.11.1\","
				+ "\"releaseSbom\":{\"serial\":\"" + SERIAL + "\",\"version\":3,\"sha256\":\"" + "ab".repeat(32)
				+ "\",\"artifact\":\"" + ARTIFACT + "\"},\"unidentifiedComponents\":2,\"describableComponents\":1,"
				+ "\"engineReport\":{\"reportVersion\":1,\"engine\":{\"name\":\"rearm-cli\",\"version\":\"26.10.15\"},"
				+ "\"profiles\":[{\"key\":\"cisa-2026\",\"verdict\":\"READY\",\"score\":100,\"checks\":[]}]}}")
				.getBytes(StandardCharsets.UTF_8);
		assertThrows(IllegalArgumentException.class, () -> CheckReportReader.read(bytes));
	}

	@Test
	void iTwoFdaProfilesThrows() {
		String checks = fdaChecks(TEN, true);
		byte[] bytes = ("{\"checkReportVersion\":1,\"ranAt\":\"2026-11-14T09:30:00Z\",\"rearmVersion\":\"26.11.1\","
				+ "\"releaseSbom\":{\"serial\":\"" + SERIAL + "\",\"version\":3,\"sha256\":\"" + "ab".repeat(32)
				+ "\",\"artifact\":\"" + ARTIFACT + "\"},\"unidentifiedComponents\":2,\"describableComponents\":1,"
				+ "\"engineReport\":{\"reportVersion\":1,\"engine\":{\"name\":\"rearm-cli\",\"version\":\"26.10.15\"},"
				+ "\"profiles\":[{\"key\":\"fda\",\"verdict\":\"NOT_READY\",\"score\":72,\"checks\":[" + checks + "]},"
				+ "{\"key\":\"fda\",\"verdict\":\"NOT_READY\",\"score\":72,\"checks\":[" + checks + "]}]}}")
				.getBytes(StandardCharsets.UTF_8);
		assertThrows(IllegalArgumentException.class, () -> CheckReportReader.read(bytes));
	}

	/** The profile reads under its name and its older one, and the build's check keeps the one found in the report. */
	@Test
	void jEachNameOfTheProfileReads() {
		String old = new String(part("NOT_READY", fdaChecks(TEN, true)), StandardCharsets.UTF_8);
		String now = old.replace("\"key\":\"fda\"", "\"key\":\"fda-premarket\"");
		assertEquals("fda", CheckReportReader.read(old.getBytes(StandardCharsets.UTF_8)).profile());
		assertEquals("fda-premarket", CheckReportReader.read(now.getBytes(StandardCharsets.UTF_8)).profile());
	}

	@Test
	void kOneProfileUnderEachNameThrows() {
		String one = new String(part("NOT_READY", fdaChecks(TEN, true)), StandardCharsets.UTF_8);
		String both = one.replace("\"key\":\"cisa-2026\"", "\"key\":\"fda-premarket\"");
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> CheckReportReader.read(both.getBytes(StandardCharsets.UTF_8)));
		assertEquals("the engine report has two fda profiles", e.getMessage());
	}

	@Test
	void hAnErrorStatusAlsoExplainsANotReadyVerdict() {
		StringBuilder sb = new StringBuilder();
		for (String id : TEN) {
			boolean supplier = "fda.baseline.supplier-name".equals(id);
			sb.append(check(id, supplier ? "ERROR" : "PASS", supplier ? 0 : 4, supplier ? 0 : 4, null)).append(',');
		}
		sb.append("{\"id\":\"fda.document.vulnerabilities\",\"level\":\"INFO\",\"status\":\"NOT_ASSESSED\",\"passed\":0,"
				+ "\"total\":0}");
		// an ERROR status (not just FAIL) also explains a NOT_READY verdict, so this parses rather than throws
		BuildCheck c = CheckReportReader.read(part("NOT_READY", sb.toString()));
		assertEquals("ERROR", c.checks().get(2).status());
	}
}
