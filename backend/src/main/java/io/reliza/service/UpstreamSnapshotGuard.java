/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import io.reliza.exceptions.IngestedSnapshotException;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.DeliverableData.BelongsToOrganization;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;

/**
 * The seam between the shared services and the ingested snapshot of followed upstream items (ReARM Pro): whether a
 * row is ingested, which components are followed items, and the refusing checks of the read-only guarantee (TPF-182
 * design 3.9, TPF-195 design 3.3).
 * Implemented once in ReARM Pro; ReARM CE has no bean, and every call site holds the guard with
 * {@code @Autowired(required = false)} and skips its check when there is none.
 *
 * <p>Every refusal is an {@link IngestedSnapshotException} with its reason. Every method answers without a read when it
 * is given nothing to check, and every lookup is of the organization it is given.
 */
public interface UpstreamSnapshotGuard {

	/** The identifier types an upstream source owns on an ingested release and a followed item: the four TEA types. */
	Set<RearmIdentifierType> SYNC_OWNED_TYPES = EnumSet.of(RearmIdentifierType.CPE, RearmIdentifierType.TEI,
			RearmIdentifierType.PURL, RearmIdentifierType.COMPLIANCE_DOCUMENT);

	/**
	 * What a release update would change of what the upstream source owns: both versions, both identifier lists (the
	 * new one null when the update leaves the identifiers alone) and the parent releases the update removes.
	 */
	record ReleaseChange(String storedVersion, String newVersion, List<RearmIdentifier> storedIdentifiers,
			List<RearmIdentifier> newIdentifiers, Collection<UUID> removedParents) {}

	/**
	 * What a component update would change of what the upstream source owns on a followed item: both types (the new one
	 * null when the update leaves it alone), the new classification (null: unchanged) and both identifier lists (the new
	 * one null when the update leaves the identifiers alone).
	 */
	record ItemChange(ComponentType storedType, ComponentType newType, BelongsToOrganization newIsInternal,
			List<RearmIdentifier> storedIdentifiers, List<RearmIdentifier> newIdentifiers) {}

	/** Whether the release of the organization has an upstream release row (ingested or adopted by a follow). */
	boolean isIngestedRelease(UUID org, UUID release);

	/** Refuses {@code ARTIFACT_INGESTED} when a file row of the organization names one of {@code artifacts}. */
	void refuseIngestedArtifacts(UUID org, Collection<UUID> artifacts);

	/** Refuses {@code RELEASE_INGESTED} when the release has an upstream release row. */
	void refuseIngestedRelease(UUID org, UUID release);

	/**
	 * When the release has an upstream release row, refuses, tested in this order: {@code VERSION_OWNED_BY_SYNC} when the
	 * new version is not empty and differs from the stored one; {@code IDENTIFIERS_OWNED_BY_SYNC} when the new identifier
	 * list is not null and its identifiers of the four TEA types differ from the stored ones
	 * ({@link #teaIdentifiersDiffer}); {@code COMPONENT_LINK_OWNED_BY_SYNC} when a removed parent release is the
	 * component release of a {@code LINKED} reference row of the release's upstream row.
	 */
	void refuseOwnedReleaseChange(UUID org, UUID release, ReleaseChange change);

	/** Refuses {@code SBOM_LINEAGE_INGESTED} when a file row of the organization names one of the holder artifacts. */
	void refuseLineageOfIngested(UUID org, Collection<UUID> holders);

	/**
	 * When the component is a followed item, refuses {@code ITEM_OWNED_BY_SYNC} when the new classification is
	 * {@code INTERNAL}, when the new type is not null and differs from the stored one, or when the new identifier list is
	 * not null and its identifiers of the four TEA types differ from the stored ones ({@link #teaIdentifiersDiffer}).
	 */
	void refuseOwnedItemChange(UUID org, UUID component, ItemChange change);

	/** Refuses {@code IDENTIFIERS_OWNED_BY_SYNC} when the component is a followed item. */
	void refuseItemReleaseIdentifiers(UUID org, UUID component);

	/**
	 * Of {@code components}, the ones of the organization that are followed items, in one read; refuses nothing. An empty
	 * set without a read when given none (TPF-195 design 3.3, Q-1: the duplicate repair leaves items out of its groups).
	 */
	Set<UUID> itemsAmong(UUID org, Collection<UUID> components);

	/**
	 * Of {@code artifacts}, the ones of the organization a file row names and for which some naming file row has no
	 * source that re-serves its documents (TPF-184, design 3.5 c), in one read; refuses nothing. A missing upstream
	 * release row or source row counts as withheld. The caller decides what is exempt (an analysed SBOM is). An empty
	 * set without a read when given none.
	 */
	Set<UUID> withheldFromPublication(UUID org, Collection<UUID> artifacts);

	/**
	 * Whether the identifiers of the four TEA types differ between two lists, compared as sets of (type, value): null
	 * entries and identifiers of any other type are skipped, order and repetition do not count. A null list counts as
	 * empty.
	 */
	static boolean teaIdentifiersDiffer(List<RearmIdentifier> stored, List<RearmIdentifier> sent) {
		return !teaIdentifierSet(stored).equals(teaIdentifierSet(sent));
	}

	private static Set<List<Object>> teaIdentifierSet(List<RearmIdentifier> identifiers) {
		Set<List<Object>> out = new HashSet<>();
		if (null == identifiers) return out;
		for (RearmIdentifier ri : identifiers) {
			if (null != ri && SYNC_OWNED_TYPES.contains(ri.getIdType())) {
				out.add(Arrays.asList(ri.getIdType(), ri.getIdValue()));
			}
		}
		return out;
	}

	/** Whether {@code sent} changes {@code stored}: not null and not equal to it (a null new value is no change). */
	static boolean changes(Object stored, Object sent) {
		return null != sent && !Objects.equals(stored, sent);
	}
}
