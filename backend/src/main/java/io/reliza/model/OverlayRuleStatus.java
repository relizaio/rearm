/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/** Whether an overlay rule applies (FDAW-20 3.3). A rule is never deleted, only disabled. Stored by name. */
public enum OverlayRuleStatus {
	ACTIVE,
	DISABLED
}
