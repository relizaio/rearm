/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * FDAW-399 3.3: the work saved while a draft was open, counted. Stored in the version record at Finalize
 * ({@link SubmissionVersionData#getDraftActivity()}), computed live for an open draft ({@code to} null). Counts only:
 * it names no person and no component. Never read by a part generator, the manifest, the README or the record of
 * review (3.9). {@code builds} is null for a draft started before FDAW-399 (not counted).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftActivity(UUID draft, PackageKind kind, Integer version, ZonedDateTime from, ZonedDateTime to,
		int supplierSweeps, int supplierSweepComponents, int componentEdits, int supportEntries,
		int hashJustifications, int registryHashesFound, int assessmentChanges, int confirmations,
		int releaseEdits, int coverSummaryEdits, int displayedVersionEdits, int deviceSupportEdits,
		int orgStatementEdits, int packageSettingsEdits, int sbomProfileEdits, int disclosureChanges,
		int registryLookupChanges, Integer builds) implements Serializable {}
