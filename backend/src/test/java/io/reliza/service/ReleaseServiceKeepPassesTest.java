/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ArtifactData;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.OrganizationData;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.Rebom.ReleaseNodeFacts;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseRebomData.ReleaseBom;
import io.reliza.model.WhoUpdated;
import io.reliza.service.RebomService.BomStructureType;

/**
 * FDAW-19 row 9 (FDAW-45 3.2, F-8): the keep switches are part of the merged-BOM cache key and reach
 * rebom and the stored row on both merge construction sites, each switch on its own. Run once per
 * switch with exactly one set; every assertion also asserts the other two null, so a dropped or a
 * swapped line fails. The rig is {@link ReleaseBomMergeVersionCacheTest}'s.
 */
class ReleaseServiceKeepPassesTest {

	private static final WhoUpdated WU = WhoUpdated.getAutoWhoUpdated();
	private static final UUID RELEASE = UUID.randomUUID();
	private static final UUID PRODUCT_RELEASE = UUID.randomUUID();
	private static final UUID ORG = UUID.randomUUID();
	private static final UUID COMPONENT = UUID.randomUUID();
	private static final UUID PRODUCT = UUID.randomUUID();
	private static final UUID ARTIFACT = UUID.randomUUID();
	private static final UUID STORED_ROW = UUID.randomUUID();
	private static final UUID MERGED = UUID.randomUUID();
	/** The key of the facts the releases here have: the organization as supplier, nothing else. */
	private static final String FACTS_KEY = ReleaseNodeFacts.key(new ReleaseNodeFacts("org", null, null, null));

	private ReleaseService svc;
	private RebomService rebomService;
	private ReleaseRebomService releaseRebomService;
	private SharedReleaseService sharedReleaseService;
	private GetComponentService getComponentService;
	private ReleaseData rd;

	@BeforeEach
	void wire() throws Exception {
		svc = new ReleaseService(null);
		rebomService = mock(RebomService.class);
		releaseRebomService = mock(ReleaseRebomService.class);
		sharedReleaseService = mock(SharedReleaseService.class);
		getComponentService = mock(GetComponentService.class);
		GetOrganizationService getOrganizationService = mock(GetOrganizationService.class);
		ArtifactService artifactService = mock(ArtifactService.class);
		ReflectionTestUtils.setField(svc, "rebomService", rebomService);
		ReflectionTestUtils.setField(svc, "releaseRebomService", releaseRebomService);
		when(releaseRebomService.readRows(any(ReleaseData.class))).thenAnswer(inv -> {
			ReleaseData r = inv.getArgument(0);
			return new ReleaseRebomService.RowsRead(r.getUuid(), 0, null, releaseRebomService.getReleaseBoms(r));
		});
		ReflectionTestUtils.setField(svc, "sharedReleaseService", sharedReleaseService);
		ReflectionTestUtils.setField(svc, "getComponentService", getComponentService);
		ReflectionTestUtils.setField(svc, "getOrganizationService", getOrganizationService);
		ReflectionTestUtils.setField(svc, "artifactService", artifactService);
		ReflectionTestUtils.setField(svc, "supportInjectionService", mock(SupportInjectionService.class));
		ReflectionTestUtils.setField(svc, "getDeliverableService", mock(GetDeliverableService.class));
		ReflectionTestUtils.setField(svc, "variantService", mock(VariantService.class));

		rd = componentRelease(RELEASE);
		when(sharedReleaseService.getReleaseData(RELEASE)).thenReturn(Optional.of(rd));
		ComponentData cd = mock(ComponentData.class);
		when(cd.getType()).thenReturn(ComponentType.COMPONENT);
		when(cd.getName()).thenReturn("component");
		when(getComponentService.getComponentData(COMPONENT)).thenReturn(Optional.of(cd));
		OrganizationData od = mock(OrganizationData.class);
		when(od.getName()).thenReturn("org");
		when(od.getUuid()).thenReturn(ORG);
		when(getOrganizationService.getOrganizationData(ORG)).thenReturn(Optional.of(od));
		ArtifactData ad = mock(ArtifactData.class);
		when(ad.getInternalBom()).thenReturn(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE));
		when(artifactService.getArtifactData(ARTIFACT)).thenReturn(Optional.of(ad));
		when(rebomService.mergeAndStoreBoms(anyList(), any(), any())).thenReturn(MERGED);
	}

	private static ReleaseData componentRelease(UUID uuid) {
		ReleaseData release = mock(ReleaseData.class);
		when(release.getUuid()).thenReturn(uuid);
		when(release.getOrg()).thenReturn(ORG);
		when(release.getComponent()).thenReturn(COMPONENT);
		when(release.getVersion()).thenReturn("1.0.0");
		when(release.getArtifacts()).thenReturn(new ArrayList<>(List.of(ARTIFACT)));
		return release;
	}

	/** A plain flat request with exactly the switch at {@code knob} TRUE (1 to 3, 0 none), the other two null. */
	private static RebomOptions request(int knob) {
		return new RebomOptions(ArtifactBelongsTo.RELEASE, false, false, null, BomStructureType.FLAT)
				.withKeepPasses(1 == knob ? Boolean.TRUE : null, 2 == knob ? Boolean.TRUE : null,
						3 == knob ? Boolean.TRUE : null);
	}

	/** The row a merge of {@code request(knob)} stores under the current rules and the releases' facts. */
	private static ReleaseBom row(UUID id, int knob) {
		return new ReleaseBom(id, request(knob).withMergeVersion(ReleaseService.MERGE_VERSION)
				.withReleaseNodeFactsKey(FACTS_KEY));
	}

	private static List<Boolean> keeps(RebomOptions o) {
		return Arrays.asList(o.keepExcludedScope(), o.keepPersonalData(), o.keepLocalPaths());
	}

	private Optional<UUID> merge(ReleaseData release, RebomOptions options) throws Exception {
		return svc.matchOrGenerateSingleBomForRelease(release, options, false, null, WU, null, null);
	}

	@ParameterizedTest(name = "row {0} against request {1}")
	@CsvSource({ "0,0", "0,1", "0,2", "0,3", "1,0", "1,1", "1,2", "1,3", "2,0", "2,1", "2,2", "2,3", "3,0", "3,1",
			"3,2", "3,3" })
	void aRowServesOnlyTheRequestOfItsOwnSwitches(int rowKnob, int requestKnob) throws Exception {
		when(releaseRebomService.getReleaseBoms(rd)).thenReturn(List.of(row(STORED_ROW, rowKnob)));

		assertEquals(Optional.of(rowKnob == requestKnob ? STORED_ROW : MERGED), merge(rd, request(requestKnob)));

		verify(rebomService, times(rowKnob == requestKnob ? 0 : 1)).mergeAndStoreBoms(anyList(), any(), any());
	}

	@Test
	void aSwitchFalseIsTheSameRequestAsNull() throws Exception {
		ReleaseBom allFalse = new ReleaseBom(STORED_ROW, request(0).withKeepPasses(false, false, false)
				.withMergeVersion(ReleaseService.MERGE_VERSION).withReleaseNodeFactsKey(FACTS_KEY));
		when(releaseRebomService.getReleaseBoms(rd)).thenReturn(List.of(allFalse));
		assertEquals(Optional.of(STORED_ROW), merge(rd, request(0)), "a row stored FALSE serves a request with null");

		when(releaseRebomService.getReleaseBoms(rd)).thenReturn(List.of(row(STORED_ROW, 0)));
		assertEquals(Optional.of(STORED_ROW), merge(rd, request(0).withKeepPasses(false, false, false)),
				"a row stored null serves a request with FALSE");

		verify(rebomService, never()).mergeAndStoreBoms(anyList(), any(), any());
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 2, 3 })
	void theComponentMergeSendsAndStoresTheOneSwitchSet(int knob) throws Exception {
		when(releaseRebomService.getReleaseBoms(rd)).thenReturn(List.of(row(STORED_ROW, 0)));

		assertEquals(Optional.of(MERGED), merge(rd, request(knob)));

		ArgumentCaptor<RebomOptions> sent = ArgumentCaptor.forClass(RebomOptions.class);
		verify(rebomService).mergeAndStoreBoms(anyList(), sent.capture(), eq(ORG));
		assertEquals(keeps(request(knob)), keeps(sent.getValue()), "what rebom receives");
		@SuppressWarnings("unchecked")
		ArgumentCaptor<List<ReleaseBom>> stored = ArgumentCaptor.forClass(List.class);
		verify(releaseRebomService).storeRowsIfUnchanged(eq(rd), stored.capture(), any(), eq(WU));
		assertEquals(List.of(row(STORED_ROW, 0), row(MERGED, knob)), stored.getValue(),
				"the row of the switch sits beside the row of the request without it");
		assertEquals(keeps(request(knob)), keeps(stored.getValue().get(1).rebomMergeOptions()));
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 2, 3 })
	void theProductMergeAndTheComponentMergeItTriggersSendAndStoreTheOneSwitchSet(int knob) throws Exception {
		UUID componentMerge = UUID.randomUUID();
		UUID productMerge = UUID.randomUUID();
		when(rebomService.mergeAndStoreBoms(anyList(), any(), any())).thenReturn(componentMerge, productMerge);
		when(releaseRebomService.getReleaseBoms(rd)).thenReturn(List.of());
		ReleaseData product = mock(ReleaseData.class);
		when(product.getUuid()).thenReturn(PRODUCT_RELEASE);
		when(product.getOrg()).thenReturn(ORG);
		when(product.getComponent()).thenReturn(PRODUCT);
		when(product.getVersion()).thenReturn("2.0.0");
		when(releaseRebomService.getReleaseBoms(product)).thenReturn(List.of());
		when(sharedReleaseService.getReleaseData(PRODUCT_RELEASE)).thenReturn(Optional.of(product));
		when(sharedReleaseService.unwindReleaseDependencies(product)).thenReturn(new LinkedHashSet<>(List.of(rd)));
		ComponentData pd = mock(ComponentData.class);
		when(pd.getType()).thenReturn(ComponentType.PRODUCT);
		when(pd.getName()).thenReturn("product");
		when(getComponentService.getComponentData(PRODUCT)).thenReturn(Optional.of(pd));

		assertEquals(Optional.of(productMerge), merge(product, request(knob)));

		ArgumentCaptor<RebomOptions> sent = ArgumentCaptor.forClass(RebomOptions.class);
		verify(rebomService, times(2)).mergeAndStoreBoms(anyList(), sent.capture(), eq(ORG));
		assertEquals(List.of(keeps(request(knob)), keeps(request(knob))),
				sent.getAllValues().stream().map(ReleaseServiceKeepPassesTest::keeps).toList(),
				"the component merge and the product merge");
		verify(rebomService).mergeAndStoreBoms(eq(List.of(componentMerge)), any(), eq(ORG));
		@SuppressWarnings("unchecked")
		ArgumentCaptor<List<ReleaseBom>> stored = ArgumentCaptor.forClass(List.class);
		verify(releaseRebomService).storeRowsIfUnchanged(eq(product), stored.capture(), any(), eq(WU));
		assertEquals(List.of(row(productMerge, knob)), stored.getValue());
		verify(releaseRebomService).storeRowsIfUnchanged(eq(rd), stored.capture(), any(), eq(WU));
		assertEquals(List.of(row(componentMerge, knob)), stored.getValue());
	}
}
