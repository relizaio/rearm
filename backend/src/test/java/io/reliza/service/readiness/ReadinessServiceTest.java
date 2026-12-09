/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ComponentData.DeviceSupportWindow;
import io.reliza.model.ComponentData.MedicalProfile;
import io.reliza.model.ReleaseData;

/**
 * FDAW-16 row 2: the service, built without Spring. The required list as written, a throwing rule kept as the
 * error row without its message, the start refused for a missing or doubled id, and the fourteen rows of the F-1
 * fixture (3.5a) compared whole.
 */
class ReadinessServiceTest {

	/** A rule that throws, with an order between rows 3 and 4. */
	record Throwing(String id, int order) implements ReadinessRule {

		@Override
		public String label() {
			return "Throwing";
		}

		@Override
		public ReadinessSeverity severity() {
			return ReadinessSeverity.REVIEW;
		}

		@Override
		public ReadinessRow evaluate(ReadinessContext ctx) {
			throw new IllegalStateException("secret-text");
		}
	}

	@Test
	void aTheRequiredListAsWritten() {
		assertEquals(List.of("SBOM_AUTHOR", "SBOM_TIMESTAMP", "SBOM_SUPPLIER", "SBOM_COMPONENT_NAME", "SBOM_VERSION",
				"SBOM_HASH", "SBOM_IDENTIFIER", "SBOM_RELATIONSHIP", "SUPPORT_LEVEL", "SUPPORT_END_DATE",
				"SUPPORT_CLAIM_CONFLICT", "VENDORED_UNDESCRIBED", "COVER_SUMMARY", "DEVICE_DATES", "OPTIONAL_PARTS_OFF", "VULN_KEV_UNASSESSED",
				"VULN_FINDING_UNASSESSED", "VULN_KEV_AFFECTS_DEVICE"),
				ReadinessService.REQUIRED_RULES.stream().map(RequiredRule::id).toList());
	}

	@Test
	void bAThrowingRuleIsItsErrorRowInOrder() {
		List<ReadinessRule> rules = new ArrayList<>(ReadinessFixtures.rules());
		rules.add(0, new Throwing("EXTRA", 35));
		ReadinessReport r = new ReadinessService(rules).evaluate(fixtureContext());
		assertEquals(19, r.rows().size());
		assertEquals(List.of("SBOM_AUTHOR", "SBOM_TIMESTAMP", "SBOM_SUPPLIER", "EXTRA", "SBOM_COMPONENT_NAME"),
				r.rows().subList(0, 5).stream().map(ReadinessRow::rule).toList());
		assertEquals(new ReadinessRow("EXTRA", ReadinessSeverity.REVIEW, ReadinessOutcome.ERROR, 0, null,
				"This check could not be completed", null, List.of(), false), r.rows().get(3));
		assertFalse(r.rows().stream().anyMatch(row -> row.text().contains("secret-text")));
	}

	@Test
	void cTheStartIsRefusedForAMissingOrDoubledId() {
		List<ReadinessRule> without = ReadinessFixtures.rules().stream()
				.filter(r -> !"COVER_SUMMARY".equals(r.id())).toList();
		assertThrows(IllegalStateException.class, () -> new ReadinessService(without));
		List<ReadinessRule> doubled = new ArrayList<>(ReadinessFixtures.rules());
		doubled.add(new Throwing("SBOM_HASH", 65));
		assertThrows(IllegalStateException.class, () -> new ReadinessService(doubled));
		// control: the eighteen construct
		assertEquals(18, new ReadinessService(ReadinessFixtures.rules()).evaluate(fixtureContext()).rows().size());
	}

	static String resource(String name) {
		try (InputStream in = ReadinessServiceTest.class.getResourceAsStream("/readiness/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The F-1 fixture: the keyless report, u 2 and c 1, own narrative Mine, organization Text, a dated component. */
	static ReadinessContext fixtureContext() {
		byte[] part = ("{\"checkReportVersion\":1,\"ranAt\":\"2026-11-14T09:00:00Z\",\"rearmVersion\":\"test\","
				+ "\"releaseSbom\":null,\"unidentifiedComponents\":2,\"describableComponents\":1,\"engineReport\":"
				+ resource("fixture-keyless-report-2.json") + "}").getBytes(StandardCharsets.UTF_8);
		ReleaseData rd = new ReleaseData();
		rd.setFdaAssessmentNarrative("Mine");
		ComponentData cd = new ComponentData();
		cd.setType(ComponentType.COMPONENT);
		MedicalProfile mp = new MedicalProfile();
		DeviceSupportWindow w = new DeviceSupportWindow();
		w.setEos(LocalDate.of(2032, 1, 1));
		w.setEol(LocalDate.of(2030, 1, 1));
		mp.setDeviceSupportWindow(w);
		cd.setMedicalProfile(mp);
		return new ReadinessContext(rd, cd, "Text", CheckReportReader.read(part), 0, ReadinessFixtures.noFindings(null));
	}

	static ReadinessRow must(String rule, ReadinessOutcome outcome, int count, String text, String verb) {
		return new ReadinessRow(rule, ReadinessSeverity.MUST_FIX, outcome, count, null, text, verb, List.of(), false);
	}

	@Test
	void dTheSeventeenRowsOfTheKeylessFixture() {
		String textM = "1 component without an identifier cannot be described in ReARM (for example a file or data"
				+ " entry, or an entry without a usable name); correct the SBOM uploaded to the release, or to the"
				+ " component release that carries the entry";
		List<ReadinessRow> expected = List.of(
				must("SBOM_AUTHOR", ReadinessOutcome.PASS, 0, "SBOM author: Pass", null),
				must("SBOM_TIMESTAMP", ReadinessOutcome.PASS, 0, "SBOM timestamp: Pass", null),
				must("SBOM_SUPPLIER", ReadinessOutcome.FAIL, 2, "Supplier name: 2 of 3 not met", "ADD_SUPPLIERS"),
				must("SBOM_COMPONENT_NAME", ReadinessOutcome.PASS, 0, "Component name: Pass", null),
				must("SBOM_VERSION", ReadinessOutcome.FAIL, 1, "Component version: 1 of 3 not met", null),
				must("SBOM_HASH", ReadinessOutcome.FAIL, 2, "Component hash: 2 of 3 not met", "JUSTIFY_HASHES"),
				must("SBOM_IDENTIFIER", ReadinessOutcome.FAIL, 2, "Unique identifier: 2 of 3 not met", "DESCRIBE_VENDORED"),
				must("SBOM_RELATIONSHIP", ReadinessOutcome.PASS, 0, "Dependency relationships: Pass", null),
				must("SUPPORT_LEVEL", ReadinessOutcome.FAIL, 1, "Level of support: 1 of 2 not met", "ASSESS_SUPPORT"),
				must("SUPPORT_END_DATE", ReadinessOutcome.FAIL, 1, "End-of-support date: 1 of 2 not met",
						"ASSESS_SUPPORT"),
				new ReadinessRow("SUPPORT_CLAIM_CONFLICT", ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
						"Support claims agree: Pass", null, List.of(), false),
				must("VENDORED_UNDESCRIBED", ReadinessOutcome.FAIL, 2,
						"1 component without an identifier is not described; " + textM, "DESCRIBE_VENDORED"),
				must("COVER_SUMMARY", ReadinessOutcome.PASS, 0, "Cover summary: Pass", null),
				new ReadinessRow("DEVICE_DATES", ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
						"Device support dates: Pass", null, List.of(), false),
				new ReadinessRow("OPTIONAL_PARTS_OFF", ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
						"Optional parts: Pass", null, List.of(), false),
				must("VULN_KEV_UNASSESSED", ReadinessOutcome.PASS, 0, "No known exploited (KEV) findings", null),
				must("VULN_FINDING_UNASSESSED", ReadinessOutcome.PASS, 0, "No findings to assess", null),
				new ReadinessRow("VULN_KEV_AFFECTS_DEVICE", ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
						"No known exploited (KEV) finding is assessed as exploitable in this device", null, List.of(), false));
		assertEquals(new ReadinessReport(ReadinessService.RULE_SET_VERSION, expected), ReadinessFixtures.service().evaluate(fixtureContext()));
	}
}
