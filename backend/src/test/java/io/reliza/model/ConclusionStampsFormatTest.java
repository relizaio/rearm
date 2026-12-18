/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;

/**
 * FDAW-220 T-1: {@link ConclusionStamps#format} writes the UTC instant with exactly six fraction digits and Z,
 * truncated, never rounded, and {@link Instant#parse} reads it back; {@link ConclusionStamps#personOf} names the actor,
 * else a MANUAL write's user, else nobody.
 */
class ConclusionStampsFormatTest {

	private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-0000000000d2");
	private static final UUID KEY = UUID.fromString("00000000-0000-0000-0000-0000000000e1");

	@Test
	void theStampIsUtcWithSixFractionDigitsTruncated() {
		ZonedDateTime at = ZonedDateTime.of(2026, 12, 3, 12, 15, 30, 123_456_999, ZoneOffset.ofHours(2));
		String s = ConclusionStamps.format(at);
		assertEquals("2026-12-03T10:15:30.123456Z", s);
		assertEquals(Instant.parse("2026-12-03T10:15:30.123456Z"), Instant.parse(s));
		// whole seconds still print six digits
		assertEquals("2026-12-03T10:15:30.000000Z",
				ConclusionStamps.format(ZonedDateTime.of(2026, 12, 3, 10, 15, 30, 0, ZoneOffset.UTC)));
		assertNull(ConclusionStamps.format(null));
	}

	@Test
	void thePersonIsTheActorThenTheManualUserThenNobody() {
		WhoUpdated manualWithActor = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, USER, "10.0.0.1").withActor(ACTOR);
		assertEquals(new ConcludedBy(ACTOR, null), ConclusionStamps.personOf(manualWithActor));
		WhoUpdated apiWithActor = WhoUpdated.getApiWhoUpdated(KEY, "10.0.0.1").withActor(ACTOR);
		assertEquals(new ConcludedBy(ACTOR, null), ConclusionStamps.personOf(apiWithActor));
		assertEquals(new ConcludedBy(USER, null),
				ConclusionStamps.personOf(WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, USER, "10.0.0.1")));
		assertNull(ConclusionStamps.personOf(WhoUpdated.getApiWhoUpdated(KEY, "10.0.0.1")));
		assertNull(ConclusionStamps.personOf(WhoUpdated.getAutoWhoUpdated()));
		assertNull(ConclusionStamps.personOf(WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, null, null)));
		assertNull(ConclusionStamps.personOf(null));
	}
}
