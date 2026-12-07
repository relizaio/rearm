/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.List;

import io.reliza.model.BuildCheck;
import io.reliza.model.EngineCheck;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessSeverity;

/**
 * Rows 1 to 10 of FDAW-16 3.5: one REQUIRED check of the engine's fda-premarket profile, read from the build's check
 * by its engine id. MUST_FIX; the verb (null for none) only when the outcome is not PASS. An absent check, an absent
 * id or a status other than PASS, FAIL and NOT_ASSESSED throws, which the service answers with its error row.
 *
 * <p>FDAW-161 3.1: a PASS with no component meeting the check ({@code passed == 0}) is a REVIEW row, outcome FAIL,
 * whatever the row: the engine passed the check on justifications alone. FDA accepts a justified missing element,
 * so the row does not refuse Finalize, but it is never a pass. The rule's severity stays MUST_FIX, because a FAIL
 * still blocks; the gate reads the row's severity.
 *
 * <p>FDAW-160 3.5: a PASS of the dependency relationship check ({@link #RELATIONSHIP_ENGINE_ID}) on an SBOM in which
 * ReARM linked components no dependency entry named ({@link BuildCheck#inferredDependencyLinks()} above 0) is a
 * REVIEW row, outcome FAIL, with no verb: the SBOM states the gap and the missing-information document names the
 * node, and no ReARM action fixes it. The rule's severity stays MUST_FIX, because a FAIL still blocks.
 *
 * <p>FDAW-159 3.9: on that REVIEW branch the hash row ({@link #HASH_ENGINE_ID}) says what is missing in its own
 * words, {@code <label>: 0 of <total> components have a hash, <j> justified; this check rests on justifications
 * only}; severity, outcome, count, justified and verb stay FDAW-161's, and the other nine rows keep {@code met}.
 */
public record EngineCheckRule(String id, String engineId, String label, String verb, int order)
		implements ReadinessRule {

	/** The engine's check statuses this rule reads; any other status throws. */
	public static final String PASS = "PASS";
	public static final String FAIL = "FAIL";
	public static final String NOT_ASSESSED = "NOT_ASSESSED";
	public static final String ERROR = "ERROR";

	/** The end of the text of a PASS row with nothing met and something justified (FDAW-161 3.1). */
	public static final String REVIEW_JUSTIFIED_ONLY = "; this check rests on justifications only";
	/** The end of the text of a PASS row with nothing to check, a status the engine never reports (FDAW-161 3.1). */
	public static final String REVIEW_NOTHING_TO_CHECK = ": nothing on this SBOM to check";
	/** The engine id of the component hash check, whose REVIEW row has its own text (FDAW-159 3.9). */
	public static final String HASH_ENGINE_ID = "fda.baseline.component-hash";
	/** The engine id of the dependency relationship check (FDAW-160 3.5). */
	public static final String RELATIONSHIP_ENGINE_ID = "fda.baseline.relationship";
	/** The end of the relationship REVIEW row's text (FDAW-160 3.5). */
	public static final String REVIEW_INFERRED_LINKS = "; see the missing-information document";

	@Override
	public ReadinessSeverity severity() {
		return ReadinessSeverity.MUST_FIX;
	}

	@Override
	public ReadinessRow evaluate(ReadinessContext ctx) {
		BuildCheck check = ctx.check();
		if (null == check || null == check.checks()) throw new IllegalStateException("the build has no check");
		EngineCheck c = check.checks().stream().filter(e -> engineId.equals(e.id())).findFirst()
				.orElseThrow(() -> new IllegalStateException("the check holds no " + engineId));
		int j = c.justified();
		int n = Math.max(0, c.total() - c.passed() - j);
		if (PASS.equals(c.status()) && 0 == c.passed()) return reviewRow(c.total(), j);
		Integer links = check.inferredDependencyLinks();
		if (PASS.equals(c.status()) && RELATIONSHIP_ENGINE_ID.equals(engineId) && null != links && links > 0) {
			return new ReadinessRow(id, ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, links, 0 == j ? null : j,
					inferredLinksText(label, links), null, List.of(), false);
		}
		return switch (null == c.status() ? "" : c.status()) {
			case PASS -> row(ReadinessOutcome.PASS, 0, 0 == j ? null : j,
					0 == j ? label + ": Pass" : label + ": Pass - " + j + " justified");
			case FAIL -> row(ReadinessOutcome.FAIL, n, 0 == j ? null : j,
					label + ": " + n + " of " + c.total() + " not met" + (0 == j ? "" : ", " + j + " justified"));
			case NOT_ASSESSED -> row(ReadinessOutcome.FAIL, 0, null, label + ": not assessed on this SBOM");
			default -> throw new IllegalStateException("the engine check " + engineId + " has the status " + c.status());
		};
	}

	/**
	 * FDAW-161 3.1: the engine passed the check while no component meets it. With {@code total > 0} the row counts
	 * the total and carries the rule's verb; with {@code total == 0} (never reported by the engine, a defensive
	 * default) it counts nothing and has no verb.
	 */
	private ReadinessRow reviewRow(int total, int j) {
		if (total <= 0) {
			return new ReadinessRow(id, ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 0, null,
					label + REVIEW_NOTHING_TO_CHECK, null, List.of(), false);
		}
		String what = HASH_ENGINE_ID.equals(engineId) ? " components have a hash" : " met";
		String text = label + ": 0 of " + total + what + (0 == j ? "" : ", " + j + " justified" + REVIEW_JUSTIFIED_ONLY);
		return new ReadinessRow(id, ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, total, 0 == j ? null : j, text,
				verb, List.of(), false);
	}

	/** The relationship REVIEW row's text for {@code n} inferred links (FDAW-160 3.5). */
	public static String inferredLinksText(String label, int n) {
		return label + ": " + n + (1 == n ? " component had" : " components had") + " no declared dependency"
				+ " relationship and ReARM listed them as dependencies of the node that holds them, so the dependency"
				+ " structure below that node is not determined" + REVIEW_INFERRED_LINKS;
	}

	private ReadinessRow row(ReadinessOutcome outcome, int count, Integer justified, String text) {
		return new ReadinessRow(id, ReadinessSeverity.MUST_FIX, outcome, count, justified, text,
				ReadinessOutcome.PASS == outcome ? null : verb, List.of(), false);
	}
}
