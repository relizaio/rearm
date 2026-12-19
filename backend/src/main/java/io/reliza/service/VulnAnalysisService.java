/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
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
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.type.TypeReference;

import io.reliza.common.CommonVariables.TableName;
import io.reliza.exceptions.RelizaException;
import io.reliza.common.Utils;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.Awareness;
import io.reliza.model.AwarenessEdit;
import io.reliza.model.AwarenessSource;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.BranchData;
import io.reliza.model.ConcludedBy;
import io.reliza.model.ConclusionStamps;
import io.reliza.model.ConclusionWithdrawal;
import io.reliza.model.CorrectionReference;
import io.reliza.model.CorrectionReferenceEdit;
import io.reliza.model.ConfirmedFrom;
import io.reliza.model.ImportedFrom;
import io.reliza.model.OrganizationData;
import io.reliza.model.VexComplianceFramework;
import io.reliza.model.ComponentData;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.ReleaseData;
import io.reliza.model.UserData;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.VexValidationInput;
import io.reliza.repositories.VulnAnalysisRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class VulnAnalysisService {
	
	@Autowired
	private VulnAnalysisRepository vulnAnalysisRepository;
	
	@Autowired
	private AuditService auditService;
	
	@Autowired
	private SharedReleaseService sharedReleaseService;
	
	@Autowired
	private BranchService branchService;
	
	@Autowired
	private GetComponentService getComponentService;
	
	@Autowired
	private GetOrganizationService getOrganizationService;
	
	@Autowired
	private VulnAnalysisRecomputeDispatcher vulnAnalysisRecomputeDispatcher;
	
	/** FDAW-220 3.4: lazy, UserService has a wide dependency graph; the name is read only when a stamp is written. */
	@Autowired
	@Lazy
	private UserService userService;

	@PersistenceContext
	private EntityManager entityManager;
	
	/** FDAW-226 3.2: the computed default of the awareness date, in the write that first makes a record EXPLOITABLE. */
	@Autowired
	private AwarenessDefaultService awarenessDefaultService;
	
	/** FDAW-226 3.4: the advisory's published date, read only by a person's change of the awareness date. */
	@Autowired
	@Lazy
	private VulnerabilityRecordService vulnerabilityRecordService;
	
	/** FDAW-226 3.2: the only clock of the awareness date, the "today" of a person's change. */
	private Clock clock = Clock.systemUTC();
	
	/** Tests only: a fixed clock for the awareness date's "today" (FDAW-226). */
	void setClock(Clock clock) {
		this.clock = clock;
	}
	
	/**
	 * Get VulnAnalysis entity by UUID
	 */
	public Optional<VulnAnalysis> getVulnAnalysis(UUID analysisUuid) {
		return vulnAnalysisRepository.findById(analysisUuid);
	}
	
	/**
	 * Get VulnAnalysisData by UUID
	 */
	public Optional<VulnAnalysisData> getVulnAnalysisData(UUID analysisUuid) {
		Optional<VulnAnalysisData> vulnAnalysisData = Optional.empty();
		Optional<VulnAnalysis> vulnAnalysis = getVulnAnalysis(analysisUuid);
		if (vulnAnalysis.isPresent()) {
			vulnAnalysisData = Optional.of(VulnAnalysisData.dataFromRecord(vulnAnalysis.get()));
		}
		return vulnAnalysisData;
	}
	
	/**
	 * Find analysis by org, location, finding ID, and scope
	 */
	public Optional<VulnAnalysisData> findByOrgAndLocationAndFindingIdAndScope(
			UUID org, String location, String findingId, AnalysisScope scope) {
		Optional<VulnAnalysis> vulnAnalysis = vulnAnalysisRepository.findByOrgAndLocationAndFindingIdAndScope(
				org.toString(), location, findingId, scope.name());
		return vulnAnalysis.map(VulnAnalysisData::dataFromRecord);
	}
	
	/**
	 * Find analysis by org, location, finding ID, scope, and finding type
	 */
	public Optional<VulnAnalysisData> findByOrgAndLocationAndFindingIdAndScopeAndType(
			UUID org, String location, String findingId, AnalysisScope scope, UUID scopeId, FindingType findingType) {
		Optional<VulnAnalysis> vulnAnalysis = vulnAnalysisRepository.findByOrgAndLocationAndFindingIdAndScopeAndType(
				org.toString(), location, findingId, scope.name(), scopeId.toString(), findingType.name());
		return vulnAnalysis.map(VulnAnalysisData::dataFromRecord);
	}
	
	/**
	 * Find all analyses for a specific org, location, finding ID, and finding type
	 */
	public List<VulnAnalysisData> findByOrgAndLocationAndFindingIdAndType(UUID org, String location, String findingId, FindingType findingType) {
		// Minimize PURL if location is a PURL (for VULNERABILITY and VIOLATION types)
		String normalizedLocation = location;
		if ((findingType == FindingType.VULNERABILITY || findingType == FindingType.VIOLATION) 
			&& StringUtils.isNotEmpty(location) && location.startsWith("pkg:")) {
			normalizedLocation = Utils.minimizePurl(location);
		}
		
		List<VulnAnalysis> analyses = vulnAnalysisRepository.findByOrgAndLocationAndFindingIdAndType(
				org.toString(), normalizedLocation, findingId, findingType.name());
		return analyses.stream()
				.map(VulnAnalysisData::dataFromRecord)
				.collect(Collectors.toList());
	}
	
	/**
	 * Find all analyses for a specific org and finding ID
	 */
	public List<VulnAnalysisData> findByOrgAndFindingId(UUID org, String findingId) {
		List<VulnAnalysis> analyses = vulnAnalysisRepository.findByOrgAndFindingId(org.toString(), findingId);
		return analyses.stream()
				.map(VulnAnalysisData::dataFromRecord)
				.collect(Collectors.toList());
	}
	
	/**
	 * Find all analyses for a specific org, scope, and scopeUuid
	 */
	public List<VulnAnalysisData> findByOrgAndScopeAndScopeUuid(UUID org, AnalysisScope scope, UUID scopeUuid) {
		List<VulnAnalysis> analyses = vulnAnalysisRepository.findByOrgAndScopeAndScopeUuid(
				org.toString(), scope.name(), scopeUuid.toString());
		return analyses.stream()
				.map(VulnAnalysisData::dataFromRecord)
				.collect(Collectors.toList());
	}
	
	/**
	 * Find all analyses for a specific org
	 */
	public List<VulnAnalysisData> findByOrg(UUID org) {
		List<VulnAnalysis> analyses = vulnAnalysisRepository.findByOrg(org.toString());
		return analyses.stream()
				.map(VulnAnalysisData::dataFromRecord)
				.collect(Collectors.toList());
	}
	
	/**
	 * Find all vulnerability analyses affecting a component
	 * Includes: component-scoped analyses and org-wide analyses
	 */
	public List<VulnAnalysisData> findAllVulnAnalysisAffectingComponent(UUID componentUuid) throws RelizaException {
		Optional<ComponentData> componentData = getComponentService.getComponentData(componentUuid);
		if (componentData.isEmpty()) {
			throw new RelizaException("Component not found: " + componentUuid);
		}
		
		UUID org = componentData.get().getOrg();
		List<VulnAnalysis> analyses = vulnAnalysisRepository.findAffectingComponent(
				org.toString(), componentUuid.toString());
		return analyses.stream()
				.map(VulnAnalysisData::dataFromRecord)
				.collect(Collectors.toList());
	}
	
	/**
	 * Find all vulnerability analyses affecting a branch
	 * Includes: branch-scoped, component-scoped (parent), and org-wide analyses
	 */
	public List<VulnAnalysisData> findAllVulnAnalysisAffectingBranch(UUID branchUuid) throws RelizaException {
		Optional<BranchData> branchData = branchService.getBranchData(branchUuid);
		if (branchData.isEmpty()) {
			throw new RelizaException("Branch not found: " + branchUuid);
		}
		
		UUID org = branchData.get().getOrg();
		UUID componentUuid = branchData.get().getComponent();
		
		List<VulnAnalysis> analyses = vulnAnalysisRepository.findAffectingBranch(
				org.toString(), branchUuid.toString(), componentUuid.toString());
		return analyses.stream()
				.map(VulnAnalysisData::dataFromRecord)
				.collect(Collectors.toList());
	}
	
	/**
	 * Find all vulnerability analyses affecting a release
	 * Includes: release-scoped, branch-scoped (parent), component-scoped (parent), and org-wide analyses
	 */
	public List<VulnAnalysisData> findAllVulnAnalysisAffectingRelease(UUID releaseUuid) throws RelizaException {
		Optional<ReleaseData> releaseData = sharedReleaseService.getReleaseData(releaseUuid);
		if (releaseData.isEmpty()) {
			throw new RelizaException("Release not found: " + releaseUuid);
		}
		
		UUID org = releaseData.get().getOrg();
		UUID branchUuid = releaseData.get().getBranch();
		
		// Get component from branch
		Optional<BranchData> branchData = branchService.getBranchData(branchUuid);
		if (branchData.isEmpty()) {
			throw new RelizaException("Branch not found for release: " + branchUuid);
		}
		UUID componentUuid = branchData.get().getComponent();
		
		List<VulnAnalysis> analyses = vulnAnalysisRepository.findAffectingRelease(
				org.toString(), releaseUuid.toString(), branchUuid.toString(), componentUuid.toString());
		return analyses.stream()
				.map(VulnAnalysisData::dataFromRecord)
				.collect(Collectors.toList());
	}

		/**
	 * Find all vulnerability analyses affecting a release and its dependencies
	 * Includes: release-scoped, branch-scoped (parent), component-scoped (parent), and org-wide analyses
	 * for the release itself and all its unwound dependencies
	 */
	public List<VulnAnalysisData> findAllVulnAnalysisAffectingReleaseIncludingDependencies(UUID releaseUuid) throws RelizaException {
		Optional<ReleaseData> releaseDataOpt = sharedReleaseService.getReleaseData(releaseUuid);
		if (releaseDataOpt.isEmpty()) {
			throw new RelizaException("Release not found: " + releaseUuid);
		}
		ReleaseData releaseData = releaseDataOpt.get();
		
		// Collect all releases: the main release + all its dependencies
		Set<ReleaseData> allReleases = new LinkedHashSet<>();
		allReleases.add(releaseData);
		allReleases.addAll(sharedReleaseService.unwindReleaseDependencies(releaseData));
		
		// Collect analyses from all releases
		Set<VulnAnalysisData> allAnalyses = new LinkedHashSet<>();
		for (ReleaseData rd : allReleases) {
			UUID org = rd.getOrg();
			UUID branchUuid = rd.getBranch();
			
			// Get component from branch
			Optional<BranchData> branchData = branchService.getBranchData(branchUuid);
			if (branchData.isEmpty()) {
				continue; // Skip if branch not found
			}
			UUID componentUuid = branchData.get().getComponent();
			
			List<VulnAnalysis> analyses = vulnAnalysisRepository.findAffectingRelease(
					org.toString(), rd.getUuid().toString(), branchUuid.toString(), componentUuid.toString());
			analyses.stream()
					.map(VulnAnalysisData::dataFromRecord)
					.forEach(allAnalyses::add);
		}
		
		return allAnalyses.stream().collect(Collectors.toList());
	}
	
	/**
	 * Internal save method with audit logging and revision increment.
	 *
	 * <p>Not transactional of its own (an annotation on a private method reached by a self-call does
	 * nothing): the write belongs to the caller's transaction when there is one, otherwise the
	 * repository's own save commits it. The recompute that follows is handed to the dispatcher, which
	 * hands it off after that commit (TPF-217).
	 */
	private VulnAnalysis saveVulnAnalysis(VulnAnalysis va, Map<String, Object> recordData, WhoUpdated wu) {
		if (null == recordData || recordData.isEmpty()) {
			throw new IllegalStateException("VulnAnalysis must have record data");
		}
		
		Optional<VulnAnalysis> existingAnalysis = vulnAnalysisRepository.findById(va.getUuid());
		if (existingAnalysis.isPresent()) {
			auditService.createAndSaveAuditRecord(TableName.VULN_ANALYSIS, va);
			va.setRevision(va.getRevision() + 1);
			va.setLastUpdatedDate(ZonedDateTime.now());
		}
		
		va.setRecordData(recordData);
		va = (VulnAnalysis) WhoUpdated.injectWhoUpdatedData(va, wu);
		VulnAnalysis savedVa = vulnAnalysisRepository.save(va);
		
		// Recompute the affected artifacts and releases once the write is committed
		vulnAnalysisRecomputeDispatcher.analysisWritten(VulnAnalysisData.dataFromRecord(savedVa));
		
		return savedVa;
	}
	
	/**
	 * Record to hold the scope hierarchy (release, branch, component)
	 */
	private record ScopeHierarchy(UUID release, UUID branch, UUID component) {}
	
	/**
	 * Helper method to populate release, branch, and component UUIDs based on scope
	 */
	private ScopeHierarchy populateScopeHierarchy(UUID scopeUuid, AnalysisScope scope) throws RelizaException {
		UUID release = null;
		UUID branch = null;
		UUID component = null;
		
		switch (scope) {
			case RELEASE:
				// For RELEASE scope: populate all three fields
				Optional<ReleaseData> releaseData = sharedReleaseService.getReleaseData(scopeUuid);
				if (releaseData.isPresent()) {
					release = releaseData.get().getUuid();
					branch = releaseData.get().getBranch();
					// Get component from branch
					Optional<BranchData> branchData = branchService.getBranchData(branch);
					if (branchData.isPresent()) {
						component = branchData.get().getComponent();
					}
				}
				break;
				
			case BRANCH:
				// For BRANCH scope: populate branch and component
				Optional<BranchData> branchData = branchService.getBranchData(scopeUuid);
				if (branchData.isPresent()) {
					branch = branchData.get().getUuid();
					component = branchData.get().getComponent();
				}
				break;
				
			case COMPONENT:
				// For COMPONENT scope: populate only component
				component = scopeUuid;
				break;
				
			default:
				// For other scopes, leave all null
				break;
		}
		
		return new ScopeHierarchy(release, branch, component);
	}
	
	/**
	 * Returns the details text from the most recent analysis history entry, or null if none.
	 * Used during partial updates so CISA validation can see the persisted impact statement
	 * when the caller didn't supply a new one.
	 */
	private static String latestDetails(VulnAnalysisData vad) {
		List<VulnAnalysisData.AnalysisHistory> history = vad.getAnalysisHistory();
		if (history == null || history.isEmpty()) return null;
		return history.get(history.size() - 1).getDetails();
	}
	
	/**
	 * Validates VEX constraints on a state transition, dispatching on the organization's
	 * configured {@link VexComplianceFramework}. CycloneDX is the baseline data model
	 * and mandates no field-level requirements; frameworks layer rules on top.
	 *
	 * <ul>
	 *   <li>{@link VexComplianceFramework#NONE} — no-op (pure CycloneDX baseline).</li>
	 *   <li>{@link VexComplianceFramework#CISA} — CISA VEX minimum requirements
	 *       (https://www.cisa.gov/sites/default/files/2023-04/minimum-requirements-for-vex-508c.pdf):
	 *       NOT_AFFECTED and FALSE_POSITIVE each require a justification OR an impact statement (details);
	 *       EXPLOITABLE requires an action statement (a response, a non-blank recommendation, OR a
	 *       non-blank workaround — mirroring the derivation inputs of
	 *       {@code OpenVexService.deriveActionStatement}). Other states have no additional requirement.</li>
	 * </ul>
	 *
	 * <p>Authoring-time validation is intentionally a proper subset of what the Strict OpenVEX
	 * exporter can emit: the exporter falls back to {@code analysis.detail} and finally to a
	 * neutral literal, but we do not accept those as satisfying the authoring-time rule — a
	 * detail-only EXPLOITABLE record should be flagged to the user rather than silently exported
	 * as "Contact vendor for remediation guidance."
	 *
	 * @param framework     active framework for the organization (never null; resolve with {@link #resolveVexFramework(UUID)})
	 * @param state         post-merge analysis state being validated; null means "no state change" and is a no-op
	 */
	private void validateVexConstraints(VexComplianceFramework framework, VexValidationInput input) throws RelizaException {
		// Null state means "no state change" on an update — nothing to validate here.
		// Create path guarantees non-null state via required GraphQL input + explicit check in createVulnAnalysis.
		if (input.state() == null || framework == null || framework == VexComplianceFramework.NONE) {
			return;
		}
		switch (framework) {
			case CISA -> validateCisaConstraints(input);
			default -> { /* no rules */ }
		}
	}

	/**
	 * CISA VEX minimum-requirements rules, applied only when the org selects
	 * {@link VexComplianceFramework#CISA}.
	 */
	private void validateCisaConstraints(VexValidationInput input) throws RelizaException {
		switch (input.state()) {
			case NOT_AFFECTED, FALSE_POSITIVE -> {
				if (input.justification() == null && StringUtils.isBlank(input.details())) {
					throw new RelizaException(input.state() + " analysis requires either a justification " +
							"or an impact statement in details (CISA VEX requirement)");
				}
			}
			case EXPLOITABLE -> {
				boolean hasResponse = input.responses() != null && !input.responses().isEmpty();
				if (!hasResponse && StringUtils.isBlank(input.recommendation()) && StringUtils.isBlank(input.workaround())) {
					throw new RelizaException("EXPLOITABLE analysis requires an action statement: " +
							"at least one response, a non-blank recommendation, or a non-blank workaround " +
							"(CISA VEX requirement)");
				}
			}
			default -> { /* no CISA requirement */ }
		}
	}

	/** The refusal of {@link #justificationRequiredProblem}, word for word what the finding dialog's save answers. */
	public static final String JUSTIFICATION_REQUIRED_MESSAGE =
			"Justification is required by organization settings for NOT_AFFECTED findings";
	
	/**
	 * The org setting {@code justificationMandatory} (FDAW-211 / FDAW-175 3.2 step 7 (b)), in one place for the finding
	 * dialog's create and update and for the release VEX import: only meaningful when the effective state is
	 * NOT_AFFECTED (CISA expects a justification there and nowhere else). Refused when the setting is on and neither the
	 * justification sent nor the one stored ({@code null} on a create) is present.
	 *
	 * @return {@link #JUSTIFICATION_REQUIRED_MESSAGE}, or null when the write is allowed
	 */
	public static String justificationRequiredProblem(OrganizationData org, AnalysisState state,
			AnalysisJustification sent, AnalysisJustification stored) {
		if (AnalysisState.NOT_AFFECTED != state || null == org
				|| !Boolean.TRUE.equals(org.getSettingsWithDefaults().getJustificationMandatory())) {
			return null;
		}
		return null == sent && null == stored ? JUSTIFICATION_REQUIRED_MESSAGE : null;
	}
	
	/**
	 * The org's VEX framework check ({@link #validateVexConstraints}) without throwing (FDAW-211 / FDAW-175 3.2 step 7
	 * (a)): the message the write would be refused with, or null. The values are the post-merge ones the write would
	 * validate.
	 */
	public String vexConstraintProblem(UUID org, AnalysisState state, AnalysisJustification justification,
			String details, List<AnalysisResponse> responses, String recommendation, String workaround) {
		try {
			validateVexConstraints(resolveVexFramework(org), new VexValidationInput(state, justification, details,
					responses, recommendation, workaround));
			return null;
		} catch (RelizaException e) {
			return e.getMessage();
		}
	}
	
	/**
	 * Resolve the active VEX compliance framework for the given organization, defaulting to
	 * {@link VexComplianceFramework#NONE} when the org or its settings are missing/unset.
	 */
	private VexComplianceFramework resolveVexFramework(UUID orgUuid) {
		if (orgUuid == null) return VexComplianceFramework.NONE;
		return getOrganizationService.getOrganizationData(orgUuid)
				.map(OrganizationData::getSettingsWithDefaults)
				.map(OrganizationData.Settings::getVexComplianceFrameworkOrDefault)
				.orElse(VexComplianceFramework.NONE);
	}
	
	/** The typed assessment fields of a write, validated; a refused form answers with the field's text. */
	private static AssessmentFields validatedAssessment(AssessmentFields assessment) throws RelizaException {
		try {
			return assessment.validated();
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
	}
	
	/**
	 * The update plan's Out-of-cycle rule (FDAW-218 3.3) against the acceptability stored before this write (null
	 * on a create): a refusal answers with {@link AssessmentFields#UPDATE_PLAN_OUT_OF_CYCLE} and nothing is written.
	 */
	private static AssessmentFields withUpdatePlanRule(AssessmentFields assessment,
			ResidualRiskAcceptability stored) throws RelizaException {
		try {
			return assessment.withUpdatePlanRule(stored);
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
	}
	
	/**
	 * The concluder of a write that sends a conclusion (FDAW-220 3.4): {@link ConclusionStamps#personOf} of
	 * {@code wu}, with a snapshot of the user's name (null when blank or not found); null for a write without a person
	 * (an API key or automation without an actor).
	 */
	private ConcludedBy concluderOf(WhoUpdated wu) {
		ConcludedBy p = ConclusionStamps.personOf(wu);
		if (null == p) return null;
		String name = userService.getUserData(p.user()).map(UserData::getName).filter(StringUtils::isNotBlank)
				.orElse(null);
		return new ConcludedBy(p.user(), name);
	}
	
	/**
	 * FDAW-222 (S0-4): refuses a write that sends any residual risk conclusion field (acceptability, rationale, risk
	 * file reference, update plan: any non-null component of {@code sent}, a blank text included) when the record's
	 * scope is ORG or RESOURCE_GROUP. Reads only what the write sends, never what is stored, so a write that sends
	 * none of them (a state change, the VEX import's three-argument AssessmentFields) is allowed over a stored
	 * organization-wide conclusion and keeps it (FDAW-216 2d).
	 *
	 * @throws RelizaException with {@link AssessmentFields#CONCLUSION_SCOPE_REFUSAL}
	 */
	static void refuseConclusionAtBroadScope(AnalysisScope scope, AssessmentFields sent) throws RelizaException {
		if (AnalysisScope.ORG != scope && AnalysisScope.RESOURCE_GROUP != scope) return;
		AssessmentFields fields = null == sent ? AssessmentFields.NONE : sent;
		if (null != fields.residualRiskAcceptability() || null != fields.residualRiskRationale()
				|| null != fields.riskFileReference() || null != fields.patchDisposition()) {
			throw new RelizaException(AssessmentFields.CONCLUSION_SCOPE_REFUSAL);
		}
	}
	
	/**
	 * Create a new vulnerability analysis
	 */
	@Transactional
	public VulnAnalysisData createVulnAnalysis(CreateVulnAnalysisDto createDto, WhoUpdated wu) throws RelizaException {
		return createVulnAnalysis(createDto, wu, null, null);
	}
	
	/**
	 * Create a new vulnerability analysis whose first (only) history entry records the organization-wide entry it was
	 * confirmed from (FDAW-165 3.1); {@code confirmedFrom} null is the ordinary create. Only the confirm act passes a
	 * provenance; no GraphQL input carries one. A confirmed entry also keeps the copied severity, so it states word
	 * for word what the organization-wide entry stated.
	 */
	@Transactional
	public VulnAnalysisData createVulnAnalysis(CreateVulnAnalysisDto createDto, WhoUpdated wu,
			ConfirmedFrom confirmedFrom) throws RelizaException {
		return createVulnAnalysis(createDto, wu, confirmedFrom, null);
	}
	
	/**
	 * Create a new vulnerability analysis whose first (only) history entry records the VEX statement proposal and
	 * artifact it was imported from (FDAW-211 / FDAW-175 3.4); {@code importedFrom} null is the ordinary create. Only
	 * {@code VexStatementProposalService.applyToVulnAnalysis} passes a provenance; no GraphQL input carries one.
	 */
	@Transactional
	public VulnAnalysisData createVulnAnalysis(CreateVulnAnalysisDto createDto, WhoUpdated wu,
			ImportedFrom importedFrom) throws RelizaException {
		return createVulnAnalysis(createDto, wu, null, importedFrom);
	}
	
	/**
	 * The one create (FDAW-211 change 3: FDAW-165's {@link ConfirmedFrom} and the import's {@link ImportedFrom} folded
	 * here), so a check of what a create sends lives in one place. Each provenance is set on the first history entry
	 * when non-null; the callers pass at most one.
	 */
	private VulnAnalysisData createVulnAnalysis(CreateVulnAnalysisDto createDto, WhoUpdated wu,
			ConfirmedFrom confirmedFrom, ImportedFrom importedFrom) throws RelizaException {
		
		// State is required on create (GraphQL schema marks it non-null; enforce defensively).
		if (createDto.getState() == null) {
			throw new RelizaException("Analysis state is required when creating a vulnerability analysis");
		}
		AssessmentFields sent = new AssessmentFields(
				createDto.getDiscoveryMethod(), createDto.getRiskLevel(), createDto.getControls(),
				createDto.getResidualRiskAcceptability(), createDto.getResidualRiskRationale(),
				createDto.getRiskFileReference(), createDto.getPatchDisposition());
		// FDAW-222: the scope refusal answers first, whatever else is wrong with the write.
		refuseConclusionAtBroadScope(createDto.getScope(), sent);
		AssessmentFields assessment = withUpdatePlanRule(validatedAssessment(sent), null);
		ConcludedBy concluder = assessment.sendsConclusion() ? concluderOf(wu) : null;
		// VEX constraint validation dispatched by org-configured framework (see resolveVexFramework).
		VexComplianceFramework framework = resolveVexFramework(createDto.getOrg());
		validateVexConstraints(framework, new VexValidationInput(createDto.getState(),
				createDto.getJustification(), createDto.getDetails(), createDto.getResponses(),
				createDto.getRecommendation(), createDto.getWorkaround()));
		
		// Minimize PURL if location type is PURL
		String normalizedLocation = createDto.getLocation();
		String rawLocation = null;
		if (createDto.getLocationType() == LocationType.PURL && createDto.getLocation() != null) {
			normalizedLocation = Utils.minimizePurl(createDto.getLocation());
			rawLocation = createDto.getLocation(); // Always store raw location for PURLs
		}
		
		// Check for existing analysis with same scope, location, finding ID, and type
		Optional<VulnAnalysisData> existingAnalysis = findByOrgAndLocationAndFindingIdAndScopeAndType(
				createDto.getOrg(), normalizedLocation, createDto.getFindingId(),
				createDto.getScope(), createDto.getScopeUuid(), createDto.getFindingType());
		
		if (existingAnalysis.isPresent()) {
			throw new RelizaException("Analysis record with the same scope already exists!");
		}
		
		// Populate release, branch, and component based on scope
		ScopeHierarchy hierarchy = populateScopeHierarchy(createDto.getScopeUuid(), createDto.getScope());
		
		VulnAnalysisData vad = VulnAnalysisData.createVulnAnalysisData(
				createDto.getOrg(), normalizedLocation, rawLocation, createDto.getLocationType(), 
				createDto.getFindingId(), createDto.getFindingAliases(), createDto.getFindingType(), 
				createDto.getScope(), createDto.getScopeUuid(),
				hierarchy.release(), hierarchy.branch(), hierarchy.component(),
				createDto.getState(), createDto.getJustification(), createDto.getDetails(),
				createDto.getResponses(), createDto.getRecommendation(), createDto.getWorkaround(), assessment,
				concluder, wu);
		
		// Set severity if provided
		if (createDto.getSeverity() != null) {
			vad.setSeverity(createDto.getSeverity());
		}
		if (null != confirmedFrom) {
			VulnAnalysisData.AnalysisHistory first = vad.getAnalysisHistory().get(0);
			first.setConfirmedFrom(confirmedFrom);
			first.setSeverity(createDto.getSeverity());
		}
		if (null != importedFrom) {
			vad.getAnalysisHistory().get(0).setImportedFrom(importedFrom);
		}
		// FDAW-226 3.6: a create that is EXPLOITABLE computes the awareness date; a confirm adds the org record's
		if (Awareness.computesDefault(vad)) {
			Optional<Awareness.View> orgAwareness = null == confirmedFrom || null == confirmedFrom.analysis()
					? Optional.empty()
					: getVulnAnalysisData(confirmedFrom.analysis())
							.flatMap(o -> Awareness.of(o.getAnalysisHistory()));
			vad.recordAwareness(awarenessDefaultService.defaultFor(vad, orgAwareness), null);
		}
		
		VulnAnalysis va = new VulnAnalysis();
		va.setUuid(vad.getUuid());
		Map<String, Object> recordData = Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
		var savedVA = saveVulnAnalysis(va, recordData, wu);
		return VulnAnalysisData.dataFromRecord(savedVA);
	}
	
	/**
	 * Update an existing vulnerability analysis with a new state (backwards-compatible overload).
	 */
	@Transactional
	public VulnAnalysisData updateAnalysisState(
			UUID analysisUuid,
			AnalysisState newState,
			AnalysisJustification newJustification,
			String details,
			List<String> findingAliases,
			VulnerabilitySeverity severity,
			WhoUpdated wu) throws RelizaException {
		return updateAnalysisState(analysisUuid, newState, newJustification, details, findingAliases, severity,
				null, null, null, wu);
	}
	
	/**
	 * Update an existing vulnerability analysis with a new state and CISA-VEX fields.
	 */
	@Transactional
	public VulnAnalysisData updateAnalysisState(
			UUID analysisUuid,
			AnalysisState newState,
			AnalysisJustification newJustification,
			String details,
			List<String> findingAliases,
			VulnerabilitySeverity severity,
			List<AnalysisResponse> responses,
			String recommendation,
			String workaround,
			WhoUpdated wu) throws RelizaException {
		return updateAnalysisState(analysisUuid, newState, newJustification, details, findingAliases, severity,
				responses, recommendation, workaround, AssessmentFields.NONE, wu);
	}
	
	/**
	 * Update an existing vulnerability analysis with a new state, CISA-VEX fields and the typed assessment
	 * fields (FDAW-17 / FDAW-73 3.2): a null component keeps what is stored, an empty controls list clears
	 * them. The typed fields are validated before anything is written.
	 *
	 * <p>FDAW-219 3.3 (F-3): the record is read under the row lock ({@code findByIdWriteLocked}) inside this
	 * transaction, so an update that waited for a withdrawal ({@link #clearConclusion}) reads it and appends after it
	 * instead of saving a stale history over it. Every public overload is {@code @Transactional}, because a shorter
	 * one reaches this one by a self-call, which does not pass the proxy.
	 */
	@Transactional
	public VulnAnalysisData updateAnalysisState(
			UUID analysisUuid,
			AnalysisState newState,
			AnalysisJustification newJustification,
			String details,
			List<String> findingAliases,
			VulnerabilitySeverity severity,
			List<AnalysisResponse> responses,
			String recommendation,
			String workaround,
			AssessmentFields assessment,
			WhoUpdated wu) throws RelizaException {
		return updateAnalysisState(analysisUuid, newState, newJustification, details, findingAliases, severity,
				responses, recommendation, workaround, assessment, (ImportedFrom) null, wu);
	}
	
	/**
	 * The innermost update (FDAW-211 change 3): {@link #updateAnalysisState(UUID, AnalysisState, AnalysisJustification,
	 * String, List, VulnerabilitySeverity, List, String, String, AssessmentFields, WhoUpdated)} with the VEX statement
	 * proposal and artifact the new history entry was imported from ({@code importedFrom} null: an ordinary update).
	 * Only {@code VexStatementProposalService.applyToVulnAnalysis} passes a provenance, with the three-argument
	 * {@link AssessmentFields} (the residual risk conclusion and the update plan are never sent, so what is stored is
	 * kept).
	 */
	@Transactional
	public VulnAnalysisData updateAnalysisState(
			UUID analysisUuid,
			AnalysisState newState,
			AnalysisJustification newJustification,
			String details,
			List<String> findingAliases,
			VulnerabilitySeverity severity,
			List<AnalysisResponse> responses,
			String recommendation,
			String workaround,
			AssessmentFields assessment,
			ImportedFrom importedFrom,
			WhoUpdated wu) throws RelizaException {
		AssessmentFields validatedAssessment = validatedAssessment(assessment);
		
		Optional<VulnAnalysis> existingAnalysis = lockedForWrite(analysisUuid);
		if (existingAnalysis.isEmpty()) {
			throw new IllegalArgumentException("VulnAnalysis not found: " + analysisUuid);
		}
		
		VulnAnalysis va = existingAnalysis.get();
		VulnAnalysisData vad = VulnAnalysisData.dataFromRecord(va);
		// FDAW-222: the stored scope (the update input carries none) against the fields as sent, before blanks are
		// stripped; a stored organization-wide conclusion is carried forward and never read here.
		refuseConclusionAtBroadScope(vad.getScope(), assessment);
		validatedAssessment = withUpdatePlanRule(validatedAssessment, vad.getResidualRiskAcceptability());
		ConcludedBy concluder = validatedAssessment.sendsConclusion() ? concluderOf(wu) : null;
		
		// Partial-update semantics: if caller did not supply a new state, retain the existing one
		// so the new history entry remains semantically meaningful and top-level state stays stable.
		AnalysisState effectiveState = newState != null ? newState : vad.getAnalysisState();
		
		// CISA VEX validation must consider the post-merge record: if the caller didn't supply a
		// given field, the persisted value remains in effect after the update. Validating only the
		// incoming fields would reject legitimate partial updates (e.g. severity-only) against
		// records that already satisfy the CISA constraints.
		// Mirror addAnalysisHistoryEntry's preserve-on-null contract: null means "don't touch",
		// any non-null value (including "" or empty list) means "replace". This lets callers
		// explicitly clear a field through the UI without the validator silently papering over it.
		AnalysisJustification effJustification = newJustification != null
				? newJustification : vad.getAnalysisJustification();
		String effDetails = details != null ? details : latestDetails(vad);
		List<AnalysisResponse> effResponses = responses != null ? responses : vad.getResponses();
		String effRecommendation = recommendation != null ? recommendation : vad.getRecommendation();
		String effWorkaround = workaround != null ? workaround : vad.getWorkaround();
		VexComplianceFramework framework = resolveVexFramework(vad.getOrg());
		validateVexConstraints(framework, new VexValidationInput(effectiveState, effJustification,
				effDetails, effResponses, effRecommendation, effWorkaround));
		
		// Update finding aliases if provided
		if (findingAliases != null) {
			vad.setFindingAliases(findingAliases);
		}
		
		// Add new history entry and update current state.
		// addAnalysisHistoryEntry preserves top-level fields (severity, responses, recommendation,
		// workaround) when the corresponding argument is null and mirrors them when non-null —
		// this covers partial updates uniformly, so no separate setSeverity() call is needed here.
		vad.addAnalysisHistoryEntry(effectiveState, newJustification, details, severity,
				responses, recommendation, workaround, validatedAssessment, concluder, wu);
		if (null != importedFrom) {
			vad.getAnalysisHistory().get(vad.getAnalysisHistory().size() - 1).setImportedFrom(importedFrom);
		}
		// FDAW-226 3.6: the write that first makes the record EXPLOITABLE computes the awareness date, once (row lock)
		if (Awareness.computesDefault(vad)) {
			vad.recordAwareness(awarenessDefaultService.defaultFor(vad, Optional.empty()), null);
		}
		
		Map<String, Object> recordData = Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
		VulnAnalysis savedVA = saveVulnAnalysis(va, recordData, wu);
		return VulnAnalysisData.dataFromRecord(savedVA);
	}
	
	/**
	 * The record under the row lock, as committed (FDAW-211 round 2, T-1). The locking query waits for the lock, but
	 * when this persistence context already holds the record (the import's match, a proposal accept's read, or a
	 * data fetcher's read under open-in-view) Hibernate hands back that pre-lock instance and ignores the row it
	 * selected; an update or withdrawal built on it would save a stale history over a concurrent one. The refresh
	 * re-reads the row, which this transaction now holds. The VulnerabilityRecordService precedent.
	 */
	private Optional<VulnAnalysis> lockedForWrite(UUID analysisUuid) {
		Optional<VulnAnalysis> locked = vulnAnalysisRepository.findByIdWriteLocked(analysisUuid);
		locked.ifPresent(entityManager::refresh);
		return locked;
	}
	
	/**
	 * Withdraws the residual risk conclusion of one analysis record (FDAW-219 3.3): clears its acceptability,
	 * rationale, risk file reference and update plan, keeps everything else, and appends one history entry that
	 * records the reason, the actor's uuid and a snapshot of the actor's name
	 * ({@link VulnAnalysisData#addConclusionWithdrawalEntry}). The reason is validated before anything is read; the
	 * record is read under the row lock, so a concurrent update waits and then appends after the withdrawal. Allowed
	 * in every state and at every scope; the VEX framework, the org's justificationMandatory setting and the update
	 * plan rule are not consulted, because nothing of the VEX statement changes and nothing is sent.
	 *
	 * @throws RelizaException when the reason is refused ({@link ConclusionWithdrawal#validatedReason}) or the record
	 *         holds no conclusion ({@link ConclusionWithdrawal#NOTHING_TO_WITHDRAW}); nothing is written
	 * @throws IllegalArgumentException when the record does not exist
	 */
	@Transactional
	public VulnAnalysisData clearConclusion(UUID analysisUuid, String reason, UserData actor, WhoUpdated wu)
			throws RelizaException {
		String validReason;
		try {
			validReason = ConclusionWithdrawal.validatedReason(reason);
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
		Optional<VulnAnalysis> existingAnalysis = lockedForWrite(analysisUuid);
		if (existingAnalysis.isEmpty()) {
			throw new IllegalArgumentException("VulnAnalysis not found: " + analysisUuid);
		}
		VulnAnalysis va = existingAnalysis.get();
		VulnAnalysisData vad = VulnAnalysisData.dataFromRecord(va);
		if (!vad.holdsResidualRiskConclusion()) {
			throw new RelizaException(ConclusionWithdrawal.NOTHING_TO_WITHDRAW);
		}
		String name = actor.getName();
		vad.addConclusionWithdrawalEntry(new ConclusionWithdrawal(validReason, actor.getUuid(),
				StringUtils.isBlank(name) ? null : name), wu);
		Map<String, Object> recordData = Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
		VulnAnalysis savedVA = saveVulnAnalysis(va, recordData, wu);
		return VulnAnalysisData.dataFromRecord(savedVA);
	}
	
	/**
	 * Changes the awareness date of one analysis record (FDAW-226 3.4): appends one history entry that restates the
	 * newest assessment with the new date (the start of that UTC day), its source (ADVISORY_PUBLISHED when it equals
	 * the advisory's published UTC date, else MANUAL), the reason and the actor ({@link AwarenessEdit}); the residual
	 * risk conclusion and its FDAW-220 stamp are kept. The reason and the date are validated before anything is read;
	 * the record is read under the row lock. Allowed in every state and at every scope.
	 *
	 * @throws RelizaException when the reason or date is refused ({@link Awareness#validatedReason},
	 *         {@link Awareness#validatedDate}) or the record has no awareness date
	 *         ({@link Awareness#NOTHING_TO_EDIT}); nothing is written
	 * @throws IllegalArgumentException when the record does not exist
	 */
	@Transactional
	public VulnAnalysisData editAwareness(UUID analysisUuid, String date, String reason, UserData actor, WhoUpdated wu)
			throws RelizaException {
		String validReason;
		LocalDate validDate;
		try {
			validReason = Awareness.validatedReason(reason);
			validDate = Awareness.validatedDate(date, LocalDate.now(clock.withZone(ZoneOffset.UTC)));
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
		Optional<VulnAnalysis> existingAnalysis = lockedForWrite(analysisUuid);
		if (existingAnalysis.isEmpty()) {
			throw new IllegalArgumentException("VulnAnalysis not found: " + analysisUuid);
		}
		VulnAnalysis va = existingAnalysis.get();
		VulnAnalysisData vad = VulnAnalysisData.dataFromRecord(va);
		if (Awareness.of(vad.getAnalysisHistory()).isEmpty()) {
			throw new RelizaException(Awareness.NOTHING_TO_EDIT);
		}
		AwarenessSource source = AwarenessSource.MANUAL;
		if (FindingType.VULNERABILITY == vad.getFindingType() && StringUtils.isNotBlank(vad.getFindingId())) {
			boolean advisory = vulnerabilityRecordService.getByAlias(vad.getOrg(), vad.getFindingId())
					.map(r -> r.getPublished())
					.map(p -> p.withZoneSameInstant(ZoneOffset.UTC).toLocalDate().equals(validDate))
					.orElse(false);
			if (advisory) source = AwarenessSource.ADVISORY_PUBLISHED;
		}
		String name = actor.getName();
		vad.addAwarenessEntry(new Awareness.Value(Awareness.startOfDay(validDate), source, validReason),
				new AwarenessEdit(actor.getUuid(), StringUtils.isBlank(name) ? null : name), wu);
		Map<String, Object> recordData = Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
		VulnAnalysis savedVA = saveVulnAnalysis(va, recordData, wu);
		return VulnAnalysisData.dataFromRecord(savedVA);
	}
	
	/**
	 * Sets or clears the correction/CAPA reference of one analysis record (FDAW-227 3.6): appends one history entry
	 * that restates the newest assessment with the new reference and the actor ({@link CorrectionReferenceEdit}); the
	 * residual risk conclusion, its FDAW-220 stamp and the awareness value are kept. The value is validated before
	 * anything is read ({@link CorrectionReference#validated}: null or blank clears); the record is read under the row
	 * lock. A value is set only on a record whose mirror is EXPLOITABLE with the conclusion NOT_ACCEPTABLE; a stored
	 * value can be cleared in any state.
	 *
	 * @throws RelizaException when the value is refused, when a value is sent for a record that is not an uncontrolled
	 *         risk ({@link CorrectionReference#ONLY_UNCONTROLLED}) or when it equals the stored one, null included
	 *         ({@link CorrectionReference#UNCHANGED}); nothing is written
	 * @throws IllegalArgumentException when the record does not exist
	 */
	@Transactional
	public VulnAnalysisData editCorrectionReference(UUID analysisUuid, String reference, UserData actor,
			WhoUpdated wu) throws RelizaException {
		String value;
		try {
			value = CorrectionReference.validated(reference);
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
		Optional<VulnAnalysis> existingAnalysis = lockedForWrite(analysisUuid);
		if (existingAnalysis.isEmpty()) {
			throw new IllegalArgumentException("VulnAnalysis not found: " + analysisUuid);
		}
		VulnAnalysis va = existingAnalysis.get();
		VulnAnalysisData vad = VulnAnalysisData.dataFromRecord(va);
		if (null != value && !(AnalysisState.EXPLOITABLE == vad.getAnalysisState()
				&& ResidualRiskAcceptability.NOT_ACCEPTABLE == vad.getResidualRiskAcceptability())) {
			throw new RelizaException(CorrectionReference.ONLY_UNCONTROLLED);
		}
		if (Objects.equals(value, vad.getCorrectionReference())) {
			throw new RelizaException(CorrectionReference.UNCHANGED);
		}
		String name = actor.getName();
		vad.addCorrectionReferenceEntry(value,
				new CorrectionReferenceEdit(actor.getUuid(), StringUtils.isBlank(name) ? null : name), wu);
		Map<String, Object> recordData = Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
		VulnAnalysis savedVA = saveVulnAnalysis(va, recordData, wu);
		return VulnAnalysisData.dataFromRecord(savedVA);
	}
	
	/**
	 * Process ReleaseMetricsDto and enrich findings with their vulnerability analysis data
	 * Search priority: Release -> Branch -> Component -> Org (stops at first match)
	 */
	public void processReleaseMetricsDto(UUID orgId, UUID scopeId, AnalysisScope scopeType, ReleaseMetricsDto metricsDto) {
		processReleaseMetricsDto(orgId, scopeId, scopeType, metricsDto, Set.of());
	}

	/**
	 * As {@link #processReleaseMetricsDto(UUID, UUID, AnalysisScope, ReleaseMetricsDto)}, with the
	 * releases whose stamped sources vote on a row's state when no analysis applies to the scope
	 * (TPF-209, {@link RollupAnalysisState}): the direct children of a product release, or the releases a
	 * day list stamped and merged. A row none of whose sources names one of them takes the path of the
	 * four-argument form, unchanged. Applied to vulnerability, violation and weakness rows.
	 */
	public void processReleaseMetricsDto(UUID orgId, UUID scopeId, AnalysisScope scopeType, ReleaseMetricsDto metricsDto,
			Set<UUID> voterReleases) {
		if (metricsDto == null) {
			return;
		}
		metricsDto.organizeVulnerabilitiesWithAliases();
		metricsDto.deduplicateViolations();
		metricsDto.deduplicateWeaknesses();
		EnrichmentPass pass = new EnrichmentPass(orgId, scopeId, scopeType, metricsDto, voterReleases);
		// Process violations
		if (metricsDto.getViolationDetails() != null && !metricsDto.getViolationDetails().isEmpty()) {
			List<ReleaseMetricsDto.ViolationDto> enrichedViolations = metricsDto.getViolationDetails().stream()
					.map(violation -> enrichViolation(pass, violation, voterReleases))
					.collect(Collectors.toList());
			metricsDto.setViolationDetails(enrichedViolations);
		}
		
		// Process vulnerabilities
		if (metricsDto.getVulnerabilityDetails() != null && !metricsDto.getVulnerabilityDetails().isEmpty()) {
			List<ReleaseMetricsDto.VulnerabilityDto> enrichedVulnerabilities = metricsDto.getVulnerabilityDetails().stream()
					.map(vulnerability -> enrichVulnerability(pass, vulnerability, voterReleases))
					.collect(Collectors.toList());
			metricsDto.setVulnerabilityDetails(enrichedVulnerabilities);
		}
		
		// Process weaknesses
		if (metricsDto.getWeaknessDetails() != null && !metricsDto.getWeaknessDetails().isEmpty()) {
			List<ReleaseMetricsDto.WeaknessDto> enrichedWeaknesses = metricsDto.getWeaknessDetails().stream()
					.map(weakness -> enrichWeakness(pass, weakness, voterReleases))
					.collect(Collectors.toList());
			metricsDto.setWeaknessDetails(enrichedWeaknesses);
		}
		metricsDto.computeMetricsFromFacts();
	}
	
	/**
	 * Gets the most recent analysis date from the analysis history
	 */
	private ZonedDateTime getLatestAnalysisDate(VulnAnalysisData analysis) {
		if (analysis.getAnalysisHistory() != null && !analysis.getAnalysisHistory().isEmpty()) {
			// Get the most recent entry (last in the list)
			return analysis.getAnalysisHistory().get(analysis.getAnalysisHistory().size() - 1).getCreatedDate();
		}
		// Fallback to createdDate if history is empty
		return analysis.getCreatedDate();
	}
	
	private ReleaseMetricsDto.ViolationDto enrichViolation(EnrichmentPass pass,
			ReleaseMetricsDto.ViolationDto violation, Set<UUID> voterReleases) {
		// TPF-209: the rollup rule over the voters, when at least one source names a voter release.
		Optional<RollupAnalysisState.Outcome> rolled = RollupAnalysisState.ofVoters(violation.sources(), voterReleases);
		// A row without voters keeps today's short-circuit; a row with voters always runs the lookup,
		// whatever state the merge left on it (the state of the first-merged child).
		if (rolled.isEmpty() && violation.analysisState() != null) {
			return violation; // Already enriched
		}
		
		// Minimize PURL before lookup
		String normalizedPurl = pass.minimize(violation.purl());
		
		// Search with priority: Release -> Branch -> Component -> Org
		Optional<VulnAnalysisData> analysisOpt = pass.lookup().find(normalizedPurl, violation.type().name(), FindingType.VIOLATION);
		
		if (analysisOpt.isPresent()) {
			VulnAnalysisData analysis = analysisOpt.get();
			return new ReleaseMetricsDto.ViolationDto(
					violation.purl(),
					violation.type(),
					violation.license(),
					violation.violationDetails(),
					violation.sources(),
					analysis.getAnalysisState(),
					getLatestAnalysisDate(analysis),
					violation.attributedAt());
		}

		// No analysis applies to the scope and the row has voters: the rule decides, written explicitly
		// also when it is untriaged.
		if (rolled.isPresent()) {
			return withAnalysis(violation, rolled.get().state(), rolled.get().date());
		}
		
		// No DB analysis found - compute primary state from sources if available
		AnalysisState primaryState = computePrimaryAnalysisStateFromSources(violation.sources());
		ZonedDateTime primaryDate = computePrimaryAnalysisDateFromSources(violation.sources(), primaryState);
		
		if (primaryState != null) {
			return new ReleaseMetricsDto.ViolationDto(
					violation.purl(),
					violation.type(),
					violation.license(),
					violation.violationDetails(),
					violation.sources(),
					primaryState,
					primaryDate,
					violation.attributedAt());
		}
		
		return violation; // No analysis found anywhere
	}
	
	private ReleaseMetricsDto.VulnerabilityDto enrichVulnerability(EnrichmentPass pass,
			ReleaseMetricsDto.VulnerabilityDto vulnerability, Set<UUID> voterReleases) {
		// TPF-209: the rollup rule over the voters, when at least one source names a voter release.
		Optional<RollupAnalysisState.Outcome> rolled = RollupAnalysisState.ofVoters(vulnerability.sources(), voterReleases);
		// Minimize PURL before lookup
		String normalizedPurl = pass.minimize(vulnerability.purl());
		
		// Search with priority: Release -> Branch -> Component -> Org
		Optional<VulnAnalysisData> analysisOpt = pass.lookup().find(normalizedPurl, vulnerability.vulnId(), FindingType.VULNERABILITY);
		
		if (analysisOpt.isPresent()) {
			VulnAnalysisData analysis = analysisOpt.get();
			
			// Combine aliases from vulnerability and analysis (no duplicates)
			Set<ReleaseMetricsDto.VulnerabilityAliasDto> combinedAliases = new LinkedHashSet<>();
			if (vulnerability.aliases() != null) {
				combinedAliases.addAll(vulnerability.aliases());
			}
			
			// Add aliases from analysis, converting String to VulnerabilityAliasDto
			if (analysis.getFindingAliases() != null && !analysis.getFindingAliases().isEmpty()) {
				for (String aliasId : analysis.getFindingAliases()) {
					ReleaseMetricsDto.VulnerabilityAliasType type = ReleaseMetricsDto.detectAliasType(aliasId);
					combinedAliases.add(new ReleaseMetricsDto.VulnerabilityAliasDto(type, aliasId));
				}
			}
			
			// Handle severity from VulnAnalysis
			VulnerabilitySeverity finalSeverity = vulnerability.severity();
			Set<ReleaseMetricsDto.SeveritySourceDto> combinedSeverities = new LinkedHashSet<>();
			if (vulnerability.severities() != null) {
				combinedSeverities.addAll(vulnerability.severities());
			}
			
			// If VulnAnalysis has a severity, add it as ANALYSIS source and use it as primary severity
			if (analysis.getSeverity() != null) {
				combinedSeverities.add(new ReleaseMetricsDto.SeveritySourceDto(
						ReleaseMetricsDto.SeveritySource.ANALYSIS, analysis.getSeverity()));
				finalSeverity = analysis.getSeverity();
			}
			
			return new ReleaseMetricsDto.VulnerabilityDto(
					vulnerability.purl(),
					vulnerability.vulnId(),
					finalSeverity,
					combinedAliases,
					vulnerability.sources(),
					combinedSeverities,
					analysis.getAnalysisState(),
					getLatestAnalysisDate(analysis),
					vulnerability.attributedAt(),
					// description / cwes / references / published / updated migrated to
				// rearm.vulnerability_records (V33). Drop here so re-enrichment
				// doesn't carry the legacy per-finding bloat forward into newly
				// written metrics blobs.
				null, null, null, null, null,
					vulnerability.knownExploited());
		}

		// No analysis applies to the scope and the row has voters: the rule decides, written explicitly
		// also when it is untriaged (the merge may have left the state of a suppressing child on the row).
		if (rolled.isPresent()) {
			return withAnalysis(vulnerability, rolled.get().state(), rolled.get().date());
		}

		// No DB analysis found - compute primary state from sources if available
		AnalysisState primaryState = computePrimaryAnalysisStateFromSources(vulnerability.sources());
		ZonedDateTime primaryDate = computePrimaryAnalysisDateFromSources(vulnerability.sources(), primaryState);

		if (primaryState != null) {
			return new ReleaseMetricsDto.VulnerabilityDto(
					vulnerability.purl(),
					vulnerability.vulnId(),
					vulnerability.severity(),
					vulnerability.aliases(),
					vulnerability.sources(),
					vulnerability.severities(),
					primaryState,
					primaryDate,
					vulnerability.attributedAt(),
					// description / cwes / references / published / updated migrated to
				// rearm.vulnerability_records (V33). Drop here so re-enrichment
				// doesn't carry the legacy per-finding bloat forward into newly
				// written metrics blobs.
				null, null, null, null, null,
					vulnerability.knownExploited());
		}

		return vulnerability; // No analysis found anywhere
	}

	/** The row with {@code state} and {@code date} written, null included; every other field as it is. */
	private static ReleaseMetricsDto.VulnerabilityDto withAnalysis(ReleaseMetricsDto.VulnerabilityDto v,
			AnalysisState state, ZonedDateTime date) {
		return new ReleaseMetricsDto.VulnerabilityDto(v.purl(), v.vulnId(), v.severity(), v.aliases(), v.sources(),
				v.severities(), state, date, v.attributedAt(), v.description(), v.cwes(), v.references(),
				v.published(), v.updated(), v.knownExploited());
	}

	/** The row with {@code state} and {@code date} written, null included; every other field as it is. */
	private static ReleaseMetricsDto.ViolationDto withAnalysis(ReleaseMetricsDto.ViolationDto v,
			AnalysisState state, ZonedDateTime date) {
		return new ReleaseMetricsDto.ViolationDto(v.purl(), v.type(), v.license(), v.violationDetails(), v.sources(),
				state, date, v.attributedAt());
	}

	/** The row with {@code state} and {@code date} written, null included; every other field as it is. */
	private static ReleaseMetricsDto.WeaknessDto withAnalysis(ReleaseMetricsDto.WeaknessDto w,
			AnalysisState state, ZonedDateTime date) {
		return new ReleaseMetricsDto.WeaknessDto(w.cweId(), w.ruleId(), w.location(), w.fingerprint(), w.severity(),
				w.sources(), state, date, w.attributedAt());
	}
	
	/**
	 * Computes the primary analysis state from the states the sources carry. A source without a state
	 * is skipped (it has no vote here), so among the remaining states the highest by
	 * EXPLOITABLE > IN_TRIAGE > RESOLVED > NOT_AFFECTED > FALSE_POSITIVE wins, and the result is null
	 * only when no source carries a state. Used where no voter set applies (a leaf, an artifact, a caller
	 * of the four-argument processReleaseMetricsDto); a row with voters takes {@link RollupAnalysisState}.
	 */
	private AnalysisState computePrimaryAnalysisStateFromSources(Set<ReleaseMetricsDto.FindingSourceDto> sources) {
		if (sources == null || sources.isEmpty()) {
			return null;
		}
		
		AnalysisState result = null;
		for (ReleaseMetricsDto.FindingSourceDto source : sources) {
			AnalysisState sourceState = source.analysisState();
			result = selectHigherPriorityAnalysisState(result, sourceState);
		}
		return result;
	}
	
	/**
	 * Selects the higher priority analysis state between two states.
	 * Null is handled by short-circuit (null candidate preserves current; null current yields
	 * candidate) so the numeric priority below never applies to null.
	 * Among non-null values: EXPLOITABLE > IN_TRIAGE > RESOLVED > NOT_AFFECTED > FALSE_POSITIVE.
	 */
	private AnalysisState selectHigherPriorityAnalysisState(AnalysisState current, AnalysisState candidate) {
		if (candidate == null) {
			return current;
		}
		if (current == null) {
			return candidate;
		}
		
		int currentPriority = getAnalysisStatePriority(current);
		int candidatePriority = getAnalysisStatePriority(candidate);
		
		return candidatePriority > currentPriority ? candidate : current;
	}
	
	/**
	 * Returns priority value for analysis state, the one ranking of {@link RollupAnalysisState#rank}.
	 * Higher value = higher priority (wins in conflict resolution):
	 *   EXPLOITABLE > IN_TRIAGE > untriaged (null) > RESOLVED > NOT_AFFECTED > FALSE_POSITIVE.
	 * Rationale for RESOLVED > NOT_AFFECTED: both are terminal non-affecting states, but RESOLVED is a
	 * strictly stronger signal (the issue was actually remediated) than NOT_AFFECTED (the component
	 * isn't exercised in a vulnerable way). A deterministic tie-break also avoids flaky display
	 * values when sources arrive from a non-deterministic iteration order (e.g. HashSet).
	 *
	 * The null rank is used by the product rollup rule (TPF-209, {@link RollupAnalysisState}), where an
	 * untriaged child outranks a suppressing one. {@link #selectHigherPriorityAnalysisState} still
	 * short-circuits on null before calling this method, so on that path null keeps its old meaning
	 * (no vote).
	 */
	private int getAnalysisStatePriority(AnalysisState state) {
		return RollupAnalysisState.rank(state);
	}
	
	/**
	 * Gets the analysis date from the source that has the primary analysis state
	 */
	private ZonedDateTime computePrimaryAnalysisDateFromSources(Set<ReleaseMetricsDto.FindingSourceDto> sources, AnalysisState primaryState) {
		if (sources == null || sources.isEmpty() || primaryState == null) {
			return null;
		}
		
		for (ReleaseMetricsDto.FindingSourceDto source : sources) {
			if (primaryState.equals(source.analysisState())) {
				return source.analysisDate();
			}
		}
		return null;
	}
	
	private ReleaseMetricsDto.WeaknessDto enrichWeakness(EnrichmentPass pass,
			ReleaseMetricsDto.WeaknessDto weakness, Set<UUID> voterReleases) {
		// TPF-209: the rollup rule over the voters, when at least one source names a voter release.
		Optional<RollupAnalysisState.Outcome> rolled = RollupAnalysisState.ofVoters(weakness.sources(), voterReleases);
		// A row without voters keeps today's short-circuit; a row with voters always runs the lookup,
		// whatever state the merge left on it (the state of the first-merged child).
		if (rolled.isEmpty() && weakness.analysisState() != null) {
			return weakness; // Already enriched
		}
		
		// Search for analysis by location (code point) and finding ID (cweId or ruleId)
		String findingId = weakness.cweId() != null ? weakness.cweId() : weakness.ruleId();
		// Search with priority: Release -> Branch -> Component -> Org
		Optional<VulnAnalysisData> analysisOpt = pass.lookup().find(weakness.location(), findingId, FindingType.WEAKNESS);
		
		if (analysisOpt.isPresent()) {
			VulnAnalysisData analysis = analysisOpt.get();
			
			// If VulnAnalysis has a severity, use it; otherwise use the weakness's severity
			VulnerabilitySeverity finalSeverity = analysis.getSeverity() != null 
					? analysis.getSeverity() 
					: weakness.severity();
			
			return new ReleaseMetricsDto.WeaknessDto(
					weakness.cweId(),
					weakness.ruleId(),
					weakness.location(),
					weakness.fingerprint(),
					finalSeverity,
					weakness.sources(),
					analysis.getAnalysisState(),
					getLatestAnalysisDate(analysis),
					weakness.attributedAt());
		}

		// No analysis applies to the scope and the row has voters: the rule decides, written explicitly
		// also when it is untriaged.
		if (rolled.isPresent()) {
			return withAnalysis(weakness, rolled.get().state(), rolled.get().date());
		}
		
		// No DB analysis found - compute primary state from sources if available
		AnalysisState primaryState = computePrimaryAnalysisStateFromSources(weakness.sources());
		ZonedDateTime primaryDate = computePrimaryAnalysisDateFromSources(weakness.sources(), primaryState);
		
		if (primaryState != null) {
			return new ReleaseMetricsDto.WeaknessDto(
					weakness.cweId(),
					weakness.ruleId(),
					weakness.location(),
					weakness.fingerprint(),
					weakness.severity(),
					weakness.sources(),
					primaryState,
					primaryDate,
					weakness.attributedAt());
		}
		
		return weakness; // No analysis found anywhere
	}
	
	/**
	 * Find analysis with priority-based search
	 * Priority order: Release -> Branch -> Component -> Org
	 * Stops at first match found
	 */
	/**
	 * One pass of {@link #processReleaseMetricsDto}: its analyses, read once, on the first finding that needs
	 * a lookup ({@link #enrichmentLookup}), and its purls, minimized once each. The read covers the locations of
	 * the findings that look up: every vulnerability, and a violation or weakness only when it has voters or
	 * carries no state yet (the short-circuit of enrichViolation and enrichWeakness), so a finding the enrichment
	 * skips is not read and a pass that skips them all reads nothing, as with the per-finding statements. Each
	 * purl the enrichment minimizes is parsed once per pass, so a malformed one logs its warning once here
	 * (the alias organizing and the deduplication before the enrichment parse purls on their own).
	 */
	final class EnrichmentPass {
		private final UUID orgId;
		private final UUID scopeId;
		private final AnalysisScope scopeType;
		private final ReleaseMetricsDto metricsDto;
		private final Set<UUID> voterReleases;
		private final Map<String, String> minimized = new HashMap<>();
		private EnrichmentLookup lookup;

		EnrichmentPass(UUID orgId, UUID scopeId, AnalysisScope scopeType, ReleaseMetricsDto metricsDto,
				Set<UUID> voterReleases) {
			this.orgId = orgId;
			this.scopeId = scopeId;
			this.scopeType = scopeType;
			this.metricsDto = metricsDto;
			this.voterReleases = voterReleases;
		}

		String minimize(String purl) {
			if (minimized.containsKey(purl)) return minimized.get(purl);
			String m = Utils.minimizePurl(purl);
			minimized.put(purl, m);
			return m;
		}

		EnrichmentLookup lookup() {
			if (null == lookup) {
				Set<String> locations = new LinkedHashSet<>();
				if (metricsDto.getViolationDetails() != null) {
					metricsDto.getViolationDetails().stream()
							.filter(v -> looksUp(v.sources(), v.analysisState()))
							.forEach(v -> locations.add(minimize(v.purl())));
				}
				if (metricsDto.getVulnerabilityDetails() != null) {
					metricsDto.getVulnerabilityDetails().forEach(v -> locations.add(minimize(v.purl())));
				}
				if (metricsDto.getWeaknessDetails() != null) {
					metricsDto.getWeaknessDetails().stream()
							.filter(w -> looksUp(w.sources(), w.analysisState()))
							.forEach(w -> locations.add(w.location()));
				}
				lookup = enrichmentLookup(orgId, scopeId, scopeType, locations);
			}
			return lookup;
		}

		private boolean looksUp(Set<ReleaseMetricsDto.FindingSourceDto> sources, AnalysisState state) {
			return RollupAnalysisState.ofVoters(sources, voterReleases).isPresent() || null == state;
		}
	}

	/**
	 * The analyses one enrichment pass ({@link #processReleaseMetricsDto}) can apply, read in one statement
	 * ({@link VulnAnalysisRepository#findForEnrichment}, the locations as one json array) instead of up to four
	 * per finding.
	 * {@link EnrichmentLookup#find} resolves a finding with the rules the per-finding statements had: release,
	 * then branch, then component, then org scope; the first scope with a row wins; a row matches on location,
	 * finding type and finding id or one of its aliases; two rows in one scope is an error, as the
	 * single-result statement was.
	 *
	 * The scopes walked are resolved as before: a RELEASE pass adds the release's branch, a BRANCH (or derived)
	 * branch adds its component, and the org scope is the component's org when there is a component, else the
	 * pass's org. The release, branch and component scopes are read in the pass's org.
	 *
	 * Two edges differ from the per-finding statements, neither reached by a stored row or a caller today: a
	 * null org reads nothing (the statements threw on it; every caller passes an org), and the match compares
	 * the stored json's strings, so a row whose org, scope, scopeUuid, location, findingId or findingType is
	 * not a json string does not match (the statements compared ->> text), while a findingAliases that is not
	 * an array fails the pass only when its row is the one applied (VulnAnalysisData cannot read it), not for
	 * every finding at its location as jsonb_array_elements_text did.
	 */
	EnrichmentLookup enrichmentLookup(UUID orgId, UUID scopeId, AnalysisScope scopeType, Set<String> locations) {
		UUID releaseId = null;
		UUID branchId = null;
		UUID componentId = null;
		switch (scopeType) {
		case RELEASE:
			releaseId = scopeId;
			break;
		case BRANCH:
			branchId = scopeId;
			break;
		case COMPONENT:
			componentId = scopeId;
			break;
		case RESOURCE_GROUP:
			throw new RuntimeException("Not implemented"); //TODO
		case ORG:
			break;
		default:
			throw new RuntimeException("Not implemented");
		}
		if (null != releaseId) {
			Optional<ReleaseData> releaseOpt = sharedReleaseService.getReleaseData(releaseId);
			if (releaseOpt.isPresent()) branchId = releaseOpt.get().getBranch();
		}
		if (null != branchId) {
			Optional<BranchData> obd = branchService.getBranchData(branchId);
			if (obd.isPresent()) componentId = obd.get().getComponent();
		}
		UUID orgScopeOrg = orgId;
		if (null != componentId) {
			Optional<ComponentData> ocd = getComponentService.getComponentData(componentId);
			if (ocd.isPresent()) orgScopeOrg = ocd.get().getOrg();
		}
		List<String> wanted = locations.stream().filter(l -> null != l).toList();
		List<VulnAnalysis> rows = new ArrayList<>();
		if (!wanted.isEmpty()) {
			boolean orgScopeInPassOrg = null != orgScopeOrg && orgScopeOrg.equals(orgId);
			if (null != orgId && (null != releaseId || null != branchId || null != componentId || orgScopeInPassOrg)) {
				rows.addAll(readForEnrichment(orgId, wanted, releaseId, branchId, componentId,
						orgScopeInPassOrg ? orgScopeOrg : null));
			}
			if (null != orgScopeOrg && !orgScopeInPassOrg) {
				rows.addAll(readForEnrichment(orgScopeOrg, wanted, null, null, null, orgScopeOrg));
			}
		}
		return new EnrichmentLookup(orgId, releaseId, branchId, componentId, orgScopeOrg, rows);
	}

	private List<VulnAnalysis> readForEnrichment(UUID org, List<String> locations, UUID releaseId, UUID branchId,
			UUID componentId, UUID orgScopeUuid) {
		return vulnAnalysisRepository.findForEnrichment(org.toString(), Utils.OM.writeValueAsString(locations),
				uuidOrEmpty(releaseId), uuidOrEmpty(branchId), uuidOrEmpty(componentId), uuidOrEmpty(orgScopeUuid));
	}

	private static String uuidOrEmpty(UUID uuid) {
		return null == uuid ? "" : uuid.toString();
	}

	/** The analyses of one enrichment pass, by location; see {@link #enrichmentLookup}. */
	static final class EnrichmentLookup {
		private final UUID lookupOrg;
		private final UUID releaseId;
		private final UUID branchId;
		private final UUID componentId;
		private final UUID orgScopeOrg;
		private final Map<String, List<VulnAnalysis>> byLocation = new HashMap<>();
		private final Map<UUID, VulnAnalysisData> data = new HashMap<>();

		EnrichmentLookup(UUID lookupOrg, UUID releaseId, UUID branchId, UUID componentId, UUID orgScopeOrg,
				List<VulnAnalysis> rows) {
			this.lookupOrg = lookupOrg;
			this.releaseId = releaseId;
			this.branchId = branchId;
			this.componentId = componentId;
			this.orgScopeOrg = orgScopeOrg;
			for (VulnAnalysis row : rows) {
				Object location = row.getRecordData().get("location");
				if (location instanceof String l) byLocation.computeIfAbsent(l, k -> new ArrayList<>()).add(row);
			}
		}

		/** The analysis of a finding, by the scope priority; empty when none applies. */
		Optional<VulnAnalysisData> find(String location, String findingId, FindingType findingType) {
			if (null == location || null == findingId) return Optional.empty();
			List<VulnAnalysis> atLocation = byLocation.getOrDefault(location, List.of());
			if (atLocation.isEmpty()) return Optional.empty();
			Optional<VulnAnalysisData> found;
			if (null != releaseId && null != lookupOrg
					&& (found = match(atLocation, lookupOrg, AnalysisScope.RELEASE, releaseId, findingId, findingType)).isPresent()) {
				return found;
			}
			if (null != branchId && null != lookupOrg
					&& (found = match(atLocation, lookupOrg, AnalysisScope.BRANCH, branchId, findingId, findingType)).isPresent()) {
				return found;
			}
			if (null != componentId && null != lookupOrg
					&& (found = match(atLocation, lookupOrg, AnalysisScope.COMPONENT, componentId, findingId, findingType)).isPresent()) {
				return found;
			}
			if (null != orgScopeOrg) {
				return match(atLocation, orgScopeOrg, AnalysisScope.ORG, orgScopeOrg, findingId, findingType);
			}
			return Optional.empty();
		}

		private Optional<VulnAnalysisData> match(List<VulnAnalysis> atLocation, UUID org, AnalysisScope scope,
				UUID scopeUuid, String findingId, FindingType findingType) {
			VulnAnalysis hit = null;
			int hits = 0;
			for (VulnAnalysis row : atLocation) {
				Map<String, Object> rd = row.getRecordData();
				if (org.toString().equals(rd.get("org"))
						&& scope.name().equals(rd.get("scope"))
						&& scopeUuid.toString().equals(rd.get("scopeUuid"))
						&& findingType.name().equals(rd.get("findingType"))
						&& (findingId.equals(rd.get("findingId"))
								|| (rd.get("findingAliases") instanceof List<?> aliases && aliases.contains(findingId)))) {
					hit = row;
					hits++;
				}
			}
			if (hits > 1) {
				// The per-finding statement read one row and failed on more; keep that.
				throw new IncorrectResultSizeDataAccessException(
						"More than one " + scope + " analysis of " + findingId + " at " + locationOf(atLocation), 1, hits);
			}
			if (null == hit) return Optional.empty();
			VulnAnalysis row = hit;
			return Optional.of(data.computeIfAbsent(row.getUuid(), u -> VulnAnalysisData.dataFromRecord(row)));
		}

		private static String locationOf(List<VulnAnalysis> atLocation) {
			Object location = atLocation.get(0).getRecordData().get("location");
			return String.valueOf(location);
		}
	}

}
