/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.tea;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaPublishedCollectionData.TeaArtifactOrigin;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.tea.TeaArtifactType;
import io.reliza.model.tea.TeaChecksumType;
import io.reliza.model.tea.TeaErrorResponse;
import io.reliza.model.tea.TeaUnknownErrorType;
import io.reliza.model.tea.publication.TeaArtifactDocument;
import io.reliza.model.tea.publication.TeaArtifactFormatDocument;
import io.reliza.model.tea.publication.TeaChecksumDocument;
import io.reliza.service.ArtifactService;
import io.reliza.service.SharedArtifactService;
import io.reliza.service.TeaAuthorizationService.TeaAccess;
import io.reliza.service.TeaAuthorizationService.TeaCaller;
import io.reliza.service.TeaPublicationService;
import io.reliza.service.TeaPublicationService.TeaExposureState;
import io.reliza.service.TeaPublicationService.TeaPublicationExposure;
import io.reliza.service.tea.TeaArtifactSurfaceService.ArtifactRevision;
import io.reliza.service.tea.TeaArtifactSurfaceService.TeaWithdrawnReason;
import io.reliza.service.tea.TeaArtifactSurfaceService.TeaWithdrawnRevision;
import io.reliza.service.tea.TeaContentUnavailableException.Kind;
import io.reliza.service.tea.TeaSurfaceService.Access;
import io.reliza.service.tea.TeaSurfaceService.Decision;
import io.reliza.service.tea.TeaSurfaceService.TeaOrg;
import io.reliza.ws.tea.TeaJson;
import io.reliza.ws.tea.TeaRefusal;
import reactor.core.publisher.Mono;

/**
 * FDAW-80 row 9 (REQ-118, REQ-119, REQ-122): the identity read at the revision, the byte guard in fetch for
 * content and signature apart from the controller's, the publisher's list, and the row rewritten in place.
 * Wiring and fixtures copied from TeaArtifactSurfaceServiceTest, collaborators mocked.
 */
class TeaArtifactSurfaceWithdrawnTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final UUID ORG_TEA = UUID.randomUUID();
	private static final TeaOrg TORG = new TeaOrg(ORG, ORG_TEA, "https://tea.example.com/tea/" + ORG_TEA);
	private static final TeaCaller ANON = TeaCaller.anonymous();
	private static final String CDX = "application/vnd.cyclonedx+json";
	private static final ZonedDateTime T0 = ZonedDateTime.parse("2026-10-01T00:00:00Z");
	private static final String TYPE = CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY;

	private TeaArtifactSurfaceService service;
	private TeaPublicationService pubs;
	private TeaSurfaceService surface;
	private ArtifactService artifacts;
	private SharedArtifactService shared;

	private final UUID tea = UUID.randomUUID();
	private final UUID row = UUID.randomUUID();
	private final UUID teaB = UUID.randomUUID();
	private final UUID rowB = UUID.randomUUID();
	private final UUID pubA = UUID.randomUUID();
	private final Map<UUID, Access> accesses = new LinkedHashMap<>();

	private final ArtifactData snapRow = tagged(new TagRecord(TYPE, "DATE", Removable.NO));
	private final ArtifactData plainRow = tagged();
	private final ArtifactData userRow = tagged(new TagRecord(TYPE, "DATE", Removable.YES));

	@BeforeEach
	void wire() {
		service = new TeaArtifactSurfaceService();
		pubs = mock(TeaPublicationService.class);
		surface = mock(TeaSurfaceService.class);
		artifacts = mock(ArtifactService.class);
		shared = mock(SharedArtifactService.class);
		ReflectionTestUtils.setField(service, "teaPublicationService", pubs);
		ReflectionTestUtils.setField(service, "teaSurfaceService", surface);
		ReflectionTestUtils.setField(service, "artifactService", artifacts);
		ReflectionTestUtils.setField(service, "sharedArtifactService", shared);
		TeaPublicationData pd = new TeaPublicationData();
		pd.setUuid(pubA);
		pd.setOrg(ORG);
		when(pubs.getPublication(pubA)).thenReturn(Optional.of(pd));
		when(surface.evaluate(any(), any(), any())).thenAnswer(inv -> {
			TeaPublicationData p = inv.getArgument(2);
			return accesses.getOrDefault(p.getUuid(), new Access(TeaAccess.CONCEAL, null));
		});
		accesses.put(pubA, new Access(TeaAccess.SERVE,
				new TeaPublicationExposure(TeaExposureState.PUBLIC, null, null, null, null, null)));
	}

	// ---------------------------------------------------------------- fixtures

	private static ArtifactData tagged(TagRecord... tags) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", UUID.randomUUID());
		ad.setTags(new ArrayList<>(List.of(tags)));
		return ad;
	}

	private static TeaPublishedEntry entry(UUID artifactRow, UUID teaUuid, int revision, TeaArtifactOrigin origin) {
		List<TeaChecksumDocument> sums = List.of(new TeaChecksumDocument(TeaChecksumType.SHA_256, "ab".repeat(32)));
		TeaArtifactDocument frozen = new TeaArtifactDocument(teaUuid, revision, "vdr.json", TeaArtifactType.VULNERABILITIES,
				"2026-10-01T00:00:00Z", List.of(new TeaArtifactFormatDocument(CDX, null, null, null, sums)));
		return new TeaPublishedEntry(artifactRow, teaUuid, revision, origin, TeaArtifactType.VULNERABILITIES, "vdr.json", CDX,
				sums, null, null, null, frozen);
	}

	private TeaPublishedEntry entry(int revision) {
		return entry(row, tea, revision, TeaArtifactOrigin.REAL);
	}

	private TeaPublishedEntry entryB(int revision) {
		return entry(rowB, teaB, revision, TeaArtifactOrigin.SYNTHETIC);
	}

	private static TeaPublishedCollectionData collection(UUID publication, int version, TeaPublishedEntry... entries) {
		TeaPublishedCollectionData c = new TeaPublishedCollectionData();
		c.setUuid(publication);
		c.setVersion(version);
		c.setOrg(ORG);
		ReflectionTestUtils.setField(c, "createdDate", T0);
		c.setEntries(new ArrayList<>(List.of(entries)));
		Map<String, Object> doc = new LinkedHashMap<>();
		doc.put("uuid", publication.toString());
		doc.put("version", version);
		doc.put("artifacts", Arrays.stream(entries).map(TeaPublishedEntry::frozen).toList());
		c.setDocument(TeaJson.MAPPER.writeValueAsString(doc));
		return c;
	}

	/** Revisions 1 and 2 of tea on row, in one served collection row. */
	private ArtifactRevision rev(int revision) {
		when(pubs.listCollectionsNamingArtifact(ORG, tea)).thenReturn(List.of(collection(pubA, 1, entry(1), entry(2))));
		Decision<ArtifactRevision> d = service.revision(ANON, TORG, tea, revision);
		assertTrue(d.served(), "refused: " + d.refusal());
		return d.value();
	}

	private static void assertWithdrawn(TeaRefusal refusal) {
		ResponseEntity<TeaErrorResponse> response = refusal.response();
		assertEquals(HttpStatus.GONE.value(), response.getStatusCode().value());
		assertEquals(TeaUnknownErrorType.OBJECT_UNKNOWN, response.getBody().getError());
		assertEquals(TeaRefusal.REVISION_WITHDRAWN_MESSAGE, response.getBody().getMessage());
	}

	// ---------------------------------------------------------------- (a)

	@Test
	void theIdentityIsReadAtTheRevisionNeverTheLiveRow() {
		ArtifactRevision r1 = rev(1);
		ArtifactRevision r2 = rev(2);
		when(artifacts.getArtifactDataByVersion(row, 1)).thenReturn(Optional.of(snapRow));
		when(artifacts.getArtifactDataByVersion(row, 2)).thenReturn(Optional.of(plainRow));
		assertEquals(List.of(true, false), List.of(service.isWithdrawn(r1), service.isWithdrawn(r2)));
		verify(artifacts).getArtifactDataByVersion(row, 1);
		verify(artifacts, never()).getArtifactData(any());

		when(artifacts.getArtifactDataByVersion(row, 1)).thenReturn(Optional.empty());
		assertFalse(service.isWithdrawn(r1), "no row at the revision");
		when(artifacts.getArtifactDataByVersion(row, 1)).thenReturn(Optional.of(userRow));
		assertFalse(service.isWithdrawn(r1), "a user's tag");
	}

	// ---------------------------------------------------------------- (b)

	@Test
	void fetchRefusesASnapshotsBytesForContentAndSignature() throws Exception {
		ArtifactRevision r1 = rev(1);
		ArtifactRevision r2 = rev(2);
		when(artifacts.getArtifactDataByVersion(row, 1)).thenReturn(Optional.of(snapRow));
		assertWithdrawn(assertThrows(TeaRefusal.class, () -> service.content(r1, CDX)));
		assertWithdrawn(assertThrows(TeaRefusal.class, () -> service.signature(r2, snapRow)));
		verify(shared, never()).downloadRawArtifact(any());

		byte[] bytes = "plain vdr".getBytes(StandardCharsets.UTF_8);
		when(artifacts.getArtifactDataByVersion(row, 2)).thenReturn(Optional.of(plainRow));
		when(shared.downloadRawArtifact(plainRow)).thenReturn(Mono.just(ResponseEntity.ok(bytes)));
		assertArrayEquals(bytes, service.content(r2, CDX).bytes());
		assertArrayEquals(bytes, service.signature(r2, plainRow).bytes());
		verify(shared, times(2)).downloadRawArtifact(same(plainRow));
	}

	// ---------------------------------------------------------------- (c)

	@Test
	void theWithdrawnRefusalIsAFixedNoStoreSentence() {
		assertEquals("This artifact revision has been withdrawn by its publisher.", TeaRefusal.REVISION_WITHDRAWN_MESSAGE);
		ResponseEntity<TeaErrorResponse> response = TeaRefusal.revisionWithdrawn().response();
		assertEquals("no-store", response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL));
		assertEquals(MediaType.APPLICATION_JSON, response.getHeaders().getContentType());
	}

	// ---------------------------------------------------------------- (d)

	@Test
	void thePublishersListIsEachWithdrawnRevisionOnceInFirstNamedOrder() {
		when(artifacts.getArtifactDataByVersion(row, 1)).thenReturn(Optional.of(snapRow));
		when(artifacts.getArtifactDataByVersion(row, 2)).thenReturn(Optional.of(plainRow));
		when(artifacts.getArtifactDataByVersion(rowB, 3)).thenReturn(Optional.of(snapRow));
		when(artifacts.getArtifactDataByVersion(rowB, 4)).thenReturn(Optional.of(userRow));
		when(artifacts.getArtifactDataByVersion(rowB, 5)).thenReturn(Optional.empty());
		TeaPublishedCollectionData v1 = collection(pubA, 1, entry(1), entryB(3));
		TeaPublishedCollectionData v2 = collection(pubA, 2, entryB(4), entry(2), entry(1), entryB(5));
		TeaPublishedCollectionData v3 = collection(pubA, 3, entryB(3), entry(1));
		assertEquals(List.of(new TeaWithdrawnRevision(tea, 1, TeaWithdrawnReason.VDR_SNAPSHOT),
				new TeaWithdrawnRevision(teaB, 3, TeaWithdrawnReason.VDR_SNAPSHOT)), service.withdrawnOf(List.of(v1, v2, v3)));
		verify(artifacts, times(1)).getArtifactDataByVersion(row, 1);
		verify(artifacts, times(1)).getArtifactDataByVersion(rowB, 3);
		verify(artifacts, never()).getArtifactData(any());
		assertEquals(List.of(), service.withdrawnOf(null));
		assertEquals(List.of(), service.withdrawnOf(List.of(collection(pubA, 1, entry(2)))));
	}

	// ---------------------------------------------------------------- (e)

	@Test
	void aRowRewrittenInPlaceHasNoTagAndNoPointerToTheStoredBytes() {
		DigestRecord declared = new DigestRecord(DigestAlgorithm.SHA_256, "cd".repeat(32), DigestScope.ORIGINAL_FILE);
		ArtifactDto dto = ArtifactDto.builder().uuid(row).type(ArtifactType.VDR).storedIn(StoredIn.EXTERNALLY).version("1")
				.tags(List.of(new TagRecord(CommonVariables.DOWNLOADABLE_ARTIFACT, "true"),
						new TagRecord(CommonVariables.TAG_FIELD, "t"),
						new TagRecord(CommonVariables.MEDIA_TYPE_FIELD, "application/json"),
						new TagRecord(CommonVariables.FILE_NAME_FIELD, "vdr.json")))
				.digestRecords(Set.of(declared)).build();
		for (DigestScope scope : List.of(DigestScope.OCI_STORAGE, DigestScope.RAW_OCI_STORAGE, DigestScope.AS_UPLOADED)) {
			List<DigestRecord> records = List.of(new DigestRecord(DigestAlgorithm.SHA_256, "ef".repeat(32), scope));
			assertThrows(RelizaException.class, () -> {
				Utils.rejectServerDerivedDigestScopes(records);
				Utils.rejectDeclaredStorageDigestScope(records);
			}, scope.name());
		}
		assertDoesNotThrowBoth(dto.getDigestRecords());

		ArtifactData rewritten = ArtifactData.artifactDataFactory(dto, row);
		assertFalse(VdrSnapshotIdentity.isSnapshot(rewritten));
		ReflectionTestUtils.setField(service, "sharedArtifactService", new SharedArtifactService(null, "", ""));
		when(artifacts.getArtifactDataByVersion(row, 1)).thenReturn(Optional.of(rewritten));
		ArtifactRevision r1 = rev(1);
		assertEquals(Kind.UNREADABLE, assertThrows(TeaContentUnavailableException.class, () -> service.content(r1, CDX)).kind());
	}

	private static void assertDoesNotThrowBoth(Collection<DigestRecord> records) {
		assertDoesNotThrow(() -> {
			Utils.rejectServerDerivedDigestScopes(records);
			Utils.rejectDeclaredStorageDigestScope(records);
		}, "the dto's own records");
	}
}
