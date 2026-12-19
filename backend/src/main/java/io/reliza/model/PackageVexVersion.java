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
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

/**
 * One immutable version of a package VEX (FDAW-276, FDAW-266 3.3 D-3): the serial, the version, the normalised
 * content digest the next build compares with, the release SBOM pin it describes ({@code sbomSerial} and
 * {@code sbomVersion} both null for none), and the artifact, artifact version and ORIGINAL_FILE sha256 of the first
 * package part that carried it, whose bytes every later part of this version repeats. Built through one constructor
 * and never changed: {@link #isNew()} answers true until the row is persisted or loaded, so a save always inserts
 * and a second save of one (uuid, version) fails on the primary key.
 */
@Entity
@Immutable
@IdClass(PackageVexVersionId.class)
@Table(schema = ModelProperties.DB_SCHEMA, name = "package_vex_versions")
public class PackageVexVersion implements Serializable, Persistable<PackageVexVersionId> {
	private static final long serialVersionUID = 20261208L;

	@Id
	private UUID uuid;

	@Id
	private int version;

	@Column(nullable = false)
	private UUID org;

	@Column(nullable = false)
	private UUID release;

	@Column(name = "content_digest", nullable = false)
	private String contentDigest;

	@Column(name = "sbom_serial")
	private UUID sbomSerial;

	@Column(name = "sbom_version")
	private Integer sbomVersion;

	@Column(nullable = false)
	private UUID artifact;

	@Column(name = "artifact_version")
	private String artifactVersion;

	@Column(nullable = false)
	private String sha256;

	@Column(nullable = false)
	private ZonedDateTime createdDate;

	@Column
	private UUID createdBy;

	@Transient
	private transient boolean fresh = true;

	/** For JPA only. */
	protected PackageVexVersion() {}

	/** The one way to build a version. */
	public PackageVexVersion(UUID uuid, int version, UUID org, UUID release, String contentDigest, UUID sbomSerial,
			Integer sbomVersion, UUID artifact, String artifactVersion, String sha256, UUID createdBy) {
		this.uuid = uuid;
		this.version = version;
		this.org = org;
		this.release = release;
		this.contentDigest = contentDigest;
		this.sbomSerial = sbomSerial;
		this.sbomVersion = sbomVersion;
		this.artifact = artifact;
		this.artifactVersion = artifactVersion;
		this.sha256 = sha256;
		this.createdDate = ZonedDateTime.now();
		this.createdBy = createdBy;
	}

	@PostLoad
	@PostPersist
	void markStored() {
		this.fresh = false;
	}

	@Override
	public PackageVexVersionId getId() {
		return new PackageVexVersionId(uuid, version);
	}

	@Override
	public boolean isNew() {
		return fresh;
	}

	public UUID getUuid() {
		return uuid;
	}

	public int getVersion() {
		return version;
	}

	public UUID getOrg() {
		return org;
	}

	public UUID getRelease() {
		return release;
	}

	public String getContentDigest() {
		return contentDigest;
	}

	public UUID getSbomSerial() {
		return sbomSerial;
	}

	public Integer getSbomVersion() {
		return sbomVersion;
	}

	public UUID getArtifact() {
		return artifact;
	}

	public String getArtifactVersion() {
		return artifactVersion;
	}

	public String getSha256() {
		return sha256;
	}

	public ZonedDateTime getCreatedDate() {
		return createdDate;
	}

	public UUID getCreatedBy() {
		return createdBy;
	}
}
