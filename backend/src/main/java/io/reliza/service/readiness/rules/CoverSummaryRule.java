/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.List;
import java.util.Objects;

import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;
import io.reliza.service.readiness.ReadinessVerbs;

/**
 * Row 12 of FDAW-16 3.5 (F-2, WRITEUP 6.4): the release's own cover summary, compared stripped with the
 * organization default. Missing, or the default unchanged, is must-fix.
 */
@Component
public class CoverSummaryRule implements ReadinessRule {

	public static final String ID = "COVER_SUMMARY";
	public static final String LABEL = "Cover summary";
	public static final String MISSING_TEXT = "Cover summary is missing";
	public static final String DEFAULT_TEXT =
			"Cover summary is the organization default, unchanged; write one for this release";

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
		return 120;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		String own = Objects.toString(StringUtils.strip(ctx.release().getFdaAssessmentNarrative()), "");
		String org = Objects.toString(StringUtils.strip(ctx.organizationNarrative()), "");
		if (own.isEmpty() && org.isEmpty()) return fail(MISSING_TEXT);
		if (own.isEmpty() || own.equals(org)) return fail(DEFAULT_TEXT);
		return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null, LABEL + ": Pass",
				null, List.of(), false);
	}

	private static ReadinessRow fail(String text) {
		return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, 1, null, text,
				ReadinessVerbs.EDIT_COVER_SUMMARY, List.of(), false);
	}
}
