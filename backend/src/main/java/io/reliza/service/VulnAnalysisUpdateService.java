/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import io.reliza.model.VulnAnalysisData;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class VulnAnalysisUpdateService {
	
	@Lazy
	@Autowired
	private ArtifactService artifactService;
	
	@Lazy
	@Autowired
	private SharedReleaseService sharedReleaseService;
	
	@Lazy
	@Autowired
	private ReleaseService releaseService;

	/**
	 * Told of the analyses of each hand-off before the recompute (TPF-293 3.12): the Pro edition marks the instances
	 * whose actual document shows a violation such an analysis triages. Absent in CE, where the call is skipped.
	 */
	@Autowired(required = false)
	private VulnAnalysisWrittenHook vulnAnalysisWrittenHook;
	
	/**
	 * Recomputes the metrics an analysis write affects, for every analysis one transaction wrote
	 * (TPF-217 design 3.6): {@code VulnAnalysisRecomputeDispatcher} hands the copies over after the
	 * writer's commit, one task per transaction. The targets of each analysis are found by its scope
	 * (ORG: the affected artifacts and releases of the organization; RELEASE: the scope release;
	 * BRANCH and COMPONENT: the affected releases in it) into one set of artifacts and one of
	 * releases, so a target named by several analyses, or twice by one, is computed once. Then every
	 * artifact is computed, and after all artifacts every release: a release is computed after the
	 * artifacts that feed it. A finder that fails costs its analysis only, and a compute that fails
	 * costs its target only; each is logged at ERROR and the batch goes on. Before the targets, the optional
	 * {@link VulnAnalysisWrittenHook} is told of the analyses; a failure of it is logged at ERROR and changes nothing
	 * of the recompute.
	 *
	 * <p>Runs {@code @Async}: called through the Spring proxy by the dispatcher.
	 */
	@Async
	public void processVulnAnalysisUpdates(List<VulnAnalysisData> analyses) {
		if (null != vulnAnalysisWrittenHook) {
			try {
				vulnAnalysisWrittenHook.onAnalysesWritten(analyses);
			} catch (RuntimeException e) {
				log.error("The analysis-written hook failed for {} analysis write(s); the recompute goes on",
						analyses.size(), e);
			}
		}
		Set<UUID> artifactUuids = new LinkedHashSet<>();
		Set<UUID> releaseUuids = new LinkedHashSet<>();
		for (VulnAnalysisData analysis : analyses) {
			try {
				addTargets(analysis, artifactUuids, releaseUuids);
			} catch (Exception e) {
				log.error("Error finding the artifacts and releases affected by analysis {} (scope {} {})",
						analysis.getUuid(), analysis.getScope(), analysis.getScopeUuid(), e);
			}
		}
		log.info("Recomputing metrics after {} analysis write(s): {} artifact(s), {} release(s)",
				analyses.size(), artifactUuids.size(), releaseUuids.size());

		for (UUID artifactUuid : artifactUuids) {
			try {
				artifactService.computeArtifactMetrics(artifactUuid);
			} catch (Exception e) {
				log.error("Error recomputing metrics for artifact: {}", artifactUuid, e);
			}
		}
		for (UUID releaseUuid : releaseUuids) {
			try {
				releaseService.computeReleaseMetrics(releaseUuid, false);
			} catch (Exception e) {
				log.error("Error recomputing metrics for release: {}", releaseUuid, e);
			}
		}
	}

	/** Adds the artifacts and releases {@code analysis} affects, found by its scope. */
	private void addTargets(VulnAnalysisData analysis, Set<UUID> artifactUuids, Set<UUID> releaseUuids) {
		switch (analysis.getScope()) {
			case ORG -> {
				artifactUuids.addAll(findAffectedArtifactUuids(analysis));
				releaseUuids.addAll(findAffectedReleaseUuids(analysis));
			}
			case RELEASE -> releaseUuids.add(analysis.getScopeUuid());
			case BRANCH -> releaseUuids.addAll(findAffectedReleaseUuidsInBranch(analysis));
			case COMPONENT -> releaseUuids.addAll(findAffectedReleaseUuidsInComponent(analysis));
			default -> log.warn("Unsupported scope type: {}", analysis.getScope());
		}
	}
	
	/**
	 * Organizations whose KEV re-gate statement failed, with the newly-KEV ids it was asked for.
	 * Drained by the next KEV sync tick (KevCatalogSyncService.syncCatalog). In memory on purpose:
	 * a restart loses it, and what is lost is bounded by the compute's own re-stamp of
	 * knownExploited at each release's next scan (ReleaseMetricsComputeService.knownExploitedStampedCopy).
	 */
	private final Map<UUID, Set<String>> kevReGateRetry = new ConcurrentHashMap<>();

	/**
	 * Live KEV re-gate fan-out for one organization. Called by the KEV catalog
	 * sync (after the reconcile transaction commits) with every CVE of the
	 * sync that newly entered the catalog and that the org has a record of:
	 * KEV status is time-varying independent of any scan, so a release that
	 * already ships one of {@code cveIds} would otherwise keep a stale
	 * {@code kevCount}/gate verdict until its next scan. One statement finds
	 * every release of the org carrying any of the ids in any location (as a
	 * primary id or an alias), the releases are deduplicated, and each is
	 * recomputed once (which re-stamps {@code knownExploited}/{@code kevCount}
	 * and re-fires the gate via the metrics-change path). A failed statement
	 * queues the org and its ids for the next sync tick
	 * ({@link #drainKevReGateRetries}); per-release try/catch so one bad
	 * release never aborts the fan-out (TPF-131).
	 *
	 * <p>Runs {@code @Async} -- must be invoked through the Spring proxy
	 * (cross-bean call from the sync), never as a same-class self-call.
	 */
	@Async
	public void recomputeReleasesForNewlyKev(Collection<String> cveIds, UUID org) {
		if (org == null || cveIds == null || cveIds.isEmpty()) {
			return;
		}
		List<UUID> found;
		try {
			found = sharedReleaseService.findReleaseUuidsWithAnyVulnerabilityAnyLocation(org, cveIds);
		} catch (Exception e) {
			log.error("KEV re-gate: finding the releases of org {} carrying {} newly-KEV CVE(s) failed; "
					+ "queued for the next KEV sync tick", org, cveIds.size(), e);
			kevReGateRetry.compute(org, (k, prev) -> {
				Set<String> merged = prev == null ? new HashSet<>() : prev;
				merged.addAll(cveIds);
				return merged;
			});
			return;
		}
		Set<UUID> releaseUuids = new LinkedHashSet<>(found);
		log.info("KEV re-gate: {} release(s) of org {} carry {} newly-KEV CVE(s); recomputing metrics",
				releaseUuids.size(), org, cveIds.size());
		for (UUID releaseUuid : releaseUuids) {
			try {
				releaseService.computeReleaseMetrics(releaseUuid, false);
			} catch (Exception e) {
				log.error("Error recomputing metrics for release {} on newly-KEV CVEs", releaseUuid, e);
			}
		}
	}

	/** Takes and clears the queued KEV re-gate retries; the caller re-launches each through the proxy. */
	public Map<UUID, Set<String>> drainKevReGateRetries() {
		Map<UUID, Set<String>> out = new HashMap<>();
		for (UUID org : new ArrayList<>(kevReGateRetry.keySet())) {
			Set<String> ids = kevReGateRetry.remove(org);
			if (ids != null && !ids.isEmpty()) out.put(org, ids);
		}
		return out;
	}

	/**
	 * UUIDs of artifacts affected by the vulnerability analysis.
	 */
	private List<UUID> findAffectedArtifactUuids(VulnAnalysisData analysisData) {
        String location = analysisData.getLocation();
		String rawLocation = analysisData.getRawLocation();
		String findingId = analysisData.getFindingId();

		switch (analysisData.getFindingType()) {
			case VULNERABILITY:
                List<UUID> vulnArtifacts = new LinkedList<>();
                if (!rawLocation.equals(location)) {
                    vulnArtifacts.addAll(artifactService.findArtifactUuidsWithVulnerability(analysisData.getOrg(), location, findingId));
                }
                vulnArtifacts.addAll(artifactService.findArtifactUuidsWithVulnerability(analysisData.getOrg(), rawLocation, findingId));
				return vulnArtifacts;
			case VIOLATION:
                List<UUID> violArtifacts = new LinkedList<>();
                if (!rawLocation.equals(location)) {
                    violArtifacts.addAll(artifactService.findArtifactUuidsWithViolation(analysisData.getOrg(), location, findingId));
                }
				violArtifacts.addAll(artifactService.findArtifactUuidsWithViolation(analysisData.getOrg(), rawLocation, findingId));
                return violArtifacts;
			case WEAKNESS:
				return artifactService.findArtifactUuidsWithWeakness(analysisData.getOrg(), location, findingId);
			default:
				log.warn("Unknown finding type: {}", analysisData.getFindingType());
				return List.of();
		}
	}

	/**
	 * UUIDs of releases affected by the vulnerability analysis in a specific branch.
	 */
	private List<UUID> findAffectedReleaseUuidsInBranch(VulnAnalysisData analysisData) {
        String location = analysisData.getLocation();
		String rawLocation = analysisData.getRawLocation();
		String findingId = analysisData.getFindingId();
		UUID branchUuid = analysisData.getScopeUuid();

		switch (analysisData.getFindingType()) {
			case VULNERABILITY:
                List<UUID> vulnReleases = new LinkedList<>();
                if (!rawLocation.equals(location)) {
                    vulnReleases.addAll(sharedReleaseService.findReleaseUuidsWithVulnerabilityInBranch(analysisData.getOrg(), branchUuid, location, findingId));
                }
                vulnReleases.addAll(sharedReleaseService.findReleaseUuidsWithVulnerabilityInBranch(analysisData.getOrg(), branchUuid, rawLocation, findingId));
				return vulnReleases;
			case VIOLATION:
                List<UUID> violReleases = new LinkedList<>();
                if (!rawLocation.equals(location)) {
                    violReleases.addAll(sharedReleaseService.findReleaseUuidsWithViolationInBranch(analysisData.getOrg(), branchUuid, location, findingId));
                }
				violReleases.addAll(sharedReleaseService.findReleaseUuidsWithViolationInBranch(analysisData.getOrg(), branchUuid, rawLocation, findingId));
                return violReleases;
			case WEAKNESS:
				return sharedReleaseService.findReleaseUuidsWithWeaknessInBranch(analysisData.getOrg(), branchUuid, location, findingId);
			default:
				log.warn("Unknown finding type: {}", analysisData.getFindingType());
				return List.of();
		}
	}

	/**
	 * UUIDs of releases affected by the vulnerability analysis in a specific component.
	 */
	private List<UUID> findAffectedReleaseUuidsInComponent(VulnAnalysisData analysisData) {
        String location = analysisData.getLocation();
		String rawLocation = analysisData.getRawLocation();
		String findingId = analysisData.getFindingId();
		UUID componentUuid = analysisData.getScopeUuid();

		switch (analysisData.getFindingType()) {
			case VULNERABILITY:
                List<UUID> vulnReleases = new LinkedList<>();
                if (!rawLocation.equals(location)) {
                    vulnReleases.addAll(sharedReleaseService.findReleaseUuidsWithVulnerabilityInComponent(analysisData.getOrg(), componentUuid, location, findingId));
                }
                vulnReleases.addAll(sharedReleaseService.findReleaseUuidsWithVulnerabilityInComponent(analysisData.getOrg(), componentUuid, rawLocation, findingId));
				return vulnReleases;
			case VIOLATION:
                List<UUID> violReleases = new LinkedList<>();
                if (!rawLocation.equals(location)) {
                    violReleases.addAll(sharedReleaseService.findReleaseUuidsWithViolationInComponent(analysisData.getOrg(), componentUuid, location, findingId));
                }
				violReleases.addAll(sharedReleaseService.findReleaseUuidsWithViolationInComponent(analysisData.getOrg(), componentUuid, rawLocation, findingId));
                return violReleases;
			case WEAKNESS:
				return sharedReleaseService.findReleaseUuidsWithWeaknessInComponent(analysisData.getOrg(), componentUuid, location, findingId);
			default:
				log.warn("Unknown finding type: {}", analysisData.getFindingType());
				return List.of();
		}
	}

	/**
	 * UUIDs of releases affected by the vulnerability analysis org-wide.
	 */
	private List<UUID> findAffectedReleaseUuids(VulnAnalysisData analysisData) {
        String location = analysisData.getLocation();
		String rawLocation = analysisData.getRawLocation();
		String findingId = analysisData.getFindingId();

		switch (analysisData.getFindingType()) {
			case VULNERABILITY:
                List<UUID> vulnReleases = new LinkedList<>();
                if (!rawLocation.equals(location)) {
                    vulnReleases.addAll(sharedReleaseService.findReleaseUuidsWithVulnerability(analysisData.getOrg(), location, findingId));
                }
                vulnReleases.addAll(sharedReleaseService.findReleaseUuidsWithVulnerability(analysisData.getOrg(), rawLocation, findingId));
				return vulnReleases;
			case VIOLATION:
                List<UUID> violReleases = new LinkedList<>();
                if (!rawLocation.equals(location)) {
                    violReleases.addAll(sharedReleaseService.findReleaseUuidsWithViolation(analysisData.getOrg(), location, findingId));
                }
				violReleases.addAll(sharedReleaseService.findReleaseUuidsWithViolation(analysisData.getOrg(), rawLocation, findingId));
                return violReleases;
			case WEAKNESS:
				return sharedReleaseService.findReleaseUuidsWithWeakness(analysisData.getOrg(), location, findingId);
			default:
				log.warn("Unknown finding type: {}", analysisData.getFindingType());
				return List.of();
		}
	}
}
