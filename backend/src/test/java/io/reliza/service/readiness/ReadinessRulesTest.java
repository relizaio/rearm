/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.BuildCheck;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ComponentData.DeviceSupportWindow;
import io.reliza.model.ComponentData.MedicalProfile;
import io.reliza.model.ReleaseData;
import io.reliza.service.readiness.rules.CoverSummaryRule;
import io.reliza.service.readiness.rules.DeviceDatesRule;
import io.reliza.service.readiness.rules.OptionalPartsOffRule;
import io.reliza.service.readiness.rules.VendoredUndescribedRule;

/** FDAW-16 row 4: rows 11 to 14 of 3.5, whole rows, every case of their tables. */
class ReadinessRulesTest {

	static final String TEXT_M_TAIL = " be described in ReARM (for example a file or data entry, or an entry without a"
			+ " usable name); correct the SBOM uploaded to the release, or to the component release that carries the entry";

	static String textD(int d) {
		return 1 == d ? "1 component without an identifier is not described"
				: d + " components without an identifier are not described";
	}

	static String textM(int m) {
		return (1 == m ? "1 component without an identifier cannot" : m + " components without an identifier cannot")
				+ TEXT_M_TAIL;
	}

	static ReadinessRow evaluated(ReadinessRule rule, ReadinessContext ctx) {
		return new ReadinessService(withReplaced(rule)).evaluate(ctx).rows().stream()
				.filter(r -> r.rule().equals(rule.id())).findFirst().orElseThrow();
	}

	/** The fourteen rules, so that the service evaluates {@code rule} and turns a throw into its error row. */
	static List<ReadinessRule> withReplaced(ReadinessRule rule) {
		return ReadinessFixtures.rules().stream().map(r -> r.id().equals(rule.id()) ? rule : r).toList();
	}

	// ------------------------------------------------------------------ row 11

	static ReadinessContext counts(Integer u, Integer c) {
		BuildCheck p = ReadinessFixtures.passingCheck(null);
		return new ReadinessContext(new ReleaseData(), component(ComponentType.COMPONENT), null,
				new BuildCheck(p.checkerVersion(), p.profile(), p.ranAt(), p.verdict(), p.score(), p.checks(), u, c, null, p.inferredDependencyLinks()),
				0, ReadinessFixtures.noFindings(null));
	}

	static ReadinessRow vendored(ReadinessOutcome outcome, int count, String text, String verb) {
		return new ReadinessRow("VENDORED_UNDESCRIBED", ReadinessSeverity.MUST_FIX, outcome, count, null, text, verb,
				List.of(), false);
	}

	static ReadinessRow row11(Integer u, Integer c) {
		return evaluated(new VendoredUndescribedRule(), counts(u, c));
	}

	@Test
	void row11NullCountsAreTheErrorRow() {
		ReadinessRow error = vendored(ReadinessOutcome.ERROR, 0, ReadinessService.ERROR_TEXT, null);
		assertEquals(error, row11(null, 0));
		assertEquals(error, row11(0, null));
	}

	@Test
	void row11NothingUnidentifiedPasses() {
		assertEquals(vendored(ReadinessOutcome.PASS, 0, "Vendored code described: Pass", null), row11(0, 0));
	}

	@Test
	void row11AllDescribable() {
		assertEquals(vendored(ReadinessOutcome.FAIL, 2, textD(2), "DESCRIBE_VENDORED"), row11(2, 2));
		assertEquals(vendored(ReadinessOutcome.FAIL, 1, "1 component without an identifier is not described",
				"DESCRIBE_VENDORED"), row11(1, 1));
	}

	@Test
	void row11SomeDescribable() {
		assertEquals(vendored(ReadinessOutcome.FAIL, 2, textD(1) + "; " + textM(1), "DESCRIBE_VENDORED"), row11(2, 1));
	}

	@Test
	void row11NoneDescribableHasNoVerb() {
		assertEquals(vendored(ReadinessOutcome.FAIL, 1, "1 component without an identifier cannot be described in ReARM"
				+ " (for example a file or data entry, or an entry without a usable name); correct the SBOM uploaded to"
				+ " the release, or to the component release that carries the entry", null), row11(1, 0));
		assertEquals(vendored(ReadinessOutcome.FAIL, 3, textM(3), null), row11(3, 0));
	}

	@Test
	void row11MoreDescribableThanUnidentified() {
		assertEquals(vendored(ReadinessOutcome.FAIL, 1, textD(1), "DESCRIBE_VENDORED"), row11(1, 3));
	}

	// ------------------------------------------------------------------ row 12

	static ReadinessContext narratives(String own, String org) {
		ReleaseData rd = new ReleaseData();
		rd.setFdaAssessmentNarrative(own);
		return new ReadinessContext(rd, component(ComponentType.COMPONENT), org, ReadinessFixtures.passingCheck(null), 0,
				ReadinessFixtures.noFindings(null));
	}

	static ReadinessRow cover(ReadinessOutcome outcome, int count, String text, String verb) {
		return new ReadinessRow("COVER_SUMMARY", ReadinessSeverity.MUST_FIX, outcome, count, null, text, verb, List.of(),
				false);
	}

	@Test
	void row12() {
		ReadinessRow unchanged = cover(ReadinessOutcome.FAIL, 1,
				"Cover summary is the organization default, unchanged; write one for this release", "EDIT_COVER_SUMMARY");
		assertEquals(unchanged, evaluated(new CoverSummaryRule(), narratives(" Text ", "Text")));
		assertEquals(unchanged, evaluated(new CoverSummaryRule(), narratives(null, "Text")));
		assertEquals(cover(ReadinessOutcome.FAIL, 1, "Cover summary is missing", "EDIT_COVER_SUMMARY"),
				evaluated(new CoverSummaryRule(), narratives("  ", " ")));
		assertEquals(cover(ReadinessOutcome.PASS, 0, "Cover summary: Pass", null),
				evaluated(new CoverSummaryRule(), narratives("Mine", "Text")));
		// FDAW-126: an own text passes without an organization default, and one that differs only by case differs
		assertEquals(cover(ReadinessOutcome.PASS, 0, "Cover summary: Pass", null),
				evaluated(new CoverSummaryRule(), narratives("Mine", null)));
		assertEquals(cover(ReadinessOutcome.PASS, 0, "Cover summary: Pass", null),
				evaluated(new CoverSummaryRule(), narratives("text", "Text")));
		// FDAW-126: white space is Java's (strip), so U+3000 at either end is removed, on both sides
		assertEquals(unchanged, evaluated(new CoverSummaryRule(), narratives("\u3000Text\u3000", "Text")));
		assertEquals(unchanged, evaluated(new CoverSummaryRule(), narratives("Text", "\u3000Text\u3000")));
	}

	// ------------------------------------------------------------------ row 13

	static ComponentData component(ComponentType type) {
		ComponentData cd = new ComponentData();
		cd.setType(type);
		return cd;
	}

	static ComponentData device(LocalDate eos, LocalDate eol, boolean window) {
		ComponentData cd = component(ComponentType.PRODUCT);
		MedicalProfile mp = new MedicalProfile();
		if (window) {
			DeviceSupportWindow w = new DeviceSupportWindow();
			w.setEos(eos);
			w.setEol(eol);
			mp.setDeviceSupportWindow(w);
		}
		cd.setMedicalProfile(mp);
		return cd;
	}

	static ReadinessRow row13(ComponentData cd) {
		return evaluated(new DeviceDatesRule(),
				new ReadinessContext(new ReleaseData(), cd, null, ReadinessFixtures.passingCheck(null), 0,
						ReadinessFixtures.noFindings(null)));
	}

	@Test
	void row13() {
		LocalDate eos = LocalDate.of(2032, 1, 1);
		LocalDate eol = LocalDate.of(2030, 1, 1);
		ReadinessRow fail = new ReadinessRow("DEVICE_DATES", ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 1, null,
				"Device end-of-support and end-of-life dates are not both declared", null, List.of(), false);
		assertEquals(fail, row13(device(eos, eol, false)));
		assertEquals(fail, row13(device(null, eol, true)));
		assertEquals(fail, row13(device(eos, null, true)));
		assertEquals(new ReadinessRow("DEVICE_DATES", ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
				"Device support dates: Pass", null, List.of(), false), row13(device(eos, eol, true)));
	}

	// ------------------------------------------------------------------ row 14

	static ReadinessRow row14(ComponentType type, int off) {
		return evaluated(new OptionalPartsOffRule(), new ReadinessContext(new ReleaseData(), component(type), null,
				ReadinessFixtures.passingCheck(null), off, ReadinessFixtures.noFindings(null)));
	}

	static ReadinessRow optional(ReadinessOutcome outcome, int count, String text) {
		return new ReadinessRow("OPTIONAL_PARTS_OFF", ReadinessSeverity.REVIEW, outcome, count, null, text, null,
				List.of(), false);
	}

	@Test
	void row14() {
		assertEquals(optional(ReadinessOutcome.FAIL, 2, "2 optional parts are not in this package"),
				row14(ComponentType.PRODUCT, 2));
		assertEquals(optional(ReadinessOutcome.FAIL, 1, "1 optional part is not in this package"),
				row14(ComponentType.PRODUCT, 1));
		assertEquals(optional(ReadinessOutcome.PASS, 0, "Optional parts: Pass"), row14(ComponentType.PRODUCT, 0));
		assertEquals(optional(ReadinessOutcome.PASS, 0, "Optional parts: Pass"), row14(ComponentType.COMPONENT, 2));
	}

	static final List<ReadinessItem> OFF_ITEMS = List.of(
			new ReadinessItem("DEVICE_SUPPORT_STATEMENT", "Device support statement", "excluded by the package settings"),
			new ReadinessItem("RAW_ARTIFACTS", "Raw artifacts", "no inventory artifact of the selected types"));

	static ReadinessRow row14(ComponentType type, List<ReadinessItem> items) {
		return evaluated(new OptionalPartsOffRule(), new ReadinessContext(new ReleaseData(), component(type), null,
				ReadinessFixtures.passingCheck(null), items.size(), ReadinessFixtures.noFindings(null), List.of(),
				items));
	}

	/** FDAW-172 T-2: the FAIL row lists the context's items, uncut; the PASS and COMPONENT rows list none. */
	@Test
	void row14ListsTheOptionalPartsOff() {
		assertEquals(new ReadinessRow("OPTIONAL_PARTS_OFF", ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 2, null,
				"2 optional parts are not in this package", null, OFF_ITEMS, false),
				row14(ComponentType.PRODUCT, OFF_ITEMS));
		assertEquals(optional(ReadinessOutcome.PASS, 0, "Optional parts: Pass"),
				row14(ComponentType.COMPONENT, OFF_ITEMS));
		// the 6-argument context still gives the old row, with no items
		assertEquals(List.of(), row14(ComponentType.PRODUCT, 2).items());
		assertEquals(false, row14(ComponentType.PRODUCT, OFF_ITEMS).itemsTruncated());
	}

	@Test
	void contextItemsNullReadAsNoneAndAreCopied() {
		ReadinessContext ctx = new ReadinessContext(new ReleaseData(), component(ComponentType.PRODUCT), null,
				ReadinessFixtures.passingCheck(null), 0, ReadinessFixtures.noFindings(null), List.of(), null);
		assertEquals(List.of(), ctx.optionalPartsOffItems());
		List<ReadinessItem> items = new ArrayList<>(OFF_ITEMS);
		ReadinessContext copied = new ReadinessContext(new ReleaseData(), component(ComponentType.PRODUCT), null,
				ReadinessFixtures.passingCheck(null), 2, ReadinessFixtures.noFindings(null), List.of(), items);
		items.clear();
		assertEquals(OFF_ITEMS, copied.optionalPartsOffItems());
	}
}
