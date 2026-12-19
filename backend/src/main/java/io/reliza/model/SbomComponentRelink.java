/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * The re-link record of one (old component row, new component row) pair a canonical repoint met, in one
 * organisation (FDAW-266 3.1 item 3, built as FDAW-275; {@code rearm.sbom_component_relinks} in V115). Inserted
 * once per pair by the first repoint that meets it ({@code SbomComponentRelinkRepository.insertIfAbsent}); later
 * repoints of the pair only re-check it and move the outcomes and revisions here.
 *
 * <p>{@code *SourceRevision} is the old row's support revision ({@link SbomComponentSupport#getRevision()}) or
 * MANUAL overlay revision ({@link SbomComponentOverlay#getRevision()}) as last carried, or as seen at the first
 * meeting when nothing was carried (null: no row). {@code *TargetRevision} is the new row's revision right after
 * the copy wrote it (null: no copy written). No foreign keys: the old row may be collected later, so both
 * canonical texts are stored.
 */
@Entity
@Table(schema = ModelProperties.DB_SCHEMA, name = "sbom_component_relinks")
public class SbomComponentRelink implements Serializable {
	private static final long serialVersionUID = 20261208L;

	@Id
	private UUID uuid;

	@Column(nullable = false)
	private UUID org;

	@Column(name = "old_component_uuid", nullable = false)
	private UUID oldComponentUuid;

	@Column(name = "old_canonical_purl", nullable = false)
	private String oldCanonicalPurl;

	@Column(name = "new_component_uuid", nullable = false)
	private UUID newComponentUuid;

	@Column(name = "new_canonical_purl", nullable = false)
	private String newCanonicalPurl;

	@Column(name = "canonical_form_version", nullable = false)
	private int canonicalFormVersion;

	@Enumerated(EnumType.STRING)
	@Column(name = "support_outcome", nullable = false)
	private RelinkSupportOutcome supportOutcome;

	@Enumerated(EnumType.STRING)
	@Column(name = "overlay_outcome", nullable = false)
	private RelinkOverlayOutcome overlayOutcome;

	@Column(name = "support_source_revision")
	private Integer supportSourceRevision;

	@Column(name = "support_target_revision")
	private Integer supportTargetRevision;

	@Column(name = "overlay_source_revision")
	private Integer overlaySourceRevision;

	@Column(name = "overlay_target_revision")
	private Integer overlayTargetRevision;

	@Column(name = "created_date", nullable = false)
	private ZonedDateTime createdDate;

	@Column(name = "last_updated_date", nullable = false)
	private ZonedDateTime lastUpdatedDate;

	public UUID getUuid() { return uuid; }
	public UUID getOrg() { return org; }
	public UUID getOldComponentUuid() { return oldComponentUuid; }
	public String getOldCanonicalPurl() { return oldCanonicalPurl; }
	public UUID getNewComponentUuid() { return newComponentUuid; }
	public String getNewCanonicalPurl() { return newCanonicalPurl; }
	public int getCanonicalFormVersion() { return canonicalFormVersion; }

	public RelinkSupportOutcome getSupportOutcome() { return supportOutcome; }
	public void setSupportOutcome(RelinkSupportOutcome supportOutcome) { this.supportOutcome = supportOutcome; }

	public RelinkOverlayOutcome getOverlayOutcome() { return overlayOutcome; }
	public void setOverlayOutcome(RelinkOverlayOutcome overlayOutcome) { this.overlayOutcome = overlayOutcome; }

	public Integer getSupportSourceRevision() { return supportSourceRevision; }
	public void setSupportSourceRevision(Integer r) { this.supportSourceRevision = r; }

	public Integer getSupportTargetRevision() { return supportTargetRevision; }
	public void setSupportTargetRevision(Integer r) { this.supportTargetRevision = r; }

	public Integer getOverlaySourceRevision() { return overlaySourceRevision; }
	public void setOverlaySourceRevision(Integer r) { this.overlaySourceRevision = r; }

	public Integer getOverlayTargetRevision() { return overlayTargetRevision; }
	public void setOverlayTargetRevision(Integer r) { this.overlayTargetRevision = r; }

	public ZonedDateTime getCreatedDate() { return createdDate; }

	public ZonedDateTime getLastUpdatedDate() { return lastUpdatedDate; }
	public void setLastUpdatedDate(ZonedDateTime lastUpdatedDate) { this.lastUpdatedDate = lastUpdatedDate; }
}
