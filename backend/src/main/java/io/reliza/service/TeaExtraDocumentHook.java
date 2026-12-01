/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseData;
import io.reliza.model.tea.TeaArtifactType;

/**
 * Shared-edition hook through which a TEA publish gains the documents only Pro can make (FDAW-25 3.5 and 3.13,
 * FDAW-35 3.1): the device software support statement, and the SBOM profile name a device's regulatory package
 * pins. The CE backend has no bean; {@link TeaPublicationService} reads the hook per call through an
 * {@code ObjectProvider}, so on CE neither the statement nor the extra name exists and no outcome line is written.
 */
public interface TeaExtraDocumentHook {

	/** Why a statement is not made: WITHDRAWN removes a served one, TRANSIENT keeps it (FDAW-25 3.5, REQ-14). */
	enum TeaSkipKind { WITHDRAWN, TRANSIENT }

	/**
	 * Either bytes, with the media type, name and TEA type of the entry and a content digest that ignores the
	 * render instant, or a skip: a fixed {@code skipDetail} and its kind.
	 */
	record TeaExtraDocument(byte[] bytes, String contentDigest, String mediaType, String name, TeaArtifactType type,
			String skipDetail, TeaSkipKind skipKind) {

		public static TeaExtraDocument skip(TeaSkipKind kind, String detail) {
			return new TeaExtraDocument(null, null, null, null, null, detail, kind);
		}

		public boolean skipped() {
			return null != skipKind;
		}
	}

	/**
	 * The statement of {@code rd}, rendered at {@code generatedAt}; empty when the release is not a device (not a
	 * PRODUCT, or FDA_PREMARKET not offered). {@code label} is TEA's release label for log and refusal text.
	 */
	Optional<TeaExtraDocument> deviceSupportStatement(ReleaseData rd, ComponentData cd, String label, Instant generatedAt);

	/**
	 * The SBOM profile name of the component's FDA_PREMARKET package settings, and the perspective those settings
	 * resolved from (null when not from a perspective), so TEA resolves the name as the package composer does.
	 */
	record TeaPackageProfile(String name, UUID perspective) {}

	/** The package's SBOM profile, or empty when the kind is off, in CONFLICT, or names no profile. */
	Optional<TeaPackageProfile> regulatoryPackageProfile(ReleaseData rd, ComponentData cd);
}
