/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;

import io.reliza.model.OverlayProvenance;
import io.reliza.model.SbomComponentOverlay;

/**
 * The current overlays of component keys (FDAW-15 3.1, 3.2): at most one row per key and provenance (V107's
 * unique key), so a key may hold a MANUAL row and a RULE row (FDAW-20 3.1 item 1). Every single-row finder
 * names the provenance.
 */
public interface SbomComponentOverlayRepository extends CrudRepository<SbomComponentOverlay, UUID> {

	Optional<SbomComponentOverlay> findByOrgAndCanonicalPurlAndProvenance(UUID org, String canonicalPurl,
			OverlayProvenance provenance);

	/** Both provenances of the keys; the caller groups them by provenance, never by position. */
	List<SbomComponentOverlay> findByOrgAndCanonicalPurlIn(UUID org, Collection<String> canonicalPurls);

	List<SbomComponentOverlay> findByOrgAndCanonicalPurlInAndProvenance(UUID org, Collection<String> canonicalPurls,
			OverlayProvenance provenance);

	/**
	 * The keys of the organization's RULE rows that name a rule (FDAW-20 3.5 drain (b)): {@code ruleUuids}
	 * contains the JSON array the caller builds from the uuid, a bound parameter.
	 */
	@Query(value = "SELECT canonical_purl FROM rearm.sbom_component_overlays WHERE org = :org AND provenance = 'RULE'"
			+ " AND record_data->'ruleUuids' @> CAST(:json AS jsonb)", nativeQuery = true)
	List<String> findRuleRowKeysNaming(@Param("org") UUID org, @Param("json") String ruleUuidsJson);

	/** The organization's vendored descriptions of a stored name, newest first, at most 20 (FDAW-15 3.7). */
	@Query(value = "SELECT * FROM rearm.sbom_component_overlays WHERE org = :org AND kind = 'VENDORED'"
			+ " AND record_data->>'name' = :name ORDER BY last_updated_date DESC LIMIT 20", nativeQuery = true)
	List<SbomComponentOverlay> findVendoredByOrgAndName(@Param("org") UUID org, @Param("name") String name);

	/**
	 * The keys of {@code keys} that are the organization's own vendored keys (FDAW-151 3.2a): a live overlay row
	 * of kind {@code VENDORED} (a), or a component row no artifact references (b, a born row). Org-scoped in
	 * both branches; the audit is not read. The caller drops keys without the minted form first.
	 */
	@Query(value = """
			SELECT DISTINCT k.canonical_purl FROM (
			  SELECT o.canonical_purl FROM rearm.sbom_component_overlays o
			  WHERE o.org = :org AND o.kind = 'VENDORED' AND o.canonical_purl IN (:keys)
			  UNION
			  SELECT c.canonical_purl FROM rearm.sbom_components c
			  WHERE c.org = :org AND c.canonical_purl IN (:keys)
			    AND NOT EXISTS (SELECT 1 FROM rearm.artifact_sbom_components x WHERE x.sbom_component_uuid = c.uuid)
			) AS k
			""", nativeQuery = true)
	List<String> findMintedKeys(@Param("org") UUID org, @Param("keys") Collection<String> keys);

	/**
	 * Take the transaction lock that serializes the writers of one key; released when the transaction ends.
	 * Two-key form, {@code lockNamespace} = {@code AdvisoryLockKey.SBOM_COMPONENT_KEY_WRITE}, {@code orgAndKey}
	 * = {@code org|key}.
	 */
	@Query(
		value = """
			SELECT 1 FROM (
			  SELECT pg_advisory_xact_lock(:lockNamespace, hashtext(:orgAndKey))
			) AS locked
			""",
		nativeQuery = true)
	Integer lockKey(@Param("lockNamespace") int lockNamespace, @Param("orgAndKey") String orgAndKey);

	/** Whether any overlay row of the organization, of either provenance, carries classification DEV (FDAW-280 3.4). */
	@Query(value = "SELECT EXISTS (SELECT 1 FROM rearm.sbom_component_overlays WHERE org = :org"
			+ " AND record_data->>'classification' = 'DEV')", nativeQuery = true)
	boolean existsDevClassifiedByOrg(@Param("org") UUID org);

	/**
	 * Whether any overlay row of the organization can change a CSV or EXCEL row (FDAW-315): a row holding a licence
	 * (only a MANUAL row does) or a VENDORED row (it keys a keyless node's purl). Supplier and description are not
	 * table columns.
	 */
	@Query(value = "SELECT EXISTS (SELECT 1 FROM rearm.sbom_component_overlays WHERE org = :org"
			+ " AND (record_data->>'licence' IS NOT NULL OR kind = 'VENDORED'))", nativeQuery = true)
	boolean existsTableValueByOrg(@Param("org") UUID org);
}
