/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.ArtifactCoverageType;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.MergedSbomUnavailableException;
import io.reliza.exceptions.MergedSbomUnavailableException.Reason;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.SpecVersion;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ExportMetadataChoice;
import io.reliza.model.OrganizationData;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseRebomData.ReleaseBom;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.VariantData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.service.RebomService.BomStructureType;
import io.reliza.service.ReleaseService.PublicationMergeRequest;
import tools.jackson.databind.JsonNode;

/**
 * Task TPF-257, design test T-886: {@code hasSbomForPublication} answers false exactly where
 * {@code generateMergedBomForPublication} with the same request refuses with NO_SBOM_ARTIFACTS, and true
 * where the merge answers a document, without ever calling rebom's merge. Built the way
 * ReleaseServicePublicationMergeTest builds the service.
 */
class ReleaseServiceHasSbomForPublicationTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final WhoUpdated WU = WhoUpdated.getAutoWhoUpdated();
	private static final ExportMetadataOptions EXCLUDE_BOTH =
			new ExportMetadataOptions(ExportMetadataChoice.EXCLUDE, ExportMetadataChoice.EXCLUDE);

	/** A merged document as rebom answers it (%s is the merged id), minimal but parseable. */
	private static final String MERGED_BOM = """
			{
			  "bomFormat": "CycloneDX",
			  "specVersion": "1.6",
			  "serialNumber": "urn:uuid:%s",
			  "version": 1,
			  "components": []
			}""";

	private record MergeCall(List<UUID> ids, RebomOptions options, UUID mergedId) {}

	private ReleaseService svc;
	private SharedReleaseService shared;

	private final List<MergeCall> merges = new ArrayList<>();
	private final Map<UUID, List<ReleaseBom>> caches = new HashMap<>();
	private final Map<UUID, ComponentData> components = new HashMap<>();
	private final Map<UUID, ArtifactData> artifacts = new HashMap<>();
	private final Map<UUID, ReleaseData> releases = new HashMap<>();
	/** Task TPF-322: stored BOM ids of a spec version the merge does not read; the merge refuses them as rebom does. */
	private final Set<UUID> unreadable = new HashSet<>();

	@BeforeEach
	void setUp() {
		svc = new ReleaseService(null);
		shared = mock(SharedReleaseService.class);
		ReleaseRebomService releaseRebomService = mock(ReleaseRebomService.class);
		GetComponentService getComponentService = mock(GetComponentService.class);
		ArtifactService artifactService = mock(ArtifactService.class);
		GetSourceCodeEntryService getSourceCodeEntryService = mock(GetSourceCodeEntryService.class);
		GetDeliverableService getDeliverableService = mock(GetDeliverableService.class);
		VariantService variantService = mock(VariantService.class);
		GetOrganizationService getOrganizationService = mock(GetOrganizationService.class);
		OrganizationData od = mock(OrganizationData.class);
		when(od.getName()).thenReturn("Acme Medical");
		when(od.getUuid()).thenReturn(ORG);
		when(getOrganizationService.getOrganizationData(any())).thenReturn(Optional.of(od));

		when(shared.getReleaseData(any(UUID.class)))
				.thenAnswer(inv -> Optional.ofNullable(releases.get(inv.<UUID>getArgument(0))));
		when(shared.unwindReleaseDependencies(any(ReleaseData.class))).thenReturn(new LinkedHashSet<>());
		when(getComponentService.getComponentData(any(UUID.class)))
				.thenAnswer(inv -> Optional.ofNullable(components.get(inv.<UUID>getArgument(0))));
		when(artifactService.getArtifactData(any(UUID.class)))
				.thenAnswer(inv -> Optional.ofNullable(artifacts.get(inv.<UUID>getArgument(0))));
		when(releaseRebomService.getReleaseBoms(any(ReleaseData.class)))
				.thenAnswer(inv -> caches.getOrDefault(inv.<ReleaseData>getArgument(0).getUuid(), List.of()));
		when(releaseRebomService.readRows(any(ReleaseData.class))).thenAnswer(inv -> {
			ReleaseData rd = inv.getArgument(0);
			return new ReleaseRebomService.RowsRead(rd.getUuid(), 0, null,
					caches.getOrDefault(rd.getUuid(), List.of()));
		});
		when(releaseRebomService.storeRowsIfUnchanged(any(ReleaseData.class), anyList(),
				any(), any())).thenAnswer(inv -> {
			ReleaseData rd = inv.getArgument(0);
			List<ReleaseBom> reboms = inv.getArgument(1);
			ReleaseRebomService.RowsRead seen = inv.getArgument(2);
			caches.put(rd.getUuid(), List.copyOf(reboms));
			return Optional.of(new ReleaseRebomService.RowsRead(seen.record(), seen.revision() + 1, seen.created(), reboms));
		});
		when(variantService.getBaseVariantForRelease(any(ReleaseData.class))).thenReturn(new VariantData());
		when(getDeliverableService.getDeliverableDataList(any())).thenReturn(List.of());

		RebomService rebom = new RebomService("http://rebom.invalid") {
			@Override
			public UUID mergeAndStoreBoms(List<UUID> bomIds, RebomOptions rebomOptions, UUID org) throws RelizaException {
				if (bomIds.stream().anyMatch(unreadable::contains)) {
					throw new RelizaException("Error decoding file: invalid specification version");
				}
				UUID merged = UUID.randomUUID();
				merges.add(new MergeCall(List.copyOf(bomIds), rebomOptions, merged));
				return merged;
			}

			@Override
			public JsonNode findBomByIdJson(UUID bomSerialNumber, UUID org) {
				return Utils.OM.readTree(MERGED_BOM.formatted(bomSerialNumber));
			}
		};

		ReflectionTestUtils.setField(svc, "sharedReleaseService", shared);
		ReflectionTestUtils.setField(svc, "releaseRebomService", releaseRebomService);
		ReflectionTestUtils.setField(svc, "getComponentService", getComponentService);
		ReflectionTestUtils.setField(svc, "getOrganizationService", getOrganizationService);
		ReflectionTestUtils.setField(svc, "artifactService", artifactService);
		ReflectionTestUtils.setField(svc, "getSourceCodeEntryService", getSourceCodeEntryService);
		ReflectionTestUtils.setField(svc, "getDeliverableService", getDeliverableService);
		ReflectionTestUtils.setField(svc, "variantService", variantService);
		ReflectionTestUtils.setField(svc, "rebomService", rebom);
		ReflectionTestUtils.setField(svc, "supportInjectionService", new SupportInjectionService(null, null, null, null));
		ReflectionTestUtils.setField(svc, "sbomExportSigningService", unsignedExports());
	}

	// ---- fixtures ----

	private ComponentData component(String name, ComponentType type) {
		ComponentData cd = new ComponentData();
		ReflectionTestUtils.setField(cd, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(cd, "org", ORG);
		cd.setName(name);
		cd.setType(type);
		components.put(cd.getUuid(), cd);
		return cd;
	}

	private ReleaseData release(ComponentData cd, String version) {
		ReleaseData rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(rd, "org", ORG);
		ReflectionTestUtils.setField(rd, "component", cd.getUuid());
		rd.setVersion(version);
		rd.setArtifacts(new ArrayList<>());
		releases.put(rd.getUuid(), rd);
		return rd;
	}

	/** An SBOM artifact on the release's own list, tagged with {@code coverage} when not null. */
	private UUID releaseSbom(ReleaseData rd, ArtifactCoverageType coverage) {
		UUID artifactUuid = UUID.randomUUID();
		UUID bomId = UUID.randomUUID();
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", artifactUuid);
		ad.setInternalBom(new InternalBom(bomId, ArtifactBelongsTo.RELEASE));
		List<TagRecord> tags = new ArrayList<>();
		if (null != coverage) tags.add(new TagRecord(CommonVariables.ARTIFACT_COVERAGE_TYPE_TAG_KEY, coverage.name()));
		ad.setTags(tags);
		artifacts.put(artifactUuid, ad);
		rd.getArtifacts().add(artifactUuid);
		return bomId;
	}

	private UUID releaseSbom(ReleaseData rd) {
		return releaseSbom(rd, null);
	}

	/** Task TPF-322: an SBOM artifact on the release's own list with a recorded spec version. */
	private UUID releaseSbomOfVersion(ReleaseData rd, SpecVersion version) {
		UUID bomId = releaseSbom(rd);
		ArtifactData ad = artifacts.get(rd.getArtifacts().get(rd.getArtifacts().size() - 1));
		ad.setSpecVersion(version);
		if (SpecVersion.CYCLONEDX_2_0 == version) unreadable.add(bomId);
		return bomId;
	}

	private void children(ReleaseData product, ReleaseData... kids) {
		when(shared.unwindReleaseDependencies(product)).thenReturn(new LinkedHashSet<>(List.of(kids)));
	}

	private static PublicationMergeRequest request(Set<ArtifactBelongsTo> sources,
			List<ArtifactCoverageType> excludeCoverageTypes) {
		return new PublicationMergeRequest(sources, false, false, BomStructureType.FLAT, excludeCoverageTypes,
				EXCLUDE_BOTH, null);
	}

	private static PublicationMergeRequest request(Set<ArtifactBelongsTo> sources) {
		return request(sources, null);
	}

	private static SbomExportSigningService unsignedExports() {
		return new SbomExportSigningService(mock(SbomSigningKeyService.class), mock(SbomSigner.class));
	}

	// ---- assertions: the probe and the merge agree, and the probe never merges ----

	private void assertNoSbom(ReleaseData rd, PublicationMergeRequest request) {
		assertFalse(svc.hasSbomForPublication(rd, request));
		assertTrue(merges.isEmpty(), "hasSbomForPublication must not merge: " + merges);
		MergedSbomUnavailableException e = assertThrows(MergedSbomUnavailableException.class,
				() -> svc.generateMergedBomForPublication(rd, request, WU));
		assertEquals(Reason.NO_SBOM_ARTIFACTS, e.reason());
	}

	private void assertHasSbom(ReleaseData rd, PublicationMergeRequest request) throws Exception {
		assertTrue(svc.hasSbomForPublication(rd, request));
		assertTrue(merges.isEmpty(), "hasSbomForPublication must not merge: " + merges);
		JsonNode doc = svc.generateMergedBomForPublication(rd, request, WU);
		assertNotNull(doc);
	}

	// ---- task TPF-322, T-2811 ----

	@Test
	void aReleaseWithOnlyLeftOutFilesHasNoSbom() throws Exception {
		// only a 2.0 file: no SBOM, as the merge refuses with NO_SBOM_ARTIFACTS
		ReleaseData only = release(component("documents", ComponentType.COMPONENT), "1.0.0");
		releaseSbomOfVersion(only, SpecVersion.CYCLONEDX_2_0);
		assertNoSbom(only, request(Set.of()));
		// a product whose only file-bearing child holds only a 2.0 file
		ReleaseData product = release(component("system", ComponentType.PRODUCT), "2.0.0");
		ReleaseData bare = release(component("service", ComponentType.COMPONENT), "3.0.0");
		children(product, only, bare);
		assertNoSbom(product, request(Set.of()));
		// a 1.6 file beside the 2.0 file: an SBOM
		ReleaseData mixed = release(component("firmware", ComponentType.COMPONENT), "4.0.0");
		UUID sbom = releaseSbomOfVersion(mixed, SpecVersion.CYCLONEDX_1_6);
		releaseSbomOfVersion(mixed, SpecVersion.CYCLONEDX_2_0);
		assertHasSbom(mixed, request(Set.of()));
		assertEquals(List.of(sbom), merges.get(0).ids());
	}

	// ---- T-886 ----

	@Test
	void aBareComponentReleaseHasNoSbom() {
		ReleaseData rd = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		assertNoSbom(rd, request(Set.of()));
	}

	@Test
	void anSbomOnALeftOutSourceIsNotCounted() {
		ReleaseData rd = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		releaseSbom(rd);
		assertNoSbom(rd, request(Set.of(ArtifactBelongsTo.DELIVERABLE)));
	}

	@Test
	void theSameSbomIsCountedOnceItsSourceIsIncluded() throws Exception {
		ReleaseData rd = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		releaseSbom(rd);
		assertHasSbom(rd, request(Set.of(ArtifactBelongsTo.DELIVERABLE, ArtifactBelongsTo.RELEASE)));
	}

	@Test
	void anSbomOfAnExcludedCoverageTypeIsNotCounted() {
		ReleaseData rd = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		releaseSbom(rd, ArtifactCoverageType.DEV);
		assertNoSbom(rd, request(Set.of(), List.of(ArtifactCoverageType.DEV)));
	}

	@Test
	void aProductWithItsOwnSbomHasOne() throws Exception {
		ReleaseData product = release(component("device", ComponentType.PRODUCT), "9000.1.0");
		releaseSbom(product);
		assertHasSbom(product, request(Set.of()));
	}

	@Test
	void aProductWhoseOnlySbomIsOnAChildHasOne() throws Exception {
		ReleaseData product = release(component("device", ComponentType.PRODUCT), "9000.1.0");
		ReleaseData kid = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		releaseSbom(kid);
		children(product, kid);
		assertHasSbom(product, request(Set.of()));
	}

	@Test
	void aProductWithNothingHasNoSbom() {
		ReleaseData product = release(component("device", ComponentType.PRODUCT), "9000.1.0");
		ReleaseData kid = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		children(product, kid);
		assertNoSbom(product, request(Set.of()));
	}

	// ---- mutation round for TPF-258: the edges of the probe and of the shared source derivation ----

	/** A SBOM artifact that belongs to no release list yet; its bom id is answered. */
	private UUID looseSbom(List<UUID> attachTo) {
		UUID artifactUuid = UUID.randomUUID();
		UUID bomId = UUID.randomUUID();
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", artifactUuid);
		ad.setInternalBom(new InternalBom(bomId, ArtifactBelongsTo.DELIVERABLE));
		ad.setTags(new ArrayList<>());
		artifacts.put(artifactUuid, ad);
		attachTo.add(artifactUuid);
		return bomId;
	}

	/** A component release whose only SBOM is on one of its deliverables. */
	private ReleaseData deliverableOnly(String name) {
		ReleaseData rd = release(component(name, ComponentType.COMPONENT), "1.0.0");
		io.reliza.model.DeliverableData dd = new io.reliza.model.DeliverableData();
		looseSbom(dd.getArtifacts());
		GetDeliverableService deliverables = (GetDeliverableService) ReflectionTestUtils.getField(svc, "getDeliverableService");
		when(deliverables.getDeliverableDataList(any())).thenReturn(List.of(dd));
		rd.setInboundDeliverables(new ArrayList<>(List.of(UUID.randomUUID())));
		return rd;
	}

	@Test
	void aTwoSourceRequestMergesWithNoSingleBelongsTo() throws Exception {
		ReleaseData rd = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		releaseSbom(rd);

		assertHasSbom(rd, request(java.util.EnumSet.of(ArtifactBelongsTo.RELEASE, ArtifactBelongsTo.SCE)));
		svc.generateMergedBomForPublication(rd, request(java.util.EnumSet.of(ArtifactBelongsTo.RELEASE,
				ArtifactBelongsTo.SCE)), WU);

		assertEquals(null, merges.get(0).options().belongsTo(), "two sources are the set filter, not one belongsTo");
	}

	@Test
	void aRequestNamingNoSourcesSetAtAllIsAllThreeSources() throws Exception {
		ReleaseData rd = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		releaseSbom(rd);

		assertTrue(org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> svc.hasSbomForPublication(rd, request(null))));
		assertNotNull(org.junit.jupiter.api.Assertions.assertDoesNotThrow(
				() -> svc.generateMergedBomForPublication(rd, request(null), WU)));
	}

	@Test
	void twoSourcesThatLeaveTheDeliverableOutDoNotCountADeliverableOnlySbom() throws Exception {
		ReleaseData rd = deliverableOnly("firmware");

		assertNoSbom(rd, request(java.util.EnumSet.of(ArtifactBelongsTo.RELEASE, ArtifactBelongsTo.SCE)));
		merges.clear();
		assertHasSbom(rd, request(java.util.EnumSet.of(ArtifactBelongsTo.DELIVERABLE, ArtifactBelongsTo.SCE)));
		merges.clear();
		assertHasSbom(rd, request(Set.of()));
	}

	@Test
	void aProductCountsAChildsDeliverableOnlySbomThroughTheChildsOwnType() throws Exception {
		ReleaseData product = release(component("device", ComponentType.PRODUCT), "9000.1.0");
		ReleaseData kid = deliverableOnly("firmware");
		children(product, kid);

		assertHasSbom(product, request(Set.of()));
	}

	@Test
	void aClosureReleaseWhoseComponentIsMissingAddsNothingAndFailsNothing() throws Exception {
		ReleaseData product = release(component("device", ComponentType.PRODUCT), "9000.1.0");
		ComponentData gone = component("gone", ComponentType.COMPONENT);
		ReleaseData orphan = release(gone, "1.0.0");
		components.remove(gone.getUuid());
		children(product, orphan);
		assertFalse(org.junit.jupiter.api.Assertions.assertDoesNotThrow(
				() -> svc.hasSbomForPublication(product, request(Set.of()))));

		ReleaseData kid = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		releaseSbom(kid);
		children(product, orphan, kid);
		assertTrue(org.junit.jupiter.api.Assertions.assertDoesNotThrow(
				() -> svc.hasSbomForPublication(product, request(Set.of()))));
	}

	@Test
	void aReleaseWhoseOwnComponentIsMissingHasNoSbomAndFailsNothing() {
		ComponentData gone = component("gone", ComponentType.COMPONENT);
		ReleaseData rd = release(gone, "1.0.0");
		releaseSbom(rd);
		components.remove(gone.getUuid());

		assertFalse(org.junit.jupiter.api.Assertions.assertDoesNotThrow(
				() -> svc.hasSbomForPublication(rd, request(Set.of()))));
	}

	@Test
	void aComponentReleaseNeverLooksAtItsClosure() {
		ReleaseData rd = release(component("firmware", ComponentType.COMPONENT), "1.0.0");
		ReleaseData kid = release(component("kid", ComponentType.COMPONENT), "1.0.0");
		releaseSbom(kid);
		when(shared.unwindReleaseDependencies(rd)).thenReturn(new LinkedHashSet<>(List.of(kid)));

		assertFalse(svc.hasSbomForPublication(rd, request(Set.of())));
	}
}
