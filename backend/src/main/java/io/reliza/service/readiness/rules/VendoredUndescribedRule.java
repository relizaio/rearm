/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.List;

import org.springframework.stereotype.Component;

import io.reliza.model.BuildCheck;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;
import io.reliza.service.readiness.ReadinessVerbs;

/**
 * Row 11 of FDAW-16 3.5 (F-1, 3.5a): of the u components without an identifier in the pinned SBOM, d = min(u, c)
 * may be described as vendored and m = u - d cannot be described in ReARM. The verb only when there is something it
 * lists; text M names where the fix is made. Either count null throws.
 */
@Component
public class VendoredUndescribedRule implements ReadinessRule {

	public static final String ID = "VENDORED_UNDESCRIBED";
	public static final String LABEL = "Vendored code described";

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
		return 110;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		BuildCheck check = ctx.check();
		if (null == check || null == check.unidentifiedComponents() || null == check.describableComponents()) {
			throw new IllegalStateException("the build's check has no component counts");
		}
		int u = check.unidentifiedComponents();
		int c = check.describableComponents();
		if (0 == u) {
			return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null, LABEL + ": Pass",
					null, List.of(), false);
		}
		int d = Math.min(u, c);
		int m = u - d;
		String text = d > 0 && m > 0 ? textD(d) + "; " + textM(m) : d > 0 ? textD(d) : textM(m);
		return new ReadinessRow(ID, ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, u, null, text,
				d > 0 ? ReadinessVerbs.DESCRIBE_VENDORED : null, List.of(), false);
	}

	/** Text D: the components a description in ReARM can fix. */
	static String textD(int d) {
		return 1 == d ? "1 component without an identifier is not described"
				: d + " components without an identifier are not described";
	}

	/** Text M: the components no verb of ReARM reaches, and where they are corrected. */
	static String textM(int m) {
		return (1 == m ? "1 component without an identifier cannot" : m + " components without an identifier cannot")
				+ " be described in ReARM (for example a file or data entry, or an entry without a usable name);"
				+ " correct the SBOM uploaded to the release, or to the component release that carries the entry";
	}
}
