/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.exceptions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;

/**
 * The reasons of a refused release reference (TPF-352, design 3.3; mutation round 1), written out literally: the
 * design lists them in the order the rules run, the four new ones among the old (SOURCE_REQUIRED first,
 * BRANCH_SOURCE_NOT_ALLOWED and LIFECYCLE_NOT_ALLOWED after RANGE_NOT_ALLOWED, BRANCH_ARCHIVED after
 * COMPONENT_ARCHIVED), and the exception keeps its reason, its message and its detail.
 */
class ReleaseReferenceRefusedReasonsTest {

	@Test
	void theReasonsAreInTheOrderOfTheRules() {
		assertEquals(List.of("SOURCE_REQUIRED", "TARGET_REQUIRED", "RANGE_NOT_ALLOWED", "BRANCH_SOURCE_NOT_ALLOWED",
				"LIFECYCLE_NOT_ALLOWED", "NOTE_TOO_LONG", "COMPONENT_ARCHIVED", "BRANCH_ARCHIVED",
				"SOURCE_NOT_A_DOCUMENT", "SAME_COMPONENT", "TARGET_RELEASE_NOT_OF_COMPONENT", "SAME_RELEASE",
				"RANGE_INVALID", "REPLACES_MISMATCH", "DUPLICATE", "LIMIT_REACHED"),
				Arrays.stream(Reason.values()).map(Reason::name).toList());
	}

	@Test
	void theExceptionKeepsItsReasonItsMessageAndItsDetail() {
		ReleaseReferenceRefusedException plain = new ReleaseReferenceRefusedException(Reason.BRANCH_ARCHIVED, "a message");
		assertEquals(Reason.BRANCH_ARCHIVED, plain.getReason());
		assertEquals("a message", plain.getMessage());
		assertNull(plain.getDetail());
		ReleaseReferenceRefusedException detailed = new ReleaseReferenceRefusedException(Reason.RANGE_INVALID, "m", "d");
		assertEquals(Reason.RANGE_INVALID, detailed.getReason());
		assertEquals("m", detailed.getMessage());
		assertEquals("d", detailed.getDetail());
		assertEquals("RELEASE_REFERENCE_REFUSED", ReleaseReferenceRefusedException.ERROR_CODE);
	}
}
