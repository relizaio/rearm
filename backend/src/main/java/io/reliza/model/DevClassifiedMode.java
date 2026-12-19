/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * What the export seam does with the components the organization classified DEV (FDAW-280 3.3): leave them out of
 * the merged release SBOM (the default, and the only mode TEA publications and FDA packages ask for; a failed
 * overlay read applies neither and serves every node) or list them because the release SBOM export asked to
 * include them.
 */
public enum DevClassifiedMode {
	/** Remove the DEV-classified nodes and record how many in {@code reliza:export:devClassifiedExcluded}. */
	LEAVE_OUT,
	/** Keep every node and record how many are DEV-classified in {@code reliza:export:devClassifiedIncluded}. */
	INCLUDE
}
