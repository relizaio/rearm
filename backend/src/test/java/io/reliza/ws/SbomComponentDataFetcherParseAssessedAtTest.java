/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.reliza.exceptions.RelizaException;

/**
 * FDAW-183 T-1 (architecture round 2, 3.5): parseAssessedAt refuses a value that parses but has no
 * UTC instant with the same text as a malformed one, and adds no year bound.
 */
class SbomComponentDataFetcherParseAssessedAtTest {

	@ParameterizedTest
	@ValueSource(strings = {"+999999999-12-31T23:59:59-18:00", "-999999999-01-01T00:00:00+18:00",
			"2026-13-01T00:00:00Z"})
	void unconvertibleOrMalformedValuesAreRefusedWithTheSameText(String value) {
		RelizaException e = assertThrows(RelizaException.class,
				() -> SbomComponentDataFetcher.parseAssessedAt(value));
		assertEquals("assessedAt must be an RFC-3339 instant, got: " + value, e.getMessage());
	}

	@Test
	void nullAndBlankMeanNotSupplied() throws RelizaException {
		assertNull(SbomComponentDataFetcher.parseAssessedAt(null));
		assertNull(SbomComponentDataFetcher.parseAssessedAt("   "));
	}

	@Test
	void anOffsetIsNormalisedToUtc() throws RelizaException {
		assertEquals(ZonedDateTime.of(2026, 11, 29, 8, 0, 0, 0, ZoneOffset.UTC),
				SbomComponentDataFetcher.parseAssessedAt("2026-11-29T10:00:00+02:00"));
	}

	@Test
	void anExpandedYearThatConvertsIsStillAccepted() throws RelizaException {
		ZonedDateTime z = SbomComponentDataFetcher.parseAssessedAt("+10000-01-01T00:00:00Z");
		assertNotNull(z);
		assertEquals(10000, z.getYear());
	}
}
