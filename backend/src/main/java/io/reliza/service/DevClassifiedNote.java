/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import io.reliza.model.DevClassifiedMode;

/**
 * The About-sheet text of an EXCEL release SBOM export (FDAW-280 3.5): how many nodes the organization classified DEV
 * the workbook leaves out or lists. A server constant plus a number.
 */
public final class DevClassifiedNote {

	static final String LEFT_OUT = "Components your organization classified as Dev (with their nested components) "
			+ "left out of this export: ";
	static final String INCLUDED = "Components your organization classified as Dev (with their nested components) "
			+ "included in this export: ";

	/** FDAW-385: the classification step or the overlay fill failed, so nothing was left out. */
	static final String UNAVAILABLE = "ReARM could not read or apply your organization's component classifications "
			+ "when it made this export: components classified as Dev, if there are any, are listed";

	private DevClassifiedNote() {}

	/** The text for {@code d}: left out or included, with {@code d.nodes()} as a decimal. */
	public static String of(OverlayClassificationExclusion.DevClassified d) {
		return (DevClassifiedMode.INCLUDE == d.mode() ? INCLUDED : LEFT_OUT) + Integer.toString(d.nodes());
	}
}
