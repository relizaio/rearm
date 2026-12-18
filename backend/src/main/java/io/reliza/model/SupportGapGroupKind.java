/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * How the components of one gap group got (or lack) a fact (FDAW-22 3.2). The four filled kinds are the
 * sources; WITHDRAWN is END_OF_SUPPORT's own bucket; MISSING_DEV and MISSING split what is missing.
 */
public enum SupportGapGroupKind {
	RULE, BULK, MANUAL, STATED, WITHDRAWN, MISSING_DEV, MISSING;

	/** Whether the kind is one of the filled sources. */
	public boolean isSource() {
		return this == RULE || this == BULK || this == MANUAL || this == STATED;
	}
}
