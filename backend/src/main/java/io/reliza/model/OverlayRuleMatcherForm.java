/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/** How an overlay rule selects component keys (FDAW-20 3.3); every form matches every version. */
public enum OverlayRuleMatcherForm {
	/** The purl type. */
	TYPE,
	/** The purl type and namespace. */
	NAMESPACE,
	/** The purl type, optional namespace and name. */
	NAME
}
