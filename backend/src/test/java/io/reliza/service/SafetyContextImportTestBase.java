/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.ws.App;

/**
 * Shared setup for the SAFETY_CONTEXT import integration tests: a real database, a mocked release
 * inventory and scope target, and a spied release lookup so the gate sees the upload release's
 * branch and component (SAFE-2). Everything else (gate, no-op, supersede, audit path, unique
 * indexes, head reads) is real.
 */
@SpringBootTest(classes = {App.class})
abstract class SafetyContextImportTestBase {

	protected static final String PUMP = "pkg:generic/acme/acme-pump-firmware@3.2.0";
	/** The next version of the pump firmware (SAFE-2's next-version cases). */
	protected static final String PUMP_NEXT = "pkg:generic/acme/acme-pump-firmware@3.3.0";
	protected static final String TLS = "pkg:maven/com.globex/globex-tls@1.4.2";

	@Autowired protected SafetyContextImportService handler;
	@Autowired protected SafetyContextService service;
	@MockitoBean protected SbomComponentService sbomComponentService;
	@MockitoBean protected ScopeTargetResolver scopeTargetResolver;
	@MockitoSpyBean protected SharedReleaseService sharedReleaseService;
	// The same spies, under the same names, in every base with this mock set, so that their classes share one
	// Spring context (the cache key holds every bean override, field name included):
	// SafetyContextImportTestBase, SafetyContextReviewTestBase.
	// An unstubbed spy runs the real bean.
	@MockitoSpyBean protected UserService userService;
	@MockitoSpyBean protected AuditService auditService;

	protected UUID org;
	protected UUID release;
	protected UUID branch;
	protected UUID component;
	protected UUID pumpComponent;
	protected ReleaseData rd;
	protected final WhoUpdated uploader = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), "127.0.0.1");
	protected final WhoUpdated reviewer = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), "127.0.0.1");

	/**
	 * A stand-in for a credential holding Finding Analysis write at every target: the releases here
	 * are synthetic, so a real authority could not resolve their objects. Real principals are
	 * exercised in {@code SafetyContextImportAuthorityIntegrationTest} (SAFE-5).
	 */
	static final ImportAuthority HOLDS_FAW = new ImportAuthority() {
		@Override
		public boolean holdsFindingAnalysisWrite(ImportTarget target) {
			return true;
		}

		@Override
		public ImportCredential credential() {
			return ImportCredential.NONE;
		}

		@Override
		public String describe() {
			return "TEST:HOLDS_FAW";
		}
	};

	/** The origin a binding on {@code rd} gives with no deliverable named, as the upload paths build it. */
	protected ImportOrigin origin(ArtifactBelongsTo belongsTo) {
		return ImportOrigin.of(belongsTo, rd, null, Set.of());
	}

	/** One asset: refId, component refId, purl, scheme (predefined name, or "custom:<name>"), level. */
	protected record Asset(String refId, String componentRef, String purl, String scheme, String level) {}

	@BeforeEach
	void setUp() {
		org = UUID.randomUUID();
		branch = UUID.randomUUID();
		component = UUID.randomUUID();
		pumpComponent = UUID.randomUUID();
		rd = release(branch, PUMP, TLS);
		release = rd.getUuid();
		when(scopeTargetResolver.targets(eq(org), any(), any(), eq(release)))
			.thenReturn(List.of(new MatchCandidate(AnalysisScope.COMPONENT, component)));
	}

	/**
	 * A release of {@code component} on {@code onBranch} whose inventory holds {@code purls}: the
	 * inventory and the release lookup the gate and accept() use are stubbed for it.
	 */
	protected ReleaseData release(UUID onBranch, String... purls) {
		return release(component, onBranch, purls);
	}

	/** {@link #release(UUID, String...)} of another component. */
	protected ReleaseData release(UUID ofComponent, UUID onBranch, String... purls) {
		ReleaseData r = new ReleaseData();
		UUID uuid = UUID.randomUUID();
		ReflectionTestUtils.setField(r, "uuid", uuid);
		ReflectionTestUtils.setField(r, "org", org);
		ReflectionTestUtils.setField(r, "branch", onBranch);
		ReflectionTestUtils.setField(r, "component", ofComponent);
		Map<UUID, String> inventory = new LinkedHashMap<>();
		for (String purl : purls) inventory.put(PUMP.equals(purl) ? pumpComponent : UUID.randomUUID(), purl);
		when(sbomComponentService.releaseHasSbomComponents(uuid, org)).thenReturn(true);
		when(sbomComponentService.resolveReleaseComponentPurls(uuid))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(org, inventory, Map.of(), false, 0));
		doReturn(Optional.of(r)).when(sharedReleaseService).getReleaseDataLight(uuid, org);
		return r;
	}

	protected static String doc(List<Asset> assets) {
		return doc(assets, null);
	}

	/**
	 * {@link #doc(List)} with a blueprint {@code assumptions} array after the assets, holding the
	 * given JSON elements in order; no {@code assumptions} key when {@code assumptions} is null.
	 */
	protected static String doc(List<Asset> assets, List<String> assumptions) {
		Map<String, String> components = new LinkedHashMap<>();
		for (Asset a : assets) if (a.componentRef() != null && a.purl() != null) components.put(a.componentRef(), a.purl());
		String comps = components.entrySet().stream().map(e -> """
			{"refId":"%s","type":"firmware","name":"%s","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}"""
			.formatted(e.getKey(), e.getKey(), e.getValue())).collect(Collectors.joining(","));
		String assetJson = assets.stream().map(a -> {
			String scheme = a.scheme().startsWith("custom:")
				? "{\"name\":\"" + a.scheme().substring(7) + "\",\"description\":\"d\"}"
				: "\"" + a.scheme() + "\"";
			String ref = a.componentRef() == null ? "" : ",\"componentRef\":\"" + a.componentRef() + "\"";
			return """
				{"refId":"%s","name":"%s"%s,"classification":{"safetyIntegrityLevels":[{"scheme":%s,"level":"%s"}]}}"""
				.formatted(a.refId(), a.refId(), ref, scheme, a.level());
		}).collect(Collectors.joining(","));
		return """
			{"specFormat":"CycloneDX","specVersion":"2.0","serialNumber":"urn:uuid:5d1c7a3e-2b4f-4c6a-9e8d-1f2a3b4c5d6e",
			 "version":1,"definitions":{"components":[%s]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[%s]%s}]}"""
			.formatted(comps, assetJson, assumptions == null ? "" : ",\"assumptions\":[" + String.join(",", assumptions) + "]");
	}

	/** Uploads {@code json} on {@code rd} with a credential holding Finding Analysis write. */
	protected ImportSummary upload(String json, ArtifactBelongsTo belongsTo, IssuerClass override, ImportMode mode,
			WhoUpdated wu) throws RelizaException {
		return upload(json, belongsTo, override, mode, HOLDS_FAW, wu);
	}

	protected ImportSummary upload(String json, ArtifactBelongsTo belongsTo, IssuerClass override, ImportMode mode,
			ImportAuthority authority, WhoUpdated wu) throws RelizaException {
		ArtifactDto dto = ArtifactDto.builder().userIssuerClassOverride(override).importMode(mode).build();
		return checked(handler.dispatch(UUID.randomUUID(), dto, rd, origin(belongsTo),
			json.getBytes(StandardCharsets.UTF_8), authority, wu));
	}

	protected ImportSummary upload(String json, ArtifactBelongsTo belongsTo) throws RelizaException {
		return upload(json, belongsTo, null, null, uploader);
	}

	/**
	 * Uploads {@code json} on {@code on} at {@code scope} (the scope target is the release's own
	 * release, branch, component or the org), as {@code wu}, with a credential holding Finding
	 * Analysis write.
	 */
	protected ImportSummary uploadAt(ReleaseData on, AnalysisScope scope, String json, ArtifactBelongsTo belongsTo,
			WhoUpdated wu) throws RelizaException {
		return uploadAt(on, scope, json, belongsTo, HOLDS_FAW, wu);
	}

	/** {@link #uploadAt(ReleaseData, AnalysisScope, String, ArtifactBelongsTo, WhoUpdated)} with {@code authority}. */
	protected ImportSummary uploadAt(ReleaseData on, AnalysisScope scope, String json, ArtifactBelongsTo belongsTo,
			ImportAuthority authority, WhoUpdated wu) throws RelizaException {
		UUID target = switch (scope) {
			case RELEASE -> on.getUuid();
			case BRANCH -> on.getBranch();
			case COMPONENT -> on.getComponent();
			case ORG -> org;
			default -> throw new IllegalArgumentException(scope.name());
		};
		when(scopeTargetResolver.targets(eq(on.getOrg()), eq(scope), any(), eq(on.getUuid())))
			.thenReturn(List.of(new MatchCandidate(scope, target)));
		ArtifactDto dto = ArtifactDto.builder().importScope(scope).build();
		return checked(handler.dispatch(UUID.randomUUID(), dto, on, ImportOrigin.of(belongsTo, on, null, Set.of()),
			json.getBytes(StandardCharsets.UTF_8), authority, wu));
	}

	private static ImportSummary checked(ImportSummary s) {
		assertEquals(s.getStatementsTotal(), s.getProposalsCreated() + s.getProposalsAutoAccepted()
			+ s.getProposalsAutoRejected() + s.getStatementsUnchanged() + s.getStatementsErrored(), "summary invariant");
		assertTrue(s.getStatementsUnmatched() <= s.getProposalsCreated(), "unmatched is a subset of created");
		return s;
	}

	protected List<SafetyContextRecordData> active() {
		return service.recordsApplyingTo(org, release, null, component, Set.of(PUMP, TLS), false, 100, 0);
	}

	protected List<SafetyContextProposalData> pending() {
		return service.listProposals(org, ProposalStatus.PENDING, 100, 0);
	}

	protected static String twoAssets(String pumpLevel) {
		return doc(List.of(new Asset("asset-pump", "comp-pump", PUMP, "IEC-62304", pumpLevel),
			new Asset("asset-tls", "comp-tls", TLS, "IEC-61508", "SIL 2")));
	}

	/** One pump asset (asset-pump) at {@code purl} with an IEC 62304 level. */
	protected static String pump(String purl, String level) {
		return doc(List.of(new Asset("asset-pump", "comp-pump", purl, "IEC-62304", level)));
	}
}
