/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.model.ReleaseData;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextProposalRepository.OrgReleaseRow;
import io.reliza.repositories.SafetyContextProposalRepository.SbomPendingUnitRow;
import io.reliza.service.SafetyContextRecheckWriter.FlagPage;
import io.reliza.service.SafetyContextRecheckWriter.FlagTarget;
import io.reliza.service.SafetyContextRecheckWriter.UnitResult;
import lombok.extern.slf4j.Slf4j;

/**
 * SAFE-3: re-matches safety levels staged while a release's SBOM reconcile was queued, and flags
 * rows whose purl the completed reconcile removed (architecture 3.7). Not transactional: each unit
 * and each flag page runs in its own transaction through {@link SafetyContextRecheckWriter}.
 */
@Slf4j
@Service
public class SafetyContextRecheckService {

	@Autowired private SafetyContextRecheckWriter writer;
	@Autowired private SafetyContextProposalRepository proposalRepository;
	@Autowired private SharedReleaseService sharedReleaseService;

	/** The sweep's wrapping cursor: the last release uuid it ran ("" for the start). Per instance, nothing stored. */
	private final AtomicReference<String> sweepCursor = new AtomicReference<>("");

	/**
	 * REQ-303: after a completed reconcile (E4), a dropped marker, or a forced reconcile. Rechecks
	 * the release itself when it has a PENDING proposal or an ACTIVE record uploaded on it, in its own
	 * org. No walk to product releases above it (d17): a product release takes no level (SAFE-4 d6).
	 * Best effort: never throws.
	 */
	public void afterReconcile(UUID release) {
		try {
			Optional<ReleaseData> ord = sharedReleaseService.getReleaseDataLight(release);
			if (ord.isEmpty()) return;
			UUID org = ord.get().getOrg();
			if (org == null || !proposalRepository.existsSafetyContextRowsForOrg(org.toString())) return;
			if (proposalRepository.existsSafetyContextRowsForRelease(org.toString(), release.toString())) {
				recheckRelease(org, release);
			}
		} catch (RuntimeException e) {
			log.error("Safety context recheck after reconcile failed: release={}", release, e);
		}
	}

	/**
	 * REQ-304: recheck one release of one org. Runs the rematch units in upload order, each in its
	 * own transaction, and stops at the first that finds the release pending; then, unless the
	 * release is gone, the flag pages of REQ-310 (proposals, then records) until none is left.
	 */
	public void recheckRelease(UUID org, UUID release) {
		boolean gone = false;
		for (RecheckUnit unit : units(org, release)) {
			UnitResult r = writer.rematchUnit(org, release, unit.artifact(), unit.documentHash());
			if (r == UnitResult.RELEASE_PENDING) return;
			if (r == UnitResult.RELEASE_GONE) gone = true;
		}
		if (gone) return;
		for (FlagTarget target : FlagTarget.values()) {
			UUID after = null;
			do {
				FlagPage page = writer.flagPage(org, release, target, after);
				if (page.result() != UnitResult.DONE) return;
				after = page.next();
			} while (after != null);
		}
	}

	/** A rematch unit: one source artifact and one stored document version ("" for a row without a hash). */
	public record RecheckUnit(UUID artifact, String documentHash) {}

	/** An (org, release) pair the sweep found. */
	public record OrgRelease(UUID org, UUID release) {}

	/**
	 * The rematch units of a release (FIND_SAFETY_CONTEXT_SBOM_PENDING_UNITS), in upload order (d14): SBOM_PENDING
	 * rows, and UNMATCHED rows carrying INVENTORY_NOT_ANALYSABLE without NOT_IN_RELEASE_INVENTORY (SAFE-36).
	 */
	public List<RecheckUnit> units(UUID org, UUID release) {
		List<RecheckUnit> out = new ArrayList<>();
		for (SbomPendingUnitRow row : proposalRepository.findSbomPendingUnits(org.toString(), release.toString())) {
			String artifact = row.getArtifact();
			out.add(new RecheckUnit(artifact == null || artifact.isEmpty() ? null : UUID.fromString(artifact),
				row.getDocumentHash() == null ? "" : row.getDocumentHash()));
		}
		return out;
	}

	/**
	 * The sweep query (FIND_RELEASES_WITH_SBOM_PENDING): releases after {@code cursor} (empty string
	 * for the start) with a PENDING SBOM_PENDING proposal older than 2 minutes, by release uuid.
	 */
	public List<OrgRelease> releasesWithSbomPending(String cursor, int limit) {
		List<OrgRelease> out = new ArrayList<>();
		for (OrgReleaseRow row : proposalRepository.findReleasesWithSbomPending(cursor == null ? "" : cursor, limit)) {
			try {
				out.add(new OrgRelease(UUID.fromString(row.getOrg()), UUID.fromString(row.getReleaseUuid())));
			} catch (IllegalArgumentException e) {
				log.warn("Safety context sweep: skipped a row with an unreadable org or release: org={} release={}",
					row.getOrg(), row.getReleaseUuid(), e);
			}
		}
		return out;
	}

	/**
	 * REQ-312: one sweep tick. Takes up to {@code releases} releases after the cursor, wrapping
	 * around to the start when fewer are left, and rechecks each in its own try/catch. Returns the
	 * release uuids it ran, in order.
	 */
	public List<UUID> sweep(int releases) {
		if (releases <= 0) return List.of();
		String cursor = sweepCursor.get();
		List<OrgRelease> batch = new ArrayList<>(releasesWithSbomPending(cursor, releases));
		if (batch.size() < releases && !cursor.isEmpty()) {
			for (OrgRelease p : releasesWithSbomPending("", releases - batch.size())) {
				if (!batch.contains(p)) batch.add(p);
			}
		}
		sweepCursor.set(batch.isEmpty() ? "" : batch.get(batch.size() - 1).release().toString());
		List<UUID> ran = new ArrayList<>();
		for (OrgRelease p : batch) {
			ran.add(p.release());
			try {
				recheckRelease(p.org(), p.release());
			} catch (RuntimeException e) {
				log.error("Safety context sweep: recheck failed: org={} release={}", p.org(), p.release(), e);
			}
		}
		return ran;
	}
}
