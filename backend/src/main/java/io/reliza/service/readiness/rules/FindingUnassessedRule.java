/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.List;

import org.springframework.stereotype.Component;

import io.reliza.model.VulnAssessmentCheck;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;

/**
 * Row 16 (FDAW-17 3.5, FDAW-73 3.8, WRITEUP 6.4 "Every finding has an assessment"): every line of the release,
 * suppressed ones included, has a complete assessment recorded in ReARM. Must-fix.
 */
@Component
public class FindingUnassessedRule implements ReadinessRule {

	public static final String ID = "VULN_FINDING_UNASSESSED";
	public static final String LABEL = "Every finding has an assessment";
	public static final String NO_FINDING_TEXT = "No findings to assess";

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String label() {
		return LABEL;
	}

	@Override
	public ReadinessSeverity severity() {
		return ReadinessSeverity.MUST_FIX;
	}

	@Override
	public int order() {
		return 160;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		VulnAssessmentCheck.Result r = VulnAssessmentRows.resultOf(ctx);
		int m = r.findings();
		if (r.unassessed().isEmpty()) {
			String text = 0 == m ? NO_FINDING_TEXT : 1 == m ? "The 1 finding is assessed" : "All " + m + " findings are assessed";
			return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null, text, null, List.of(),
					false);
		}
		int n = r.unassessed().size();
		String text = n + " of " + m + " findings have no complete assessment" + VulnAssessmentRows.gapCounts(r.unassessed())
				+ VulnAssessmentRows.purlSuffix(r.unassessed());
		return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, n, null, text,
				VulnAssessmentRows.verbOf(r.unassessed()), VulnAssessmentRows.itemsOf(r.unassessed(), null),
				VulnAssessmentRows.truncated(r.unassessed()));
	}
}
