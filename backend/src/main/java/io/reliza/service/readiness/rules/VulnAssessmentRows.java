/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.List;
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

	/** ASSESS_FINDINGS when an entry of the whole list is a finding the findings editor reaches, else null. */
	static String verbOf(List<Item> list) {
		return list.stream().anyMatch(i -> !NO_PURL.equals(i.gaps())) ? ReadinessVerbs.ASSESS_FINDINGS : null;
	}

	/** The suffix of a must-fix FAIL text: empty when no entry of the whole list lacks a package identifier. */
	static String purlSuffix(List<Item> list) {
		long j = list.stream().filter(i -> NO_PURL.equals(i.gaps())).count();
		return 0 == j ? "" : "; " + j + PURL_SUFFIX;
	}
}
