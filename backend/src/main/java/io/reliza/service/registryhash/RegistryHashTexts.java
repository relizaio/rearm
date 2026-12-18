/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

/**
 * The fixed sentences of the registry hash lookups (FDAW-168 3.7): one {@code detail} per state of
 * {@code RegistryHashLookup}, and the refusals of the settings and the lookup mutation. Never text a registry sent.
 */
public final class RegistryHashTexts {

	private RegistryHashTexts() {}

	/** The state names of the GraphQL enum {@code RegistryHashState}: the stored ones plus three read-only ones. */
	public static final String NOT_APPLICABLE = "NOT_APPLICABLE";
	public static final String OFF = "OFF";
	public static final String NOT_REQUESTED = "NOT_REQUESTED";

	public static final String NOT_AVAILABLE = "Package registry lookups are not available on this installation";
	public static final String TOO_MANY_PATTERNS = "At most 100 skip patterns are allowed";
	public static final String BLANK_PATTERN = "A skip pattern is blank";
	public static final String LONG_PATTERN = "A skip pattern is longer than 256 characters";
	public static final String CONTROL_PATTERN = "A skip pattern holds a control or format character";

	/** The {@code detail} of a state name. */
	public static String detail(String state) {
		return switch (state) {
			case OFF -> "Package registry lookups are off for this organization or not available on this installation";
			case NOT_APPLICABLE -> "Not looked up: the component is not an npm, PyPI or Maven package from the public"
					+ " registry, or a skip pattern of the organization matches it";
			case NOT_REQUESTED -> "Not looked up yet";
			case "PENDING" -> "Waiting to be looked up in the package registry";
			case "FOUND" -> "Found in the package registry; rebuild the draft to add it to the SBOM";
			case "NOT_FOUND" -> "The package registry does not serve this name and version";
			case "AMBIGUOUS" -> "The registry publishes several files for this version and the SBOM does not say"
					+ " which one was used";
			case "TOO_LARGE" -> "The registry's answer or file is larger than the lookup reads";
			case "MISMATCH" -> "The file the registry served did not match the digest it publishes; the hash is not"
					+ " used";
			case "FAILED" -> "The lookup did not complete; it is tried again later";
			default -> throw new IllegalArgumentException("no detail for " + state);
		};
	}
}
