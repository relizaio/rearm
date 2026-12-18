/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.SbomOverlayRule;

/** The overlay rules of organizations (FDAW-20 3.3). Rules are never deleted. */
public interface SbomOverlayRuleRepository extends CrudRepository<SbomOverlayRule, UUID> {

	List<SbomOverlayRule> findByOrgAndStatus(UUID org, OverlayRuleStatus status);

	/** The organisation's rules among {@code uuids} (FDAW-22 3.3 item 5): a uuid of another organisation reads nothing. */
	List<SbomOverlayRule> findByOrgAndUuidIn(UUID org, Collection<UUID> uuids);

	long countByOrgAndStatus(UUID org, OverlayRuleStatus status);

	Optional<SbomOverlayRule> findByOrgAndName(UUID org, String name);

	/** Every rule of the organization, ACTIVE and DISABLED, by name. */
	List<SbomOverlayRule> findByOrgOrderByNameAsc(UUID org);

	/** The organizations holding a pending rule ({@code applied_version < version}), oldest save first. */
	@Query(value = "SELECT org FROM rearm.sbom_overlay_rules WHERE applied_version < version"
			+ " GROUP BY org ORDER BY min(last_updated_date), org LIMIT :lim", nativeQuery = true)
	List<UUID> findPendingOrgs(@Param("lim") int limit);

	/** The pending rules of an organization, oldest save first. */
	@Query("SELECT r FROM SbomOverlayRule r WHERE r.org = :org AND r.appliedVersion < r.version"
			+ " ORDER BY r.lastUpdatedDate, r.uuid")
	List<SbomOverlayRule> findPendingByOrg(@Param("org") UUID org);

	/**
	 * Records that a pass applied {@code version} (FDAW-20 3.3), in place: no version, no audit record. Never
	 * moves {@code applied_version} back, so a slower pass of an older version cannot undo a newer one.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Transactional
	@Query(value = "UPDATE rearm.sbom_overlay_rules SET applied_version = :v WHERE uuid = :u AND applied_version < :v",
			nativeQuery = true)
	int markApplied(@Param("u") UUID uuid, @Param("v") int version);
}
