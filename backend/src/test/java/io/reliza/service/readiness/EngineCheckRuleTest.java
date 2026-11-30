/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.EngineCheck;
import io.reliza.service.readiness.rules.EngineCheckRule;
import io.reliza.service.readiness.rules.EngineCheckRules;

/**
 * FDAW-16 row 3: the engine rows of 3.5, each line of its table for SBOM_SUPPLIER, then the whole table of rows 1
 * to 10 against the literal of 3.5 (rule id, engine id, label, severity, verb).
 */
class EngineCheckRuleTest {

	static final String SUPPLIER = "fda.baseline.supplier-name";

	static ReadinessContext ctx(EngineCheck c) {
		return new ReadinessContext(null, null, null, ReadinessFixtures.checkWith(null, c, "NOT_READY"), 0,
				ReadinessFixtures.noFindings(null));
	}

	static ReadinessRow supplier(String status, int passed, int total, int justified) {
		return rule("SBOM_SUPPLIER").evaluate(ctx(new EngineCheck(SUPPLIER, status, passed, total, justified)));
	}

	static EngineCheckRule rule(String id) {
		return EngineCheckRules.TABLE.stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
	}

	static ReadinessRow row(ReadinessOutcome outcome, int count, Integer justified, String text, String verb) {
		return new ReadinessRow("SBOM_SUPPLIER", ReadinessSeverity.MUST_FIX, outcome, count, justified, text, verb,
				List.of(), false);
	}

	@Test
	void passWithoutJustified() {
		assertEquals(row(ReadinessOutcome.PASS, 0, null, "Supplier name: Pass", null), supplier("PASS", 10, 10, 0));
	}

	@Test
	void passWithJustified() {
		assertEquals(row(ReadinessOutcome.PASS, 0, 3, "Supplier name: Pass - 3 justified", null),
				supplier("PASS", 7, 10, 3));
	}

	@Test
	void failWithoutJustified() {
		assertEquals(row(ReadinessOutcome.FAIL, 5, null, "Supplier name: 5 of 10 not met", ReadinessVerbs.ADD_SUPPLIERS),
				supplier("FAIL", 5, 10, 0));
	}

	@Test
	void failWithJustifiedCountsWhatIsLeft() {
		assertEquals(row(ReadinessOutcome.FAIL, 3, 2, "Supplier name: 3 of 10 not met, 2 justified",
				ReadinessVerbs.ADD_SUPPLIERS), supplier("FAIL", 5, 10, 2));
	}

	@Test
	void notAssessed() {
		assertEquals(row(ReadinessOutcome.FAIL, 0, null, "Supplier name: not assessed on this SBOM",
				ReadinessVerbs.ADD_SUPPLIERS), supplier("NOT_ASSESSED", 0, 0, 0));
	}

	@Test
	void anotherStatusIsTheServicesErrorRow() {
		ReadinessService service = new ReadinessService(ReadinessFixtures.rules());
		ReadinessReport r = service.evaluate(new ReadinessContext(null, null, null,
				ReadinessFixtures.checkWith(null, new EngineCheck(SUPPLIER, "ERROR", 0, 1, 0), "UNKNOWN"), 0,
				ReadinessFixtures.noFindings(null)));
		assertEquals(new ReadinessRow("SBOM_SUPPLIER", ReadinessSeverity.MUST_FIX, ReadinessOutcome.ERROR, 0, null,
				ReadinessService.ERROR_TEXT, null, List.of(), false), r.rows().get(2));
	}

	/** One line of the literal table: rule id, engine id, label, severity, verb, and the outcome its fixture gives. */
	record Line(String rule, String engineId, String label, ReadinessSeverity severity, String verb,
			ReadinessOutcome outcome) {}

	@Test
	void theWholeTableOfRowsOneToTen() {
		List<Line> expected = List.of(
				new Line("SBOM_AUTHOR", "fda.baseline.author-name", "SBOM author", ReadinessSeverity.MUST_FIX, null,
						ReadinessOutcome.FAIL),
				new Line("SBOM_TIMESTAMP", "fda.baseline.timestamp", "SBOM timestamp", ReadinessSeverity.MUST_FIX, null,
						ReadinessOutcome.FAIL),
				new Line("SBOM_SUPPLIER", "fda.baseline.supplier-name", "Supplier name", ReadinessSeverity.MUST_FIX,
						"ADD_SUPPLIERS", ReadinessOutcome.FAIL),
				new Line("SBOM_COMPONENT_NAME", "fda.baseline.component-name", "Component name",
						ReadinessSeverity.MUST_FIX, null, ReadinessOutcome.FAIL),
				new Line("SBOM_VERSION", "fda.baseline.version-string", "Component version", ReadinessSeverity.MUST_FIX,
						null, ReadinessOutcome.FAIL),
				new Line("SBOM_HASH", "fda.baseline.component-hash", "Component hash", ReadinessSeverity.MUST_FIX,
						"JUSTIFY_HASHES", ReadinessOutcome.FAIL),
				new Line("SBOM_IDENTIFIER", "fda.baseline.unique-identifier", "Unique identifier",
						ReadinessSeverity.MUST_FIX, "DESCRIBE_VENDORED", ReadinessOutcome.FAIL),
				new Line("SBOM_RELATIONSHIP", "fda.baseline.relationship", "Dependency relationships",
						ReadinessSeverity.MUST_FIX, null, ReadinessOutcome.FAIL),
				new Line("SUPPORT_LEVEL", "fda.component.support-level", "Level of support", ReadinessSeverity.MUST_FIX,
						"ASSESS_SUPPORT", ReadinessOutcome.FAIL),
				new Line("SUPPORT_END_DATE", "fda.component.end-of-support", "End-of-support date",
						ReadinessSeverity.MUST_FIX, "ASSESS_SUPPORT", ReadinessOutcome.FAIL));
		List<Line> actual = new ArrayList<>();
		for (int i = 0; i < expected.size(); i++) {
			// the fixture fails the literal table's engine id of this line; the other nine pass
			String failing = expected.get(i).engineId();
			EngineCheckRule r = EngineCheckRules.TABLE.get(i);
			ReadinessRow row = r.evaluate(ctx(new EngineCheck(failing, "FAIL", 0, 1, 0)));
			actual.add(new Line(row.rule(), failing, row.text().substring(0, row.text().indexOf(": ")), row.severity(),
					row.verb(), row.outcome()));
		}
		assertEquals(expected, actual);
		// order is ten times the row number
		assertEquals(List.of(10, 20, 30, 40, 50, 60, 70, 80, 90, 100),
				EngineCheckRules.TABLE.stream().map(EngineCheckRule::order).toList());
	}
}
