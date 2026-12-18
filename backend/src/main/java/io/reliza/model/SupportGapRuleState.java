/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/** The state of the rule that wrote a gap group, read now (FDAW-22 3.3 item 5). */
public enum SupportGapRuleState {
	CURRENT, APPLYING, OLDER_VERSION, DISABLED
}
