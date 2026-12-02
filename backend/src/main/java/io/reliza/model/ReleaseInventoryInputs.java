/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * SAFE-3 REQ-319 (a): the fields of a release that its SBOM inventory reads
 * ({@code SbomComponentService.collectBomArtifactUuids} and, for a PRODUCT, its dependencies),
 * as an immutable value. {@code OssReleaseService.saveRelease} takes one from the stored row
 * before its first setter on the entity and one from the record it saves, and requests the
 * release's reconcile when they differ (decision d13).
 *
 * <p>Lists compare as sets (order ignored, a null list equal to an empty one); parent releases
 * compare by {@link ParentRelease} equality (the release and its sorted deliverables). Every
 * value is copied: nothing here refers to the entity, its record map or the {@link ReleaseData}
 * it was built from.
 */
public record ReleaseInventoryInputs(Set<UUID> artifacts, Set<UUID> inboundDeliverables,
		Set<ParentRelease> parentReleases, UUID sourceCodeEntry) {

	public ReleaseInventoryInputs {
		artifacts = uuidSet(artifacts);
		inboundDeliverables = uuidSet(inboundDeliverables);
		parentReleases = parentSet(parentReleases);
	}

	public static ReleaseInventoryInputs of(ReleaseData rd) {
		return new ReleaseInventoryInputs(
				uuidSet(rd.getArtifacts()),
				uuidSet(rd.getInboundDeliverables()),
				parentSet(rd.getParentReleases()),
				rd.getSourceCodeEntry());
	}

	/**
	 * Whether these inputs differ from {@code before}. {@code before} is null for a row that is
	 * not stored yet: then true when any input is present.
	 */
	public boolean changedFrom(ReleaseInventoryInputs before) {
		if (before == null) {
			return !artifacts.isEmpty() || !inboundDeliverables.isEmpty() || !parentReleases.isEmpty()
					|| sourceCodeEntry != null;
		}
		return !this.equals(before);
	}

	private static Set<UUID> uuidSet(Collection<UUID> uuids) {
		if (uuids == null) return Set.of();
		return uuids.stream().filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
	}

	/** Copies each entry, so a later change to the source's ParentRelease objects cannot reach this value. */
	private static Set<ParentRelease> parentSet(Collection<ParentRelease> parents) {
		if (parents == null) return Set.of();
		return parents.stream()
				.filter(p -> p != null && p.getRelease() != null)
				.map(ReleaseInventoryInputs::copyOf)
				.collect(Collectors.toUnmodifiableSet());
	}

	private static ParentRelease copyOf(ParentRelease p) {
		ParentRelease c = new ParentRelease();
		c.setRelease(p.getRelease());
		// a null deliverable list reads as empty (ParentRelease hashes the two differently)
		List<UUID> deliverables = p.getDeliverables() == null ? new ArrayList<>() : new ArrayList<>(p.getDeliverables());
		c.setDeliverables(deliverables);
		return c;
	}
}
