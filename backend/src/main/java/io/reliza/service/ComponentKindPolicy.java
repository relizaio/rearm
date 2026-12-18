/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.model.ArtifactData.DependencyTrackIntegration;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.DtrackFetchStatus;
import io.reliza.model.ReleaseData;
import io.reliza.repositories.ComponentRepository;
import io.reliza.repositories.ReleaseRepository;

/**
 * Which releases the vulnerability pipeline works on (task RD4-11, TPF-307). A board's document round
 * and a release of a DOCUMENT component hold documents, not software, so the kinds that hold documents
 * are not scanned: no SBOM reconcile is queued for their releases and their own artifacts are never
 * read by the metrics compute. Such a release that pins nothing is settled without deriving anything,
 * left out of product rollups, and {@code Release.metrics} answers
 * {@link DtrackFetchStatus#NOT_APPLICABLE} for it. One that pins releases is computed from its pins
 * like any release ({@link #isComputedRelease}).
 *
 * <p>Decided by kind rather than by "has a BOM": a software release without a BOM yet is
 * legitimately pending, and a document never will be. A release that carries a board document is
 * treated the same whatever its component's kind, because a board that predates the document map
 * publishes onto a GENERIC-kind legacy component (RD4-10) and its rounds are just as unscannable.
 *
 * <p>Reads the two repositories directly rather than the release and component services, so every
 * pipeline service can depend on it without a construction cycle. An unknown release or component
 * is scannable: the rule only ever takes work away from what is positively a document.
 */
@Service
public class ComponentKindPolicy {

	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private ComponentRepository componentRepository;

	/**
	 * Whether the own artifacts of a release of this kind are scanned: every kind is, but the kinds
	 * that hold documents (DOCUMENT and BOARD_DOCUMENT). No kind is GENERIC.
	 */
	public static boolean isScannable(ComponentKind kind) {
		return null == kind || !kind.holdsDocuments();
	}

	/** The stored names of the kinds that are not scanned, for a native statement that must leave them out. */
	public static String[] notScannedKindNames() {
		return Arrays.stream(ComponentKind.values())
				.filter(k -> !isScannable(k))
				.map(ComponentKind::name)
				.toArray(String[]::new);
	}

	/** Whether the release pins releases. One that does is rolled up from them, whatever its kind. */
	public static boolean hasPins(ReleaseData rd) {
		return null != rd && null != rd.getParentReleases() && !rd.getParentReleases().isEmpty();
	}

	/** The same predicate for a component as the API serves it. */
	public static boolean isScannable(ComponentData component) {
		return null == component || isScannable(component.getKind());
	}

	/** The kind as stored, for the native reads; an absent or unknown value is GENERIC. */
	static ComponentKind kindOf(String stored) {
		for (ComponentKind k : ComponentKind.values()) {
			if (k.name().equals(stored)) return k;
		}
		return ComponentKind.GENERIC;
	}

	public boolean isScannableComponent(UUID component) {
		if (null == component) return true;
		List<String> kinds = componentRepository.findKindOf(component);
		return kinds.isEmpty() || isScannable(kindOf(kinds.get(0)));
	}

	/**
	 * Whether the release's own artifacts are scanned, for a release already loaded: a board document's
	 * never are, else its component's kind decides. Whether the release is computed is
	 * {@link #isComputedRelease}.
	 */
	public boolean isScannableRelease(ReleaseData rd) {
		if (null == rd) return true;
		if (null != rd.getDocument()) return false;
		return isScannableComponent(rd.getComponent());
	}

	/**
	 * Whether the metrics compute derives anything for the release, and whether a release above rolls it
	 * up and waits for it: it pins releases, or its own artifacts are scanned. False only for a release
	 * whose own artifacts are not scanned ({@link #isScannableRelease(ReleaseData)}) and that pins nothing.
	 */
	public boolean isComputedRelease(ReleaseData rd) {
		return hasPins(rd) || isScannableRelease(rd);
	}

	/** For a release known by uuid only (the enqueue and dequeue paths): one primary-key read. */
	public boolean isScannableRelease(UUID release) {
		if (null == release) return true;
		List<Object[]> rows = releaseRepository.findScanFactsOf(release);
		if (rows.isEmpty()) return true;
		Object[] row = rows.get(0);
		if (Boolean.TRUE.equals(row[1])) return false;
		return isScannable(kindOf((String) row[0]));
	}

	/**
	 * What {@code Release.metrics} serves for a release that is not scanned: zero counts, no scan
	 * dates, and a fetch status of NOT_APPLICABLE, so a reader hides the scan state instead of
	 * showing it pending. Whatever an earlier version stored stays in the row; it is simply not
	 * served.
	 */
	public static DependencyTrackIntegration notApplicableMetrics() {
		DependencyTrackIntegration m = new DependencyTrackIntegration();
		m.setDtrackFetchStatus(DtrackFetchStatus.NOT_APPLICABLE);
		m.setDtrackProjectDeleted(null);
		m.setDtrackSubmissionFailed(null);
		m.setDtrackSubmissionAttempts(null);
		return m;
	}
}
