/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.model;

/**
 * What an UPSTREAM_ALERT is about (TPF-183 design 3.2): one event type for every alert of the upstream follows, so an
 * organization subscribes to them once, and a kind inside it. Shared code (the formatters read it), so it lives here
 * and not in a saas package.
 */
public enum UpstreamAlertKind {
	/** A sync held releases that do not fit the item's lines: which releases of which items, and the drift of each. */
	DRIFT_HELD,
	/** A sync went on under ADAPT: per item, the drift and the depth before and after, or that the depth is unchanged. */
	DRIFT_ADAPTED,
	/** A sync created a component item for a component a later product release references: names and depths. */
	NEW_COMPONENT,
	/** A source failed its third sync in a row: the source, the count and the typed reason of the last failure. */
	SOURCE_FAILING,
	/** A later SBOM version could not be stored because a member's own copy holds its lineage: which documents. */
	LINEAGE_HELD_ELSEWHERE
}
