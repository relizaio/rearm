/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ReleaseData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaPublicationData.TeaVexArtifact;
import io.reliza.model.dto.ArtifactUploadResponseDto;
import io.reliza.model.dto.OASResponseDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.service.TeaPublicationService.TeaGeneratedDocumentStatus;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-17 / FDAW-73 row 24, integration cell (REQ-55): the living VEX a TEA publication uploads for
 * customers carries the KEV and suppressed markers only, without the typed fields or the detail; the
 * unfiltered CycloneDX VEX of the same release carries them; and a KEV listing that changes is a new
 * version. The rig is {@code ReleaseVexIntegrationTest}'s (same spies, so the same Spring context): the
 * OCI push answers the sha256 of the bytes it received and the read-back answers those bytes; the
 * findings are set on the release the publish reads.
 */
class ReleaseVexCustomerAssessmentIntegrationTest extends AssessmentIntegrationTestBase {

	@MockitoSpyBean ReleaseService releaseServiceSpy;
	@MockitoSpyBean SharedArtifactService sharedArtifactSpy;
	@MockitoSpyBean SbomUpdateGuard sbomUpdateGuardSpy;

	/** Every pushed byte array, by its lowercase sha256. */
	private final Map<String, byte[]> retained = new ConcurrentHashMap<>();
	/** The findings each release's VEX reads. */
	private final Map<UUID, List<VulnerabilityDto>> findings = new ConcurrentHashMap<>();

	@BeforeEach
	void aVexThatSucceeds() throws Exception {
		doAnswer(inv -> {
			byte[] bytes = inv.<Resource>getArgument(0).getContentAsByteArray();
			String sha = Utils.bytesToHexSha256(bytes);
			retained.put(sha, bytes);
			OASResponseDto push = new OASResponseDto();
			ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
			oci.setDigest("sha256:" + sha);
			oci.setMediaType("application/json");
			oci.setSize(String.valueOf(bytes.length));
			push.setOciResponse(oci);
			push.setOciRepositoryName("downloadable-artifacts-test");
			push.setFileSHA256Digest(sha);
			return push;
		}).when(artifactService).uploadFileToConfiguredOci(any(), anyString(), any());
		doAnswer(inv -> {
			ArtifactData ad = inv.getArgument(0);
			String sha = TeaPublicationService.digestOf(ad, DigestScope.ORIGINAL_FILE).orElseThrow();
			return Mono.just(ResponseEntity.ok().body(retained.get(sha)));
		}).when(sharedArtifactSpy).downloadRawArtifact(any());
		doAnswer(inv -> {
			ReleaseData rd = inv.getArgument(0);
			ReleaseMetricsDto metrics = new ReleaseMetricsDto();
			metrics.setVulnerabilityDetails(new ArrayList<>(findings.getOrDefault(rd.getUuid(), List.of())));
			rd.setMetrics(metrics);
			return inv.callRealMethod();
		}).when(releaseServiceSpy).generateCdxVex(any(), any(), any(), any(), any(), any(), any());
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
	}

	private byte[] bytes(UUID row, int revision) throws Exception {
		ArtifactData ad = artifactService.getArtifactDataByVersion(row, revision).orElseThrow();
		return sharedArtifactSpy.downloadRawArtifact(ad).block().getBody();
	}

	private static TeaGeneratedDocumentStatus status(TeaPublishResult r) {
		assertEquals(1, r.documents().size(), r.documents().toString());
		return r.documents().getFirst().status();
	}

	@Test
	void theCustomerVexCarriesTheMarkersOnly() throws Exception {
		UUID release = componentRelease(P1).release();
		findings.put(release, List.of(finding(P1, CVE_A, false), finding(P1, CVE_B, false)));
		completeExploitable(AnalysisScope.RELEASE, release, P1, CVE_A, SEGMENTATION, INSTRUCTIONS);
		record(org, AnalysisScope.RELEASE, release, P1, CVE_B, AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_PRESENT, null, null, null, null, null);
		listInKev(org.getUuid(), CVE_A);

		TeaPublishResult first = publish(release, TeaPublishMode.PUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(first));
		TeaVexArtifact pin1 = first.publication().getVexArtifacts().getFirst();
		byte[] served1 = bytes(pin1.artifact(), pin1.version());
		String text1 = new String(served1, StandardCharsets.UTF_8);
		JsonNode a = vulnerability(Utils.OM.readTree(served1), CVE_A);
		assertEquals(List.of("reliza:assessment:knownExploited=true"), pairs(a));
		assertFalse(a.path("analysis").has("detail"), a.toString());
		for (String absent : List.of("Network segmentation", "reliza:assessment:riskLevel",
				"reliza:assessment:discoveryMethod")) {
			assertFalse(text1.contains(absent), absent);
		}
		// the control: the unfiltered CycloneDX VEX of the same release
		String unfiltered = releaseService.generateCdxVex(rd(release), true, false, null, null);
		for (String present : List.of("Network segmentation", "reliza:assessment:riskLevel",
				"reliza:assessment:discoveryMethod")) {
			assertTrue(unfiltered.contains(present), present);
		}

		// a second id listed: a new version (ensureVersion created, which the publish reports as PUBLISHED)
		listInKev(org.getUuid(), CVE_A, CVE_B);
		TeaPublishResult second = publish(release, TeaPublishMode.REPUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(second));
		TeaVexArtifact pin2 = second.publication().getVexArtifacts().getFirst();
		assertEquals(pin1.version() + 1, pin2.version());
		JsonNode served2 = Utils.OM.readTree(bytes(pin2.artifact(), pin2.version()));
		assertEquals(List.of("reliza:assessment:knownExploited=true"), pairs(vulnerability(served2, CVE_A)));
		assertEquals(List.of("reliza:assessment:knownExploited=true", "reliza:assessment:suppressed=true"),
				pairs(vulnerability(served2, CVE_B)));
	}
}
