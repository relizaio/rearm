/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.exceptions;

import io.reliza.common.LogSafe;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;

/**
 * A client sent an identifier of a constrained type (SPECIFICATION, COMPLIANCE_DOCUMENT) whose value
 * is not in the type's closed list. Thrown by {@code IdentifierVocabularyInstrumentation} before the
 * field's data fetcher runs, and answered by {@code GraphQLExceptionHandlers.handleIdentifierValueRefused}
 * as BAD_REQUEST with this message, nothing logged.
 *
 * <p>The message is {@code <path>: unknown <TYPE> identifier value '<value>'; expected one of <V1>, <V2>, ...}:
 * the path is made of schema argument and field names and list indexes; the value is the caller's own,
 * rendered through {@link LogSafe#text} (bounded, printable ASCII only); the list is public. Unlike
 * {@link InvalidInputException}, whose contract is that the value sent never appears, this message
 * names the value so the caller can find the row to fix.
 *
 * <p>Unchecked and without a cause.
 */
public class IdentifierValueRefusedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public IdentifierValueRefusedException(String path, RearmIdentifierType type, String value) {
		super(message(path, type, value));
	}

	static String message(String path, RearmIdentifierType type, String value) {
		return path + ": unknown " + type.name() + " identifier value '" + LogSafe.text(value)
				+ "'; expected one of " + String.join(", ", RearmIdentifier.allowedValues(type));
	}
}
