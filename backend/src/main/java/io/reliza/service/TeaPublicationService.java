/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.CommonVariables;
import io.reliza.common.LogSafe;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TableName;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.exceptions.MergedSbomUnavailableException;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.TeaPublishRefusedException;
import io.reliza.exceptions.TeaPublishRefusedException.TeaPublishRefusal;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.SpecVersion;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.Component;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ParentRelease;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.ReleaseData.ReleaseUpdateAction;
import io.reliza.model.ReleaseData.ReleaseUpdateEvent;
import io.reliza.model.ReleaseData.ReleaseUpdateScope;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.model.ReleaseVexRef;
import io.reliza.model.ReleaseVexVersionData;
import io.reliza.model.SbomProfileData;
import io.reliza.model.SbomProfileData.SbomInternalMetadata;
import io.reliza.model.SbomProfileData.SbomSupportMetadata;
import io.reliza.model.ScopedResolutionStatus;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaTei;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublication;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.TeaPublicationData.TeaAggregateArtifact;
import io.reliza.model.TeaPublicationData.TeaVexArtifact;
import io.reliza.model.TeaPublishedCollection;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaPublishedCollectionData.TeaArtifactOrigin;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.model.tea.TeaArtifactType;
import io.reliza.model.tea.TeaChecksumType;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.tea.TeaCollectionBelongsToType;
import io.reliza.model.tea.TeaCollectionUpdateReasonType;
import io.reliza.model.tea.publication.TeaArtifactDocument;
import io.reliza.model.tea.publication.TeaArtifactFormatDocument;
import io.reliza.model.tea.publication.TeaChecksumDocument;
import io.reliza.repositories.ComponentRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.TeaPublicationRepository;
import io.reliza.repositories.TeaPublicationRepository.TeaPublicationHeadView;
import io.reliza.repositories.TeaPublishedCollectionRepository;
import io.reliza.service.ReleaseService.LeftOutBomFile;
import io.reliza.service.ReleaseService.PublicationMergeRequest;
import io.reliza.service.SbomProfileResolver.SbomProfileResolution;
import io.reliza.service.TeaExtraDocumentHook.TeaExtraDocument;
import io.reliza.service.TeaExtraDocumentHook.TeaPackageProfile;
import io.reliza.service.TeaExtraDocumentHook.TeaSkipKind;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolutionStatus;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaProfileService.TeaOrgDiscovery;
import io.reliza.service.TeaPublishLock.Lease;
import io.reliza.service.oss.OssPerspectiveService.TeaPerspectiveRef;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.service.oss.OssReleaseService.AcollectionMode;
import io.reliza.service.tea.TeaExternalUrl;
import io.reliza.service.tea.TeaTransformerService;
import io.reliza.service.tea.VdrSnapshotIdentity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * The TEA publication engine (task TEA-5): the explicit publish act per release. A publish
 * generates the aggregated SBOM at that moment with the effective profile's knobs, freezes it as a
 * generated artifact of the release, records the publication head and an immutable collection
 * version holding the canonical document TEA serves; a re-publish appends a version only when
 * something changed; a hide flips the state and touches no collection row; a product's publish
 * cascades to its component releases under the product's profile, bounded by each one's own.
 *
 * <p>Authorization is not this service's: the GraphQL fetchers check PUBLISH_EXTERNALLY before
 * calling it, and part 6 runs as the system. What parts 5 and 6 call is the public surface below.
 */
@Slf4j
@Service
public class TeaPublicationService {

	/** PUBLISH refuses a PUBLISHED head, REPUBLISH a missing one; PUBLISH_OR_REPUBLISH (part 6) takes both. */
	public enum TeaPublishMode { PUBLISH, REPUBLISH, PUBLISH_OR_REPUBLISH }

	/**
	 * What a publish does with a release that has no SBOM for an SBOM profile name of its TEA profile (task
	 * TPF-257): REFUSE (the default, also for an absent or null policy) refuses the act with NO_SBOM_ARTIFACTS as
	 * before; PUBLISH_WITHOUT_AGGREGATE leaves that name out of the act and publishes everything else. It covers the
	 * whole act, the release and every child the product cascade publishes; no other refusal is tolerated.
	 */
	public enum TeaNoSbomPolicy { REFUSE, PUBLISH_WITHOUT_AGGREGATE }

	public enum TeaPublicationState { PUBLISHED, HIDDEN }

	public enum TeaPublishOutcome { PUBLISHED, REPUBLISHED, UNCHANGED }

	public enum TeaChildOutcome {
		PUBLISHED, REPUBLISHED, UNCHANGED, SKIPPED_DIRECT, SKIPPED_HIDDEN, SKIPPED_OTHER_PRODUCT, REFUSED;

		/**
		 * Whether the cascade left the child alone on purpose (it is published directly, hidden, or held
		 * by another product). Every value is decided here, so a new one has to be classified.
		 */
		public boolean isSkipped() {
			return switch (this) {
				case SKIPPED_DIRECT, SKIPPED_HIDDEN, SKIPPED_OTHER_PRODUCT -> true;
				case PUBLISHED, REPUBLISHED, UNCHANGED, REFUSED -> false;
			};
		}
	}

	public enum TeaRideAlongStatus { PUBLISHED, SKIPPED_NO_RAW_BYTES, SKIPPED_NO_CHECKSUM,
			SKIPPED_VERSION_NOT_INTEGER, SKIPPED_SIGNATURE_TYPE, SKIPPED_NO_DOWNLOAD_LINK, SKIPPED_LINK_NOT_HTTP_URL,
			SKIPPED_UNKNOWN_TYPE,
			/**
			 * SAFE-4 d14: a SAFETY_CONTEXT document is published only when every level it declares is the
			 * level ReARM applies to the release (accepted, in effect, not overridden).
			 */
			SKIPPED_SAFETY_NOT_ACCEPTED, SKIPPED_VDR_SNAPSHOT }

	/** The detail of a SKIPPED_VDR_SNAPSHOT outcome (FDAW-80): a fixed text with no name, uuid or exception text. */
	static final String VDR_SNAPSHOT_SKIP_DETAIL = "a VDR snapshot stored by a release action is not published on TEA";

	public enum TeaExposureState { PUBLIC, PRIVATE, CONCEALED }

	/** Why an exposure is CONCEALED (3.9): logged and shown to the organization, never served on TEA. */
	public enum TeaConcealReason { HIDDEN, RELEASE_MISSING, RELEASE_ARCHIVED, LIFECYCLE_BELOW_ASSEMBLED,
			COMPONENT_MISSING, PROFILE_CONFLICT, PUBLISHING_DISABLED, PRODUCT_MISSING, PRODUCT_CONCEALED }

	/**
	 * Who is waiting on an act (round 4, T-9): a person or a CLI behind a proxy, or part 6's
	 * background executor. The lane sets the act's one wait budget; it is a Java value only.
	 */
	public enum TeaActLane { INTERACTIVE, BACKGROUND }

	/**
	 * A publish request; the four-argument form is the interactive lane, which part 6 must not use.
	 * {@code gate} is null for every caller but part 6's automatic publish (task TEA-7, round 3,
	 * T-7): the five- and four-argument forms carry none. {@code noSbom} (task TPF-257) is REFUSE for
	 * the four-, five- and six-argument forms and for null: only a caller that names
	 * PUBLISH_WITHOUT_AGGREGATE publishes a release without an SBOM.
	 */
	public record TeaPublishRequest(UUID release, TeaPublishMode mode, String comment, WhoUpdated wu,
			TeaActLane lane, TeaPublishGate gate, TeaNoSbomPolicy noSbom) {
		public TeaPublishRequest {
			if (null == noSbom) noSbom = TeaNoSbomPolicy.REFUSE;
		}

		public TeaPublishRequest(UUID release, TeaPublishMode mode, String comment, WhoUpdated wu, TeaActLane lane,
				TeaPublishGate gate) {
			this(release, mode, comment, wu, lane, gate, TeaNoSbomPolicy.REFUSE);
		}

		public TeaPublishRequest(UUID release, TeaPublishMode mode, String comment, WhoUpdated wu, TeaActLane lane) {
			this(release, mode, comment, wu, lane, null, TeaNoSbomPolicy.REFUSE);
		}

		public TeaPublishRequest(UUID release, TeaPublishMode mode, String comment, WhoUpdated wu) {
			this(release, mode, comment, wu, TeaActLane.INTERACTIVE, null, TeaNoSbomPolicy.REFUSE);
		}
	}

	/**
	 * Asks whether a publish is still wanted (task TEA-7, round 3, T-7 and T-10). Called once,
	 * under the in-process lock and the lease, on the rows the act's fresh read refreshed, before
	 * the mode, profile and lifecycle gates, before the TEA ids are minted and before anything is
	 * generated or written. It may throw any RuntimeException to withhold the act; the service
	 * neither catches nor wraps it: the lease closes, the in-process lock is released, and nothing
	 * was read for the act or written. A null gate is no check.
	 */
	@FunctionalInterface
	public interface TeaPublishGate {
		void check(ReleaseData release, ComponentData component);
	}

	public record TeaRideAlongOutcome(UUID artifact, TeaRideAlongStatus status, String detail) {}

	/**
	 * One child of a product's cascade. {@code withoutAggregate} (task TPF-257) holds the SBOM profile names the
	 * child was published without an aggregate for, in profile order; empty for a child with every aggregate and
	 * for one that was skipped or refused (the seven-argument form).
	 */
	public record TeaChildPublishResult(UUID release, String componentName, String version,
			TeaChildOutcome outcome, TeaPublishRefusal refusal, String detail, UUID publication,
			List<String> withoutAggregate) {
		public TeaChildPublishResult {
			withoutAggregate = null == withoutAggregate ? List.of() : List.copyOf(withoutAggregate);
		}

		public TeaChildPublishResult(UUID release, String componentName, String version, TeaChildOutcome outcome,
				TeaPublishRefusal refusal, String detail, UUID publication) {
			this(release, componentName, version, outcome, refusal, detail, publication, List.of());
		}
	}

	/** What a publish generates beside the aggregates (FDAW-25 3.7). */
	public enum TeaGeneratedDocumentKind { VEX, DEVICE_SUPPORT_STATEMENT, PACKAGE_PROFILE_SBOM }

	/** {@code KEPT} is a skip that kept the last published entry, {@code SKIPPED} one that published nothing for the kind. */
	public enum TeaGeneratedDocumentStatus { PUBLISHED, UNCHANGED, SKIPPED, KEPT }

	/** One generated document of a publish; {@code detail} is why it was skipped, null otherwise. */
	public record TeaGeneratedDocumentOutcome(TeaGeneratedDocumentKind kind, String profileName,
			TeaGeneratedDocumentStatus status, String detail) {}
	/**
	 * What a publish did. {@code documents} (FDAW-25 3.7) are the documents generated beside the aggregates;
	 * {@code withoutAggregate} (task TPF-257) holds the SBOM profile names the release of the act was published
	 * without an aggregate for, in profile order; always empty under REFUSE (the five-argument form).
	 */
	public record TeaPublishResult(TeaPublicationData publication, TeaPublishedCollectionData collection,
			TeaPublishOutcome outcome, List<TeaRideAlongOutcome> artifacts, List<TeaChildPublishResult> children,
			List<TeaGeneratedDocumentOutcome> documents, List<String> withoutAggregate) {
		public TeaPublishResult {
			withoutAggregate = null == withoutAggregate ? List.of() : List.copyOf(withoutAggregate);
		}

		/** A result with no generated document, naming what the act left out (task TPF-257). */
		public TeaPublishResult(TeaPublicationData publication, TeaPublishedCollectionData collection,
				TeaPublishOutcome outcome, List<TeaRideAlongOutcome> artifacts, List<TeaChildPublishResult> children,
				List<String> withoutAggregate) {
			this(publication, collection, outcome, artifacts, children, List.of(), withoutAggregate);
		}

		/** A result with no generated document and no name left out. */
		public TeaPublishResult(TeaPublicationData publication, TeaPublishedCollectionData collection,
				TeaPublishOutcome outcome, List<TeaRideAlongOutcome> artifacts, List<TeaChildPublishResult> children) {
			this(publication, collection, outcome, artifacts, children, List.of(), List.of());
		}
	}

	/**
	 * A release a publish would publish that has no SBOM for some SBOM profile names (task TPF-257): the preview's
	 * {@code withoutSbom} row, {@code profiles} in profile order.
	 */
	public record TeaReleaseWithoutSbom(UUID release, String componentName, String version, List<String> profiles) {}

	// TODO(TPF-322): temporary, until the SBOM merge reads CycloneDX 2.0. With CYCLONEDX_2_0 in
	// SbomMergeReadability.READABLE_SPEC_VERSIONS no stored BOM is left out for its version; decide
	// then whether this reason and TeaPublishPreview.leftOutOfAggregate stay.
	/** Why a BOM file is not part of an aggregated SBOM (task TPF-322); the schema enum of the same name. */
	public enum TeaAggregateLeftOutReason {
		/** The SBOM merge does not read the file's spec version. */
		SPEC_VERSION_NOT_MERGED
	}

	/** Whether a BOM file left out of the aggregate is published as a raw file (task TPF-322). */
	public enum TeaLeftOutRawFile {
		/** A raw file of its release's publication, when this publish publishes that release. */
		RAW_FILE,
		/** This publish publishes its release, without this file. */
		NOT_PUBLISHED,
		/** This publish does not publish its release. */
		RELEASE_NOT_IN_THIS_PUBLISH
	}

	/**
	 * A BOM file a publish of the release leaves out of the aggregated SBOM (task TPF-322): the preview's
	 * {@code leftOutOfAggregate} row. {@code profiles} are the SBOM profile names whose aggregate leaves it out, in
	 * profile order.
	 */
	public record TeaAggregateLeftOut(UUID release, String componentName, String version, UUID artifact,
			String displayIdentifier, SpecVersion specVersion, TeaAggregateLeftOutReason reason, List<String> profiles,
			TeaLeftOutRawFile rawFile) {}

	/**
	 * What a publication is right now. {@code concealedBecause} is null unless the state is
	 * CONCEALED. {@code governingComponent} is the publication's own component, a cascade child's
	 * too; {@code resolved} is that component's own resolution, except that a cascade child capped
	 * to PRIVATE by its owner carries a copy whose visibility is PRIVATE, so a reader of
	 * {@code resolved.profile().getVisibility()} sees what {@code state} says. {@code cappedBy} is
	 * the owner product's publication for a cascade child, null for a direct one.
	 */
	public record TeaPublicationExposure(TeaExposureState state, TeaConcealReason concealedBecause,
			ComponentData governingComponent, TeaResolvedProfile resolved, TeaPublicationData publication,
			TeaPublicationData cappedBy) {}

	/**
	 * What the release page reads. {@code cascades}, {@code cascadeChildren} and
	 * {@code profileRevision} are what the confirmation dialog states.
	 */
	public record TeaPublishPreview(UUID release, TeaCollectionBelongsToType kind, boolean canPublish,
			TeaPublishRefusal refusal, String refusalMessage, TeaVisibility effectiveVisibility,
			TeaProfileSource profileSource, UUID profileSourceObject, String apiBase, String publicUrl,
			boolean cascades, int cascadeChildren, Integer profileRevision,
			TeaPublicationData publication, List<TeaPublishedCollectionData> collections, List<String> profiles,
			TeaPublishing publishing) {}

	/**
	 * What the cascade would do with one direct component release of a product, read before the click
	 * (task FDAW-38, FDAW-25 3.7). WILL_PUBLISH stands for the act's PUBLISHED, REPUBLISHED and UNCHANGED.
	 */
	public enum TeaPreviewChildOutcome { WILL_PUBLISH, SKIPPED_DIRECT, SKIPPED_HIDDEN, SKIPPED_OTHER_PRODUCT, REFUSED }

	/**
	 * One line of {@code TeaPublishPreview.children} (task FDAW-38): the act's classification of a direct
	 * child without writing. {@code ownRow} is the child's own COMPONENT row when that row's DISABLED
	 * publishing refuses it, else null.
	 */
	public record TeaPreviewChild(UUID release, String componentName, String version,
			TeaPreviewChildOutcome outcome, TeaPublishRefusal refusal, String detail, UUID ownRow) {}

	/** The releases and the sum of their collection versions that resolve to a scope (task FDAW-38, 3.6). */
	public record PublishedCounts(int releases, int versions) {
		public static final PublishedCounts NONE = new PublishedCounts(0, 0);
	}

	/** One SBOM profile name of a publish and the recipe it resolved to (task TEA-28). */
	record TeaNamedRecipe(String name, SbomProfileData recipe) {}

	/** Why a document whose component classifications could not be read or applied is not published (FDAW-385 3.5). */
	static final String CLASSIFICATION_UNAVAILABLE_TEXT = "ReARM could not read or apply the organization's component "
			+ "classifications, so the SBOM could list components classified Dev; publish again, and if it fails again contact "
			+ "your ReARM administrator";

	/** The media type of the generated CycloneDX JSON aggregate. */
	static final String CYCLONEDX_JSON_MEDIA_TYPE = "application/vnd.cyclonedx+json";
	static final String OCTET_STREAM = "application/octet-stream";
	/** The product cascade recurses through nested products at most this deep. */
	static final int MAX_CASCADE_DEPTH = 16;

	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private TeaProfileResolver teaProfileResolver;
	@Autowired private SbomProfileResolver sbomProfileResolver;
	@Autowired private TeaProfileService teaProfileService;
	@Autowired private OrganizationService organizationService;
	@Autowired private ComponentService componentService;
	@Autowired private ReleaseService releaseService;
	@Autowired private SyntheticArtifactService syntheticArtifactService;
	@Autowired private ArtifactService artifactService;
	@Autowired private TeaPublicationRepository publicationRepository;
	@Autowired private TeaPublishedCollectionRepository collectionRepository;
	@Autowired private OssReleaseService ossReleaseService;
	@Autowired private AuditService auditService;
	@Autowired private TeaPublishLock teaPublishLock;
	@Autowired private ComponentRepository componentRepository;
	@Autowired private SafetyContextPublicationCheck safetyContextPublicationCheck;
	/**
	 * For the hide's cancel of publish at shipped's pending request (FDAW-36, 3.2 item 3). Null in
	 * hand-built rigs: {@code commitHide} then cancels nothing.
	 */
	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private ReleaseSbomService releaseSbomService;
	/** Null in hand-built rigs: {@code publishCore} then has no VEX step (FDAW-34 3.7). */
	@Autowired private ReleaseVexService releaseVexService;

	/**
	 * The most an interactive act waits, in total, for other acts on its releases (round 4, T-9):
	 * inside the shortest shipped proxy limit (90 s on /api), with room left for the act's work.
	 */
	static final Duration INTERACTIVE_WAIT = Duration.ofSeconds(30);
	/** The most a background act (part 6) waits, in total, for other acts on its releases. */
	static final Duration BACKGROUND_WAIT = Duration.ofMinutes(5);

	/** {@link #INTERACTIVE_WAIT} and {@link #BACKGROUND_WAIT}, lowered by tests only. */
	private Duration interactiveWait = INTERACTIVE_WAIT;
	private Duration backgroundWait = BACKGROUND_WAIT;

	void setInteractiveWait(Duration wait) {
		this.interactiveWait = null == wait ? INTERACTIVE_WAIT : wait;
	}

	void setBackgroundWait(Duration wait) {
		this.backgroundWait = null == wait ? BACKGROUND_WAIT : wait;
	}

	Duration waitOf(TeaActLane lane) {
		return TeaActLane.BACKGROUND == lane ? backgroundWait : interactiveWait;
	}

	/**
	 * One act's wait budget (round 4, T-9 point 2): every wait the act makes, the in-process lock
	 * and the lease, the product's and each child's, draws on it, so the act never waits longer
	 * than its lane allows in total. It bounds waiting, never work.
	 */
	record WaitBudget(TeaActLane lane, Instant deadline) {
		/** What is left of the budget, never negative. */
		Duration remaining() {
			Duration d = Duration.between(Instant.now(), deadline);
			return d.isNegative() ? Duration.ZERO : d;
		}
	}

	WaitBudget budgetFor(TeaActLane lane) {
		TeaActLane l = null == lane ? TeaActLane.INTERACTIVE : lane;
		return new WaitBudget(l, Instant.now().plus(waitOf(l)));
	}

	/** Re-reads the head and the release rows inside a transaction (3.5 step 0b and step 10, 3.6). */
	@PersistenceContext
	private EntityManager entityManager;

	@Autowired(required = false)
	private ReleaseChangeHook releaseChangeHook;

	/**
	 * The Pro statement and package-profile hook (FDAW-35 3.1): read per call through the provider, never held,
	 * so no bean depends on the hook at construction and its dependencies cannot close a cycle through this
	 * service. Null in hand-built rigs.
	 */
	@Autowired
	private ObjectProvider<TeaExtraDocumentHook> teaExtraDocumentHooks;

	/** The Pro hook, or null on CE and in a rig that leaves the provider unset. Read per call, never cached. */
	private TeaExtraDocumentHook extraDocumentHook() {
		return null == teaExtraDocumentHooks ? null : teaExtraDocumentHooks.getIfAvailable();
	}

	/**
	 * The seam to the ingested snapshot (ReARM Pro): which ingested documents a publication leaves out (TPF-184, design
	 * 3.5 c). Absent in CE, where nothing is ingested and nothing is left out.
	 */
	@Autowired(required = false)
	private UpstreamSnapshotGuard upstreamSnapshotGuard;

	/** Proxy of this service, so the commit steps run in their own transaction. */
	@Autowired
	@Lazy
	private TeaPublicationService self;

	private TeaPublicationService proxy() {
		return null != self ? self : this;
	}

	// ------------------------------------------------------------------ reads

	public Optional<TeaPublicationData> getPublicationOfRelease(UUID release) {
		if (null == release) return Optional.empty();
		return publicationRepository.findByRelease(release).map(TeaPublicationData::dataFromRecord);
	}

	public Optional<TeaPublicationData> getPublication(UUID publicationUuid) {
		if (null == publicationUuid) return Optional.empty();
		return publicationRepository.findById(publicationUuid).map(TeaPublicationData::dataFromRecord);
	}

	public List<TeaPublicationData> listPublicationsOfComponent(UUID org, UUID component) {
		if (null == org || null == component) return List.of();
		return publicationRepository.listByComponent(org, component).stream().map(TeaPublicationData::dataFromRecord)
				.toList();
	}

	public List<TeaPublicationData> listPublicationsOfOrg(UUID org, TeaPublicationState state) {
		if (null == org || null == state) return List.of();
		return publicationRepository.listByOrgAndState(org, state).stream()
				.map(TeaPublicationData::dataFromRecord).toList();
	}

	/** Every collection version of a publication, oldest first. */
	public List<TeaPublishedCollectionData> listCollections(UUID publicationUuid) {
		if (null == publicationUuid) return List.of();
		return collectionRepository.listByPublication(publicationUuid).stream()
				.map(TeaPublishedCollectionData::dataFromRecord).toList();
	}

	/**
	 * Every collection version of the organization, of any publication in any state, whose frozen
	 * entries name the TEA artifact id (task TEA-10), oldest first (created date, publication, version).
	 */
	public List<TeaPublishedCollectionData> listCollectionsNamingArtifact(UUID org, UUID teaUuid) {
		if (null == org || null == teaUuid) return List.of();
		String needle = "[{\"teaUuid\":\"" + teaUuid + "\"}]";
		return collectionRepository.listNamingArtifact(org, needle).stream()
				.map(TeaPublishedCollectionData::dataFromRecord).toList();
	}

	public Optional<TeaPublishedCollectionData> getCollection(UUID publicationUuid, int version) {
		if (null == publicationUuid) return Optional.empty();
		return collectionRepository.findVersion(publicationUuid, version).map(TeaPublishedCollectionData::dataFromRecord);
	}

	public Optional<TeaPublishedCollectionData> getLatestCollection(UUID publicationUuid) {
		Optional<TeaPublicationData> head = getPublication(publicationUuid);
		if (head.isEmpty() || head.get().getLatestVersion() < 1) return Optional.empty();
		return getCollection(publicationUuid, head.get().getLatestVersion());
	}

	// ------------------------------------------------------------------ publish

	/**
	 * Publishes, re-publishes, or turns a hidden publication back to published, per the mode.
	 *
	 * @throws TeaPublishRefusedException with the reason; nothing is written for a refusal
	 */
	public TeaPublishResult publish(TeaPublishRequest request) throws TeaPublishRefusedException, RelizaException {
		WaitBudget b = budgetFor(request.lane());
		ReentrantLock lock = releaseLock(request.release());
		lockOrRefuse(lock, request.release(), b);
		try {
			return publishLocked(request, b);
		} finally {
			lock.unlock();
		}
	}

	/**
	 * The in-process lock on the act's budget (3.5 step 0, 3.10): never unbounded; a budget that
	 * runs out, or an interrupted wait, is PUBLISH_IN_PROGRESS with nothing read or written.
	 */
	private void lockOrRefuse(ReentrantLock lock, UUID release, WaitBudget b) throws TeaPublishRefusedException {
		Duration remaining = b.remaining();
		boolean locked;
		try {
			locked = lock.tryLock(remaining.toMillis(), TimeUnit.MILLISECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			log.error("TEA publication of release {}: the wait for the in-process lock was interrupted", release, e);
			throw publishInProgress(release, b, remaining);
		}
		if (!locked) throw publishInProgress(release, b, remaining);
	}

	/**
	 * One in-process lock per release around a whole publish or hide: the cheap first gate, so two
	 * acts on one release in this process queue here rather than on the lease's polls. Across
	 * instances the per-release lease of {@link TeaPublishLock}, taken right after this lock and
	 * held to the act's end, is what serializes (3.10).
	 */
	private final ConcurrentHashMap<UUID, ReentrantLock> releaseLocks = new ConcurrentHashMap<>();

	private ReentrantLock releaseLock(UUID release) {
		return releaseLocks.computeIfAbsent(null == release ? new UUID(0, 0) : release, k -> new ReentrantLock());
	}

	/**
	 * The act under the in-process lock: the lease, then every read the act builds on, fresh,
	 * then the gates, the content, the commit, the cascade and the notification; the lease is
	 * closed on every exit. Package-private: the race tests call it from a second thread to stand
	 * for another instance, which skips the in-process lock and takes the lease.
	 */
	TeaPublishResult publishLocked(TeaPublishRequest request) throws TeaPublishRefusedException, RelizaException {
		return publishLocked(request, budgetFor(request.lane()));
	}

	TeaPublishResult publishLocked(TeaPublishRequest request, WaitBudget b)
			throws TeaPublishRefusedException, RelizaException {
		WhoUpdated wu = null == request.wu() ? WhoUpdated.getAutoWhoUpdated() : request.wu();
		TeaPublishMode mode = null == request.mode() ? TeaPublishMode.PUBLISH : request.mode();
		UUID releaseUuid = request.release();
		if (null == releaseUuid) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.RELEASE_NOT_FOUND, null, "Release null not found");
		}
		try (Lease lease = acquireOrRefuse(releaseUuid, b)) {
			HeadAndRelease fresh = proxy().readFresh(releaseUuid);
			ReleaseContext ctx = contextOf(releaseUuid, fresh);
			logWait(lease, ctx);
			if (null != request.gate()) request.gate().check(ctx.rd(), ctx.cd());
			Optional<TeaPublicationData> head = fresh.head().map(TeaPublicationData::dataFromRecord);
			checkMode(mode, head, ctx);
			TeaResolvedProfile resolved = teaProfileResolver.resolveForComponent(ctx.cd());
			checkProfile(resolved, ctx);
			checkLifecycle(ctx, resolved.profile());
			// every name's recipe, before the TEA ids are minted (tasks TEA-27, TEA-28), and the device package's
			// name after them (FDAW-35 3.3): a package name that does not resolve is a line, never a refusal
			List<TeaGeneratedDocumentOutcome> packageProfileOutcomes = new ArrayList<>();
			List<TeaNamedRecipe> recipes = recipesWithPackageProfile(ctx, resolved, packageProfileOutcomes);
			mintIds(ctx, wu);

			Act act = publishCore(lease, ctx, head, resolved, recipes, null, request.comment(), request.noSbom(), wu);
			List<TeaChildPublishResult> children = new ArrayList<>();
			if (ComponentType.PRODUCT == ctx.cd().getType()) {
				cascade(ctx, act.publication(), resolved, recipes, request.comment(), request.noSbom(), wu, 1, children,
						b);
			}
			int childrenPublished = (int) children.stream().filter(c -> TeaChildOutcome.PUBLISHED == c.outcome()
					|| TeaChildOutcome.REPUBLISHED == c.outcome()).count();
			if (act.changed()) notifyPublished(ctx.rd().getUuid(), act, childrenPublished);
			logAct(ctx, act, children);
			List<TeaGeneratedDocumentOutcome> documents = new ArrayList<>(packageProfileOutcomes);
			documents.addAll(act.documents());
			return new TeaPublishResult(act.publication(), act.collection(), act.outcome(), act.rideAlongs(), children,
					documents, act.withoutAggregate());
		}
	}

	/**
	 * Step 5 (T-10 point 3): the organization's and the component's TEA ids, each one conditional
	 * statement under the mint lock, before anything is generated, uploaded or written; a mint
	 * that fails is GENERATION_FAILED naming the cause, never a raw constraint error.
	 */
	private void mintIds(ReleaseContext ctx, WhoUpdated wu) throws TeaPublishRefusedException {
		try {
			organizationService.ensureTeaUuid(ctx.rd().getOrg(), wu);
		} catch (RelizaException e) {
			log.error("TEA publication of release {}: the TEA id of organization {} could not be assigned", ctx.label(),
					ctx.rd().getOrg(), e);
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, ctx.rd().getUuid(),
					"Release " + ctx.label() + ": the TEA id of organization " + ctx.rd().getOrg()
							+ " could not be assigned: " + e.getMessage());
		}
		mintComponentId(ctx.cd().getUuid(), ctx.rd().getUuid(), ctx.label(), wu);
	}

	/** The component's TEA id (3.5 step 5, 3.7 step c); a failure is GENERATION_FAILED with the detail of T-10 point 3. */
	private UUID mintComponentId(UUID component, UUID release, String label, WhoUpdated wu)
			throws TeaPublishRefusedException {
		try {
			return componentService.ensureTeaUuid(component, wu);
		} catch (RelizaException e) {
			log.error("TEA publication of release {}: the TEA id of component {} could not be assigned", label,
					component, e);
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, release, "Release " + label
					+ ": the TEA id of component " + component + " could not be assigned: " + e.getMessage());
		}
	}

	/**
	 * The release's lease (3.5 step 0a) on the act's budget: nothing is read, generated or
	 * written before it. A remaining budget of zero is one try. A budget that runs out, or an
	 * interrupted wait, is PUBLISH_IN_PROGRESS, retryable by definition and never GENERATION_FAILED.
	 */
	Lease acquireOrRefuse(UUID release, WaitBudget b) throws TeaPublishRefusedException {
		Duration remaining = b.remaining();
		Lease lease;
		try {
			lease = teaPublishLock.acquire(release, remaining);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			log.error("TEA publication of release {}: the wait for the publish lock was interrupted", release, e);
			throw publishInProgress(release, b, remaining);
		}
		if (null == lease) throw publishInProgress(release, b, remaining);
		return lease;
	}

	private TeaPublishRefusedException publishInProgress(UUID release, WaitBudget b, Duration remainingAtStart) {
		// read only to name the release in the message, after the refusal is decided
		String label = String.valueOf(release);
		try {
			Optional<ReleaseData> rd = null == release ? Optional.empty() : sharedReleaseService.getReleaseData(release);
			if (rd.isPresent()) {
				String name = getComponentService.getComponentData(rd.get().getComponent()).map(ComponentData::getName)
						.orElse(String.valueOf(rd.get().getComponent()));
				label = name + " " + rd.get().getVersion() + " (" + release + ")";
			}
		} catch (RuntimeException e) {
			log.error("TEA publication of release {}: reading the release to name it failed", release, e);
		}
		String waited = waitText(waitOf(b.lane()));
		log.warn("TEA publication of release {}: the {} act's wait budget of {} ran out ({} of it was left when this "
				+ "wait began)", label, b.lane(), waited, waitText(remainingAtStart));
		return new TeaPublishRefusedException(TeaPublishRefusal.PUBLISH_IN_PROGRESS, release, "Release " + label
				+ ": another publish or hide of this release is in progress on this or another ReARM instance; it did "
				+ "not finish within " + waited + "; repeat the act once it has finished");
	}

	static String waitText(Duration d) {
		long seconds = d.getSeconds();
		if (seconds > 0 && seconds % 60 == 0) {
			long m = seconds / 60;
			return m + (1 == m ? " minute" : " minutes");
		}
		if (seconds > 0 && d.getNano() == 0) return seconds + (1 == seconds ? " second" : " seconds");
		return d.toMillis() + " ms";
	}

	private static void logWait(Lease lease, ReleaseContext ctx) {
		if (lease.failedPolls() > 0) {
			log.info("TEA publish lock of release {}: waited {} ms", ctx.label(), lease.waitedMillis());
		}
	}

	/** The release and its component, loaded and checked (step 1). */
	record ReleaseContext(ReleaseData rd, ComponentData cd) {
		String label() {
			return cd.getName() + " " + rd.getVersion() + " (" + rd.getUuid() + ")";
		}
	}

	/** The component name and version of a release, safe for one log line (FDAW-72 3.2 item 6). */
	private static String names(ReleaseContext ctx) {
		return LogSafe.text(ctx.cd().getName() + " " + ctx.rd().getVersion());
	}

	/** The preview's step 1, a read outside any act: the release and its component as the reads answer them. */
	ReleaseContext loadRelease(UUID release) throws TeaPublishRefusedException {
		ReleaseData rd = null == release ? null : sharedReleaseService.getReleaseData(release).orElse(null);
		ComponentData cd = null == rd ? null : getComponentService.getComponentData(rd.getComponent()).orElse(null);
		return contextOf(release, rd, cd);
	}

	/** Step 1 on the rows {@code readFresh} refreshed under the lease: the act judges these, never an earlier read. */
	ReleaseContext contextOf(UUID release, HeadAndRelease fresh) throws TeaPublishRefusedException {
		return contextOf(release, ReleaseData.dataFromRecord(fresh.release()),
				ComponentData.dataFromRecord(fresh.component()));
	}

	/** Step 1 on a release and its component already read: neither archived (T-10 point 6). */
	ReleaseContext contextOf(UUID release, ReleaseData rd, ComponentData cd) throws TeaPublishRefusedException {
		if (null == rd) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.RELEASE_NOT_FOUND, release,
					"Release " + release + " not found");
		}
		if (null == cd) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.RELEASE_NOT_FOUND, release,
					"Component " + rd.getComponent() + " of release " + rd.getVersion() + " (" + release + ") not found");
		}
		ReleaseContext ctx = new ReleaseContext(rd, cd);
		if (ReleaseStatus.ARCHIVED == rd.getStatus()) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.RELEASE_ARCHIVED, release,
					"Release " + ctx.label() + " is archived and cannot be published on TEA");
		}
		if (StatusEnum.ARCHIVED == cd.getStatus()) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.COMPONENT_ARCHIVED, release,
					"Component " + cd.getName() + " of release " + ctx.label()
							+ " is archived; its releases can only be hidden from TEA");
		}
		return ctx;
	}

	private static void checkMode(TeaPublishMode mode, Optional<TeaPublicationData> head, ReleaseContext ctx)
			throws TeaPublishRefusedException {
		boolean published = head.isPresent() && TeaPublicationState.PUBLISHED == head.get().getState();
		if (TeaPublishMode.PUBLISH == mode && published) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.ALREADY_PUBLISHED, ctx.rd().getUuid(),
					"Release " + ctx.label() + " is already published on TEA (collection version "
							+ head.get().getLatestVersion() + "); re-publish it instead");
		}
		if (TeaPublishMode.REPUBLISH == mode && head.isEmpty()) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.NOT_PUBLISHED, ctx.rd().getUuid(),
					"Release " + ctx.label() + " is not published on TEA; publish it first");
		}
	}

	/** Step 3: a CONFLICT at publish time is refused, never resolved through a recorded row. */
	private static void checkProfile(TeaResolvedProfile resolved, ReleaseContext ctx) throws TeaPublishRefusedException {
		if (TeaResolutionStatus.CONFLICT == resolved.status() || null == resolved.profile()) {
			String names = resolved.conflictingPerspectives().stream().map(TeaPerspectiveRef::name)
					.collect(Collectors.joining(", "));
			throw new TeaPublishRefusedException(TeaPublishRefusal.PROFILE_CONFLICT, ctx.rd().getUuid(),
					"Release " + ctx.label() + " cannot be published on TEA: its component resolves to the TEA "
							+ "profiles of several perspectives (" + names + "); give the component its own profile");
		}
		if (publishingDisabled(resolved)) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.PUBLISHING_DISABLED, ctx.rd().getUuid(),
					"Release " + ctx.label() + " cannot be published on TEA: publishing is DISABLED by the "
							+ sourceLabel(resolved) + " TEA profile");
		}
	}

	/**
	 * Whether a resolution says the component does not publish on TEA: RESOLVED with publishing
	 * DISABLED, which covers the built-in DEFAULT an organization has before it saves a profile.
	 * The one predicate the publish gate above and part 6's pre-filter
	 * (TeaOutputEventService.request, task TEA-7) apply, so the two never drift. A CONFLICT is
	 * not this answer: the gate refuses it as PROFILE_CONFLICT.
	 */
	public static boolean publishingDisabled(TeaResolvedProfile resolved) {
		return null != resolved && TeaResolutionStatus.RESOLVED == resolved.status() && null != resolved.profile()
				&& TeaPublishing.DISABLED == resolved.profile().getPublishing();
	}

	private static String sourceLabel(TeaResolvedProfile resolved) {
		String s = switch (resolved.source()) {
			case COMPONENT -> "component";
			case FOLLOWED_PERSPECTIVE -> "followed perspective";
			case PERSPECTIVE -> "perspective";
			case ORGANIZATION -> "organization";
			case DEFAULT -> "built-in default";
		};
		return null == resolved.sourceObject() ? s : s + " " + resolved.sourceObject();
	}

	/**
	 * The SBOM profile names a publish under {@code profile} consumes (task TEA-28): the row's list in
	 * order, duplicates dropped after the first, {@code ["default"]} for a row without names (the
	 * TEA-27 null guard); empty for no row.
	 */
	static List<String> profileNamesOf(TeaProfileData profile) {
		if (null == profile) return List.of();
		List<String> names = profile.getProfiles();
		if (null == names || names.isEmpty()) return List.of(SbomProfileData.DEFAULT_NAME);
		return List.copyOf(new LinkedHashSet<>(names.stream().filter(Objects::nonNull).toList()));
	}

	/**
	 * The recipes a publish of {@code ctx} is shaped by (task TEA-28): one per name of the resolved TEA
	 * settings, in list order, each resolved by {@link #resolveRecipe}. The first name that does not
	 * resolve refuses the whole act; nothing is minted, generated or uploaded for any name. A cascade
	 * child's own names go through the same call (3.4 step 1), so its refusal is its direct publish's.
	 */
	List<TeaNamedRecipe> recipesFor(ReleaseContext ctx, TeaResolvedProfile resolved) throws TeaPublishRefusedException {
		List<TeaNamedRecipe> out = new ArrayList<>();
		for (String name : profileNamesOf(resolved.profile())) {
			out.add(new TeaNamedRecipe(name, resolveRecipe(ctx, resolved, name)));
		}
		return out;
	}

	/**
	 * {@link #recipesFor}, then the device package's SBOM profile name when the hook answers one the TEA settings
	 * do not list (FDAW-35 3.3, REQ-13), resolved as the package composer resolves it. A package name that does
	 * not resolve is dropped with one WARN and its {@code PACKAGE_PROFILE_SBOM} line added to {@code skipped};
	 * the publish goes on. With no hook (CE, hand-built rigs) the answer is {@code recipesFor}'s.
	 */
	List<TeaNamedRecipe> recipesWithPackageProfile(ReleaseContext ctx, TeaResolvedProfile resolved,
			List<TeaGeneratedDocumentOutcome> skipped) throws TeaPublishRefusedException {
		List<TeaNamedRecipe> out = recipesFor(ctx, resolved);
		TeaExtraDocumentHook extra = extraDocumentHook();
		if (null == extra) return out;
		List<TeaGeneratedDocumentOutcome> dropped = new ArrayList<>();
		Optional<TeaNamedRecipe> appended = packageProfileRecipe(ctx, resolved, extra, dropped);
		for (TeaGeneratedDocumentOutcome d : dropped) {
			log.warn("TEA publication of release {}: package profile {} not published: {}", ctx.label(), d.profileName(),
					d.detail());
		}
		skipped.addAll(dropped);
		if (appended.isEmpty()) return out;
		List<TeaNamedRecipe> withPackage = new ArrayList<>(out);
		withPackage.add(appended.get());
		return withPackage;
	}

	/**
	 * The device package's name and recipe when {@code extra} answers a name the TEA settings do not list and it
	 * resolves; empty otherwise, with the dropped name's line added to {@code dropped}. Logs nothing: the publish
	 * logs the drop, the preview reads only the name.
	 */
	private Optional<TeaNamedRecipe> packageProfileRecipe(ReleaseContext ctx, TeaResolvedProfile resolved,
			TeaExtraDocumentHook extra, List<TeaGeneratedDocumentOutcome> dropped) {
		Optional<TeaPackageProfile> p = extra.regulatoryPackageProfile(ctx.rd(), ctx.cd());
		if (p.isEmpty() || StringUtils.isBlank(p.get().name())
				|| profileNamesOf(null == resolved ? null : resolved.profile()).contains(p.get().name())) {
			return Optional.empty();
		}
		SbomProfileData recipe = resolvePackageRecipe(ctx, p.get(), dropped);
		return null == recipe ? Optional.empty() : Optional.of(new TeaNamedRecipe(p.get().name(), recipe));
	}

	/**
	 * The appended package name's recipe (FDAW-35 3.3, round 2): resolved at the component with the package
	 * settings' preferred perspective and no recorded row, the call the package composer makes for the same name;
	 * null when dropped, with its fixed-text outcome added to {@code skipped}.
	 */
	private SbomProfileData resolvePackageRecipe(ReleaseContext ctx, TeaPackageProfile p,
			List<TeaGeneratedDocumentOutcome> skipped) {
		String name = p.name();
		SbomProfileResolution r = sbomProfileResolver.resolveForComponent(ctx.cd(), name, null, p.perspective());
		String text = null;
		if (null != r && ScopedResolutionStatus.CONFLICT == r.status()) {
			String perspectives = r.conflictingPerspectives().stream().map(TeaPerspectiveRef::name)
					.collect(Collectors.joining(", "));
			text = "SBOM profile " + name + ", named by the FDA_PREMARKET package settings, resolves to a conflict "
					+ "between perspectives " + perspectives + " for component " + ctx.cd().getName();
		} else if (null == r || ScopedResolutionStatus.RESOLVED != r.status() || null == r.profile()) {
			text = "SBOM profile " + name + ", named by the FDA_PREMARKET package settings, does not resolve for "
					+ "component " + ctx.cd().getName();
		}
		if (null != text) {
			skipped.add(new TeaGeneratedDocumentOutcome(TeaGeneratedDocumentKind.PACKAGE_PROFILE_SBOM, name,
					TeaGeneratedDocumentStatus.SKIPPED, text));
			return null;
		}
		return r.profile();
	}

	/**
	 * The recipe of one name (task TEA-27's per-name body): the SBOM profile {@code name}, resolved at
	 * the publishing component with the perspective the settings resolved from preferred among
	 * conflicting rows (F-1) and no recorded row. NOT_FOUND refuses PROFILE_NOT_FOUND and CONFLICT
	 * refuses PROFILE_CONFLICT, each naming the profile; nothing is written either way.
	 */
	SbomProfileData resolveRecipe(ReleaseContext ctx, TeaResolvedProfile resolved, String name)
			throws TeaPublishRefusedException {
		SbomProfileResolution r = sbomProfileResolver.resolveForComponent(ctx.cd(), name, null,
				settingsPerspectiveOf(resolved));
		if (ScopedResolutionStatus.CONFLICT == r.status()) {
			String perspectives = r.conflictingPerspectives().stream().map(TeaPerspectiveRef::name)
					.collect(Collectors.joining(", "));
			throw new TeaPublishRefusedException(TeaPublishRefusal.PROFILE_CONFLICT, ctx.rd().getUuid(),
					"Release " + ctx.label() + " cannot be published on TEA: SBOM profile " + name + " resolves to a "
							+ "conflict between perspectives " + perspectives + " for component " + ctx.cd().getName()
							+ "; define it on the component or follow one perspective for it");
		}
		if (ScopedResolutionStatus.RESOLVED != r.status() || null == r.profile()) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.PROFILE_NOT_FOUND, ctx.rd().getUuid(),
					"Release " + ctx.label() + " cannot be published on TEA: SBOM profile " + name + ", named by the "
							+ sourceLabel(resolved) + " TEA publishing settings, does not resolve for component "
							+ ctx.cd().getName());
		}
		return r.profile();
	}

	/**
	 * The perspective the TEA settings resolved from, the tie-break among conflicting SBOM profile rows
	 * (task TEA-27, D11): the followed or the one candidate perspective; null for COMPONENT,
	 * ORGANIZATION and DEFAULT.
	 */
	static UUID settingsPerspectiveOf(TeaResolvedProfile resolved) {
		if (null == resolved || null == resolved.source()) return null;
		return switch (resolved.source()) {
			case FOLLOWED_PERSPECTIVE, PERSPECTIVE -> resolved.sourceObject();
			case COMPONENT, ORGANIZATION, DEFAULT -> null;
		};
	}

	/** Step 4: DRAFT and below always refused, then the profile's minimum. */
	private static void checkLifecycle(ReleaseContext ctx, TeaProfileData profile) throws TeaPublishRefusedException {
		checkLifecycle(ctx, null == profile ? null : profile.getMinimumLifecycle());
	}

	/** Step 4 against an explicit minimum: the cascade passes the stricter of two profiles' (3.7 step g). */
	private static void checkLifecycle(ReleaseContext ctx, ReleaseLifecycle min) throws TeaPublishRefusedException {
		ReleaseLifecycle lc = ctx.rd().getLifecycle();
		if (ReleaseLifecycle.maturity(lc) < ReleaseLifecycle.maturity(ReleaseLifecycle.ASSEMBLED)) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.LIFECYCLE_TOO_LOW, ctx.rd().getUuid(),
					"Release " + ctx.label() + " is " + lc + "; a release is published on TEA from ASSEMBLED on"
							+ (null == min ? "" : " (the TEA profile's minimum lifecycle is " + min + ")"));
		}
		if (null != min && ReleaseLifecycle.maturity(lc) < ReleaseLifecycle.maturity(min)) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.LIFECYCLE_TOO_LOW, ctx.rd().getUuid(),
					"Release " + ctx.label() + " is " + lc + "; the TEA profile's minimum lifecycle is " + min);
		}
	}

	/**
	 * What one publish of one release did. {@code changed} is false for UNCHANGED with no state change;
	 * {@code withoutAggregate} names the SBOM profile names the act left out under PUBLISH_WITHOUT_AGGREGATE (task
	 * TPF-257), on every path, UNCHANGED included.
	 */
	record Act(TeaPublicationData publication, TeaPublishedCollectionData collection, TeaPublishOutcome outcome,
			List<TeaRideAlongOutcome> rideAlongs, boolean changed, List<TeaGeneratedDocumentOutcome> documents,
			List<String> withoutAggregate) {

		/** An act with no generated document yet and no name left out. */
		Act(TeaPublicationData publication, TeaPublishedCollectionData collection, TeaPublishOutcome outcome,
				List<TeaRideAlongOutcome> rideAlongs, boolean changed) {
			this(publication, collection, outcome, rideAlongs, changed, List.of(), List.of());
		}

		/** An act with no generated document yet: the commit builds it, {@code publishCore} adds them. */
		Act(TeaPublicationData publication, TeaPublishedCollectionData collection, TeaPublishOutcome outcome,
				List<TeaRideAlongOutcome> rideAlongs, boolean changed, List<String> withoutAggregate) {
			this(publication, collection, outcome, rideAlongs, changed, List.of(), withoutAggregate);
		}

		/** The act with the documents {@code publishCore} generated; the names left out stay (task TPF-257). */
		Act withDocuments(List<TeaGeneratedDocumentOutcome> generated) {
			return new Act(publication, collection, outcome, rideAlongs, changed, generated, withoutAggregate);
		}
	}

	/** One name's generated document (3.3 step 1); the release SBOM identity digests it. */
	private record NamedDocument(TeaNamedRecipe recipe, JsonNode document) {}

	/**
	 * Steps 5 (component id excepted) to 11 for one release under {@code resolved}, under the
	 * release's lease {@code held}, on the head and release {@code readFresh} returned. Each name of
	 * {@code recipes}, which the caller resolved (task TEA-28: the publishing component's, or the top
	 * product's capped per child for a cascade child), is one named aggregate; ride-alongs, TEI and the
	 * recorded row stay on {@code resolved}. Every document is generated before any upload (D11). Under
	 * {@code noSbom} PUBLISH_WITHOUT_AGGREGATE a name whose merge finds no SBOM is left out of the act (task
	 * TPF-257, {@link #publishesWithoutAggregate}); every other refusal still refuses the whole act.
	 */
	private Act publishCore(Lease held, ReleaseContext ctx, Optional<TeaPublicationData> head,
			TeaResolvedProfile resolved, List<TeaNamedRecipe> recipes, UUID cascadeOf, String comment,
			TeaNoSbomPolicy noSbom, WhoUpdated wu) throws TeaPublishRefusedException, RelizaException {
		TeaProfileData profile = resolved.profile();
		ReleaseData rd = ctx.rd();
		// 6. 1: every name's content, before any upload; a merge that fails refuses with nothing uploaded
		List<NamedDocument> documents = new ArrayList<>();
		List<String> withoutAggregate = new ArrayList<>();
		for (TeaNamedRecipe nr : recipes) {
			JsonNode merged;
			try {
				merged = generate(ctx, mergeRequestOf(nr.recipe()), wu);
			} catch (TeaPublishRefusedException e) {
				if (!publishesWithoutAggregate(noSbom, e.reason())) throw e;
				// TPF-257: no SBOM for this name and the caller accepted that; the other names still generate first
				withoutAggregate.add(nr.name());
				continue;
			}
			JsonNode document = TeaCollectionAssembler.stripRebomProducerLink(merged);
			documents.add(new NamedDocument(nr, document));
		}

		// 2. the publication uuid, chosen before any upload: every uploaded row and the TEI carry it
		UUID publicationUuid = head.map(TeaPublicationData::getUuid).orElseGet(() -> recoveredPublicationUuid(ctx));
		// a statement row this act uploaded first: unbound until the commit, so archived when the act fails
		UUID firstStatementUpload = null;
		try {
			// 7. 3: per name, the release SBOM identity's version of that name's aggregate (FDAW-7 3.4): its
			// rows commit on their own, so a failure later in the act never archives a pinned artifact
			List<TeaPublishedEntry> entries = new ArrayList<>();
			List<TeaAggregateArtifact> aggregates = new ArrayList<>();
			List<ReleaseSbomRef> pins = new ArrayList<>();
			for (NamedDocument nd : documents) {
				ReleaseSbomRef pin = ensureAggregate(held, ctx, nd, publicationUuid, wu);
				entries.add(aggregateEntry(ctx, nd.recipe(), pin, wu));
				aggregates.add(new TeaAggregateArtifact(nd.recipe().name(), pin.artifact(), pin.serial(), pin.version()));
				pins.add(pin);
			}

			// the living VEX of each name, after the aggregates: a failed generation never refuses the act (FDAW-25 3.2)
			List<TeaVexArtifact> vexArtifacts = new ArrayList<>();
			List<TeaGeneratedDocumentOutcome> vexOutcomes = new ArrayList<>();
			if (null != releaseVexService) {
				for (int i = 0; i < documents.size(); i++) {
					vexStep(held, ctx, head, documents.get(i).recipe(), pins.get(i), publicationUuid, entries, vexArtifacts,
							vexOutcomes, wu);
				}
			}

			// the device support statement, after the VEX entries (FDAW-35 3.2): never a refusal, except a kept
			// entry whose collection cannot be read
			UUID statementArtifact = head.map(TeaPublicationData::getDeviceSupportStatementArtifact).orElse(null);
			List<TeaGeneratedDocumentOutcome> generated = new ArrayList<>(vexOutcomes);
			TeaExtraDocumentHook extra = extraDocumentHook();
			if (null != extra) {
				StatementStep step = statementStep(ctx, head, extra, publicationUuid, entries, wu);
				statementArtifact = step.artifact();
				firstStatementUpload = step.firstUpload();
				if (null != step.outcome()) generated.add(step.outcome());
			}

			// 8. 4: ride-alongs, after the aggregates and the VEX entries
			List<TeaRideAlongOutcome> outcomes = new ArrayList<>();
			entries.addAll(rideAlongs(ctx, profile, outcomes, wu));

			// 9 to 10. classify and commit under the release's lease
			String tei = TeaTei.UUID == profile.getTei() && StringUtils.isNotEmpty(profile.getTeiDomain())
					? "tei://" + profile.getTeiDomain() + "/uuid/" + publicationUuid : null;
			Commit commit = new Commit(rd.getUuid(), rd.getOrg(), ctx.cd().getUuid(), ctx.cd().getType(),
					publicationUuid, resolved, cascadeOf, aggregates, vexArtifacts, tei, entries, comment, withoutAggregate,
					wu, statementArtifact);
			Act act = proxy().commitPublication(held, commit, outcomes).withDocuments(generated);
			if (!withoutAggregate.isEmpty()) {
				log.info("TEA publication of release {}: published with no aggregate SBOM for {}: the release has no SBOM "
						+ "and the publish accepted that ({})", ctx.label(), withoutAggregate, act.outcome());
			}
			return act;
		} catch (TeaPublishRefusedException e) {
			archiveUnboundStatement(firstStatementUpload, ctx, wu);
			throw e;
		} catch (RelizaException | RuntimeException e) {
			archiveUnboundStatement(firstStatementUpload, ctx, wu);
			log.error("TEA publication of release {}: the act failed after the aggregate was stored", ctx.label(), e);
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, rd.getUuid(), "Release "
					+ ctx.label() + ": " + (e instanceof RelizaException
							? "publishing on TEA failed: " + e.getMessage() : PUBLISH_FAULT_DETAIL));
		}
	}

	/**
	 * The publication uuid of a release with no head (3.3 step 2, D16): the {@code teaPublication} system
	 * tag of the first bound row carrying the system tag {@code teaAggregate=true}, used only when it is
	 * free or this release's own (no head row under it and no stored version of another release or
	 * organization), else a fresh uuid with one WARN; a fresh uuid when no such row exists. A free uuid
	 * whose stored versions are this release's own is the heal of a head that went missing.
	 */
	private UUID recoveredPublicationUuid(ReleaseContext ctx) {
		ReleaseData rd = ctx.rd();
		Optional<ArtifactData> bound = syntheticArtifactService.findByTags(rd,
				Map.of(CommonVariables.TEA_AGGREGATE_TAG_KEY, "true"));
		if (bound.isEmpty()) return UUID.randomUUID();
		Optional<String> tag = systemTagValue(bound.get(), CommonVariables.TEA_PUBLICATION_TAG_KEY);
		if (tag.isEmpty()) return UUID.randomUUID();
		UUID recovered;
		try {
			recovered = UUID.fromString(tag.get());
		} catch (IllegalArgumentException e) {
			log.error("TEA publication of release {}: the publication tag of aggregate {} is not a uuid; a fresh "
					+ "publication uuid is used", ctx.label(), bound.get().getUuid(), e);
			return UUID.randomUUID();
		}
		if (publicationUuidIsFreeOrOwn(recovered, rd.getOrg(), rd.getUuid())) return recovered;
		UUID fresh = UUID.randomUUID();
		log.warn("TEA publication of release {}: aggregate {} names publication uuid {}, which is held by another "
				+ "release; publishing under a fresh publication uuid {}", ctx.label(), bound.get().getUuid(), recovered,
				fresh);
		return fresh;
	}

	/** No head row under {@code uuid} and no stored version under it of another organization or release (D16). */
	private boolean publicationUuidIsFreeOrOwn(UUID uuid, UUID org, UUID release) {
		return publicationRepository.findById(uuid).isEmpty() && collectionRepository.countForeign(uuid, org, release) == 0;
	}

	/**
	 * The two-part gate of task TPF-257: a name's refusal is tolerated, and the name left out of the act, only when
	 * the caller's policy is PUBLISH_WITHOUT_AGGREGATE and the merge found no SBOM (NO_SBOM_ARTIFACTS). Any other
	 * pair, CHILD_MERGE_FAILED and GENERATION_FAILED under either policy included, refuses the act as before.
	 * Compared on the two enum values, never on a message.
	 */
	static boolean publishesWithoutAggregate(TeaNoSbomPolicy policy, TeaPublishRefusal reason) {
		return TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE == policy && TeaPublishRefusal.NO_SBOM_ARTIFACTS == reason;
	}

	/**
	 * The merge request of a recipe: the four adapters, the three keep switches (FDAW-19), the structure,
	 * the two metadata switches and the profile name, which selects the release SBOM head whose hash
	 * justifications are injected (FDAW-14 3.5).
	 */
	public static PublicationMergeRequest mergeRequestOf(SbomProfileData recipe) {
		return new PublicationMergeRequest(recipe.belongsToFilter(), recipe.tldOnly(), recipe.ignoreDev(),
				recipe.keepExcludedScope(), recipe.keepPersonalData(), recipe.keepLocalPaths(),
				recipe.getStructure(), recipe.excludeCoverageTypes(),
				ExportMetadataOptions.fromCallerInput(SbomSupportMetadata.INCLUDE == recipe.getSupportMetadata(),
						SbomInternalMetadata.INCLUDE == recipe.getInternalMetadata()),
				recipe.getName());
	}

	private JsonNode generate(ReleaseContext ctx, PublicationMergeRequest mr, WhoUpdated wu)
			throws TeaPublishRefusedException {
		JsonNode document;
		try {
			document = releaseService.generateMergedBomForPublication(ctx.rd(), mr, wu);
		} catch (MergedSbomUnavailableException e) {
			TeaPublishRefusal r = switch (e.reason()) {
				case NO_SBOM_ARTIFACTS -> TeaPublishRefusal.NO_SBOM_ARTIFACTS;
				case CHILD_MERGE_FAILED -> TeaPublishRefusal.CHILD_MERGE_FAILED;
			};
			throw new TeaPublishRefusedException(r, ctx.rd().getUuid(), e.getMessage(), e.children());
		} catch (RelizaException e) {
			log.error("TEA publication of release {}: generating the aggregate failed", ctx.label(), e);
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, ctx.rd().getUuid(),
					"Release " + ctx.label() + ": generating the TEA aggregate failed: " + e.getMessage());
		}
		// FDAW-385 3.5: a marked document could list components classified Dev; nothing is uploaded yet, the seam has
		// logged the cause, and the next publish generates anew
		if (OverlayClassificationExclusion.isUnavailable(document)) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, ctx.rd().getUuid(),
					"Release " + ctx.label() + ": generating the TEA aggregate failed: " + CLASSIFICATION_UNAVAILABLE_TEXT);
		}
		return document;
	}

	/**
	 * Step 7, the upload half (FDAW-7 3.4): the release SBOM identity of (release, profile name) under the
	 * act's lease, as the TEA writer with this publication's uuid and the recipe. Equal content reuses the
	 * identity's latest version and uploads nothing; otherwise a new revision goes up under the identity's
	 * serial with the version plus one, read back by the identity service. Uploaded only: the commit binds it.
	 */
	private ReleaseSbomRef ensureAggregate(Lease held, ReleaseContext ctx, NamedDocument nd, UUID publicationUuid,
			WhoUpdated wu) throws TeaPublishRefusedException {
		String profileName = nd.recipe().name();
		try {
			return releaseSbomService.ensureVersion(ctx.rd(), profileName, nd.document(), held,
					ReleaseSbomWriter.tea(publicationUuid, nd.recipe().recipe()), wu).pin();
		} catch (RelizaException e) {
			log.error("TEA publication of release {}: storing the aggregate {} failed", ctx.label(), profileName, e);
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, ctx.rd().getUuid(),
					"Release " + ctx.label() + ": storing the TEA aggregate " + profileName + " failed: "
							+ e.getMessage());
		}
	}

	/**
	 * Step 7, the entry half: one named aggregate's entry from the pin's stored row (task TEA-28, 3.3
	 * step 3), named after the profile (D3) and recording the profile it was shaped by.
	 */
	private TeaPublishedEntry aggregateEntry(ReleaseContext ctx, TeaNamedRecipe named, ReleaseSbomRef pin,
			WhoUpdated wu) throws TeaPublishRefusedException, RelizaException {
		UUID release = ctx.rd().getUuid();
		String profileName = named.name();
		ArtifactData stored = artifactService.getArtifactData(pin.artifact()).orElseThrow(
				() -> new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, release, "Release "
						+ ctx.label() + ": the TEA aggregate " + pin.artifact() + " cannot be read back"));
		Optional<String> sha = digestOf(stored, DigestScope.AS_UPLOADED);
		if (sha.isEmpty()) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, release,
					"Release " + ctx.label() + ": the TEA aggregate " + stored.getUuid()
							+ " has no retained upload digest, so its bytes cannot be served as published");
		}
		// the revision is the identity's version, which the identity service read back from the stored row
		int revision = pin.version();
		UUID teaUuid = null != stored.getTeaUuid() ? stored.getTeaUuid() : artifactService.ensureTeaUuid(stored.getUuid(), wu);
		List<TeaChecksumDocument> checksums = List.of(new TeaChecksumDocument(TeaChecksumType.SHA_256,
				sha.get().toLowerCase()));
		// D3: the TEA name is the bare profile name; a revision an earlier version froze is carried verbatim
		TeaArtifactDocument frozen = new TeaArtifactDocument(teaUuid, revision, profileName, TeaArtifactType.BOM,
				instantOf(stored.getUpdatedDate()), List.of(new TeaArtifactFormatDocument(CYCLONEDX_JSON_MEDIA_TYPE, null,
						null, null, checksums)));
		SbomProfileData recipe = named.recipe();
		return new TeaPublishedEntry(stored.getUuid(), teaUuid, revision, TeaArtifactOrigin.SYNTHETIC,
				TeaArtifactType.BOM, profileName, CYCLONEDX_JSON_MEDIA_TYPE, checksums, null, null, null, frozen,
				profileName, null == recipe ? null : recipe.getUuid(), null == recipe ? null : recipe.getRevision());
	}

	/**
	 * One name's living VEX (FDAW-25 3.2): the identity's version for the release SBOM pin, its entry, its
	 * pin for the head and its outcome. Uploaded only: the commit binds it. A generation or upload that
	 * fails is a skip, never a refusal: with a VEX pinned on the head the entry is rebuilt from that pin, so
	 * the collection keeps it (KEPT); with none no entry is added and nothing is removed (SKIPPED).
	 *
	 * @throws TeaPublishRefusedException GENERATION_FAILED when the pin of a KEPT entry cannot be read back:
	 *     dropping the entry is the accident REQ-14 forbids, and serving it would name bytes the surface may
	 *     not return (FDAW-34 3.16). The message is fixed text: an automatic act writes it into a release event.
	 */
	private void vexStep(Lease held, ReleaseContext ctx, Optional<TeaPublicationData> head, TeaNamedRecipe named,
			ReleaseSbomRef pin, UUID publicationUuid, List<TeaPublishedEntry> entries, List<TeaVexArtifact> vexArtifacts,
			List<TeaGeneratedDocumentOutcome> outcomes, WhoUpdated wu) throws TeaPublishRefusedException {
		String name = named.name();
		String detail;
		try {
			ReleaseVexService.EnsureOutcome o = releaseVexService.ensureVersion(ctx.rd(), name, pin, publicationUuid, held, wu);
			if (!o.skipped()) {
				ReleaseVexRef v = o.pin();
				entries.add(vexEntry(ctx, named, v.serial(), v.version(), wu));
				vexArtifacts.add(new TeaVexArtifact(name, v.artifact(), v.serial(), v.version(), v.sbomSerial(), v.sbomVersion()));
				outcomes.add(new TeaGeneratedDocumentOutcome(TeaGeneratedDocumentKind.VEX, name,
						o.created() ? TeaGeneratedDocumentStatus.PUBLISHED : TeaGeneratedDocumentStatus.UNCHANGED, null));
				return;
			}
			detail = o.skipDetail();
		} catch (RelizaException | RuntimeException e) {
			if (ReleaseVexService.isFault(e)) {
				log.error("TEA publication of release {} ({}): the VEX step of profile {} failed", names(ctx),
						ctx.rd().getUuid(), LogSafe.text(name), e);
			}
			detail = ReleaseVexService.detailOf(e);
		}
		log.warn("TEA publication of release {}: VEX for profile {} not generated: {}", ctx.label(), name, detail);
		Optional<TeaVexArtifact> pinned = head.stream().flatMap(h -> h.getVexArtifacts().stream())
				.filter(a -> name.equals(a.profileName())).findFirst();
		if (pinned.isEmpty()) {
			outcomes.add(new TeaGeneratedDocumentOutcome(TeaGeneratedDocumentKind.VEX, name,
					TeaGeneratedDocumentStatus.SKIPPED, detail));
			return;
		}
		TeaVexArtifact kept = pinned.get();
		try {
			entries.add(vexEntry(ctx, named, kept.serial(), kept.version(), wu));
		} catch (RelizaException | RuntimeException e) {
			log.error("TEA publication of release {}: the kept VEX {} of profile {} cannot be read back", ctx.label(),
					kept.artifact(), name, e);
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, ctx.rd().getUuid(), "Release "
					+ ctx.label() + ": the TEA VEX kept for profile " + name + " (artifact " + kept.artifact() + ", version "
					+ kept.version() + ") cannot be read back");
		}
		vexArtifacts.add(kept);
		outcomes.add(new TeaGeneratedDocumentOutcome(TeaGeneratedDocumentKind.VEX, name,
				TeaGeneratedDocumentStatus.KEPT, detail));
		log.info("TEA publication of release {}: VEX for profile {} kept at version {} after a skip", ctx.label(), name,
				kept.version());
	}

	/**
	 * One name's VEX entry from the version row, as {@link #aggregateEntry} builds the SBOM's from its pin: the
	 * revision is the VEX version, and the checksum and date are that version's. The artifact row can be ahead
	 * of a pin after a failed attempt, so it gives only the TEA uuid. The entry records the profile it describes.
	 */
	private TeaPublishedEntry vexEntry(ReleaseContext ctx, TeaNamedRecipe named, UUID serial, int revision, WhoUpdated wu)
			throws RelizaException {
		ReleaseVexVersionData version = releaseVexService.versionOf(serial, revision).orElseThrow(() -> new RelizaException(
				"Release " + ctx.label() + ": the TEA VEX " + serial + " has no version " + revision));
		ArtifactData stored = artifactService.getArtifactData(version.getArtifact()).orElseThrow(() -> new RelizaException(
				"Release " + ctx.label() + ": the TEA VEX " + version.getArtifact() + " cannot be read back"));
		UUID teaUuid = null != stored.getTeaUuid() ? stored.getTeaUuid() : artifactService.ensureTeaUuid(stored.getUuid(), wu);
		List<TeaChecksumDocument> checksums = List.of(new TeaChecksumDocument(TeaChecksumType.SHA_256,
				version.getSha256().toLowerCase()));
		String entryName = named.name() + " VEX";
		TeaArtifactDocument frozen = new TeaArtifactDocument(teaUuid, revision, entryName, TeaArtifactType.VULNERABILITIES,
				instantOf(version.getCreatedDate()), List.of(new TeaArtifactFormatDocument(CYCLONEDX_JSON_MEDIA_TYPE, null,
						null, null, checksums)));
		SbomProfileData recipe = named.recipe();
		return new TeaPublishedEntry(stored.getUuid(), teaUuid, revision, TeaArtifactOrigin.SYNTHETIC,
				TeaArtifactType.VULNERABILITIES, entryName, CYCLONEDX_JSON_MEDIA_TYPE, checksums, null, null, null, frozen,
				named.name(), null == recipe ? null : recipe.getUuid(), null == recipe ? null : recipe.getRevision());
	}

	/** The fixed detail of an empty answer that removes a served statement (FDAW-35 3.1 item 1). */
	static final String NOT_A_DEVICE = "NOT_A_DEVICE";

	/**
	 * What the statement step decided: the row the head records ({@code artifact}), the act's line or null, and a
	 * row this act uploaded first, unbound until the commit ({@code firstUpload}, else null).
	 */
	private record StatementStep(UUID artifact, TeaGeneratedDocumentOutcome outcome, UUID firstUpload) {}

	/**
	 * The device support statement of one act (FDAW-35 3.2, REQ-3, REQ-14): the hook's answer, uploaded as a new
	 * revision of the release's {@code teaDeviceStatement} row only when its content digest differs from what the
	 * latest collection serves, and its entry added after the VEX entries. A skip never refuses the act: TRANSIENT
	 * keeps the served entry (KEPT), WITHDRAWN removes it, an empty answer (not a device) removes it with a line
	 * only when one was served.
	 *
	 * @throws TeaPublishRefusedException GENERATION_FAILED, with fixed text, when a TRANSIENT skip must keep the
	 *     served entry and the collection that holds it cannot be read
	 */
	private StatementStep statementStep(ReleaseContext ctx, Optional<TeaPublicationData> head, TeaExtraDocumentHook extra,
			UUID publicationUuid, List<TeaPublishedEntry> entries, WhoUpdated wu) throws TeaPublishRefusedException {
		ReleaseData rd = ctx.rd();
		Optional<TeaExtraDocument> answer;
		try {
			answer = extra.deviceSupportStatement(rd, ctx.cd(), ctx.label(), Instant.now());
		} catch (RuntimeException e) {
			log.error("TEA publication of release {} ({}): the device support statement hook failed", names(ctx),
					rd.getUuid(), e);
			answer = Optional.of(TeaExtraDocument.skip(TeaSkipKind.TRANSIENT, ReleaseVexService.detailOf(e)));
		}
		UUID headRow = head.map(TeaPublicationData::getDeviceSupportStatementArtifact).orElse(null);
		// what the latest collection serves for the head's row, read once on the fresh head
		Optional<TeaPublishedEntry> served = Optional.empty();
		boolean servedUnreadable = false;
		if (null != headRow) {
			try {
				served = getCollection(head.get().getUuid(), head.get().getLatestVersion()).stream()
						.flatMap(c -> c.getEntries().stream()).filter(e -> headRow.equals(e.artifact())).findFirst();
			} catch (RuntimeException e) {
				log.error("TEA publication of release {}: the collection serving the device support statement {} "
						+ "cannot be read", ctx.label(), headRow, e);
				servedUnreadable = true;
			}
		}

		if (answer.isEmpty()) {
			if (served.isEmpty()) return new StatementStep(headRow, null, null);
			log.info("TEA publication of release {}: device support statement skipped: {}", ctx.label(), NOT_A_DEVICE);
			return new StatementStep(headRow, statementLine(TeaGeneratedDocumentStatus.SKIPPED, NOT_A_DEVICE), null);
		}
		TeaExtraDocument doc = answer.get();
		TeaSkipKind kind = doc.skipKind();
		String detail = doc.skipDetail();
		if (!doc.skipped()) {
			ArtifactData existing = syntheticArtifactService.findByTags(rd,
					Map.of(CommonVariables.TEA_DEVICE_STATEMENT_TAG_KEY, "true")).orElse(null);
			// reuse: the stored row holds this digest at the revision the latest collection serves
			if (null != existing && served.isPresent() && existing.getUuid().equals(served.get().artifact())
					&& Objects.equals(doc.contentDigest(),
							systemTagValue(existing, CommonVariables.TEA_CONTENT_DIGEST_TAG_KEY).orElse(null))
					&& parseRevision(existing.getVersion()).orElse(-1) == served.get().revision()) {
				entries.add(served.get());
				return new StatementStep(existing.getUuid(), statementLine(TeaGeneratedDocumentStatus.UNCHANGED, null),
						null);
			}
			Uploaded up = uploadStatement(ctx, doc, existing, publicationUuid, wu);
			if (null != up.entry()) {
				entries.add(up.entry());
				return new StatementStep(up.entry().artifact(), statementLine(TeaGeneratedDocumentStatus.PUBLISHED, null),
						null == existing ? up.entry().artifact() : null);
			}
			kind = TeaSkipKind.TRANSIENT;
			detail = up.failure();
		}

		log.info("TEA publication of release {}: device support statement skipped: {}", ctx.label(), detail);
		if (TeaSkipKind.TRANSIENT == kind && null != headRow) {
			if (servedUnreadable) {
				throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, rd.getUuid(), "Release "
						+ ctx.label() + ": the TEA device support statement kept (artifact " + headRow
						+ ") cannot be read back");
			}
			if (served.isPresent()) {
				entries.add(served.get());
				return new StatementStep(headRow, statementLine(TeaGeneratedDocumentStatus.KEPT, detail), null);
			}
		}
		return new StatementStep(headRow, statementLine(TeaGeneratedDocumentStatus.SKIPPED, detail), null);
	}

	private static TeaGeneratedDocumentOutcome statementLine(TeaGeneratedDocumentStatus status, String detail) {
		return new TeaGeneratedDocumentOutcome(TeaGeneratedDocumentKind.DEVICE_SUPPORT_STATEMENT, null, status, detail);
	}

	/** An upload's entry, or the TRANSIENT detail of a failed one. */
	private record Uploaded(TeaPublishedEntry entry, String failure) {}

	/**
	 * The statement's bytes as the next revision of {@code existing} (or a first row), read back as the VEX's
	 * are (its parsed version and ORIGINAL_FILE sha256 must be what was sent), and its entry. A failed first upload
	 * is archived; a failed in-place bump is not (the row is bound and may be served at an earlier revision).
	 */
	private Uploaded uploadStatement(ReleaseContext ctx, TeaExtraDocument doc, ArtifactData existing,
			UUID publicationUuid, WhoUpdated wu) {
		ReleaseData rd = ctx.rd();
		int version = null == existing ? 1 : parseRevision(existing.getVersion()).orElse(0) + 1;
		String fileName = null != existing && StringUtils.isNotBlank(existing.getDisplayIdentifier())
				? existing.getDisplayIdentifier()
				: ctx.cd().getName() + "-" + rd.getVersion() + "-tea-device-support-statement.html";
		List<TagRecord> tags = List.of(new TagRecord(CommonVariables.TEA_DEVICE_STATEMENT_TAG_KEY, "true", Removable.NO),
				new TagRecord(CommonVariables.TEA_PUBLICATION_TAG_KEY, publicationUuid.toString(), Removable.NO),
				new TagRecord(CommonVariables.TEA_CONTENT_DIGEST_TAG_KEY, doc.contentDigest(), Removable.NO));
		ArtifactDto dto = ArtifactDto.builder().uuid(null == existing ? null : existing.getUuid()).type(ArtifactType.OTHER)
				.displayIdentifier(fileName).version(String.valueOf(version)).storedIn(StoredIn.REARM).tags(tags).build();
		String sha256 = Utils.bytesToHexSha256(doc.bytes());
		UUID written = null;
		try {
			written = syntheticArtifactService.upload(rd.getUuid(), dto, new NamedBytes(doc.bytes(), fileName), null, wu);
			ArtifactData stored = artifactService.getArtifactData(written).orElse(null);
			Optional<String> sha = null == stored ? Optional.empty() : digestOf(stored, DigestScope.ORIGINAL_FILE);
			if (null == stored || parseRevision(stored.getVersion()).orElse(-1) != version || sha.isEmpty()
					|| !sha256.equalsIgnoreCase(sha.get())) {
				if (null == existing) archiveUnboundStatement(written, ctx, wu);
				return new Uploaded(null, "the stored row does not hold version " + version + " of the bytes sent");
			}
			UUID teaUuid = null != stored.getTeaUuid() ? stored.getTeaUuid() : artifactService.ensureTeaUuid(written, wu);
			List<TeaChecksumDocument> checksums = List.of(new TeaChecksumDocument(TeaChecksumType.SHA_256,
					sha.get().toLowerCase()));
			TeaArtifactDocument frozen = new TeaArtifactDocument(teaUuid, version, doc.name(), doc.type(),
					instantOf(stored.getUpdatedDate()), List.of(new TeaArtifactFormatDocument(doc.mediaType(), null, null,
							null, checksums)));
			return new Uploaded(new TeaPublishedEntry(written, teaUuid, version, TeaArtifactOrigin.SYNTHETIC, doc.type(),
					doc.name(), doc.mediaType(), checksums, null, null, null, frozen, null, null, null), null);
		} catch (RelizaException | RuntimeException e) {
			if (null == existing && null != written) archiveUnboundStatement(written, ctx, wu);
			if (ReleaseVexService.isFault(e)) {
				log.error("TEA publication of release {} ({}): uploading the device support statement failed",
						names(ctx), ctx.rd().getUuid(), e);
			}
			return new Uploaded(null, ReleaseVexService.detailOf(e));
		}
	}

	/** Archives a statement row no commit bound (FDAW-35 3.2): invisible to {@code findByTags}, so never reused. */
	private void archiveUnboundStatement(UUID artifact, ReleaseContext ctx, WhoUpdated wu) {
		if (null == artifact) return;
		log.warn("TEA publication of release {}: archiving the unbound device support statement upload {}", ctx.label(),
				artifact);
		try {
			artifactService.archiveArtifact(artifact, wu);
		} catch (RuntimeException e) {
			log.error("TEA publication of release {}: archiving the unbound device support statement upload {} failed",
					ctx.label(), artifact, e);
		}
	}

	/**
	 * Step 8: the release-level inventory per {@code rawArtifacts}, in list order; a skip never fails the publish. An
	 * ingested document the upstream source withholds (TPF-184, design 3.5 c) is left out after the {@code rawArtifacts}
	 * filter and as silently: no outcome row, no TEA id, one INFO line with the count.
	 */
	private List<TeaPublishedEntry> rideAlongs(ReleaseContext ctx, TeaProfileData profile,
			List<TeaRideAlongOutcome> outcomes, WhoUpdated wu) throws RelizaException {
		List<TeaPublishedEntry> out = new ArrayList<>();
		if (null == profile.getRawArtifacts() || TeaProfileData.TeaRawArtifacts.NONE == profile.getRawArtifacts()) {
			return out;
		}
		List<UUID> inventory = ctx.rd().getArtifacts();
		if (null == inventory || inventory.isEmpty()) return out;
		Map<UUID, ArtifactData> byId = new HashMap<>();
		artifactService.getArtifactDataList(inventory).forEach(ad -> byId.put(ad.getUuid(), ad));
		// SAFE-4 3.10.2: each release's own safety view is read once per publish
		Map<UUID, SafetyContextService.ReleaseLevels> levelsByRelease = new HashMap<>();
		Set<UUID> withheld = null == upstreamSnapshotGuard ? Set.of()
				: upstreamSnapshotGuard.withheldFromPublication(ctx.rd().getOrg(), inventory);
		int leftOut = 0;
		for (UUID id : new LinkedHashSet<>(inventory)) {
			ArtifactData ad = byId.get(id);
			if (null == ad) {
				log.warn("TEA publication of release {}: inventory artifact {} not found; not published", ctx.label(), id);
				continue;
			}
			if (!admitsRaw(profile.getRawArtifacts(), ad)) continue;
			if (withheldFromPublication(ad, withheld)) {
				leftOut++;
				continue;
			}
			RideAlong r = rideAlong(ad);
			if (null != r.skip()) {
				log.warn("TEA publication of release {}: artifact {} ({}) not published: {}", ctx.label(), ad.getUuid(),
						ad.getDisplayIdentifier(), r.skip());
				outcomes.add(new TeaRideAlongOutcome(ad.getUuid(), r.skip(), r.detail()));
				continue;
			}
			// SAFE-4 d15: after rideAlong, so the unknown-type check stays first; checks the bytes TEA advertises
			if (ArtifactType.SAFETY_CONTEXT == ad.getType()) {
				SafetyContextPublicationCheck.DocumentReview review = safetyContextPublicationCheck.review(ctx.rd(), ad,
						r.checksums(), levelsByRelease);
				if (!review.publishable()) {
					log.warn("TEA publication of release {}: artifact {} ({}) not published: {}", ctx.label(),
							ad.getUuid(), ad.getDisplayIdentifier(), TeaRideAlongStatus.SKIPPED_SAFETY_NOT_ACCEPTED);
					outcomes.add(new TeaRideAlongOutcome(ad.getUuid(), TeaRideAlongStatus.SKIPPED_SAFETY_NOT_ACCEPTED,
							review.detail()));
					continue;
				}
			}
			UUID teaUuid = null != ad.getTeaUuid() ? ad.getTeaUuid() : artifactService.ensureTeaUuid(ad.getUuid(), wu);
			TeaArtifactType type = TeaTransformerService.transformArtifactTypeToTea(ad.getType());
			String mediaType = mediaTypeOf(ad);
			SignatureRide sig = artifactService.getArtifactSignature(ad).map(s -> signatureRide(ctx, ad, s, outcomes))
					.orElse(SignatureRide.NONE);
			TeaArtifactDocument frozen = new TeaArtifactDocument(teaUuid, r.revision(), ad.getDisplayIdentifier(), type,
					instantOf(ad.getUpdatedDate()), List.of(new TeaArtifactFormatDocument(mediaType, null, r.url(),
							sig.url(), r.checksums())));
			out.add(new TeaPublishedEntry(ad.getUuid(), teaUuid, r.revision(), TeaArtifactOrigin.REAL, type,
					ad.getDisplayIdentifier(), mediaType, r.checksums(), r.url(), sig.artifact(), sig.revision(),
					frozen));
			outcomes.add(new TeaRideAlongOutcome(ad.getUuid(), TeaRideAlongStatus.PUBLISHED, null));
		}
		if (leftOut > 0) {
			log.info("TEA publication of release {}: {} ingested documents left out, as their upstream source's"
					+ " re-serve setting says", ctx.label(), leftOut);
		}
		return out;
	}

	// TODO(TPF-322): temporary, until the SBOM merge reads CycloneDX 2.0. Under NON_BOM a BOM file the
	// merge leaves out (SbomMergeReadability) is published neither in the aggregate nor as a raw file;
	// only ALL publishes it. By the operator's decision of 2026-12-08 this rule does not read the spec
	// version. It needs no change once the merge reads 2.0: the file is then part of the aggregate.
	/**
	 * Whether {@code rawArtifacts} lets {@code ad} ride along as a raw file, by its artifact type only: NONE or unset
	 * none, NON_BOM every type but BOM, ALL every one. The one rule {@link #rideAlongs} and the preview's
	 * {@link #aggregateLeftOut} share (task TPF-322).
	 */
	static boolean admitsRaw(TeaRawArtifacts raw, ArtifactData ad) {
		if (null == raw || TeaRawArtifacts.NONE == raw) return false;
		if (TeaRawArtifacts.ALL == raw) return true;
		return ArtifactType.BOM != ad.getType();
	}

	/**
	 * TPF-184, design 3.5 c: an inventory artifact is left out of the ride-alongs when the upstream source withholds it
	 * ({@code withheld}, from {@link UpstreamSnapshotGuard#withheldFromPublication}) and it is not an analysed SBOM (type
	 * BOM with an {@code internalBom}), which takes part in every publication (binding record, item 15).
	 */
	static boolean withheldFromPublication(ArtifactData ad, Set<UUID> withheld) {
		boolean analysedSbom = ArtifactType.BOM == ad.getType() && null != ad.getInternalBom();
		return withheld.contains(ad.getUuid()) && !analysedSbom;
	}

	/**
	 * The signature a ride-along format carries (task TEA-20): the row it came from and, for a row stored
	 * externally, the frozen {@code signatureUrl}; {@link #NONE} when the format publishes unsigned.
	 */
	record SignatureRide(UUID artifact, Integer revision, String url) {
		static final SignatureRide NONE = new SignatureRide(null, null, null);
	}

	/**
	 * Task TEA-20: a signature stored in ReARM is served by the signature endpoint, as before; one stored
	 * {@code EXTERNALLY} is published as the format's {@code signatureUrl} when its first non-blank link passes
	 * {@link TeaExternalUrl#problemOf}, and is otherwise skipped with its own outcome row (before the format's
	 * row) and one WARN that names no url. A skipped signature never refuses the publish.
	 */
	private static SignatureRide signatureRide(ReleaseContext ctx, ArtifactData ad, ArtifactData s,
			List<TeaRideAlongOutcome> outcomes) {
		Integer revision = parseRevision(s.getVersion()).orElse(null);
		if (StoredIn.EXTERNALLY != s.getStoredIn()) return new SignatureRide(s.getUuid(), revision, null);
		String link = null == s.getDownloadLinks() ? null : s.getDownloadLinks().stream()
				.filter(l -> null != l && StringUtils.isNotBlank(l.getUri())).map(l -> l.getUri()).findFirst()
				.orElse(null);
		String named = "signature " + s.getDisplayIdentifier() + " (" + s.getUuid() + ")";
		TeaRideAlongStatus skip;
		String detail;
		if (null == link) {
			skip = TeaRideAlongStatus.SKIPPED_NO_DOWNLOAD_LINK;
			detail = named + " is stored externally without a download link";
		} else {
			Optional<TeaExternalUrl.Problem> problem = TeaExternalUrl.problemOf(link);
			if (problem.isEmpty()) return new SignatureRide(s.getUuid(), revision, link);
			skip = TeaRideAlongStatus.SKIPPED_LINK_NOT_HTTP_URL;
			detail = named + ": " + TeaExternalUrl.describe(link, problem.get());
		}
		log.warn("TEA publication of release {}: signature {} ({}) of artifact {} not published: {}", ctx.label(),
				s.getUuid(), s.getDisplayIdentifier(), ad.getUuid(), skip);
		outcomes.add(new TeaRideAlongOutcome(s.getUuid(), skip, detail));
		return SignatureRide.NONE;
	}

	/** Whether one artifact row can ride along, and with what revision, url and checksums. */
	record RideAlong(TeaRideAlongStatus skip, String detail, int revision, String url, List<TeaChecksumDocument> checksums) {
		static RideAlong skipped(TeaRideAlongStatus s, String detail) {
			return new RideAlong(s, detail, 0, null, List.of());
		}
	}

	static RideAlong rideAlong(ArtifactData ad) {
		// SAFE-11: checked first. This build cannot know the publication rules of a type a newer build
		// added, so the artifact is never published from here (fail closed).
		if (ArtifactType.UNKNOWN == ad.getType()) {
			return RideAlong.skipped(TeaRideAlongStatus.SKIPPED_UNKNOWN_TYPE,
					"type " + ad.getStoredTypeName() + " is not known to this server version");
		}
		// FDAW-80: a VDR snapshot carries the analyst's free text and never rides along, whatever the profile says
		if (VdrSnapshotIdentity.isSnapshot(ad)) {
			return RideAlong.skipped(TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, VDR_SNAPSHOT_SKIP_DETAIL);
		}
		if (ad.isSignatureType()) {
			return RideAlong.skipped(TeaRideAlongStatus.SKIPPED_SIGNATURE_TYPE,
					"published as the signature of the artifact it signs");
		}
		Optional<Integer> revision = parseRevision(ad.getVersion());
		if (revision.isEmpty()) {
			return RideAlong.skipped(TeaRideAlongStatus.SKIPPED_VERSION_NOT_INTEGER,
					"version " + ad.getVersion() + " is not an integer");
		}
		boolean storedInRearm = StoredIn.REARM == ad.getStoredIn()
				|| (null == ad.getStoredIn() && null != ad.getInternalBom());
		if (storedInRearm) {
			if (null != ad.getInternalBom()) {
				Optional<String> sha = digestOf(ad, DigestScope.AS_UPLOADED);
				if (sha.isEmpty()) {
					return RideAlong.skipped(TeaRideAlongStatus.SKIPPED_NO_RAW_BYTES,
							"uploaded before raw bytes were retained, so its bytes cannot be served as published");
				}
				return new RideAlong(null, null, revision.get(), null,
						List.of(new TeaChecksumDocument(TeaChecksumType.SHA_256, sha.get().toLowerCase())));
			}
			List<TeaChecksumDocument> declared = checksums(ad, DigestScope.ORIGINAL_FILE);
			if (declared.isEmpty()) {
				return RideAlong.skipped(TeaRideAlongStatus.SKIPPED_NO_CHECKSUM, "no checksum of the stored file");
			}
			return new RideAlong(null, null, revision.get(), null, declared);
		}
		String url = null == ad.getDownloadLinks() ? null : ad.getDownloadLinks().stream()
				.filter(l -> null != l && StringUtils.isNotBlank(l.getUri())).map(l -> l.getUri()).findFirst()
				.orElse(null);
		if (null == url) {
			return RideAlong.skipped(TeaRideAlongStatus.SKIPPED_NO_DOWNLOAD_LINK, "stored externally without a download link");
		}
		// task TEA-19: only the first non-blank link is the candidate, checked before the checksum
		Optional<TeaExternalUrl.Problem> problem = TeaExternalUrl.problemOf(url);
		if (problem.isPresent()) {
			return RideAlong.skipped(TeaRideAlongStatus.SKIPPED_LINK_NOT_HTTP_URL,
					TeaExternalUrl.describe(url, problem.get()));
		}
		List<TeaChecksumDocument> declared = checksums(ad, DigestScope.ORIGINAL_FILE);
		if (declared.isEmpty()) {
			return RideAlong.skipped(TeaRideAlongStatus.SKIPPED_NO_CHECKSUM,
					"stored externally without a declared checksum, which TEA requires beside a url");
		}
		return new RideAlong(null, null, revision.get(), url, declared);
	}

	private static List<TeaChecksumDocument> checksums(ArtifactData ad, DigestScope scope) {
		if (null == ad.getDigestRecords()) return List.of();
		return ad.getDigestRecords().stream()
				// TEA 1.0.0 has no MD5 (task TEA-6): a digest it cannot express is never published
				.filter(d -> null != d && scope == d.scope() && null != d.algo() && d.algo().toTea().isPresent()
						&& StringUtils.isNotBlank(d.digest()))
				.map(d -> new TeaChecksumDocument(d.algo().toTea().get(), d.digest().toLowerCase()))
				.distinct().toList();
	}

	static Optional<String> digestOf(ArtifactData ad, DigestScope scope) {
		if (null == ad.getDigestRecords()) return Optional.empty();
		return ad.getDigestRecords().stream()
				.filter(d -> null != d && scope == d.scope() && DigestAlgorithm.SHA_256 == d.algo()
						&& StringUtils.isNotBlank(d.digest()))
				.map(DigestRecord::digest).findFirst();
	}

	/**
	 * The media type TEA announces: the stored media type tag resolved as the 0.4.0 transformer
	 * resolves it, with the "application/" its CycloneDX values lack, else octet-stream.
	 */
	static String mediaTypeOf(ArtifactData ad) {
		Optional<String> tag = tagValue(ad, CommonVariables.MEDIA_TYPE_FIELD);
		if (tag.isEmpty() || StringUtils.isBlank(tag.get())) return OCTET_STREAM;
		String resolved = TeaTransformerService.resolveMediaType(ad.getBomFormat(), tag.get());
		if (StringUtils.isBlank(resolved)) return OCTET_STREAM;
		return resolved.startsWith("vnd.") ? "application/" + resolved : resolved;
	}

	static Optional<Integer> parseRevision(String version) {
		if (null == version) return Optional.empty();
		try {
			return Optional.of(Integer.parseInt(version.strip()));
		} catch (NumberFormatException e) {
			return Optional.empty();
		}
	}

	private static Optional<String> tagValue(ArtifactData ad, String key) {
		if (null == ad.getTags()) return Optional.empty();
		return ad.getTags().stream().filter(t -> key.equals(t.key())).map(TagRecord::value).findFirst();
	}

	/**
	 * The value of the first system tag ({@code Removable.NO}) with {@code key} (task TEA-28, D15): every
	 * TEA key the engine reads goes through here or through {@code findByTags}, so a user's tag, always
	 * YES, never names a publication uuid or an unchanged digest.
	 */
	static Optional<String> systemTagValue(ArtifactData ad, String key) {
		if (null == ad.getTags()) return Optional.empty();
		return ad.getTags().stream().filter(t -> null != t && Removable.NO == t.removable() && key.equals(t.key()))
				.map(TagRecord::value).findFirst();
	}

	private static String instantOf(ZonedDateTime zdt) {
		return (null == zdt ? Instant.now() : zdt.toInstant()).toString();
	}

	/** A byte resource with a filename, which the multipart upload needs. */
	static final class NamedBytes extends ByteArrayResource {
		private final String filename;

		NamedBytes(byte[] bytes, String filename) {
			super(bytes);
			this.filename = filename;
		}

		@Override
		public String getFilename() {
			return filename;
		}
	}

	/**
	 * Everything the commit step needs, computed before it. {@code withoutAggregate}: the SBOM profile names the act
	 * left out for lack of an SBOM (task TPF-257), empty under REFUSE.
	 */
	record Commit(UUID release, UUID org, UUID component, ComponentType componentType, UUID publicationUuid,
			TeaResolvedProfile resolved, UUID cascadeOf, List<TeaAggregateArtifact> aggregateArtifacts,
			List<TeaVexArtifact> vexArtifacts, String tei, List<TeaPublishedEntry> entries, String comment,
			List<String> withoutAggregate, WhoUpdated wu, UUID deviceSupportStatementArtifact) {
		Commit {
			withoutAggregate = null == withoutAggregate ? List.of() : List.copyOf(withoutAggregate);
		}

		/** For rigs only: a commit with no VEX, no name left out and no statement. {@code publishCore} names every list. */
		Commit(UUID release, UUID org, UUID component, ComponentType componentType, UUID publicationUuid,
				TeaResolvedProfile resolved, UUID cascadeOf, List<TeaAggregateArtifact> aggregateArtifacts, String tei,
				List<TeaPublishedEntry> entries, String comment, WhoUpdated wu) {
			this(release, org, component, componentType, publicationUuid, resolved, cascadeOf, aggregateArtifacts, List.of(),
					tei, entries, comment, List.of(), wu, null);
		}

		/** For rigs only: a commit with no name left out and no device support statement (FDAW-35 3.2). */
		Commit(UUID release, UUID org, UUID component, ComponentType componentType, UUID publicationUuid,
				TeaResolvedProfile resolved, UUID cascadeOf, List<TeaAggregateArtifact> aggregateArtifacts,
				List<TeaVexArtifact> vexArtifacts, String tei, List<TeaPublishedEntry> entries, String comment,
				WhoUpdated wu) {
			this(release, org, component, componentType, publicationUuid, resolved, cascadeOf, aggregateArtifacts,
					vexArtifacts, tei, entries, comment, List.of(), wu, null);
		}

		/** For rigs only: a commit with no VEX and no statement that left names out (task TPF-257). */
		Commit(UUID release, UUID org, UUID component, ComponentType componentType, UUID publicationUuid,
				TeaResolvedProfile resolved, UUID cascadeOf, List<TeaAggregateArtifact> aggregateArtifacts, String tei,
				List<TeaPublishedEntry> entries, String comment, List<String> withoutAggregate, WhoUpdated wu) {
			this(release, org, component, componentType, publicationUuid, resolved, cascadeOf, aggregateArtifacts, List.of(),
					tei, entries, comment, withoutAggregate, wu, null);
		}
	}

	/** The head row, the release row and the release's component row, read fresh in a transaction. */
	public record HeadAndRelease(Optional<TeaPublication> head, Release release, Component component) {}

	/**
	 * The head row and the release row re-read from the database (3.5 steps 0b and 10, 3.6).
	 * Under open-in-view the request's persistence context may already hold both from before the
	 * lease (the fetcher's authorization read), and a plain find would hand those instances back;
	 * {@code refresh} makes what another request committed meanwhile the state the act builds on.
	 * The release's component is loaded through its repository and refreshed after the release
	 * (round 4, T-10 point 6), so the archive gates judge the row as it is, not the instance the
	 * fetcher's authorization check or the cascade's step b loaded before the lease.
	 * Called through the proxy right after the lease is taken, and through {@code this} at the
	 * start of each commit, inside the commit's transaction. Takes no lock.
	 */
	@Transactional
	public HeadAndRelease readFresh(UUID release) throws RelizaException {
		Optional<TeaPublication> head = publicationRepository.findByRelease(release);
		head.ifPresent(entityManager::refresh);
		Release r = sharedReleaseService.getRelease(release).orElseThrow(() -> new TeaPublishRefusedException(
				TeaPublishRefusal.RELEASE_NOT_FOUND, release, "Release " + release + " not found"));
		entityManager.refresh(r);
		ReleaseData rd = ReleaseData.dataFromRecord(r);
		Component c = componentRepository.findById(rd.getComponent()).orElseThrow(() -> new TeaPublishRefusedException(
				TeaPublishRefusal.RELEASE_NOT_FOUND, release, "Component " + rd.getComponent() + " of release "
						+ rd.getVersion() + " (" + release + ") not found"));
		entityManager.refresh(c);
		return new HeadAndRelease(head, r, c);
	}

	/**
	 * Steps 9 and 10, under the release's lease {@code held}: re-read the head and the release,
	 * classify the entries against the latest stored collection, insert the next version when
	 * anything changed, upsert the head, and make the act's one write to the release row (the
	 * aggregate's bind and the release event) on the row as it is now. The next version follows
	 * the highest stored one, so a head that fell behind its collections heals.
	 */
	@Transactional(rollbackFor = Exception.class)
	public Act commitPublication(Lease held, Commit c, List<TeaRideAlongOutcome> rideAlongs) throws RelizaException {
		Objects.requireNonNull(held, "a TEA commit runs under the release's lease");
		HeadAndRelease fresh = readFresh(c.release());
		// the archive gates again, on the rows read in this transaction and before any write
		// (T-10 point 7): a release or component archived since the gate refuses the act
		contextOf(c.release(), fresh);
		Optional<TeaPublication> headRow = fresh.head();
		TeaPublicationData before = headRow.map(TeaPublicationData::dataFromRecord).orElse(null);
		// the TEI the last publish stamped, read before the head is updated: its release identifier is replaced
		String previousTei = null == before ? null : before.getTei();
		UUID pubUuid = null != before ? before.getUuid() : c.publicationUuid();
		if (null == before && !publicationUuidIsFreeOrOwn(pubUuid, c.org(), c.release())) {
			// D16 (F-5): never a version or a head under another release's or organization's uuid; nothing
			// is written, and the caller archives the act's unbound aggregates
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, c.release(), "Release "
					+ c.release() + ": publication uuid " + pubUuid + " is held by another release");
		}
		int storedVersion = collectionRepository.maxVersion(pubUuid);
		int headVersion = null == before ? 0 : before.getLatestVersion();
		if (null != before && storedVersion != headVersion) {
			log.warn("TEA publication {} of release {}: the head records collection version {} but version {} is "
					+ "stored; continuing from the higher", pubUuid, c.release(), headVersion, storedVersion);
		}
		int latestVersion = Math.max(headVersion, storedVersion);
		TeaPublishedCollectionData latest = storedVersion < 1 ? null
				: collectionRepository.findVersion(pubUuid, storedVersion).map(TeaPublishedCollectionData::dataFromRecord)
						.orElse(null);
		List<TeaPublishedEntry> previous = null == latest ? null : latest.getEntries();
		// D13: an entry the latest version lacks is carried from the oldest version naming its TEA id and revision
		Function<TeaPublishedEntry, Optional<TeaPublishedEntry>> history = storedVersion >= 1
				? e -> frozenEntryOf(pubUuid, e.teaUuid(), e.revision())
				: e -> Optional.empty();
		List<TeaPublishedEntry> entries = TeaCollectionAssembler.carryForward(previous, c.entries(), history);
		TeaCollectionAssembler.Changes changes = TeaCollectionAssembler.classify(previous, entries);
		boolean wasHidden = null != before && TeaPublicationState.HIDDEN == before.getState();
		ZonedDateTime now = ZonedDateTime.now();

		TeaPublishedCollectionData written = null;
		int version = latestVersion;
		if (!changes.isEmpty()) {
			version = latestVersion + 1;
			TeaCollectionUpdateReasonType reason = TeaCollectionAssembler.updateReason(changes).orElseThrow();
			String comment = TeaCollectionAssembler.updateComment(changes, c.withoutAggregate(), c.comment());
			TeaCollectionBelongsToType belongsTo = ComponentType.PRODUCT == c.componentType()
					? TeaCollectionBelongsToType.PRODUCT_RELEASE : TeaCollectionBelongsToType.COMPONENT_RELEASE;
			String document = TeaCollectionAssembler.document(pubUuid, version, now.toInstant().toString(), belongsTo,
					reason, comment, entries);
			TeaPublishedCollectionData cd = new TeaPublishedCollectionData();
			cd.setUuid(pubUuid);
			cd.setVersion(version);
			cd.setOrg(c.org());
			cd.setRelease(c.release());
			cd.setBelongsTo(belongsTo);
			cd.setUpdateReasonType(reason);
			cd.setUpdateReasonComment(StringUtils.isEmpty(comment) ? null : comment);
			cd.setProfileRevision(c.resolved().profile().getRevision());
			cd.setEntries(entries);
			TeaPublishedCollection row = new TeaPublishedCollection();
			row.setUuid(pubUuid);
			row.setVersion(version);
			row.setOrg(c.org());
			row.setRelease(c.release());
			row.setCreatedDate(now);
			row.setCreatedBy(c.wu().getLastUpdatedBy());
			row.setRecordData(cd.toRecordData());
			row.setDocument(document);
			row.setDocumentSha256(TeaCollectionAssembler.sha256(document));
			written = TeaPublishedCollectionData.dataFromRecord(collectionRepository.save(row));
		}

		// a missing head with nothing new (the heal of D16) falls through and writes the head at the stored version
		if (changes.isEmpty() && !wasHidden && null != before) {
			TeaPublicationData current = before;
			ReleaseUpdateEvent handOver = null;
			if (headDrifted(before, c) || before.getLatestVersion() != latestVersion) {
				// Nothing to publish, but what the head records about the last publish moved: the profile
				// row or its revision, the TEI, a cascade child now published directly, or a cascade child
				// another product took over. The head says so; no collection version is written, and a
				// release event only for the takeover (3.7 step i), so the History tab shows the hand-over.
				UUID oldOwner = before.getCascadeOf();
				boolean takeover = null != oldOwner && null != c.cascadeOf() && !oldOwner.equals(c.cascadeOf());
				before.setLatestVersion(latestVersion);
				applyPublishFacts(before, c);
				current = saveHead(headRow, before, c.wu());
				if (takeover) {
					handOver = new ReleaseUpdateEvent(ReleaseUpdateScope.TEA_PUBLICATION, ReleaseUpdateAction.CHANGED,
							"with " + ownerLabel(oldOwner), "with " + ownerLabel(c.cascadeOf()), pubUuid, c.comment(), now,
							c.wu());
				}
			}
			writeRelease(fresh.release(), c, handOver, previousTei);
			return new Act(current, latest, TeaPublishOutcome.UNCHANGED, rideAlongs, false, c.withoutAggregate());
		}

		TeaPublicationData head = null == before ? new TeaPublicationData() : before;
		head.setUuid(pubUuid);
		head.setOrg(c.org());
		head.setRelease(c.release());
		head.setComponent(c.component());
		head.setComponentType(c.componentType());
		head.setState(TeaPublicationState.PUBLISHED);
		head.setLatestVersion(version);
		applyPublishFacts(head, c);
		if (null == head.getFirstPublishedDate()) head.setFirstPublishedDate(now);
		head.setLastPublishedDate(now);
		head.setLastPublishedBy(c.wu().getLastUpdatedBy());
		TeaPublicationData saved = saveHead(headRow, head, c.wu());

		ReleaseUpdateEvent event;
		if (null == before) {
			event = new ReleaseUpdateEvent(ReleaseUpdateScope.TEA_PUBLICATION, ReleaseUpdateAction.ADDED, null,
					"v" + version, pubUuid, c.comment(), now, c.wu());
		} else if (wasHidden) {
			event = new ReleaseUpdateEvent(ReleaseUpdateScope.TEA_PUBLICATION, ReleaseUpdateAction.CHANGED, "HIDDEN",
					"PUBLISHED v" + version, pubUuid, c.comment(), now, c.wu());
		} else {
			event = new ReleaseUpdateEvent(ReleaseUpdateScope.TEA_PUBLICATION, ReleaseUpdateAction.CHANGED,
					"v" + latestVersion, "v" + version, pubUuid, c.comment(), now, c.wu());
		}
		writeRelease(fresh.release(), c, event, previousTei);
		TeaPublishOutcome outcome = null == before ? TeaPublishOutcome.PUBLISHED
				: (null == written ? TeaPublishOutcome.UNCHANGED : TeaPublishOutcome.REPUBLISHED);
		TeaPublishedCollectionData collection = null != written ? written : latest;
		return new Act(saved, collection, outcome, rideAlongs, true, c.withoutAggregate());
	}

	/**
	 * The frozen entry of TEA id {@code teaUuid} at {@code revision} in the OLDEST version of publication
	 * {@code publication} naming that pair (task TEA-28, D13): the version the artifact endpoint serves it
	 * from, so the listed and the served object are one.
	 */
	Optional<TeaPublishedEntry> frozenEntryOf(UUID publication, UUID teaUuid, int revision) {
		if (null == publication || null == teaUuid) return Optional.empty();
		String needle = "[{\"teaUuid\":\"" + teaUuid + "\",\"revision\":" + revision + "}]";
		return collectionRepository.findOldestNaming(publication, needle).map(TeaPublishedCollectionData::dataFromRecord)
				.flatMap(cd -> cd.getEntries().stream()
						.filter(e -> teaUuid.equals(e.teaUuid()) && revision == e.revision()).findFirst());
	}

	/** What every publish records on the head about the profile applied and the aggregates. */
	private static void applyPublishFacts(TeaPublicationData head, Commit c) {
		TeaProfileData profile = c.resolved().profile();
		head.setProfile(profile.getUuid());
		head.setProfileRevision(profile.getRevision());
		head.setProfileSource(c.resolved().source());
		head.setProfileSourceObject(c.resolved().sourceObject());
		head.setCascadeOf(c.cascadeOf());
		head.setAggregateArtifacts(c.aggregateArtifacts());
		head.setVexArtifacts(c.vexArtifacts());
		head.setDeviceSupportStatementArtifact(c.deviceSupportStatementArtifact());
		head.setTei(c.tei());
	}

	private static boolean headDrifted(TeaPublicationData head, Commit c) {
		TeaProfileData profile = c.resolved().profile();
		return !java.util.Objects.equals(head.getProfile(), profile.getUuid())
				|| head.getProfileRevision() != profile.getRevision()
				|| head.getProfileSource() != c.resolved().source()
				|| !java.util.Objects.equals(head.getProfileSourceObject(), c.resolved().sourceObject())
				|| !java.util.Objects.equals(head.getCascadeOf(), c.cascadeOf())
				|| !java.util.Objects.equals(head.getAggregateArtifacts(), c.aggregateArtifacts())
				|| !Objects.equals(head.getVexArtifacts(), c.vexArtifacts())
				|| !Objects.equals(head.getDeviceSupportStatementArtifact(), c.deviceSupportStatementArtifact())
				|| !java.util.Objects.equals(head.getTei(), c.tei());
	}

	/** Upserts the head row from {@code d}: audit record and revision bump on an update. */
	private TeaPublicationData saveHead(Optional<TeaPublication> existing, TeaPublicationData d, WhoUpdated wu) {
		TeaPublication e;
		if (existing.isPresent()) {
			e = existing.get();
			auditService.createAndSaveAuditRecord(TableName.TEA_PUBLICATION, e);
			e.setRevision(e.getRevision() + 1);
			e.setLastUpdatedDate(ZonedDateTime.now());
		} else {
			e = new TeaPublication();
			e.setUuid(d.getUuid());
		}
		e.setOrg(d.getOrg());
		e.setRelease(d.getRelease());
		e.setComponent(d.getComponent());
		e.setState(d.getState());
		e.setLatestVersion(d.getLatestVersion());
		e.setProfile(d.getProfile());
		e.setProfileRevision(d.getProfileRevision());
		e.setCascadeOf(d.getCascadeOf());
		e.setRecordData(d.toRecordData());
		e = (TeaPublication) WhoUpdated.injectWhoUpdatedData(e, wu);
		return TeaPublicationData.dataFromRecord(publicationRepository.save(e));
	}

	/**
	 * The act's one write to the release row (3.5 step 10), on the row the commit refreshed in its
	 * transaction: each aggregate's and each VEX's bind staged on it, the publication's TEI as a release identifier
	 * ({@link #stageTeiIdentifier}), then the release event when the act records one, saved once with
	 * no trigger (part 6's output event must not re-enter processRelease from its own publish) and no
	 * collection resolve (nothing in the inventory changed). Nothing staged and no event: no save.
	 */
	private void writeRelease(Release release, Commit c, ReleaseUpdateEvent event, String previousTei)
			throws RelizaException {
		ReleaseData rd = ReleaseData.dataFromRecord(release);
		boolean staged = false;
		for (TeaAggregateArtifact a : c.aggregateArtifacts()) {
			staged |= syntheticArtifactService.stageBind(rd, a.artifact(), c.wu());
		}
		// a reused version or a kept pin is already bound: stageBind answers false and nothing is staged
		for (TeaVexArtifact v : c.vexArtifacts()) {
			staged |= syntheticArtifactService.stageBind(rd, v.artifact(), c.wu());
		}
		if (null != c.deviceSupportStatementArtifact()) {
			staged |= syntheticArtifactService.stageBind(rd, c.deviceSupportStatementArtifact(), c.wu());
		}
		staged |= stageTeiIdentifier(rd, previousTei, c.tei());
		if (null != event) rd.addUpdateEvent(event);
		if (staged || null != event) ossReleaseService.saveRelease(release, rd, c.wu(), false, AcollectionMode.SKIP);
	}

	/**
	 * TEI stamping onto the release (profile {@code tei = UUID}): the release carries the TEI its publication
	 * records, {@code tei://<teiDomain>/uuid/<publication uuid>}, as a {@link RearmIdentifierType#TEI} identifier,
	 * so the release lists it among its own identifiers (page, API, exports) and discovery's live-identifier step
	 * finds it. TEA's release object already serves the stamped TEI from the head and skips a release copy of it
	 * (TeaTransformerService.releaseIdentifiers), so it is served once. The identifier an earlier publish
	 * stamped ({@code previousTei}, the head's TEI before this act) is replaced when the TEI changed (another
	 * teiDomain) and removed when stamping is off; a TEI identifier with any other value is never touched.
	 *
	 * @return whether the release's identifiers changed
	 */
	static boolean stageTeiIdentifier(ReleaseData rd, String previousTei, String tei) {
		List<RearmIdentifier> ids = rd.getIdentifiers();
		boolean changed = false;
		if (null != previousTei && !previousTei.equals(tei)) {
			changed = ids.removeIf(i -> null != i && RearmIdentifierType.TEI == i.getIdType()
					&& previousTei.equals(i.getIdValue()));
		}
		if (null != tei && ids.stream().noneMatch(i -> null != i && RearmIdentifierType.TEI == i.getIdType()
				&& tei.equals(i.getIdValue()))) {
			ids.add(new RearmIdentifier(RearmIdentifierType.TEI, tei));
			changed = true;
		}
		if (changed) rd.setIdentifiers(ids);
		return changed;
	}

	/**
	 * "<component name> <version>" of a publication's release: how the History tab and the page
	 * name the product a cascade child is published with; the publication uuid when the release or
	 * its component is gone.
	 */
	public String ownerLabel(UUID publication) {
		if (null == publication) return null;
		Optional<ReleaseData> rd = getPublication(publication).flatMap(p -> sharedReleaseService.getReleaseData(p.getRelease()));
		if (rd.isEmpty()) return "publication " + publication;
		String name = getComponentService.getComponentData(rd.get().getComponent()).map(ComponentData::getName)
				.orElse(String.valueOf(rd.get().getComponent()));
		return name + " " + rd.get().getVersion();
	}

	// ------------------------------------------------------------------ cascade

	/**
	 * Step 3.7: each component release of a product, in list order, best effort per child; nested
	 * products cascade with the same product profile and the same {@code productRecipes}, the named
	 * recipes the top product's publish used (tasks TEA-27 F-3, TEA-28). The cascade never reads or
	 * writes outside the product's organization (step b). The product's names and recipes shape each
	 * child's aggregates; the child's own resolution is the gate (DISABLED or CONFLICT refuses it, step
	 * e; its own profile names that do not resolve refuse it, TEA-28 3.4 step 1) and the cap
	 * (rawArtifacts and minimumLifecycle are the narrower of the two, steps g and h; internalMetadata
	 * per name, {@link #cascadeRecipes}; visibility is capped at request time, 3.9). A child has one
	 * owner, {@code cascadeOf}: another product's publish leaves it alone while that owner is published
	 * and still lists it (step f). Steps e to h are {@link #planChild}, which the preview's walk shares. The
	 * act's {@code noSbom} policy reaches a child in step i only (task TPF-257, 3.3).
	 */
	private void cascade(ReleaseContext product, TeaPublicationData productPublication, TeaResolvedProfile resolved,
			List<TeaNamedRecipe> productRecipes, String comment, TeaNoSbomPolicy noSbom, WhoUpdated wu, int depth,
			List<TeaChildPublishResult> out, WaitBudget b) {
		boolean withProduct = TeaProductComponents.PUBLISH_WITH_PRODUCT == resolved.profile().getProductComponents();
		if (depth > MAX_CASCADE_DEPTH) {
			log.warn("TEA publication of product release {}: cascade deeper than {}; not descending further",
					product.label(), MAX_CASCADE_DEPTH);
			return;
		}
		UUID org = product.rd().getOrg();
		for (ParentRelease pr : product.rd().getParentReleases()) {
			UUID childUuid = pr.getRelease();
			// a. no release named
			if (null == childUuid) continue;
			// b. the organization boundary: a foreign or missing child is "not found", nothing touched
			ReleaseData crd = sharedReleaseService.getReleaseData(childUuid).orElse(null);
			ComponentData ccd = null == crd ? null : getComponentService.getComponentData(crd.getComponent()).orElse(null);
			if (null == crd || null == ccd || !org.equals(crd.getOrg()) || !org.equals(ccd.getOrg())) {
				log.warn("TEA publication of product release {}: component release {} is missing or not of the "
						+ "product's organization; refused as not found", product.label(), childUuid);
				out.add(new TeaChildPublishResult(childUuid, null, null, TeaChildOutcome.REFUSED,
						TeaPublishRefusal.RELEASE_NOT_FOUND, "not found", null));
				continue;
			}
			String name = ccd.getName();
			String version = crd.getVersion();
			// c. the component's TEA id, in both modes; a failure refuses the child, the product stands
			try {
				mintComponentId(ccd.getUuid(), childUuid, name + " " + version + " (" + childUuid + ")", wu);
			} catch (TeaPublishRefusedException e) {
				out.add(new TeaChildPublishResult(childUuid, name, version, TeaChildOutcome.REFUSED, e.reason(),
						e.getMessage(), null));
				continue;
			}
			// d. PRODUCT_ONLY publishes no child
			if (!withProduct) continue;
			// the child's in-process lock and lease on the product's budget, then its fresh rows:
			// steps e to i run on them
			ReentrantLock childLock = releaseLock(childUuid);
			try {
				lockOrRefuse(childLock, childUuid, b);
			} catch (TeaPublishRefusedException e) {
				log.warn("TEA publication of product release {}: component release {} {} ({}) refused: {}",
						product.label(), name, version, childUuid, e.getMessage());
				out.add(new TeaChildPublishResult(childUuid, name, version, TeaChildOutcome.REFUSED, e.reason(),
						e.getMessage(), null));
				continue;
			}
			Optional<TeaPublicationData> head = Optional.empty();
			try (Lease childLease = acquireOrRefuse(childUuid, b)) {
				HeadAndRelease fresh = proxy().readFresh(childUuid);
				ReleaseContext child = contextOf(childUuid, fresh);
				logWait(childLease, child);
				head = fresh.head().map(TeaPublicationData::dataFromRecord);
				// e. to h., shared with the preview's walk
				ChildPlan plan = planChild(product, child, head, productPublication.getUuid(), resolved, productRecipes,
						GateLogging.INFO);
				if (null != plan.skip()) {
					out.add(new TeaChildPublishResult(childUuid, name, version, plan.skip(), null, plan.skipDetail(),
							head.get().getUuid()));
					continue;
				}
				// i. steps 5 to 11 with this product as the owner, under the child's lease
				Act act = publishCore(childLease, child, head, plan.knobs(), plan.recipes(), productPublication.getUuid(),
						comment, noSbom, wu);
				TeaChildOutcome outcome = switch (act.outcome()) {
					case PUBLISHED -> TeaChildOutcome.PUBLISHED;
					case REPUBLISHED -> TeaChildOutcome.REPUBLISHED;
					case UNCHANGED -> TeaChildOutcome.UNCHANGED;
				};
				out.add(new TeaChildPublishResult(childUuid, name, version, outcome, null, null,
						act.publication().getUuid(), act.withoutAggregate()));
				if (ComponentType.PRODUCT == child.cd().getType()) {
					cascade(child, act.publication(), resolved, productRecipes, comment, noSbom, wu, depth + 1, out, b);
				}
			} catch (TeaPublishRefusedException e) {
				// j. a refusal or failure refuses the child; the product publish stands. The message may name
				// left-out BOM files by display identifier (task TPF-322), member text: bounded for the log.
				log.warn("TEA publication of product release {}: component release {} {} ({}) refused: {}",
						product.label(), name, version, childUuid, LogSafe.text(e.getMessage()));
				out.add(new TeaChildPublishResult(childUuid, name, version, TeaChildOutcome.REFUSED, e.reason(),
						e.getMessage(), head.map(TeaPublicationData::getUuid).orElse(null)));
			} catch (RelizaException | RuntimeException e) {
				log.error("TEA publication of product release {}: component release {} failed", product.label(),
						childUuid, e);
				out.add(new TeaChildPublishResult(childUuid, name, version, TeaChildOutcome.REFUSED,
						TeaPublishRefusal.GENERATION_FAILED, e instanceof RelizaException ? e.getMessage() : PUBLISH_FAULT_DETAIL,
						head.map(TeaPublicationData::getUuid).orElse(null)));
			} finally {
				// the lease is closed by the try, before the in-process lock is let go
				childLock.unlock();
			}
		}
	}

	/** Who runs the shared child gates: the cascade logs as it always did, the preview's walk below INFO. */
	enum GateLogging { INFO, DEBUG }

	private static void logGate(GateLogging logging, String format, Object... args) {
		if (GateLogging.INFO == logging) {
			log.info(format, args);
		} else {
			log.debug(format, args);
		}
	}

	/**
	 * What steps e to h answer for one child (task TPF-257, 3.6): either {@code skip} with its detail (step f), or
	 * the child's named recipes and the knobs it is published under. A refusal is thrown, as the steps always did.
	 */
	record ChildPlan(TeaChildOutcome skip, String skipDetail, List<TeaNamedRecipe> recipes, TeaResolvedProfile knobs) {
		static ChildPlan skipped(TeaChildOutcome skip, String detail) {
			return new ChildPlan(skip, detail, List.of(), null);
		}
	}

	/**
	 * Steps e to h of the cascade for one child of {@code product}, on the child's context and head as the caller
	 * read them; {@code owner} is the product's publication uuid, null in the preview's walk of a product that has
	 * none yet. The one implementation the cascade and {@link #releasesWithoutSbom} share (task TPF-257, 3.6), so
	 * the two never drift in which children they consider: e the child's own resolution, never with a recorded
	 * fallback; f hidden, direct, or held by another product (a skip); g the stricter of the two minimum
	 * lifecycles; then the child's recipes ({@link #cascadeRecipes}) and h the knobs. Reads only. (Steps e to g
	 * are {@link #classifyChild}, which {@link #previewChildren} uses too.)
	 */
	private ChildPlan planChild(ReleaseContext product, ReleaseContext child, Optional<TeaPublicationData> head,
			UUID owner, TeaResolvedProfile resolved, List<TeaNamedRecipe> productRecipes, GateLogging logging)
			throws TeaPublishRefusedException {
		// e. to g., decided by the one classification the preview runs too (tasks FDAW-38, FDAW-200): the child's
		// own resolution, never with a recorded fallback; hidden, direct, or held by another product that still
		// holds it (a skip); the stricter of the two minimum lifecycles. A refusal is thrown as the gate raised it.
		ChildVerdict v = classifyChild(child.rd(), child.cd(), head, resolved, owner, product.rd().getOrg());
		if (null != v.refusedBy()) throw v.refusedBy();
		if (TeaPreviewChildOutcome.WILL_PUBLISH != v.outcome()) {
			return ChildPlan.skipped(childOutcomeOf(v.outcome()), v.detail());
		}
		// a child whose owner let go: logged only for a child that will publish (FDAW-200 F-2)
		if (v.takeover()) {
			logGate(logging, "TEA publication of product release {}: component release {} {} ({}) taken over from "
					+ "publication {}, which no longer holds it", product.label(), child.cd().getName(),
					child.rd().getVersion(), child.rd().getUuid(), head.get().getCascadeOf());
		}
		TeaResolvedProfile own = v.own();
		// the child's own names resolve at the child, before anything of it is generated; the product's
		// names and recipes shape it, each capped by the child (task TEA-28, 3.4)
		List<TeaNamedRecipe> childRecipes = cascadeRecipes(productRecipes, child, own, logging);
		// h. the product's shape knobs, the narrower exposure knobs
		TeaResolvedProfile knobs = new TeaResolvedProfile(resolved.status(), resolved.source(),
				resolved.sourceObject(), cascadeSettings(resolved.profile(), own.profile()),
				resolved.conflictingPerspectives());
		return new ChildPlan(null, null, childRecipes, knobs);
	}

	/** A resolution standing in for a missing one: refused as a conflict naming no perspective. */
	private static final TeaResolvedProfile CONFLICT_UNKNOWN = new TeaResolvedProfile(TeaResolutionStatus.CONFLICT,
			null, null, null, List.of());

	/**
	 * What {@link #classifyChild} decided. {@code outcome} is WILL_PUBLISH, one of the three skips (with the
	 * act's detail) or REFUSED, then {@code refusedBy} is the refusal exactly as the gate raised it.
	 * {@code own} is the child's own resolution, null when the archive gates refused before it was read;
	 * {@code takeover} is a WILL_PUBLISH whose head another product owned and let go.
	 */
	record ChildVerdict(TeaPreviewChildOutcome outcome, String detail, TeaResolvedProfile own, boolean takeover,
			TeaPublishRefusedException refusedBy) {}

	/**
	 * The part of the cascade that decides one child without writing (task FDAW-38, FDAW-25 3.7), in the
	 * act's order: the archive gates (step 1), the child's own resolution (step e), its head (step f:
	 * hidden, direct, or held by another product that still lists it; an owner that let go is a takeover)
	 * and the stricter of the two minimum lifecycles (step g). Its three callers: the act through
	 * {@link #planChild} on rows read fresh under the child's lease, {@link #previewChildren} on rows read
	 * plainly, and {@link #releasesWithoutSbom} through {@link #planChild}, so none of them can drift. Resolves the child's TEA
	 * profile once and no SBOM profile; writes nothing, takes no lock or lease, logs nothing. The child's own
	 * profile names ({@link #recipesFor}) are the caller's next step on a WILL_PUBLISH.
	 */
	ChildVerdict classifyChild(ReleaseData rd, ComponentData cd, Optional<TeaPublicationData> head,
			TeaResolvedProfile productResolved, UUID productPublication, UUID org) {
		TeaResolvedProfile own = null;
		try {
			ReleaseContext child = contextOf(null == rd ? null : rd.getUuid(), rd, cd);
			own = teaProfileResolver.resolveForComponent(child.cd());
			checkProfile(null == own ? CONFLICT_UNKNOWN : own, child);
			if (head.isPresent() && TeaPublicationState.HIDDEN == head.get().getState()) {
				return new ChildVerdict(TeaPreviewChildOutcome.SKIPPED_HIDDEN,
						"hidden from TEA; re-publish it to lift the hide", own, false, null);
			}
			if (head.isPresent() && null == head.get().getCascadeOf()) {
				return new ChildVerdict(TeaPreviewChildOutcome.SKIPPED_DIRECT,
						"published directly under its own TEA profile", own, false, null);
			}
			boolean takeover = false;
			if (head.isPresent() && !head.get().getCascadeOf().equals(productPublication)) {
				Optional<String> holder = holdingOwner(head.get(), org);
				if (holder.isPresent()) {
					return new ChildVerdict(TeaPreviewChildOutcome.SKIPPED_OTHER_PRODUCT,
							"published with product " + holder.get(), own, false, null);
				}
				takeover = true;
			}
			checkLifecycle(child, stricterMinimum(productResolved.profile().getMinimumLifecycle(),
					own.profile().getMinimumLifecycle()));
			return new ChildVerdict(TeaPreviewChildOutcome.WILL_PUBLISH, null, own, takeover, null);
		} catch (TeaPublishRefusedException e) {
			return new ChildVerdict(TeaPreviewChildOutcome.REFUSED, e.getMessage(), own, false, e);
		}
	}

	private static TeaChildOutcome childOutcomeOf(TeaPreviewChildOutcome skip) {
		return switch (skip) {
			case SKIPPED_DIRECT -> TeaChildOutcome.SKIPPED_DIRECT;
			case SKIPPED_HIDDEN -> TeaChildOutcome.SKIPPED_HIDDEN;
			case SKIPPED_OTHER_PRODUCT -> TeaChildOutcome.SKIPPED_OTHER_PRODUCT;
			case WILL_PUBLISH, REFUSED -> throw new IllegalArgumentException("not a skip: " + skip);
		};
	}

	/** The detail of a preview line whose child could not be classified for a fault (FDAW-38 3.3). */
	static final String PREVIEW_FAULT_DETAIL = "could not be checked";

	/** The served text of a publish that failed for a fault; the exception stays in the log (FDAW-72). */
	static final String PUBLISH_FAULT_DETAIL = "publishing on TEA failed; the server log has the cause";

	/** The served detail of a generated document skipped for a fault; the exception stays in the log (FDAW-72). */
	static final String DOCUMENT_FAULT_DETAIL = "skipped for a server fault; the server log has the cause";

	/**
	 * {@code TeaPublishPreview.children} (task FDAW-38, FDAW-25 3.7): one line per direct component release of
	 * a product whose resolution publishes components with it, in list order, classified as the cascade would
	 * by {@link #classifyChild} and the same {@link #recipesFor} call; empty when the release does not cascade.
	 * A null entry has no line; a missing or foreign child is "not found" (step b). Nested products are not
	 * descended into. Reads only: no lock, no lease, no TEA id, no write. A fault on one child is that child's
	 * REFUSED / GENERATION_FAILED line, logged once at ERROR; the other children are still classified.
	 * {@code WILL_PUBLISH} is a forecast: the act's result is the record.
	 */
	public List<TeaPreviewChild> previewChildren(UUID release) {
		ReleaseData rd = null == release ? null : sharedReleaseService.getReleaseData(release).orElse(null);
		ComponentData cd = null == rd ? null : getComponentService.getComponentData(rd.getComponent()).orElse(null);
		if (null == cd || ComponentType.PRODUCT != cd.getType()) return List.of();
		TeaResolvedProfile resolved = teaProfileResolver.resolveForComponent(cd);
		if (null == resolved || null == resolved.profile()
				|| TeaProductComponents.PUBLISH_WITH_PRODUCT != resolved.profile().getProductComponents()) {
			return List.of();
		}
		String productLabel = new ReleaseContext(rd, cd).label();
		UUID org = rd.getOrg();
		UUID productPublication = getPublicationOfRelease(release).map(TeaPublicationData::getUuid).orElse(null);
		List<TeaPreviewChild> out = new ArrayList<>();
		for (ParentRelease pr : rd.getParentReleases()) {
			UUID childUuid = pr.getRelease();
			if (null == childUuid) continue;
			String name = null;
			String version = null;
			try {
				ReleaseData crd = sharedReleaseService.getReleaseData(childUuid).orElse(null);
				ComponentData ccd = null == crd ? null
						: getComponentService.getComponentData(crd.getComponent()).orElse(null);
				if (null == crd || null == ccd || !org.equals(crd.getOrg()) || !org.equals(ccd.getOrg())) {
					out.add(new TeaPreviewChild(childUuid, null, null, TeaPreviewChildOutcome.REFUSED,
							TeaPublishRefusal.RELEASE_NOT_FOUND, "not found", null));
					continue;
				}
				name = ccd.getName();
				version = crd.getVersion();
				ChildVerdict v = classifyChild(crd, ccd, getPublicationOfRelease(childUuid), resolved,
						productPublication, org);
				if (null != v.refusedBy()) {
					out.add(new TeaPreviewChild(childUuid, name, version, TeaPreviewChildOutcome.REFUSED,
							v.refusedBy().reason(), v.refusedBy().getMessage(), ownRowOf(v)));
					continue;
				}
				if (TeaPreviewChildOutcome.WILL_PUBLISH == v.outcome()) {
					// the child's own names resolve at the child: the act's first statement of cascadeRecipes
					recipesFor(new ReleaseContext(crd, ccd), v.own());
				}
				out.add(new TeaPreviewChild(childUuid, name, version, v.outcome(), null, v.detail(), null));
			} catch (TeaPublishRefusedException e) {
				out.add(new TeaPreviewChild(childUuid, name, version, TeaPreviewChildOutcome.REFUSED, e.reason(),
						e.getMessage(), null));
			} catch (RelizaException | RuntimeException e) {
				log.error("TEA publish preview of product release {}: component release {} could not be classified",
						productLabel, childUuid, e);
				// a business message is served as it is; the text of a fault never is (FDAW-38 3.3)
				out.add(new TeaPreviewChild(childUuid, name, version, TeaPreviewChildOutcome.REFUSED,
						TeaPublishRefusal.GENERATION_FAILED,
						e instanceof RelizaException ? e.getMessage() : PREVIEW_FAULT_DETAIL, null));
			}
		}
		return List.copyOf(out);
	}

	/** The child's own COMPONENT row when its DISABLED publishing is the refusal (FDAW-25 3.7), else null. */
	private static UUID ownRowOf(ChildVerdict v) {
		if (TeaPublishRefusal.PUBLISHING_DISABLED != v.refusedBy().reason() || null == v.own()
				|| TeaProfileSource.COMPONENT != v.own().source() || null == v.own().profile()) {
			return null;
		}
		return v.own().profile().getUuid();
	}

	/**
	 * "<component name> <version>" of the product that still holds a cascade child (3.7 step f):
	 * its publication exists, is PUBLISHED, is of this organization, and its release still lists the
	 * child. Empty when the owner let go, which lets another product take the child over.
	 */
	private Optional<String> holdingOwner(TeaPublicationData childHead, UUID org) {
		Optional<TeaPublicationData> owner = getPublication(childHead.getCascadeOf());
		if (owner.isEmpty() || TeaPublicationState.PUBLISHED != owner.get().getState()
				|| !org.equals(owner.get().getOrg())) {
			return Optional.empty();
		}
		ReleaseData ord = sharedReleaseService.getReleaseData(owner.get().getRelease()).orElse(null);
		if (null == ord || !org.equals(ord.getOrg()) || ord.getParentReleases().stream()
				.noneMatch(pr -> childHead.getRelease().equals(pr.getRelease()))) {
			return Optional.empty();
		}
		String name = getComponentService.getComponentData(ord.getComponent()).map(ComponentData::getName)
				.orElse(String.valueOf(ord.getComponent()));
		return Optional.of(name + " " + ord.getVersion());
	}

	/**
	 * The TEA settings a cascade child is published under (3.7 step h; the channel half of TEA-5's
	 * cascadeKnobs, task TEA-27): a copy of the product's row, so the row's uuid and revision are the
	 * product's, with {@code rawArtifacts} the narrower of the two (NONE < NON_BOM < ALL).
	 * Publishing, visibility and the minimum lifecycle are left as the product's on the copy: the gate,
	 * the lifecycle check and the exposure read the live resolutions, never these.
	 */
	static TeaProfileData cascadeSettings(TeaProfileData product, TeaProfileData own) {
		TeaProfileData effective = product.copy();
		effective.setRawArtifacts(narrowerRawArtifacts(product.getRawArtifacts(), own.getRawArtifacts()));
		return effective;
	}

	/**
	 * The named recipes a cascade child is shaped by (task TEA-28, 3.4, D8): the product's names in the
	 * product's order, each the product's recipe capped by the child. In this order:
	 * <ol>
	 * <li>the child's own settings' names, resolved at the child by {@link #recipesFor}, the call its
	 * direct publish makes: a name that does not resolve refuses the child (PROFILE_NOT_FOUND, or
	 * PROFILE_CONFLICT) with the direct publish's text, whatever the product names; the only profile
	 * refusal the cascade raises;</li>
	 * <li>the child's own cap: EXCLUDE when any own recipe has internalMetadata EXCLUDE, else INCLUDE;</li>
	 * <li>per product name, the child's view of the name (its component, its own settings' perspective
	 * preferred): its internalMetadata caps the name when it RESOLVES, else the own cap applies; neither
	 * answer refuses.</li>
	 * </ol>
	 * One INFO line per child names the product names that fell back to the own cap.
	 */
	List<TeaNamedRecipe> cascadeRecipes(List<TeaNamedRecipe> productRecipes, ReleaseContext child,
			TeaResolvedProfile own) throws TeaPublishRefusedException {
		return cascadeRecipes(productRecipes, child, own, GateLogging.INFO);
	}

	/**
	 * {@link #cascadeRecipes} with the fall-back line at INFO for the cascade, at DEBUG for the preview's walk.
	 * Package-private so a rig can see the cascade reach it through {@link #planChild} (FDAW-200).
	 */
	List<TeaNamedRecipe> cascadeRecipes(List<TeaNamedRecipe> productRecipes, ReleaseContext child,
			TeaResolvedProfile own, GateLogging logging) throws TeaPublishRefusedException {
		List<TeaNamedRecipe> ownRecipes = recipesFor(child, own);
		SbomInternalMetadata ownCap = ownRecipes.stream()
				.anyMatch(r -> SbomInternalMetadata.EXCLUDE == r.recipe().getInternalMetadata())
						? SbomInternalMetadata.EXCLUDE : SbomInternalMetadata.INCLUDE;
		UUID preferred = settingsPerspectiveOf(own);
		List<TeaNamedRecipe> out = new ArrayList<>();
		List<String> fellBack = new ArrayList<>();
		for (TeaNamedRecipe pr : productRecipes) {
			SbomProfileResolution r = sbomProfileResolver.resolveForComponent(child.cd(), pr.name(), null, preferred);
			SbomInternalMetadata cap;
			if (null != r && ScopedResolutionStatus.RESOLVED == r.status() && null != r.profile()) {
				cap = r.profile().getInternalMetadata();
			} else {
				cap = ownCap;
				fellBack.add(pr.name());
			}
			out.add(new TeaNamedRecipe(pr.name(), cascadeRecipe(pr.recipe(), cap)));
		}
		if (!fellBack.isEmpty()) {
			logGate(logging, "TEA publication of component release {}: product profile names {} do not resolve at the "
					+ "component; capped by its own TEA settings' names (internal metadata {})", child.label(), fellBack,
					ownCap);
		}
		return out;
	}

	/**
	 * The recipe of one product name on a cascade child (the shape half of TEA-5's cascadeKnobs, tasks
	 * TEA-27 and TEA-28): a copy of the product's recipe with {@code internalMetadata} INCLUDE only when
	 * the product's recipe and the child's {@code cap} both say INCLUDE, every other field the product's.
	 */
	static SbomProfileData cascadeRecipe(SbomProfileData product, SbomInternalMetadata cap) {
		SbomProfileData effective = product.copy();
		boolean include = SbomInternalMetadata.INCLUDE == product.getInternalMetadata()
				&& SbomInternalMetadata.INCLUDE == cap;
		effective.setInternalMetadata(include ? SbomInternalMetadata.INCLUDE : SbomInternalMetadata.EXCLUDE);
		return effective;
	}

	static TeaRawArtifacts narrowerRawArtifacts(TeaRawArtifacts a, TeaRawArtifacts b) {
		if (null == a || null == b) return TeaRawArtifacts.NONE;
		return a.ordinal() <= b.ordinal() ? a : b;
	}

	/** The stricter (more mature) of two minimum lifecycles; null stands for no minimum. */
	static ReleaseLifecycle stricterMinimum(ReleaseLifecycle a, ReleaseLifecycle b) {
		if (null == a) return b;
		if (null == b) return a;
		return ReleaseLifecycle.maturity(a) >= ReleaseLifecycle.maturity(b) ? a : b;
	}

	// ------------------------------------------------------------------ hide

	/**
	 * Stops serving the release on TEA: the state flips to HIDDEN, no collection row is touched and
	 * nothing is deleted. A hidden head is answered unchanged. The in-process lock, then the
	 * release's lease, are taken before the first read (3.6), so a hide waits for a publish in
	 * flight on any instance and hides what it wrote.
	 */
	public TeaPublicationData hide(UUID release, String comment, WhoUpdated wu) throws TeaPublishRefusedException {
		return hide(release, comment, wu, TeaActLane.INTERACTIVE);
	}

	/** The hide on the given lane's budget; part 6 passes BACKGROUND. */
	public TeaPublicationData hide(UUID release, String comment, WhoUpdated wu, TeaActLane lane)
			throws TeaPublishRefusedException {
		WaitBudget b = budgetFor(lane);
		ReentrantLock lock = releaseLock(release);
		lockOrRefuse(lock, release, b);
		try {
			return hideLocked(release, comment, wu, b);
		} finally {
			lock.unlock();
		}
	}

	/**
	 * The hide under the in-process lock: the lease, the fresh reads, the commit; the lease is
	 * closed on every exit. Package-private for the race tests, as {@link #publishLocked}.
	 */
	TeaPublicationData hideLocked(UUID release, String comment, WhoUpdated wu) throws TeaPublishRefusedException {
		return hideLocked(release, comment, wu, budgetFor(TeaActLane.INTERACTIVE));
	}

	TeaPublicationData hideLocked(UUID release, String comment, WhoUpdated wu, WaitBudget b)
			throws TeaPublishRefusedException {
		WhoUpdated who = null == wu ? WhoUpdated.getAutoWhoUpdated() : wu;
		if (null == release) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.RELEASE_NOT_FOUND, null, "Release null not found");
		}
		try (Lease lease = acquireOrRefuse(release, b)) {
			HeadAndRelease fresh = proxy().readFresh(release);
			ReleaseData rd = ReleaseData.dataFromRecord(fresh.release());
			if (fresh.head().isEmpty()) {
				String name = getComponentService.getComponentData(rd.getComponent()).map(ComponentData::getName)
						.orElse(String.valueOf(rd.getComponent()));
				throw new TeaPublishRefusedException(TeaPublishRefusal.NOT_PUBLISHED, release,
						"Release " + name + " " + rd.getVersion() + " (" + release + ") is not published on TEA");
			}
			TeaPublicationData head = TeaPublicationData.dataFromRecord(fresh.head().get());
			if (TeaPublicationState.HIDDEN == head.getState()) return head;
			TeaPublicationData hidden = proxy().commitHide(lease, release, comment, who);
			log.info("TEA publication {} of release {} hidden (collection version {} kept)", hidden.getUuid(), release,
					hidden.getLatestVersion());
			return hidden;
		} catch (TeaPublishRefusedException e) {
			throw e;
		} catch (RelizaException e) {
			log.error("Hiding the TEA publication of release {} failed", release, e);
			throw new TeaPublishRefusedException(TeaPublishRefusal.GENERATION_FAILED, release,
					"Hiding the TEA publication of release " + release + " failed: " + e.getMessage());
		}
	}

	/**
	 * The hide's commit under the release's lease {@code held}, on the head and release rows
	 * re-read in its transaction; a head that is already HIDDEN once fresh is answered as is, with
	 * no save and no event. The REMOVED event is the act's one write to the release row.
	 */
	@Transactional(rollbackFor = Exception.class)
	public TeaPublicationData commitHide(Lease held, UUID release, String comment, WhoUpdated wu)
			throws RelizaException {
		Objects.requireNonNull(held, "a TEA commit runs under the release's lease");
		HeadAndRelease fresh = readFresh(release);
		Optional<TeaPublication> row = fresh.head();
		if (row.isEmpty()) {
			throw new TeaPublishRefusedException(TeaPublishRefusal.NOT_PUBLISHED, release,
					"Release " + release + " is not published on TEA");
		}
		TeaPublicationData d = TeaPublicationData.dataFromRecord(row.get());
		if (TeaPublicationState.HIDDEN == d.getState()) return d;
		ZonedDateTime now = ZonedDateTime.now();
		d.setState(TeaPublicationState.HIDDEN);
		d.setLastHiddenDate(now);
		TeaPublicationData saved = saveHead(row, d, wu);
		ReleaseData rd = ReleaseData.dataFromRecord(fresh.release());
		rd.addUpdateEvent(new ReleaseUpdateEvent(ReleaseUpdateScope.TEA_PUBLICATION, ReleaseUpdateAction.REMOVED,
				"PUBLISHED v" + d.getLatestVersion(), "HIDDEN", saved.getUuid(), comment, now, wu));
		ossReleaseService.saveRelease(fresh.release(), rd, wu, false, AcollectionMode.SKIP);
		// a person's hide: publish at shipped's pending request goes with it (FDAW-36, F-16)
		if (null != releaseRepository) releaseRepository.cancelAutoPublishRequest(release);
		if (null != releaseChangeHook) releaseChangeHook.onReleaseTeaHidden(rd, saved);
		return saved;
	}

	// ------------------------------------------------------------------ notification and logging

	/** One published notification per act, on the release the act was invoked on, never per cascade child. */
	private void notifyPublished(UUID release, Act act, int childrenPublished) {
		if (null == releaseChangeHook) return;
		try {
			ReleaseData rd = sharedReleaseService.getReleaseData(release).orElse(null);
			if (null == rd) return;
			TeaExposureState exposure = exposureOf(act.publication()).state();
			releaseChangeHook.onReleaseTeaPublished(rd, act.publication(), act.publication().getLatestVersion(), exposure,
					childrenPublished);
		} catch (RuntimeException e) {
			log.error("TEA publication of release {}: writing the published notification failed", release, e);
		}
	}

	private static void logAct(ReleaseContext ctx, Act act, List<TeaChildPublishResult> children) {
		long published = act.rideAlongs().stream().filter(r -> TeaRideAlongStatus.PUBLISHED == r.status()).count();
		long skipped = act.rideAlongs().size() - published;
		String aggregates = null == act.collection() ? "" : act.collection().getEntries().stream()
				.filter(e -> TeaArtifactOrigin.SYNTHETIC == e.origin()).map(e -> e.name() + " r" + e.revision())
				.collect(Collectors.joining(", "));
		long childPublished = children.stream().filter(c -> TeaChildOutcome.PUBLISHED == c.outcome()
				|| TeaChildOutcome.REPUBLISHED == c.outcome()).count();
		long childRefused = children.stream().filter(c -> TeaChildOutcome.REFUSED == c.outcome()).count();
		log.info("TEA publish of release {}: publication {} {} at collection version {}, aggregates [{}], "
				+ "ride-alongs {} published {} skipped, component releases {} published {} skipped {} refused",
				ctx.label(), null == act.publication() ? null : act.publication().getUuid(), act.outcome(),
				null == act.publication() ? 0 : act.publication().getLatestVersion(), aggregates, published, skipped,
				childPublished, children.size() - childPublished - childRefused, childRefused);
	}

	// ------------------------------------------------------------------ exposure

	/**
	 * What a publication is right now: visibility is live, content is frozen (3.9). The first row
	 * that applies wins: hidden; the release missing, archived or below ASSEMBLED; the component
	 * missing; the component's own resolution in conflict or disabled; then, for a cascade child,
	 * the owner product's exposure caps the child's own (PRIVATE narrower than PUBLIC, a concealed
	 * owner conceals the child). No row is ever written.
	 */
	public TeaPublicationExposure exposureOf(TeaPublicationData p) {
		return exposureOf(p, 0);
	}

	private static TeaPublicationExposure concealed(TeaConcealReason reason, ComponentData cd, TeaResolvedProfile resolved,
			TeaPublicationData p, TeaPublicationData cappedBy) {
		return new TeaPublicationExposure(TeaExposureState.CONCEALED, reason, cd, resolved, p, cappedBy);
	}

	private TeaPublicationExposure exposureOf(TeaPublicationData p, int depth) {
		// 1. hidden
		if (null == p || TeaPublicationState.HIDDEN == p.getState()) {
			return concealed(TeaConcealReason.HIDDEN, null, null, p, null);
		}
		// 2. the release: missing, archived, or no longer assembled
		ReleaseData rd = null == p.getRelease() ? null : sharedReleaseService.getReleaseData(p.getRelease()).orElse(null);
		if (null == rd) {
			log.warn("TEA publication {}: release {} is missing; concealed", p.getUuid(), p.getRelease());
			return concealed(TeaConcealReason.RELEASE_MISSING, null, null, p, null);
		}
		if (ReleaseStatus.ARCHIVED == rd.getStatus()) {
			return concealed(TeaConcealReason.RELEASE_ARCHIVED, null, null, p, null);
		}
		if (ReleaseLifecycle.maturity(rd.getLifecycle()) < ReleaseLifecycle.maturity(ReleaseLifecycle.ASSEMBLED)) {
			return concealed(TeaConcealReason.LIFECYCLE_BELOW_ASSEMBLED, null, null, p, null);
		}
		// 3. the publication's own component, of its organization
		Optional<ComponentData> cd = getComponentService.getComponentData(p.getComponent())
				.filter(c -> null != c.getOrg() && c.getOrg().equals(p.getOrg()));
		if (cd.isEmpty()) {
			log.warn("TEA publication {} of release {}: component {} is missing; concealed", p.getUuid(), p.getRelease(),
					p.getComponent());
			return concealed(TeaConcealReason.COMPONENT_MISSING, null, null, p, null);
		}
		// 4. the component's own resolution; the recorded row is the conflict fallback of a direct publication only
		TeaResolvedProfile own = teaProfileResolver.resolveForComponent(cd.get(),
				null == p.getCascadeOf() ? p.getProfile() : null);
		if (null == own || TeaResolutionStatus.CONFLICT == own.status() || null == own.profile()) {
			return concealed(TeaConcealReason.PROFILE_CONFLICT, cd.get(), own, p, null);
		}
		if (TeaPublishing.DISABLED == own.profile().getPublishing()) {
			return concealed(TeaConcealReason.PUBLISHING_DISABLED, cd.get(), own, p, null);
		}
		TeaExposureState ownState = TeaVisibility.PUBLIC == own.profile().getVisibility() ? TeaExposureState.PUBLIC
				: TeaExposureState.PRIVATE;
		if (null == p.getCascadeOf()) {
			return new TeaPublicationExposure(ownState, null, cd.get(), own, p, null);
		}
		// 5. the owner cap
		Optional<TeaPublicationData> owner = depth >= MAX_CASCADE_DEPTH ? Optional.empty()
				: getPublication(p.getCascadeOf()).filter(o -> p.getOrg().equals(o.getOrg()));
		if (owner.isEmpty()) {
			log.warn("TEA publication {} of release {} was cascaded from publication {}, which is missing; concealed",
					p.getUuid(), p.getRelease(), p.getCascadeOf());
			return concealed(TeaConcealReason.PRODUCT_MISSING, cd.get(), own, p, null);
		}
		TeaPublicationExposure ownerExposure = exposureOf(owner.get(), depth + 1);
		if (TeaExposureState.CONCEALED == ownerExposure.state()) {
			return concealed(TeaConcealReason.PRODUCT_CONCEALED, cd.get(), own, p, owner.get());
		}
		if (TeaExposureState.PUBLIC == ownState && TeaExposureState.PRIVATE == ownerExposure.state()) {
			TeaProfileData capped = own.profile().copy();
			capped.setVisibility(TeaVisibility.PRIVATE);
			TeaResolvedProfile cappedResolution = new TeaResolvedProfile(own.status(), own.source(), own.sourceObject(),
					capped, own.conflictingPerspectives());
			return new TeaPublicationExposure(TeaExposureState.PRIVATE, null, cd.get(), cappedResolution, p, owner.get());
		}
		return new TeaPublicationExposure(ownState, null, cd.get(), own, p, owner.get());
	}

	/**
	 * How many PUBLISHED releases resolve, now, to the profile of this scope, and the sum of their
	 * collection versions (task FDAW-38): the counts the PUBLIC confirmation states. A head counts when its own component resolves to the scope; a cascade
	 * child counts also when its owner's component (recursively) does, at most once per head. Each
	 * component is resolved once, without the recorded fallback.
	 */
	public PublishedCounts countPublishedResolvingTo(UUID org, TeaProfileScope scope, UUID object) {
		if (null == org || null == scope) return PublishedCounts.NONE;
		List<TeaPublicationHeadView> heads = publicationRepository.listHeadsOfOrg(org, TeaPublicationState.PUBLISHED);
		if (heads.isEmpty()) return PublishedCounts.NONE;
		Map<UUID, Optional<TeaResolvedProfile>> resolvedByComponent = new HashMap<>();
		Map<UUID, List<UUID>> ownersOfPublication = new HashMap<>();
		int count = 0;
		int versions = 0;
		for (TeaPublicationHeadView h : heads) {
			List<UUID> governing = new ArrayList<>();
			if (null != h.getComponent()) governing.add(h.getComponent());
			governing.addAll(cascadeChainComponents(h.getUuid(), h.getCascadeOf(), ownersOfPublication, 0));
			boolean counts = governing.stream().distinct().anyMatch(component -> resolvedByComponent
					.computeIfAbsent(component, c -> getComponentService.getComponentData(c)
							.filter(cd -> org.equals(cd.getOrg())).map(cd -> teaProfileResolver.resolveForComponent(cd)))
					.filter(r -> TeaResolutionStatus.CONFLICT != r.status()).filter(r -> countsFor(scope, object, r))
					.isPresent());
			if (counts) {
				count++;
				versions += h.getLatestVersion();
			}
		}
		return new PublishedCounts(count, versions);
	}

	/** The components of a head's owner chain, nearest owner first; empty for a direct publication. */
	private List<UUID> cascadeChainComponents(UUID publication, UUID cascadeOf, Map<UUID, List<UUID>> memo, int depth) {
		if (null == cascadeOf) return List.of();
		if (memo.containsKey(publication)) return memo.get(publication);
		List<UUID> out = new ArrayList<>();
		if (depth < MAX_CASCADE_DEPTH) {
			Optional<TeaPublication> owner = publicationRepository.findById(cascadeOf);
			if (owner.isPresent()) {
				if (null != owner.get().getComponent()) out.add(owner.get().getComponent());
				out.addAll(cascadeChainComponents(owner.get().getUuid(), owner.get().getCascadeOf(), memo, depth + 1));
			}
		}
		memo.put(publication, out);
		return out;
	}

	private static boolean countsFor(TeaProfileScope scope, UUID object, TeaResolvedProfile r) {
		return switch (scope) {
			case COMPONENT -> TeaProfileSource.COMPONENT == r.source() && null != object && object.equals(r.sourceObject());
			case PERSPECTIVE -> (TeaProfileSource.PERSPECTIVE == r.source()
					|| TeaProfileSource.FOLLOWED_PERSPECTIVE == r.source()) && null != object
					&& object.equals(r.sourceObject());
			case ORGANIZATION -> TeaProfileSource.ORGANIZATION == r.source() || TeaProfileSource.DEFAULT == r.source();
		};
	}

	// ------------------------------------------------------------------ preview and URLs

	/** Steps 1 to 4 of a publish without writing anything, plus what the page lists. */
	public TeaPublishPreview preview(UUID release) {
		Optional<TeaPublicationData> head = getPublicationOfRelease(release);
		List<TeaPublishedCollectionData> collections = head.map(h -> listCollections(h.getUuid())).orElse(List.of());
		ReleaseData rd = null == release ? null : sharedReleaseService.getReleaseData(release).orElse(null);
		ComponentData cd = null == rd ? null : getComponentService.getComponentData(rd.getComponent()).orElse(null);
		TeaCollectionBelongsToType kind = null != cd && ComponentType.PRODUCT == cd.getType()
				? TeaCollectionBelongsToType.PRODUCT_RELEASE : TeaCollectionBelongsToType.COMPONENT_RELEASE;
		String apiBase = null == rd ? null : apiBaseOf(rd.getOrg());
		String publicUrl = head.map(h -> publicUrl(apiBase, h)).orElse(null);
		TeaResolvedProfile resolved = null == cd ? null : teaProfileResolver.resolveForComponent(cd);
		TeaVisibility visibility = null == resolved || null == resolved.profile() ? null : resolved.profile().getVisibility();
		boolean cascades = TeaCollectionBelongsToType.PRODUCT_RELEASE == kind && null != resolved
				&& null != resolved.profile()
				&& TeaProductComponents.PUBLISH_WITH_PRODUCT == resolved.profile().getProductComponents();
		int cascadeChildren = cascades ? rd.getParentReleases().size() : 0;
		Integer revision = null == resolved || null == resolved.profile() ? null : resolved.profile().getRevision();
		TeaPublishRefusal refusal = null;
		String message = null;
		try {
			ReleaseContext ctx = loadRelease(release);
			checkMode(TeaPublishMode.PUBLISH, head, ctx);
			checkProfile(resolved, ctx);
			checkLifecycle(ctx, resolved.profile());
			// the publish's recipe check, every name in order (tasks TEA-27 F-5, TEA-28); the device package's
			// name is never a refusal (FDAW-35 3.3), so recipesFor is the whole check
			recipesFor(ctx, resolved);
		} catch (TeaPublishRefusedException e) {
			refusal = e.reason();
			message = e.getMessage();
		}
		List<String> profiles = new ArrayList<>(null == resolved ? List.of() : profileNamesOf(resolved.profile()));
		// the device package's name, last, whether or not a check refused, when it resolves as the publish resolves it
		TeaExtraDocumentHook extra = extraDocumentHook();
		if (null != extra && null != rd && null != cd && null != resolved) {
			packageProfileRecipe(new ReleaseContext(rd, cd), resolved, extra, new ArrayList<>())
					.ifPresent(r -> profiles.add(r.name()));
		}
		return new TeaPublishPreview(release, kind, null == refusal, refusal, message, visibility,
				null == resolved ? null : resolved.source(), null == resolved ? null : resolved.sourceObject(), apiBase,
				publicUrl, cascades, cascadeChildren, revision, head.orElse(null), collections, List.copyOf(profiles),
				// the effective switch on its own: the refusal names one reason, and an earlier one (archived,
				// already published) hides PUBLISHING_DISABLED, so the page cannot read it from there
				null == resolved || null == resolved.profile() ? null : resolved.profile().getPublishing());
	}

	/**
	 * The releases a publish of {@code release} would publish that have no SBOM for some SBOM profile names (task
	 * TPF-257, design 3.6): the preview's {@code withoutSbom}, so a person is warned and confirms before the act is
	 * sent with PUBLISH_WITHOUT_AGGREGATE. Read only: no lock, no lease, no merge, no TEA id minted, nothing
	 * written. The release itself first, when a name of its recipes finds no SBOM; then, for a product whose
	 * profile publishes its component releases with it, each child the cascade would publish, in cascade order,
	 * through the cascade's own gates ({@link #planChild}; steps e to g are {@link #classifyChild}, which
	 * {@link #previewChildren} uses too) on the stored heads, nested products to
	 * {@link #MAX_CASCADE_DEPTH}. A release the act would refuse for another reason answers an empty list; a child
	 * a gate refuses or skips is not listed. A prediction: the act decides by its own merge under the lease.
	 */
	public List<TeaReleaseWithoutSbom> releasesWithoutSbom(UUID release) {
		ReleaseContext ctx;
		TeaResolvedProfile resolved;
		List<TeaNamedRecipe> recipes;
		try {
			// the act's steps 1, 3 and 4 and the recipe check, without the mode: the walk serves publish and re-publish
			ctx = loadRelease(release);
			TeaResolvedProfile r = teaProfileResolver.resolveForComponent(ctx.cd());
			resolved = null == r ? CONFLICT_UNKNOWN : r;
			checkProfile(resolved, ctx);
			checkLifecycle(ctx, resolved.profile());
			recipes = recipesFor(ctx, resolved);
		} catch (TeaPublishRefusedException e) {
			log.debug("TEA preview of release {}: no walk, the act would be refused {}", release, e.reason());
			return List.of();
		}
		List<TeaReleaseWithoutSbom> out = new ArrayList<>();
		addWithoutSbom(ctx, recipes, out);
		if (ComponentType.PRODUCT == ctx.cd().getType()
				&& TeaProductComponents.PUBLISH_WITH_PRODUCT == resolved.profile().getProductComponents()) {
			UUID owner = getPublicationOfRelease(ctx.rd().getUuid()).map(TeaPublicationData::getUuid).orElse(null);
			walkChildren(ctx, owner, resolved, recipes, 1, (child, plan) -> addWithoutSbom(child, plan.recipes(), out));
		}
		log.debug("TEA preview of release {}: {} releases without an SBOM", ctx.label(), out.size());
		return out;
	}

	/**
	 * The cascade's steps a, b, d and e to g for each child of {@code product}, in list order, without step c (a
	 * write) and on the stored head instead of a fresh read under a lease; a child that passes is handed to
	 * {@code visitor} with its plan, and a nested product is walked with its own publication uuid as the owner. The
	 * one walk {@link #releasesWithoutSbom} and {@link #aggregateLeftOut} share (task TPF-322).
	 */
	private void walkChildren(ReleaseContext product, UUID owner, TeaResolvedProfile resolved,
			List<TeaNamedRecipe> productRecipes, int depth, BiConsumer<ReleaseContext, ChildPlan> visitor) {
		if (depth > MAX_CASCADE_DEPTH) return;
		UUID org = product.rd().getOrg();
		for (ParentRelease pr : product.rd().getParentReleases()) {
			UUID childUuid = pr.getRelease();
			// a. no release named
			if (null == childUuid) continue;
			// b. the organization boundary: a foreign or missing child is never listed
			ReleaseData crd = sharedReleaseService.getReleaseData(childUuid).orElse(null);
			ComponentData ccd = null == crd ? null : getComponentService.getComponentData(crd.getComponent()).orElse(null);
			if (null == crd || null == ccd || !org.equals(crd.getOrg()) || !org.equals(ccd.getOrg())) continue;
			Optional<TeaPublicationData> head = getPublicationOfRelease(childUuid);
			ReleaseContext child;
			ChildPlan plan;
			try {
				child = contextOf(childUuid, crd, ccd);
				plan = planChild(product, child, head, owner, resolved, productRecipes, GateLogging.DEBUG);
			} catch (TeaPublishRefusedException e) {
				log.debug("TEA preview of product release {}: component release {} not listed, the cascade would refuse "
						+ "it {}", product.label(), childUuid, e.reason());
				continue;
			}
			if (null != plan.skip()) continue;
			visitor.accept(child, plan);
			if (ComponentType.PRODUCT == child.cd().getType()) {
				walkChildren(child, head.map(TeaPublicationData::getUuid).orElse(null), resolved, productRecipes,
						depth + 1, visitor);
			}
		}
	}

	/**
	 * The BOM files a publish of {@code release} would leave out of the aggregated SBOM because the merge does not
	 * read their spec version (task TPF-322): the preview's {@code leftOutOfAggregate}. Read only, as
	 * {@link #releasesWithoutSbom}: no lock, no lease, no merge, nothing written; a release the act would refuse for
	 * its load, profile, lifecycle or recipes answers an empty list. The releases looked at are the release and, for
	 * a product, each release of its closure of the same organization whose component exists; per release and per
	 * name of the release's recipes, the files the merge under that recipe leaves out, joined by artifact. Whether a
	 * file is a raw file is the act's own rule ({@link #admitsRaw}, {@link #rideAlong}) under the setting its release
	 * is published with, the cascade's own walk deciding which children are published. A prediction: the act decides
	 * under its lease.
	 */
	public List<TeaAggregateLeftOut> aggregateLeftOut(UUID release) {
		ReleaseContext ctx;
		TeaResolvedProfile resolved;
		List<TeaNamedRecipe> recipes;
		try {
			// the opening of releasesWithoutSbom: the act's steps 1, 3 and 4 and the recipe check
			ctx = loadRelease(release);
			TeaResolvedProfile r = teaProfileResolver.resolveForComponent(ctx.cd());
			resolved = null == r ? CONFLICT_UNKNOWN : r;
			checkProfile(resolved, ctx);
			checkLifecycle(ctx, resolved.profile());
			recipes = recipesFor(ctx, resolved);
		} catch (TeaPublishRefusedException e) {
			log.debug("TEA preview of release {}: no left-out files listed, the act would be refused {}", release,
					e.reason());
			return List.of();
		}
		// the releases this publish publishes, with the raw-file setting each is published under
		Map<UUID, TeaRawArtifacts> published = new HashMap<>();
		published.put(ctx.rd().getUuid(), resolved.profile().getRawArtifacts());
		if (ComponentType.PRODUCT == ctx.cd().getType()
				&& TeaProductComponents.PUBLISH_WITH_PRODUCT == resolved.profile().getProductComponents()) {
			UUID owner = getPublicationOfRelease(ctx.rd().getUuid()).map(TeaPublicationData::getUuid).orElse(null);
			walkChildren(ctx, owner, resolved, recipes, 1, (child, plan) -> published.putIfAbsent(child.rd().getUuid(),
					plan.knobs().profile().getRawArtifacts()));
		}
		List<ReleaseContext> looked = new ArrayList<>();
		looked.add(ctx);
		if (ComponentType.PRODUCT == ctx.cd().getType()) {
			UUID org = ctx.rd().getOrg();
			for (ReleaseData crd : sharedReleaseService.unwindReleaseDependencies(ctx.rd())) {
				// a foreign release, or one whose component is missing, is never named
				if (null == crd || !org.equals(crd.getOrg())) continue;
				ComponentData ccd = getComponentService.getComponentData(crd.getComponent()).orElse(null);
				if (null == ccd || !org.equals(ccd.getOrg())) continue;
				looked.add(new ReleaseContext(crd, ccd));
			}
		}
		Map<UUID, TeaAggregateLeftOut> rows = new LinkedHashMap<>();
		Map<UUID, List<String>> profilesOf = new HashMap<>();
		for (ReleaseContext rc : looked) {
			for (TeaNamedRecipe nr : recipes) {
				for (LeftOutBomFile f : releaseService.bomFilesLeftOutOfMerge(rc.rd(), mergeRequestOf(nr.recipe()))) {
					List<String> names = profilesOf.computeIfAbsent(f.artifact(), k -> new ArrayList<>());
					if (!names.contains(nr.name())) names.add(nr.name());
					if (!rows.containsKey(f.artifact())) {
						rows.put(f.artifact(), new TeaAggregateLeftOut(rc.rd().getUuid(), rc.cd().getName(),
								rc.rd().getVersion(), f.artifact(), f.displayIdentifier(), f.specVersion(),
								TeaAggregateLeftOutReason.SPEC_VERSION_NOT_MERGED, names,
								rawFileOf(rc.rd(), f.artifact(), published)));
					}
				}
			}
		}
		List<TeaAggregateLeftOut> out = rows.values().stream().map(row -> new TeaAggregateLeftOut(row.release(),
				row.componentName(), row.version(), row.artifact(), row.displayIdentifier(), row.specVersion(),
				row.reason(), List.copyOf(profilesOf.get(row.artifact())), row.rawFile())).toList();
		log.debug("TEA preview of release {}: {} BOM files left out of the aggregate", ctx.label(), out.size());
		return out;
	}

	/**
	 * Whether the left-out file {@code artifact} of {@code rd} rides along (task TPF-322, design 3.7 step 4): not
	 * in this publish when its release is not in {@code published}; else a raw file when it is release-level, the
	 * release's setting admits it and the act's own check would publish it.
	 */
	private TeaLeftOutRawFile rawFileOf(ReleaseData rd, UUID artifact, Map<UUID, TeaRawArtifacts> published) {
		if (!published.containsKey(rd.getUuid())) return TeaLeftOutRawFile.RELEASE_NOT_IN_THIS_PUBLISH;
		if (null == rd.getArtifacts() || !rd.getArtifacts().contains(artifact)) return TeaLeftOutRawFile.NOT_PUBLISHED;
		ArtifactData ad = artifactService.getArtifactData(artifact).orElse(null);
		if (null == ad || !admitsRaw(published.get(rd.getUuid()), ad) || null != rideAlong(ad).skip()) {
			return TeaLeftOutRawFile.NOT_PUBLISHED;
		}
		return TeaLeftOutRawFile.RAW_FILE;
	}

	/** One row for {@code ctx} naming the recipes whose merge would find no SBOM, when there is one. */
	private void addWithoutSbom(ReleaseContext ctx, List<TeaNamedRecipe> recipes, List<TeaReleaseWithoutSbom> out) {
		List<String> names = new ArrayList<>();
		for (TeaNamedRecipe nr : recipes) {
			if (!releaseService.hasSbomForPublication(ctx.rd(), mergeRequestOf(nr.recipe()))) names.add(nr.name());
		}
		if (!names.isEmpty()) {
			out.add(new TeaReleaseWithoutSbom(ctx.rd().getUuid(), ctx.cd().getName(), ctx.rd().getVersion(),
					List.copyOf(names)));
		}
	}

	/** The organization's TEA API base, null while it is not served (TPF-142: NONE, no TEA id, or a DOMAIN host not assigned). */
	public String apiBaseOf(UUID org) {
		try {
			TeaOrgDiscovery d = teaProfileService.orgDiscovery(org);
			return null == d ? null : d.apiBase();
		} catch (RelizaException e) {
			log.error("TEA API base of organization {} could not be read", org, e);
			return null;
		}
	}

	/** {@code <apiBase>/v1.0.0/productRelease/<uuid>} or {@code .../componentRelease/<uuid>}; null without an API base. */
	public static String publicUrl(String apiBase, TeaPublicationData p) {
		if (null == apiBase || null == p || null == p.getUuid()) return null;
		String kind = ComponentType.PRODUCT == p.getComponentType() ? "productRelease" : "componentRelease";
		return apiBase + "/v1.0.0/" + kind + "/" + p.getUuid();
	}
}
