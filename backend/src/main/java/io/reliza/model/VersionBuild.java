/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The build a Final version locked (FDAW-31 3.2): its inputs fingerprint, when it was built, its closure, and who
 * asked for it. {@code preview} is {@code TRUE} when the build was stamped PREVIEW (FDAW-164 3.4), copied from the
 * draft's build at Finalize; null otherwise and on a version made before it. The README and the record of review
 * read it at every download.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record VersionBuild(String inputsFingerprint, ZonedDateTime builtAt, List<UUID> closure, UUID requestedBy,
		String requestedByName, Boolean preview) implements Serializable {}
