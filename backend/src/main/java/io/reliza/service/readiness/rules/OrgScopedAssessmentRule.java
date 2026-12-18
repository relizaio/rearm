/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AssessmentCompleteness;
import io.reliza.model.AssessmentGap;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.VulnAssessmentCheck;
import io.reliza.model.VulnAssessmentCheck.Item;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;
import io.reliza.service.readiness.ReadinessVerbs;

/**
 * Row 19 (FDAW-165 3.2): no finding of the release, suppressed ones included, rests on an analysis recorded once for
 * the whole organization (scope ORG). A finding answered by a record of the release, its branch or its component, or
 * by a narrow record of the component release it comes from, passes; a line with no record is row 16's. Must-fix.
 */
@Component
public class OrgScopedAssessmentRule implements ReadinessRule {

	public static final String ID = "VULN_ORG_SCOPED_UNCONFIRMED";
	public static final String LABEL = "Organization-wide assessments confirmed for this release";
	public static final String PASS_TEXT = "No finding rests on an organization-wide assessment";
	public static final String FAIL_TEXT = " findings rest on an assessment recorded once for the whole organization;"
			+ " confirm each for this release or assess it for this release";
	public static final String DETAIL = "organization-wide assessment";
	public static final String DETAIL_INCOMPLETE = "organization-wide assessment, not complete";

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
		return 190;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		// first, so a context without a reading throws (an ERROR row) as the three assessment rows do
		VulnAssessmentCheck.Result r = VulnAssessmentRows.resultOf(ctx);
		int m = r.findings();
		List<Item> counted = new ArrayList<>();
		for (ResolvedFinding f : ctx.assessment().findings()) {
			if (null == f.record() || AnalysisScope.ORG != f.record().getScope()) continue;
			List<AssessmentGap> gaps = AssessmentCompleteness.gapsOf(f, f.knownExploited());
			counted.add(new Item(f.finding().vulnId(), f.finding().purl(), f.groupState(), f.effectiveState(),
					f.knownExploited(), gaps));
		}
		if (counted.isEmpty()) {
			String text = 0 == m ? FindingUnassessedRule.NO_FINDING_TEXT : PASS_TEXT;
			return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null, text, null, List.of(),
					false);
		}
		int n = counted.size();
		return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, n, null, n + " of " + m + FAIL_TEXT,
				ReadinessVerbs.CONFIRM_ORG_ASSESSMENTS,
				VulnAssessmentRows.itemsWithDetail(counted, i -> i.gaps().isEmpty() ? DETAIL : DETAIL_INCOMPLETE),
				VulnAssessmentRows.truncated(counted));
	}
}
