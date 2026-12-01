/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.Link;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ArtifactUploadResponseDto;
import io.reliza.model.dto.OASResponseDto;

/**
 * FDAW-97 (REQ-165): an upload that names a row whose bytes ReARM holds and does not store the new
 * version in ReARM is refused before the file is read and before anything is written, whatever
 * version it names; every other upload is written as before. Spied {@link ArtifactService} as
 * {@link ArtifactServiceDirectStorageTagTest} builds it; no Spring context, no datasource.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class ArtifactServiceStorageChangeTest {

	private static final String REFUSAL = "A new version of an artifact stored in ReARM must also be stored in ReARM; "
			+ "add the external link as a new artifact.";
	private static final byte[] BYTES = "{\"document\":\"C\"}\n".getBytes(StandardCharsets.UTF_8);

	private ArtifactService artifactService;
	private final AtomicInteger opens = new AtomicInteger();

	@BeforeEach
	void setUp() throws Exception {
		artifactService = spy(new ArtifactService(null, null, "reliza", "http://localhost"));
		ReflectionTestUtils.setField(artifactService, "sbomUpdateGuard", mock(SbomUpdateGuard.class));
		ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
		oci.setDigest("sha256:" + "e".repeat(64));
		oci.setSize("17");
		oci.setMediaType("application/json");
		OASResponseDto push = new OASResponseDto();
		push.setOciResponse(oci);
		push.setOciRepositoryName("downloadable-artifacts-2026-11");
		doReturn(push).when(artifactService).uploadFileToConfiguredOci(any(Resource.class), anyString(), any());
		doAnswer(inv -> {
			Artifact a = new Artifact();
			a.setUuid(((ArtifactDto) inv.getArgument(0)).getUuid());
			return a;
		}).when(artifactService).persistArtifact(any(), any());
	}

	/** A file that counts how often it is opened. */
	private Resource file() {
		return new ByteArrayResource(BYTES) {
			@Override public String getFilename() { return "doc.json"; }
			@Override public InputStream getInputStream() throws IOException {
				opens.incrementAndGet();
				return super.getInputStream();
			}
		};
	}

	private static ArtifactData row(UUID uuid, ArtifactType type, StoredIn storedIn, boolean internalBom) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", uuid);
		ad.setType(type);
		ad.setStoredIn(storedIn);
		ad.setVersion("1");
		if (internalBom) ad.setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE));
		return ad;
	}

	private static ArtifactDto dto(UUID uuid, ArtifactType type, StoredIn storedIn, String version) {
		Link link = new Link();
		link.setUri("https://example.com/doc.json");
		return ArtifactDto.builder()
				.uuid(uuid)
				.org(UUID.randomUUID())
				.type(type)
				.bomFormat(ArtifactType.BOM == type ? BomFormat.CYCLONEDX : null)
				.displayIdentifier("doc")
				.storedIn(storedIn)
				.version(version)
				.downloadLinks(StoredIn.REARM == storedIn ? null : List.of(link))
				.digestRecords(new LinkedHashSet<>())
				.build();
	}

	private UUID upload(ArtifactDto dto) throws RelizaException {
		return artifactService.uploadArtifact(dto, file(), new RebomOptions(), SbomWriteAuthority.NO_PRINCIPAL, null);
	}

	private UUID existing(ArtifactData ad) {
		doReturn(Optional.of(ad)).when(artifactService).getArtifactData(ad.getUuid());
		return ad.getUuid();
	}

	private ArtifactDto persisted() throws RelizaException {
		ArgumentCaptor<ArtifactDto> c = ArgumentCaptor.forClass(ArtifactDto.class);
		verify(artifactService).persistArtifact(c.capture(), any());
		return c.getValue();
	}

	// ------------------------------------------------------------------ (a) the refusal

	@Test
	void anUploadNotStoredInReArmOverStoredBytesIsRefusedAtEveryVersionBeforeAnything() throws Exception {
		List<ArtifactData> held = List.of(
				row(UUID.randomUUID(), ArtifactType.OTHER, StoredIn.REARM, false),
				row(UUID.randomUUID(), ArtifactType.BOM, StoredIn.REARM, true),
				row(UUID.randomUUID(), ArtifactType.BOM, null, true),
				row(UUID.randomUUID(), ArtifactType.BOM, StoredIn.EXTERNALLY, true));
		List<String> got = new ArrayList<>();
		List<String> want = new ArrayList<>();
		for (ArtifactData ad : held) {
			UUID uuid = existing(ad);
			for (StoredIn declared : Arrays.asList(StoredIn.EXTERNALLY, null)) {
				for (String version : Arrays.asList("1", "2", "0", "", null)) {
					String cell = ad.getType() + "/" + ad.getStoredIn() + "/" + declared + "/" + version + ": ";
					want.add(cell + RelizaException.class.getName() + ": " + REFUSAL);
					try {
						upload(dto(uuid, ad.getType(), declared, version));
						got.add(cell + "written");
					} catch (Throwable t) {
						got.add(cell + t.getClass().getName() + ": " + t.getMessage());
					}
				}
			}
		}
		assertEquals(40, want.size());
		assertEquals(want, got);
		verify(artifactService, never()).persistArtifact(any(), any());
		verify(artifactService, never()).uploadFileToConfiguredOci(any(Resource.class), any(), any());
		assertEquals(0, opens.get(), "the file is not read");
	}

	// ------------------------------------------------------------------ (b) to (f) what is still written

	@Test
	void aNewExternalArtifactWithAFileIsStillWritten() throws Exception {
		UUID written = upload(dto(null, ArtifactType.OTHER, StoredIn.EXTERNALLY, "1"));

		ArtifactDto p = persisted();
		assertNotNull(written);
		assertEquals(written, p.getUuid());
		assertEquals(StoredIn.EXTERNALLY, p.getStoredIn());
		assertEquals("1", p.getVersion());
		verify(artifactService, never()).uploadFileToConfiguredOci(any(Resource.class), any(), any());
	}

	@Test
	void anExternalRowIsStillRewrittenAtItsOwnVersion() throws Exception {
		UUID uuid = existing(row(UUID.randomUUID(), ArtifactType.OTHER, StoredIn.EXTERNALLY, false));

		assertEquals(uuid, upload(dto(uuid, ArtifactType.OTHER, StoredIn.EXTERNALLY, "1")));

		ArtifactDto p = persisted();
		assertEquals(uuid, p.getUuid());
		assertEquals(StoredIn.EXTERNALLY, p.getStoredIn());
		assertEquals("1", p.getVersion());
	}

	@Test
	void aRowWithNoStorageAndNoBomIsStillRewritten() throws Exception {
		UUID uuid = existing(row(UUID.randomUUID(), ArtifactType.OTHER, null, false));

		assertEquals(uuid, upload(dto(uuid, ArtifactType.OTHER, StoredIn.EXTERNALLY, "1")));

		assertEquals(StoredIn.EXTERNALLY, persisted().getStoredIn());
	}

	@Test
	void aNewVersionStoredInReArmOverStoredBytesIsStillWritten() throws Exception {
		UUID uuid = existing(row(UUID.randomUUID(), ArtifactType.OTHER, StoredIn.REARM, false));

		assertEquals(uuid, upload(dto(uuid, ArtifactType.OTHER, StoredIn.REARM, null)));

		ArtifactDto p = persisted();
		assertEquals(StoredIn.REARM, p.getStoredIn());
		assertEquals("2", p.getVersion());
		verify(artifactService).uploadFileToConfiguredOci(any(Resource.class), anyString(), any());
	}

	@Test
	void aFileStoredInReArmOverAnExternalRowIsStillWritten() throws Exception {
		UUID uuid = existing(row(UUID.randomUUID(), ArtifactType.OTHER, StoredIn.EXTERNALLY, false));

		assertEquals(uuid, upload(dto(uuid, ArtifactType.OTHER, StoredIn.REARM, null)));

		ArtifactDto p = persisted();
		assertEquals(StoredIn.REARM, p.getStoredIn());
		assertEquals("2", p.getVersion());
		verify(artifactService).uploadFileToConfiguredOci(any(Resource.class), anyString(), any());
	}

	// ------------------------------------------------------------------ (g) the one predicate

	@Test
	void aRowHoldsStoredBytesWhenStoredInReArmOrCarryingAnInternalBom() {
		List<Boolean> got = new ArrayList<>();
		for (StoredIn s : Arrays.asList(StoredIn.REARM, StoredIn.EXTERNALLY, null)) {
			for (boolean bom : List.of(true, false)) {
				got.add(ArtifactService.holdsStoredBytes(row(UUID.randomUUID(), ArtifactType.BOM, s, bom)));
			}
		}
		assertEquals(List.of(true, true, true, false, true, false), got);
	}
}
