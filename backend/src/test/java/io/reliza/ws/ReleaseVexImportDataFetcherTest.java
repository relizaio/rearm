/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.service.VexImportService;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-6, with FDAW-211 r3's change: who may preview and apply a release VEX import,
 * checked before the file is read. The target object and the organization come from the stored release only.
 */
class ReleaseVexImportDataFetcherTest extends ReleaseVexImportTestBase {

	/** A file double, to show it was never read. */
	private MultipartFile file;

	private DgsDataFetchingEnvironment applyEnv(World w, String scope, String mode) {
		file = mock(MultipartFile.class);
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument("release")).thenReturn(w.release().toString());
		when(dfe.getArgument("file")).thenReturn(file);
		when(dfe.getArgument("scope")).thenReturn(scope);
		when(dfe.getArgument("mode")).thenReturn(mode);
		when(dfe.getArgument("discoveryMethod")).thenReturn("SBOM_ANALYSIS");
		when(dfe.getArgument("documentDigest")).thenReturn("00");
		Map<String, Object> ref = new LinkedHashMap<>();
		ref.put("statementIndex", 0);
		ref.put("findingKey", "k");
		when(dfe.getArgument("rows")).thenReturn(new ArrayList<>(List.of(ref)));
		return dfe;
	}

	private Exception applyAs(UserData u, World w, String scope, String mode) throws Exception {
		signIn(u);
		try {
			return assertThrows(Exception.class, () -> releaseVexImportDataFetcher.applyReleaseVexImport(
					applyEnv(w, scope, mode)));
		} finally {
			SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		}
	}

	private void assertDeniedBeforeTheFile(Exception e, String what) throws Exception {
		assertTrue(e instanceof AccessDeniedException, what + ": " + e);
		verify(file, never()).getBytes();
		verify(file, never()).getInputStream();
	}

	@Test
	void thePreviewNeedsFindingAnalysisReadOnTheRelease() throws Exception {
		World w = world();
		UserData reader = user(w, PermissionScope.ORGANIZATION, w.orgUuid(), PermissionType.READ_ONLY,
				PermissionFunction.RESOURCE);
		String doc = cdxDoc(entry(cve(), notAffectedAnalysis(), "high", w.purl()));
		assertThrows(AccessDeniedException.class, () -> preview(reader, w, doc, AnalysisScope.RELEASE));
		UserData findingReader = user(w, PermissionScope.ORGANIZATION, w.orgUuid(), PermissionType.READ_ONLY,
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ);
		assertNotNull(preview(findingReader, w, doc, AnalysisScope.RELEASE));
	}

	@Test
	void applyWithReleaseWriteButNoFindingAnalysisWriteIsDenied() throws Exception {
		World w = world();
		assertDeniedBeforeTheFile(applyAs(componentWriter(w), w, "RELEASE", "AUTO_ACCEPT"), "component writer");
	}

	@Test
	void releaseLevelFindingAnalysisWriteDoesNotReachTheOrganization() throws Exception {
		World w = world();
		UserData releaseFaw = releaseFawUser(w);
		assertDeniedBeforeTheFile(applyAs(releaseFaw, w, "ORG", "AUTO_ACCEPT"), "RELEASE-scope FAW at ORG");
	}

	@Test
	void componentFindingAnalysisWriteDoesNotReachABranch() throws Exception {
		World w = world();
		UserData componentFaw = componentFawUser(w);
		assertDeniedBeforeTheFile(applyAs(componentFaw, w, "BRANCH", "AUTO_ACCEPT"), "COMPONENT FAW at BRANCH");
		// The same user at COMPONENT passes the gate and reaches the file (the digest is then refused).
		Exception atComponent = applyAs(componentFaw, w, "COMPONENT", "AUTO_ACCEPT");
		assertTrue(atComponent instanceof RelizaException, "" + atComponent);
	}

	@Test
	void aReleaseOfAnotherOrganizationReadsNotFound() throws Exception {
		World mine = world();
		World theirs = world();
		UserData u = importer(mine);
		String doc = cdxDoc(entry(cve(), notAffectedAnalysis(), "high", theirs.purl()));
		// FDAW-344: the refusal is the authorization's own (Not authorized on the wire); its message is logged only.
		assertThrows(AccessDeniedException.class, () -> preview(u, theirs, doc, AnalysisScope.RELEASE));
		Exception a = applyAs(u, theirs, "RELEASE", "AUTO_ACCEPT");
		assertTrue(a instanceof AccessDeniedException, "" + a);
		signIn(u);
		try {
			AccessDeniedException missing = assertThrows(AccessDeniedException.class, () -> releaseVexImportDataFetcher
					.previewReleaseVexImport(env(UUID.randomUUID().toString(), doc.getBytes(), Map.of())));
			assertEquals("Release not found", missing.getMessage());
		} finally {
			SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		}
	}

	@Test
	void modeRejectAndTheResourceGroupScopeAreRefused() throws Exception {
		World w = world();
		UserData u = importer(w);
		Exception reject = applyAs(u, w, "RELEASE", "REJECT");
		assertEquals(VexImportService.MODE_MESSAGE, reject.getMessage());
		Exception group = applyAs(u, w, "RESOURCE_GROUP", "AUTO_ACCEPT");
		assertEquals(VexImportService.RESOURCE_GROUP_MESSAGE, group.getMessage());
		verify(file, never()).getBytes();
	}

	@Test
	void aMissingScopeIsReadAsRelease() throws Exception {
		World w = world();
		Exception e = applyAs(releaseFawUser(w), w, null, "AUTO_ACCEPT");
		assertTrue(e instanceof RelizaException, "" + e);
		assertFalse(e instanceof AccessDeniedException, "" + e);
		assertNotEquals(VexImportService.RESOURCE_GROUP_MESSAGE, e.getMessage());
	}

	@Test
	void theModeIsRefusedBeforeTheScope() throws Exception {
		World w = world();
		Exception e = applyAs(importer(w), w, "RESOURCE_GROUP", "REJECT");
		assertEquals(VexImportService.MODE_MESSAGE, e.getMessage());
		verify(file, never()).getBytes();
	}

	@Test
	void theMutationsTakeNoScopeUuidAndNoOrganization() {
		List<Map<String, Object>> fields = dgsQueryExecutor.executeAndExtractJsonPath(
				"{ __type(name: \"Mutation\") { fields { name args { name } } } }", "data.__type.fields");
		Map<String, Set<String>> args = fields.stream()
				.filter(f -> List.of("previewReleaseVexImport", "applyReleaseVexImport").contains(f.get("name")))
				.collect(Collectors.toMap(f -> (String) f.get("name"), f -> ((List<?>) f.get("args")).stream()
						.map(a -> (String) ((Map<?, ?>) a).get("name")).collect(Collectors.toSet())));
		assertEquals(Set.of("release", "file", "scope", "issuerClass", "discoveryMethod"),
				args.get("previewReleaseVexImport"));
		assertEquals(Set.of("release", "file", "scope", "issuerClass", "discoveryMethod", "mode", "documentDigest",
				"rows"), args.get("applyReleaseVexImport"));
		List<String> refFields = dgsQueryExecutor.executeAndExtractJsonPath(
				"{ __type(name: \"ReleaseVexImportRowRef\") { inputFields { name } } }",
				"data.__type.inputFields[*].name");
		assertEquals(List.of("statementIndex", "findingKey"), refFields);
	}

	@Test
	void anImporterPreviewsAndAppliesThroughTheGates() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c = cve();
		seedFindings(w.release(), finding(w.purl(), c, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c, notAffectedAnalysis(), "high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), p.rows());
		assertEquals(1, r.applied());
	}

	/** FDAW-344 4(b): a global administrator reads BAD_REQUEST Release not found for an unknown release. */
	@Test
	void aGlobalAdministratorReadsReleaseNotFoundForAnUnknownRelease() throws Exception {
		UserData ga = mock(UserData.class);
		when(ga.isGlobalAdmin()).thenReturn(true);
		file = mock(MultipartFile.class);
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument("release")).thenReturn(UUID.randomUUID().toString());
		when(dfe.getArgument("file")).thenReturn(file);
		when(dfe.getArgument("scope")).thenReturn("RELEASE");
		signIn(ga);
		try {
			RelizaException e = assertThrows(RelizaException.class,
					() -> releaseVexImportDataFetcher.previewReleaseVexImport(dfe));
			assertEquals("Release not found", e.getMessage());
			verify(file, never()).getBytes();
		} finally {
			SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		}
	}
}
