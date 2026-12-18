/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

import io.reliza.model.RegistryHash;
import io.reliza.model.RegistryHashState;

/**
 * Reads of the package registry hash cache (FDAW-168 3.3). Rows are written with plain statements by
 * {@code RegistryHashService} and {@code RegistryHashFetcher}, never through this repository, and never deleted.
 */
public interface RegistryHashRepository extends Repository<RegistryHash, UUID> {

	Optional<RegistryHash> findById(UUID uuid);

	Optional<RegistryHash> findByLookupKey(String lookupKey);

	List<RegistryHash> findByLookupKeyIn(Collection<String> lookupKeys);

	List<RegistryHash> findByLookupKeyInAndState(Collection<String> lookupKeys, RegistryHashState state);
}
