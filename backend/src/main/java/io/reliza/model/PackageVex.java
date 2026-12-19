/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

/**
 * The package VEX head of one (release, SBOM recipe name, VEX variant) (FDAW-276, FDAW-266 3.3 D-3): its uuid is
 * the document serial of every package VEX part of that triple; {@code latestVersion} and {@code lastUpdatedDate}
 * move when a build allocates a new version. {@link #isNew()} answers true until the row is persisted or loaded, so
 * a new head is always an INSERT (the UNIQUE triple refuses a second head) and an advance updates the head that was
 * loaded. Its only writer is {@code PackageVexService}, under the release's lease.
 */
@Entity
@Table(schema = ModelProperties.DB_SCHEMA, name = "package_vexes")
public class PackageVex implements Serializable, Persistable<UUID> {
	private static final long serialVersionUID = 20261208L;

	@Id
	private UUID uuid;

	@Column(nullable = false)
	private UUID org;

	@Column(nullable = false)
	private UUID release;

	@Column(nullable = false)
	private String recipe;

	@Column(nullable = false)
	private String variant;

	@Column(name = "latest_version", nullable = false)
	private int latestVersion;

	@Column(nullable = false)
	private ZonedDateTime createdDate = ZonedDateTime.now();

	@Column(nullable = false)
	private ZonedDateTime lastUpdatedDate = ZonedDateTime.now();

	@Transient
	private transient boolean fresh = true;

	/** For JPA only. */
	protected PackageVex() {}

	/** A new head; saved as an INSERT. */
	public PackageVex(UUID uuid, UUID org, UUID release, String recipe, String variant, int latestVersion) {
		this.uuid = uuid;
		this.org = org;
		this.release = release;
		this.recipe = recipe;
		this.variant = variant;
		this.latestVersion = latestVersion;
	}

	@PostLoad
	@PostPersist
	void markStored() {
		this.fresh = false;
	}

	@Override
	public UUID getId() {
		return uuid;
	}

	@Override
	public boolean isNew() {
		return fresh;
	}

	/** An advance of a loaded head to a new latest version. */
	public void advance(int version) {
		this.latestVersion = version;
		this.lastUpdatedDate = ZonedDateTime.now();
	}

	public UUID getUuid() {
		return uuid;
	}

	public UUID getOrg() {
		return org;
	}

	public UUID getRelease() {
		return release;
	}

	public String getRecipe() {
		return recipe;
	}

	public String getVariant() {
		return variant;
	}

	public int getLatestVersion() {
		return latestVersion;
	}

	public ZonedDateTime getCreatedDate() {
		return createdDate;
	}

	public ZonedDateTime getLastUpdatedDate() {
		return lastUpdatedDate;
	}
}
