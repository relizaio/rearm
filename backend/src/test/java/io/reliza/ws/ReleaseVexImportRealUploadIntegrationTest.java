/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.UserData;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.service.ArtifactServiceSpies;

/**
 * FDAW-241 design row 11 (REQ-377): the release VEX import apply with the real
 * {@code ArtifactService.uploadArtifact}. The shared rig stubs both overloads (which is why no VEX import test saw
 * the upload dto without a storage); here they run for real and only the registry push is kept in memory.
 */
class ReleaseVexImportRealUploadIntegrationTest extends ReleaseVexImportTestBase {

	@Test
	void theAppliedVexFileIsStoredInReArmAsTheReleaseVexArtifact() throws Exception {
		List<String> pushed = new ArrayList<>();
		ArtifactServiceSpies.registryAnswersWithTheBytesDigest(uploads, pushed);
		doCallRealMethod().when(uploads).uploadArtifact(any(), any(), any(), any(), any(), any());
		doCallRealMethod().when(uploads).uploadArtifact(any(), any(), any(), any(), any());

		World w = world();
		UserData u = importer(w);
		String cve = cve();
		seedFindings(w.release(), finding(w.purl(), cve, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(cve, notAffectedAnalysis(), "high", w.purl()));
		String docSha256 = Utils.bytesToHexSha256(doc.getBytes(StandardCharsets.UTF_8));
		List<UUID> before = new ArrayList<>(rd(w.release()).getArtifacts());

		// (a) the apply returns and names a source artifact
		ReleaseVexImportResult r = previewAndApply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT");
		UUID source = r.artifact();
		assertNotNull(source, "the apply names its source artifact");

		// (b) the dto that reached the upload is a VEX stored in ReARM
		ArgumentCaptor<ArtifactDto> dto = ArgumentCaptor.forClass(ArtifactDto.class);
		verify(uploads).uploadArtifact(dto.capture(), any(), any(), any(), any(), any());
		assertEquals(List.of(ArtifactType.VEX, StoredIn.REARM),
				List.of(dto.getValue().getType(), dto.getValue().getStoredIn()));

		// (c) the release holds one more artifact, the source artifact, stored in ReARM with the document's SHA-256
		List<UUID> after = rd(w.release()).getArtifacts();
		assertEquals(before.size() + 1, after.size(), "release artifacts " + before + " -> " + after);
		assertTrue(after.contains(source) && !before.contains(source), "the new artifact is the source artifact");
		ArtifactData stored = uploads.getArtifactData(source).orElseThrow();
		assertEquals(StoredIn.REARM, stored.getStoredIn());
		List<String> originalFile = stored.getDigestRecords().stream()
				.filter(d -> DigestScope.ORIGINAL_FILE == d.scope() && DigestAlgorithm.SHA_256 == d.algo())
				.map(ArtifactData.DigestRecord::digest).toList();
		assertEquals(List.of(docSha256), originalFile);

		// (d) exactly one push, of the document's bytes
		assertEquals(List.of(docSha256), pushed);

		// (e) step 4 ran
		assertNotNull(storedAnalysis(w, w.purl(), cve, AnalysisScope.RELEASE), "the statement was applied");
	}
}
