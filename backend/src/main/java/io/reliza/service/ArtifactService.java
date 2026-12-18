/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import tools.jackson.core.JacksonException;
import java.io.IOException;
import java.time.ZonedDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.scheduling.annotation.Async;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import io.reliza.model.dto.CarryForwardArm;
import io.reliza.model.dto.CarryForwardPairing;
import io.reliza.model.dto.CarryForwardTally;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;

import tools.jackson.databind.JsonNode;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.CommonVariables;
import io.reliza.common.HeapPressureGuard;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.DependencyTrackIntegration;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.SerializationFormat;
import io.reliza.model.ArtifactData.SpecVersion;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.OrganizationData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.OASResponseDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.Rebom.RebomResponse;
import io.reliza.model.BranchData;
import io.reliza.model.DeliverableData;
import io.reliza.model.ReleaseData;
import io.reliza.model.SourceCodeEntryData;
import io.reliza.model.VariantData;
import io.reliza.repositories.ArtifactLiteRepository;
import io.reliza.repositories.ArtifactRepository;
import io.reliza.service.CanonicalContentPolicy.RearmDigest;
import io.reliza.service.IntegrationService.DependencyTrackUploadResult;
import io.reliza.service.IntegrationService.UploadableBom;
import io.reliza.service.RebomService.MalformedRebomAnswerException;
import io.reliza.service.SbomUpdateGuard.UploadKind;
import io.reliza.ws.UnpackedUpload;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

@Service
@Slf4j
public class ArtifactService {

	@Autowired
    private SharedArtifactService sharedArtifactService;
	
	@Autowired
    private RebomService rebomService;
	
	@Autowired
    private IntegrationService integrationService;
	
	@Autowired
	private BomLifecycleService bomLifecycleService;
	
	@Lazy
	@Autowired
	private DTrackService dtrackService;
	
	@Autowired
    private SystemInfoService systemInfoService;
	
	@Lazy
	@Autowired
	private VulnAnalysisService vulnAnalysisService;
	
	@Autowired
	private BranchService branchService;
	
	@Lazy
	@Autowired
	private SharedReleaseService sharedReleaseService;
	
	@Autowired
	private GetSourceCodeEntryService getSourceCodeEntryService;
	
	@Autowired
	private VariantService variantService;
	
	@Lazy
	@Autowired
	private GetDeliverableService getDeliverableService;

	@Lazy
	@Autowired
	private SbomUpdateGuard sbomUpdateGuard;

	/** SAFE-3 REQ-321. Lazy: {@link SbomComponentService} injects this service. */
	@Lazy
	@Autowired
	private SbomComponentService sbomComponentService;

	@Lazy
	@Autowired
	private ArtifactRetentionLock artifactRetentionLock;

	/**
	 * The read-only guarantee of the ingested snapshot (TPF-182 design 3.9, TPF-195). Absent in CE, where nothing is
	 * ingested and every check is skipped.
	 */
	@Autowired(required = false)
	private UpstreamSnapshotGuard upstreamSnapshotGuard;
	
	@PersistenceContext
	private EntityManager entityManager;

	private final ArtifactRepository repository;
	private final ArtifactLiteRepository liteRepository;

    private final String url;
    private final WebClient webClient;
	private final String registryNamespace;


    public ArtifactService(
		ArtifactRepository repository,
		ArtifactLiteRepository liteRepository,
		@Value("${relizaprops.ociArtifacts.namespace}") String registryNamespace,
        @Value("${relizaprops.ociArtifacts.serviceUrl}") String url
	) {
		this.repository = repository;
		this.liteRepository = liteRepository;
        this.url= url;
		this.registryNamespace = registryNamespace;
		// Configure WebClient with increased buffer size for large OCI artifacts
		ExchangeStrategies strategies = ExchangeStrategies.builder()
			.codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(50 * 1024 * 1024)) // 50MB buffer
			.build();
		
		this.webClient = WebClient.builder()
			.baseUrl(this.url)
			.exchangeStrategies(strategies)
			.build();
	}
	
	/**
	 * Generate monthly OCI repository name for artifact storage rotation.
	 * Format: namespace/downloadable-artifacts-YYYY-MM (e.g., reliza/downloadable-artifacts-2026-03)
	 * Uses UTC timezone to ensure consistency with rebom-backend TypeScript implementation.
	 * 
	 * @return Monthly repository name string with namespace prefix
	 */
	private String getMonthlyRepositoryName() {
		ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
		return String.format("%s/downloadable-artifacts-%04d-%02d", 
			this.registryNamespace,
			now.getYear(), 
			now.getMonthValue());
	}
	
	public Optional<ArtifactData> getArtifactData (UUID uuid) {
		Optional<ArtifactData> aData = Optional.empty();
		Optional<Artifact> a = sharedArtifactService.getArtifact(uuid);
		if (a.isPresent()) {
			aData = Optional
							.of(
								ArtifactData
									.dataFromRecord(a
										.get()
								));
		}
		return aData;
	}

    /**
     * Returns the artifact data for a specific version. If version is null or matches the current version, returns the latest.
     * Otherwise, searches previousVersions for a matching version.
     */
    public Optional<ArtifactData> getArtifactDataByVersion(UUID uuid, Integer version) {
        Optional<ArtifactData> latestOpt = getArtifactData(uuid);
        if (version == null || latestOpt.isEmpty()) return latestOpt;
        ArtifactData latest = latestOpt.get();
        if (latest.getVersion() != null && version.toString().equals(latest.getVersion())) {
            return latestOpt;
        }
        if (latest.getPreviousVersions() != null) {
            for (ArtifactData.ArtifactVersionSnapshot snap : latest.getPreviousVersions()) {
                if (snap.version() != null && version.toString().equals(snap.version())) {
                    return Optional.of(ArtifactData.ArtifactVersionSnapshot.fromSnapshot(snap));
                }
            }
        }
        return Optional.empty();
    }

	public List<Artifact> getArtifacts (Iterable<UUID> uuids) {
		return (List<Artifact>) repository.findAllById(uuids);
	}
	
	public List<ArtifactData> getArtifactDataList (Iterable<UUID> uuids) {
		List<Artifact> artifacts = getArtifacts(uuids);
		return artifacts.stream().map(ArtifactData::dataFromRecord).collect(Collectors.toList());
	}

	/**
	 * Totals-only read: ArtifactData built from the light view (no per-finding
	 * metric detail arrays). Use on read paths that only need artifact fields +
	 * severity/policy totals to avoid loading the heavy metrics jsonb. For
	 * detail-level needs use {@link #getArtifactData(UUID)}.
	 */
	public Optional<ArtifactData> getArtifactDataLight (UUID uuid) {
		return liteRepository.findById(uuid).map(ArtifactData::fromLite);
	}

	/** Batch totals-only read counterpart to {@link #getArtifactDataList(Iterable)}. */
	public List<ArtifactData> getArtifactDataListLight (Collection<UUID> uuids) {
		if (uuids == null || uuids.isEmpty()) {
			return new LinkedList<>();
		}
		return liteRepository.findByUuidIn(uuids).stream()
				.map(ArtifactData::fromLite)
				.collect(Collectors.toList());
	}

	public List<Artifact> listArtifactsByOrg (UUID org) {
		return repository.listArtifactsByOrg(org.toString());
	}
	
	public Optional<Artifact> findArtifactByStoredDigest (UUID orgUuid, String digest) {
		Optional<Artifact> a = Optional.empty();
		List<Artifact> artifacts = repository.findArtifactsByStoredDigest(orgUuid.toString(), digest);
		if( null != artifacts && artifacts.size() > 0){
			a = Optional.of(artifacts.get(0));
		}
		return a;
	}
	
	/**
	 * Loads artifact identities for the given DTrack projects. Use when the
	 * caller only needs the artifact identities —
	 * materializing the full {@link Artifact} fires Hibernate's JSONB
	 * snapshot deep-copy on the {@code metrics} column for every result,
	 * which has been a heap-pressure source on large sweeps (see PR #92 /
	 * #94 for the equivalent pattern on other batch loops).
	 */
	public List<UUID> listArtifactUuidsByDtrackProjects (Collection<UUID> dtrackProjects) {
		Set<UUID> uniqueDtrackProjects = new HashSet<>(dtrackProjects);
		List<String> dtrackProjectsForQuery = uniqueDtrackProjects.stream().map(x -> x.toString()).toList();
		return repository.findArtifactUuidsByDtrackProjects(dtrackProjectsForQuery);
	}

	/**
	 * BOM-typed artifacts with an internalBom but no canonical-map row,
	 * created within [fromTs, toTs) — drivers for the watermark-windowed
	 * unmapped-BOM sweep in
	 * {@code SbomComponentService.sweepUnmappedBomArtifacts}.
	 */
	public List<UUID> listUnmappedBomArtifactUuidsInWindow (ZonedDateTime fromTs, ZonedDateTime toTs, int lim) {
		return repository.findUnmappedBomArtifactUuidsInWindow(fromTs, toTs, lim,
				ComponentKindPolicy.notScannedKindNames());
	}

	/** Creation date of the oldest BOM artifact — sweep watermark bootstrap. */
	public ZonedDateTime getOldestBomArtifactCreatedDate () {
		java.time.Instant oldest = repository.findOldestBomArtifactCreatedDate();
		return oldest == null ? null : ZonedDateTime.ofInstant(oldest, ZoneOffset.UTC);
	}

	//Creates or Updates existing artifact
	@Transactional
	public Artifact createArtifact(ArtifactDto artifactDto, WhoUpdated wu) throws RelizaException{
		// A new version of an ingested artifact is refused before anything else answers (TPF-195, path 7), decided on
		// the organization of the stored row, not the dto's.
		if (null != upstreamSnapshotGuard && null != artifactDto.getUuid()) {
			Optional<ArtifactData> named = getArtifactData(artifactDto.getUuid());
			if (named.isPresent()) {
				upstreamSnapshotGuard.refuseIngestedArtifacts(named.get().getOrg(), List.of(named.get().getUuid()));
			}
		}
		// The digest records here are the CALLER'S. addArtifactManual reaches this method
		// directly when the mutation carries no file, and that branch would otherwise persist
		// whatever digest records the caller sent -- including an AS_UPLOADED that nothing on
		// the server ever computed, which is the one claim this scope exists to make.
		//
		// uploadArtifact does NOT come through here. It runs this same check on its caller's
		// records first, then adds the records the server derived (AS_UPLOADED, RAW_OCI_STORAGE
		// from retainRawUpload) and persists through persistArtifact. Routing it through this
		// guard refused the server's own records and with them every CycloneDX and SPDX upload.
		Utils.rejectServerDerivedDigestScopes(artifactDto.getDigestRecords());
		Utils.rejectDeclaredStorageDigestScope(artifactDto.getDigestRecords());
		rejectReArmStorageWithoutFile(artifactDto);
		return persistArtifact(artifactDto, wu);
	}

	/**
	 * {@link #createArtifact} writes an artifact WITHOUT bytes, and persistArtifact rebuilds the
	 * whole record from the dto. So two writes cannot come through it:
	 *
	 * <ul>
	 * <li>An artifact that claims storedIn=REARM: there are no bytes for ReARM to store, and a BOM
	 * of that shape failed AcollectionService on its missing internalBom, so the request was a
	 * 500.</li>
	 * <li>A new version of an artifact whose bytes ReARM holds: stored in ReARM, or carrying an
	 * internalBom, which legacy rows can have with storedIn unset. The UI's "Upload New Artifact
	 * Version" form submitted without a file sends exactly this (storedIn=REARM, empty
	 * digestRecords, empty version), and the rebuild dropped everything the server had derived from
	 * the stored bytes: internalBom, every digest record including AS_UPLOADED and RAW_OCI_STORAGE,
	 * both repository names. For a BOM on a source code entry or a deliverable that wipe was
	 * committed, and every later save of the release then failed in AcollectionService. Refused
	 * whatever storage the dto claims, since claiming another would discard the bytes the same
	 * way.</li>
	 * </ul>
	 *
	 * Everything else is unchanged, including artifacts with download links and storedIn unset,
	 * which is how API callers such as the integration tests attach a link.
	 */
	private void rejectReArmStorageWithoutFile(ArtifactDto artifactDto) throws RelizaException {
		boolean newVersion = null != artifactDto.getUuid();
		if (StoredIn.REARM == artifactDto.getStoredIn()) {
			throw new RelizaException(newVersion
					? "A new version of this artifact must include a file."
					: "An artifact stored in ReARM must include a file; "
							+ "use external storage with a download link for an artifact without one.");
		}
		if (newVersion) {
			Optional<ArtifactData> existing = getArtifactData(artifactDto.getUuid());
			if (existing.isPresent() && holdsStoredBytes(existing.get())) {
				throw new RelizaException("A new version of this artifact must include a file.");
			}
		}
	}

	/** FDAW-241: the text of the refusal of an upload whose dto names no storage. */
	static final String UPLOAD_WITHOUT_STORAGE_REFUSAL =
			"An uploaded artifact must name its storage: storedIn REARM or EXTERNALLY.";

	/** FDAW-97: the text of {@link #rejectStorageChangeOfStoredBytes}. */
	static final String STORAGE_CHANGE_REFUSAL = "A new version of an artifact stored in ReARM must also be stored in ReARM; "
			+ "add the external link as a new artifact.";

	/** Whether ReARM holds bytes for this row: stored in ReARM, or carrying an internalBom (legacy rows have it with storedIn unset). */
	static boolean holdsStoredBytes(ArtifactData ad) {
		return StoredIn.REARM == ad.getStoredIn() || null != ad.getInternalBom();
	}

	/**
	 * FDAW-97: {@link #uploadArtifact} stores nothing for a dto that is not stored in ReARM, and
	 * persistArtifact then rebuilds the row from the dto. Over a row whose bytes ReARM holds that
	 * rebuild drops the system tags, the digest records, the internalBom and both repository names,
	 * and at an unchanged version the version history too. Refused whatever version the dto names.
	 */
	private static void rejectStorageChangeOfStoredBytes(ArtifactDto artifactDto, ArtifactData existingAd)
			throws RelizaException {
		if (null == existingAd || StoredIn.REARM == artifactDto.getStoredIn()) return;
		if (holdsStoredBytes(existingAd)) throw new RelizaException(STORAGE_CHANGE_REFUSAL);
	}

	/**
	 * The artifact write itself, with no guard on the digest records: by the time a dto reaches
	 * here its records are trusted, either because {@link #createArtifact} just checked them or
	 * because {@link #uploadArtifact} checked the caller's and added the server's own.
	 *
	 * <p>Package-private on purpose. Every public way to write an artifact passes the
	 * caller-input guard exactly once, and nothing outside this class gets a route around it.
	 * Both callers are transactional, so this runs inside their transaction.
	 */
	Artifact persistArtifact(ArtifactDto artifactDto, WhoUpdated wu) throws RelizaException {
		log.debug("RGDEBUG: create Artifact called: {}", artifactDto);
		Artifact a;
		Optional<Artifact> oa = Optional.empty();
		if(null != artifactDto.getUuid()){
			oa = sharedArtifactService.getArtifact(artifactDto.getUuid());
		}
		if(oa.isEmpty()){
			a = new Artifact();
			if (null != artifactDto.getUuid()) a.setUuid(artifactDto.getUuid());
		}else {
			a = oa.get();
			refuseUnknownStoredType(ArtifactData.dataFromRecord(a));
		}
		validateArtifactFields(artifactDto);
		ArtifactData ad = ArtifactData.artifactDataFactory(artifactDto, a.getUuid());
		// SAFE-3 REQ-321, d13: the stored REARM digest, captured here as an immutable value before the
		// metrics write and saveArtifact below: `a` is oa.get(), and saveArtifact sets the new record on
		// it. Read through SAFE-12's CanonicalContentPolicy (its F-10 follow-up), the reading the
		// reconcile itself uses: every REARM value, so an AMBIGUOUS record compares by its values.
		RearmDigest storedRearmDigest = RearmDigest.NONE;
		if (oa.isPresent()) {
			ArtifactData storedAd = ArtifactData.dataFromRecord(oa.get());
			// The dto never carries a TEA id (task TEA-5): a re-upload of this row in place is the same
			// TEA artifact at a later revision, so the stored id is carried forward.
			ad.setTeaUuid(storedAd.getTeaUuid());
			storedRearmDigest = CanonicalContentPolicy.rearmDigest(storedAd.getDigestRecords());
			// FDAW-5 (3.9): an in-place write never takes the row's status from the caller, so
			// archiveArtifact, behind the retention lock, stays the only writer of ARCHIVED on an
			// existing row. A new row is still born with the status the dto names.
			ad.setStatus(storedAd.getStatus());
		}
		// IN-PLACE re-upload: this row already existed, so a fresh artifactDataFactory product would
		// take its empty metrics straight over the column and wipe the findings. That is the SAME
		// collapse-to-zero the replacement seam fixes, on the other branch of the same mutation:
		// validateCycloneDxUpdate only mints a new uuid when the BOM's serialNumber CHANGES, so the
		// ordinary "new version of this BOM" flow -- and all SPDX, which never reassigns -- reuse the
		// row and land here instead.
		//
		// Carry the findings forward for exactly the reason the other seam does: the new content has
		// not been scanned, so the release has nothing to merge and drops to zero until it is. Scan
		// stamps stay null, which is already what happens today, so the only change is that the
		// findings survive.
		//
		// The successor argument is the row's INCOMING metrics, not a blank object. An earlier
		// revision passed `new DependencyTrackIntegration()` here, which broke two things at once:
		// it discarded whatever artifactDataFactory had just parsed off this upload (SARIF / VDR /
		// BOV findings, and the DTrack project + upload token registered for THIS submission), and
		// it made inheritFindingsFromPredecessor's "never overwrite a real scan" guard unreachable,
		// because a throwaway object's firstScanned is always null. Pass the real metrics and both
		// guards do their job -- an upload that already carries its own findings declines.
		DependencyTrackIntegration carried = oa.isEmpty() ? null
				: SharedArtifactService.inheritFindingsFromPredecessor(
						ad.getMetrics(), ArtifactData.dataFromRecord(oa.get()).getMetrics());
		if (null != carried) {
			// BEFORE saveArtifact, and ad.setMetrics below, on purpose. saveArtifactMetrics stamps the
			// metrics_audit row from the entity's CURRENT column, and `a` is the same managed row --
			// so running it after saveArtifact would have overwritten that column with the blank
			// incoming metrics first, and the audit row would record an empty snapshot rather than the
			// findings it replaced. Replaying an artifact's audit trail across an in-place re-upload
			// would then show a phantom drop-to-zero revision that never existed in the column. Every
			// other saveArtifactMetrics caller passes an entity still holding its prior content.
			// The UNCONDITIONAL write is correct here, unlike the replacement seam. This is an
			// IN-PLACE re-upload: the row is reused, so its persisted firstScanned is still the
			// PREVIOUS upload's and a "only while unscanned" predicate would refuse every time and
			// silently disable this seam. The guard that matters here already ran --
			// inheritFindingsFromPredecessor declined if the INCOMING metrics carried findings or a
			// stamp of their own.
			// This caller FLUSHES the managed entity immediately below, so it must bring the entity
			// into step with what the native writes did -- both fields. Applying the count here rather
			// than inside saveArtifactMetrics keeps the per-minute fan-out path clean: dirtying the
			// entity there would add a full-column UPDATE and a @Version bump to every artifact
			// metrics write in the system. And it must be the count the writer REPORTS, not a
			// hard-coded +1: the duplicate-revision repair branch advances the row twice.
			int bumps = sharedArtifactService.saveArtifactMetrics(a, carried);
			a.setMetricsRevision(a.getMetricsRevision() + bumps);
			// And the carried metrics onto the DTO, so the saveArtifact below writes them rather than
			// putting the blank incoming metrics back over them.
			ad.setMetrics(carried);
		}
		a = sharedArtifactService.saveArtifact(a, ad, wu);
		if (oa.isPresent() && isInventoryBom(ad)
				&& !CanonicalContentPolicy.sameRecord(CanonicalContentPolicy.rearmDigest(ad.getDigestRecords()),
						storedRearmDigest)) {
			// SAFE-3 REQ-321: a new version of an inventory BOM in place (same uuid) changes the
			// inventory of every release holding it, in this upload's transaction.
			sbomComponentService.requestReconcileForArtifact(a.getUuid(), ad.getOrg());
		}
		if (null != carried) {
			// The write went through saveArtifactMetrics above, NOT via saveArtifact alone: that is the
			// single chokepoint every artifact-metrics write passes through, so it is what writes the
			// metrics_audit row and pushes the carrying releases back into the recompute pool. Setting
			// the column via saveArtifact only would carry the findings but leave every release holding
			// this artifact un-enqueued, so the release would keep advertising its stale scanned state
			// until something unrelated happened to touch its row.
			// ERROR, matching the new-uuid manual seam. Both are manual user actions with nil volume,
			// and the instance this matters on retains ERROR only -- logging one half at INFO meant an
			// in-place carry could not be correlated against [METRICS-LOSS] / [METRICS-LOSS-PROVENANCE],
			// which is the entire reason the manual line is ERROR at all. The REBUILD seam is the one
			// that must stay off this channel; this is not it.
			log.error("[CARRY-FORWARD] artifact {} re-uploaded in place, {} finding(s) carried over "
					+ "pending re-scan", a.getUuid(), SharedArtifactService.countInheritedFindings(carried));
		}
		return a;
	}

	/** A BOM with an internalBom that ReARM did not generate: what the SBOM reconcile reads as inventory. */
	private static boolean isInventoryBom(ArtifactData ad) {
		return ad.getType() == ArtifactType.BOM && ad.getInternalBom() != null
				&& ad.getInternalBom().belongsTo() != ArtifactBelongsTo.SYNTHETIC;
	}

	/**
	 * Updates user-defined (removable) tags on an artifact.
	 * Non-removable (system) tags are preserved and cannot be modified.
	 * @param artifactUuid UUID of the artifact to update
	 * @param newTags list of new user-defined tags to set
	 * @param wu who updated
	 * @return updated Artifact
	 * @throws RelizaException if artifact not found or validation fails
	 */
	/**
	 * Persist an inbound import outcome onto the artifact that triggered it, so the
	 * upload UI can report matched / unmatched counts (see the
	 * {@code Artifact.importSummary} GraphQL field). Best-effort at the call
	 * site: a failure here must not fail the artifact upload -- the proposals
	 * (if any) are already committed by the REQUIRES_NEW import.
	 */
	@Transactional
	public void saveArtifactImportSummary(UUID artifactUuid, ImportSummary summary, WhoUpdated wu) throws RelizaException {
		Optional<Artifact> oa = sharedArtifactService.getArtifact(artifactUuid);
		if (oa.isEmpty()) {
			throw new RelizaException("Artifact not found: " + artifactUuid);
		}
		Artifact a = oa.get();
		ArtifactData ad = ArtifactData.dataFromRecord(a);
		ad.setVexImportSummary(summary);
		sharedArtifactService.saveArtifact(a, ad, wu);
	}

	@Transactional
	public Artifact updateArtifactTags(UUID artifactUuid, List<TagRecord> newTags, WhoUpdated wu) throws RelizaException {
		Optional<Artifact> oa = sharedArtifactService.getArtifact(artifactUuid);
		if (oa.isEmpty()) {
			throw new RelizaException("Artifact not found: " + artifactUuid);
		}
		Artifact a = oa.get();
		ArtifactData ad = ArtifactData.dataFromRecord(a);
		// The tags of an ingested artifact are part of the snapshot (TPF-195, path 8).
		if (null != upstreamSnapshotGuard) {
			upstreamSnapshotGuard.refuseIngestedArtifacts(ad.getOrg(), List.of(a.getUuid()));
		}
		
		// Preserve non-removable (system) tags and collect their keys
		List<TagRecord> preservedTags = new ArrayList<>();
		Set<String> reservedKeys = new HashSet<>();
		if (ad.getTags() != null) {
			for (TagRecord tag : ad.getTags()) {
				if (tag.removable() == Removable.NO) {
					preservedTags.add(tag);
					reservedKeys.add(tag.key());
				}
			}
		}
		
		// Add new user-defined tags with Removable.YES, rejecting keys used by system tags
		if (newTags != null) {
			for (TagRecord tag : newTags) {
				if (reservedKeys.contains(tag.key())) {
					throw new RelizaException("Tag key '" + tag.key() + "' is reserved for system use and cannot be set by users");
				}
				preservedTags.add(new TagRecord(tag.key(), tag.value(), Removable.YES));
			}
		}
		
		validateCoverageTypeTags(preservedTags);
		ad.setTags(preservedTags);
		return sharedArtifactService.saveArtifact(a, ad, wu);
	}

	/**
	 * Replaces, on the stored row, the tag of every key {@code tags} names and keeps every other stored
	 * tag, system or user (FDAW-7 3.3a): the release SBOM identity stamps TEA's identity tags on a row it
	 * reuses without an upload. Only system tags ({@code Removable.NO}) are merged here. The version is
	 * unchanged, so no {@code previousVersions} snapshot is cut; the save writes one audit row. No upload,
	 * no rebom call. Package-private: only {@code ReleaseSbomService} calls it.
	 */
	@Transactional
	Artifact mergeSystemTags(UUID artifactUuid, List<TagRecord> tags, WhoUpdated wu) throws RelizaException {
		if (null != tags) {
			for (TagRecord t : tags) {
				if (null == t || Removable.NO != t.removable()) {
					throw new IllegalArgumentException("mergeSystemTags of artifact " + artifactUuid + ": tag "
							+ (null == t ? null : t.key()) + " is Removable.YES; only system tags are merged here");
				}
			}
		}
		Optional<Artifact> oa = sharedArtifactService.getArtifact(artifactUuid);
		if (oa.isEmpty()) {
			throw new RelizaException("Artifact not found: " + artifactUuid);
		}
		Artifact a = oa.get();
		ArtifactData ad = ArtifactData.dataFromRecord(a);
		if (null == tags || tags.isEmpty()) return a;
		Set<String> keys = new HashSet<>();
		tags.forEach(t -> keys.add(t.key()));
		List<TagRecord> merged = new ArrayList<>();
		if (null != ad.getTags()) {
			for (TagRecord t : ad.getTags()) {
				if (null != t && !keys.contains(t.key())) merged.add(t);
			}
		}
		merged.addAll(tags);
		ad.setTags(merged);
		return sharedArtifactService.saveArtifact(a, ad, wu);
	}

	/**
	 * Validates that any tags with key COVERAGE_TYPE have valid ArtifactCoverageType values.
	 * @param tags list of tags to validate
	 * @throws RelizaException if any COVERAGE_TYPE tag has an invalid value
	 */
	public void validateCoverageTypeTags(List<TagRecord> tags) throws RelizaException {
		if (tags == null) return;
		for (TagRecord tag : tags) {
			if (CommonVariables.ARTIFACT_COVERAGE_TYPE_TAG_KEY.equals(tag.key())) {
				if (CommonVariables.ArtifactCoverageType.get(tag.value()) == null) {
					throw new RelizaException("Invalid artifact coverage type: " + tag.value() 
						+ ". Valid values are: DEV, TEST, BUILD_TIME");
				}
			}
		}
	}

	/**
	 * This method checks if a new set of artifacts have added on complete tag
	 * @param currentArtifacts
	 * @param newArtifacts
	 * @return If a single artifact is not valid return false
	 */
	public Boolean checkArtifactsToUpdate(List<UUID> currentArtUuids, List<UUID> newArtUuids) {
		Boolean isValid = true;
		Set<UUID> currentArtSet = new HashSet<>(currentArtUuids);
		List<ArtifactData> artifacts = newArtUuids.stream()
													.filter(artUuid -> !currentArtSet.contains(artUuid))
													.map(artUuid -> getArtifactData(artUuid).get())
													.collect(Collectors.toList());
		
		Iterator<ArtifactData> artifactIter = artifacts.iterator();
		while (isValid && artifactIter.hasNext()) {
			ArtifactData artifact = artifactIter.next();
			isValid = artifact.getTags().stream().anyMatch(tr -> tr.key().equals(CommonVariables.ADDED_ON_COMPLETE) && tr.value().equalsIgnoreCase("true"));
		}
		return isValid;
	}

	@Transactional
	public Boolean archiveArtifact(UUID artifactId, WhoUpdated wu) {
		Boolean archived = false;
		Optional<Artifact> artifact = sharedArtifactService.getArtifact(artifactId);
		if (artifact.isPresent()) {
			ArtifactData artifactData = ArtifactData.dataFromRecord(artifact.get());
			// FDAW-5: the floor of the retention lock; a file any package version pins is never archived.
			artifactRetentionLock.assertNotArchivable(artifactData.getOrg(), artifactId);
			// An ingested artifact is never archived, whoever asks (TPF-195, path 9).
			if (null != upstreamSnapshotGuard) {
				upstreamSnapshotGuard.refuseIngestedArtifacts(artifactData.getOrg(), List.of(artifactId));
			}
			artifactData.setStatus(StatusEnum.ARCHIVED);
			sharedArtifactService.saveArtifact(artifact.get(), artifactData, wu);
			archived = true;
		}
		return archived;
	}

	public void saveAll(List<Artifact> artifacts){
		repository.saveAll(artifacts);
	}

	/**
	 * Whether an artifact of this type and BOM format is sent to rebom (SAFE-36 REQ-3602): a BOM with a format. The
	 * one definition behind the upload's route ({@link #uploadArtifact}) and the SBOM reconcile's reading of a BOM
	 * without {@code internalBom} ({@code SbomComponentService.reconcileRole}): a format-less BOM is never sent to
	 * rebom, so its missing {@code internalBom} is final.
	 */
	public static boolean rebomStoreable (ArtifactType type, BomFormat bomFormat) {
		return ArtifactType.BOM == type && null != bomFormat;
	}

	private boolean isRebomStoreable (ArtifactDto artifactDto) {
		return rebomStoreable(artifactDto.getType(), artifactDto.getBomFormat());
	}
	
	public boolean isRebomStoreable (ArtifactData artifactData) {
		return rebomStoreable(artifactData.getType(), artifactData.getBomFormat());
	}
	
	// TODO try to enforce strict type here
	// TODO double check how we set and meaning of hash in rebom options
	@Transactional
	public List<UUID> uploadListOfArtifacts(OrganizationData od, List<Map<String, Object>> arts, RebomOptions rebomOptions,
			SbomWriteAuthority authority, WhoUpdated wu) throws RelizaException {
		List<UUID> artIds = new LinkedList<>();
		if (null != arts && !arts.isEmpty()) {
			for (Map<String, Object> artMap : arts) {
				var artId = uploadSingleArtifactWithFileFromList(artMap, od, rebomOptions, authority, wu);
				artIds.add(artId);
			}
		}
		return artIds;
	}

	// TODO try to enforce strict type here
	private UUID uploadSingleArtifactWithFileFromList(Map<String, Object> artMap, OrganizationData od, RebomOptions rebomOptions,
			SbomWriteAuthority authority, WhoUpdated wu) throws RelizaException {
		List<UUID> artifactsOfThisArtifact = new LinkedList<>();
		if (artMap.containsKey("artifacts")) {
			artifactsOfThisArtifact = uploadListOfArtifacts(od, (List<Map<String, Object>>) artMap.get("artifacts"), rebomOptions,
					authority, wu);
		}
		artMap.remove("artifacts");
		MultipartFile file = UnpackedUpload.fileOf(artMap);
		artMap.remove(CommonVariables.ARTIFACT_FILE_FIELD);
		ArtifactDto artDto = uploadDtoOf(artMap);
		artDto.setArtifacts(artifactsOfThisArtifact);
		artDto.setOrg(od.getOrg());
		RebomOptions updRebomOptions = new RebomOptions(rebomOptions.name(), rebomOptions.group(), rebomOptions.version(), rebomOptions.belongsTo(),
				rebomOptions.hash(), artDto.getStripBom(), rebomOptions.purl()).withSupplierName(rebomOptions.supplierName());
		return uploadArtifact(artDto, file.getResource(), updRebomOptions, authority, wu);
	}

	/** The field rules every stored artifact meets: a known type, known coverage tags, a link when stored externally. */
	private void validateArtifactFields(ArtifactDto artifactDto) throws RelizaException {
		if(null == artifactDto.getType())
			throw new RelizaException("Artifact must have type!");
		if (ArtifactType.UNKNOWN == artifactDto.getType())
			throw new RelizaException("Artifact type UNKNOWN cannot be set: it marks a stored type this server version does not know");
		validateCoverageTypeTags(artifactDto.getTags());
		// EXTERNALLY-stored artifacts must carry at least one
		// downloadLink -- without bytes in our blob store AND no link to
		// jump to, the row is unreachable end-to-end. Catch the bad
		// state at write time so the UI never has to render an
		// "external (no link)" placeholder.
		if (artifactDto.getStoredIn() == ArtifactData.StoredIn.EXTERNALLY
				&& (artifactDto.getDownloadLinks() == null || artifactDto.getDownloadLinks().isEmpty())) {
			throw new RelizaException(
					"Artifact with storedIn=EXTERNALLY must carry at least one downloadLink");
		}
	}

	/**
	 * Refuses a new version or an in-place re-upload of an artifact whose stored type this build does
	 * not know (SAFE-11): the write rebuilds the whole record from the caller's dto, which would replace
	 * a type a newer build stored with one the caller picked. Whatever type the dto carries.
	 */
	private void refuseUnknownStoredType(ArtifactData existing) throws RelizaException {
		if (ArtifactType.UNKNOWN == existing.getType()) {
			throw new RelizaException("Artifact " + existing.getUuid() + " has type " + existing.getStoredTypeName()
					+ ", which this server version does not know; upgrade ReARM to add a version of it");
		}
	}

	/** FDAW-241: an upload that names no storage is stored in ReARM (absent, null or empty storedIn). */
	public static void defaultUploadStorage(Map<String, Object> artMap) {
		Object storedIn = artMap.get("storedIn");
		if (null == storedIn || (storedIn instanceof String s && StringUtils.isEmpty(s))) {
			artMap.put("storedIn", StoredIn.REARM.name());
		}
	}

	/**
	 * The DTO an upload-list entry becomes: file, its transfer marker and nested artifacts aside, stored in ReARM unless
	 * it says otherwise, deprecated import aliases resolved into the generic import fields.
	 */
	static ArtifactDto uploadDtoOf(Map<String, Object> artMap) {
		Map<String, Object> dtoMap = new HashMap<>(artMap);
		dtoMap.remove("artifacts");
		dtoMap.remove(CommonVariables.ARTIFACT_FILE_FIELD);
		dtoMap.remove(CommonVariables.FILE_COMPRESSION_FIELD);
		defaultUploadStorage(dtoMap);
		ArtifactDto dto = Utils.OM.convertValue(dtoMap, ArtifactDto.class);
		dto.resolveImportAliases();
		return dto;
	}

	/**
	 * The cheap refusals {@link #uploadListOfArtifacts} would raise for this entry (and its nested
	 * artifacts), checked without uploading, writing or reading the file, so a caller writing
	 * several parts can refuse a bad input before its first part is stored: a file present, the
	 * digest scopes a caller may declare, and the stored-artifact field rules. Checks that need the
	 * file content (format resolution, BOM spec version) stay in {@link #uploadArtifact}. Throws
	 * what the upload would.
	 */
	@SuppressWarnings("unchecked")
	public void validateUploadInput(Map<String, Object> artMap) throws RelizaException {
		if (artMap.get("artifacts") instanceof List<?> nested) {
			for (Object n : nested) validateUploadInput((Map<String, Object>) n);
		}
		if (null == UnpackedUpload.fileOf(artMap)) {
			throw new RelizaException("Every artifact in this upload needs a file: " + artMap.get("displayIdentifier"));
		}
		ArtifactDto artDto = uploadDtoOf(artMap);
		Utils.rejectServerDerivedDigestScopes(artDto.getDigestRecords());
		Utils.rejectDeclaredStorageDigestScope(artDto.getDigestRecords());
		validateArtifactFields(artDto);
	}

	/**
	 * Stores an uploaded artifact. {@code authority} is the uploading principal's rights, which rule B
	 * reads for a BOM ({@link SbomUpdateGuard#refuseUnauthorizedUpdate}); there is no overload
	 * without it.
	 */
	@Transactional
	public UUID uploadArtifact(ArtifactDto artifactDto, Resource file, RebomOptions rebomOptions,
			SbomWriteAuthority authority, WhoUpdated wu) throws RelizaException {
		return uploadArtifact(artifactDto, file, rebomOptions, authority, wu, null);
	}

	/**
	 * {@link #uploadArtifact(ArtifactDto, Resource, RebomOptions, SbomWriteAuthority, WhoUpdated)} with
	 * {@code replacingOn}, the release whose inventory row {@code artifactDto.getUuid()} names when the
	 * upload is a new version of it (FDAW-5, C4a): an upload that replaces the row's lineage is refused
	 * before anything is retained when a package version of that release pins the row. Null everywhere
	 * else.
	 */
	@Transactional
	public UUID uploadArtifact(ArtifactDto artifactDto, Resource file, RebomOptions rebomOptions,
			SbomWriteAuthority authority, WhoUpdated wu, UUID replacingOn) throws RelizaException {
		UUID orgUuid = artifactDto.getOrg();
		if (null == orgUuid) throw new RelizaException("Missing artifact org.");
		// The caller's records are checked here and only here on this path: before the upload
		// reaches the registry, and before retainRawUpload adds the server-derived records that
		// the check exists to refuse from a caller. The write at the end goes through
		// persistArtifact, not createArtifact, for exactly that reason.
		Utils.rejectServerDerivedDigestScopes(artifactDto.getDigestRecords());
		Utils.rejectDeclaredStorageDigestScope(artifactDto.getDigestRecords());
		OASResponseDto artifactUploadResponse = null;
		ArtifactData existingAd = null;
		if(null != artifactDto.getUuid()){
			existingAd = getArtifactData(artifactDto.getUuid()).get();
			// A new version of an ingested artifact is refused before anything is stored (TPF-195, path 7), decided on
			// the organization of the stored row, not the dto's.
			if (null != upstreamSnapshotGuard) {
				upstreamSnapshotGuard.refuseIngestedArtifacts(existingAd.getOrg(), List.of(existingAd.getUuid()));
			}
			refuseUnknownStoredType(existingAd);
		}
		rejectStorageChangeOfStoredBytes(artifactDto, existingAd);
		// FDAW-241: after the FDAW-97 refusal on purpose, so a dto with no storage over stored bytes keeps that answer.
		if (null == artifactDto.getStoredIn()) throw new RelizaException(UPLOAD_WITHOUT_STORAGE_REFUSAL);
		if (null == artifactDto.getUuid()) artifactDto.setUuid(UUID.randomUUID());

		ArtifactFormatResolution formatResolution = resolveArtifactFormat(file, artifactDto.getType());
		if (formatResolution != null) {
			artifactDto.setSerializationFormat(formatResolution.serializationFormat());
			artifactDto.setSpecVersion(formatResolution.specVersion());
			if (artifactDto.getBomFormat() == null && formatResolution.bomFormat() != null) {
				artifactDto.setBomFormat(formatResolution.bomFormat());
				log.info("Auto-detected bomFormat={} from specVersion={}", formatResolution.bomFormat(), formatResolution.specVersion());
			} else if (artifactDto.getBomFormat() != null) {
				log.info("bomFormat parameter is deprecated and will be removed in a future version - format is now auto-detected from file content");
			}
		}
		
		validateBomSpecVersion(artifactDto);

		if (StoredIn.REARM == artifactDto.getStoredIn()) {
			if(isRebomStoreable(artifactDto)){
				artifactUploadResponse = storeArtifactOnRebom(artifactDto, file, existingAd, rebomOptions, authority,
						replacingOn);
			} else {
				artifactUploadResponse = storeArtifactOnRearmDirect(artifactDto, file, existingAd);
			}
		}
		
		if(null!=artifactUploadResponse){
			Set<DigestRecord> digestRecords = null != artifactDto.getDigestRecords() ? artifactDto.getDigestRecords() : new HashSet<>();
			String ociDigest = artifactUploadResponse.getOciResponse().getDigest();
			if(StringUtils.isNotEmpty(ociDigest)){
				var dr = Utils.convertDigestStringToRecord(ociDigest, DigestScope.OCI_STORAGE);
				digestRecords.add(dr.get());
			}
			if(StringUtils.isNotEmpty(artifactUploadResponse.getFileSHA256Digest())){
				digestRecords.add(new DigestRecord(DigestAlgorithm.SHA_256, artifactUploadResponse.getFileSHA256Digest(), DigestScope.ORIGINAL_FILE));
			}
			artifactDto.setDigestRecords(digestRecords);
			
			// Store OCI repository name for monthly rotation support (downloadable artifacts only)
			if(StringUtils.isNotEmpty(artifactUploadResponse.getOciRepositoryName())){
				artifactDto.setOciRepositoryName(artifactUploadResponse.getOciRepositoryName());
			}

			// Preserve existing tags and add system tags
			List<TagRecord> allTags = new ArrayList<>();
			if (artifactDto.getTags() != null) {
				allTags.addAll(artifactDto.getTags());
			}
			allTags.add(new TagRecord(CommonVariables.SIZE_FEILD, 
					artifactUploadResponse.getOriginalSize() != null 
						? artifactUploadResponse.getOriginalSize().toString() 
						: artifactUploadResponse.getOciResponse().getSize(), 
					Removable.NO));
			allTags.add(new TagRecord(CommonVariables.MEDIA_TYPE_FIELD, 
					artifactUploadResponse.getOriginalMediaType() != null 
						? artifactUploadResponse.getOriginalMediaType() 
						: artifactUploadResponse.getOciResponse().getMediaType(), 
					Removable.NO));
			allTags.add(new TagRecord(CommonVariables.DOWNLOADABLE_ARTIFACT, "true", Removable.NO));
			allTags.add(new TagRecord(CommonVariables.TAG_FIELD, artifactDto.getUuid().toString(), Removable.NO));
			allTags.add(new TagRecord(CommonVariables.FILE_NAME_FIELD, file.getFilename(), Removable.NO));
			artifactDto.setTags(allTags);
		}
		
		Artifact art = persistArtifact(artifactDto, wu);

        return art.getUuid();
    }
	
	/**
	 * Bytes of an ingested document as the artifact store holds them (ReARM Pro, TPF-182 design 3.10): their SHA-256
	 * and size, the store's digest record and the repository they went to.
	 */
	public record IngestedBytes(String sha256, long size, DigestRecord storedDigest, String repositoryName) {}

	/**
	 * An artifact row for an ingested document (ReARM Pro, TPF-182 design 3.10). {@code internalBom} is set exactly
	 * for an SBOM rebom stored; {@code mediaTypeTag} and {@code fileName} are constants and names the backend built,
	 * never a server's text; {@code rebomDigest} is the digest rebom answered for a stored SBOM, null otherwise.
	 * A row without {@code internalBom} keeps a null {@code bomFormat} and gets the store's {@code OCI_STORAGE}
	 * digest record: those two are what make the SBOM reconcile read a type BOM document as not inventory
	 * ({@code SbomComponentService.reconcileRole}, SAFE-36).
	 */
	public record IngestedArtifact(UUID org, ArtifactType type, BomFormat bomFormat, String version,
			String mediaTypeTag, String displayIdentifier, String fileName, IngestedBytes bytes,
			InternalBom internalBom, boolean bomCopy, String rebomDigest) {}

	/**
	 * The upload funnel's direct leg for an ingested document, first half (ReARM Pro, TPF-182 design 3.10): the bytes
	 * pushed to the configured artifact store, addressed by their SHA-256, so a retry reuses what an earlier attempt
	 * stored. Nothing else: no detection, no route to rebom, no interpretation, no row. Not transactional, so that the
	 * engine pushes before its commit and never inside it.
	 */
	public IngestedBytes storeIngestedBytes(Resource file, String sha256, long size) throws RelizaException {
		OASResponseDto push;
		try {
			push = uploadFileToConfiguredOci(file, "upstream-" + sha256, sha256);
		} catch (RuntimeException e) {
			log.error("The artifact store did not take an ingested file of {} bytes", size, e);
			throw new RelizaException("The artifact store did not take the file.");
		}
		if (null == push || null == push.getOciResponse() || StringUtils.isEmpty(push.getOciResponse().getDigest())) {
			throw new RelizaException("The artifact store did not return a digest for the file.");
		}
		DigestRecord stored = Utils.convertDigestStringToRecord(push.getOciResponse().getDigest(), DigestScope.OCI_STORAGE)
				.orElseThrow(() -> new RelizaException("The artifact store returned a digest that does not parse."));
		return new IngestedBytes(sha256, size, stored, push.getOciRepositoryName());
	}

	/**
	 * The upload funnel's direct leg for an ingested document, second half (ReARM Pro, TPF-182 design 3.10): the
	 * artifact row over bytes {@link #storeIngestedBytes} stored, inside the caller's transaction. A new row always
	 * (it takes no artifact uuid), stored in ReARM, with the size, media type, file name and downloadable system tags
	 * of an upload. An SBOM rebom stored has the shape of an uploaded one: its raw bytes under the digest scopes
	 * {@code AS_UPLOADED} and {@code RAW_OCI_STORAGE} and its {@code internalBom}; every other document is a stored
	 * file under {@code OCI_STORAGE} and {@code ORIGINAL_FILE}. Never calls rebom, the upload's lineage rule or a
	 * parser of SARIF or CycloneDX content: an ingested document is stored and not interpreted.
	 */
	@Transactional
	public Artifact storeIngestedArtifact(IngestedArtifact ia, WhoUpdated wu) throws RelizaException {
		if (null == ia.org() || null == ia.type() || null == ia.bytes()) {
			throw new IllegalStateException("an ingested artifact without its organization, type or bytes");
		}
		UUID uuid = UUID.randomUUID();
		IngestedBytes b = ia.bytes();
		Set<DigestRecord> digests = new HashSet<>();
		String rawRepository = null;
		String repository = null;
		if (null != ia.internalBom()) {
			digests.add(new DigestRecord(DigestAlgorithm.SHA_256, b.sha256(), DigestScope.AS_UPLOADED));
			digests.add(new DigestRecord(b.storedDigest().algo(), b.storedDigest().digest(), DigestScope.RAW_OCI_STORAGE));
			if (StringUtils.isNotEmpty(ia.rebomDigest())) {
				digests.add(new DigestRecord(DigestAlgorithm.SHA_256, ia.rebomDigest(), DigestScope.REARM));
			}
			rawRepository = StringUtils.isNotEmpty(b.repositoryName()) ? b.repositoryName() : null;
		} else {
			digests.add(b.storedDigest());
			digests.add(new DigestRecord(DigestAlgorithm.SHA_256, b.sha256(), DigestScope.ORIGINAL_FILE));
			repository = StringUtils.isNotEmpty(b.repositoryName()) ? b.repositoryName() : null;
		}
		List<TagRecord> tags = new ArrayList<>();
		tags.add(new TagRecord(CommonVariables.SIZE_FEILD, Long.toString(b.size()), Removable.NO));
		tags.add(new TagRecord(CommonVariables.MEDIA_TYPE_FIELD, ia.mediaTypeTag(), Removable.NO));
		tags.add(new TagRecord(CommonVariables.DOWNLOADABLE_ARTIFACT, "true", Removable.NO));
		tags.add(new TagRecord(CommonVariables.TAG_FIELD, uuid.toString(), Removable.NO));
		tags.add(new TagRecord(CommonVariables.FILE_NAME_FIELD, ia.fileName(), Removable.NO));
		ArtifactDto dto = ArtifactDto.builder().uuid(uuid).org(ia.org()).type(ia.type()).bomFormat(ia.bomFormat())
				.displayIdentifier(ia.displayIdentifier()).storedIn(StoredIn.REARM)
				.version(StringUtils.isNotEmpty(ia.version()) ? ia.version() : "1").internalBom(ia.internalBom())
				.digestRecords(digests).tags(tags).ociRepositoryName(repository).rawOciRepositoryName(rawRepository)
				.bomCopy(null != ia.internalBom() ? ia.bomCopy() : null).build();
		return persistArtifact(dto, wu);
	}

	@Transactional
	private OASResponseDto storeArtifactOnRearmDirect (ArtifactDto artifactDto, Resource file, ArtifactData existingAd) throws RelizaException {
		String inputVersion = artifactDto.getVersion();
		String version = StringUtils.isNotEmpty(inputVersion) ? inputVersion : "1";
		if(null != existingAd && StringUtils.isNotEmpty(existingAd.getVersion())){
			if(StringUtils.isNotEmpty(inputVersion)){
				if(Integer.valueOf(inputVersion) <= Integer.valueOf(existingAd.getVersion())){
					throw new RelizaException("Uploaded artifact should have an incremented version");
				}
			}else{
				version = String.valueOf(Integer.valueOf(existingAd.getVersion()) + 1);
			}
		}
		artifactDto.setVersion(version);
		// FDAW-79: the tag is a function of the row and of the content, computed here, so no later
		// upload (in place, racing, or failed after its push) can re-point the tag an earlier
		// version's manifest sits under; zot drops a re-pointed tag's earlier manifest from its
		// index at once. Every declared SHA-256 record, whatever its scope, must match the bytes,
		// and the computed value (never the declared one) goes to the storage service as
		// inputDigest, which checks it against the bytes it received.
		String sha256Digest = Utils.resourceToHexSha256(file);
		if (null != artifactDto.getDigestRecords()) {
			for (DigestRecord dr : artifactDto.getDigestRecords()) {
				if (null == dr) continue;
				if (null == dr.algo()) {
					throw new RelizaException("A declared digest record needs an algorithm.");
				}
				if (DigestAlgorithm.SHA_256 == dr.algo() && !sha256Digest.equalsIgnoreCase(dr.digest())) {
					throw new RelizaException("The declared SHA-256 digest does not match the uploaded file.");
				}
			}
		}
		OASResponseDto artifactUploadResponse = uploadFileToConfiguredOci(file,
				directStorageTag(artifactDto.getUuid(), sha256Digest), sha256Digest);
		if (SpecVersion.SARIF_2_1.equals(artifactDto.getSpecVersion()) || SpecVersion.SARIF_2_0.equals(artifactDto.getSpecVersion())) {
			try {
				var sarifJson = Utils.readJsonFromResource(file);
				String sarifString = Utils.OM.writeValueAsString(sarifJson);
				ReleaseMetricsDto rmd = rebomService.parseSarifOnRebom(sarifString, artifactDto);
				artifactDto.setRmd(rmd);
			} catch (Exception e) {
				log.error("Error parsing SARIF file", e);
				throw new RelizaException("Error parsing SARIF file");
			}
		} else if ((artifactDto.getType().equals(ArtifactType.VDR) || artifactDto.getType().equals(ArtifactType.BOV)) &&
			artifactDto.getBomFormat().equals(BomFormat.CYCLONEDX) && SerializationFormat.JSON.equals(artifactDto.getSerializationFormat())) {
			try {
				var vdrJson = Utils.readJsonFromResource(file);
				String vdrString = Utils.OM.writeValueAsString(vdrJson);
				ReleaseMetricsDto rmd = rebomService.parseCycloneDxContent(vdrString, artifactDto);
				artifactDto.setRmd(rmd);
			} catch (Exception e) {
				log.error("Error parsing CycloneDX VDR/BOV file", e);
				throw new RelizaException("Error parsing CycloneDX VDR/BOV file");
			}
		}
		return artifactUploadResponse;
	}
	
	/**
	 * 
	 * @param artifactDto - Mutates artifactDto
	 * @param file
	 * @param existingAd
	 * @param rebomOptions
	 * @param authority the uploading principal's rights, for rule B
	 * @return
	 * @throws RelizaException
	 */
	@Transactional
	private OASResponseDto storeArtifactOnRebom (ArtifactDto artifactDto, Resource file, ArtifactData existingAd, RebomOptions rebomOptions,
			SbomWriteAuthority authority, UUID replacingOn) throws RelizaException {
		UUID orgUuid = artifactDto.getOrg();

		// 1. Read the upload ONCE into memory, then parse from those bytes.
		// Everything downstream of this method works on a parsed tree, so these bytes are the
		// only copy of what the publisher actually built and signed. Parsing them here as well
		// removes any question of whether the multipart-backed Resource is re-readable.
		byte[] uploadedBytes;
		try {
			uploadedBytes = file.getContentAsByteArray();
		} catch (IOException e) {
			log.error("Error reading uploaded artifact bytes", e);
			throw new RelizaException("Cannot read uploaded artifact.");
		}

		// 2. Parse before retaining anything.
		// A document that will not parse is refused here, and refusing it must not have cost us
		// a permanent blob first: the tag is content-addressed, so re-uploading the SAME bytes
		// reuses one blob, but a caller who varies the bytes gets a fresh blob per attempt and
		// nothing reclaims them. Parsing first keeps the retained set a subset of what was
		// accepted as a document at all.
		JsonNode bomJson;
		try {
			bomJson = Utils.OM.readTree(uploadedBytes);
		} catch (Exception e) {
			log.error("Error reading Json", e);
			throw new RelizaException("Cannot parse artifact JSON. Make sure artifact type is set correctly.");
		}

		// 2b. Rule B before anything is retained or leaves (SCORE-52 ADR-3): a new version of an
		// existing serialNumber needs org-wide write or write on every holder. rebom no longer decides
		// who may update; this also keeps the raw blob of a refused upload out of OCI storage. The
		// answer is what the accepted upload is: an authorizing row, or a copy.
		UploadKind uploadKind = refuseUnauthorizedUpdate(artifactDto, bomJson, existingAd, authority);

		// 2c. FDAW-5 (C4a): an upload that replaces a pinned row of the release it names is refused
		// before anything is retained or sent; the in-place new version of the same lineage is not.
		if (null != replacingOn && BomFormat.CYCLONEDX == artifactDto.getBomFormat()
				&& replacesLineage(existingAd, bomJson)) {
			artifactRetentionLock.assertNotReplaceable(orgUuid, replacingOn, List.of(existingAd.getUuid()));
		}

		// 3. Retain the bytes BEFORE rebom sees them, which is the ordering that actually matters.
		// Pushing after rebom has accepted would avoid an unreferenced blob when rebom refuses
		// -- but if the push itself then fails, rebom has already kept the serial number and
		// version, and the user's retry of the SAME file comes back as a version conflict that
		// only a version bump clears. A transient registry error would become a stuck upload.
		// So: after the parse, before rebom.
		retainRawUpload(artifactDto, file, uploadedBytes);

		log.debug("Starting BOM processing for artifact {}, format: {}", 
			artifactDto.getUuid(), artifactDto.getBomFormat());

		
		// 4. Prepare for processing (format-specific validation/setup)
		UUID existingSerialNumberForSpdx = null;
		if(artifactDto.getBomFormat().equals(BomFormat.CYCLONEDX)){
			validateCycloneDxUpdate(artifactDto, bomJson, existingAd);
			// Extract lifecycle phases from CycloneDX metadata and add as document-declared tags
			List<TagRecord> lifecycleTags = extractCycloneDxLifecycles(bomJson);
			if (!lifecycleTags.isEmpty()) {
				List<TagRecord> existingTags = artifactDto.getTags() != null ? new ArrayList<>(artifactDto.getTags()) : new ArrayList<>();
				existingTags.addAll(lifecycleTags);
				artifactDto.setTags(existingTags);
				log.info("Extracted {} lifecycle phase(s) from CycloneDX metadata for artifact {}", 
					lifecycleTags.size(), artifactDto.getUuid());
			}
		} else if(artifactDto.getBomFormat().equals(BomFormat.SPDX)){
			existingSerialNumberForSpdx = prepareSpdxUpdate(existingAd);
		}

		// 5. Process BOM through lifecycle service
		BomLifecycleService.BomLifecycleResult lifecycleResult;
		try {
			lifecycleResult = bomLifecycleService.processBomArtifact(
				bomJson,
				rebomOptions,
				artifactDto.getBomFormat(),
				orgUuid,
				artifactDto.getUuid(),
				existingAd,
				existingSerialNumberForSpdx
			);
		} catch (Exception e) {
			log.warn("BOM lifecycle processing failed for artifact {}: {}", 
				artifactDto.getUuid(), e.getMessage());
			// Unwrap RuntimeException to get the actual cause message (e.g. from rebom GraphQL errors)
			Throwable cause = e;
			while (cause.getCause() != null && cause.getCause() != cause) {
				cause = cause.getCause();
			}
			throw new RelizaException("BOM processing failed: " + cause.getMessage());
		}
		
		RebomResponse rebomResponse = lifecycleResult.rebomResponse();
		
		// 6. Apply response to artifact (format-specific)
		OASResponseDto response;
		if(artifactDto.getBomFormat().equals(BomFormat.CYCLONEDX)){
			applyCycloneDxResponse(artifactDto, rebomResponse, lifecycleResult, rebomOptions);
			response = rebomResponse.bom();
			if (response == null) {
				// Same guard the SPDX branch already carries. Without it a null here surfaces as
				// an NPE further down instead of naming the rebom storage failure it is.
				log.error("rebomResponse.bom() is null for CycloneDX artifact UUID: {}", artifactDto.getUuid());
				throw new RelizaException("BOM processing failed: rebom response missing OCI storage information. " +
					"This may indicate a rebom-backend storage error.");
			}
		} else if(artifactDto.getBomFormat().equals(BomFormat.SPDX)){
			response = applySpdxResponse(artifactDto, rebomResponse, lifecycleResult, rebomOptions);
			if (null == existingSerialNumberForSpdx) {
				// An SPDX first upload has its serialNumber only now: rebom answers an existing row for a
				// namespace and content it already stores, so it may be a copy (SCORE-52 ADR-3).
				uploadKind = sbomUpdateGuard.classifySpdxFirstUpload(orgUuid, artifactDto.getInternalBom().id(),
						artifactDto.getUuid(), authority);
			}
		} else {
			throw new RelizaException("Unsupported BOM format: " + artifactDto.getBomFormat());
		}
		
		// The user-visible size describes the file the user sent, not rebom's copy of it. This
		// is the one pre-existing value this change corrects rather than leaves alone: it has no
		// reader in the backend, so the whole of its blast radius is a number in the UI that has
		// been reporting the processed copy (1446 for a 1043-byte upload).
		response.setOriginalSize((long) uploadedBytes.length);
		// Unconditionally, so that whatever a dto carried is overwritten, and an authorized new
		// version of a copy row clears its mark.
		artifactDto.setBomCopy(UploadKind.COPY == uploadKind);

		log.debug("BOM processing complete for artifact {}, internalBomId: {}",
			artifactDto.getUuid(), artifactDto.getInternalBom().id());

		return response;
	}

	/**
	 * Pushes the uploaded bytes to rearm-core's own OCI storage and points the artifact at them.
	 *
	 * Content-addressed by the file's own sha256, so re-uploading an identical file reuses the
	 * same tag instead of accumulating copies -- which is what makes it safe to push before the
	 * document has been parsed or accepted (see the call site for why that ordering is the
	 * right way round).
	 *
	 * ADDITIVE on the digest records. ORIGINAL_FILE, OCI_STORAGE and REARM keep their current
	 * values, sources and meanings, so nothing that reads them today shifts under it and no
	 * existing artifact needs migrating. What is new is AS_UPLOADED, the one digest in this
	 * system taken over the bytes the publisher actually sent, present only where that is true
	 * -- so its presence is what tells a reader the checksum can be trusted.
	 *
	 * <p>Because the blob is content-addressed and the repository is per-month rather than
	 * per-org, two organizations uploading a byte-identical file share one blob. That is the
	 * point -- it bounds what a retry or a duplicate upload costs -- but it means any future
	 * deletion or reclamation path must be reference-aware: a blob may only go when NO artifact
	 * version in ANY organization still carries its content address. Nothing deletes OCI blobs
	 * today, so the invariant is free to state and expensive to discover later.
	 */
	private void retainRawUpload(ArtifactDto artifactDto, Resource file, byte[] uploadedBytes)
			throws RelizaException {
		String rawSha256 = Utils.bytesToHexSha256(uploadedBytes);
		Resource rawResource = new NamedByteArrayResource(uploadedBytes, file.getFilename());
		OASResponseDto rawPush;
		try {
			rawPush = uploadFileToConfiguredOci(rawResource, "raw-" + rawSha256, rawSha256);
		} catch (Exception e) {
			// The BOM is already in rebom at this point, so there is no silent degradation on
			// offer: either the bytes are stored and the artifact can honour the checksum it is
			// about to advertise, or the upload fails with a reason the caller can act on.
			log.error("Failed to store raw upload for artifact {}", artifactDto.getUuid(), e);
			throw new RelizaException("Could not store the uploaded artifact bytes: " + e.getMessage());
		}
		if (null == rawPush.getOciResponse() || StringUtils.isEmpty(rawPush.getOciResponse().getDigest())) {
			throw new RelizaException("Artifact storage did not return a digest for the uploaded bytes.");
		}

		Set<DigestRecord> digestRecords = null != artifactDto.getDigestRecords()
			? artifactDto.getDigestRecords() : new HashSet<>();
		// The digest of the bytes as sent. Separate from ORIGINAL_FILE rather than replacing it:
		// ORIGINAL_FILE means "someone told us this digest" -- a user declaration, or for a
		// rebom-stored BOM a value derived from rebom's own copy -- and that meaning, right or
		// wrong, is what every existing row and reader already assumes.
		digestRecords.add(new DigestRecord(DigestAlgorithm.SHA_256, rawSha256, DigestScope.AS_UPLOADED));
		// Loudly, not ifPresent: without the pointer the download cannot find these bytes and
		// would fall back to rebom's re-serialization, which is what AS_UPLOADED promises it is
		// not. Better to refuse the upload than to record a promise we cannot keep.
		digestRecords.add(Utils.convertDigestStringToRecord(rawPush.getOciResponse().getDigest(),
				DigestScope.RAW_OCI_STORAGE)
			.orElseThrow(() -> new RelizaException("Unparseable digest for stored artifact bytes: "
				+ rawPush.getOciResponse().getDigest())));
		artifactDto.setDigestRecords(digestRecords);
		// Matches the sibling pointer at the caller: an empty value is left null so the
		// download falls back to the base repository rather than looking in "".
		if (StringUtils.isNotEmpty(rawPush.getOciRepositoryName())) {
			artifactDto.setRawOciRepositoryName(rawPush.getOciRepositoryName());
		}

		log.info("Retained {} raw bytes for artifact {} in {} under sha256 {}",
			uploadedBytes.length, artifactDto.getUuid(), rawPush.getOciRepositoryName(), rawSha256);
	}

	/**
	 * A ByteArrayResource that keeps a filename. Multipart encoding needs one, and
	 * ByteArrayResource reports null.
	 */
	private static class NamedByteArrayResource extends ByteArrayResource {
		private final String filename;
		NamedByteArrayResource(byte[] bytes, String filename) {
			super(bytes);
			this.filename = filename;
		}
		@Override
		public String getFilename() {
			return filename;
		}
	}

	/**
	 * Validates CycloneDX BOM update logic:
	 * - Extracts version from BOM
	 * - Checks if update vs new artifact (by serialNumber)
	 * - Validates version progression
	 * - Updates artifact UUID if different serialNumber
	 */
	private void validateCycloneDxUpdate(
		ArtifactDto artifactDto, 
		JsonNode bomJson, 
		ArtifactData existingAd
	) throws RelizaException {
		String newbomVerString = bomJson.get("version").asText();
		Integer newBomVersion = Integer.valueOf(newbomVerString);
		artifactDto.setVersion(newbomVerString);
		
		// An existing artifact with no internalBom has no BOM lineage to continue: treat the upload
		// as its first BOM, as prepareSpdxUpdate already does. Such rows exist because a no-file
		// "new version" used to wipe internalBom (see rejectReArmStorageWithoutFile), and uploading
		// a file onto one is how it gets repaired.
		if(null != existingAd && null != existingAd.getInternalBom()){
			Integer oldBomVersion = Integer.valueOf(
				getArtifactBomLatestVersion(existingAd.getInternalBom().id(), existingAd.getOrg())
			);
			if(!replacesLineage(existingAd, bomJson)){
				if(newBomVersion <= oldBomVersion)
					throw new RelizaException("Uploaded bom should have an incremented version");
			} else {
				artifactDto.setUuid(UUID.randomUUID());
			}
		}
	}

	/**
	 * Whether a CycloneDX upload onto {@code existingAd} starts a new lineage, and so a new row: the
	 * row has an internalBom and the document's serialNumber differs from it. The one rule
	 * {@link #validateCycloneDxUpdate} and the retention check before the upload (FDAW-5, C4a) both read.
	 */
	static boolean replacesLineage(ArtifactData existingAd, JsonNode bomJson) {
		if (null == existingAd || null == existingAd.getInternalBom()) return false;
		String oldBomSerial = existingAd.getInternalBom().id().toString();
		String newBomSerial = bomJson.get("serialNumber").textValue();
		if (newBomSerial.startsWith("urn")) {
			newBomSerial = newBomSerial.replace("urn:uuid:", "");
		}
		return !oldBomSerial.equals(newBomSerial);
	}

	/**
	 * Rule B for this upload (SCORE-52 ADR-3), with the uploading principal's rights: a CycloneDX
	 * document whose serialNumber is a uuid, at its document version; an SPDX upload replacing an
	 * artifact with an internalBom.id, always an update (rebom assigns the next version). Any other
	 * upload is an {@code AUTHOR} here: a CycloneDX document without a uuid serialNumber is
	 * validated and keyed by rebom, and an SPDX first upload is classified after rebom answers.
	 */
	private UploadKind refuseUnauthorizedUpdate(ArtifactDto artifactDto, JsonNode bomJson, ArtifactData existingAd,
			SbomWriteAuthority authority) throws RelizaException {
		UUID org = artifactDto.getOrg();
		if (null == org) {
			return UploadKind.AUTHOR;
		}
		if (BomFormat.CYCLONEDX == artifactDto.getBomFormat()) {
			JsonNode serialNode = bomJson.get("serialNumber");
			String serialAsSent = null == serialNode || serialNode.isNull() ? null : serialNode.asText();
			Optional<UUID> serial = SbomUpdateGuard.canonicalSerialNumber(serialAsSent);
			if (serial.isPresent()) {
				return sbomUpdateGuard.refuseUnauthorizedUpdate(org, serial.get(), SbomUpdateGuard.trimAsRebom(serialAsSent),
						cycloneDxVersion(bomJson), authority, serialAsSent);
			}
		} else if (BomFormat.SPDX == artifactDto.getBomFormat() && null != existingAd
				&& null != existingAd.getInternalBom() && null != existingAd.getInternalBom().id()) {
			UUID serial = existingAd.getInternalBom().id();
			return sbomUpdateGuard.refuseUnauthorizedUpdate(org, serial, serial.toString(), Integer.MAX_VALUE, authority,
					serial.toString());
		}
		return UploadKind.AUTHOR;
	}

	/**
	 * The CycloneDX document version as rule B compares it: 1 when absent (the specification's
	 * default), and {@link Integer#MAX_VALUE} (an update) when present but not an int. Fail-closed on
	 * purpose: rebom reads a version with JavaScript's parseInt, which takes "2.0" as 2 and
	 * "2147483648" as itself, so reading such a value low here would let rule B pass as a re-upload a
	 * version rebom then stores as new.
	 */
	static int cycloneDxVersion(JsonNode bomJson) {
		JsonNode version = bomJson.get("version");
		if (null == version || version.isNull()) {
			return 1;
		}
		try {
			return Integer.parseInt(version.asText().trim());
		} catch (NumberFormatException e) {
			return Integer.MAX_VALUE;
		}
	}

	/**
	 * Prepares SPDX BOM for processing:
	 * - Detects if update (existingAd present)
	 * - Returns existingSerialNumber for continuity
	 * 
	 * Note: Unlike CycloneDX, SPDX versioning is managed by rebom-backend.
	 * We just pass existingSerialNumber to maintain artifact continuity.
	 */
	private UUID prepareSpdxUpdate(ArtifactData existingAd) {
		if(null != existingAd && null != existingAd.getInternalBom()){
			return existingAd.getInternalBom().id();
		}
		return null;
	}

	/**
	 * Extracts internalBomId from rebom response serialNumber: "urn:uuid:" followed by a canonical
	 * uuid, or the canonical uuid alone, and nothing else (SCORE-47 T-4,
	 * {@link SbomUpdateGuard#lineageOfRebomSerialNumber}).
	 */
	static UUID extractInternalBomId(RebomResponse rebomResponse) throws RelizaException {
		String bomSerialNumber = null == rebomResponse.meta() ? null : rebomResponse.meta().serialNumber();
		return SbomUpdateGuard.lineageOfRebomSerialNumber(bomSerialNumber)
				.orElseThrow(() -> new RelizaException("Error parsing BOM serialNumber: " + bomSerialNumber));
	}

	/**
	 * Extracts lifecycle phases from CycloneDX metadata.lifecycles.
	 * Supports both standard phases (phase field) and custom phases (name field).
	 * Returns a list of TagRecords with LIFECYCLE_DECLARED key and Removable.NO.
	 * @param bomJson the parsed CycloneDX BOM JSON
	 * @return list of lifecycle declared tags (may be empty)
	 */
	private List<TagRecord> extractCycloneDxLifecycles(JsonNode bomJson) {
		List<TagRecord> lifecycleTags = new ArrayList<>();
		JsonNode metadata = bomJson.get("metadata");
		if (metadata == null) return lifecycleTags;
		JsonNode lifecycles = metadata.get("lifecycles");
		if (lifecycles == null || !lifecycles.isArray()) return lifecycleTags;
		for (JsonNode lc : lifecycles) {
			String phase = null;
			if (lc.has("phase") && !lc.get("phase").isNull()) {
				phase = lc.get("phase").asText();
			} else if (lc.has("name") && !lc.get("name").isNull()) {
				phase = lc.get("name").asText();
			}
			if (StringUtils.isNotEmpty(phase)) {
				lifecycleTags.add(new TagRecord(
					CommonVariables.ARTIFACT_LIFECYCLE_DECLARED_TAG_KEY, phase, Removable.NO));
			}
		}
		return lifecycleTags;
	}

	/**
	 * Applies CycloneDX-specific data from rebom response to artifact:
	 * - Extracts bomDigest (REARM scope)
	 * - Sets internalBom
	 * - Handles DTrack result
	 */
	private void applyCycloneDxResponse(
		ArtifactDto artifactDto,
		RebomResponse rebomResponse,
		BomLifecycleService.BomLifecycleResult lifecycleResult,
		RebomOptions rebomOptions
	) throws RelizaException {
		// Extract digests
		Set<DigestRecord> digestRecords = artifactDto.getDigestRecords() != null 
			? artifactDto.getDigestRecords() 
			: new HashSet<>();
		
		if(StringUtils.isNotEmpty(rebomResponse.meta().bomDigest())){
			digestRecords.add(new DigestRecord(
				DigestAlgorithm.SHA_256, 
				rebomResponse.meta().bomDigest(), 
				DigestScope.REARM
			));
		}
		
		artifactDto.setDigestRecords(digestRecords);
		
		// Set internalBom
		UUID internalBomId = extractInternalBomId(rebomResponse);
		artifactDto.setInternalBom(new InternalBom(internalBomId, rebomOptions.belongsTo()));
		
		// Ensure UUID is set
		if(null == artifactDto.getUuid()){
			artifactDto.setUuid(UUID.randomUUID());
		}
		
		// Note: DTrack integration is now handled asynchronously via the scheduler
	}

	/**
	 * Applies SPDX-specific data from rebom response to artifact:
	 * - Extracts rebom-managed version
	 * - Extracts originalFileDigest (hash of original SPDX file)
	 * - Extracts original file metadata (size, mediaType)
	 * - Sets internalBom
	 * - Handles DTrack result
	 * - Updates OASResponse with original file info
	 */
	private OASResponseDto applySpdxResponse(
		ArtifactDto artifactDto,
		RebomResponse rebomResponse,
		BomLifecycleService.BomLifecycleResult lifecycleResult,
		RebomOptions rebomOptions
	) throws RelizaException {
		// Extract version (rebom-managed)
		if(rebomResponse.meta().bomVersion() != null){
			artifactDto.setVersion(rebomResponse.meta().bomVersion());
		}
		
		// Extract digests
		Set<DigestRecord> digestRecords = artifactDto.getDigestRecords() != null 
			? artifactDto.getDigestRecords() 
			: new HashSet<>();
		
		if(StringUtils.isNotEmpty(rebomResponse.meta().bomDigest())){
			digestRecords.add(new DigestRecord(
				DigestAlgorithm.SHA_256, 
				rebomResponse.meta().bomDigest(), 
				DigestScope.REARM
			));
		}
		
		// For SPDX, originalFileDigest is hash of original SPDX file (not converted CycloneDX)
		if (StringUtils.isNotEmpty(rebomResponse.meta().originalFileDigest())) {
			digestRecords.add(new DigestRecord(
				DigestAlgorithm.SHA_256, 
				rebomResponse.meta().originalFileDigest(), 
				DigestScope.ORIGINAL_FILE
			));
		}
		
		artifactDto.setDigestRecords(digestRecords);
		
		// Set internalBom
		UUID internalBomId = extractInternalBomId(rebomResponse);
		artifactDto.setInternalBom(new InternalBom(internalBomId, rebomOptions.belongsTo()));
		
		// Ensure UUID is set
		if(null == artifactDto.getUuid()){
			artifactDto.setUuid(UUID.randomUUID());
		}
		
		// For SPDX artifacts, we want to display original SPDX file metadata to users,
		// not the converted CycloneDX metadata. The OCI response contains info about
		// the converted BOM, but we override it with original file info for user display.
		// This matches CycloneDX behavior where we show raw BOM metadata, not augmented.
		OASResponseDto response = rebomResponse.bom();
		if (response == null) {
			log.error("rebomResponse.bom() is null for SPDX artifact UUID: {}", artifactDto.getUuid());
			throw new RelizaException("BOM processing failed: rebom response missing OCI storage information. " +
				"This may indicate a rebom-backend storage error.");
		}
		
		// Override OCI response with original SPDX file metadata for user-facing display
		// (The converted CycloneDX is stored internally, but users should see their original file info)
		if (rebomResponse.meta().originalFileSize() != null) {
			response.setOriginalSize(rebomResponse.meta().originalFileSize());
		}
		if (StringUtils.isNotEmpty(rebomResponse.meta().originalMediaType())) {
			response.setOriginalMediaType(rebomResponse.meta().originalMediaType());
		}
		if (StringUtils.isNotEmpty(rebomResponse.meta().originalFileDigest())) {
			response.setFileSHA256Digest(rebomResponse.meta().originalFileDigest());
		}
		
		return response;
	}

	/**
	 * The registry tag of a document stored directly in ReARM (FDAW-79): {@code <artifact uuid>-<sha256>},
	 * which {@link #uploadFileToConfiguredOci} prefixes with {@code rearm-} (107 characters, inside
	 * the 128 of an OCI tag). Only the same bytes on the same row reach it.
	 */
	static String directStorageTag(UUID artifact, String sha256) {
		return artifact.toString() + "-" + sha256;
	}

	// Package-private rather than private so tests can stub the OCI push and exercise the
	// callers' digest handling without a registry.
	OASResponseDto uploadFileToConfiguredOci(Resource file, String tag, String sha256Digest){
		MultiValueMap<String, Object> formData = new LinkedMultiValueMap<>();
		if(!tag.startsWith("rearm")){
			tag = "rearm-" + tag;
		}
		
		// Generate monthly repository name for storage rotation
		String monthlyRepoName = getMonthlyRepositoryName();
		
        formData.add("repo", monthlyRepoName);
        formData.add("file", file);
        formData.add("tag", tag);
		
		if(StringUtils.isNotEmpty(sha256Digest))
    		formData.add("inputDigest", sha256Digest);

		Mono<OASResponseDto> resp = this.webClient.post().uri("/push")
		.contentType(MediaType.MULTIPART_FORM_DATA)
		.body(BodyInserters.fromMultipartData(formData))
		.exchangeToMono(response -> {
			if (response.statusCode().equals(HttpStatus.OK)) {
				return response.bodyToMono(OASResponseDto.class);
			} else {
				return response.createError();
			}
		});
		OASResponseDto artifactUploadResponse = resp.block();
		
		// Store just the repository name (without namespace) for downloadable artifact storage
		// Extract repository name from full path (e.g., "reliza/downloadable-artifacts-2026-03" -> "downloadable-artifacts-2026-03")
		// Since getMonthlyRepositoryName() always returns "namespace/repo-name" format, extract after first slash
		String repoNameOnly = monthlyRepoName.contains("/") 
			? monthlyRepoName.substring(monthlyRepoName.indexOf('/') + 1) 
			: monthlyRepoName;
		artifactUploadResponse.setOciRepositoryName(repoNameOnly);
		
		return artifactUploadResponse;
	}
	
	/**
	 * The artifact's TEA id, minted on the first call and returned unchanged after that (task
	 * TEA-5): the first TEA publication that names the row mints it. Under the TEA id mint lock,
	 * because two releases publishing the same ride-along row at once must not mint two ids; the
	 * row is refreshed after the lock so the check reads what the lock holder committed. The mint
	 * is one conditional single-key statement (round 4, decision 24): it bumps neither
	 * {@code revision} (the {@code @Version}) nor {@code version} (the TEA revision), writes no
	 * audit row, and the funnels of {@code SharedArtifactService} carry the stored id forward.
	 */
	@Transactional
	public UUID ensureTeaUuid(UUID artifactUuid, WhoUpdated wu) throws RelizaException {
		repository.lockTeaIdMint(AdvisoryLockKey.TEA_ID_MINT.getQueryVal(), artifactUuid.toString());
		Artifact a = repository.findById(artifactUuid)
				.orElseThrow(() -> new RelizaException("Artifact not found: " + artifactUuid));
		if (null != entityManager) entityManager.refresh(a);
		UUID existing = ArtifactData.dataFromRecord(a).getTeaUuid();
		if (null != existing) return existing;
		UUID teaUuid = UUID.randomUUID();
		int updated;
		try {
			updated = repository.mintTeaUuid(artifactUuid, teaUuid.toString());
		} catch (DataIntegrityViolationException e) {
			log.error("The TEA id of artifact {} could not be assigned", artifactUuid, e);
			throw new RelizaException("the TEA id of artifact " + artifactUuid + " could not be assigned: "
					+ e.getMostSpecificCause().getMessage());
		}
		// the request's or the transaction's managed instance must read the id from here on
		if (null != entityManager) entityManager.refresh(a);
		if (1 == updated) {
			log.info("TEA id minted for artifact {}: {}", artifactUuid, teaUuid);
			return teaUuid;
		}
		UUID stored = ArtifactData.dataFromRecord(a).getTeaUuid();
		if (null != stored) return stored;
		throw new RelizaException("Artifact not found: " + artifactUuid);
	}

	/**
	 * The version rebom records for the newest row of the BOM {@code id} names: rebom's
	 * {@code meta.bomVersion}, the number rebom compares an upload against (SCORE-56). For a
	 * CycloneDX row it equals the stored document's version; for an SPDX-born row it is the SPDX
	 * lineage's version, while the converted document always says 1.
	 *
	 * Falls back to the version written in the stored document when rebom has no row keyed by
	 * {@code id} as a serialNumber (older artifacts store the row uuid) or the newest row has no
	 * readable {@code bomVersion}.
	 */
	public String getArtifactBomLatestVersion(UUID id, UUID org) throws RelizaException{
		OptionalInt stored;
		try {
			stored = rebomService.latestStoredBomVersion(org, id.toString());
		} catch (MalformedRebomAnswerException unreadable) {
			log.warn("Unreadable rebom bomVersion for org={} bom={}, reading the stored document: {}", org, id,
					unreadable.getMessage());
			stored = OptionalInt.empty();
		} catch (Exception e) {
			throw new RelizaException("Error retrieving BOM for artifact: " + e.getMessage());
		}
		if (stored.isPresent()) {
			return String.valueOf(stored.getAsInt());
		}

		JsonNode bom;
		try {
			bom = rebomService.findBomByIdJson(id, org);
		} catch (Exception e) {
			throw new RelizaException("Error retrieving BOM for artifact: " + e.getMessage());
		}
		
		if (bom == null || bom.isEmpty()) {
			throw new RelizaException("BOM not found for artifact");
		}

		JsonNode version = bom.get("version");
		if (version != null) {
			return version.asText();
		}
		
		throw new RelizaException("Version not found in BOM");
	}
	
	public Optional<ArtifactData> getArtifactSignature(ArtifactData ad) {
		Optional<ArtifactData> retAd = Optional.empty();
		var signatureAD = getArtifactDataListLight(ad.getArtifacts()).stream().filter(a -> a.getType() == ArtifactType.SIGNATURE).findFirst();
		if (signatureAD.isPresent()) {
			if (!signatureAD.get().getOrg().equals(ad.getOrg())) {
				log.error(String.format("Signature artifact does not belong to the same organization as the artifact: %s, %s", ad.getUuid(), signatureAD.get().getUuid()));
				throw new RuntimeException("Org mismatch");
			}
			retAd = Optional.of(signatureAD.get());
		}
		return retAd;
	}
	
	/**
	 * Compute artifact metrics by processing vulnerability analysis
	 * Only saves the artifact if metrics have changed after processing
	 */
	public void computeArtifactMetrics(UUID artifactId) {
		Optional<Artifact> oa = sharedArtifactService.getArtifact(artifactId);
		if (oa.isPresent()) {
			var ad = ArtifactData.dataFromRecord(oa.get());
			if (ad.getMetrics() != null) {
				ReleaseMetricsDto originalMetrics = ad.getMetrics();
				ReleaseMetricsDto clonedMetrics = originalMetrics.clone();
				
				// Process vulnerability analysis on cloned metrics
				vulnAnalysisService.processReleaseMetricsDto(ad.getOrg(), ad.getOrg(), AnalysisScope.ORG, clonedMetrics);
				
				// Only save if metrics changed
				if (!clonedMetrics.equals(originalMetrics)) {
					// Convert ReleaseMetricsDto to DependencyTrackIntegration
					ArtifactData.DependencyTrackIntegration dti = ArtifactData.DependencyTrackIntegration.fromReleaseMetricsDto(clonedMetrics);
					// Preserve existing DependencyTrack-specific fields
					if (ad.getMetrics() != null) {
						dti.setDependencyTrackProject(ad.getMetrics().getDependencyTrackProject());
						dti.setUploadToken(ad.getMetrics().getUploadToken());
						dti.setDependencyTrackFullUri(ad.getMetrics().getDependencyTrackFullUri());
						dti.setProjectName(ad.getMetrics().getProjectName());
						dti.setProjectVersion(ad.getMetrics().getProjectVersion());
						dti.setUploadDate(ad.getMetrics().getUploadDate());
					}
					sharedArtifactService.saveArtifactMetrics(oa.get(), dti);
					log.debug("Artifact metrics updated for artifact: {}", artifactId);
				} else {
					log.debug("No metrics changes for artifact: {}", artifactId);
				}
			}
		} else {
			log.warn("Attempted to compute metrics for non-existent artifact = " + artifactId);
		}
	}
	
	/**
	 * UUIDs of artifacts whose JSONB metrics contain the given vulnerability finding.
	 * Returns UUIDs only — the sole caller ({@code VulnAnalysisUpdateService})
	 * passes each UUID straight to {@link #computeArtifactMetrics(UUID)}, so
	 * materializing the full Artifact (with its JSONB metrics snapshot
	 * deep-copy) would be pure waste and a heap-pressure liability when a
	 * popular CVE affects many artifacts org-wide.
	 */
	public List<UUID> findArtifactUuidsWithVulnerability(UUID orgUuid, String location, String findingId) {
		return repository.findArtifactsWithVulnerability(orgUuid.toString(), location, findingId);
	}

	/** UUIDs of artifacts with a matching violation finding. See {@link #findArtifactUuidsWithVulnerability}. */
	public List<UUID> findArtifactUuidsWithViolation(UUID orgUuid, String location, String findingId) {
		return repository.findArtifactsWithViolation(orgUuid.toString(), location, findingId);
	}

	/** UUIDs of artifacts with a matching weakness finding. See {@link #findArtifactUuidsWithVulnerability}. */
	public List<UUID> findArtifactUuidsWithWeakness(UUID orgUuid, String location, String findingId) {
		return repository.findArtifactsWithWeakness(orgUuid.toString(), location, findingId);
	}
	
	/**
	 * Result of artifact format resolution containing serialization format and optional spec version
	 */
	public record ArtifactFormatResolution(SerializationFormat serializationFormat, SpecVersion specVersion, BomFormat bomFormat) {}
	
	private static final Set<ArtifactType> RESOLVABLE_ARTIFACT_TYPES = Set.of(
		ArtifactType.BOM,
		ArtifactType.ATTESTATION,
		ArtifactType.VDR,
		ArtifactType.BOV,
		ArtifactType.VEX,
		ArtifactType.SAFETY_CONTEXT,
		ArtifactType.CODE_SCANNING_RESULT,
		ArtifactType.SARIF
	);
	
	private static final Set<SpecVersion> CYCLONEDX_SPEC_VERSIONS = Set.of(
		SpecVersion.CYCLONEDX_1_0,
		SpecVersion.CYCLONEDX_1_1,
		SpecVersion.CYCLONEDX_1_2,
		SpecVersion.CYCLONEDX_1_3,
		SpecVersion.CYCLONEDX_1_4,
		SpecVersion.CYCLONEDX_1_5,
		SpecVersion.CYCLONEDX_1_6,
		SpecVersion.CYCLONEDX_1_7,
		SpecVersion.CYCLONEDX_2_0
	);
	
	private static final Set<SpecVersion> SPDX_SPEC_VERSIONS = Set.of(
		SpecVersion.SPDX_2_0,
		SpecVersion.SPDX_2_1,
		SpecVersion.SPDX_2_2,
		SpecVersion.SPDX_2_3,
		SpecVersion.SPDX_3_0
	);
	
	/**
	 * Validates that BOM artifacts with known formats have resolvable spec versions
	 * @throws RelizaException if validation fails
	 */
	private void validateBomSpecVersion(ArtifactDto artifactDto) throws RelizaException {
		if (artifactDto.getBomFormat() == null || artifactDto.getSerializationFormat() != SerializationFormat.JSON) {
			return;
		}
		
		SpecVersion specVersion = artifactDto.getSpecVersion();
		
		if (artifactDto.getBomFormat() == BomFormat.CYCLONEDX) {
			if (specVersion == null || !CYCLONEDX_SPEC_VERSIONS.contains(specVersion)) {
				throw new RelizaException("CycloneDX JSON BOM has unrecognized or missing spec version. Supported versions: 1.0-1.7, 2.0");
			}
		}
		
		if (artifactDto.getBomFormat() == BomFormat.SPDX) {
			if (specVersion == null || !SPDX_SPEC_VERSIONS.contains(specVersion)) {
				throw new RelizaException("SPDX JSON BOM has unrecognized or missing spec version. Supported versions: 2.0-2.3, 3.0");
			}
		}
	}
	
	/**
	 * Validates and resolves artifact format details (serialization format and spec version)
	 * Only processes specific artifact types: BOM, ATTESTATION, VDR, BOV, VEX, SAFETY_CONTEXT, CODE_SCANNING_RESULT, SARIF
	 * @param file The artifact file resource
	 * @param artifactType The type of artifact
	 * @return ArtifactFormatResolution with resolved format and optional spec version, or null if type not resolvable
	 */
	private ArtifactFormatResolution resolveArtifactFormat(Resource file, ArtifactType artifactType) {
		if (artifactType == null || !RESOLVABLE_ARTIFACT_TYPES.contains(artifactType)) {
			return null;
		}
		
		SerializationFormat serializationFormat = SerializationFormat.OTHER;
		SpecVersion specVersion = null;
		
		try {
			String content = new String(file.getInputStream().readAllBytes());
			String trimmed = content.trim();
			
			if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
				serializationFormat = SerializationFormat.JSON;
				specVersion = resolveSpecVersionFromJson(trimmed);
			} else if (trimmed.startsWith("<?xml") || trimmed.startsWith("<")) {
				serializationFormat = SerializationFormat.XML;
			} else if (isYamlContent(trimmed)) {
				serializationFormat = SerializationFormat.YAML;
			}
		} catch (Exception e) {
			log.warn("Could not read artifact file for format resolution", e);
		}
		
		BomFormat bomFormat = deriveBomFormatFromSpecVersion(specVersion);
		return new ArtifactFormatResolution(serializationFormat, specVersion, bomFormat);
	}
	
	/**
	 * Attempts to resolve spec version from JSON content
	 */
	private SpecVersion resolveSpecVersionFromJson(String jsonContent) {
		try {
			JsonNode root = Utils.OM.readTree(jsonContent);
			
			// Check for CycloneDX. The format key is `bomFormat` through 1.x and
			// was renamed `specFormat` in the 2.0 prototype — accept either.
			boolean isCycloneDx =
					(root.has("bomFormat") && "CycloneDX".equalsIgnoreCase(root.get("bomFormat").asText()))
					|| (root.has("specFormat") && "CycloneDX".equalsIgnoreCase(root.get("specFormat").asText()));
			if (isCycloneDx) {
				String version = root.has("specVersion") ? root.get("specVersion").asText() : null;
				if (version != null) {
					return SpecVersion.fromCycloneDxVersionString(version);
				}
			}
			
			// Check for SPDX
			if (root.has("spdxVersion")) {
				String version = root.get("spdxVersion").asText();
				if (version != null) {
					if (version.contains("2.0")) return SpecVersion.SPDX_2_0;
					if (version.contains("2.1")) return SpecVersion.SPDX_2_1;
					if (version.contains("2.2")) return SpecVersion.SPDX_2_2;
					if (version.contains("2.3")) return SpecVersion.SPDX_2_3;
					if (version.contains("3.0")) return SpecVersion.SPDX_3_0;
				}
			}
			
			// Check for SARIF
			if (root.has("$schema") && root.get("$schema").asText().contains("sarif")) {
				String version = root.has("version") ? root.get("version").asText() : null;
				if (version != null) {
					if (version.startsWith("2.0")) return SpecVersion.SARIF_2_0;
					if (version.startsWith("2.1")) return SpecVersion.SARIF_2_1;
				}
			}
			
			// Check for OpenVEX
			if (root.has("@context") && root.get("@context").asText().contains("openvex")) {
				return SpecVersion.OPENVEX_0_2;
			}
			
			// Check for CSAF
			if (root.has("document") && root.get("document").has("csaf_version")) {
				String version = root.get("document").get("csaf_version").asText();
				if (version != null) {
					if (version.startsWith("2.0")) return SpecVersion.CSAF_2_0;
					if (version.startsWith("2.1")) return SpecVersion.CSAF_2_1;
				}
			}
			
		} catch (JacksonException e) {
			log.warn("Could not parse JSON for spec version resolution", e);
		}
		
		return null;
	}
	
	/**
	 * Detects BomFormat (CYCLONEDX or SPDX) from raw BOM string content.
	 * Returns null if format cannot be determined.
	 */
	public BomFormat detectBomFormat(String bomContent) {
		if (bomContent == null) return null;
		SpecVersion specVersion = resolveSpecVersionFromJson(bomContent.trim());
		return deriveBomFormatFromSpecVersion(specVersion);
	}

	/**
	 * Derives BomFormat from a detected SpecVersion.
	 * Returns null if the SpecVersion does not map to a known BOM format (e.g. SARIF, CSAF).
	 */
	private BomFormat deriveBomFormatFromSpecVersion(SpecVersion specVersion) {
		if (null != specVersion) {
			if (CYCLONEDX_SPEC_VERSIONS.contains(specVersion)) {
				return BomFormat.CYCLONEDX;
			} else if (SPDX_SPEC_VERSIONS.contains(specVersion)) {
				return BomFormat.SPDX;
			}
		}
		return null;
	}
	
	/**
	 * Simple heuristic to detect YAML content
	 */
	private boolean isYamlContent(String content) {
		// YAML typically starts with key: value or --- or has indentation-based structure
		return content.startsWith("---") || 
			   content.contains(":\n") || 
			   content.contains(": \n") ||
			   (content.contains(":") && !content.contains("{") && !content.contains("<"));
	}
	


	/**
	 * Carry findings forward across a flat artifact swap -- the RELEASE-DIRECT and SCE arms of a CI
	 * rebuild.
	 *
	 * <p>A rebuild replaces all three owner arms from CI input: release-direct {@code artifacts}, the
	 * {@code sourceCodeEntry}, and the outbound deliverables. The deliverable arm pairs on the
	 * deliverable's {@code displayIdentifier} (see {@code DeliverableService.carryFindingsAcrossRebuild}).
	 * These two arms have no such handle -- there is no container carrying a stable name, and
	 * artifact-level {@code displayIdentifier} is populated on ZERO of 5891 production BOMs, so it
	 * cannot serve as a key either.
	 *
	 * <p>So this pairs only the unambiguous case: exactly one BOM on each side. That is not the
	 * compromise it looks like -- every BOM-carrying release measured on production holds exactly one
	 * BOM -- but it IS a real bound, and anything else is declined and counted rather than guessed.
	 * A wrong pairing credits one component's vulnerabilities to another, which is worse than the
	 * collapse being fixed.
	 *
	 * @return the tally, so declines are visible in production rather than silent
	 *
	 * <p><b>REQUIRES_NEW, and its callers defer it to afterCommit.</b> Both halves are load-bearing
	 * and neither works alone. Without REQUIRES_NEW a throw in here marks the CALLER's transaction
	 * rollback-only, so the caller's catch swallows the exception but not the flag and the whole
	 * rebuild dies at commit with UnexpectedRollbackException -- the exact opposite of the
	 * best-effort behaviour the callers claim. Without the afterCommit deferral, REQUIRES_NEW runs
	 * on a SEPARATE connection that cannot see the caller's uncommitted rows, so the freshly created
	 * replacement artifacts are invisible, every lookup comes back empty and the seam silently
	 * carries nothing while logging that it ran. Deferring until after the caller commits gives both:
	 * the rows are visible, and a failure cannot reach a transaction that no longer exists.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public CarryForwardTally carryFindingsAcrossArtifactSwap(Collection<UUID> priorArtifacts,
			Collection<UUID> newArtifacts, WhoUpdated wu, CarryForwardArm arm, UUID releaseUuid) {
		return sharedArtifactService.executeCarryForward(
				pairBySoleBom(priorArtifacts, newArtifacts), arm, releaseUuid, wu);
	}

	/**
	 * Pair a flat artifact set across a rebuild: the single BOM on each side.
	 *
	 * <p>The release-direct and SCE arms hold a release's own artifacts, so both sides already belong
	 * to the same release and component -- the identity corroboration the DELIVERABLE arm needs (name
	 * plus version-agnostic purl agreement) has no counterpart to check here, because there is only
	 * ever one candidate. What this arm must still do, and now does, is DECLINE rather than guess
	 * when there is more than one BOM, and treat "no BOM on this arm" as ordinary rather than as a
	 * failed pairing.
	 *
	 * <p>That last distinction is the one that mattered: a single sole-BOM lookup returned empty for
	 * BOTH "no BOM" and "several BOMs", so a release whose direct artifacts are an attestation or a
	 * VEX -- an entirely normal shape, since BOMs usually hang off deliverables -- was recorded as an
	 * ambiguous pairing and alerted on, on every CI build.
	 */
	CarryForwardPairing pairBySoleBom(Collection<UUID> priorArtifacts, Collection<UUID> newArtifacts) {
		if (null == priorArtifacts || priorArtifacts.isEmpty()
				|| null == newArtifacts || newArtifacts.isEmpty()) {
			return CarryForwardPairing.NOTHING;
		}
		List<UUID> priorBoms = bomsAmong(priorArtifacts);
		List<UUID> newBoms = bomsAmong(newArtifacts);
		if (priorBoms.isEmpty() || newBoms.isEmpty()) {
			// Nothing to carry on this arm, and NO candidate either -- candidates=0 is what makes
			// executeCarryForward's no-op guard fire, so this logs nothing at all. Fabricating
			// candidates=1 here meant every rebuild of an attestation-only or VEX-only release emitted
			// a "0 of 1 seeded" line, which is the same per-build noise the no-op guard was added to
			// remove. This arm's "candidate" is a BOM to pair; with none, there is nothing to count.
			// noBom is still reported so the tally says WHY nothing happened -- only `candidates`
			// drives the logging guard, so quiet-on-the-channel and countable-by-the-caller do not
			// conflict.
			return new CarryForwardPairing(List.of(), 0, 0, 0, 0, 1);
		}
		if (priorBoms.size() > 1 || newBoms.size() > 1) {
			// Several BOMs and no tiebreaker. Artifact-level displayIdentifier would be the natural
			// one but production carries it on 0 of 5891 BOMs, so there is nothing to pair on.
			// The count is how many BOMs went unpaired, not a hard-coded 1. Both arms emit the same
			// field names into the same [CARRY-FORWARD] log population, so a fabricated denominator
			// makes any aggregation across them wrong by construction -- a four-BOM arm reporting
			// "0 of 1" understates the loss by three.
			int declined = newBoms.size();
			return new CarryForwardPairing(List.of(), declined, 0, 0, declined, 0);
		}
		if (priorBoms.get(0).equals(newBoms.get(0))) {
			// Same row on both sides: nothing was swapped. Seeding a row from ITSELF would duplicate
			// its whole previousVersions list in place on every rebuild. The in-place re-upload case
			// is handled at createArtifact instead.
			return CarryForwardPairing.NOTHING;
		}
		return new CarryForwardPairing(
				List.of(new CarryForwardPairing.BomPair(priorBoms.get(0), newBoms.get(0))),
				1, 0, 0, 0, 0);
	}

	/**
	 * Every BOM among these artifacts. Reads through the LIGHT view: this only needs {@code type}
	 * (which lives in record_data and so is populated by {@code ArtifactData.fromLite}) and the uuid,
	 * never the heavy metrics JSONB. It runs twice per successor inside the rebuild seam's afterCommit
	 * transaction, so pulling full metrics for every candidate row was pure waste.
	 */
	public List<UUID> bomsAmong(Collection<UUID> artifactUuids) {
		return getArtifactDataListLight(artifactUuids).stream()
				.filter(ad -> ArtifactType.BOM == ad.getType())
				.map(ArtifactData::getUuid)
				.toList();
	}

}
