/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.List;

import org.springframework.stereotype.Component;

import io.reliza.model.VdrAnalysisState;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;

/**
 * Row 20 (FDAW-224 3.4): the package's release has an SBOM in which ReARM's vulnerability scan can match components,
 * and that scan has run, read as the analysis state the package's VDR states ({@code VDR_ANALYSIS_STATE},
 * {@link VdrAnalysisState}). Passes only on COMPLETED. It checks scan presence, not coverage (FDAW-224 R-3, R-6,
 * R-7). Must-fix; no verb (an SBOM upload or a scan fixes it, not a card act). Texts are constants or built from
 * counts only.
 */
@Component
public class VulnSbomNotAnalysedRule implements ReadinessRule {

	public static final String ID = "VULN_SBOM_NOT_ANALYSED";
	public static final String LABEL = "Vulnerability scan ran on an SBOM of each release";
	public static final String PASS_TEXT = LABEL + ": Pass";
	public static final String NO_SBOM_TEXT = "No SBOM is attached to this release or to its component releases, so no"
			+ " vulnerability analysis ran; attach the release's SBOM, then rebuild the draft";
	public static final String NOT_SCANNABLE_TEXT = "No SBOM of this release has a component that ReARM can scan for"
			+ " vulnerabilities (the scan matches components by package URL), so no vulnerability analysis ran; attach an"
			+ " SBOM whose components carry package URLs, then rebuild the draft";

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
		return 200;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		VdrAnalysisState.Derived a = ctx.analysis();
		if (null == a) throw new IllegalStateException("the vulnerability analysis state was not read");
		if (VdrAnalysisState.COMPLETED == a.state()) {
			return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null, PASS_TEXT, null,
					List.of(), false);
		}
		int count = Math.max(1, a.notAnalysedReleases() + a.pendingReleases());
		return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, count, null, failText(a), null,
				List.of(), false);
	}

	static String failText(VdrAnalysisState.Derived a) {
		int t = a.totalReleases();
		if (VdrAnalysisState.PARTIAL == a.state()) {
			int n = a.notAnalysedReleases();
			return n + " of " + t + (t == 1 ? " release" : " releases") + " in this package " + (n == 1 ? "has" : "have")
					+ " no SBOM that ReARM can scan for vulnerabilities, so " + (n == 1 ? "its" : "their")
					+ " components were not analysed; attach an SBOM whose components carry package URLs to "
					+ (n == 1 ? "it" : "each") + ", then rebuild the draft";
		}
		VdrAnalysisState.Reason reason = a.reason();
		if (VdrAnalysisState.Reason.SBOM_NOT_SCANNABLE == reason) return NOT_SCANNABLE_TEXT;
		if (VdrAnalysisState.Reason.SCAN_PENDING == reason) {
			int p = a.pendingReleases();
			return p + " of " + t + (t == 1 ? " release" : " releases") + " in this package "
					+ (p == 1 ? "waits for its" : "wait for their") + " vulnerability scan, a first scan or one whose results"
					+ " ReARM has not read for every package; rebuild the draft after the scan has finished, or ask an"
					+ " administrator of the organization if it does not finish";
		}
		// NO_SBOM, and (defensive) NOT_ANALYSED with a null reason, never derived
		return NO_SBOM_TEXT;
	}
}
