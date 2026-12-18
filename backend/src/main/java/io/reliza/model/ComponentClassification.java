/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * What a person or a CLASSIFICATION rule declared a component to be (FDAW-20 3.8): a development tool (DEV), left
 * out of a release SBOM export or score unless includeDevClassifiedComponents is true, and out of the SBOM of TEA
 * publications and FDA packages whatever the request asks; the VDR (also a package's VDR part) and the
 * single-artifact download list them (if ReARM cannot read the classifications, nothing is left out and the server
 * logs an error); or shipped code (RUNTIME). Stored by name.
 */
public enum ComponentClassification {
	DEV, RUNTIME
}
