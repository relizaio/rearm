/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import io.reliza.model.UncontrolledRisks;
import io.reliza.model.VulnAssessmentCheck;
import io.reliza.model.VulnAssessmentCheck.Item;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;
import io.reliza.service.readiness.ReadinessVerbs;

/**
 * Row 21 (FDAW-227 3.2): the lines of the release assessed as exploitable with the residual risk conclusion Not
 * acceptable (uncontrolled risk), read as {@link UncontrolledRisks} reads them. For review (O-1 (b), row 18's
 * mechanism): it lists them for the submission's justification and never refuses. It reads the conclusion as
 * recorded and does not judge whether a risk is controlled. Texts are constants or built from counts only; the items
 * carry the awareness date, which a Final version does not store.
 */
@Component
public class UncontrolledRiskRule implements ReadinessRule {

	public static final String ID = "VULN_UNCONTROLLED";
	public static final String LABEL = "Uncontrolled risks in this release";
	public static final String PASS_TEXT = "No finding of this release is assessed as exploitable with the residual"
			+ " risk conclusion Not acceptable (uncontrolled risk)";
	static final String FAIL_SUFFIX = " assessed as exploitable with the residual risk conclusion Not acceptable"
			+ " (uncontrolled risk)";
	public static final String NO_AWARENESS_DETAIL = "uncontrolled risk, no awareness date";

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
		return 210;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		VulnAssessmentCheck.Result r = VulnAssessmentRows.resultOf(ctx);
		int m = r.findings();
		List<UncontrolledRisks.Line> lines = UncontrolledRisks.of(ctx.assessment().findings());
		if (lines.isEmpty()) {
			return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
					0 == m ? FindingUnassessedRule.NO_FINDING_TEXT : PASS_TEXT, null, List.of(), false);
		}
		int n = lines.size();
		Map<Item, String> details = new IdentityHashMap<>();
		List<Item> items = lines.stream().map(l -> {
			Item i = new Item(l.finding().finding().vulnId(), l.finding().finding().purl(), l.finding().groupState(),
					l.finding().effectiveState(), l.finding().knownExploited(), List.of());
			details.put(i, detailOf(l));
			return i;
		}).toList();
		return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, n, null, failText(n, m),
				ReadinessVerbs.ASSESS_FINDINGS, VulnAssessmentRows.itemsWithDetail(items, details::get),
				VulnAssessmentRows.truncated(items));
	}

	static String failText(int n, int m) {
		return n + " of " + m + (1 == m ? " finding" : " findings") + " of this release " + (1 == n ? "is" : "are")
				+ FAIL_SUFFIX;
	}

	/** The item's detail: the awareness date's UTC day, or the no-date words (row 21's detail family). */
	static String detailOf(UncontrolledRisks.Line line) {
		if (line.awareness().isEmpty() || null == line.awareness().get().at()) return NO_AWARENESS_DETAIL;
		String at = line.awareness().get().at();
		if (at.length() < 10) return NO_AWARENESS_DETAIL;
		return "uncontrolled risk, aware since " + at.substring(0, 10) + (line.awarenessDerived() ? " (UTC, estimated)" : " (UTC)");
	}
}
