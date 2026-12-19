/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.oss;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.CommonVariables;
import io.reliza.common.SidPurlUtils;
import io.reliza.common.CommonVariables.SidPurlMode;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TableName;
import io.reliza.common.Utils;
import io.reliza.common.Utils.UuidDiff;
import io.reliza.common.ValidationResult;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.Branch;
import io.reliza.model.BranchData;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.AutoIntegrateState;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.ComponentData;
import io.reliza.model.DisplayedVersion;
import io.reliza.model.ComponentData.ConditionGroup;
import io.reliza.model.GenericReleaseData;
import io.reliza.model.OrganizationData;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ParentRelease;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseInventoryInputs;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.ReleaseData.ReleaseUpdateAction;
import io.reliza.model.ReleaseData.ReleaseUpdateEvent;
import io.reliza.model.ReleaseData.ReleaseUpdateScope;
import io.reliza.model.ReleaseData.ReservationEndedBy;
import io.reliza.model.ReleaseData.UpdateReleaseStrength;
import io.reliza.model.SourceCodeEntryData;
import io.reliza.model.VcsRepositoryData;
import io.reliza.model.VersionAssignment;
import io.reliza.model.VersionAssignment.AssignmentTypeEnum;
import io.reliza.model.VersionAssignment.VersionTypeEnum;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.common.TxUtils;
import io.reliza.service.ComponentLockService;
import io.reliza.service.ComponentLockService.LockedOperation;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import io.reliza.service.AcollectionService;
import io.reliza.service.ArtifactAttachmentGuard;
import io.reliza.service.ArtifactRetentionLock;
import io.reliza.service.ArtifactRetentionLock.Retention;
import io.reliza.service.ArtifactService;
import io.reliza.service.DeclaredLicenses;
import io.reliza.service.ReleaseRebomService;
import io.reliza.service.ReleaseService;
import io.reliza.service.AuditService;
import io.reliza.service.BranchService;
import io.reliza.service.DependencyPatternService;
import io.reliza.service.GetComponentService;
import io.reliza.service.GetSourceCodeEntryService;
import io.reliza.service.ReleaseChangeHook;
import io.reliza.dto.ChangelogRecords.CommitRecord;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.SbomComponentService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.SourceCodeEntryService;
import io.reliza.service.VariantService;
import io.reliza.service.VcsRepositoryService;
import io.reliza.service.VersionAssignmentService;
import io.reliza.versioning.Version.VersionHelper;
import io.reliza.versioning.VersionApi;
import io.reliza.versioning.VersionApi.ActionEnum;
import lombok.extern.slf4j.Slf4j;
import io.reliza.versioning.VersionUtils;

@Slf4j
@Service
public class OssReleaseService {
	
	// New notifications path: release events flow through the shared outbox
	// producer (ReleaseChangeHookImpl) for async fan-out, replacing the legacy
	// inline NotificationService.processReleaseEvent dispatch.
	@Autowired(required = false)
	private ReleaseChangeHook releaseChangeHook;
	
	@Autowired
	private AuditService auditService;
	
	@Autowired
	private BranchService branchService;
	
	@Autowired
	private DependencyPatternService dependencyPatternService;
	
	@Autowired
	private SharedReleaseService sharedReleaseService;
	
	@Autowired
	private GetComponentService getComponentService;

	@Autowired
	private ComponentLockService componentLockService;

	@Autowired
	private GetOrganizationService getOrganizationService;

	@Autowired
	private VersionAssignmentService versionAssignmentService;
	
	@Autowired
	private GetSourceCodeEntryService getSourceCodeEntryService;
	
	@Autowired
	private VcsRepositoryService vcsRepositoryService;
	
	@Autowired
	private VariantService variantService;
		
	@Autowired
	private AcollectionService acollectionService;

	@Autowired
	private ArtifactService artifactService;

	@Autowired
	private ArtifactAttachmentGuard artifactAttachmentGuard;

	@Lazy
	@Autowired
	private ArtifactRetentionLock artifactRetentionLock;
			
	@Autowired
	@Lazy
	private SbomComponentService sbomComponentService;

	@Autowired
	@Lazy
	private OssPullRequestAggregatorService pullRequestAggregatorService;

	@Autowired
	@Lazy
	private ReleaseService releaseService;

	@Autowired
	private ReleaseRebomService releaseRebomService;

	// Self-proxy so the per-feature-set @Transactional methods run through the
	// Spring proxy (off-request workers have no ambient transaction).
	@Autowired
	@Lazy
	private OssReleaseService self;

	private static final int AUTO_INTEGRATE_BACKOFF_SECONDS = 120;
	private static final int AUTO_INTEGRATE_LEASE_SECONDS = 600;

	/**
	 * Rate limit of the ERROR checkProductParents logs for a product release over another org's
	 * parents, keyed on the feature set and the refused parents: every automatic trigger re-finds
	 * the same bad dependency until an operator fixes it.
	 */
	static final Duration FOREIGN_PARENT_LOG_INTERVAL = Duration.ofHours(1);
	private final Map<String, Instant> lastForeignParentReport = new ConcurrentHashMap<>();

	private final ReleaseRepository repository;

	@PersistenceContext
	private EntityManager entityManager;
	
	OssReleaseService(ReleaseRepository repository) {
		this.repository = repository;
	}

	public enum AcollectionMode { RESOLVE, SKIP }

	@Transactional
	public Release saveRelease (Release r, ReleaseData rd, WhoUpdated wu) {
		return saveRelease(r, rd, wu, true, AcollectionMode.RESOLVE);
	}

	@Transactional
	public Release saveRelease (Release r, ReleaseData rd, WhoUpdated wu, boolean considerTriggers) {
		return saveRelease(r, rd, wu, considerTriggers, AcollectionMode.RESOLVE);
	}

	@Transactional
	public Release saveRelease (Release r, ReleaseData rd, WhoUpdated wu, AcollectionMode acollectionMode) {
		return saveRelease(r, rd, wu, true, acollectionMode);
	}

	@Transactional
	public Release saveRelease (Release r, ReleaseData rd, WhoUpdated wu, boolean considerTriggers, AcollectionMode acollectionMode) {
		return saveRelease(r, Utils.dataToRecord(rd), rd, wu, considerTriggers, acollectionMode);
	}

	@Transactional
	public Release saveRelease (Release r, Map<String,Object> recordData, WhoUpdated wu) {
		return saveRelease (r, recordData, null, wu, true, AcollectionMode.RESOLVE);
	}
			
	@Transactional
	public Release saveRelease (Release r, Map<String,Object> recordData, WhoUpdated wu, boolean considerTriggers) {
		return saveRelease (r, recordData, null, wu, considerTriggers, AcollectionMode.RESOLVE);
	}
	
	@Transactional
	public Release saveRelease (Release r, Map<String,Object> recordData, WhoUpdated wu, AcollectionMode acollectionMode) {
		return saveRelease (r, recordData, null, wu, true, acollectionMode);
	}
	
	@Transactional
	public Release saveRelease (Release r, Map<String,Object> recordData, WhoUpdated wu, boolean considerTriggers, AcollectionMode acollectionMode) {
		return saveRelease(r, recordData, null, wu, considerTriggers, acollectionMode);
	}

	@Transactional
	public Release saveRelease (Release r, Map<String,Object> recordData, ReleaseData rd, WhoUpdated wu, boolean considerTriggers, AcollectionMode acollectionMode) {
		// let's add some validation here
		// per schema version 0 we require that schema version 0 has name and project
		if (null == recordData || recordData.isEmpty() ||  null == recordData.get(CommonVariables.VERSION_FIELD)) {
			throw new IllegalStateException("Release must have record data");
		}
		
		Release rValidate = new Release();
		rValidate.setRecordData(recordData);
		ReleaseData rdValidated = ReleaseData.dataFromRecord(rValidate);
		
		ValidationResult vr = ReleaseData.validateReleaseData(rdValidated);
		if (!vr.isValid()) {
			throw new IllegalStateException(vr.getSingleStringError());
		}
		Optional<Release> or = sharedReleaseService.getRelease(r.getUuid());
		// SAFE-3 REQ-319 (a), d13: the stored inventory inputs, copied before any setter on r below;
		// or can be the managed instance r itself, which holds the new record after setRecordData.
		ReleaseInventoryInputs inventoryBefore = or.map(x -> ReleaseInventoryInputs.of(ReleaseData.dataFromRecord(x))).orElse(null);
		ReleaseInventoryInputs inventoryAfter = ReleaseInventoryInputs.of(rdValidated);
		if (or.isPresent()) {
			r.setRevision(r.getRevision() + 1);
			r.setLastUpdatedDate(ZonedDateTime.now());
			auditService.createAndSaveAuditRecord(TableName.RELEASES, r);
		}
		r.setRecordData(recordData);
		if (rd != null) {
			r.setMetrics(rd.getMetrics() != null ? Utils.OM.convertValue(rd.getMetrics(), LinkedHashMap.class) : null);
			r.setApprovalEvents(rd.getApprovalEvents() != null
				? rd.getApprovalEvents().stream().map(e -> (Map<String,Object>) Utils.OM.convertValue(e, LinkedHashMap.class)).toList()
				: null);
			r.setUpdateEvents(rd.getUpdateEvents() != null ? ReleaseData.updateEventRecords(rd.getUpdateEvents()) : null);
		}
		log.debug("setting release recordData:{}", recordData);
		r = (Release) WhoUpdated.injectWhoUpdatedData(r, wu);
		r = repository.save(r);
		if (inventoryAfter.changedFrom(inventoryBefore)) {
			// the release's inventory reads these fields: request its reconcile in this transaction
			sbomComponentService.requestReconcile(r.getUuid());
		}
		if (acollectionMode == AcollectionMode.RESOLVE) acollectionService.resolveReleaseCollection(r.getUuid(), wu);
		// Re-aggregate any open PR whose commits[] includes this release's
		// SCE. Covers the case where a release is created/updated without
		// a VALIDATE_PR trigger firing (e.g. fresh release attached to an
		// existing PR head, or lifecycle change to CANCELLED/REJECTED).
		try {
			ReleaseData savedRd = ReleaseData.dataFromRecord(r);
			pullRequestAggregatorService.recomputeForReleaseSce(savedRd, wu);
		} catch (Exception e) {
			log.warn("PR aggregator recompute failed after release save {}: {}", r.getUuid(), e.getMessage());
		}
		return r;
	}
	
	public Optional<ReleaseData> getReleasePerProductComponent (UUID orgUuid, UUID projectUuid, UUID productUuid, 
				String branch) throws RelizaException {
					return getReleasePerProductComponent(orgUuid, projectUuid, productUuid, branch, ReleaseLifecycle.ASSEMBLED);
		}
	
	public Optional<ReleaseData> getReleasePerProductComponent (UUID orgUuid, UUID componentUuid, UUID productUuid, 
			String branch, ReleaseLifecycle lifecycle) throws RelizaException {
		return getReleasePerProductComponent(orgUuid, componentUuid, productUuid, branch, lifecycle, null);
	}
	/**
	 * 
	 * @param orgUuid needed for the case if we're dealing with external org project - we need to supply our org here
	 * @param componentUuid
	 * @param productUuid
	 * @param branch
	 * @param et
	 * @param status
	 * @return
	 * @throws RelizaException
	 */
	public Optional<ReleaseData> getReleasePerProductComponent (UUID orgUuid, UUID componentUuid, UUID productUuid, 
				String branch, ReleaseLifecycle lifecycle, ConditionGroup cg) throws RelizaException {
		Optional<ReleaseData> retRd = Optional.empty();
		Optional<ReleaseData> optRd = Optional.empty();

		UUID projectOrProductToResolve = (null == productUuid) ? componentUuid : productUuid;

		Optional<Branch> b = branchService.findBranchByName(projectOrProductToResolve, branch);
		
		if (b.isPresent()) {
			optRd = sharedReleaseService.getReleaseDataOfBranch(orgUuid, b.get().getUuid(), lifecycle);
		}
		
		if (optRd.isPresent() && null == productUuid) {
			retRd = optRd;
		} else if (optRd.isPresent()) {
			List<ReleaseData> components = sharedReleaseService.unwindReleaseDependencies(optRd.get())
											.stream()
											.collect(Collectors.toList());
			Iterator<ReleaseData> componentIter = components.iterator();
			while (retRd.isEmpty() && componentIter.hasNext()) {
				ReleaseData rd = componentIter.next();
				if (componentUuid.equals(rd.getComponent())) {
					retRd = Optional.of(rd);
				}
			}
		}
		return retRd;
	}
	
	/**
	 * Get the latest release before the specified version.
	 * If no release with upToVersion exists, throws RelizaException.
	 */
	public Optional<ReleaseData> getReleaseBeforeVersion(UUID orgUuid, UUID componentUuid, UUID productUuid,
			String branch, ReleaseLifecycle lifecycle, ConditionGroup cg, String upToVersion) throws RelizaException {
		
		UUID componentOrProductToResolve = (null == productUuid) ? componentUuid : productUuid;
		Optional<Branch> b = branchService.findBranchByName(componentOrProductToResolve, branch);
		
		if (b.isEmpty()) {
			return Optional.empty();
		}
		
		BranchData bd = BranchData.branchDataFromDbRecord(b.get());
		ComponentData cd = getComponentService.getComponentData(bd.getComponent()).get();
		
		// Get all releases on the branch sorted by version (descending - latest first)
		List<GenericReleaseData> releases = sharedReleaseService
				.listReleaseDataOfBranch(bd.getUuid(), orgUuid, lifecycle, SharedReleaseService.DEFAULT_NUM_RELEASES);
		releases.sort(new ReleaseData.ReleaseVersionComparator(cd.getVersionSchema(), bd.getVersionSchema()));
		
		// Find the release with upToVersion
		int upToVersionIndex = -1;
		for (int i = 0; i < releases.size(); i++) {
			if (upToVersion.equals(releases.get(i).getVersion())) {
				upToVersionIndex = i;
				break;
			}
		}
		
		if (upToVersionIndex == -1) {
			// upToVersion not found - fall back to latest release behavior
			return getReleasePerProductComponent(orgUuid, componentUuid, productUuid, branch, lifecycle, cg);
		}
		
		// Get the release immediately after in the sorted list (which is the previous version)
		if (upToVersionIndex + 1 >= releases.size()) {
			return Optional.empty(); // No release before upToVersion
		}
		
		ReleaseData previousRelease = (ReleaseData) releases.get(upToVersionIndex + 1);
		
		// Handle product case - find component release within product release
		if (null != productUuid) {
			List<ReleaseData> components = sharedReleaseService.unwindReleaseDependencies(previousRelease)
					.stream()
					.collect(Collectors.toList());
			for (ReleaseData rd : components) {
				if (componentUuid.equals(rd.getComponent())) {
					return Optional.of(rd);
				}
			}
			return Optional.empty();
		}
		
		return Optional.of(previousRelease);
	}
	/**
	 * Release trigger processing - PART OF REARM PRO. Kept
	 * {@code @Transactional} (REQUIRED) regardless: the scheduled metrics
	 * recompute invokes this with no ambient transaction, and the contract
	 * (guarded by ScheduledTriggerTransactionGuardTest) is that
	 * processRelease is the transaction boundary above the MANDATORY
	 * ReleaseChangeHook hooks for anything this method ever does.
	 */
	@Transactional
	public void processRelease (UUID releaseId) {
	}
	@Transactional
	public Release updateReleaseLifecycle (UUID releaseId, ReleaseLifecycle newLifecycle, WhoUpdated wu) {
		return updateReleaseLifecycle(releaseId, newLifecycle, wu, true, null, null);
	}

	@Transactional
	public Release updateReleaseLifecycle (UUID releaseId, ReleaseLifecycle newLifecycle, WhoUpdated wu, boolean considerTriggers) {
		return updateReleaseLifecycle(releaseId, newLifecycle, wu, considerTriggers, null, null);
	}

	/**
	 * Canonical overload — accepts the firing trigger's UUID and a
	 * human-readable reason string. Both are recorded on the LIFECYCLE
	 * {@link ReleaseUpdateEvent} so the audit / UI can answer "why did
	 * this release move to REJECTED?" without cross-referencing the
	 * component definition. {@code triggerUuid} populates {@code objectId};
	 * {@code reason} populates the new {@code message} field. Pass null
	 * for both on manual / UI-driven transitions where there is no
	 * trigger-side context to record.
	 */
	@Transactional
	public Release updateReleaseLifecycle (UUID releaseId, ReleaseLifecycle newLifecycle, WhoUpdated wu,
			boolean considerTriggers, UUID triggerUuid, String reason) {
		return updateReleaseLifecycle(releaseId, newLifecycle, wu, considerTriggers, triggerUuid, reason, null);
	}

	/**
	 * End a PENDING reservation unbuilt (to CANCELLED or REJECTED) and record who ended it on the
	 * LIFECYCLE event.
	 *
	 * <p>Decided under a write lock on the row, on its committed state, not as the caller last saw
	 * it: addrelease may have completed the reservation since. Then the scheduler leaves it alone (it
	 * is no longer abandoned), and a person's move is an ordinary lifecycle change. addrelease
	 * completing a reservation takes the same lock (createRelease), so neither write can overwrite
	 * the other. Reloading the row discards unflushed changes the caller made to this release in the
	 * same transaction: call it before touching the release, not after.
	 */
	@Transactional
	public Release endReservation (UUID releaseId, ReleaseLifecycle newLifecycle, WhoUpdated wu,
			ReservationEndedBy endedBy) throws RelizaException {
		Release r = repository.findByIdWriteLocked(releaseId)
				.orElseThrow(() -> new RelizaException("Release not found: " + releaseId));
		// The lock statement does not discard a copy already in the persistence context -- the
		// mutation path loaded the release before calling here -- so read the committed row.
		entityManager.refresh(r);
		if (!ReleaseData.endsReservation(ReleaseData.dataFromRecord(r).getLifecycle(), newLifecycle)
				&& endedBy == ReservationEndedBy.SCHEDULER) {
			log.debug("release {} is no longer a pending reservation, not cancelling it", releaseId);
			return r;
		}
		return updateReleaseLifecycle(releaseId, newLifecycle, wu, true, null, null, endedBy);
	}

	private Release updateReleaseLifecycle (UUID releaseId, ReleaseLifecycle newLifecycle, WhoUpdated wu,
			boolean considerTriggers, UUID triggerUuid, String reason, ReservationEndedBy endedBy) {
		Release r = sharedReleaseService.getRelease(releaseId).get();
		ReleaseData rd = ReleaseData.dataFromRecord(r);
		ReleaseLifecycle oldLifecycle = rd.getLifecycle();
		rd.setLifecycle(newLifecycle);
		ReleaseUpdateEvent rue = new ReleaseUpdateEvent(ReleaseUpdateScope.LIFECYCLE, ReleaseUpdateAction.CHANGED, oldLifecycle.name(),
				newLifecycle.name(), null, null, ZonedDateTime.now(), wu,
				ReleaseData.endsReservation(oldLifecycle, newLifecycle)
						|| (ReleaseLifecycle.isEnded(oldLifecycle) && ReleaseLifecycle.isEnded(newLifecycle))
						? endedBy : null);
		rd.addUpdateEvent(rue);
		r = saveRelease(r, rd, wu, considerTriggers);
		ReleaseData savedRd = ReleaseData.dataFromRecord(r);
		processReleaseLifecycleEvents(savedRd, newLifecycle, oldLifecycle);
		if (newLifecycle.ordinal() > oldLifecycle.ordinal()
				&& newLifecycle.ordinal() <= ReleaseLifecycle.GENERAL_AVAILABILITY.ordinal()) {
			cascadeLifecycleToComponents(savedRd, newLifecycle, wu, new HashSet<>());
		}
		// Crossing up into ">= ASSEMBLED" is the all-BOMs-uploaded signal: enqueue
		// a reconcile so the drain re-evaluates the once-per-release BOM-diff
		// notification under the now-eligible lifecycle gate. Idempotent —
		// markSbomReconcileRequested no-ops if a request is already pending.
		if (oldLifecycle.ordinal() < ReleaseLifecycle.ASSEMBLED.ordinal()
				&& newLifecycle.ordinal() >= ReleaseLifecycle.ASSEMBLED.ordinal()) {
			sbomComponentService.requestReconcile(releaseId);
		}
		return r;
	}

	/**
	 * Bulk-advance every release of {@code componentUuid} whose lifecycle
	 * is {@code ≥ GENERAL_AVAILABILITY && < targetLifecycle} to
	 * {@code targetLifecycle}. Pre-GA releases (PENDING / DRAFT / ASSEMBLED
	 * / READY_TO_SHIP) and terminal-state releases (CANCELLED / REJECTED)
	 * stay where they are, as do releases already at or beyond the target.
	 *
	 * <p>Each bumped release goes through the standard
	 * {@link #updateReleaseLifecycle(UUID, ReleaseLifecycle, WhoUpdated)}
	 * path so the LIFECYCLE-CHANGED update event is recorded normally and
	 * any downstream lifecycle-event triggers fire. Caller transaction
	 * boundary is honoured by the @Transactional on this method — partial
	 * failure rolls all bumps back together.
	 *
	 * <p>Caller validates that {@code targetLifecycle.ordinal() >
	 * GENERAL_AVAILABILITY.ordinal()} (ordinal-bounded so future enum
	 * additions don't need a code change). GA itself isn't a meaningful
	 * bulk target.
	 *
	 * @return the UUIDs of the releases that were actually bumped
	 */
	@Transactional
	public List<UUID> bulkUpdateComponentReleaseLifecycle(UUID componentUuid, ReleaseLifecycle targetLifecycle, WhoUpdated wu) {
		final int gaOrdinal = ReleaseLifecycle.GENERAL_AVAILABILITY.ordinal();
		final int targetOrdinal = targetLifecycle.ordinal();
		List<UUID> bumped = new LinkedList<>();
		var releases = sharedReleaseService.listReleaseDatasOfComponent(componentUuid, 1000, 0);
		for (var rd : releases) {
			ReleaseLifecycle lc = rd.getLifecycle();
			if (lc == null) continue;
			int lcOrdinal = lc.ordinal();
			// Eligible: at-or-past GA, but strictly below the target.
			// Pre-GA, CANCELLED, REJECTED all sit below GA in the enum
			// ordering, so the lower bound naturally excludes them.
			if (lcOrdinal < gaOrdinal || lcOrdinal >= targetOrdinal) continue;
			updateReleaseLifecycle(rd.getUuid(), targetLifecycle, wu);
			bumped.add(rd.getUuid());
		}
		return bumped;
	}

	private void cascadeLifecycleToComponents(ReleaseData rd, ReleaseLifecycle newLifecycle, WhoUpdated wu, Set<UUID> visited) {
		if (!visited.add(rd.getUuid())) return;
		if (rd.getParentReleases() == null || rd.getParentReleases().isEmpty()) return;
		for (ParentRelease pr : rd.getParentReleases()) {
			Optional<ReleaseData> ocrd = sharedReleaseService.getReleaseData(pr.getRelease());
			if (ocrd.isEmpty()) continue;
			ReleaseData crd = ocrd.get();
			if (crd.getLifecycle().ordinal() < newLifecycle.ordinal()) {
				Release updated = updateReleaseLifecycle(crd.getUuid(), newLifecycle, wu, false);
				crd = ReleaseData.dataFromRecord(updated);
			}
			cascadeLifecycleToComponents(crd, newLifecycle, wu, visited);
		}
	}
	
	/**
	 * Fills identifiers on releases that have none. Releases that already carry any
	 * identifier are left alone; v1 does not productize a "rebuild sid on identified
	 * releases" flow.
	 */
	@Transactional
	public ReleaseData updateReleaseIdentifiersFromComponent (ReleaseData rd, WhoUpdated wu) throws RelizaException {
		if (null == rd.getIdentifiers() || rd.getIdentifiers().isEmpty()) {
			Release r = sharedReleaseService.getRelease(rd.getUuid()).get();
			ComponentData cd = getComponentService.getComponentData(rd.getComponent()).get();
			final UUID orgUuid = rd.getOrg(); // effectively final for the lambda below
			OrganizationData org = getOrganizationService.getOrganizationData(orgUuid)
					.orElseThrow(() -> new RelizaException("Organization not found: " + orgUuid));
			var buildResult = sharedReleaseService.buildReleaseIdentifiers(cd, org, rd.getVersion(),
					rd.getSidComponentName(), null);
			List<RearmIdentifier> identifiers = buildResult.identifiers();
			if (null != identifiers && !identifiers.isEmpty()) {
				rd.setIdentifiers(identifiers);
				if (buildResult.sidComponentNameSnapshot() != null) {
					rd.setSidComponentName(buildResult.sidComponentNameSnapshot());
				}
				r = saveRelease(r, rd, wu, false);
				rd = ReleaseData.dataFromRecord(r);
			}
		}
		return rd;
	}

	public void updateComponentReleasesWithIdentifiers (UUID componentUuid, WhoUpdated wu) throws RelizaException {
		// Top-of-batch org policy validation (design §4.3). Fail before loading any
		// release row when the org is ENABLED_STRICT with empty/invalid authority
		// segments — otherwise the first per-release resolve would throw a release-
		// scoped error for what is actually an org-scoped misconfiguration, after we'd
		// already paid the cost of loading up to 100k releases.
		ComponentData cd = getComponentService.getComponentData(componentUuid)
				.orElseThrow(() -> new RelizaException("Component not found: " + componentUuid));
		OrganizationData org = getOrganizationService.getOrganizationData(cd.getOrg())
				.orElseThrow(() -> new RelizaException("Organization not found: " + cd.getOrg()));
		OrganizationData.Settings settings = org.getSettings();
		if (settings != null && settings.getSidPurlModeOrDefault() == SidPurlMode.ENABLED_STRICT) {
			SidPurlUtils.ValidationResult vr = SidPurlUtils.validateAuthoritySegments(
					settings.getSidAuthoritySegments());
			if (!vr.valid()) {
				throw new RelizaException("Cannot refresh component identifiers: org sidPurlMode="
						+ "ENABLED_STRICT requires valid sidAuthoritySegments (" + vr.error() + ")");
			}
		}

		var compRDs = sharedReleaseService.listReleaseDatasOfComponent(componentUuid, 100000, 0);
		// for-loop (not forEach) so the checked RelizaException propagates and aborts the batch.
		List<UUID> filled = new ArrayList<>();
		for (ReleaseData rd : compRDs) {
			boolean hadNone = null == rd.getIdentifiers() || rd.getIdentifiers().isEmpty();
			ReleaseData after = updateReleaseIdentifiersFromComponent(rd, wu);
			if (hadNone && null != after.getIdentifiers() && !after.getIdentifiers().isEmpty()) {
				filled.add(after.getUuid());
			}
		}
		// A fill is a preferred-purl change from none: one invalidation of the filled releases and the
		// products above them, in this transaction (SCORE-71 ADR-2 (c)).
		if (!filled.isEmpty()) {
			int n = releaseRebomService.invalidateRowsOfAndAbove(cd.getOrg(), filled);
			log.info("merged SBOM rows of {} release(s) invalidated: identifiers filled on {} release(s) of component {} from its own; the next export or merge rebuilds them (SCORE-71)",
					n, filled.size(), componentUuid);
		}
	}
	
	@Transactional
	public Release updateRelease (ReleaseDto releaseDto, WhoUpdated wu) throws RelizaException {
		return updateRelease(releaseDto, UpdateReleaseStrength.DRAFT_ONLY, wu);
	}

	@Transactional
	public Release updateReleaseTagsMeta (ReleaseDto releaseDto, WhoUpdated wu) throws RelizaException {
		ReleaseDto tagsMetaDto = ReleaseDto.builder()
			.uuid(releaseDto.getUuid())
			.tags(releaseDto.getTags())
			.notes(releaseDto.getNotes())
			.build();
		return updateRelease(tagsMetaDto, UpdateReleaseStrength.FULL, wu);
	}
	
	/**
	 * Updates release based on dto
	 * @param releaseDto
	 * @param strength - controls lifecycle enforcement for assembly-affecting updates
	 * @param wu
	 * @return
	 * @throws RelizaException 
	 */
	@Transactional
	public Release updateRelease (ReleaseDto releaseDto, UpdateReleaseStrength strength, WhoUpdated wu) throws RelizaException {
		// Content changes are refused while locked; the lifecycle is not, deliberately. A locked
		// release can still be rejected or cancelled -- a lock stops work being built on an
		// unresolved problem, it does not trap a release in place.
		if (null != releaseDto.getUuid()) {
			sharedReleaseService.getReleaseData(releaseDto.getUuid()).ifPresent(existing ->
				componentLockService.assertUnlocked(existing.getComponent(), existing.getBranch(),
						LockedOperation.RELEASE_CONTENT));
		}
		Release r = null;
		// locate and lock release in db: FDAW-5, the retention check of a dropped artifact and an act's
		// commit both decide under this row's write lock, each seeing the other's commit.
		Optional<Release> rOpt = repository.findByIdWriteLocked(releaseDto.getUuid());
		rOpt.ifPresent(entityManager::refresh);
		if (rOpt.isPresent()) {
			r = rOpt.get();
			ReleaseData rData = ReleaseData.dataFromRecord(r);
			ReleaseLifecycle oldLifecycle = rData.getLifecycle();
			boolean isAssemblyAllowed = ReleaseLifecycle.isAssemblyAllowed(rData.getLifecycle());
			boolean isAssemblyRequested = ReleaseDto.isAssemblyRequested(releaseDto);
			boolean permitted = true;
			if (isAssemblyRequested) {
				switch (strength) {
				case UpdateReleaseStrength.FULL:
					permitted = true;
					break;
				case UpdateReleaseStrength.DRAFT_PENDING:
					permitted = isAssemblyAllowed; // DRAFT or PENDING
					break;
				case UpdateReleaseStrength.DRAFT_ONLY:
					permitted = (rData.getLifecycle() == ReleaseLifecycle.DRAFT);
					break;
				default:
					permitted = false;
					break;
				}
			}
			if (!permitted) {
				throw new RelizaException("Cannot update release in the current lifecycle with requested properties");
			}
			doUpdateRelease (r, rData, releaseDto, wu);
		}
		
		return r;
	}
	

	/**
	 * One rule for the references a release stores to other rows by uuid: every source code entry
	 * (sourceCodeEntry, commits[]) and every parent release must exist and be referenceable from
	 * {@code org} -- the release's own organization, see
	 * {@link SharedReleaseService#isReferenceableFromOrg}. Without it a caller with write access to
	 * one release could point it at another organization's commit or release and read that row back
	 * through the release.
	 *
	 * <p>Pass only what is being newly set: a reference already stored on the release is not
	 * re-checked, so an update that merely echoes it back is never refused because of it.
	 *
	 * <p>A null entry and the all-zero {@link SourceCodeEntryData#NULL_SCE_UUID} are refused as
	 * source code entries. getSceDataList answers both with a synthetic "details unavailable"
	 * placeholder for read-side rendering; the org-scoped getReferenceableSceDataList used here
	 * leaves them out, so they count as not found rather than passing for an existing entry.
	 *
	 * <p>A uuid that does not exist and one owned by another organization get the same message, so
	 * the refusal cannot be used to probe for other organizations' uuids.
	 */
	private void validateReleaseReferences (UUID org, Collection<UUID> sceUuids,
			Collection<UUID> parentReleaseUuids) throws RelizaException {
		boolean hasSces = null != sceUuids && !sceUuids.isEmpty();
		boolean hasParents = null != parentReleaseUuids && !parentReleaseUuids.isEmpty();
		if (null == org && (hasSces || hasParents)) {
			throw new RelizaException("Release organization is required when setting source code entries or parent releases");
		}
		if (hasSces) {
			Set<UUID> found = getSourceCodeEntryService.getReferenceableSceDataList(sceUuids, org).stream()
					.map(SourceCodeEntryData::getUuid).collect(Collectors.toSet());
			List<UUID> refused = new LinkedHashSet<>(sceUuids).stream().filter(u -> !found.contains(u)).toList();
			if (!refused.isEmpty()) {
				throw new RelizaException("Source code entry not found in this organization: " + refused);
			}
		}
		if (hasParents) {
			UnreferenceableParents refused = findUnreferenceableParentReleases(org, parentReleaseUuids);
			if (!refused.isEmpty()) {
				throw new RelizaException("Parent release not found in this organization: " + refused.refused());
			}
		}
	}

	/**
	 * Parent release uuids a release of some org may not reference. {@code refused} is every one of
	 * them in the order requested -- missing and foreign interleaved as the caller sent them, so the
	 * user-facing refusal does not tell which of them exists in another org by where it is listed.
	 * {@code foreign} is the subset that exists in another org, mapped to its component; the rest
	 * are missing (no such release visible, or null).
	 */
	public record UnreferenceableParents(List<UUID> refused, Map<UUID, UUID> foreign) {
		public boolean isEmpty() {
			return refused.isEmpty();
		}

		public List<UUID> missing() {
			return refused.stream().filter(u -> !foreign.containsKey(u)).toList();
		}
	}

	/** One batch read; see {@link UnreferenceableParents}. Empty when every parent is fine. */
	public UnreferenceableParents findUnreferenceableParentReleases (UUID org, Collection<UUID> parentReleaseUuids) {
		List<UUID> refused = new LinkedList<>();
		Map<UUID, UUID> foreign = new LinkedHashMap<>();
		if (null == parentReleaseUuids || parentReleaseUuids.isEmpty()) return new UnreferenceableParents(refused, foreign);
		Set<UUID> requested = new LinkedHashSet<>(parentReleaseUuids);
		Set<UUID> resolvable = requested.stream().filter(Objects::nonNull).collect(Collectors.toSet());
		Map<UUID, ReleaseData> found = resolvable.isEmpty() ? new HashMap<>()
				: sharedReleaseService.getReleaseDataListLight(resolvable).stream()
					.collect(Collectors.toMap(ReleaseData::getUuid, Function.identity(), (x, y) -> x));
		for (UUID u : requested) {
			ReleaseData prd = (null == u) ? null : found.get(u);
			if (null == prd) {
				refused.add(u);
			} else if (!SharedReleaseService.isReferenceableFromOrg(prd.getOrg(), org)) {
				refused.add(u);
				foreign.put(u, prd.getComponent());
			}
		}
		return new UnreferenceableParents(refused, foreign);
	}

	/**
	 * The rate limit of checkProductParents' ERROR: ALWAYS reports (and leaves the clock alone);
	 * RATE_LIMITED reports a {@code key} (feature set plus the sorted refused parents) at most once
	 * per {@link #FOREIGN_PARENT_LOG_INTERVAL} and stamps it when it does. Static over an explicit map
	 * so it can be tested without the clock or the log.
	 */
	static boolean shouldReportForeignParents (Map<String, Instant> lastReport, String key,
			ProductParentsLogging logging, Instant now) {
		if (ProductParentsLogging.ALWAYS == logging) return true;
		// compute, so two workers hitting the same key at once cannot both decide to report.
		boolean[] report = {false};
		lastReport.compute(key, (k, last) -> {
			if (null != last && !last.isBefore(now.minus(FOREIGN_PARENT_LOG_INTERVAL))) return last;
			report[0] = true;
			return now;
		});
		return report[0];
	}

	/** Outcome of {@link #checkProductParents}, i.e. what a product-release path does next. */
	public enum ProductParentsCheck {
		/** Every parent may be referenced: go on and mint. */
		REFERENCEABLE,
		/**
		 * A parent exists in another organization: a data problem only an operator can fix (a feature
		 * set or instance pointing across orgs). Skip the product release, do not retry -- every
		 * attempt would fail the same way. Wins over MISSING when both occur.
		 */
		FOREIGN,
		/**
		 * A parent is not visible. Nothing is minted; the auto-integrate caller re-queues the trigger
		 * on the existing backoff curve, the same as any failed integration on main. Parents are
		 * re-gathered on every attempt, so the retry ends once the dependency resolves differently,
		 * and a transient cause -- replication lag or visibility, if any is left -- recovers on a
		 * later attempt.
		 */
		MISSING
	}

	/** Whether a FOREIGN refusal is logged on every call or rate-limited. */
	public enum ProductParentsLogging {
		/** Automatic triggers, which re-find the same bad dependency on every run. */
		RATE_LIMITED,
		/** An operator's on-demand trigger, who should see why nothing was created. */
		ALWAYS
	}

	/**
	 * Pre-mint check for the paths that assemble a product release's parents themselves
	 * (auto-integrate, on-demand integrate, instance product generation). createRelease would refuse
	 * the same parents, but only after the version had been minted. A FOREIGN outcome logs an ERROR
	 * naming the feature set and the offending parent releases with their components; a MISSING one
	 * a WARN, since it is retried.
	 */
	public ProductParentsCheck checkProductParents (UUID featureSet, UUID org, Collection<ParentRelease> parents,
			String context, ProductParentsLogging logging) {
		UnreferenceableParents refused = findUnreferenceableParentReleases(org, (null == parents) ? List.of()
				: parents.stream().map(ParentRelease::getRelease).toList());
		if (refused.isEmpty()) return ProductParentsCheck.REFERENCEABLE;
		if (refused.foreign().isEmpty()) {
			log.warn("Not creating a product release for feature set {} of org {} ({}) yet: dependency release(s) {} "
					+ "not visible; left to the retry", featureSet, org, context, refused.missing());
			return ProductParentsCheck.MISSING;
		}
		String key = featureSet + "|" + refused.foreign().keySet().stream().map(UUID::toString).sorted()
				.collect(Collectors.joining(","));
		if (shouldReportForeignParents(lastForeignParentReport, key, logging, Instant.now())) {
			String offending = refused.foreign().entrySet().stream()
				.map(e -> "release " + e.getKey() + " (component " + e.getValue() + ")")
				.collect(Collectors.joining(", "));
			log.error("Skipping product release for feature set {} of org {} ({}): dependency release(s) of another "
					+ "organization: {}. Fix the feature set's dependencies; this is not retried.",
					featureSet, org, context, offending);
		}
		return ProductParentsCheck.FOREIGN;
	}

	private Release doUpdateRelease (final Release r, ReleaseData rData, ReleaseDto releaseDto, WhoUpdated wu) throws RelizaException {
		log.debug("updating exisiting rd, with dto: {}", releaseDto);
		// The commit and parent diffs, computed ONCE: what is validated here is exactly what is stored
		// and recorded as update events below. Order-preserving, so the refusal lists the newly
		// supplied references in the order the caller sent them.
		List<UuidDiff> commitDiff = Utils.diffUuidLists(rData.getCommits(), releaseDto.getCommits());
		List<UuidDiff> parentReleaseDiff = (null == releaseDto.getParentReleases()) ? List.of()
				: Utils.diffUuidLists(rData.getParentReleases().stream().map(ParentRelease::getRelease).toList(),
						releaseDto.getParentReleases().stream().map(ParentRelease::getRelease).toList());
		// Newly supplied references only -- see validateReleaseReferences. Ahead of everything
		// below, which mutates rData and archives detached artifacts before the save.
		List<UUID> newSces = new LinkedList<>();
		if (null != releaseDto.getSourceCodeEntry() && !releaseDto.getSourceCodeEntry().equals(rData.getSourceCodeEntry())) {
			newSces.add(releaseDto.getSourceCodeEntry());
		}
		commitDiff.stream().filter(cd -> cd.diffAction() == ReleaseUpdateAction.ADDED)
				.forEach(cd -> newSces.add(cd.object()));
		List<UUID> newParents = parentReleaseDiff.stream().filter(pd -> pd.diffAction() == ReleaseUpdateAction.ADDED)
				.map(UuidDiff::object).toList();
		validateReleaseReferences(rData.getOrg(), newSces, newParents);
		// sidComponentName is system-controlled. Reject mutation; allow idempotent pass.
		if (releaseDto.getSidComponentName() != null
				&& !releaseDto.getSidComponentName().equals(rData.getSidComponentName())) {
			throw new RelizaException("sidComponentName is immutable once set and may not be changed via release update "
					+ "(release " + r.getUuid() + ", existing=" + rData.getSidComponentName()
					+ ", attempted=" + releaseDto.getSidComponentName() + ")");
		}
		List<UuidDiff> artDiff = Utils.diffUuidLists(rData.getArtifacts(), releaseDto.getArtifacts());
		// An added artifact must be of the release's organization and not an agent session's (the
		// floor, SCORE-52 ADR-6), checked before the list is written.
		List<UUID> addedArtifacts = artDiff.stream().filter(ad -> ad.diffAction() == ReleaseUpdateAction.ADDED)
				.map(UuidDiff::object).toList();
		if (!addedArtifacts.isEmpty()) {
			artifactAttachmentGuard.refuseForeignAttachment(rData.getOrg(), rData.getComponent(), r.getUuid(),
					addedArtifacts);
		}
		// A generated artifact (of this release or any other) is never attached as inventory; refused
		// before anything is changed or saved. The synthetic list itself is not on the dto and stays.
		for (UuidDiff ad : artDiff) {
			if (ad.diffAction() == ReleaseUpdateAction.ADDED) {
				sharedReleaseService.assertNotGeneratedArtifact(rData, ad.object(),
						artifactService.getArtifactData(ad.object()).orElse(null));
			}
		}
		// FDAW-5: a dropped artifact a package version of this release pins is refused before anything
		// is written; one pinned only by another release's version is unbound and kept (never archived).
		List<UUID> removedArtifacts = artDiff.stream().filter(ad -> ad.diffAction() == ReleaseUpdateAction.REMOVED)
				.map(UuidDiff::object).toList();
		final Retention held = artifactRetentionLock.assertNotUnbindable(rData.getOrg(), r.getUuid(), removedArtifacts);
		if (!artDiff.isEmpty()) {
			rData.setArtifacts(releaseDto.getArtifacts());
			artDiff.forEach(ad -> {
				rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.ARTIFACT, ad.diffAction(), null, null,
					ad.object(), ZonedDateTime.now(), wu));
				if (ad.diffAction() == ReleaseUpdateAction.REMOVED) {
					Optional<ArtifactData> oad = artifactService.getArtifactData(ad.object());
					if (oad.isPresent()) {
						List<Release> or = sharedReleaseService.findReleasesByReleaseArtifact(ad.object(), oad.get().getOrg());
						boolean noOtherHolder = or.isEmpty() || (or.size() == 1 && or.get(0).getUuid().equals(r.getUuid()));
						if (noOtherHolder && held.retains(ad.object())) {
							log.info("artifact {} unbound from release {} and kept: pinned by {}", ad.object(), r.getUuid(),
									held.describe(ad.object()));
						} else if (noOtherHolder) {
							artifactService.archiveArtifact(ad.object(), wu);
						}
					}
				}
			});
		}
		if (StringUtils.isNotEmpty(releaseDto.getVersion()) && !releaseDto.getVersion().equals(rData.getVersion())) {
			rData.setVersion(releaseDto.getVersion());
			rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.VERSION, ReleaseUpdateAction.CHANGED, rData.getVersion(),
					releaseDto.getVersion(), null, ZonedDateTime.now(), wu));
		}
		// Per-release declared licence override (SCORE-39 ADR-1). PATCH as the narrative: omitted
		// leaves it alone, "" clears it and the release inherits again; a refusal throws before any
		// write. A change rebuilds the products above the release once it is committed (ADR-5).
		boolean declaredLicenseChanged = false;
		if (null != releaseDto.getLicenseExpression()) {
			String oldLicense = rData.getLicenseExpression();
			String newLicense = releaseDto.getLicenseExpression().isBlank() ? null
					: DeclaredLicenses.canonicalExpression(releaseDto.getLicenseExpression(), "licenseExpression");
			if (!Objects.equals(oldLicense, newLicense)) {
				rData.setLicenseExpression(newLicense);
				rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.DECLARED_LICENSE,
						ReleaseData.narrativeAction(oldLicense, newLicense), oldLicense, newLicense,
						null, ZonedDateTime.now(), wu));
				declaredLicenseChanged = true;
			}
		}
		// The displayed version (FDAW-74 3.2). PATCH as the two blocks above; a refusal throws before any setter of
		// this block and before the save, so nothing of the update is stored.
		if (null != releaseDto.getDisplayedVersion()) {
			String oldDisplayed = rData.getDisplayedVersion();
			String newDisplayed = DisplayedVersion.normalize(releaseDto.getDisplayedVersion());
			if (!Objects.equals(oldDisplayed, newDisplayed)) {
				rData.setDisplayedVersion(newDisplayed);
				rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.DISPLAYED_VERSION,
						ReleaseData.narrativeAction(oldDisplayed, newDisplayed), oldDisplayed, newDisplayed,
						null, ZonedDateTime.now(), wu));
			}
		}
		if(null != releaseDto.getParentReleases()){
			sharedReleaseService.checkCircularDependency(r.getUuid(), releaseDto.getParentReleases());
			if (!parentReleaseDiff.isEmpty()) {
				rData.setParentReleases(releaseDto.getParentReleases());
				parentReleaseDiff.forEach(pd -> rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.PARENT_RELEASE, pd.diffAction(),
						null, null, pd.object(), ZonedDateTime.now(), wu)));
			}
		}
		
		if (!commitDiff.isEmpty()) {
			rData.setCommits(releaseDto.getCommits());
			commitDiff.forEach(cd -> rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.SOURCE_CODE_ENTRY, cd.diffAction(),
					null, null, cd.object(), ZonedDateTime.now(), wu)));
		}
		if (null != releaseDto.getTickets()) {
			rData.setTickets(releaseDto.getTickets());
		}
		boolean sceChanged = false;
		if (null != releaseDto.getSourceCodeEntry() && !releaseDto.getSourceCodeEntry().equals(rData.getSourceCodeEntry())) {
			sceChanged = true;
			if (null != rData.getSourceCodeEntry()) rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.SOURCE_CODE_ENTRY,
					ReleaseUpdateAction.REMOVED, null, null, rData.getSourceCodeEntry(), ZonedDateTime.now(), wu));
			rData.setSourceCodeEntry(releaseDto.getSourceCodeEntry());
			rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.SOURCE_CODE_ENTRY,
					ReleaseUpdateAction.ADDED, null, null, releaseDto.getSourceCodeEntry(), ZonedDateTime.now(), wu));
			
		}
		if (null != releaseDto.getNotes() && !releaseDto.getNotes().equals(rData.getNotes())) {
			rData.setNotes(releaseDto.getNotes());
			rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.NOTES,
					ReleaseUpdateAction.CHANGED, rData.getNotes(), releaseDto.getNotes(), null, ZonedDateTime.now(), wu));
		}
		if (null != releaseDto.getTags() && (null == rData.getTags() || 
				!releaseDto.getTags().toString().equals(rData.getTags().toString()))) {
			
			// Validate that non-removable tags are not being removed
			if (null != rData.getTags()) {
				Set<String> newTagKeys = releaseDto.getTags().stream()
						.map(CommonVariables.TagRecord::key)
						.collect(Collectors.toSet());
				
				List<String> nonRemovableTagsBeingRemoved = rData.getTags().stream()
						.filter(tag -> tag.removable() == CommonVariables.Removable.NO)
						.filter(tag -> !newTagKeys.contains(tag.key()))
						.map(CommonVariables.TagRecord::key)
						.collect(Collectors.toList());
				
				if (!nonRemovableTagsBeingRemoved.isEmpty()) {
					throw new RelizaException("Cannot remove non-removable tags: " + 
							String.join(", ", nonRemovableTagsBeingRemoved));
				}
			}
			
			rData.setTags(releaseDto.getTags());
			String oldTags = null != rData.getTags() ? rData.getTags().toString() : "";
			rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.TAGS,
					ReleaseUpdateAction.CHANGED, oldTags, releaseDto.getTags().toString(), 
					null, ZonedDateTime.now(), wu));
		}
		List<UuidDiff> inboundDelDiff = Utils.diffUuidLists(rData.getInboundDeliverables(), releaseDto.getInboundDeliverables());
		if (!inboundDelDiff.isEmpty()) {
			rData.setInboundDeliverables(releaseDto.getInboundDeliverables());
			inboundDelDiff.forEach(idd -> rData.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.INBOUND_DELIVERY, idd.diffAction(),
					null, null, idd.object(), ZonedDateTime.now(), wu)));
		}
	
		// Captured before the setter below (SCORE-71 ADR-2 (a)); a null list leaves them alone.
		boolean preferredPurlChanged = null != releaseDto.getIdentifiers()
				&& preferredPurlChanged(rData.getIdentifiers(), releaseDto.getIdentifiers());
		if (null != releaseDto.getIdentifiers()) {
			// sid PURLs are platform-controlled. Reject sid set changes; allow idempotent pass.
			Set<String> dtoSidPurls = collectSidPurlValues(releaseDto.getIdentifiers());
			Set<String> existingSidPurls = collectSidPurlValues(rData.getIdentifiers());
			if (!dtoSidPurls.equals(existingSidPurls)) {
				throw new RelizaException("sid PURLs are platform-controlled and may not be added, removed, "
						+ "or changed via release update (release " + r.getUuid()
						+ ", existing=" + existingSidPurls + ", attempted=" + dtoSidPurls + ")");
			}
			rData.setIdentifiers(releaseDto.getIdentifiers());
		}
		log.debug("saving release with rData: {}", rData);
		Release saved = saveRelease(r, rData, wu);
		boolean mergeInputsChanged = preferredPurlChanged || !artDiff.isEmpty() || sceChanged
				|| !inboundDelDiff.isEmpty() || !parentReleaseDiff.isEmpty();
		if (declaredLicenseChanged || mergeInputsChanged) {
			ReleaseData savedRd = ReleaseData.dataFromRecord(saved);
			if (declaredLicenseChanged) reconcileMergedSbomsAfterCommit(savedRd, wu);
			if (mergeInputsChanged) invalidateMergedSbomRows(savedRd);
		}
		return saved;
	}

	/**
	 * Empties the stored merged SBOM rows of {@code rd} and of every product above it, in the current
	 * transaction (SCORE-71 ADR-1, ADR-2). The rule: every write to what a release's merge reads, or to
	 * what its rows carry of its identity, invalidates: a change of the preferred purl, the artifacts,
	 * the source code entry, the inbound deliverables or the parent releases, and a rebuild or PENDING
	 * completion in {@code createRelease}. The declared licence keeps its after-commit reconcile.
	 */
	private void invalidateMergedSbomRows(ReleaseData rd) {
		releaseService.invalidateMergedSbomRows(rd);
	}

	/**
	 * Whether the preferred purl ({@link SidPurlUtils#pickPreferredPurl}), the one identifier a stored
	 * merged row carries, differs between {@code before} and {@code after} (SCORE-71 ADR-2 (a)).
	 * Null-safe on both lists.
	 */
	static boolean preferredPurlChanged(List<RearmIdentifier> before, List<RearmIdentifier> after) {
		return !Objects.equals(preferredPurl(before), preferredPurl(after));
	}

	private static String preferredPurl(List<RearmIdentifier> identifiers) {
		return SidPurlUtils.pickPreferredPurl(identifiers).map(RearmIdentifier::getIdValue).orElse(null);
	}

	/**
	 * Rebuilds the merged SBOMs of every product above {@code rd} once the current transaction has
	 * committed (SCORE-39 ADR-5): the routine is asynchronous, and started inside the transaction
	 * its thread could read the release before the commit and store product merges under the old
	 * facts. Without a transaction, at once.
	 */
	private void reconcileMergedSbomsAfterCommit(ReleaseData rd, WhoUpdated wu) {
		TxUtils.afterCommitOrNow(() -> releaseService.reconcileMergedSbomRoutine(rd.getUuid(), wu));
	}

	/** Collect {@code idValue}s for sid-typed PURL identifiers. Null-safe. */
	private static Set<String> collectSidPurlValues(List<RearmIdentifier> identifiers) {
		if (identifiers == null || identifiers.isEmpty()) {
			return Set.of();
		}
		return identifiers.stream()
				.filter(ti -> ti != null && ti.getIdType() == RearmIdentifierType.PURL)
				.map(RearmIdentifier::getIdValue)
				.filter(SidPurlUtils::isSidPurl)
				.collect(Collectors.toUnmodifiableSet());
	}
	
	@Transactional
	private void processReleaseLifecycleEvents (ReleaseData rData, ReleaseLifecycle curLifecycle, ReleaseLifecycle oldLifecycle) {
		// Notify on EVERY real transition. The previous chain notified only on DRAFT / ASSEMBLED /
		// CANCELLED / REJECTED, so a subscription to RELEASE_LIFECYCLE_CHANGED validated, saved, and
		// then never fired for READY_TO_SHIP, GENERAL_AVAILABILITY and every end-of-life stage.
		//
		// The old != cur guard is deliberate: the previous chain carried it only on the DRAFT arm,
		// so re-saving an already-CANCELLED (or REJECTED, or ASSEMBLED) release re-announced a
		// transition that had not happened.
		if (oldLifecycle != curLifecycle) {
			notifyLifecycleChanged(rData, oldLifecycle, curLifecycle);
		}
		// ASSEMBLED alone drives product auto-integration. Deliberately NOT folded into the notify
		// branch above: it is state machinery, not notification, and must keep firing on exactly
		// the condition it always did -- including a re-save of an already ASSEMBLED release.
		if (curLifecycle == ReleaseLifecycle.ASSEMBLED) {
			autoIntegrateProducts(rData);
		}
	}

	private void notifyLifecycleChanged (ReleaseData rData, ReleaseLifecycle oldLifecycle, ReleaseLifecycle curLifecycle) {
		if (releaseChangeHook != null) {
			releaseChangeHook.onReleaseLifecycleChanged(rData, oldLifecycle, curLifecycle);
		}
	}
	
	@Async
	public void autoIntegrateProducts(ReleaseData rd) {
		autoIntegrateProductsForRelease(rd, new HashSet<>());
	}

	/**
	 * Batch auto-integrate. Processes each release in order against a shared set of
	 * already-processed feature sets, so a given feature set is auto-integrated at
	 * most once for the whole batch. Only ASSEMBLED releases trigger integration —
	 * mixed-lifecycle batches behave like single creates (lifecycle gating unchanged).
	 */
	@Async
	public void autoIntegrateProductsForBatch(List<ReleaseData> releases) {
		if (null == releases || releases.isEmpty()) {
			return;
		}
		Set<UUID> processedFeatureSets = new HashSet<>();
		for (ReleaseData rd : releases) {
			if (rd.getLifecycle() == ReleaseLifecycle.ASSEMBLED) {
				try {
					autoIntegrateProductsForRelease(rd, processedFeatureSets);
				} catch (Exception e) {
					log.error("autoIntegrateProducts failed for release {} in batch", rd.getUuid(), e);
				}
			}
		}
	}

	/**
	 * Drive a batch's releases in order against a shared set of already-processed feature sets, so a
	 * given feature set is auto-integrated at most once for the whole batch. Shared-API parity with
	 * Pro's after-commit batch hop: CE integrates inline ({@link #autoIntegrateProductsForBatch}) and
	 * never queues, so nothing here claims or clears a marker.
	 */
	public void processAutoIntegrateForBatch(List<UUID> releaseUuids) {
		if (null == releaseUuids || releaseUuids.isEmpty()) return;
		Map<UUID, ReleaseData> byUuid = sharedReleaseService.getReleaseDataListLight(releaseUuids).stream()
				.collect(Collectors.toMap(ReleaseData::getUuid, Function.identity(), (x, y) -> x));
		autoIntegrateProductsForBatch(releaseUuids.stream().distinct().map(byUuid::get).filter(Objects::nonNull).toList());
	}

	private boolean autoIntegrateProductsForRelease(ReleaseData rd, Set<UUID> processedFeatureSets) {
		if (null == rd.getBranch()) {
			return true;
		}
		boolean allOk = true;

		// PATH 1: Find feature sets with EXPLICIT dependency on this component+branch
		List<BranchData> explicitFs = branchService.findFeatureSetDataByChildComponentBranch(
			rd.getOrg(), rd.getComponent(), rd.getBranch());

		for (BranchData fs : explicitFs) {
			// Skip if already auto-integrated earlier in the batch
			if (processedFeatureSets.contains(fs.getUuid())) {
				continue;
			}
			if (fs.getAutoIntegrate() == AutoIntegrateState.ENABLED) {
				try {
					self.integrateFeatureSetTx(fs, rd);
				} catch (Exception e) {
					log.error("auto-integrate failed for feature set {} release {}", fs.getUuid(), rd.getUuid(), e);
					allOk = false;
				}
				processedFeatureSets.add(fs.getUuid());
			}
		}

		// PATH 2: Find feature sets with PATTERN-BASED dependencies
		Optional<ComponentData> componentOpt = getComponentService.getComponentData(rd.getComponent());
		if (componentOpt.isPresent()) {
			String componentName = componentOpt.get().getName();

			// Get all feature sets with patterns in this org
			List<BranchData> patternFs = branchService.findFeatureSetDataWithDependencyPatterns(rd.getOrg());

			for (BranchData fs : patternFs) {
				// Skip if already processed via explicit dependency or earlier in the batch
				if (processedFeatureSets.contains(fs.getUuid())) {
					continue;
				}

				// Check if component name matches any pattern in this feature set
				if (dependencyPatternService.componentMatchesAnyPattern(
						componentName, fs.getDependencyPatterns())) {
					// Pattern matched - trigger auto-integrate
					// The effective dependencies will be resolved inside autoIntegrateFeatureSetProduct
					// which will handle branch matching and other validation
					try {
						self.integrateFeatureSetTx(fs, rd);
					} catch (Exception e) {
						log.error("auto-integrate (pattern) failed for feature set {} release {}", fs.getUuid(), rd.getUuid(), e);
						allOk = false;
					}
					processedFeatureSets.add(fs.getUuid());
				}
			}
		}
		return allOk;
	}
	
	
	/**
	 * Drive product auto-integration for one queued release (off-request worker).
	 * Claims the queued marker, integrates, then clears it on full success or
	 * records a backoff failure so the scheduler retries idempotently (already-
	 * integrated feature sets are skipped).
	 */
	public void processAutoIntegrateForRelease(UUID releaseUuid) {
		if (self.claimAutoIntegrateTx(releaseUuid) == 0) {
			log.debug("auto-integrate for release {} skipped — not queued or already claimed", releaseUuid);
			return;
		}
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isEmpty()) { self.clearAutoIntegrateMarkerTx(releaseUuid); return; }
		boolean allOk;
		try {
			allOk = autoIntegrateProductsForRelease(ord.get(), new HashSet<>());
		} catch (Exception e) {
			log.error("auto-integrate drain failed for release {}", releaseUuid, e);
			allOk = false;
		}
		if (allOk) {
			self.clearAutoIntegrateMarkerTx(releaseUuid);
		} else {
			self.recordAutoIntegrateFailureTx(releaseUuid, AUTO_INTEGRATE_BACKOFF_SECONDS);
		}
	}

	/**
	 * Scheduler drain: process a batch of releases still pending auto-integration.
	 *
	 * <p><b>Dormant on CE by design.</b> CE auto-integrates inline via the
	 * {@code @Async autoIntegrateProducts} path on the release-save flow and
	 * does not enqueue ({@code markAutoIntegrateRequested} is never called
	 * here), so this drain finds no rows. The queued/claimed/backoff path is
	 * present for shared-API parity and is Pro-activated; adopting the bounded
	 * queue on CE is a separate change.
	 */
	public void processPendingAutoIntegrate(int batchLimit) {
		for (UUID u : repository.findUuidsOfReleasesPendingAutoIntegrate(batchLimit, AUTO_INTEGRATE_LEASE_SECONDS)) {
			try { processAutoIntegrateForRelease(u); }
			catch (Exception e) { log.error("pending auto-integrate failed for release {}", u, e); }
		}
	}

	// The flow_control marker mutations are @Modifying writes that need an active
	// transaction; off-request invocation contexts don't honour the repository's
	// own @Transactional, so route them through these self-proxied methods.
	@Transactional
	public void clearAutoIntegrateMarkerTx(UUID releaseUuid) {
		repository.clearAutoIntegrateRequested(releaseUuid);
	}

	@Transactional
	public void recordAutoIntegrateFailureTx(UUID releaseUuid, int backoffSeconds) {
		repository.recordAutoIntegrateFailure(releaseUuid, backoffSeconds);
	}

	@Transactional
	public int claimAutoIntegrateTx(UUID releaseUuid) {
		return repository.claimAutoIntegrate(releaseUuid, AUTO_INTEGRATE_LEASE_SECONDS);
	}

	/** One feature set in its OWN transaction so a single failure can't poison others. */
	@Transactional
	public void integrateFeatureSetTx(BranchData featureSet, ReleaseData triggeringRelease) {
		autoIntegrateFeatureSetProduct(featureSet, triggeringRelease);
	}

	private void autoIntegrateFeatureSetProduct(BranchData featureSet, ReleaseData triggeringRelease) {
		// Resolve effective dependencies (patterns + overrides + manual)
		List<ChildComponent> effectiveDependencies = 
			dependencyPatternService.resolveEffectiveDependencies(featureSet);
		
		// 1. Find matching dependency for this release
		Optional<ChildComponent> matchingDependency = findMatchingDependency(effectiveDependencies, triggeringRelease);
		if (matchingDependency.isEmpty()) {
			log.debug("PSDEBUG: No matching child component found for rd = " + triggeringRelease.getUuid() + " in fs = " + featureSet.getUuid());
			return;
		}
		
		// 2. Validate if we should proceed with auto-integrate
		if (!shouldProceedWithAutoIntegrate(featureSet, triggeringRelease, matchingDependency.get())) {
			return;
		}
		
		// 3. Gather releases from all dependencies
		Optional<Set<ParentRelease>> dependencyReleasesOpt = gatherReleasesFromDependencies(featureSet, triggeringRelease, effectiveDependencies);
		if (dependencyReleasesOpt.isEmpty()) {
			return;
		}
		
		// 4. Determine which release to use (BASE branch logic)
		ReleaseData releaseToUse = determineReleaseToUse(featureSet, triggeringRelease);
		
		// 5. Check if release is already in a product
		if (isReleaseAlreadyInProduct(featureSet, releaseToUse)) {
			log.debug("PSDEBUG: releaseToUse " + releaseToUse.getUuid() + " is already in a product release for feature set " + featureSet.getUuid() + ", skipping");
			return;
		}
		
		// 6. Update parent releases with new release
		Set<ParentRelease> updatedReleases = replaceComponentRelease(dependencyReleasesOpt.get(), releaseToUse);
		
		// 6b. The swap above is the last point where this set is still ours to reject. A cycle is
		// permanent, so it is refused HERE rather than left to the create below: the data needs an
		// operator, not a retry on every trigger.
		try {
			sharedReleaseService.checkProposedParentsAcyclic(updatedReleases);
		} catch (RelizaException re) {
			log.error("Skipping auto-integration into feature set {} triggered by release {}: {}",
					featureSet.getUuid(), triggeringRelease.getUuid(), re.getMessage(), re);
			return;
		}

		// Same for a dependency release of another organization: createRelease would refuse it after
		// the version was minted. A MISSING parent is not skipped here -- createProductRelease
		// declines it before the mint.
		if (ProductParentsCheck.FOREIGN == checkProductParents(featureSet.getUuid(), triggeringRelease.getOrg(),
				updatedReleases, "auto-integrate triggered by release " + triggeringRelease.getUuid(),
				ProductParentsLogging.RATE_LIMITED)) {
			return;
		}

		// 7. Create the product release
		createProductRelease(featureSet, triggeringRelease.getOrg(), updatedReleases);
	}
	
	/**
	 * Validates if auto-integrate should proceed based on dependency status and duplicate checks.
	 * 
	 * @return true if should proceed, false otherwise
	 */
	private boolean shouldProceedWithAutoIntegrate(BranchData featureSet, ReleaseData triggeringRelease, ChildComponent matchingDependency) {
		// Check if dependency is IGNORED, pinned to a specific release, or excluded from auto-integrate
		if (StatusEnum.IGNORED == matchingDependency.getStatus() || matchingDependency.getRelease() != null
				|| AutoIntegrateInclusion.DISABLED == matchingDependency.effectiveAutoIntegrateInclusion()) {
			return false;
		}
		
		log.debug("PSDEBUG: accessed auto-integrate for fs = " + featureSet.getUuid() + ", rd = " + triggeringRelease.getUuid());
		
		// Check if this release is already in a product for this feature set
		var existingProducts = sharedReleaseService.greedylocateProductsOfRelease(triggeringRelease);
		if (!existingProducts.isEmpty()) {
			boolean alreadyInProduct = existingProducts.stream()
				.anyMatch(x -> x.getBranch().equals(featureSet.getUuid()));
			if (alreadyInProduct) {
				log.debug("PSDEBUG: requirements not met - release already in product");
				return false;
			}
		}

		// Guard against out-of-order assembly: if a parent release in the latest product shares
		// the triggering branch and is strictly newer, skip auto-integrate
		Optional<ReleaseData> latestProductOpt = sharedReleaseService.getReleaseDataOfBranch(featureSet.getUuid());
		if (latestProductOpt.isPresent()) {
			UUID trigBranchUuid = triggeringRelease.getBranch();

			// Single pass: find the parent release (if any) whose branch matches the triggering branch
			Optional<ReleaseData> existingRdOpt = Optional.empty();
			for (ParentRelease pr : latestProductOpt.get().getParentReleases()) {
				Optional<ReleaseData> prRdOpt = sharedReleaseService.getReleaseData(pr.getRelease());
				if (prRdOpt.isPresent() && trigBranchUuid.equals(prRdOpt.get().getBranch())) {
					existingRdOpt = prRdOpt;
					break;
				}
			}

			// Outside the loop: if a matching parent was found, compare using ReleaseVersionComparator (includes date fallback)
			if (existingRdOpt.isPresent()) {
				ReleaseData existingRd = existingRdOpt.get();
				Optional<BranchData> trigBranchOpt = branchService.getBranchData(trigBranchUuid);
				if (trigBranchOpt.isPresent()) {
					BranchData trigBranch = trigBranchOpt.get();
					Optional<ComponentData> trigCompOpt = getComponentService.getComponentData(trigBranch.getComponent());
					if (trigCompOpt.isPresent()) {
						String compSchema = trigCompOpt.get().getVersionSchema();
						String branchSchema = trigBranch.getVersionSchema();
						if (new ReleaseData.ReleaseVersionComparator(compSchema, branchSchema)
								.compare(existingRd, triggeringRelease) < 0) {
							log.debug("skipping out-of-order auto-integrate existing {} ({}) in product is newer than triggering {} ({})",
								existingRd.getUuid(), existingRd.getVersion(), triggeringRelease.getUuid(), triggeringRelease.getVersion());
							return false;
						}
					}
				}
			}
		}

		log.debug("PSDEBUG: requirements met - proceeding with auto-integrate");
		return true;
	}
	
	/**
	 * Gathers releases from all dependencies to use as parent releases in the product.
	 * 
	 * @param featureSet The feature set branch data
	 * @param triggeringRelease The release that triggered auto-integrate
	 * @param effectiveDependencies The resolved effective dependencies (patterns + overrides + manual)
	 * @return Optional containing dependency releases, or empty if requirements not met
	 */
	private Optional<Set<ParentRelease>> gatherReleasesFromDependencies(
			BranchData featureSet, 
			ReleaseData triggeringRelease,
			List<ChildComponent> effectiveDependencies) {
		
		// Use the method that accepts dependencies directly
		Set<ParentRelease> dependencyReleases = sharedReleaseService.getCurrentProductParentRelease(
			featureSet.getUuid(), 
			triggeringRelease,
			effectiveDependencies,
			ReleaseLifecycle.ASSEMBLED
		);
		
		if (dependencyReleases == null || dependencyReleases.isEmpty()) {
			log.debug("PSDEBUG: Failed to gather dependency releases - missing required dependencies");
			return Optional.empty();
		}
		
		return Optional.of(dependencyReleases);
	}
	
	/**
	 * Determines which release to use in the product.
	 * If triggering release is from a non-BASE branch, but there's a BASE branch dependency
	 * for the same component, uses the BASE branch's latest release instead.
	 * 
	 * @return The release to use (either triggering release or BASE branch release)
	 */
	private ReleaseData determineReleaseToUse(BranchData featureSet, ReleaseData triggeringRelease) {
		Optional<BranchData> triggeringBranchOpt = branchService.getBranchData(triggeringRelease.getBranch());
		boolean isFromBaseBranch = triggeringBranchOpt.isPresent() && 
								   triggeringBranchOpt.get().getType() == BranchType.BASE;
		
		if (isFromBaseBranch) {
			// Triggering release is from BASE branch - use it
			return triggeringRelease;
		}
		
		// Check if there's a BASE branch dependency for the same component
		List<ChildComponent> sameComponentDeps = featureSet.getDependencies().stream()
			.filter(cc -> cc.getUuid().equals(triggeringRelease.getComponent()))
			.collect(Collectors.toList());
		
		for (ChildComponent cc : sameComponentDeps) {
			if (cc.getBranch() != null && !cc.getBranch().equals(triggeringRelease.getBranch())) {
				Optional<BranchData> depBranchOpt = branchService.getBranchData(cc.getBranch());
				if (depBranchOpt.isPresent() && depBranchOpt.get().getType() == BranchType.BASE) {
					// Found BASE branch dependency - use its latest release
					Optional<ReleaseData> baseReleaseOpt = sharedReleaseService.getReleaseDataOfBranch(
						triggeringRelease.getOrg(), 
						cc.getBranch(), 
						ReleaseLifecycle.ASSEMBLED
					);
					if (baseReleaseOpt.isPresent()) {
						log.debug("PSDEBUG: Using BASE branch release " + baseReleaseOpt.get().getUuid() + 
							" instead of triggering release " + triggeringRelease.getUuid());
						return baseReleaseOpt.get();
					}
				}
			}
		}
		
		// No BASE branch found - use triggering release
		return triggeringRelease;
	}
	
	/**
	 * Checks if the release is already included in a product for this feature set.
	 * 
	 * @return true if release is already in product, false otherwise
	 */
	private boolean isReleaseAlreadyInProduct(BranchData featureSet, ReleaseData release) {
		var existingProducts = sharedReleaseService.greedylocateProductsOfRelease(release);
		return existingProducts.stream()
			.anyMatch(x -> x.getBranch().equals(featureSet.getUuid()));
	}
	
	/**
	 * Replaces the old component release with the new one in the parent releases set.
	 * 
	 * @return Updated set of parent releases
	 */
	private Set<ParentRelease> replaceComponentRelease(Set<ParentRelease> parentReleases, ReleaseData newRelease) {
		UUID componentUuid = newRelease.getComponent();
		
		// Remove any existing release for this component
		parentReleases.removeIf(pr -> {
			Optional<ReleaseData> existingRd = sharedReleaseService.getReleaseData(pr.getRelease());
			return existingRd.isPresent() && existingRd.get().getComponent().equals(componentUuid);
		});
		
		// Add the new release
		ParentRelease newParentRelease = ParentRelease.minimalParentReleaseFactory(newRelease.getUuid());
		parentReleases.add(newParentRelease);
		
		return parentReleases;
	}
	
	/**
	 * Creates the product release with version calculation and all parent releases.
	 * This method is shared between manual auto-integrate (GraphQL) and automatic triggers.
	 * 
	 * @param featureSet The feature set branch data
	 * @param orgUuid The organization UUID
	 * @param parentReleases The parent releases to include in the product
	 */
	public Optional<UUID> createProductRelease(BranchData featureSet, UUID orgUuid, Collection<ParentRelease> parentReleases) {
		// Ahead of the version mint and of createRelease's own check: this path assembles parents
		// automatically rather than from operator input, so a bad parent here is found by nobody.
		// Refusing before the mint also keeps a cycle from burning versions on every trigger.
		try {
			sharedReleaseService.checkProposedParentsAcyclic(parentReleases);
		} catch (RelizaException re) {
			log.error("Refusing to create a product release for feature set {}: {}",
					featureSet.getUuid(), re.getMessage(), re);
			return Optional.empty();
		}
		// Missing or other-org parents, likewise before the mint. The auto-integrate caller has already
		// skipped FOREIGN, so what reaches here from it is MISSING. Otherwise this is the on-demand
		// trigger, whose operator should always see why: no rate limit.
		if (ProductParentsCheck.REFERENCEABLE != checkProductParents(featureSet.getUuid(), orgUuid, parentReleases,
				"product release", ProductParentsLogging.ALWAYS)) {
			return Optional.empty();
		}

		// Determine version bump action
		ActionEnum action = ActionEnum.BUMP;
		try {
			action = getLargestActionFromComponents(
				featureSet.getComponent(),
				featureSet.getUuid(),
				new LinkedList<ParentRelease>(parentReleases)
			);
		} catch (RelizaException e1) {
			log.error("Error calculating version action for feature set " + featureSet.getUuid() + ": " + e1.getMessage());
		}

		// Get new version. Wrapper retries on (branch, version) unique-constraint
		// collisions — two concurrent auto-integrations on the same product feature
		// set will otherwise both compute the same next version and one will fail.
		Optional<VersionAssignment> ova = versionAssignmentService.getSetNewVersionWrapper(
			featureSet.getUuid(),
			action,
			null,
			null,
			VersionTypeEnum.DEV
		);

		// Build and create release
		ReleaseDto releaseDto = ReleaseDto.builder()
			.component(featureSet.getComponent())
			.branch(featureSet.getUuid())
			.org(orgUuid)
			.status(ReleaseStatus.ACTIVE)
			.lifecycle(ReleaseLifecycle.ASSEMBLED)
			.version(ova.get().getVersion())
			.parentReleases(new LinkedList<ParentRelease>(parentReleases))
			.build();

		try {
			Release created = createRelease(releaseDto, WhoUpdated.getAutoWhoUpdated());
			return created != null ? Optional.of(created.getUuid()) : Optional.empty();
		} catch (Exception e) {
			// The previous version logged just the message without the
			// throwable, so the actual cause was invisible in production
			// — pass `e` so the stack trace lands on the next failure.
			log.error("Exception on creating programmatic release, feature set = "
					+ featureSet.getUuid(), e);
			return Optional.empty();
		}
	}
	
	/**
	 * Finds the matching dependency in the dependencies list for the triggering release.
	 * 
	 * @param dependencies The list of dependencies to search in
	 * @param triggeringRelease The release that triggered auto-integrate
	 * @return Optional containing the matching dependency, or empty if no match found
	 */
	private Optional<ChildComponent> findMatchingDependency(List<ChildComponent> dependencies, ReleaseData triggeringRelease) {
		
		// Try exact match: component UUID + branch UUID
		Optional<ChildComponent> matchingChild = dependencies.stream()
			.filter(cc -> cc.getUuid().equals(triggeringRelease.getComponent()) && 
						  cc.getBranch() != null && 
						  cc.getBranch().equals(triggeringRelease.getBranch()))
			.findFirst();
		
		// If no exact match, apply fallback logic
		if (matchingChild.isEmpty()) {
			List<ChildComponent> sameComponentDeps = dependencies.stream()
				.filter(cc -> cc.getUuid().equals(triggeringRelease.getComponent()))
				.collect(Collectors.toList());
			
			if (sameComponentDeps.size() == 1) {
				// Only one entry for this component
				ChildComponent singleDep = sameComponentDeps.get(0);
				if (triggeringRelease.getBranch().equals(singleDep.getBranch())) {
					matchingChild = Optional.of(singleDep);
				}
				// If branch doesn't match, matchingChild remains empty (no auto-integrate)
			} else if (sameComponentDeps.size() > 1) {
				// Multiple branches for same component - apply priority logic:
				// 1. If one of the branches is BASE, that takes priority
				// 2. Otherwise, use the branch that matches the release's branch
				for (ChildComponent cc : sameComponentDeps) {
					if (cc.getBranch() != null) {
						Optional<BranchData> childBranchOpt = branchService.getBranchData(cc.getBranch());
						if (childBranchOpt.isPresent() && childBranchOpt.get().getType() == BranchType.BASE) {
							// Check if the release is from the BASE branch
							if (cc.getBranch().equals(triggeringRelease.getBranch())) {
								matchingChild = Optional.of(cc);
								break;
							}
						}
					}
				}
				// If still no match and release branch matches one of the dependencies, use that
				if (matchingChild.isEmpty()) {
					matchingChild = sameComponentDeps.stream()
						.filter(cc -> triggeringRelease.getBranch().equals(cc.getBranch()))
						.findFirst();
				}
			}
		}
		
		return matchingChild;
	}

	/**
	 * Similar to getLargestActionFromComponents(UUID, UUID), however this method only requires feature set UUID
	 * instead of feature set UUID and product uuid.
	 * @param featureSetUuid
	 * @return ActionEnum representing the largest difference between latest and target versions of components of latest release of specified feature set. Default to ActionEnum.BUMP.
	 * @throws RelizaException
	 */
	public ActionEnum getLargestActionFromComponents(UUID featureSetUuid) throws RelizaException {
		Optional<ComponentData> pd = getComponentService.getComponentDataByBranch(featureSetUuid);
		ActionEnum action = ActionEnum.BUMP;
		if (pd.isPresent()) {
			UUID productUuid = pd.get().getUuid();
			action = getLargestActionFromComponents(productUuid, featureSetUuid);
		}
		return action;
	}

	/**
	 * Similar to getLargestActionFromComponents(UUID, UUID, UUID), however this method only requires product uuid and feature set UUID
	 * instead of product uuid, feature set UUID and currentRelease uuid.
	 * @param featureSetUuid
	 * @return ActionEnum representing the largest difference between latest and target versions of components of latest release of specified feature set. Default to ActionEnum.BUMP.
	 * @throws RelizaException
	 */
	public ActionEnum getLargestActionFromComponents(UUID productUuid, UUID featureSetUuid) throws RelizaException {
		
		ActionEnum action = ActionEnum.BUMP;
	
		List<ParentRelease> currentReleases = new ArrayList<ParentRelease>(
				sharedReleaseService.getCurrentProductParentRelease(featureSetUuid, ReleaseLifecycle.DRAFT));
		action = getLargestActionFromComponents(productUuid, featureSetUuid, currentReleases);
		
		return action;
	}
	
	/**
	 * This method checks all components of a latest product release and determines the largest version bump that occured between
	 * the component release included in the product release, and the latest release of each component.
	 * i.e. if one of the components of given release has had minor upgraded, this will return BUMP_MINOR action
	 * <br><br>
	 * Note: Only checks top level components for version changes
	 * 
	 * @param productUuid
	 * @param featureSetUuid
	 * @return ActionEnum representing the largest difference between latest and target versions of components of latest release of specified feature set. Default to ActionEnum.BUMP.
	 * @throws RelizaException 
	 */
	public ActionEnum getLargestActionFromComponents(UUID productUuid, UUID featureSetUuid, List<ParentRelease> currentReleases) throws RelizaException {
		Optional<BranchData> ofs = branchService.getBranchData(featureSetUuid);
		// get name of feature set from uuid
		if (ofs.isEmpty()) {
			throw new RelizaException("Feature set UUID = " + featureSetUuid + " does not exist.");
		}
		// Return Action
		ActionEnum action = ActionEnum.BUMP; 
		// for each component release get largest action and break
		BranchData fs = ofs.get();
		Optional<ReleaseData> latestProductRelease = getReleasePerProductComponent(ofs.get().getOrg(), productUuid, null, fs.getName(), null);

		if (latestProductRelease.isEmpty())
			return action;
		
		// get only top-level components of latest product release (option 1)
		Set<UUID> latestComponentReleaseUuids = latestProductRelease.get().getParentReleases()
				.stream().map(x -> x.getRelease()).collect(Collectors.toSet());
		
		Set<UUID> currentComponentReleaseUuids = currentReleases
				.stream().map(x -> x.getRelease()).collect(Collectors.toSet());

		
		// Filter the lists down to required and transient components
		// how to deal with optionals?
		// From currentComponentRds get projectIds, compare it with projectIds on latestComponentRds if they dont match means - a project got added or removed
		// For each currentcomponentRd se if its on the same branch as latest
		// Pair-wise compare list of changes in commits between current and latest release and return largest bump action
		// remove feature set pinned releases from list of component releases
		Set<UUID> pinnedReleases = fs.getDependencies().stream().map(cp -> cp.getRelease()).filter(Objects::nonNull).collect(Collectors.toSet());
		latestComponentReleaseUuids.removeAll(pinnedReleases);
		currentComponentReleaseUuids.removeAll(pinnedReleases);

		// totals-only read: only component/uuid/branch/version are used below.
		List<ReleaseData> latestComponentRds = sharedReleaseService.getReleaseDataListLight(latestComponentReleaseUuids, fs.getOrg());
		List<ReleaseData> currentComponentRds = sharedReleaseService.getReleaseDataListLight(currentComponentReleaseUuids, fs.getOrg());

		Map<UUID, ReleaseData> latestComponentRdMap = latestComponentRds.stream().collect(Collectors.toMap(ReleaseData::getComponent, Function.identity(), this::selectBestReleaseForComponent));
		Map<UUID, ReleaseData> currentComponentRdMap = currentComponentRds.stream().collect(Collectors.toMap(ReleaseData::getComponent, Function.identity(), this::selectBestReleaseForComponent));
		
		Set<UUID> latestComponentComponentIds = latestComponentRdMap.keySet();
		Set<UUID> currentComponentComponentIds = currentComponentRdMap.keySet();

		action = currentComponentComponentIds.size() == latestComponentComponentIds.size() ? action : ActionEnum.BUMP_MINOR;
		log.info("action after project comparison: {}", action);

		for (UUID p: currentComponentComponentIds) {
			ReleaseData currentComponentRelease = currentComponentRdMap.get(p);
			ReleaseData latestComponentRelease = latestComponentRdMap.get(p);
			if(latestComponentRelease != null){
				if(currentComponentRelease.getUuid().equals(latestComponentRelease.getUuid())) continue;
				action = currentComponentRelease.getBranch().equals(latestComponentRelease.getBranch()) ? action: ActionEnum.BUMP_MINOR;
				log.info("action after branch comparison: {}", action);
				BranchData componentBranch = branchService.getBranchData(currentComponentRelease.getBranch()).get();
				if (componentBranch.getVersionSchema().equalsIgnoreCase("Semver")
						|| componentBranch.getVersionSchema().equalsIgnoreCase("Major.Minor.Patch")
						|| componentBranch.getVersionSchema().equalsIgnoreCase("Major.Minor.Micro")) {
					// Parse versions into VersionHelper objects in order to iterate through components
					Optional<VersionHelper> ooldVh = VersionUtils.parseVersion(latestComponentRelease.getVersion(), componentBranch.getVersionSchema(), true);
					Optional<VersionHelper> onewVh = VersionUtils.parseVersion(currentComponentRelease.getVersion(), componentBranch.getVersionSchema(), true);
					
					if (ooldVh.isPresent() && onewVh.isPresent()) {
						var oldVh = ooldVh.get();
						var newVh = onewVh.get();
					// end loop early if we find MAJOR component change, because this is the max
						for (int i = 0; i < oldVh.getVersionComponents().size() && action != ActionEnum.BUMP_MAJOR; i++) {
							if (!oldVh.getVersionComponents().get(i).equals(newVh.getVersionComponents().get(i))) {
								// found differing version components, check which ones
								switch(i) {
								case 0:
									// Major, since major is max, always set to major if we find difference in major component
									action = ActionEnum.BUMP_MAJOR;
									break;
								case 1:
									// Minor, only set if *action* is not MAJOR
									action = ActionEnum.BUMP_MINOR;
									break;
								case 2:
									// Micro/Patch, set if action is not already larger (ie: major or minor)
									if(action != ActionEnum.BUMP_MINOR) {
										action = ActionEnum.BUMP_PATCH;
									}
									break;
								}
							}
						}
					}
					log.info("action after versions comparison: {}", action);
				}else{
					List<String> commits = getCommitListBetweenComponentReleases(currentComponentRelease.getUuid(), latestComponentRelease.getUuid(), fs.getOrg());
					for(String commit: commits){
						if(commit != null && !StringUtils.isEmpty(commit)){
							try {
								log.info("checking commit: {}", commit);
								ActionEnum commitAction = VersionApi.getActionFromRawCommit(commit);
								log.info("commitAction: {}", commitAction);
								if(commitAction.equals(ActionEnum.BUMP_MAJOR)){
									action = commitAction;
									break;
								}
								if (commitAction != null && (action == null || commitAction.compareTo(action) > 0)) {
									action = commitAction;
								}
							} catch (Exception e) {
								log.warn("Exception on getting action from commit", e);
							}
						}
					}
					log.info("action after checking commits: {}", action);
				}
				
			}
			
			if(action.equals(ActionEnum.BUMP_MAJOR)){
				break;
			}

		}

		log.info("return action: {}", action);
		return action;
	}
	
/**
	 * Selects the best release when multiple releases exist for the same component.
	 * Priority:
	 * 1. Release from BASE branch always wins
	 * 2. If neither is from BASE branch, use the one with later created date
	 * 
	 * @param existing The existing release in the map
	 * @param replacement The new release being added
	 * @return The release that should be kept
	 */
	private ReleaseData selectBestReleaseForComponent(ReleaseData existing, ReleaseData replacement) {
		// Check if existing is from BASE branch
		Optional<BranchData> existingBranchOpt = branchService.getBranchData(existing.getBranch());
		boolean existingIsBase = existingBranchOpt.isPresent() && existingBranchOpt.get().getType() == BranchType.BASE;
		
		// Check if replacement is from BASE branch
		Optional<BranchData> replacementBranchOpt = branchService.getBranchData(replacement.getBranch());
		boolean replacementIsBase = replacementBranchOpt.isPresent() && replacementBranchOpt.get().getType() == BranchType.BASE;
		
		// If one is BASE and the other isn't, prefer BASE
		if (existingIsBase && !replacementIsBase) {
			return existing;
		}
		if (replacementIsBase && !existingIsBase) {
			return replacement;
		}
		
		// Neither or both are BASE - use the one with later created date
		ZonedDateTime existingDate = existing.getCreatedDate();
		ZonedDateTime replacementDate = replacement.getCreatedDate();
		
		if (existingDate == null && replacementDate == null) {
			return replacement; // fallback
		}
		if (existingDate == null) {
			return replacement;
		}
		if (replacementDate == null) {
			return existing;
		}
		
		return replacementDate.isAfter(existingDate) ? replacement : existing;
	}
	
	public List<String> getCommitListBetweenComponentReleases(UUID uuid1, UUID uuid2, UUID org) throws RelizaException{
		List<String> commits = new ArrayList<>();
		List<ReleaseData> rds = sharedReleaseService.listAllReleasesBetweenReleases(uuid1,  uuid2);
		rds.remove(rds.size()-1); //remove the extra element at the end of the list
		if(rds.size() > 0){
				List<SourceCodeEntryData> sceDataList = sharedReleaseService.getSceDataListFromReleases(rds, org);
				List<VcsRepositoryData> vcsRepoDataList = vcsRepositoryService.listVcsRepoDataByOrg(org);
				Map<UUID, CommitRecord> commitIdToRecordMap = sharedReleaseService.getCommitMessageMapForSceDataList(sceDataList, vcsRepoDataList, org);
				commits = commitIdToRecordMap.entrySet().stream().map(
							 e -> e.getValue().commitMessage()).filter(Objects::nonNull).collect(Collectors.toList());
				
		}
		return commits;
	}
	

	/**
	 * Seed {@code releaseDto} with the stored sid identity so rebuild / PENDING-update
	 * passes the snapshot + sid-PURL immutability checks in {@link #doUpdateRelease}.
	 * sid identity is computed exactly once, at creation, and never re-derived; rebuild
	 * after a component rename or org-authority change must keep the original identity
	 * or it would crash the update flow.
	 *
	 * <p>Caller-supplied sid PURLs are dropped silently; existing ones from {@code existingRd}
	 * are re-attached. Caller-supplied non-sid identifiers (CPE, TEI, etc.) flow through.
	 * If the caller passed null identifiers, leave that null so the update path skips
	 * identifier handling entirely and the stored list survives intact.
	 *
	 * <p><b>Caller contract for non-null identifiers:</b> when {@code releaseDto.identifiers}
	 * is non-null, the caller is taking ownership of the entire non-sid identifier set —
	 * stored non-sid identifiers (carryover PURLs, CPEs, TEIs) <em>not</em> reasserted by
	 * the caller will be wiped by {@link #doUpdateRelease}. Concretely, passing
	 * {@code [vendor_sid_only]} on a release that has stored carryover PURLs will result
	 * in: caller's sid stripped here → empty list seeded → existing sid re-attached →
	 * {@code doUpdateRelease} sees identical sid sets on both sides and overwrites the
	 * stored list with the empty merge, losing the carryover. Callers that want to
	 * preserve stored non-sid identifiers must pass {@code null} (the no-op signal).
	 */
	private static void seedDtoWithExistingSidIdentity(ReleaseDto releaseDto, ReleaseData existingRd) {
		releaseDto.setSidComponentName(existingRd.getSidComponentName());

		if (releaseDto.getIdentifiers() == null) {
			return;
		}
		List<RearmIdentifier> merged = new LinkedList<>(releaseDto.getIdentifiers());
		merged.removeIf(ti -> ti != null && ti.getIdType() == RearmIdentifierType.PURL
				&& SidPurlUtils.isSidPurl(ti.getIdValue()));
		List<RearmIdentifier> existing = existingRd.getIdentifiers();
		if (existing != null) {
			existing.stream()
					.filter(ti -> ti != null && ti.getIdType() == RearmIdentifierType.PURL
							&& SidPurlUtils.isSidPurl(ti.getIdValue()))
					.forEach(merged::add);
		}
		releaseDto.setIdentifiers(merged);
	}

	@Transactional
	public Release createRelease (ReleaseDto releaseDto, WhoUpdated wu) throws RelizaException {
		return createRelease(releaseDto, wu, false, false);
	}

	@Transactional
	public Release createRelease (ReleaseDto releaseDto, WhoUpdated wu, boolean rebuildRelease) throws RelizaException {
		return createRelease(releaseDto, wu, rebuildRelease, false);
	}

	/**
	 * @param deferAutoIntegrate when true, the per-release product auto-integration is
	 *        skipped so a batch caller can fire it once, deduped across the whole batch,
	 *        after all releases are created (see autoIntegrateProductsForBatch). The other
	 *        post-save side-effects (follow-release / follow-instance refresh, SBOM
	 *        reconcile) still run per release.
	 */
	@Transactional
	public Release createRelease (ReleaseDto releaseDto, WhoUpdated wu, boolean rebuildRelease, boolean deferAutoIntegrate) throws RelizaException {
		Release r = new Release();
		// resolve branch or feature set uuid to its corresponding project or product parent
		Optional<BranchData> bdOpt = Optional.empty();
		if (null != releaseDto.getBranch()) {
			bdOpt = branchService.getBranchData(releaseDto.getBranch());
			if (bdOpt.isPresent() && null == releaseDto.getComponent()) {
				releaseDto.setComponent(bdOpt.get().getComponent());
			} else if (bdOpt.isEmpty()) {
				throw new RelizaException("Could not locate branch when creating release for branch = " + releaseDto.getBranch());
			} else if (!bdOpt.get().getComponent().equals(releaseDto.getComponent())) {
				throw new RelizaException("Component and branch mismatch for component = " + releaseDto.getComponent()
					+ " and branch = " + releaseDto.getBranch());
			}
			// The organization the references are validated against, and the release recorded under, is
			// the branch's: a caller passing another organization (a global admin on the manual lane) is
			// refused here, before anything is read by component or minted. A null org cannot be another
			// organization's, so it is filled from the branch as the component is above.
			if (null == releaseDto.getOrg()) {
				releaseDto.setOrg(bdOpt.get().getOrg());
			} else if (!bdOpt.get().getOrg().equals(releaseDto.getOrg())) {
				throw new RelizaException("Organization and branch mismatch for org = " + releaseDto.getOrg()
					+ " and branch = " + releaseDto.getBranch());
			}
		}
		if (null == releaseDto.getComponent()) throw new IllegalStateException("Component or Product is required on release creation");
		// A locked component or branch takes no new releases. Checked here rather than in the
		// fetchers because four of them create releases and a lock one path forgets is not a lock.
		componentLockService.assertUnlocked(releaseDto.getComponent(), releaseDto.getBranch(),
				LockedOperation.RELEASE_CREATION);
		// Whether this create makes a NEW release or completes an existing one (rebuild / PENDING)
		// decides how the references are checked.
		Optional<VersionAssignment> ova = versionAssignmentService.getVersionAssignment(
				releaseDto.getComponent(), releaseDto.getVersion());
		Optional<ReleaseData> existingReleaseData = (ova.isPresent() && null != ova.get().getRelease())
				? sharedReleaseService.getReleaseData(ova.get().getRelease())
				: Optional.empty();
		List<UUID> suppliedParents = (null == releaseDto.getParentReleases()) ? List.of()
				: releaseDto.getParentReleases().stream().map(ParentRelease::getRelease).toList();
		// Ahead of the cycle checks below either way, so a foreign parent's ancestry is never walked
		// and its refusal is the uniform "not found in this organization".
		if (!(ova.isPresent() && null != ova.get().getRelease())) {
			// A new release: every reference the caller supplies is new, so all of them are checked.
			List<UUID> suppliedSces = new LinkedList<>();
			if (null != releaseDto.getSourceCodeEntry()) suppliedSces.add(releaseDto.getSourceCodeEntry());
			if (null != releaseDto.getCommits()) suppliedSces.addAll(releaseDto.getCommits());
			validateReleaseReferences(releaseDto.getOrg(), suppliedSces, suppliedParents);
			// Every artifact a new release lists must be of its organization and not an agent
			// session's (the floor, SCORE-52 ADR-6).
			if (null != releaseDto.getArtifacts() && !releaseDto.getArtifacts().isEmpty()) {
				artifactAttachmentGuard.refuseForeignAttachment(releaseDto.getOrg(), releaseDto.getComponent(), null,
						releaseDto.getArtifacts());
				// A generated artifact (TEA-4) is never listed as inventory, on a new release either: refused
				// before the version is minted or anything is written, as doUpdateRelease refuses it on an update.
				for (UUID listed : releaseDto.getArtifacts()) {
					sharedReleaseService.assertNotGeneratedArtifact(releaseDto.getOrg(), listed,
							artifactService.getArtifactData(listed).orElse(null));
				}
			}
		} else if (existingReleaseData.isPresent()) {
			// Rebuild / PENDING: the arm completes through updateRelease, which checks the references
			// that differ from the stored release -- a legacy one re-sent unchanged does not block it.
			// Only the parents it adds are checked here already, for the cycle checks' sake.
			Set<UUID> storedParents = existingReleaseData.get().getParentReleases().stream()
					.map(ParentRelease::getRelease).collect(Collectors.toSet());
			validateReleaseReferences(existingReleaseData.get().getOrg(), List.of(),
					suppliedParents.stream().filter(p -> !storedParents.contains(p)).toList());
		}
		// One rule on every door: parents are validated on create as well as on update. On a rebuild
		// the dto carries the existing uuid and the check is the same one updateRelease runs; on a
		// fresh release that uuid cannot be in anyone's ancestry yet, so what is checkable is the
		// parents themselves. Both run before the version is minted, so a refusal does not burn one.
		if (null != releaseDto.getParentReleases() && !releaseDto.getParentReleases().isEmpty()) {
			if (null != releaseDto.getUuid()) {
				sharedReleaseService.checkCircularDependency(releaseDto.getUuid(), releaseDto.getParentReleases());
			}
			sharedReleaseService.checkProposedParentsAcyclic(releaseDto.getParentReleases());
		}
		if (null == releaseDto.getStatus()) releaseDto.setStatus(ReleaseStatus.ACTIVE);
		if (null == releaseDto.getLifecycle()) releaseDto.setLifecycle(ReleaseLifecycle.DRAFT);

		List<UUID> allCommits = new LinkedList<>(); 
		
		if(null != releaseDto.getSourceCodeEntry() )
			allCommits.add(releaseDto.getSourceCodeEntry());
		if(null!= releaseDto.getCommits() && !releaseDto.getCommits().isEmpty())
			allCommits.addAll(releaseDto.getCommits());
		//handle tickets
		if(!allCommits.isEmpty()){
			Set<UUID> tickets = getSourceCodeEntryService.getTicketsList(allCommits, List.of(releaseDto.getOrg()));
			if(!tickets.isEmpty()){
				releaseDto.setTickets(tickets);
			}
		}
		
		// --- sid identity ---
		// The version assignment and existing release (looked up above) tell a fresh create from an update;
		// the orchestrator runs only on fresh creates so existing sid identity
		// is never re-derived (write-once invariant).
		ComponentData cd = getComponentService.getComponentData(releaseDto.getComponent()).get();
		OrganizationData org = getOrganizationService.getOrganizationData(releaseDto.getOrg())
				.orElseThrow(() -> new RelizaException("Organization not found: " + releaseDto.getOrg()));

		// The version assignment and existing release were looked up above.
		if (existingReleaseData.isPresent()) {
			// Rebuild / PENDING-update — preserve stored sid identity, do not re-derive.
			seedDtoWithExistingSidIdentity(releaseDto, existingReleaseData.get());
		} else {
			// Fresh release — orchestrator runs even when caller supplied identifiers,
			// so non-PURL identifiers (e.g. CPE) still gain a sid PURL.
			var buildResult = sharedReleaseService.buildReleaseIdentifiers(cd, org, releaseDto.getVersion(),
					releaseDto.getSidComponentName(), releaseDto.getIdentifiers());
			releaseDto.setIdentifiers(buildResult.identifiers());
			if (buildResult.sidComponentNameSnapshot() != null) {
				releaseDto.setSidComponentName(buildResult.sidComponentNameSnapshot());
			}
		}

		// The declared licence override is refused here, before anything is written (SCORE-39 ADR-1);
		// a blank one is left for the factory (stored as null) or, for an existing release, for
		// updateRelease (a clear).
		if (null != releaseDto.getLicenseExpression() && !releaseDto.getLicenseExpression().isBlank()) {
			releaseDto.setLicenseExpression(
					DeclaredLicenses.canonicalExpression(releaseDto.getLicenseExpression(), "licenseExpression"));
		}
		// The displayed version with the same rule (FDAW-74 3.2): a non-blank value is refused here, before anything
		// is written; a blank one is left for the factory (null) or, on an existing release, for updateRelease (a clear).
		if (null != releaseDto.getDisplayedVersion() && !releaseDto.getDisplayedVersion().isBlank()) {
			releaseDto.setDisplayedVersion(DisplayedVersion.normalize(releaseDto.getDisplayedVersion()));
		}
		ReleaseData rData = ReleaseData.releaseDataFactory(releaseDto);
		ReleaseUpdateEvent rue = new ReleaseUpdateEvent(ReleaseUpdateScope.RELEASE_CREATED, ReleaseUpdateAction.ADDED, null, null, null,
				ZonedDateTime.now(), wu);
		rData.addUpdateEvent(rue);

		if (ova.isPresent() && null != ova.get().getRelease()) {
			//Release already exists, proceeding with an update to the existing release
			final String dtoVersion = rData.getVersion(); // capture for lambda — rData is reassigned below
			ReleaseData existingRd = existingReleaseData.orElseThrow(() ->
					new RelizaException("Cannot find the existing release data associated with the version = " + dtoVersion));
			// Lock the row and decide on its committed state: endReservation (a person or the
			// scheduler ending this reservation) takes the same lock, so a reservation it ended in
			// the meantime is seen as ended here and refused below, instead of being overwritten.
			Release lockedExisting = repository.findByIdWriteLocked(existingRd.getUuid())
					.orElseThrow(() -> new RelizaException("Cannot find the existing release associated with the version = " + dtoVersion));
			entityManager.refresh(lockedExisting);
			existingRd = ReleaseData.dataFromRecord(lockedExisting);
			
			// If rebuildRelease is true, strip and rebuild the release regardless of lifecycle
			if (rebuildRelease) {
				log.info("Rebuilding release: uuid={}, version={}", existingRd.getUuid(), rData.getVersion());
				// Strip the existing release - clear artifacts, source code entries, commits, deliverables
				releaseDto.setUuid(existingRd.getUuid());
				releaseDto.setArtifacts(releaseDto.getArtifacts()); // use new artifacts from input
				releaseDto.setSourceCodeEntry(releaseDto.getSourceCodeEntry()); // use new SCE from input
				releaseDto.setCommits(releaseDto.getCommits()); // use new commits from input
				// Clear old deliverables - use new ones from input or empty list if not provided
				if (null == releaseDto.getInboundDeliverables()) {
					releaseDto.setInboundDeliverables(new LinkedList<>());
				}
				if (null == releaseDto.getOutboundDeliverables()) {
					releaseDto.setOutboundDeliverables(new LinkedList<>());
				}
				r = updateRelease(releaseDto, UpdateReleaseStrength.FULL, wu);
				r = updateReleaseLifecycle(existingRd.getUuid(), releaseDto.getLifecycle(), wu);
				rData = ReleaseData.dataFromRecord(r);
				// A rebuild replaces the inventory wholesale, and the base variant's outbound
				// deliverables are swapped after this in the same transaction (SCORE-71 ADR-2 (b)).
				invalidateMergedSbomRows(rData);
			} else if (existingRd.getLifecycle() != ReleaseLifecycle.PENDING) {
				// Only allow updates from PENDING lifecycle if rebuildRelease is false
				throw new RelizaException("Cannot create release because this version already belongs to another non-pending release, version = " + rData.getVersion());
			} else {
				releaseDto.setUuid(existingRd.getUuid());
				r = updateRelease(releaseDto, UpdateReleaseStrength.DRAFT_PENDING, wu);
				r = updateReleaseLifecycle(existingRd.getUuid(), releaseDto.getLifecycle(), wu);
				rData = ReleaseData.dataFromRecord(r);
				// A PENDING completion replaces the inventory too (SCORE-71 ADR-2 (b)).
				invalidateMergedSbomRows(rData);
			}
		} else if (ova.isPresent()) {
			r = saveRelease(r, rData, wu);
			rData = ReleaseData.dataFromRecord(r);
			variantService.ensureBaseVariantForRelease(rData, wu);
			VersionAssignment va = ova.get();
			va.setRelease(r.getUuid());
			va.setAssignmentType(AssignmentTypeEnum.ASSIGNED);
			versionAssignmentService.saveVersionAssignment(va);
			handleNewReleaseNotifications(rData, bdOpt.get());
		} else { // ova empty
			r = saveRelease(r, rData, wu);
			rData = ReleaseData.dataFromRecord(r);
			variantService.ensureBaseVariantForRelease(rData, wu);
			versionAssignmentService.createNewVersionAssignment(rData.getBranch(), rData.getVersion(), r.getUuid());
			handleNewReleaseNotifications(rData, bdOpt.get());
		}
		// Post-save side-effect: feature-set auto-integrate for any
		// downstream product whose dependency list includes this
		// component+branch. Best-effort and isolated from the
		// release-create transaction — pre-fix, an exception here
		// (e.g. concurrent state, malformed dep config) propagated up
		// through createRelease and the surrounding caller saw a null
		// return even though the row had already been written.
		if (rData.getLifecycle() == ReleaseLifecycle.ASSEMBLED ) {
			final ReleaseData postSaveRd = rData;
			if (!deferAutoIntegrate) {
				try { autoIntegrateProducts(postSaveRd); }
				catch (Exception e) { log.error("autoIntegrateProducts failed for release {}", postSaveRd.getUuid(), e); }
			}
		}
		// Queue SBOM-component reconciliation for any release that came in with
		// artifacts attached (e.g. addReleaseProgrammatic / addReleaseManual
		// passing them on the create payload). The post-creation addArtifact
		// path already calls requestReconcile per artifact, so this only fills
		// the gap for create-with-artifacts. Idempotent — markSbomReconcileRequested
		// no-ops if a request is already pending.
		//
		// Source-code-entry-only releases (the `--scearts` fs-bom CI flow)
		// used to slip through this gate because their BOM lives on the
		// SCE rather than on the release — resulting in 0-component
		// inventories until something else (a later addArtifact, a
		// deliverable add) triggered reconcile.
		// SbomComponentService.collectBomArtifactUuids already walks SCE
		// artifacts at reconcile time, so the only fix needed is to
		// extend the trigger gate. Outbound deliverables are not checked
		// here because they're materialised post-`ensureBaseVariantForRelease`
		// via a separate code path that has its own reconcile trigger;
		// the deliverable-add mutation surface invokes requestReconcile
		// directly.
		if (hasArtifactsRequiringReconcile(rData)) {
			sbomComponentService.requestReconcile(r.getUuid());
		}
		return r;
	}

	private boolean hasArtifactsRequiringReconcile (ReleaseData rd) {
		if (rd.getArtifacts() != null && !rd.getArtifacts().isEmpty()) return true;
		if (rd.getSourceCodeEntry() != null) {
			return getSourceCodeEntryService.getSourceCodeEntryData(rd.getSourceCodeEntry())
					.map(sce -> sce.getArtifacts() != null && !sce.getArtifacts().isEmpty())
					.orElse(false);
		}
		return false;
	}

	private void handleNewReleaseNotifications(ReleaseData rData, BranchData bd) {
		// A PENDING release is a scheduled (future) release; everything else is
		// a normal new release. The shared producer builds the payload itself,
		// so the branch data is no longer needed here.
		if (releaseChangeHook != null) {
			releaseChangeHook.onReleaseCreated(rData, rData.getLifecycle() == ReleaseLifecycle.PENDING);
		}
	}

	
}
