/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.util.UUID;

/**
 * The pin of one release VEX version (FDAW-25 3.2): the CycloneDX serialNumber (the head uuid), the
 * document version, the ORIGINAL_FILE sha256 of the stored bytes (lower-case hex), the artifact row that
 * holds them, and the release SBOM serial and version the VEX describes.
 */
public record ReleaseVexRef(UUID serial, int version, String sha256, UUID artifact, UUID sbomSerial,
		int sbomVersion) implements Serializable {}
