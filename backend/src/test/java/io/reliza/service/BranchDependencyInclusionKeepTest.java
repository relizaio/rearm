/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.ChildComponent;

/**
 * TPF-403 T-6022: the keep-stored rule of a dependency list write, without a database. A submitted
 * entry without the setting takes the stored value of the same component (same branch first, else
 * the first stored entry); an explicit value is kept; a component not on the stored list stays null.
 */
class BranchDependencyInclusionKeepTest {

	private static ChildComponent cc(UUID comp, UUID branch, AutoIntegrateInclusion inclusion) {
		return ChildComponent.builder().uuid(comp).branch(branch).status(StatusEnum.TRANSIENT)
				.autoIntegrateInclusion(inclusion).build();
	}

	private static AutoIntegrateInclusion apply(List<ChildComponent> stored, ChildComponent submitted) {
		List<ChildComponent> list = new ArrayList<>(List.of(submitted));
		BranchService.keepStoredAutoIntegrateInclusion(stored, list);
		return list.get(0).getAutoIntegrateInclusion();
	}

	@Test
	void nullOverStoredDisabledGivesDisabled() {
		UUID comp = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		assertEquals(AutoIntegrateInclusion.DISABLED,
				apply(List.of(cc(comp, branch, AutoIntegrateInclusion.DISABLED)), cc(comp, branch, null)));
	}

	@Test
	void enabledOverStoredDisabledGivesEnabled() {
		UUID comp = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		assertEquals(AutoIntegrateInclusion.ENABLED, apply(List.of(cc(comp, branch, AutoIntegrateInclusion.DISABLED)),
				cc(comp, branch, AutoIntegrateInclusion.ENABLED)));
	}

	@Test
	void disabledOverStoredNullGivesDisabled() {
		UUID comp = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		assertEquals(AutoIntegrateInclusion.DISABLED,
				apply(List.of(cc(comp, branch, null)), cc(comp, branch, AutoIntegrateInclusion.DISABLED)));
	}

	@Test
	void nullWithNoStoredEntryOfTheComponentStaysNull() {
		UUID branch = UUID.randomUUID();
		assertNull(apply(List.of(cc(UUID.randomUUID(), branch, AutoIntegrateInclusion.DISABLED)),
				cc(UUID.randomUUID(), branch, null)));
		assertNull(apply(List.of(), cc(UUID.randomUUID(), branch, null)));
	}

	@Test
	void nullOverStoredEntryOfAnotherBranchTakesItsValue() {
		UUID comp = UUID.randomUUID();
		assertEquals(AutoIntegrateInclusion.DISABLED,
				apply(List.of(cc(comp, UUID.randomUUID(), AutoIntegrateInclusion.DISABLED)),
						cc(comp, UUID.randomUUID(), null)));
	}

	@Test
	void twoStoredEntriesOfOneComponentTheSameBranchWins() {
		UUID comp = UUID.randomUUID();
		UUID b1 = UUID.randomUUID();
		UUID b2 = UUID.randomUUID();
		List<ChildComponent> stored = List.of(cc(comp, b1, AutoIntegrateInclusion.ENABLED),
				cc(comp, b2, AutoIntegrateInclusion.DISABLED));
		assertEquals(AutoIntegrateInclusion.DISABLED, apply(stored, cc(comp, b2, null)));
		assertEquals(AutoIntegrateInclusion.ENABLED, apply(stored, cc(comp, b1, null)));
	}

	@Test
	void twoStoredEntriesOfOneComponentNoSameBranchTakesTheFirst() {
		UUID comp = UUID.randomUUID();
		List<ChildComponent> stored = List.of(cc(comp, UUID.randomUUID(), AutoIntegrateInclusion.DISABLED),
				cc(comp, UUID.randomUUID(), AutoIntegrateInclusion.ENABLED));
		assertEquals(AutoIntegrateInclusion.DISABLED, apply(stored, cc(comp, UUID.randomUUID(), null)));
		List<ChildComponent> reversed = List.of(cc(comp, UUID.randomUUID(), AutoIntegrateInclusion.ENABLED),
				cc(comp, UUID.randomUUID(), AutoIntegrateInclusion.DISABLED));
		assertEquals(AutoIntegrateInclusion.ENABLED, apply(reversed, cc(comp, UUID.randomUUID(), null)));
	}

	@Test
	void aSameBranchEntryWithoutValueWinsOverAnotherBranchWithOne() {
		UUID comp = UUID.randomUUID();
		UUID b1 = UUID.randomUUID();
		List<ChildComponent> stored = List.of(cc(comp, UUID.randomUUID(), AutoIntegrateInclusion.DISABLED),
				cc(comp, b1, null));
		assertNull(apply(stored, cc(comp, b1, null)));
	}

	@Test
	void anEntryWithoutABranchTakesTheStoredEntryWithoutABranch() {
		UUID comp = UUID.randomUUID();
		List<ChildComponent> stored = List.of(cc(comp, UUID.randomUUID(), AutoIntegrateInclusion.ENABLED),
				cc(comp, null, AutoIntegrateInclusion.DISABLED));
		assertEquals(AutoIntegrateInclusion.DISABLED, apply(stored, cc(comp, null, null)));
	}

	@Test
	void anEntryAfterOneSentWithAValueStillTakesTheStoredValue() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		List<ChildComponent> submitted = new ArrayList<>(
				List.of(cc(a, branch, AutoIntegrateInclusion.ENABLED), cc(b, branch, null)));
		BranchService.keepStoredAutoIntegrateInclusion(
				List.of(cc(b, branch, AutoIntegrateInclusion.DISABLED)), submitted);
		assertEquals(AutoIntegrateInclusion.ENABLED, submitted.get(0).getAutoIntegrateInclusion());
		assertEquals(AutoIntegrateInclusion.DISABLED, submitted.get(1).getAutoIntegrateInclusion());
	}

	@Test
	void eachSubmittedEntryIsResolvedOnItsOwn() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		List<ChildComponent> stored = List.of(cc(a, branch, AutoIntegrateInclusion.DISABLED), cc(b, branch, null));
		List<ChildComponent> submitted = new ArrayList<>(List.of(cc(a, branch, null), cc(b, branch, null)));
		BranchService.keepStoredAutoIntegrateInclusion(stored, submitted);
		assertEquals(AutoIntegrateInclusion.DISABLED, submitted.get(0).getAutoIntegrateInclusion());
		assertNull(submitted.get(1).getAutoIntegrateInclusion());
	}
}
