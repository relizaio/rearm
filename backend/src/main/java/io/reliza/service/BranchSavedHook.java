/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.UUID;

/**
 * Told when a branch record is saved. {@link BranchService} calls it from {@code saveBranch}, the one place every
 * write of a branch record passes, right after the save. Optional: without an implementation the call is skipped.
 */
public interface BranchSavedHook {

	/**
	 * Called after a branch record was saved, inside the saving transaction. Must not throw. The component and the
	 * organization are those of the saved record. Work that reads or writes other records belongs after the commit.
	 */
	void onBranchSaved(UUID branch, UUID component, UUID org);
}
