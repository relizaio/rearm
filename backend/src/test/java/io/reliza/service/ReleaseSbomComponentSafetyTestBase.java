/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.Organization;
import io.reliza.model.ParentRelease;
import io.reliza.model.Release;
import io.reliza.model.ReleaseArtifactIndex;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SbomComponent;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.SafetyContextProposalRepository;

/**
 * SAFE-70 fixtures for the SBOM rows' safety field and the page's findings and safety filters, on a real
 * database: releases with real SBOM components (one canonical artifact per release, a component shared by
 * purl across the releases of the organization), safety records written through
 * {@link SafetyContextService#saveRecord}, a staged upload through the import path, findings in the
 * release's stored metrics, and users with RELEASE or ORGANIZATION grants. The view service, the safety
 * service, the SBOM component service and the proposal repository are spies so the query-shape test can
 * count their calls; they call the real methods.
 */
abstract class ReleaseSbomComponentSafetyTestBase extends ReleaseSbomJustificationTestBase {

	static final String IEC = "IEC-62304";
	static final List<PermissionFunction> FAR = List.of(PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ);
	static final List<PermissionFunction> RESOURCE_ONLY = List.of(PermissionFunction.RESOURCE);

	static final String ROW = "sbomComponentUuid component { canonicalPurl } findings { vulnId } riskSummary { totalFindings }"
			+ " safety { state levels { schemeKey level levelRank issuerClass } pending }";
	static final String PAGE = "query($r: ID!, $f: SbomFindingsFilter, $s: SbomSafetyFilter, $l: Int, $a: ID,"
			+ " $at: SupportAttestationFilter, $q: String) { getReleaseSbomComponentsPage(releaseUuid: $r, findings: $f,"
			+ " safety: $s, limit: $l, after: $a, attestation: $at, search: $q) { items { " + ROW + " }"
			+ " totalCount hasMore endCursor safetyIncompleteReasons } }";
	static final String UNPAGED = "query($r: ID!) { getReleaseSbomComponents(releaseUuid: $r) { " + ROW + " } }";
	static final String GRAPH = "query($r: ID!, $c: ID!) { getReleaseSbomComponentGraph(releaseUuid: $r,"
			+ " sbomComponentUuid: $c) { " + ROW + " } }";
	static final String VIEW = "query($o: ID!, $r: ID!) { getSafetyContextReleaseView(org: $o, release: $r) {"
			+ " inventoryComponentCount undeclaredComponentCount incompleteReasons } }";

	@MockitoSpyBean SafetyContextReleaseViewService releaseViewSpy;
	@MockitoSpyBean SafetyContextProposalRepository proposalRepositorySpy;
	@Autowired SafetyContextImportService safetyContextImportService;
	@Autowired ReleaseRepository releaseRepository;

	/** The organization's components by canonical purl, so a package shared by two releases is one component. */
	final Map<String, SbomComponent> byPurl = new HashMap<>();

	// ---- releases and their SBOM components ---------------------------------------------------

	UUID component(String name, ComponentType type) throws Exception {
		return componentService.createComponent(CreateComponentDto.builder()
				.organization(org.getUuid()).name(name + "-" + UUID.randomUUID()).type(type)
				.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
	}

	/** An ASSEMBLED release of {@code component} on its main branch with {@code parents}, read whole. */
	ReleaseData release(UUID component, String version, UUID... parents) throws Exception {
		Branch branch = branchService.findBranchByName(component, "main", true, WU).orElseThrow();
		List<ParentRelease> parentReleases = new ArrayList<>();
		for (UUID p : parents) parentReleases.add(ParentRelease.minimalParentReleaseFactory(p, null));
		UUID uuid = ossReleaseService.createRelease(ReleaseDto.builder().component(component).branch(branch.getUuid())
				.org(org.getUuid()).version(version).status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED)
				.parentReleases(parentReleases).build(), WU).getUuid();
		return reread(uuid);
	}

	ReleaseData reread(UUID release) {
		return sharedReleaseService.getReleaseData(release).orElseThrow();
	}

	/**
	 * One SBOM of {@code release}: a new canonical artifact indexed to it whose components are {@code root}
	 * (flagged root; none when null) and {@code purls}. Returns the components by purl.
	 */
	Map<String, SbomComponent> sbom(UUID release, String root, String... purls) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			UUID canonicalArtifact = UUID.randomUUID();
			ReleaseArtifactIndex idx = new ReleaseArtifactIndex();
			idx.setOrg(org.getUuid());
			idx.setReleaseUuid(release);
			idx.setCanonicalArtifactUuid(canonicalArtifact);
			releaseArtifactIndexRepository.save(idx);
			Map<String, SbomComponent> out = new LinkedHashMap<>();
			List<String> all = new ArrayList<>();
			if (root != null) all.add(root);
			all.addAll(List.of(purls));
			for (String purl : all) {
				SbomComponent sc = byPurl.computeIfAbsent(purl, p -> {
					SbomComponent c = new SbomComponent();
					c.setOrg(org.getUuid());
					c.setCanonicalPurl(p);
					Map<String, Object> rd = new HashMap<>();
					rd.put("name", p);
					if (p.equals(root)) rd.put("isRoot", Boolean.TRUE);
					c.setRecordData(rd);
					return sbomComponentRepository.save(c);
				});
				ArtifactSbomComponent asc = new ArtifactSbomComponent();
				asc.setOrg(org.getUuid());
				asc.setCanonicalArtifactUuid(canonicalArtifact);
				asc.setSbomComponentUuid(sc.getUuid());
				asc.setExactPurl(purl);
				asc.setParents(new ArrayList<>());
				artifactSbomComponentRepository.save(asc);
				out.put(purl, sc);
			}
			return out;
		});
	}

	UUID id(String purl) {
		return byPurl.get(purl).getUuid();
	}

	/** Stores {@code purls}' findings, one each, in the release's metrics. */
	void findings(UUID release, String... purls) {
		ReleaseMetricsDto metrics = new ReleaseMetricsDto();
		List<VulnerabilityDto> rows = new LinkedList<>();
		int n = 0;
		for (String p : purls) {
			rows.add(new VulnerabilityDto(p, "CVE-2026-70" + (n++), VulnerabilitySeverity.HIGH, Set.of(), Set.of(), Set.of(),
					null, null, null, null, null, null, null, null, false));
		}
		metrics.setVulnerabilityDetails(rows);
		metrics.setVulnerabilities(rows.size());
		Release r = releaseRepository.findById(release).orElseThrow();
		@SuppressWarnings("unchecked")
		Map<String, Object> stored = Utils.OM.convertValue(metrics, Map.class);
		r.setMetrics(stored);
		releaseRepository.save(r);
		assertEquals(rows.size(), reread(release).getMetrics().getVulnerabilityDetails().size(), "fixture findings stored");
	}

	/** Attests the support of {@code component}, so the ATTESTED filter keeps it. */
	void attest(UUID component) throws Exception {
		sbomComponentService.setSbomComponentSupport(component, new SupportAttestationRequest(null, null, null, null, null,
				null, LocalDate.now().plusYears(1), null, null, Set.of(), null), UUID.randomUUID());
	}

	// ---- safety records and staged uploads ----------------------------------------------------

	User acceptor;

	/** An ACTIVE IEC-62304 record accepted by hand, uploaded on {@code on}, at ({@code scope}, {@code scopeUuid}). */
	SafetyContextRecordData record(AnalysisScope scope, UUID scopeUuid, ReleaseData on, String purl, String level,
			int rank) throws Exception {
		if (acceptor == null) acceptor = member();
		SafetyContextRecordData d = new SafetyContextRecordData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(org.getUuid());
		d.setScope(scope);
		d.setScopeUuid(scopeUuid);
		d.setComponentPurl(purl);
		d.setSchemeKey(IEC);
		d.setBlueprintRefId("bp-1");
		d.setAssetRefId("asset-" + UUID.randomUUID());
		d.setLevelRaw(level);
		d.setLevelNormalized(level);
		d.setLevelRank(rank);
		d.setLevelNote(LevelNote.OK);
		d.setIssuerClassEffective(IssuerClass.SELF);
		d.setReleaseUuid(on.getUuid());
		d.setReleaseComponent(on.getComponent());
		d.setSourceAssertionJson("{}");
		d.setSourceAssertionHash(UUID.randomUUID().toString());
		d.setDocSerialNumber("urn:uuid:" + UUID.randomUUID());
		d.setAcceptedVia(AcceptedVia.MANUAL);
		d.setAcceptedBy(acceptor.getUuid());
		d.setAcceptComment("reviewed");
		d.setAcceptedAt(Instant.now());
		d.setLevelChange(LevelChange.NEW);
		return safetyContextSpy.saveRecord(d, WU);
	}

	/** A credential holding Finding Analysis write everywhere (the import path's own authority is tested elsewhere). */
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
			return "TEST:SAFE70_HOLDS_FAW";
		}
	};

	/** Uploads a SAFETY_CONTEXT document naming {@code purl} on {@code on} with import mode STAGE: one PENDING proposal. */
	void stage(ReleaseData on, String purl) throws Exception {
		String json = SafetyContextImportTestBase.doc(List.of(new SafetyContextImportTestBase.Asset("asset-staged",
				"comp-staged", purl, IEC, "Class C")));
		ArtifactDto dto = ArtifactDto.builder().importMode(ImportMode.STAGE).build();
		ImportSummary s = safetyContextImportService.dispatch(UUID.randomUUID(), dto, on,
				ImportOrigin.of(ArtifactBelongsTo.RELEASE, on, null, Set.of()), json.getBytes(StandardCharsets.UTF_8),
				HOLDS_FAW, WU);
		assertEquals(1, s.getProposalsCreated(), "one staged proposal: " + Utils.OM.writeValueAsString(s));
		assertEquals(0, s.getProposalsAutoAccepted(), "STAGE accepts nothing");
	}

	// ---- users --------------------------------------------------------------------------------

	User member() throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		return userService.createUser("Safe70 " + tag, "safe70-" + tag + "@sbom-safety.io", true,
				List.of(org.getUuid()), "safe70-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
	}

	void grant(User u, PermissionScope scope, UUID object, List<PermissionFunction> functions) {
		userService.setUserPermission(u.getUuid(), org.getUuid(), scope, object, PermissionType.READ_ONLY, functions,
				null, WU);
	}

	UserData reload(User u) {
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	UserData orgReader() throws Exception {
		User u = member();
		grant(u, PermissionScope.ORGANIZATION, org.getUuid(), FAR);
		return reload(u);
	}

	/** A member with READ_ONLY grants of {@code functions} at RELEASE scope on each of {@code releases}. */
	UserData releaseHolder(List<PermissionFunction> functions, ReleaseData... releases) throws Exception {
		User u = member();
		for (ReleaseData r : releases) grant(u, PermissionScope.RELEASE, r.getUuid(), functions);
		return reload(u);
	}

	/** An ADMIN of {@code other} only, holding Resource and Finding Analysis read across that organization. */
	UserData foreignFarUser(Organization other) throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Safe97 " + tag, "safe97-" + tag + "@sbom-safety.io", true,
				List.of(other.getUuid()), "safe97-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), other.getUuid(), PermissionScope.ORGANIZATION, other.getUuid(),
				PermissionType.ADMIN, FAR, null, WU);
		return reload(u);
	}

	// ---- queries ------------------------------------------------------------------------------

	ExecutionResult pageResult(UserData user, UUID release, String findings, String safety, Integer limit, UUID after,
			String attestation, String search) {
		Map<String, Object> v = new LinkedHashMap<>();
		v.put("r", release.toString());
		v.put("f", findings);
		v.put("s", safety);
		v.put("l", limit);
		v.put("a", after == null ? null : after.toString());
		v.put("at", attestation);
		v.put("q", search);
		return asUser(user, PAGE, v);
	}

	Map<String, Object> page(UserData user, UUID release, String findings, String safety, Integer limit, UUID after) {
		return data(pageResult(user, release, findings, safety, limit, after, null, null), "getReleaseSbomComponentsPage");
	}

	Map<String, Object> page(UserData user, UUID release, String findings, String safety) {
		return page(user, release, findings, safety, 500, null);
	}

	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> items(Map<String, Object> page) {
		return (List<Map<String, Object>>) page.get("items");
	}

	static int total(Map<String, Object> page) {
		return (Integer) page.get("totalCount");
	}

	/** The rows by canonical purl, in page order. */
	@SuppressWarnings("unchecked")
	static Map<String, Map<String, Object>> rows(List<Map<String, Object>> items) {
		Map<String, Map<String, Object>> out = new LinkedHashMap<>();
		for (Map<String, Object> i : items) out.put((String) ((Map<String, Object>) i.get("component")).get("canonicalPurl"), i);
		return out;
	}

	static List<String> purls(Map<String, Object> page) {
		return new ArrayList<>(rows(items(page)).keySet());
	}

	/**
	 * Walks the page under ({@code findings}, {@code safety}) with {@code limit}, asserting that every page
	 * carries the same totalCount and that hasMore is false only on the last; returns the purls in order.
	 */
	List<String> walk(UserData user, UUID release, String findings, String safety, int limit) {
		List<String> out = new ArrayList<>();
		UUID after = null;
		Integer firstTotal = null;
		for (int guard = 0; guard < 1000; guard++) {
			Map<String, Object> p = page(user, release, findings, safety, limit, after);
			if (firstTotal == null) firstTotal = total(p);
			assertEquals(firstTotal, total(p), "totalCount on every page");
			out.addAll(purls(p));
			if (!Boolean.TRUE.equals(p.get("hasMore"))) {
				assertEquals(firstTotal.intValue(), out.size(), "the walk returns totalCount rows");
				assertEquals(out.size(), Set.copyOf(out).size(), "each row once: " + out);
				return out;
			}
			after = UUID.fromString((String) p.get("endCursor"));
		}
		throw new AssertionError("the walk does not end");
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> safety(Map<String, Object> row) {
		return (Map<String, Object>) row.get("safety");
	}

	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> levels(Map<String, Object> row) {
		return (List<Map<String, Object>>) safety(row).get("levels");
	}

	static void assertSafety(Map<String, Object> row, String state, int levels, boolean pending, String what) {
		Map<String, Object> s = safety(row);
		assertEquals(state, s.get("state"), what + ": state");
		assertEquals(levels, ((List<?>) s.get("levels")).size(), what + ": levels " + s.get("levels"));
		assertEquals(pending, s.get("pending"), what + ": pending");
	}

	@SuppressWarnings("unchecked")
	static List<String> reasons(Map<String, Object> page) {
		return (List<String>) page.get("safetyIncompleteReasons");
	}

	Map<String, Object> view(UserData user, ReleaseData r) {
		return data(asUser(user, VIEW, vars("o", org.getUuid().toString(), "r", r.getUuid().toString())),
				"getSafetyContextReleaseView");
	}

	static void assertRefused(ExecutionResult r, String what) {
		assertEquals(1, r.getErrors().size(), what + ": " + r.getErrors());
		assertEquals("Not authorized", r.getErrors().get(0).getMessage(), what);
		Object d = r.getData();
		assertTrue(d == null || ((Map<?, ?>) d).get("getReleaseSbomComponentsPage") == null, what + ": no data " + d);
	}
}
