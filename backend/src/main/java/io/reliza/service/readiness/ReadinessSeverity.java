/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

/** Whether an open readiness row refuses Finalize (MUST_FIX) or only informs (REVIEW) (FDAW-16 3.2). */
public enum ReadinessSeverity {
	MUST_FIX, REVIEW
}
