/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import graphql.GraphQLError;
import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.model.ReleaseReferenceData;
import io.reliza.model.ReleaseReferenceTargetMode;

/**
 * Release references, the refusal and the stored link as plain objects (TPF-306; mutation round): the message and the
 * detail of the exception as given, the error the handler makes of it (type, message, and the extensions in the order
 * code, reason, detail, with no detail key when there is none), and that a range that is blank text is still a range.
 */
class ReleaseReferenceRefusalTest {

	private final GraphQLExceptionHandlers handlers = new GraphQLExceptionHandlers();

	@Test
	void theExceptionKeepsTheMessageAsGivenAndHasNoDetailUnlessOneIsGiven() {
		ReleaseReferenceRefusedException plain = new ReleaseReferenceRefusedException(Reason.DUPLICATE, "a message");
		assertEquals("a message", plain.getMessage());
		assertNull(plain.getDetail());
		assertEquals(Reason.DUPLICATE, plain.getReason());
		ReleaseReferenceRefusedException detailed = new ReleaseReferenceRefusedException(Reason.RANGE_INVALID, "another",
				"NOT_CANONICAL");
		assertEquals("another", detailed.getMessage());
		assertEquals("NOT_CANONICAL", detailed.getDetail());
		assertEquals(Reason.RANGE_INVALID, detailed.getReason());
		assertEquals("RELEASE_REFERENCE_REFUSED", ReleaseReferenceRefusedException.ERROR_CODE);
	}

	@Test
	void aRefusalIsABadRequestWithCodeAndReasonInThatOrderAndNoDetailKeyWithoutADetail() {
		GraphQLError e = handlers.handleReleaseReferenceRefused(new ReleaseReferenceRefusedException(Reason.LIMIT_REACHED,
				"A limit of live links is reached."), null);
		assertEquals("BAD_REQUEST", String.valueOf(e.getErrorType()));
		assertEquals("A limit of live links is reached.", e.getMessage());
		assertEquals(List.of("code", "reason"), List.copyOf(e.getExtensions().keySet()));
		assertEquals("RELEASE_REFERENCE_REFUSED", e.getExtensions().get("code"));
		assertEquals("LIMIT_REACHED", e.getExtensions().get("reason"));
		assertFalse(e.getExtensions().containsKey("detail"));
	}

	@Test
	void aRefusalOfARangeAddsTheDetailLastWhateverTheAlphabet() {
		GraphQLError e = handlers.handleReleaseReferenceRefused(new ReleaseReferenceRefusedException(Reason.RANGE_INVALID,
				"write one canonical vers range", "BOUND_NOT_A_VERSION"), null);
		assertEquals("BAD_REQUEST", String.valueOf(e.getErrorType()));
		assertEquals("write one canonical vers range", e.getMessage());
		assertEquals(List.of("code", "reason", "detail"), List.copyOf(e.getExtensions().keySet()));
		assertEquals(Map.of("code", "RELEASE_REFERENCE_REFUSED", "reason", "RANGE_INVALID", "detail", "BOUND_NOT_A_VERSION"),
				e.getExtensions());
	}

	@Test
	void aRangeThatIsBlankTextIsStillARangeAndOnlyNothingIsAPin() {
		ReleaseReferenceData blank = new ReleaseReferenceData();
		blank.setTargetRange("   ");
		assertTrue(blank.isRange());
		assertEquals(ReleaseReferenceTargetMode.RANGE, blank.targetMode());
		ReleaseReferenceData empty = new ReleaseReferenceData();
		empty.setTargetRange("");
		assertTrue(empty.isRange());
		assertEquals(ReleaseReferenceTargetMode.RANGE, empty.targetMode());
		ReleaseReferenceData none = new ReleaseReferenceData();
		assertFalse(none.isRange());
		assertEquals(ReleaseReferenceTargetMode.PIN, none.targetMode());
	}
}
