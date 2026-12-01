/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.dto.FindingSbomMatch.FindingSbomMissReason;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.ReleaseData;
import io.reliza.service.ArtifactService.IngestedArtifact;
import io.reliza.service.ArtifactService.IngestedBytes;
import io.reliza.service.FindingPurlBridge.InventoryPresence;
import io.reliza.service.FindingPurlBridge.InventoryState;
import io.reliza.service.FindingPurlBridge.ReleaseInventory;
import io.reliza.service.SafetyContextReleaseViewService.ReleaseView;
import io.reliza.service.SafetyContextReleaseViewService.SafetyViewIncompleteReason;
import tools.jackson.databind.JsonNode;

/**
 * SAFE-36 architecture 4.2, i1-i5, i7, i9-i13: a release carrying a BOM document ReARM stored without a BOM
 * format completes its drain pass, records the count with the index and reads incomplete in the SAFE-4 view;
 * the legacy damage shapes keep retrying. The not-analysable row is written by the production writer
 * ({@code storeIngestedArtifact} with the arguments {@code UpstreamDocumentIngestion.notAnalysable} passes);
 * the direct-leg and wiped rows in the shape their writers leave. SAFE-44 architecture 4.2, i15, i16 and
 * i11 extended: the findings SBOM match of such a release reads NOT_ANALYSABLE_BOM_PRESENT.
 */
class SbomReconcileNotAnalysableIntegrationTest extends SbomCanonicalContentTestBase {

	@Autowired private FindingPurlBridge findingPurlBridge;
	@Autowired private SafetyContextReleaseViewService safetyContextReleaseViewService;

	private static String hex() {
		return (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
	}

	private static DigestRecord ociStorage() {
		return new DigestRecord(DigestAlgorithm.SHA_256, hex(), DigestScope.OCI_STORAGE);
	}

	/** The row UpstreamDocumentIngestion.notAnalysable writes, attached to the release. */
	private UUID notAnalysable(UUID org, UUID release) throws Exception {
		Artifact a = artifactService.storeIngestedArtifact(new IngestedArtifact(org, ArtifactType.BOM, null, "1",
				"application/xml", "safe-36-document", "upstream-doc.xml",
				new IngestedBytes(hex(), 1234, ociStorage(), "repo"), null, false, null), WU);
		releaseService.addArtifact(a.getUuid(), release, WU);
		return a.getUuid();
	}

	/** A REARM BOM written as given (no internalBom), attached to the release. */
	private UUID storedRow(UUID org, UUID release, BomFormat format, Set<DigestRecord> digests, List<TagRecord> tags)
			throws Exception {
		ArtifactData ad = new ArtifactData();
		UUID uuid = UUID.randomUUID();
		ReflectionTestUtils.setField(ad, "uuid", uuid);
		ad.setOrg(org);
		ad.setType(ArtifactType.BOM);
		ad.setBomFormat(format);
		ad.setStoredIn(StoredIn.REARM);
		ad.setDisplayIdentifier("safe-36-row-" + uuid);
		ad.setVersion("1");
		ad.setDigestRecords(digests);
		if (tags != null) ad.setTags(tags);
		Artifact a = new Artifact();
		a.setUuid(uuid);
		sharedArtifactService.saveArtifact(a, ad, WU);
		releaseService.addArtifact(uuid, release, WU);
		return uuid;
	}

	private JsonNode flowControl(UUID release) throws Exception {
		String fc = jdbcTemplate.queryForObject("SELECT flow_control::text FROM rearm.releases WHERE uuid = ?",
				String.class, release);
		return fc == null ? null : Utils.OM.readTree(fc);
	}

	private static boolean hasReconcileKey(JsonNode fc) {
		if (fc == null) return false;
		for (String k : fc.propertyNames()) if (k.startsWith("sbomReconcile")) return true;
		return false;
	}

	private Integer storedCount(UUID release) throws Exception {
		JsonNode fc = flowControl(release);
		return fc == null || !fc.has("sbomNotAnalysableBomCount") ? null : fc.get("sbomNotAnalysableBomCount").asInt();
	}

	/** Seconds from the database's now() to the stored skip-until. */
	private double skipUntilSeconds(UUID release) {
		return jdbcTemplate.queryForObject("SELECT EXTRACT(EPOCH FROM (CAST(flow_control->>'sbomReconcileSkipUntil' AS"
				+ " timestamptz) - now())) FROM rearm.releases WHERE uuid = ?", Double.class, release);
	}

	private void pastSkipUntil(UUID release) {
		jdbcTemplate.update("UPDATE rearm.releases SET flow_control = jsonb_set(flow_control, '{sbomReconcileSkipUntil}',"
				+ " to_jsonb(now() - interval '1 minute')) WHERE uuid = ?", release);
	}

	private ReleaseView view(UUID org, UUID release) {
		ReleaseData rd = sharedReleaseService.getReleaseData(release).orElseThrow();
		return safetyContextReleaseViewService.view(org, rd, ReleaseReadability.of(org, true, Set.of(), Set.of()), false,
				100, 0);
	}

	@Test
	void i1_aReleaseWhoseOnlyBomIsNotAnalysableSettlesEmpty() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		notAnalysable(org, r);

		assertEquals(0, drain(r));

		JsonNode fc = flowControl(r);
		assertFalse(hasReconcileKey(fc), String.valueOf(fc));
		assertEquals(1, storedCount(r));
		SbomComponentService.ReleaseComponentPurls rc = sbomComponentService.resolveReleaseComponentPurls(r);
		assertEquals(1, rc.notAnalysableBomCount());
		assertFalse(rc.reconcilePending());
		assertTrue(rc.canonicalByComponent().isEmpty());
		assertEquals(InventoryState.NO_INVENTORY, findingPurlBridge.inventoryOf(r).state());
		assertTrue(indexCanonicals(org, r).isEmpty());
		assertEquals(SbomComponentService.CURRENT_SBOM_SCHEMA_VERSION, schemaVersion(r));
	}

	@Test
	void i2_anAnalysableSbomBesideItIsTheInventory() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String a = purl("a");
		String b = purl("b");
		attach(r, bom(org, BomFormat.CYCLONEDX, digest("a"), a, b));
		notAnalysable(org, r);

		assertEquals(0, drain(r));

		assertFalse(marked(r));
		assertEquals(Set.of(a, b), inventory(r));
		assertFalse(sbomComponentService.resolveReleaseComponentPurls(r).reconcilePending());
		assertEquals(1, storedCount(r));
	}

	@Test
	void i3_anAlreadyLoopingReleaseClearsWithItsFailureCount() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		notAnalysable(org, r);
		jdbcTemplate.update("UPDATE rearm.releases SET flow_control = jsonb_build_object('sbomReconcileRequestedAt',"
				+ " to_jsonb(now() - interval '2 hours'), 'sbomReconcileFailureCount', 8, 'sbomReconcileSkipUntil',"
				+ " to_jsonb(now() - interval '1 minute')) WHERE uuid = ?", r);

		assertEquals(0, drain(r));

		JsonNode fc = flowControl(r);
		assertFalse(hasReconcileKey(fc), String.valueOf(fc));
	}

	@Test
	void i4_aBomWithAFormatAndNoInternalBomKeepsBackingOff() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		Set<DigestRecord> digests = new LinkedHashSet<>(List.of(originalFile()));
		storedRow(org, r, BomFormat.CYCLONEDX, digests, null);

		assertEquals(1, drain(r));
		assertTrue(marked(r));
		assertEquals(1, failureCount(r));
		double first = skipUntilSeconds(r);
		assertTrue(first > 25 && first < 35, "skip-until " + first);

		pastSkipUntil(r);
		assertEquals(1, drain(r));
		assertEquals(2, failureCount(r));
		double second = skipUntilSeconds(r);
		assertTrue(second > 55 && second < 65, "skip-until " + second);
	}

	@Test
	void i5_aFormatLessUserUploadSettles() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		storedRow(org, r, null, new LinkedHashSet<>(List.of(ociStorage(), originalFile())), null);

		assertEquals(0, drain(r));

		assertFalse(marked(r));
		assertTrue(inventory(r).isEmpty());
	}

	@Test
	void i7_aWipedFormatLessRowStillFailsClosed() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		storedRow(org, r, null, new LinkedHashSet<>(), List.of(
				new TagRecord(CommonVariables.DOWNLOADABLE_ARTIFACT, "true", Removable.NO)));

		assertEquals(1, drain(r));

		assertTrue(marked(r));
		assertEquals(1, failureCount(r));
		double skip = skipUntilSeconds(r);
		assertTrue(skip > 25 && skip < 35, "skip-until " + skip);
		assertTrue(sbomComponentService.resolveReleaseComponentPurls(r).reconcilePending());
	}

	@Test
	void i9_theViewOfSuchAReleaseIsIncomplete() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		notAnalysable(org, r);
		assertEquals(0, drain(r));

		ReleaseView v = view(org, r);

		assertFalse(v.complete());
		assertEquals(List.of(SafetyViewIncompleteReason.INVENTORY_NOT_ANALYSABLE), v.incompleteReasons());
		assertEquals(1, v.notAnalysableInventoryReleaseCount());
		assertEquals(0, v.pendingInventoryReleaseCount());
		assertTrue(v.rows().isEmpty());
	}

	@Test
	void i10_theViewOfAMixedReleaseIsIncompleteToo() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		attach(r, bom(org, BomFormat.CYCLONEDX, digest("a"), purl("a"), purl("b")));
		notAnalysable(org, r);
		assertEquals(0, drain(r));

		ReleaseView v = view(org, r);

		assertFalse(v.complete());
		assertEquals(List.of(SafetyViewIncompleteReason.INVENTORY_NOT_ANALYSABLE), v.incompleteReasons());
		assertEquals(1, v.notAnalysableInventoryReleaseCount());
	}

	@Test
	void i11_aReleaseWithoutSuchADocumentReadsAsBefore() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		attach(r, bom(org, BomFormat.CYCLONEDX, digest("c"), purl("c")));

		assertEquals(0, drain(r));

		assertNull(storedCount(r));
		assertEquals(0, sbomComponentService.resolveReleaseComponentPurls(r).notAnalysableBomCount());
		ReleaseInventory inventory = findingPurlBridge.inventoryOf(r);
		assertEquals(InventoryState.SETTLED, inventory.state());
		assertEquals(FindingSbomMissReason.NOT_IN_INVENTORY, inventory.match(purl("z")).missReason());
		ReleaseView v = view(org, r);
		assertTrue(v.complete());
		assertTrue(v.incompleteReasons().isEmpty());
		assertEquals(0, v.notAnalysableInventoryReleaseCount());
	}

	@Test
	void i12_aPassThatReadsNoSuchDocumentRemovesAStaleCount() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		attach(r, bom(org, BomFormat.CYCLONEDX, digest("c"), purl("c")));
		jdbcTemplate.update("UPDATE rearm.releases SET flow_control = jsonb_build_object('sbomReconcileRequestedAt',"
				+ " to_jsonb(now()), 'sbomNotAnalysableBomCount', 3) WHERE uuid = ?", r);

		assertEquals(0, drain(r));

		assertNull(storedCount(r));
		assertFalse(marked(r));
	}

	@Test
	void i13_aProductCountsItselfAndTheConstituentCarryingTheDocument() throws Exception {
		UUID org = newOrg();
		UUID c = newRelease(org);
		notAnalysable(org, c);
		assertEquals(0, drain(c));
		UUID d = newRelease(org);
		attach(d, bom(org, BomFormat.CYCLONEDX, digest("d"), purl("d")));
		assertEquals(0, drain(d));
		UUID p = newProductRelease(org, c, d);
		assertEquals(0, drain(p));

		assertEquals(1, sbomComponentService.resolveReleaseComponentPurls(p).notAnalysableBomCount());
		ReleaseView v = view(org, p);
		assertEquals(List.of(SafetyViewIncompleteReason.INVENTORY_NOT_ANALYSABLE), v.incompleteReasons());
		assertEquals(2, v.notAnalysableInventoryReleaseCount());
	}

	/**
	 * Mutation round 1 (M-6, M-10): REQ-3609 records the count on every pass, complete or not, and both release
	 * loaders read it. A retried row beside the document keeps the pass incomplete.
	 */
	@Test
	void i14_anIncompletePassStillRecordsTheCountAndBothLoadersReadIt() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		notAnalysable(org, r);
		storedRow(org, r, BomFormat.CYCLONEDX, new LinkedHashSet<>(List.of(originalFile())), null);

		assertEquals(1, drain(r));

		assertTrue(marked(r));
		assertEquals(1, storedCount(r));
		assertEquals(1, sharedReleaseService.getReleaseData(r).orElseThrow().getSbomNotAnalysableBomCount());
		assertEquals(1, sharedReleaseService.getReleaseDataLight(r).orElseThrow().getSbomNotAnalysableBomCount());
	}

	/** SAFE-44 i15: a miss beside an unanalysed BOM document is not proof of absence; a hit still matches. */
	@Test
	void i15_aMissBesideANotAnalysableDocumentIsNotInTheAnalysedInventory() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String a = purl("a");
		String z = purl("z");
		attach(r, bom(org, BomFormat.CYCLONEDX, digest("a"), a, purl("b")));
		notAnalysable(org, r);
		assertEquals(0, drain(r));

		ReleaseInventory inventory = findingPurlBridge.inventoryOf(r);

		assertEquals(InventoryState.NOT_ANALYSABLE_BOM_PRESENT, inventory.state());
		assertNotNull(inventory.match(a).sbomComponentUuid());
		assertEquals(FindingSbomMissReason.NOT_IN_ANALYSED_INVENTORY, inventory.match(z).missReason());
		InventoryPresence p = findingPurlBridge.presentInRelease(r, List.of(z, a));
		assertEquals(InventoryState.NOT_ANALYSABLE_BOM_PRESENT, p.state());
		assertEquals(List.of(a), new ArrayList<>(p.present()));
	}

	/** SAFE-44 i16: a product takes its constituent's count; the constituent itself has no components. */
	@Test
	void i16_aProductOverAConstituentWithTheDocumentIsNotSettled() throws Exception {
		UUID org = newOrg();
		UUID c = newRelease(org);
		notAnalysable(org, c);
		assertEquals(0, drain(c));
		UUID d = newRelease(org);
		attach(d, bom(org, BomFormat.CYCLONEDX, digest("d"), purl("d")));
		assertEquals(0, drain(d));
		UUID p = newProductRelease(org, c, d);
		assertEquals(0, drain(p));

		assertEquals(InventoryState.NOT_ANALYSABLE_BOM_PRESENT, findingPurlBridge.inventoryOf(p).state());
		assertEquals(InventoryState.NO_INVENTORY, findingPurlBridge.inventoryOf(c).state());
		assertEquals(InventoryState.SETTLED, findingPurlBridge.inventoryOf(d).state());
	}
}
