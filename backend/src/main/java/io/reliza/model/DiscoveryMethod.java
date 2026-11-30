/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/** How the manufacturer learned of the finding (FDA premarket guidance V.A.4(b)). */
public enum DiscoveryMethod {
	SBOM_ANALYSIS,
	SECURITY_TESTING,
	SUPPLIER_NOTIFICATION,
	EXTERNAL_REPORT,
	INTERNAL_REVIEW
}
