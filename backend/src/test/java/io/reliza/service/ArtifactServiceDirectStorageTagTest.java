/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Link;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ArtifactUploadResponseDto;
import io.reliza.model.dto.OASResponseDto;

/**
 * FDAW-79 design row 1: the registry tag of a document stored directly in ReARM is
 * {@code <artifact uuid>-<sha256 of its bytes>}, computed by the server, so no later upload can
 * re-point the tag an earlier version's manifest sits under; every declared SHA-256 record must
 * match the bytes; and a declared {@code OCI_STORAGE} record is refused on every artifact write
 * (3.2a). Spied {@link ArtifactService} as {@link ArtifactServiceRawUploadRetentionTest} builds it.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class ArtifactServiceDirectStorageTagTest {

	private static final byte[] A = "{\"document\":\"A\"}\n".getBytes(StandardCharsets.UTF_8);
	private static final byte[] B = "{\"document\":\"B\"}\n".getBytes(StandardCharsets.UTF_8);
	private static final String MANIFEST = "e".repeat(64);
	private static final String OCI_REFUSAL = "Digest scope OCI_STORAGE is computed by ReARM and may not be supplied on an artifact.";
	private static final String MISMATCH = "The declared SHA-256 digest does not match the uploaded file.";

	private ArtifactService artifactService;

	@BeforeEach
	void setUp() throws Exception {
		artifactService = spy(new ArtifactService(null, null, "reliza", "http://localhost"));
		ReflectionTestUtils.setField(artifactService, "sbomUpdateGuard", mock(SbomUpdateGuard.class));
		ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
		oci.setDigest("sha256:" + MANIFEST);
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

	private static String sha(byte[] b) {
		return Utils.bytesToHexSha256(b);
	}

	private static Resource file(byte[] bytes, String name) {
		return new ByteArrayResource(bytes) {
			@Override public String getFilename() { return name; }
		};
	}

	private static ArtifactDto otherDto(UUID uuid, DigestRecord... records) {
		return ArtifactDto.builder()
			.uuid(uuid)
			.org(UUID.randomUUID())
			.type(ArtifactType.OTHER)
			.storedIn(StoredIn.REARM)
			.digestRecords(new LinkedHashSet<>(List.of(records)))
			.build();
	}

	private UUID upload(ArtifactDto dto, byte[] bytes) throws RelizaException {
		return artifactService.uploadArtifact(dto, file(bytes, "doc.json"), new RebomOptions(),
				SbomWriteAuthority.NO_PRINCIPAL, null);
	}

	private record Push(String tag, String inputDigest) {}

	private List<Push> pushes() {
		ArgumentCaptor<String> tag = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> digest = ArgumentCaptor.forClass(String.class);
		verify(artifactService, atLeast(0)).uploadFileToConfiguredOci(any(Resource.class), tag.capture(), digest.capture());
		List<Push> out = new ArrayList<>();
		for (int i = 0; i < tag.getAllValues().size(); i++) out.add(new Push(tag.getAllValues().get(i), digest.getAllValues().get(i)));
		return out;
	}

	private void neverPushed() throws RelizaException {
		verify(artifactService, never()).uploadFileToConfiguredOci(any(Resource.class), any(), any());
		verify(artifactService, never()).persistArtifact(any(), any());
	}

	private ArtifactDto persisted() throws RelizaException {
		ArgumentCaptor<ArtifactDto> c = ArgumentCaptor.forClass(ArtifactDto.class);
		verify(artifactService).persistArtifact(c.capture(), any());
		return c.getValue();
	}

	private static ArtifactData existingRow(UUID uuid, String version) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", uuid);
		ad.setVersion(version);
		ad.setStoredIn(StoredIn.REARM);
		ad.setType(ArtifactType.OTHER);
		return ad;
	}

	// ------------------------------------------------------------------ (a), (b): the tag

	@Test
	void aNewRowIsPushedUnderItsUuidAndTheSha256OfItsBytes() throws Exception {
		UUID row = upload(otherDto(null), A);

		assertEquals(List.of(new Push(row + "-" + sha(A), sha(A))), pushes());
	}

	@Test
	void anInPlaceVersionIsPushedUnderItsOwnTag() throws Exception {
		UUID row = UUID.randomUUID();
		doReturn(Optional.of(existingRow(row, "1"))).when(artifactService).getArtifactData(row);

		upload(otherDto(row), B);

		Push p = pushes().get(0);
		assertEquals(new Push(row + "-" + sha(B), sha(B)), p);
		assertNotEquals(row + "-" + sha(A), p.tag(), "two contents on one row must have two tags");
		assertEquals("2", persisted().getVersion());
	}

	// ------------------------------------------------------------------ (c), (d): a declared SHA-256

	@Test
	void aDeclaredSha256InUpperCaseIsComparedButTheComputedValueIsSent() throws Exception {
		UUID row = upload(otherDto(null, new DigestRecord(DigestAlgorithm.SHA_256, sha(A).toUpperCase(), DigestScope.ORIGINAL_FILE)), A);

		assertEquals(List.of(new Push(row + "-" + sha(A), sha(A))), pushes());
	}

	@Test
	void aDeclaredSha256ThatDiffersIsRefusedBeforeThePush() throws Exception {
		ArtifactDto dto = otherDto(null, new DigestRecord(DigestAlgorithm.SHA_256, "0".repeat(64), DigestScope.ORIGINAL_FILE));

		RelizaException e = assertThrows(RelizaException.class, () -> upload(dto, A));

		assertEquals(MISMATCH, e.getMessage());
		neverPushed();
	}

	// ------------------------------------------------------------------ (e): streaming hash

	@Test
	void resourceToHexSha256AnswersWhatBytesToHexSha256Answers() throws Exception {
		byte[] big = new byte[1_048_577];
		for (int i = 0; i < big.length; i++) big[i] = (byte) (i * 31);
		for (byte[] b : List.of(new byte[0], new byte[] { 7 }, big)) {
			assertEquals(Utils.bytesToHexSha256(b), Utils.resourceToHexSha256(new ByteArrayResource(b)), "length " + b.length);
		}
	}

	@Test
	void aResourceThatCannotBeReadIsARelizaException() {
		Resource broken = new AbstractResource() {
			@Override public String getDescription() { return "broken"; }
			@Override public InputStream getInputStream() throws IOException { throw new IOException("disk gone"); }
		};

		RelizaException e = assertThrows(RelizaException.class, () -> Utils.resourceToHexSha256(broken));

		assertEquals("Cannot read uploaded artifact.", e.getMessage());
	}

	// ------------------------------------------------------------------ (f): the tag's shape

	@Test
	void theRegistryTagIsAValidOciTag() {
		String tag = "rearm-" + ArtifactService.directStorageTag(UUID.randomUUID(), sha(A));

		assertEquals(107, tag.length());
		assertTrue(tag.matches("[a-z0-9-]+"), tag);
	}

	// ------------------------------------------------------------------ (g): every declared SHA-256 record

	@Test
	void everyDeclaredSha256RecordIsComparedInEitherOrder() throws Exception {
		DigestRecord good = new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.ORIGINAL_FILE);
		DigestRecord bad = new DigestRecord(DigestAlgorithm.SHA_256, "c".repeat(64), DigestScope.ORIGINAL_FILE);
		for (List<DigestRecord> order : List.of(List.of(good, bad), List.of(bad, good))) {
			ArtifactDto dto = otherDto(null, order.toArray(DigestRecord[]::new));
			RelizaException e = assertThrows(RelizaException.class, () -> upload(dto, A), "order " + order);
			assertEquals(MISMATCH, e.getMessage());
		}
		neverPushed();
	}

	@Test
	void twoDeclaredSha256RecordsThatBothMatchArePushed() throws Exception {
		UUID row = upload(otherDto(null,
				new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.ORIGINAL_FILE),
				new DigestRecord(DigestAlgorithm.SHA_256, sha(A).toUpperCase(Locale.ROOT), DigestScope.ORIGINAL_FILE)), A);

		assertEquals(List.of(new Push(row + "-" + sha(A), sha(A))), pushes());
	}

	// ------------------------------------------------------------------ (h): null-safe

	@Test
	void aRecordWithoutAnAlgorithmIsRefusedWithAMessage() throws Exception {
		ArtifactDto dto = otherDto(null, new DigestRecord(null, sha(A), DigestScope.ORIGINAL_FILE));

		RelizaException e = assertThrows(RelizaException.class, () -> upload(dto, A));

		assertEquals("A declared digest record needs an algorithm.", e.getMessage());
		neverPushed();
	}

	@Test
	void aSha256RecordWithoutADigestDiffers() throws Exception {
		ArtifactDto dto = otherDto(null, new DigestRecord(DigestAlgorithm.SHA_256, null, DigestScope.ORIGINAL_FILE));

		RelizaException e = assertThrows(RelizaException.class, () -> upload(dto, A));

		assertEquals(MISMATCH, e.getMessage());
		neverPushed();
	}

	@Test
	void aSha512RecordIsNotCompared() throws Exception {
		UUID row = upload(otherDto(null, new DigestRecord(DigestAlgorithm.SHA_512, "anything", DigestScope.ORIGINAL_FILE)), A);

		assertEquals(List.of(new Push(row + "-" + sha(A), sha(A))), pushes());
	}

	// ------------------------------------------------------------------ (i): nothing a caller names reaches the tag

	@Test
	void nothingACallerNamesReachesTheTag() throws Exception {
		ArtifactDto dto = otherDto(null);
		dto.setTags(new ArrayList<>(List.of(
				new TagRecord(CommonVariables.TAG_FIELD, UUID.randomUUID().toString(), Removable.YES),
				new TagRecord(CommonVariables.FILE_NAME_FIELD, "../x", Removable.YES))));
		dto.setDisplayIdentifier("evil-" + "f".repeat(64));

		UUID row = artifactService.uploadArtifact(dto, file(A, UUID.randomUUID().toString()), new RebomOptions(),
				SbomWriteAuthority.NO_PRINCIPAL, null);

		assertEquals(List.of(new Push(row + "-" + sha(A), sha(A))), pushes());
	}

	// ------------------------------------------------------------------ (j): a declared OCI_STORAGE record (F-2)

	@Test
	void aDeclaredOciStorageRecordIsRefusedBeforeAnythingIsStored() throws Exception {
		DigestRecord orig = new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.ORIGINAL_FILE);
		DigestRecord oci = new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.OCI_STORAGE);
		List<List<DigestRecord>> cases = List.of(
				List.of(oci),
				List.of(new DigestRecord(DigestAlgorithm.SHA_256, sha(A).toUpperCase(), DigestScope.OCI_STORAGE)),
				List.of(new DigestRecord(DigestAlgorithm.SHA_512, "anything", DigestScope.OCI_STORAGE)),
				List.of(new DigestRecord(null, null, DigestScope.OCI_STORAGE)),
				List.of(orig, oci),
				List.of(oci, orig));
		for (List<DigestRecord> records : cases) {
			ArtifactDto dto = otherDto(null, records.toArray(DigestRecord[]::new));
			RelizaException e = assertThrows(RelizaException.class, () -> upload(dto, A), "records " + records);
			assertEquals(OCI_REFUSAL, e.getMessage());
		}
		neverPushed();
	}

	@Test
	void withoutTheDeclaredRecordTheRowHoldsOneOciStorageRecordTheServers() throws Exception {
		UUID row = upload(otherDto(null, new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.ORIGINAL_FILE)), A);

		assertEquals(List.of(new Push(row + "-" + sha(A), sha(A))), pushes());
		List<DigestRecord> ociRecords = persisted().getDigestRecords().stream()
				.filter(dr -> DigestScope.OCI_STORAGE == dr.scope()).toList();
		assertEquals(1, ociRecords.size(), String.valueOf(ociRecords));
		assertEquals(MANIFEST, ociRecords.get(0).digest());
	}

	@Test
	void aDeclaredOciStorageRecordIsRefusedOnTheSbomPathToo() throws Exception {
		BomLifecycleService bomLifecycleService = mock(BomLifecycleService.class);
		ReflectionTestUtils.setField(artifactService, "bomLifecycleService", bomLifecycleService);
		ArtifactDto dto = ArtifactDto.builder()
				.org(UUID.randomUUID())
				.type(ArtifactType.BOM)
				.bomFormat(BomFormat.CYCLONEDX)
				.storedIn(StoredIn.REARM)
				.digestRecords(new LinkedHashSet<>(List.of(
						new DigestRecord(DigestAlgorithm.SHA_256, "a".repeat(64), DigestScope.OCI_STORAGE))))
				.build();
		byte[] bom = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1}".getBytes(StandardCharsets.UTF_8);

		RelizaException e = assertThrows(RelizaException.class, () -> upload(dto, bom));

		assertEquals(OCI_REFUSAL, e.getMessage());
		neverPushed();
		verify(bomLifecycleService, never()).processBomArtifact(any(), any(), any(), any(), any(), any(), any());
	}

	// ------------------------------------------------------------------ (k): the other two guard sites

	private static ArtifactDto fileLess(DigestRecord record) {
		return ArtifactDto.builder()
				.org(UUID.randomUUID())
				.type(ArtifactType.OTHER)
				.storedIn(StoredIn.EXTERNALLY)
				.downloadLinks(List.of(Link.builder().uri("https://example.com/doc.json").build()))
				.digestRecords(new LinkedHashSet<>(List.of(record)))
				.build();
	}

	@Test
	void theFileLessWriteRefusesADeclaredOciStorageRecord() throws Exception {
		ArtifactDto dto = fileLess(new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.OCI_STORAGE));

		RelizaException e = assertThrows(RelizaException.class, () -> artifactService.createArtifact(dto, null));

		assertEquals(OCI_REFUSAL, e.getMessage());
		verify(artifactService, never()).persistArtifact(any(), any());
	}

	@Test
	void theFileLessWriteKeepsAnOriginalFileRecord() throws Exception {
		artifactService.createArtifact(fileLess(new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.ORIGINAL_FILE)), null);

		verify(artifactService).persistArtifact(any(), any());
	}

	private static Map<String, Object> entry(DigestRecord... records) {
		Map<String, Object> m = new HashMap<>();
		m.put("type", "OTHER");
		m.put("displayIdentifier", "doc");
		m.put("file", new MockMultipartFile("file", "doc.json", "application/json", A));
		if (records.length > 0) m.put("digestRecords", new LinkedHashSet<>(List.of(records)));
		return m;
	}

	@Test
	void theUploadListCheckRefusesADeclaredOciStorageRecord() {
		DigestRecord oci = new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.OCI_STORAGE);
		Map<String, Object> own = entry(oci);
		Map<String, Object> nested = entry();
		nested.put("artifacts", List.of(entry(oci)));

		for (Map<String, Object> m : List.of(own, nested)) {
			RelizaException e = assertThrows(RelizaException.class, () -> artifactService.validateUploadInput(m));
			assertEquals(OCI_REFUSAL, e.getMessage());
		}
	}

	@Test
	void theUploadListCheckPassesTheSameEntriesWithoutIt() throws Exception {
		DigestRecord orig = new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.ORIGINAL_FILE);
		Map<String, Object> nested = entry();
		nested.put("artifacts", List.of(entry(orig)));

		artifactService.validateUploadInput(entry(orig));
		artifactService.validateUploadInput(nested);
	}

	@Test
	void theDeclaredStorageGuardPassesEveryOtherScope() throws Exception {
		Utils.rejectDeclaredStorageDigestScope(null);
		Utils.rejectDeclaredStorageDigestScope(Set.of());
		Utils.rejectDeclaredStorageDigestScope(new LinkedHashSet<>(List.of(
				new DigestRecord(DigestAlgorithm.SHA_256, sha(A), DigestScope.ORIGINAL_FILE),
				new DigestRecord(DigestAlgorithm.SHA_256, sha(B), DigestScope.REARM))));
	}

	@Test
	void theServerDerivedGuardStillAcceptsADeclaredOciStorageRecord() throws Exception {
		// deliverables declare image digests under this scope (design 3.2a step 3)
		Utils.rejectServerDerivedDigestScopes(new LinkedHashSet<>(List.of(
				new DigestRecord(DigestAlgorithm.SHA_256, "an-image-digest", DigestScope.OCI_STORAGE))));
	}
}
