/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;

/**
 * TPF-217 design row T-430 (TPF-226, design 3.6): the batch entry of {@link VulnAnalysisUpdateService}
 * resolves the targets of every analysis of one transaction into one set of artifacts and one of
 * releases, computes each target once, every artifact before any release, and a failing finder or
 * compute costs its own item only. The service is built by hand with mocks injected by reflection,
 * as {@code VulnAnalysisUpdateServiceKevReGateTest} does. No Spring context.
 */
class VulnAnalysisUpdateServiceBatchTest {

	private static final String PURL = "pkg:npm/tpf226-batch@1.0.0";

	private ArtifactService artifactService;
	private SharedReleaseService sharedReleaseService;
	private ReleaseService releaseService;
	private VulnAnalysisUpdateService service;

	private final UUID org = UUID.randomUUID();
	private final UUID r1 = UUID.randomUUID();
	private final UUID r2 = UUID.randomUUID();
	private final UUID r3 = UUID.randomUUID();
	private final UUID a1 = UUID.randomUUID();
	private final UUID a2 = UUID.randomUUID();

	@BeforeEach
	void wireMocks() throws Exception {
		artifactService = mock(ArtifactService.class);
		sharedReleaseService = mock(SharedReleaseService.class);
		releaseService = mock(ReleaseService.class);
		service = new VulnAnalysisUpdateService();
		inject("artifactService", artifactService);
		inject("sharedReleaseService", sharedReleaseService);
		inject("releaseService", releaseService);
	}

	private void inject(String field, Object value) throws Exception {
		Field f = VulnAnalysisUpdateService.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(service, value);
	}

	/** A vulnerability analysis of {@code findingId} at {@link #PURL} (location and raw location alike). */
	private VulnAnalysisData analysis(String findingId, AnalysisScope scope, UUID scopeUuid) {
		return VulnAnalysisData.createVulnAnalysisData(org, PURL, PURL, LocationType.PURL, findingId, List.of(),
				FindingType.VULNERABILITY, scope, scopeUuid, AnalysisScope.RELEASE == scope ? scopeUuid : null, null,
				null, AnalysisState.EXPLOITABLE, null, "tpf226", WhoUpdated.getTestWhoUpdated());
	}

	/** The ORG-scope analysis of the rows: its finders name a1 and a2 and r1 and r2, each with a duplicate. */
	private VulnAnalysisData orgWide() {
		when(artifactService.findArtifactUuidsWithVulnerability(org, PURL, "CVE-2099-ORG"))
				.thenReturn(List.of(a1, a2, a1));
		when(sharedReleaseService.findReleaseUuidsWithVulnerability(org, PURL, "CVE-2099-ORG"))
				.thenReturn(List.of(r1, r2, r2));
		return analysis("CVE-2099-ORG", AnalysisScope.ORG, org);
	}

	/** Arm 1: each artifact once, each release once, every artifact before any release. */
	@Test
	void eachTargetIsComputedOnceAndEveryArtifactBeforeAnyRelease() {
		List<VulnAnalysisData> batch = List.of(analysis("CVE-2099-1", AnalysisScope.RELEASE, r1), orgWide(),
				analysis("CVE-2099-2", AnalysisScope.RELEASE, r1));

		service.processVulnAnalysisUpdates(batch);

		verify(artifactService, times(1)).computeArtifactMetrics(a1);
		verify(artifactService, times(1)).computeArtifactMetrics(a2);
		verify(artifactService, times(2)).computeArtifactMetrics(any());
		verify(releaseService, times(1)).computeReleaseMetrics(r1, false);
		verify(releaseService, times(1)).computeReleaseMetrics(r2, false);
		verify(releaseService, times(2)).computeReleaseMetrics(any(), anyBoolean());
		InOrder order = inOrder(artifactService, releaseService);
		order.verify(artifactService).computeArtifactMetrics(a1);
		order.verify(artifactService).computeArtifactMetrics(a2);
		order.verify(releaseService).computeReleaseMetrics(r1, false);
		order.verify(releaseService).computeReleaseMetrics(r2, false);
	}

	/** Arm 2: the finder of the first analysis throws; the other analyses' targets are still computed. */
	@Test
	void aFinderThatThrowsCostsItsAnalysisOnly() {
		when(artifactService.findArtifactUuidsWithVulnerability(org, PURL, "CVE-2099-ORG"))
				.thenThrow(new IllegalStateException("tpf226 finder"));
		UUID branch = UUID.randomUUID();
		when(sharedReleaseService.findReleaseUuidsWithVulnerabilityInBranch(org, branch, PURL, "CVE-2099-BR"))
				.thenReturn(List.of(r3));
		List<VulnAnalysisData> batch = List.of(analysis("CVE-2099-ORG", AnalysisScope.ORG, org),
				analysis("CVE-2099-1", AnalysisScope.RELEASE, r1), analysis("CVE-2099-BR", AnalysisScope.BRANCH, branch));

		service.processVulnAnalysisUpdates(batch);

		verify(artifactService, never()).computeArtifactMetrics(any());
		verify(releaseService, times(1)).computeReleaseMetrics(r1, false);
		verify(releaseService, times(1)).computeReleaseMetrics(r3, false);
		verify(releaseService, times(2)).computeReleaseMetrics(any(), anyBoolean());
	}

	/** Arm 3: the compute of the first release (and of the first artifact) throws; the others are still computed. */
	@Test
	void aComputeThatThrowsCostsItsTargetOnly() {
		doThrow(new IllegalStateException("tpf226 release compute")).when(releaseService).computeReleaseMetrics(r1,
				false);
		doThrow(new IllegalStateException("tpf226 artifact compute")).when(artifactService).computeArtifactMetrics(a1);

		service.processVulnAnalysisUpdates(List.of(orgWide()));

		verify(artifactService).computeArtifactMetrics(a2);
		verify(releaseService).computeReleaseMetrics(r1, false);
		verify(releaseService).computeReleaseMetrics(r2, false);
	}

	/** BRANCH and COMPONENT resolve through their finders; a scope without a rule computes nothing. */
	@Test
	void branchAndComponentScopesUseTheirFinders() {
		UUID branch = UUID.randomUUID();
		UUID component = UUID.randomUUID();
		when(sharedReleaseService.findReleaseUuidsWithVulnerabilityInBranch(eq(org), eq(branch), eq(PURL), any()))
				.thenReturn(List.of(r2));
		when(sharedReleaseService.findReleaseUuidsWithVulnerabilityInComponent(eq(org), eq(component), eq(PURL), any()))
				.thenReturn(List.of(r3, r2));

		service.processVulnAnalysisUpdates(List.of(analysis("CVE-2099-B", AnalysisScope.BRANCH, branch),
				analysis("CVE-2099-C", AnalysisScope.COMPONENT, component),
				analysis("CVE-2099-G", AnalysisScope.RESOURCE_GROUP, UUID.randomUUID())));

		InOrder order = inOrder(releaseService);
		order.verify(releaseService).computeReleaseMetrics(r2, false);
		order.verify(releaseService).computeReleaseMetrics(r3, false);
		verify(releaseService, times(2)).computeReleaseMetrics(any(), anyBoolean());
		verifyNoInteractions(artifactService);
	}
}
