/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.List;

import org.springframework.stereotype.Component;

import io.reliza.model.ComponentData.DeviceSupportWindow;
import io.reliza.model.ComponentData.MedicalProfile;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;

/** Row 13 of FDAW-16 3.5: the device's end-of-support and end-of-life dates are both declared. REVIEW. */
@Component
public class DeviceDatesRule implements ReadinessRule {

	public static final String ID = "DEVICE_DATES";
	public static final String LABEL = "Device support dates";
	public static final String NOT_DECLARED_TEXT =
			"Device end-of-support and end-of-life dates are not both declared";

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
		return 130;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		MedicalProfile profile = ctx.component().getMedicalProfile();
		DeviceSupportWindow w = null == profile ? null : profile.getDeviceSupportWindow();
		if (null == w || null == w.getEos() || null == w.getEol()) {
			return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 1, null, NOT_DECLARED_TEXT,
					null, List.of(), false);
		}
		return new ReadinessRow(ID, ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null, LABEL + ": Pass", null,
				List.of(), false);
	}
}
