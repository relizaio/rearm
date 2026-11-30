/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.Optional;
import java.util.UUID;

import io.reliza.model.ComponentData;
import io.reliza.model.OrganizationData;

/**
 * The Pro side of the package retention guard (task FDAW-12): the organisation's retention lock and the
 * question whether a component or an organisation holds a package version without a recorded zip download that
 * lists all its acts. Absent in CE, where {@link PackageRetentionGuard} locks nothing and refuses nothing.
 */
public interface PackageRetentionHook {

	/** Takes the organisation's retention lock, exclusive, for the rest of the caller's transaction. */
	void lock(UUID org);

	/** The refusal of an archive of {@code cd}, or empty; takes no lock. */
	Optional<PackageRetentionGuard.Refusal> ofComponent(ComponentData cd);

	/** The refusal of an archive of {@code od}, or empty; takes no lock. */
	Optional<PackageRetentionGuard.Refusal> ofOrganization(OrganizationData od);
}
