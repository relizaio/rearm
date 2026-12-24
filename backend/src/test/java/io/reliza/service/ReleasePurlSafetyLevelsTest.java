/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.model.IssuerClass;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyPackageState;
import io.reliza.service.ReleasePurlSafetyLevels.Level;
import io.reliza.service.ReleasePurlSafetyLevels.RowSafety;
import io.reliza.service.SafetyContextReleaseViewService.FullView;
import io.reliza.service.SafetyContextReleaseViewService.ReleaseView;
import io.reliza.service.SafetyContextReleaseViewService.SafetyViewIncompleteReason;
import io.reliza.service.SafetyContextReleaseViewService.ShownRow;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;
import io.reliza.service.SafetyContextViewPolicy.ViewRow;

/**
 * SAFE-70 U2 (REQ-7001, REQ-7002, REQ-7012): {@link ReleasePurlSafetyLevels} over a hand-made
 * {@link FullView}.
 */
class ReleasePurlSafetyLevelsTest {

	/** The pair of SAFE-56 b7: the SBOM form and the form the import stores differ by encoding. */
	static final String SBOM_FORM = "pkg:maven/org.example/lib@1.0+build.5";
	static final String LIB = "pkg:generic/acme/lib@1.0.0";
	static final String FW = "pkg:generic/acme/fw@1.0.0";

	final List<ShownRow> rows = new ArrayList<>();
	final Map<String, SafetyPackageState> states = new HashMap<>();
	List<SafetyViewIncompleteReason> reasons = List.of();

	static ReleaseData release() {
		ReleaseData rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		return rd;
	}

	void row(String purl, String scheme, String normalized, String raw, Integer rank, IssuerClass issuer,
			boolean carried) {
		SafetyContextRecordData d = new SafetyContextRecordData();
		d.setUuid(UUID.randomUUID());
		d.setComponentPurl(purl);
		d.setSchemeKey(scheme);
		d.setLevelNormalized(normalized);
		d.setLevelRaw(raw);
		d.setLevelRank(rank);
		d.setIssuerClassEffective(issuer);
		AppliedLevel level = new AppliedLevel(d, null, carried, carried ? purl.replace("1.0.0", "1.1.0") : null);
		rows.add(new ShownRow(new ViewRow(release(), "c", level), SafetyContextService.canonicalOrSelf(purl)));
	}

	void row(String purl, String scheme, String level, int rank) {
		row(purl, scheme, level, level, rank, IssuerClass.SELF, false);
	}

	ReleasePurlSafetyLevels index(Set<String> pending) {
		ReleaseView view = new ReleaseView(UUID.randomUUID(), false, List.of(), 0, List.of(), 1, 1, 0, 0, 0, 0,
			reasons, null, null, null, null, null);
		return ReleasePurlSafetyLevels.of(new FullView(view, List.copyOf(rows), List.of(), Map.copyOf(states)), pending);
	}

	@Test
	void aRecordStoredInTheImportFormIsFoundFromTheSbomForm() {
		String stored = Utils.canonicalizePurl(SBOM_FORM);
		assertNotNull(stored);
		assertNotEquals(SBOM_FORM, stored, "precondition: the two forms differ");
		row(stored, "IEC-62304", "Class B", 1);
		states.put(stored, SafetyPackageState.DECLARED);
		RowSafety rs = index(Set.of()).forPurl(SBOM_FORM);
		assertEquals(SafetyPackageState.DECLARED, rs.state());
		assertEquals(List.of(new Level("IEC-62304", "Class B", 1, IssuerClass.SELF)), rs.levels());
	}

	@Test
	void theSameLevelFromTwoConstituentsIsOneEntry() {
		row(LIB, "IEC-62304", "Class B", 1);
		row(LIB, "IEC-62304", "Class B", 1);
		assertEquals(1, index(Set.of()).forPurl(LIB).levels().size());
	}

	@Test
	void aCarriedRowGivesNoEntry() {
		row(LIB, "IEC-62304", "Class B", "Class B", 1, IssuerClass.SELF, true);
		RowSafety rs = index(Set.of()).forPurl(LIB);
		assertEquals(List.of(), rs.levels());
		assertEquals(List.of(), index(Set.of()).forPurl(LIB.replace("1.0.0", "1.1.0")).levels(), "nor at the shown purl");
	}

	@Test
	void levelsAreOrderedBySchemeThenRankDescendingThenLevelThenIssuer() {
		row(LIB, "ISO-26262", "ASIL A", 1);
		row(LIB, "IEC-62304", "Class A", 0);
		row(LIB, "IEC-62304", "Class C", 2);
		row(LIB, "IEC-61508", "SIL 1", 1);
		row(LIB, "IEC-61508", "SIL 3", 3);
		row(LIB, "IEC-61508", "SIL 3", "SIL 3", 3, IssuerClass.VENDOR, false);
		row(LIB, null, "free", "free", null, null, false);
		List<Level> levels = index(Set.of()).forPurl(LIB).levels();
		assertEquals(List.of(
			new Level(null, "free", null, null),
			new Level("IEC-61508", "SIL 3", 3, IssuerClass.SELF),
			new Level("IEC-61508", "SIL 3", 3, IssuerClass.VENDOR),
			new Level("IEC-61508", "SIL 1", 1, IssuerClass.SELF),
			new Level("IEC-62304", "Class C", 2, IssuerClass.SELF),
			new Level("IEC-62304", "Class A", 0, IssuerClass.SELF),
			new Level("ISO-26262", "ASIL A", 1, IssuerClass.SELF)), levels);
	}

	@Test
	void anUnrankedLevelSortsAfterTheRankedOnesOfItsScheme() {
		row(LIB, "IEC-62304", "Class B", 1);
		row(LIB, "IEC-62304", "custom", "custom", null, IssuerClass.SELF, false);
		assertEquals(List.of("Class B", "custom"),
			index(Set.of()).forPurl(LIB).levels().stream().map(Level::level).toList());
	}

	@Test
	void theLevelFallsBackToTheRawLevel() {
		row(LIB, "IEC-62304", null, "Klasse B", 1, IssuerClass.THIRD_PARTY, false);
		assertEquals(List.of(new Level("IEC-62304", "Klasse B", 1, IssuerClass.THIRD_PARTY)),
			index(Set.of()).forPurl(LIB).levels());
	}

	@Test
	void aPendingPurlWithNoLevelIsPendingWithItsState() {
		states.put(FW, SafetyPackageState.UNDECLARED);
		RowSafety rs = index(Set.of(FW)).forPurl(FW);
		assertEquals(List.of(), rs.levels());
		assertTrue(rs.pending());
		assertEquals(SafetyPackageState.UNDECLARED, rs.state(), "pending does not declare");
		String stored = Utils.canonicalizePurl(SBOM_FORM);
		assertTrue(index(Set.of(stored)).forPurl(SBOM_FORM).pending(), "pending in the import form");
		assertFalse(index(Set.of(FW)).forPurl(LIB).pending());
	}

	/**
	 * SAFE-70 d4 M-34: pending must accumulate over both forms of the purl ({@code pending |=}), not be
	 * reassigned from the last form checked ({@code pending =}). {@code forms(purl)} visits the raw form
	 * before the canonical form; marking the raw form pending and nothing else must still read as
	 * pending, even though the later, canonical-form check alone would say otherwise.
	 */
	@Test
	void pendingInTheRawFormIsNotClearedByCheckingTheCanonicalFormAfterIt() {
		String stored = Utils.canonicalizePurl(SBOM_FORM);
		assertNotEquals(SBOM_FORM, stored, "precondition: the two forms differ");
		// index(Set.of(SBOM_FORM)) would expand through of()'s own forms() call and mark both forms
		// pending, hiding the accumulation bug; set the field directly so only the raw form is pending
		// and the canonical form (checked second) is not.
		ReleasePurlSafetyLevels idx = index(Set.of());
		ReflectionTestUtils.setField(idx, "pendingPurls", Set.of(SBOM_FORM));
		assertTrue(idx.forPurl(SBOM_FORM).pending(),
			"pending under the raw form must not be lost when the later canonical-form check comes up false");
	}

	@Test
	void nullAndBlankPurlsAreNotCounted() {
		row(LIB, "IEC-62304", "Class B", 1);
		states.put(LIB, SafetyPackageState.DECLARED);
		ReleasePurlSafetyLevels idx = index(Set.of(LIB));
		for (String p : new String[] {null, "", "  "}) {
			RowSafety rs = idx.forPurl(p);
			assertEquals(SafetyPackageState.NOT_COUNTED, rs.state());
			assertEquals(List.of(), rs.levels());
			assertFalse(rs.pending());
		}
	}

	@Test
	void theStateComesFromThePackageStatesNotFromTheLevels() {
		row(LIB, "IEC-62304", "Class B", 1);
		states.put(LIB, SafetyPackageState.UNDECLARED);
		RowSafety rs = index(Set.of()).forPurl(LIB);
		assertEquals(SafetyPackageState.UNDECLARED, rs.state());
		assertEquals(1, rs.levels().size(), "a level listed beside an undeclared state");
	}

	@Test
	void aKeyAbsentFromThePackageStatesIsNotCountedWithWhateverLevelsMatch() {
		row(LIB, "IEC-62304", "Class B", 1);
		RowSafety rs = index(Set.of()).forPurl(LIB);
		assertEquals(SafetyPackageState.NOT_COUNTED, rs.state());
		assertEquals(1, rs.levels().size());
		assertEquals(SafetyPackageState.NOT_COUNTED, index(Set.of()).forPurl(FW).state());
	}

	@Test
	void theStateIsReadUnderTheCanonicalForm() {
		String stored = Utils.canonicalizePurl(SBOM_FORM);
		states.put(stored, SafetyPackageState.UNDECLARED);
		assertEquals(SafetyPackageState.UNDECLARED, index(Set.of()).forPurl(SBOM_FORM).state());
	}

	@Test
	void theIncompleteReasonsAreTheViews() {
		reasons = List.of(SafetyViewIncompleteReason.HIDDEN_RELEASES, SafetyViewIncompleteReason.READ_CAP);
		assertEquals(reasons, index(Set.of()).incompleteReasons());
	}
}
