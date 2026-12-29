/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.SafetyPackageState;
import io.reliza.service.SafetyContextService.ReleaseLevels;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;

/**
 * SAFE-70 U4 (d15): {@link SafetyContextReleaseViewService#stronger} over all nine pairs, and
 * {@link SafetyContextReleaseViewService#statePackages} for one constituent.
 */
class SafetyContextReleaseViewStrongerTest {

	static final SafetyPackageState D = SafetyPackageState.DECLARED;
	static final SafetyPackageState U = SafetyPackageState.UNDECLARED;
	static final SafetyPackageState N = SafetyPackageState.NOT_COUNTED;

	@Test
	void undeclaredBeatsNotCountedBeatsDeclaredInEitherOrder() {
		SafetyPackageState[][] expected = {
			// b:  D  U  N       a:
			{D, U, N}, // D
			{U, U, U}, // U
			{N, U, N}, // N
		};
		SafetyPackageState[] values = {D, U, N};
		for (int i = 0; i < 3; i++) {
			for (int j = 0; j < 3; j++) {
				assertEquals(expected[i][j], SafetyContextReleaseViewService.stronger(values[i], values[j]),
					values[i] + " + " + values[j]);
				assertEquals(SafetyContextReleaseViewService.stronger(values[i], values[j]),
					SafetyContextReleaseViewService.stronger(values[j], values[i]), "order " + values[i] + values[j]);
			}
		}
		assertEquals(3, SafetyPackageState.values().length, "a new state needs a row here");
	}

	static AppliedLevel level(String purl, RecordStatus status, boolean carried) {
		SafetyContextRecordData d = new SafetyContextRecordData();
		d.setUuid(UUID.randomUUID());
		d.setComponentPurl(purl);
		d.setStatus(status);
		return new AppliedLevel(d, null, carried, carried ? purl : null);
	}

	/** One constituent's levels over its inventory {@code purls}, without an inventory org or artifacts. */
	static ReleaseLevels constituent(List<AppliedLevel> levels, boolean readCapReached, Set<String> purls) {
		return new ReleaseLevels(levels, readCapReached, false, 0, purls, null, Set.of());
	}

	@Test
	void oneConstituentsVerdictsFollowTheCountsCoverTest() {
		String a = "pkg:generic/acme/a@1.0.0";
		String b = "pkg:generic/acme/b@1.0.0";
		String c = "pkg:generic/acme/c@1.0.0";
		String d = "pkg:generic/acme/d@1.0.0";
		List<AppliedLevel> levels = List.of(level(a, RecordStatus.ACTIVE, false), level(b, RecordStatus.ACTIVE, true),
			level(c, RecordStatus.SUPERSEDED, false));
		Map<String, SafetyPackageState> below = new HashMap<>();
		SafetyContextReleaseViewService.statePackages(constituent(levels, false, Set.of(a, b, c, d)), below);
		assertEquals(Map.of(a, D, b, U, c, U, d, U), below, "carried and superseded rows cover nothing");
		Map<String, SafetyPackageState> capped = new HashMap<>();
		SafetyContextReleaseViewService.statePackages(constituent(levels, true, Set.of(a, b)), capped);
		assertEquals(Map.of(a, D, b, N), capped, "a capped read does not judge what it does not cover");
		SafetyContextReleaseViewService.statePackages(constituent(List.of(), false, Set.of(a)), capped);
		assertEquals(U, capped.get(a), "a second holder that does not cover it");
	}

	/**
	 * SAFE-70 d15 M-4: the cover test matches either the purl's stored form or its canonical form (the
	 * SAFE-56 b7 encoding pair), not only an exact string match against the inventory purl.
	 */
	@Test
	void aLevelStoredInTheCanonicalFormStillCoversTheSbomForm() {
		String sbomForm = "pkg:maven/org.example/lib@1.0+build.5";
		String stored = Utils.canonicalizePurl(sbomForm);
		assertNotEquals(sbomForm, stored, "precondition: the two forms differ");
		Map<String, SafetyPackageState> below = new HashMap<>();
		SafetyContextReleaseViewService.statePackages(
			constituent(List.of(level(stored, RecordStatus.ACTIVE, false)), false, Set.of(sbomForm)),
			below);
		assertEquals(D, below.get(stored),
			"a level recorded in the canonical form covers the package's sbom form, not only an exact string match");
	}

	/**
	 * SAFE-70 d15 M-6: {@code states.merge(key, verdict, ::stronger)} must combine a package's verdicts
	 * across holders rather than let a later holder overwrite an earlier one in place. An undeclared
	 * holder beats a later declaring holder (UNDECLARED always wins in {@link
	 * SafetyContextReleaseViewService#stronger}), which a plain {@code Map.put} would get backwards.
	 */
	@Test
	void anUndeclaredHolderBeatsALaterDeclaringHolder() {
		String a = "pkg:generic/acme/a@1.0.0";
		Map<String, SafetyPackageState> states = new HashMap<>();
		SafetyContextReleaseViewService.statePackages(constituent(List.of(), false, Set.of(a)), states);
		assertEquals(U, states.get(a), "precondition: the first holder does not cover it");
		SafetyContextReleaseViewService.statePackages(
			constituent(List.of(level(a, RecordStatus.ACTIVE, false)), false, Set.of(a)), states);
		assertEquals(U, states.get(a),
			"a later holder that declares the package must not overwrite the earlier UNDECLARED verdict");
	}
}
