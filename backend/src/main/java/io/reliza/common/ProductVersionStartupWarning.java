/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import java.util.Optional;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * FDAW-155: logs one WARN line when the server starts without REARM_PRODUCT_VERSION, so a
 * deployment that omits it is visible. Generated documents then name ReARM without a version
 * ({@link Utils#rearmProductVersion()}). The line names only the variable, never a value, and does
 * not stop startup. Nothing else reads this class.
 */
@Slf4j
@Component
public class ProductVersionStartupWarning {

	static final String WARNING = "REARM_PRODUCT_VERSION is not set: generated documents will say "
			+ "\"ReARM (version not known)\" and name only the backend build. Set it to the ReARM version "
			+ "of this deployment (the Pro chart sets it from appVersion).";

	@EventListener(ApplicationReadyEvent.class)
	public void warnIfProductVersionUnset() {
		warningFor(Utils.rearmProductVersion()).ifPresent(log::warn);
	}

	/** The warning when the product version is unset or blank, else empty. */
	static Optional<String> warningFor(String productVersion) {
		return null == Utils.rearmProductVersion(productVersion) ? Optional.of(WARNING) : Optional.empty();
	}
}
