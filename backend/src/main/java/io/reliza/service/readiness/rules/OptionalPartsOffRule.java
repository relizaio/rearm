/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.List;

import org.springframework.stereotype.Component;

import io.reliza.model.ComponentData.ComponentType;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;

/**
 * Row 14 of FDAW-16 3.5 (FDAW-76 C4): optional parts a device's package does not hold. REVIEW. The FAIL row lists
 * each part and why (FDAW-172 3.2); there are at most three optional parts, so the list is never cut.
 */
@Component
public class OptionalPartsOffRule implements ReadinessRule {

	public static final String ID = "OPTIONAL_PARTS_OFF";
	public static final String LABEL = "Optional parts";
	/** Item detail (FDAW-172 3.2) of an optional part the build holds no record of: a build made before the part existed. */
	public static final String NOT_IN_BUILD = "this build has no record of it; rebuild the draft";
	/** Item detail (FDAW-172 3.2) of an optional part left out by the package settings. */
	public static final String EXCLUDED_BY_SETTINGS = "excluded by the package settings";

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
		return 140;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		int k = ctx.optionalPartsOff();
		if (ComponentType.PRODUCT == ctx.component().getType() && k > 0) {
			String text = 1 == k ? "1 optional part is not in this package" : k + " optional parts are not in this package";
			return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, k, null, text, null,
					ctx.optionalPartsOffItems(), false);
		}
		return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null, LABEL + ": Pass", null,
				List.of(), false);
	}
}
