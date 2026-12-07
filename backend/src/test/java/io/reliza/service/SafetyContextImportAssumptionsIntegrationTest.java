/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.dto.ImportSummary;

/**
 * SAFE-54 architecture 4.2 i1-i6: re-imports of a document whose only change is a blueprint
 * assumption that applies to the asset, and the CycloneDX 1.x refusal in the import summary,
 * against a real database.
 */
class SafetyContextImportAssumptionsIntegrationTest extends SafetyContextImportTestBase {

	private static final String LEVEL = "class-c";
	private static final String ASSUMPTION_1 = "{\"refId\":\"as-1\",\"description\":\"The pump controller runs on a dedicated core\","
		+ "\"relatedAssets\":[\"asset-pump\"]}";
	private static final String ASSUMPTION_2 = "{\"refId\":\"as-1\",\"description\":\"The pump controller runs on a shared core\","
		+ "\"relatedAssets\":[\"asset-pump\"]}";
	private static final String CDX16 = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"components\":[]}";
	private static final String CDX16_REFUSAL = "This is a CycloneDX 1.6 document; safety context needs a CycloneDX 2.0 draft"
		+ " document with blueprints[].assets[].classification.safetyIntegrityLevels.";

	private static List<Asset> pumpAsset() {
		return List.of(new Asset("asset-pump", "comp-pump", PUMP, "IEC-62304", LEVEL));
	}

	/** D0: the pump document without assumptions. */
	private static String d0() {
		return doc(pumpAsset());
	}

	/** D1: D0 with one assumption naming the pump asset. */
	private static String d1() {
		return doc(pumpAsset(), List.of(ASSUMPTION_1));
	}

	/** D2: D1 with that assumption's description changed. */
	private static String d2() {
		return doc(pumpAsset(), List.of(ASSUMPTION_2));
	}

	/** The pump asset's JSON as the walk reads it. */
	private static String assetJson(String json) {
		return SafetyContextDocumentStatements.parse(json.getBytes(StandardCharsets.UTF_8)).root()
			.path("blueprints").path(0).path("assets").path(0).toString();
	}

	/** The old-form hash of the pump statement of {@code json}. */
	private static String oldForm(String json) {
		return Utils.sha256Hex("IEC-62304|" + LEVEL + "|" + assetJson(json));
	}

	/** The new-form hash of the pump statement of {@code json} with one applicable {@code assumption}. */
	private static String newForm(String json, String assumption) {
		return SafetyContextDocumentStatements.assertionHash("IEC-62304", LEVEL, assetJson(json),
			Utils.sha256Hex(Utils.sha256Hex(assumption)));
	}

	private SafetyContextRecordData activePump() {
		List<SafetyContextRecordData> records = active().stream().filter(r -> PUMP.equals(r.getComponentPurl())).toList();
		assertEquals(1, records.size());
		return records.get(0);
	}

	private List<SafetyContextProposalData> pendingPump() {
		return pending().stream().filter(p -> PUMP.equals(p.getComponentPurl())).toList();
	}

	/** i1: a changed assumption stages exactly one proposal and supersedes the older one of the lineage. */
	@Test
	void i1_changedAssumptionStagesOnce() throws Exception {
		ImportSummary first = upload(d1(), null);
		assertEquals(1, first.getProposalsCreated());
		ImportSummary again = upload(d1(), null);
		assertEquals(1, again.getStatementsUnchanged());
		assertEquals(0, again.getProposalsCreated());
		ImportSummary changed = upload(d2(), null);
		assertEquals(1, changed.getProposalsCreated());
		assertEquals(0, changed.getStatementsUnchanged());
		List<SafetyContextProposalData> pumpPending = pendingPump();
		assertEquals(1, pumpPending.size());
		SafetyContextProposalData staged = pumpPending.get(0);
		assertEquals(newForm(d2(), ASSUMPTION_2), staged.getSourceAssertionHash());
		String d1Hash = newForm(d1(), ASSUMPTION_1);
		List<SafetyContextProposalData> superseded = service.listProposals(org, ProposalStatus.SUPERSEDED, 100, 0).stream()
			.filter(p -> d1Hash.equals(p.getSourceAssertionHash())).toList();
		assertEquals(1, superseded.size());
		assertEquals(staged.getUuid(), superseded.get(0).getSupersededByProposal());
	}

	/** i2: under STAGE mode a SELF upload with a changed assumption stages once, then is unchanged. */
	@Test
	void i2_selfStageModeStagesOnce() throws Exception {
		ImportSummary first = upload(d1(), ArtifactBelongsTo.RELEASE);
		assertEquals(1, first.getProposalsAutoAccepted());
		String d1Hash = newForm(d1(), ASSUMPTION_1);
		assertEquals(d1Hash, activePump().getSourceAssertionHash());

		ImportSummary staged = upload(d2(), ArtifactBelongsTo.RELEASE, null, ImportMode.STAGE, uploader);
		assertEquals(1, staged.getProposalsCreated());
		assertEquals(d1Hash, activePump().getSourceAssertionHash());
		List<SafetyContextProposalData> pumpPending = pendingPump();
		assertEquals(1, pumpPending.size());
		assertEquals(LevelChange.UNCHANGED, pumpPending.get(0).getLevelChange());
		assertTrue(pumpPending.get(0).getNotes().contains(Note.USER_MODE_STAGE));

		ImportSummary again = upload(d2(), ArtifactBelongsTo.RELEASE, null, ImportMode.STAGE, uploader);
		assertEquals(1, again.getStatementsUnchanged());
		assertEquals(0, again.getProposalsCreated());
	}

	/** i3: an ACTIVE record with the old-form hash re-stages once for a THIRD_PARTY upload with an assumption. */
	@Test
	void i3_oldFormActiveRestagesOnce() throws Exception {
		ImportSummary seed = upload(d0(), ArtifactBelongsTo.RELEASE);
		assertEquals(1, seed.getProposalsAutoAccepted());
		String ho = oldForm(d1());
		assertEquals(oldForm(d0()), ho, "D0 and D1 share the asset JSON");
		assertEquals(ho, activePump().getSourceAssertionHash());

		ImportSummary first = upload(d1(), null);
		assertEquals(1, first.getProposalsCreated());
		assertEquals(0, first.getStatementsUnchanged());
		ImportSummary second = upload(d1(), null);
		assertEquals(1, second.getStatementsUnchanged());
		assertEquals(0, second.getProposalsCreated());
		assertEquals(ho, activePump().getSourceAssertionHash());
	}

	/** i4: as i3, but the upload with the assumption is SELF under AUTO_ACCEPT: re-accepted once. */
	@Test
	void i4_oldFormActiveReacceptedOnce() throws Exception {
		assertEquals(1, upload(d0(), ArtifactBelongsTo.RELEASE).getProposalsAutoAccepted());
		assertEquals(oldForm(d0()), activePump().getSourceAssertionHash());

		ImportSummary first = upload(d1(), ArtifactBelongsTo.RELEASE, null, ImportMode.AUTO_ACCEPT, uploader);
		assertEquals(1, first.getProposalsAutoAccepted());
		assertEquals(newForm(d1(), ASSUMPTION_1), activePump().getSourceAssertionHash());
		ImportSummary second = upload(d1(), ArtifactBelongsTo.RELEASE, null, ImportMode.AUTO_ACCEPT, uploader);
		assertEquals(1, second.getStatementsUnchanged());
		assertEquals(0, second.getProposalsAutoAccepted());
	}

	/** i5: a reviewed rejection with the old-form hash is re-staged once. */
	@Test
	void i5_rejectedOldFormRestagesOnce() throws Exception {
		assertEquals(1, upload(d0(), null).getProposalsCreated());
		for (SafetyContextProposalData p : pendingPump()) service.reject(p.getUuid(), "not ours", reviewer);
		assertTrue(pendingPump().isEmpty());

		ImportSummary first = upload(d1(), null);
		assertEquals(1, first.getProposalsCreated());
		ImportSummary second = upload(d1(), null);
		assertEquals(1, second.getStatementsUnchanged());
		assertEquals(0, second.getProposalsCreated());
	}

	/** i6: a CycloneDX 1.6 upload is refused with the specific text and stores nothing. */
	@Test
	void i6_cycloneDx16RefusedWithTheSpecificText() throws Exception {
		ImportSummary s = upload(CDX16, ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getStatementsTotal());
		assertEquals(1, s.getStatementsErrored());
		assertEquals(List.of(CDX16_REFUSAL), s.getErrorMessages());
		assertTrue(pending().isEmpty());
		assertTrue(active().isEmpty());
	}
}
