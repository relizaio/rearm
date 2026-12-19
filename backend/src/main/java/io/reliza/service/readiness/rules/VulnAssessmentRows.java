/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;

import io.reliza.model.AssessmentGap;
import io.reliza.model.AssessmentLabels;
import io.reliza.model.VulnAssessmentCheck;
import io.reliza.model.VulnAssessmentCheck.Item;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessItem;
import io.reliza.service.readiness.ReadinessVerbs;

/**
 * What the three assessment rows of FDAW-17 share (FDAW-73 3.8, 3.11): the evaluation of the context's reading,
 * the items of a list (at most {@link #MAX_ITEMS}, in order), the verb, and the suffix of the two must-fix texts.
 * Pure and static: the rules hold no field.
 */
final class VulnAssessmentRows {

	/** At most this many items per row; the count is never capped. */
	static final int MAX_ITEMS = 100;

	static final String PURL_SUFFIX = " of them cannot be assessed in ReARM because the component has no package"
			+ " identifier (purl): give the component a purl in its SBOM and scan the release again";

	static final String REVIEW_DETAIL = "assessed as exploitable";

	private static final List<AssessmentGap> NO_PURL = List.of(AssessmentGap.NO_PACKAGE_IDENTIFIER);

	private VulnAssessmentRows() {}

	/** The evaluation of the context's reading; throws when the context carries no reading or no findings. */
	static VulnAssessmentCheck.Result resultOf(ReadinessContext ctx) {
		return VulnAssessmentCheck.evaluate(ctx.assessment().findings());
	}

	/** The items of one list: the first {@link #MAX_ITEMS}, keyed per line; {@code detail} null = the gaps. */
	static List<ReadinessItem> itemsOf(List<Item> list, String detail) {
		return list.stream().limit(MAX_ITEMS).map(i -> new ReadinessItem(keyOf(i), labelOf(i),
				null == detail ? "missing: " + gapLabels(i.gaps()) : detail)).toList();
	}

	/** The items of one list as {@link #itemsOf(List, String)}, with a detail per item (FDAW-165 3.2). */
	static List<ReadinessItem> itemsWithDetail(List<Item> list, Function<Item, String> detail) {
		return list.stream().limit(MAX_ITEMS).map(i -> new ReadinessItem(keyOf(i), labelOf(i), detail.apply(i))).toList();
	}

	static boolean truncated(List<Item> list) {
		return list.size() > MAX_ITEMS;
	}

	/** {@code <vulnId>|<purl>|<group>}: an empty purl when blank, the group state's name or {@code none}. */
	static String keyOf(Item i) {
		return i.vulnId() + "|" + (StringUtils.isBlank(i.purl()) ? "" : i.purl()) + "|"
				+ (null == i.groupState() ? "none" : i.groupState().name());
	}

	/** {@code <vulnId> on <purl>}, or the id alone for a blank purl. */
	static String labelOf(Item i) {
		return StringUtils.isBlank(i.purl()) ? i.vulnId() : i.vulnId() + " on " + i.purl();
	}

	static String gapLabels(List<AssessmentGap> gaps) {
		return gaps.stream().map(AssessmentLabels::of).collect(Collectors.joining(", "));
	}

	/** The verb of the whole list: the first non-null {@link #verbOf(AssessmentGap)} over its gaps, in list order. */
	static String verbOf(List<Item> list) {
		return list.stream().flatMap(i -> i.gaps().stream()).map(VulnAssessmentRows::verbOf)
				.filter(v -> null != v).findFirst().orElse(null);
	}

	/**
	 * The verb of one gap (FDAW-231 3.2): null for the package identifier, which ReARM cannot assess (the purl suffix
	 * says what to do), else ASSESS_FINDINGS. Exhaustive: a new gap chooses its verb to compile.
	 */
	static String verbOf(AssessmentGap g) {
		return switch (g) {
			case NO_PACKAGE_IDENTIFIER -> null;
			case NO_ASSESSMENT, IN_TRIAGE, DISCOVERY_METHOD, JUSTIFICATION_OR_EXPLANATION, EXPLANATION, RISK_LEVEL,
					CONTROLS, CONTROLS_NOT_IN_PLACE, RESPONSE, RESIDUAL_RISK_ACCEPTABILITY, RESIDUAL_RISK_RATIONALE,
					UPDATE_PLAN, CONCLUSION_NOT_RECONFIRMED ->
					ReadinessVerbs.ASSESS_FINDINGS;
		};
	}

	/**
	 * The count part of a must-fix FAIL text (FDAW-169 3.4): "" when no entry of the whole list has a gap but the
	 * package identifier, else ": " + one part per gap, in {@link AssessmentGap} order, joined with ", ". Each part
	 * counts the entries of the whole list (not only the first {@link #MAX_ITEMS}) whose gaps contain it; the
	 * package identifier is counted by {@link #purlSuffix(List)}.
	 */
	static String gapCounts(List<Item> list) {
		List<String> parts = new ArrayList<>();
		for (AssessmentGap g : AssessmentGap.values()) {
			if (AssessmentGap.NO_PACKAGE_IDENTIFIER == g) continue;
			long k = list.stream().filter(i -> i.gaps().contains(g)).count();
			if (0 < k) parts.add(k + " " + countWords(g, 1 == k));
		}
		return parts.isEmpty() ? "" : ": " + String.join(", ", parts);
	}

	/** The words after the count of one gap, singular for one entry; not {@link AssessmentLabels}, which documents print. */
	static String countWords(AssessmentGap g, boolean one) {
		return switch (g) {
			case NO_ASSESSMENT -> one ? "has no assessment" : "have no assessment";
			case IN_TRIAGE -> one ? "is in triage" : "are in triage";
			case DISCOVERY_METHOD -> (one ? "lacks" : "lack") + " a discovery method";
			case JUSTIFICATION_OR_EXPLANATION -> (one ? "lacks" : "lack") + " a justification or explanation";
			case EXPLANATION -> (one ? "lacks" : "lack") + " an explanation";
			case RISK_LEVEL -> (one ? "lacks" : "lack") + " a risk level";
			case CONTROLS -> (one ? "lacks" : "lack") + " a risk control";
			case CONTROLS_NOT_IN_PLACE -> (one ? "lacks" : "lack")
					+ " a risk control in place (a planned update is not one)";
			case RESPONSE -> (one ? "lacks" : "lack") + " a response, recommendation or workaround";
			case RESIDUAL_RISK_ACCEPTABILITY -> (one ? "lacks" : "lack") + " a residual risk conclusion";
			case RESIDUAL_RISK_RATIONALE -> (one ? "lacks" : "lack") + " a residual risk rationale";
			case UPDATE_PLAN -> (one ? "lacks" : "lack") + " an update plan";
			case CONCLUSION_NOT_RECONFIRMED -> (one ? "carries" : "carry")
					+ " a residual risk conclusion from before it became exploitable again";
			case NO_PACKAGE_IDENTIFIER -> throw new IllegalArgumentException("counted by purlSuffix");
		};
	}

	/** The suffix of a must-fix FAIL text: empty when no entry of the whole list lacks a package identifier. */
	static String purlSuffix(List<Item> list) {
		long j = list.stream().filter(i -> NO_PURL.equals(i.gaps())).count();
		return 0 == j ? "" : "; " + j + PURL_SUFFIX;
	}
}
