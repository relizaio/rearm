/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.model;

/**
 * Why an upstream release does not fit the lines of its item (TPF-183 design 3.5). Shared code: the payload of an
 * UPSTREAM_ALERT carries it and the shared formatters render it.
 */
public enum UpstreamDriftKind {
	/** The version cannot be placed on a line, and the item's settled history has no such version. */
	UNPLACEABLE,
	/** A line goes backwards, or a new line below every settled one starts without older releases. */
	NUMBERING_RESTART,
	/** The item's history now proposes another depth. */
	SHAPE_CHANGE
}
