/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/**
 * The shared readiness core (FDAW-16 3.2): evaluates every rule in its order over a context of plain data and
 * writes nothing. A rule that throws is logged and answers the ERROR row, never dropped and never a PASS. The
 * required rules (fourteen of FDAW-16, three of FDAW-17, one of FDAW-161, one of FDAW-165, one of FDAW-224, one of FDAW-227) are written here as literals; a missing or doubled rule id
 * fails the start.
 */
@Slf4j
@Service
public class ReadinessService {

	/**
	 * The number of the published readiness rule list (FDAW-75 3.4, FDAW-126): the same number means the same rules.
	 * Raised by one, with a pin line in ReadinessRuleListTest (ReARM Pro), by the change that alters the list or what a
	 * rule decides on some draft; not for a refactoring or a changed message.
	 */
	public static final String RULE_SET_VERSION = "11";

	/** The text of a rule that could not be evaluated; the exception's message goes to the log only. */
	public static final String ERROR_TEXT = "This check could not be completed";

	/**
	 * The rules the gate requires a row of, in the order of FDAW-16 3.5, then FDAW-17 3.5 item 1; FDAW-161 3.5 puts
	 * its support claim row after the end-of-support row; FDAW-165 3.2 appends the organization-wide assessment row,
	 * so the earlier rows keep their numbers; FDAW-224 appends the SBOM analysis row; FDAW-227 appends the uncontrolled risk row.
	 */
	public static final List<RequiredRule> REQUIRED_RULES = List.of(
			new RequiredRule("SBOM_AUTHOR", "SBOM author"),
			new RequiredRule("SBOM_TIMESTAMP", "SBOM timestamp"),
			new RequiredRule("SBOM_SUPPLIER", "Supplier name"),
			new RequiredRule("SBOM_COMPONENT_NAME", "Component name"),
			new RequiredRule("SBOM_VERSION", "Component version"),
			new RequiredRule("SBOM_HASH", "Component hash"),
			new RequiredRule("SBOM_IDENTIFIER", "Unique identifier"),
			new RequiredRule("SBOM_RELATIONSHIP", "Dependency relationships"),
			new RequiredRule("SUPPORT_LEVEL", "Level of support"),
			new RequiredRule("SUPPORT_END_DATE", "End-of-support date"),
			new RequiredRule("SUPPORT_CLAIM_CONFLICT", "Support claims agree"),
			new RequiredRule("VENDORED_UNDESCRIBED", "Vendored code described"),
			new RequiredRule("COVER_SUMMARY", "Cover summary"),
			new RequiredRule("DEVICE_DATES", "Device support dates"),
			new RequiredRule("OPTIONAL_PARTS_OFF", "Optional parts"),
			new RequiredRule("VULN_KEV_UNASSESSED", "Known exploited (KEV) findings are assessed"),
			new RequiredRule("VULN_FINDING_UNASSESSED", "Every finding has an assessment"),
			new RequiredRule("VULN_KEV_AFFECTS_DEVICE", "Known exploited (KEV) findings that affect the device"),
			new RequiredRule("VULN_ORG_SCOPED_UNCONFIRMED", "Organization-wide assessments confirmed for this release"),
			new RequiredRule("VULN_SBOM_NOT_ANALYSED", "Vulnerability scan ran on an SBOM of each release"),
			new RequiredRule("VULN_UNCONTROLLED", "Uncontrolled risks in this release"));

	/**
	 * The rules that read only the check of a release SBOM (FDAW-197 3.2): the ten engine rows and the vendored
	 * code row, in that order. A literal, not derived: a rule added later joins this list only by a design that
	 * says so.
	 */
	public static final List<String> RELEASE_SBOM_RULES = List.of("SBOM_AUTHOR", "SBOM_TIMESTAMP", "SBOM_SUPPLIER",
			"SBOM_COMPONENT_NAME", "SBOM_VERSION", "SBOM_HASH", "SBOM_IDENTIFIER", "SBOM_RELATIONSHIP", "SUPPORT_LEVEL",
			"SUPPORT_END_DATE", "VENDORED_UNDESCRIBED");

	private final List<ReadinessRule> rules;

	public ReadinessService(List<ReadinessRule> rules) {
		Set<String> ids = new HashSet<>();
		for (ReadinessRule r : rules) {
			if (!ids.add(r.id())) throw new IllegalStateException("Two readiness rules share the id " + r.id());
		}
		for (RequiredRule req : REQUIRED_RULES) {
			if (!ids.contains(req.id())) throw new IllegalStateException("No readiness rule has the id " + req.id());
		}
		this.rules = rules.stream().sorted(Comparator.comparingInt(ReadinessRule::order)).toList();
	}

	public ReadinessReport evaluate(ReadinessContext ctx) {
		return evaluate(ctx, rules.stream().map(ReadinessRule::id).toList());
	}

	/**
	 * The rules whose id is in {@code ruleIds}, in the rules' order (FDAW-197 3.2); a throwing rule answers the ERROR
	 * row as in {@link #evaluate(ReadinessContext)}. An id no rule has is a programming error and throws
	 * {@link IllegalArgumentException}.
	 */
	public ReadinessReport evaluate(ReadinessContext ctx, Collection<String> ruleIds) {
		Set<String> wanted = new HashSet<>(ruleIds);
		Set<String> known = new HashSet<>();
		for (ReadinessRule r : rules) known.add(r.id());
		for (String id : wanted) {
			if (!known.contains(id)) throw new IllegalArgumentException("No readiness rule has the id " + id);
		}
		List<ReadinessRow> rows = new ArrayList<>(wanted.size());
		for (ReadinessRule r : rules) {
			if (!wanted.contains(r.id())) continue;
			ReadinessRow row;
			try {
				row = r.evaluate(ctx);
			} catch (RuntimeException e) {
				log.error("Readiness rule {} could not be evaluated", r.id(), e);
				row = new ReadinessRow(r.id(), r.severity(), ReadinessOutcome.ERROR, 0, null, ERROR_TEXT, null,
						List.of(), false);
			}
			rows.add(row);
		}
		return new ReadinessReport(RULE_SET_VERSION, List.copyOf(rows));
	}
}
