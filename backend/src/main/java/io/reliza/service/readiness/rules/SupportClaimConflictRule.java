/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import io.reliza.model.JustifiedUnknown;
import io.reliza.model.SupportClaimConflict;
import io.reliza.model.SupportData;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessItem;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSupportFact;
import io.reliza.service.readiness.ReadinessSeverity;
import io.reliza.service.readiness.ReadinessVerbs;

/**
 * FDAW-161 3.5: no live support attestation of the build's components says the level actively maintained together
 * with the end-of-support reason community project ({@link SupportClaimConflict}). REVIEW: a person's single write
 * may hold both, so the row never refuses Finalize; it lists the components for review. Counted once per support
 * row (or per component without one); a withdrawn row is not live and does not count. Null facts throw, which the
 * service answers with its error row.
 */
@Component
public class SupportClaimConflictRule implements ReadinessRule {

	public static final String ID = "SUPPORT_CLAIM_CONFLICT";
	public static final String LABEL = "Support claims agree";
	/** The item detail of a component whose level or end-of-support reason a bulk act wrote. */
	public static final String BULK_DETAIL = "entered in bulk";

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
		return 105;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		if (null == ctx.supportFacts()) throw new IllegalStateException("the context carries no support facts");
		Map<UUID, ReadinessSupportFact> conflicts = new LinkedHashMap<>();
		for (ReadinessSupportFact f : ctx.supportFacts()) {
			if (null == f || null == f.support() || !SupportClaimConflict.contradicts(f.support())) continue;
			conflicts.putIfAbsent(null != f.supportRow() ? f.supportRow() : f.component(), f);
		}
		int n = conflicts.size();
		if (0 == n) {
			return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null, LABEL + ": Pass",
					null, List.of(), false);
		}
		List<ReadinessSupportFact> sorted = new ArrayList<>(conflicts.values());
		sorted.sort(Comparator.comparing(ReadinessSupportFact::purl, Comparator.nullsLast(Comparator.naturalOrder())));
		int m = (int) sorted.stream().filter(f -> bulk(f.support())).count();
		List<ReadinessItem> items = sorted.stream().limit(VulnAssessmentRows.MAX_ITEMS)
				.map(f -> new ReadinessItem(f.purl(), labelOf(f), bulk(f.support()) ? BULK_DETAIL : null))
				.toList();
		return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, n, null, text(n, m),
				ReadinessVerbs.ASSESS_SUPPORT, items, n > VulnAssessmentRows.MAX_ITEMS);
	}

	/** The row's text for {@code n} contradicting components, {@code m} of them with a half written in bulk. */
	static String text(int n, int m) {
		return (1 == n ? "1 component says" : n + " components say") + " actively maintained with the end-of-support"
				+ " reason \"community project, no support commitment\"; check each project and correct the level or the"
				+ " reason" + (m > 0 ? " (" + m + " entered in bulk)" : "");
	}

	/** True when a bulk act wrote the level or the end-of-support unknown. */
	static boolean bulk(SupportData sd) {
		JustifiedUnknown u = sd.endOfSupportUnknown();
		return null != sd.bulkAct() || (null != u && null != u.bulkAct());
	}

	/** {@code <name> <version>}, either part left out when absent; null when both are. */
	static String labelOf(ReadinessSupportFact f) {
		String label = ((null == f.name() ? "" : f.name()) + " " + (null == f.version() ? "" : f.version())).strip();
		return label.isEmpty() ? null : label;
	}
}
