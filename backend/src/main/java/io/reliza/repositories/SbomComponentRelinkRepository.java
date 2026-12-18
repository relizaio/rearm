/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;

import io.reliza.model.SbomComponentRelink;

/**
 * The re-link records of canonical repoints (FDAW-266 3.1 items 3 to 6, built as FDAW-275). Every read here takes
 * the relink organisation (3.1 item 3a): canonical texts are equal across organisations, so no read is by text or
 * uuid alone.
 */
public interface SbomComponentRelinkRepository extends CrudRepository<SbomComponentRelink, UUID> {

	/**
	 * The pair's record, written once by the first repoint that meets the pair (3.1 item 3). The outcomes start at
	 * {@code NONE} and the revisions at null; the caller sets them in the same transaction.
	 *
	 * @return 1 when this call wrote the row, 0 when the pair already had one (a later meeting: the re-check)
	 */
	@Modifying
	@Query(value = """
			INSERT INTO rearm.sbom_component_relinks (uuid, org, old_component_uuid, old_canonical_purl,
			  new_component_uuid, new_canonical_purl, canonical_form_version, support_outcome, overlay_outcome,
			  created_date, last_updated_date)
			VALUES (:uuid, :org, :oldUuid, :oldCanonical, :newUuid, :newCanonical, :formVersion, 'NONE', 'NONE',
			  :now, :now)
			ON CONFLICT (org, old_component_uuid, new_component_uuid) DO NOTHING
			""", nativeQuery = true)
	int insertIfAbsent(@Param("uuid") UUID uuid, @Param("org") UUID org, @Param("oldUuid") UUID oldUuid,
			@Param("oldCanonical") String oldCanonical, @Param("newUuid") UUID newUuid,
			@Param("newCanonical") String newCanonical, @Param("formVersion") int formVersion,
			@Param("now") ZonedDateTime now);

	Optional<SbomComponentRelink> findByOrgAndOldComponentUuidAndNewComponentUuid(UUID org, UUID oldComponentUuid,
			UUID newComponentUuid);

	List<SbomComponentRelink> findByOrgAndOldComponentUuid(UUID org, UUID oldComponentUuid);

	List<SbomComponentRelink> findByOrgAndOldCanonicalPurl(UUID org, String oldCanonicalPurl);

	/** One member of an old row's target set, before the caller corrects and groups it. */
	interface TargetRow {
		String getPurl();
		/** True for a relink row's {@code new_canonical_purl}, false for a mapping's {@code exact_purl}. */
		Boolean getRelinked();
	}

	/**
	 * The old row's target set (3.1 item 4 (b)) in one statement: the distinct {@code exact_purl} of every mapping of
	 * the organisation onto the old row, and the {@code new_canonical_purl} of every relink row of the organisation
	 * naming it. One statement, so a concurrent repoint of another artifact of the old row (which moves its mapping
	 * and inserts its relink row in one transaction) is seen on one side or the other, never on neither.
	 */
	@Query(value = """
			SELECT a.exact_purl AS purl, false AS relinked FROM rearm.artifact_sbom_components a
			WHERE a.org = :org AND a.sbom_component_uuid = :oldUuid
			UNION
			SELECT r.new_canonical_purl AS purl, true AS relinked FROM rearm.sbom_component_relinks r
			WHERE r.org = :org AND r.old_component_uuid = :oldUuid
			""", nativeQuery = true)
	List<TargetRow> findTargetSet(@Param("org") UUID org, @Param("oldUuid") UUID oldUuid);

	/** An orphaned support row of the organisation, for the detector and the one-off run (3.1 items 5 and 6). */
	interface OrphanedSupportRow {
		UUID getComponentUuid();
		String getCanonicalPurl();
		String getName();
		String getVersion();
		Integer getRevision();
		String getPayload();
	}

	/**
	 * The organisation's support rows whose component row (of the same organisation) no mapping of the organisation
	 * references and no synthetic bucket carries: the GC clause's orphans, read per organisation (3.1 item 5).
	 */
	@Query(value = """
			SELECT sc.uuid AS componentUuid, sc.canonical_purl AS canonicalPurl, sc.record_data->>'name' AS name,
			  sc.record_data->>'version' AS version, s.revision AS revision, s.support_data::text AS payload
			FROM rearm.sbom_component_support s
			JOIN rearm.sbom_components sc ON sc.uuid = s.sbom_component_uuid
			WHERE s.org = :org AND sc.org = :org AND sc.synthetic_bucket_index IS NULL
			  AND NOT EXISTS (SELECT 1 FROM rearm.artifact_sbom_components a
			                  WHERE a.org = :org AND a.sbom_component_uuid = sc.uuid)
			""", nativeQuery = true)
	List<OrphanedSupportRow> findOrphanedSupportRows(@Param("org") UUID org);

	/** An orphaned MANUAL COMPONENT overlay of the organisation (3.1 item 5). */
	interface OrphanedOverlayRow {
		String getCanonicalPurl();
		Integer getRevision();
	}

	/**
	 * The organisation's MANUAL COMPONENT overlays whose canonical has no component row of the organisation mapped
	 * from any artifact of the organisation (3.1 item 5).
	 */
	@Query(value = """
			SELECT o.canonical_purl AS canonicalPurl, o.revision AS revision
			FROM rearm.sbom_component_overlays o
			WHERE o.org = :org AND o.provenance = 'MANUAL' AND o.kind = 'COMPONENT'
			  AND NOT EXISTS (SELECT 1 FROM rearm.sbom_components sc
			                  JOIN rearm.artifact_sbom_components a
			                    ON a.sbom_component_uuid = sc.uuid AND a.org = :org
			                  WHERE sc.org = :org AND sc.canonical_purl = o.canonical_purl)
			""", nativeQuery = true)
	List<OrphanedOverlayRow> findOrphanedManualOverlays(@Param("org") UUID org);

	/**
	 * The organisations that hold an orphaned support row or MANUAL COMPONENT overlay, as the two reads above define
	 * them, so the one-off run and the detector work one organisation at a time (3.1 item 6).
	 */
	@Query(value = """
			SELECT s.org FROM rearm.sbom_component_support s
			JOIN rearm.sbom_components sc ON sc.uuid = s.sbom_component_uuid AND sc.org = s.org
			WHERE sc.synthetic_bucket_index IS NULL
			  AND NOT EXISTS (SELECT 1 FROM rearm.artifact_sbom_components a
			                  WHERE a.org = s.org AND a.sbom_component_uuid = sc.uuid)
			UNION
			SELECT o.org FROM rearm.sbom_component_overlays o
			WHERE o.provenance = 'MANUAL' AND o.kind = 'COMPONENT'
			  AND NOT EXISTS (SELECT 1 FROM rearm.sbom_components sc
			                  JOIN rearm.artifact_sbom_components a
			                    ON a.sbom_component_uuid = sc.uuid AND a.org = o.org
			                  WHERE sc.org = o.org AND sc.canonical_purl = o.canonical_purl)
			""", nativeQuery = true)
	List<UUID> findOrgsWithOrphanedFacts();

	/** The distinct {@code exact_purl} of the organisation's mappings onto one component row. */
	@Query(value = """
			SELECT DISTINCT a.exact_purl FROM rearm.artifact_sbom_components a
			WHERE a.org = :org AND a.sbom_component_uuid = :componentUuid
			""", nativeQuery = true)
	List<String> findMappedExactPurls(@Param("org") UUID org, @Param("componentUuid") UUID componentUuid);
}
