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
 * A draft's last successful build (FDAW-1 D3). {@code fingerprintLines} are the sorted name=value lines
 * of {@code inputsFingerprint}, kept in the record and not on the wire; {@code componentRefs} is a join
 * recomputed from {@code componentKeys} at every use. {@code vendoredKeys} are the minted keys of the
 * pinned document's still-keyless vendored nodes (FDAW-15 3.8 (a)), record only, not on the wire.
 * {@code diff} compares the pin with the baseline's (FDAW-30 3.6); null when there is no baseline or no pin.
 * {@code partRecords}, {@code settingsRef} and {@code profileRef} (FDAW-31 3.4) are what a version is written
 * from: every part record the composer returned in plan order, and the plan's settings and profile references
 * whole; record only, not on the wire, null on a build made before Finalize (which refuses it, text 5).
 * {@code check} is the readiness check read from the build's CHECK_REPORT part (FDAW-16 3.3), record only, not on
 * the wire, null on a build made before it. The canonical form is the only one that takes it: no form passes the
 * check on silently. {@code registryPurls} (FDAW-168 3.12, built as FDAW-208) are the purls of the pinned document's
 * nodes a package registry hash line may name, in document order and distinct; record only, not on the wire, null on a
 * build made before it ({@code @JsonIgnoreProperties} reads such JSON). {@code classifiedOutKeys} (FDAW-20 3.8 item 6,
 * built as FDAW-59) are the row keys of the nodes the export seam left out of the pinned document as DEV-classified,
 * read by the fingerprint's overlay lines; record only, not on the wire, null on a build made before it.
 * {@code classificationUnavailable} (FDAW-385 3.3) is TRUE when the pinned document carries
 * {@code reliza:export:devClassificationUnavailable}: the overlay step failed, so nothing was left out as DEV-classified
 * and no overlay value is in it, and Finalize refuses the build; null otherwise, also on a build made before it.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftBuild(ZonedDateTime builtAt, DraftActor requestedBy, String inputsFingerprint,
		List<String> fingerprintLines, List<UUID> closure, List<String> componentKeys,
		List<DraftComponentRef> componentRefs, ReleaseSbomRef releaseSbom, boolean releaseSbomNeedsBind,
		List<DraftPart> parts, SbomProfileRef sbomProfile, PackageSettingsRef settings,
		List<String> vendoredKeys, DraftDiff diff, List<SubmissionPartRecord> partRecords,
		SubmissionSettingsRef settingsRef, SubmissionProfileRef profileRef, BuildCheck check,
		Boolean preview, List<String> registryPurls, List<String> classifiedOutKeys,
		Boolean classificationUnavailable) implements Serializable {

	/** The canonical form before FDAW-385: {@code classificationUnavailable} null. */
	public DraftBuild(ZonedDateTime builtAt, DraftActor requestedBy, String inputsFingerprint,
			List<String> fingerprintLines, List<UUID> closure, List<String> componentKeys,
			List<DraftComponentRef> componentRefs, ReleaseSbomRef releaseSbom, boolean releaseSbomNeedsBind,
			List<DraftPart> parts, SbomProfileRef sbomProfile, PackageSettingsRef settings,
			List<String> vendoredKeys, DraftDiff diff, List<SubmissionPartRecord> partRecords,
			SubmissionSettingsRef settingsRef, SubmissionProfileRef profileRef, BuildCheck check,
			Boolean preview, List<String> registryPurls, List<String> classifiedOutKeys) {
		this(builtAt, requestedBy, inputsFingerprint, fingerprintLines, closure, componentKeys, componentRefs,
				releaseSbom, releaseSbomNeedsBind, parts, sbomProfile, settings, vendoredKeys, diff, partRecords,
				settingsRef, profileRef, check, preview, registryPurls, classifiedOutKeys, null);
	}

	/** The canonical form before FDAW-208: {@code registryPurls} and {@code classifiedOutKeys} null. */
	public DraftBuild(ZonedDateTime builtAt, DraftActor requestedBy, String inputsFingerprint,
			List<String> fingerprintLines, List<UUID> closure, List<String> componentKeys,
			List<DraftComponentRef> componentRefs, ReleaseSbomRef releaseSbom, boolean releaseSbomNeedsBind,
			List<DraftPart> parts, SbomProfileRef sbomProfile, PackageSettingsRef settings,
			List<String> vendoredKeys, DraftDiff diff, List<SubmissionPartRecord> partRecords,
			SubmissionSettingsRef settingsRef, SubmissionProfileRef profileRef, BuildCheck check,
			Boolean preview) {
		this(builtAt, requestedBy, inputsFingerprint, fingerprintLines, closure, componentKeys, componentRefs,
				releaseSbom, releaseSbomNeedsBind, parts, sbomProfile, settings, vendoredKeys, diff, partRecords,
				settingsRef, profileRef, check, preview, null, null);
	}

	/** The canonical form before FDAW-59: {@code classifiedOutKeys} null. */
	public DraftBuild(ZonedDateTime builtAt, DraftActor requestedBy, String inputsFingerprint,
			List<String> fingerprintLines, List<UUID> closure, List<String> componentKeys,
			List<DraftComponentRef> componentRefs, ReleaseSbomRef releaseSbom, boolean releaseSbomNeedsBind,
			List<DraftPart> parts, SbomProfileRef sbomProfile, PackageSettingsRef settings,
			List<String> vendoredKeys, DraftDiff diff, List<SubmissionPartRecord> partRecords,
			SubmissionSettingsRef settingsRef, SubmissionProfileRef profileRef, BuildCheck check,
			Boolean preview, List<String> registryPurls) {
		this(builtAt, requestedBy, inputsFingerprint, fingerprintLines, closure, componentKeys, componentRefs,
				releaseSbom, releaseSbomNeedsBind, parts, sbomProfile, settings, vendoredKeys, diff, partRecords,
				settingsRef, profileRef, check, preview, registryPurls, null);
	}

	/** A build without a diff, with the registry purls (FDAW-168 3.12): the lines lambda's and the unsealed record. */
	public DraftBuild(ZonedDateTime builtAt, DraftActor requestedBy, String inputsFingerprint,
			List<String> fingerprintLines, List<UUID> closure, List<String> componentKeys,
			List<DraftComponentRef> componentRefs, ReleaseSbomRef releaseSbom, boolean releaseSbomNeedsBind,
			List<DraftPart> parts, SbomProfileRef sbomProfile, PackageSettingsRef settings,
			List<String> vendoredKeys, List<String> registryPurls) {
		this(builtAt, requestedBy, inputsFingerprint, fingerprintLines, closure, componentKeys, componentRefs,
				releaseSbom, releaseSbomNeedsBind, parts, sbomProfile, settings, vendoredKeys, null, null, null, null, null,
				null, registryPurls, null);
	}

	/**
	 * A build without a diff, with the registry purls and the keys the seam classified out (FDAW-59 3.5): the lines
	 * lambda's and the unsealed record.
	 */
	public DraftBuild(ZonedDateTime builtAt, DraftActor requestedBy, String inputsFingerprint,
			List<String> fingerprintLines, List<UUID> closure, List<String> componentKeys,
			List<DraftComponentRef> componentRefs, ReleaseSbomRef releaseSbom, boolean releaseSbomNeedsBind,
			List<DraftPart> parts, SbomProfileRef sbomProfile, PackageSettingsRef settings,
			List<String> vendoredKeys, List<String> registryPurls, List<String> classifiedOutKeys) {
		this(builtAt, requestedBy, inputsFingerprint, fingerprintLines, closure, componentKeys, componentRefs,
				releaseSbom, releaseSbomNeedsBind, parts, sbomProfile, settings, vendoredKeys, null, null, null, null, null,
				null, registryPurls, classifiedOutKeys);
	}

	/** A build without Finalize's records (FDAW-54's shape): the three null, no check and no preview flag. */
	public DraftBuild(ZonedDateTime builtAt, DraftActor requestedBy, String inputsFingerprint,
			List<String> fingerprintLines, List<UUID> closure, List<String> componentKeys,
			List<DraftComponentRef> componentRefs, ReleaseSbomRef releaseSbom, boolean releaseSbomNeedsBind,
			List<DraftPart> parts, SbomProfileRef sbomProfile, PackageSettingsRef settings,
			List<String> vendoredKeys, DraftDiff diff) {
		this(builtAt, requestedBy, inputsFingerprint, fingerprintLines, closure, componentKeys, componentRefs,
				releaseSbom, releaseSbomNeedsBind, parts, sbomProfile, settings, vendoredKeys, diff, null, null, null, null,
				null, null, null);
	}

	/** This build with {@code classificationUnavailable} set (FDAW-385 3.3). */
	public DraftBuild withClassificationUnavailable(Boolean unavailable) {
		return new DraftBuild(builtAt, requestedBy, inputsFingerprint, fingerprintLines, closure, componentKeys,
				componentRefs, releaseSbom, releaseSbomNeedsBind, parts, sbomProfile, settings, vendoredKeys, diff,
				partRecords, settingsRef, profileRef, check, preview, registryPurls, classifiedOutKeys, unavailable);
	}

	/** Whether the component classifications could not be read or applied for this build (FDAW-385 3.3). */
	@com.fasterxml.jackson.annotation.JsonIgnore
	public boolean classificationFailed() {
		return Boolean.TRUE.equals(classificationUnavailable);
	}

	/** Whether the build carries what Finalize writes a version from (FDAW-31 3.4). */
	@com.fasterxml.jackson.annotation.JsonIgnore
	public boolean finalizable() {
		return null != partRecords && null != settingsRef && null != profileRef;
	}

	/** A build without a diff (FDAW-29's and FDAW-30b's shape): {@code diff} null. */
	public DraftBuild(ZonedDateTime builtAt, DraftActor requestedBy, String inputsFingerprint,
			List<String> fingerprintLines, List<UUID> closure, List<String> componentKeys,
			List<DraftComponentRef> componentRefs, ReleaseSbomRef releaseSbom, boolean releaseSbomNeedsBind,
			List<DraftPart> parts, SbomProfileRef sbomProfile, PackageSettingsRef settings,
			List<String> vendoredKeys) {
		this(builtAt, requestedBy, inputsFingerprint, fingerprintLines, closure, componentKeys, componentRefs,
				releaseSbom, releaseSbomNeedsBind, parts, sbomProfile, settings, vendoredKeys, (DraftDiff) null);
	}
}
