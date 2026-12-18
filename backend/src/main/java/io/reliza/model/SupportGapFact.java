/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/** The three facts of the gap editor (FDAW-22 3.2), in the order the read serves them. */
public enum SupportGapFact {
	/** Has a support assessment: the coverage gauge's attested test. */
	SUPPORT_DATA,
	/** Has an end of support: the end-of-support sweep's skip test, withdrawn rows apart. */
	END_OF_SUPPORT,
	/** Has a supplier held in ReARM: the supplier sweep's skip test (never "a supplier in the SBOM"). */
	SUPPLIER
}
