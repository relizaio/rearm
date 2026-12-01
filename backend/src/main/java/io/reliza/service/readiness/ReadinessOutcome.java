/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

/** A readiness row's outcome (FDAW-16 3.2); ERROR is a rule that could not be evaluated, never a PASS. */
public enum ReadinessOutcome {
	PASS, FAIL, ERROR
}
