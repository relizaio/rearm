/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import io.reliza.model.FindingDim;

/**
 * Finding dimensions (board task #38). INSERT-ONLY: rows are written only by the JDBC batch
 * {@code FindingDimBackfillService.DIM_INSERT_SQL} ({@code ON CONFLICT (org, dim_hash) DO NOTHING}), so the first mint
 * of an {@code (org, dim_hash)} wins and a row is never updated. A plain {@link Repository} with reads only: no save,
 * update or delete exists on it ({@code InsertOnlyRecordsTest} and {@code FindingDimInsertOnlyTest} hold this, the
 * entity's {@code @Immutable} and the INSERT text).
 */
public interface FindingDimRepository extends Repository<FindingDim, UUID> {

	/**
	 * Resolve the dimension rows for a batch of hashes within one org (the second half of the
	 * write-path upsert-then-select). {@code (org, dim_hash)} is the unique natural key so each hash
	 * resolves to exactly one row.
	 */
	@Query("SELECT d FROM FindingDim d WHERE d.org = :org AND d.dimHash IN (:hashes)")
	List<FindingDim> findByOrgAndHashes(@Param("org") UUID org, @Param("hashes") Collection<byte[]> hashes);

	/** The dimensions of these ids (the v3 hydration read). */
	Iterable<FindingDim> findAllById(Iterable<UUID> ids);

	/** One dimension by id. */
	Optional<FindingDim> findById(UUID id);
}
