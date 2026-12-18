/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import io.reliza.common.Utils;
import io.reliza.common.VendoredIdentifier;
import io.reliza.exceptions.PinnedBytesException;
import io.reliza.model.ArtifactData;
import io.reliza.model.PackagePart;
import io.reliza.model.ReleaseSbomRef;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The check of a release SBOM pin, shared by the package's CHECK_REPORT part and the release's FDA check (FDAW-197
 * 3.4): the pinned bytes read as stored and checked against the pin, the injector's counts on them, and the check
 * report body both write. Reads only.
 */
@Slf4j
@Service
public class ReleaseSbomChecks {

	/** The version of the check report body {@link #checkReportBody} writes. */
	public static final int CHECK_REPORT_VERSION = 1;

	@Autowired
	private ArtifactService artifactService;

	@Autowired
	private SharedArtifactService sharedArtifactService;

	/**
	 * The pinned release SBOM's bytes as stored, read the way the composer's pin read-back reads the row; throws when
	 * the row is missing, the read fails, or the bytes' sha256 is not the pin's.
	 */
	public byte[] pinnedBytes(ReleaseSbomRef pin) throws PinnedBytesException {
		return pinnedBytes(pin, null);
	}

	/**
	 * As {@link #pinnedBytes(ReleaseSbomRef)}, and also throws, before any byte is read, when the artifact row's
	 * organization is not {@code expectedOrg} (null: not checked).
	 */
	public byte[] pinnedBytes(ReleaseSbomRef pin, UUID expectedOrg) throws PinnedBytesException {
		return pinnedBytesOf(artifactService, sharedArtifactService, pin, expectedOrg);
	}

	/**
	 * The read behind {@link #pinnedBytes(ReleaseSbomRef, UUID)} over the given services, for a caller that holds its
	 * own (the CHECK_REPORT generator).
	 */
	public static byte[] pinnedBytesOf(ArtifactService artifactService, SharedArtifactService sharedArtifactService,
			ReleaseSbomRef pin, UUID expectedOrg) throws PinnedBytesException {
		Optional<ArtifactData> row = artifactService.getArtifactDataByVersion(pin.artifact(), pin.version());
		if (row.isEmpty()) {
			log.warn("{}: the pinned release SBOM {} v{} has no row", PackagePart.CHECK_REPORT, pin.artifact(),
					pin.version());
			throw new PinnedBytesException("the pinned release SBOM has no row", null);
		}
		if (null != expectedOrg && !expectedOrg.equals(row.get().getOrg())) {
			log.error("{}: the pinned release SBOM {} v{} is not of the organization {}", PackagePart.CHECK_REPORT,
					pin.artifact(), pin.version(), expectedOrg);
			throw new PinnedBytesException("the pinned release SBOM is of another organization", null);
		}
		byte[] bytes;
		try {
			ResponseEntity<byte[]> response = sharedArtifactService.downloadRawArtifact(row.get()).block();
			bytes = null == response ? null : response.getBody();
		} catch (Exception e) {
			log.error("{}: reading the pinned release SBOM {} v{} failed", PackagePart.CHECK_REPORT, pin.artifact(),
					pin.version(), e);
			throw new PinnedBytesException("reading the pinned release SBOM failed", e);
		}
		if (null == bytes || null == pin.sha256() || !pin.sha256().equalsIgnoreCase(Utils.bytesToHexSha256(bytes))) {
			log.warn("{}: the bytes of the pinned release SBOM {} v{} are not the pin's", PackagePart.CHECK_REPORT,
					pin.artifact(), pin.version());
			throw new PinnedBytesException("the bytes of the pinned release SBOM are not the pin's", null);
		}
		return bytes;
	}

	/** The injector's stamp on the pinned bytes' metadata; null when absent or not an integer. */
	public static Integer unidentifiedOf(JsonNode document) {
		for (JsonNode p : document.path("metadata").path("properties")) {
			if (SupportBomInjector.PROP_UNIDENTIFIED.equals(p.path("name").asString(null))) {
				try {
					return Integer.valueOf(p.path("value").asString(""));
				} catch (NumberFormatException e) {
					return null;
				}
			}
		}
		return null;
	}

	/** Row 11's c: the overlay's nodes that may be described as vendored, counted as nodes, not keys. */
	public static int describableOf(UUID org, JsonNode document) {
		return (int) OverlayBomInjector.overlayNodes(document).stream()
				.filter(node -> VendoredIdentifier.ofNode(org, node).map(VendoredIdentifier.Vendored::key).isPresent())
				.count();
	}

	/**
	 * The check report body (FDAW-16 3.3): the pin, the injector's counts on the pinned document, the number of
	 * dependency links ReARM inferred in it, and the engine's report, in this key order. A null count is written as
	 * JSON null.
	 */
	public static ObjectNode checkReportBody(ReleaseSbomRef pin, JsonNode document, JsonNode engineReport, UUID org,
			String ranAt) {
		ObjectNode part = Utils.OM.createObjectNode();
		part.put("checkReportVersion", CHECK_REPORT_VERSION);
		part.put("ranAt", ranAt);
		part.put("rearmVersion", Utils.rearmBuildVersion());
		ObjectNode ref = part.putObject("releaseSbom");
		ref.put("serial", pin.serial().toString());
		ref.put("version", pin.version());
		ref.put("sha256", pin.sha256());
		ref.put("artifact", pin.artifact().toString());
		Integer unidentified = unidentifiedOf(document);
		if (null == unidentified) part.putNull("unidentifiedComponents");
		else part.put("unidentifiedComponents", unidentified);
		part.put("describableComponents", describableOf(org, document));
		Integer inferredLinks = InferredDependencies.linksOf(document);
		if (null == inferredLinks) part.putNull("inferredDependencyLinks");
		else part.put("inferredDependencyLinks", inferredLinks);
		part.set("engineReport", engineReport);
		return part;
	}
}
