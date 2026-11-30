/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

/**
 * Mutation-testing gap of the window of a branch that holds ingested releases (TPF-193, design 3.5.1, functional F-7):
 * the line-ordered rows first, then the rows of the existing statement that are not among them, the union cut to the
 * limit, and not cut without one (no limit, a limit of zero or less, or one the union does not exceed).
 */
class SharedReleaseServiceFillWindowTest {

	private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
	private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
	private static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000000c");
	private static final UUID D = UUID.fromString("00000000-0000-0000-0000-00000000000d");

	private static List<UUID> fill(List<UUID> ordered, List<UUID> byCreation, Integer limit) {
		return SharedReleaseService.fillWindow(ordered, byCreation, Function.identity(), limit);
	}

	@Test
	void theLineOrderedRowsComeFirstAndEachRowOnce() {
		assertEquals(List.of(A, B, C, D), fill(List.of(A, B), List.of(B, C, A, D), null));
		assertEquals(List.of(A, B), fill(List.of(A, B), List.of(), null));
		assertEquals(List.of(C, D), fill(List.of(), List.of(C, D), null));
	}

	@Test
	void theUnionIsCutToTheLimitOnlyWhenItExceedsIt() {
		assertEquals(List.of(A, B), fill(List.of(A, B), List.of(C, D), 2), "the line-ordered rows fill the window");
		assertEquals(List.of(A, B, C), fill(List.of(A, B), List.of(C, D), 3), "then the others up to the limit");
		assertEquals(List.of(A, B, C, D), fill(List.of(A, B), List.of(C, D), 4), "a window the union exactly fills");
		assertEquals(List.of(A, B, C, D), fill(List.of(A, B), List.of(C, D), 5));
	}

	@Test
	void aWindowOfOneRowIsOneRowWhicheverListHoldsIt() {
		assertEquals(List.of(A), fill(List.of(A), List.of(B, C), 1), "the line-ordered row, not the newest by creation");
		assertEquals(List.of(B), fill(List.of(), List.of(B, C), 1), "no line-ordered row: the first of the others");
	}

	@Test
	void noLimitOrOneOfZeroOrLessCutsNothing() {
		assertEquals(List.of(A, B, C, D), fill(List.of(A, B), List.of(C, D), null));
		assertEquals(List.of(A, B, C, D), fill(List.of(A, B), List.of(C, D), 0), "a limit of zero is no limit");
		assertEquals(List.of(A, B, C, D), fill(List.of(A, B), List.of(C, D), -1));
	}
}
