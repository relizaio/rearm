/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.tea;

/**
 * The stored bytes of a TEA artifact revision (its content or its signature) cannot be served
 * (FDAW-79, design 3.3). {@link Kind#GONE}: the row or the version's snapshot does not exist, or
 * the registry states the manifest does not exist; answered 410. {@link Kind#UNREADABLE}: any other
 * failure of the read; answered 503. Carries no message and no cause text, so nothing of the
 * failure can reach a response; the ERROR line of {@link TeaArtifactSurfaceService} says what it was.
 */
public class TeaContentUnavailableException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public enum Kind { GONE, UNREADABLE }

	private final Kind kind;

	public TeaContentUnavailableException(Kind kind) {
		super(null, null, false, false);
		this.kind = kind;
	}

	public Kind kind() {
		return kind;
	}
}
