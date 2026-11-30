/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.exceptions.IngestedSnapshotException;
import io.reliza.exceptions.IngestedSnapshotException.Reason;
import io.reliza.model.Artifact;
import io.reliza.repositories.ArtifactRepository;
import io.reliza.repositories.ReleaseRebomRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.SbomUpdateGuard.UploadKind;
import jakarta.persistence.EntityManager;

/**
 * TPF-195 design rows T-147 and T-139 (path 10), unit: where {@link SbomUpdateGuard#refuseUnauthorizedUpdate} asks the
 * ingested-snapshot seam. Without a bean it is the code of before: an organization-wide writer is answered without reading
 * an artifact row. With a bean the lineage's rows are read first, once, and an upload above the highest version they
 * record is put to the seam before the organization-wide shortcut; an upload at or below it is not.
 */
class SbomUpdateGuardSnapshotSeamTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final UUID SERIAL = UUID.randomUUID();

	private ArtifactRepository artifacts;
	private RebomService rebom;
	private SbomUpdateGuard guard;

	private static final SbomWriteAuthority ORG_WIDE = new SbomWriteAuthority() {
		@Override
		public boolean orgWideWrite() {
			return true;
		}

		@Override
		public boolean canWrite(UUID component) {
			return true;
		}

		@Override
		public String describe() {
			return "TEST:ORG_WIDE";
		}
	};

	@BeforeEach
	void build() {
		artifacts = mock(ArtifactRepository.class);
		rebom = mock(RebomService.class);
		guard = new SbomUpdateGuard(artifacts, mock(ArtifactAttachmentGuard.class), mock(ReleaseRebomRepository.class),
				mock(SharedReleaseService.class), mock(ReleaseRepository.class), mock(EntityManager.class), rebom);
	}

	private static Artifact row(String version) {
		Artifact a = new Artifact();
		a.setUuid(UUID.randomUUID());
		Map<String, Object> rd = new HashMap<>();
		rd.put("uuid", a.getUuid().toString());
		rd.put("org", ORG.toString());
		rd.put("type", "BOM");
		rd.put("version", version);
		a.setRecordData(rd);
		return a;
	}

	private UploadKind upload(int version) throws Exception {
		return guard.refuseUnauthorizedUpdate(ORG, SERIAL, SERIAL.toString(), version, ORG_WIDE, SERIAL.toString());
	}

	@Test
	void withoutABeanAnOrganizationWideWriterIsAnsweredWithoutARead() throws Exception {
		assertEquals(UploadKind.AUTHOR, upload(Integer.MAX_VALUE));
		verifyNoInteractions(artifacts, rebom);
	}

	@Test
	void withABeanTheLineageIsAskedAboutBeforeTheShortcut() throws Exception {
		UpstreamSnapshotGuard seam = mock(UpstreamSnapshotGuard.class);
		ReflectionTestUtils.setField(guard, "upstreamSnapshotGuard", seam);
		Artifact one = row("1");
		Artifact two = row("2");
		when(artifacts.findBomArtifactsByOrgAndInternalBom(ORG.toString(), SERIAL.toString())).thenReturn(List.of(one, two));

		// above the highest recorded version (2): asked with the rows' uuids, then the shortcut answers
		assertEquals(UploadKind.AUTHOR, upload(3));
		verify(seam).refuseLineageOfIngested(ORG, List.of(one.getUuid(), two.getUuid()));
		verify(artifacts, times(1)).findBomArtifactsByOrgAndInternalBom(ORG.toString(), SERIAL.toString());

		// the SPDX update arm's version
		assertEquals(UploadKind.AUTHOR, upload(Integer.MAX_VALUE));
		verify(seam, times(2)).refuseLineageOfIngested(ORG, List.of(one.getUuid(), two.getUuid()));

		// at the highest recorded version and below: not asked (row 10a)
		upload(2);
		upload(1);
		verify(seam, times(2)).refuseLineageOfIngested(any(), any());

		// a refusal of the seam is the answer, for an organization-wide writer too
		IngestedSnapshotException refusal = new IngestedSnapshotException(Reason.SBOM_LINEAGE_INGESTED);
		doThrow(refusal).when(seam).refuseLineageOfIngested(any(), any());
		assertSame(refusal, assertThrows(IngestedSnapshotException.class, () -> upload(3)));
	}

	@Test
	void withABeanALineageNobodyRecordsAsksNothing() throws Exception {
		UpstreamSnapshotGuard seam = mock(UpstreamSnapshotGuard.class);
		ReflectionTestUtils.setField(guard, "upstreamSnapshotGuard", seam);
		when(artifacts.findBomArtifactsByOrgAndInternalBom(ORG.toString(), SERIAL.toString())).thenReturn(List.of());
		when(rebom.latestStoredBomVersion(any(), any())).thenReturn(OptionalInt.empty());
		assertEquals(UploadKind.AUTHOR, upload(5));
		verify(seam, never()).refuseLineageOfIngested(any(), any());
	}
}
