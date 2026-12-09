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
import io.reliza.service.readiness.ReadinessVerbs;

/**
 * Row 17 (FDAW-17 3.5, FDAW-73 3.8; operator item O-2): the known exploited lines whose assessment is complete with
 * its explanation and says exploitable. For review: it never refuses.
 */
@Component
public class KevAffectsDeviceRule implements ReadinessRule {

	public static final String ID = "VULN_KEV_AFFECTS_DEVICE";
	public static final String LABEL = "Known exploited (KEV) findings that affect the device";
	public static final String PASS_TEXT = "No known exploited (KEV) finding is assessed as exploitable in this device";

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
		return ReadinessSeverity.REVIEW;
	}

	@Override
	public int order() {
		return 170;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		VulnAssessmentCheck.Result r = VulnAssessmentRows.resultOf(ctx);
		if (r.kevAffecting().isEmpty()) {
			return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null, PASS_TEXT, null,
					List.of(), false);
		}
		int n = r.kevAffecting().size();
		String text = (1 == n ? "1 known exploited (KEV) finding is" : n + " known exploited (KEV) findings are")
				+ " assessed as exploitable in this device; FDA expects known exploited vulnerabilities to be designed out"
				+ " (premarket cybersecurity guidance V.A.2)";
		return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, n, null, text,
				ReadinessVerbs.ASSESS_FINDINGS,
				VulnAssessmentRows.itemsOf(r.kevAffecting(), VulnAssessmentRows.REVIEW_DETAIL),
				VulnAssessmentRows.truncated(r.kevAffecting()));
	}
}
