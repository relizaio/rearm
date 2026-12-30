/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * FDAW-356: a stored instant as the value of a GraphQL {@code DateTime} field. OffsetDateTime, never Instant: the
 * DateTime scalar (extended-scalars 22.0) does not serialise Instant. Truncated to milliseconds, never rounded, and
 * always UTC, so the wire text ends in Z and its first 10 and 16 characters are the stored value's (the UI slices
 * them).
 */
public final class WireInstants {

	private WireInstants() {}

	/** An ISO-8601 instant text; null for null, a blank text or one that is not an instant (never an error on the wire). */
	public static OffsetDateTime utc(String stored) {
		if (null == stored || stored.isBlank()) return null;
		try {
			return utc(Instant.parse(stored));
		} catch (DateTimeParseException e) {
			return null;
		}
	}

	/** The same instant in UTC, whatever the zone of {@code at}; null stays null. */
	public static OffsetDateTime utc(ZonedDateTime at) {
		return null == at ? null : utc(at.toInstant());
	}

	private static OffsetDateTime utc(Instant at) {
		return at.truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC);
	}
}
