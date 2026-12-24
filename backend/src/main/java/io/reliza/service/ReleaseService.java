/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.io.IOException;
import java.io.Serializable;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.lang3.StringUtils;
import org.cyclonedx.exception.ParseException;
import org.cyclonedx.generators.BomGeneratorFactory;
import org.cyclonedx.generators.json.BomJsonGenerator;
import org.cyclonedx.model.Bom;
import org.cyclonedx.model.Commit;
import org.cyclonedx.model.Component;
import org.cyclonedx.model.Component.Type;
import org.cyclonedx.model.ExternalReference;
import org.cyclonedx.model.Hash;
import org.cyclonedx.model.Metadata;
import org.cyclonedx.model.Hash.Algorithm;
import org.cyclonedx.model.Pedigree;
import org.cyclonedx.model.Property;
import org.cyclonedx.model.vulnerability.Vulnerability;
import org.cyclonedx.model.vulnerability.Vulnerability.Rating;
import org.cyclonedx.model.vulnerability.Vulnerability.Source;
import org.cyclonedx.model.vulnerability.Vulnerability.Version.Status;
import org.cyclonedx.parsers.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;

import io.reliza.common.CdxType;
import io.reliza.common.CommonVariables;
import io.reliza.common.HeapPressureGuard;
import io.reliza.common.LogSafe;
import io.reliza.common.PurlType;
import io.reliza.common.SchedulerGuard;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentDisclosure;
import io.reliza.model.AssessmentLabels;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.ShownAssessmentFields;
import io.reliza.model.DevClassifiedMode;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.ExportMetadataChoice;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.SpecVersion;
import io.reliza.model.SbomMergeReadability;
import io.reliza.model.SbomMergeReadability.SbomMergeUse;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityReferenceDto;
import io.reliza.model.VulnerabilityRecordData;
import io.reliza.model.VulnerabilityRecordData.AffectedRange;
import io.reliza.model.VulnerabilityRecordData.CvssScore;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.common.SidPurlUtils;
import io.reliza.common.UrlCredentials;
import io.reliza.common.Utils;
import io.reliza.common.VendoredIdentifier;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.common.Utils.RootComponentMergeMode;
import io.reliza.common.Utils.StripBom;
import io.reliza.common.VersRanges;
import io.reliza.common.VulnerabilityReferenceParser;
import io.reliza.exceptions.ActionRefusedException;
import io.reliza.exceptions.MergedSbomUnavailableException;
import io.reliza.exceptions.MergedSbomUnavailableException.ChildBomOutcome;
import io.reliza.exceptions.MergedSbomUnavailableException.ChildBomStatus;
import io.reliza.exceptions.ReleaseGraphCycleException;
import io.reliza.exceptions.RelizaException;
import io.reliza.service.ComponentLockService.LockedOperation;
import io.reliza.model.BranchData;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.AutoIntegrateState;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.DeliverableData;
import io.reliza.model.ImportDispatchTiming;
import io.reliza.model.OrganizationData;
import io.reliza.model.ParentRelease;
import io.reliza.model.Release;
import io.reliza.model.VdrSnapshotType;
import io.reliza.model.VdrMetadataProperty;
import io.reliza.model.VdrAnalysisState;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseData.ReleaseApprovalProgrammaticInput;
import io.reliza.model.ReleaseRebomData.ReleaseBom;
import io.reliza.model.ReleaseData.ReleaseDataExtended;
import io.reliza.model.ReleaseData.ReleaseDateComparator;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseUpdateAction;
import io.reliza.model.ReleaseData.ReleaseUpdateEvent;
import io.reliza.model.ReleaseData.ReleaseUpdateScope;
import io.reliza.model.ReleaseData.ReservationEndedBy;
import io.reliza.model.SourceCodeEntry;
import io.reliza.model.SourceCodeEntryData;
import io.reliza.model.SourceCodeEntryData.SCEArtifact;
import io.reliza.model.SignatureArtifactTags;
import io.reliza.model.SignatureArtifactTags.SignatureSubject;
import io.reliza.model.SignatureVerificationData.SignatureSubjectType;
import io.reliza.model.VariantData;
import io.reliza.model.VcsRepositoryData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.AnalyticsDtos.VegaDateValue;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateDependencyRow;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateEvaluation;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateOutcome;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateRef;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateReleaseRef;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateReleaseSource;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateResult;
import io.reliza.model.VersionAssignment.VersionTypeEnum;
import io.reliza.versioning.VersionApi.ActionEnum;
import io.reliza.model.dto.BranchDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.SceDto;
import io.reliza.dto.FixedIn;
import io.reliza.dto.FixedIn.FixedInVerdict;
import io.reliza.dto.HistoricallyResolvedFinding;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.Rebom.BomHash;
import io.reliza.model.Rebom.MissingSbomComponent;
import io.reliza.model.Rebom.MissingSbomMode;
import io.reliza.model.Rebom.MissingSbomReason;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.Rebom.ReleaseNodeFacts;
import io.reliza.service.DeclaredLicenses.DeclaredLicense;
import io.reliza.service.SupportBomInjector.ComponentSupportFacts;
import io.reliza.model.RearmIdentifier;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.ReleaseRepository.MetricsComputeCandidate;
import io.reliza.repositories.ReleaseRepository.MetricsComputeHold;
import io.reliza.repositories.dao.DateCountDao;
import io.reliza.versioning.VersionType;
import io.reliza.service.RebomService.BomMediaType;
import io.reliza.service.RebomService.BomStructureType;
import io.reliza.service.kev.KevCatalogStateService;
import io.reliza.service.kev.KevCatalogStateService.KevCatalogState;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.UnpackedUpload;

@Service
public class ReleaseService {

	@PersistenceContext
	private EntityManager entityManager;

	@Autowired
	private PlatformTransactionManager transactionManager;

	/**
	 * The read-only guarantee of the ingested snapshot (TPF-182 design 3.9, TPF-195). Absent in CE, where nothing is
	 * ingested and every check is skipped.
	 */
	@Autowired(required = false)
	private UpstreamSnapshotGuard upstreamSnapshotGuard;

	@Autowired
	private DeliverableService deliverableService;
	
	@Autowired
	private GetDeliverableService getDeliverableService;
	
	@Autowired
	private BranchService branchService;
	
	@Autowired
	private SourceCodeEntryService sourceCodeEntryService;
	
	@Autowired
	private GetSourceCodeEntryService getSourceCodeEntryService;
	
	@Autowired
	private GetComponentService getComponentService;
	
	@Autowired
	private VcsRepositoryService vcsRepositoryService;
	
	@Autowired
	private GetOrganizationService getOrganizationService;
	
	@Autowired
	private SharedReleaseService sharedReleaseService;

	@Autowired
	private ComponentLockService componentLockService;

	@Lazy
	@Autowired
	private ArtifactRetentionLock artifactRetentionLock;

	@Autowired
	private VersionAssignmentService versionAssignmentService;
	
	@Autowired
	private RebomService rebomService;
	
	@Autowired
	private VariantService variantService;
	
	@Autowired
	private ArtifactService artifactService;

	@Autowired
	private VulnerabilityRecordService vulnerabilityRecordService;

	@Autowired
	private OssReleaseService ossReleaseService;

	@Autowired
	private ReleaseRebomService releaseRebomService;
	
	@Autowired
	private DependencyPatternService dependencyPatternService;

	@Autowired
	private ReleaseMetricsComputeService releaseMetricsComputeService;

	@Autowired
	private KevCatalogStateService kevCatalogStateService;
	
	@Autowired
	private VulnAnalysisService vulnAnalysisService;

	@Autowired
	private FindingAssessmentResolver findingAssessmentResolver;

	@Autowired
	private FindingComparisonService findingComparisonService;

	/**
	 * Cryptographic signature verifier. Auto-fired against
	 * SCE-attached SIGNATURE/SIGNED_PAYLOAD pairs in
	 * {@link #processSceArtifacts}. Available in both SAAS and CE
	 * editions; CEL policy enforcement on top of the verdict is the
	 * SAAS-only piece.
	 */
	@Autowired
	private SignatureVerifier signatureVerifier;

	@Autowired
	@org.springframework.context.annotation.Lazy
	private SbomComponentService sbomComponentService;

	@Autowired
	private ArtifactImportRegistry importRegistry;

	@Autowired
	private SupportInjectionService supportInjectionService;

	@Autowired
	private SbomExportSigningService sbomExportSigningService;

	private static final Logger log = LoggerFactory.getLogger(ReleaseService.class);

	/**
	 * The rules rebom merges a release's BOMs under, stored on every merged-BOM row and part of
	 * the row's cache key: a row stored under other rules (null before this existed) is not
	 * served and is merged again on its next request. 2 = bom-refs de-duplicated (SCORE-13);
	 * 3 = the inputs' services carried and dependency refs that resolve to nothing dropped
	 * (SCORE-14); 4 = a product merge lists its component releases without a BOM, with their
	 * dependencies stated unknown (SCORE-15); 5 = the root purl and bom-ref percent-encode the
	 * group and name once, where earlier merges encoded them twice (SCORE-29); 6 = the merged root
	 * names the organization as its supplier and carries the digests of the release's one
	 * deliverable, and a product's placeholders those of theirs (SCORE-30); 7 = ReARM-made nodes
	 * carry the declared licence and the component supplier (SCORE-39); 8 = a merged node records
	 * the listed licence expression a fold dropped as {@code reliza:license:dropped} (SCORE-44);
	 * 9 = a product merge always carries the product root and the product's own SBOM artifacts
	 * (TEA-1); rows stored under 8 (a single child served as-is, own SBOMs missed) are rebuilt once;
	 * 10 = the missing-SBOM mode is part of the stored row and of the matcher (TEA-15); rows stored
	 * under 9 carry no mode and are rebuilt once, so a build without the mode never serves a row of
	 * this build; 11 = an uploaded root that describes the release itself (a RELEASE-attached
	 * upload, a product's own included) is folded into the merged root (SCORE-57, ported after TEA
	 * as SCORE-62); rows stored under 10 carry the upload as a second node and are rebuilt once;
	 * 12 = the merged root carries {@code reliza:export:releaseNode}, from which the export marks
	 * the organization's own entries (SCORE-58, built as SCORE-60); rows stored under 11 carry no
	 * stamp and are rebuilt once;
	 * 13 = in a product merge a node of a component row or placeholder that carries the product
	 * root's key, a key of the product's own listed upload, or the key of another input's root, is
	 * re-keyed before the merge instead of folding into the product root or into that node
	 * (SCORE-66); rows stored under 12 may carry a same-named component's facts on the product
	 * root, or on a nested product's node, and are rebuilt once;
	 * 14 = the roots of the release's own SCE- and deliverable-attached uploads carry the declared
	 * licence where the upload wrote none (SCORE-63); rows stored under 13 carry those roots
	 * unlicensed and are rebuilt once;
	 * 15 = merge-boms (rearm-cli 26.10.15) folds two input roots of one key into the first instead
	 * of keeping the later one, keeps the survivor's licences whole beside an expression on either
	 * side, reads an empty licences list as absent and keys licence entries by id or name with
	 * acknowledgement and bom-ref (SCORE-65, delivered as SCORE-67 and SCORE-68); rows stored under
	 * 14 may carry a replaced root, or an empty list where a listing was dropped, and are rebuilt once;
	 * 16 = under a component release merge every input root that stays a node of the export (the
	 * roots of the release's SCE- and deliverable-attached uploads, an inbound deliverable's) is a
	 * dependency of the merged root, so {@code structure.no-orphans} passes on it (SCORE-64); rows
	 * stored under 15 carry those roots as orphans and are rebuilt once;
	 * 17 = in a product merge a node or a service of any input that carries the root key of a nested
	 * product's row, or a key of that product's own listed release- or SCE-attached roots, is
	 * re-keyed before the merge instead of folding into that product's node, except the copies a
	 * product row carries of the nested product rows it merged (SCORE-69); rows stored under 16 may
	 * carry another release's listing folded into a nested product's node, and are rebuilt once;
	 * 18 = a release's stored merged rows are dropped when its merge finds nothing to merge, and the
	 * stored rows of a release and of every product above it are emptied, in the writer's
	 * transaction, when its preferred PURL identifier, its inventory (artifacts, source code entry,
	 * deliverables, a rebuild) or, for a product, its parent releases change, or when the supplier
	 * name of its product component changes, and rebuilt by the next export or merge (SCORE-71);
	 * rows stored under 17 may carry a release under a former identifier or supplier, or an SBOM the
	 * release no longer holds, and are rebuilt or dropped once;
	 * 19 = the default merge drops scope: excluded and generator-marked dev components, strips
	 * personal data, local paths and credentials in URL userinfo, keeps keyless nodes and links
	 * orphan components under the root, and records the six counts (FDAW-6); rows stored under 18
	 * carry dev tools, excluded scope, e-mails, build paths and URL credentials and are rebuilt once;
	 * 20 = the merge takes the profile's knobs (FDAW-19): scope: optional components leave under
	 * componentScope RUNTIME_ONLY and are counted as reliza:export:optionalScopeDropped, and a profile
	 * may keep excluded-scope components, personal data or local paths, whose records are then absent;
	 * rows stored under 19 that left optional components out carry no count of them and are rebuilt once;
	 * 21 = the default merge records on each node the components it linked under it
	 * (reliza:export:dependenciesInferred) and states that node's dependencies unknown in a compositions
	 * entry (FDAW-160); rows stored under 20 carry neither and are rebuilt once;
	 * 22 = a BOM file of a spec version the merge does not read is left out of the inputs (TPF-322);
	 * rows stored under 21 for a release that holds such a file may be short of files attached after
	 * it, because their rebuild failed, and are rebuilt once;
	 * 23 = the merge keeps, in its row and not in the SBOM, the names of the components it left out as dev,
	 * excluded or optional scope, for the SBOM methods statement (FDAW-369); rows stored under 22 have none and are
	 * rebuilt once;
	 * 24 = a FLAT merge keeps the components nested in a folded duplicate, at every depth, with the duplicate's own
	 * dependency entry and their edges (FDAW-428, rearm-cli 26.12.7); rows stored under 23 may lack those components
	 * and edges, and are rebuilt once;
	 * Bump it when a rebom merge change must reach merges already stored.
	 */
	public static final int MERGE_VERSION = 24;
			
	private final ReleaseRepository repository;
	
	private static final String HELM_MIME_TYPE = "application/vnd.cncf.helm.config.v1+json"; // refer to https://github.com/opencontainers/artifacts/blob/main/artifact-authors.md
  
	ReleaseService(ReleaseRepository repository) {
		this.repository = repository;
	}
	
	@Transactional
	public Optional<Release> getReleaseWriteLocked (UUID uuid) {
		return repository.findByIdWriteLocked(uuid);
	}

	/**
	 * The release row under its write lock, re-read from the database: see
	 * ReleaseApprovalService.addApprovals. The locked query alone returns the instance this
	 * persistence context already manages (in addArtifactManual, the copy loaded before the
	 * upload); only the refresh loads the committed row. TPF-36.
	 */
	private Optional<Release> getFreshReleaseWriteLocked(UUID releaseUuid) {
		Optional<Release> or = repository.findByIdWriteLocked(releaseUuid);
		or.ifPresent(entityManager::refresh);
		return or;
	}
	 
	public Optional<ReleaseData> getReleaseData (UUID uuid, UUID myOrgUuid) throws RelizaException {
		return sharedReleaseService.getReleaseData(uuid, myOrgUuid);
	}
	
	private Optional<Release> getReleaseByComponentAndVersion (UUID component, String version) {
		return repository.findByComponentAndVersion(component.toString(), version);
	}
	
	public Optional<ReleaseData> getReleaseDataByComponentAndVersion (UUID componentUuid, String version) {
		Optional<ReleaseData> rData = Optional.empty();
		Optional<Release> r = getReleaseByComponentAndVersion(componentUuid, version);
		if (r.isPresent()) {
			rData = Optional
							.of(
								ReleaseData
									.dataFromRecord(r
										.get()
								));
		}
		return rData;
	}

	public List<Release> getReleases (Iterable<UUID> uuids) {
		return (List<Release>) repository.findAllById(uuids);
	}
	
	public List<ReleaseData> getReleaseDataList (Iterable<UUID> uuids) {
		List<Release> branches = getReleases(uuids);
		return branches.stream().map(ReleaseData::dataFromRecord).collect(Collectors.toList());
	}

	public List<Release> listReleasesOfOrg (UUID orgUuid) {
		return repository.findReleasesOfOrg(orgUuid
															.toString());
	}

	/**
	 * Newest-first, paginated candidate scan for the approval queue: releases
	 * of {@code orgUuid} whose component is in {@code componentUuidsAsStrings}
	 * and whose lifecycle is in {@code lifecyclesAsStrings}, non-archived. Backs
	 * {@code ApprovalNeedsService} so it can page instead of loading the whole
	 * org into memory (BUG 13).
	 */
	public List<ReleaseData> listApprovalCandidateReleases (UUID orgUuid,
			Collection<String> componentUuidsAsStrings, Collection<String> lifecyclesAsStrings,
			int limit, int offset) {
		return repository.findApprovalCandidateReleases(orgUuid.toString(), componentUuidsAsStrings,
						lifecyclesAsStrings, String.valueOf(limit), String.valueOf(offset))
						.stream()
						.map(ReleaseData::dataFromRecord)
						.collect(Collectors.toList());
	}
	
	private String extractTimezone(ZonedDateTime zdt) {
		return zdt.getZone().getId();
	}
	
	private List<VegaDateValue> mapCountResults(List<DateCountDao> rows) {
		return rows.stream()
				.map(row -> new VegaDateValue(row.getDate(), row.getNum()))
				.toList();
	}

	private List<Release> listPendingReleasesAfterCutoff (Long cutOffHours, int limit) {
		LocalDateTime cutOffDate = LocalDateTime.now();
		cutOffDate = cutOffDate.minusHours(cutOffHours);
		return repository.findPendingReleasesAfterCutoff(ReleaseLifecycle.PENDING.toString(), cutOffDate.toString(), limit);
	}
	
	public List<ReleaseData> listReleaseDataOfOrg (UUID orgUuid) {
		return listReleaseDataOfOrg(orgUuid, true);
	}
	
	public List<ReleaseData> listReleaseDataOfOrg (UUID orgUuid, Boolean includePlaceHolder) {
		List<Release> releases = listReleasesOfOrg(orgUuid);
		return releases
						.stream()
						.map(ReleaseData::dataFromRecord)
						.filter(release -> !release.getVersion().contains("Placeholder") || includePlaceHolder)
						.collect(Collectors.toList());
	}
	
	private List<Release> getReleasesByCommitOrTag (String commit, UUID orgUuid) {
		List<Release> releases = new LinkedList<>();
		List<SourceCodeEntry> sceList = getSourceCodeEntryService.getSourceCodeEntriesByCommitTag(orgUuid, commit);
		// TODO see if we can query db by array later
		sceList.forEach(sce -> {
			releases.addAll(sharedReleaseService.findReleasesBySce(sce.getUuid(), orgUuid));
		});
		return releases;
	}
	
	public List<ReleaseData> getReleaseDataByCommitOrTag (String commit, UUID orgUuid) {
		List<Release> releases = getReleasesByCommitOrTag(commit, orgUuid);
		return releases
				.stream()
				.map(ReleaseData::dataFromRecord)
				.collect(Collectors.toList());
	}

	public Optional<Release> getLatestReleaseBySce (UUID sce, UUID orgUuid) {
		return repository.findLatestReleaseBySce(sce.toString(), orgUuid.toString());
	}
	
	public Optional<ReleaseData> findLatestReleaseDataByTicketAndOrg (UUID ticket, UUID org) {
		
		Optional<ReleaseData> ord = Optional.empty();
		Optional<Release> or = Optional.empty();
		
		//Find the latest commit which references the ticket
		Optional<SourceCodeEntry> osce = getSourceCodeEntryService.findLatestSceWithTicketAndOrg(ticket, org);
		
		//Find the commit's Release
		if(osce.isPresent())
			or = getLatestReleaseBySce(osce.get().getUuid(), org);
			
		if(or.isPresent())
			ord = Optional.of(ReleaseData.dataFromRecord(or.get()));
		
		return ord;
	}
	
	public Optional<ReleaseData> getReleaseDataByOutboundDeliverableDigest (String digest, UUID orgUuid) {
		Optional<ReleaseData> ord = Optional.empty();
		Optional<DeliverableData> oad = getDeliverableService.getDeliverableDataByDigest(digest, orgUuid);
		if (oad.isPresent()) {
			// locate lowest level release referencing this artifact
			// note that org uuid may be external that's why it may be different
			ord = sharedReleaseService.getReleaseByOutboundDeliverable(oad.get().getUuid(), oad.get().getOrg());
		}
		return ord;
	}
	
	public List<ReleaseData> listReleaseDataByBuildId (String query, UUID orgUuid) {
		List<ReleaseData> releases = new LinkedList<>();
		List<DeliverableData> deliverables = getDeliverableService.getDeliverableDataByBuildId(query, orgUuid);
		deliverables.forEach(d -> {
			Optional<ReleaseData> ord = sharedReleaseService.getReleaseByOutboundDeliverable(d.getUuid(), d.getOrg());
			if (ord.isPresent()) {
				releases.add(ord.get());
			}
		});
		return releases;
	}
	
	// FDAW-99: a refusal (RelizaException) rolls the whole call back
	@Transactional(rollbackFor = RelizaException.class)
	public void createReleaseFromVersion(SceDto sourceCodeEntry, List<SceDto> commitList,
			String nextVersion, ReleaseLifecycle lifecycleResolved, BranchData bd, SbomWriteAuthority authority,
			WhoUpdated wu) throws Exception{

		//check if source code details are present and create a release with these details and version
		Optional<SourceCodeEntryData> osced = Optional.empty();
		// also check if commits (base64 encoded) are present and if so add to release
		List<UUID> commits = new LinkedList<>();

		ComponentData cd = getComponentService.getComponentData(bd.getComponent()).get();
		// Org is only loaded if the caller actually passed SCE-side artifacts;
		// lookup is cheap but unnecessary when the input has none.
		OrganizationData od = null;

		if (sourceCodeEntry != null || commitList != null) {
			// Refuse the whole build before any commit is recorded: each one below is written on
			// its own, so a refusal found at a later commit would leave the earlier ones behind.
			List<SceDto> toRecord = new LinkedList<>();
			if (null != commitList) toRecord.addAll(commitList);
			toRecord.add(sourceCodeEntry);
			sourceCodeEntryService.requireBuildRecordable(bd, toRecord);
			// parse list of associated commits obtained via git log with previous CI build if any (note this may include osce)
			if (commitList != null) {
				for (var com : commitList) {
					// Upload any SCE-attached artifacts the caller supplied
					// (CycloneDX-style ArtifactInput maps, lifted off the
					// GraphQL input by the resolver). Without this branch,
					// SIGNATURE / SIGNED_PAYLOAD / BOM artifacts attached at
					// getversion time get silently dropped — exactly the
					// timing bug that lets a signature-state component CEL
					// gate reject every release at create time because
					// sce.signature.state is null when processRelease runs.
					List<UUID> sceUploadedArts = List.of();
					if (com.getArtifactInputs() != null && !com.getArtifactInputs().isEmpty()) {
						if (od == null) {
							od = getOrganizationService.getOrganizationData(bd.getOrg()).orElseThrow();
						}
						sceUploadedArts = uploadSceArtifacts(com.getArtifactInputs(), od, com, cd, nextVersion, authority, wu);
					}
					var parsedCommit = parseSceFromReleaseCreate(com, sceUploadedArts, bd, bd.getName(), nextVersion, wu);
					if (parsedCommit.isPresent()) {
						commits.add(parsedCommit.get().getUuid());
					}
				}

				// use the first commit of commitlist to fill in the missing fields of source code entry
				if (!commitList.isEmpty() && null == sourceCodeEntry) {
					sourceCodeEntry = commitList.get(0);
				} else if (!commitList.isEmpty()
						&& null != sourceCodeEntry && sourceCodeEntry.getCommit().equalsIgnoreCase(commitList.get(0).getCommit())) {
					SceDto com = commitList.get(0);
					sourceCodeEntry.setCommitAuthor(com.getCommitAuthor());
					sourceCodeEntry.setCommitEmail(com.getCommitEmail());
					sourceCodeEntry.setDate(com.getDate());
					// Carry through the per-SCE artifact inputs from the first
					// commit when we adopted it as the primary SCE — otherwise
					// the upload below would skip them.
					if (null == sourceCodeEntry.getArtifactInputs() || sourceCodeEntry.getArtifactInputs().isEmpty()) {
						sourceCodeEntry.setArtifactInputs(com.getArtifactInputs());
					}
					log.debug("RGDEBUG: updated sceDTO = {}", sourceCodeEntry);
				}
			}
			if (null != sourceCodeEntry && StringUtils.isNotEmpty(sourceCodeEntry.getCommit())) {
				// Can't create osce without commit field. Route the primary
				// SCE through the same parseSceFromReleaseCreate path the
				// commits[] loop uses so signature artifacts attached here
				// fire autoVerifyCommitSignatures too — without that, the
				// component-level CEL gate keying on signature.state would
				// still see null on the primary SCE even when the caller
				// supplied artifacts.
				sourceCodeEntry.setBranch(bd.getUuid());
				sourceCodeEntry.setOrganizationUuid(bd.getOrg());
				sourceCodeEntry.setVcsBranch(bd.getName());
				List<UUID> primaryUploadedArts = List.of();
				if (sourceCodeEntry.getArtifactInputs() != null && !sourceCodeEntry.getArtifactInputs().isEmpty()) {
					if (od == null) {
						od = getOrganizationService.getOrganizationData(bd.getOrg()).orElseThrow();
					}
					primaryUploadedArts = uploadSceArtifacts(
							sourceCodeEntry.getArtifactInputs(), od, sourceCodeEntry, cd, nextVersion, authority, wu);
				}
				osced = parseSceFromReleaseCreate(sourceCodeEntry, primaryUploadedArts, bd, bd.getName(), nextVersion, wu);
			}
		}

		// Head-first invariant on release.commits[]: the head SCE (the
		// commit the release was minted for) belongs at index 0. For
		// feature-branch builds the head's commit SHA is already in
		// commitList[0] so the loop's parseSceFromReleaseCreate dedups it
		// to the same SCE uuid that osced ends up holding — head is
		// naturally first. For merge-commit builds the head (merge SHA)
		// isn't in commitList at all (git log -- $path skips merges) so
		// commits[] would otherwise lead with a feature-branch ancestor.
		// Normalize here: remove-then-prepend keeps the invariant for
		// both shapes without an early-bail "is it already first" branch.
		if (osced.isPresent()) {
			UUID headUuid = osced.get().getUuid();
			commits.remove(headUuid);
			commits.add(0, headUuid);
		}

		var releaseDtoBuilder = ReleaseDto.builder()
							.branch(bd.getUuid())
							.org(bd.getOrg())
							.commits(commits);

		if (osced.isPresent()) {
			releaseDtoBuilder.sourceCodeEntry(osced.get().getUuid());
		}

		try {
			// Identifiers are derived inside ossReleaseService.createRelease via the
			// orchestrator (Step 4 / D13). Auto-derive flow leaves the dto's identifiers
			// null so the orchestrator runs unconditionally on the create-side.
			releaseDtoBuilder.version(nextVersion)
							.lifecycle(lifecycleResolved);
			ossReleaseService.createRelease(releaseDtoBuilder.build(), wu);
		} catch (RelizaException re) {
			throw re;
		}
	}
	
	public Optional<ReleaseData> matchReleaseGroupsToProductRelease(UUID featureSet, List<Set<UUID>> releaseGroups) {
		Optional<ReleaseData> ord = Optional.empty();
		var rgIterator = releaseGroups.iterator();
		while (ord.isEmpty() && rgIterator.hasNext()) {
			var rg = rgIterator.next();
			ord = matchToProductRelease(featureSet, rg);
		}
		return ord;
	}
	
	/**
	 * This method attempts to match supplied collection of releases to existing product release in a given feature set
	 * @param featureSet - UUID of feature set to search
	 * @param releases - Collection of UUIDs of releases to check for match
	 * @return Optional of ReleaseData, Optional is empty if no match, Optional contains matching ReleaseData if there is a match
	 */
	public Optional<ReleaseData> matchToProductRelease (UUID featureSet, Collection<UUID> releases) {
		Optional<ReleaseData> ord = Optional.empty();
		// locate candidates (all releases of feature set)
		// List<ReleaseData> releaseCandidates = listReleaseDataOfBranch(featureSet);
		// instead of listing release candidates, let's instead unwind release components and filter by branch - potentially, it's enough to unwind only one release and then further check
		
		// identify any ignored or transient projects
		var fsData = branchService.getBranchData(featureSet).get();
		List<ChildComponent> dependencies = fsData.getDependencies();
		// Group by component UUID - when same component has multiple branches, keep the first one for status checking
		final Map<UUID, ChildComponent> childComponents = dependencies.stream()
			.collect(Collectors.toMap(x -> x.getUuid(), Function.identity(), (existing, replacement) -> existing));
		
		var latestRd = sharedReleaseService.getReleaseDataOfBranch(fsData.getOrg(), featureSet, null);
		// gather non-ignored project ids
		Set<UUID> presentComponents = Set.of();
		if (latestRd.isPresent()) {
			var latestRlzComponents = latestRd.get().getParentReleases();
			presentComponents = latestRlzComponents.stream().map(x ->
				sharedReleaseService.getReleaseDataLight(x.getRelease()).get().getComponent()).collect(Collectors.toSet());
		}

		final Set<UUID> projectForIgnoreFiltering = new HashSet<>(presentComponents);

		// filter releases to match
		Set<UUID> releasesToMatch = new HashSet<>();
		Set<ReleaseData> releasesToFindProducts = new HashSet<>();
		Set<UUID> transientReleasesToMatch = new HashSet<>();
		releases.forEach(r -> {
			ReleaseData filterReleaseData = null;
			try {
				filterReleaseData = getReleaseData(r, fsData.getOrg()).get();
				ReleaseData rd = sharedReleaseService.getReleaseDataLight(r).get();
				var cp = childComponents.get(rd.getComponent());
				// since we may have legacy proxy release here, try that too
				if (null == cp) cp = childComponents.get(filterReleaseData.getComponent());
				if (null != cp) {
					if (cp.getStatus() == StatusEnum.TRANSIENT) {
						transientReleasesToMatch.add(filterReleaseData.getUuid());
						// if transient is present, also use that for locating products
						releasesToFindProducts.add(rd);
					} else if (cp.getStatus() == StatusEnum.JOB) {
						// JOB-status deps are schedule-driven workloads
						// (k8s Job / CronJob etc.). Their deployed version
						// may legitimately lag the target, so they're
						// excluded from matching entirely — neither in
						// candidate selection nor in the core equality
						// check. The release is still tracked / surfaced
						// in the instance CDX; only matching ignores it.
					} else if (cp.getStatus() != StatusEnum.IGNORED) {
						releasesToMatch.add(filterReleaseData.getUuid());
						releasesToFindProducts.add(rd);
					}
				} else if (projectForIgnoreFiltering.contains(rd.getComponent()) || projectForIgnoreFiltering.contains(filterReleaseData.getComponent())) {
					releasesToMatch.add(filterReleaseData.getUuid());
					releasesToFindProducts.add(rd);
				}
			} catch (RelizaException e) {
				log.error("Exception on fetching release on match", e);
			}
		});
		
		log.debug("PSDEBUG: releases to match before = " + releasesToMatch.toString());
		log.debug("PSDEBUG: transient releases to match before = " + transientReleasesToMatch.toString());
		if (!releasesToMatch.isEmpty()) {
			// locate candidates - this would be products of one of the releases, belonging to desired featureset
			Set<ReleaseData> releaseCandidates = new HashSet<>();
			long matchingStart = System.currentTimeMillis();
			Set<ReleaseData> rdPreCandidates = sharedReleaseService.greedylocateProductsOfReleaseCollection(releasesToFindProducts, fsData.getOrg());
			long preCandidateTime = System.currentTimeMillis();
			log.debug("Gather pre candidates time = " + (preCandidateTime - matchingStart));
			log.debug("PSDEBUG: product release candidates before filter = " + rdPreCandidates.toString());
			if (null != rdPreCandidates && !rdPreCandidates.isEmpty()) {
				releaseCandidates = rdPreCandidates.stream().filter(r -> featureSet.equals(r.getBranch())).collect(Collectors.toSet());
			}
			
			// sort by date
			var rcSortedList = new LinkedList<ReleaseData>(releaseCandidates);
			Collections.sort(rcSortedList, new ReleaseDateComparator());
			log.debug("PSDEBUG: product release candidates after filter = " + releaseCandidates.toString());
			log.debug("Size of product candidates = " + releaseCandidates.size());
			
			// the logic on TRANSIENT- if both sides have transient release, we actually want them to match, but if one of the sides does not have it we still match
			// due to db query we already checked here that everything from instance is in the product
			// we now need to check that everything core from the product is in the instance as well
			// transients are essentially handled by now
			
			// iterate over releaseCandidates and see if any of them matches
			Iterator<ReleaseData> rcIterator = rcSortedList.iterator();
			while (rcIterator.hasNext() && ord.isEmpty()) {
				ReleaseData rc = rcIterator.next();
				Set<UUID> coreReleases = rc.getCoreParentReleases();
				Set<UUID> coreReleasesInFeatureSet = new HashSet<>();
				// get release data in bulk to optimize performance (totals-only: only uuid/component read below)
				var coreReleasesRd = sharedReleaseService.getReleaseDataListLight(coreReleases, fsData.getOrg())
						.stream()
						.collect(Collectors.toMap(x -> x.getUuid(), Function.identity()));
				// optimization - if we have a core release that is not in feature set, exit right away - it won't match
				boolean coreMayMatch = true;
				var coreOnInstIterator = coreReleases.iterator();
				while (coreMayMatch && coreOnInstIterator.hasNext()) {
					var r = coreOnInstIterator.next();
					ReleaseData filterReleaseData = null;
					try {
						filterReleaseData = coreReleasesRd.get(r);
						// handle proxy releases
						if (null == filterReleaseData) filterReleaseData = getReleaseData(r, fsData.getOrg()).get();
						ReleaseData nonProxyReleaseData = coreReleasesRd.get(r);
						if (null == nonProxyReleaseData) nonProxyReleaseData = sharedReleaseService.getReleaseDataLight(r).get();
						var cp = childComponents.get(nonProxyReleaseData.getComponent());
						// since we may have legacy proxy release here, try that too
						if (null == cp) cp = childComponents.get(filterReleaseData.getComponent());
						// Mirror the input-side filter — JOB-status deps
						// don't gate the match either.
						if (null == cp || (cp.getStatus() != StatusEnum.IGNORED
								&& cp.getStatus() != StatusEnum.TRANSIENT
								&& cp.getStatus() != StatusEnum.JOB)) {
							coreReleasesInFeatureSet.add(filterReleaseData.getUuid());
							if (!releasesToMatch.contains(filterReleaseData.getUuid())) {
								coreMayMatch = false;
								log.info("didn't match because of  uuid = " + filterReleaseData.getUuid() + " , version = " + filterReleaseData.getVersion());
							}
						}
					} catch (RelizaException e) {
						log.error("Exception on fetching release on match", e);
						coreMayMatch = false;
					}
				}
				
				if (coreMayMatch) {
					log.debug("PSDEBUG: product release candidate = " + rc.getVersion());
					log.debug("PSDEBUG: core releases to match = " + coreReleasesInFeatureSet.toString());
					log.debug("PSDEBUG: core releases on instance = " + releasesToMatch);

					if (coreReleasesInFeatureSet.equals(releasesToMatch)) {
						log.debug("PSDEBUG: returning ord = " + rc.getVersion());
						ord = Optional.of(rc);
					}
				}
			}
			log.debug("Matching time after greedy match = " + (System.currentTimeMillis() - preCandidateTime));
		}
		return ord;
	}
	
	/**
	 * Aggregates number of releases per time unit per defined time frame
	 * @param orgUuid
	 * @return
	 */
	public List<VegaDateValue> getReleaseCreateOverTimeAnalytics(UUID orgUuid, ZonedDateTime cutOffDate) {
		String tz = extractTimezone(cutOffDate);
		return mapCountResults(repository.countReleasesOfOrgByDate(orgUuid.toString(), cutOffDate, tz));
	}
	
	/**
	 * Aggregates number of releases per time unit per defined time frame for a component
	 * @param componentUuid
	 * @param cutOffDate
	 * @return
	 */
	public List<VegaDateValue> getReleaseCreateOverTimeAnalyticsByComponent(UUID componentUuid, ZonedDateTime cutOffDate) {
		String tz = extractTimezone(cutOffDate);
		return mapCountResults(repository.countReleasesOfComponentByDate(componentUuid.toString(), cutOffDate, tz));
	}
	
	/**
	 * Aggregates number of releases per time unit per defined time frame for a branch
	 * @param branchUuid
	 * @param cutOffDate
	 * @return
	 */
	public List<VegaDateValue> getReleaseCreateOverTimeAnalyticsByBranch(UUID branchUuid, ZonedDateTime cutOffDate) {
		String tz = extractTimezone(cutOffDate);
		return mapCountResults(repository.countReleasesOfBranchByDate(branchUuid.toString(), cutOffDate, tz));
	}
	
	/**
	 * Aggregates number of releases per time unit per defined time frame for a perspective
	 * @param perspectiveUuid
	 * @param cutOffDate
	 * @return
	 */
	public List<VegaDateValue> getReleaseCreateOverTimeAnalyticsByPerspective(UUID perspectiveUuid, ZonedDateTime cutOffDate) {
		String tz = extractTimezone(cutOffDate);
		// TPF-75: the Java twin of VariableQueries.RELEASE_NOT_OF_DOCUMENT_COMPONENT
		List<UUID> componentUuids = getComponentService.listComponentsByPerspective(perspectiveUuid).stream()
				.filter(c -> ComponentKind.BOARD_DOCUMENT != c.getKind())
				.map(ComponentData::getUuid).toList();
		
		Map<String, Long> dateCountMap = new java.util.LinkedHashMap<>();
		for (UUID componentUuid : componentUuids) {
			List<DateCountDao> rows = repository.countReleasesOfComponentByDate(componentUuid.toString(), cutOffDate, tz);
			for (DateCountDao row : rows) {
				dateCountMap.merge(row.getDate(), row.getNum(), Long::sum);
			}
		}
		
		return dateCountMap.entrySet().stream()
				.sorted(Map.Entry.comparingByKey())
				.map(e -> new VegaDateValue(e.getKey(), e.getValue()))
				.toList();
	}

	/**
	 * Looks for all releases with this specific version within specified organization uuid
	 * @param version
	 * @param orgUuid
	 * @return
	 */
	public List<Release> listReleaseByVersion(String version, UUID orgUuid) {
		List<Release> rlList = new LinkedList<>();
		if (StringUtils.isNotEmpty(version)) {
			rlList = repository.findReleasesOfOrgByVersion(orgUuid.toString(), version);
		}
		return rlList;
	}
	
	public List<ReleaseData> listReleaseDataByVersion(String version, UUID orgUuid) {
		List<Release> releases = listReleaseByVersion(version, orgUuid);
		return releases
				.stream()
				.map(ReleaseData::dataFromRecord)
				.collect(Collectors.toList());
	}
	
	public JsonNode exportReleaseAsObom(UUID releaseUuid) {
		JsonNode output = null;
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isPresent()) {
			List<Component> components = parseReleaseIntoCycloneDxComponents(releaseUuid);
			Set<ReleaseData> dependencies = sharedReleaseService.unwindReleaseDependencies(ord.get());
			for (ReleaseData dependency : dependencies) {
				components.addAll(parseReleaseIntoCycloneDxComponents(dependency.getUuid()));
			}
			Bom bom = new Bom();
			for (Component c : components) {
				bom.addComponent(c);
			}
			var orgData = getOrganizationService.getOrganizationData(ord.get().getOrg()).get();
			var cData = getComponentService.getComponentData(ord.get().getComponent()).get();
			Component bomComponent = new Component();
			String rootName = ord.get().getSidComponentName() != null
					? ord.get().getSidComponentName()
					: cData.getName();
			bomComponent.setName(rootName);
			bomComponent.setType(Type.APPLICATION);
			bomComponent.setVersion(ord.get().getVersion());
			SidPurlUtils.pickPreferredPurl(ord.get().getIdentifiers())
					.map(RearmIdentifier::getIdValue)
					.ifPresent(bomComponent::setPurl);
			Utils.augmentRootBomComponent(orgData.getName(), bomComponent);
			Utils.setRearmBomMetadata(bom, bomComponent);
			BomJsonGenerator generator = BomGeneratorFactory.createJson(org.cyclonedx.Version.VERSION_16, bom);
			try {
				// cyclonedx-core-java still emits Jackson 2 JsonNode; bridge through
				// JSON-string to our Jackson 3 mapper so the rest of the pipeline
				// keeps a single tools.jackson.databind.JsonNode type.
				output = Utils.OM.readTree(generator.toJsonString());
			} catch (Exception e) {
				log.error("error when generating cyclone dx bom", e);
			}
		}
		return output;
	}

	public List<DeliverableData> getAllDeliverableDataFromRelease(ReleaseData rd){
		// assume base variant for now - TODO
		ComponentData cd = getComponentService.getComponentData(rd.getComponent()).orElseThrow();
		List<UUID> deliverableUuids = new ArrayList<>();
		if (cd.getType() == ComponentType.PRODUCT) {
			Set<ReleaseData> dependencies = sharedReleaseService.unwindReleaseDependencies(rd);
			deliverableUuids = dependencies
					.stream()
					.map(dep -> variantService.getBaseVariantForRelease(dep))
					.flatMap(
					dep -> {
						return dep.getOutboundDeliverables().stream();
					}
				).distinct().toList();
		} else {
			deliverableUuids = rd.getInboundDeliverables();
			deliverableUuids.addAll(variantService.getBaseVariantForRelease(rd).getOutboundDeliverables());
		}
		return getDeliverableService.getDeliverableDataList(deliverableUuids);
	}

	/**
	 * Internal helper to get release BOM ID
	 * @param releaseUuid Release UUID
	 * @param tldOnly Top-level dependencies only
	 * @param ignoreDev Ignore dev dependencies
	 * @param excludeFileComponents Leave components of type file out of the merged BOM (in rebom, part of the cache key)
	 * @param belongsTo Artifact belongs to filter
	 * @param structure BOM structure type
	 * @param wu Who updated
	 * @param excludeCoverageTypes Coverage types to exclude
	 * @return UUID of the merged BOM
	 * @throws RelizaException if no SBOMs found or merge fails
	 * @throws JacksonException if BOM JSON processing fails
	 */
	// Package-private, not private, solely so ReleaseServiceForgedSupportStripTest can
	// substitute the merge without a database and a live rebom: the forged-provenance strip
	// on the merged export is a security control, and the only test that proves it is the
	// one that drives the real public egress end to end.
	UUID getReleaseBomId(UUID releaseUuid, Boolean tldOnly, Boolean ignoreDev, boolean excludeFileComponents,
			ArtifactBelongsTo belongsTo, BomStructureType structure, WhoUpdated wu, 
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) throws RelizaException, JacksonException {
		ReleaseData rd = sharedReleaseService.getReleaseData(releaseUuid).orElseThrow();
		final RebomOptions mergeOptions = mergeOptionsOf(tldOnly, ignoreDev, excludeFileComponents, belongsTo, structure);
		Optional<UUID> releaseBomId = matchOrGenerateSingleBomForRelease(rd, mergeOptions, wu, excludeCoverageTypes);
		return requireMergedBomId(rd, releaseBomId, mergeOptions, excludeCoverageTypes, sourcesOf(belongsTo));
	}

	/**
	 * The merged bom's id, or the NO_SBOM_ARTIFACTS refusal naming what was looked at: the one tail
	 * of {@link #getReleaseBomId} and {@link #generateMergedBomForPublication}. On the failure path
	 * only, the refusal also names the BOM files the merge left out for their spec version (task
	 * TPF-322): the release's own and, for a product, those of each release of its closure of the
	 * same organization, gathered under {@code sources} and the coverage filter of the request.
	 */
	private UUID requireMergedBomId(ReleaseData rd, Optional<UUID> releaseBomId, RebomOptions mergeOptions,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes, Set<ArtifactBelongsTo> sources)
			throws MergedSbomUnavailableException {
		if (releaseBomId.isEmpty()) {
			ComponentData cd = getComponentService.getComponentData(rd.getComponent()).orElse(null);
			List<ChildBomOutcome> children = null == cd ? List.of() : describeMissingSboms(rd, cd);
			List<LeftOutBomFile> leftOut = null == cd ? List.of()
					: leftOutOfClosure(rd, cd.getType(), sources, excludeCoverageTypes);
			throw MergedSbomUnavailableException.noSbomArtifacts(rd, cd, mergeOptions, excludeCoverageTypes, children,
					leftOut);
		}
		return releaseBomId.get();
	}

	/**
	 * The BOM files left out for their spec version (task TPF-322) of {@code rd} and, for a product, of each
	 * release of its closure that is of {@code rd}'s organization, distinct by artifact, in that order. A
	 * release of another organization, or one whose component is missing, adds nothing. Read only.
	 */
	private List<LeftOutBomFile> leftOutOfClosure(ReleaseData rd, ComponentType type, Set<ArtifactBelongsTo> sources,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
		Map<UUID, LeftOutBomFile> out = new LinkedHashMap<>();
		gatherOwnBomIds(rd, type, sources, excludeCoverageTypes).leftOut().forEach(f -> out.putIfAbsent(f.artifact(), f));
		if (ComponentType.PRODUCT == type) {
			for (ReleaseData child : sharedReleaseService.unwindReleaseDependencies(rd)) {
				if (!Objects.equals(rd.getOrg(), child.getOrg())) continue;
				Optional<ComponentType> childType = componentTypeOf(child);
				if (childType.isEmpty()) continue;
				gatherOwnBomIds(child, childType.get(), sources, excludeCoverageTypes).leftOut()
						.forEach(f -> out.putIfAbsent(f.artifact(), f));
			}
		}
		return new ArrayList<>(out.values());
	}

	/**
	 * What a TEA publication merges (task TEA-5), filled from the effective profile's adapters. The
	 * metadata options are always explicit, never caller-silent: a profile always says.
	 *
	 * @param sources the belongsTo set; empty means no filter, a singleton is today's single-value
	 *     filter, and a two-element set is the set filter only a publication can ask for
	 * @param profileName the SBOM profile the publication is of, so its release SBOM head's hash
	 *     justifications are injected (FDAW-14 3.5); null writes none
	 */
	public record PublicationMergeRequest(Set<ArtifactBelongsTo> sources, boolean tldOnly, boolean ignoreDev,
			boolean keepExcludedScope, boolean keepPersonalData, boolean keepLocalPaths,
			BomStructureType structure, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			ExportMetadataOptions exportMetadata, String profileName) {

		/** The shape before the keep switches (FDAW-19): every pass runs. */
		public PublicationMergeRequest(Set<ArtifactBelongsTo> sources, boolean tldOnly, boolean ignoreDev,
				BomStructureType structure, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
				ExportMetadataOptions exportMetadata, String profileName) {
			this(sources, tldOnly, ignoreDev, false, false, false, structure, excludeCoverageTypes, exportMetadata,
					profileName);
		}
	}

	/**
	 * The aggregated SBOM a TEA publication freezes (task TEA-5): the release's merge under the
	 * profile's knobs, regenerated now ({@code forced}: the release's cached document may predate an
	 * inventory change whose best-effort reconcile has not run), its component children matched from
	 * their caches as today, its nested products regenerated with it, so the rows a published document
	 * is built from name each other (SCORE-69 ADR-10), with support and internal metadata applied here,
	 * at generation, through the
	 * export's own seam. The merge runs under {@link MissingSbomMode#OMIT} (TEA-15): a component
	 * release without an SBOM is left out of the document, where the export with the same knobs lists
	 * it as a placeholder, and the OMIT rows are cached apart from the export's; apart from that the
	 * published document is byte for byte what the export with the same knobs would serve (every
	 * component release, and a product whose children all merged). The children left out are logged
	 * once here; under PUBLISH_WITH_PRODUCT the cascade also records each as a NO_SBOM_ARTIFACTS
	 * refusal, or, when the publish accepts a missing SBOM (TeaNoSbomPolicy PUBLISH_WITHOUT_AGGREGATE, task
	 * TPF-257), publishes it without an aggregate. With a structure other than HIERARCHICAL the document is lifted
	 * (FDAW-416): every component of components[] at the top level, containment in dependencies, as the JSON export
	 * with the same knobs serves it. A two-element source set is neither matched against nor written to the
	 * release_reboms cache, whose key cannot name it. A TEA profile has no file-component knob, so
	 * {@code excludeFileComponents} is off (null).
	 *
	 * @throws MergedSbomUnavailableException NO_SBOM_ARTIFACTS or CHILD_MERGE_FAILED, by reason
	 */
	public JsonNode generateMergedBomForPublication(ReleaseData rd, PublicationMergeRequest request, WhoUpdated wu)
			throws RelizaException {
		return generateMergedBomForPublication(rd, request, wu, keys -> {});
	}

	/**
	 * {@link #generateMergedBomForPublication(ReleaseData, PublicationMergeRequest, WhoUpdated)}, with
	 * {@code classifiedOut} receiving the row keys of the nodes the seam's classification step removes (FDAW-20 3.8
	 * item 6): an FDA draft build records them.
	 */
	public JsonNode generateMergedBomForPublication(ReleaseData rd, PublicationMergeRequest request, WhoUpdated wu,
			Consumer<List<String>> classifiedOut) throws RelizaException {
		return generateMergedBomForPublication(rd, request, wu, classifiedOut, null);
	}

	/**
	 * As above; when {@code namesOut} is not null (an FDA draft build, FDAW-369 3.2) it also reads, after the merged
	 * document, the names rebom recorded of the components the merge row left out
	 * ({@link RebomService#removedComponentsOf}, with the id resolved here for {@code rd} and {@code rd.getOrg()},
	 * never an id from a request), adds the names of the DEV-classified nodes the seam leaves out
	 * ({@link SupportBomInjector#DEV_CLASSIFIED_EXCLUDED_PROPERTY}, when the seam called back with a list), and calls
	 * {@code namesOut} once. A failed names read is logged (release and bom ids, no names) and refused with a
	 * {@link RelizaException}. With {@code namesOut} null rebom is not read again.
	 */
	public JsonNode generateMergedBomForPublication(ReleaseData rd, PublicationMergeRequest request, WhoUpdated wu,
			Consumer<List<String>> classifiedOut, Consumer<ExclusionNames> namesOut) throws RelizaException {
		supportInjectionService.assertExportMetadataRequestable(rd.getOrg(), request.exportMetadata());
		PublicationSources ps = PublicationSources.of(request);
		ArtifactBelongsTo single = ps.single();
		Set<ArtifactBelongsTo> sourceFilter = ps.sourceFilter();
		RebomOptions options = new RebomOptions(single, request.tldOnly(), request.ignoreDev(), null, request.structure())
				.withKeepPasses(request.keepExcludedScope() ? Boolean.TRUE : null,
						request.keepPersonalData() ? Boolean.TRUE : null, request.keepLocalPaths() ? Boolean.TRUE : null)
				.withMissingSbomMode(MissingSbomMode.OMIT);
		MergeContext ctx = new MergeContext();
		// The release's own uuid as componentFilter, as the reconcile passes it: every nested product of
		// the publication is forced too, so its record names the rows this publication merges (SCORE-69
		// ADR-10); a component child is never forced by it and stays matched from its OMIT row.
		Optional<UUID> bomId = matchOrGenerateSingleBomForRelease(rd, options, true, rd.getUuid(), wu,
				request.excludeCoverageTypes(), sourceFilter, ctx);
		UUID id = requireMergedBomId(rd, bomId, options, request.excludeCoverageTypes(), ps.effective());
		if (!ctx.omitted.isEmpty()) {
			// Best effort: a nested product served from its OMIT row adds nothing here (its own
			// omissions were logged when that row was built); one merged within this publication adds
			// its own, so a release left out at two levels is named once. Labels are org-member text
			// (TEA-15 F-9).
			Map<UUID, ChildBomOutcome> leftOut = new LinkedHashMap<>();
			ctx.omitted.forEach(c -> leftOut.putIfAbsent(c.release(), c));
			log.info("TEA publication of release {}: {} component releases without an SBOM left out of the aggregate: {}",
					rd.getUuid(), leftOut.size(),
					leftOut.values().stream().map(c -> LogSafe.text(c.label())).collect(Collectors.joining(", ")));
		}
		JsonNode document;
		try {
			document = rebomService.findBomByIdJson(id, rd.getOrg());
		} catch (RuntimeException e) {
			log.error("TEA publication of release {}: reading merged bom {} failed", rd.getUuid(), id, e);
			throw new RelizaException("Reading the merged SBOM " + id + " failed: " + e.getMessage());
		}
		if (null == document) throw new RelizaException("Merged SBOM " + id + " of release " + rd.getUuid() + " not found");
		Map<String, ExclusionNames.NameList> recorded = null;
		if (null != namesOut) {
			try {
				recorded = rebomService.removedComponentsOf(id, rd.getOrg());
			} catch (RuntimeException e) {
				log.error("Draft build of release {}: reading the merge record of bom {} failed", rd.getUuid(), id, e);
				throw new RelizaException("Reading the merge record of " + id + " failed");
			}
		}
		AtomicReference<ExclusionNames.NameList> classifiedNames = new AtomicReference<>();
		// A publication asks the seam to leave the DEV-classified components out, whatever its request carries
		// (FDAW-280 3.1 D-3): the include option belongs to the release SBOM export only, and the FDA build's
		// classifiedOutKeys assume the drop. When the overlay step fails the seam serves them, logs an error and
		// marks the document, and the keys are empty (FDAW-385): a TEA publication and Finalize refuse a marked one.
		ExportMetadataOptions publicationMetadata = null == request.exportMetadata() ? null
				: request.exportMetadata().withDevClassified(ExportMetadataChoice.DEFAULT);
		// The displayed version after the whole seam (FDAW-74 3.3), from the object the caller holds
		JsonNode published = SupportBomInjector.stampDisplayedVersion(
				applyExportMetadata(document, rd.getOrg(), rd.getUuid(), publicationMetadata, request.profileName(),
						classifiedOut, classifiedNames::set),
				rd.getDisplayedVersion());
		// FDAW-416 3.1: FLAT (or none) lifts the published document as the export does, after the seam and the
		// displayed-version stamp, before the caller's producer-link strip and the TEA digest or package pin
		liftIfFlat(published, request.structure(), "publication", rd.getUuid());
		if (null != namesOut) {
			Map<String, ExclusionNames.NameList> byProperty = new LinkedHashMap<>(null == recorded ? Map.of() : recorded);
			ExclusionNames.NameList row2 = classifiedNames.get();
			if (null != row2) byProperty.put(SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY, row2);
			namesOut.accept(new ExclusionNames(byProperty));
		}
		return published;
	}

	/** FDAW-361 and FDAW-416: FLAT (or no structure) serves every inventory component at the top level. */
	private void liftIfFlat(JsonNode bom, BomStructureType structure, String what, UUID releaseUuid) {
		if (BomStructureType.HIERARCHICAL == structure) return;
		FlatComponents.Lifted lifted = FlatComponents.lift(bom);
		if (lifted.changed()) log.info("Flat {} of release {}: {} components members removed, {} nested components moved to the top level, {} containment edges added", what, releaseUuid, lifted.membersRemoved(), lifted.moved(), lifted.edgesAdded());
		if (lifted.duplicatesDropped() > 0) log.warn("Flat {} of release {}: {} repeated bom-refs not served twice", what, releaseUuid, lifted.duplicatesDropped());
	}

	/**
	 * How a publication merge reads a request's sources (tasks TEA-5, TPF-257): a singleton is the single-value
	 * {@code belongsTo}, two or more the set filter, none no filter. The one derivation
	 * {@link #generateMergedBomForPublication} and {@link #hasSbomForPublication} share.
	 */
	private record PublicationSources(ArtifactBelongsTo single, Set<ArtifactBelongsTo> sourceFilter) {
		static PublicationSources of(PublicationMergeRequest request) {
			Set<ArtifactBelongsTo> sources = null == request.sources() ? Set.of() : request.sources();
			return new PublicationSources(sources.size() == 1 ? sources.iterator().next() : null,
					sources.size() > 1 ? sources : null);
		}

		/** The sources each release's own SBOMs are gathered from, as {@link #effectiveSources} answers them. */
		Set<ArtifactBelongsTo> effective() {
			return effectiveSources(single, sourceFilter);
		}
	}

	/**
	 * Whether {@link #generateMergedBomForPublication} with {@code request} would find at least one SBOM to merge
	 * (task TPF-257, design 3.6): a component release's own SBOM ids under the request's sources and coverage
	 * exclusions; for a product, its own ids or those of any release of its closure, each by its own component's
	 * type. Read only: no merge, no rebom call, no cache row read or written. A closure release whose component is
	 * missing adds nothing (the merge fails such a child).
	 */
	public boolean hasSbomForPublication(ReleaseData rd, PublicationMergeRequest request) {
		Set<ArtifactBelongsTo> sources = PublicationSources.of(request).effective();
		List<CommonVariables.ArtifactCoverageType> exclusions = request.excludeCoverageTypes();
		Optional<ComponentType> type = componentTypeOf(rd);
		if (type.isEmpty()) return false;
		if (!gatherOwnBomIds(rd, type.get(), sources, exclusions).all().isEmpty()) return true;
		if (ComponentType.PRODUCT != type.get()) return false;
		for (ReleaseData child : sharedReleaseService.unwindReleaseDependencies(rd)) {
			Optional<ComponentType> childType = componentTypeOf(child);
			if (childType.isPresent() && !gatherOwnBomIds(child, childType.get(), sources, exclusions).all().isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The BOM files of {@code rd} itself that a publication merge under {@code request} leaves out for their spec
	 * version (task TPF-322), in gather order, distinct by artifact: the release's own files under the request's
	 * sources and coverage filter, never a child's. Read only: no merge, no rebom call, no cache row read or written.
	 * Empty when the release's component is missing.
	 */
	public List<LeftOutBomFile> bomFilesLeftOutOfMerge(ReleaseData rd, PublicationMergeRequest request) {
		Optional<ComponentType> type = componentTypeOf(rd);
		if (type.isEmpty()) return List.of();
		return gatherOwnBomIds(rd, type.get(), PublicationSources.of(request).effective(),
				request.excludeCoverageTypes()).leftOut();
	}

	private Optional<ComponentType> componentTypeOf(ReleaseData rd) {
		return getComponentService.getComponentData(rd.getComponent()).map(ComponentData::getType);
	}

	/**
	 * The merged bom's id, or empty when nothing in the release's closure carries an SBOM -- for
	 * a reader to whom "no SBOM" is an ordinary answer rather than an error (the VDR). A failed
	 * component release still throws.
	 */
	Optional<UUID> findReleaseBomId(UUID releaseUuid, WhoUpdated wu) throws RelizaException {
		ReleaseData rd = sharedReleaseService.getReleaseData(releaseUuid).orElseThrow();
		return matchOrGenerateSingleBomForRelease(rd, mergeOptionsOf(false, false, false, null, BomStructureType.FLAT), wu, null);
	}

	/**
	 * The merge options of an export request. Off is carried as null, not false, for
	 * {@code excludeFileComponents}: the merge request to rebom and the ReleaseBom row stored on the
	 * release then stay exactly what they were before the option existed.
	 */
	private static RebomOptions mergeOptionsOf(Boolean tldOnly, Boolean ignoreDev, boolean excludeFileComponents,
			ArtifactBelongsTo belongsTo, BomStructureType structure) {
		return new RebomOptions(belongsTo, null == tldOnly ? false : tldOnly, ignoreDev,
				excludeFileComponents ? Boolean.TRUE : null, structure);
	}
	
	/**
	 * Internal helper to get release SBOM as JsonNode
	 * Note: This performs BOM merging which can be expensive (though DB-cached). Avoid calling multiple times for the same release.
	 * @param releaseUuid Release UUID
	 * @param tldOnly Top-level dependencies only
	 * @param ignoreDev Ignore dev dependencies
	 * @param excludeFileComponents Leave components of type file out of the merged BOM (in rebom, part of the cache key)
	 * @param belongsTo Artifact belongs to filter
	 * @param structure BOM structure type
	 * @param org Organization UUID
	 * @param wu Who updated
	 * @param excludeCoverageTypes Coverage types to exclude
	 * @return JsonNode representation of the merged BOM
	 * @throws RelizaException if no SBOMs found or merge fails
	 * @throws JacksonException if BOM JSON processing fails
	 */
	private JsonNode getReleaseSbomAsJsonNode(UUID releaseUuid, Boolean tldOnly, Boolean ignoreDev, 
			boolean excludeFileComponents, ArtifactBelongsTo belongsTo, BomStructureType structure, UUID org, WhoUpdated wu, 
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			ExportMetadataOptions exportMetadata) throws RelizaException, JacksonException {
		JsonNode mergedBom = fetchMergedReleaseBom(releaseUuid, tldOnly, ignoreDev, excludeFileComponents, belongsTo, structure, org, wu, excludeCoverageTypes);
		// The displayed version after the whole seam and before the signature (FDAW-74 3.3)
		return SupportBomInjector.stampDisplayedVersion(
				applyExportMetadata(mergedBom, org, releaseUuid, exportMetadata, null),
				displayedVersionOf(releaseUuid, org));
	}

	/** The stored displayed version of the release, read with the organization check; null when none (FDAW-74 3.3). */
	String displayedVersionOf(UUID releaseUuid, UUID org) {
		return sharedReleaseService.getReleaseData(releaseUuid, org).map(ReleaseData::getDisplayedVersion).orElse(null);
	}

	/**
	 * The merged export's metadata seam, shared by the JSON export and the TEA publication (task
	 * TEA-5): strip forged provenance always, inject support facts when enabled and asked, honour
	 * the internal-metadata choice. Mutates and returns {@code mergedBom}.
	 */
	JsonNode applyExportMetadata(JsonNode mergedBom, UUID org, UUID releaseUuid, ExportMetadataOptions exportMetadata,
			String profileName) {
		return applyExportMetadata(mergedBom, org, releaseUuid, exportMetadata, profileName, keys -> {});
	}

	/**
	 * As above; {@code classifiedOut} receives the row keys of the DEV-classified nodes the seam removes, before
	 * the document is edited (FDAW-59 3.4); it is not called when the overlay read fails, and receives an empty list
	 * last when a later part of the step fails (FDAW-385). The DEV-classified nodes
	 * are left out unless {@code exportMetadata} asks to include them (FDAW-280 3.3; null options leave them out);
	 * when included, {@code classifiedOut} receives an empty list.
	 */
	JsonNode applyExportMetadata(JsonNode mergedBom, UUID org, UUID releaseUuid, ExportMetadataOptions exportMetadata,
			String profileName, Consumer<List<String>> classifiedOut) {
		return applyExportMetadata(mergedBom, org, releaseUuid, exportMetadata, profileName, classifiedOut, n -> {});
	}

	/**
	 * As above; {@code classifiedNamesOut} receives the names of the DEV-classified nodes the seam leaves out
	 * (FDAW-369 3.2), passed to {@link SupportInjectionService#applyOverlays}; it is not called when the overlay read
	 * fails, and receives an empty list last when a later part of the step fails (FDAW-385).
	 */
	JsonNode applyExportMetadata(JsonNode mergedBom, UUID org, UUID releaseUuid, ExportMetadataOptions exportMetadata,
			String profileName, Consumer<List<String>> classifiedOut,
			Consumer<ExclusionNames.NameList> classifiedNamesOut) {
		// The classification drop and the overlays first (FDAW-20 3.8, FDAW-15 3.4): so the support injector below
		// reads a described node by its key and never a removed one. When the step fails (read, plan, removal or
		// fill) and the DEV components were to be left out, the document is served as it was before the step, with every
		// node, no overlay value and the mark devClassificationUnavailable, which Finalize and a TEA publication refuse;
		// an export that asked to include them gets no mark (FDAW-385). The sweep and injection run as today.
		DevClassifiedMode devMode = null != exportMetadata && exportMetadata.devClassifiedIncluded()
				? DevClassifiedMode.INCLUDE : DevClassifiedMode.LEAVE_OUT;
		// A copy of the mark that came in an uploaded SBOM would block Finalize and TEA publication for good
		OverlayClassificationExclusion.stripUnavailable(mergedBom);
		try {
			supportInjectionService.applyOverlays(mergedBom, org, classifiedOut, devMode, classifiedNamesOut);
		} catch (Exception overlayEx) {
			log.error("Overlays failed for release {}; serving without them: {}", releaseUuid,
					overlayEx.getMessage(), overlayEx);
			if (DevClassifiedMode.LEAVE_OUT == devMode) OverlayClassificationExclusion.markUnavailable(mergedBom);
		}
		// The merged bom is assembled from component boms we did not write. A component bom
		// uploaded with a reliza:support:* property carries it into this document unchanged,
		// where SupportBomInjector's contract says every such property was written by us --
		// so the forged one is served under our attribution. Stripping is UNCONDITIONAL and
		// separate from injection: injection is a content choice an operator opts into, this
		// is a security control, and tying them together would mean turning the feature off
		// made spoofing easier.
		//
		// Strip always, inject conditionally: injectIfEnabledElseStrip is the single place
		// that decision is made, and the disclosure marker follows it, so the merged export
		// says which happened rather than leaving an absent property to be read as either.
		//
		// This is the JSON export's gate and ONLY the JSON export's -- and, since task TEA-5, the
		// TEA publication's, which must freeze exactly what this export serves. The VDR reads the merged
		// bom through mergedBomForVdr, which applies the overlays, sweeps and never injects (see there for why it
		// cannot share this path). The CSV and EXCEL media types of this same export do not
		// pass through here at all: rebom renders them from a fixed column list that carries
		// no component properties, so nothing forged reaches them today -- but that is
		// rebom's behaviour, not a control applied here; SupportBomInjector's class javadoc
		// records the boundary. Since FDAW-280 they pass the classification step, and since FDAW-315
		// the overlay fill (renderTable, SupportInjectionService.classifyAndFill)
		// (exportReleaseSbom's renderTable: DEV-classified components left out unless the
		// export asks to include them), and nothing else of this seam.
		//
		// This closes t20260826-172851-10180 for this egress. Until now the merged export
		// stripped but never injected, so an org at full attestation coverage exported a
		// release SBOM carrying nothing -- while the single-artifact download beside it
		// carried everything.
		//
		// The per-export flags (includeSupportMetadata / includeInternalMetadata) ride the SAME
		// seam rather than adding a second one -- see injectIfEnabledElseStrip. A caller who
		// said nothing supplies callerSilent() and this line behaves exactly as it did before
		// the arguments existed.
		try {
			// A publication names its profile, so its release SBOM head's hash justifications are
			// written too (FDAW-14 3.5); a plain export passes null and writes none.
			supportInjectionService.injectIfEnabledElseStrip(mergedBom, org, null, exportMetadata, releaseUuid,
					profileName);
		} catch (Exception stripEx) {
			// Same posture as the download path: never fail a bom export over the add-on. But
			// unlike injection this failure is a security-control failure, so it is logged as
			// an error and the document is served WITHOUT our disclosure marker, which is the
			// honest signal that we did not vouch for it.
			log.error("Support strip/inject failed for release {} (org {}); serving unmarked: {}",
					releaseUuid, org, stripEx.getMessage(), stripEx);
			// The document stays UNMARKED, deliberately, as above -- but it is still SWEPT.
			// The sweep is the anti-spoofing control and the marker is a statement about it,
			// so an outage that costs us the statement must not also waive the control: this
			// catch is reached on a non-RuntimeException out of fact resolution on an ENABLED
			// org, and serving that document unswept would hand back an uploader's forged
			// reliza:support:* under our attribution. stripForgedProvenanceSilently is exactly
			// strip-without-marking, which is what the paragraph above asks for. The caller's
			// internal-metadata choice is a separate promise and survives the failure too.
			try {
				supportInjectionService.stripForgedProvenanceSilently(mergedBom);
				supportInjectionService.stripInternalIfDeclined(mergedBom, exportMetadata);
			} catch (Exception internalEx) {
				log.error("Internal-marker strip also failed for release {}: {}",
						releaseUuid, internalEx.getMessage(), internalEx);
			}
		}
		return mergedBom;
	}

	/**
	 * The vendored candidates ({@link VendoredIdentifier#candidate}, FDAW-98) of the release's merged document
	 * as rebom assembled it, no overlay applied, with the JSON export's default knobs (FDAW-15 3.7); a release
	 * without an SBOM has none. The document is the default export's merge, which lists a component release
	 * without an SBOM as a placeholder; it is not a publication's or an FDA package's merge, which leave such a
	 * release out. Public for the {@code releaseUnidentifiedComponents} fetcher (FDAW-50 F-3), which gates
	 * RELEASE READ on {@code rd} first.
	 */
	public List<JsonNode> keylessNodesOf(ReleaseData rd, WhoUpdated wu) throws RelizaException {
		JsonNode document = overlayFreeDocumentOf(rd, wu);
		if (null == document) return List.of();
		return OverlayBomInjector.overlayNodes(document).stream().map(n -> (JsonNode) n)
				.filter(VendoredIdentifier::candidate).toList();
	}

	/**
	 * FDAW-266 3.2.1: what the release's merged document states per row key, before the overlay seam, for the
	 * component editor's "In this release's SBOM" line: the same document as {@link #keylessNodesOf}, its nodes
	 * resolved to row keys as the overlay injector resolves them ({@code resolveSupportFactsForKeys},
	 * {@link OverlayBomInjector#rowKeyOf}). Empty for a release without an SBOM. The caller gates RELEASE READ
	 * on {@code rd} first.
	 */
	public Map<String, ComponentDocumentValues> documentValuesOf(ReleaseData rd, WhoUpdated wu) throws RelizaException {
		JsonNode document = overlayFreeDocumentOf(rd, wu);
		if (null == document) return Map.of();
		Map<String, ComponentSupportFacts> facts = supportInjectionService.resolveSupportFactsForKeys(
				SupportBomInjector.collectKeys(document), rd.getOrg());
		return ComponentDocumentValues.byRowKey(document, rd.getOrg(), OverlayBomInjector.rowKeyOf(facts));
	}

	/** The default export's merged document as rebom assembled it, no overlay applied; null without an SBOM. */
	private JsonNode overlayFreeDocumentOf(ReleaseData rd, WhoUpdated wu) throws RelizaException {
		Optional<UUID> releaseBomId = findReleaseBomId(rd.getUuid(), wu);
		if (releaseBomId.isEmpty()) return null;
		return rebomService.findBomByIdJson(releaseBomId.get(), rd.getOrg());
	}

	/**
	 * The merged bom exactly as rebom assembled it: not swept, not injected. Both readers of the
	 * merged document reach it through matchOrGenerateSingleBomForRelease and findBomByIdJson
	 * (the VDR by way of findReleaseBomId), so the merge itself cannot drift between them -- and
	 * neither inherits the other's treatment of support facts.
	 */
	JsonNode fetchMergedReleaseBom(UUID releaseUuid, Boolean tldOnly, Boolean ignoreDev, boolean excludeFileComponents,
			ArtifactBelongsTo belongsTo, BomStructureType structure, UUID org, WhoUpdated wu,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) throws RelizaException, JacksonException {
		UUID releaseBomId = getReleaseBomId(releaseUuid, tldOnly, ignoreDev, excludeFileComponents, belongsTo, structure, wu, excludeCoverageTypes);
		return rebomService.findBomByIdJson(releaseBomId, org);
	}

	/**
	 * The merged bom as the VDR reads it: the overlays applied, every node kept (FDAW-315), swept
	 * of the reserved namespaces and marked, NEVER injected, whatever the org's export-injection
	 * setting says.
	 *
	 * <p>THE VDR IS NOT ONE OF THE GATED EGRESSES. Until this seam existed it read the merged
	 * bom through the export's gate and then ran the sweep to undo the injection -- and the
	 * sweep cannot undo it. inject() owns the standard cdx:lifecycle:milestone:* keys on a
	 * component it attests: it deletes whatever the source bom declared there and writes the
	 * attested dates, or nothing when the attestation carries none. The sweep removes only
	 * the reliza:* namespaces. So on an org with injection ON the VDR's end-of-support dates
	 * were the attestation's, and a date the source bom declared could vanish; with it OFF
	 * they were the source's. A vulnerability disclosure report whose lifecycle dates track
	 * a setting about BOM exports is exactly what the previous arrangement claimed to
	 * prevent. Reading the un-injected bom is the only way to keep the two independent,
	 * because the rewrite is lossy.
	 *
	 * <p>The sweep still runs: an uploader's forged reliza:support:* would otherwise flow
	 * into VDR components, since cloneComponent copies properties wholesale.
	 *
	 * <p>Empty when nothing in the release's closure carries an SBOM: the VDR then lists
	 * minimal components, an ordinary answer rather than an error. A failed component release
	 * still throws MergedSbomUnavailableException (CHILD_MERGE_FAILED).
	 *
	 * <p>The overlays are applied as the export applies them (a MANUAL supplier, licence or
	 * description replaces the uploaded value, a RULE supplier fills only an empty one), in
	 * DevClassifiedMode.INCLUDE because the VDR lists DEV-classified components (FDAW-280). They
	 * write no lifecycle key and no reliza: property, so the reason above for not injecting still
	 * holds. A failed overlay read serves the document without them, as the export does.
	 */
	Optional<JsonNode> mergedBomForVdr(UUID releaseUuid, UUID org, WhoUpdated wu) throws RelizaException, JacksonException {
		Optional<UUID> releaseBomId = findReleaseBomId(releaseUuid, wu);
		if (releaseBomId.isEmpty()) return Optional.empty();
		JsonNode mergedBom = rebomService.findBomByIdJson(releaseBomId.get(), org);
		// FDAW-315: the overlays as the export applies them, every node kept (the VDR lists DEV-classified components,
		// FDAW-280); never the support injection (see above)
		try {
			supportInjectionService.applyOverlays(mergedBom, org, keys -> {}, DevClassifiedMode.INCLUDE);
		} catch (Exception overlayEx) {
			log.error("Overlays failed for the VDR of release {}; serving without them: {}", releaseUuid,
					overlayEx.getMessage(), overlayEx);
		}
		supportInjectionService.stripForgedProvenanceAndMark(mergedBom);
		// swept, never stamped: a copy on a component would pass into the VDR's and the VEX's clones (FDAW-74 3.3)
		SupportBomInjector.stampDisplayedVersion(mergedBom, null);
		return Optional.of(mergedBom);
	}
	
	/**
	 * As below, for a caller with no per-export metadata preference.
	 *
	 * <p>Called only from tests today -- the GraphQL mutation, and therefore the CLI and every
	 * API consumer, reaches the overload below and supplies {@code callerSilent()} itself when
	 * the arguments are omitted. Kept because "no preference" is the shape a new internal
	 * caller wants and because it keeps the pre-existing signature intact for the CE sync, not
	 * because anything in main uses it.
	 */
	public String exportReleaseSbom(UUID releaseUuid, Boolean tldOnly, Boolean ignoreDev, ArtifactBelongsTo belongsTo, BomStructureType structure, BomMediaType mediaType, UUID org, WhoUpdated wu, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) throws RelizaException, JacksonException{
		return exportReleaseSbom(releaseUuid, tldOnly, ignoreDev, false, belongsTo, structure, mediaType, org, wu,
				excludeCoverageTypes, ExportMetadataOptions.callerSilent());
	}

	/**
	 * The merged release BOM, in the requested media type, honouring the caller's per-export
	 * metadata flags.
	 *
	 * <p>THE FLAGS REACH THE JSON BRANCH AND ONLY THE JSON BRANCH, and that is not an omission.
	 * rebom renders CSV and EXCEL from a fixed column list (name, version, purl, license,
	 * author, contained in) that carries neither component properties nor document metadata, so there is
	 * nothing of ReARM's in those two encodings for either flag to add or remove -- the same
	 * boundary the strip comment below already records from the security side. The flags are
	 * still VALIDATED for them (see assertExportMetadataRequestable at the boundary): asking a
	 * CSV export to include support metadata an org has disabled is the same caller error
	 * whatever the encoding, and answering it differently per media type would be the more
	 * surprising behaviour. If rebom ever grows a properties-aware renderer, the flags have to
	 * be threaded into it there; SupportBomInjector's class javadoc records that boundary too.
	 *
	 * <p>The third member, the DEV-classified choice (FDAW-280), reaches every media type: CSV and
	 * EXCEL pass the classification step of the seam and, since FDAW-315, its overlay fill, and nothing
	 * else of it (no sweep, no injection) ({@link #renderTable}),
	 * so components the organization classified DEV are left out unless the caller asks to
	 * include them, and an EXCEL workbook says which on an About sheet.
	 */
	public String exportReleaseSbom(UUID releaseUuid, Boolean tldOnly, Boolean ignoreDev, boolean excludeFileComponents, ArtifactBelongsTo belongsTo, BomStructureType structure, BomMediaType mediaType, UUID org, WhoUpdated wu, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes, ExportMetadataOptions exportMetadata) throws RelizaException, JacksonException{
		String mergedBom = "";
		if (mediaType == BomMediaType.JSON){
			JsonNode mergedBomJsonNode = getReleaseSbomAsJsonNode(releaseUuid, tldOnly, ignoreDev, excludeFileComponents, belongsTo, structure, org, wu, excludeCoverageTypes, exportMetadata);
			// FDAW-361: FLAT (or none) serves every inventory component at the top level (metadata.component and its
			// parts stay as they are), after the seam (classification removes a Dev holder with its nested components
			// first) and before the signature, which covers the served bytes.
			liftIfFlat(mergedBomJsonNode, structure, "export", releaseUuid);
			// Last on the egress, after every edit of the tree: the signature covers the bytes served
			// (SCORE-33). The org is the exported release's, so only its key can sign.
			mergedBom = sbomExportSigningService.stampAndSign(mergedBomJsonNode, org, releaseUuid);
		} else if (mediaType == BomMediaType.CSV) {
			// Neither gated nor swept, and deliberately not pretending to be: rebom renders
			// CSV and EXCEL from a fixed column list (name, version, purl, license, author, contained in)
			// that carries no component properties, so nothing in the reserved namespaces
			// can reach them. That is a property of rebom's renderer, not a control applied
			// here -- a properties column added there reopens the hole with no change on
			// this side. Closing it for real needs a payload-based renderer in rebom.
			// Since FDAW-280 the classification step runs (renderTable): DEV-classified
			// components are left out unless the export asks to include them; since FDAW-315 the
			// overlay fill runs with it, so the licence column states an overlay licence as the JSON
			// export does. Since FDAW-416 every component at every depth, in pre-order, with the holders in a 7th column
			// 'contained in'.
			UUID releaseBomId = getReleaseBomId(releaseUuid, tldOnly, ignoreDev, excludeFileComponents, belongsTo, structure, wu, excludeCoverageTypes);
			mergedBom = renderTable(mediaType, releaseBomId, org, releaseUuid, exportMetadata);
		} else if (mediaType == BomMediaType.EXCEL) {
			UUID releaseBomId = getReleaseBomId(releaseUuid, tldOnly, ignoreDev, excludeFileComponents, belongsTo, structure, wu, excludeCoverageTypes);
			mergedBom = renderTable(mediaType, releaseBomId, org, releaseUuid, exportMetadata);
		}
		return mergedBom;
	}

	/**
	 * CSV and EXCEL through the classification step and the overlay fill (FDAW-280 3.4, FDAW-315). The merged JSON
	 * is read only when the step can change the file: when the organization holds an overlay row with a licence or a
	 * VENDORED row, or a row classified DEV unless the export is a CSV that includes the DEV components. The document
	 * is then classified and filled, and only when the table or workbook changes (the projection differs, CSV nodes
	 * left out, EXCEL any DEV count) is the projection sent to rebom's document renderers; every other case makes
	 * today's id call. A failed step serves every component with the uploaded licences: CSV, and EXCEL that includes the
	 * DEV components, by today's id call; EXCEL that leaves them out with {@link DevClassifiedNote#UNAVAILABLE} on its
	 * About sheet (FDAW-385 3.2). The table lists every component at every depth, in pre-order, with the holders in a
	 * 7th column 'contained in' (FDAW-416): the projection keeps the tree and each bom-ref ({@link TableProjection}).
	 */
	private String renderTable(BomMediaType mediaType, UUID releaseBomId, UUID org, UUID releaseUuid,
			ExportMetadataOptions exportMetadata) throws JacksonException {
		boolean csv = mediaType == BomMediaType.CSV;
		DevClassifiedMode mode = null != exportMetadata && exportMetadata.devClassifiedIncluded()
				? DevClassifiedMode.INCLUDE : DevClassifiedMode.LEAVE_OUT;
		boolean read = mayHaveTableValue(org, releaseUuid)
				|| (!(csv && DevClassifiedMode.INCLUDE == mode) && mayHaveDevClassified(org, releaseUuid));
		if (read) {
			JsonNode doc = rebomService.findBomByIdJson(releaseBomId, org);
			if (null != doc && doc.isObject()) {
				ObjectNode uploaded = TableProjection.of(doc);
				OverlayClassificationExclusion.DevClassified d = null;
				try {
					d = supportInjectionService.classifyAndFill(doc, org, mode);
				} catch (Exception tableEx) {
					log.error("Classification or overlays failed for the {} export of release {}; serving every "
							+ "component as uploaded: {}", mediaType, releaseUuid, tableEx.getMessage(), tableEx);
					if (!csv && DevClassifiedMode.LEAVE_OUT == mode) {
						return rebomService.renderExcel(uploaded, List.of(DevClassifiedNote.UNAVAILABLE));
					}
				}
				if (null != d) {
					ObjectNode projected = TableProjection.of(doc);
					boolean overlaid = !projected.equals(uploaded);
					if (csv && (overlaid || (DevClassifiedMode.LEAVE_OUT == mode && d.nodes() > 0))) {
						return rebomService.renderCsv(projected);
					}
					if (!csv && (overlaid || d.nodes() > 0)) {
						return rebomService.renderExcel(projected,
								d.nodes() > 0 ? List.of(DevClassifiedNote.of(d)) : List.of());
					}
				}
			}
		}
		return csv ? rebomService.findBomByIdCsv(releaseBomId, org) : rebomService.findBomByIdExcel(releaseBomId, org);
	}

	/** The table-value check of renderTable; a failure takes the read path (as mayHaveDevClassified). */
	private boolean mayHaveTableValue(UUID org, UUID releaseUuid) {
		try {
			return supportInjectionService.mayHaveTableValue(org);
		} catch (Exception existsEx) {
			log.warn("Overlay value check failed for release {}; reading the merged SBOM", releaseUuid, existsEx);
			return true;
		}
	}

	/** The existence check of renderTable; a failure takes the read-and-plan path (FDAW-280 3.4 step 1b). */
	private boolean mayHaveDevClassified(UUID org, UUID releaseUuid) {
		try {
			return supportInjectionService.mayHaveDevClassified(org);
		} catch (Exception existsEx) {
			log.warn("DEV classification check failed for release {}; reading the merged SBOM: {}", releaseUuid,
					existsEx.getMessage(), existsEx);
			return true;
		}
	}
	
	private boolean isArtifactExcludedByCoverageType(ArtifactData ad, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
		if (excludeCoverageTypes == null || excludeCoverageTypes.isEmpty() || ad.getTags() == null) return false;
		Set<String> excludeValues = excludeCoverageTypes.stream().map(Enum::name).collect(Collectors.toSet());
		return ad.getTags().stream()
			.anyMatch(t -> CommonVariables.ARTIFACT_COVERAGE_TYPE_TAG_KEY.equals(t.key()) && excludeValues.contains(t.value()));
	}

	/**
	 * The distinct ids of the SBOMs a release carries itself, under the requested belongsTo and
	 * coverage filters: deliverable, then source code entry, then release-level artifacts.
	 *
	 * <p>The deliverable source is read for a COMPONENT only. For a PRODUCT,
	 * getAllDeliverableDataFromRelease answers with the children's outbound deliverables, which
	 * the children's own merges already carry, so gathering them on the product would merge
	 * every deliverable bom twice.
	 */
	List<UUID> collectOwnBomIds(ReleaseData rd, ComponentType type, RebomOptions rebomMergeOptions,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
		return collectOwnBomIds(rd, type, sourcesOf(rebomMergeOptions.belongsTo()), excludeCoverageTypes);
	}

	/** The belongsTo filter as a set: null is all three sources, a value its singleton. */
	static Set<ArtifactBelongsTo> sourcesOf(ArtifactBelongsTo belongsTo) {
		return null == belongsTo
				? EnumSet.of(ArtifactBelongsTo.DELIVERABLE, ArtifactBelongsTo.SCE, ArtifactBelongsTo.RELEASE)
				: EnumSet.of(belongsTo);
	}

	/**
	 * As above, for any set of sources (task TEA-5: a TEA profile may name two of the three, which
	 * {@code RebomOptions.belongsTo} cannot hold).
	 */
	List<UUID> collectOwnBomIds(ReleaseData rd, ComponentType type, Set<ArtifactBelongsTo> sources,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
		return gatherOwnBomIds(rd, type, sources, excludeCoverageTypes).all();
	}

	/**
	 * A release's own SBOM ids ({@code all}, as {@link #collectOwnBomIds}) and, read in the same
	 * pass, the RELEASE block among them ({@code releaseAttached}): the ids a merge sends as
	 * {@code releaseRootIds} (SCORE-57 ADR-11, SCORE-62 ADR-2), empty when the sources leave the
	 * RELEASE block out. {@code attached}: the BOM ids of the base variant's outbound deliverables,
	 * then the SCE block, distinct, in gather order (SCORE-63 ADR-5); never an inbound deliverable's,
	 * which is in {@code all} only. {@code leftOut}: the BOM files of every block read that the merge
	 * leaves out for their spec version (task TPF-322), distinct by artifact, in gather order; their ids
	 * are in none of the three lists.
	 */
	record OwnBomIds(List<UUID> all, List<UUID> releaseAttached, List<UUID> attached, List<LeftOutBomFile> leftOut) {}

	/**
	 * A BOM file the merge leaves out because it does not read the file's spec version (task TPF-322): the
	 * artifact, its display identifier (member text: never logged) and its stored spec version.
	 */
	public record LeftOutBomFile(UUID artifact, String displayIdentifier, SpecVersion specVersion)
			implements Serializable {
		private static final long serialVersionUID = 1L;
	}

	/** {@link #collectOwnBomIds}, keeping the RELEASE block apart as well (SCORE-62 ADR-2, ADR-4). */
	OwnBomIds gatherOwnBomIds(ReleaseData rd, ComponentType type, Set<ArtifactBelongsTo> sources,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
		OwnBomArtifacts own = gatherOwnBomArtifacts(rd, type, sources, excludeCoverageTypes);
		return new OwnBomIds(idsOf(own.all()), idsOf(own.releaseAttached()), idsOf(own.attached()), own.leftOut());
	}

	private static List<UUID> idsOf(List<ArtifactData> artifacts) {
		return artifacts.stream().map(a -> a.getInternalBom().id()).toList();
	}

	/**
	 * {@link OwnBomIds} as the artifact rows the ids were read from (FDAW-30 3.5 step 6, F-11): each list
	 * distinct by internal BOM id, in gather order, exactly as the id lists.
	 */
	record OwnBomArtifacts(List<ArtifactData> all, List<ArtifactData> releaseAttached, List<ArtifactData> attached,
			List<LeftOutBomFile> leftOut) {}

	/** The one gather of a release's own SBOM artifacts, which {@link #gatherOwnBomIds} maps to ids. */
	OwnBomArtifacts gatherOwnBomArtifacts(ReleaseData rd, ComponentType type, Set<ArtifactBelongsTo> sources,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
		LinkedHashMap<UUID, ArtifactData> boms = new LinkedHashMap<>();
		// SCORE-63 ADR-5: the uploads attached to the release's own source code entry and to the
		// outbound deliverables of its base variant; never an inbound deliverable's
		LinkedHashMap<UUID, ArtifactData> attached = new LinkedHashMap<>();
		List<ArtifactData> releaseAttached = List.of();
		// TPF-322: one collector for the four reads, so a file read twice (the outbound deliverables are a
		// subset of the deliverables) is reported once
		Map<UUID, LeftOutBomFile> leftOut = new LinkedHashMap<>();

		if (type == ComponentType.COMPONENT && sources.contains(ArtifactBelongsTo.DELIVERABLE)) {
			List<DeliverableData> deliverables = getAllDeliverableDataFromRelease(rd);
			putAllByBomId(boms, bomArtifactsOf(rd, deliverables.stream()
					.map(d -> d.getArtifacts())
					.flatMap(x -> x.stream()), excludeCoverageTypes, leftOut));
			Set<UUID> outbound = Optional.ofNullable(variantService.getBaseVariantForRelease(rd))
					.map(VariantData::getOutboundDeliverables).orElse(Set.of());
			putAllByBomId(attached, bomArtifactsOf(rd, deliverables.stream()
					.filter(d -> outbound.contains(d.getUuid()))
					.map(d -> d.getArtifacts())
					.flatMap(x -> x.stream()), excludeCoverageTypes, leftOut));
		}

		if (sources.contains(ArtifactBelongsTo.SCE)) {
			// A dangling reference contributes nothing; ArtifactGatherService reports it.
			var sceData = null == rd.getSourceCodeEntry() ? Optional.<SourceCodeEntryData>empty()
					: getSourceCodeEntryService.getSourceCodeEntryData(rd.getSourceCodeEntry());
			if (sceData.isPresent()) {
				List<ArtifactData> sceArtifacts = bomArtifactsOf(rd, sceData.get().getArtifacts().stream()
						.filter(scea -> rd.getComponent().equals(scea.componentUuid()))
						.map(scea -> scea.artifactUuid()), excludeCoverageTypes, leftOut);
				putAllByBomId(boms, sceArtifacts);
				putAllByBomId(attached, sceArtifacts);
			}
		}

		if (sources.contains(ArtifactBelongsTo.RELEASE)) {
			releaseAttached = bomArtifactsOf(rd, rd.getArtifacts().stream(), excludeCoverageTypes, leftOut);
			putAllByBomId(boms, releaseAttached);
		}
		return new OwnBomArtifacts(new ArrayList<>(boms.values()), releaseAttached, new ArrayList<>(attached.values()),
				new ArrayList<>(leftOut.values()));
	}

	/** Adds each row under its internal BOM id unless the id is already there: first in gather order wins. */
	private static void putAllByBomId(Map<UUID, ArtifactData> into, List<ArtifactData> artifacts) {
		artifacts.forEach(a -> into.putIfAbsent(a.getInternalBom().id(), a));
	}

	/**
	 * The release's own SBOM artifacts the publication merge reads (FDAW-30 3.5 step 6, F-11): the
	 * release's component type picks the gather as the merge does, and null or empty {@code requestedSources}
	 * means all three sources, as {@link #generateMergedBomForPublication} reads them.
	 */
	public List<ArtifactData> ownBomArtifactsOf(ReleaseData rd, Set<ArtifactBelongsTo> requestedSources,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
		ComponentType type = getComponentService.getComponentData(rd.getComponent())
				.map(cd -> cd.getType() == ComponentType.COMPONENT ? ComponentType.COMPONENT : ComponentType.PRODUCT)
				.orElse(ComponentType.PRODUCT);
		Set<ArtifactBelongsTo> sources = null == requestedSources || requestedSources.isEmpty() ? sourcesOf(null)
				: requestedSources;
		return gatherOwnBomArtifacts(rd, type, sources, excludeCoverageTypes).all();
	}

	/**
	 * The inventory artifacts with an internal BOM, distinct by that BOM's id. A SYNTHETIC internal BOM
	 * (a document ReARM generated, which belongs in {@code ReleaseData.syntheticArtifacts} only) is never
	 * a merge source: should one sit in an inventory list, it is dropped with a WARN rather than merged
	 * into its own successor. A BOM file of a spec version the merge does not read
	 * ({@link SbomMergeReadability}, task TPF-322) is left out last, after the coverage filter and
	 * the synthetic rule, and added to {@code leftOut}, keyed by artifact.
	 */
	private List<ArtifactData> bomArtifactsOf(ReleaseData rd, Stream<UUID> artifactUuids,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes, Map<UUID, LeftOutBomFile> leftOut) {
		Set<UUID> ids = new HashSet<>();
		return artifactUuids
				.map(a -> artifactService.getArtifactData(a))
				.filter(art -> art.isPresent() && null != art.get().getInternalBom())
				.filter(art -> !isSyntheticInInventory(rd, art.get()))
				.filter(art -> !isArtifactExcludedByCoverageType(art.get(), excludeCoverageTypes))
				.filter(art -> keptForMerge(art.get(), leftOut))
				.map(Optional::get)
				.filter(a -> ids.add(a.getInternalBom().id()))
				.toList();
	}

	/**
	 * Whether the merge reads {@code ad} (task TPF-322): true unless {@link SbomMergeReadability#useOf} says
	 * LEFT_OUT_SPEC_VERSION, in which case the file is recorded in {@code leftOut} and false is answered.
	 */
	private static boolean keptForMerge(ArtifactData ad, Map<UUID, LeftOutBomFile> leftOut) {
		if (SbomMergeUse.LEFT_OUT_SPEC_VERSION != SbomMergeReadability.useOf(ad)) return true;
		leftOut.putIfAbsent(ad.getUuid(), new LeftOutBomFile(ad.getUuid(), ad.getDisplayIdentifier(), ad.getSpecVersion()));
		return false;
	}

	/**
	 * One INFO line per generated merge that left BOM files out for their spec version (task TPF-322): the
	 * release, the count, and per file the artifact uuid and the version constant. No display identifier: it is
	 * member text.
	 */
	private static void logLeftOut(ReleaseData rd, List<LeftOutBomFile> leftOut) {
		if (leftOut.isEmpty()) return;
		log.info("merged SBOM of release {}: {} BOM files left out because the merge does not read their spec version: {}",
				rd.getUuid(), leftOut.size(), leftOut.stream().map(f -> f.artifact() + " " + f.specVersion())
						.collect(Collectors.joining(", ")));
	}

	private static boolean isSyntheticInInventory(ReleaseData rd, ArtifactData ad) {
		if (null == ad.getInternalBom() || ad.getInternalBom().belongsTo() != ArtifactBelongsTo.SYNTHETIC) return false;
		log.warn("[SYNTHETIC-IN-INVENTORY] release {} lists synthetic artifact {} as inventory; it is not a merge source",
				rd.getUuid(), ad.getUuid());
		return true;
	}

	/**
	 * Whether a request leaves some coverage types out. A filtered merge is neither matched
	 * against nor stored as a {@link ReleaseBom} row, whose key carries no filter (SCORE-15 ADR-10).
	 */
	private static boolean hasCoverageFilter(List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
		return null != excludeCoverageTypes && !excludeCoverageTypes.isEmpty();
	}

	/**
	 * Whether {@code rd} is a release of a PRODUCT component, by its component's type; not
	 * {@link #isProductRelease(MetricsComputeCandidate)}, which guesses from parent releases for the
	 * metrics drain.
	 */
	private boolean isOfProductComponent(ReleaseData rd) {
		return getComponentService.getComponentData(rd.getComponent())
				.map(cd -> cd.getType() == ComponentType.PRODUCT).orElse(false);
	}

	/**
	 * FDAW-465: the purl of the root a merge of {@code rd} writes (purl and bom-ref), and of the root rebom stores for the
	 * release SBOM identity (ReleaseSbomService.ensureVersion): the release's preferred purl with the S10 credential
	 * removed by UrlCredentials.stripPurl, as rebom removes it from every input; null without one.
	 */
	static String mergedRootPurlOf(ReleaseData rd) {
		return SidPurlUtils.pickPreferredPurl(rd.getIdentifiers()).map(RearmIdentifier::getIdValue)
				.map(UrlCredentials::stripPurl).orElse(null);
	}

	private Optional<UUID> generateComponentReleaseBomForConfig(ReleaseData rd, ComponentData pd,
			RebomOptions rebomMergeOptions, ReleaseNodeFacts facts, WhoUpdated wu,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			Set<ArtifactBelongsTo> sourceFilter, MergeContext ctx) throws RelizaException {
		OwnBomIds own = gatherOwnBomIds(rd, ComponentType.COMPONENT, effectiveSources(rebomMergeOptions, sourceFilter),
				excludeCoverageTypes);
		List<UUID> bomIds = own.all();
		log.debug("RGDEBUG: generateComponentReleaseBomForConfig bomIds: {}", bomIds);
		logLeftOut(rd, own.leftOut());
		if (bomIds.isEmpty()) return Optional.empty();
		OrganizationData od = getOrganizationService.getOrganizationData(rd.getOrg()).get();
		String purl = mergedRootPurlOf(rd);
		var rebomOptions = new RebomOptions(pd.getName(), od.getName(), rd.getVersion(), rebomMergeOptions.belongsTo(), rebomMergeOptions.hash(), rebomMergeOptions.tldOnly(), rebomMergeOptions.ignoreDev(), rebomMergeOptions.excludeFileComponents(), rebomMergeOptions.structure(), rebomMergeOptions.notes(), StripBom.TRUE,"", "", purl, RootComponentMergeMode.FLATTEN_UNDER_NEW_ROOT)
				.withMergeVersion(MERGE_VERSION)
				.withKeepPasses(rebomMergeOptions.keepExcludedScope(), rebomMergeOptions.keepPersonalData(),
						rebomMergeOptions.keepLocalPaths())
				.withReleaseNode(facts)
				// SCORE-57 ADR-11: the release's own RELEASE-attached uploads, whose roots rebom
				// folds into the merged root; none when the effective sources leave RELEASE out.
				.withReleaseRootIds(own.releaseAttached())
				// SCORE-63 ADR-5: the uploads attached to the release's own source code entry and to
				// its base variant's outbound deliverables, whose roots rebom fills with the declared
				// licence where the upload wrote none; never an inbound deliverable's.
				.withAttachedRootIds(own.attached());
		UUID rebomId = rebomService.mergeAndStoreBoms(bomIds, rebomOptions, od.getUuid());
		// A coverage-filtered merge is never stored: its row would carry the unfiltered options and
		// be served to the next plain request (SCORE-15 ADR-10); nor is a set-filtered one (TEA-5).
		if (cacheable(sourceFilter) && !hasCoverageFilter(excludeCoverageTypes)) {
			addRebom(rd, storedRow(rebomId, rebomMergeOptions, facts), wu, ctx);
		}
		return Optional.of(rebomId);
	}

	/**
	 * The sources a merge gathers: the set filter when one is given (task TEA-5), else the
	 * single-value {@code belongsTo} of the options as today.
	 */
	private static Set<ArtifactBelongsTo> effectiveSources(RebomOptions rebomMergeOptions, Set<ArtifactBelongsTo> sourceFilter) {
		return effectiveSources(rebomMergeOptions.belongsTo(), sourceFilter);
	}

	private static Set<ArtifactBelongsTo> effectiveSources(ArtifactBelongsTo belongsTo, Set<ArtifactBelongsTo> sourceFilter) {
		return null == sourceFilter || sourceFilter.isEmpty() ? sourcesOf(belongsTo) : sourceFilter;
	}

	/**
	 * Whether a merge may be matched against and written to release_reboms: not under a set filter,
	 * a configuration the cache key ({@code RebomOptions.belongsTo}) cannot name, so nothing is
	 * matched or cached that the key would misname.
	 */
	private static boolean cacheable(Set<ArtifactBelongsTo> sourceFilter) {
		return null == sourceFilter || sourceFilter.isEmpty();
	}

	/**
	 * A product's merged SBOM: its own SBOM artifacts followed by every component release's
	 * merged bom, merged under the product as root and cached like a component's -- even with a
	 * single input, so the served document is always named after the product and carries the
	 * product's release facts on its root (TEA-1; MERGE_VERSION 9).
	 *
	 * <p>No partial document: when any component release fails, nothing is merged or cached
	 * for the product and the failure names each failing child. A merged SBOM that silently
	 * omits a component is indistinguishable from a complete one. The one carve-out is a cycle in
	 * the stored release graph (SCORE-15 ADR-12): the entry met again is left out and the merges
	 * around it complete, else a cyclic graph would fail the product permanently.
	 *
	 * <p>A component release without an SBOM is listed as a placeholder (SCORE-15 ADR-1), or, under
	 * {@link MissingSbomMode#OMIT} (the TEA publication path, TEA-15), left out and recorded in
	 * {@code ctx.omitted}.
	 */
	private Optional<UUID> generateProductReleaseBomForConfig(ReleaseData rd, ComponentData pd,
			RebomOptions rebomMergeOptions, ReleaseNodeFacts facts, Boolean forced, UUID componentFilter, WhoUpdated wu,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			Set<ArtifactBelongsTo> sourceFilter, MergeContext ctx) throws RelizaException {
		// Met again while it is being unwound higher on this stack: only a cycle in the stored
		// release graph does that. That one entry is skipped, not listed as a placeholder, and the
		// merges around it complete (SCORE-15 ADR-12).
		if (!ctx.inProgress.add(rd.getUuid())) {
			log.error("Release graph cycle: release {} is met again while merging release {} (stack {}); left out of that merge",
					rd.getUuid(), ctx.inProgress.getLast(), ctx.inProgress);
			throw new ReleaseGraphCycleException(rd.getUuid(), ctx.inProgress.getLast());
		}
		try {
			OwnBomIds own = gatherOwnBomIds(rd, ComponentType.PRODUCT, effectiveSources(rebomMergeOptions, sourceFilter),
					excludeCoverageTypes);
			List<UUID> ownIds = own.all();
			logLeftOut(rd, own.leftOut());
			// TODO:
			// we don't need full unwind here, 
			// let's say at a level there's a product and a component release then
			// - we would want a merged product bom at the same level with a component release
			// - so this function should be responsible for recursive unwidning instead of relying upon unwindReleaseDeps ... 
			// alternate for full unwinding?
			Set<ReleaseData> morerds = sharedReleaseService.unwindReleaseDependencies(rd);
			List<ChildBomOutcome> children = resolveChildBoms(rd, morerds, rebomMergeOptions, forced,
					componentFilter, wu, excludeCoverageTypes, sourceFilter, ctx);
			if (children.stream().anyMatch(c -> c.status() == ChildBomStatus.FAILED)) {
				throw MergedSbomUnavailableException.childMergeFailed(rd, pd, children);
			}
			// The releases that yield no BOM are listed in the merge, not dropped (SCORE-15 ADR-1),
			// except on the TEA publication path, which leaves them out (TEA-15).
			List<MissingSbomComponent> missing = new ArrayList<>();
			if (rebomMergeOptions.effectiveMissingSbomMode() == MissingSbomMode.PLACEHOLDER) {
				for (ReleaseData r : morerds) {
					boolean noSbom = children.stream().anyMatch(c -> c.release().equals(r.getUuid())
							&& c.status() == ChildBomStatus.NO_SBOM);
					if (noSbom) {
						missing.add(buildMissingSbomComponent(r,
								missingSbomReason(r, rebomMergeOptions.belongsTo(), excludeCoverageTypes)));
					}
				}
				// The unwound set has no stable order; the stored merge must not depend on it.
				missing.sort(Comparator.comparing(MissingSbomComponent::releaseUuid));
			} else {
				// TEA-15: the publication leaves them out; its caller reports them (ctx.omitted).
				children.stream().filter(c -> c.status() == ChildBomStatus.NO_SBOM).forEach(ctx.omitted::add);
			}
			LinkedHashSet<UUID> inputs = new LinkedHashSet<>(ownIds);
			children.stream().filter(c -> c.status() == ChildBomStatus.MERGED)
					.forEach(c -> inputs.add(c.rebomId()));
			log.debug("product merge inputs for release {}: own {}, children {}", rd.getUuid(), ownIds,
					children.stream().filter(c -> c.status() == ChildBomStatus.MERGED).map(ChildBomOutcome::rebomId).toList());
			// No BOM at all still fails, whatever is missing.
			if (inputs.isEmpty()) return Optional.empty();
			var od = getOrganizationService.getOrganizationData(rd.getOrg()).get();
			String purl = mergedRootPurlOf(rd);
			var rebomOptions = new RebomOptions(pd.getName(), od.getName(), rd.getVersion(),  rebomMergeOptions.belongsTo(), rebomMergeOptions.hash(), rebomMergeOptions.tldOnly(), rebomMergeOptions.ignoreDev(), rebomMergeOptions.excludeFileComponents(), rebomMergeOptions.structure(), rebomMergeOptions.notes(), StripBom.TRUE, "", "", purl, RootComponentMergeMode.PRESERVE_UNDER_NEW_ROOT)
					.withMergeVersion(MERGE_VERSION)
					.withKeepPasses(rebomMergeOptions.keepExcludedScope(), rebomMergeOptions.keepPersonalData(),
							rebomMergeOptions.keepLocalPaths())
					.withMissingSbomComponents(missing)
					.withReleaseNode(facts)
					// SCORE-57 ADR-11, SCORE-62 ADR-3: the product's own RELEASE-attached uploads (TEA-1
					// inputs), whose roots rebom folds into the product root; never a component row or
					// an SCE upload.
					.withReleaseRootIds(own.releaseAttached())
					// SCORE-63 ADR-5, ADR-6: the product's own SCE-attached uploads (a product gathers
					// no deliverable block), whose roots rebom fills with the product's declared
					// licence where the upload wrote none; never a component row.
					.withAttachedRootIds(own.attached());
			UUID rebomId = rebomService.mergeAndStoreBoms(new ArrayList<>(inputs), rebomOptions, od.getUuid());
			// Never stored when filtered, as at component level (SCORE-15 ADR-10; TEA-5).
			if (cacheable(sourceFilter) && !hasCoverageFilter(excludeCoverageTypes)) {
				addRebom(rd, storedRow(rebomId, rebomMergeOptions, facts), wu, ctx);
			}
			return Optional.of(rebomId);
		} finally {
			ctx.inProgress.remove(rd.getUuid());
		}
	}

	/**
	 * One outcome per component release of a product, in unwind order: MERGED with its merged
	 * bom, NO_SBOM when it has nothing to merge, SKIPPED_CYCLE when it closes a cycle in the stored
	 * release graph, FAILED with the reason. Only RelizaException is caught: rebom refusals and
	 * transport failures arrive as one, and so does a nested product's own
	 * MergedSbomUnavailableException, whose message then names the grandchild.
	 */
	private List<ChildBomOutcome> resolveChildBoms(ReleaseData product, Set<ReleaseData> children,
			RebomOptions rebomMergeOptions, Boolean forced, UUID componentFilter, WhoUpdated wu,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes, Set<ArtifactBelongsTo> sourceFilter,
			MergeContext ctx) {
		List<ChildBomOutcome> outcomes = new ArrayList<>();
		for (ReleaseData r : children) {
			// A forced rebuild forces the changed release and every bundled product, so a stale
			// nested product row is never merged into a fresh outer one; other component releases
			// are served from their rows (SCORE-15 ADR-11).
			boolean forceComponent = forced && componentFilter != null
					&& (r.getUuid().equals(componentFilter) || isOfProductComponent(r));
			String name = componentNameOf(r);
			try {
				Optional<UUID> childBom = matchOrGenerateSingleBomForRelease(r, rebomMergeOptions, forceComponent,
						componentFilter, wu, excludeCoverageTypes, sourceFilter, ctx);
				outcomes.add(childBom.isPresent()
						? new ChildBomOutcome(r.getUuid(), name, r.getVersion(), ChildBomStatus.MERGED, childBom.get(), null)
						: new ChildBomOutcome(r.getUuid(), name, r.getVersion(), ChildBomStatus.NO_SBOM, null, null));
			} catch (ReleaseGraphCycleException e) {
				outcomes.add(new ChildBomOutcome(r.getUuid(), name, r.getVersion(), ChildBomStatus.SKIPPED_CYCLE, null,
						"release graph cycle, met while merging " + e.metWhileMerging()));
			} catch (RelizaException e) {
				log.error("merged SBOM of product release {}: component release {} ({} {}) failed: {}",
						product.getUuid(), r.getUuid(), name, r.getVersion(), e.getMessage(), e);
				outcomes.add(new ChildBomOutcome(r.getUuid(), name, r.getVersion(), ChildBomStatus.FAILED, null, e.getMessage()));
			}
		}
		return outcomes;
	}

	private String componentNameOf(ReleaseData rd) {
		return getComponentService.getComponentData(rd.getComponent())
				.map(ComponentData::getName)
				.orElse(String.valueOf(rd.getComponent()));
	}

	/**
	 * What getReleaseBomId names when nothing was found: for a PRODUCT each component release,
	 * all of them NO_SBOM (a FAILED one would have thrown already); for a COMPONENT nothing, the
	 * message names the release itself. Runs on the failure path only.
	 */
	private List<ChildBomOutcome> describeMissingSboms(ReleaseData rd, ComponentData cd) {
		if (cd.getType() != ComponentType.PRODUCT) return List.of();
		return sharedReleaseService.unwindReleaseDependencies(rd).stream()
				.map(r -> new ChildBomOutcome(r.getUuid(), componentNameOf(r), r.getVersion(),
						ChildBomStatus.NO_SBOM, null, null))
				.toList();
	}

	/**
	 * What one reconcile, or one export request, has merged so far (SCORE-15 ADR-12): the result of
	 * every generation by (release, options, coverage filter, source filter), and the product
	 * releases being unwound on the current call stack, innermost last, and the component releases
	 * without an SBOM an OMIT merge left out (TEA-15). Passed as a parameter, never held in a field:
	 * the reconcile is async and exports run concurrently. Package-private so the reconcile tests can
	 * name it in an override.
	 */
	static final class MergeContext {
		private final Map<MergeKey, Optional<UUID>> done = new HashMap<>();
		private final SequencedSet<UUID> inProgress = new LinkedHashSet<>();
		final List<ChildBomOutcome> omitted = new ArrayList<>();
		/**
		 * Each release's stored rows as this request first read them, with the record's revision, or
		 * as this request's last successful write left them: every store is conditioned on it
		 * (SCORE-71 ADR-11).
		 */
		final Map<UUID, ReleaseRebomService.RowsRead> seen = new HashMap<>();
	}

	/**
	 * The merged-BOM row stored for a merge requested with {@code rebomMergeOptions}: the request
	 * options under {@link #MERGE_VERSION}, keyed by the release node {@code facts} the merge was
	 * built with (SCORE-39 ADR-5).
	 */
	private static ReleaseBom storedRow(UUID rebomId, RebomOptions rebomMergeOptions, ReleaseNodeFacts facts) {
		return new ReleaseBom(rebomId, rebomMergeOptions.withMergeVersion(MERGE_VERSION)
				.withReleaseNodeFactsKey(ReleaseNodeFacts.key(facts)));
	}

	/**
	 * A merge within one {@link MergeContext}. No filter and an empty one are the same request, and
	 * so are options that differ only in the merge version or the release node facts key of the row
	 * they came from: every merge is built and stored under {@link #MERGE_VERSION} and the current
	 * facts, so a reconcile meeting a product's older rows next to its current ones merges once. A
	 * two-source publication merge (TEA-5) is a different request from the single-source merge of
	 * the same release, and an OMIT merge from the placeholder merge of the same knobs (TEA-15): the
	 * mode is normalised, so a row without it and PLACEHOLDER written out are one request.
	 */
	private record MergeKey(UUID release, RebomOptions options, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			Set<ArtifactBelongsTo> sourceFilter) {
		static MergeKey of(ReleaseData rd, RebomOptions options, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
				Set<ArtifactBelongsTo> sourceFilter) {
			return new MergeKey(rd.getUuid(), options.withMergeVersion(MERGE_VERSION).withReleaseNodeFactsKey(null)
					.withMissingSbomMode(options.effectiveMissingSbomMode()),
					hasCoverageFilter(excludeCoverageTypes) ? excludeCoverageTypes : List.of(),
					null == sourceFilter || sourceFilter.isEmpty() ? Set.of() : Set.copyOf(sourceFilter));
		}
	}

	// TODO shouldn't be called as get as it may mutate data
	// returns a single rebomId if present or recursively gather, merge and save as a single bom to return a single rebomId
	private Optional<UUID> matchOrGenerateSingleBomForRelease(ReleaseData rd, RebomOptions rebomMergeOptions, WhoUpdated wu, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) throws RelizaException {
		return matchOrGenerateSingleBomForRelease(rd, rebomMergeOptions, false, null, wu, excludeCoverageTypes, null, new MergeContext());
	}

	/**
	 * As below, in a fresh {@link MergeContext}, with a set of sources (task TEA-5): null or empty is
	 * the single-value filter of {@code rebomMergeOptions.belongsTo()} as today; a set is gathered as
	 * given and is neither matched against nor written to the release_reboms cache.
	 */
	Optional<UUID> matchOrGenerateSingleBomForRelease(ReleaseData rd, RebomOptions rebomMergeOptions, Boolean forced,
			UUID componentFilter, WhoUpdated wu, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			Set<ArtifactBelongsTo> sourceFilter) throws RelizaException {
		return matchOrGenerateSingleBomForRelease(rd, rebomMergeOptions, forced, componentFilter, wu, excludeCoverageTypes,
				sourceFilter, new MergeContext());
	}

	// Package-private, not private, so the reconcile tests can record the calls without a database
	// and a live rebom.
	Optional<UUID> matchOrGenerateSingleBomForRelease(ReleaseData rd, RebomOptions rebomMergeOptions, Boolean forced,
			UUID componentFilter, WhoUpdated wu, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			Set<ArtifactBelongsTo> sourceFilter, MergeContext ctx) throws RelizaException {
		boolean hasExcludeCoverageTypes = hasCoverageFilter(excludeCoverageTypes);
		// Read freshly with the record's revision, never through the persistence context; the first
		// read of a release in a request is the one its stores are conditioned on (SCORE-71 ADR-11).
		List<ReleaseBom> reboms = List.of();
		if (cacheable(sourceFilter)) {
			ReleaseRebomService.RowsRead read = releaseRebomService.readRows(rd);
			ctx.seen.putIfAbsent(rd.getUuid(), read);
			reboms = read.rows();
		}
		// What the merge would say about rd's own node, and its key: a stored row serves only the
		// facts it was built with (SCORE-39 ADR-5). Computed once and handed to the generation.
		ReleaseNodeFacts facts = releaseNodeFacts(rd);
		String factsKey = ReleaseNodeFacts.key(facts);
		// match with request
		ReleaseBom matchedBom = hasExcludeCoverageTypes ? null : reboms.stream()
			.filter(rb -> null != rb.rebomMergeOptions()
			    && Objects.equals(rb.rebomMergeOptions().belongsTo(), rebomMergeOptions.belongsTo()) 
			    && Objects.equals(rb.rebomMergeOptions().tldOnly(), rebomMergeOptions.tldOnly())
			    && Objects.equals(rb.rebomMergeOptions().ignoreDev(), rebomMergeOptions.ignoreDev())
			    && Objects.equals(rb.rebomMergeOptions().structure(), rebomMergeOptions.structure())
			    // Normalised: rows stored before the option existed carry null and keep serving
			    // the unticked request; a ticked one only ever matches a row stored ticked.
			    && Boolean.TRUE.equals(rb.rebomMergeOptions().excludeFileComponents())
			    		== Boolean.TRUE.equals(rebomMergeOptions.excludeFileComponents())
			    // The keep switches, normalised the same way (FDAW-19): a request that keeps a pass
			    // only matches a row stored keeping it, and rows stored before them serve one that keeps none.
			    && Boolean.TRUE.equals(rb.rebomMergeOptions().keepExcludedScope())
			    		== Boolean.TRUE.equals(rebomMergeOptions.keepExcludedScope())
			    && Boolean.TRUE.equals(rb.rebomMergeOptions().keepPersonalData())
			    		== Boolean.TRUE.equals(rebomMergeOptions.keepPersonalData())
			    && Boolean.TRUE.equals(rb.rebomMergeOptions().keepLocalPaths())
			    		== Boolean.TRUE.equals(rebomMergeOptions.keepLocalPaths())
			    // A placeholder row never serves the TEA publication, nor an OMIT row an export
			    // (TEA-15); a row stored before the mode existed reads as PLACEHOLDER.
			    && rb.rebomMergeOptions().effectiveMissingSbomMode() == rebomMergeOptions.effectiveMissingSbomMode()
			    // Rows merged under older rules (null) never match, so they are rebuilt once.
			    && Objects.equals(rb.rebomMergeOptions().mergeVersion(), MERGE_VERSION)
			    // Nor do rows built with other facts (a changed declared licence, supplier or
			    // hashes), or before the key existed (null).
			    && Objects.equals(rb.rebomMergeOptions().releaseNodeFactsKey(), factsKey)
			).findFirst().orElse(null);

		// What this reconcile or request already produced is not produced again: always on a forced
		// call, and on an unforced one where no row serves it, as for a coverage-filtered merge,
		// which is never stored (SCORE-15 ADR-12).
		MergeKey key = MergeKey.of(rd, rebomMergeOptions, excludeCoverageTypes, sourceFilter);
		if ((forced || null == matchedBom) && ctx.done.containsKey(key)) {
			return ctx.done.get(key);
		}
		if (null != matchedBom && !forced) return Optional.of(matchedBom.rebomId());

		ComponentData pd = getComponentService.getComponentData(rd.getComponent())
				.orElseThrow(() -> new RelizaException("component " + rd.getComponent()
						+ " of release " + rd.getUuid() + " not found"));
		Optional<UUID> result;
		if (pd.getType().equals(ComponentType.COMPONENT)) {
			result = generateComponentReleaseBomForConfig(rd, pd, rebomMergeOptions, facts, wu, excludeCoverageTypes, sourceFilter, ctx);
		} else {
			result = generateProductReleaseBomForConfig(rd, pd, rebomMergeOptions, facts, forced, componentFilter, wu,
					excludeCoverageTypes, sourceFilter, ctx);
		}
		// Recorded forced or not, and when nothing came out: a release met again under the same
		// options is not unwound or merged a second time (SCORE-15 ADR-12).
		ctx.done.put(key, result);
		// A merge that found nothing leaves no row of its request behind (SCORE-71 ADR-5). Gated as
		// the store is: a set-filtered or coverage-filtered request is never stored, so it drops none.
		if (result.isEmpty() && cacheable(sourceFilter) && !hasExcludeCoverageTypes) {
			dropRows(rd, rebomMergeOptions, wu, ctx);
		}
		return result;
	}

	/**
	 * Drops the release's stored row of {@code request} (SCORE-71 ADR-5): re-reads the rows and
	 * writes only when one goes, conditioned on the revision the request saw (ADR-11).
	 */
	private void dropRows(ReleaseData rd, RebomOptions request, WhoUpdated wu, MergeContext ctx) {
		ReleaseRebomService.RowsRead seen = ctx.seen.computeIfAbsent(rd.getUuid(), k -> releaseRebomService.readRows(rd));
		List<ReleaseBom> current = seen.rows();
		List<ReleaseBom> kept = current.stream()
				.filter(row -> !ReleaseBom.sameRequest(row.rebomMergeOptions(), request))
				.toList();
		if (kept.size() != current.size()) {
			log.info("merged SBOM rows of release {} for {} dropped: the merge found nothing to merge", rd.getUuid(), request);
			releaseRebomService.storeRowsIfUnchanged(rd, kept, seen, wu)
					.ifPresent(next -> ctx.seen.put(rd.getUuid(), next));
		}
	}
	
	/**
	 * Why {@code rd} yields no BOM to its product's merge (SCORE-15 ADR-2): it has BOM artifacts
	 * of the requested kind and the coverage filter left every one out, or it has none. A product
	 * release is judged by the component releases it unwinds to.
	 */
	MissingSbomReason missingSbomReason(ReleaseData rd, ArtifactBelongsTo typeFilter,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
		if (!hasCoverageFilter(excludeCoverageTypes)) return MissingSbomReason.NO_SBOM_ARTIFACT;
		ComponentData cd = getComponentService.getComponentData(rd.getComponent()).orElseThrow();
		Collection<ReleaseData> judged = cd.getType() == ComponentType.PRODUCT
				? sharedReleaseService.unwindReleaseDependencies(rd) : List.of(rd);
		boolean hasBomArtifacts = judged.stream()
				.anyMatch(r -> !collectOwnBomIds(r, ComponentType.COMPONENT, sourcesOf(typeFilter), null).isEmpty());
		return hasBomArtifacts ? MissingSbomReason.COVERAGE_EXCLUDED : MissingSbomReason.NO_SBOM_ARTIFACT;
	}

	/**
	 * What rebom needs to list {@code rd}, a release of a product that yields no BOM, as a
	 * component of the product's merged BOM (SCORE-15 ADR-2); rebom makes its bom-ref
	 * {@code urn:rearm:release:<release uuid>}. The purl is the release's preferred
	 * one and null when it records none: never made up, since a placeholder purl would claim an
	 * identifier ReARM does not hold. The type is ReARM's closest CycloneDX type: a product or a
	 * Helm chart is an application, a release identified by an OCI or Docker purl a container,
	 * anything else a library. The supplier is as SbomSupplierNames names it (the component's
	 * supplier name, else the organization for its own component, else none), the hashes are those
	 * of its one shipped deliverable (SCORE-30 ADR-2, ADR-3, ADR-11), null when none, and the
	 * licence is the one DeclaredLicenses resolves (SCORE-39 ADR-3), null when none. {@code group}
	 * stays the organization's name either way.
	 */
	MissingSbomComponent buildMissingSbomComponent(ReleaseData rd, MissingSbomReason reason) {
		ComponentData cd = getComponentService.getComponentData(rd.getComponent()).orElseThrow();
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(rd.getOrg());
		String orgName = od.map(OrganizationData::getName).orElse(null);
		String purl = SidPurlUtils.pickPreferredPurl(rd.getIdentifiers())
				.map(RearmIdentifier::getIdValue).orElse(null);
		List<BomHash> hashes = releaseNodeHashes(rd);
		DeclaredLicense license = DeclaredLicenses.forRelease(od.orElse(null), cd, rd);
		return new MissingSbomComponent(rd.getUuid().toString(), cd.getName(), rd.getVersion(),
				missingSbomComponentType(cd, purl), SbomSupplierNames.forRelease(od.orElse(null), cd), orgName, purl,
				hashes.isEmpty() ? null : hashes, null == license ? null : license.expression(),
				null == license ? null : license.url(), reason);
	}

	/**
	 * What ReARM holds about {@code rd} for the node that describes it in a merged BOM (SCORE-30
	 * ADR-1, ADR-2, ADR-7; SCORE-39 ADR-3): its supplier as SbomSupplierNames names it, the digests
	 * of its one shipped deliverable, and the licence DeclaredLicenses resolves for it.
	 */
	ReleaseNodeFacts releaseNodeFacts(ReleaseData rd) {
		OrganizationData od = getOrganizationService.getOrganizationData(rd.getOrg()).orElse(null);
		ComponentData cd = getComponentService.getComponentData(rd.getComponent()).orElse(null);
		DeclaredLicense license = DeclaredLicenses.forRelease(od, cd, rd);
		return new ReleaseNodeFacts(SbomSupplierNames.forRelease(od, cd), releaseNodeHashes(rd),
				null == license ? null : license.expression(), null == license ? null : license.url());
	}

	/**
	 * The hashes of the node that describes {@code rd} (SCORE-30 ADR-3, ADR-11): the digest records
	 * of the one deliverable it ships, an outbound deliverable of its base variant, in record order,
	 * one per algorithm (the first wins), as CycloneDX names the algorithm. A deliverable the
	 * release consumes (inbound) is another thing's bytes and never counted; nor are the outbound
	 * deliverables of other variants. Only records of the file a deliverable is (scope
	 * ORIGINAL_FILE, or none) count; a deliverable without such a record does not count as one.
	 * With no base variant, no deliverable left, or several, there are none: several deliverables
	 * have no single set of bytes. A deliverable that does not resolve is skipped. When the release
	 * and that deliverable both have a preferred purl and the two name different purl types, there
	 * are none either: the node's purl says what artifact the node is, and a digest of an artifact
	 * of another type is not its bytes.
	 */
	List<BomHash> releaseNodeHashes(ReleaseData rd) {
		Set<UUID> deliverables = variantService.findBaseVariantForRelease(rd.getUuid())
				.map(VariantData::getOutboundDeliverables).orElse(Set.of());
		if (null == deliverables || deliverables.isEmpty()) return List.of();
		List<DeliverableData> hashed = new ArrayList<>();
		List<BomHash> hashes = List.of();
		for (UUID deliverable : deliverables) {
			Optional<DeliverableData> dd = getDeliverableService.getDeliverableData(deliverable);
			List<BomHash> h = dd.map(ReleaseService::deliverableHashes).orElse(List.of());
			if (!h.isEmpty()) {
				hashed.add(dd.get());
				hashes = h;
			}
		}
		if (hashed.size() != 1 || purlTypesDisagree(rd.getIdentifiers(), hashed.getFirst().getIdentifiers())) {
			return List.of();
		}
		return hashes;
	}

	/**
	 * Whether the preferred purls of a release and of its deliverable both parse and name different
	 * purl types (SCORE-30 ADR-11); false when either is absent or does not parse.
	 */
	private static boolean purlTypesDisagree(List<RearmIdentifier> releaseIdentifiers,
			List<RearmIdentifier> deliverableIdentifiers) {
		String releaseType = purlTypeOf(SidPurlUtils.pickPreferredPurl(releaseIdentifiers)
				.map(RearmIdentifier::getIdValue).orElse(null));
		String deliverableType = purlTypeOf(SidPurlUtils.pickPreferredPurl(deliverableIdentifiers)
				.map(RearmIdentifier::getIdValue).orElse(null));
		return null != releaseType && null != deliverableType && !releaseType.equalsIgnoreCase(deliverableType);
	}

	private static List<BomHash> deliverableHashes(DeliverableData dd) {
		if (null == dd.getSoftwareMetadata() || null == dd.getSoftwareMetadata().getDigestRecords()) return List.of();
		Map<String, BomHash> byAlg = new LinkedHashMap<>();
		for (DigestRecord record : dd.getSoftwareMetadata().getDigestRecords()) {
			if (null == record || null == record.algo() || StringUtils.isBlank(record.digest())) continue;
			if (null != record.scope() && record.scope() != DigestScope.ORIGINAL_FILE) continue;
			String alg = record.algo().getValue();
			byAlg.putIfAbsent(alg, new BomHash(alg, record.digest()));
		}
		return List.copyOf(byAlg.values());
	}

	private static String missingSbomComponentType(ComponentData cd, String purl) {
		if (cd.getType() == ComponentType.PRODUCT || cd.getKind() == ComponentKind.HELM) {
			return Component.Type.APPLICATION.getTypeName();
		}
		String purlType = purlTypeOf(purl);
		if (PurlType.OCI.getPurlString().equalsIgnoreCase(purlType)
				|| PurlType.DOCKER.getPurlString().equalsIgnoreCase(purlType)) {
			return Component.Type.CONTAINER.getTypeName();
		}
		return Component.Type.LIBRARY.getTypeName();
	}

	/** The type of {@code purl}, or null when there is none or it does not parse. */
	private static String purlTypeOf(String purl) {
		if (null == purl) return null;
		try {
			return new PackageURL(purl).getType();
		} catch (MalformedPackageURLException e) {
			return null;
		}
	}

	/**
	 * The namespace in the group of an exported component: a null or empty one reads as the default namespace, the rest
	 * as stored. Shared by the application and the Helm component so that one entry is never exported under two names.
	 */
	private static String groupNamespace(String namespace) {
		return StringUtils.isEmpty(namespace) ? CommonVariables.DEFAULT_NAMESPACE : namespace;
	}

	public Component parseProductReleaseIntoCycloneDxComponent (ReleaseDataExtended rd) {
		Component c = new Component();
		c.setGroup(groupNamespace(rd.namespace()) + "---" + rd.productName());
		c.setType(Component.Type.APPLICATION);
		c.setVersion(rd.releaseData().getVersion());
		ComponentData pd = getComponentService.getComponentData(rd.releaseData().getComponent()).get();
		c.setName(pd.getName());
		
		List<Property> props = new LinkedList<>();
		
		String helmAppVersion = Utils.resolveTagByKey(CommonVariables.HELM_APP_VERSION, rd.releaseData().getTags());
		if (StringUtils.isNotEmpty(helmAppVersion)) {
			var p = new Property();
			p.setName(CommonVariables.HELM_APP_VERSION);
			p.setValue(helmAppVersion);
			props.add(p);
		}
		
		if (null != rd.properties() && !rd.properties().isEmpty()) {
			List<Property> addProps = rd.properties().entrySet()
					.stream().map(x -> {
						var p = new Property();
						p.setName(x.getKey());
						p.setValue(x.getValue());
						return p;
					}).collect(Collectors.toList());
			props.addAll(addProps);
		}
		if (!props.isEmpty()) c.setProperties(props);
		return c;
	}
	
	public List<Component> parseCustomReleaseDataIntoCycloneDxComponents(ReleaseDataExtended rd) {
		List<Component> retComponents = new LinkedList<>();
		Pedigree cyclonePedigree = new Pedigree();
		String notes = rd.releaseData().getNotes();
		cyclonePedigree.setNotes(notes);
		// locate own sce if present
		UUID sourceCodeEntryUuid = rd.releaseData().getSourceCodeEntry();
		if (null != sourceCodeEntryUuid) {
			Optional<SourceCodeEntryData> osced = getSourceCodeEntryService.getSourceCodeEntryData(sourceCodeEntryUuid);
			if (osced.isPresent()) {
				VcsRepositoryData vcsrd = vcsRepositoryService.getVcsRepositoryData(osced.get().getVcs()).get();
				Commit commit = new Commit();
				commit.setUid(osced.get().getCommit());
				commit.setUrl(vcsrd.getUri());
				if (StringUtils.isNotEmpty(osced.get().getCommitMessage())) {
					commit.setMessage(osced.get().getCommitMessage());
				}
				cyclonePedigree.setCommits(List.of(commit));
			}
		}
		// locate deliverables if present
		// TODO assuming base variant for now
		var baseVar = variantService.getBaseVariantForRelease(rd.releaseData());
		Set<UUID> deliverableUuids = baseVar.getOutboundDeliverables();
		String version = rd.releaseData().getVersion();
		ComponentData pd = getComponentService.getComponentData(rd.releaseData().getComponent()).get();
		if (pd.getType() == ComponentType.PRODUCT) {
			retComponents.add(parseProductReleaseIntoCycloneDxComponent(rd));
		} else if (null != deliverableUuids) {
			List<DeliverableData> dds = getDeliverableService.getDeliverableDataList(deliverableUuids);
			for (DeliverableData dd : dds) {
				var tags = dd.getTags();
				Boolean addedOnComplete = tags.stream().anyMatch(tr -> tr.key().equals(CommonVariables.ADDED_ON_COMPLETE) && tr.value().equalsIgnoreCase("true"));
				if(addedOnComplete)
					continue;
				Component c = new Component();
				Component.Type cycloneComponentType = CdxType.toCycloneDxType(dd.getType());
				// CycloneDX models container identity as (name, version) +
				// optional pURL/digest. Multiple ingestion paths leave the
				// deliverable's displayIdentifier with `:tag` (and sometimes
				// `@digest`) baked in; left alone, the emitter then writes
				// `image:tag` as `name` while also setting `version` →
				// downstream consumers see `image:tag:tag`-style duplication.
				// Normalise on the way out so the emitted CycloneDX is
				// canonical regardless of how the deliverable was created.
				String emittedName = (cycloneComponentType == Component.Type.CONTAINER)
						? Utils.stripContainerTagAndDigest(dd.getDisplayIdentifier())
						: dd.getDisplayIdentifier();
				c.setName(emittedName);
				c.setGroup(groupNamespace(rd.namespace()) + "---" + rd.productName());
				c.setType(cycloneComponentType);
				
				
				List<Property> props = new LinkedList<>();
				// for helm chart - set mime type
				// TODO switch to automated way on sending mime type and resolving when
				// shipping artifact data
				if (pd.getKind() == ComponentKind.HELM) {
					c.setMimeType(HELM_MIME_TYPE);
					String helmAppVersion = Utils.resolveTagByKey(CommonVariables.HELM_APP_VERSION, rd.releaseData().getTags());
					if (StringUtils.isNotEmpty(helmAppVersion)) {
						var p = new Property();
						p.setName(CommonVariables.HELM_APP_VERSION);
						p.setValue(helmAppVersion);
						props.add(p);
					}
				}
				
				// Set the semantic version as-is
				c.setVersion(version);
				
				// For container components, add Docker-safe version as a property
				if (cycloneComponentType == Component.Type.CONTAINER && StringUtils.isNotEmpty(version)) {
					String containerSafeVersion = Utils.dockerTagSafeVersion(version);
					var p = new Property();
					p.setName("reliza:containerSafeVersion");
					p.setValue(containerSafeVersion);
					props.add(p);
				}
				
				
				if (null != rd.properties() && !rd.properties().isEmpty()) {
					List<Property> addProps = rd.properties().entrySet()
							.stream().map(x -> {
								var p = new Property();
								p.setName(x.getKey());
								p.setValue(x.getValue());
								return p;
							}).collect(Collectors.toList());
					props.addAll(addProps);
				}
				
				if (!props.isEmpty()) c.setProperties(props);

				List<Hash> hashes = new LinkedList<>();
				if (null != dd.getSoftwareMetadata() && null != dd.getSoftwareMetadata().getDigestRecords()) {
					for (var dr : dd.getSoftwareMetadata().getDigestRecords()) {
						Algorithm ha = Utils.resolveHashAlgorithm(dr.algo().getValue().toLowerCase());
						if (null != ha) {
							Hash h = new Hash(ha, dr.digest());
							hashes.add(h);
						}
					}
				}
				if (!hashes.isEmpty()) {
					c.setHashes(hashes);
				}
				c.setPedigree(cyclonePedigree);
				retComponents.add(c);
			}
		}
		return retComponents;
	}
	
	public List<Component> parseParentReleaseIntoCycloneDxComponents (ParentRelease dr) {
		List<Component> retComponents = new LinkedList<>();
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(dr.getRelease());
		if (ord.isPresent()) {
			// TODO: map parent releases to products
			var ed = new ReleaseDataExtended(ord.get(),
					CommonVariables.DEFAULT_NAMESPACE, CommonVariables.DEFAULT_NAMESPACE, null);
			retComponents = parseCustomReleaseDataIntoCycloneDxComponents(ed);
		}
		return retComponents;
	}
	
	private List<Component> parseReleaseIntoCycloneDxComponents (UUID releaseUuid) {
		List<Component> retComponents = new LinkedList<>();
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isPresent()) {
			var ed = new ReleaseDataExtended(ord.get(),
					CommonVariables.DEFAULT_NAMESPACE,
					CommonVariables.DEFAULT_NAMESPACE, null);
			retComponents = parseCustomReleaseDataIntoCycloneDxComponents(ed);
		}
		return retComponents;
	}
	
	public ZonedDateTime getReleaseCommitDate(ReleaseData rd){
		ZonedDateTime commitDate = null;
		Optional<SourceCodeEntryData> osced = Optional.empty();

		if(rd.getSourceCodeEntry() != null)
			osced = getSourceCodeEntryService.getSourceCodeEntryData(rd.getSourceCodeEntry());
		
		if(osced.isPresent())
			commitDate = osced.get().getDateActual();

		return commitDate;
	}
	
	public List<ReleaseData> getPendingReleases(int limit){
		List<Release> releases = listPendingReleasesAfterCutoff( Long.valueOf(2  /* hours */ ), limit);
		return releases.stream()
		.map(ReleaseData::dataFromRecord)
		.collect(Collectors.toList());
	}

	/**
	 * Cancel the oldest abandoned PENDING releases. Bounded per scheduler tick so a flood of
	 * abandoned CI runs can't pull thousands of rows into memory in one pass; the next tick
	 * picks up the next batch.
	 */
	public void rejectPendingReleases(int limit){
		getPendingReleases(limit).stream().forEach(rd -> {
			log.debug("cancelling pending release : uuid {}",rd.getUuid());
			try {
				// No rules: an abandoned reservation never became a release, so nothing may fire for
				// it -- a rule held back while it was PENDING would otherwise fire on the cancel.
				ossReleaseService.endReservation(rd.getUuid(), ReleaseLifecycle.CANCELLED, WhoUpdated.getAutoWhoUpdated(),
						ReservationEndedBy.SCHEDULER);
			} catch (Exception e) {
				// Per-release isolation (same contract as computeMetricsForReleaseList):
				// without it one failure aborts every release left in the batch, which
				// then waits a full cadence. The likeliest failure is a transaction
				// rollback from racing the metrics compute for the row lock -- the two
				// run on separate scheduler threads by design -- and the release is
				// simply retried on the next run. Still log.error: a swallowed
				// exception that only shows at debug is invisible in prod, and a
				// RISING rate here is the signal that the collision stopped being rare.
				log.error("cancelling pending release {} failed, retrying next run: {}",
						rd.getUuid(), e.getMessage(), e);
			}
		});
	}
	
	/**
	 * Stores an uploaded file as a new artifact bound to the release itself (FDAW-211 / FDAW-175 3.5 step 3): the
	 * upload a release-bound {@code addArtifactManual} makes (the release's preferred purl, its supplier, no hash)
	 * and the artifact added to the release. Shared by that upload and the release VEX import's apply; neither runs
	 * the import registry's dispatch here.
	 *
	 * @return the new artifact's uuid
	 */
	@Transactional
	public UUID uploadNewReleaseArtifact(ArtifactDto artDto, Resource resource, ReleaseData rd, ComponentData cd,
			OrganizationData od, SbomWriteAuthority authority, WhoUpdated wu) throws RelizaException {
		String purl = SidPurlUtils.pickPreferredPurl(rd.getIdentifiers()).map(RearmIdentifier::getIdValue).orElse(null);
		UUID artId = artifactService.uploadArtifact(artDto, resource, new RebomOptions(cd.getName(), od.getName(),
				rd.getVersion(), ArtifactBelongsTo.RELEASE, null, artDto.getStripBom(), purl)
				.withSupplierName(SbomSupplierNames.forUpload(od, cd, null)), authority, wu, null);
		addArtifact(artId, rd.getUuid(), wu);
		return artId;
	}
	
	@Transactional
	public List<UUID> uploadSceArtifacts (List<Map<String, Object>> arts, OrganizationData od, SceDto sceDto,
			ComponentData cd, String version, SbomWriteAuthority authority, WhoUpdated wu) throws RelizaException {
		// TODO resolve purls
		return artifactService.uploadListOfArtifacts(od, arts, new RebomOptions(cd.getName(), od.getName(), version, ArtifactBelongsTo.SCE, sceDto.getCommit(), StripBom.FALSE, null)
				.withSupplierName(SbomSupplierNames.forUpload(od, cd, null)), authority, wu);
	}
	
	@Transactional
	public Optional<SourceCodeEntryData> parseSceFromReleaseCreate (SceDto sceDto, List<UUID> artIds, BranchData bd,
			String branchStr,
			String version,
			WhoUpdated wu) throws IOException, RelizaException {
		UUID orgUuid = bd.getOrg();
		List<SCEArtifact> sceArts= new LinkedList<>();
		if (null != artIds) sceArts = artIds.stream().map(x -> new SCEArtifact(x,
				SourceCodeEntryData.sceArtifactComponentTag(
						artifactService.getArtifactData(x).map(ArtifactData::getType).orElse(null),
						bd.getComponent()))).toList();
		sceDto.setArtifacts(sceArts);
		sceDto.setBranch(bd.getUuid());
		sceDto.setOrganizationUuid(orgUuid);
		sceDto.setVcsBranch(branchStr);
		sceDto.cleanMessage();
		var osced = sourceCodeEntryService.populateSourceCodeEntryByVcsAndCommit(
			sceDto,
			true,
			wu
		);
		// Auto-fire signature verification on the addrelease --scearts
		// path too (mirror of the processSceArtifacts hook for the
		// separate addArtifact mutation). Without this, a release
		// created with --scearts SIGNATURE + SIGNED_PAYLOAD lands the
		// artifacts but never gets a verdict.
		if (osced.isPresent() && artIds != null && !artIds.isEmpty()) {
			autoVerifyCommitSignatures(osced.get().getUuid(), artIds, wu);
		}
		return osced;
	}

	public List<Release> listReleasesByComponent (UUID projectUuid) {
		return repository.listReleasesByComponent(projectUuid.toString());
	}

	public List<ReleaseData> listReleaseDataByComponent (UUID projectUuid) {
		List<Release> releases = listReleasesByComponent(projectUuid);
		return releases.stream().map(ReleaseData::dataFromRecord).collect(Collectors.toList());
	}
	
	public List<Release> listReleasesByComponents (Collection<UUID> projectUuids) {
		return repository.listReleasesByComponents(projectUuids);
	}

	public List<ReleaseData> listReleaseDataByComponents (Collection<UUID> projectUuids) {
		List<Release> releases = listReleasesByComponents(projectUuids);
		return releases.stream().map(ReleaseData::dataFromRecord).collect(Collectors.toList());
	}
	
	public List<ReleaseData> findReleasesByTags (UUID orgUuid, UUID branchUuid, String tagKey, String tagValue) {
		
		List<Release> releases = new LinkedList<>();
		if (StringUtils.isEmpty(tagValue) && null == branchUuid) {
			releases = repository.findReleasesByTagKey(orgUuid.toString(), tagKey);
		} else if (StringUtils.isEmpty(tagValue) && null != branchUuid) {
			releases = repository.findBranchReleasesByTagKey(orgUuid.toString(), branchUuid.toString(), tagKey);
		} else if (StringUtils.isNotEmpty(tagValue) && null == branchUuid) {
			releases = repository.findReleasesByTagKeyAndValue(orgUuid.toString(), tagKey, tagValue);
		} else {
			releases = repository.findBranchReleasesByTagKeyAndValue(orgUuid.toString(), branchUuid.toString(), tagKey, tagValue);
		}
		
		List<ReleaseData> rds = releases.stream().map(ReleaseData::dataFromRecord).collect(Collectors.toList());
		return rds;
	}
	

	private void addRebom(ReleaseData releaseData, ReleaseBom rebom, WhoUpdated wu, MergeContext ctx) throws RelizaException {
		List<ReleaseBom> newBoms = new ArrayList<>(); 
		// The rows and revision this request saw (SCORE-71 ADR-11); never absent on today's paths,
		// every generation reads them first.
		ReleaseRebomService.RowsRead seen = ctx.seen.computeIfAbsent(releaseData.getUuid(),
				k -> releaseRebomService.readRows(releaseData));
		List<ReleaseBom> currentBoms = seen.rows();
		var currentBomSize = currentBoms.size();
		// find and replace existing bom matching the current merge crieteria: one row per request,
		// whatever version or facts key the old row was built under (SCORE-39 ADR-5)
		// TODO: delete replaced boms
		List<ReleaseBom> filteredBoms = currentBoms.stream().filter(bom -> 
			!ReleaseBom.sameRequest(bom.rebomMergeOptions(), rebom.rebomMergeOptions())
		).toList();
		newBoms.addAll(filteredBoms);
		newBoms.add(rebom);
		log.debug("RGDEBUG: add rebom on release: {}, new Bom: {}, replaced: {}", releaseData.getUuid(), rebom.rebomId(), currentBomSize  == newBoms.size());
		releaseRebomService.storeRowsIfUnchanged(releaseData, newBoms, seen, wu)
				.ifPresent(next -> ctx.seen.put(releaseData.getUuid(), next));
		// ReleaseDto releaseDto = Utils.OM.convertValue(Utils.dataToRecord(releaseData), ReleaseDto.class);
		// ossReleaseService.updateRelease(releaseDto, true, wu);
	}
	
	public Set<String> findDistinctReleaseTagKeysOfOrg(UUID org) {
		Set<String> distinctKeys = new HashSet<>();
		var releaseKeys = repository.findDistrinctReleaseKeysOfOrg(org.toString());
		distinctKeys.addAll(releaseKeys);
		return distinctKeys;
	}

	@Transactional
	public Boolean addArtifact(UUID artifactUuid, UUID releaseUuid, WhoUpdated wu) throws RelizaException {
		Boolean added = false;
		// TPF-36: lock and refresh right before the append (the upload ran before this call,
		// outside the lock), so the save keeps what other requests committed meanwhile.
		Optional<Release> rOpt = getFreshReleaseWriteLocked(releaseUuid);
		if (null != artifactUuid && rOpt.isPresent()) {
			ReleaseData rd = ReleaseData.dataFromRecord(rOpt.get());
			assertNotSynthetic(rd, artifactUuid);
			// An ingested artifact belongs to the release it was ingested for (TPF-195, path 2a).
			if (null != upstreamSnapshotGuard) {
				upstreamSnapshotGuard.refuseIngestedArtifacts(rd.getOrg(), List.of(artifactUuid));
			}
			componentLockService.assertUnlocked(rd.getComponent(), rd.getBranch(),
					LockedOperation.RELEASE_CONTENT);
				List<UUID> artifacts = rd.getArtifacts();
				artifacts.add(artifactUuid);
				rd.setArtifacts(artifacts);
				ReleaseUpdateEvent rue = new ReleaseUpdateEvent(ReleaseUpdateScope.ARTIFACT, ReleaseUpdateAction.ADDED,
						null, null, artifactUuid, ZonedDateTime.now(), wu);
				rd.addUpdateEvent(rue);
				ossReleaseService.saveRelease(rOpt.get(), rd, wu);
				added = true;
				sbomComponentService.requestReconcile(releaseUuid);
		}
		return added;
	}
	
	/**
	 * A generated artifact (of this release or of any other) is owned by the generator that wrote
	 * it: it is never attached as inventory, replaced, or versioned through the release artifact
	 * flows. See {@link SharedReleaseService#assertNotGeneratedArtifact}.
	 */
	public void assertNotSynthetic(ReleaseData rd, UUID artifactUuid) throws RelizaException {
		if (null == artifactUuid) return;
		sharedReleaseService.assertNotGeneratedArtifact(rd, artifactUuid,
				artifactService.getArtifactData(artifactUuid).orElse(null));
	}

	/**
	 * Parse an inbound artifact map's {@code type} field into the {@link ArtifactType}
	 * enum. The map comes off a GraphQL input where the value is either an enum already
	 * (when DGS coerced it) or a string (raw deserialization). Returns null on absent /
	 * unrecognised values so callers can treat as "not the type we're filtering for"
	 * without a try/catch in the hot path.
	 */
	private static ArtifactType parseArtifactType(Object raw) {
		if (raw == null) return null;
		ArtifactType parsed = null;
		if (raw instanceof ArtifactType t) parsed = t;
		if (raw instanceof String s) {
			try { parsed = ArtifactType.valueOf(s); }
			catch (IllegalArgumentException e) { return null; }
		}
		// UNKNOWN marks a stored type this build does not know; as input it is unrecognised (SAFE-11)
		return ArtifactType.UNKNOWN == parsed ? null : parsed;
	}

	/**
	 * Per-import-artifact capture taken before {@link ArtifactService#uploadListOfArtifacts}
	 * runs: the raw document {@code content} (the upload strips the {@code MultipartFile}
	 * off the map) plus the {@code inputDto} parsed from the input map.
	 *
	 * <p>The input DTO is the only carrier of the import-control fields --
	 * {@code importScope} / {@code importMode} / {@code userIssuerClassOverride}. Those
	 * are transient: they are <em>not</em> columns on {@link ArtifactData}, so once the
	 * artifact is persisted they cannot be recovered from the stored row. They must be
	 * read off the input before upload and threaded into the dispatch DTO by hand.
	 */
	private record ImportUpload(byte[] content, ArtifactDto inputDto) {}

	/**
	 * Capture the raw bytes and input DTO of every importable artifact (VEX today) in an
	 * upload batch <em>before</em> {@link ArtifactService#uploadListOfArtifacts} consumes the
	 * {@code MultipartFile} entries, and verify each import type's precondition once.
	 * addArtifactProgrammatic checks the same preconditions for the whole input up front in
	 * {@link #resolveProgrammaticArtifactTargets}, before any part is uploaded; this guard keeps
	 * the public {@code process*Artifacts} methods from storing an artifact the import will never
	 * run on when a caller skips that check.
	 *
	 * <p>The returned list is index-aligned with {@code artifactsList} -- {@code null}
	 * for entries that run no import -- and is meant to be handed to
	 * {@link #dispatchImportArtifacts} after the upload completes.
	 */
	private List<ImportUpload> captureImportUploads(List<Map<String, Object>> artifactsList, ReleaseData rd) throws RelizaException {
		List<ImportUpload> importByIndex = new ArrayList<>(artifactsList.size());
		for (Map<String, Object> a : artifactsList) {
			ImportUpload iu = null;
			if (isImportUpload(a)) {
				byte[] bytes = null;
				try { bytes = UnpackedUpload.fileOf(a).getBytes(); }
				catch (IOException e) {
					log.warn("Failed to capture import bytes for downstream dispatch: {}", e.getMessage());
				}
				// The same DTO the upload makes of this entry, for the import control fields.
				ArtifactDto inputDto = ArtifactService.uploadDtoOf(a);
				iu = new ImportUpload(bytes, inputDto);
			}
			importByIndex.add(iu);
		}
		importRegistry.verifyPreconditions(artifactsList.stream().filter(this::isImportUpload)
				.map(a -> parseArtifactType(a.get("type"))).toList(), rd);
		return importByIndex;
	}

	/**
	 * Dispatch the inbound import ({@link ArtifactImportRegistry#dispatchAndRecord}) for every
	 * importable artifact in an uploaded batch -- the same hook the multipart
	 * {@code addArtifactManual} path runs (see {@code ReleaseDatafetcher#addArtifact}). Without
	 * this the CLI / rearm-actions upload path silently bypasses the import, so vendor VEX
	 * submitted through automation never produces proposals. See
	 * ai-plans/vex_imports/00_overview.md section "What VEX import does, in three stages".
	 *
	 * <p>{@code importUploads} comes from {@link #captureImportUploads} and is index-aligned
	 * with {@code artIds}. Best-effort -- a dispatch failure is logged, never blocks the
	 * upload result.
	 *
	 * @param origin binding of the uploaded artifacts (RELEASE / DELIVERABLE / SCE) and the
	 *               issuer class it implies (SAFE-1 REQ-104).
	 * @param importAuthority the calling credential's import authority (SAFE-1 REQ-100); the
	 *               handler decides with it what takes effect.
	 * @param timing AFTER_ALL_PARTS returns, unimported, the uploads whose handler dispatches after
	 *               the call's inventory has committed (SAFE-3 REQ-301); everything else is
	 *               dispatched here. IN_PART dispatches everything here.
	 * @return the deferred imports, in upload order; empty for IN_PART
	 */
	private List<DeferredImport> dispatchImportArtifacts(List<ImportUpload> importUploads, List<UUID> artIds,
			ReleaseData rd, ImportOrigin origin, ImportAuthority importAuthority, ImportDispatchTiming timing,
			WhoUpdated wu) {
		List<DeferredImport> deferred = new ArrayList<>();
		for (int i = 0; i < artIds.size() && i < importUploads.size(); i++) {
			ImportUpload iu = importUploads.get(i);
			if (iu == null || iu.content() == null) continue;
			UUID artId = artIds.get(i);
			Optional<ArtifactData> oad = artifactService.getArtifactData(artId);
			if (oad.isEmpty()) continue;
			// ArtifactDto has no factory from ArtifactData -- round-trip through Jackson.
			// Handlers read bomFormat / displayIdentifier off the persisted artifact, plus
			// importScope / importMode / userIssuerClassOverride -- which are NOT persisted
			// on ArtifactData, so overlay them from the (alias-resolved) input DTO.
			ArtifactDto dispatchDto = Utils.OM.convertValue(oad.get(), ArtifactDto.class);
			dispatchDto.setImportScope(iu.inputDto().getImportScope());
			dispatchDto.setImportMode(iu.inputDto().getImportMode());
			dispatchDto.setUserIssuerClassOverride(iu.inputDto().getUserIssuerClassOverride());
			if (timing == ImportDispatchTiming.AFTER_ALL_PARTS && importRegistry.dispatchesAfterInventory(dispatchDto.getType())) {
				deferred.add(new DeferredImport(artId, dispatchDto, origin, iu.content()));
				continue;
			}
			importRegistry.dispatchAndRecord(artId, dispatchDto, rd, origin, iu.content(), importAuthority, wu);
		}
		return deferred;
	}

	/**
	 * An import stored by a programmatic part and dispatched after the call's last part (SAFE-3
	 * REQ-301): the stored artifact, the DTO {@link #dispatchImportArtifacts} built for it, its
	 * binding and the captured document.
	 */
	public record DeferredImport(UUID artifact, ArtifactDto dispatchDto, ImportOrigin origin, byte[] content) {}

	/**
	 * Runs the imports the parts of a programmatic call deferred (SAFE-3 REQ-301), in list order
	 * (part order, then upload order). Not transactional: every part that returned has committed
	 * its attach and the release's reconcile marker, so each import reads the release pending.
	 * Each dispatch saves its own summary and is best-effort, as inside a part.
	 */
	public void dispatchDeferredImports(List<DeferredImport> deferred, ReleaseData rd, ImportAuthority importAuthority,
			WhoUpdated wu) {
		if (deferred == null) return;
		for (DeferredImport di : deferred) {
			importRegistry.dispatchAndRecord(di.artifact(), di.dispatchDto(), rd, di.origin(), di.content(),
					importAuthority, wu);
		}
	}

	/**
	 * Process and upload release artifacts, then attach them to the release.
	 *
	 * <p>Importable artifacts (VEX today) additionally trigger their inbound import - see
	 * {@link #dispatchImportArtifacts}; with {@code timing} AFTER_ALL_PARTS the SAFETY_CONTEXT ones
	 * are returned for {@link #dispatchDeferredImports} instead (SAFE-3 REQ-301).
	 */
	@Transactional
	public List<DeferredImport> processReleaseArtifacts(List<Map<String, Object>> artifactsList, ReleaseData rd,
			ComponentData cd, OrganizationData od, String version, SbomWriteAuthority authority,
			ImportAuthority importAuthority, ImportDispatchTiming timing, WhoUpdated wu) throws RelizaException {
		if (null == artifactsList || artifactsList.isEmpty()) {
			return List.of();
		}

		String purl = SidPurlUtils.pickPreferredPurl(rd.getIdentifiers())
				.map(RearmIdentifier::getIdValue).orElse(null);

		// Capture import uploads before uploadListOfArtifacts consumes the MultipartFile entries.
		List<ImportUpload> importUploads = captureImportUploads(artifactsList, rd);

		// Upload artifacts
		List<UUID> artIds = artifactService.uploadListOfArtifacts(
			od, artifactsList,
			new RebomOptions(cd.getName(), od.getName(), version, ArtifactBelongsTo.RELEASE, null, StripBom.FALSE, purl)
					.withSupplierName(SbomSupplierNames.forUpload(od, cd, null)),
			authority, wu
		);

		// Attach artifacts to release
		for (UUID artId : artIds) {
			addArtifact(artId, rd.getUuid(), wu);
		}

		return dispatchImportArtifacts(importUploads, artIds, rd, importOrigin(ArtifactBelongsTo.RELEASE, rd, null),
				importAuthority, timing, wu);
	}
	
	/** One {@code deliverableArtifacts} entry, its deliverable resolved in the release's organization. */
	public record DeliverableArtifacts(DeliverableData deliverable, List<Map<String, Object>> artifacts) {}

	/** One {@code sceArtifacts} entry, its source code entry resolved in the release's organization. */
	public record SceArtifacts(SourceCodeEntryData sce, List<Map<String, Object>> artifacts) {}

	/** An addArtifactProgrammatic input checked whole against its release; empty parts are empty lists. */
	public record ProgrammaticArtifactTargets(List<Map<String, Object>> releaseArtifacts,
			List<DeliverableArtifacts> deliverableArtifacts, List<SceArtifacts> sceArtifacts) {

		/**
		 * True when any part attaches an artifact of type BOM, so the call changes the release's
		 * inventory and its SAFETY_CONTEXT imports wait for every part to commit (SAFE-3 REQ-301).
		 */
		public boolean attachesInventory() {
			return Stream.of(
					streamOf(releaseArtifacts),
					streamOf(deliverableArtifacts).flatMap(d -> streamOf(d.artifacts())),
					streamOf(sceArtifacts).flatMap(s -> streamOf(s.artifacts())))
				.flatMap(x -> x)
				.anyMatch(a -> a != null && ArtifactType.BOM == parseArtifactType(a.get("type")));
		}

		private static <T> Stream<T> streamOf(List<T> list) {
			return list == null ? Stream.empty() : list.stream();
		}
	}

	/**
	 * The deliverable an artifact upload naming rd may attach to, on either lane (TPF-44): one of rd's own
	 * (deliverablesOfRelease), in rd's organization and built on a branch of rd's component. A missing,
	 * malformed, foreign or unrelated id reads DELIVERABLE_NOT_FOUND_IN_ORG_PREFIX + the id as sent.
	 */
	public DeliverableData resolveReleaseDeliverable(ReleaseData rd, String deliverableId) throws RelizaException {
		return resolveReleaseDeliverable(rd, deliverableId, deliverablesOfRelease(rd));
	}

	/**
	 * The origin of an import file attached to rd (SAFE-1 REQ-104): a DELIVERABLE binding is VENDOR
	 * when the deliverable is one of rd's inbound deliverables, SELF when it is an outbound deliverable
	 * of one of rd's variants (inbound wins), VENDOR otherwise; RELEASE and SCE are SELF.
	 */
	public ImportOrigin importOrigin(ArtifactBelongsTo belongsTo, ReleaseData rd, UUID deliverable) {
		Set<UUID> outbound = new LinkedHashSet<>();
		if (ArtifactBelongsTo.DELIVERABLE == belongsTo && null != deliverable && null != rd) {
			for (VariantData vd : variantService.getVariantsOfRelease(rd.getUuid())) {
				if (null != vd.getOutboundDeliverables()) outbound.addAll(vd.getOutboundDeliverables());
			}
		}
		return ImportOrigin.of(belongsTo, rd, deliverable, outbound);
	}

	/** rd's inbound deliverables and the outbound deliverables of each of its variants. */
	private Set<UUID> deliverablesOfRelease(ReleaseData rd) {
		Set<UUID> releaseDeliverables = new LinkedHashSet<>(rd.getInboundDeliverables());
		for (VariantData vd : variantService.getVariantsOfRelease(rd.getUuid())) {
			if (null != vd.getOutboundDeliverables()) releaseDeliverables.addAll(vd.getOutboundDeliverables());
		}
		return releaseDeliverables;
	}

	private DeliverableData resolveReleaseDeliverable(ReleaseData rd, String deliverableId,
			Set<UUID> releaseDeliverables) throws RelizaException {
		return Utils.parseUuid(deliverableId)
			.filter(releaseDeliverables::contains)
			.flatMap(u -> getDeliverableService.getDeliverableData(u, rd.getOrg()))
			.filter(d -> null != d.getBranch() && branchService.getBranchData(d.getBranch())
					.map(bd -> rd.getComponent().equals(bd.getComponent())).orElse(false))
			.orElseThrow(() -> new RelizaException(CommonVariables.DELIVERABLE_NOT_FOUND_IN_ORG_PREFIX + deliverableId));
	}

	/**
	 * The source code entry an artifact upload naming rd may attach to, on either lane (TPF-44): rd's own or
	 * one of its commits (getAllCommits), owned by rd's organization (getOwnedSceData: the shared external
	 * org's entries are not writable). Anything else reads SCE_NOT_FOUND_IN_ORG_PREFIX + the id as sent.
	 */
	public SourceCodeEntryData resolveReleaseSourceCodeEntry(ReleaseData rd, String sceId) throws RelizaException {
		Set<UUID> releaseSces = rd.getAllCommits();
		return Utils.parseUuid(sceId)
			.filter(releaseSces::contains)
			.flatMap(u -> getSourceCodeEntryService.getOwnedSceData(u, rd.getOrg()))
			.orElseThrow(() -> new RelizaException(CommonVariables.SCE_NOT_FOUND_IN_ORG_PREFIX + sceId));
	}

	/**
	 * Check a whole addArtifactProgrammatic input against the release it targets before any part of
	 * it is uploaded or attached: each part is written on its own, so a refusal found later would
	 * leave the earlier parts behind. Refuses, in this order:
	 * <ul>
	 * <li>an input with no part, an entry without a target or without artifacts;</li>
	 * <li>a deliverable that is not one of {@code rd}'s (inbound, or outbound on one of its
	 * variants), in {@code rd}'s organization and built on a branch of {@code rd}'s component (a
	 * deliverable listed on the release can be another component's: an inbound one recorded from
	 * elsewhere, or one reused by digest), and a source code entry
	 * that is not {@code rd}'s own or one of its commits and owned by that organization
	 * ({@link GetSourceCodeEntryService#getOwnedSceData}; an entry of the shared external org that
	 * the release references is not writable) -- a missing, malformed, foreign or unrelated uuid
	 * all read "not found in this organization". This binding rule is
	 * {@link #resolveReleaseDeliverable} and {@link #resolveReleaseSourceCodeEntry}, which
	 * addArtifactManual applies too (TPF-44);</li>
	 * <li>release artifacts on a release whose component or branch is locked (where the lock
	 * applied before; deliverable and SCE artifacts are not lock-gated here);</li>
	 * <li>any artifact the upload itself would refuse ({@link ArtifactService#validateUploadInput});</li>
	 * <li>when any part carries an importable upload (VEX today), a release its import cannot run against.</li>
	 * </ul>
	 */
	public ProgrammaticArtifactTargets resolveProgrammaticArtifactTargets(Map<String, Object> artifactInput,
			ReleaseData rd) throws RelizaException {
		if (!artifactInput.containsKey("releaseArtifacts") && !artifactInput.containsKey("deliverableArtifacts")
				&& !artifactInput.containsKey("sceArtifacts")) {
			throw new RelizaException("At least one of 'releaseArtifacts', 'deliverableArtifacts', or 'sceArtifacts' must be provided");
		}
		List<Map<String, Object>> releaseArtifacts = inputList(artifactInput.get("releaseArtifacts"));

		List<Map<String, Object>> deliverableInput = inputList(artifactInput.get("deliverableArtifacts"));
		Set<UUID> releaseDeliverables = deliverableInput.isEmpty() ? Set.of() : deliverablesOfRelease(rd);
		List<DeliverableArtifacts> deliverableArtifacts = new LinkedList<>();
		for (Map<String, Object> delArts : deliverableInput) {
			String deliverableIdStr = (String) delArts.get("deliverable");
			if (StringUtils.isEmpty(deliverableIdStr)) {
				throw new RelizaException("'deliverable' field is required in deliverableArtifacts");
			}
			DeliverableData dd = resolveReleaseDeliverable(rd, deliverableIdStr, releaseDeliverables);
			List<Map<String, Object>> artifactsList = inputList(delArts.get("artifacts"));
			if (artifactsList.isEmpty()) {
				throw new RelizaException("'artifacts' list cannot be empty in deliverableArtifacts");
			}
			deliverableArtifacts.add(new DeliverableArtifacts(dd, artifactsList));
		}

		List<SceArtifacts> sceArtifacts = new LinkedList<>();
		for (Map<String, Object> sceArts : inputList(artifactInput.get("sceArtifacts"))) {
			String sceIdStr = (String) sceArts.get("sce");
			if (StringUtils.isEmpty(sceIdStr)) {
				throw new RelizaException("'sce' field is required in sceArtifacts");
			}
			SourceCodeEntryData sced = resolveReleaseSourceCodeEntry(rd, sceIdStr);
			List<Map<String, Object>> artifactsList = inputList(sceArts.get("artifacts"));
			if (artifactsList.isEmpty()) {
				throw new RelizaException("'artifacts' list cannot be empty in sceArtifacts");
			}
			sceArtifacts.add(new SceArtifacts(sced, artifactsList));
		}

		List<Map<String, Object>> allArtifacts = new LinkedList<>(releaseArtifacts);
		deliverableArtifacts.forEach(da -> allArtifacts.addAll(da.artifacts()));
		sceArtifacts.forEach(sa -> allArtifacts.addAll(sa.artifacts()));
		if (!releaseArtifacts.isEmpty()) {
			// the lock attaching release artifacts meets anyway (addArtifact), checked before any part is written
			componentLockService.assertUnlocked(rd.getComponent(), rd.getBranch(), LockedOperation.RELEASE_CONTENT);
		}
		for (Map<String, Object> artifact : allArtifacts) {
			artifactService.validateUploadInput(artifact);
		}
		importRegistry.verifyPreconditions(allArtifacts.stream().filter(this::isImportUpload)
				.map(a -> parseArtifactType(a.get("type"))).toList(), rd);
		return new ProgrammaticArtifactTargets(releaseArtifacts, deliverableArtifacts, sceArtifacts);
	}

	/** A GraphQL input list of objects; empty when absent. */
	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> inputList(Object raw) {
		return (raw instanceof List<?> l) ? (List<Map<String, Object>>) l : List.of();
	}

	/**
	 * An entry {@link #captureImportUploads} hands to an import: an importable artifact type
	 * (VEX today) with a file. The same predicate decides which import preconditions
	 * {@link #resolveProgrammaticArtifactTargets} checks.
	 */
	private boolean isImportUpload(Map<String, Object> artifact) {
		return importRegistry.isImportable(parseArtifactType(artifact.get("type")))
				&& artifact.get("file") instanceof MultipartFile;
	}

	/**
	 * Process and upload deliverable artifacts, then attach them to the deliverable.
	 *
	 * <p>Importable artifacts (VEX today) additionally trigger their inbound import - see
	 * {@link #dispatchImportArtifacts}. {@code rd} is the release the upload targets;
	 * the VEX matcher and the SBOM precondition are release-scoped, so a
	 * deliverable-bound VEX still resolves against {@code rd}'s inventory — the
	 * same {@code rd} the multipart manual path passes for DELIVERABLE bindings.
	 */
	@Transactional
	public List<DeferredImport> processDeliverableArtifacts(List<DeliverableArtifacts> delArtsList, ReleaseData rd,
			ComponentData cd, OrganizationData od, String version, SbomWriteAuthority authority,
			ImportAuthority importAuthority, ImportDispatchTiming timing, WhoUpdated wu) throws RelizaException {
		if (null == delArtsList || delArtsList.isEmpty()) {
			return List.of();
		}
		List<DeferredImport> deferred = new ArrayList<>();
		
		for (DeliverableArtifacts delArts : delArtsList) {
			DeliverableData dd = delArts.deliverable();
			UUID deliverableId = dd.getUuid();
			List<Map<String, Object>> artifactsList = delArts.artifacts();
			
			String purl = SidPurlUtils.pickPreferredPurl(dd.getIdentifiers())
					.map(RearmIdentifier::getIdValue).orElse(null);
			
			// Extract digest from deliverable's software metadata
			String hash = null;
			if (null != dd.getSoftwareMetadata() && null != dd.getSoftwareMetadata().getDigestRecords() 
					&& !dd.getSoftwareMetadata().getDigestRecords().isEmpty()) {
				Optional<DigestRecord> sha256 = dd.getSoftwareMetadata().getDigestRecords().stream()
					.filter(dr -> dr.algo() == DigestAlgorithm.SHA_256)
					.findFirst();
				if (sha256.isPresent()) {
					hash = sha256.get().digest();
				}
			}
			
			// Capture import uploads before uploadListOfArtifacts consumes the MultipartFile entries.
			List<ImportUpload> importUploads = captureImportUploads(artifactsList, rd);

			// Upload artifacts
			List<UUID> artIds = artifactService.uploadListOfArtifacts(
				od, artifactsList,
				new RebomOptions(cd.getName(), od.getName(), version, ArtifactBelongsTo.DELIVERABLE, hash, StripBom.FALSE, purl)
						.withSupplierName(SbomSupplierNames.forUpload(od, cd, dd)),
				authority, wu
			);

			// Attach artifacts to deliverable
			for (UUID artId : artIds) {
				deliverableService.addArtifact(deliverableId, artId, wu);
			}

			deferred.addAll(dispatchImportArtifacts(importUploads, artIds, rd,
					importOrigin(ArtifactBelongsTo.DELIVERABLE, rd, deliverableId), importAuthority, timing, wu));
		}
		return deferred;
	}
	
	/**
	 * Process and upload SCE artifacts, then attach them to the source code entry.
	 *
	 * <p>Importable artifacts (VEX today) additionally trigger their inbound import - see
	 * {@link #dispatchImportArtifacts}. {@code rd} is the release the upload targets;
	 * the VEX matcher and the SBOM precondition are release-scoped, so an
	 * SCE-bound VEX still resolves against {@code rd}'s inventory — the same
	 * {@code rd} the multipart manual path passes for SCE bindings.
	 */
	@Transactional
	public List<DeferredImport> processSceArtifacts(List<SceArtifacts> sceArtsList, ReleaseData rd, ComponentData cd,
			OrganizationData od, String version, SbomWriteAuthority authority, ImportAuthority importAuthority,
			ImportDispatchTiming timing, WhoUpdated wu) throws RelizaException {
		if (null == sceArtsList || sceArtsList.isEmpty()) {
			return List.of();
		}
		List<DeferredImport> deferred = new ArrayList<>();
		
		for (SceArtifacts sceArts : sceArtsList) {
			SourceCodeEntryData sced = sceArts.sce();
			UUID sceUuid = sced.getUuid();
			List<Map<String, Object>> artifactsList = sceArts.artifacts();
			
			// Capture import uploads before uploadListOfArtifacts consumes the MultipartFile entries.
			List<ImportUpload> importUploads = captureImportUploads(artifactsList, rd);

			// Upload artifacts
			List<UUID> artIds = artifactService.uploadListOfArtifacts(
				od, artifactsList,
				new RebomOptions(cd.getName(), od.getName(), version, ArtifactBelongsTo.SCE, sced.getCommit(), StripBom.FALSE, null)
						.withSupplierName(SbomSupplierNames.forUpload(od, cd, null)),
				authority, wu
			);

			// Attach artifacts to SCE
			for (UUID artId : artIds) {
				SCEArtifact sceArt = new SCEArtifact(artId,
						SourceCodeEntryData.sceArtifactComponentTag(
								artifactService.getArtifactData(artId).map(ArtifactData::getType).orElse(null),
								cd.getUuid()));
				sourceCodeEntryService.addArtifact(sceUuid, sceArt, wu);
			}

			deferred.addAll(dispatchImportArtifacts(importUploads, artIds, rd, importOrigin(ArtifactBelongsTo.SCE, rd, null),
					importAuthority, timing, wu));
			// Auto-fire signature verification when a SIGNATURE artifact
			// tagged signatureSubject=COMMIT was just attached. Pairs with
			// the SIGNED_PAYLOAD sibling carrying the same signedCommitSha
			// tag. Failures are logged-and-swallowed — the verdict already
			// landed in signature_verifications with state=ERRORED if the
			// verifier ran into trouble; an exception here would break
			// addrelease which is wrong UX (the artifact attach succeeded).
			autoVerifyCommitSignatures(sceUuid, artIds, wu);
		}
		return deferred;
	}

	/**
	 * Scan a freshly-attached SCE-artifact set for the commit-signature
	 * pattern and fire the verifier. Convention:
	 * <ul>
	 *   <li>SIGNATURE artifact with tags
	 *       {@code signatureSubject=COMMIT} + {@code signatureFormat=...}
	 *       + {@code signedCommitSha=&lt;sha&gt;}.</li>
	 *   <li>SIGNED_PAYLOAD artifact with a matching
	 *       {@code signedCommitSha} tag.</li>
	 * </ul>
	 * When both are present, calls the verifier; verdict lands in
	 * signature_verifications. Errors are logged-and-swallowed —
	 * the artifacts are already persisted, and a verifier blow-up
	 * shouldn't fail addrelease (the underlying problem will surface
	 * via the persisted verdict's ERRORED state).
	 *
	 * No-op on CE builds where {@link #signatureVerifier} is null.
	 */
	private void autoVerifyCommitSignatures(UUID sceUuid, List<UUID> attachedArtifactUuids, WhoUpdated wu) {
		if (signatureVerifier == null || attachedArtifactUuids == null || attachedArtifactUuids.isEmpty()) {
			return;
		}
		// Pull data for each just-attached artifact so we can read tags.
		Map<UUID, ArtifactData> byUuid = new HashMap<>();
		for (UUID au : attachedArtifactUuids) {
			artifactService.getArtifactData(au).ifPresent(ad -> byUuid.put(au, ad));
		}
		// Group SIGNATURE + SIGNED_PAYLOAD by their signedCommitSha tag.
		Map<String, UUID> sigByCommit = new HashMap<>();
		Map<String, UUID> payloadByCommit = new HashMap<>();
		for (var entry : byUuid.entrySet()) {
			ArtifactData ad = entry.getValue();
			if (ad.getType() == null) continue;
			String subjectTag = tagValue(ad, SignatureArtifactTags.SIGNATURE_SUBJECT);
			String commitShaTag = tagValue(ad, SignatureArtifactTags.SIGNED_COMMIT_SHA);
			if (StringUtils.isBlank(commitShaTag)) continue;
			if (ad.getType() == ArtifactType.SIGNATURE && SignatureSubject.COMMIT.name().equals(subjectTag)) {
				sigByCommit.put(commitShaTag, entry.getKey());
			} else if (ad.getType() == ArtifactType.SIGNED_PAYLOAD) {
				payloadByCommit.put(commitShaTag, entry.getKey());
			}
		}
		for (var sigEntry : sigByCommit.entrySet()) {
			UUID payloadUuid = payloadByCommit.get(sigEntry.getKey());
			if (payloadUuid == null) {
				log.warn("Auto-verify: SIGNATURE artifact {} (sha {}) has no paired SIGNED_PAYLOAD on this SCE — skipping",
						sigEntry.getValue(), sigEntry.getKey());
				continue;
			}
			Map<String, Object> input = new HashMap<>();
			input.put("subjectType", SignatureSubjectType.SCE.name());
			input.put("subjectUuid", sceUuid.toString());
			input.put("signatureArtifactUuid", sigEntry.getValue().toString());
			input.put("signedPayloadArtifactUuid", payloadUuid.toString());
			try {
				signatureVerifier.verify(input, wu);
			} catch (Exception e) {
				log.warn("Auto-verify failed for SCE {} signature {}: {}",
						sceUuid, sigEntry.getValue(), e.getMessage());
			}
		}
	}

	private static String tagValue(ArtifactData ad, String key) {
		if (ad.getTags() == null) return null;
		return ad.getTags().stream()
				.filter(t -> key.equals(t.key()))
				.map(t -> t.value())
				.findFirst()
				.orElse(null);
	}

	@Transactional
	public Boolean replaceArtifact(UUID replaceArtifactUuid ,UUID artifactUuid, UUID releaseUuid, WhoUpdated wu) throws RelizaException {
		sharedReleaseService.getReleaseData(releaseUuid).ifPresent(rd ->
				componentLockService.assertUnlocked(rd.getComponent(), rd.getBranch(),
						LockedOperation.RELEASE_CONTENT));
		Boolean added = false;
		// TPF-36: lock and refresh right before the append (the upload ran before this call,
		// outside the lock); the component-lock check reads the refreshed record, as in addArtifact.
		Optional<Release> rOpt = getFreshReleaseWriteLocked(releaseUuid);
		if (null != artifactUuid && rOpt.isPresent()) {
			ReleaseData rd = ReleaseData.dataFromRecord(rOpt.get());
			assertNotSynthetic(rd, artifactUuid);
			assertNotSynthetic(rd, replaceArtifactUuid);
			// FDAW-5 (C4): the backstop of the check before the upload, under the same row lock an act's
			// commit takes; a refusal rolls the upload's row back with it.
			artifactRetentionLock.assertNotReplaceable(rd.getOrg(), releaseUuid,
					Stream.of(replaceArtifactUuid).filter(Objects::nonNull).toList());
			// An ingested artifact is neither replaced nor listed as a replacement (TPF-195, path 1a).
			if (null != upstreamSnapshotGuard) {
				upstreamSnapshotGuard.refuseIngestedArtifacts(rd.getOrg(),
						Stream.of(replaceArtifactUuid, artifactUuid).filter(Objects::nonNull).toList());
			}
				List<UUID> artifacts = rd.getArtifacts();
				artifacts.remove(replaceArtifactUuid);
				artifacts.add(artifactUuid);
				rd.setArtifacts(artifacts);
				ReleaseUpdateEvent rue = new ReleaseUpdateEvent(ReleaseUpdateScope.ARTIFACT, ReleaseUpdateAction.ADDED,
						null, null, artifactUuid, ZonedDateTime.now(), wu);
				rd.addUpdateEvent(rue);
				ossReleaseService.saveRelease(rOpt.get(), rd, wu);
				added = true;
				sbomComponentService.requestReconcile(releaseUuid);
		}
		return added;
	}

	public BranchData createFeatureSetFromRelease(String featureSetName, ReleaseData rd, UUID org, WhoUpdated wu) throws RelizaException{
		ComponentData cd = getComponentService.getComponentData(rd.getComponent()).get();
		// Use the component's featureBranchVersioning — the canonical schema
		// for non-base branches — rather than the BASE versionSchema. Fall
		// back to the FEATURE_BRANCH default (Branch.Micro) when the
		// component has no setting (older components / migrations).
		String featureSchema = StringUtils.isNotEmpty(cd.getFeatureBranchVersioning())
				? cd.getFeatureBranchVersioning()
				: VersionType.FEATURE_BRANCH.getSchema();
		BranchData bd = BranchData.branchDataFromDbRecord(
			branchService.createBranch(
				featureSetName, cd, null, null, featureSchema, cd.getMarketingVersionSchema(), wu)
		);

		// Inherit IGNORED / TRANSIENT status from the source release's branch
		// (the parent feature set). IGNORED parent entries are also seeded
		// even if they don't appear in the release's resolved dependencies —
		// otherwise the "ignore this component" decision would silently drop
		// off the new feature set, since unwindReleaseDependencies only sees
		// components that were actually integrated. Anything else defaults to
		// REQUIRED so the new feature set's dep set stays explicit.
		Map<UUID, ChildComponent> parentByComponent = new HashMap<>();
		// every source entry, whatever its status: the auto-integrate inclusion setting is carried
		// from the source entry of the same component onto each entry built below
		List<ChildComponent> srcDependencies = List.of();
		if (null != rd.getBranch()) {
			BranchData srcBd = branchService.getBranchData(rd.getBranch()).orElse(null);
			if (srcBd != null && srcBd.getDependencies() != null) {
				srcDependencies = srcBd.getDependencies();
				for (ChildComponent pc : srcBd.getDependencies()) {
					if (pc == null || pc.getUuid() == null) continue;
					if (pc.getStatus() == StatusEnum.IGNORED || pc.getStatus() == StatusEnum.TRANSIENT) {
						parentByComponent.put(pc.getUuid(), pc);
					}
				}
			}
		}

		Set<ReleaseData> components = sharedReleaseService.unwindReleaseDependencies(rd);

		List<ChildComponent> deps = new ArrayList<>();
		Set<UUID> seenComponents = new HashSet<>();
		for (ReleaseData c : components) {
			ChildComponent parent = parentByComponent.get(c.getComponent());
			StatusEnum status = parent != null ? parent.getStatus() : StatusEnum.REQUIRED;
			deps.add(ChildComponent.builder()
				.branch(c.getBranch())
				.release(c.getUuid())
				.status(status)
				.uuid(c.getComponent())
				.autoIntegrateInclusion(BranchService.storedAutoIntegrateInclusion(srcDependencies, c.getComponent(), c.getBranch()))
				.build());
			seenComponents.add(c.getComponent());
		}
		// Pull in any IGNORED parent entries that didn't show up in the
		// release's resolved deps so the ignore decision survives. Branch
		// and isFollowVersion carry over for parity with the parent config;
		// release is left null since the parent's pinned release belonged to
		// the source feature set's lineage, not this new one.
		for (ChildComponent parent : parentByComponent.values()) {
			if (parent.getStatus() != StatusEnum.IGNORED) continue;
			if (!seenComponents.add(parent.getUuid())) continue;
			deps.add(ChildComponent.builder()
				.uuid(parent.getUuid())
				.branch(parent.getBranch())
				.status(StatusEnum.IGNORED)
				.isFollowVersion(parent.getIsFollowVersion())
				.autoIntegrateInclusion(parent.getAutoIntegrateInclusion())
				.build());
		}
		BranchDto branchDto = BranchDto.builder()
		.uuid(bd.getUuid())
		.autoIntegrate(AutoIntegrateState.DISABLED)
		.dependencies(deps)
		.build();
		
		bd = branchService.updateBranch(branchDto, wu);

		return bd;
	}
	
	public UUID getResourceGroupForReleaseData (ReleaseData rd) {
		UUID rg = CommonVariables.DEFAULT_RESOURCE_GROUP;
		var pdo = getComponentService.getComponentData(rd.getComponent());
		if (null != pdo.get().getResourceGroup()) {
			rg = pdo.get().getResourceGroup();
		}
		return rg;
	}


	public void saveAll(List<Release> releases){
		repository.saveAll(releases);
	}
	/**
	 * Manual-trigger entry point for auto-integrate (the "Trigger Auto
	 * Integrate" button on the feature-set settings UI). Annotated
	 * {@code @Transactional} so the entire downstream chain — version
	 * assignment, product release create, post-save side-effects
	 * (triggers, env approval, follow-instance update) — runs in a
	 * single tx. Without this, the chain runs tx-less:
	 * {@code createProductRelease → this.createRelease} is a same-class
	 * call so {@code createRelease}'s own {@code @Transactional} is
	 * bypassed by the proxy, and downstream {@code findByIdWriteLocked}
	 * (pessimistic lock) calls in InstanceService blow up with
	 * "Query requires transaction be in progress". The
	 * auto-integrate-from-child path doesn't hit this because it runs
	 * inside the child release's createRelease tx, which propagates
	 * through the same-class chain via thread-local.
	 */
	/** Scheduler drain of releases queued for product auto-integration. */
	public void processPendingAutoIntegrate (int batchLimit) {
		ossReleaseService.processPendingAutoIntegrate(batchLimit);
	}

	/** Drive product auto-integration for one queued release (off-request worker). */
	public void processAutoIntegrateForRelease (UUID releaseUuid) {
		ossReleaseService.processAutoIntegrateForRelease(releaseUuid);
	}

	/** Drive product auto-integration for a batch's queued releases (off-request worker). */
	public void processAutoIntegrateForBatch (List<UUID> releaseUuids) {
		ossReleaseService.processAutoIntegrateForBatch(releaseUuids);
	}

	/** Row note of a chosen dependency release that belongs to another organization (never a parent). */
	static final String FOREIGN_RELEASE_NOTE = "release belongs to another organization and cannot be a parent";

	/** Top-level note when createProductRelease declines; the detail is in the server log. */
	static final String CREATE_DECLINED_NOTE = "the product release was not created: see the server log"
			+ " (cycle, unreferenceable parent or create error)";

	/**
	 * The auto-integrate dry run: what autoIntegrateFeatureSetOnDemand would do on this feature set right
	 * now and why, with one row per effective dependency. Read-only: writes nothing, mints no version,
	 * takes no row lock (the read-only transaction makes Postgres refuse any locking read). Knows no
	 * caller: same-organization rows carry their release facts, the per-caller redaction is the
	 * fetcher's. A chosen release of another organization is redacted here and stops the create.
	 */
	@Transactional(readOnly = true)
	public AutoIntegrateEvaluation evaluateAutoIntegrate (BranchData bd) {
		List<ChildComponent> dependencies = dependencyPatternService.resolveEffectiveDependencies(bd);
		List<AutoIntegrateDependencyRow> rows = new ArrayList<>(dependencies.size());
		Set<UUID> releasesToMatch = new LinkedHashSet<>();
		List<ParentRelease> parents = new LinkedList<>();
		boolean blocking = false;
		boolean foreign = false;
		for (ChildComponent cp : dependencies) {
			AutoIntegrateRef componentRef = new AutoIntegrateRef(cp.getUuid(),
					getComponentService.getComponentData(cp.getUuid()).map(ComponentData::getName).orElse(null));
			Optional<BranchData> odepBranch = (null != cp.getBranch()) ? branchService.getBranchData(cp.getBranch())
					: Optional.empty();
			AutoIntegrateRef branchRef = (null != cp.getBranch())
					? new AutoIntegrateRef(cp.getBranch(), odepBranch.map(BranchData::getName).orElse(null))
					: null;
			AutoIntegrateReleaseSource source = AutoIntegrateReleaseSource.NONE;
			Optional<ReleaseData> chosen = Optional.empty();
			String note;
			// IGNORED first, then excluded from auto-integrate, then pinned: a pinned entry set to
			// DISABLED is not composed (the pin says which release, the setting says whether at all)
			boolean excluded = false;
			if (cp.getStatus() == StatusEnum.IGNORED) {
				note = "ignored";
			} else if (cp.effectiveAutoIntegrateInclusion() == AutoIntegrateInclusion.DISABLED) {
				excluded = true;
				note = AutoIntegrateDependencyRow.EXCLUDED_NOTE;
			} else if (null != cp.getRelease()) {
				source = AutoIntegrateReleaseSource.PINNED;
				chosen = sharedReleaseService.getReleaseData(cp.getRelease());
				note = chosen.isPresent() ? "pinned" : "pinned release " + cp.getRelease() + " not found";
			} else if (null == cp.getBranch()) {
				note = "no branch set on this dependency";
			} else if (odepBranch.isEmpty()) {
				note = "branch " + cp.getBranch() + " not found";
			} else {
				String branchName = odepBranch.get().getName();
				chosen = sharedReleaseService.getReleaseDataOfBranch(bd.getOrg(), cp.getBranch(), ReleaseLifecycle.ASSEMBLED);
				if (chosen.isPresent()) {
					source = AutoIntegrateReleaseSource.LATEST_ASSEMBLED;
					note = "latest " + chosen.get().getLifecycle() + " release of branch " + branchName;
				} else if (!bd.getOrg().equals(odepBranch.get().getOrg())) {
					// another organization's branch: its lifecycles and versions are not this caller's to see
					note = "no release on branch " + branchName;
				} else {
					Optional<ReleaseData> latest = sharedReleaseService
							.getLatestNonCancelledOrRejectedReleaseDataOfBranch(cp.getBranch());
					note = latest.isPresent()
							? "no ASSEMBLED release on branch " + branchName + "; latest is "
									+ latest.get().getLifecycle() + " " + latest.get().getVersion()
							: "no release on branch " + branchName;
				}
			}
			AutoIntegrateReleaseRef releaseRef = null;
			if (chosen.isPresent()) {
				ReleaseData rd = chosen.get();
				if (!bd.getOrg().equals(rd.getOrg())) {
					// nothing of another organization's release leaves the evaluator
					note = FOREIGN_RELEASE_NOTE;
					foreign = true;
					if (cp.getStatus() == StatusEnum.REQUIRED) blocking = true;
				} else {
					releaseRef = releaseRefOf(rd);
					releasesToMatch.add(rd.getUuid());
					parents.add(ParentRelease.minimalParentReleaseFactory(rd.getUuid(), null));
				}
			} else if (cp.getStatus() == StatusEnum.REQUIRED && !excluded) {
				// an excluded REQUIRED entry never blocks: it is not part of the new release
				blocking = true;
			}
			rows.add(new AutoIntegrateDependencyRow(componentRef, branchRef, cp.getStatus(), source, releaseRef, note));
		}
		List<AutoIntegrateDependencyRow> unmodifiableRows = Collections.unmodifiableList(rows);

		if (bd.getAutoIntegrate() != AutoIntegrateState.ENABLED) {
			return new AutoIntegrateEvaluation(AutoIntegrateOutcome.AUTO_INTEGRATE_DISABLED, null, null,
					unmodifiableRows, null, null);
		}
		if (blocking) {
			return new AutoIntegrateEvaluation(AutoIntegrateOutcome.REQUIRED_DEPENDENCY_WITHOUT_RELEASE, null, null,
					unmodifiableRows, null, null);
		}
		if (foreign) {
			return new AutoIntegrateEvaluation(AutoIntegrateOutcome.CREATE_FAILED, null, null,
					unmodifiableRows, FOREIGN_RELEASE_NOTE, null);
		}
		Optional<ReleaseData> existing = matchToProductRelease(bd.getUuid(), releasesToMatch);
		if (existing.isPresent()) {
			return new AutoIntegrateEvaluation(AutoIntegrateOutcome.MATCHING_PRODUCT_RELEASE_EXISTS,
					releaseRefOf(existing.get()), null, unmodifiableRows, null, null);
		}
		try {
			// the mint's own lock check (VersionAssignmentService.getSetNewVersionWrapper), same arguments
			componentLockService.assertUnlocked(null, bd.getUuid(), LockedOperation.VERSION_ASSIGNMENT);
		} catch (ActionRefusedException e) {
			return new AutoIntegrateEvaluation(AutoIntegrateOutcome.CREATE_FAILED, null, null,
					unmodifiableRows, e.getMessage(), e.getMessage());
		}
		ActionEnum action = ActionEnum.BUMP;
		try {
			action = ossReleaseService.getLargestActionFromComponents(bd.getComponent(), bd.getUuid(), parents);
		} catch (RelizaException e) {
			log.error("Error calculating version action for the auto-integrate preview of feature set "
					+ bd.getUuid(), e);
		}
		String projectedVersion = versionAssignmentService.getCurrentNextVersion(bd.getUuid(), action,
				VersionTypeEnum.DEV);
		return new AutoIntegrateEvaluation(AutoIntegrateOutcome.WOULD_CREATE, null, projectedVersion,
				unmodifiableRows, null, null);
	}

	private static AutoIntegrateReleaseRef releaseRefOf (ReleaseData rd) {
		return new AutoIntegrateReleaseRef(rd.getUuid(), rd.getVersion(), rd.getLifecycle(), rd.getCreatedDate());
	}

	/** Parents of the create, in row order, from the service's own (unredacted) evaluation. */
	private static List<ParentRelease> parentsOf (AutoIntegrateEvaluation ev) {
		List<ParentRelease> parents = new LinkedList<>();
		for (AutoIntegrateDependencyRow row : ev.dependencies()) {
			if (null != row.release()) {
				parents.add(ParentRelease.minimalParentReleaseFactory(row.release().uuid(), null));
			}
		}
		return parents;
	}

	/**
	 * autoIntegrateFeatureSetOnDemand with the explanation beside the result. Re-evaluates at call time
	 * and creates only on WOULD_CREATE. A lock is reported as CREATE_FAILED with the refusal text, never
	 * thrown. Catches only the two expected create-step exceptions; anything else surfaces as a server error.
	 */
	@Transactional
	public AutoIntegrateResult autoIntegrateFeatureSetOnDemandExplained (BranchData bd) {
		log.info("PSDEBUG: autointegrate feature set on demand for bd = " + bd.getUuid());
		AutoIntegrateEvaluation ev = evaluateAutoIntegrate(bd);
		if (ev.outcome() != AutoIntegrateOutcome.WOULD_CREATE) {
			return new AutoIntegrateResult(Optional.empty(), ev);
		}
		try {
			Optional<UUID> created = ossReleaseService.createProductRelease(bd, bd.getOrg(), parentsOf(ev));
			if (created.isPresent()) return new AutoIntegrateResult(created, ev);
			return new AutoIntegrateResult(Optional.empty(),
					ev.withOutcome(AutoIntegrateOutcome.CREATE_FAILED, CREATE_DECLINED_NOTE));
		} catch (IllegalStateException e) {
			// mint exhaustion in createProductRelease; the text names only this feature set
			log.error("Auto-integrate of feature set " + bd.getUuid() + " could not mint a version", e);
			return new AutoIntegrateResult(Optional.empty(),
					ev.withOutcome(AutoIntegrateOutcome.CREATE_FAILED, e.getMessage()));
		} catch (ActionRefusedException e) {
			// a lock taken between the evaluation and the mint's own check
			return new AutoIntegrateResult(Optional.empty(), ev.withLockRefusal(e.getMessage()));
		}
	}

	@Transactional
	public Optional<UUID> autoIntegrateFeatureSetOnDemand (BranchData bd) {
		AutoIntegrateResult r = autoIntegrateFeatureSetOnDemandExplained(bd);
		if (null != r.evaluation().lockRefusal()) {
			// today's client error on a locked product or feature set, same text, nothing written
			throw new ActionRefusedException(r.evaluation().lockRefusal());
		}
		return r.release();
	}
	
	public Optional<ReleaseData> getReleaseDataFromProgrammaticInput (ReleaseApprovalProgrammaticInput rapi) throws RelizaException {
		Optional<ReleaseData> ord = Optional.empty();
		if (null != rapi.release()) {
			ord = sharedReleaseService.getReleaseData(rapi.release());
		} else {
			ord = getReleaseDataByComponentAndVersion(rapi.component(), rapi.version());
		}
		return ord;
	}
	
	public void computeReleaseMetrics (UUID releaseId, boolean onRescan) {
		Optional<Release> or = sharedReleaseService.getRelease(releaseId);
		if (or.isPresent()) {
			boolean metricsChanged;
			if (onRescan) {
				metricsChanged = releaseMetricsComputeService.computeReleaseMetricsOnRescan(releaseId);
			} else {
				metricsChanged = releaseMetricsComputeService.computeReleaseMetricsOnNonRescan(or.get());
			}
			if (metricsChanged) ossReleaseService.processRelease(releaseId);
		} else {
			log.warn("Attempted to compute metrics for non-existent release = " + releaseId);
		}
	}
	
	/**
	 * Run one metrics-compute finder in its own transaction with JIT disabled
	 * for that transaction only (SET LOCAL). The finders' jsonb-heavy plans
	 * carry wildly inflated cost estimates — set-returning jsonb functions
	 * default to 100 rows and jsonb operator selectivities are flat guesses —
	 * which pushes every tick's plan over jit_above_cost and pays 40-315ms of
	 * LLVM compile per execution for queries that usually return zero rows.
	 * SET LOCAL reverts at commit, so nothing else on the connection is
	 * affected when it returns to the pool.
	 */
	private <T> List<T> findForMetricsComputeJitOff (Supplier<List<T>> finder) {
		TransactionTemplate tx = new TransactionTemplate(transactionManager);
		return tx.execute(status -> {
			entityManager.createNativeQuery("SET LOCAL jit = off").executeUpdate();
			// Bound every finder: these run on the shared scheduler thread, so a
			// pathological plan on one instance (observed: the deliverables
			// expansion timing out) must fail fast into its path's catch instead
			// of stretching the whole tick — and with it scanning, reconciles,
			// and every other metrics path — by the full DB-side timeout.
			// Healthy instances finish these in milliseconds.
			entityManager.createNativeQuery("SET LOCAL statement_timeout = '10s'").executeUpdate();
			return finder.get();
		});
	}

	/**
	 * Per-tick metrics compute, in two lanes over the same eligibility predicate (TPF-138).
	 * The RECENT lane runs first: the eligible releases created in the last
	 * {@code recentWindowMinutes}, oldest-created first, at most {@code recentLimit}. The
	 * normal lane runs after it: the eligible releases oldest-touched first, at most
	 * {@code limit}. Budgets are additive and the batches are loaded and computed one after
	 * the other, so the in-memory peak stays one batch of candidates. Whichever rows do not
	 * fit this tick land on the next -- both lanes are oldest-first, which guarantees forward
	 * progress and no starvation under a backlog.
	 */
	/** Last [METRICS-BACKLOG] emission; null => eligible to fire on the first pressured tick. */
	private final java.util.concurrent.atomic.AtomicReference<java.time.Instant> lastMetricsBacklogReport =
			new java.util.concurrent.atomic.AtomicReference<>();

	/**
	 * Backlog size above which the metrics queue counts as UNDER PRESSURE. Two
	 * things key off it: products are deferred to the back of the queue so every
	 * compute slot goes to components (see the drain-mode block below), and the
	 * hourly [METRICS-BACKLOG] gauge is emitted. Below it the queue is draining
	 * within a few ticks and needs neither, so the backend stays silent.
	 */
	static final long METRICS_BACKLOG_PRESSURE_THRESHOLD = 1000;

	/** How many held releases the [METRICS-UNFINISHED] read of a tick lists at most (TPF-329). */
	static final int METRICS_UNFINISHED_REPORT_LIMIT = 20;

	/** Size above which {@link #reportedMetricsComputeHolds} is emptied (TPF-329). */
	static final int METRICS_UNFINISHED_REPORTED_MAX = 1000;

	/**
	 * TPF-329: the [METRICS-UNFINISHED] lines already written in this process, release uuid to the end of
	 * the hold reported (empty for a refused claim). Keeps the rate of those lines to one per release and
	 * hold; it is memory of the process on purpose: after a restart each line is written once more, in
	 * the first tick, when the operator looks for the release that ended the process.
	 */
	private final ConcurrentHashMap<UUID, String> reportedMetricsComputeHolds = new ConcurrentHashMap<>();

	private void rememberReportedMetricsComputeHold(UUID release, String claimedUntil) {
		if (reportedMetricsComputeHolds.size() > METRICS_UNFINISHED_REPORTED_MAX) reportedMetricsComputeHolds.clear();
		reportedMetricsComputeHolds.put(release, claimedUntil);
	}

	/**
	 * TPF-329, line L1: names each release in the pool that the tick holds after an attempt that did not
	 * finish, once per release and hold. Its own try: a failure of this read costs the line only.
	 */
	private void reportReleasesHeldByMetricsComputeClaim() {
		List<MetricsComputeHold> held;
		try {
			held = findForMetricsComputeJitOff(
					() -> repository.findReleasesHeldByMetricsComputeClaim(METRICS_UNFINISHED_REPORT_LIMIT));
		} catch (Exception e) {
			log.error("[compute metrics scheduler]: the read of the releases held after an unfinished metrics compute failed", e);
			return;
		}
		for (MetricsComputeHold h : held) {
			String claimedUntil = null != h.getClaimedUntil() ? h.getClaimedUntil() : "";
			if (claimedUntil.equals(reportedMetricsComputeHolds.get(h.getUuid()))) continue;
			rememberReportedMetricsComputeHold(h.getUuid(), claimedUntil);
			log.error("[METRICS-UNFINISHED] release {}: an attempt to compute its metrics did not finish ({} in a row);"
					+ " the process ended or was stopped during it. Not computed again before {}. To compute it now use"
					+ " the findings recompute of the release (mutation recomputeReleaseFindings)",
					h.getUuid(), h.getUnfinishedCount(), claimedUntil);
		}
	}

	protected void computeMetricsForAllUnprocessedReleases (int limit, int recentLimit, int recentWindowMinutes) {
		// One eligible-count per tick, shared by the pressure gauge and the
		// drain-mode gate below (the count is served by the V73 partial index, so
		// it is pool-sized rather than table-sized -- but there is no reason to
		// pay for it twice). -1 => the count failed; treated as "no pressure",
		// which keeps a failing count from silently enabling drain mode.
		long eligibleBefore = -1;
		try {
			eligibleBefore = repository.countReleasesEligibleForMetricsCompute();
		} catch (Exception e) {
			log.error("metrics backlog count failed: {}", e.getMessage(), e);
		}

		// Backlog gauge: hourly, and ONLY under pressure. A queue below the
		// threshold drains within a few ticks, so reporting it is noise -- the
		// signal an operator wants is "the backlog is not keeping up". A release
		// genuinely stuck (rather than merely queued) is reported independently by
		// the per-release incomplete-attempts warning in ReleaseMetricsComputeService,
		// which does not depend on this gauge. log.error by request: monitored signal.
		if (eligibleBefore > METRICS_BACKLOG_PRESSURE_THRESHOLD) {
			java.time.Instant lastReport = lastMetricsBacklogReport.get();
			if (lastReport == null
					|| lastReport.isBefore(java.time.Instant.now().minus(java.time.Duration.ofHours(1)))) {
				log.error("[METRICS-BACKLOG] {} release(s) eligible for metrics compute (drained up to {} per tick)",
						eligibleBefore, limit);
				lastMetricsBacklogReport.set(java.time.Instant.now());
			}
		}

		reportReleasesHeldByMetricsComputeClaim();

		log.debug("[compute metrics scheduler]: start compute metrics run (limit={})", limit);
		// The artifact-driven finders compare art.lastScanned against each release's own
		// lastScanned (per-release, no global cutoff). See VariableQueries comments for
		// why the prior global :cutoffTimestamp was wrong.
		//
		// Each finder + its corresponding compute is isolated in its own try/catch.
		// Without this, a SQL-level failure on one finder (statement cancellation,
		// timeout, transient DB error) would short-circuit the whole tick and the
		// later finders' releases would silently wait a minute. The downstream
		// per-release loop in computeMetricsForReleaseList already isolates failures
		// for individual releases; this layer adds the same protection across the
		// finder/path boundary.
		// Concurrent: shared across the parallel compute workers.
		Set<UUID> dedupProcessedReleases = java.util.concurrent.ConcurrentHashMap.newKeySet();
		// Drain mode: while the eligible backlog dwarfs the window, spend every
		// compute slot on COMPONENT releases and defer products to the back of
		// the oldest-first queue (deferMetricsRecompute bump). Rationale: each
		// component compute touches its containing products anyway, so a product
		// computed mid-drain is recomputed after every later child -- during a
		// large backlog that is almost pure waste. Deferred products are each
		// computed exactly once, after their children settle. Below the
		// threshold (steady state) behavior is unchanged: products compute
		// eagerly for freshness. eligibleBefore == -1 (count failed) stays out
		// of drain mode by construction.
		boolean drainMode = eligibleBefore > METRICS_BACKLOG_PRESSURE_THRESHOLD;

		// RECENT lane (TPF-138), first: the eligible releases created inside the window,
		// oldest-created first, capped at recentLimit. Its parallel compute returns only
		// when every shard is done, so every recent row is attempted before the first
		// normal-lane row. Products are computed here in drain mode too: a deferral bumps
		// last_updated_date, not created_date, so a deferred recent product would be
		// re-selected by this lane and re-deferred every tick until it aged out.
		try {
			List<MetricsComputeCandidate> recentReleases = findForMetricsComputeJitOff(
					() -> repository.findReleasesForMetricsComputeRecent(recentWindowMinutes, recentLimit));
			log.debug("[compute metrics scheduler]: recent lane size = {}", recentReleases.size());
			computeMetricsForReleaseListParallel(recentReleases, dedupProcessedReleases);
		} catch (Exception e) {
			log.error("[compute metrics scheduler]: recent lane failed", e);
		}

		// RETIRED: the BY_ARTIFACT_DIRECT, BY_SCE and BY_OUTBOUND_DELIVERABLES
		// finders used to live here (BY_ARTIFACT_DIRECT last, after it too began
		// hitting the 10s fail-fast timeout under grown touch traffic).
		//
		// All three asked the same question by brute force -- "does any artifact reachable
		// from this release have a newer lastScanned than the release?" -- by expanding
		// the entire variants x deliverables x artifacts (and source_code_entries x
		// artifacts) jsonb topology on EVERY tick, before any selective filter. Their
		// cost therefore grew with total instance data rather than with what changed,
		// and on large instances both timed out every minute, stretching the whole
		// shared scheduler tick by the DB timeout.
		//
		// They are replaced by event-driven pushes that mark exactly the affected
		// releases at the moment the answer changes, leaving BY_UPDATE to pick them up:
		//   * artifact scanned   -> SharedArtifactService.saveArtifactMetrics calls
		//                           touchReleasesByScannedDeliverableArtifact +
		//                           touchReleasesByScannedSceArtifact (the single
		//                           chokepoint every artifact-metrics write passes);
		//   * artifact attached  -> DeliverableService.addArtifact and
		//                           SourceCodeEntryService.addArtifact call the same
		//                           touches, covering an ALREADY-scanned artifact being
		//                           attached later (no metrics write, release row
		//                           otherwise untouched -- the one case the polls caught
		//                           that the scan-time touch alone does not).
		//
		// Do not reintroduce a poll here without first checking whether a touch point is
		// missing instead: a poll that scans the whole estate to find the few rows that
		// changed is the shape that failed. See
		// backend/ai-plans/metrics-finder-retirement.md.

		try {
			var byUpdate = findForMetricsComputeJitOff(() -> repository.findReleasesForMetricsComputeByUpdate(limit));
			// Drop the rows the recent lane already claimed this tick BEFORE the drain
			// partition (TPF-138 D3): the deferral below runs on the finder's rows, ahead of
			// the dedup claim inside computeMetricsForReleaseList, so without this filter a
			// recent product the recent lane attempted (and left eligible) would be deferred
			// in the same tick. At this point the dedup set holds exactly the recent lane's rows.
			List<MetricsComputeCandidate> releasesByUpdateDate = new ArrayList<>(byUpdate.size());
			for (MetricsComputeCandidate r : byUpdate) {
				if (!dedupProcessedReleases.contains(r.getUuid())) releasesByUpdateDate.add(r);
			}
			log.debug("[compute metrics scheduler]: releases by updated date del size = " + releasesByUpdateDate.size());
			// for (var r : releasesByUpdateDate) log.debug("[compute metrics scheduler]: release by upd uuid = " + r.getUuid());
			if (drainMode) {
				List<MetricsComputeCandidate> componentReleases = new LinkedList<>();
				List<MetricsComputeCandidate> productReleases = new LinkedList<>();
				for (MetricsComputeCandidate r : releasesByUpdateDate) {
					if (isProductRelease(r)) productReleases.add(r);
					else componentReleases.add(r);
				}
				if (componentReleases.isEmpty()) {
					// Tail of the drain: the window is products-only, so there is
					// nothing left to defer BEHIND -- deferring now would only
					// recycle the same rows forever (livelock). Compute them.
					computeMetricsForReleaseListParallel(productReleases, dedupProcessedReleases);
				} else {
					for (MetricsComputeCandidate p : productReleases) {
						repository.deferMetricsRecompute(p.getUuid());
					}
					computeMetricsForReleaseListParallel(componentReleases, dedupProcessedReleases);
				}
			} else {
				computeMetricsForReleaseListParallel(releasesByUpdateDate, dedupProcessedReleases);
			}
		} catch (Exception e) {
			log.error("[compute metrics scheduler]: byUpdate path failed", e);
		}

		log.debug("processed releases size for metrics = " + dedupProcessedReleases.size());

		if (drainMode) {
			// Eager product pass skipped: it recomputes the just-touched products
			// IMMEDIATELY, every tick -- during a drain a product whose children
			// trickle across N ticks would be recomputed ~N times. The touch that
			// markContainingProductsStale already wrote sends each product to the
			// back of the oldest-first queue, where BY_UPDATE computes it exactly
			// once after its children settle.
			log.debug("[compute metrics scheduler]: drain mode -- eager product pass skipped");
		} else {
			try {
				var productReleases = findProductReleasesFromComponentsForMetrics(dedupProcessedReleases, limit);
				computeMetricsForReleaseList(productReleases, dedupProcessedReleases);
				log.debug("processed product releases size for metrics = " + productReleases.size());
			} catch (Exception e) {
				log.error("[compute metrics scheduler]: productReleases cascade failed", e);
			}
		}


		log.debug("[compute metrics scheduler]: end compute metrics run");
	}
	
	/**
	 * Cap the per-tick product-release derivation at {@code limit} so the cascade from
	 * many recomputed component releases doesn't blow up the in-memory batch. Anything
	 * past the cap waits for the next tick — fairness comes from the FIFO walk over the
	 * already-bounded input set.
	 */
	/**
	 * Drain-mode classifier: a release with parent (component) releases is a
	 * product release. The finder computes the flag in SQL (a non-empty
	 * parentReleases array), so no record is loaded and no component looked
	 * up. Verified against live data
	 * (psclaude, 2026-07-27): of 3607 releases under COMPONENT-typed
	 * components, ZERO carry a non-empty parentReleases (no false positives);
	 * of 895 under PRODUCT-typed components, 732 carry it -- the remainder
	 * (products with nothing integrated yet) classify as components and
	 * compute normally, which is benign: with no children their compute is
	 * cheap and nothing ever re-touches them mid-drain. A row whose
	 * parentReleases is missing or not an array classifies as a component
	 * and computes normally, so a bad row can never be starved by the
	 * drain-mode partition.
	 */
	private static boolean isProductRelease (MetricsComputeCandidate r) {
		return Boolean.TRUE.equals(r.getProduct());
	}

	/**
	 * The products of the releases this tick processed, as candidates: the organization of each
	 * processed release and its products' candidate columns are read, never a whole row. A
	 * processed release deleted since is skipped.
	 */
	private List<MetricsComputeCandidate> findProductReleasesFromComponentsForMetrics (Set<UUID> dedupProcessedReleases, int limit) {
		Set<UUID> dedupReleases = new HashSet<>();
		List<MetricsComputeCandidate> productReleases = new LinkedList<>();
		if (null != dedupProcessedReleases && !dedupProcessedReleases.isEmpty()) {
			for (UUID dpr : dedupProcessedReleases) {
				if (productReleases.size() >= limit) break;
				Optional<String> org = repository.findOrgOfRelease(dpr);
				if (org.isEmpty()) continue;
				List<MetricsComputeCandidate> wipProducts = repository.findProductMetricsCandidatesByRelease(org.get(),
						dpr.toString());
				if (null != wipProducts && !wipProducts.isEmpty()) {
					for (MetricsComputeCandidate p : wipProducts) {
						if (productReleases.size() >= limit) break;
						if (!dedupProcessedReleases.contains(p.getUuid()) && !dedupReleases.contains(p.getUuid())) {
							productReleases.add(p);
							dedupReleases.add(p.getUuid());
						}
					}
				}
			}
		}
		return productReleases;
	}

	/** Worker count for the parallel metrics pass (default 3; the default batch limit in
	 * SchedulingService, 102, is divisible by it so shards stay even). Configurable via
	 * relizaprops.metricsComputeWorkers / the METRICS_COMPUTE_WORKERS env var; at least 1. */
	@Value("${relizaprops.metricsComputeWorkers:3}")
	private int metricsComputeWorkersSetting;

	private int metricsComputeWorkers = 3;

	/** Dedicated pool -- thread naming is load-bearing for ops (thread dumps
	 * must attribute compute work); daemon so it never blocks shutdown. Built
	 * once the worker count is injected. */
	private java.util.concurrent.ExecutorService metricsComputePool;

	@PostConstruct
	void initMetricsComputePool () {
		metricsComputeWorkers = Math.max(1, metricsComputeWorkersSetting);
		metricsComputePool = java.util.concurrent.Executors.newFixedThreadPool(metricsComputeWorkers, runnable -> {
			Thread t = new Thread(runnable);
			t.setName("metrics-compute-" + t.threadId());
			t.setDaemon(true);
			return t;
		});
	}

	/**
	 * Parallel wrapper over {@link #computeMetricsForReleaseList}: round-robins
	 * the batch across the configured number of workers and blocks
	 * until all shards finish, so the tick still ends when the whole batch is done. Safe because each release's compute is
	 * an independent transaction with its own row lock, the dedup set is
	 * concurrent, and the containing-product pushes run after each compute commits, one
	 * product row per transaction (ReleaseMetricsComputeService, TPF-272). Tiny batches skip the
	 * dispatch overhead and run inline.
	 */
	private void computeMetricsForReleaseListParallel(List<MetricsComputeCandidate> releaseList,
			Set<UUID> dedupProcessedReleases) {
		if (releaseList.isEmpty()) return;
		// TPF-329: a release whose earlier attempt did not finish is computed alone, after the
		// shards have returned, on this thread. The workers share one heap: retried together,
		// the up to three releases in flight at a process end would end together again, and the
		// bystanders would climb the hold schedule with the release that is the cause.
		List<MetricsComputeCandidate> fresh = new ArrayList<>(releaseList.size());
		List<MetricsComputeCandidate> afterUnfinished = new LinkedList<>();
		for (MetricsComputeCandidate r : releaseList) {
			if (hasUnfinishedMetricsCompute(r)) afterUnfinished.add(r);
			else fresh.add(r);
		}
		computeMetricsForReleaseListSharded(fresh, dedupProcessedReleases);
		if (afterUnfinished.isEmpty() || Thread.currentThread().isInterrupted()) return;
		computeMetricsForReleaseList(afterUnfinished, dedupProcessedReleases);
	}

	private static boolean hasUnfinishedMetricsCompute(MetricsComputeCandidate r) {
		Integer unfinished = r.getMetricsComputeUnfinishedCount();
		return null != unfinished && unfinished > 0;
	}

	private void computeMetricsForReleaseListSharded(List<MetricsComputeCandidate> releaseList,
			Set<UUID> dedupProcessedReleases) {
		if (releaseList.isEmpty()) return;
		if (releaseList.size() <= metricsComputeWorkers) {
			computeMetricsForReleaseList(releaseList, dedupProcessedReleases);
			return;
		}
		List<List<MetricsComputeCandidate>> shards = new ArrayList<>(metricsComputeWorkers);
		for (int i = 0; i < metricsComputeWorkers; i++) shards.add(new LinkedList<>());
		int i = 0;
		for (MetricsComputeCandidate r : releaseList) shards.get(i++ % metricsComputeWorkers).add(r);
		List<java.util.concurrent.Callable<Void>> tasks = new ArrayList<>(metricsComputeWorkers);
		for (List<MetricsComputeCandidate> shard : shards) {
			tasks.add(() -> {
				computeMetricsForReleaseList(shard, dedupProcessedReleases);
				return null;
			});
		}
		try {
			for (var f : metricsComputePool.invokeAll(tasks)) {
				try {
					f.get();
				} catch (java.util.concurrent.ExecutionException ee) {
					// computeMetricsForReleaseList isolates per-release failures,
					// so a shard-level throw is unexpected -- surface it loudly.
					log.error("metrics compute worker shard failed", ee.getCause());
				}
			}
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
			log.error("parallel metrics pass interrupted; unprocessed releases retried next tick");
		}
	}

	private void computeMetricsForReleaseList(List<MetricsComputeCandidate> releaseList,
			Set<UUID> dedupProcessedReleases) {
		// Per-release try/catch — without this, a single bad release in the
		// batch propagates through Stream.forEach and aborts every release
		// after it in the same tick. The aborted releases then stay matched
		// by their respective finder predicates (notably BY_UPDATE) and
		// look like they're stuck in a 1-minute loop — except the loop is
		// "find them, hit the poison pill, skip them, repeat next tick."
		//
		// Skipping a single release silently is the right tradeoff: the
		// finder will re-pick it next tick if it still qualifies, and the
		// failure surface (logged here) is enough for an operator to find
		// the actual problem release.
		for (MetricsComputeCandidate r : releaseList) {
			// Heap guard (same contract as the SbomComponentService sweeps):
			// each compute loads a release with its fat metrics jsonb, so
			// under heap pressure we stop the batch here -- every unprocessed
			// release still matches its finder predicate and is re-picked next
			// tick, exactly like the poison-pill skip below. The retry text
			// goes on the abort line only: after a mere GC the batch goes on.
			if (HeapPressureGuard.checkAndMaybeGc(log, "release metrics compute", null,
					"remaining releases in this batch retried next tick.")) {
				return;
			}
			// Atomic check-and-claim: with the parallel pass the set is shared
			// across workers, and contains-then-add is a race window.
			if (!dedupProcessedReleases.add(r.getUuid())) continue;
			// TPF-329: the claim is written and committed before the compute starts (this loop
			// runs in no transaction), so it holds when the process ends during the compute and
			// is read by SQL on every node. No compute runs without a committed claim.
			if (!claimForMetricsCompute(r)) continue;
			// Throwable, not Exception. An Error thrown in here used to skip the fence below and
			// leave the batch entirely, so the same release was re-picked at the head of every
			// tick for ever -- which is what maxAttempts=2845 on one release was telling us.
			boolean computed = SchedulerGuard.runIsolated("release metrics " + r.getUuid(), () -> {
				boolean metricsChanged = releaseMetricsComputeService.computeReleaseMetricsOnRescan(r.getUuid());
				if (metricsChanged) ossReleaseService.processRelease(r.getUuid());
			});
			if (!computed) {
				// Poison-pill fence: a throwing compute leaves no state change, so the
				// same row is re-picked at the head of the finder order every tick —
				// grinding the same failure and starving younger rows behind it.
				// Escalating backoff (same schedule as incomplete computes; first
				// attempts free) keeps it retrying without monopolizing the batch.
				try {
					repository.recordMetricsComputeIncomplete(r.getUuid(),
							ReleaseMetricsComputeService.nextMetricsComputeBackoffSecondsAfter(r.getMetricsComputeFailureCount()));
				} catch (Exception fenceEx) {
					log.error("Failed to fence release {} after metrics compute failure",
							r.getUuid(), fenceEx);
				}
			} else {
				// TPF-329: the compute returned inside the process, so it leaves no claim, whatever
				// it wrote. Usually its clear or incomplete record already removed it and this
				// matches no row; it covers the endings that write neither.
				try {
					repository.dropMetricsComputeClaim(r.getUuid());
				} catch (Exception dropEx) {
					log.error("Failed to drop the metrics compute claim of release {}", r.getUuid(), dropEx);
				}
			}
		}
	}

	/**
	 * TPF-329: claim {@code r} for one compute of the tick, sized on its unfinished count. False when the
	 * claim was refused (an earlier attempt did not finish and its hold has not ended, another worker or
	 * node holds it, or the release is gone; line L3) or could not be written; the release is then not
	 * computed in this pass. Line L2 before a retry after an unfinished attempt.
	 */
	private boolean claimForMetricsCompute(MetricsComputeCandidate r) {
		Integer unfinished = r.getMetricsComputeUnfinishedCount();
		int holdSeconds = ReleaseMetricsComputeService.metricsComputeClaimSecondsAfter(unfinished);
		int claimed;
		try {
			claimed = repository.claimMetricsCompute(r.getUuid(), holdSeconds);
		} catch (Exception claimEx) {
			log.error("Failed to claim release {} for its metrics compute; not computed in this pass", r.getUuid(), claimEx);
			return false;
		}
		if (claimed < 1) {
			if (!reportedMetricsComputeHolds.containsKey(r.getUuid())) {
				rememberReportedMetricsComputeHold(r.getUuid(), "");
				log.error("[METRICS-UNFINISHED] release {}: not computed in this pass: an earlier attempt to compute its"
						+ " metrics did not finish and its hold has not ended, or the release no longer exists", r.getUuid());
			}
			return false;
		}
		if (null != unfinished && unfinished > 0) {
			log.error("[METRICS-UNFINISHED] release {}: computing again after {} unfinished attempt(s), on its own;"
					+ " if this attempt does not finish either, the release is held for {} s", r.getUuid(), unfinished,
					holdSeconds);
		}
		return true;
	}
	
	/**
	 * Invalidates the stored merged SBOM rows of {@code rd} and of every product above it in its
	 * organization, transitively, in the caller's transaction (SCORE-71 ADR-1): each existing record
	 * is emptied and its revision moved, and the next export or merge rebuilds the rows. The rule:
	 * every write to what a release's merge reads (artifacts, source code entry, inbound or outbound
	 * deliverables, parent releases, a rebuild) or to its preferred purl calls this. A declared-licence
	 * change and an SBOM upload keep {@link #reconcileMergedSbomRoutine} instead.
	 *
	 * @return the number of records touched
	 */
	public int invalidateMergedSbomRows(ReleaseData rd) {
		int n = releaseRebomService.invalidateRowsOfAndAbove(rd.getOrg(), List.of(rd.getUuid()));
		if (n > 0) {
			log.info("merged SBOM rows of {} release(s) invalidated: release {} changed what its merge reads or its preferred purl; the next export or merge rebuilds them (SCORE-71)",
					n, rd.getUuid());
		}
		return n;
	}

	/**
	 * Invalidates the stored merged SBOM rows of every release of {@code cd} and of every product
	 * above them, in the caller's transaction (SCORE-71 ADR-9): called when a PRODUCT component's
	 * supplier name changes, which is in every release's node facts.
	 *
	 * @return the number of records touched
	 */
	public int invalidateMergedSbomRowsOfComponent(ComponentData cd) {
		int n = releaseRebomService.invalidateRowsOfComponentReleasesAndAbove(cd.getOrg(), cd.getUuid());
		if (n > 0) {
			log.info("merged SBOM rows of {} release(s) invalidated: the supplier name of component {} changed; the next export or merge rebuilds them (SCORE-71)",
					n, cd.getUuid());
		}
		return n;
	}

	/**
	 * Regenerate the merged SBOMs an artifact change on a release affects: the release's own cached
	 * configurations, then those of each product that bundles it.
	 *
	 * <p>Takes the release uuid and reads the release as stored: a {@link ReleaseData} the caller read
	 * before attaching the artifacts still lists the old ones, and regenerating from it re-cached the
	 * pre-upload document (TEA-1 T-1). Callers dispatch it with {@code TxUtils.afterCommitOrNow}, so
	 * this read sees the committed attach.
	 */
	@Async
	public void reconcileMergedSbomRoutine(UUID releaseUuid, WhoUpdated wu) {
		log.debug("RGDEBUG: Reconcile Merged Sboms Routine started for release: {}", releaseUuid);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isEmpty()) {
			log.warn("reconcileMergedSbomRoutine: release {} not found, nothing to reconcile", releaseUuid);
			return;
		}
		ReleaseData rd = ord.get();
		// Every product above rd, transitively, direct products first, so an inner product is
		// rebuilt before the products that bundle it (SCORE-15 ADR-11). Iterated in this order.
		Set<ReleaseData> rds = sharedReleaseService.locateAllProductsOfRelease(rd, new HashSet<>());
		List<ReleaseBom> sourceReboms = releaseRebomService.getReleaseBoms(rd);
		// One context for the whole run: each (product, options) and the changed release are
		// merged at most once, however many products bundle them (SCORE-15 ADR-12).
		MergeContext ctx = new MergeContext();
		// The changed release itself first: nothing else refreshes its own cache, so a release no
		// product bundles (every top-level product) would serve its first merged document forever
		// (TEA-1).
		Map<UUID, ReleaseData> targets = new LinkedHashMap<>();
		targets.put(rd.getUuid(), rd);
		rds.forEach(r -> targets.putIfAbsent(r.getUuid(), r));
		for (ReleaseData r : targets.values()) {
			// Every stored row of the target, not only the options the source release has rows
			// under: a release getting its first SBOM has none, and the product rows that list it as
			// a placeholder must still be rebuilt (SCORE-15 ADR-9). The source's own options stay in,
			// so its rows keep being rebuilt as before. Below the product only rd and the bundled
			// products are forced (ADR-11).
			List<ReleaseBom> own = releaseRebomService.getReleaseBoms(r);
			// TEA-15: a source row's OMIT options rebuild a target only when the target already holds an OMIT
			// row (a TEA-published product): a never-published product gets no OMIT row from a reconcile, and
			// builds its own at its first publish, which is forced. Placeholder options spread as before.
			boolean holdsOmitRow = null != own && own.stream().map(ReleaseBom::rebomMergeOptions)
					.filter(Objects::nonNull)
					.anyMatch(o -> MissingSbomMode.OMIT == o.effectiveMissingSbomMode());
			Set<RebomOptions> optionsToRebuild = new LinkedHashSet<>();
			Stream.concat(
					Stream.ofNullable(own).flatMap(List::stream),
					Stream.ofNullable(sourceReboms).flatMap(List::stream)
						.filter(sb -> holdsOmitRow || null == sb.rebomMergeOptions()
								|| MissingSbomMode.OMIT != sb.rebomMergeOptions().effectiveMissingSbomMode()))
				.map(ReleaseBom::rebomMergeOptions).filter(Objects::nonNull)
				.forEach(optionsToRebuild::add);
			for (RebomOptions options : optionsToRebuild) {
				try {
					matchOrGenerateSingleBomForRelease(r, options, true, rd.getUuid(), wu, null, null, ctx);
				} catch (MergedSbomUnavailableException e) {
					log.error("reconcileMergedSbomRoutine: merged SBOM of release {} for {} not regenerated ({}): {}; children {}",
							r.getUuid(), options, e.reason(), e.getMessage(), e.children(), e);
				} catch (RelizaException e) {
					log.error("reconcileMergedSbomRoutine: merged SBOM of release {} for {} not regenerated: {}",
							r.getUuid(), options, e.getMessage(), e);
				}
			}
		}
		// Mirror the merged-SBOM reconcile for the detailed per-component tables.
		// Covers deliverable-scoped and SCE-scoped artifact changes that don't flow
		// through addArtifact/replaceArtifact. Pass the source release plus every
		// product above it so a dep change propagates upward.
		sbomComponentService.requestReconcile(rd.getUuid());
		for (ReleaseData r : rds) {
			if (!r.getUuid().equals(rd.getUuid())) {
				sbomComponentService.requestReconcile(r.getUuid());
			}
		}
		log.info("Reconcile Routine end");

	}
	
	// /**
	//  * Generate CycloneDX 1.6 VDR from release metrics vulnerability details
	//  * @param releaseUuid Release UUID
	//  * @param includeSuppressed Whether to include suppressed vulnerabilities (FALSE_POSITIVE, NOT_AFFECTED)
	//  * @return VDR JSON string
	//  */
	// public String generateVdr(UUID releaseUuid, Boolean includeSuppressed) throws Exception {
	// 	Optional<ReleaseData> releaseOpt = sharedReleaseService.getReleaseData(releaseUuid);
	// 	if (releaseOpt.isEmpty()) {
	// 		throw new RelizaException("Release not found; uuid: " + releaseUuid.toString());
	// 	}
	// 	return generateVdr(releaseOpt.get(), includeSuppressed, null, null);
	// }
	
	/**
	 * Compute the cutoff date for lifecycle-based VDR snapshots.
	 * Returns the earliest date between upToDate and the lifecycle transition date.
	 * 
	 * @param releaseData Release data containing update events
	 * @param upToDate Explicit cutoff date
	 * @param targetLifecycle Lifecycle stage to snapshot at (finds first occurrence in history)
	 * @return Computed cutoff date (earliest of provided dates), or null if none provided
	 */
	ZonedDateTime computeLifecycleCutoffDate(ReleaseData releaseData, ZonedDateTime upToDate, ReleaseLifecycle targetLifecycle) {
		ZonedDateTime cutOffDate = upToDate;

		if (targetLifecycle != null) {
			ZonedDateTime lifecycleDate = null;
			if (releaseData.getUpdateEvents() != null) {
				for (ReleaseData.ReleaseUpdateEvent event : releaseData.getUpdateEvents()) {
					// Note: event.newValue() can be null, but String.equals() handles null safely (returns false)
					if (event.rus() == ReleaseData.ReleaseUpdateScope.LIFECYCLE &&
						event.rua() == ReleaseData.ReleaseUpdateAction.CHANGED &&
						targetLifecycle.name().equals(event.newValue())) {
						// Keep the earliest occurrence
						// Null check: event.date() should never be null per ReleaseUpdateEvent contract,
						// but we guard against it to prevent NPE
						if (event.date() != null && (lifecycleDate == null || event.date().isBefore(lifecycleDate))) {
							lifecycleDate = event.date();
						}
					}
				}
			}
			if (lifecycleDate != null) {
				cutOffDate = (cutOffDate == null || lifecycleDate.isBefore(cutOffDate)) ? lifecycleDate : cutOffDate;
			} else if (targetLifecycle == releaseData.getLifecycle()) {
				// No CHANGED event found, but the release is currently in the target lifecycle.
				// This happens when a release was created directly in that state (e.g. via CLI).
				// Use firstScanned from metrics as cutoff (all findings up to first scan are shown).
				// Fall back to null (no cutoff = show all findings) if firstScanned is unavailable.
				ZonedDateTime fs = (releaseData.getMetrics() != null) ? releaseData.getMetrics().getFirstScanned() : null;
				if (fs != null) {
					cutOffDate = (cutOffDate == null || fs.isBefore(cutOffDate)) ? fs : cutOffDate;
				}
				// if fs == null, leave cutOffDate unchanged (null means no cutoff)
			} else {
				log.warn("Target lifecycle {} specified but not found in release history for release {}", targetLifecycle, releaseData.getUuid());
			}
		}

		return cutOffDate;
	}

	/**
	 * Generate CycloneDX 1.6 VDR from release metrics vulnerability details with historical snapshot support.
	 * This method is for CE/lifecycle-only snapshots. For SaaS approval snapshots, use SaasReleaseService.
	 * 
	 * @param releaseData Release data
	 * @param includeSuppressed Whether to include suppressed vulnerabilities (FALSE_POSITIVE, NOT_AFFECTED)
	 * @param upToDate Optional explicit cutoff date
	 * @param targetLifecycle Optional lifecycle to snapshot at
	 * @return VDR JSON string
	 */
	public String generateVdr(ReleaseData releaseData, Boolean includeSuppressed, ZonedDateTime upToDate, ReleaseLifecycle targetLifecycle) throws Exception {
		return generateVdr(releaseData, includeSuppressed, upToDate, targetLifecycle, null);
	}

	/**
	 * {@link #generateVdr(ReleaseData, Boolean, ZonedDateTime, ReleaseLifecycle)} with the document's
	 * serialNumber given (FDAW-2, B1): a package build passes {@link #newDocumentSerial()} so no two
	 * builds share an identity. Null keeps the deterministic seed of {@link #buildVdrSerialNumber}.
	 */
	public String generateVdr(ReleaseData releaseData, Boolean includeSuppressed, ZonedDateTime upToDate,
			ReleaseLifecycle targetLifecycle, String serialNumber) throws Exception {
		return generateVdr(releaseData, includeSuppressed, upToDate, targetLifecycle, serialNumber, null);
	}

	/**
	 * {@link #generateVdr(ReleaseData, Boolean, ZonedDateTime, ReleaseLifecycle, String)} for a package
	 * version (FDAW-7 3.6): with {@code pin} the document names the pinned release SBOM by BOM-Link (a
	 * {@code bom} external reference on the metadata component and one BOM-Link affect per component of
	 * the finding's purl beside the purl affect). A null pin keeps the bytes as they are without it.
	 */
	public String generateVdr(ReleaseData releaseData, Boolean includeSuppressed, ZonedDateTime upToDate,
			ReleaseLifecycle targetLifecycle, String serialNumber, ReleaseSbomRef pin) throws Exception {
		return generateVdr(releaseData, includeSuppressed, upToDate, targetLifecycle, serialNumber, pin, null);
	}

	/**
	 * {@link #generateVdr(ReleaseData, Boolean, ZonedDateTime, ReleaseLifecycle, String, ReleaseSbomRef)} with
	 * the package's release SBOM (FDAW-152 3.0, FDAW-187 3.2): only {@code VdrPartGenerator} passes it, the
	 * document the zip carries ({@code PartContext.aggregateSbom()}). A build is a package build exactly when
	 * {@code pin} and {@code packageSbom} are both non-null: it names the device instead of releases, by a
	 * BOM-Link to {@code packageSbom}'s root, and marks findings outside it. A null {@code packageSbom} keeps
	 * FDAW-7 3.6's pinned shape (read from rebom's copy); a {@code packageSbom} without a pin changes nothing.
	 */
	public String generateVdr(ReleaseData releaseData, Boolean includeSuppressed, ZonedDateTime upToDate,
			ReleaseLifecycle targetLifecycle, String serialNumber, ReleaseSbomRef pin, JsonNode packageSbom)
			throws Exception {
		// Compute the actual cutoff date from lifecycle events
		ZonedDateTime cutOffDate = computeLifecycleCutoffDate(releaseData, upToDate, targetLifecycle);
		
		// Determine snapshot metadata
		VdrSnapshotType snapshotType = null;
		String snapshotValue = null;
		if (targetLifecycle != null) {
			snapshotType = VdrSnapshotType.LIFECYCLE;
			snapshotValue = targetLifecycle.name();
		} else if (upToDate != null) {
			snapshotType = VdrSnapshotType.DATE;
		}
		
		return generateVdrWithSnapshot(releaseData, includeSuppressed, cutOffDate, snapshotType, snapshotValue, serialNumber,
				pin, AssessmentDisclosure.FULL, packageSbom);
	}
	
	/**
	 * Generate VDR with pre-computed snapshot metadata (used by SaasReleaseService).
	 * This allows SaaS-specific logic to be handled in the SaaS layer.
	 * 
	 * @param releaseData Release data
	 * @param includeSuppressed Whether to include suppressed vulnerabilities
	 * @param cutOffDate Pre-computed cutoff date
	 * @param snapshotType Type of snapshot (enum)
	 * @param snapshotValue Value for snapshot (lifecycle name or approval name)
	 * @return VDR JSON string
	 */
	public String generateVdrWithSnapshot(ReleaseData releaseData, Boolean includeSuppressed, 
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue) throws Exception {
		return generateVdrWithSnapshot(releaseData, includeSuppressed, cutOffDate, snapshotType, snapshotValue, null);
	}

	/** {@link #generateVdrWithSnapshot} with the serialNumber given; null keeps the deterministic seed. */
	public String generateVdrWithSnapshot(ReleaseData releaseData, Boolean includeSuppressed,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber) throws Exception {
		return generateVdrWithSnapshot(releaseData, includeSuppressed, cutOffDate, snapshotType, snapshotValue,
				serialNumber, null);
	}

	/** {@link #generateVdrWithSnapshot} with the serialNumber and the release SBOM pin given (FDAW-7 3.6). */
	public String generateVdrWithSnapshot(ReleaseData releaseData, Boolean includeSuppressed,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber,
			ReleaseSbomRef pin) throws Exception {
		return generateVdrWithSnapshot(releaseData, includeSuppressed, cutOffDate, snapshotType, snapshotValue,
				serialNumber, pin, AssessmentDisclosure.FULL);
	}

	/**
	 * {@link #generateVdrWithSnapshot} with how much of each assessment the document states (FDAW-17 /
	 * FDAW-73 3.5): MARKERS_ONLY for a document stored where TEA can publish it, FULL everywhere else.
	 */
	public String generateVdrWithSnapshot(ReleaseData releaseData, Boolean includeSuppressed,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber,
			ReleaseSbomRef pin, AssessmentDisclosure disclosure) throws Exception {
		return generateVdrWithSnapshot(releaseData, includeSuppressed, cutOffDate, snapshotType, snapshotValue,
				serialNumber, pin, disclosure, null);
	}

	/**
	 * {@link #generateVdrWithSnapshot} with the package's release SBOM (FDAW-152 3.0, FDAW-187 3.2): a package
	 * build exactly when {@code pin} and {@code packageSbom} are both non-null.
	 */
	public String generateVdrWithSnapshot(ReleaseData releaseData, Boolean includeSuppressed,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber,
			ReleaseSbomRef pin, AssessmentDisclosure disclosure, JsonNode packageSbom) throws Exception {
		return generateVdrInternal(releaseData, includeSuppressed, cutOffDate, snapshotType, snapshotValue, serialNumber,
				pin, disclosure, packageSbom);
	}

	/**
	 * A fresh document identity (FDAW-2, B1 interim): a random v4 urn:uuid, so a package's VDR or VEX
	 * never shares a serialNumber with an earlier build's. The exports and the release trigger keep
	 * the deterministic seeds.
	 */
	public static String newDocumentSerial() {
		return "urn:uuid:" + UUID.randomUUID();
	}

	/**
	 * Generate a CycloneDX 1.6 VEX (Vulnerability Exploitability eXchange) document for a release.
	 * CE-compatible variant: supports DATE / LIFECYCLE snapshots. For SaaS approval snapshots use
	 * the SaaS-layer delegate around {@link #generateCdxVexWithSnapshot}.
	 *
	 * <p>A VEX document is a VDR extension — structurally identical to the paired VDR except:
	 * <ul>
	 *   <li>{@code components[]} is retained so the VEX is self-contained; SBOM-level context
	 *       carries through unchanged from the VDR.</li>
	 *   <li>{@code vulnerabilities[]} is filtered to decided statements:
	 *       {@code EXPLOITABLE}, {@code NOT_AFFECTED}, {@code RESOLVED}, {@code FALSE_POSITIVE}.
	 *       {@code IN_TRIAGE} entries (and entries with no analysis block at all) are excluded
	 *       unless {@code includeInTriage=true}. When surfaced, analysis-less entries are stamped
	 *       with an explicit {@code analysis.state = IN_TRIAGE} so every retained vulnerability
	 *       carries a valid VEX statement.</li>
	 *   <li>{@code metadata.properties} carries {@code VEX_DOCUMENT=true} to distinguish VEX from VDR.</li>
	 *   <li>{@code serialNumber} is derived from a VEX-specific seed so the same release's VDR and VEX
	 *       receive distinct urn:uuid identifiers (they are separate documents).</li>
	 * </ul>
	 *
	 * @param releaseData Release data
	 * @param includeSuppressed Whether to include suppressed vulnerabilities (FALSE_POSITIVE, NOT_AFFECTED, RESOLVED)
	 * @param includeInTriage Whether to include IN_TRIAGE statements; default false per CISA guidance
	 * @param upToDate Optional explicit cutoff date
	 * @param targetLifecycle Optional lifecycle to snapshot at
	 * @return CycloneDX VEX JSON string
	 */
	public String generateCdxVex(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime upToDate, ReleaseLifecycle targetLifecycle) throws Exception {
		return generateCdxVex(releaseData, includeSuppressed, includeInTriage, upToDate, targetLifecycle, null);
	}

	/** {@link #generateCdxVex} with the serialNumber given; null keeps the deterministic VEX seed. */
	public String generateCdxVex(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime upToDate, ReleaseLifecycle targetLifecycle, String serialNumber) throws Exception {
		return generateCdxVex(releaseData, includeSuppressed, includeInTriage, upToDate, targetLifecycle, serialNumber,
				null);
	}

	/** {@link #generateCdxVex} for a package version: the serialNumber and the release SBOM pin given (FDAW-7 3.6). */
	public String generateCdxVex(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime upToDate, ReleaseLifecycle targetLifecycle, String serialNumber, ReleaseSbomRef pin)
			throws Exception {
		return generateCdxVex(releaseData, includeSuppressed, includeInTriage, upToDate, targetLifecycle, serialNumber,
				pin, null);
	}

	/**
	 * {@link #generateCdxVex} with the package's release SBOM (FDAW-152 3.0, FDAW-187 3.2): only
	 * {@code VexPartGenerator} passes it ({@code PartContext.aggregateSbom()}); TEA's living VEX
	 * ({@code ReleaseVexService}) is pinned but passes null, so it is not a package build. A package build
	 * exactly when {@code pin} and {@code packageSbom} are both non-null.
	 */
	public String generateCdxVex(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime upToDate, ReleaseLifecycle targetLifecycle, String serialNumber, ReleaseSbomRef pin,
			JsonNode packageSbom) throws Exception {
		ZonedDateTime cutOffDate = computeLifecycleCutoffDate(releaseData, upToDate, targetLifecycle);
		VdrSnapshotType snapshotType = null;
		String snapshotValue = null;
		if (targetLifecycle != null) {
			snapshotType = VdrSnapshotType.LIFECYCLE;
			snapshotValue = targetLifecycle.name();
		} else if (upToDate != null) {
			snapshotType = VdrSnapshotType.DATE;
		}
		return generateCdxVexWithSnapshot(releaseData, includeSuppressed, includeInTriage, cutOffDate, snapshotType,
				snapshotValue, serialNumber, pin, packageSbom);
	}

	/**
	 * Generate a CycloneDX VEX document with pre-computed snapshot metadata. Used by the SaaS layer
	 * for approval snapshots; mirrors {@link #generateVdrWithSnapshot}.
	 */
	public String generateCdxVexWithSnapshot(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue) throws Exception {
		return generateCdxVexWithSnapshot(releaseData, includeSuppressed, includeInTriage, cutOffDate, snapshotType,
				snapshotValue, null);
	}

	/** {@link #generateCdxVexWithSnapshot} with the serialNumber given; null keeps the deterministic VEX seed. */
	public String generateCdxVexWithSnapshot(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber) throws Exception {
		return generateCdxVexWithSnapshot(releaseData, includeSuppressed, includeInTriage, cutOffDate, snapshotType,
				snapshotValue, serialNumber, null);
	}

	/** {@link #generateCdxVexWithSnapshot} with the serialNumber and the release SBOM pin given (FDAW-7 3.6). */
	public String generateCdxVexWithSnapshot(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber,
			ReleaseSbomRef pin) throws Exception {
		return generateCdxVexWithSnapshot(releaseData, includeSuppressed, includeInTriage, cutOffDate, snapshotType,
				snapshotValue, serialNumber, pin, null);
	}

	/**
	 * {@link #generateCdxVexWithSnapshot} with the package's release SBOM (FDAW-152 3.0, FDAW-187 3.2): a package
	 * build exactly when {@code pin} and {@code packageSbom} are both non-null.
	 */
	public String generateCdxVexWithSnapshot(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber,
			ReleaseSbomRef pin, JsonNode packageSbom) throws Exception {
		Bom bom = buildCdxVexBom(releaseData, includeSuppressed, includeInTriage, cutOffDate, snapshotType, snapshotValue,
				serialNumber, pin, packageSbom);
		BomJsonGenerator generator = BomGeneratorFactory.createJson(org.cyclonedx.Version.VERSION_16, bom);
		return generator.toJsonString();
	}

	/**
	 * Build a CycloneDX VEX {@link Bom} (enriched + filtered + stamped), without serializing.
	 * Shared by {@link #generateCdxVexWithSnapshot} and {@code OpenVexService}, which consumes the
	 * resulting {@code Vulnerability[]} to emit OpenVEX statements.
	 */
	Bom buildCdxVexBom(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue) throws Exception {
		return buildCdxVexBom(releaseData, includeSuppressed, includeInTriage, cutOffDate, snapshotType, snapshotValue, null);
	}

	/** {@link #buildCdxVexBom} with the VEX serialNumber given; null keeps the deterministic VEX seed. */
	Bom buildCdxVexBom(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber) throws Exception {
		return buildCdxVexBom(releaseData, includeSuppressed, includeInTriage, cutOffDate, snapshotType, snapshotValue,
				serialNumber, null);
	}

	/**
	 * {@link #buildCdxVexBom} with the release SBOM pin given (FDAW-7 3.6): the VDR it transforms carries
	 * the BOM-Link reference and affects, which the transform keeps. OpenVEX passes no pin.
	 */
	Bom buildCdxVexBom(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber,
			ReleaseSbomRef pin) throws Exception {
		return buildCdxVexBom(releaseData, includeSuppressed, includeInTriage, cutOffDate, snapshotType, snapshotValue,
				serialNumber, pin, null);
	}

	/**
	 * {@link #buildCdxVexBom} with the package's release SBOM (FDAW-152 3.0, FDAW-187 3.2): with a pin and
	 * {@code packageSbom}, a package build's entries name the device (a BOM-Link to {@code packageSbom}'s root, the
	 * document the zip carries) instead of releases, findings outside that SBOM are marked, and the historically
	 * resolved entries name the device and carry no {@code rearm:vex:resolvedInRelease} (3.8). A package build
	 * indexes {@code packageSbom} and does not read rebom; a pinned build without it reads rebom's copy as before.
	 */
	Bom buildCdxVexBom(ReleaseData releaseData, Boolean includeSuppressed, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, String serialNumber,
			ReleaseSbomRef pin, JsonNode packageSbom) throws Exception {
		boolean pkg = null != pin && null != packageSbom;
		BomLinkIndex bomLinks = pkg ? BomLinkIndex.of(packageSbom) : pinnedIndex(pin, releaseData.getOrg());
		Bom bom = buildVdrBom(releaseData, includeSuppressed, cutOffDate, snapshotType, snapshotValue, null, pin,
				bomLinks, AssessmentDisclosure.FULL, pkg);
		transformVdrBomToCdxVex(bom, releaseData.getUuid(), includeInTriage, cutOffDate, snapshotType, snapshotValue,
				includeSuppressed, serialNumber);
		appendHistoricallyResolvedFindings(bom, releaseData, cutOffDate, pkg ? deviceRef(pin, bomLinks) : null, pkg);
		return bom;
	}

	/**
	 * In-place transform of a VDR {@link Bom} into a CycloneDX VEX document.
	 * Pure (no instance state, no collaborators) — kept static so tests can invoke it directly.
	 * See {@link #generateCdxVex} for the emission contract.
	 */
	static void transformVdrBomToCdxVex(Bom bom, UUID releaseUuid, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, Boolean includeSuppressed) {
		transformVdrBomToCdxVex(bom, releaseUuid, includeInTriage, cutOffDate, snapshotType, snapshotValue,
				includeSuppressed, null);
	}

	/** {@link #transformVdrBomToCdxVex} with the VEX serialNumber given; null keeps the deterministic VEX seed. */
	static void transformVdrBomToCdxVex(Bom bom, UUID releaseUuid, Boolean includeInTriage,
			ZonedDateTime cutOffDate, VdrSnapshotType snapshotType, String snapshotValue, Boolean includeSuppressed,
			String serialNumber) {
		// 1. VEX documents identify themselves separately from VDRs: use a distinct urn:uuid -- the
		//    caller's when given (a package build, FDAW-2), else the deterministic VEX seed.
		bom.setSerialNumber(null != serialNumber ? serialNumber : buildCdxVexSerialNumber(releaseUuid, snapshotType,
				snapshotValue, cutOffDate, includeSuppressed, includeInTriage));

		// 2. Keep components[] as-is — VEX is a VDR extension: same SBOM-level context, plus the
		//    VEX_DOCUMENT marker, filtered vulnerabilities, and a distinct serialNumber. This makes
		//    the VEX self-contained for consumers that can't join against a paired SBOM/VDR.

		// 3. Filter vulnerabilities to decided statements.
		List<Vulnerability> vulns = bom.getVulnerabilities();
		if (vulns != null && !vulns.isEmpty()) {
			boolean keepTriage = Boolean.TRUE.equals(includeInTriage);
			List<Vulnerability> filtered = new ArrayList<>();
			for (Vulnerability v : vulns) {
				Vulnerability.Analysis a = v.getAnalysis();
				if (a == null || a.getState() == null) {
					// No analysis = implicitly in-triage; skip unless caller opted in.
					if (keepTriage) {
						// Stamp an explicit IN_TRIAGE statement so the entry is a valid VEX
						// assertion ("under investigation") rather than a statement-less finding.
						Vulnerability.Analysis synth = (a == null) ? new Vulnerability.Analysis() : a;
						synth.setState(Vulnerability.Analysis.State.IN_TRIAGE);
						v.setAnalysis(synth);
						filtered.add(v);
					}
					continue;
				}
				Vulnerability.Analysis.State state = a.getState();
				if (state == Vulnerability.Analysis.State.IN_TRIAGE && !keepTriage) {
					continue;
				}
				filtered.add(v);
			}
			bom.setVulnerabilities(filtered);
		}

		// 4. Add VEX_DOCUMENT=true metadata marker.
		Metadata metadata = bom.getMetadata();
		if (metadata == null) {
			metadata = new Metadata();
			bom.setMetadata(metadata);
		}
		if (metadata.getProperties() == null) {
			metadata.setProperties(new java.util.ArrayList<>());
		}
		Property vexMarker = new Property();
		vexMarker.setName(VdrMetadataProperty.VEX_DOCUMENT.toString());
		vexMarker.setValue("true");
		metadata.getProperties().add(vexMarker);
	}

	/**
	 * Pick the latest {@link VulnAnalysisData.AnalysisHistory} entry whose {@code createdDate}
	 * is at or before {@code cutOffDate}. If {@code cutOffDate} is null, returns the latest
	 * entry unconditionally. Returns {@code null} if the history is null/empty or every entry
	 * is after the cutoff.
	 *
	 * <p>Shared by {@link #transformVulnerabilityToVdr} (current-state path) and the
	 * orchestrator that feeds {@link #appendHistoricallyResolvedToBom} (historical-resolved
	 * path) so analysis-snapshot semantics stay consistent across both VEX surfaces.
	 */
	static VulnAnalysisData.AnalysisHistory latestAnalysisHistoryAtOrBefore(
			List<VulnAnalysisData.AnalysisHistory> history, ZonedDateTime cutOffDate) {
		if (history == null || history.isEmpty()) return null;
		if (cutOffDate == null) return history.get(history.size() - 1);
		for (int i = history.size() - 1; i >= 0; i--) {
			VulnAnalysisData.AnalysisHistory entry = history.get(i);
			if (entry.getCreatedDate() != null && !entry.getCreatedDate().isAfter(cutOffDate)) {
				return entry;
			}
		}
		return null;
	}

	/**
	 * Populate the source on a CycloneDX Vulnerability. It sets no ratings: the
	 * caller sets them once, from {@link VulnerabilityRatings#cdxRatings}, after
	 * the record and the analysis entry are known (FDAW-166 3.2).
	 * The richer enrichment fields (description, cwes, references,
	 * published/updated) come from
	 * {@link VulnerabilityRecordData} and are applied separately by
	 * {@link #applyVulnerabilityEnrichmentFromRecord} so VEX exports use
	 * the canonical, deduped multi-source record rather than the
	 * per-finding copy that used to live inside release.metrics.
	 *
	 * <p>Shared by {@link #buildVdrVulnerabilityEntry} and
	 * {@link #appendHistoricallyResolvedToBom}.
	 */
	static void setVulnerabilityCommonFields(Vulnerability vuln, VulnerabilityDto vulnDto) {
		vuln.setSource(vulnerabilitySourceOf(vulnDto.vulnId()));
	}

	/**
	 * The ratings of a CycloneDX vulnerability (FDAW-166 3.2): the finding's own rating, which says whether the
	 * entry's assessment set it, then the CVSS ratings of the org's record. Left unset when there are none.
	 */
	static void setVulnerabilityRatings(Vulnerability vuln, VulnerabilityDto vulnDto,
			VulnAnalysisData.AnalysisHistory entry, VulnerabilityRecordData record) {
		List<Rating> ratings = VulnerabilityRatings.cdxRatings(VulnerabilityRatings.findingSeverityOf(vulnDto, entry),
				VulnerabilityRatings.cvssOf(record));
		if (!ratings.isEmpty()) vuln.setRatings(ratings);
	}

	/**
	 * The source that publishes a vulnerability id, by its type: NVD for a CVE,
	 * GitHub for a GHSA, otherwise named "Other" with no URL. Empty for a null id.
	 */
	static Source vulnerabilitySourceOf(String vulnId) {
		Source source = new Source();
		if (vulnId != null) {
			switch (ReleaseMetricsDto.detectAliasType(vulnId)) {
				case CVE -> {
					source.setName("NVD");
					source.setUrl("https://nvd.nist.gov/vuln/detail/" + vulnId);
				}
				case GHSA -> {
					source.setName("GitHub Advisory");
					source.setUrl("https://github.com/advisories/" + vulnId);
				}
				default -> source.setName("Other");
			}
		}
		return source;
	}

	/**
	 * Apply the multi-source enrichment fields (description, cwes,
	 * advisories, alias references, published / updated) from the canonical
	 * {@link VulnerabilityRecordData} onto a CycloneDX {@link Vulnerability}.
	 *
	 * <p>No-op when {@code vrd} is null — releases that haven't been
	 * rescanned since the vulnerability_records table was introduced won't
	 * have a row yet, in which case the VEX entry surfaces without
	 * enrichment text (per the agreed cutover: no fallback to the
	 * legacy per-finding fields, no migration of historical bloat).
	 */
	static void applyVulnerabilityEnrichmentFromRecord(Vulnerability vuln, VulnerabilityRecordData vrd) {
		if (vrd == null) return;
		if (StringUtils.isNotBlank(vrd.getDescription())) {
			vuln.setDescription(vrd.getDescription());
		}
		List<Integer> cweInts = parseCwesToCdxIntegers(vrd.getCwes());
		if (!cweInts.isEmpty()) vuln.setCwes(cweInts);
		List<Vulnerability.Advisory> advisories = advisoriesOf(vrd.getReferences());
		if (!advisories.isEmpty()) vuln.setAdvisories(advisories);
		List<Vulnerability.Reference> refs = aliasReferences(vuln.getId(), vrd);
		if (!refs.isEmpty()) vuln.setReferences(refs);
		if (vrd.getPublished() != null) {
			vuln.setPublished(Date.from(vrd.getPublished().toInstant()));
		}
		if (vrd.getUpdated() != null) {
			vuln.setUpdated(Date.from(vrd.getUpdated().toInstant()));
		}
	}

	/**
	 * The org's vulnerability records of {@code findings}, keyed as {@link #recordFor} reads them (FDAW-166 3.3): read
	 * by {@code org} only, so no other organization's record reaches a document of this org.
	 */
	public Map<String, VulnerabilityRecordData> vulnerabilityRecordsFor(UUID org, List<VulnerabilityDto> findings) {
		return resolveVulnerabilityEnrichment(org, findings);
	}

	/**
	 * Pre-resolve canonical {@link VulnerabilityRecordData} for every
	 * vuln id (and known aliases) referenced by the release's finding
	 * list. One batched read by org + primary id, then a second alias
	 * pass for findings whose id is a known alias (e.g. release surfaced
	 * the GHSA but the canonical row is keyed by the CVE).
	 */
	private Map<String, VulnerabilityRecordData> resolveVulnerabilityEnrichment(
			UUID org, List<VulnerabilityDto> vulnerabilityDetails) {
		Map<String, VulnerabilityRecordData> out = new HashMap<>();
		if (org == null || vulnerabilityDetails == null || vulnerabilityDetails.isEmpty()) return out;
		Set<String> primaryIds = new java.util.LinkedHashSet<>();
		for (VulnerabilityDto v : vulnerabilityDetails) {
			if (v != null && v.vulnId() != null) primaryIds.add(v.vulnId());
		}
		Map<String, VulnerabilityRecordData> direct =
				vulnerabilityRecordService.getDataByOrgAndPrimaryVulnIds(org, primaryIds);
		out.putAll(direct);
		// Fallback alias lookup: any finding whose vulnId isn't a canonical
		// row may still resolve via the GIN-indexed aliases list. We only
		// pay this cost for the misses.
		for (VulnerabilityDto v : vulnerabilityDetails) {
			if (v == null || v.vulnId() == null) continue;
			if (direct.containsKey(v.vulnId())) continue;
			vulnerabilityRecordService.getByAlias(org, v.vulnId()).ifPresent(vrd -> {
				out.put(v.vulnId(), vrd);
			});
		}
		return out;
	}

	/**
	 * Look up the pre-resolved record for a single finding. Tries the
	 * primary id first (the common case) then the known aliases on the
	 * finding's DTO. Returns null when nothing matches — caller degrades
	 * gracefully.
	 */
	public static VulnerabilityRecordData recordFor(Map<String, VulnerabilityRecordData> map, VulnerabilityDto finding) {
		if (map == null || finding == null) return null;
		String primaryId = finding.vulnId();
		Set<? extends ReleaseMetricsDto.VulnerabilityAliasDto> aliases = finding.aliases();
		if (primaryId != null) {
			VulnerabilityRecordData hit = map.get(primaryId);
			if (hit != null) return hit;
		}
		if (aliases != null) {
			for (var a : aliases) {
				if (a == null || a.aliasId() == null) continue;
				VulnerabilityRecordData hit = map.get(a.aliasId());
				if (hit != null) return hit;
			}
		}
		return null;
	}

	/**
	 * DTrack's markdown-bullet references blob (see {@link VulnerabilityReferenceParser})
	 * as CycloneDX advisories: a URL where the vulnerability is described, titled with
	 * the link text when that is more than the URL itself. Not references: in CycloneDX
	 * a reference is the same vulnerability under another id, and needs a source.
	 */
	static List<Vulnerability.Advisory> advisoriesOf(String markdown) {
		List<Vulnerability.Advisory> advisories = new ArrayList<>();
		for (VulnerabilityReferenceParser.Reference parsed : VulnerabilityReferenceParser.parse(markdown)) {
			if (!isUri(parsed.url())) {
				// advisories[].url is an iri-reference: one malformed link would make the whole document invalid
				log.debug("VDR: leaving out advisory url that is not a URI: {}", parsed.url());
				continue;
			}
			Vulnerability.Advisory advisory = new Vulnerability.Advisory();
			advisory.setUrl(parsed.url());
			if (null != parsed.label() && !parsed.label().equals(parsed.url())) advisory.setTitle(parsed.label());
			advisories.add(advisory);
		}
		return advisories;
	}

	private static boolean isUri(String url) {
		try {
			new URI(url);
			return true;
		} catch (URISyntaxException e) {
			return false;
		}
	}

	/**
	 * The record's other ids for this vulnerability (a GHSA for a CVE, and so on) as
	 * CycloneDX references, each with the source that publishes it. The entry's own
	 * id is left out.
	 */
	static List<Vulnerability.Reference> aliasReferences(String vulnId, VulnerabilityRecordData vrd) {
		Set<String> ids = new LinkedHashSet<>();
		if (null != vrd.getPrimaryVulnId()) ids.add(vrd.getPrimaryVulnId());
		if (null != vrd.getAliases()) ids.addAll(vrd.getAliases());
		List<Vulnerability.Reference> refs = new ArrayList<>();
		for (String id : ids) {
			if (StringUtils.isBlank(id) || id.equalsIgnoreCase(vulnId)) continue;
			Vulnerability.Reference ref = new Vulnerability.Reference();
			ref.setId(id);
			ref.setSource(vulnerabilitySourceOf(id));
			refs.add(ref);
		}
		return refs;
	}

	/**
	 * Append historically-resolved findings to a CycloneDX VEX bom. Pure — no Spring state,
	 * no service collaborators. Each finding becomes a {@link Vulnerability} entry with
	 * {@code analysis.state = RESOLVED}, {@code affects[].ref} pointing at the product
	 * (bom.metadata.component, or the fallback ref if that has no bom-ref), and provenance
	 * properties.
	 *
	 * <p>If a CVE id is already represented in {@code bom.vulnerabilities[]}, the historical entry
	 * is skipped (defensive — upstream {@link FindingComparisonService#findHistoricallyResolvedForRelease}
	 * already excludes CVEs present in the target's current metrics).
	 *
	 * @param bom                       the CDX VEX bom (already passed through {@link #transformVdrBomToCdxVex})
	 * @param findings                  historical-resolved findings to emit
	 * @param resolvedHistoryByKey      map keyed by {@link #computeAnalysisKey} carrying the
	 *                                  pre-resolved {@link VulnAnalysisData.AnalysisHistory}
	 *                                  entry to enrich {@code analysis.detail} and timestamps.
	 *                                  Callers (typically the orchestrator) build this from
	 *                                  {@link FindingAssessmentResolver#analysisByKey} + state filter +
	 *                                  {@link #latestAnalysisHistoryAtOrBefore} so cutoff
	 *                                  semantics are applied consistently with the current-state
	 *                                  VEX path. Empty map = no enrichment; entry timestamps
	 *                                  fall back to the resolving release's createdDate.
	 * @param fallbackProductRef        used as {@code affects[].ref} when {@code bom.metadata.component}
	 *                                  has no bom-ref. Callers should pass
	 *                                  {@link io.reliza.model.ReleaseData#getPreferredBomIdentifier}
	 *                                  (the canonical sid PURL → any PURL → release UUID chain).
	 *                                  Pass {@code null} to skip {@code affects[]} when no ref
	 *                                  is available.
	 */
	static void appendHistoricallyResolvedToBom(
			Bom bom,
			List<HistoricallyResolvedFinding> findings,
			Map<String, VulnAnalysisData.AnalysisHistory> resolvedHistoryByKey,
			Map<String, VulnerabilityRecordData> enrichmentByPrimaryId,
			String fallbackProductRef) {
		appendHistoricallyResolvedToBom(bom, findings, resolvedHistoryByKey, enrichmentByPrimaryId, fallbackProductRef,
				null, false);
	}

	/**
	 * {@link #appendHistoricallyResolvedToBom} with the device link of a package build (FDAW-152 3.1): a
	 * non-null {@code deviceRef} is every entry's {@code affects[].ref}, before the root's bom-ref and the
	 * fallback; null keeps that chain. In a package build ({@code packageBuild}, 3.8) no entry carries
	 * {@code rearm:vex:resolvedInRelease}, a raw release uuid; {@code rearm:vex:resolvedInVersion} stays.
	 */
	static void appendHistoricallyResolvedToBom(
			Bom bom,
			List<HistoricallyResolvedFinding> findings,
			Map<String, VulnAnalysisData.AnalysisHistory> resolvedHistoryByKey,
			Map<String, VulnerabilityRecordData> enrichmentByPrimaryId,
			String fallbackProductRef,
			String deviceRef,
			boolean packageBuild) {

		if (bom == null || findings == null || findings.isEmpty()) return;

		// Existing CVE ids — defensive dedup against any survivor of the transform step.
		Set<String> existingIds = new HashSet<>();
		if (bom.getVulnerabilities() != null) {
			for (Vulnerability v : bom.getVulnerabilities()) {
				if (v.getId() != null) existingIds.add(v.getId());
			}
		}

		String productBomRef = null;
		if (bom.getMetadata() != null && bom.getMetadata().getComponent() != null) {
			productBomRef = bom.getMetadata().getComponent().getBomRef();
		}
		if (productBomRef == null || productBomRef.isBlank()) {
			productBomRef = fallbackProductRef;
		}
		if (null != deviceRef) productBomRef = deviceRef;

		List<Vulnerability> additions = new ArrayList<>();
		for (HistoricallyResolvedFinding f : findings) {
			String id = f.vulnerability().vulnId();
			if (id == null || existingIds.contains(id)) continue;

			Vulnerability v = new Vulnerability();
			v.setBomRef(UUID.randomUUID().toString());
			v.setId(id);

			// Source from the source DTO.
			setVulnerabilityCommonFields(v, f.vulnerability());
			VulnerabilityRecordData record = recordFor(enrichmentByPrimaryId, f.vulnerability());
			applyVulnerabilityEnrichmentFromRecord(v, record);

			// Analysis: state = RESOLVED, with optional enrichment from a pre-resolved AnalysisHistory entry.
			Vulnerability.Analysis a = new Vulnerability.Analysis();
			a.setState(Vulnerability.Analysis.State.RESOLVED);
			ZonedDateTime issuedAt = f.resolvingReleaseCreatedDate();
			VulnAnalysisData.AnalysisHistory enrichment = resolvedHistoryByKey.get(computeAnalysisKey(
					f.vulnerability().purl(), f.vulnerability().vulnId()));
			// ratings: the finding's own (assessed when the resolved entry sets a severity) and the record's CVSS
			setVulnerabilityRatings(v, f.vulnerability(), enrichment, record);
			if (enrichment != null) {
				if (enrichment.getDetails() != null && !enrichment.getDetails().isBlank()) {
					a.setDetail(enrichment.getDetails());
				}
				if (enrichment.getCreatedDate() != null) issuedAt = enrichment.getCreatedDate();
			}
			if (issuedAt != null) {
				Date asDate = Date.from(issuedAt.toInstant());
				a.setFirstIssued(asDate);
				a.setLastUpdated(asDate);
			}
			v.setAnalysis(a);

			// affects[]: point at the product (metadata.component) — not the historical transitive
			// component, which isn't in the current components[].
			if (productBomRef != null) {
				Vulnerability.Affect affect = new Vulnerability.Affect();
				affect.setRef(productBomRef);
				v.setAffects(List.of(affect));
			}

			// Provenance properties.
			List<Property> props = new ArrayList<>();
			if (!packageBuild && f.resolvingReleaseUuid() != null) {
				Property pRel = new Property();
				pRel.setName("rearm:vex:resolvedInRelease");
				pRel.setValue(f.resolvingReleaseUuid().toString());
				props.add(pRel);
			}
			if (f.resolvingReleaseVersion() != null && !f.resolvingReleaseVersion().isBlank()) {
				Property pVer = new Property();
				pVer.setName("rearm:vex:resolvedInVersion");
				pVer.setValue(f.resolvingReleaseVersion());
				props.add(pVer);
			}
			if (!props.isEmpty()) {
				v.setProperties(props);
			}

			additions.add(v);
			existingIds.add(id);   // collapse multi-purl historical findings of the same CVE id
		}

		if (additions.isEmpty()) return;
		if (bom.getVulnerabilities() == null) {
			bom.setVulnerabilities(new ArrayList<>());
		}
		bom.getVulnerabilities().addAll(additions);
	}

	/**
	 * Orchestrator for the historical-resolved enrichment step. Fetches the historical-resolved
	 * set from {@link FindingComparisonService}, pre-resolves matching {@link VulnAnalysisData}
	 * records into AnalysisHistory entries (state=RESOLVED, latest at-or-before cutOffDate),
	 * and delegates to the pure static {@link #appendHistoricallyResolvedToBom}.
	 *
	 * <p>This method's own try/catch covers the lineage walk only: VEX export must not fail because
	 * of an enrichment hiccup there. The analysis records are read through
	 * {@link FindingAssessmentResolver#analysisByKey}, whose failure fails the export (FDAW-17 /
	 * FDAW-73 3.3 rule 8: a swallowed read would let another record answer).
	 */
	private void appendHistoricallyResolvedFindings(Bom bom, ReleaseData releaseData,
			ZonedDateTime cutOffDate, String deviceRef, boolean packageBuild) throws RelizaException {
		List<HistoricallyResolvedFinding> findings;
		try {
			findings = findingComparisonService.findHistoricallyResolvedForRelease(
					releaseData, /*recurseChildren=*/ true, cutOffDate);
		} catch (Exception e) {
			log.debug("Historical-resolved lookup failed for release {}: {}",
					releaseData.getUuid(), e.getMessage());
			return;
		}
		if (findings == null || findings.isEmpty()) return;

		// Pre-resolve VulnAnalysisData → AnalysisHistory entries: filter by state=RESOLVED and
		// pick the latest history entry at-or-before cutOffDate (mirrors the current-state VEX
		// path at transformVulnerabilityToVdr, so snapshot semantics are uniform).
		Map<String, VulnAnalysisData> rawByKey = findingAssessmentResolver.analysisByKey(releaseData);
		Map<String, VulnAnalysisData.AnalysisHistory> resolvedHistoryByKey = new HashMap<>();
		for (Map.Entry<String, VulnAnalysisData> e : rawByKey.entrySet()) {
			VulnAnalysisData vad = e.getValue();
			if (vad.getAnalysisState() != AnalysisState.RESOLVED) continue;
			VulnAnalysisData.AnalysisHistory entry = latestAnalysisHistoryAtOrBefore(
					vad.getAnalysisHistory(), cutOffDate);
			if (entry != null) resolvedHistoryByKey.put(e.getKey(), entry);
		}

		// Pre-resolve vulnerability_records enrichment for the historical
		// finding ids. Same batched-then-alias-fallback pattern as the
		// current-state VEX path.
		List<VulnerabilityDto> historicalVulnDtos = new ArrayList<>();
		for (HistoricallyResolvedFinding f : findings) {
			if (f != null && f.vulnerability() != null) historicalVulnDtos.add(f.vulnerability());
		}
		Map<String, VulnerabilityRecordData> enrichmentByPrimaryId = resolveVulnerabilityEnrichment(
				releaseData.getOrg(), historicalVulnDtos);

		// Releases may have no metadata.component bom-ref (no sid PURL set). Fall back to the
		// codebase-canonical "preferred bom identifier" chain: sid PURL > any other PURL >
		// release UUID string (always non-null). Same chain used by the dependency
		// release-component path further down, and by ReleaseData.getPreferredBomIdentifier.
		String fallbackProductRef = releaseData.getPreferredBomIdentifier();
		appendHistoricallyResolvedToBom(bom, findings, resolvedHistoryByKey, enrichmentByPrimaryId, fallbackProductRef,
				deviceRef, packageBuild);
	}

	/**
	 * Internal method to generate VDR with pre-computed cutoff date and snapshot metadata.
	 * Thin wrapper around {@link #buildVdrBom} that serializes the model to JSON.
	 * @param releaseData Release data
	 * @param includeSuppressed Whether to include suppressed vulnerabilities
	 * @param cutOffDate Computed cutoff date
	 * @param snapshotType Type of snapshot (enum)
	 * @param snapshotValue Value for snapshot (lifecycle name or approval entry name)
	 * @return VDR JSON string
	 */
	private String generateVdrInternal(ReleaseData releaseData, Boolean includeSuppressed, ZonedDateTime cutOffDate,
			VdrSnapshotType snapshotType, String snapshotValue, String serialNumber, ReleaseSbomRef pin,
			AssessmentDisclosure disclosure, JsonNode packageSbom) throws Exception {
		// FDAW-187 3.1: a package build indexes the document the zip carries, never rebom's processed copy
		boolean pkg = null != pin && null != packageSbom;
		BomLinkIndex bomLinks = pkg ? BomLinkIndex.of(packageSbom) : pinnedIndex(pin, releaseData.getOrg());
		Bom bom = buildVdrBom(releaseData, includeSuppressed, cutOffDate, snapshotType, snapshotValue, serialNumber, pin,
				bomLinks, disclosure, pkg);
		BomJsonGenerator generator = BomGeneratorFactory.createJson(org.cyclonedx.Version.VERSION_16, bom);
		return generator.toJsonString();
	}

	/**
	 * Build the in-memory {@link Bom} that represents a VDR for a release snapshot.
	 * Split out from {@link #generateVdrInternal} so that the CycloneDX VEX exporter can
	 * reuse the exact same model and apply VEX-specific transformations (drop components,
	 * filter vulnerabilities by analysis state, flip metadata property) without duplicating
	 * ~250 lines of enrichment logic.
	 */
	private Bom buildVdrBom(ReleaseData releaseData, Boolean includeSuppressed, ZonedDateTime cutOffDate,
			VdrSnapshotType snapshotType, String snapshotValue, String serialNumber, ReleaseSbomRef pin,
			BomLinkIndex bomLinks, AssessmentDisclosure disclosure, boolean packageBuild) throws Exception {
		// FDAW-152 3.0/3.1: in a package build every entry names the device (the pinned SBOM's root) and no release;
		// a pinned build that is not a package build (TEA's living VEX) keeps FDAW-7 3.6's shape
		String deviceRef = packageBuild ? deviceRef(pin, bomLinks) : null;
		if (packageBuild && null == deviceRef) {
			log.warn("VDR of release {}: the pinned release SBOM {} version {} has no root bom-ref; findings name no "
					+ "device", releaseData.getUuid(), pin.serial(), pin.version());
		}
		Bom bom = new Bom();
		// CISA/CDX VDRs SHOULD have a serial number (urn:uuid). Derive deterministically so that
		// re-exporting the same logical snapshot yields the same serial (idempotent; referenceable
		// from external systems). Seed shape is locked by VulnAnalysisServiceVdrSerialTest.
		// A package build passes its own fresh serial instead (FDAW-2, B1).
		bom.setSerialNumber(null != serialNumber ? serialNumber : buildVdrSerialNumber(releaseData.getUuid(),
				snapshotType, snapshotValue, cutOffDate, includeSuppressed));
		bom.setVersion(1);
		
		// Set metadata
		OrganizationData orgData = getOrganizationService.getOrganizationData(releaseData.getOrg()).orElse(null);
		ComponentData componentData = getComponentService.getComponentData(releaseData.getComponent()).orElse(null);
	
		Component bomComponent = new Component();
		// Prefer the snapshot name so a post-creation rename doesn't drift away from
		// the sid PURL's encoded name; fall back to the current component name.
		String rootName = releaseData.getSidComponentName() != null
				? releaseData.getSidComponentName()
				: (componentData != null ? componentData.getName() : null);
		if (rootName != null) {
			bomComponent.setName(rootName);
		}
		bomComponent.setType(Type.APPLICATION);
		bomComponent.setVersion(releaseData.getVersion());
		// Set purl only when the release actually carries one — getPreferredBomIdentifier
		// falls back to the release UUID string, which isn't a valid PURL.
		SidPurlUtils.pickPreferredPurl(releaseData.getIdentifiers())
				.map(RearmIdentifier::getIdValue)
				.ifPresent(bomComponent::setPurl);
		String orgName = orgData != null ? orgData.getName() : null;
		Utils.augmentRootBomComponent(orgName, bomComponent);
		if (null != pin) addReleaseSbomReference(bomComponent, pin);
		Utils.setRearmBomMetadata(bom, bomComponent);
		
		// Snapshot, analysis-state and KEV catalog properties (FDAW-2, B2): one method writes them all.
		attachVdrMetadataProperties(bom.getMetadata(), cutOffDate, snapshotType, snapshotValue,
				vdrAnalysisStateOf(releaseData), kevCatalogStateService.forOrg(releaseData.getOrg()).orElse(null));
		
		// Transform vulnerabilities to CycloneDX format
		ReleaseMetricsDto metrics = releaseData.getMetrics();
		if (metrics != null && metrics.getVulnerabilityDetails() != null) {
			// FDAW-17 / FDAW-73 3.3 rule 0: the findings with KEV membership read live from the
			// organisation's catalog, never the stored stamp; every loop below reads this list.
			List<VulnerabilityDto> findings = findingAssessmentResolver.liveFindings(releaseData);
			// Collect all unique PURLs and release UUIDs from FindingSourceDto
			Set<String> allPurls = new LinkedHashSet<>();
			Set<UUID> allReleaseUuids = new LinkedHashSet<>();
			
			for (VulnerabilityDto vulnDto : findings) {
				if (vulnDto.purl() != null) {
					allPurls.add(vulnDto.purl());
				}
				if (vulnDto.sources() != null) {
					for (FindingSourceDto source : vulnDto.sources()) {
						if (source.release() != null && !source.release().equals(releaseData.getUuid())) {
							allReleaseUuids.add(source.release());
						}
					}
				}
			}
			
			// Build components list: PURLs as library components + releases as application components
			List<Component> components = new ArrayList<>();
			
			// Try to get enriched components from merged SBOM.
			//
			// The merged BOM is bound by CycloneDX's OWN parser, never by Utils.OM.
			// cyclonedx-core-java is a Jackson 2 library: it models `licenses` as a
			// single LicenseChoice while the spec serialises it as an ARRAY, and
			// bridges the two with deserializers registered through Jackson 2
			// annotations (org.cyclonedx.util.deserializer.*). Utils.OM is Jackson 3
			// (tools.jackson), which cannot see those annotations -- so binding a
			// component with it threw MismatchedInputException on the FIRST component
			// carrying licenses, aborting this loop and silently degrading EVERY
			// component in the VDR to the minimal purl-only fallback while the
			// document still exported and still validated. Live since the Jackson 3
			// upgrade (2026-05-22) until 2026-07-28.
			//
			// cyclonedx-core-java 13.0.0 does NOT fix this -- it is still Jackson 2
			// (jackson-bom 2.22.x, licenses still a singular LicenseChoice), and
			// upstream has no Jackson 3 migration open. So the rule stands: never
			// bind org.cyclonedx.model.* with Utils.OM; round-trip through the
			// library's own parser, which carries its own mapper. parse() does not
			// schema-validate, so this is as lenient as the hand-rolled walk it
			// replaces. Covered by @vdr_export in rearm-integration-tests.
			Map<String, Component> purlComponentMap = mergedBomComponentsByPurl(releaseData);
			
			// Add PURL components (type=library, bom-ref=purl)
			// Use enriched components from merged SBOM if available, otherwise create minimal components
			for (String purl : allPurls) {
				// Normalize PURL for lookup
				String normalizedPurl = Utils.minimizePurl(purl);
				Component enrichedComponent = normalizedPurl != null ? purlComponentMap.get(normalizedPurl) : null;
				
				if (enrichedComponent != null) {
					// Clone and ensure bom-ref is set to PURL
					Component component = cloneComponent(enrichedComponent);
					component.setBomRef(purl);
					components.add(component);
				} else {
					// Fallback to minimal component
					Component purlComponent = new Component();
					purlComponent.setType(Type.LIBRARY);
					// Extract name from PURL if possible, otherwise use full PURL
					String componentName = extractNameFromPurl(purl);
					purlComponent.setName(componentName != null ? componentName : purl);
					purlComponent.setPurl(purl);
					purlComponent.setBomRef(purl);
					components.add(purlComponent);
				}
			}
			
			// Add release components (type=application) using OBOM logic
			// Also build a map of releaseUuid -> bomRef for affects references
			Map<UUID, String> releaseBomRefMap = new HashMap<>();
			
			// FDAW-152 3.1: a package build lists no release node; allReleaseUuids still feeds sourceCandidates
			for (UUID releaseUuid : packageBuild ? Set.<UUID>of() : allReleaseUuids) {
				Optional<ReleaseData> relOpt = sharedReleaseService.getReleaseData(releaseUuid);
				if (relOpt.isPresent()) {
					ReleaseData rd = relOpt.get();
					
					String bomRef = rd.getPreferredBomIdentifier();
					releaseBomRefMap.put(releaseUuid, bomRef);
					
					// Create component using OBOM-like logic
					Component releaseComponent = new Component();
					releaseComponent.setType(Type.APPLICATION);
					releaseComponent.setBomRef(bomRef);
					releaseComponent.setVersion(rd.getVersion());
					
					// Prefer the per-release sidComponentName snapshot so a post-sid-emission
					// component rename doesn't produce a BOM where metadata.component.name
					// and the sid PURL disagree (D17 write-once-at-create invariant). The
					// OBOM root path does the same — keep them consistent.
					Optional<ComponentData> compOpt = getComponentService.getComponentData(rd.getComponent());
					String childName = rd.getSidComponentName() != null
							? rd.getSidComponentName()
							: compOpt.map(ComponentData::getName).orElse(null);
					if (childName != null) {
						releaseComponent.setName(childName);
					}
					// Set PURL if available (bomRef is guaranteed non-null at this point)
					if (bomRef.startsWith("pkg:")) {
						releaseComponent.setPurl(bomRef);
					}
					
					components.add(releaseComponent);
				}
			}
			
			bom.setComponents(components);
			
			// The analysis records that may answer for this release's findings and for each source
			// release of its organisation (FDAW-17 / FDAW-73 3.3 rules 3 and 4); a failed read throws.
			Map<String, FindingAssessmentResolver.Candidates> selfCandidates =
					findingAssessmentResolver.candidatesByKey(releaseData);
			Map<UUID, Map<String, FindingAssessmentResolver.Candidates>> sourceCandidates =
					findingAssessmentResolver.sourceCandidates(releaseData, allReleaseUuids);
			
			// Pre-resolve vulnerability_records enrichment in one batch keyed
			// by primary vuln id. Misses (CVE-X not yet present in the new
			// table) degrade to no-enrichment at emission time, per the
			// V33 cutover contract — no fallback to the legacy per-finding
			// fields.
			Map<String, VulnerabilityRecordData> enrichmentByPrimaryId = resolveVulnerabilityEnrichment(
					releaseData.getOrg(), findings);

			// Build VDR context for transformation
			VdrContext vdrContext = new VdrContext(selfCandidates, sourceCandidates, releaseBomRefMap,
					releaseData.getUuid(), enrichmentByPrimaryId, pin, bomLinks, packageBuild, deviceRef, disclosure);
			
			// Transform vulnerabilities - split by analysis state if sources have different states
			List<Vulnerability> vulnerabilities = new ArrayList<>();
			
			for (VulnerabilityDto vulnDto : findings) {
				// Skip if cutOffDate is specified and vulnerability was discovered/attributed after this date
				// Note: Vulnerabilities discovered before cutOffDate are included, and their analysis state 
				// is computed historically in transformVulnerabilityToVdr. If all analysis happened after 
				// cutOffDate, the state correctly falls back to IN_TRIAGE.
				if (cutOffDate != null && vulnDto.attributedAt() != null && vulnDto.attributedAt().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).isAfter(cutOffDate)) {
					continue;
				}
				
				List<Vulnerability> vulnEntries = transformVulnerabilityToVdr(vulnDto, vdrContext, includeSuppressed, cutOffDate);
				vulnerabilities.addAll(vulnEntries);
			}
			
			bom.setVulnerabilities(vulnerabilities);
			
			// If there are no vulnerabilities (e.g., all filtered by cutoff date), exclude components array
			// to avoid showing an incomplete component list that only includes components with vulnerabilities
			if (vulnerabilities.isEmpty()) {
				bom.setComponents(null);
			}
		}
		
		return bom;
	}
	
	/**
	 * The merged SBOM's components by minimized purl, for the VDR's component enrichment, with the
	 * overlays applied (FDAW-315); empty
	 * when the release has no SBOM or the merged bom cannot be read, and the VDR then lists
	 * minimal components. Package-private so ReleaseServiceVdrMergedBomDegradeTest can drive it.
	 */
	Map<String, Component> mergedBomComponentsByPurl(ReleaseData releaseData) {
		Map<String, Component> purlComponentMap = new HashMap<>();
		try {
			// Swept, never injected: the un-injected merged bom, so the VDR's lifecycle
			// dates cannot depend on the org's BOM-export setting. mergedBomForVdr says
			// why the sweep alone could not deliver that.
			Optional<JsonNode> mergedBomJsonNode = mergedBomForVdr(
				releaseData.getUuid(), releaseData.getOrg(), WhoUpdated.getAutoWhoUpdated());
			if (mergedBomJsonNode.isEmpty()) {
				log.debug("No SBOMs available for VDR component enrichment of release {}, using minimal components",
						releaseData.getUuid());
				return purlComponentMap;
			}

			Bom mergedBom = new JsonParser().parse(
					Utils.OM.writeValueAsBytes(mergedBomJsonNode.get()));
			List<Component> mergedComponents = mergedBom.getComponents();
			if (mergedComponents != null) {
				for (Component comp : mergedComponents) {
					if (comp != null && comp.getPurl() != null) {
						// Normalize PURL for consistent lookups
						String normalizedPurl = Utils.minimizePurl(comp.getPurl());
						if (normalizedPurl != null) {
							purlComponentMap.put(normalizedPurl, comp);
						}
					}
				}
			}
			log.debug("Enriched {} components from merged SBOM for VDR", purlComponentMap.size());
		} catch (RelizaException e) {
			// A component release's merge failed (CHILD_MERGE_FAILED) or rebom refused: degrade
			// to minimal components rather than failing the whole export, and say so.
			log.error("Failed to enrich VDR components from merged SBOM: {}", e.getMessage(), e);
		} catch (ParseException e) {
			// Merged BOM is not parseable as CycloneDX -- degrade to minimal
			// components rather than failing the whole export.
			log.error("Failed to parse merged SBOM while enriching VDR components: {}", e.getMessage(), e);
		} catch (JacksonException e) {
			log.error("JSON processing error while enriching VDR components: {}", e.getMessage(), e);
		}
		return purlComponentMap;
	}
	
	/**
	 * Context object for VDR transformation containing analysis maps and release mappings
	 */
	private record VdrContext(
		/** The documented release's candidate records by analysis key (FDAW-17 / FDAW-73 3.3 rule 3). */
		Map<String, FindingAssessmentResolver.Candidates> selfCandidates,
		/** The candidate records of each kept source release (rule 4); a foreign release has no entry. */
		Map<UUID, Map<String, FindingAssessmentResolver.Candidates>> sourceCandidates,
		Map<UUID, String> releaseBomRefMap,
		UUID selfReleaseUuid,
		/**
		 * Pre-resolved enrichment by primary vuln id, indexed once at the
		 * top of {@link #buildVdrBom} so we don't issue a per-finding lookup
		 * per VDR entry. Misses are fine — the per-finding emitter degrades
		 * to the no-enrichment branch, which matches the cutover contract
		 * for releases that haven't been rescanned since the
		 * {@code vulnerability_records} migration.
		 */
		Map<String, VulnerabilityRecordData> enrichmentByPrimaryId,
		/** The pinned release SBOM of a package version (FDAW-7 3.6) and its purl index; both null otherwise. */
		ReleaseSbomRef pin,
		BomLinkIndex bomLinks,
		/** A package build with a pin (FDAW-152 3.0): device link, no release refs, outside-SBOM marks. */
		boolean packageBuild,
		/** The device's element link (FDAW-152 3.1); null outside a package build or without a pinned root bom-ref. */
		String deviceRef,
		/** How much of each assessment the document states (FDAW-17 / FDAW-73 3.5). */
		AssessmentDisclosure disclosure
	) {}

	/** The {@code bom} external reference that names the pinned release SBOM (FDAW-7 3.6), on the metadata component. */
	static void addReleaseSbomReference(Component bomComponent, ReleaseSbomRef pin) {
		ExternalReference ref = new ExternalReference();
		ref.setType(ExternalReference.Type.BOM);
		ref.setUrl(BomLinkIndex.bomLink(pin.serial(), pin.version()));
		ref.setComment("the release SBOM this document describes");
		List<ExternalReference> refs = new ArrayList<>();
		if (null != bomComponent.getExternalReferences()) refs.addAll(bomComponent.getExternalReferences());
		refs.add(ref);
		bomComponent.setExternalReferences(refs);
	}

	/** The pinned release SBOM's purl index, read once per build (FDAW-7 3.6); null without a pin. */
	private BomLinkIndex pinnedIndex(ReleaseSbomRef pin, UUID org) throws RelizaException {
		return null == pin ? null : BomLinkIndex.of(pinnedDocument(pin, org));
	}

	/**
	 * The device's BOM-Link (FDAW-152 3.1): the element link of the pinned document's root bom-ref, encoded
	 * as {@link BomLinkIndex#elementLink} encodes every fragment; null without a pin or without a root bom-ref.
	 */
	public static String deviceRef(ReleaseSbomRef pin, BomLinkIndex bomLinks) {
		if (null == pin || null == bomLinks || null == bomLinks.rootBomRef()) return null;
		return BomLinkIndex.elementLink(pin.serial(), pin.version(), bomLinks.rootBomRef());
	}

	/**
	 * The pinned release SBOM's bytes as rebom holds them; a failure is the build's (FDAW-7 3.10). This is
	 * rebom's processed copy: its root {@code purl}/{@code bom-ref} carry rebom's ingest qualifiers
	 * ({@code belongsto=SYNTHETIC}), so a package build must not use it for links into the zip's SBOM (FDAW-187).
	 */
	JsonNode pinnedDocument(ReleaseSbomRef pin, UUID org) throws RelizaException {
		JsonNode doc;
		try {
			doc = rebomService.findBomByVersion(pin.serial(), org, pin.version());
		} catch (RuntimeException e) {
			throw new RelizaException("the pinned release SBOM " + pin.serial() + " version " + pin.version()
					+ " could not be read: " + e.getMessage());
		}
		if (null == doc || !doc.isObject() || doc.isEmpty()) {
			throw new RelizaException("the pinned release SBOM " + pin.serial() + " version " + pin.version()
					+ " could not be read: rebom answered no document");
		}
		return doc;
	}

	/**
	 * The BOM-Link affects of one purl affect (FDAW-7 3.6): one per bom-ref the pinned document's index
	 * holds under the purl's identity, in document order, each with the purl affect's versions; at most
	 * {@link BomLinkIndex#MAX_LINKS_PER_FINDING}, the rest dropped with one WARN (security F-7).
	 */
	static List<Vulnerability.Affect> bomLinkAffects(ReleaseSbomRef pin, BomLinkIndex bomLinks, String purl,
			List<Vulnerability.Version> versions, String vulnId) {
		if (null == pin || null == bomLinks) return List.of();
		List<String> refs = bomLinks.bomRefsOf(purl);
		if (refs.size() > BomLinkIndex.MAX_LINKS_PER_FINDING) {
			log.warn("VDR finding {} on {}: {} components of the pinned release SBOM {} carry its purl; the first {} "
					+ "are linked", vulnId, purl, refs.size(), pin.serial(), BomLinkIndex.MAX_LINKS_PER_FINDING);
			refs = refs.subList(0, BomLinkIndex.MAX_LINKS_PER_FINDING);
		}
		List<Vulnerability.Affect> out = new ArrayList<>();
		for (String bomRef : refs) {
			Vulnerability.Affect a = new Vulnerability.Affect();
			a.setRef(BomLinkIndex.elementLink(pin.serial(), pin.version(), bomRef));
			if (!versions.isEmpty()) a.setVersions(versions);
			out.add(a);
		}
		return out;
	}
	
	/**
	 * Transform internal VulnerabilityDto to CycloneDX Vulnerability entries.
	 * If sources have different analysis states, creates separate vulnerability entries for each state.
	 * @param vulnDto The vulnerability DTO
	 * @param vdrContext Context containing analysis maps and release mappings
	 * @param includeSuppressed Whether to include suppressed vulnerabilities
	 * @param cutOffDate Optional date for historical VDR snapshot
	 * @return List of vulnerability entries (may be multiple if sources have different analysis states)
	 */
	private List<Vulnerability> transformVulnerabilityToVdr(VulnerabilityDto vulnDto, VdrContext vdrContext, Boolean includeSuppressed, ZonedDateTime cutOffDate) {
		List<Vulnerability> result = new ArrayList<>();
		// One line per distinct source analysis state, each with the record that answers for it,
		// decided by the resolver (FDAW-17 / FDAW-73 3.3), in a fixed group order.
		List<ResolvedFinding> lines = FindingAssessmentResolver.resolveOne(vulnDto, vdrContext.selfReleaseUuid(),
				vdrContext.selfCandidates(), vdrContext.sourceCandidates(), cutOffDate);
		for (ResolvedFinding line : lines) {
			// Skip suppressed vulnerabilities (non-affecting states) unless includeSuppressed is true
			if (!Boolean.TRUE.equals(includeSuppressed) && line.suppressed()) {
				continue;
			}
			result.add(buildVdrVulnerabilityEntry(line, vdrContext, cutOffDate));
		}
		return result;
	}
	
	/**
	 * The {@code reliza:assessment} property names a generated VDR or VEX writes on
	 * {@code vulnerabilities[].properties} (FDAW-17 / FDAW-73 3.5; listed in backend/cyclonedx-taxonomy.md).
	 */
	public static final String ASSESSMENT_KNOWN_EXPLOITED = "reliza:assessment:knownExploited";
	public static final String ASSESSMENT_SUPPRESSED = "reliza:assessment:suppressed";
	public static final String ASSESSMENT_DISCOVERY_METHOD = "reliza:assessment:discoveryMethod";
	public static final String ASSESSMENT_RISK_LEVEL = "reliza:assessment:riskLevel";
	public static final String ASSESSMENT_CONTROL = "reliza:assessment:control";
	/** On a package VDR or VEX entry whose purl the pinned release SBOM does not list (FDAW-152 3.2). */
	public static final String ASSESSMENT_OUTSIDE_RELEASE_SBOM = "reliza:assessment:outsideReleaseSbom";
	/** Divides the details and each typed item in {@code analysis.detail}: a bar between two spaces (REQ-354). */
	static final String ASSESSMENT_ITEM_SEPARATOR = " | ";

	/** CycloneDX 1.6 {@code versionRange} maxLength: a longer range makes the whole document schema-invalid. */
	static final int CDX_VERSION_RANGE_MAX_LENGTH = 4096;

	/**
	 * The CycloneDX {@code affects[].versions[]} of a finding's package: one
	 * {@code affected} vers range per identity of the record that names the
	 * package (Debian's per-release rows narrowed to the finding's release, as
	 * for fixed-in), and the version that fixes it as {@code unaffected} when
	 * the ranges give one. Empty when the record has no range for the package,
	 * so the entry keeps its bare {@code ref}. A range over the CycloneDX length
	 * limit is left out.
	 *
	 * @param findingPurl the finding's package URL, with its version
	 * @param ranges      the record's affected ranges; null when there is no record
	 * @param vulnId      for the log line when a range is left out
	 */
	static List<Vulnerability.Version> affectedVersions(String findingPurl, List<AffectedRange> ranges, String vulnId) {
		List<Vulnerability.Version> out = new ArrayList<>();
		for (String vers : new LinkedHashSet<>(
				VersRanges.versByIdentity(FixedInResolver.rangesOf(findingPurl, ranges), vulnId).values())) {
			if (vers.length() > CDX_VERSION_RANGE_MAX_LENGTH) {
				log.debug("VDR: vers range of {} for {} is {} characters, over the CycloneDX limit; left out",
						vulnId, findingPurl, vers.length());
				continue;
			}
			Vulnerability.Version v = new Vulnerability.Version();
			v.setRange(vers);
			v.setStatus(Status.AFFECTED);
			out.add(v);
		}
		if (out.isEmpty()) return out;
		FixedIn fixedIn = FixedInResolver.resolve(findingPurl, ranges, vulnId);
		if (fixedIn.verdict() == FixedInVerdict.FIXED_IN && null != fixedIn.version()) {
			Vulnerability.Version v = new Vulnerability.Version();
			v.setVersion(fixedIn.version());
			v.setStatus(Status.UNAFFECTED);
			out.add(v);
		}
		return out;
	}

	/**
	 * Build a single CycloneDX Vulnerability entry for one resolved line: one state group of a finding,
	 * with the record and entry the resolver chose for it (FDAW-17 / FDAW-73 3.3, 3.5).
	 */
	private Vulnerability buildVdrVulnerabilityEntry(ResolvedFinding line, VdrContext vdrContext,
			ZonedDateTime cutOffDate) {
		VulnerabilityDto vulnDto = line.finding();
		AnalysisState defaultAnalysisState = line.groupState();
		Vulnerability vuln = new Vulnerability();

		// Set vulnerability ID
		vuln.setId(vulnDto.vulnId());

		// Source from the source DTO.
		setVulnerabilityCommonFields(vuln, vulnDto);
		// Description / cwes / advisories / alias references / published / updated come from the
		// canonical vulnerability_records row pre-resolved on vdrContext.
		VulnerabilityRecordData record = recordFor(vdrContext.enrichmentByPrimaryId(), vulnDto);
		applyVulnerabilityEnrichmentFromRecord(vuln, record);
		// Ratings: the finding's own (assessed when the line's entry sets a severity) and the record's CVSS
		// (FDAW-166 3.2); the one place this entry's ratings are written.
		setVulnerabilityRatings(vuln, vulnDto, line.entry(), record);

		// Build affects list - include both PURL and release bom-refs
		List<Vulnerability.Affect> affects = new ArrayList<>();
		
		// Always add the PURL as an affect, with the advisory's affected range for its package
		if (vulnDto.purl() != null) {
			Vulnerability.Affect purlAffect = new Vulnerability.Affect();
			purlAffect.setRef(vulnDto.purl());
			List<Vulnerability.Version> versions = affectedVersions(vulnDto.purl(),
					null == record ? null : record.getAffectedRanges(), vulnDto.vulnId());
			if (!versions.isEmpty()) purlAffect.setVersions(versions);
			affects.add(purlAffect);
			affects.addAll(bomLinkAffects(vdrContext.pin(), vdrContext.bomLinks(), vulnDto.purl(), versions,
					vulnDto.vulnId()));
		}
		
		// Add release bom-refs from sources with this analysis state
		Set<String> addedRefs = new HashSet<>();
		if (vulnDto.purl() != null) {
			addedRefs.add(vulnDto.purl()); // Don't duplicate PURL
		}
		
		// FDAW-152 3.1: a package build names no release; the device link follows instead
		for (FindingSourceDto srcDto : vdrContext.packageBuild() ? List.<FindingSourceDto>of() : line.sources()) {
			if (srcDto.release() != null && !srcDto.release().equals(vdrContext.selfReleaseUuid())) {
				String bomRef = vdrContext.releaseBomRefMap().get(srcDto.release());
				if (bomRef != null && !addedRefs.contains(bomRef)) {
					Vulnerability.Affect releaseAffect = new Vulnerability.Affect();
					releaseAffect.setRef(bomRef);
					affects.add(releaseAffect);
					addedRefs.add(bomRef);
				}
			}
		}
		
		String deviceRef = vdrContext.deviceRef();
		if (null != deviceRef && affects.stream().noneMatch(a -> deviceRef.equals(a.getRef()))) {
			Vulnerability.Affect deviceAffect = new Vulnerability.Affect();
			deviceAffect.setRef(deviceRef);
			affects.add(deviceAffect);
		}
		
		if (!affects.isEmpty()) {
			vuln.setAffects(affects);
		}
		
		// The record that answers for this line, and its entry at the cut-off, were chosen by the resolver.
		// It runs independent of defaultAnalysisState, because DTrack's per-source analysisState can be
		// null while a VulnAnalysisData record (with full CISA VEX triage) exists in ReARM.
		VulnAnalysisData analysisData = line.record();
		boolean full = AssessmentDisclosure.FULL == vdrContext.disclosure();
		
		// Emit analysis block when we have either a DTrack-provided default state or
		// any ReARM-side VulnAnalysisData to surface.
		if (defaultAnalysisState != null || analysisData != null) {
			Vulnerability.Analysis analysis = new Vulnerability.Analysis();
			
			// Start with default if present
			if (defaultAnalysisState != null) {
				analysis.setState(mapVdrAnalysisState(defaultAnalysisState));
			}
			
			if (analysisData != null) {
				VulnAnalysisData.AnalysisHistory targetHistory = line.entry();
				if (targetHistory != null) {
					if (targetHistory.getState() != null) {
						analysis.setState(mapVdrAnalysisState(targetHistory.getState()));
					}
					if (targetHistory.getJustification() != null) {
						analysis.setJustification(mapVdrAnalysisJustification(targetHistory.getJustification()));
					}
					String detail = full ? assessmentDetail(targetHistory.getDetails(), line.effectiveState(), targetHistory)
							: targetHistory.getDetails();
					if (StringUtils.isNotEmpty(detail)) {
						analysis.setDetail(detail);
					}
					// CISA VEX action-statement fields (CDX 1.4+)
					List<AnalysisResponse> historyResponses = targetHistory.getResponses();
					if (historyResponses != null && !historyResponses.isEmpty()) {
						analysis.setResponses(historyResponses.stream()
								.map(ReleaseService::mapVdrAnalysisResponse)
								.toList());
					}
					if (StringUtils.isNotBlank(targetHistory.getRecommendation())) {
						vuln.setRecommendation(targetHistory.getRecommendation());
					}
					if (StringUtils.isNotBlank(targetHistory.getWorkaround())) {
						vuln.setWorkaround(targetHistory.getWorkaround());
					}
				} else {
					// Fallback if history is empty but we have top-level fields (legacy data)
					if (analysisData.getAnalysisState() != null && (cutOffDate == null || analysisData.getCreatedDate() == null || !analysisData.getCreatedDate().isAfter(cutOffDate))) {
						analysis.setState(mapVdrAnalysisState(analysisData.getAnalysisState()));
						if (analysisData.getAnalysisJustification() != null) {
							analysis.setJustification(mapVdrAnalysisJustification(analysisData.getAnalysisJustification()));
						}
					}
				}
			}
			
			vuln.setAnalysis(analysis);
		}
		
		List<Property> assessmentProperties = new ArrayList<>(assessmentProperties(line, full));
		if (vdrContext.packageBuild() && outsideReleaseSbom(vdrContext.pin(), vdrContext.bomLinks(), vulnDto.purl())) {
			assessmentProperties.add(property(ASSESSMENT_OUTSIDE_RELEASE_SBOM, "true"));
		}
		if (!assessmentProperties.isEmpty()) {
			vuln.setProperties(assessmentProperties);
		}
		
		return vuln;
	}

	/**
	 * The {@code reliza:assessment:*} properties of one line, in this order and each only under its
	 * condition (FDAW-17 / FDAW-73 3.5): the KEV marker (listed now, 3.3 rule 0), the suppressed marker,
	 * then, in FULL disclosure only, the entry's discovery method, risk level and one property per control, each
	 * only when the line's state shows it ({@link ShownAssessmentFields}, FDAW-400).
	 */
	static List<Property> assessmentProperties(ResolvedFinding line, boolean full) {
		List<Property> props = new ArrayList<>();
		if (line.knownExploited()) props.add(property(ASSESSMENT_KNOWN_EXPLOITED, "true"));
		if (line.suppressed()) props.add(property(ASSESSMENT_SUPPRESSED, "true"));
		VulnAnalysisData.AnalysisHistory entry = line.entry();
		if (!full || null == entry) return props;
		// FDAW-400: a typed field the line's state hides is not written (ShownAssessmentFields)
		AnalysisState state = line.effectiveState();
		DiscoveryMethod method = ShownAssessmentFields.discoveryMethodOf(state, entry);
		if (null != method) props.add(property(ASSESSMENT_DISCOVERY_METHOD, method.name()));
		RiskLevel risk = ShownAssessmentFields.riskLevelOf(state, entry);
		if (null != risk) props.add(property(ASSESSMENT_RISK_LEVEL, risk.name()));
		for (RiskControl c : ShownAssessmentFields.controlsOf(state, entry)) {
			props.add(property(ASSESSMENT_CONTROL, c.type().name() + ": " + c.description()));
		}
		return props;
	}

	/**
	 * Whether an entry of a package build is outside its release SBOM (FDAW-152 3.2): a pin, a non-blank purl, and
	 * no node of the pinned document under that purl's identity. Without a pin or a purl, never.
	 */
	static boolean outsideReleaseSbom(ReleaseSbomRef pin, BomLinkIndex bomLinks, String purl) {
		return null != pin && null != bomLinks && StringUtils.isNotBlank(purl) && bomLinks.bomRefsOf(purl).isEmpty();
	}

	private static Property property(String name, String value) {
		Property p = new Property();
		p.setName(name);
		p.setValue(value);
		return p;
	}

	/**
	 * The {@code analysis.detail} of an entry (FDAW-138 / FDAW-73 3.5, REQ-354): the analyst's details, then one
	 * item per typed field that is set (discovery method, risk level, one per control in stored order), each
	 * divided from what comes before it by {@link #ASSESSMENT_ITEM_SEPARATOR}, on one line. A typed field
	 * {@code state} hides ({@link ShownAssessmentFields}, FDAW-400) counts as not set. The CycloneDX
	 * serialiser collapses line breaks in this field, so none is added. With no typed field set it is
	 * {@code details} unchanged (null stays null); otherwise blank details start at the first item, and other
	 * details are stripped before the first separator.
	 */
	static String assessmentDetail(String details, AnalysisState state, VulnAnalysisData.AnalysisHistory entry) {
		String typed = assessmentDetailSuffix(ShownAssessmentFields.discoveryMethodOf(state, entry),
				ShownAssessmentFields.riskLevelOf(state, entry), ShownAssessmentFields.controlsOf(state, entry));
		if (null == typed) return details;
		return StringUtils.isBlank(details) ? typed : details.strip() + ASSESSMENT_ITEM_SEPARATOR + typed;
	}

	/**
	 * The typed suffix {@link #assessmentDetail} appends (FDAW-211 / FDAW-175 3.3): one item per typed field that is
	 * set (discovery method, risk level, one per control in the given order; a planned update is printed as not yet in
	 * place, not as a control, FDAW-221), each item from {@link AssessmentDetailTexts}, joined with
	 * {@link #ASSESSMENT_ITEM_SEPARATOR}; null when none is set. The VEX import parser rebuilds it from a statement's
	 * {@code reliza:assessment:*} properties to take it off the details again, so the two cannot drift.
	 */
	public static String assessmentDetailSuffix(DiscoveryMethod method, RiskLevel riskLevel, List<RiskControl> controls) {
		List<String> items = new ArrayList<>();
		if (null != method) {
			items.add(String.format(Locale.ROOT, AssessmentDetailTexts.DISCOVERY_METHOD_ITEM, AssessmentLabels.of(method)));
		}
		if (null != riskLevel) {
			items.add(String.format(Locale.ROOT, AssessmentDetailTexts.RISK_LEVEL_ITEM, AssessmentLabels.of(riskLevel)));
		}
		if (null != controls) {
			for (RiskControl c : controls) {
				items.add(RiskControlType.PLANNED_UPDATE == c.type()
						? String.format(Locale.ROOT, AssessmentDetailTexts.PLANNED_UPDATE_ITEM, c.description())
						: String.format(Locale.ROOT, AssessmentDetailTexts.CONTROL_ITEM, AssessmentLabels.of(c.type()),
								c.description()));
			}
		}
		if (items.isEmpty()) return null;
		return String.join(ASSESSMENT_ITEM_SEPARATOR, items);
	}

	/** The analysis key of a purl and a finding id, as the resolver keys records (FDAW-165 reads it too). */
	public static String computeAnalysisKey(String purl, String vulnId) {
		return Utils.purlIdentity(purl) + "|" + vulnId;
	}
	
	/**
	 * Extract component name from PURL
	 * @param purl Package URL
	 * @return Component name or null if extraction fails
	 */
	private String extractNameFromPurl(String purl) {
		if (purl == null || !purl.startsWith("pkg:")) {
			return null;
		}
		try {
			PackageURL packageUrl = new PackageURL(purl);
			return packageUrl.getName();
		} catch (Exception e) {
			log.debug("Failed to extract name from PURL: {}", purl);
			return null;
		}
	}
	
	/**
	 * Clone a CycloneDX Component object (excluding bom-ref which must be set by caller)
	 * 
	 * Uses shallow copy for all fields since VDR context is read-only.
	 * Not copied: Nested components (VDR uses flat structure), bom-ref (set by caller)
	 * 
	 * @param source The source component to clone (must not be null)
	 * @return A cloned component without bom-ref set
	 */
	private Component cloneComponent(Component source) {
		if (source == null) {
			throw new IllegalArgumentException("Source component cannot be null");
		}
		
		Component clone = new Component();
		clone.setType(source.getType());
		clone.setName(source.getName());
		clone.setVersion(source.getVersion());
		clone.setPurl(source.getPurl());
		clone.setGroup(source.getGroup());
		
		// Shallow copy all fields - acceptable for read-only VDR context
		clone.setHashes(source.getHashes());
		clone.setProperties(source.getProperties());
		clone.setExternalReferences(source.getExternalReferences());
		clone.setLicenses(source.getLicenses());
		clone.setSupplier(source.getSupplier());
		clone.setPublisher(source.getPublisher());
		clone.setDescription(source.getDescription());
		clone.setScope(source.getScope());
		clone.setCpe(source.getCpe());
		clone.setSwid(source.getSwid());
		clone.setPedigree(source.getPedigree());
		clone.setEvidence(source.getEvidence());
		clone.setReleaseNotes(source.getReleaseNotes());
		
		// Note: NOT copying nested components - VDR should have flat component list only
		// Note: bom-ref is NOT copied, caller must set it
		return clone;
	}
	
	/**
	 * Map internal severity to CycloneDX severity
	 */
	static Rating.Severity mapVdrSeverity(VulnerabilitySeverity severity) {
		return switch (severity) {
			case CRITICAL -> Rating.Severity.CRITICAL;
			case HIGH -> Rating.Severity.HIGH;
			case MEDIUM -> Rating.Severity.MEDIUM;
			case LOW -> Rating.Severity.LOW;
			case UNASSIGNED -> Rating.Severity.UNKNOWN;
		};
	}
	
	/**
	 * Every {@code metadata.properties} entry a VDR carries (and so every CycloneDX VEX, which starts
	 * from the VDR), in one place so tests call production code:
	 * <ul>
	 *   <li>the snapshot block when there is a cut-off: VDR_SNAPSHOT, VDR_CUTOFF_DATE (RFC-3339 UTC,
	 *       B16), VDR_SNAPSHOT_TYPE and VDR_SNAPSHOT_VALUE when given;</li>
	 *   <li>always VDR_ANALYSIS_STATE; VDR_ANALYSIS_REASON when NOT_ANALYSED;
	 *       VDR_ANALYSIS_COMPLETED_AT when COMPLETED or PARTIAL; the two release counts when PARTIAL;</li>
	 *   <li>always VDR_KEV_CATALOG_SOURCE ({@code NONE} when {@code kev} is null);
	 *       VDR_KEV_CATALOG_DATE when the source published one; VDR_KEV_CATALOG_SYNCED_AT when stamped.</li>
	 * </ul>
	 */
	static void attachVdrMetadataProperties(Metadata metadata, ZonedDateTime cutOffDate, VdrSnapshotType snapshotType,
			String snapshotValue, VdrAnalysisState.Derived analysis, KevCatalogState kev) {
		if (metadata.getProperties() == null) {
			metadata.setProperties(new ArrayList<>());
		}
		List<Property> props = metadata.getProperties();
		if (cutOffDate != null) {
			addVdrProperty(props, VdrMetadataProperty.VDR_SNAPSHOT, "true");
			addVdrProperty(props, VdrMetadataProperty.VDR_CUTOFF_DATE, Utils.toRfc3339Utc(cutOffDate));
			// Use uppercase enum name for GraphQL compatibility
			if (snapshotType != null) addVdrProperty(props, VdrMetadataProperty.VDR_SNAPSHOT_TYPE, snapshotType.name());
			if (snapshotValue != null) addVdrProperty(props, VdrMetadataProperty.VDR_SNAPSHOT_VALUE, snapshotValue);
		}
		addVdrProperty(props, VdrMetadataProperty.VDR_ANALYSIS_STATE, analysis.state().name());
		if (analysis.state() == VdrAnalysisState.NOT_ANALYSED && analysis.reason() != null) {
			addVdrProperty(props, VdrMetadataProperty.VDR_ANALYSIS_REASON, analysis.reason().name());
		}
		if (analysis.state() != VdrAnalysisState.NOT_ANALYSED && analysis.completedAt() != null) {
			addVdrProperty(props, VdrMetadataProperty.VDR_ANALYSIS_COMPLETED_AT, Utils.toRfc3339Utc(analysis.completedAt()));
		}
		if (analysis.state() == VdrAnalysisState.PARTIAL) {
			addVdrProperty(props, VdrMetadataProperty.VDR_ANALYSIS_RELEASES_ANALYSED,
					String.valueOf(analysis.analysedReleases()));
			addVdrProperty(props, VdrMetadataProperty.VDR_ANALYSIS_RELEASES_NOT_ANALYSED,
					String.valueOf(analysis.notAnalysedReleases()));
		}
		addVdrProperty(props, VdrMetadataProperty.VDR_KEV_CATALOG_SOURCE,
				null == kev ? VdrMetadataProperty.NO_KEV_SOURCE : kev.source().name());
		if (null != kev && null != kev.dateReleased()) {
			addVdrProperty(props, VdrMetadataProperty.VDR_KEV_CATALOG_DATE,
					Utils.toRfc3339Utc(kev.dateReleased().atZone(ZoneOffset.UTC)));
		}
		if (null != kev && null != kev.syncedAt()) {
			addVdrProperty(props, VdrMetadataProperty.VDR_KEV_CATALOG_SYNCED_AT,
					Utils.toRfc3339Utc(kev.syncedAt().atZone(ZoneOffset.UTC)));
		}
	}

	private static void addVdrProperty(List<Property> props, VdrMetadataProperty name, String value) {
		Property p = new Property();
		p.setName(name.toString());
		p.setValue(value);
		props.add(p);
	}

	/**
	 * Whether the vulnerability analysis behind this release's VDR has happened (FDAW-2, B2), per
	 * release unit: a release with scannable children is derived from them (recursively, each
	 * release once), never from its own stored firstScanned, which carries the no-BOM anchor of
	 * SBOM-less children; a release without is a leaf. The children are the metrics rollup's own
	 * (org-scoped reads, document rounds left out). Reads the stored bomScan tally and gathers a
	 * release's own artifacts only when that tally is absent or has scannable BOMs.
	 */
	public VdrAnalysisState.Derived vdrAnalysisStateOf(ReleaseData rd) {
		return vdrAnalysisStateOf(rd, new HashSet<>());
	}

	private VdrAnalysisState.Derived vdrAnalysisStateOf(ReleaseData rd, Set<UUID> visited) {
		visited.add(rd.getUuid());
		List<ReleaseData> scannableChildren = releaseMetricsComputeService.scannableChildrenOf(rd);
		ReleaseMetricsDto metrics = rd.getMetrics();
		ReleaseMetricsDto.BomScanTally stored = null != metrics ? metrics.getBomScan() : null;
		// A leaf is a release without scannable children. A product whose children were all counted
		// under an earlier branch (a shared child) is still a product: it adds its own BOMs only, never
		// its stored rollup, whose firstScanned may be a child's no-BOM anchor.
		if (scannableChildren.isEmpty()) {
			ReleaseMetricsDto.BomScanTally tally = null != stored ? stored
					: releaseMetricsComputeService.tallyBomScanInputs(rd);
			return VdrAnalysisState.deriveLeaf(metrics, tally);
		}
		VdrAnalysisState.OwnBomFacts own;
		if (null != stored && stored.state() == ReleaseMetricsDto.BomScanState.NO_BOMS) {
			own = null;
		} else if (null != stored && stored.scannableBoms() == 0) {
			own = new VdrAnalysisState.OwnBomFacts(stored, null, false);
		} else {
			own = releaseMetricsComputeService.ownBomFacts(rd);
		}
		List<VdrAnalysisState.Derived> derivedChildren = new ArrayList<>();
		for (ReleaseData child : scannableChildren) {
			if (visited.add(child.getUuid())) derivedChildren.add(vdrAnalysisStateOf(child, visited));
		}
		return VdrAnalysisState.combine(own, derivedChildren);
	}

	/**
	 * Build the deterministic VDR {@code serialNumber} (urn:uuid:...) for a given release snapshot.
	 *
	 * The seed shape is intentionally part of the external contract: any change re-keys every
	 * previously-exported VDR and breaks consumer idempotency. {@code VulnAnalysisServiceVdrSerialTest}
	 * pins the exact seed format + expected UUID for a known input so accidental refactors fail loudly.
	 *
	 * Seed components (pipe-separated, UTF-8):
	 *   releaseUuid | snapshotType.name() (or "LIVE") | snapshotValue (or "") |
	 *   cutOffDate.toInstant().toString() (or "") | "withSuppressed" / "noSuppressed"
	 * Hashed via {@link UUID#nameUUIDFromBytes(byte[])} (v3, MD5).
	 */
	static String buildVdrSerialNumber(UUID releaseUuid, VdrSnapshotType snapshotType, String snapshotValue,
			ZonedDateTime cutOffDate, Boolean includeSuppressed) {
		String serialSeed = String.join("|",
				String.valueOf(releaseUuid),
				snapshotType != null ? snapshotType.name() : "LIVE",
				snapshotValue != null ? snapshotValue : "",
				cutOffDate != null ? cutOffDate.toInstant().toString() : "",
				Boolean.TRUE.equals(includeSuppressed) ? "withSuppressed" : "noSuppressed");
		UUID serialUuid = UUID.nameUUIDFromBytes(serialSeed.getBytes(java.nio.charset.StandardCharsets.UTF_8));
		return "urn:uuid:" + serialUuid;
	}

	/**
	 * Deterministic {@code serialNumber} generator for CycloneDX VEX documents. Mirrors
	 * {@link #buildVdrSerialNumber} but prefixes the seed with {@code "VEX|"} and appends the
	 * {@code includeInTriage} flag so that:
	 * <ul>
	 *   <li>A release's VDR and VEX for the same snapshot always receive distinct urn:uuids
	 *       (two documents, two identities).</li>
	 *   <li>Toggling {@code includeInTriage} produces a distinct VEX serial (because the
	 *       statement set differs).</li>
	 * </ul>
	 * Seed shape is pinned by {@code ReleaseServiceVdrSerialTest} (alongside the VDR shape).
	 */
	static String buildCdxVexSerialNumber(UUID releaseUuid, VdrSnapshotType snapshotType, String snapshotValue,
			ZonedDateTime cutOffDate, Boolean includeSuppressed, Boolean includeInTriage) {
		String serialSeed = String.join("|",
				"VEX",
				String.valueOf(releaseUuid),
				snapshotType != null ? snapshotType.name() : "LIVE",
				snapshotValue != null ? snapshotValue : "",
				cutOffDate != null ? cutOffDate.toInstant().toString() : "",
				Boolean.TRUE.equals(includeSuppressed) ? "withSuppressed" : "noSuppressed",
				Boolean.TRUE.equals(includeInTriage) ? "withTriage" : "noTriage");
		UUID serialUuid = UUID.nameUUIDFromBytes(serialSeed.getBytes(java.nio.charset.StandardCharsets.UTF_8));
		return "urn:uuid:" + serialUuid;
	}

	/**
	 * Convert the DTO's {@code cwes} set into the integer list CDX 1.6 expects on
	 * {@code vulnerabilities[].cwes}.
	 *
	 * <p>Going forward the DTO stores prefixed strings like {@code "CWE-79"} (room for non-numeric
	 * taxonomies in the future). Pre-{@code f67a1d16} artifact metrics, however, hold raw JSON
	 * integer arrays — Jackson coerces those to bare numeric strings ({@code "79"}) when the field
	 * type is {@code Set<String>}. Accept both shapes; silently skip anything else (other taxonomy,
	 * typo, etc.). Returns an empty list when the input is null or has no parseable entries.
	 */
	static List<Integer> parseCwesToCdxIntegers(Set<String> cwes) {
		if (cwes == null || cwes.isEmpty()) return new ArrayList<>();
		// LinkedHashSet preserves insertion order while folding duplicates that arise when
		// the union-merge holds both "CWE-79" and "79" for the same id (e.g. one artifact
		// pre-Phase-1b, another post-).
		java.util.LinkedHashSet<Integer> dedup = new java.util.LinkedHashSet<>();
		for (String cwe : cwes) {
			if (cwe == null) continue;
			String numericPart = cwe.trim();
			if (numericPart.regionMatches(true, 0, "CWE-", 0, 4)) {
				numericPart = numericPart.substring(4);
			}
			try {
				dedup.add(Integer.parseInt(numericPart));
			} catch (NumberFormatException ignored) { /* skip non-numeric */ }
		}
		return new ArrayList<>(dedup);
	}

	/**
	 * Map internal analysis state to CycloneDX analysis state. Internal names mirror CDX 1.6.
	 */
	private static Vulnerability.Analysis.State mapVdrAnalysisState(AnalysisState state) {
		return switch (state) {
			case EXPLOITABLE -> Vulnerability.Analysis.State.EXPLOITABLE;
			case IN_TRIAGE -> Vulnerability.Analysis.State.IN_TRIAGE;
			case FALSE_POSITIVE -> Vulnerability.Analysis.State.FALSE_POSITIVE;
			case NOT_AFFECTED -> Vulnerability.Analysis.State.NOT_AFFECTED;
			case RESOLVED -> Vulnerability.Analysis.State.RESOLVED;
		};
	}
	
	/**
	 * Map internal analysis response to CycloneDX analysis response (CDX 1.4+).
	 */
	private static Vulnerability.Analysis.Response mapVdrAnalysisResponse(AnalysisResponse response) {
		return switch (response) {
			case CAN_NOT_FIX -> Vulnerability.Analysis.Response.CAN_NOT_FIX;
			case WILL_NOT_FIX -> Vulnerability.Analysis.Response.WILL_NOT_FIX;
			case UPDATE -> Vulnerability.Analysis.Response.UPDATE;
			case ROLLBACK -> Vulnerability.Analysis.Response.ROLLBACK;
			case WORKAROUND_AVAILABLE -> Vulnerability.Analysis.Response.WORKAROUND_AVAILABLE;
		};
	}
	
	/**
	 * Map internal analysis justification to CycloneDX analysis justification
	 */
	private Vulnerability.Analysis.Justification mapVdrAnalysisJustification(AnalysisJustification justification) {
		return switch (justification) {
			case CODE_NOT_PRESENT -> Vulnerability.Analysis.Justification.CODE_NOT_PRESENT;
			case CODE_NOT_REACHABLE -> Vulnerability.Analysis.Justification.CODE_NOT_REACHABLE;
			case REQUIRES_CONFIGURATION -> Vulnerability.Analysis.Justification.REQUIRES_CONFIGURATION;
			case REQUIRES_DEPENDENCY -> Vulnerability.Analysis.Justification.REQUIRES_DEPENDENCY;
			case REQUIRES_ENVIRONMENT -> Vulnerability.Analysis.Justification.REQUIRES_ENVIRONMENT;
			case PROTECTED_BY_COMPILER -> Vulnerability.Analysis.Justification.PROTECTED_BY_COMPILER;
			case PROTECTED_AT_RUNTIME -> Vulnerability.Analysis.Justification.PROTECTED_AT_RUNTIME;
			case PROTECTED_AT_PERIMETER -> Vulnerability.Analysis.Justification.PROTECTED_AT_PERIMETER;
			case PROTECTED_BY_MITIGATING_CONTROL -> Vulnerability.Analysis.Justification.PROTECTED_BY_MITIGATING_CONTROL;
		};
	}
	
}
