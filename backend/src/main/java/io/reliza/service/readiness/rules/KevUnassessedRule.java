/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import org.springframework.stereotype.Component;

import io.reliza.model.KevSource;
import io.reliza.model.VulnAssessmentCheck;
import io.reliza.model.VulnAssessmentCheck.KevCatalogUse;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;

/**
 * Row 15 (FDAW-17 3.5, FDAW-73 3.8, WRITEUP 6.4 "KEV not resolved as not affected"): the organization's KEV catalog
 * is enabled and has synchronized once, and every known exploited line has a complete assessment and a written
 * explanation. Must-fix. Whenever the catalog is not usable the row fails with the catalog's text, whatever the
 * lines hold; its count and items are the KEV unassessed lines in both cases.
 */
@Component
public class KevUnassessedRule implements ReadinessRule {

	public static final String ID = "VULN_KEV_UNASSESSED";
	public static final String LABEL = "Known exploited (KEV) findings are assessed";
	public static final String NO_KEV_TEXT = "No known exploited (KEV) findings";

	/** FDAW-17 3.10 (round 3): no catalog enabled. */
	public static final String NOT_ENABLED_TEXT = "No KEV catalog is enabled for this organization, so the release cannot"
			+ " be checked against one; an organization administrator enables the CISA KEV integration under Organization"
			+ " Settings > Integrations";

	/** FDAW-17 3.10 (round 3): CISA KEV enabled and never synchronized. */
	public static final String NEVER_SYNCED_CISA_TEXT = "The CISA KEV catalog is enabled for this organization but has"
			+ " not been synchronized yet, so the release cannot be checked against it; it synchronizes on a schedule, and"
			+ " at once when an organization administrator turns CISA KEV off and on again under Organization Settings >"
			+ " Integrations. If it does not synchronize then, see Known exploited vulnerabilities catalog on the"
			+ " Regulatory Packages and Submissions page of the ReARM documentation";

	/** FDAW-17 3.10 (round 3): VulnCheck KEV enabled (CISA KEV not) and never synchronized. */
	public static final String NEVER_SYNCED_VULNCHECK_TEXT = "The VulnCheck KEV catalog is enabled for this"
			+ " organization but has not been synchronized yet, so the release cannot be checked against it; it"
			+ " synchronizes on a schedule, and at once when an organization administrator saves the VulnCheck token under"
			+ " Organization Settings > Integrations. If it does not synchronize then, check the token and see Known"
			+ " exploited vulnerabilities catalog on the Regulatory Packages and Submissions page of the ReARM"
			+ " documentation";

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
		return 150;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		KevCatalogUse use = VulnAssessmentCheck.catalogUse(ctx.assessment().catalog());
		VulnAssessmentCheck.Result r = VulnAssessmentRows.resultOf(ctx);
		int n = r.kevUnassessed().size();
		boolean fails = KevCatalogUse.USABLE != use || 0 < n;
		String text;
		if (KevCatalogUse.NOT_ENABLED == use) text = NOT_ENABLED_TEXT;
		else if (KevCatalogUse.NEVER_SYNCED == use) text = neverSyncedText(ctx.assessment().catalog().get().source());
		else if (0 < n) {
			text = (1 == n ? "1 known exploited (KEV) finding has" : n + " known exploited (KEV) findings have")
					+ " no complete assessment and explanation" + VulnAssessmentRows.gapCounts(r.kevUnassessed())
					+ VulnAssessmentRows.purlSuffix(r.kevUnassessed());
		} else if (0 == r.kevFindings()) text = NO_KEV_TEXT;
		else if (1 == r.kevFindings()) text = "The 1 known exploited (KEV) finding is assessed and explained";
		else text = "All " + r.kevFindings() + " known exploited (KEV) findings are assessed and explained";
		return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, fails ? ReadinessOutcome.FAIL : ReadinessOutcome.PASS, n,
				null, text, fails ? VulnAssessmentRows.verbOf(r.kevUnassessed()) : null,
				VulnAssessmentRows.itemsOf(r.kevUnassessed(), null), VulnAssessmentRows.truncated(r.kevUnassessed()));
	}

	static String neverSyncedText(KevSource source) {
		return KevSource.CISA == source ? NEVER_SYNCED_CISA_TEXT : NEVER_SYNCED_VULNCHECK_TEXT;
	}
}
