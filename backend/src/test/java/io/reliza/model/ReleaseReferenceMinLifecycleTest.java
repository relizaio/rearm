/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ReleaseData.ReleaseLifecycle;

/**
 * The lifecycle of a branch link (TPF-352, design 3.3; T-4503), written out literally: the four values in order, the
 * release lifecycle each stands for, and the default of a link created without one.
 */
class ReleaseReferenceMinLifecycleTest {

	@Test
	void theFourValuesAreInOrder() {
		assertEquals(List.of(ReleaseReferenceMinLifecycle.DRAFT, ReleaseReferenceMinLifecycle.ASSEMBLED,
				ReleaseReferenceMinLifecycle.READY_TO_SHIP, ReleaseReferenceMinLifecycle.GENERAL_AVAILABILITY),
				List.of(ReleaseReferenceMinLifecycle.values()));
	}

	@Test
	void eachStandsForTheReleaseLifecycleOfTheSameName() {
		assertSame(ReleaseLifecycle.DRAFT, ReleaseReferenceMinLifecycle.DRAFT.lifecycle());
		assertSame(ReleaseLifecycle.ASSEMBLED, ReleaseReferenceMinLifecycle.ASSEMBLED.lifecycle());
		assertSame(ReleaseLifecycle.READY_TO_SHIP, ReleaseReferenceMinLifecycle.READY_TO_SHIP.lifecycle());
		assertSame(ReleaseLifecycle.GENERAL_AVAILABILITY, ReleaseReferenceMinLifecycle.GENERAL_AVAILABILITY.lifecycle());
	}

	@Test
	void theDefaultIsAssembled() {
		assertSame(ReleaseReferenceMinLifecycle.ASSEMBLED, ReleaseReferenceMinLifecycle.DEFAULT);
	}

	@Test
	void theKindOfAStoredLinkIsBranchExactlyWhenItNamesABranch() {
		ReleaseReferenceData d = new ReleaseReferenceData();
		assertSame(ReleaseReferenceSourceKind.RELEASE, d.sourceKind());
		d.setSourceRelease(UUID.randomUUID());
		assertSame(ReleaseReferenceSourceKind.RELEASE, d.sourceKind());
		d.setSourceRelease(null);
		d.setSourceBranch(UUID.randomUUID());
		assertSame(ReleaseReferenceSourceKind.BRANCH, d.sourceKind());
		assertEquals(List.of(ReleaseReferenceSourceKind.RELEASE, ReleaseReferenceSourceKind.BRANCH),
				List.of(ReleaseReferenceSourceKind.values()));
	}
}
