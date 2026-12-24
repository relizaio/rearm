/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.reliza.common.Utils;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContextHolder;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.OrganizationData;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VexComplianceFramework;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasType;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRow;
import io.reliza.service.FindingAssessmentResolver;
import io.reliza.service.LegacyOrgConclusion;
import io.reliza.service.OrganizationService;

/**
 * Rig of the release VEX import tests (FDAW-211 / FDAW-175 r4 section 4, T-3 and T-6): the SAFE-1 world, its
 * release's findings seeded straight into the stored metrics, and the two mutations called through
 * {@link ReleaseVexImportDataFetcher} as a signed-in user.
 */
abstract class ReleaseVexImportTestBase extends VexImportAuthorityTestBase {

	@Autowired protected ReleaseVexImportDataFetcher releaseVexImportDataFetcher;
	@Autowired protected FindingAssessmentResolver findingAssessmentResolver;
	@Autowired protected OrganizationService organizationService;

	protected static final ZonedDateTime ATTRIBUTED = ZonedDateTime.parse("2020-01-01T00:00:00Z");

	protected static VulnerabilityDto finding(String purl, String id, VulnerabilitySeverity severity,
			String... aliases) {
		Set<VulnerabilityAliasDto> as = new LinkedHashSet<>();
		for (String a : aliases) {
			as.add(new VulnerabilityAliasDto(a.startsWith("GHSA") ? VulnerabilityAliasType.GHSA
					: VulnerabilityAliasType.CVE, a));
		}
		return new VulnerabilityDto(purl, id, severity, as, new LinkedHashSet<>(), Set.of(), null, null, ATTRIBUTED,
				null, null, null, null, null, null);
	}

	/** The findings given, stored as the release's metrics (no other finding). */
	protected void seedFindings(UUID release, VulnerabilityDto... findings) {
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setVulnerabilityDetails(new LinkedList<>(List.of(findings)));
		m.setLastScanned(ZonedDateTime.now());
		Release r = sharedReleaseService.getRelease(release).orElseThrow();
		sharedReleaseService.saveReleaseMetrics(r, m);
	}

	/** A user of the organization holding release write, Finding Analysis read and write on the organization. */
	protected UserData importer(World w) throws RelizaException {
		return user(w, PermissionScope.ORGANIZATION, w.orgUuid(), PermissionType.READ_WRITE, PermissionFunction.RESOURCE,
				PermissionFunction.FINDING_ANALYSIS_READ, PermissionFunction.FINDING_ANALYSIS_WRITE);
	}

	protected ReleaseData rd(UUID release) {
		return sharedReleaseService.getReleaseData(release).orElseThrow();
	}

	protected static UUID targetOf(World w, AnalysisScope scope) {
		return switch (scope) {
			case RELEASE -> w.release();
			case COMPONENT -> w.a().getUuid();
			case BRANCH -> w.branch().getUuid();
			case ORG -> w.orgUuid();
			case RESOURCE_GROUP -> null;
		};
	}

	// ---- documents -----------------------------------------------------------------------------

	/** One CycloneDX vulnerability entry: the analysis block's JSON, a rating or null, the refs. */
	protected static String entry(String id, String analysis, String severity, String... refs) {
		String affects = List.of(refs).stream().map(r -> "{\"ref\":\"" + r + "\"}").collect(Collectors.joining(","));
		return "{\"id\":\"" + id + "\"" + (null == severity ? "" : ",\"ratings\":[{\"severity\":\"" + severity + "\"}]")
				+ ",\"analysis\":" + analysis + ",\"affects\":[" + affects + "]}";
	}

	protected static String cdxDoc(String... entries) {
		return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"vulnerabilities\":["
				+ String.join(",", entries) + "]}";
	}

	protected static String jsonString(String s) {
		StringBuilder b = new StringBuilder("\"");
		for (char c : s.toCharArray()) {
			if (c == '"' || c == '\\') b.append('\\').append(c);
			else if (c < 0x20 || c > 0x7e) b.append(String.format("\\u%04x", (int) c));
			else b.append(c);
		}
		return b.append('"').toString();
	}

	// ---- the mutations -------------------------------------------------------------------------

	protected DgsDataFetchingEnvironment env(World w, String doc, Map<String, Object> args) {
		return env(w.release().toString(), doc.getBytes(StandardCharsets.UTF_8), args);
	}

	protected DgsDataFetchingEnvironment env(String release, byte[] doc, Map<String, Object> args) {
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument("release")).thenReturn(release);
		when(dfe.getArgument("file")).thenReturn(new MockMultipartFile("file", "release-vex.json", "application/json",
				doc));
		for (Map.Entry<String, Object> e : args.entrySet()) {
			when(dfe.getArgument(e.getKey())).thenReturn(e.getValue());
		}
		return dfe;
	}

	protected static Map<String, Object> args(Object... kv) {
		Map<String, Object> out = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			if (null != kv[i + 1]) out.put((String) kv[i], kv[i + 1] instanceof Enum<?> e ? e.name() : kv[i + 1]);
		}
		return out;
	}

	protected ReleaseVexImportPreview preview(UserData user, World w, String doc, AnalysisScope scope, Object... more)
			throws RelizaException {
		signIn(user);
		try {
			Object[] kv = new Object[more.length + 2];
			kv[0] = "scope";
			kv[1] = scope;
			System.arraycopy(more, 0, kv, 2, more.length);
			return releaseVexImportDataFetcher.previewReleaseVexImport(env(w, doc, args(kv)));
		} finally {
			SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		}
	}

	/** Apply as {@code user} with the digest of {@code doc} and the rows given; discovery method SBOM_ANALYSIS. */
	protected ReleaseVexImportResult apply(UserData user, World w, String doc, AnalysisScope scope, String mode,
			String digest, List<ReleaseVexImportRow> rows, Object... more) throws RelizaException {
		signIn(user);
		try {
			List<Map<String, Object>> refs = new ArrayList<>();
			for (ReleaseVexImportRow r : rows) {
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("statementIndex", r.statementIndex());
				m.put("findingKey", r.findingKey());
				refs.add(m);
			}
			Object[] kv = new Object[more.length + 10];
			kv[0] = "scope";
			kv[1] = scope;
			kv[2] = "mode";
			kv[3] = mode;
			kv[4] = "documentDigest";
			kv[5] = digest;
			kv[6] = "rows";
			kv[7] = refs;
			kv[8] = "discoveryMethod";
			kv[9] = "SBOM_ANALYSIS";
			System.arraycopy(more, 0, kv, 10, more.length);
			return releaseVexImportDataFetcher.applyReleaseVexImport(env(w, doc, args(kv)));
		} finally {
			SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		}
	}

	/** Preview then apply every row the preview lists for {@code ids} (all rows when none is named). */
	protected ReleaseVexImportResult previewAndApply(UserData user, World w, String doc, AnalysisScope scope,
			String mode, Object... more) throws RelizaException {
		ReleaseVexImportPreview p = preview(user, w, doc, scope, more);
		return apply(user, w, doc, scope, mode, p.documentDigest(), p.rows(), more);
	}

	protected static ReleaseVexImportRow row(ReleaseVexImportPreview p, String findingId) {
		List<ReleaseVexImportRow> out = p.rows().stream().filter(r -> findingId.equals(r.findingId())).toList();
		assertEquals(1, out.size(), "rows for " + findingId + ": " + out);
		return out.get(0);
	}

	// ---- records -------------------------------------------------------------------------------

	protected VulnAnalysisData storedAnalysis(World w, String purl, String id, AnalysisScope scope) {
		return vulnAnalysisService.findByOrgAndLocationAndFindingIdAndScopeAndType(w.orgUuid(),
				Utils.minimizePurl(purl), id, scope, targetOf(w, scope), FindingType.VULNERABILITY)
				.orElse(null);
	}

	protected VulnAnalysisData createAnalysis(World w, AnalysisScope scope, String purl, String id,
			Consumer<CreateVulnAnalysisDto> fill) throws RelizaException {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(w.orgUuid());
		dto.setLocation(purl);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(id);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(scope);
		dto.setScopeUuid(targetOf(w, scope));
		dto.setState(AnalysisState.IN_TRIAGE);
		fill.accept(dto);
		return vulnAnalysisService.createVulnAnalysis(dto, WU);
	}

	/**
	 * {@link #createAnalysis}, except that a residual risk conclusion at ORG or RESOURCE_GROUP scope, which the
	 * service refuses since FDAW-222, is seeded as stored before it ({@link LegacyOrgConclusion}).
	 */
	protected VulnAnalysisData createLegacyAnalysis(World w, AnalysisScope scope, String purl, String id,
			Consumer<CreateVulnAnalysisDto> fill) throws RelizaException {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(w.orgUuid());
		dto.setLocation(purl);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(id);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(scope);
		dto.setScopeUuid(targetOf(w, scope));
		dto.setState(AnalysisState.IN_TRIAGE);
		fill.accept(dto);
		return LegacyOrgConclusion.create(vulnAnalysisService, vulnAnalysisRepository, dto, WU);
	}

	protected void settings(World w, Boolean justificationMandatory, VexComplianceFramework framework)
			throws RelizaException {
		OrganizationData.Settings patch = new OrganizationData.Settings();
		patch.setJustificationMandatory(justificationMandatory);
		patch.setVexComplianceFramework(framework);
		organizationService.updateSettings(w.orgUuid(), patch, WU);
	}

	protected static String notAffectedAnalysis() {
		return "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\"}";
	}

	protected static String exploitableAnalysis(String detail) {
		return "{\"state\":\"exploitable\"" + (null == detail ? "" : ",\"detail\":" + jsonString(detail)) + "}";
	}

	protected static AnalysisJustification codeNotReachable() {
		return AnalysisJustification.CODE_NOT_REACHABLE;
	}
}
