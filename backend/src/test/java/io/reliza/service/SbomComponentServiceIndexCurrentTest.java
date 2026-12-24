/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ArtifactCanonicalMap;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.ReleaseArtifactIndex;
import io.reliza.model.ReleaseData;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportAuditRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.service.SbomComponentService.ResolvedBom;

/**
 * FDAW-448 4.1 items 1 and 9 (REQ-448-4): {@link SbomComponentService#indexCurrent} answers whether a pass of
 * {@code reconcileReleaseSbomComponents} over the release as stored would write the index and not-analysable count it
 * already has, by reads alone. The nine fixtures of architecture 3.3.1 item 2, with the differential assertion where
 * the pass can run on mocks: the predicate equals "the pass returns 0, writes the stored set and count, and makes no
 * rebom, move or parse call". The service runs for real with mocked repositories and a {@code self} mock, as
 * {@code SbomReconcileSafetyHookTest} builds it. {@link SbomComponentService#inventorySourceReleases} is here too.
 */
class SbomComponentServiceIndexCurrentTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final String D1 = "1".repeat(64);
	private static final String D2 = "2".repeat(64);
	private static final DigestRecord OCI = new DigestRecord(DigestAlgorithm.SHA_256, "a".repeat(64), DigestScope.OCI_STORAGE);

	private SbomComponentService service;
	private SbomComponentService self;
	private SharedReleaseService sharedReleaseService;
	private ArtifactService artifactService;
	private RebomService rebomService;
	private GetComponentService getComponentService;
	private ArtifactCanonicalMapRepository canonicalMapRepository;
	private ArtifactSbomComponentRepository artifactSbomComponentRepository;
	private ReleaseArtifactIndexRepository indexRepository;
	private ReleaseData rd;

	@BeforeEach
	void setUp() {
		canonicalMapRepository = mock(ArtifactCanonicalMapRepository.class);
		artifactSbomComponentRepository = mock(ArtifactSbomComponentRepository.class);
		indexRepository = mock(ReleaseArtifactIndexRepository.class);
		service = new SbomComponentService(mock(SbomComponentRepository.class), artifactSbomComponentRepository,
				indexRepository, canonicalMapRepository, mock(SbomComponentSupportRepository.class),
				mock(SbomComponentSupportAuditRepository.class));
		self = mock(SbomComponentService.class);
		sharedReleaseService = mock(SharedReleaseService.class);
		artifactService = mock(ArtifactService.class);
		rebomService = mock(RebomService.class);
		getComponentService = mock(GetComponentService.class);
		VariantService variantService = mock(VariantService.class);
		GetDeliverableService getDeliverableService = mock(GetDeliverableService.class);
		when(variantService.findBaseVariantForRelease(any())).thenReturn(Optional.empty());
		when(getDeliverableService.getDeliverableDataList(any())).thenReturn(List.of());
		ReflectionTestUtils.setField(service, "self", self);
		ReflectionTestUtils.setField(service, "sharedReleaseService", sharedReleaseService);
		ReflectionTestUtils.setField(service, "artifactService", artifactService);
		ReflectionTestUtils.setField(service, "rebomService", rebomService);
		ReflectionTestUtils.setField(service, "variantService", variantService);
		ReflectionTestUtils.setField(service, "getDeliverableService", getDeliverableService);
		ReflectionTestUtils.setField(service, "getSourceCodeEntryService", mock(GetSourceCodeEntryService.class));
		ReflectionTestUtils.setField(service, "getComponentService", getComponentService);
		ComponentKindPolicy componentKindPolicy = mock(ComponentKindPolicy.class);
		when(componentKindPolicy.isScannableRelease(any(ReleaseData.class))).thenReturn(true);
		ReflectionTestUtils.setField(service, "componentKindPolicy", componentKindPolicy);

		rd = release();
		when(sharedReleaseService.getReleaseData(rd.getUuid())).thenReturn(Optional.of(rd));
		stored();
	}

	// ------------------------------------------------------------------ fixture helpers

	private static ReleaseData release() {
		ReleaseData r = new ReleaseData();
		ReflectionTestUtils.setField(r, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(r, "org", ORG);
		ReflectionTestUtils.setField(r, "component", UUID.randomUUID());
		return r;
	}

	private ArtifactData row(ArtifactType type, StoredIn storedIn, InternalBom internalBom, BomFormat format,
			DigestRecord... digests) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", UUID.randomUUID());
		ad.setOrg(ORG);
		ad.setType(type);
		ad.setStoredIn(storedIn);
		ad.setInternalBom(internalBom);
		ad.setBomFormat(format);
		ad.setDigestRecords(new LinkedHashSet<>(Arrays.asList(digests)));
		when(artifactService.getArtifactData(ad.getUuid())).thenReturn(Optional.of(ad));
		return ad;
	}

	private static DigestRecord rearm(String d) {
		return new DigestRecord(DigestAlgorithm.SHA_256, d, DigestScope.REARM);
	}

	/** An analysed REARM BOM whose record carries the given REARM digests. */
	private ArtifactData bom(String... rearmDigests) {
		DigestRecord[] recs = Arrays.stream(rearmDigests).map(SbomComponentServiceIndexCurrentTest::rearm)
				.toArray(DigestRecord[]::new);
		return row(ArtifactType.BOM, StoredIn.REARM, new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE),
				BomFormat.CYCLONEDX, recs);
	}

	/** The artifact's map row as the resolution reads it (O5), with its content digest. */
	private void mapRow(ArtifactData ad, UUID canonical, String contentDigest) {
		ArtifactCanonicalMapRepository.CanonicalRow r = mock(ArtifactCanonicalMapRepository.CanonicalRow.class);
		when(r.getCanonicalArtifactUuid()).thenReturn(canonical);
		when(r.getContentDigest()).thenReturn(contentDigest);
		when(canonicalMapRepository.findRowByArtifact(ORG, ad.getUuid())).thenReturn(Optional.of(r));
	}

	/** The artifact's map entity as the no-digest resolution reads it (O1). */
	private void mapEntity(ArtifactData ad, UUID canonical) {
		ArtifactCanonicalMap map = new ArtifactCanonicalMap();
		ReflectionTestUtils.setField(map, "canonicalArtifactUuid", canonical);
		when(canonicalMapRepository.findByArtifactUuid(ad.getUuid())).thenReturn(Optional.of(map));
	}

	private void parsed(UUID canonical) {
		when(artifactSbomComponentRepository.existsByCanonicalArtifactUuid(canonical)).thenReturn(true);
	}

	private void stored(UUID... canonicals) {
		List<ReleaseArtifactIndex> rows = new ArrayList<>();
		for (UUID c : canonicals) {
			ReleaseArtifactIndex idx = new ReleaseArtifactIndex();
			idx.setOrg(ORG);
			idx.setReleaseUuid(rd.getUuid());
			idx.setCanonicalArtifactUuid(c);
			rows.add(idx);
		}
		when(indexRepository.findByOrgAndReleaseUuidIn(eq(ORG), any())).thenReturn(rows);
	}

	private Set<UUID> storedSet() {
		Set<UUID> s = new HashSet<>();
		for (ReleaseArtifactIndex idx : indexRepository.findByOrgAndReleaseUuidIn(ORG, List.of(rd.getUuid()))) {
			s.add(idx.getCanonicalArtifactUuid());
		}
		return s;
	}

	private void lists(ArtifactData... artifacts) {
		List<UUID> ids = new LinkedList<>();
		for (ArtifactData a : artifacts) ids.add(a.getUuid());
		rd.setArtifacts(ids);
	}

	private void notAnalysableStored(int n) {
		ReflectionTestUtils.setField(rd, "sbomNotAnalysableBomCount", n);
	}

	/**
	 * The real pass on the same mocks: whether it is a no-op (returns 0, writes the stored set and count, no rebom,
	 * move or parse call).
	 */
	@SuppressWarnings("unchecked")
	private boolean passIsNoOp() {
		int skipped = service.reconcileReleaseSbomComponents(rd.getUuid());
		ArgumentCaptor<Map<UUID, ResolvedBom>> resolved = ArgumentCaptor.forClass(Map.class);
		ArgumentCaptor<Integer> count = ArgumentCaptor.forClass(Integer.class);
		verify(self).rebuildReleaseArtifactIndex(eq(rd.getUuid()), eq(ORG), resolved.capture(), anyBoolean(),
				count.capture());
		Set<UUID> written = new HashSet<>();
		for (ResolvedBom rb : resolved.getValue().values()) written.add(rb.canonical());
		verifyNoInteractions(rebomService);
		verify(self, never()).applyCanonicalMove(any(), any());
		verify(self, never()).parseAndUpsertArtifactSbomComponents(any(), any(), any());
		int storedCount = rd.getSbomNotAnalysableBomCount() == null ? 0 : rd.getSbomNotAnalysableBomCount();
		return skipped == 0 && written.equals(storedSet()) && count.getValue() == storedCount;
	}

	private void assertDifferential(boolean expected) {
		boolean predicate = service.indexCurrent(rd);
		assertEquals(expected, predicate, "the predicate");
		assertEquals(predicate, passIsNoOp(), "the predicate equals whether the real pass is a no-op");
	}

	// ------------------------------------------------------------------ the nine fixtures (architecture 3.3.1)

	@Test
	void f1_aProductWithNoArtifactsAndNoRowsIsCurrent() {
		assertDifferential(true);
	}

	@Test
	void f2_aProductWithNoArtifactsAndAHandWrittenRowIsNotCurrent() {
		stored(UUID.randomUUID());
		assertDifferential(false);
	}

	@Test
	void f3_aBomWithItsMapRowAndItsIndexIsCurrent() {
		UUID c = UUID.randomUUID();
		ArtifactData b = bom(D1);
		mapRow(b, c, D1);
		lists(b);
		stored(c);
		assertDifferential(true);
	}

	@Test
	void f4_aSafetyContextUploadBesideF3IsCurrent() {
		UUID c = UUID.randomUUID();
		ArtifactData b = bom(D1);
		mapRow(b, c, D1);
		ArtifactData safety = row(ArtifactType.SAFETY_CONTEXT, StoredIn.REARM, null, null, OCI);
		lists(b, safety);
		stored(c);
		assertDifferential(true);
	}

	@Test
	void f5_aBomMappedElsewhereThanItsIndexIsNotCurrent() {
		UUID c = UUID.randomUUID();
		ArtifactData b = bom(D1);
		mapRow(b, c, D1);
		lists(b);
		stored(UUID.randomUUID());
		assertDifferential(false);
	}

	@Test
	void f6_aBomWithNoMapRowIsNotCurrent() {
		lists(bom(D1));
		assertFalse(service.indexCurrent(rd));
		verifyNoInteractions(rebomService);
	}

	@Test
	void f7_aBomWithTwoRearmDigestsIsNotCurrent() {
		UUID c = UUID.randomUUID();
		ArtifactData b = bom(D1, D2);
		mapRow(b, c, D1);
		lists(b);
		stored(c);
		assertFalse(service.indexCurrent(rd));
		verifyNoInteractions(rebomService);
	}

	@Test
	void f8_aLegacyBomWithoutARearmDigestParsedAndIndexedIsCurrent() {
		UUID c = UUID.randomUUID();
		ArtifactData b = bom();
		mapEntity(b, c);
		parsed(c);
		lists(b);
		stored(c);
		assertDifferential(true);
	}

	@Test
	void f9_aBomReUploadedWithOtherContentIsNotCurrent() {
		UUID c = UUID.randomUUID();
		ArtifactData b = bom(D2);
		mapRow(b, c, D1);
		lists(b);
		stored(c);
		assertFalse(service.indexCurrent(rd));
		verifyNoInteractions(rebomService);
	}

	// ------------------------------------------------------------------ the other rules (4.1 item 1)

	@Test
	void anUnreadableArtifactIsNotCurrent() {
		rd.setArtifacts(new LinkedList<>(List.of(UUID.randomUUID())));
		when(artifactService.getArtifactData(any())).thenReturn(Optional.empty());
		assertFalse(service.indexCurrent(rd));
	}

	@Test
	void aRetryRoleRowIsNotCurrent() {
		lists(row(ArtifactType.BOM, StoredIn.REARM, null, BomFormat.CYCLONEDX, OCI));
		assertFalse(service.indexCurrent(rd));
	}

	@Test
	void aSyntheticListedArtifactBesideF3IsCurrent() {
		UUID c = UUID.randomUUID();
		ArtifactData b = bom(D1);
		mapRow(b, c, D1);
		ArtifactData synthetic = row(ArtifactType.BOM, StoredIn.REARM,
				new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.SYNTHETIC), BomFormat.CYCLONEDX);
		lists(b, synthetic);
		stored(c);
		assertTrue(service.indexCurrent(rd));
	}

	@Test
	void aFormatLessRearmBomIsCurrentOnlyWhenItsCountIsStored() {
		lists(row(ArtifactType.BOM, StoredIn.REARM, null, null, OCI));
		notAnalysableStored(1);
		assertTrue(service.indexCurrent(rd));
		notAnalysableStored(0);
		assertFalse(service.indexCurrent(rd));
	}

	@Test
	void aNoDigestBomWhoseCanonicalHasNoRowsIsNotCurrent() {
		UUID c = UUID.randomUUID();
		ArtifactData b = bom();
		mapEntity(b, c);
		lists(b);
		stored(c);
		assertFalse(service.indexCurrent(rd));
	}

	@Test
	void anOrgLessReleaseIsNotCurrent() {
		ReflectionTestUtils.setField(rd, "org", null);
		assertFalse(service.indexCurrent(rd));
	}

	@Test
	void aProductReadsOnlyItsOwnArtifactsNotItsMarkedDependency() {
		product(rd);
		ReleaseData dep = release();
		ReflectionTestUtils.setField(dep, "sbomReconcilePending", Boolean.TRUE);
		ArtifactData depBom = bom(D1);
		dep.setArtifacts(new LinkedList<>(List.of(depBom.getUuid())));
		when(sharedReleaseService.unwindReleaseDependencies(rd)).thenReturn(new java.util.LinkedHashSet<>(List.of(dep)));
		assertTrue(service.indexCurrent(rd));
		verify(artifactService, never()).getArtifactData(depBom.getUuid());
		verify(sharedReleaseService, never()).unwindReleaseDependencies(any());
	}

	// ------------------------------------------------------------------ inventorySourceReleases (4.1 item 9)

	private void product(ReleaseData r) {
		ComponentData cd = new ComponentData();
		cd.setType(ComponentType.PRODUCT);
		when(getComponentService.getComponentData(r.getComponent())).thenReturn(Optional.of(cd));
	}

	@Test
	void aProductsSourcesAreTheReleaseThenItsUnwind() {
		product(rd);
		ReleaseData a = release();
		ReleaseData b = release();
		when(sharedReleaseService.unwindReleaseDependencies(rd)).thenReturn(new java.util.LinkedHashSet<>(List.of(a, b)));
		assertEquals(List.of(rd, a, b), service.inventorySourceReleases(rd));
	}

	@Test
	void aComponentsSourceIsTheReleaseAlone() {
		ComponentData cd = new ComponentData();
		cd.setType(ComponentType.COMPONENT);
		when(getComponentService.getComponentData(rd.getComponent())).thenReturn(Optional.of(cd));
		assertEquals(List.of(rd), service.inventorySourceReleases(rd));
		verify(sharedReleaseService, never()).unwindReleaseDependencies(any());
	}

	@Test
	void aProductWithAMarkedDependencyStillReadsPending() {
		ReflectionTestUtils.setField(service, "sbomComponentRepository", mock(SbomComponentRepository.class));
		product(rd);
		ReleaseData dep = release();
		ReflectionTestUtils.setField(dep, "sbomReconcilePending", Boolean.TRUE);
		when(sharedReleaseService.getReleaseDataLight(rd.getUuid())).thenReturn(Optional.of(rd));
		when(sharedReleaseService.unwindReleaseDependencies(rd)).thenReturn(new java.util.LinkedHashSet<>(List.of(dep)));
		assertTrue(service.resolveReleaseComponentPurls(rd.getUuid()).reconcilePending());
	}

	@Test
	void anUnmarkedProductAndDependencyReadNotPending() {
		product(rd);
		ReleaseData dep = release();
		when(sharedReleaseService.getReleaseDataLight(rd.getUuid())).thenReturn(Optional.of(rd));
		when(sharedReleaseService.unwindReleaseDependencies(rd)).thenReturn(new java.util.LinkedHashSet<>(List.of(dep)));
		assertFalse(service.resolveReleaseComponentPurls(rd.getUuid()).reconcilePending());
	}
}
