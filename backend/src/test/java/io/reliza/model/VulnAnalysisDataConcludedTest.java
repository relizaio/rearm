/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils;
import tools.jackson.core.type.TypeReference;

/**
 * FDAW-220 T-2: the stamp rule of {@link VulnAnalysisData#addAnalysisHistoryEntry}: a write that sends a conclusion
 * field stamps who and when (the entry's createdDate), any other write carries the stamp, no acceptability nulls it, a
 * withdrawal nulls it; the two new keys are boxed (a record and an entry stored before FDAW-220 read null) and take
 * part in equals and hashCode.
 */
class VulnAnalysisDataConcludedTest {

	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID RELEASE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID DANA = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final UUID EVE = UUID.fromString("00000000-0000-0000-0000-0000000000d2");
	private static final ConcludedBy DANA_C = new ConcludedBy(DANA, "Dana Analyst");
	private static final ConcludedBy EVE_C = new ConcludedBy(EVE, "Eve Reviewer");
	private static final WhoUpdated BY_DANA = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, DANA, "10.0.0.1");
	private static final WhoUpdated BY_EVE = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, EVE, "10.0.0.2");
	private static final String RATIONALE = "Isolated device network.";

	private static AssessmentFields conclusion(ResidualRiskAcceptability a, String rationale, PatchDisposition plan) {
		return new AssessmentFields(null, null, null, a, rationale, null, plan);
	}

	private static VulnAnalysisData created(AssessmentFields assessment, ConcludedBy concluder, WhoUpdated wu) {
		return VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null, LocationType.PURL,
				"CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE, RELEASE, RELEASE, null,
				null, AnalysisState.EXPLOITABLE, null, "Reachable.", List.of(AnalysisResponse.UPDATE), null, null,
				assessment, concluder, wu);
	}

	private static VulnAnalysisData concludedByDana() {
		return created(conclusion(ResidualRiskAcceptability.ACCEPTABLE, RATIONALE, null), DANA_C, BY_DANA);
	}

	private static void update(VulnAnalysisData vad, AnalysisState state, AssessmentFields a, ConcludedBy c,
			WhoUpdated wu) {
		vad.addAnalysisHistoryEntry(state, null, null, null, null, null, null, a, c, wu);
	}

	private static VulnAnalysisData.AnalysisHistory last(VulnAnalysisData vad) {
		return vad.getAnalysisHistory().get(vad.getAnalysisHistory().size() - 1);
	}

	private static void assertStamp(VulnAnalysisData vad, ConcludedBy by, String at) {
		assertEquals(by, vad.getConcludedBy());
		assertEquals(at, vad.getConcludedAt());
		assertEquals(by, last(vad).getConcludedBy());
		assertEquals(at, last(vad).getConcludedAt());
	}

	/** (a) a create sending ACCEPTABLE and a rationale stamps the first entry and the mirror. */
	@Test
	void aCreateThatSendsAConclusionStampsIt() {
		VulnAnalysisData vad = concludedByDana();
		assertStamp(vad, DANA_C, ConclusionStamps.format(last(vad).getCreatedDate()));
		assertNotNull(vad.getConcludedAt());
	}

	/** (b) a state-only update carries the stamp. */
	@Test
	void aStateOnlyUpdateCarriesTheStamp() {
		VulnAnalysisData vad = concludedByDana();
		String at = vad.getConcludedAt();
		update(vad, AnalysisState.NOT_AFFECTED, AssessmentFields.NONE, EVE_C, BY_EVE);
		assertStamp(vad, DANA_C, at);
	}

	/** (c) the same acceptability sent again is a new stamp: the new entry's date and the new concluder. */
	@Test
	void theSameAcceptabilitySentAgainStampsAgain() throws Exception {
		VulnAnalysisData vad = concludedByDana();
		String first = vad.getConcludedAt();
		Thread.sleep(2);
		update(vad, AnalysisState.EXPLOITABLE, conclusion(ResidualRiskAcceptability.ACCEPTABLE, null, null), EVE_C,
				BY_EVE);
		assertStamp(vad, EVE_C, ConclusionStamps.format(last(vad).getCreatedDate()));
		assertNotEquals(first, vad.getConcludedAt());
	}

	/** (d) a rationale, a blank rationale or a plan stamps; a risk file reference alone carries; no acceptability: null. */
	@Test
	void eachConclusionFieldStampsAndTheReferenceAloneDoesNot() {
		for (AssessmentFields a : List.of(conclusion(null, "Another reason.", null), conclusion(null, "  ", null),
				conclusion(null, null, PatchDisposition.REGULAR_CYCLE))) {
			VulnAnalysisData vad = concludedByDana();
			update(vad, AnalysisState.EXPLOITABLE, a, EVE_C, BY_EVE);
			assertStamp(vad, EVE_C, ConclusionStamps.format(last(vad).getCreatedDate()));
		}
		VulnAnalysisData vad = concludedByDana();
		String at = vad.getConcludedAt();
		update(vad, AnalysisState.EXPLOITABLE, new AssessmentFields(null, null, null, null, null, "RMF-12 4.2"), EVE_C,
				BY_EVE);
		assertStamp(vad, DANA_C, at);
		VulnAnalysisData none = created(AssessmentFields.NONE, null, BY_DANA);
		update(none, AnalysisState.EXPLOITABLE, conclusion(null, RATIONALE, null), EVE_C, BY_EVE);
		assertStamp(none, null, null);
	}

	/** (e) a withdrawal nulls the stamp on the entry and the mirror; a later conclusion stamps again. */
	@Test
	void aWithdrawalNullsTheStampAndALaterConclusionStampsAgain() {
		VulnAnalysisData vad = concludedByDana();
		vad.addConclusionWithdrawalEntry(new ConclusionWithdrawal("wrong scope", EVE, "Eve"), BY_EVE);
		assertStamp(vad, null, null);
		update(vad, AnalysisState.EXPLOITABLE, conclusion(ResidualRiskAcceptability.ACCEPTABLE, RATIONALE, null),
				EVE_C, BY_EVE);
		assertStamp(vad, EVE_C, ConclusionStamps.format(last(vad).getCreatedDate()));
	}

	/** (f) JSON: both keys round-trip; JSON without them reads null; equals and hashCode see concludedAt. */
	@Test
	void theKeysRoundTripAndAreAbsentOnOldJson() {
		VulnAnalysisData vad = concludedByDana();
		Map<String, Object> stored = Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
		VulnAnalysisData back = Utils.OM.convertValue(stored, VulnAnalysisData.class);
		assertEquals(DANA_C, back.getConcludedBy());
		assertEquals(vad.getConcludedAt(), back.getConcludedAt());
		assertEquals(DANA_C, last(back).getConcludedBy());
		assertEquals(vad.getConcludedAt(), last(back).getConcludedAt());

		stored.remove("concludedBy");
		stored.remove("concludedAt");
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> history = (List<Map<String, Object>>) stored.get("analysisHistory");
		for (Map<String, Object> e : history) {
			e.remove("concludedBy");
			e.remove("concludedAt");
		}
		VulnAnalysisData old = Utils.OM.convertValue(stored, VulnAnalysisData.class);
		assertNull(old.getConcludedBy());
		assertNull(old.getConcludedAt());
		assertNull(last(old).getConcludedBy());
		assertNull(last(old).getConcludedAt());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, old.getResidualRiskAcceptability());
		assertEquals(RATIONALE, last(old).getResidualRiskRationale());
		assertEquals(AnalysisState.EXPLOITABLE, old.getAnalysisState());

		VulnAnalysisData other = Utils.OM.convertValue(Utils.OM.convertValue(vad,
				new TypeReference<Map<String, Object>>() {}), VulnAnalysisData.class);
		assertEquals(back, other);
		assertEquals(back.hashCode(), other.hashCode());
		other.setConcludedAt("2020-01-01T00:00:00.000000Z");
		assertNotEquals(back, other);
		assertNotEquals(back.hashCode(), other.hashCode());
	}

	/** (g) the overload without a concluder stamps with personOf(wu): the uuid, no name. */
	@Test
	void theOlderOverloadStampsWithThePersonOfTheWrite() {
		VulnAnalysisData vad = created(AssessmentFields.NONE, null, BY_DANA);
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				conclusion(ResidualRiskAcceptability.ACCEPTABLE, RATIONALE, null), BY_EVE);
		assertStamp(vad, new ConcludedBy(EVE, null), ConclusionStamps.format(last(vad).getCreatedDate()));
		VulnAnalysisData api = created(AssessmentFields.NONE, null, BY_DANA);
		api.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				conclusion(ResidualRiskAcceptability.ACCEPTABLE, RATIONALE, null),
				WhoUpdated.getApiWhoUpdated(UUID.randomUUID(), null));
		assertNull(api.getConcludedBy());
		assertTrue(null != api.getConcludedAt());
	}
}
