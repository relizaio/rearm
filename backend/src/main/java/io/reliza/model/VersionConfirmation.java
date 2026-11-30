/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * One confirmation a Final version records (FDAW-31 3.2, 3.4): who confirmed, in which capacity, the
 * statement and its version, and when. The sentence is rendered from it by whoever shows it; none is stored.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record VersionConfirmation(UUID actor, String actorName, String actorEmail, ConfirmationCapacity capacity,
		String statementId, int statementVersion, ZonedDateTime confirmedAt) implements Serializable {}
