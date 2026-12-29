/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static io.reliza.model.AnalysisState.EXPLOITABLE;
import static io.reliza.model.AnalysisState.FALSE_POSITIVE;
import static io.reliza.model.AnalysisState.NOT_AFFECTED;
import static io.reliza.model.AnalysisState.RESOLVED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.reliza.model.AssessmentRequirements.Field;
import io.reliza.model.AssessmentRequirements.Requirement;

/**
 * FDAW-231 T-2: the requirement table the gate evaluates and the JSON file the rearm UI imports. FDAW-223 T-1: the
 * conclusion column, rows 7 (CONTROLS_NOT_IN_PLACE) and 11 (UPDATE_PLAN) and the field CONTROLS_IN_PLACE.
 */
class AssessmentRequirementsTest {

	static final Path PIN = Path.of("src/test/resources/assessment/assessment-requirements.json");

	private static final Set<AnalysisState> ASSESSED = EnumSet.of(EXPLOITABLE, FALSE_POSITIVE, NOT_AFFECTED, RESOLVED);

	/**
	 * Preconditions decided in code (3.1), never a row; a later gap that is deliberately not a dialog requirement is
	 * added here with its reason.
	 */
	private static final Set<AssessmentGap> NOT_ROWS = EnumSet.of(AssessmentGap.NO_PACKAGE_IDENTIFIER,
			AssessmentGap.NO_ASSESSMENT, AssessmentGap.IN_TRIAGE,
			// FDAW-220: decided over the history in AssessmentCompleteness.gapsOf(ResolvedFinding), not a field a dialog
			// can ask for
			AssessmentGap.CONCLUSION_NOT_RECONFIRMED);

	private static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	void theCommittedFileIsTheGeneratedJson() throws IOException {
		String want = AssessmentRequirements.json();
		if (Boolean.getBoolean("assessment.requirements.update")) {
			Files.createDirectories(PIN.getParent());
			Files.writeString(PIN, want, StandardCharsets.UTF_8);
		}
		assertTrue(Files.exists(PIN), PIN + " is missing (run with -Dassessment.requirements.update=true)");
		assertEquals(want, Files.readString(PIN, StandardCharsets.UTF_8),
				PIN + " differs from the rows the gate runs (run with -Dassessment.requirements.update=true)");
		// bytes, not only text: no BOM, no CR
		assertEquals(sha256(want.getBytes(StandardCharsets.UTF_8)), sha256(Files.readAllBytes(PIN)),
				PIN + " differs in its bytes");
	}

	@Test
	void theJsonHasOneTrailingLineFeedAndNoCarriageReturn() {
		String json = AssessmentRequirements.json();
		assertTrue(json.endsWith("}\n"), json);
		assertFalse(json.endsWith("\n\n"));
		assertFalse(json.contains("\r"));
		assertTrue(json.startsWith("{\n  \"version\" : 2,\n"), json);
	}

	@Test
	void theRowsAreTheDesignTable() {
		Set<AnalysisState> ex = EnumSet.of(EXPLOITABLE);
		List<Requirement> want = List.of(
				new Requirement(AssessmentGap.DISCOVERY_METHOD, ASSESSED, false, List.of(Field.DISCOVERY_METHOD)),
				new Requirement(AssessmentGap.JUSTIFICATION_OR_EXPLANATION, EnumSet.of(FALSE_POSITIVE, NOT_AFFECTED),
						false, List.of(Field.JUSTIFICATION, Field.DETAILS)),
				new Requirement(AssessmentGap.EXPLANATION, EnumSet.of(RESOLVED), false, List.of(Field.DETAILS)),
				new Requirement(AssessmentGap.EXPLANATION, ASSESSED, true, List.of(Field.DETAILS)),
				new Requirement(AssessmentGap.RISK_LEVEL, ex, false, List.of(Field.RISK_LEVEL)),
				new Requirement(AssessmentGap.CONTROLS, ex, false, List.of(Field.CONTROLS)),
				new Requirement(AssessmentGap.CONTROLS_NOT_IN_PLACE, ex, false, ResidualRiskAcceptability.ACCEPTABLE,
						List.of(Field.CONTROLS_IN_PLACE)),
				new Requirement(AssessmentGap.RESPONSE, ex, false,
						List.of(Field.RESPONSES, Field.RECOMMENDATION, Field.WORKAROUND)),
				new Requirement(AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY, ex, false,
						List.of(Field.RESIDUAL_RISK_ACCEPTABILITY)),
				new Requirement(AssessmentGap.RESIDUAL_RISK_RATIONALE, ex, false, List.of(Field.RESIDUAL_RISK_RATIONALE)),
				new Requirement(AssessmentGap.UPDATE_PLAN, ex, false, ResidualRiskAcceptability.ACCEPTABLE,
						List.of(Field.PATCH_DISPOSITION)));
		assertEquals(want, AssessmentRequirements.ROWS);
		// gap, states, kevOnly, conclusion, anyOf per row, in order (the record's equality covers all five)
		for (int i = 0; i < want.size(); i++) {
			assertEquals(want.get(i).conclusion(), AssessmentRequirements.ROWS.get(i).conclusion(), "row " + (i + 1));
		}
	}

	/** FDAW-223 T-1: a row with a conclusion asks one field, for EXPLOITABLE only, and not only for KEV. */
	@Test
	void everyRowWithAConclusionIsAOneFieldExploitableRow() {
		int withConclusion = 0;
		for (Requirement r : AssessmentRequirements.ROWS) {
			if (null == r.conclusion()) continue;
			withConclusion++;
			assertEquals(1, r.anyOf().size(), r.toString());
			assertFalse(r.kevOnly(), r.toString());
			assertEquals(EnumSet.of(EXPLOITABLE), r.states(), r.toString());
		}
		assertEquals(2, withConclusion);
	}

	@Test
	void theFourArgumentConstructorAppliesWhateverTheConclusion() {
		assertNull(new Requirement(AssessmentGap.RISK_LEVEL, EnumSet.of(EXPLOITABLE), false,
				List.of(Field.RISK_LEVEL)).conclusion());
	}

	@Test
	void theJsonCarriesTheConclusionOfEveryRow() {
		String json = AssessmentRequirements.json();
		assertTrue(json.contains("\"kevOnly\" : false,\n    \"conclusion\" : null,\n"), json);
		assertTrue(json.contains("\"kevOnly\" : false,\n    \"conclusion\" : \"ACCEPTABLE\",\n"), json);
		assertTrue(json.contains("\"CONTROLS_IN_PLACE\""), json);
		assertTrue(json.contains("\"gap\" : \"UPDATE_PLAN\",\n    \"label\" : \"update plan\""), json);
	}

	@Test
	void theRowsKeepThePreconditionsOutAndTheKevRowsCoverEveryAssessedState() {
		Set<AssessmentGap> preconditions = EnumSet.of(AssessmentGap.NO_PACKAGE_IDENTIFIER, AssessmentGap.NO_ASSESSMENT,
				AssessmentGap.IN_TRIAGE);
		for (Requirement r : AssessmentRequirements.ROWS) {
			assertFalse(preconditions.contains(r.gap()), r.toString());
			assertFalse(r.anyOf().isEmpty(), r.toString());
			assertFalse(r.states().contains(AnalysisState.IN_TRIAGE), r.toString());
			if (r.kevOnly()) assertEquals(ASSESSED, r.states(), r.toString());
		}
	}

	/** Round 3 (tester T-1): a new AssessmentGap with no row fails here even after the pin is regenerated. */
	@Test
	void everyGapHasARow() {
		Set<AssessmentGap> rowGaps = EnumSet.noneOf(AssessmentGap.class);
		for (Requirement r : AssessmentRequirements.ROWS) rowGaps.add(r.gap());
		Set<AssessmentGap> want = EnumSet.allOf(AssessmentGap.class);
		want.removeAll(NOT_ROWS);
		assertEquals(want, rowGaps, "every AssessmentGap other than NOT_ROWS is the gap of at least one row");
	}

	@Test
	void theRowsCannotBeChanged() {
		Requirement r = AssessmentRequirements.ROWS.get(0);
		assertThrows(UnsupportedOperationException.class, () -> AssessmentRequirements.ROWS.remove(0));
		assertThrows(UnsupportedOperationException.class, () -> r.states().add(AnalysisState.IN_TRIAGE));
		assertThrows(UnsupportedOperationException.class, () -> r.anyOf().add(Field.DETAILS));
	}

	// ------------------------------------------------------------------ presence

	private static VulnAnalysisData.AnalysisHistory nothing() {
		return new VulnAnalysisData.AnalysisHistory();
	}

	private static VulnAnalysisData.AnalysisHistory only(Field f, String text) {
		VulnAnalysisData.AnalysisHistory e = nothing();
		switch (f) {
			case DISCOVERY_METHOD -> e.setDiscoveryMethod(DiscoveryMethod.SBOM_ANALYSIS);
			case JUSTIFICATION -> e.setJustification(AnalysisJustification.CODE_NOT_PRESENT);
			case DETAILS -> e.setDetails(text);
			case RISK_LEVEL -> e.setRiskLevel(RiskLevel.MEDIUM);
			case CONTROLS -> e.setControls(List.of(new RiskControl(RiskControlType.DESIGN, "Isolated port")));
			case RESPONSES -> e.setResponses(List.of(AnalysisResponse.UPDATE));
			case RECOMMENDATION -> e.setRecommendation(text);
			case WORKAROUND -> e.setWorkaround(text);
			case RESIDUAL_RISK_ACCEPTABILITY -> e.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
			case RESIDUAL_RISK_RATIONALE -> e.setResidualRiskRationale(text);
			case PATCH_DISPOSITION -> e.setPatchDisposition(PatchDisposition.REGULAR_CYCLE);
		}
		return e;
	}

	/** Every field but CONTROLS_IN_PLACE, which reads an empty control list as present (FDAW-223 3.2). */
	private static final List<Field> SET_ALONE = List.of(Field.values()).stream()
			.filter(f -> Field.CONTROLS_IN_PLACE != f).toList();

	@Test
	void everyFieldIsAbsentFromAnEmptyEntryAndPresentWhenItAloneIsSet() {
		for (Field f : SET_ALONE) {
			assertFalse(f.presentIn(nothing()), f.name());
			for (Field g : SET_ALONE) {
				assertEquals(f == g, g.presentIn(only(f, "Given")), f + " set, " + g + " read");
			}
		}
	}

	private static VulnAnalysisData.AnalysisHistory controlled(RiskControlType... types) {
		VulnAnalysisData.AnalysisHistory e = nothing();
		List<RiskControl> controls = new ArrayList<>();
		for (RiskControlType t : types) controls.add(new RiskControl(t, "Control"));
		e.setControls(controls);
		return e;
	}

	/** FDAW-223 T-1: a control other than a planned update is in place; no control at all is the CONTROLS gap. */
	@Test
	void aControlInPlaceIsAnyControlButAPlannedUpdate() {
		Field f = Field.CONTROLS_IN_PLACE;
		assertTrue(f.presentIn(controlled()), "[]");
		assertTrue(f.presentIn(controlled(RiskControlType.DESIGN)));
		assertTrue(f.presentIn(controlled(RiskControlType.COMPENSATING)));
		assertTrue(f.presentIn(controlled(RiskControlType.LABELING)));
		assertTrue(f.presentIn(controlled(RiskControlType.PLANNED_UPDATE, RiskControlType.LABELING)));
		VulnAnalysisData.AnalysisHistory nullType = nothing();
		nullType.setControls(List.of(new RiskControl(null, "Untyped")));
		assertTrue(f.presentIn(nullType), "a null type counts as in place");
		assertFalse(f.presentIn(controlled(RiskControlType.PLANNED_UPDATE)));
		assertFalse(f.presentIn(controlled(RiskControlType.PLANNED_UPDATE, RiskControlType.PLANNED_UPDATE)));
	}

	@Test
	void aBlankTextIsAbsent() {
		for (Field f : List.of(Field.DETAILS, Field.RECOMMENDATION, Field.WORKAROUND, Field.RESIDUAL_RISK_RATIONALE)) {
			assertFalse(f.presentIn(only(f, "  ")), f.name());
			assertFalse(f.presentIn(only(f, "")), f.name());
		}
	}

	@Test
	void theUpdatePlanIsTheEffectiveOne() {
		VulnAnalysisData.AnalysisHistory notAcceptable = nothing();
		notAcceptable.setResidualRiskAcceptability(ResidualRiskAcceptability.NOT_ACCEPTABLE);
		assertTrue(Field.PATCH_DISPOSITION.presentIn(notAcceptable), "NOT_ACCEPTABLE implies OUT_OF_CYCLE");
		assertTrue(Field.PATCH_DISPOSITION.presentIn(only(Field.PATCH_DISPOSITION, null)));
		VulnAnalysisData.AnalysisHistory acceptable = nothing();
		acceptable.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		assertFalse(Field.PATCH_DISPOSITION.presentIn(acceptable), "ACCEPTABLE with no stored plan");
	}

	// ------------------------------------------------------------------ the interpreter

	/** Complete EXPLOITABLE, concluded ACCEPTABLE with a rationale, no stored plan. */
	private static VulnAnalysisData.AnalysisHistory completeExploitable() {
		VulnAnalysisData.AnalysisHistory e = nothing();
		e.setDiscoveryMethod(DiscoveryMethod.SBOM_ANALYSIS);
		e.setRiskLevel(RiskLevel.MEDIUM);
		e.setControls(List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation")));
		e.setResponses(List.of(AnalysisResponse.UPDATE));
		e.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		e.setResidualRiskRationale("Reachable only on the service port, which the device closes.");
		return e;
	}

	@Test
	void aNewGapPlugsInAsARow() {
		List<Requirement> rows = new ArrayList<>(AssessmentRequirements.ROWS);
		rows.add(new Requirement(AssessmentGap.RISK_LEVEL, EnumSet.of(EXPLOITABLE), false,
				List.of(Field.PATCH_DISPOSITION)));
		VulnAnalysisData.AnalysisHistory e = completeExploitable();
		// FDAW-223: the real row 11 adds its gap to the Acceptable entry without a stored plan
		assertEquals(List.of(AssessmentGap.UPDATE_PLAN),
				AssessmentRequirements.gapsOf(AssessmentRequirements.ROWS, EXPLOITABLE, e, false));
		assertEquals(List.of(AssessmentGap.RISK_LEVEL, AssessmentGap.UPDATE_PLAN),
				AssessmentRequirements.gapsOf(rows, EXPLOITABLE, e, false));
		e.setPatchDisposition(PatchDisposition.REGULAR_CYCLE);
		assertEquals(List.of(), AssessmentRequirements.gapsOf(rows, EXPLOITABLE, e, false));
	}

	@Test
	void aGapMetByTwoRowsIsListedOnce() {
		VulnAnalysisData.AnalysisHistory e = nothing();
		e.setDiscoveryMethod(DiscoveryMethod.SBOM_ANALYSIS);
		assertEquals(List.of(AssessmentGap.EXPLANATION),
				AssessmentRequirements.gapsOf(AssessmentRequirements.ROWS, RESOLVED, e, true));
	}

	@Test
	void thePreconditionsComeBeforeTheRows() {
		List<Requirement> any = List.of(new Requirement(AssessmentGap.RISK_LEVEL, ASSESSED, false,
				List.of(Field.RISK_LEVEL)));
		assertEquals(List.of(AssessmentGap.NO_ASSESSMENT), AssessmentRequirements.gapsOf(any, null, nothing(), false));
		assertEquals(List.of(AssessmentGap.NO_ASSESSMENT), AssessmentRequirements.gapsOf(any, EXPLOITABLE, null, false));
		assertEquals(List.of(AssessmentGap.IN_TRIAGE),
				AssessmentRequirements.gapsOf(any, AnalysisState.IN_TRIAGE, nothing(), true));
	}

	@Test
	void theGapsFollowTheEnumOrderNotTheRowOrder() {
		List<Requirement> reversed = new ArrayList<>(AssessmentRequirements.ROWS);
		Collections.reverse(reversed);
		assertEquals(AssessmentRequirements.gapsOf(AssessmentRequirements.ROWS, EXPLOITABLE, nothing(), true),
				AssessmentRequirements.gapsOf(reversed, EXPLOITABLE, nothing(), true));
	}
}
