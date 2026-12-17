/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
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
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.SpecVersion;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentNature;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.DeliverableData;
import io.reliza.model.ExportMetadataChoice;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseRebomData.ReleaseBom;
import io.reliza.model.SourceCodeEntryData;
import io.reliza.model.SourceCodeEntryData.SCEArtifact;
import io.reliza.model.VariantData;
import io.reliza.model.Rebom.MissingSbomComponent;
import io.reliza.model.Rebom.MissingSbomReason;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.service.ReleaseService.LeftOutBomFile;
import io.reliza.service.ReleaseService.OwnBomIds;
import io.reliza.service.ReleaseService.PublicationMergeRequest;
import io.reliza.service.RebomService.BomStructureType;

/**
 * Task TPF-322, design 3.4, 3.5, 3.7 and 3.9, tests T-2802 to T-2810 and T-2812: a stored BOM of a spec version the
 * merge does not read (CycloneDX 2.0 for now) is left out of the gather, and the merge goes on with the rest. The
 * mocked merge refuses any input list that holds such a file's stored BOM id, as the real merge does (design 4.1), so
 * a missing filter fails these tests instead of passing them.
 *
 * <p>Temporary (design 3.12): these tests use a 2.0 file as the left-out file and change when the merge reads 2.0.
 */
class ReleaseServiceUnreadableSpecMergeTest extends ReleaseServiceMergeTestBase {

	private static final UUID RELEASE = UUID.randomUUID();
	private static final UUID SECOND = UUID.randomUUID();
	private static final UUID DOCUMENTS = UUID.randomUUID();
	private static final UUID HARDWARE = UUID.randomUUID();

	private VariantService variantService;
	private GetDeliverableService getDeliverableService;
	private GetSourceCodeEntryService getSourceCodeEntryService;
	private final Map<UUID, DeliverableData> deliverables = new HashMap<>();

	@BeforeEach
	void wireBlocks() {
		variantService = mock(VariantService.class);
		getDeliverableService = mock(GetDeliverableService.class);
		getSourceCodeEntryService = mock(GetSourceCodeEntryService.class);
		ReflectionTestUtils.setField(svc, "variantService", variantService);
		ReflectionTestUtils.setField(svc, "getDeliverableService", getDeliverableService);
		ReflectionTestUtils.setField(svc, "getSourceCodeEntryService", getSourceCodeEntryService);
		deliverables.clear();
		when(getDeliverableService.getDeliverableDataList(any())).thenAnswer(inv -> {
			List<UUID> ids = inv.getArgument(0);
			return ids.stream().map(deliverables::get).filter(d -> null != d).toList();
		});
	}

	private UUID request(UUID release) throws Exception {
		return svc.getReleaseBomId(release, false, false, false, ArtifactBelongsTo.RELEASE, BomStructureType.FLAT, WU,
				null);
	}

	private Merge onlyComponentMerge() {
		assertEquals(1, componentMerges().size(), merges.toString());
		return componentMerges().get(0);
	}

	private static String noSbomText(ReleaseData rd) {
		return "No SBOMs found: release component " + rd.getVersion() + " (" + rd.getUuid()
				+ ") carries no SBOM artifact under belongsTo=RELEASE, excluding coverage none";
	}

	private static String suffix(LeftOutBomFile... files) {
		StringBuilder sb = new StringBuilder("; left out because the merge does not read their spec version: ");
		for (int i = 0; i < files.length; i++) {
			if (i > 0) sb.append(", ");
			sb.append(files[i].displayIdentifier()).append(" (artifact ").append(files[i].artifact()).append(", ")
					.append(files[i].specVersion()).append(")");
		}
		return sb.toString();
	}

	private static LeftOutBomFile leftOut(BomFile f, String name) {
		return new LeftOutBomFile(f.artifact(), name, SpecVersion.CYCLONEDX_2_0);
	}

	private OwnBomIds gatherReleaseBlock(ReleaseData rd) {
		return svc.gatherOwnBomIds(rd, ComponentType.COMPONENT, EnumSet.of(ArtifactBelongsTo.RELEASE), null);
	}

	private static MissingSbomComponent missing(UUID release, String version, MissingSbomReason reason) {
		return new MissingSbomComponent(release.toString(), "component", version, "library", "Example Org",
				"Example Org", null, null, null, null, reason);
	}

	// T-2802
	@Test
	void aTwoZeroFileIsLeftOutAndTheRestMerged() throws Exception {
		ReleaseData rd = componentRelease(RELEASE, "1.0.0");
		BomFile sbom = withBomOfVersion(rd, SpecVersion.CYCLONEDX_1_6, "app.cdx.json");
		BomFile system = withBomOfVersion(rd, SpecVersion.CYCLONEDX_2_0, "system.cdx.json");

		UUID served = request(RELEASE);

		Merge m = onlyComponentMerge();
		assertEquals(m.merged(), served);
		assertEquals(List.of(sbom.rebomId()), m.bomIds());
		assertEquals(List.of(sbom.rebomId()), m.options().releaseRootIds());
		assertEquals(List.of(new ReleaseBom(m.merged(), rowOptions(BomStructureType.FLAT))), rows.get(RELEASE),
				"the merge of the rest is stored as any merge");
		assertEquals(List.of(leftOut(system, "system.cdx.json")), gatherReleaseBlock(rd).leftOut());
	}

	// T-2803
	@Test
	void theSameFixtureWithAReadableSecondFileMergesBoth() throws Exception {
		ReleaseData rd = componentRelease(RELEASE, "1.0.0");
		BomFile sbom = withBomOfVersion(rd, SpecVersion.CYCLONEDX_1_6, "app.cdx.json");
		BomFile second = withBomOfVersion(rd, SpecVersion.CYCLONEDX_1_7, "second.cdx.json");

		request(RELEASE);

		assertEquals(List.of(sbom.rebomId(), second.rebomId()), onlyComponentMerge().bomIds());
		assertEquals(List.of(), gatherReleaseBlock(rd).leftOut());
	}

	/** The ids of the four blocks of one release, and the 2.0 files placed first in them when asked. */
	private record Blocks(ReleaseData rd, BomFile inbound, BomFile outbound, BomFile sce, BomFile release1,
			BomFile release2, List<BomFile> twoZero) {}

	/**
	 * A component release with a BOM file in each block (design T-2804): an inbound deliverable (no recorded
	 * version), an outbound deliverable (1.4), the source code entry (1.6) and the release itself (1.7, then SPDX
	 * 2.3); with {@code twoZero}, a 2.0 file first in each of the four blocks.
	 */
	private Blocks blocks(boolean twoZero) {
		ReleaseData rd = componentRelease(UUID.randomUUID(), "1.0.0");
		UUID inboundUuid = UUID.randomUUID();
		UUID outboundUuid = UUID.randomUUID();
		UUID sceUuid = UUID.randomUUID();
		List<BomFile> twoZeroFiles = new ArrayList<>();
		List<UUID> inboundArtifacts = new ArrayList<>();
		List<UUID> outboundArtifacts = new ArrayList<>();
		List<SCEArtifact> sceArtifacts = new ArrayList<>();
		if (twoZero) {
			BomFile a = bomOfVersion(SpecVersion.CYCLONEDX_2_0, "inbound-system.cdx.json", ArtifactBelongsTo.DELIVERABLE);
			BomFile b = bomOfVersion(SpecVersion.CYCLONEDX_2_0, "outbound-system.cdx.json", ArtifactBelongsTo.DELIVERABLE);
			BomFile c = bomOfVersion(SpecVersion.CYCLONEDX_2_0, "sce-system.cdx.json", ArtifactBelongsTo.SCE);
			BomFile d = bomOfVersion(SpecVersion.CYCLONEDX_2_0, "release-system.cdx.json", ArtifactBelongsTo.RELEASE);
			inboundArtifacts.add(a.artifact());
			outboundArtifacts.add(b.artifact());
			sceArtifacts.add(new SCEArtifact(c.artifact(), COMPONENT));
			rd.getArtifacts().add(d.artifact());
			twoZeroFiles.addAll(List.of(a, b, c, d));
		}
		BomFile inbound = bomOfVersion(null, "inbound.cdx.json", ArtifactBelongsTo.DELIVERABLE);
		inboundArtifacts.add(inbound.artifact());
		BomFile outbound = bomOfVersion(SpecVersion.CYCLONEDX_1_4, "outbound.cdx.json", ArtifactBelongsTo.DELIVERABLE);
		outboundArtifacts.add(outbound.artifact());
		BomFile sce = bomOfVersion(SpecVersion.CYCLONEDX_1_6, "sce.cdx.json", ArtifactBelongsTo.SCE);
		sceArtifacts.add(new SCEArtifact(sce.artifact(), COMPONENT));
		BomFile release1 = withBomOfVersion(rd, SpecVersion.CYCLONEDX_1_7, "release.cdx.json");
		BomFile release2 = withBomOfVersion(rd, SpecVersion.SPDX_2_3, "release.spdx.json");

		DeliverableData in = mock(DeliverableData.class);
		when(in.getUuid()).thenReturn(inboundUuid);
		when(in.getArtifacts()).thenReturn(inboundArtifacts);
		DeliverableData out = mock(DeliverableData.class);
		when(out.getUuid()).thenReturn(outboundUuid);
		when(out.getArtifacts()).thenReturn(outboundArtifacts);
		deliverables.put(inboundUuid, in);
		deliverables.put(outboundUuid, out);
		when(rd.getInboundDeliverables()).thenAnswer(i -> new ArrayList<>(List.of(inboundUuid)));
		VariantData base = mock(VariantData.class);
		when(base.getOutboundDeliverables()).thenReturn(new LinkedHashSet<>(List.of(outboundUuid)));
		when(variantService.getBaseVariantForRelease(rd)).thenReturn(base);
		when(rd.getSourceCodeEntry()).thenReturn(sceUuid);
		SourceCodeEntryData sced = mock(SourceCodeEntryData.class);
		when(sced.getArtifacts()).thenReturn(sceArtifacts);
		when(getSourceCodeEntryService.getSourceCodeEntryData(sceUuid)).thenReturn(Optional.of(sced));
		return new Blocks(rd, inbound, outbound, sce, release1, release2, twoZeroFiles);
	}

	private OwnBomIds gatherAll(ReleaseData rd) {
		return svc.gatherOwnBomIds(rd, ComponentType.COMPONENT,
				EnumSet.of(ArtifactBelongsTo.DELIVERABLE, ArtifactBelongsTo.SCE, ArtifactBelongsTo.RELEASE), null);
	}

	private static void assertTodaysLists(Blocks b, OwnBomIds own) {
		// today's gather order: the deliverables (inbound, then outbound), the source code entry, the release
		assertEquals(List.of(b.inbound().rebomId(), b.outbound().rebomId(), b.sce().rebomId(), b.release1().rebomId(),
				b.release2().rebomId()), own.all());
		assertEquals(List.of(b.release1().rebomId(), b.release2().rebomId()), own.releaseAttached());
		assertEquals(List.of(b.outbound().rebomId(), b.sce().rebomId()), own.attached());
	}

	// T-2804
	@Test
	void oneXInputsAreTheSameListsWithAndWithoutTwoZeroFiles() {
		Blocks plain = blocks(false);
		OwnBomIds own = gatherAll(plain.rd());
		assertTodaysLists(plain, own);
		assertEquals(List.of(), own.leftOut());

		Blocks mixed = blocks(true);
		OwnBomIds withTwoZero = gatherAll(mixed.rd());
		assertTodaysLists(mixed, withTwoZero);
		// each 2.0 file once, in gather order, though the outbound deliverable is read twice
		assertEquals(mixed.twoZero().stream().map(f -> f.artifact()).toList(),
				withTwoZero.leftOut().stream().map(LeftOutBomFile::artifact).toList());
		withTwoZero.leftOut().forEach(f -> assertEquals(SpecVersion.CYCLONEDX_2_0, f.specVersion()));
	}

	// T-2805
	@Test
	void aReleaseWithOnlyTwoZeroFilesHasNothingToMerge() throws Exception {
		ReleaseData rd = componentRelease(RELEASE, "1.0.0");
		BomFile system = withBomOfVersion(rd, SpecVersion.CYCLONEDX_2_0, "system.cdx.json");
		BomFile threats = withBomOfVersion(rd, SpecVersion.CYCLONEDX_2_0, "threat-model.cdx.json");
		storeRow(RELEASE, UUID.randomUUID(), rowOptions(BomStructureType.FLAT));

		Optional<UUID> forced = svc.matchOrGenerateSingleBomForRelease(rd,
				new RebomOptions(ArtifactBelongsTo.RELEASE, false, false, null, BomStructureType.FLAT), true, RELEASE, WU,
				null, null);

		assertTrue(forced.isEmpty(), forced.toString());
		assertEquals(List.of(), merges);
		assertTrue(rows.get(RELEASE).isEmpty(), "the stored row of the request is dropped: " + rows.get(RELEASE));
		MergedSbomUnavailableException e = assertThrows(MergedSbomUnavailableException.class, () -> request(RELEASE));
		assertEquals(Reason.NO_SBOM_ARTIFACTS, e.reason());
		assertTrue(e.getMessage().endsWith(suffix(leftOut(system, "system.cdx.json"),
				leftOut(threats, "threat-model.cdx.json"))), e.getMessage());
		assertEquals(List.of(), merges);
	}

	// T-2806
	@Test
	void itAnswersLikeAReleaseWithNoBomFile() throws Exception {
		ReleaseData rd = componentRelease(RELEASE, "1.0.0");
		BomFile system = withBomOfVersion(rd, SpecVersion.CYCLONEDX_2_0, "system.cdx.json");
		ReleaseData bare = componentRelease(SECOND, "2.0.0");

		MergedSbomUnavailableException leftOut = assertThrows(MergedSbomUnavailableException.class,
				() -> request(RELEASE));
		MergedSbomUnavailableException none = assertThrows(MergedSbomUnavailableException.class,
				() -> request(SECOND));

		assertEquals(none.getClass(), leftOut.getClass());
		assertEquals(none.reason(), leftOut.reason());
		assertEquals(Reason.NO_SBOM_ARTIFACTS, leftOut.reason());
		assertEquals(none.children(), leftOut.children());
		assertEquals(noSbomText(bare), none.getMessage(), "no left-out file: today's message, byte for byte");
		assertEquals(noSbomText(rd) + suffix(leftOut(system, "system.cdx.json")), leftOut.getMessage());
	}

	/** Product P over S1 (one 1.6 SBOM) and D1 (only a 2.0 file), in that unwind order. */
	private void productOverSoftwareAndDocuments() {
		ReleaseData s1 = componentRelease(RELEASE, "1.0.0");
		withBomOfVersion(s1, SpecVersion.CYCLONEDX_1_6, "app.cdx.json");
		ReleaseData d1 = componentRelease(SECOND, "2.0.0");
		withBomOfVersion(d1, SpecVersion.CYCLONEDX_2_0, "system.cdx.json");
		unwindsTo(s1, d1);
	}

	// T-2807
	@Test
	void aProductTreatsItAsAChildWithoutAnSbom() throws Exception {
		productOverSoftwareAndDocuments();

		UUID served = request(PRODUCT_RELEASE);

		assertEquals(1, productMerges().size(), merges.toString());
		Merge p = productMerges().get(0);
		assertEquals(p.merged(), served);
		assertEquals(List.of(onlyComponentMerge().merged()), p.bomIds(), "S1's merged id only");
		assertEquals(List.of(missing(SECOND, "2.0.0", MissingSbomReason.NO_SBOM_ARTIFACT)),
				p.options().missingSbomComponents());
	}

	// T-2808
	@Test
	void aPublicationMergeOfTheProductLeavesItOut() throws Exception {
		productOverSoftwareAndDocuments();
		ReflectionTestUtils.setField(svc, "supportInjectionService", new SupportInjectionService(null, null, null, null));
		when(rebomService.findBomByIdJson(any(), any())).thenAnswer(inv -> Utils.OM.readTree(
				"{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"serialNumber\":\"urn:uuid:" + inv.getArgument(0)
						+ "\",\"version\":1,\"components\":[]}"));
		PublicationMergeRequest publication = new PublicationMergeRequest(Set.of(ArtifactBelongsTo.RELEASE), false,
				false, BomStructureType.FLAT, null,
				new ExportMetadataOptions(ExportMetadataChoice.EXCLUDE, ExportMetadataChoice.EXCLUDE), null);

		assertNotNull(svc.generateMergedBomForPublication(product, publication, WU));

		assertEquals(1, productMerges().size(), merges.toString());
		Merge p = productMerges().get(0);
		assertEquals(List.of(onlyComponentMerge().merged()), p.bomIds(), "S1's merged id only");
		// OMIT: the child without an SBOM is left out, not listed as a placeholder (TEA-15)
		assertTrue(null == p.options().missingSbomComponents() || p.options().missingSbomComponents().isEmpty(),
				String.valueOf(p.options().missingSbomComponents()));
	}

	// T-2809
	@Test
	void aTwoZeroHardwareBomIsLeftOutTheSameWay() throws Exception {
		ComponentData hw = mock(ComponentData.class);
		when(hw.getType()).thenReturn(ComponentType.COMPONENT);
		when(hw.getKind()).thenReturn(ComponentKind.GENERIC);
		when(hw.getNature()).thenReturn(ComponentNature.HARDWARE);
		when(hw.getName()).thenReturn("board");
		when(getComponentService.getComponentData(HARDWARE)).thenReturn(Optional.of(hw));
		// (i) a 1.6 SBOM and a 2.0 hardware BOM
		ReleaseData mixed = componentRelease(RELEASE, "1.0.0");
		when(mixed.getComponent()).thenReturn(HARDWARE);
		BomFile sbom = withBomOfVersion(mixed, SpecVersion.CYCLONEDX_1_6, "firmware.cdx.json");
		withBomOfVersion(mixed, SpecVersion.CYCLONEDX_2_0, "hbom.cdx.json");
		request(RELEASE);
		assertEquals(List.of(sbom.rebomId()), onlyComponentMerge().bomIds());
		// (ii) only the 2.0 hardware BOM
		ReleaseData only = componentRelease(SECOND, "2.0.0");
		when(only.getComponent()).thenReturn(HARDWARE);
		BomFile hbom = withBomOfVersion(only, SpecVersion.CYCLONEDX_2_0, "hbom.cdx.json");
		MergedSbomUnavailableException e = assertThrows(MergedSbomUnavailableException.class, () -> request(SECOND));
		assertEquals(Reason.NO_SBOM_ARTIFACTS, e.reason());
		assertEquals(1, merges.size(), merges.toString());
		// the rule reads the version only: neither the nature nor the kind of the component
		clearInvocations(hw);
		assertEquals(List.of(leftOut(hbom, "hbom.cdx.json")), gatherReleaseBlock(only).leftOut());
		verify(hw, never()).getNature();
		verify(hw, never()).getKind();
	}

	// T-2810
	@Test
	void aOneXFileOnADocumentComponentIsMerged() throws Exception {
		ComponentData doc = mock(ComponentData.class);
		when(doc.getType()).thenReturn(ComponentType.COMPONENT);
		when(doc.getKind()).thenReturn(ComponentKind.DOCUMENT);
		when(doc.getName()).thenReturn("documents");
		when(getComponentService.getComponentData(DOCUMENTS)).thenReturn(Optional.of(doc));
		ReleaseData rd = componentRelease(RELEASE, "1.0.0");
		when(rd.getComponent()).thenReturn(DOCUMENTS);
		BomFile sbom = withBomOfVersion(rd, SpecVersion.CYCLONEDX_1_6, "system.cdx.json");

		request(RELEASE);

		assertEquals(List.of(sbom.rebomId()), onlyComponentMerge().bomIds());
	}

	// T-2812
	@Test
	void theCoverageFilterIsAppliedFirst() throws Exception {
		ReleaseData rd = componentRelease(RELEASE, "1.0.0");
		BomFile tagged = withBomOfVersion(rd, SpecVersion.CYCLONEDX_2_0, "dev-system.cdx.json");
		ArtifactData taggedData = artifactService.getArtifactData(tagged.artifact()).orElseThrow();
		when(taggedData.getTags()).thenReturn(List.of(new TagRecord(CommonVariables.ARTIFACT_COVERAGE_TYPE_TAG_KEY,
				ArtifactCoverageType.DEV.name())));
		BomFile untagged = withBomOfVersion(rd, SpecVersion.CYCLONEDX_2_0, "system.cdx.json");

		OwnBomIds own = svc.gatherOwnBomIds(rd, ComponentType.COMPONENT, EnumSet.of(ArtifactBelongsTo.RELEASE),
				List.of(ArtifactCoverageType.DEV));

		assertEquals(List.of(), own.all());
		assertEquals(List.of(leftOut(untagged, "system.cdx.json")), own.leftOut(),
				"a file the coverage filter left out is not reported for its version");
		// a child with only 2.0 files under a coverage filter: no BOM artifact, not excluded by coverage
		ReleaseData child = componentRelease(SECOND, "2.0.0");
		withBomOfVersion(child, SpecVersion.CYCLONEDX_2_0, "child-system.cdx.json");
		assertEquals(MissingSbomReason.NO_SBOM_ARTIFACT,
				svc.missingSbomReason(child, ArtifactBelongsTo.RELEASE, List.of(ArtifactCoverageType.DEV)));
		verify(rebomService, never()).mergeAndStoreBoms(anyList(), any(), any());
	}
}
