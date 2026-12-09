/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * Whether FDA premarket is offered to an organization (FDAW-164 3.2): {@code available} on the installation (the
 * deployment property {@code relizaprops.fdaPremarketAvailable}), switched {@code on} by the organization, and
 * {@code offered} when both hold. {@code previewText} is the stamp every package of the kind carries while FDA
 * premarket is a preview; null when it is not one.
 */
public record FdaPremarketSwitch(boolean available, boolean on, boolean offered, String previewText) {

	/** The answer with no gate (CE): nothing available, nothing offered. */
	public static final FdaPremarketSwitch NONE = new FdaPremarketSwitch(false, false, false, null);
}
