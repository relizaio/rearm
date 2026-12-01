/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.UUID;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ReleaseData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;

/**
 * Inbound import for one artifact type: an uploaded artifact of {@link #type()} with a file is
 * parsed into proposals once it is stored. {@link ArtifactImportRegistry} selects the handler by
 * type for both upload paths (addArtifactManual and addArtifactProgrammatic).
 * {@link VexImportService} is the first implementation.
 */
public interface ArtifactImportHandler {

	ArtifactType type();

	/**
	 * Refuses an upload the import could never run on, for example a release with no SBOM
	 * inventory to match against. Called before the artifact is stored, so a refusal leaves no
	 * orphan file.
	 */
	void verifyPreconditions(ReleaseData rd) throws RelizaException;

	/**
	 * Runs the import for a stored artifact and returns its outcome; the registry saves it on
	 * the artifact. Implementations run in their own transaction (REQUIRES_NEW) so a failed
	 * import cannot roll back the upload that called it. {@code artDto} carries the resolved
	 * generic import controls ({@code importScope}, {@code importMode},
	 * {@code userIssuerClassOverride}).
	 *
	 * <p>{@code authority} is the calling credential's, built at the upload entry point after its
	 * own authorization passed (SAFE-1 REQ-100). The handler decides effect with it: a proposal takes
	 * effect on import only when the authority holds Finding Analysis write at its target, otherwise
	 * it stages (REQ-102). {@code origin} carries the binding and the issuer class it implies
	 * (REQ-104); {@code wu} is attribution only.
	 */
	ImportSummary dispatch(UUID artifactUuid, ArtifactDto artDto, ReleaseData rd, ImportOrigin origin,
			byte[] content, ImportAuthority authority, WhoUpdated wu) throws RelizaException;

	/**
	 * True when, in a programmatic upload call that also attaches a BOM, this type's dispatch must
	 * wait until every part of the call has committed, so that the import reads the release's
	 * committed reconcile marker and does not match its previous inventory (SAFE-3 REQ-301). False:
	 * the dispatch runs inside its part, as before.
	 */
	default boolean dispatchAfterInventoryCommit() {
		return false;
	}
}
