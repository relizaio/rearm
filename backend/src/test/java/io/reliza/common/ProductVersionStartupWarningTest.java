/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/** FDAW-155 T-4: the backend's startup warning when REARM_PRODUCT_VERSION is not set. */
class ProductVersionStartupWarningTest {

	private static final String TEXT = "REARM_PRODUCT_VERSION is not set: generated documents will say "
			+ "\"ReARM (version not known)\" and name only the backend build. Set it to the ReARM version "
			+ "of this deployment (the Pro chart sets it from appVersion).";

	@Test
	void unsetVersionWarnsWithTheFixedText() {
		assertEquals(Optional.of(TEXT), ProductVersionStartupWarning.warningFor(null));
	}

	@Test
	void blankVersionWarnsWithTheFixedText() {
		assertEquals(Optional.of(TEXT), ProductVersionStartupWarning.warningFor("  "));
	}

	@Test
	void setVersionWarnsNothing() {
		assertTrue(ProductVersionStartupWarning.warningFor("26.11.59").isEmpty());
	}
}
