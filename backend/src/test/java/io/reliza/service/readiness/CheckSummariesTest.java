/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.BuildCheck;
import io.reliza.model.CheckRow;
import io.reliza.model.CheckSummary;
import io.reliza.model.ReleaseSbomRef;

/**
 * FDAW-16 row 20: the stored summary copies the build's engine fields and the report's rows, and counts the ten
 * engine rows only, a justified PASS apart from a plain one.
 */
class CheckSummariesTest {

	static final ReleaseSbomRef PIN = new ReleaseSbomRef(UUID.randomUUID(), 2, "cd".repeat(32), UUID.randomUUID());

	/** A PASS row per required rule (nineteen, FDAW-165) in their order; the row of {@code justifiedRule} carries justified 3. */
	static ReadinessReport report(String justifiedRule) {
		List<ReadinessRow> rows = new ArrayList<>();
		for (RequiredRule r : ReadinessService.REQUIRED_RULES) {
			boolean j = r.id().equals(justifiedRule);
			ReadinessSeverity sev = "DEVICE_DATES".equals(r.id()) || "OPTIONAL_PARTS_OFF".equals(r.id())
					? ReadinessSeverity.REVIEW : ReadinessSeverity.MUST_FIX;
			rows.add(new ReadinessRow(r.id(), sev, ReadinessOutcome.PASS, 0, j ? 3 : null,
					r.label() + (j ? ": Pass - 3 justified" : ": Pass"), null, List.of(), false));
		}
		return new ReadinessReport("1", rows);
	}

	static List<CheckRow> rowsOf(ReadinessReport r) {
		return r.rows().stream().map(x -> new CheckRow(x.rule(), x.severity().name(), x.outcome().name(), x.count(),
				x.justified(), x.text())).toList();
	}

	@Test
	void aJustifiedPassIsCountedApart() {
		BuildCheck check = ReadinessFixtures.passingCheck(PIN);
		ReadinessReport report = report("SBOM_HASH");
		assertEquals(new CheckSummary("rearm-cli 26.10.15", "1", "fda", ReadinessFixtures.RAN_AT, "READY", 100, 9, 1, 0,
				0, rowsOf(report), PIN), CheckSummaries.of(check, report));
		// the row's text is kept: row 6 is the one justified
		assertEquals(new CheckRow("SBOM_HASH", "MUST_FIX", "PASS", 0, 3, "Component hash: Pass - 3 justified"),
				CheckSummaries.of(check, report).rows().get(5));
	}

	@Test
	void controlNoJustifiedRow() {
		CheckSummary s = CheckSummaries.of(ReadinessFixtures.passingCheck(PIN), report(null));
		assertEquals(List.of(10, 0, 0), List.of(s.passed(), s.passedWithJustified(), s.failed()));
		assertEquals(21, s.rows().size());
	}
}
