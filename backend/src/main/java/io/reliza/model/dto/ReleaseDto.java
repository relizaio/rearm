/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.model.ParentRelease;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.ReleaseData.DocumentRef;
import io.reliza.model.ReleaseData.GudidRecord;
import io.reliza.model.ReleaseData.GudidStatus;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public class ReleaseDto {
	@JsonProperty(CommonVariables.UUID_FIELD)
	private UUID uuid;
	@JsonProperty(CommonVariables.VERSION_FIELD)
	private String version;
	@JsonProperty(CommonVariables.STATUS_FIELD)
	private ReleaseStatus status;
	@JsonProperty
	private UUID org;
	@JsonProperty(CommonVariables.COMPONENT_FIELD)
	private UUID component; // data denormalization, branch is still prevalent
	@JsonProperty(CommonVariables.BRANCH_FIELD)
	private UUID branch;
	@JsonProperty(CommonVariables.PARENT_RELEASES_FIELD)
	private List<ParentRelease> parentReleases;
	@JsonProperty(CommonVariables.SOURCE_CODE_ENTRY_FIELD)
	private UUID sourceCodeEntry; // this is like export source code entry, for now we allow only one 
	// own source code entry per releases - hopefully that would be enough
	@JsonProperty(CommonVariables.ARTIFACTS_FIELD)
	private List<UUID> artifacts; // there may be several artifacts per release,
	// i.e. docker image and binary and tgz vs zip
	@JsonProperty(CommonVariables.NOTES_FIELD)
	private String notes;
	@JsonProperty(CommonVariables.ENDPOINT_FIELD)
	private URI endpoint;
	@JsonProperty(CommonVariables.COMMITS_FIELD)
	private List<UUID> commits;
	@JsonProperty(CommonVariables.TICKETS_FIELD)
	private Set<UUID> tickets;
	@JsonProperty(CommonVariables.TAGS_FIELD)
	private List<TagRecord> tags;
	
	@JsonProperty
	private ReleaseLifecycle lifecycle;
	
	@JsonProperty
	private List<RearmIdentifier> identifiers;

	/**
	 * Pointer to the document bytes, for releases of specification components. Carried on the dto
	 * so a document release is created through the one release-creation path, with its locks,
	 * version minting and parent checks, rather than being patched on afterwards.
	 */
	private DocumentRef document;

	/** Version-specific GUDID record (UDI-bearing release). */
	@JsonProperty
	private GudidRecord gudidRecord;
	/** GUDID submission workflow state. */
	@JsonProperty
	private GudidStatus gudidStatus;
	/** Release lifecycle date: the CLE END_OF_SUPPORT projection. See {@code ReleaseData.eos}. */
	@JsonProperty
	private LocalDate eos;
	/** Release lifecycle date: the CLE END_OF_LIFE projection. See {@code ReleaseData.eol}. */
	@JsonProperty
	private LocalDate eol;
	/**
	 * Update-only: explicitly unset eos, distinct from omitting the field (which
	 * leaves it unchanged). Wins over a concurrently-supplied {@code eos} value,
	 * mirroring {@code UpdateComponentDto.clearOwner}.
	 */
	@JsonProperty
	private Boolean clearEos;
	/** Update-only: explicitly unset eol. See {@link #clearEos}. */
	@JsonProperty
	private Boolean clearEol;
	/**
	 * Per-release override of the org FDA assessment narrative. PATCH semantics, and NOT the
	 * clearEos/clearEol shape: omitting the field leaves the stored value alone, and
	 * supplying an EMPTY STRING is a deliberate clear that returns the release to inheriting
	 * the org default.
	 *
	 * <p>A separate clear flag would be the wrong idiom here even though the neighbouring
	 * dates use one. A date has no empty form -- "" is not a LocalDate -- so the flag exists
	 * to express something the value cannot. Prose has one, and the org-level prose fields
	 * already read blank as clear, so a flag would give the same concept two shapes in one
	 * feature.
	 */
	@JsonProperty
	private String fdaAssessmentNarrative;

	/**
	 * Per-release declared licence override (SCORE-39 ADR-1), an SPDX expression. PATCH as the
	 * narrative: omitted leaves the stored value alone, an empty string clears it.
	 */
	@JsonProperty
	private String licenseExpression;

	/**
	 * The version the device shows its user (FDAW-74 3.2). PATCH as the two fields above: null leaves the stored
	 * value alone, a blank value clears it.
	 */
	@JsonProperty
	private String displayedVersion;

	/** System-controlled — set by the orchestrator on release create, immutable thereafter. */
	@JsonProperty
	private String sidComponentName;

	@JsonProperty
	private List<UUID> inboundDeliverables;
	@JsonProperty
	private List<UUID> outboundDeliverables;

	@JsonProperty(CommonVariables.FS_BOM_FIELD)
	private Object fsBom;
	
	public static boolean isAssemblyRequested (ReleaseDto rDto) {
		boolean isAssemblyRequested = false;
		if (null != rDto.getParentReleases()
				|| null != rDto.getSourceCodeEntry()
				|| null != rDto.getCommits()
				|| null != rDto.getInboundDeliverables()
				|| null != rDto.getOutboundDeliverables()
			) isAssemblyRequested = true;
		return isAssemblyRequested;
	}
}
