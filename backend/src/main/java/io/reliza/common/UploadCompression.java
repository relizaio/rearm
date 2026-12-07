/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

/**
 * How the multipart part bound to an artifact's {@code file} was packed for transfer (task TPF-281, decision D1): the
 * Java twin of the GraphQL enum {@code UploadCompression} of {@code ArtifactInput.fileCompression}. It describes the
 * transfer only; the stored artifact is always the original file and carries no trace of it.
 */
public enum UploadCompression {
	/** The part is the file itself (also what an absent or null field means). */
	NONE,
	/** The part is the file as one gzip stream (RFC 1952, one member); the server unpacks it before any reader. */
	GZIP;

	/**
	 * The value an artifact map carries under {@link CommonVariables#FILE_COMPRESSION_FIELD}, as decoded JSON (a
	 * string) or as coerced GraphQL input (a string or this enum). Null for an absent, null or unknown value; an
	 * unknown value marks nothing (GraphQL validation refuses it before anything executes).
	 */
	public static UploadCompression parse(Object raw) {
		if (raw instanceof UploadCompression uc) return uc;
		if (raw instanceof String s) {
			for (UploadCompression uc : values()) {
				if (uc.name().equals(s)) return uc;
			}
		}
		return null;
	}
}
