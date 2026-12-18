/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.json.JsonMapper;

/**
 * The requirements of a finding's assessment (FDAW-231 3.1): one table, evaluated by the gate
 * ({@link AssessmentCompleteness#gapsOf(AnalysisState, VulnAnalysisData.AnalysisHistory, boolean)}) and rendered by
 * {@link #json()} to the file the rearm UI imports (ui/src/constants/assessmentRequirements.json), from which its
 * dialogs derive the gaps, the required marks and the legend. Add a gap as a row of {@link #ROWS}, regenerate the pin
 * (AssessmentRequirementsTest with -Dassessment.requirements.update=true) and copy it to the UI. A row with a
 * conclusion applies only to an entry with that residual risk conclusion.
 */
public final class AssessmentRequirements {

	/** The version of the JSON file's shape. */
	static final int VERSION = 2;

	private AssessmentRequirements() {}

	/** The answers a requirement can ask for; the rearm UI maps the same ids to its dialog items. */
	public enum Field {
		DISCOVERY_METHOD, JUSTIFICATION, DETAILS, RISK_LEVEL, CONTROLS, RESPONSES, RECOMMENDATION, WORKAROUND,
		RESIDUAL_RISK_ACCEPTABILITY, RESIDUAL_RISK_RATIONALE,
		/** Displayed "Update plan" (FDAW-218); the stored plan or the one the conclusion implies. */
		PATCH_DISPOSITION,
		/**
		 * FDAW-223: a listed control other than a planned update; an empty list is the CONTROLS row's gap, not this
		 * one.
		 */
		CONTROLS_IN_PLACE;

		/** Does the entry hold an answer for this field: null is absent, a blank text is absent. */
		public boolean presentIn(VulnAnalysisData.AnalysisHistory e) {
			return switch (this) {
				case DISCOVERY_METHOD -> null != e.getDiscoveryMethod();
				case JUSTIFICATION -> null != e.getJustification();
				case DETAILS -> StringUtils.isNotBlank(e.getDetails());
				case RISK_LEVEL -> null != e.getRiskLevel();
				case CONTROLS -> !e.getControls().isEmpty();
				case RESPONSES -> !e.getResponses().isEmpty();
				case RECOMMENDATION -> StringUtils.isNotBlank(e.getRecommendation());
				case WORKAROUND -> StringUtils.isNotBlank(e.getWorkaround());
				case RESIDUAL_RISK_ACCEPTABILITY -> null != e.getResidualRiskAcceptability();
				case RESIDUAL_RISK_RATIONALE -> StringUtils.isNotBlank(e.getResidualRiskRationale());
				case PATCH_DISPOSITION -> null != PatchDisposition.effective(e.getResidualRiskAcceptability(),
						e.getPatchDisposition());
				case CONTROLS_IN_PLACE -> e.getControls().isEmpty()
						|| e.getControls().stream().anyMatch(c -> RiskControlType.PLANNED_UPDATE != c.type());
			};
		}
	}

	/**
	 * One requirement: in these states (only for a known exploited finding when kevOnly, and only with this residual
	 * risk conclusion when conclusion is not null), at least one of anyOf.
	 */
	public record Requirement(AssessmentGap gap, Set<AnalysisState> states, boolean kevOnly,
			ResidualRiskAcceptability conclusion, List<Field> anyOf) {
		public Requirement {
			EnumSet<AnalysisState> s = EnumSet.noneOf(AnalysisState.class);
			s.addAll(states);
			states = Collections.unmodifiableSet(s);
			anyOf = List.copyOf(anyOf);
		}

		/** A row that applies whatever the conclusion (conclusion null). */
		public Requirement(AssessmentGap gap, Set<AnalysisState> states, boolean kevOnly, List<Field> anyOf) {
			this(gap, states, kevOnly, null, anyOf);
		}
	}

	private static final Set<AnalysisState> ASSESSED = EnumSet.of(AnalysisState.EXPLOITABLE,
			AnalysisState.FALSE_POSITIVE, AnalysisState.NOT_AFFECTED, AnalysisState.RESOLVED);

	/** The table the gate evaluates (every row is must-fix: the gate counts every gap). */
	public static final List<Requirement> ROWS = List.of(
			new Requirement(AssessmentGap.DISCOVERY_METHOD, ASSESSED, false, List.of(Field.DISCOVERY_METHOD)),
			new Requirement(AssessmentGap.JUSTIFICATION_OR_EXPLANATION,
					EnumSet.of(AnalysisState.FALSE_POSITIVE, AnalysisState.NOT_AFFECTED), false,
					List.of(Field.JUSTIFICATION, Field.DETAILS)),
			new Requirement(AssessmentGap.EXPLANATION, EnumSet.of(AnalysisState.RESOLVED), false,
					List.of(Field.DETAILS)),
			new Requirement(AssessmentGap.EXPLANATION, ASSESSED, true, List.of(Field.DETAILS)),
			new Requirement(AssessmentGap.RISK_LEVEL, EnumSet.of(AnalysisState.EXPLOITABLE), false,
					List.of(Field.RISK_LEVEL)),
			new Requirement(AssessmentGap.CONTROLS, EnumSet.of(AnalysisState.EXPLOITABLE), false,
					List.of(Field.CONTROLS)),
			new Requirement(AssessmentGap.CONTROLS_NOT_IN_PLACE, EnumSet.of(AnalysisState.EXPLOITABLE), false,
					ResidualRiskAcceptability.ACCEPTABLE, List.of(Field.CONTROLS_IN_PLACE)),
			new Requirement(AssessmentGap.RESPONSE, EnumSet.of(AnalysisState.EXPLOITABLE), false,
					List.of(Field.RESPONSES, Field.RECOMMENDATION, Field.WORKAROUND)),
			new Requirement(AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY, EnumSet.of(AnalysisState.EXPLOITABLE), false,
					List.of(Field.RESIDUAL_RISK_ACCEPTABILITY)),
			new Requirement(AssessmentGap.RESIDUAL_RISK_RATIONALE, EnumSet.of(AnalysisState.EXPLOITABLE), false,
					List.of(Field.RESIDUAL_RISK_RATIONALE)),
			new Requirement(AssessmentGap.UPDATE_PLAN, EnumSet.of(AnalysisState.EXPLOITABLE), false,
					ResidualRiskAcceptability.ACCEPTABLE, List.of(Field.PATCH_DISPOSITION)));

	/**
	 * The gaps of these rows for one state and entry, in {@link AssessmentGap} order, each once. The preconditions
	 * come first: no state or no entry is [NO_ASSESSMENT], IN_TRIAGE is [IN_TRIAGE].
	 */
	static List<AssessmentGap> gapsOf(List<Requirement> rows, AnalysisState state,
			VulnAnalysisData.AnalysisHistory e, boolean kev) {
		if (null == state || null == e) return List.of(AssessmentGap.NO_ASSESSMENT);
		if (AnalysisState.IN_TRIAGE == state) return List.of(AssessmentGap.IN_TRIAGE);
		Set<AssessmentGap> gaps = EnumSet.noneOf(AssessmentGap.class);
		for (Requirement r : rows) {
			if (!r.states().contains(state) || (r.kevOnly() && !kev)) continue;
			if (null != r.conclusion() && r.conclusion() != e.getResidualRiskAcceptability()) continue;
			if (r.anyOf().stream().noneMatch(f -> f.presentIn(e))) gaps.add(r.gap());
		}
		return List.copyOf(gaps);
	}

	/** The table as the JSON file the UI imports (FDAW-231 3.3): pretty-printed, LF line ends, one trailing LF. */
	static String json() {
		Map<String, Object> root = new LinkedHashMap<>();
		root.put("version", VERSION);
		root.put("fields", List.of(Field.values()).stream().map(Enum::name).toList());
		root.put("gaps", List.of(AssessmentGap.values()).stream().map(g -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("gap", g.name());
			m.put("label", AssessmentLabels.of(g));
			return m;
		}).toList());
		root.put("requirements", ROWS.stream().map(r -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("gap", r.gap().name());
			m.put("states", r.states().stream().map(Enum::name).toList());
			m.put("kevOnly", r.kevOnly());
			m.put("conclusion", null == r.conclusion() ? null : r.conclusion().name());
			m.put("anyOf", r.anyOf().stream().map(Enum::name).toList());
			return m;
		}).toList());
		DefaultPrettyPrinter printer = new DefaultPrettyPrinter()
				.withObjectIndenter(new DefaultIndenter("  ", "\n"));
		return JsonMapper.builder().build().writer().with(printer).writeValueAsString(root) + "\n";
	}
}
