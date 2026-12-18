/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.exceptions;

/**
 * The bytes of a release SBOM pin could not be read as pinned (FDAW-197 3.4): the artifact row is missing, the read
 * failed, the bytes' sha256 is not the pin's, or the row belongs to another organization. The caller maps it to its
 * own text; the cause, when there is one, is kept.
 */
public class PinnedBytesException extends Exception {

	private static final long serialVersionUID = 1L;

	public PinnedBytesException(String message, Throwable cause) {
		super(message, cause);
	}
}
