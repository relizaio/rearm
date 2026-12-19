/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import io.reliza.model.PackageVex;

/**
 * The package VEX heads (FDAW-276, D-3), one per (release, SBOM recipe name, VEX variant). A plain
 * {@link Repository}: a new head is an INSERT by the {@code Persistable} rule, an advance saves the head it loaded,
 * and no removal exists.
 */
public interface PackageVexRepository extends Repository<PackageVex, UUID> {

	PackageVex save(PackageVex h);

	@Query("select h from PackageVex h where h.release = :release and h.recipe = :recipe and h.variant = :variant")
	Optional<PackageVex> findByReleaseRecipeAndVariant(@Param("release") UUID release, @Param("recipe") String recipe,
			@Param("variant") String variant);
}
