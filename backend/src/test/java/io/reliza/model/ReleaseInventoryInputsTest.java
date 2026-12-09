/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * SAFE-3 q13, REQ-319 (a): the release inventory inputs compare as sets, a null list equals an
 * empty one, each of the four inputs counts on its own, and a row that is not stored yet counts as
 * changed only when it carries an input.
 */
class ReleaseInventoryInputsTest {

	private static final UUID A1 = UUID.randomUUID();
	private static final UUID A2 = UUID.randomUUID();
	private static final UUID D1 = UUID.randomUUID();
	private static final UUID D2 = UUID.randomUUID();
	private static final UUID P1 = UUID.randomUUID();
	private static final UUID SCE = UUID.randomUUID();

	private static ReleaseData base() {
		ReleaseData rd = new ReleaseData();
		rd.setArtifacts(new LinkedList<>(List.of(A1, A2)));
		rd.setInboundDeliverables(new LinkedList<>(List.of(D1)));
		rd.setParentReleases(new LinkedList<>(List.of(ParentRelease.minimalParentReleaseFactory(P1, D1, D2))));
		rd.setSourceCodeEntry(SCE);
		return rd;
	}

	@Test
	void nullListsReadAsEmptyAndEqualEmptyLists() {
		ReleaseData nulls = new ReleaseData();
		// inboundDeliverables is not set to null: its getter copies the list and has never
		// tolerated a null field, so no stored release carries one
		nulls.setArtifacts(null);
		nulls.setParentReleases(null);
		ReleaseData empties = new ReleaseData();
		empties.setArtifacts(new LinkedList<>());
		empties.setInboundDeliverables(new LinkedList<>());
		empties.setParentReleases(new LinkedList<>());

		ReleaseInventoryInputs ofNulls = ReleaseInventoryInputs.of(nulls);
		assertTrue(ofNulls.artifacts().isEmpty());
		assertTrue(ofNulls.inboundDeliverables().isEmpty());
		assertTrue(ofNulls.parentReleases().isEmpty());
		assertEquals(ofNulls, ReleaseInventoryInputs.of(empties));
		assertFalse(ofNulls.changedFrom(ReleaseInventoryInputs.of(empties)));
		assertFalse(ReleaseInventoryInputs.of(empties).changedFrom(ofNulls));
	}

	@Test
	void listOrderIsIgnored() {
		ReleaseData reordered = base();
		reordered.setArtifacts(new LinkedList<>(List.of(A2, A1)));
		reordered.setParentReleases(new LinkedList<>(List.of(ParentRelease.minimalParentReleaseFactory(P1, D2, D1))));
		assertFalse(ReleaseInventoryInputs.of(reordered).changedFrom(ReleaseInventoryInputs.of(base())));
	}

	@Test
	void eachInputChangedAloneCounts() {
		ReleaseInventoryInputs before = ReleaseInventoryInputs.of(base());

		ReleaseData artifactRemoved = base();
		artifactRemoved.setArtifacts(new LinkedList<>(List.of(A1)));
		assertTrue(ReleaseInventoryInputs.of(artifactRemoved).changedFrom(before));

		ReleaseData inboundAdded = base();
		inboundAdded.setInboundDeliverables(new LinkedList<>(List.of(D1, D2)));
		assertTrue(ReleaseInventoryInputs.of(inboundAdded).changedFrom(before));

		ReleaseData parentRemoved = base();
		parentRemoved.setParentReleases(new LinkedList<>());
		assertTrue(ReleaseInventoryInputs.of(parentRemoved).changedFrom(before));

		ReleaseData sceChanged = base();
		sceChanged.setSourceCodeEntry(UUID.randomUUID());
		assertTrue(ReleaseInventoryInputs.of(sceChanged).changedFrom(before));

		ReleaseData sceCleared = base();
		sceCleared.setSourceCodeEntry(null);
		assertTrue(ReleaseInventoryInputs.of(sceCleared).changedFrom(before));
	}

	@Test
	void aParentReleaseWhoseDeliverablesChangeCounts() {
		ReleaseData changed = base();
		changed.setParentReleases(new LinkedList<>(List.of(ParentRelease.minimalParentReleaseFactory(P1, D1))));
		assertTrue(ReleaseInventoryInputs.of(changed).changedFrom(ReleaseInventoryInputs.of(base())));
	}

	@Test
	void aParentWithNullDeliverablesEqualsOneWithNone() {
		ReleaseData nullDeliverables = new ReleaseData();
		ParentRelease pr = new ParentRelease();
		pr.setRelease(P1);
		pr.setDeliverables(null);
		nullDeliverables.setParentReleases(new LinkedList<>(List.of(pr)));
		ReleaseData noDeliverables = new ReleaseData();
		noDeliverables.setParentReleases(new LinkedList<>(List.of(ParentRelease.minimalParentReleaseFactory(P1))));
		assertFalse(ReleaseInventoryInputs.of(nullDeliverables).changedFrom(ReleaseInventoryInputs.of(noDeliverables)));
	}

	@Test
	void aNewRowCountsAsChangedOnlyWithAnInput() {
		assertFalse(ReleaseInventoryInputs.of(new ReleaseData()).changedFrom(null));
		assertTrue(ReleaseInventoryInputs.of(base()).changedFrom(null));

		ReleaseData onlyInbound = new ReleaseData();
		onlyInbound.setInboundDeliverables(new LinkedList<>(List.of(D1)));
		assertTrue(ReleaseInventoryInputs.of(onlyInbound).changedFrom(null));

		ReleaseData onlyParent = new ReleaseData();
		onlyParent.setParentReleases(new LinkedList<>(List.of(ParentRelease.minimalParentReleaseFactory(P1))));
		assertTrue(ReleaseInventoryInputs.of(onlyParent).changedFrom(null));

		ReleaseData onlySce = new ReleaseData();
		onlySce.setSourceCodeEntry(SCE);
		assertTrue(ReleaseInventoryInputs.of(onlySce).changedFrom(null));
	}

	@Test
	void theValueIsACopyThatLaterChangesToTheSourceDoNotReach() {
		// the artifact list and the ParentRelease objects are returned by reference from ReleaseData
		ReleaseData rd = base();
		ReleaseInventoryInputs captured = ReleaseInventoryInputs.of(rd);
		rd.getArtifacts().add(UUID.randomUUID());
		rd.getParentReleases().get(0).setDeliverables(new ArrayList<>(List.of(D1)));
		assertEquals(ReleaseInventoryInputs.of(base()), captured);
		assertTrue(ReleaseInventoryInputs.of(rd).changedFrom(captured));
	}
}
