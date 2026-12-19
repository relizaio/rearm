/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceRangeExtent;
import io.reliza.model.ReleaseReferenceScopeState;
import io.reliza.model.ReleaseReferenceSourceKind;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceSupersession;
import io.reliza.model.ReleaseReferenceTargetMode;
import io.reliza.model.ReleaseReferenceType;

/**
 * The schema type {@code ReleaseReference} (TPF-306, design 3.8), served by property name. It carries light release
 * and component rows of its own, not {@code Release} and {@code Component} objects, so no field resolver of those
 * types runs for a link (D13). {@code scope} is null on every mutation answer and on an archived link. A branch link
 * (TPF-352) carries {@code sourceKind} BRANCH, {@code sourceBranch} and {@code minLifecycle}; its {@code source} is
 * the release it resolves to now, null while none has reached {@code minLifecycle} and on an archived link.
 * {@code supersession} and {@code supersededBy} are set on a live DESCRIBES link only (design 3.4).
 */
public record ReleaseReferenceView(UUID uuid, UUID org, ReleaseReferenceType type, ReleaseReferenceStatus status,
		String note, ZonedDateTime createdDate, UUID createdBy, ZonedDateTime archivedDate, UUID archivedBy,
		Release source, ReleaseReferenceSourceKind sourceKind, Branch sourceBranch,
		ReleaseReferenceMinLifecycle minLifecycle, Component sourceComponent, Component targetComponent,
		ReleaseReferenceTargetMode targetMode, Release targetRelease, String targetRange,
		ReleaseReferenceRangeExtent rangeExtent, Scope scope, ReleaseReferenceSupersession supersession,
		Release supersededBy) {

	/** The schema type {@code ReleaseReferenceRelease}: a release as a link shows it. */
	public record Release(UUID uuid, String version, ReleaseLifecycle lifecycle, ZonedDateTime createdDate) {}

	/**
	 * The schema type {@code ReleaseReferenceComponent}: a component or product as a link shows it, with its
	 * SPECIFICATION and COMPLIANCE_DOCUMENT identifiers as they are now (empty when it has none).
	 */
	public record Component(UUID uuid, String name, ComponentType type, StatusEnum status,
			List<RearmIdentifier> documentIdentifiers) {}

	/** The schema type {@code ReleaseReferenceBranch}: a branch or feature set as a link shows it (TPF-352). */
	public record Branch(UUID uuid, String name, BranchType type, StatusEnum status) {}

	/** The schema type {@code ReleaseReferenceScope}: the releases a live link reaches now. */
	public record Scope(ReleaseReferenceScopeState state, int tested, int total, int noOrder, List<Release> releases) {}
}
