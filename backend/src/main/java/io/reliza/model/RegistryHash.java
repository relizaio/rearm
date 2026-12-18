/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.UUID;

import org.hibernate.annotations.Type;

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One package registry hash lookup (FDAW-168 3.3; table {@code registry_hashes}, V115). Instance-wide: no
 * organization and no requester, the fact is public. Written by {@code RegistryHashService} (enqueue, reset) and
 * {@code RegistryHashFetcher} (each lookup's outcome) with plain statements, read through
 * {@code RegistryHashRepository}.
 */
@Entity
@Table(schema = ModelProperties.DB_SCHEMA, name = "registry_hashes")
public class RegistryHash implements Serializable {
	private static final long serialVersionUID = 20261201L;

	@Id
	private UUID uuid;

	@Column(name = "lookup_key", nullable = false)
	private String lookupKey;

	@Column(nullable = false)
	private String ecosystem;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private RegistryHashState state;

	@Column(nullable = false)
	private int attempts;

	@Column(name = "next_attempt_at", nullable = false)
	private ZonedDateTime nextAttemptAt;

	@Type(JsonBinaryType.class)
	@Column(name = "record_data", columnDefinition = ModelProperties.JSONB, nullable = false)
	private RegistryHashData recordData = RegistryHashData.empty();

	@Column(name = "created_date", nullable = false)
	private ZonedDateTime createdDate;

	@Column(name = "last_updated_date", nullable = false)
	private ZonedDateTime lastUpdatedDate;

	public UUID getUuid() { return uuid; }
	public String getLookupKey() { return lookupKey; }
	public String getEcosystem() { return ecosystem; }
	public RegistryHashState getState() { return state; }
	public int getAttempts() { return attempts; }
	public ZonedDateTime getNextAttemptAt() { return nextAttemptAt; }
	public RegistryHashData getRecordData() { return recordData; }
	public ZonedDateTime getCreatedDate() { return createdDate; }
	public ZonedDateTime getLastUpdatedDate() { return lastUpdatedDate; }
}
