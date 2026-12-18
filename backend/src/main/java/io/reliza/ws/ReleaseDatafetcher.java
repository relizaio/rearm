/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.multipart.MultipartFile;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.core.JacksonException;
import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsDataLoader;
import com.netflix.graphql.dgs.InputArgument;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import graphql.execution.DataFetcherResult;
import graphql.schema.DataFetchingFieldSelectionSet;
import org.dataloader.BatchLoader;
import org.dataloader.DataLoader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.time.ZonedDateTime;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.common.Utils.StripBom;
import io.reliza.common.Utils.UuidDiff;
import io.reliza.common.SidPurlUtils;
import io.reliza.common.TxUtils;
import io.reliza.common.InputConversion;
import io.reliza.common.Utils;
import io.reliza.common.VcsType;

import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.SbomUpdateNotPermittedException;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.AcollectionData;
import io.reliza.model.ArtifactData;
import io.reliza.model.Branch;
import io.reliza.model.BranchData;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.InputConditionGroup;
import io.reliza.model.Deliverable;
import io.reliza.model.DeliverableData;
import io.reliza.model.ImportDispatchTiming;
import io.reliza.model.OrganizationData;
import io.reliza.model.PullRequestData;
import io.reliza.model.ReleaseBranchScope;
import io.reliza.model.ReleaseData;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.ReleaseData.ReleaseDateComparator;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseUpdateAction;
import io.reliza.model.ReleaseData.ReservationEndedBy;
import io.reliza.model.RelizaObject;
import io.reliza.service.DeclaredLicenses.DeclaredLicense;
import io.reliza.service.DeclaredLicenses;
import io.reliza.service.AuthorizationService.FreeformKeyVerification;
import io.reliza.service.AuthorizationService.VerifiedProgrammaticKey;
import io.reliza.model.SourceCodeEntryData;
import io.reliza.model.SourceCodeEntryData.SCEArtifact;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.VariantData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.changelog.entry.AggregationType;
import io.reliza.model.changelog.entry.FindingChangeScope;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.AuthorizationResponse;
import io.reliza.model.dto.CveSearchResultDto;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.SceDto;
import io.reliza.model.dto.AuthorizationResponse.InitType;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.DownloadLogData.DownloadConfig;
import io.reliza.model.DownloadLogData.DownloadSubjectType;
import io.reliza.model.DownloadLogData.DownloadType;
import io.reliza.service.AcollectionService;
import io.reliza.service.ArtifactAttachmentGuard;
import io.reliza.service.ArtifactImportRegistry;
import io.reliza.service.ArtifactService;
import io.reliza.service.SbomUpdateGuard;
import io.reliza.service.SbomWriteAuthority;
import io.reliza.service.SbomWriteAuthorityService;
import io.reliza.service.ImportAuthority;
import io.reliza.service.ImportAuthorityService;
import io.reliza.service.ImportOrigin;
import io.reliza.service.SbomSupplierNames;
import io.reliza.service.AuthorizationService;
import io.reliza.service.ProgrammaticReleaseTargetService;
import io.reliza.service.ProgrammaticReleaseTargetService.ProgrammaticReleaseTarget;
import io.reliza.service.ReleaseService.DeferredImport;
import io.reliza.service.ReleaseService.ProgrammaticArtifactTargets;
import io.reliza.service.BranchService;
import io.reliza.dto.ChangelogFindingKind;
import io.reliza.dto.ChangelogRecords.ComponentChangelog;
import io.reliza.dto.ChangelogRecords.OrganizationChangelog;
import io.reliza.dto.ComponentAttributionPage;
import io.reliza.dto.FindingAttributionBucket;
import io.reliza.service.FindingComparisonService.FindingChangeTimelinePage;
import io.reliza.service.ChangeLogService;
import io.reliza.service.ComponentService;
import io.reliza.service.DownloadLogService;
import io.reliza.service.DeliverableService;
import io.reliza.service.GetComponentService;
import io.reliza.service.GetDeliverableService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.GetSourceCodeEntryService;
import io.reliza.service.IntegrationService;
import io.reliza.service.IntegrationService.ComponentPurlToDtrackProject;
import io.reliza.service.OpenVexService;
import io.reliza.service.ReleaseService;
import io.reliza.service.SbomScoreService;
import io.reliza.service.SharedArtifactService;
import io.reliza.service.ComponentKindPolicy;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.SupportInjectionService;
import io.reliza.service.SourceCodeEntryService;
import io.reliza.service.UserService;
import io.reliza.service.VariantService;
import io.reliza.service.oss.OssPerspectiveService;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.service.RebomService.BomMediaType;
import io.reliza.service.RebomService.BomStructureType;
import io.reliza.service.ReleaseFinalizerService;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@DgsComponent
public class ReleaseDatafetcher {

	private static final String ARTIFACT_NOT_FOUND = "Artifact not found: ";
	
	@Autowired
	private ReleaseService releaseService;

	@Autowired
	private ProgrammaticReleaseTargetService programmaticReleaseTargetService;

	@Autowired
	private OpenVexService openVexService;
	
	@Autowired
	private SharedReleaseService sharedReleaseService;
	
	@Autowired
	private OssReleaseService ossReleaseService;
	
	@Autowired
	private BranchService branchService;

	@Autowired
	private GetOrganizationService getOrganizationService;
		
	@Autowired
	private SourceCodeEntryService sourceCodeEntryService;
	
	@Autowired
	private GetSourceCodeEntryService getSourceCodeEntryService;

	@Autowired
	private io.reliza.service.AgentSessionService agentSessionService;

	@Autowired
	private DeliverableService deliverableService;
	
	@Autowired
	private GetDeliverableService getDeliverableService;
	
	@Autowired
	private ArtifactService artifactService;
	
	@Autowired
	private SharedArtifactService sharedArtifactService;

	@Autowired
	private SupportInjectionService supportInjectionService;
	
	@Autowired
	private GetComponentService getComponentService;
	
	@Autowired
	private ComponentService componentService;
	
	@Autowired
	private AuthorizationService authorizationService;
	
	@Autowired
	private UserService userService;
	
	@Autowired
	private VariantService variantService;
	
	@Autowired
	private AcollectionService acollectionService;
	
	@Autowired
	private IntegrationService integrationService;

	@Autowired
	private ReleaseFinalizerService releaseFinalizerService;

	@Autowired
	private ChangeLogService changelogService;
	
	@Autowired
	private OssPerspectiveService ossPerspectiveService;

	@Autowired
	private DownloadLogService downloadLogService;

	@Autowired
	private SbomScoreService sbomScoreService;

	@Autowired
	private SbomUpdateGuard sbomUpdateGuard;

	@Autowired
	private SbomWriteAuthorityService sbomWriteAuthorityService;

	@Autowired
	private ImportAuthorityService importAuthorityService;

	@Autowired
	private ArtifactAttachmentGuard artifactAttachmentGuard;

	@Autowired
	private io.reliza.service.PullRequestService pullRequestService;

	@Autowired
	private io.reliza.service.oss.OssPullRequestAggregatorService pullRequestAggregatorService;

	@Autowired
	private io.reliza.service.VcsRepositoryService vcsRepositoryService;

	@Autowired
	private io.reliza.service.tea.TeaTransformerService teaTransformerService;

	@Autowired
	private ArtifactImportRegistry importRegistry;

	/**
	 * Dual-lane: {@code release} is declared once (programmatic.graphqls) and the
	 * same executor serves /graphql and /api/programmatic/graphql, so one fetcher
	 * answers both. A Keycloak JWT in the security context is the user lane;
	 * anything else is the key lane ({@link #getReleaseProgrammatic}). The
	 * anonymous case is refused inside the key lane, which is why there is no
	 * {@code @PreAuthorize} here: the programmatic chain never authenticates the
	 * security context.
	 */
	@DgsData(parentType = "Query", field = "release")
	public ReleaseData getRelease(
			@InputArgument("releaseUuid") UUID releaseUuid,
			@InputArgument("orgUuid") UUID org,
			DgsDataFetchingEnvironment dfe
			) throws RelizaException {
		if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken auth)) {
			return getReleaseProgrammatic(releaseUuid, org, dfe);
		}
		var oud = userService.getUserDataByAuth(auth);
		
		RelizaObject ro = null;
		if (null != releaseUuid) {
			var rlzOpt = sharedReleaseService.getReleaseData(releaseUuid);
			if (rlzOpt.isPresent()) {
				ro = rlzOpt.get();
				org = rlzOpt.get().getOrg();
			}
		}
		
		List<RelizaObject> ros = new LinkedList<>();
		ros.add(ro);
		
		if (null != org) {
			var oopt = getOrganizationService.getOrganizationData(org);
			ros.add(oopt.get());
		}
		
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE, releaseUuid, ros, CallType.READ);
		return (ReleaseData) ro;
	}

	/**
	 * Key lane of {@code Query.release}: a FREEFORM or USER key holding READ on
	 * the release (RESOURCE at a scope that covers it). The system state is
	 * checked before the lookup, and every refusal (no credentials, wrong
	 * {@code orgUuid}, missing release, foreign release, no permission) is an
	 * {@link AccessDeniedException}, answered as "Not authorized", so the lane
	 * reveals nothing about which release uuids exist.
	 */
	private ReleaseData getReleaseProgrammatic(UUID releaseUuid, UUID orgArg,
			DgsDataFetchingEnvironment dfe) throws RelizaException {
		var requestData = DgsContext.getRequestData(dfe);
		if (!(requestData instanceof DgsWebMvcRequestData webRequestData)
				|| !(webRequestData.getWebRequest() instanceof ServletWebRequest servletWebRequest)) {
			throw new AccessDeniedException("Invalid authorization");
		}
		var authCtx = authorizationService.authenticateProgrammaticWithOrg(
				webRequestData.getHeaders(), servletWebRequest);
		var ahp = authCtx.ahp();
		if (ahp == null) throw new AccessDeniedException("Invalid authorization");
		authorizationService.validateSystemOperational(CallType.READ);
		if (null != orgArg && !orgArg.equals(authCtx.orgUuid())) {
			throw new AccessDeniedException("FreeForm key not authorized for this resource");
		}
		Optional<ReleaseData> ord = (null == releaseUuid) ? Optional.empty()
				: sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isEmpty()) throw new AccessDeniedException("FreeForm key not authorized for this resource");
		authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(ahp, PermissionFunction.RESOURCE,
				PermissionScope.RELEASE, releaseUuid, List.of(ord.get()), CallType.READ);
		return ord.get();
	}

	/**
	 * FREEFORM release lookup with two converging auth paths:
	 * <ol>
	 *   <li><b>Agent-session path</b> — caller is an AGENT-flow key
	 *       reading a release attributed to its own session. Pass
	 *       {@code sessionUuid} or {@code clientSessionId};
	 *       {@link AuthorizationService#isFreeformKeyAuthorizedForAgenticSessionRead}
	 *       verifies the calling key owns the session and the release
	 *       is attributed to it.</li>
	 *   <li><b>RESOURCE-on-release path</b> — caller is an operator-grade
	 *       FREEFORM key holding {@code PermissionFunction.RESOURCE} at
	 *       a scope that covers this release (RELEASE, BRANCH, COMPONENT,
	 *       PERSPECTIVE, or ORGANIZATION). No session attribution required.</li>
	 * </ol>
	 * Try the agent path first since this query was designed for the
	 * agent surface; on denial fall back to RESOURCE-on-release. If both
	 * fail we surface the agent-path denial (it carries the richer
	 * sessionUuid/clientSessionId context) rather than the generic
	 * "not authorized for this resource" from the RESOURCE path.
	 * Individual path denials log at INFO inside AuthorizationService;
	 * the SECURITY-level log fires here, only once BOTH paths have
	 * denied — an agent-path miss that the RESOURCE path authorizes is
	 * a legitimate read, not an alertable event.
	 */
	@DgsData(parentType = "Query", field = "agenticReleaseProgrammatic")
	public ReleaseData agenticReleaseProgrammatic(
			@InputArgument("releaseUuid") UUID releaseUuid,
			@InputArgument("sessionUuid") UUID sessionUuid,
			@InputArgument("clientSessionId") String clientSessionId,
			DgsDataFetchingEnvironment dfe) throws RelizaException {
		DgsWebMvcRequestData requestData = (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		var authCtx = authorizationService.authenticateProgrammaticWithOrg(
				requestData.getHeaders(), servletWebRequest);
		var ahp = authCtx.ahp();
		if (ahp == null) throw new AccessDeniedException("Invalid authorization");
		try {
			authorizationService.isFreeformKeyAuthorizedForAgenticSessionRead(
					ahp, sessionUuid, clientSessionId, releaseUuid);
		} catch (AccessDeniedException agentDenied) {
			ReleaseData rd = sharedReleaseService.getReleaseData(releaseUuid).orElse(null);
			if (rd == null) throw agentDenied;
			try {
				authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
						ahp, PermissionFunction.RESOURCE, PermissionScope.RELEASE,
						releaseUuid, List.of(rd), CallType.READ);
			} catch (AccessDeniedException resourceDenied) {
				log.error("SECURITY: agentic release read denied on both paths — release {} (sessionUuid={}, clientSessionId={}, org={}; agent path: {}; resource path: {})",
						releaseUuid, sessionUuid, clientSessionId, ahp.getOrgUuid(),
						agentDenied.getMessage(), resourceDenied.getMessage());
				throw agentDenied;
			}
		}
		return sharedReleaseService.getReleaseData(releaseUuid).orElse(null);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "releaseSbomExport")
	public String releaseSbomExport(
			@InputArgument("release") UUID releaseUuid,
			@InputArgument("tldOnly") Boolean tldOnly,
			@InputArgument("ignoreDev") Boolean ignoreDev,
			@InputArgument("structure") BomStructureType structure,
			@InputArgument("belongsTo") ArtifactBelongsTo belongsTo,
			@InputArgument("mediaType") BomMediaType mediaType,
			@InputArgument("excludeCoverageTypes") List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			@InputArgument("includeSupportMetadata") Boolean includeSupportMetadata,
			@InputArgument("includeInternalMetadata") Boolean includeInternalMetadata,
			@InputArgument("excludeFileComponents") Boolean excludeFileComponentsArg,
			@InputArgument("includeDevClassifiedComponents") Boolean includeDevClassifiedComponents
			) throws RelizaException, JacksonException{
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		// Parsed ONCE, here at the boundary; nothing below this line sees a nullable Boolean.
		// Both arguments absent is the pre-existing contract and must stay byte-identical --
		// the CLI and every API consumer written before these arguments existed land here.
		ExportMetadataOptions exportMetadata = ExportMetadataOptions
				.fromCallerInput(includeSupportMetadata, includeInternalMetadata,
						includeDevClassifiedComponents);
		// Two states only, null and false meaning the same: nothing but the caller decides.
		boolean excludeFileComponents = Boolean.TRUE.equals(excludeFileComponentsArg);
		ReleaseData rd = authorizeReleaseSbomRead(oud.get(), releaseUuid, exportMetadata);
		return exportReleaseSbomLogged(rd, tldOnly, ignoreDev, excludeFileComponents, structure, belongsTo, mediaType,
				excludeCoverageTypes, exportMetadata, WhoUpdated.getWhoUpdated(oud.get()));
	}

	/**
	 * The export behind the checks, for the user field and its programmatic twin alike: the
	 * download-log row, then the merged document. One body, so the two cannot drift.
	 */
	private String exportReleaseSbomLogged(ReleaseData rd, Boolean tldOnly, Boolean ignoreDev,
			boolean excludeFileComponents, BomStructureType structure, ArtifactBelongsTo belongsTo, BomMediaType mediaType,
			List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes, ExportMetadataOptions exportMetadata,
			WhoUpdated wu) throws RelizaException, JacksonException {
		if (null == mediaType) {
			mediaType = BomMediaType.JSON;
		}
		log.debug("mediaType: {}", mediaType);
		DownloadConfig sbomConfig = DownloadConfig.builder()
				.releaseUuid(rd.getUuid())
				.tldOnly(tldOnly)
				.ignoreDev(ignoreDev)
				.excludeFileComponents(excludeFileComponents)
				.structure(structure != null ? structure.name() : null)
				.belongsTo(belongsTo != null ? belongsTo.name() : null)
				.mediaType(mediaType.name())
				.excludeCoverageTypes(excludeCoverageTypes != null
						? excludeCoverageTypes.stream().map(Enum::name).toList() : null)
				// Through the enum's own wire form, not the raw arguments beside it: the
				// three-state choice is the parsed value this export actually ran under, and
				// two independent renderings of one fact is how a log stops matching the
				// document it describes.
				.includeSupportMetadata(exportMetadata.supportMetadata().toCallerInput())
				.includeInternalMetadata(exportMetadata.internalMetadata().toCallerInput())
				.includeDevClassifiedComponents(exportMetadata.devClassifiedComponents().toCallerInput())
				.build();
		downloadLogService.createDownloadLog(rd.getOrg(), DownloadType.SBOM_EXPORT,
				DownloadSubjectType.RELEASE, rd.getUuid(), wu, sbomConfig);
		return releaseService.exportReleaseSbom(rd.getUuid(), tldOnly, ignoreDev, excludeFileComponents, belongsTo, structure, mediaType, rd.getOrg(), wu, excludeCoverageTypes, exportMetadata);
	}
	
	/**
	 * The readiness score of the merged release BOM the JSON export returns for the same
	 * arguments, as the scoring engine's report string. Behind exactly the export's checks, since a
	 * score names the components that fail; writes no download-log row, since the document never
	 * leaves the server.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releaseSbomScore")
	public String releaseSbomScore(
			@InputArgument("release") UUID releaseUuid,
			@InputArgument("tldOnly") Boolean tldOnly,
			@InputArgument("ignoreDev") Boolean ignoreDev,
			@InputArgument("structure") BomStructureType structure,
			@InputArgument("belongsTo") ArtifactBelongsTo belongsTo,
			@InputArgument("excludeCoverageTypes") List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			@InputArgument("includeSupportMetadata") Boolean includeSupportMetadata,
			@InputArgument("includeInternalMetadata") Boolean includeInternalMetadata,
			@InputArgument("excludeFileComponents") Boolean excludeFileComponentsArg,
			@InputArgument("includeDevClassifiedComponents") Boolean includeDevClassifiedComponents,
			@InputArgument("profiles") List<String> profiles
			) throws Exception {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		ExportMetadataOptions exportMetadata = ExportMetadataOptions
				.fromCallerInput(includeSupportMetadata, includeInternalMetadata,
						includeDevClassifiedComponents);
		// As for the export: two states only, parsed here.
		boolean excludeFileComponents = Boolean.TRUE.equals(excludeFileComponentsArg);
		ReleaseData rd = authorizeReleaseSbomRead(oud.get(), releaseUuid, exportMetadata);
		return sbomScoreService.scoreRelease(rd, tldOnly, ignoreDev, excludeFileComponents,
				belongsTo, structure, excludeCoverageTypes,
				exportMetadata, WhoUpdated.getWhoUpdated(oud.get()), profiles);
	}

	/**
	 * The checks in front of the merged release BOM, shared by the export and the score so the two
	 * cannot drift: ARTIFACT_DOWNLOAD on the release, then the per-export metadata flags.
	 *
	 * <p>An unknown release is refused like one the caller may not read: the authorization sees no
	 * object and answers {@code Not authorized}. The list is built null-tolerant on purpose;
	 * {@code List.of(null)} threw before the check and surfaced as an internal error.
	 *
	 * <p>The flags are refused BEFORE the merge runs, and never silently downgraded to a stripped
	 * document: a caller who named the support disclosure and received an export without it cannot
	 * tell that from an export where nothing was attested.
	 */
	private ReleaseData authorizeReleaseSbomRead(UserData ud, UUID releaseUuid, ExportMetadataOptions exportMetadata)
			throws RelizaException {
		ReleaseData rd = null == releaseUuid ? null : sharedReleaseService.getReleaseData(releaseUuid).orElse(null);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.ARTIFACT_DOWNLOAD,
				PermissionScope.RELEASE, releaseUuid, Collections.singletonList(rd), CallType.READ);
		if (null == rd) {
			// Only a global administrator gets here for a release that does not exist.
			throw new RelizaException("Release not found");
		}
		supportInjectionService.assertExportMetadataRequestable(rd.getOrg(), exportMetadata);
		return rd;
	}

	/**
	 * {@code releaseSbomExport} for the programmatic endpoint (task SCORE-24): the same document,
	 * download-log row and cache write, for a Free Form or personal key, its exchanged token, a CLI
	 * login or a federated token. The release is named by uuid, or by component and version.
	 */
	@DgsData(parentType = "Mutation", field = "releaseSbomExportProgrammatic")
	public String releaseSbomExportProgrammatic(DgsDataFetchingEnvironment dfe,
			@InputArgument("release") UUID releaseUuid,
			@InputArgument("componentId") String componentReference,
			@InputArgument("version") String version,
			@InputArgument("tldOnly") Boolean tldOnly,
			@InputArgument("ignoreDev") Boolean ignoreDev,
			@InputArgument("structure") BomStructureType structure,
			@InputArgument("belongsTo") ArtifactBelongsTo belongsTo,
			@InputArgument("mediaType") BomMediaType mediaType,
			@InputArgument("excludeCoverageTypes") List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			@InputArgument("includeSupportMetadata") Boolean includeSupportMetadata,
			@InputArgument("includeInternalMetadata") Boolean includeInternalMetadata,
			@InputArgument("excludeFileComponents") Boolean excludeFileComponentsArg,
			@InputArgument("includeDevClassifiedComponents") Boolean includeDevClassifiedComponents
			) throws RelizaException, JacksonException {
		ExportMetadataOptions exportMetadata = ExportMetadataOptions
				.fromCallerInput(includeSupportMetadata, includeInternalMetadata,
						includeDevClassifiedComponents);
		boolean excludeFileComponents = Boolean.TRUE.equals(excludeFileComponentsArg);
		KeyReleaseSbomRead read = authorizeReleaseSbomReadByKey(dfe, releaseUuid, componentReference, version, exportMetadata);
		return exportReleaseSbomLogged(read.release(), tldOnly, ignoreDev, excludeFileComponents, structure, belongsTo,
				mediaType, excludeCoverageTypes, exportMetadata, read.whoUpdated());
	}

	/**
	 * {@code releaseSbomScore} for the programmatic endpoint (task SCORE-24): the release named as
	 * for {@link #releaseSbomExportProgrammatic}, behind the same checks; no download-log row, as
	 * for the user field.
	 */
	@DgsData(parentType = "Query", field = "releaseSbomScoreProgrammatic")
	public String releaseSbomScoreProgrammatic(DgsDataFetchingEnvironment dfe,
			@InputArgument("release") UUID releaseUuid,
			@InputArgument("componentId") String componentReference,
			@InputArgument("version") String version,
			@InputArgument("tldOnly") Boolean tldOnly,
			@InputArgument("ignoreDev") Boolean ignoreDev,
			@InputArgument("structure") BomStructureType structure,
			@InputArgument("belongsTo") ArtifactBelongsTo belongsTo,
			@InputArgument("excludeCoverageTypes") List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
			@InputArgument("includeSupportMetadata") Boolean includeSupportMetadata,
			@InputArgument("includeInternalMetadata") Boolean includeInternalMetadata,
			@InputArgument("excludeFileComponents") Boolean excludeFileComponentsArg,
			@InputArgument("includeDevClassifiedComponents") Boolean includeDevClassifiedComponents,
			@InputArgument("profiles") List<String> profiles
			) throws Exception {
		ExportMetadataOptions exportMetadata = ExportMetadataOptions
				.fromCallerInput(includeSupportMetadata, includeInternalMetadata,
						includeDevClassifiedComponents);
		boolean excludeFileComponents = Boolean.TRUE.equals(excludeFileComponentsArg);
		KeyReleaseSbomRead read = authorizeReleaseSbomReadByKey(dfe, releaseUuid, componentReference, version, exportMetadata);
		return sbomScoreService.scoreRelease(read.release(), tldOnly, ignoreDev, excludeFileComponents,
				belongsTo, structure, excludeCoverageTypes, exportMetadata, read.whoUpdated(), profiles);
	}

	/** The release a key may read the merged SBOM of, and who the key acts as. */
	private record KeyReleaseSbomRead(ReleaseData release, WhoUpdated whoUpdated) {}

	static final String RELEASE_SELECTION_MESSAGE = "Name the release by release, or by componentId and version";

	/**
	 * {@link #authorizeReleaseSbomRead} for a programmatic caller: ARTIFACT_DOWNLOAD on the release
	 * from the key's own grants (a CLI login or a personal key also within its person's), then the
	 * metadata flags. Only Free Form, personal and federated credentials, verified before anything
	 * else, pass; the legacy component and organization keys are refused.
	 *
	 * <p>An unknown release uuid is refused as one the key may not read. A version the component
	 * does not have is "Release not found" only for a key that may download on that component;
	 * any other key is refused the same way as for a release it may not read, so a key learns
	 * nothing about another organization's (or another team's) versions.
	 */
	private KeyReleaseSbomRead authorizeReleaseSbomReadByKey(DgsDataFetchingEnvironment dfe, UUID releaseUuid,
			String componentReference, String version, ExportMetadataOptions exportMetadata) throws RelizaException {
		DgsWebMvcRequestData requestData = (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		ProgrammaticAuthContext authCtx = authorizationService.authenticateProgrammaticWithOrg(requestData.getHeaders(), servletWebRequest);
		var ahp = authCtx.ahp();
		if (null == ahp) throw new AccessDeniedException("Invalid authorization type");
		// The credential first, then the system state (TPF-34), before anything is looked up by name:
		// a Basic key reaches this resolver unverified (the filter verifies bearer tokens only), and the
		// name lookup below answers differently for names that exist. Refuses the legacy key types too.
		authorizationService.verifyProgrammaticKey(ahp);
		authorizationService.validateSystemOperational(CallType.READ);
		authorizationService.rbacKeyOfOrg(ahp, authCtx.orgUuid(), CallType.READ);
		boolean byComponent = StringUtils.isNotBlank(componentReference);
		boolean byVersion = StringUtils.isNotBlank(version);
		if (null == releaseUuid ? !(byComponent && byVersion) : (byComponent || byVersion)) {
			throw new RelizaException(RELEASE_SELECTION_MESSAGE);
		}
		ReleaseData rd;
		if (null != releaseUuid) {
			rd = sharedReleaseService.getReleaseData(releaseUuid).orElse(null);
		} else {
			UUID componentUuid = componentService.resolveComponentReference(componentReference, ahp, authCtx.orgUuid());
			rd = releaseService.getReleaseDataByComponentAndVersion(componentUuid, version).orElse(null);
			if (null == rd) {
				ComponentData cd = getComponentService.getComponentData(componentUuid).orElse(null);
				authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(ahp, PermissionFunction.ARTIFACT_DOWNLOAD,
						PermissionScope.COMPONENT, componentUuid, Collections.singletonList(cd), CallType.READ);
				throw new RelizaException("Release not found");
			}
			releaseUuid = rd.getUuid();
		}
		FreeformKeyVerification verified = authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(ahp,
				PermissionFunction.ARTIFACT_DOWNLOAD, PermissionScope.RELEASE, releaseUuid,
				Collections.singletonList(rd), CallType.READ);
		supportInjectionService.assertExportMetadataRequestable(rd.getOrg(), exportMetadata);
		return new KeyReleaseSbomRead(rd, verified.whoUpdated());
	}

	/**
	 * Generate VDR with CE-compatible snapshot types (DATE, LIFECYCLE).
	 * For approval-based snapshots (SaaS-only), use releaseVdrExportWithApproval mutation.
	 * 
	 * @param releaseUuid Release UUID
	 * @param includeSuppressed Whether to include suppressed vulnerabilities
	 * @param upToDate Optional explicit cutoff date
	 * @param targetLifecycle Optional lifecycle to snapshot at
	 * @return VDR JSON string
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "releaseVdrExport")
	public String releaseVdrExport(
			@InputArgument("release") UUID releaseUuid,
			@InputArgument("includeSuppressed") Boolean includeSuppressed,
			@InputArgument("upToDate") ZonedDateTime upToDate,
			@InputArgument("targetLifecycle") ReleaseLifecycle targetLifecycle) throws Exception {
		
		// Validate that only one cut-off date parameter is provided
		if (upToDate != null && targetLifecycle != null) {
			throw new IllegalArgumentException("Only one cut-off date parameter (upToDate or targetLifecycle) can be specified at a time");
		}
		
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		
		RelizaObject ro = null;
		if (null != releaseUuid) {
			var rlzOpt = sharedReleaseService.getReleaseData(releaseUuid);
			if (rlzOpt.isPresent()) {
				ro = rlzOpt.get();
			}
		}
		
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.ARTIFACT_DOWNLOAD, PermissionScope.RELEASE, releaseUuid, List.of(ro), CallType.READ);
		ReleaseData rd = (ReleaseData) ro;
		WhoUpdated wuVdr = WhoUpdated.getWhoUpdated(oud.get());
		DownloadConfig vdrConfig = DownloadConfig.builder()
				.releaseUuid(releaseUuid)
				.includeSuppressed(includeSuppressed)
				.upToDate(upToDate)
				.targetLifecycle(targetLifecycle != null ? targetLifecycle.name() : null)
				.build();
		downloadLogService.createDownloadLog(rd.getOrg(), DownloadType.VDR_EXPORT,
				DownloadSubjectType.RELEASE, releaseUuid, wuVdr, vdrConfig);
		// CE-compatible: date or lifecycle snapshots only
		return releaseService.generateVdr(rd, includeSuppressed, upToDate, targetLifecycle);
	}

	/**
	 * Generate a CycloneDX 1.6 VEX document with CE-compatible snapshot types (DATE, LIFECYCLE).
	 * For approval-based snapshots (SaaS-only), a separate mutation will be added under B.1b.
	 *
	 * @param releaseUuid Release UUID
	 * @param includeSuppressed Whether to include suppressed vulnerabilities (FALSE_POSITIVE, NOT_AFFECTED, RESOLVED)
	 * @param includeInTriage Whether to include IN_TRIAGE statements; default false per CISA guidance
	 * @param upToDate Optional explicit cutoff date
	 * @param targetLifecycle Optional lifecycle to snapshot at
	 * @return CycloneDX VEX JSON string
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "releaseCdxVexExport")
	public String releaseCdxVexExport(
			@InputArgument("release") UUID releaseUuid,
			@InputArgument("includeSuppressed") Boolean includeSuppressed,
			@InputArgument("includeInTriage") Boolean includeInTriage,
			@InputArgument("upToDate") ZonedDateTime upToDate,
			@InputArgument("targetLifecycle") ReleaseLifecycle targetLifecycle) throws Exception {

		if (upToDate != null && targetLifecycle != null) {
			throw new IllegalArgumentException("Only one cut-off date parameter (upToDate or targetLifecycle) can be specified at a time");
		}

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);

		RelizaObject ro = null;
		if (null != releaseUuid) {
			var rlzOpt = sharedReleaseService.getReleaseData(releaseUuid);
			if (rlzOpt.isPresent()) {
				ro = rlzOpt.get();
			}
		}

		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.ARTIFACT_DOWNLOAD, PermissionScope.RELEASE, releaseUuid, List.of(ro), CallType.READ);
		ReleaseData rd = (ReleaseData) ro;
		WhoUpdated wuVex = WhoUpdated.getWhoUpdated(oud.get());
		DownloadConfig vexConfig = DownloadConfig.builder()
				.releaseUuid(releaseUuid)
				.includeSuppressed(includeSuppressed)
				.includeInTriage(includeInTriage)
				.upToDate(upToDate)
				.targetLifecycle(targetLifecycle != null ? targetLifecycle.name() : null)
				.build();
		downloadLogService.createDownloadLog(rd.getOrg(), DownloadType.VEX_EXPORT,
				DownloadSubjectType.RELEASE, releaseUuid, wuVex, vexConfig);
		return releaseService.generateCdxVex(rd, includeSuppressed, includeInTriage, upToDate, targetLifecycle);
	}

	/**
	 * Generate an OpenVEX 0.2.0 document for a release. Reuses the CycloneDX VEX enrichment
	 * + snapshot + filtering pipeline; see {@link OpenVexService#generateOpenVex}.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "releaseOpenVexExport")
	public String releaseOpenVexExport(
			@InputArgument("release") UUID releaseUuid,
			@InputArgument("includeSuppressed") Boolean includeSuppressed,
			@InputArgument("includeInTriage") Boolean includeInTriage,
			@InputArgument("upToDate") ZonedDateTime upToDate,
			@InputArgument("targetLifecycle") ReleaseLifecycle targetLifecycle) throws Exception {

		if (upToDate != null && targetLifecycle != null) {
			throw new IllegalArgumentException("Only one cut-off date parameter (upToDate or targetLifecycle) can be specified at a time");
		}

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);

		RelizaObject ro = null;
		if (null != releaseUuid) {
			var rlzOpt = sharedReleaseService.getReleaseData(releaseUuid);
			if (rlzOpt.isPresent()) {
				ro = rlzOpt.get();
			}
		}

		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.ARTIFACT_DOWNLOAD, PermissionScope.RELEASE, releaseUuid, List.of(ro), CallType.READ);
		ReleaseData rd = (ReleaseData) ro;
		WhoUpdated wuOpenVex = WhoUpdated.getWhoUpdated(oud.get());
		DownloadConfig openVexConfig = DownloadConfig.builder()
				.releaseUuid(releaseUuid)
				.includeSuppressed(includeSuppressed)
				.includeInTriage(includeInTriage)
				.upToDate(upToDate)
				.targetLifecycle(targetLifecycle != null ? targetLifecycle.name() : null)
				.build();
		downloadLogService.createDownloadLog(rd.getOrg(), DownloadType.VEX_EXPORT,
				DownloadSubjectType.RELEASE, releaseUuid, wuOpenVex, openVexConfig);
		return openVexService.generateOpenVex(rd, includeSuppressed, includeInTriage, upToDate, targetLifecycle);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releaseTagKeys")
	public Set<String> getReleaseTagKeys(@InputArgument("orgUuid") UUID orgUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.ESSENTIAL_READ);
		return releaseService.findDistinctReleaseTagKeysOfOrg(orgUuid);
	}
	
	/**
	 * Filters for now are mutually exclusive
	 * @param branchFilter
	 * @param orgFilter
	 * @param releaseFilter
	 * @param numRecords
	 * @return
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releases")
	public List<ReleaseData> getReleases(
			@InputArgument("branchFilter") UUID branchFilter,
			@InputArgument("orgFilter") UUID orgFilter,
			@InputArgument("releaseFilter") List<UUID> releaseFilter,
			@InputArgument("numRecords") Integer numRecords,
			DgsDataFetchingEnvironment dfe) throws RelizaException
	{
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		
		RelizaObject ro = null;
		if (null != branchFilter) {
			var obd = branchService.getBranchData(branchFilter);
			ro = obd.isPresent() ? obd.get() : null;
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchFilter, List.of(ro), CallType.READ);
		} else if (null != orgFilter && (null == releaseFilter || releaseFilter.isEmpty())) {
			var od = getOrganizationService.getOrganizationData(orgFilter);
			ro = od.isPresent() ? od.get() : null;
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgFilter, List.of(ro), CallType.READ);
		} else if (null != orgFilter) {
			var od = getOrganizationService.getOrganizationData(orgFilter);
			ro = od.isPresent() ? od.get() : null;
			Set<UUID> releaseFilterSet = new HashSet<>(releaseFilter);
			List<RelizaObject> rosCandidates = releaseFilterSet.stream().map(x -> (RelizaObject) sharedReleaseService.getReleaseData(x).get()).toList();
			List<RelizaObject> ros = new LinkedList<>(rosCandidates);
			ros.add(ro);
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgFilter, ros, CallType.READ);
		} else {
			throw new AccessDeniedException("Illegal input");
		}
		
		// Load the heavy metrics detail arrays only when the query actually
		// selects them; otherwise serve totals from the light view (avoids
		// reading/deserializing vulnerabilityDetails/violationDetails/weaknessDetails
		// for every release in the list).
		boolean needsMetricsDetails = selectsAny(dfe.getSelectionSet(), RELEASE_METRICS_ROW_SELECTIONS);
		List<ReleaseData> retRel = new LinkedList<>();
		if (null != branchFilter) {
			log.debug("num of release records in get releases dto = " + numRecords);
			retRel = needsMetricsDetails
					? sharedReleaseService.listReleaseDataOfBranch(branchFilter, numRecords, true)
					: sharedReleaseService.listReleaseDataOfBranchLight(branchFilter, numRecords, true);
			// TODO: combination of branchfilter and releasefilter
		} else if (null != orgFilter) {
			if (null != releaseFilter) {
				retRel = needsMetricsDetails
						? sharedReleaseService.getReleaseDataList(releaseFilter, orgFilter)
						: sharedReleaseService.getReleaseDataListLight(releaseFilter, orgFilter);
			} else {
				retRel = releaseService.listReleaseDataOfOrg(orgFilter, false);
			}
		}
		return retRel;
	}
	
	/**
	 * New datafetcher for componentChangelog query using sealed interface pattern.
	 * Returns either NoneChangelog or AggregatedChangelog based on aggregation type.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "componentChangelog")
	public ComponentChangelog componentChangelog(DgsDataFetchingEnvironment dfe,
			@InputArgument("release1") UUID uuid1,
			@InputArgument("release2") UUID uuid2,
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("aggregated") AggregationType aggregated,
			@InputArgument("timeZone") String timeZone
		) throws RelizaException {

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var rd1 = sharedReleaseService.getReleaseData(uuid1, orgUuid).get();
		var rd2 = sharedReleaseService.getReleaseData(uuid2, orgUuid).get();
		List<RelizaObject> ros = List.of(rd1, rd2);
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE, uuid1, ros, CallType.READ);
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE, uuid2, ros, CallType.READ);
		
		return changelogService.getComponentChangelog(uuid1, uuid2, orgUuid, aggregated, timeZone);
	}
	
	/**
	 * Datafetcher for componentChangelogByDate query using sealed interface pattern.
	 * Returns either NoneChangelog or AggregatedChangelog based on aggregation type.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "componentChangelogByDate")
	public ComponentChangelog componentChangelogByDate(DgsDataFetchingEnvironment dfe,
			@InputArgument("componentUuid") UUID componentUuid,
			@InputArgument("branchUuid") UUID branchUuid,
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("aggregated") AggregationType aggregated,
			@InputArgument("timeZone") String timeZone,
			@InputArgument("dateFrom") ZonedDateTime dateFrom,
			@InputArgument("dateTo") ZonedDateTime dateTo
		) throws RelizaException {

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		
		List<RelizaObject> ros = new LinkedList<>();
		ComponentData cd = getComponentService.getComponentData(componentUuid).get();
		ros.add(cd);
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, componentUuid, ros, CallType.READ);
		if (null != branchUuid) {
			BranchData bd = branchService.getBranchData(branchUuid).get();
			ros.add(bd);
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, ros, CallType.READ);
		}
		
		return changelogService.getComponentChangelogByDate(
			componentUuid, branchUuid, orgUuid, aggregated, timeZone, dateFrom, dateTo);
	}
	
	/**
	 * Datafetcher for organizationChangelogByDate query using sealed interface pattern.
	 * Returns either NoneOrganizationChangelog or AggregatedOrganizationChangelog based on aggregation type.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "organizationChangelogByDate")
	public OrganizationChangelog organizationChangelogByDate(DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid,
			@InputArgument("dateFrom") ZonedDateTime dateFrom,
			@InputArgument("dateTo") ZonedDateTime dateTo,
			@InputArgument("aggregated") AggregationType aggregated,
			@InputArgument("timeZone") String timeZone
		) throws RelizaException {

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

		var oud = userService.getUserDataByAuth(auth);
		
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).get();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(ro, pd), CallType.READ);
		}
		OrganizationChangelog oc = changelogService.getOrganizationChangelogByDate(
			orgUuid, perspectiveUuid, dateFrom, dateTo, aggregated, timeZone);

		return oc;
	}

	/**
	 * Paginated drill-down for ONE finding's attribution bucket (the "+N more" expansion behind the
	 * preview-capped inline lists on the changelog *WithAttribution types). Authorizes at org / perspective
	 * scope exactly like organizationChangelogByDate; component/branch narrowing is a display filter within
	 * that boundary.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "findingAttributionByDate")
	public ComponentAttributionPage findingAttributionByDate(DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("componentUuid") UUID componentUuid,
			@InputArgument("branchUuid") UUID branchUuid,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid,
			@InputArgument("dateFrom") ZonedDateTime dateFrom,
			@InputArgument("dateTo") ZonedDateTime dateTo,
			@InputArgument("findingKind") ChangelogFindingKind findingKind,
			@InputArgument("findingKey") String findingKey,
			@InputArgument("bucket") FindingAttributionBucket bucket,
			@InputArgument("page") Integer page,
			@InputArgument("pageSize") Integer pageSize
		) throws RelizaException {

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).get();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(ro, pd), CallType.READ);
		}
		return changelogService.getFindingAttributionPage(orgUuid, componentUuid, branchUuid, perspectiveUuid,
			dateFrom, dateTo, findingKind, findingKey, bucket, page == null ? 0 : page, pageSize == null ? 0 : pageSize);
	}

	/**
	 * Paginated over-time timeline behind the capped inline overTimeFindingChanges (drawer source).
	 * Optional findingKey narrows to one finding. Authorizes at org / perspective scope like the changelog.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "findingChangeTimelineByDate")
	public FindingChangeTimelinePage findingChangeTimelineByDate(
			DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("componentUuid") UUID componentUuid,
			@InputArgument("branchUuid") UUID branchUuid,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid,
			@InputArgument("dateFrom") ZonedDateTime dateFrom,
			@InputArgument("dateTo") ZonedDateTime dateTo,
			@InputArgument("findingKey") String findingKey,
			@InputArgument("page") Integer page,
			@InputArgument("pageSize") Integer pageSize,
			@InputArgument("scope") FindingChangeScope scope
		) throws RelizaException {

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).get();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(ro, pd), CallType.READ);
		}
		return changelogService.getFindingChangeTimelinePage(orgUuid, componentUuid, branchUuid, perspectiveUuid,
			dateFrom, dateTo, findingKey, page == null ? 0 : page, pageSize == null ? 0 : pageSize,
			scope == null ? FindingChangeScope.RELEASE_ANCHORED : scope);
	}


	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "addReleaseManual")
	// FDAW-99: a refusal (RelizaException) rolls the whole call back
	@Transactional(rollbackFor = RelizaException.class)
	public ReleaseData addRelease(DgsDataFetchingEnvironment dfe)  throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Map<String, Object> manualReleaseInput = dfe.getArgument("release");
		ReleaseDto releaseDto = InputConversion.convert(manualReleaseInput, ReleaseDto.class, "release");
		UUID branchUuid = releaseDto.getBranch();
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject robranch = obd.isPresent() ? obd.get() : null;
		UUID orgUuid = releaseDto.getOrg();
		Optional<OrganizationData> ood = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roorg = ood.isPresent() ? ood.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, List.of(robranch, roorg), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		// A caller-supplied artifact uuid is listed only with the caller's write on every other
		// component that holds it (SCORE-52 ADR-6), checked before anything is written.
		if (null != releaseDto.getArtifacts() && !releaseDto.getArtifacts().isEmpty()) {
			artifactAttachmentGuard.refuseUnheldReference(obd.get().getOrg(), obd.get().getComponent(), null,
					releaseDto.getArtifacts(), sbomWriteAuthorityService.forUser(oud.get(), obd.get().getOrg()));
		}
		return ReleaseData.dataFromRecord(ossReleaseService.createRelease(releaseDto, wu));
	}
	

	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateReleaseLifecycle")
	public ReleaseData updateReleaseLifecycle(@InputArgument("release") UUID releaseId,
			@InputArgument("newLifecycle") ReleaseLifecycle newLifecycle) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseId);
		if (ord.isEmpty()) throw new RuntimeException("Wrong release");;
		RelizaObject ro = ord.get();
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.LIFECYCLE_UPDATE, PermissionScope.RELEASE, releaseId, List.of(ro), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		// Cancelling or rejecting a reservation ends it unbuilt, so no rule may fire for it: an
		// action held back while it was PENDING would otherwise fire now, on the cancelled release.
		// Ending a PENDING reservation, or moving an ended one between CANCELLED and REJECTED, goes
		// through endReservation, which decides on the locked row: a reservation ended unbuilt runs no
		// rules and records the person; a move between ended lifecycles keeps a hold. Any other move
		// is an ordinary change with its rules, and takes no row lock up front.
		ReleaseLifecycle current = ord.get().getLifecycle();
		boolean reservationMove = ReleaseLifecycle.isEnded(newLifecycle)
				&& (current == ReleaseLifecycle.PENDING || ReleaseLifecycle.isEnded(current));
		var r = reservationMove
				? ossReleaseService.endReservation(releaseId, newLifecycle, wu, ReservationEndedBy.PERSON)
				: ossReleaseService.updateReleaseLifecycle(releaseId, newLifecycle, wu, true);
		return ReleaseData.dataFromRecord(r);
	}

	public record BulkLifecycleUpdateResult(Integer releasesBumped, List<UUID> releaseUuids) {}

	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "bulkUpdateComponentReleaseLifecycle")
	public BulkLifecycleUpdateResult bulkUpdateComponentReleaseLifecycle(
			@InputArgument("componentUuid") UUID componentUuid,
			@InputArgument("targetLifecycle") ReleaseLifecycle targetLifecycle) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		// Ordinal-bounded validation so the rule survives future
		// CLE-driven enum additions: target must be strictly past GA.
		// Pre/at-GA targets aren't a meaningful bulk ceiling — bumping
		// to GA is the natural per-release transition, and anything
		// below GA isn't a valid post-release state anyway.
		if (targetLifecycle == null
				|| targetLifecycle.ordinal() <= ReleaseLifecycle.GENERAL_AVAILABILITY.ordinal()) {
			throw new RelizaException("targetLifecycle must be strictly past GENERAL_AVAILABILITY");
		}
		Optional<ComponentData> ocd = getComponentService.getComponentData(componentUuid);
		if (ocd.isEmpty()) throw new RelizaException("Component not found");
		RelizaObject ro = ocd.get();
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(),
				PermissionFunction.RESOURCE, PermissionScope.COMPONENT, componentUuid, List.of(ro), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		List<UUID> bumped = ossReleaseService.bulkUpdateComponentReleaseLifecycle(componentUuid, targetLifecycle, wu);
		return new BulkLifecycleUpdateResult(bumped.size(), bumped);
	}
	
	// FDAW-87: a refusal (RelizaException) rolls the whole request back
	@Transactional(rollbackFor = RelizaException.class)
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateRelease")
	public ReleaseData updateRelease(DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Map<String, Object> updateReleaseInput = dfe.getArgument("release");
		ReleaseDto releaseDto = InputConversion.convert(updateReleaseInput, ReleaseDto.class, "release");
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseDto.getUuid());
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE, releaseDto.getUuid(), List.of(ro), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		// An artifact uuid the update adds is listed only with the caller's write on every other
		// component that holds it (SCORE-52 ADR-6), checked before anything is written; a re-sent
		// list adds nothing.
		List<UUID> addedArtifacts = Utils.diffUuidLists(ord.get().getArtifacts(), releaseDto.getArtifacts()).stream()
				.filter(d -> d.diffAction() == ReleaseUpdateAction.ADDED).map(UuidDiff::object).toList();
		if (!addedArtifacts.isEmpty()) {
			artifactAttachmentGuard.refuseUnheldReference(ord.get().getOrg(), ord.get().getComponent(),
					ord.get().getUuid(), addedArtifacts, sbomWriteAuthorityService.forUser(oud.get(), ord.get().getOrg()));
		}
		ossReleaseService.updateRelease(releaseDto, wu);
		return sharedReleaseService.getReleaseData(releaseDto.getUuid()).get();
	}

	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateReleaseTagsMeta")
	public ReleaseData updateReleaseTagsMeta(DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Map<String, Object> updateReleaseInput = dfe.getArgument("release");
		ReleaseDto releaseDto = InputConversion.convert(updateReleaseInput, ReleaseDto.class, "release");
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseDto.getUuid());
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE, releaseDto.getUuid(), List.of(ro), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		ossReleaseService.updateReleaseTagsMeta(releaseDto, wu);
		return sharedReleaseService.getReleaseData(releaseDto.getUuid()).get();
	}
	
	@DgsData(parentType = "Query", field = "getReleaseByHashProgrammatic")
	public String getReleaseByHash(DgsDataFetchingEnvironment dfe,
			@InputArgument("hash") String hash, @InputArgument("componentId") String componentIdStr) throws RelizaException {
		DgsWebMvcRequestData requestData =  (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		ProgrammaticAuthContext authCtx = authorizationService.authenticateProgrammaticWithOrg(requestData.getHeaders(), servletWebRequest);
		var ahp = authCtx.ahp();
		if (null == ahp ) throw new AccessDeniedException("Invalid authorization type");
		authorizationService.verifyProgrammaticKey(ahp);
		authorizationService.validateSystemOperational(CallType.READ);

		UUID componentId = null;
		UUID orgId = null;
		if (ApiTypeEnum.COMPONENT == ahp.getType()) {
			componentId = ahp.getObjUuid();
		} else if (ahp.isRbacKey()) {
			// FREEFORM keys carry their org indirectly (resolved by
			// authenticateProgrammaticWithOrg) and require an explicit
			// componentId in the input.
			orgId = authCtx.orgUuid();
			if (StringUtils.isEmpty(componentIdStr)) {
				throw new RelizaException("Must provide component UUID as input when using a FREEFORM API key");
			}
			componentId = UUID.fromString(componentIdStr);
		} else {
			try {
				orgId = ahp.getObjUuid();
				componentId = UUID.fromString(componentIdStr);
			} catch (NullPointerException e) {
				throw new RelizaException("Must provide component UUID as input if using organization wide API access");
			}
		}
		Optional<ComponentData> ocd = getComponentService.getComponentData(componentId);

		RelizaObject ro = ocd.isPresent() ? ocd.get(): null;

		if (ApiTypeEnum.COMPONENT == ahp.getType() && ocd.isPresent()) orgId = ocd.get().getOrg();
		// FREEFORM keys gate via the per-permission scope/function path so
		// a COMPONENT-scope READ permission on this product/component
		// authorises the read; other key types stay on the legacy
		// supportedApiTypes path.
		if (ahp.isRbacKey()) {
			if (ro == null) throw new RelizaException("Component " + componentId + " not found");
			authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
					ahp, PermissionFunction.RESOURCE, PermissionScope.COMPONENT,
					ro.getUuid(), List.of(ro), CallType.READ);
		} else {
			List<ApiTypeEnum> supportedApiTypes = Arrays.asList(ApiTypeEnum.COMPONENT,
					ApiTypeEnum.ORGANIZATION, ApiTypeEnum.ORGANIZATION_RW);
			authorizationService.isApiKeyAuthorized(ahp, supportedApiTypes, orgId, CallType.READ, ro);
		}

		Optional<Deliverable> od = getDeliverableService.getDeliverableByDigestAndComponent(hash, componentId);
		// locate lowest level release referencing this artifact
		// we pass component from artifact since we already scoped artifact search to only this component in getArtifactByDigestAndComponent
		Optional<ReleaseData> ord = Optional.empty();
		if (od.isPresent()) ord = sharedReleaseService.getReleaseByOutboundDeliverable(od.get().getUuid(), orgId);
		if (ord.isEmpty()) return "{}";
		return releaseService.exportReleaseAsObom(ord.get().getUuid()).toString();
	}
	
	/**
	 * What a programmatic read of a component / product needs before it may look anything up
	 * (TPF-72 / TPF-98): the verified key, the system state, the component the reference names and
	 * the caller's authorization for it, in that order. Shared by getReleaseByReleaseVersion,
	 * getReleaseByCommit and getReleasesByCommit; getReleaseByHash keeps its own prefix (its
	 * componentId is optional and its texts differ).
	 */
	private record ProgrammaticComponentRead(AuthHeaderParse ahp, UUID orgId, UUID componentId, ComponentData component) {}

	private ProgrammaticComponentRead authorizeProgrammaticComponentRead(DgsDataFetchingEnvironment dfe,
			String componentReference) throws RelizaException {
		DgsWebMvcRequestData requestData =  (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		ProgrammaticAuthContext authCtx = authorizationService.authenticateProgrammaticWithOrg(requestData.getHeaders(), servletWebRequest);
		var ahp = authCtx.ahp();
		if (null == ahp ) throw new AccessDeniedException("Invalid authorization type");
		authorizationService.verifyProgrammaticKey(ahp);
		authorizationService.validateSystemOperational(CallType.READ);

		UUID orgId = null;
		if (ahp.isRbacKey()) {
			orgId = authCtx.orgUuid();
		} else if (ApiTypeEnum.ORGANIZATION == ahp.getType() || ApiTypeEnum.ORGANIZATION_RW == ahp.getType()) {
			orgId = ahp.getObjUuid();
		}
		// uuid, or the unique name for org-scoped keys; component keys resolve to
		// their own component and reject a mismatching uuid (see resolveComponentReference)
		UUID componentId = componentService.resolveComponentReference(componentReference, ahp, orgId);
		if (null == componentId) throw new RelizaException("Must provide component UUID or name as input");

		Optional<ComponentData> ocd = getComponentService.getComponentData(componentId);
		if (ocd.isEmpty()) {
			throw new RelizaException("Component " + componentId + " not found");
		}

		RelizaObject ro = ocd.get();
		if (null == orgId) orgId = ocd.get().getOrg();

		// FREEFORM keys gate via the per-permission scope/function path so
		// a COMPONENT-scope READ permission on this product/component
		// authorises the read; other key types stay on the legacy
		// supportedApiTypes path.
		if (ahp.isRbacKey()) {
			authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
					ahp, PermissionFunction.RESOURCE, PermissionScope.COMPONENT,
					ro.getUuid(), List.of(ro), CallType.READ);
		} else {
			List<ApiTypeEnum> supportedApiTypes = Arrays.asList(ApiTypeEnum.COMPONENT,
					ApiTypeEnum.ORGANIZATION, ApiTypeEnum.ORGANIZATION_RW);
			authorizationService.isApiKeyAuthorized(ahp, supportedApiTypes, orgId, CallType.READ, ro);
		}

		return new ProgrammaticComponentRead(ahp, orgId, componentId, ocd.get());
	}

	/**
	 * The releases of the component whose head commit is exactly commit, newest createdDate first:
	 * the entries of the component's org with that commit (one per repository that recorded it),
	 * then the releases of the org pointing at any of them as their primary sourceCodeEntry, on
	 * this component. A release that only lists the commit in its changelog range (commits[]) is
	 * not a match: the field answers "which release was built from this commit".
	 */
	private List<ReleaseData> releasesByHeadCommit(ProgrammaticComponentRead read, String commit) {
		String wanted = null == commit ? "" : commit.trim();
		if (wanted.isEmpty()) return List.of();
		Set<UUID> entries = getSourceCodeEntryService.findSceUuidsByCommitAndOrg(read.orgId(), wanted);
		if (entries.isEmpty()) return List.of();
		List<ReleaseData> matches = new ArrayList<>();
		for (UUID sce : entries) {
			for (ReleaseData rd : sharedReleaseService.findReleaseDatasBySce(sce, read.orgId())) {
				if (sce.equals(rd.getSourceCodeEntry()) && read.componentId().equals(rd.getComponent())) matches.add(rd);
			}
		}
		matches.sort(new ReleaseData.ReleaseDateComparator());
		return matches;
	}

	@DgsData(parentType = "Query", field = "getReleaseByReleaseVersionProgrammatic")
	public String getReleaseByReleaseVersion(DgsDataFetchingEnvironment dfe,
			@InputArgument("version") String version, @InputArgument("componentId") String componentReference) throws RelizaException {
		ProgrammaticComponentRead read = authorizeProgrammaticComponentRead(dfe, componentReference);
		Optional<ReleaseData> ord = releaseService.getReleaseDataByComponentAndVersion(read.componentId(), version);
		if (ord.isEmpty()) return "{}";
		return releaseService.exportReleaseAsObom(ord.get().getUuid()).toString();
	}

	@DgsData(parentType = "Query", field = "getReleaseByCommitProgrammatic")
	public String getReleaseByCommit(DgsDataFetchingEnvironment dfe,
			@InputArgument("commit") String commit, @InputArgument("componentId") String componentReference) throws RelizaException {
		ProgrammaticComponentRead read = authorizeProgrammaticComponentRead(dfe, componentReference);
		List<ReleaseData> matches = releasesByHeadCommit(read, commit);
		if (matches.isEmpty()) return "{}";
		return releaseService.exportReleaseAsObom(matches.get(0).getUuid()).toString();
	}

	@DgsData(parentType = "Query", field = "getReleasesByCommitProgrammatic")
	public List<ReleaseByCommitMatch> getReleasesByCommit(DgsDataFetchingEnvironment dfe,
			@InputArgument("commit") String commit, @InputArgument("componentId") String componentReference) throws RelizaException {
		ProgrammaticComponentRead read = authorizeProgrammaticComponentRead(dfe, componentReference);
		return releasesByHeadCommit(read, commit).stream()
				.map(rd -> new ReleaseByCommitMatch(rd.getUuid(), rd.getVersion(), rd.getCreatedDate())).toList();
	}

	public record ReleaseByCommitMatch(UUID uuid, String version, ZonedDateTime createdDate) {}
	
	public static record GetLatestReleaseInput (String component, UUID product, String branch,
			TagRecord tags, ReleaseLifecycle lifecycle, InputConditionGroup conditions,
			String vcsUri, String repoPath, String upToVersion, String approvedEnvironment) {}

	private BranchData resolveAddReleaseProgrammaticBranchData (final UUID componentId, final String suppliedBranchStr, WhoUpdated wu) throws RelizaException {
		UUID branchUuid = null;
		
		Optional<Branch> ob = Optional.empty();
		Optional<BranchData> obd = Optional.empty();
		if (StringUtils.isNotEmpty(suppliedBranchStr)) {
			String branchStr = Utils.cleanBranch(suppliedBranchStr);
			try {
				branchUuid = UUID.fromString(branchStr);
				ob = branchService.getBranch(branchUuid);
				obd = Optional.of(BranchData.branchDataFromDbRecord(ob.get()));
				// Unarchive if needed (UUID path — findBranchByName handles the name path)
				if (obd.get().getStatus() == StatusEnum.ARCHIVED) {
					log.info("Unarchiving branch {} ({}) due to incoming release", obd.get().getName(), branchUuid);
					branchService.unarchiveBranch(branchUuid, wu);
					ob = branchService.getBranch(branchUuid);
					obd = Optional.of(BranchData.branchDataFromDbRecord(ob.get()));
				}
			} catch (IllegalArgumentException e) {
				try {
					ob = branchService.findBranchByName(componentId, branchStr, true, wu);
				} catch (RelizaException re) {
					throw new RelizaException("Branch resolution failed: " + re.getMessage());
				}
				branchUuid = ob.get().getUuid();
				obd = Optional.of(BranchData.branchDataFromDbRecord(ob.get()));
			}
		}
		
		if (ob.isEmpty() || !obd.get().getComponent().equals(componentId)) {
			throw new RelizaException("Submitted branch or feature set is invalid for this component");
		}

		return BranchData.branchDataFromDbRecord(ob.get());
	}

	/**
	 * Parse an optional {@code pullRequest} field on a programmatic release
	 * call and upsert it as a first-class PullRequest entity, advancing the
	 * PR's head to the just-created release's SCE. The PR is keyed by
	 * (targetVcsRepository, identity) so a single PR receives appended
	 * commits across many releases (the monorepo case).
	 *
	 * Expected input shape:
	 *   identity         (string, required)        — SCM-side PR id
	 *   state            (string, required)        — OPEN | CLOSED | MERGED
	 *   title            (string, optional)
	 *   endpoint         (string, optional)        — SCM URL
	 *   sourceBranchName (string, optional)
	 *   targetBranchName (string, optional)
	 *
	 * Tolerant of missing input — returns without touching the PR table.
	 * Warns rather than throws on malformed input so a misformatted PR
	 * field doesn't fail the release create itself.
	 */
	private void applyPullRequestInputIfPresent (Map<String, Object> inputMap, BranchData bd, ReleaseData rd, WhoUpdated wu) {
		if (bd == null || rd == null) return;
		@SuppressWarnings("unchecked")
		Map<String, Object> prInput = (Map<String, Object>) inputMap.get("pullRequest");
		if (prInput == null) return;
		// Component-level VCS is a fallback for releases that have no SCE
		// yet (rare for PR flows but tolerated).
		UUID componentVcsFallback = getComponentService.getComponentData(bd.getComponent())
				.map(ComponentData::getVcs).orElse(null);
		Optional<PullRequestData> oPrd = pullRequestService.applyFromInput(prInput, rd.getOrg(),
				rd.getSourceCodeEntry(), componentVcsFallback, wu);
		// applyFromInput may have advanced the PR head to this release's
		// SCE; the saveRelease hook ran before commits[] was updated, so
		// re-run aggregation now that the new head is on the row.
		oPrd.ifPresent(prd -> pullRequestAggregatorService.recomputeForPr(prd.getUuid(), wu));
	}


	/**
	 * An addRelease input's commits, then its source code entry, in the order they are recorded,
	 * as the dtos they become (artifacts left out); the input is not modified. {@code path} is the
	 * input's name as the caller sent it ({@code release}, or {@code releases[i]} for the batch), so a
	 * refused conversion names the field. Package-private for AgentTaskInputPathsTest.
	 */
	@SuppressWarnings("unchecked")
	static List<SceDto> sceDtosToRecord(Map<String, Object> progReleaseInput, String path) {
		List<SceDto> sceDtos = new LinkedList<>();
		if (progReleaseInput.get(CommonVariables.COMMITS_FIELD) instanceof List<?> commitList) {
			for (int j = 0; j < commitList.size(); j++) {
				if (commitList.get(j) instanceof Map<?, ?> comMap) {
					Map<String, Object> withoutArtifacts = new HashMap<>((Map<String, Object>) comMap);
					withoutArtifacts.remove(CommonVariables.ARTIFACTS_FIELD);
					sceDtos.add(InputConversion.convert(withoutArtifacts, SceDto.class, path + ".commits[" + j + "]"));
				}
			}
		}
		if (progReleaseInput.get(CommonVariables.SOURCE_CODE_ENTRY_FIELD) instanceof Map<?, ?> sceMap) {
			Map<String, Object> withoutArtifacts = new HashMap<>((Map<String, Object>) sceMap);
			withoutArtifacts.remove(CommonVariables.ARTIFACTS_FIELD);
			sceDtos.add(InputConversion.convert(withoutArtifacts, SceDto.class, path + ".sourceCodeEntry"));
		}
		return sceDtos;
	}

	@DgsData(parentType = "Mutation", field = "addReleaseProgrammatic")
	// FDAW-87: a refusal (RelizaException) rolls the whole request back
	@Transactional(rollbackFor = RelizaException.class)
	public ReleaseData addReleaseProgrammatic(DgsDataFetchingEnvironment dfe) throws IOException, RelizaException, Exception {
		DgsWebMvcRequestData requestData = (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		ProgrammaticAuthContext authCtx = authorizationService.authenticateProgrammaticWithOrg(requestData.getHeaders(), servletWebRequest);
		if (null == authCtx.ahp()) throw new AccessDeniedException("Invalid authorization type");
		VerifiedProgrammaticKey vk = authorizationService.verifyProgrammaticKey(authCtx.ahp());
		authorizationService.validateSystemOperational(CallType.WRITE);
		Map<String, Object> progReleaseInput = dfe.getArgument("release");
		return createReleaseFromProgrammaticInput(progReleaseInput, "release", authCtx, vk, false);
	}

	/**
	 * Batch release create. Authenticates once, then creates every supplied
	 * release in this single @Transactional unit (all-or-nothing: any exception,
	 * checked RelizaException and IOException included, rolls the batch back).
	 * Per-release product auto-integration is deferred during creation and fired
	 * once afterwards (after commit, off-thread; the queue markers commit with the
	 * releases), deduped per affected feature set across the whole batch, so a
	 * multi-component CI build yields a single product auto-integrate rather than
	 * one per component version.
	 *
	 * <p>What the promise covers: the release records and everything written in
	 * this transaction (components, branches, releases, variants, deliverables,
	 * artifact rows, branch relinks, artifacts attached to source code entries)
	 * roll back. What is committed on its own survives a failed batch and is
	 * reused by a repeated one: the VCS repository a created component is
	 * provisioned on, source code entries (without the request's artifacts) and
	 * files already uploaded to external storage (PFA-1).
	 */
	@DgsData(parentType = "Mutation", field = "addReleasesProgrammatic")
	// PFA-1: any exception rolls the whole batch back (covers FDAW-87's refusal, RelizaException)
	@Transactional(rollbackFor = Exception.class)
	public List<ReleaseData> addReleasesProgrammatic(DgsDataFetchingEnvironment dfe) throws IOException, RelizaException, Exception {
		DgsWebMvcRequestData requestData = (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		ProgrammaticAuthContext authCtx = authorizationService.authenticateProgrammaticWithOrg(requestData.getHeaders(), servletWebRequest);
		if (null == authCtx.ahp()) throw new AccessDeniedException("Invalid authorization type");
		VerifiedProgrammaticKey vk = authorizationService.verifyProgrammaticKey(authCtx.ahp());
		authorizationService.validateSystemOperational(CallType.WRITE);
		List<Map<String, Object>> releaseInputs = dfe.getArgument("releases");
		if (null == releaseInputs || releaseInputs.isEmpty()) {
			throw new RelizaException("At least one release is required for addReleasesProgrammatic");
		}
		List<ReleaseData> created = new ArrayList<>(releaseInputs.size());
		for (int i = 0; i < releaseInputs.size(); i++) {
			created.add(createReleaseFromProgrammaticInput(releaseInputs.get(i), "releases[" + i + "]", authCtx, vk, true));
		}
		// Auto-integrate was deferred above; queue it now and fire it after commit,
		// off-thread, once per affected feature set, deduped across the whole batch
		// (autoIntegrateFeatureSetProduct resolves the latest release of each
		// dependency, so one pass picks up every release in the batch that maps to a
		// given feature set).
		ossReleaseService.autoIntegrateProductsForBatch(created);
		return created;
	}

	/**
	 * A refused auto-create rolls the whole call back. ComponentService.lockResolveAndCreate joins this
	 * resolver's transaction with rollbackFor = RelizaException, so its refusal (contended lock, two
	 * carriers found under the lock) marks the transaction rollback-only; addReleaseProgrammatic keeps the
	 * default rule (PFA-1), under which the checked refusal would be committed and answered as
	 * UnexpectedRollbackException instead of the refusal. Marking the resolver's own transaction
	 * rollback-only rolls it back quietly and lets the refusal through, with nothing of the call left.
	 * The batch resolver rolls back any exception anyway.
	 */
	private static void rollBackRefusedAutoCreate() {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
		}
	}

	/**
	 * Authorize a programmatic write to an existing component: an RBAC key by RESOURCE / COMPONENT /
	 * WRITE on it, any other key by the historic types (COMPONENT, ORGANIZATION_RW). Called for a
	 * component the first resolution found, and for one the second resolution under the creation
	 * lock found (TPF-275 D4).
	 */
	private AuthorizationResponse authorizeForExistingComponent(AuthHeaderParse ahp, ComponentData cd) throws RelizaException {
		if (ahp.isRbacKey()) {
			FreeformKeyVerification fkv = authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
					ahp, PermissionFunction.RESOURCE, PermissionScope.COMPONENT, cd.getUuid(),
					List.of(cd), CallType.WRITE);
			AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.ALLOW);
			ar.setWhoUpdated(fkv.whoUpdated());
			return ar;
		}
		return authorizationService.isApiKeyAuthorized(ahp, List.of(ApiTypeEnum.COMPONENT, ApiTypeEnum.ORGANIZATION_RW),
				cd.getOrg(), CallType.WRITE, cd);
	}

	private ReleaseData createReleaseFromProgrammaticInput(Map<String, Object> progReleaseInput, String path,
			ProgrammaticAuthContext authCtx, VerifiedProgrammaticKey vk, boolean deferAutoIntegrate)
			throws IOException, RelizaException, Exception {
		var ahp = authCtx.ahp();
		UUID authOrgUuid = authCtx.orgUuid();

		// Deprecated input: ReleaseInputProg.sceArts has been silently ignored
		// since this resolver was written — the SCE-attached artifact path is
		// sourceCodeEntry.artifacts (or commits[i].artifacts). Log loud enough
		// to track remaining callers so we can drop the schema field once the
		// CLI and SDKs catch up.
		if (progReleaseInput.containsKey("sceArts")) {
			Object scea = progReleaseInput.get("sceArts");
			int count = (scea instanceof java.util.Collection) ? ((java.util.Collection<?>) scea).size() : 0;
			if (count > 0) {
				log.warn("Deprecated ReleaseInputProg.sceArts received with {} entries; nest under sourceCodeEntry.artifacts (or commits[i].artifacts) instead — this field is ignored.", count);
			}
		}

		// Tri-state resolution: creation is legitimate ONLY on NOT_FOUND. The
		// previous catch-based flow treated EVERY resolution failure as "not
		// found" when createComponentIfMissing was set -- including AMBIGUOUS
		// (duplicate registrations for the same VCS + repoPath) -- so once two
		// duplicates existed, every CI run minted another instead of surfacing
		// the operator problem (30+ observed in prod, one per run).
		UUID componentId = null;
		ComponentService.ComponentResolution componentResolution =
				componentService.resolveComponentResolutionFromInput(progReleaseInput, authCtx);
		switch (componentResolution.status()) {
			case FOUND -> componentId = componentResolution.componentId();
			case AMBIGUOUS -> throw ComponentService.resolutionRefusal(componentResolution);
			case NOT_FOUND -> {
				Boolean createComponentIfMissing = (Boolean) progReleaseInput.get("createComponentIfMissing");
				if (Boolean.TRUE.equals(createComponentIfMissing)) {
					// Will create component after authorization is established
					ComponentService.logWillCreate(componentResolution);
				} else {
					ComponentService.logResolutionFailed(componentResolution);
					throw ComponentService.resolutionRefusal(componentResolution);
				}
			}
		}

		// Optional perspective for component creation. Only meaningful when the component
		// does not yet exist and createComponentIfMissing=true; otherwise it's ignored.
		String perspectiveStr = (String) progReleaseInput.get("perspective");
		UUID perspectiveUuid = StringUtils.isNotEmpty(perspectiveStr) ? UUID.fromString(perspectiveStr) : null;

		Optional<ComponentData> ocd = (componentId != null) ? getComponentService.getComponentData(componentId) : Optional.empty();
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;

		AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.FORBID);
		if (null != ro) {
			ar = authorizeForExistingComponent(ahp, ocd.get());
		} else if (perspectiveUuid != null) {
			// Component will be created and assigned to a perspective. Required scope on the
			// API key is WRITE on the perspective (FREEFORM keys), or any broader scope that
			// covers it. Only real perspectives are accepted.
			if (authOrgUuid == null) throw new AccessDeniedException("Invalid authorization type");
			var pd = ossPerspectiveService.requireAssignablePerspective(authOrgUuid, perspectiveUuid);
			OrganizationData od = getOrganizationService.getOrganizationData(authOrgUuid).get();
			if (ahp.isFederatedIdentity()) {
				// same gate as the no-perspective branch below: own repository and a rule that allows creation
				authorizationService.isFederatedKeyAuthorizedToCreateUnderVcs(
						ahp, authOrgUuid, (String) progReleaseInput.get("vcsUri"), List.of(od));
			}
			if (ahp.isRbacKey()) {
				FreeformKeyVerification fkv = authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
						ahp, PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid,
						List.of(od, pd), CallType.WRITE);
				ar = AuthorizationResponse.initialize(InitType.ALLOW);
				ar.setWhoUpdated(fkv.whoUpdated());
			} else {
				// Non-FREEFORM keys (ORGANIZATION_RW) keep working — they cover the perspective implicitly.
				ar = authorizationService.isApiKeyAuthorized(ahp, List.of(ApiTypeEnum.ORGANIZATION_RW),
						authOrgUuid, CallType.WRITE, od);
			}
			ro = od;
		} else {
			// Component doesn't exist yet, no perspective requested - authorize org-wide for creation.
			if (authOrgUuid == null) throw new AccessDeniedException("Invalid authorization type");
			ro = getOrganizationService.getOrganizationData(authOrgUuid).get();
			if (ahp.isFederatedIdentity()) {
				// a federated identity creates components only under the repository its token names
				FreeformKeyVerification fkv = authorizationService.isFederatedKeyAuthorizedToCreateUnderVcs(
						ahp, authOrgUuid, (String) progReleaseInput.get("vcsUri"), List.of(ro));
				ar = AuthorizationResponse.initialize(InitType.ALLOW);
				ar.setWhoUpdated(fkv.whoUpdated());
			} else if (ahp.isRbacKey()) {
				FreeformKeyVerification fkv = authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
						ahp, PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, authOrgUuid,
						List.of(ro), CallType.WRITE);
				ar = AuthorizationResponse.initialize(InitType.ALLOW);
				ar.setWhoUpdated(fkv.whoUpdated());
			} else {
				ar = authorizationService.isApiKeyAuthorized(ahp, List.of(ApiTypeEnum.ORGANIZATION_RW), authOrgUuid, CallType.WRITE, ro);
			}
		}

		// If component was not resolved, create it now (authorization was done earlier)
		if (componentId == null) {
			// Extract vcsType from sourceCodeEntry if provided
			VcsType vcsType = null;
			@SuppressWarnings("unchecked")
			Map<String, Object> sceInput = (Map<String, Object>) progReleaseInput.get("sourceCodeEntry");
			if (sceInput != null) {
				String vcsTypeStr = (String) sceInput.get("type");
				if (StringUtils.isNotEmpty(vcsTypeStr)) {
					vcsType = VcsType.resolveStringToType(vcsTypeStr);
				}
			}
			// A refused creation is a client error nothing else logs (TPF-250):
			// log it once with the call's facts and rethrow the same exception.
			ComponentService.AutoCreateResult created;
			try {
				created = componentService.createComponentIfStillMissing(progReleaseInput, authCtx, perspectiveUuid, vcsType,
						ar.getWhoUpdated());
			} catch (RelizaException e) {
				ComponentService.logAutoCreateFailed(componentResolution, authOrgUuid, e);
				rollBackRefusedAutoCreate();
				throw e;
			}
			if (created.outcome() == ComponentService.AutoCreateOutcome.FOUND_EXISTING) {
				// Another call created it while this one waited for the lock (TPF-275 D4): authorized
				// to create says nothing about writing a component another call made, so authorize
				// as for any existing component before anything is written; a perspective is ignored.
				ar = authorizeForExistingComponent(ahp, created.component());
			}
			componentId = created.component().getUuid();
			ocd = Optional.of(created.component());
		}
		
		BranchData bd = resolveAddReleaseProgrammaticBranchData(componentId, (String) progReleaseInput.get(CommonVariables.BRANCH_FIELD),
				ar.getWhoUpdated());

		@SuppressWarnings("unchecked")
		var inboundDeliverablesList = (List<Map<String,Object>>) progReleaseInput.get("inboundDeliverables");
		Utils.addReleaseProgrammaticValidateDeliverables(inboundDeliverablesList, bd);
		
		@SuppressWarnings("unchecked")
		var outboundDeliverablesList = (List<Map<String,Object>>) progReleaseInput.get("outboundDeliverables");
		Utils.addReleaseProgrammaticValidateDeliverables(outboundDeliverablesList, bd);
		
		OrganizationData od = getOrganizationService.getOrganizationData(ocd.get().getOrg()).get();
		// Rule B reads the calling key's own rights on every upload below (SCORE-52 ADR-2).
		SbomWriteAuthority authority = sbomWriteAuthorityService.forKey(vk.principal(), od.getUuid());
		
		URI endpoint = null;
		String endpointStr = (String) progReleaseInput.get(CommonVariables.ENDPOINT_FIELD);
		if (StringUtils.isNotEmpty(endpointStr)) {
			endpoint = URI.create(endpointStr);
		}
		
		Optional<SourceCodeEntryData> osced = Optional.empty();
		String version = (String) progReleaseInput.get(CommonVariables.VERSION_FIELD);
		List<UUID> commits = new LinkedList<>();

		// Refuse the whole build before anything is written: deliverables, artifacts and each
		// commit below are recorded on their own, so a refusal found at a later commit would
		// leave the earlier parts behind.
		sourceCodeEntryService.requireBuildRecordable(bd, sceDtosToRecord(progReleaseInput, path));
		
		var releaseDtoBuilder = ReleaseDto.builder()
										 .branch(bd.getUuid())
										 .org(ocd.get().getOrg());

		List<UUID> inboundDeliverables = new LinkedList<>();
		if (null != inboundDeliverablesList && !inboundDeliverablesList.isEmpty()) {
			inboundDeliverables = deliverableService.prepareListofDeliverables(inboundDeliverablesList,
					bd.getUuid(), version, authority, ar.getWhoUpdated());
		}
		
		List<UUID> artifacts = new LinkedList<>();
		if (progReleaseInput.containsKey("artifacts")) {
			@SuppressWarnings("unchecked")
			List<Map<String,Object>> artifactsList = (List<Map<String,Object>>) progReleaseInput.get("artifacts");
			// TODO allow propagation of purl from release purl
			artifacts = artifactService.uploadListOfArtifacts(od, artifactsList, new RebomOptions(ocd.get().getName(), od.getName(), version, ArtifactBelongsTo.RELEASE, null, StripBom.FALSE, null)
					.withSupplierName(SbomSupplierNames.forUpload(od, ocd.get(), null)), authority, ar.getWhoUpdated());
		}
		
		if (progReleaseInput.containsKey(CommonVariables.SOURCE_CODE_ENTRY_FIELD) || progReleaseInput.containsKey(CommonVariables.COMMITS_FIELD)) {
			ComponentData cd = getComponentService.getComponentData(bd.getComponent()).orElseThrow();
			@SuppressWarnings("unchecked")
			Map<String, Object> sceMap = progReleaseInput.containsKey(CommonVariables.SOURCE_CODE_ENTRY_FIELD) ?
					(Map<String, Object>) progReleaseInput.get(CommonVariables.SOURCE_CODE_ENTRY_FIELD) : new HashMap<>();
			
			@SuppressWarnings("unchecked")
			List<Map<String, Object>> commitList = progReleaseInput.containsKey(CommonVariables.COMMITS_FIELD) ?
					(List<Map<String, Object>>) progReleaseInput.get(CommonVariables.COMMITS_FIELD) : null;
			
			// parse list of associated commits obtained via git log with previous CI build if any (note this may include osce)
			if (commitList != null) {
				for (int j = 0; j < commitList.size(); j++) {
					var com = commitList.get(j);
					@SuppressWarnings("unchecked")
					List<Map<String, Object>> arts = (List<Map<String, Object>>) com.get("artifacts");
					com.remove("artifacts");
					SceDto sceDto = InputConversion.convert(com, SceDto.class, path + ".commits[" + j + "]");
					List<UUID> sceUploadedArts = releaseService.uploadSceArtifacts(arts, od, sceDto, cd, version, authority,
							ar.getWhoUpdated());
					var parsedCommit = releaseService.parseSceFromReleaseCreate(sceDto, sceUploadedArts, 
							bd, bd.getName(), version, ar.getWhoUpdated());
					if (parsedCommit.isPresent()) {
						commits.add(parsedCommit.get().getUuid());
					}
				}
				
				for (int i = 0; i < commitList.size(); i++) {
					var com = commitList.get(i);
					log.debug("Processing commitList element [{}]: {}", i, com);
				}
				log.debug("Current sceMap contents: {}", sceMap);

				// use the first commit of commitlist to fill in the missing fields of source code entry
				if (!commitList.isEmpty() && (
						sceMap.isEmpty() || ((String) sceMap.get(CommonVariables.COMMIT_FIELD))
												.equalsIgnoreCase((String) (commitList.get(0).get(CommonVariables.COMMIT_FIELD))))) {
					commitList.get(0).forEach((key, value) -> sceMap.merge( key, value, (v1, v2) -> v1));
				}
			}
			@SuppressWarnings("unchecked")
			List<Map<String, Object>> arts = (List<Map<String, Object>>) sceMap.get("artifacts");
			sceMap.remove("artifacts");
			SceDto sceDto = InputConversion.convert(sceMap, SceDto.class, path + ".sourceCodeEntry");
			List<UUID> sceUploadedArts = releaseService.uploadSceArtifacts(arts, od, sceDto, cd, version, authority,
					ar.getWhoUpdated());
			osced = releaseService.parseSceFromReleaseCreate(sceDto, sceUploadedArts, bd, bd.getName(), version, ar.getWhoUpdated());
		}

		releaseDtoBuilder.commits(!commits.isEmpty() ? commits : null);
		if (osced.isPresent()) {
			releaseDtoBuilder.sourceCodeEntry(osced.get().getUuid());
		}
		
		ReleaseLifecycle lifecycle = ReleaseLifecycle.ASSEMBLED;
		if (progReleaseInput.containsKey(CommonVariables.LIFECYCLE_FIELD)) {
			ReleaseLifecycle suppliedLifecycle = ReleaseLifecycle.valueOf((String) progReleaseInput.get(CommonVariables.LIFECYCLE_FIELD));
			if (null != suppliedLifecycle) {
				lifecycle = suppliedLifecycle;
			}
		}
		
		// Check if rebuildRelease flag is set
		Boolean rebuildRelease = (Boolean) progReleaseInput.get("rebuildRelease");
		boolean shouldRebuild = Boolean.TRUE.equals(rebuildRelease);
		
		// Distribution module: thread identifier / device-identity fields so the
		// CLI / programmatic callers can ship UDI-DI, GUDID, and support dates.
		if (progReleaseInput.containsKey("identifiers")) {
			releaseDtoBuilder.identifiers(InputConversion.convert(progReleaseInput.get("identifiers"),
					new tools.jackson.core.type.TypeReference<java.util.List<io.reliza.model.RearmIdentifier>>() {},
					path + ".identifiers"));
		}
		if (progReleaseInput.containsKey("gudidRecord")) {
			releaseDtoBuilder.gudidRecord(InputConversion.convert(progReleaseInput.get("gudidRecord"),
					io.reliza.model.ReleaseData.GudidRecord.class, path + ".gudidRecord"));
		}
		if (progReleaseInput.containsKey("gudidStatus")) {
			releaseDtoBuilder.gudidStatus(io.reliza.model.ReleaseData.GudidStatus.valueOf(
					(String) progReleaseInput.get("gudidStatus")));
		}
		if (progReleaseInput.containsKey("eos")) {
			releaseDtoBuilder.eos(java.time.LocalDate.parse((String) progReleaseInput.get("eos")));
		}
		if (progReleaseInput.containsKey("eol")) {
			releaseDtoBuilder.eol(java.time.LocalDate.parse((String) progReleaseInput.get("eol")));
		}
		// Declared licence override (SCORE-39 ADR-1), validated by createRelease.
		releaseDtoBuilder.licenseExpression((String) progReleaseInput.get("licenseExpression"));
		// The displayed version (FDAW-74 3.2), normalized by createRelease; omitted stays null (unchanged on a rebuild).
		releaseDtoBuilder.displayedVersion((String) progReleaseInput.get("displayedVersion"));
		try {
			releaseDtoBuilder.version(version)
							.inboundDeliverables(inboundDeliverables)
							.artifacts(artifacts)
							.lifecycle(lifecycle)
							.endpoint(endpoint);
			var rd = ReleaseData.dataFromRecord(ossReleaseService.createRelease(releaseDtoBuilder.build(),
					ar.getWhoUpdated(), shouldRebuild, deferAutoIntegrate));
			log.debug("release created: {}", rd);
			VariantData vd = variantService.getBaseVariantForRelease(rd);
			// Snapshot the OUTGOING deliverables before the clear wipes them. They are the only
			// record of what the replacement BOMs are replacing: a rebuild does not swap artifacts
			// one at a time, it discards the whole set and builds a fresh one, so after the clear
			// there is nothing left to pair against and the new BOMs would be unscanned with no
			// predecessor -- the release merge finds nothing to merge and drops to zero findings
			// until the scans land.
			Set<UUID> priorOutboundDeliverables = (shouldRebuild && null != vd.getOutboundDeliverables())
					? new LinkedHashSet<>(vd.getOutboundDeliverables()) : Set.of();
			// Clear existing outbound deliverables when rebuilding
			if (shouldRebuild) {
				variantService.clearOutboundDeliverables(vd.getUuid(), ar.getWhoUpdated());
			}
			if (null != outboundDeliverablesList && !outboundDeliverablesList.isEmpty()) {
				List<UUID> outboundDeliverables = deliverableService
						.prepareListofDeliverables(outboundDeliverablesList, bd.getUuid(), version, authority,
								ar.getWhoUpdated());
				variantService.addOutboundDeliverables(outboundDeliverables, vd.getUuid(), ar.getWhoUpdated());
				// Gated on shouldRebuild. Carry-forward only has something to do when a prior set was
				// stripped (priorOutboundDeliverables is populated only under shouldRebuild); on a first
				// create the pairing early-returns NOTHING. But carryFindingsAcrossRebuild is
				// @Transactional(REQUIRES_NEW), so reaching it unconditionally opened and committed a
				// physical transaction on EVERY addReleaseProgrammatic that carries deliverables -- the
				// hottest CI path -- to do nothing. Guarding here keeps the proxy out of that path.
				//
				// Deferred to afterCommit, and the callee is REQUIRES_NEW. The new deliverables and
				// their BOMs were created in THIS transaction, so a REQUIRES_NEW callee on its own
				// connection could not see them and would silently carry nothing; and run inline, a
				// throw would mark this transaction rollback-only and lose the whole release over an
				// optional enhancement. After commit the rows are visible and there is no transaction
				// left to poison. Carry-forward stays a best-effort improvement on the status quo:
				// anything it cannot pair simply behaves as it does today.
				if (shouldRebuild) {
					final WhoUpdated cfWu = ar.getWhoUpdated();
					final List<UUID> cfNewDeliverables = outboundDeliverables;
					final UUID cfRelease = rd.getUuid();
					if (TransactionSynchronizationManager.isSynchronizationActive()) {
						TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
							@Override
							public void afterCommit() {
								runCarryForward(priorOutboundDeliverables, cfNewDeliverables, cfWu, cfRelease);
							}
						});
					} else {
						runCarryForward(priorOutboundDeliverables, cfNewDeliverables, cfWu, cfRelease);
					}
				}
			}
			// PR upsert + head advance after the release exists so the SCE
			// UUID is available; the aggregator picks up this PR via SCE
			// matching when the release subsequently fires VALIDATE_PR.
			applyPullRequestInputIfPresent(progReleaseInput, bd, rd, ar.getWhoUpdated());
			return rd;
		} catch (RelizaException re) {
			log.warn("addReleaseProgrammatic failed for component={}, branch={}, version={}: {}",
				componentId, bd.getUuid(), version, re.getMessage());
			throw re;
		}
	}
	
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static record CreateArtifactInput(
            UUID release,
            UUID component,
            UUID deliverable,
            String releaseVersion,
            UUID sce,
            ArtifactBelongsTo belongsTo
    ) {}

	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "addArtifactManual")
	public ReleaseData addArtifactManual(DgsDataFetchingEnvironment dfe, 
		@InputArgument("artifactUuid") UUID inputArtifactUuid) throws RelizaException {

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		
		Map<String, Object> artifactInput = dfe.getArgument("artifactInput");
		if (null == artifactInput) throw new RelizaException("artifactInput: required");
		// Avoid Jackson trying to process nested 'artifact' (may contain MultipartFile) during record mapping
		Map<String, Object> convertible = new LinkedHashMap<>(artifactInput);
		@SuppressWarnings("unchecked")
		Map<String, Object> artifact = (Map<String, Object>) convertible.remove("artifact");
		CreateArtifactInput createArtifactInput = InputConversion.convert(convertible, CreateArtifactInput.class, "artifactInput");
		
		List<RelizaObject> ros = new LinkedList<>();
		
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(createArtifactInput.release());
		RelizaObject releaseRo = ord.isPresent() ? ord.get() : null;
		// TPF-44: the release alone; the component, deliverable and sce the input names are bound to it
		// below, after the authorization (no pre-authorization lookup of a named object)
		ros.add(releaseRo);

		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE, createArtifactInput.release(), ros, CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		
		ReleaseData rd = ord.get();
		// TPF-44: the artifact to replace is read after the authorization, and only one the caller may
		// write; then (TEA) a generated artifact is owned by the generator that wrote it: no new version
		// of it is uploaded here, in place or as a replacement, whichever release the call names.
		ArtifactData inputArtifact = null == inputArtifactUuid ? null : resolveReplaceableArtifact(oud.get(), rd, inputArtifactUuid);
		if (null != inputArtifactUuid) {
			sharedReleaseService.assertNotGeneratedArtifact(rd, inputArtifactUuid, inputArtifact);
		}

		ComponentData cd = getComponentService.getComponentData(rd.getComponent()).orElseThrow();
		OrganizationData od = getOrganizationService.getOrganizationData(rd.getOrg()).orElseThrow();

		ArtifactBelongsTo belongsTo = ArtifactBelongsTo.RELEASE;
		if(artifactInput.containsKey("belongsTo") && StringUtils.isNotEmpty((String)artifactInput.get("belongsTo")))
			belongsTo = ArtifactBelongsTo.valueOf((String)artifactInput.get("belongsTo"));

		// TPF-44: every object the input names besides the release must be the release's own, by the rule
		// addArtifactProgrammatic applies, before anything is uploaded or written.
		if (null != createArtifactInput.component() && !createArtifactInput.component().equals(rd.getComponent())) {
			throw new RelizaException(CommonVariables.PROGRAMMATIC_COMPONENT_NOT_FOUND_MESSAGE);
		}
		boolean toDeliverable = ArtifactBelongsTo.DELIVERABLE.equals(belongsTo) && artifactInput.containsKey("deliverable");
		boolean toSce = ArtifactBelongsTo.SCE.equals(belongsTo) && artifactInput.containsKey("sce");
		DeliverableData targetDeliverable = (toDeliverable || null != createArtifactInput.deliverable())
				? releaseService.resolveReleaseDeliverable(rd, (String) artifactInput.get("deliverable")) : null;
		SourceCodeEntryData targetSce = (toSce || null != createArtifactInput.sce())
				? releaseService.resolveReleaseSourceCodeEntry(rd, (String) artifactInput.get("sce")) : null;

		// TPF-281 (D3): the backstop refuses a marker beside a file the multipart resolver did not unpack
		MultipartFile multipartFile = null == artifact ? null : UnpackedUpload.fileOf(artifact);

		if (artifact != null) {
			artifact.remove(CommonVariables.ARTIFACT_FILE_FIELD);
			artifact.remove(CommonVariables.FILE_COMPRESSION_FIELD);
		}

		if (null == artifact) throw new RelizaException("artifactInput.artifact: required");
		// TEA out-of-scope entry #35: nested child artifacts are not supported here
		if (artifact.get("artifacts") instanceof List<?> nested && !nested.isEmpty()) {
			throw new RelizaException("artifactInput.artifact.artifacts: nested artifacts are not accepted by addArtifactManual; add each artifact with its own call");
		}
		// FDAW-241: a file with no storage named is stored in ReARM, as on the programmatic lane (uploadDtoOf).
		if (null != multipartFile) ArtifactService.defaultUploadStorage(artifact);
		ArtifactDto artDto = InputConversion.convert(artifact, ArtifactDto.class, "artifactInput.artifact");
		artDto.resolveImportAliases();
		artDto.setOrg(rd.getOrg());
		if(null!= inputArtifactUuid){
			artDto.setUuid(inputArtifactUuid);
			// artDto = artifactService.getArtifactData(artifactUuid);
		}
		// validations
		List<String> validationErrors =  new ArrayList<>();

		if(null == artDto.getType()){
			validationErrors.add("Artifact Type is required.");
		}

		if(null == artDto.getDisplayIdentifier()){
			validationErrors.add("Display Identifier is required.");
		}
		// bomFormat is auto-detected from file content when a file is uploaded;
		// only require it when no file is present (externally stored artifacts)
		if(ArtifactType.BOM.equals(artDto.getType())
			|| ArtifactType.VEX.equals(artDto.getType())
			|| ArtifactType.VDR.equals(artDto.getType())
			|| ArtifactType.ATTESTATION.equals(artDto.getType())
		){
			if(null == artDto.getBomFormat() && multipartFile == null)
			{
				validationErrors.add("Bom Format must be specified");
			}
		}
		
		if(StoredIn.EXTERNALLY.equals(artDto.getStoredIn())
			&& (null == artDto.getDownloadLinks() || artDto.getDownloadLinks().isEmpty()))
		{
			validationErrors.add("External Artifacts must specify at least one Download Link");
		}

		if(!validationErrors.isEmpty()){
			throw new RelizaException(validationErrors.stream().collect(Collectors.joining(", ")));
		}

		boolean runsImport = importRegistry.isImportable(artDto.getType()) && multipartFile != null;
		if (runsImport) {
			importRegistry.verifyPreconditions(List.of(artDto.getType()), rd);
		}

		UUID artId = null;

		// The attachment's own reference and supplier go to rebom (SCORE-30 ADR-12, ADR-13): the
		// deliverable's SHA-256 digest or the source code entry's commit, never the artifact's own
		// digests, which are the uploaded file's.
		String purl = null;
		String hash = null;
		String supplierName;
		if(toDeliverable){
			purl = SidPurlUtils.pickPreferredPurl(targetDeliverable.getIdentifiers())
					.map(RearmIdentifier::getIdValue).orElse(null);
			hash = targetDeliverable.sha256Reference().orElse(null);
			supplierName = SbomSupplierNames.forUpload(od, cd, targetDeliverable);
		} else if(toSce){
			// TODO purl for sce
			hash = targetSce.getCommit();
			supplierName = SbomSupplierNames.forUpload(od, cd, null);
		} else { // belongs to release
			purl = SidPurlUtils.pickPreferredPurl(ord.get().getIdentifiers())
					.map(RearmIdentifier::getIdValue).orElse(null);
			supplierName = SbomSupplierNames.forUpload(od, cd, null);
		}

		// FDAW-211 3.5 step 3: a new file bound to the release itself is stored with the calls the release VEX
		// import makes too (ReleaseService.uploadNewReleaseArtifact uploads it and adds it to the release).
		boolean storedOnRelease = multipartFile != null && null == inputArtifactUuid && !toDeliverable && !toSce;
		if (storedOnRelease) {
			artDto.setOrg(rd.getOrg());
			try {
				artId = releaseService.uploadNewReleaseArtifact(artDto, multipartFile.getResource(), rd, cd, od,
						sbomWriteAuthorityService.forUser(oud.get(), rd.getOrg()), wu);
			} catch (SbomUpdateNotPermittedException e) {
				sbomUpdateGuard.recordRefusal(rd.getUuid(), cd.getUuid(), e, wu);
				throw e;
			}
		} else if (multipartFile != null) {
			artDto.setOrg(rd.getOrg());
			// FDAW-5 (C4a): a new version of a row of this release's own inventory names the release, so
			// an upload that would replace a row a package version of it pins is refused before it is
			// retained; the deliverable and source code entry lists hold nothing a version pins.
			UUID replacingOn = (null != inputArtifactUuid && !toDeliverable && !toSce) ? rd.getUuid() : null;
			try {
				artId = artifactService.uploadArtifact(artDto, multipartFile.getResource(),  new RebomOptions(cd.getName(), od.getName(), rd.getVersion(), belongsTo, hash, artDto.getStripBom(), purl)
						.withSupplierName(supplierName), sbomWriteAuthorityService.forUser(oud.get(), rd.getOrg()), wu,
						replacingOn);
			} catch (SbomUpdateNotPermittedException e) {
				// Nothing of the release is written before the upload, so the record's own
				// transaction does not wait on this one (SCORE-47 ADR-14).
				sbomUpdateGuard.recordRefusal(rd.getUuid(), cd.getUuid(), e, wu);
				throw e;
			}
		} else {
			artId = artifactService.createArtifact(artDto, wu).getUuid();
		}

		//new artifact created now attach
		// here cross check and logic for the case when the id is getting replace
		// so 1. if null != artId != inputArtifactUuid means artifact is replaced
		// if 2. null == inputArtifactUuid != artId means a new artifact created
		// if 3. null != inputArtifactUuid == artId means artifact was replaced in place, nothing needs to be done.
		if(null != artId){
			if(null == inputArtifactUuid){
				if(toDeliverable){
					deliverableService.addArtifact(targetDeliverable.getUuid(), artId, wu);
				} else if(toSce){
					UUID sceUuid = targetSce.getUuid();
					SCEArtifact sceArt = new SCEArtifact(artId,
							SourceCodeEntryData.sceArtifactComponentTag(artDto.getType(), cd.getUuid()));
					sourceCodeEntryService.addArtifact(sceUuid, sceArt, wu);
				} else if (!storedOnRelease) { //default case, attach to the release
					releaseService.addArtifact(artId, ord.get().getUuid(),  wu);
				}
			}else if(!inputArtifactUuid.equals(artId)) {

				// replace the exisiting artifact here
				if(toDeliverable){
					deliverableService.replaceArtifact(targetDeliverable.getUuid(), inputArtifactUuid, artId, wu);
				} else if(toSce){
					UUID sceUuid = targetSce.getUuid();
					SCEArtifact sceArt = new SCEArtifact(artId,
							SourceCodeEntryData.sceArtifactComponentTag(artDto.getType(), cd.getUuid()));
					SCEArtifact replaceArt = new SCEArtifact(inputArtifactUuid, cd.getUuid());
					sourceCodeEntryService.replaceArtifact(sceUuid, replaceArt, sceArt, wu);
				} else { //default case, attach to the release
					releaseService.replaceArtifact(inputArtifactUuid, artId, ord.get().getUuid(),  wu);
				}
				
				// Transfer version history from old artifact to new artifact
				sharedArtifactService.transferArtifactVersionHistory(inputArtifactUuid, artId, wu);
			} else {
				var releases = sharedReleaseService.findReleasesByReleaseArtifact(artId, rd.getOrg());
				releases.forEach(r -> acollectionService.resolveReleaseCollection(r.getUuid(), wu));
			}
			
			UUID reconcileReleaseUuid = rd.getUuid();
			TxUtils.afterCommitOrNow(() -> releaseService.reconcileMergedSbomRoutine(reconcileReleaseUuid, wu));

			if (runsImport) {
				byte[] content = null;
				try {
					content = multipartFile.getBytes();
				} catch (IOException e) {
					log.warn("Failed to read {} upload for import of artifact {}: {}",
						artDto.getType(), artId, e.getMessage());
				}
				if (content != null) {
					// SAFE-1 REQ-100/REQ-104: the signed-in user's own authority decides what takes
					// effect; the binding decides the issuer class.
					ImportOrigin origin = releaseService.importOrigin(belongsTo, rd,
							toDeliverable ? targetDeliverable.getUuid() : null);
					ImportAuthority importAuthority = importAuthorityService.forUser(oud.get(), rd.getOrg());
					importRegistry.dispatchAndRecord(artId, artDto, rd, origin, content, importAuthority, wu);
				}
			}
		}


		return sharedReleaseService.getReleaseData(ord.get().getUuid()).get();
		// TODO
		// return releaseService.addArtifacts(ord.get(), addArtifactDto.getArtifacts(), wu);
	}
	
	/**
	 * The artifact a caller may replace in place through this mutation: one of the named
	 * release's organization that the caller can write through its own owners, the
	 * components of the releases holding it (the rule updateArtifactTags applies). An
	 * artifact that is missing, of another organization, or held only by components the
	 * caller cannot write reads "not found", with one message, before anything is written.
	 * An artifact no release holds (an agent session artifact, a commit-scoped signature,
	 * an inbound deliverable with no producing release) has no owner this mutation can
	 * check and is refused the same way, global admin excepted, as updateArtifactTags
	 * refuses it: in particular, session artifacts are governed by the AGENT permission
	 * and must not become writable through RESOURCE.
	 */
	private ArtifactData resolveReplaceableArtifact(UserData ud, ReleaseData rd, UUID artifactUuid)
			throws RelizaException {
		ArtifactData ad = artifactService.getArtifactData(artifactUuid)
				.filter(a -> rd.getOrg().equals(a.getOrg()))
				.orElseThrow(() -> new RelizaException(ARTIFACT_NOT_FOUND + artifactUuid));
		Set<UUID> components = sharedReleaseService.gatherReleasesForArtifact(artifactUuid, rd.getOrg())
				.stream().map(ReleaseData::getComponent).collect(Collectors.toSet());
		boolean owned = components.isEmpty()
				? ud.isGlobalAdmin()
				: components.stream().anyMatch(c -> authorizationService.isUserAuthorizedForObject(ud,
						PermissionFunction.RESOURCE, PermissionScope.COMPONENT, c, List.of(ad), CallType.WRITE));
		if (!owned) throw new RelizaException(ARTIFACT_NOT_FOUND + artifactUuid);
		return ad;
	}

	@DgsData(parentType = "Mutation", field = "addArtifactProgrammatic")
	public ReleaseData addArtifactProg(DgsDataFetchingEnvironment dfe) throws RelizaException {		
		DgsWebMvcRequestData requestData =  (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		var ahp = authorizationService.authenticateProgrammatic(requestData.getHeaders(), servletWebRequest);
		if (null == ahp ) throw new AccessDeniedException("Invalid authorization type");
		VerifiedProgrammaticKey vk = authorizationService.verifyProgrammaticKey(ahp);
		authorizationService.validateSystemOperational(CallType.WRITE);
		
		Map<String, Object> addArtifactInput = dfe.getArgument("artifactInput");
		String version = (String) addArtifactInput.get(CommonVariables.VERSION_FIELD);
		
		// Resolve and authorize the target release (by UUID or component+version): only a release
		// of the authorized component, in the key's org; anything else reads "not found".
		ProgrammaticReleaseTarget target = programmaticReleaseTargetService.resolveProgrammaticReleaseTarget(ahp,
				(String) addArtifactInput.get(CommonVariables.COMPONENT_FIELD),
				(String) addArtifactInput.get(CommonVariables.RELEASE_FIELD), version, null);
		ReleaseData rd = target.release();
		ComponentData cd = target.component();
		WhoUpdated wu = target.whoUpdated();

		// When the caller resolved the release by UUID alone, no version was
		// supplied in the input map. Fall back to the resolved release's
		// version so it flows through to RebomOptions -- rebom rejects a null
		// version during PURL generation otherwise.
		if (StringUtils.isEmpty(version)) {
			version = rd.getVersion();
		}

		OrganizationData od = getOrganizationService.getOrganizationData(cd.getOrg()).orElseThrow();
		
		// Check the whole input before the first upload: each part below writes on its own, so a
		// refusal found later would leave the earlier parts behind.
		ProgrammaticArtifactTargets targets = releaseService.resolveProgrammaticArtifactTargets(addArtifactInput, rd);
		// Rule B reads the calling key's own rights on every upload below (SCORE-52 ADR-2).
		SbomWriteAuthority authority = sbomWriteAuthorityService.forKey(vk.principal(), cd.getOrg());
		// What an import may make take effect is the calling key's own Finding Analysis write (SAFE-1 REQ-100).
		ImportAuthority importAuthority = importAuthorityService.forKey(vk.principal(), cd.getOrg());

		// A call that attaches a BOM imports its SAFETY_CONTEXT documents after every part has
		// committed its attach and the release's reconcile marker, so their levels wait for the
		// reconcile instead of matching the previous inventory (SAFE-3 REQ-301).
		ImportDispatchTiming timing = targets.attachesInventory()
				? ImportDispatchTiming.AFTER_ALL_PARTS : ImportDispatchTiming.IN_PART;
		List<DeferredImport> deferred = new ArrayList<>();

		// Delegate artifact processing to service layer
		try {
			deferred.addAll(releaseService.processReleaseArtifacts(targets.releaseArtifacts(), rd, cd, od, version,
					authority, importAuthority, timing, wu));
			deferred.addAll(releaseService.processDeliverableArtifacts(targets.deliverableArtifacts(), rd, cd, od, version,
					authority, importAuthority, timing, wu));
			deferred.addAll(releaseService.processSceArtifacts(targets.sceArtifacts(), rd, cd, od, version,
					authority, importAuthority, timing, wu));
		} catch (SbomUpdateNotPermittedException e) {
			// The refused part's own transaction has rolled back; the earlier parts stay. Recorded
			// on the release in its own transaction (SCORE-47 ADR-14).
			sbomUpdateGuard.recordRefusal(rd.getUuid(), cd.getUuid(), e, wu);
			throw e;
		} finally {
			// Only the parts that returned (and so committed) added to the list; a refused or failed
			// part's rolled-back artifacts are never dispatched.
			releaseService.dispatchDeferredImports(deferred, rd, importAuthority, wu);
		}
		
		// Reconcile merged SBOM, from the release as stored once the attach is committed
		UUID reconcileReleaseUuid = rd.getUuid();
		TxUtils.afterCommitOrNow(() -> releaseService.reconcileMergedSbomRoutine(reconcileReleaseUuid, wu));
		
		// Return updated release
		return sharedReleaseService.getReleaseData(rd.getUuid()).get();
	}

	@DgsData(parentType = "Mutation", field = "releasecompletionfinalizerProgrammatic")
	public Boolean releasecompletionfinalizerProgrammatic(@InputArgument("release") UUID releaseId, DgsDataFetchingEnvironment dfe) throws RelizaException {
		DgsWebMvcRequestData requestData =  (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		var servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		var ahp = authorizationService.authenticateProgrammatic(requestData.getHeaders(), servletWebRequest);
		if (null == ahp ) throw new AccessDeniedException("Invalid authorization type");
		authorizationService.verifyProgrammaticKey(ahp);
		authorizationService.validateSystemOperational(CallType.WRITE);

		Optional<ReleaseData> ord = Optional.empty();
		ord = sharedReleaseService.getReleaseData(releaseId);
		if (ord.isEmpty()) throw new RelizaException("Release not found: " + releaseId);

		ReleaseData rd = ord.get();

		UUID componentId = rd.getComponent();

		Optional<ComponentData> ocd = getComponentService.getComponentData(componentId);
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;

		// FREEFORM keys carry their own scope/function permission tuples;
		// route them through isFreeformKeyAuthorizedForObjectGraphQL — the
		// same shape addReleaseProgrammatic uses, so a key that can mint a
		// release on this component can also finalize it. Other key types
		// continue through the legacy supportedApiTypes path.
		if (ahp.isRbacKey()) {
			authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(
					ahp, PermissionFunction.RESOURCE, PermissionScope.COMPONENT,
					componentId, List.of(ro), CallType.WRITE);
		} else {
			List<ApiTypeEnum> supportedApiTypes = Arrays.asList(ApiTypeEnum.COMPONENT, ApiTypeEnum.ORGANIZATION_RW);
			authorizationService.isApiKeyAuthorized(ahp, supportedApiTypes, ro.getOrg(), CallType.WRITE, ro);
		}

		releaseFinalizerService.scheduleFinalizeRelease(rd.getUuid());
		return true;
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "triggerReleasecompletionfinalizer")
	public Boolean triggerReleasecompletionfinalizer(@InputArgument("release") UUID releaseId, DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseId);
		if (ord.isEmpty()) throw new RuntimeException("Wrong release");
		RelizaObject ro = ord.get();
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE, releaseId, List.of(ro), CallType.WRITE);
		releaseFinalizerService.finalizeRelease(ord.get().getUuid());
		return true;
	}
	
	public static record SearchDigestVersionResponse (List<ReleaseData> commitReleases) {}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "exportAsObomManual")
	public String exportAsObomManual(DgsDataFetchingEnvironment dfe,
			@InputArgument("releaseUuid") UUID releaseUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.ARTIFACT_DOWNLOAD, PermissionScope.RELEASE, releaseUuid, List.of(ro), CallType.READ);
		return releaseService.exportReleaseAsObom(releaseUuid).toString();
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "exportComponentCleManual")
	public String exportComponentCleManual(@InputArgument("componentUuid") UUID componentUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ComponentData> ocd = getComponentService.getComponentData(componentUuid);
		if (ocd.isEmpty()) throw new RelizaException("Component not found");
		RelizaObject ro = ocd.get();
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(),
				PermissionFunction.ARTIFACT_DOWNLOAD, PermissionScope.COMPONENT, componentUuid, List.of(ro), CallType.READ);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		DownloadConfig cfg = DownloadConfig.builder().componentUuid(componentUuid).build();
		downloadLogService.createDownloadLog(ocd.get().getOrg(), DownloadType.CLE_EXPORT,
				DownloadSubjectType.COMPONENT, componentUuid, wu, cfg);
		var cle = teaTransformerService.transformComponentToCle(ocd.get());
		return teaTransformerService.wrapAsCleDocument(cle, ocd.get().getIdentifiers()).toString();
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "exportReleaseCleManual")
	public String exportReleaseCleManual(@InputArgument("releaseUuid") UUID releaseUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isEmpty()) throw new RelizaException("Release not found");
		RelizaObject ro = ord.get();
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(),
				PermissionFunction.ARTIFACT_DOWNLOAD, PermissionScope.RELEASE, releaseUuid, List.of(ro), CallType.READ);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		DownloadConfig cfg = DownloadConfig.builder().releaseUuid(releaseUuid).build();
		downloadLogService.createDownloadLog(ord.get().getOrg(), DownloadType.CLE_EXPORT,
				DownloadSubjectType.RELEASE, releaseUuid, wu, cfg);
		var cle = teaTransformerService.transformReleaseToCle(ord.get());
		// Identifier on the document points at the parent component's PURL
		// — the release's own identifiers are version-scoped and would
		// confuse consumers reading the CLE-doc-level identifier field.
		Optional<ComponentData> ocd = getComponentService.getComponentData(ord.get().getComponent());
		var identifiers = ocd.isPresent() ? ocd.get().getIdentifiers() : null;
		return teaTransformerService.wrapAsCleDocument(cle, identifiers).toString();
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "searchDigestVersion")
	public SearchDigestVersionResponse searchDigestVersion(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("query") String query,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid) throws RelizaException {

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		final Set<UUID> perspectiveComponentUuids;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
			perspectiveComponentUuids = null;
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).orElseThrow();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(ro, pd), CallType.READ);
			perspectiveComponentUuids = getComponentService.listComponentsByPerspective(perspectiveUuid).stream()
					.map(ComponentData::getUuid)
					.collect(Collectors.toSet());
		}
		
		List<ReleaseData> retList = new LinkedList<>();
		
		if (StringUtils.isNotEmpty(query)) {
			// handle full docker images
			if (query.contains("@sha")) {
				query = query.split("@")[1];
			}

			boolean uuidSearchPerformed = false;
			if (query.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
				UUID queryUuid = UUID.fromString(query);
				// try release UUID
				Optional<ReleaseData> byReleaseUuid = sharedReleaseService.getReleaseData(queryUuid, orgUuid);
				if (byReleaseUuid.isPresent()) {
					retList.add(byReleaseUuid.get());
				}
				// try deliverable UUID
				if (retList.isEmpty()) {
					Optional<ReleaseData> byDeliverableUuid = getDeliverableService.getDeliverableData(queryUuid)
							.flatMap(dd -> sharedReleaseService.getReleaseByOutboundDeliverable(dd.getUuid(), orgUuid));
					byDeliverableUuid.ifPresent(retList::add);
				}
				// try artifact UUID
				if (retList.isEmpty()) {
					retList.addAll(sharedReleaseService.gatherReleasesForArtifact(queryUuid, orgUuid));
				}
				uuidSearchPerformed = true;
			}

			if (!uuidSearchPerformed || retList.isEmpty()) {
				Optional<ReleaseData> optArtSearchRd = releaseService.getReleaseDataByOutboundDeliverableDigest(query, orgUuid);
				if (optArtSearchRd.isPresent()) {
					retList.add(optArtSearchRd.get());
				} else {
					// attempt version search
					retList = releaseService.listReleaseDataByVersion(query, orgUuid);
				}
				
				if (retList.isEmpty()) {
					// attempt search by commit or tag
					retList = releaseService.getReleaseDataByCommitOrTag(query, orgUuid);
				}
				if (retList.isEmpty()) {
					// finally attempt search by build id
					retList = releaseService.listReleaseDataByBuildId(query, orgUuid);
				}
			}

			// include all bundles
			if (!retList.isEmpty()) {
				// dedup map
				Map<UUID, ReleaseData> rlzUuidToRdMap = new LinkedHashMap<>();
				
				// resolve bundles
				List<ReleaseData> retListWithBundles = new LinkedList<>();
				retList.forEach(rlz -> {
					retListWithBundles.addAll(
						sharedReleaseService.greedylocateProductsOfRelease(rlz, orgUuid, true)
					);
				});
				
				retListWithBundles.forEach(rlz -> {
					rlzUuidToRdMap.put(rlz.getUuid(), rlz);
				});
				
				
				// bring back to collection
				var dedupBundles = new LinkedList<>(rlzUuidToRdMap.values());
				
				// sort
				Collections.sort(dedupBundles, new ReleaseDateComparator());
				
				// add to retList
				retList.addAll(dedupBundles);
			}
		}
		if (null != perspectiveComponentUuids) {
			retList = retList.stream()
					.filter(rd -> perspectiveComponentUuids.contains(rd.getComponent()))
					.toList();
		}
		retList = new LinkedList<>(new LinkedHashSet<>(retList));
		return new SearchDigestVersionResponse(retList);
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releasesByTags")
	public List<ReleaseData> getReleases(DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("branchUuid") UUID branchUuid,
			@InputArgument("tagKey") String tagKey,
			@InputArgument("tagValue") String tagValue,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		final Set<UUID> perspectiveComponentUuids;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
			perspectiveComponentUuids = null;
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).orElseThrow();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(ro, pd), CallType.READ);
			perspectiveComponentUuids = getComponentService.listComponentsByPerspective(perspectiveUuid).stream()
					.map(ComponentData::getUuid)
					.collect(Collectors.toSet());
		}

		List<ReleaseData> releases = releaseService.findReleasesByTags(orgUuid, branchUuid, tagKey, tagValue);
		if (null != perspectiveComponentUuids) {
			releases = releases.stream()
					.filter(rd -> perspectiveComponentUuids.contains(rd.getComponent()))
					.toList();
		}
		return releases;
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releasesByDtrackProjects")
	public List<CveSearchResultDto.ComponentWithBranches> searchReleasesByDtrackProjects(DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") final UUID orgUuid,
			@InputArgument("dtrackProjects") List<UUID> dtrackProjects,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		final Set<UUID> perspectiveComponentUuids;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
			perspectiveComponentUuids = null;
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).orElseThrow();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(ro, pd), CallType.READ);
			perspectiveComponentUuids = getComponentService.listComponentsByPerspective(perspectiveUuid).stream()
					.map(ComponentData::getUuid)
					.collect(Collectors.toSet());
		}

		List<CveSearchResultDto.ComponentWithBranches> ret = sharedReleaseService.findReleaseDatasByDtrackProjects(dtrackProjects, orgUuid);
		if (null != perspectiveComponentUuids) {
			ret = ret.stream()
					.filter(cwb -> perspectiveComponentUuids.contains(cwb.uuid()))
					.toList();
		}
		return ret;
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "sbomComponentSearch")
	public List<ComponentPurlToDtrackProject> sbomComponentSearch(DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("queries") List<Map<String, String>> queries) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;

		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.ESSENTIAL_READ);
		List<IntegrationService.SbomComponentSearchQuery> searchQueries = queries.stream()
			.map(q -> new IntegrationService.SbomComponentSearchQuery(q.get("name"), q.get("version")))
			.toList();
		return integrationService.searchDependencyTrackComponentBatch(searchQueries, orgUuid);
	}
	
	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateComponentReleasesIdentifiers")
	public Boolean updateComponentReleasesIdentifiers(@InputArgument("componentUuid") UUID compUuid) throws RelizaException{
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ComponentData> ocd = getComponentService.getComponentData(compUuid);
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, compUuid, List.of(ro), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		ossReleaseService.updateComponentReleasesWithIdentifiers(compUuid, wu);
		return true;
	}

	@DgsData(parentType = "Mutation", field = "createFeatureSetFromRelease")
	public BranchData createFeatureSetFromRelease(DgsDataFetchingEnvironment dfe,
			@InputArgument("releaseUuid") UUID releaseUuid,
			@InputArgument("featureSetName") String featureSetName) 
				throws RelizaException {

		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		Optional<ComponentData> ocd = getComponentService.getComponentData(ord.get().getComponent());
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, ord.get().getOrg(), List.of(ro, ord.get()), CallType.WRITE);
		
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());

		return releaseService.createFeatureSetFromRelease(featureSetName, ord.get(), ord.get().getOrg(), wu);
	}
	
	
	/** Sub-fields **/
	
	@DgsData(parentType = "Release", field = "branchDetails")
	public BranchData branchOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		// Degrade a dangling branch reference to null rather than .get()-throwing,
		// which surfaced as a SERVICE_ERROR that failed the whole release query.
		if (null != rd.getBranch()) {
			Optional<BranchData> obd = branchService.getBranchData(rd.getBranch());
			if (obd.isEmpty()) {
				log.warn("Release {} references a missing branch {}; degrading branchDetails to null",
						rd.getUuid(), rd.getBranch());
				return null;
			}
			return obd.get();
		}
		var obaseBranch = branchService.getBaseBranchOfComponent(rd.getComponent());
		if (obaseBranch.isEmpty()) {
			log.warn("Release {} component {} has no resolvable base branch; degrading branchDetails to null",
					rd.getUuid(), rd.getComponent());
			return null;
		}
		return BranchData.branchDataFromDbRecord(obaseBranch.get());
	}
	
	@DgsData(parentType = "Release", field = "inProducts")
	public Set<ReleaseData> productsofRelease (DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		return sharedReleaseService.greedylocateProductsOfRelease(rd);
	}

	@DgsData(parentType = "Release", field = "previousRelease")
	public ReleaseData previousReleaseOfRelease (DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		if (null == rd.getBranch()) {
			return null;
		}
		UUID prevUuid = sharedReleaseService.findPreviousReleaseStrictlyOnBranch(rd.getBranch(), rd.getUuid());
		return null == prevUuid ? null : sharedReleaseService.getReleaseData(prevUuid).orElse(null);
	}

	@DgsData(parentType = "Release", field = "nextRelease")
	public ReleaseData nextReleaseOfRelease (DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		if (null == rd.getBranch()) {
			return null;
		}
		UUID nextUuid = sharedReleaseService.findNextReleasesOfBranchForRelease(rd.getBranch(), rd.getUuid());
		return null == nextUuid ? null : sharedReleaseService.getReleaseData(nextUuid).orElse(null);
	}
	
	/**
	 * The release's metrics as stored, except for a release that is not computed (task RD4-11,
	 * TPF-307): a board's document round or a DOCUMENT release that pins nothing answers NOT_APPLICABLE
	 * with zero counts and no scan dates, so a list hides its scan state instead of showing it pending.
	 * A release that pins is served what it stores, whatever its kind, without a component read. The
	 * component read goes through the same batched loader as componentDetails, so a list pays one
	 * component query, not one per row.
	 */
	@DgsData(parentType = "Release", field = "metrics")
	public CompletionStage<DataFetcherResult<ReleaseMetricsDto>> metricsOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		if (rd == null) return CompletableFuture.completedFuture(DataFetcherResult.<ReleaseMetricsDto>newResult().build());
		if (ComponentKindPolicy.hasPins(rd)) return CompletableFuture.completedFuture(withMetricsContext(rd, rd.getMetrics()));
		if (null != rd.getDocument()) {
			return CompletableFuture.completedFuture(withMetricsContext(rd, ComponentKindPolicy.notApplicableMetrics()));
		}
		if (null == rd.getComponent()) return CompletableFuture.completedFuture(withMetricsContext(rd, rd.getMetrics()));
		DataLoader<ComponentKey, Optional<ComponentData>> dataLoader = dfe.getDataLoader("componentDetailsLoader");
		return dataLoader.load(new ComponentKey(rd.getComponent())).thenApply(ocd -> withMetricsContext(rd,
				ocd.isPresent() && !ComponentKindPolicy.isScannable(ocd.get())
						? ComponentKindPolicy.notApplicableMetrics() : rd.getMetrics()));
	}

	/**
	 * The metrics with the release's org and uuid attached as local context: {@code ReleaseMetricsDto}
	 * carries neither, the score fields below it read the org's vulnerability records (see
	 * {@link VulnerabilityScoreDataFetcher}), and {@code Vulnerability.sbomMatch} reads the release's
	 * SBOM components.
	 */
	private static DataFetcherResult<ReleaseMetricsDto> withMetricsContext(ReleaseData rd, ReleaseMetricsDto metrics) {
		return DataFetcherResult.<ReleaseMetricsDto>newResult()
				.data(metrics)
				.localContext(MetricsContext.ofRelease(rd.getOrg(), rd.getUuid()))
				.build();
	}

	@DgsData(parentType = "Release", field = "componentDetails")
	public CompletionStage<Optional<ComponentData>> projectOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		
		if (rd.getComponent() == null) {
			return CompletableFuture.completedFuture(Optional.empty());
		}
		
		DataLoader<ComponentKey, Optional<ComponentData>> dataLoader = dfe.getDataLoader("componentDetailsLoader");
		return dataLoader.load(new ComponentKey(rd.getComponent()));
	}
	
	/**
	 * The licence ReARM declares for the release's node in a merged SBOM (SCORE-39 ADR-3): the
	 * release override, else the component's, else the organization default; null when none.
	 * Read under the Release object's own read permission.
	 */
	@DgsData(parentType = "Release", field = "effectiveLicense")
	public DeclaredLicense effectiveLicenseOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		ComponentData cd = null == rd.getComponent() ? null
				: getComponentService.getComponentData(rd.getComponent()).orElse(null);
		OrganizationData od = null == rd.getOrg() ? null
				: getOrganizationService.getOrganizationData(rd.getOrg()).orElse(null);
		return DeclaredLicenses.forRelease(od, cd, rd);
	}

	@DgsData(parentType = "Release", field = "sourceCodeEntryDetails")
	public SourceCodeEntryData sceOfReleaseWithDep(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		if (rd.getSourceCodeEntry() == null) {
			return null;
		}
		// Degrade a dangling source-code-entry reference to null rather than
		// throwing: a missing SCE row previously .get()-threw here and surfaced
		// as a SERVICE_ERROR that failed the WHOLE release query. Read org-scoped,
		// so another organization's entry (stored before updateRelease checked the
		// org) degrades the same way instead of being shown.
		Optional<SourceCodeEntryData> osced = getSourceCodeEntryService
				.getReferenceableSceData(rd.getSourceCodeEntry(), rd.getOrg());
		if (osced.isEmpty()) {
			log.warn("Release {} references a source code entry {} that is missing or of another organization; "
					+ "degrading sourceCodeEntryDetails to null", rd.getUuid(), rd.getSourceCodeEntry());
			return null;
		}
		return osced.get();
	}

	@DgsData(parentType = "Release", field = "commitsDetails")
	public List<SourceCodeEntryData> commitsOfReleaseWithDep(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		if (rd.getCommits() == null || rd.getCommits().isEmpty()) {
			return new LinkedList<>();
		}
		// Skip dangling commit references rather than .get()-throwing on the
		// first missing SCE, which failed the whole release query. One org-scoped
		// read, so another organization's entry (stored before updateRelease
		// checked the org) is skipped the same way.
		List<SourceCodeEntryData> out = getSourceCodeEntryService
				.getReferenceableSceDataList(rd.getCommits(), rd.getOrg());
		int dropped = rd.getCommits().size() - out.size();
		if (dropped > 0) {
			log.warn("Release {} references {} commit source-code reference(s) that are missing or of another "
					+ "organization; omitted from commitsDetails", rd.getUuid(), dropped);
		}
		return out;
	}

	/**
	 * Release.sessions resolver — walks {@code release.commits ->
	 * SCE.agentSession} (the forward pointer set by the PR 2
	 * commit-trailer parser) and returns the distinct
	 * {@link io.reliza.model.AgentSessionData} rows. Empty list when no
	 * commits carry agent attribution. Read-only; auth already
	 * enforced on the parent Release query.
	 */
	@DgsData(parentType = "Release", field = "sessions")
	public List<io.reliza.model.AgentSessionData> sessionsOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		if (rd == null || rd.getCommits() == null || rd.getCommits().isEmpty()) {
			return new LinkedList<>();
		}
		java.util.LinkedHashSet<UUID> sessionUuids = new java.util.LinkedHashSet<>();
		// Only entries the release's org may show, like commitsDetails.
		for (SourceCodeEntryData sced : getSourceCodeEntryService.getReferenceableSceDataList(rd.getCommits(), rd.getOrg())) {
			if (sced.getAgentSession() != null) {
				sessionUuids.add(sced.getAgentSession());
			}
		}
		List<io.reliza.model.AgentSessionData> result = new LinkedList<>();
		for (UUID sUuid : sessionUuids) {
			agentSessionService.getSessionData(sUuid).ifPresent(result::add);
		}
		return result;
	}
	
	/**
	 * Release.pullRequests resolver — distinct PRs in the org whose
	 * commits[] intersects this release's commits[]. Read at query time
	 * via the same jsonb ?| operator the agent-session resolver uses.
	 * Empty list when the release has no commits or no PR touches any
	 * of them. Read-only; auth enforced on the parent Release query.
	 */
	@DgsData(parentType = "Release", field = "pullRequests")
	public List<io.reliza.model.PullRequestData> pullRequestsOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		if (rd == null || rd.getCommits() == null || rd.getCommits().isEmpty() || rd.getOrg() == null) {
			return new LinkedList<>();
		}
		String[] sceUuids = rd.getCommits().stream().map(UUID::toString).toArray(String[]::new);
		return pullRequestService.findByOrgAndAnyCommit(rd.getOrg(), sceUuids);
	}

	/**
	 * Selections of a release's metrics that need its finding rows, not just
	 * the totals-only view: the detail lists, and riskSummary, which is
	 * computed from the rows.
	 */
	static final List<String> RELEASE_METRICS_ROW_SELECTIONS = List.of(
		"metrics/vulnerabilityDetails", "metrics/violationDetails", "metrics/weaknessDetails", "metrics/riskSummary",
		"metrics/fixTargets");

	/**
	 * The same for an artifact, plus kevCount: an artifact's stored rows are
	 * never KEV-stamped, so its count is taken from the rows at read time
	 * (see ArtifactDataFetcher.metricsOfArtifact).
	 */
	static final List<String> ARTIFACT_METRICS_ROW_SELECTIONS = List.of(
		"metrics/vulnerabilityDetails", "metrics/violationDetails", "metrics/weaknessDetails", "metrics/riskSummary",
		"metrics/fixTargets", "metrics/kevCount");

	static boolean selectsAny(DataFetchingFieldSelectionSet selection, List<String> globs) {
		return globs.stream().anyMatch(selection::contains);
	}

	@DgsData(parentType = "Release", field = "artifactDetails")
	public List<ArtifactData> artifactsOfReleaseWithDep(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		return artifactDetailsInOrder(rd.getArtifacts(), dfe, rd.getUuid());
	}

	/**
	 * The artifacts ReARM generated for the release (ReleaseData.syntheticArtifacts), read the
	 * way artifactDetails reads the inventory list. Never part of artifactDetails.
	 */
	@DgsData(parentType = "Release", field = "syntheticArtifactDetails")
	public List<ArtifactData> syntheticArtifactsOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		return artifactDetailsInOrder(rd.getSyntheticArtifacts(), dfe, rd.getUuid());
	}

	private List<ArtifactData> artifactDetailsInOrder(List<UUID> artUuids, DgsDataFetchingEnvironment dfe,
			UUID releaseUuid) {
		if (null == artUuids || artUuids.isEmpty()) {
			return new LinkedList<>();
		}
		// Load the heavy metrics detail arrays only when the query selects them;
		// otherwise serve totals from the light view. Batched (was an N+1 per
		// artifact), then re-ordered to the release's artifact order with missing
		// ids skipped -- preserving prior behavior.
		boolean needsMetricsDetails = selectsAny(dfe.getSelectionSet(), ARTIFACT_METRICS_ROW_SELECTIONS);
		List<ArtifactData> loaded = needsMetricsDetails
				? artifactService.getArtifactDataList(artUuids)
				: artifactService.getArtifactDataListLight(artUuids);
		Map<UUID, ArtifactData> byId = loaded.stream()
				.collect(Collectors.toMap(ArtifactData::getUuid, a -> a, (a, b) -> a));
		List<ArtifactData> artList = new LinkedList<>();
		for (UUID artUuid : artUuids) {
			ArtifactData ad = byId.get(artUuid);
			if (ad != null) {
				artList.add(ad);
			} else {
				log.warn("Artifact not found for UUID: {}, releaseId: {}", artUuid, releaseUuid);
				// Skip missing artifacts instead of crashing
			}
		}
		return artList;
	}
	
	
	@DgsData(parentType = "Release", field = "inboundDeliverableDetails")
	public List<DeliverableData> inboundDeliverableDetailsOfReleaseWithDep(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		log.debug("fetching release deliverables for release: {}", rd);

		List<DeliverableData> artList = new LinkedList<>();
		if (null == rd.getInboundDeliverables()) {
			return artList;
		}
		// Skip dangling deliverable references rather than .get()-throwing on the
		// first missing one, which failed the whole release query.
		int missing = 0;
		for (UUID delUuid : rd.getInboundDeliverables()) {
			Optional<DeliverableData> odd = getDeliverableService.getDeliverableData(delUuid);
			if (odd.isPresent()) {
				artList.add(odd.get());
			} else {
				missing++;
			}
		}
		if (missing > 0) {
			log.warn("Release {} references {} missing inbound deliverable(s); omitted from inboundDeliverableDetails",
					rd.getUuid(), missing);
		}
		return artList;
	}
	
	@DgsData(parentType = "Release", field = "orgDetails")
	public OrganizationData orgOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		return getOrganizationService.getOrganizationData(rd.getOrg()).get();
	}
	
	@DgsData(parentType = "Release", field = "variantDetails")
	public List<VariantData> variantsOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		return variantService.getVariantsOfRelease(rd.getUuid());
	}
	
	public record ParentReleaseDto (UUID release, UUID org) {}
	
	/**
	 * DTO for intermediate failed releases between current release and last successful release.
	 */
	public record IntermediateFailedReleaseDto (
		UUID releaseUuid,
		String releaseVersion,
		ReleaseLifecycle releaseLifecycle,
		java.time.ZonedDateTime releaseCreatedDate,
		List<SourceCodeEntryData> commits
	) {}
	
	@DgsData(parentType = "Release", field = "intermediateFailedReleases")
	public List<IntermediateFailedReleaseDto> intermediateFailedReleasesOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		List<ReleaseData> failedReleases = sharedReleaseService.findIntermediateFailedReleases(rd);
		// Each failed release's source code entry first, then its commits, de-duplicated per release.
		Map<UUID, Set<UUID>> commitUuidsOf = new LinkedHashMap<>();
		for (ReleaseData fr : failedReleases) {
			Set<UUID> allCommitUuids = new LinkedHashSet<>();
			if (fr.getSourceCodeEntry() != null) {
				allCommitUuids.add(fr.getSourceCodeEntry());
			}
			if (fr.getCommits() != null && !fr.getCommits().isEmpty()) {
				allCommitUuids.addAll(fr.getCommits());
			}
			commitUuidsOf.put(fr.getUuid(), allCommitUuids);
		}
		// One org-scoped read for all of them, scoped to the org of the release being viewed like
		// commitsDetails, then split back per release.
		Set<UUID> everyCommit = commitUuidsOf.values().stream().flatMap(Set::stream)
				.collect(Collectors.toCollection(LinkedHashSet::new));
		Map<UUID, SourceCodeEntryData> visible = getSourceCodeEntryService
				.getReferenceableSceDataList(everyCommit, rd.getOrg()).stream()
				.collect(Collectors.toMap(SourceCodeEntryData::getUuid, sced -> sced, (x, y) -> x));
		
		return failedReleases.stream().map(fr -> {
			List<SourceCodeEntryData> commits = commitUuidsOf.get(fr.getUuid()).stream()
				.filter(visible::containsKey).map(visible::get).collect(Collectors.toList());
			return new IntermediateFailedReleaseDto(
				fr.getUuid(),
				fr.getVersion(),
				fr.getLifecycle(),
				fr.getCreatedDate(),
				commits
			);
		}).collect(Collectors.toList());
	}
	
	@DgsData(parentType = "Release", field = "parentReleases")
	public List<ParentReleaseDto> parentReleasesOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		return rd.getParentReleases().stream().map(x -> new ParentReleaseDto(x.getRelease(), rd.getOrg())).toList();
	}
	
	
	
	@DgsData(parentType = "Variant", field = "outboundDeliverableDetails")
	public List<DeliverableData> outboundDeliverableDetailsOfVariant (DgsDataFetchingEnvironment dfe) {
		VariantData vd = dfe.getSource();

		List<DeliverableData> artList = new LinkedList<>();
		if (null == vd.getOutboundDeliverables()) {
			return artList;
		}
		// Skip dangling deliverable references rather than .get()-throwing, which
		// failed the whole enclosing release query.
		int missing = 0;
		for (UUID delUuid : vd.getOutboundDeliverables()) {
			Optional<DeliverableData> odd = getDeliverableService.getDeliverableData(delUuid);
			if (odd.isPresent()) {
				artList.add(odd.get());
			} else {
				missing++;
			}
		}
		if (missing > 0) {
			log.warn("Variant {} references {} missing outbound deliverable(s); omitted from outboundDeliverableDetails",
					vd.getUuid(), missing);
		}
		return artList;
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "artifactReleases")
	public List<ReleaseData> getArtifactReleases(
			@InputArgument("artUuid") String artifactUuidStr) throws RelizaException
	{
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		
		UUID artifactUuid = UUID.fromString(artifactUuidStr);
		Optional<ArtifactData> oad = artifactService.getArtifactData(artifactUuid);
		RelizaObject ro = oad.isPresent() ? oad.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, oad.get().getOrg(), List.of(ro), CallType.READ);
		return sharedReleaseService.gatherReleasesForArtifact(artifactUuid, oad.get().getOrg());
	}

	@DgsData(parentType = "Release", field = "releaseCollection")
	public AcollectionData collectionOfRelease(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		return acollectionService.getLatestCollectionDataOfRelease(rd.getUuid());
	}
	
	// Data loader for release details to batch multiple release lookups
	@DgsDataLoader(name = "releaseDetailsLoader")
	public class MappedBatchLoader implements BatchLoader<ReleaseKey, Optional<ReleaseData>> {
		
		@Autowired
		private SharedReleaseService dataLoaderSharedReleaseService;
		
		@Override
		public CompletionStage<List<Optional<ReleaseData>>> load(List<ReleaseKey> keys) {
			List<Optional<ReleaseData>> results = new ArrayList<>(keys.size());
			for (ReleaseKey key : keys) {
				try {
					Optional<ReleaseData> releaseData = dataLoaderSharedReleaseService.getReleaseData(key.releaseUuid());
					results.add(releaseData);
				} catch (Exception e) {
					log.error("Error loading release data for key: " + key, e);
					results.add(Optional.empty());
				}
			}
			return CompletableFuture.completedFuture(results);
		}
	}
	
	public record ReleaseKey(UUID releaseUuid) {}
	
	public record ArtifactKey(UUID artifactUuid) {}
	
	public record ComponentKey(UUID componentUuid) {}
	
	// Data loader for artifact details to batch multiple artifact lookups
	@DgsDataLoader(name = "artifactDetailsLoader")
	public class ArtifactDetailsBatchLoader implements BatchLoader<ArtifactKey, Optional<ArtifactData>> {
		
		@Autowired
		private ArtifactService dataLoaderArtifactService;
		
		@Override
		public CompletionStage<List<Optional<ArtifactData>>> load(List<ArtifactKey> keys) {
			List<Optional<ArtifactData>> results = new ArrayList<>(keys.size());
			for (ArtifactKey key : keys) {
				try {
					Optional<ArtifactData> artifactData = dataLoaderArtifactService.getArtifactData(key.artifactUuid());
					results.add(artifactData);
				} catch (Exception e) {
					log.error("Error loading artifact data for key: " + key, e);
					results.add(Optional.empty());
				}
			}
			return CompletableFuture.completedFuture(results);
		}
	}
	
	// Data loader for component details to batch multiple component lookups
	@DgsDataLoader(name = "componentDetailsLoader")
	public class ComponentDetailsBatchLoader implements BatchLoader<ComponentKey, Optional<ComponentData>> {
		
		@Autowired
		private GetComponentService dataLoaderGetComponentService;
		
		@Override
		public CompletionStage<List<Optional<ComponentData>>> load(List<ComponentKey> keys) {
			List<Optional<ComponentData>> results = new ArrayList<>(keys.size());
			for (ComponentKey key : keys) {
				try {
					Optional<ComponentData> componentData = dataLoaderGetComponentService.getComponentData(key.componentUuid());
					results.add(componentData);
				} catch (Exception e) {
					log.error("Error loading component data for key: " + key, e);
					results.add(Optional.empty());
				}
			}
			return CompletableFuture.completedFuture(results);
		}
	}
	
	@DgsData(parentType = "FindingSourceDto", field = "releaseDetails")
	public CompletionStage<Optional<ReleaseData>> releaseDetailsOfFindingSource(DgsDataFetchingEnvironment dfe) {
		FindingSourceDto source = dfe.getSource();
		
		if (source.release() == null) {
			return CompletableFuture.completedFuture(Optional.empty());
		}
		
		DataLoader<ReleaseKey, Optional<ReleaseData>> dataLoader = dfe.getDataLoader("releaseDetailsLoader");
		return dataLoader.load(new ReleaseKey(source.release()));
	}

	@DgsData(parentType = "FindingSourceDto", field = "artifactDetails")
	public CompletionStage<Optional<ArtifactData>> artifactDetailsOfFindingSource(DgsDataFetchingEnvironment dfe) {
		FindingSourceDto source = dfe.getSource();
		
		if (source.artifact() == null) {
			return CompletableFuture.completedFuture(Optional.empty());
		}
		
		DataLoader<ArtifactKey, Optional<ArtifactData>> dataLoader = dfe.getDataLoader("artifactDetailsLoader");
		return dataLoader.load(new ArtifactKey(source.artifact()));
	}

	@DgsData(parentType = "ParentRelease", field = "releaseDetails")
	public Optional<ReleaseData> releaseDetailsOfParentRelease (DgsDataFetchingEnvironment dfe)  throws RelizaException{
		ParentReleaseDto prd = dfe.getSource();
		return releaseService.getReleaseData(prd.release(), prd.org());
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "searchReleasesByCveId")
	public CveSearchResultDto.CveSearchResult searchReleasesByCveId(
			@InputArgument("org") UUID orgUuid,
			@InputArgument("cveId") String cveId,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid,
			@InputArgument("branchScope") ReleaseBranchScope branchScope) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).get();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(ro, pd), CallType.READ);
		}
		return sharedReleaseService.findReleasesByCveId(orgUuid, cveId, perspectiveUuid,
				ReleaseBranchScope.orDefault(branchScope));
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "searchReleasesByTimeFrame")
	public List<CveSearchResultDto.ComponentWithBranches> searchReleasesByTimeFrame(
			@InputArgument("org") UUID orgUuid,
			@InputArgument("startDate") ZonedDateTime startDate,
			@InputArgument("endDate") ZonedDateTime endDate,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).get();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, List.of(ro, pd), CallType.READ);
		}
		return sharedReleaseService.findReleasesByTimeFrame(orgUuid, startDate, endDate, perspectiveUuid);
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "searchReleasesByTimeFrameAndComponent")
	public List<CveSearchResultDto.ComponentWithBranches> searchReleasesByTimeFrameAndComponent(
			@InputArgument("componentUuid") UUID componentUuid,
			@InputArgument("startDate") ZonedDateTime startDate,
			@InputArgument("endDate") ZonedDateTime endDate) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ComponentData> ocd = getComponentService.getComponentData(componentUuid);
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, componentUuid, List.of(ro), CallType.READ);
		return sharedReleaseService.findReleasesByTimeFrameAndComponent(componentUuid, startDate, endDate);
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "searchReleasesByTimeFrameAndBranch")
	public List<CveSearchResultDto.ComponentWithBranches> searchReleasesByTimeFrameAndBranch(
			@InputArgument("branchUuid") UUID branchUuid,
			@InputArgument("startDate") ZonedDateTime startDate,
			@InputArgument("endDate") ZonedDateTime endDate) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, List.of(ro), CallType.READ);
		return sharedReleaseService.findReleasesByTimeFrameAndBranch(branchUuid, startDate, endDate);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releasesByDateRange")
	public List<ReleaseData> releasesByDateRange(
			@InputArgument("org") UUID orgUuid,
			@InputArgument("startDate") ZonedDateTime startDate,
			@InputArgument("endDate") ZonedDateTime endDate,
			@InputArgument("limit") Integer limit,
			@InputArgument("componentType") io.reliza.model.ComponentData.ComponentType componentType,
			@InputArgument("componentKinds") List<io.reliza.model.ComponentData.ComponentKind> componentKinds) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
		return sharedReleaseService.listReleaseDataOfOrgBetweenDates(orgUuid, startDate, endDate, limit, componentType, componentKinds);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "latestReleasesOfComponent")
	public List<ReleaseData> latestReleasesOfComponent(
			@InputArgument("componentUuid") UUID componentUuid,
			@InputArgument("limit") Integer limit) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ComponentData> ocd = getComponentService.getComponentData(componentUuid);
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, componentUuid, List.of(ro), CallType.READ);
		return sharedReleaseService.listLatestReleaseDataOfComponent(componentUuid, limit);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releasesByDateRangeAndComponent")
	public List<ReleaseData> releasesByDateRangeAndComponent(
			@InputArgument("componentUuid") UUID componentUuid,
			@InputArgument("startDate") ZonedDateTime startDate,
			@InputArgument("endDate") ZonedDateTime endDate,
			@InputArgument("limit") Integer limit) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ComponentData> ocd = getComponentService.getComponentData(componentUuid);
		RelizaObject ro = ocd.isPresent() ? ocd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.COMPONENT, componentUuid, List.of(ro), CallType.READ);
		return sharedReleaseService.listReleaseDataOfComponentBetweenDates(componentUuid, startDate, endDate, limit);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releasesByDateRangeAndBranch")
	public List<ReleaseData> releasesByDateRangeAndBranch(
			@InputArgument("branchUuid") UUID branchUuid,
			@InputArgument("startDate") ZonedDateTime startDate,
			@InputArgument("endDate") ZonedDateTime endDate,
			@InputArgument("limit") Integer limit) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<BranchData> obd = branchService.getBranchData(branchUuid);
		RelizaObject ro = obd.isPresent() ? obd.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.BRANCH, branchUuid, List.of(ro), CallType.READ);
		return sharedReleaseService.listReleaseDataOfBranchBetweenDates(branchUuid, startDate, endDate, limit);
	}

	/**
	 * Refresh a release's findings metrics from CURRENT scan + KEV state: full
	 * rebuild from the release's artifacts' (fan-out-maintained) metrics, then
	 * analysis overlay and known-exploited re-stamp against kev_assertions. No
	 * Dependency-Track round-trip -- the org-wide {@code forceReuploadDtrackData}
	 * remains the escalation for a true re-analysis. Main operator use: stored
	 * release metrics gone stale relative to KEV state (e.g. findings that were
	 * already KEV at the org's bootstrap catalog sync, which deliberately skips
	 * the re-stamp storm). WRITE on the release; component- and org-scoped WRITE
	 * permissions satisfy this through the scope hierarchy.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "recomputeReleaseFindings")
	public Boolean recomputeReleaseFindings(
			@InputArgument("releaseUuid") UUID releaseUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(
				oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				releaseUuid, List.of(ro), CallType.WRITE);
		log.info("User {} requested findings recompute for release {}", oud.get().getUuid(), releaseUuid);
		releaseService.computeReleaseMetrics(releaseUuid, true);
		return true;
	}	/**
	 * The post-commit half of the rebuild deliverable carry-forward.
	 *
	 * <p>The try/catch is what makes the "best-effort" claim at the call site true. Spring propagates
	 * exceptions thrown from {@code TransactionSynchronization.afterCommit} to whoever called commit
	 * (unlike afterCompletion), so without this an unpairable deliverable would surface as a FAILED
	 * addReleaseProgrammatic for a release that HAS already been committed -- and CI would retry,
	 * creating duplicates. The sibling arm in OssReleaseService guards the same way.
	 */
	private void runCarryForward(Set<UUID> priorDeliverables, List<UUID> newDeliverables, WhoUpdated wu,
			UUID releaseUuid) {
		try {
			deliverableService.carryFindingsAcrossRebuild(priorDeliverables, newDeliverables, wu, releaseUuid);
		} catch (Exception e) {
			log.error("[CARRY-FORWARD] rebuild deliverable arm failed after commit, release keeps "
					+ "today's behaviour: {}", e.getMessage(), e);
		}
	}


}
