/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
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
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TableName;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Branch;
import io.reliza.model.BranchData;
import io.reliza.model.ComponentLock;
import io.reliza.model.DeclarativeProvenance;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.AutoIntegrateState;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.BranchDto;
import io.reliza.repositories.BranchRepository;
import io.reliza.versioning.VersionType;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

@Slf4j
@Service
public class BranchService {

	@PersistenceContext
	private EntityManager entityManager;
	
	@Autowired
    private GetComponentService getComponentService;
	
	@Autowired
    private AuditService auditService;

	@Autowired
	private VcsRepositoryService vcsRepositoryService;

	@Autowired
	@Lazy
	private DependencyPatternService dependencyPatternService;

	/**
	 * Told after each save of a branch record, from {@link #saveBranch}. Absent in CE, where the call is skipped.
	 */
	@Autowired(required = false)
	private BranchSavedHook branchSavedHook;

	private final BranchRepository repository;

	BranchService(BranchRepository repository) {
	    this.repository = repository;
	}
	
	public Optional<Branch> getBranch (UUID uuid) {
		return repository.findById(uuid);
	}

	/**
	 * Row-locks a branch for the remainder of the caller's transaction, so callers that
	 * read-then-write a branch-scoped invariant can serialize against each other.
	 *
	 * <p>{@code MANDATORY} rather than the usual {@code REQUIRED}: a lock taken in a
	 * transaction of its own is released the moment that transaction ends, so the caller would
	 * hold nothing while believing it did. Calling this outside a transaction is a programming
	 * error, not a silently weaker guarantee.
	 *
	 * @param branchUuid branch to lock
	 * @return the locked branch, or empty if no such branch exists
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Branch> getBranchWriteLocked (UUID branchUuid) {
		return repository.findByIdWriteLocked(branchUuid);
	}
	
	/**
	 * Convenience method to get branch name from UUID.
	 * Returns null if branch not found or UUID is null.
	 */
	public String getBranchName(UUID branchUuid) {
		if (branchUuid == null) return null;
		return getBranchData(branchUuid)
			.map(BranchData::getName)
			.orElse(null);
	}
	
	public Optional<BranchData> getBranchData (UUID uuid) {
		Optional<BranchData> bData = Optional.empty();
		Optional<Branch> b = getBranch(uuid);
		if (b.isPresent()) {
			bData = Optional
							.of(
								BranchData
									.branchDataFromDbRecord(b
										.get()
								));
		}
		return bData;
	} 
	
	public List<Branch> listBranchesOfComponent (UUID component, StatusEnum status) {
		List<Branch> brList = null;
		if (null == status) {
			brList = repository.findBranchesOfComponent(component.toString());
		} else {
			brList = repository.findBranchesOfComponentByStatus(component.toString(), status.toString());
		}
		return brList;
	}
	
	public List<BranchData> listBranchDataOfComponent (UUID component, StatusEnum status) {
		List<Branch> branchList = listBranchesOfComponent(component, status);
		return transformBranchToBranchData(branchList);
	}
	
	public List<Branch> listBranchesOfOrg (UUID orgUuid) {
		return repository.findBranchesOfOrg(orgUuid.toString());
	}

	public List<Branch> getBranches (Iterable<UUID> uuids) {
		return (List<Branch>) repository.findAllById(uuids);
	}
	
	public List<BranchData> getBranchDataList (Iterable<UUID> uuids) {
		List<Branch> branches = getBranches(uuids);
		return branches.stream().map(BranchData::branchDataFromDbRecord).collect(Collectors.toList());
	}
	
	public List<BranchData> listBranchDataOfOrg (UUID orgUuid) {
		var branches = listBranchesOfOrg(orgUuid);
		return branches
					.stream()
					.map(BranchData::branchDataFromDbRecord)
					.collect(Collectors.toList());
	}
	
	public boolean isBaseBranchOfProjExists (UUID component) {
		return getBaseBranchOfComponent(component).isPresent();
	}
	
	public Optional<Branch> getBaseBranchOfComponent (UUID component) {
		return repository.findBaseBranch(component
												.toString());
	}
	
	public Optional<Branch> findBranchByName (UUID component, String name) throws RelizaException {
		return findBranchByName (component, name, false, null);
	}
	
	public Set<UUID> findDeadBranches (UUID component, List<String> liveBranchNames) {
		Set<UUID> deadBranches = new HashSet<>();
		Set<String> cleanedLiveBranchNames = liveBranchNames.stream()
				.map(x -> Utils.cleanBranch(x)).map(x -> x.toLowerCase()).collect(Collectors.toSet());
		List<Branch> activeBranches = listBranchesOfComponent(component, StatusEnum.ACTIVE);
		Iterator<Branch> brIter = activeBranches.iterator();
		while (brIter.hasNext()) {
			Branch testBr = brIter.next();
			BranchData testBd = BranchData.branchDataFromDbRecord(testBr);
			String vcsBranch = StringUtils.isEmpty(testBd.getVcsBranch()) ? "" : testBd.getVcsBranch().toLowerCase();
			if (testBd.getType() != BranchType.BASE && testBd.getType() != BranchType.TAG 
					&& !cleanedLiveBranchNames.contains(testBd.getName().toLowerCase()) 
					&& !cleanedLiveBranchNames.contains(vcsBranch)) {
				deadBranches.add(testBr.getUuid());
			}
		}
		return deadBranches;
	}
	
	public Optional<Branch> findBranchByName (UUID component, String name, boolean create, WhoUpdated wu) throws RelizaException {
		Optional<Branch> ob = Optional.empty();
		// No name names no branch. Utils.cleanBranch(null) throws, which reached a caller that
		// omitted the branch as "Internal server error".
		if (StringUtils.isBlank(name)) return ob;
		List<Branch> branches = listBranchesOfComponent(component, null);
		Iterator<Branch> brIter = branches.iterator();
		// Normalize the search name for consistent comparison
		String cleanedName = Utils.cleanBranch(name);
		// TODO: disallow attachment of vcs branch to project branch with name matching name of other existing branch 
		while (ob.isEmpty() && brIter.hasNext()) {
			Branch testBr = brIter.next();
			BranchData testBd = BranchData.branchDataFromDbRecord(testBr);
			// Clean stored values for comparison to handle different ref formats
			String storedName = Utils.cleanBranch(testBd.getName());
			String storedVcsBranch = StringUtils.isEmpty(testBd.getVcsBranch()) ? "" : Utils.cleanBranch(testBd.getVcsBranch());
			if (cleanedName.equalsIgnoreCase(storedName) || cleanedName.equalsIgnoreCase(storedVcsBranch)) {
				ob = Optional.of(testBr);
			}
		}
		
		// Unarchive an existing archived branch when a release is incoming (create=true implies write intent)
		if (create && wu != null && ob.isPresent()) {
			BranchData foundBd = BranchData.branchDataFromDbRecord(ob.get());
			if (foundBd.getStatus() == StatusEnum.ARCHIVED) {
				log.info("Unarchiving branch {} ({}) due to incoming release", foundBd.getName(), foundBd.getUuid());
				foundBd.setStatus(StatusEnum.ACTIVE);
				Map<String,Object> recordData = Utils.dataToRecord(foundBd);
				ob = Optional.of(saveBranch(ob.get(), recordData, wu));
			}
		}

		if (ob.isEmpty() && create) {
			// create new branch and return it
			// TODO: sort out handling of vcs repository (consider removing it altogether and tying to branch to branch)
			Optional<ComponentData> ocd = getComponentService.getComponentData(component);
			if (ocd.isEmpty()) {
				throw new RelizaException("Component " + component + " not found");
			}
			ComponentData cd = ocd.get();
			BranchType bt = BranchData.resolveBranchTypeByName(cleanedName);
			ob = Optional.of(
					createBranch(cleanedName, component, bt, null, cleanedName, cd.getFeatureBranchVersioning(), cd.getMarketingVersionSchema(), wu)
			);
		}

		return ob;
	}
	
	public List<Branch> findFeatureSetsByChildComponentBranch (UUID orgUuid, UUID component, UUID branchUuid) {
		return repository.findFeatureSetsByChildComponentBranch(orgUuid.toString(), component.toString(), branchUuid.toString());
	}
	
	public List<BranchData> findFeatureSetDataByChildComponentBranch (UUID orgUuid, UUID component, UUID branchUuid) {
		return transformBranchToBranchData(findFeatureSetsByChildComponentBranch(orgUuid, component, branchUuid));
	}

	public List<Branch> findFeatureSetsByChildComponent (UUID orgUuid, UUID component) {
		return repository.findFeatureSetsByChildComponent(orgUuid.toString(), component.toString());
	}
	
	public List<BranchData> findBranchDataByChildComponent (UUID orgUuid, UUID component) {
		return transformBranchToBranchData(findFeatureSetsByChildComponent(orgUuid, component));
	}

	/**
	 * Return all feature sets in an org that include the given component as an
	 * auto-integrate dependency of any requirement type (REQUIRED, TRANSIENT, JOB or IGNORED),
	 * either via explicit dependencies or via matching dependency patterns.
	 * De-duplicated by feature-set UUID.
	 */
	public List<BranchData> findFeatureSetsDependingOnComponent (UUID orgUuid, UUID component) {
		Map<UUID, BranchData> byUuid = new LinkedHashMap<>();
		for (BranchData bd : findBranchDataByChildComponent(orgUuid, component)) {
			byUuid.put(bd.getUuid(), bd);
		}
		for (BranchData bd : dependencyPatternService.findFeatureSetsMatchingComponentByPattern(orgUuid, component)) {
			byUuid.putIfAbsent(bd.getUuid(), bd);
		}
		return new LinkedList<>(byUuid.values());
	}

	/**
	 * Return all feature sets in an org that include the given component+branch pair as
	 * an auto-integrate dependency of any requirement type (REQUIRED, TRANSIENT, JOB or IGNORED),
	 * either via explicit dependencies or via dependency patterns that resolve to this branch.
	 * De-duplicated by feature-set UUID.
	 */
	public List<BranchData> findFeatureSetsDependingOnBranch (UUID orgUuid, UUID component, UUID branchUuid) {
		Map<UUID, BranchData> byUuid = new LinkedHashMap<>();
		for (BranchData bd : findFeatureSetDataByChildComponentBranch(orgUuid, component, branchUuid)) {
			byUuid.put(bd.getUuid(), bd);
		}
		for (BranchData bd : dependencyPatternService.findFeatureSetsMatchingBranchByPattern(orgUuid, component, branchUuid)) {
			byUuid.putIfAbsent(bd.getUuid(), bd);
		}
		return new LinkedList<>(byUuid.values());
	}
	
	/**
	 * Find all feature sets in an organization that have dependency patterns configured
	 * and auto-integrate enabled. Used for pattern-based auto-integrate triggering.
	 * 
	 * @param orgUuid organization UUID
	 * @return list of feature sets with dependency patterns
	 */
	public List<Branch> findFeatureSetsWithDependencyPatterns(UUID orgUuid) {
		return repository.findFeatureSetsWithDependencyPatterns(orgUuid.toString());
	}
	
	public List<BranchData> findFeatureSetDataWithDependencyPatterns(UUID orgUuid) {
		return transformBranchToBranchData(findFeatureSetsWithDependencyPatterns(orgUuid));
	}
	
	private List<BranchData> transformBranchToBranchData (Collection<Branch> branches) {
		return branches.stream()
				.map(BranchData::branchDataFromDbRecord)
				.collect(Collectors.toList());
	}
	
	/**
	 * Find a branch by component UUID and branch name.
	 * Used for pattern-based dependency matching.
	 * 
	 * @param componentUuid the component UUID
	 * @param branchName the branch name to find
	 * @return Optional of BranchData if found
	 */
	public Optional<BranchData> findBranchByComponentAndName(UUID componentUuid, String branchName) {
		List<Branch> branches = listBranchesOfComponent(componentUuid, StatusEnum.ACTIVE);
		return branches.stream()
			.map(BranchData::branchDataFromDbRecord)
			.filter(bd -> branchName.equalsIgnoreCase(bd.getName()) || 
				branchName.equalsIgnoreCase(bd.getVcsBranch()))
			.findFirst();
	}

	public Branch createBranch (String name, ComponentData cd,
			UUID vcsRepoUuid, String vcsBranch, String versionPin, String marketingVersionPin, WhoUpdated wu) throws RelizaException {
		BranchType bt = BranchData.resolveBranchTypeByName(name);
		return createBranch(name, cd, bt, vcsRepoUuid, vcsBranch, versionPin, marketingVersionPin, wu);
	}
	
	public Branch createBranch (String name, ComponentData cd, BranchType type, 
			UUID vcsRepoUuid, String vcsBranch, String versionPin, String marketingVersionPin, WhoUpdated wu) throws RelizaException {
		// Validate branch name
		if (StringUtils.isBlank(name)) {
			throw new RelizaException("Branch name cannot be empty");
		}

		// One base branch per component. updateBranch enforces this by demoting the incumbent
		// when a branch is promoted; creation refuses instead, because a create call has no
		// business quietly reconfiguring an existing branch. Without the guard a second base
		// could be created and every later getBaseBranchOfComponent would fail with an
		// ambiguous-result error far from the call that caused it.
		if (BranchType.BASE == type && getBaseBranchOfComponent(cd.getUuid()).isPresent()) {
			throw new RelizaException("Component " + cd.getName() + " already has a base "
					+ (cd.getType() == ComponentData.ComponentType.PRODUCT ? "feature set" : "branch")
					+ "; promote the intended one with updateBranch instead of creating another");
		}

		// A caller-supplied repository must be the component's org's own.
		if (null != vcsRepoUuid) {
			requireVcsOfOrg(vcsRepoUuid, cd.getOrg(), "new branch of component " + cd.getUuid());
		}
		
		// if no vcs data or version data provided, use parent project settings
		if (null == vcsRepoUuid || StringUtils.isEmpty(vcsBranch) || StringUtils.isEmpty(versionPin)) {
			if (StringUtils.isEmpty(versionPin)) {
				// Component carries two schemas: versionSchema for the BASE
				// branch and featureBranchVersioning for everything else. Pick
				// the one that matches the type being created so non-base
				// branches don't silently inherit the BASE branch's schema.
				// For non-BASE branches, fall back to the FEATURE_BRANCH
				// default (Branch.Micro) when the component has no setting —
				// avoids creating a branch with an empty schema string.
				if (type == BranchType.BASE) {
					versionPin = cd.getVersionSchema();
				} else {
					versionPin = StringUtils.isNotEmpty(cd.getFeatureBranchVersioning())
							? cd.getFeatureBranchVersioning()
							: VersionType.FEATURE_BRANCH.getSchema();
				}
			}
			if (null == vcsRepoUuid && cd.getType() == ComponentType.COMPONENT) {
				vcsRepoUuid = ownOrgVcsOrNull(cd.getVcs(), cd.getOrg(), "component " + cd.getUuid());
			}
			if (null == vcsBranch && cd.getType() == ComponentType.COMPONENT) {
				vcsBranch = name;
			}
		}
		
		Branch b = new Branch();
		BranchData bd = BranchData.branchDataFactory(name, cd.getUuid(), cd.getOrg(),
				StatusEnum.ACTIVE, type, vcsRepoUuid, vcsBranch, versionPin, marketingVersionPin);
		
		Map<String,Object> recordData = Utils.dataToRecord(bd);
		return saveBranch(b, recordData, wu);
	}
	
	public Branch createBranch (String name, UUID component, BranchType type, 
			UUID vcsRepoUuid, String vcsBranch, String versionPin, String marketingVersionPin, WhoUpdated wu) throws RelizaException {
			ComponentData cd = getComponentService.getComponentData(component).get();
			return createBranch(name, cd, type, vcsRepoUuid, vcsBranch, versionPin, marketingVersionPin, wu);
	}
	
	public Branch createBranch (String name, UUID component, BranchType type,
					WhoUpdated wu) throws RelizaException {
		return createBranch(name, component, type, null, null, null, null, wu);
	}
	
	/**
	 * The branch's data read under a row write lock. Same contract and same reason as
	 * {@code ComponentService.getComponentDataWriteLocked}.
	 */
	@Transactional
	public BranchData getBranchDataWriteLocked(UUID branchUuid) throws RelizaException {
		Branch b = repository.findByIdWriteLocked(branchUuid)
				.orElseThrow(() -> new RelizaException("Branch not found: " + branchUuid));
		// Discard any pre-lock copy of this row; see ComponentService.getComponentDataWriteLocked.
		entityManager.refresh(b);
		return BranchData.branchDataFromDbRecord(b);
	}
	
	/** Replace the branch's lock list. Persistence only; see {@code ComponentService.setLocks}. */
	@Transactional
	public BranchData setLocks(UUID branchUuid, List<ComponentLock> locks, WhoUpdated wu)
			throws RelizaException {
		Branch b = repository.findByIdWriteLocked(branchUuid)
				.orElseThrow(() -> new RelizaException("Branch not found: " + branchUuid));
		BranchData bd = BranchData.branchDataFromDbRecord(b);
		bd.setLocks(locks == null ? new LinkedList<>() : locks);
		return BranchData.branchDataFromDbRecord(saveBranch(b, Utils.dataToRecord(bd), wu));
	}

	@Transactional
	private Branch saveBranch (Branch b, Map<String,Object> recordData, WhoUpdated wu) throws RelizaException {
		// let's add some validation here
		// per schema version 0 we require that schema version 0 has name and project
		if (null == recordData || recordData.isEmpty() || 
				!recordData.containsKey(CommonVariables.NAME_FIELD) ||
				!recordData.containsKey(CommonVariables.COMPONENT_FIELD)) {
			throw new RelizaException("Branch must have name and project in record data");
		}

		// if branch has version validate that 
		// add audit record for any updates
		Optional<Branch> existingRecord = getBranch(b.getUuid());
		if (existingRecord.isPresent()) {
			auditService.createAndSaveAuditRecord(TableName.BRANCHES, b);
			b.setRevision(b.getRevision() + 1);
			b.setLastUpdatedDate(ZonedDateTime.now());
		}
		b.setRecordData(recordData);
		b = (Branch) WhoUpdated.injectWhoUpdatedData(b, wu);
		Branch saved = repository.save(b);
		tellBranchSaved(saved);
		return saved;
	}

	/**
	 * Tells the branch-saved hook, when there is one, of a saved branch, with the component and the organization of
	 * its record. A failure of the hook is logged with the branch uuid and the save stands.
	 */
	private void tellBranchSaved(Branch saved) {
		if (null == branchSavedHook || null == saved) return;
		try {
			BranchData bd = BranchData.branchDataFromDbRecord(saved);
			branchSavedHook.onBranchSaved(saved.getUuid(), bd.getComponent(), bd.getOrg());
		} catch (RuntimeException e) {
			log.error("The branch-saved hook failed for branch {}; the branch is saved", saved.getUuid(), e);
		}
	}

	/**
	 * Record the last declarative apply on a branch, in place (TPF-71 / TPF-108): no other field changes,
	 * no revision, no audit row, no who-updated keys. {@code wu} is kept for the callers; the stamp does not
	 * write it. No lock: no branch writer locks, so one here would order the stamp against nothing.
	 */
	@Transactional
	public void stampDeclarativeProvenance(UUID branchUuid, DeclarativeProvenance provenance, WhoUpdated wu) throws RelizaException {
		Objects.requireNonNull(provenance, "provenance");
		getBranch(branchUuid).orElseThrow(() -> new RelizaException("Branch not found: " + branchUuid));
		String json;
		try {
			json = Utils.OM.writeValueAsString(provenance);
		} catch (JacksonException e) {
			throw new IllegalStateException("Could not serialize the declarative provenance of branch " + branchUuid, e);
		}
		if (repository.stampDeclarativeProvenance(branchUuid, json) == 0) {
			throw new RelizaException("Branch not found: " + branchUuid);
		}
		Branch m = repository.findById(branchUuid).orElseThrow(() -> new RelizaException("Branch not found: " + branchUuid));
		entityManager.refresh(m); // a fresh read by uuid, then the refresh (TPF-108 4.6)
	}

	/**
	 * Refuses a VCS repository that is missing or belongs to another organization than the
	 * branch, with one message for both so the refusal is not an existence oracle. Applies to
	 * global admins too: a branch has no legitimate reason to point at another org's repository.
	 *
	 * @param subject what the vcs was submitted for, for the log only
	 */
	private void requireVcsOfOrg(UUID vcsUuid, UUID branchOrg, String subject) throws RelizaException {
		if (vcsRepositoryService.getVcsRepositoryData(vcsUuid, branchOrg).isEmpty()) {
			log.error("SECURITY: submitted wrong vcs id = {} for {} in org = {}", vcsUuid, subject, branchOrg);
			throw new RelizaException(CommonVariables.VCS_REPOSITORY_NOT_FOUND_MESSAGE);
		}
	}

	/**
	 * A vcs inherited from stored data (the component's default, a cloned branch's) is kept
	 * only if it is the org's own. A missing or foreign one, written before the reference was
	 * checked, is dropped rather than propagated or turned into a failure.
	 *
	 * @param source where the vcs was inherited from, for the log only
	 */
	private UUID ownOrgVcsOrNull(UUID vcsUuid, UUID org, String source) {
		if (null == vcsUuid) return null;
		if (vcsRepositoryService.getVcsRepositoryData(vcsUuid, org).isPresent()) return vcsUuid;
		log.warn("LEGACY-REF: {} in org {} links vcs {} that is missing or outside the org; new branch does not inherit it",
				source, org, vcsUuid);
		return null;
	}

	@Transactional
	public BranchData updateBranch (BranchDto branchDto, WhoUpdated wu) throws RelizaException {
		BranchData retBd = null;
		Optional<Branch> bOpt = getBranch(branchDto.getUuid());
		if (bOpt.isPresent()) {
			Branch b = bOpt.get();
			BranchData bd = BranchData.branchDataFromDbRecord(b);
			if (StringUtils.isNotEmpty(branchDto.getName())) {
				bd.setName(branchDto.getName());
			}
			if (null != branchDto.getVcs()) {
				// Only a changed value is checked: the UI resends the stored vcs on every
				// edit, and re-saving an existing reference introduces nothing new. A stored
				// legacy reference is neutralised by the readers and the SCE path instead.
				if (!branchDto.getVcs().equals(bd.getVcs())) {
					requireVcsOfOrg(branchDto.getVcs(), bd.getOrg(), "branch " + bd.getUuid());
				}
				bd.setVcs(branchDto.getVcs());
			}
			if (null != branchDto.getVcsBranch()) {
				bd.setVcsBranch(branchDto.getVcsBranch());
			}
			if (null != branchDto.getVersionSchema()) {
				bd.setVersionSchema(branchDto.getVersionSchema());
			}
			if (null != branchDto.getMarketingVersionSchema()) {
				bd.setMarketingVersionSchema(branchDto.getMarketingVersionSchema());
			}
			if (null != branchDto.getMetadata()) {
				bd.setMetadata(branchDto.getMetadata());
			}
			if (null != branchDto.getAutoIntegrate()) {
				bd.setAutoIntegrate(branchDto.getAutoIntegrate());
			}
			if (null != branchDto.getFindingAnalyticsParticipation()) {
				bd.setFindingAnalyticsParticipation(branchDto.getFindingAnalyticsParticipation());
			}
			if (null != branchDto.getDependencies()) {
				checkCircularBranchDependency(branchDto.getUuid(), branchDto.getDependencies());
				// TODO: also reject the update if it would leave this feature set
				// without a Helm-kind dependency while it is still attached to one
				// or more instance plans. Requires a saas-side lookup
				// (instances by product/featureSet) that cannot be invoked from
				// this shared-layer service without breaking the
				// shared <- oss <- saas layering. Sketch:
				//   1. resolve component+kind for each new dep
				//   2. if no HELM-kind dep remains, query
				//      InstanceService.findInstancesByFeatureSet(branchUuid)
				//   3. if any active instance plan references this branch,
				//      throw RelizaException with a sensible message
				// The attach-time guard in InstanceService.validateFeatureSetHelmDependency
				// covers the common path; this edit-time guard is a follow-up.
				// A submitted entry without autoIntegrateInclusion keeps the stored value of the same
				// component, so an older client resending the list does not reset an exclusion.
				keepStoredAutoIntegrateInclusion(bd.getDependencies(), branchDto.getDependencies());
				bd.setDependencies(branchDto.getDependencies());
			}
			if (null != branchDto.getDependencyPatterns()) {
				// Validate regex patterns and assign UUIDs to newly-inserted patterns
				DependencyPatternService.validatePatterns(branchDto.getDependencyPatterns(), bd.getDependencyPatterns());
				for (BranchData.DependencyPattern pattern : branchDto.getDependencyPatterns()) {
					if (pattern.getUuid() == null) {
						pattern.setUuid(UUID.randomUUID());
					}
				}
				bd.setDependencyPatterns(branchDto.getDependencyPatterns());
			}
				// don't convert from base to regular, only allow make base functionality
			if (BranchType.BASE == branchDto.getType()) {
				// Get the old base branch BEFORE setting the new one
				Optional<Branch> oldBaseBranchOpt = getBaseBranchOfComponent(bd.getComponent());
				
				// Only proceed if there's an existing base branch and it's different from the current branch
				if (oldBaseBranchOpt.isPresent() && !oldBaseBranchOpt.get().getUuid().equals(bd.getUuid())) {
					Branch oldBaseBranch = oldBaseBranchOpt.get();
					BranchData oldBaseBranchData = BranchData.branchDataFromDbRecord(oldBaseBranch);
					oldBaseBranchData.setType(BranchType.REGULAR);
					Map<String,Object> recordDataOld = Utils.dataToRecord(oldBaseBranchData);
					saveBranch(oldBaseBranch, recordDataOld, wu);
				}
				
				// Now set the current branch to BASE
				bd.setType(BranchType.BASE);
			} else if (null != branchDto.getType() && BranchType.BASE != bd.getType()) {
				// Only overwrite an existing non-BASE type when the DTO
				// actually carries a new type. Without the dto-null guard,
				// any updateBranch call whose DTO omits `type` (e.g. the
				// post-create dependency wiring in createFeatureSetFromRelease,
				// or any UI partial update) silently clears the field.
				bd.setType(branchDto.getType());
			}
				Map<String,Object> recordData = Utils.dataToRecord(bd);
				b = saveBranch(b, recordData, wu);
				retBd = BranchData.branchDataFromDbRecord(b);
		}
		return retBd;
	}
	
	public List<BranchData> moveBranchesOfComponentToNewOrg(UUID projectUuid, UUID orgUuid,
		WhoUpdated wu) throws RelizaException {
		// locate branches first
		List<Branch> brList = listBranchesOfComponent(projectUuid, null);
		List<BranchData> retList = new LinkedList<>();
		
		// now for each branch, set it to new org
		for (Branch b : brList) {
			BranchData bd = BranchData.branchDataFromDbRecord(b);
			bd.setOrg(orgUuid);
			// save
			saveBranch(b, Utils.dataToRecord(bd), wu);
			retList.add(bd);
		}
		return retList;
	}

	/**
	 * The keep-stored rule for {@link ChildComponent#getAutoIntegrateInclusion()} on a write of the
	 * dependency list: each submitted entry whose value is null takes the stored value of the stored
	 * entry of the same component (the one with the same branch, else the first). A submitted
	 * ENABLED or DISABLED is kept as sent; an entry whose component is not on the stored list stays
	 * null and reads as ENABLED. Sets the value on the submitted entries in place.
	 */
	public static void keepStoredAutoIntegrateInclusion (List<ChildComponent> stored, List<ChildComponent> submitted) {
		if (null == submitted || null == stored || stored.isEmpty()) return;
		for (ChildComponent cp : submitted) {
			if (null == cp || null != cp.getAutoIntegrateInclusion()) continue;
			cp.setAutoIntegrateInclusion(storedAutoIntegrateInclusion(stored, cp.getUuid(), cp.getBranch()));
		}
	}

	/**
	 * The stored value of the entry of a component in a dependency list: the entry with the same
	 * branch, else the first entry of the component; null when the component has no entry or the
	 * entry has no value.
	 */
	public static AutoIntegrateInclusion storedAutoIntegrateInclusion (List<ChildComponent> stored, UUID component, UUID branch) {
		if (null == stored || null == component) return null;
		ChildComponent first = null;
		for (ChildComponent sc : stored) {
			if (null == sc || !component.equals(sc.getUuid())) continue;
			if (Objects.equals(branch, sc.getBranch())) return sc.getAutoIntegrateInclusion();
			if (null == first) first = sc;
		}
		return null == first ? null : first.getAutoIntegrateInclusion();
	}

	/**
	 * Validates that the proposed dependencies for branch {@code selfBranchUuid} would not
	 * create a circular dependency. Walks the dependency graph of each proposed child branch
	 * transitively; if {@code selfBranchUuid} is encountered, the dependency chain is circular.
	 *
	 * @throws RelizaException if a cycle is detected
	 */
	public void checkCircularBranchDependency(UUID selfBranchUuid, List<ChildComponent> proposedDeps) throws RelizaException {
		Set<UUID> visited = new HashSet<>();
		Deque<UUID> queue = new ArrayDeque<>();
		for (ChildComponent cc : proposedDeps) {
			if (cc.getBranch() != null) queue.add(cc.getBranch());
		}
		while (!queue.isEmpty()) {
			UUID current = queue.poll();
			if (selfBranchUuid.equals(current)) {
				throw new RelizaException("Circular dependency detected: feature set " + selfBranchUuid + " would depend on itself");
			}
			if (visited.add(current)) {
				getBranchData(current).ifPresent(bd ->
					bd.getDependencies().forEach(cc -> {
						if (cc.getBranch() != null) queue.add(cc.getBranch());
					})
				);
			}
		}
	}

	public BranchData addChildComponentsToBranch(BranchData branchData,
			List<ChildComponent> childComponents, WhoUpdated wu) throws RelizaException {
		// merge child projects - if a new one is present, add it, if we have in parameter the one which already existed, substitute with the new one
		
		// prep work - construct by project (without branches) and by branch set of existing dependencies
		List<ChildComponent> existingDeps = branchData.getDependencies();
		Map<UUID, ChildComponent> existingPerComponentCPs = new LinkedHashMap<>();
		Map<UUID, ChildComponent> existingPerBranchCPs = new LinkedHashMap<>();
		
		existingDeps.forEach(ed -> {
			if (null != ed.getBranch()) {
				existingPerBranchCPs.put(ed.getBranch(), ed);
			} else {
				existingPerComponentCPs.put(ed.getUuid(), ed);
			}
		});
		
		// now same processing over supllied deps
		Map<UUID, ChildComponent> suppliedPerComponentCPs = new LinkedHashMap<>();
		Map<UUID, ChildComponent> suppliedPerBranchCPs = new LinkedHashMap<>();
		childComponents.forEach(cp -> {
			if (null != cp.getBranch()) {
				suppliedPerBranchCPs.put(cp.getBranch(), cp);
			} else {
				suppliedPerComponentCPs.put(cp.getUuid(), cp);
			}
		});
		
		// combine
		existingPerComponentCPs.putAll(suppliedPerComponentCPs);
		existingPerBranchCPs.putAll(suppliedPerBranchCPs);
		
		// unwind
		List<ChildComponent> newDeps = new LinkedList<>(existingPerBranchCPs.values());
		newDeps.addAll(existingPerComponentCPs.values());
		
		
		// save
		BranchDto branchDto = BranchDto.builder()
								.uuid(branchData.getUuid())
								.dependencies(newDeps)
								.build();
		
		return updateBranch(branchDto, wu);
	}

	public Boolean archiveBranch(UUID branchUuid, WhoUpdated wu) throws RelizaException {
		Boolean archived = false;
		Optional<Branch> obr = getBranch(branchUuid);
		if (obr.isPresent()) {
			BranchData bd = BranchData.branchDataFromDbRecord(obr.get());
			if (BranchData.BranchType.BASE == bd.getType()) {
				throw new RelizaException("Cannot archive base branch");
			}
			bd.setStatus(StatusEnum.ARCHIVED);
			Map<String,Object> recordData = Utils.dataToRecord(bd);
			saveBranch(obr.get(), recordData, wu);
			archived = true;
		}
		return archived;
	}

	/** archiveBranch in its own transaction, for the bulk loop: REQUIRES_NEW is the point. */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public Boolean archiveBranchIsolated(UUID branchUuid, WhoUpdated wu) throws RelizaException {
		return archiveBranch(branchUuid, wu);
	}
	
	public Boolean unarchiveBranch(UUID branchUuid, WhoUpdated wu) throws RelizaException {
		Boolean unarchived = false;
		Optional<Branch> obr = getBranch(branchUuid);
		if (obr.isPresent()) {
			BranchData bd = BranchData.branchDataFromDbRecord(obr.get());
			bd.setStatus(StatusEnum.ACTIVE);
			Map<String,Object> recordData = Utils.dataToRecord(bd);
			saveBranch(obr.get(), recordData, wu);
			unarchived = true;
		}
		return unarchived;
	}

	/**
	 * Archive all branches of a component (including base branch).
	 * This is called when archiving a component.
	 * 
	 * @param componentUuid UUID of the component
	 * @param wu WhoUpdated information
	 */
	public void archiveAllBranchesOfComponent(UUID componentUuid, WhoUpdated wu) throws RelizaException {
		List<Branch> branches = listBranchesOfComponent(componentUuid, null);
		for (Branch branch : branches) {
			BranchData bd = BranchData.branchDataFromDbRecord(branch);
			bd.setStatus(StatusEnum.ARCHIVED);
			Map<String, Object> recordData = Utils.dataToRecord(bd);
			saveBranch(branch, recordData, wu);
		}
	}

	public Branch cloneBranch (BranchData originalBranch, String name, String versionSchema, 
		BranchType bt, WhoUpdated wu) throws RelizaException {
			return cloneBranch(originalBranch, name, versionSchema, bt, wu, null);
	}
	
	public Branch cloneBranch (BranchData originalBranch, String name, String versionSchema, 
		BranchType bt, WhoUpdated wu, ChildComponent dependecyOverride ) throws RelizaException {
		
		Branch b = new Branch();
		if (null == bt) {
			if (originalBranch.getType() == BranchType.BASE) {
				bt = BranchData.resolveBranchTypeByName(originalBranch.getName());
			} else {
				bt = originalBranch.getType();
			}
		}
		BranchData bd = BranchData.branchDataFactory(name, originalBranch.getComponent(), 
				originalBranch.getOrg(), StatusEnum.ACTIVE, bt,
				ownOrgVcsOrNull(originalBranch.getVcs(), originalBranch.getOrg(), "branch " + originalBranch.getUuid()),
				null, null, null);
		bd.setAutoIntegrate(originalBranch.getAutoIntegrate());
		bd.setCreatedType(wu.getCreatedType());
		
		if (StringUtils.isNotEmpty(versionSchema)) {
			bd.setVersionSchema(versionSchema);
		} else {
			bd.setVersionSchema(originalBranch.getVersionSchema());
		}

		// the clone inherits the full dependency configuration: manual deps and patterns
		bd.setDependencyPatterns(new LinkedList<>(originalBranch.getDependencyPatterns()));
		if(dependecyOverride == null){
			bd.setDependencies(new LinkedList<>(originalBranch.getDependencies()));
		}else{
			List<ChildComponent> dependecies = originalBranch.getDependencies().stream().map(dep -> {
				if(dep.getUuid().equals(dependecyOverride.getUuid()))
					return dependecyOverride;
				return dep;
			}).collect(Collectors.toList());
			bd.setDependencies(new LinkedList<>(dependecies));
		}
		
		Map<String,Object> recordData = Utils.dataToRecord(bd);
		return saveBranch(b, recordData, wu);
	}

	public void saveAll(List<Branch> branches){
		repository.saveAll(branches);
	}
	
	public BranchData getBranchDataFromBranchString(String branchStr, UUID projectId, WhoUpdated wu) throws RelizaException {
		UUID branchUuid = null;
		Optional<Branch> ob = Optional.empty();
		// normalize branch string
		branchStr = Utils.cleanBranch(branchStr);
		try {
			branchUuid = UUID.fromString(branchStr);
			ob = getBranch(branchUuid);
			// Unarchive if needed (UUID path — findBranchByName handles the name path)
			if (ob.isPresent() && wu != null) {
				BranchData tempBd = BranchData.branchDataFromDbRecord(ob.get());
				if (tempBd.getStatus() == StatusEnum.ARCHIVED) {
					log.info("Unarchiving branch {} ({}) due to incoming release", tempBd.getName(), branchUuid);
					tempBd.setStatus(StatusEnum.ACTIVE);
					Map<String,Object> recordData = Utils.dataToRecord(tempBd);
					ob = Optional.of(saveBranch(ob.get(), recordData, wu));
				}
			}
		} catch (IllegalArgumentException e) {
			// parse branch from name
			try {
				ob = findBranchByName(projectId, branchStr, true, wu);
			} catch (RelizaException re) {
				throw new AccessDeniedException(re.getMessage());
			}
			branchUuid = ob.get().getUuid();
		}
		if (ob.isEmpty()) {
			throw new IllegalStateException("submitted branch must exist");
		}
		BranchData bd = BranchData.branchDataFromDbRecord(ob.get());
		if (!bd.getComponent().equals(projectId)) {
			throw new RelizaException("Branch does not belong to this component");
		}
		return bd;
	}
	
}
