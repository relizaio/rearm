/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import graphql.GraphQLContext;
import graphql.scalars.ExtendedScalars;
import graphql.schema.CoercingSerializeException;

/** FDAW-356: the wire value of a stored instant, through the DateTime scalar the schema uses. */
class WireInstantsTest {

	private static String wire(Object value) {
		return (String) ExtendedScalars.DateTime.getCoercing().serialize(value, GraphQLContext.getDefault(),
				Locale.ROOT);
	}

	@Test
	void sixDigitsBecomeThree() {
		OffsetDateTime at = WireInstants.utc("2026-08-01T10:20:30.123456Z");
		assertEquals(OffsetDateTime.of(2026, 8, 1, 10, 20, 30, 123_000_000, ZoneOffset.UTC), at);
		assertEquals("2026-08-01T10:20:30.123Z", wire(at));
	}

	@Test
	void theLastMicrosecondOfADayStaysOnThatDay() {
		OffsetDateTime last = OffsetDateTime.of(2026, 8, 31, 23, 59, 59, 999_000_000, ZoneOffset.UTC);
		OffsetDateTime at = WireInstants.utc("2026-08-31T23:59:59.999999Z");
		assertEquals(last, at);
		assertEquals("2026-08-31T23:59:59.999Z", wire(at));
		assertEquals("2026-08-31", wire(at).substring(0, 10));
		assertEquals(last, WireInstants.utc(ZonedDateTime.of(2026, 8, 31, 23, 59, 59, 999_999_000, ZoneOffset.UTC)));
	}

	@Test
	void wholeSecondsGainThreeZeros() {
		assertEquals("2026-08-01T10:20:30.000Z", wire(WireInstants.utc("2026-08-01T10:20:30Z")));
	}

	@Test
	void aZonedDateIsWrittenInUtc() {
		String text = wire(WireInstants.utc(ZonedDateTime.of(2026, 8, 1, 0, 30, 0, 0, ZoneId.of("Europe/Berlin"))));
		assertTrue(text.endsWith("Z"), text);
		assertEquals("2026-07-31T22:30:00.000Z", text);
	}

	@Test
	void noInstantIsNull() {
		assertNull(WireInstants.utc((String) null));
		assertNull(WireInstants.utc((ZonedDateTime) null));
		assertNull(WireInstants.utc(""));
		assertNull(WireInstants.utc("2026-08-01 10:20 UTC"));
	}

	/** Why the wire type is OffsetDateTime. */
	@Test
	void theScalarRefusesAnInstant() {
		assertThrows(CoercingSerializeException.class, () -> wire(Instant.parse("2026-08-01T10:20:30Z")));
	}
}
