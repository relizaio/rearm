/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.service.SafetyContextService.ReleaseLevels;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;
import io.reliza.service.SafetyContextViewPolicy.LevelSummary;
import io.reliza.service.SafetyContextViewPolicy.ViewRow;

/**
 * The release view of safety levels (SAFE-4 architecture 3.5.2): the release's own view and, for a
 * product release, the own view of every release of its dependency unwind, each resolved exactly as
 * that release's own Safety Context tab resolves it ({@link SafetyContextService#appliedFor}).
 * A constituent other than the viewed release contributes rows only when the caller may read its
 * Finding Analysis; otherwise it is counted and nothing else of it reaches the view. At most
 * {@link #MAX_VIEW_RELEASES} releases are evaluated per view.
 */
@Service
public class SafetyContextReleaseViewService {

	/** Releases evaluated per view, the viewed release included (d13). */
	public static final int MAX_VIEW_RELEASES = 200;

	/** Why a view is not complete; listed in this order. */
	public enum SafetyViewIncompleteReason {
		/** A constituent the caller may not read was left out (counted). */
		HIDDEN_RELEASES,
		/** Constituents beyond the evaluation cap were not evaluated. */
		CONSTITUENT_CAP,
		/** A visible constituent's inventory has an SBOM reconcile queued. */
		INVENTORY_PENDING,
		/** A visible constituent's SBOM includes a BOM document ReARM stored but could not analyse (SAFE-36). */
		INVENTORY_NOT_ANALYSABLE,
		/** A visible constituent's exact read reached its cap (no carried rows computed). */
		READ_CAP
	}

	/**
	 * One view. {@code rows} is the requested page of the visible rows; {@code summary} is computed
	 * over all visible shown rows, not the page. {@code inventoryComponentCount} and
	 * {@code undeclaredComponentCount} count packages over the visible, evaluated constituents that are
	 * not product releases (SAFE-56 architecture 3.1); both are null when READ_CAP is listed or when one
	 * of those constituents has its SBOM reconcile queued. {@code releaseCreatedAt} is the viewed
	 * release's creation instant (RFC 3339, UTC), null when it has none.
	 */
	public record ReleaseView(UUID release, boolean productView, List<ViewRow> rows, int totalRows,
			List<LevelSummary> summary, int constituentReleaseCount, int evaluatedReleaseCount, int hiddenReleaseCount,
			int hiddenLevelCount, int pendingInventoryReleaseCount, int notAnalysableInventoryReleaseCount,
			List<SafetyViewIncompleteReason> incompleteReasons, Integer inventoryComponentCount,
			Integer undeclaredComponentCount, String releaseCreatedAt) {

		public boolean complete() {
			return incompleteReasons.isEmpty();
		}
	}

	@Autowired private SafetyContextService safetyContextService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private SharedReleaseService sharedReleaseService;

	/**
	 * The view of {@code r} for a caller whose Finding Analysis read is {@code canSeeRows}. The
	 * caller has already passed Finding Analysis read on {@code r} itself.
	 */
	public ReleaseView view(UUID org, ReleaseData r, ReleaseReadability canSeeRows, boolean includeSuperseded,
			int limit, int offset) {
		return view(org, r, canSeeRows, includeSuperseded, limit, offset, MAX_VIEW_RELEASES);
	}

	/** {@link #view} with the evaluation cap given, so tests can use a small one. */
	ReleaseView view(UUID org, ReleaseData r, ReleaseReadability canSeeRows, boolean includeSuperseded,
			int limit, int offset, int cap) {
		Map<UUID, Optional<ComponentData>> components = new HashMap<>();
		boolean productView = component(components, r.getComponent())
			.map(cd -> cd.getType() == ComponentType.PRODUCT).orElse(false);
		List<ReleaseData> constituents = new ArrayList<>();
		constituents.add(r);
		if (productView) {
			List<ReleaseData> deps = new ArrayList<>();
			for (ReleaseData dep : sharedReleaseService.unwindReleaseDependencies(r)) {
				if (!r.getUuid().equals(dep.getUuid())) deps.add(dep);
			}
			deps.sort(Comparator.comparing((ReleaseData d) -> sortName(components, d.getComponent()))
				.thenComparing(d -> uuidString(d.getComponent()))
				.thenComparing(d -> d.getVersion() == null ? "" : d.getVersion())
				.thenComparing(d -> uuidString(d.getUuid())));
			constituents.addAll(deps);
		}

		EnumSet<SafetyViewIncompleteReason> reasons = EnumSet.noneOf(SafetyViewIncompleteReason.class);
		int evaluated = Math.min(cap, constituents.size());
		if (constituents.size() > evaluated) reasons.add(SafetyViewIncompleteReason.CONSTITUENT_CAP);

		List<ViewRow> rows = new ArrayList<>();
		Set<UUID> hiddenRecords = new HashSet<>();
		Set<UUID> visibleRecords = new HashSet<>();
		int hiddenReleases = 0;
		int pendingInventory = 0;
		int notAnalysableInventory = 0;
		// Package key (canonical purl) -> undeclared in at least one counting constituent that holds it.
		Map<String, Boolean> undeclaredByPackage = new HashMap<>();
		boolean countPending = false;
		for (int i = 0; i < evaluated; i++) {
			ReleaseData n = constituents.get(i);
			boolean visible = i == 0 || canSeeRows.covers(n);
			ReleaseLevels levels = safetyContextService.appliedFor(org, n, includeSuperseded);
			if (visible) {
				String name = component(components, n.getComponent()).map(ComponentData::getName).orElse(null);
				for (AppliedLevel level : levels.levels()) {
					ViewRow row = new ViewRow(n, name, level);
					rows.add(row);
					if (row.shown()) visibleRecords.add(level.record().getUuid());
				}
				if (levels.readCapReached()) reasons.add(SafetyViewIncompleteReason.READ_CAP);
				if (levels.inventoryPending()) {
					pendingInventory++;
					reasons.add(SafetyViewIncompleteReason.INVENTORY_PENDING);
				}
				// SAFE-36: a hidden constituent adds nothing as a constituent; a product's own count
				// is its unwind's sum, as for INVENTORY_PENDING.
				if (levels.notAnalysableBomCount() > 0) {
					notAnalysableInventory++;
					reasons.add(SafetyViewIncompleteReason.INVENTORY_NOT_ANALYSABLE);
				}
				// SAFE-56: a product release's inventory is its whole unwind, hidden releases included,
				// so every product constituent (the viewed one and nested ones) adds nothing to the count.
				boolean product = component(components, n.getComponent())
					.map(cd -> cd.getType() == ComponentType.PRODUCT).orElse(false);
				if (!product) {
					countPackages(levels, undeclaredByPackage);
					if (levels.inventoryPending()) countPending = true;
				}
			} else {
				hiddenReleases++;
				reasons.add(SafetyViewIncompleteReason.HIDDEN_RELEASES);
				for (AppliedLevel level : levels.levels()) {
					if (level.record().getStatus() == RecordStatus.ACTIVE) {
						hiddenRecords.add(level.record().getUuid());
					}
				}
			}
		}
		hiddenRecords.removeAll(visibleRecords);

		List<LevelSummary> summary = SafetyContextViewPolicy.summarize(rows);
		List<ViewRow> page = SafetyContextService.paged(rows, limit, offset);
		boolean countKnown = !countPending && !reasons.contains(SafetyViewIncompleteReason.READ_CAP);
		Integer inventoryCount = countKnown ? undeclaredByPackage.size() : null;
		Integer undeclaredCount = countKnown
			? (int) undeclaredByPackage.values().stream().filter(Boolean::booleanValue).count()
			: null;
		String createdAt = r.getCreatedDate() == null ? null : r.getCreatedDate().toInstant().toString();
		return new ReleaseView(r.getUuid(), productView, page, rows.size(), summary, constituents.size(), evaluated,
			hiddenReleases, hiddenRecords.size(), pendingInventory, notAnalysableInventory, List.copyOf(reasons),
			inventoryCount, undeclaredCount, createdAt);
	}

	/**
	 * Adds one counting constituent's packages to {@code undeclaredByPackage}: each inventory purl's
	 * canonical form, undeclared (true) unless a shown row of the constituent that is not carried names
	 * the purl in either form; a package undeclared in any constituent stays undeclared (SAFE-56 3.1).
	 */
	private static void countPackages(ReleaseLevels levels, Map<String, Boolean> undeclaredByPackage) {
		Set<String> covered = new HashSet<>();
		for (AppliedLevel level : levels.levels()) {
			if (level.carried() || level.record().getStatus() != RecordStatus.ACTIVE) continue;
			String purl = level.record().getComponentPurl();
			if (purl != null) covered.add(purl);
		}
		for (String p : levels.inventorySbomPurls()) {
			String key = SafetyContextService.canonicalOrSelf(p);
			boolean uncovered = !covered.contains(p) && !covered.contains(key);
			undeclaredByPackage.merge(key, uncovered, Boolean::logicalOr);
		}
	}

	/** The component, read once per distinct uuid for the request. */
	private Optional<ComponentData> component(Map<UUID, Optional<ComponentData>> components, UUID uuid) {
		if (uuid == null) return Optional.empty();
		return components.computeIfAbsent(uuid, getComponentService::getComponentData);
	}

	private String sortName(Map<UUID, Optional<ComponentData>> components, UUID uuid) {
		String name = component(components, uuid).map(ComponentData::getName).orElse(null);
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	private static String uuidString(UUID uuid) {
		return uuid == null ? "" : uuid.toString();
	}
}
