/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * How a release is created. {@code STANDARD} is every existing caller, and behaves as release creation always
 * has. {@code INGESTED} is a release taken in from an upstream supplier (TPF-182, design 3.8): its integrity
 * checks, component lock, action guards, version assignment, base variant, audit and artifact collection are
 * kept; the component's and the organization's triggers, the release-created notification, product
 * auto-integration and the two follow refreshes are not run, and the creation's one save may carry the
 * release's line order.
 */
public enum ReleaseCreationMode {
	STANDARD,
	INGESTED
}
