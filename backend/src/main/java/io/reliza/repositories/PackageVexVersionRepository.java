/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import io.reliza.model.PackageVexVersion;
import io.reliza.model.PackageVexVersionId;

/**
 * The immutable package VEX versions (FDAW-276, D-3). A plain {@link Repository}, so it offers an insert and reads
 * only: no removal and no bulk update exist on it.
 */
public interface PackageVexVersionRepository extends Repository<PackageVexVersion, PackageVexVersionId> {

	/** An INSERT by the {@code Persistable} rule; a second write of one key fails on the primary key. */
	PackageVexVersion save(PackageVexVersion v);

	/** The newest version of a serial, or empty. */
	@Query("select v from PackageVexVersion v where v.uuid = :uuid and v.version = "
			+ "(select max(w.version) from PackageVexVersion w where w.uuid = :uuid)")
	Optional<PackageVexVersion> latest(@Param("uuid") UUID uuid);

	/** Every version of a serial, oldest first. */
	@Query("select v from PackageVexVersion v where v.uuid = :uuid order by v.version")
	List<PackageVexVersion> versionsOf(@Param("uuid") UUID uuid);
}
