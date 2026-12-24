/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * What a person or a CLASSIFICATION rule declared a component to be (FDAW-20 3.8): a development tool (DEV), left
 * out of a release SBOM export or score unless includeDevClassifiedComponents is true, and out of the SBOM of TEA
 * publications and FDA packages whatever the request asks; the VDR (also a package's VDR part) and the
 * single-artifact download list them; or shipped code (RUNTIME). Stored by name.
 *
 * <p>If ReARM cannot read or apply the classifications, nothing is left out and the server logs an error (FDAW-385): a
 * JSON export that was not asked to include these components then carries the property
 * {@code reliza:export:devClassificationUnavailable} (one that was asked to include them carries no such record), a TEA
 * publication is refused, and an FDA package draft built that way cannot be finalized until a rebuild can read and
 * apply them.
 */
public enum ComponentClassification {
	DEV, RUNTIME
}
