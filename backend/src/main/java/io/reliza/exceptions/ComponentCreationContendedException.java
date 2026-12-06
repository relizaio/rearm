/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.exceptions;

/**
 * A component could not be auto-created because another request held the creation lock of the
 * same name or repository path for longer than the bounded wait (TPF-275 3.3.3). Nothing is wrong
 * with the request; asking again succeeds. The lock failure is kept as the cause for the log.
 */
public class ComponentCreationContendedException extends RelizaException {

	private static final long serialVersionUID = 1L;

	public ComponentCreationContendedException(String message, Throwable cause) {
		super(message);
		initCause(cause);
	}
}
