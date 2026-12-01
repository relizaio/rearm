/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import java.util.List;
import java.util.Set;

import io.reliza.model.BuildCheck;
import io.reliza.model.CheckRow;
import io.reliza.model.CheckSummary;
import io.reliza.service.readiness.rules.EngineCheckRule;
import io.reliza.service.readiness.rules.EngineCheckRules;

/**
 * The stored check of a Final version (FDAW-16 3.7), pure: the engine fields of the build's check, the report's
 * rule-set version and every row in order, and four counts over the ten engine rows only, which sum to ten:
 * {@code passed} (PASS, no justified count), {@code passedWithJustified} (PASS with one), {@code review} (a REVIEW
 * row that did not pass, FDAW-161 3.2: an engine PASS with nothing met, or the dependency relationship PASS over
 * links ReARM inferred, FDAW-160 3.5) and {@code failed} (the rest,
 * ERROR included). The engine's verdict and score are copied unchanged.
 */
public final class CheckSummaries {

	private static final Set<String> ENGINE_RULES = Set.copyOf(
			EngineCheckRules.TABLE.stream().map(EngineCheckRule::id).toList());

	private CheckSummaries() {}

	public static CheckSummary of(BuildCheck check, ReadinessReport report) {
		int passed = 0;
		int passedWithJustified = 0;
		int failed = 0;
		int review = 0;
		for (ReadinessRow row : report.rows()) {
			if (!ENGINE_RULES.contains(row.rule())) continue;
			if (ReadinessSeverity.REVIEW == row.severity() && ReadinessOutcome.FAIL == row.outcome()) review++;
			else if (ReadinessOutcome.PASS != row.outcome()) failed++;
			else if (null == row.justified()) passed++;
			else passedWithJustified++;
		}
		List<CheckRow> rows = report.rows().stream().map(r -> new CheckRow(r.rule(), r.severity().name(),
				r.outcome().name(), r.count(), r.justified(), r.text())).toList();
		return new CheckSummary(check.checkerVersion(), report.ruleSetVersion(), check.profile(), check.ranAt(),
				check.verdict(), check.score(), passed, passedWithJustified, failed, review, rows, check.releaseSbom());
	}
}
