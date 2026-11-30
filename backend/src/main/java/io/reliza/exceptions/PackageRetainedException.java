/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.exceptions;

/**
 * An archive of a component or an organisation was refused because some package version it holds has no
 * recorded zip download that lists all its acts (task FDAW-12, operator decision O9). Unchecked, as
 * {@link ArtifactRetainedException} is, so the {@code @Transactional} door rolls back whatever it wrote;
 * {@code GraphQLExceptionHandlers} answers it as BAD_REQUEST with the message as it is, the code
 * {@link #ERROR_CODE} and the count. The message is the named text; {@link #countOnly()} is the text for a
 * caller who may archive but not read the versions.
 */
public class PackageRetainedException extends RuntimeException {

	private static final long serialVersionUID = 2026111801L;

	/** The GraphQL error code of this refusal; a client decides by it, never by the text. */
	public static final String ERROR_CODE = "PACKAGE_EXPORT_REQUIRED";

	private final int count;
	private final String countOnly;

	public PackageRetainedException(int count, String named, String countOnly) {
		super(named);
		this.count = count;
		this.countOnly = countOnly;
	}

	/** How many versions block the archive. */
	public int count() {
		return count;
	}

	/** The refusal without the list of versions. */
	public String countOnly() {
		return countOnly;
	}
}
