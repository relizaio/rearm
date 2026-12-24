/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository.RootCandidateRow;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportAuditRepository;
import io.reliza.repositories.SbomComponentSupportRepository;

/**
 * SAFE-69 r1 to r7 (architecture 4.1, REQ-6901, REQ-6915): the release's own SBOM main components,
 * {@link SbomComponentService#ownRootCanonicalPurls} and {@link SbomComponentService#singleRootPurls}.
 * No database: the root query is mocked.
 */
class SbomComponentRootPurlsTest {

	private static final String FW = "pkg:npm/fw@3.3.0";

	private ArtifactSbomComponentRepository artifactSbomComponentRepository;
	private ReleaseArtifactIndexRepository indexRepository;
	private SbomComponentRepository sbomComponentRepository;
	private SharedReleaseService sharedReleaseService;
	private SbomComponentService service;

	@BeforeEach
	void setUp() {
		artifactSbomComponentRepository = mock(ArtifactSbomComponentRepository.class);
		indexRepository = mock(ReleaseArtifactIndexRepository.class);
		sbomComponentRepository = mock(SbomComponentRepository.class);
		service = new SbomComponentService(sbomComponentRepository, artifactSbomComponentRepository,
				indexRepository, mock(ArtifactCanonicalMapRepository.class),
				mock(SbomComponentSupportRepository.class), mock(SbomComponentSupportAuditRepository.class));
		sharedReleaseService = mock(SharedReleaseService.class);
		ReflectionTestUtils.setField(service, "sharedReleaseService", sharedReleaseService);
	}

	private static RootCandidateRow candidate(UUID artifact, String purl) {
		return new RootCandidateRow() {
			@Override
			public UUID getCanonicalArtifactUuid() {
				return artifact;
			}

			@Override
			public String getCanonicalPurl() {
				return purl;
			}
		};
	}

	@Test
	void r1OneArtifactOneCandidate() {
		UUID a = UUID.randomUUID();
		assertEquals(Set.of(FW), SbomComponentService.singleRootPurls(List.of(candidate(a, FW))));
	}

	@Test
	void r2OneArtifactTwoCandidatesGivesNothing() {
		UUID a = UUID.randomUUID();
		assertEquals(Set.of(), SbomComponentService.singleRootPurls(
				List.of(candidate(a, FW), candidate(a, "pkg:npm/lib@1.0"))));
	}

	@Test
	void r3TwoArtifactsOneCandidateEach() {
		assertEquals(Set.of(FW, "pkg:maven/acme/app@2.0"), SbomComponentService.singleRootPurls(List.of(
				candidate(UUID.randomUUID(), FW), candidate(UUID.randomUUID(), "pkg:maven/acme/app@2.0"))));
	}

	@Test
	void r4TwoArtifactsTheSamePurlGiveOneEntry() {
		Set<String> out = SbomComponentService.singleRootPurls(List.of(
				candidate(UUID.randomUUID(), FW), candidate(UUID.randomUUID(), FW)));
		assertEquals(1, out.size());
		assertEquals(Set.of(FW), out);
	}

	@Test
	void r5NullOrBlankPurlAddsNothing() {
		List<RootCandidateRow> rows = new ArrayList<>();
		rows.add(candidate(UUID.randomUUID(), null));
		rows.add(candidate(UUID.randomUUID(), "  "));
		assertEquals(Set.of(), SbomComponentService.singleRootPurls(rows));
	}

	@Test
	void r6CpeCandidateIsReturnedAsStored() {
		String cpe = "cpe:2.3:a:acme:fw:3.3:*:*:*:*:*:*:*";
		assertEquals(Set.of(cpe), SbomComponentService.singleRootPurls(List.of(candidate(UUID.randomUUID(), cpe))));
	}

	@Test
	void r7NoOrgOrNoArtifactsRunsNoQuery() {
		UUID org = UUID.randomUUID();
		UUID a = UUID.randomUUID();
		assertEquals(Set.of(), service.ownRootCanonicalPurls(null, Set.of(a)));
		assertEquals(Set.of(), service.ownRootCanonicalPurls(org, Set.of()));
		assertEquals(Set.of(), service.ownRootCanonicalPurls(org, null));
		verify(artifactSbomComponentRepository, never())
				.findRootCandidatesByOrgAndCanonicalArtifactUuidIn(anyString(), anyString());
		verifyNoInteractions(indexRepository, sharedReleaseService, sbomComponentRepository);

		// With both, exactly the root query, with the org and the artifacts it was given (F-4).
		when(artifactSbomComponentRepository.findRootCandidatesByOrgAndCanonicalArtifactUuidIn(any(), any()))
				.thenReturn(List.of(candidate(a, FW)));
		assertEquals(Set.of(FW), service.ownRootCanonicalPurls(org, Set.of(a)));
		verify(artifactSbomComponentRepository).findRootCandidatesByOrgAndCanonicalArtifactUuidIn(org.toString(),
				a.toString());
		verifyNoInteractions(indexRepository, sharedReleaseService, sbomComponentRepository);
	}
}
