/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.tea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.common.Utils.RootComponentMergeMode;
import io.reliza.common.Utils.StripBom;
import io.reliza.model.Rebom.BomHash;
import io.reliza.model.Rebom.MissingSbomComponent;
import io.reliza.model.Rebom.MissingSbomMode;
import io.reliza.model.Rebom.MissingSbomReason;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.Rebom.ReleaseNodeFacts;
import io.reliza.service.RebomService.BomStructureType;

/**
 * FDAW-19 row 9 (FDAW-45 3.2, F-8): the three keep switches of {@link RebomOptions} ride every copy,
 * {@code withKeepPasses} changes only them, each switch stays apart from the other two, and the shapes
 * from before them (the 27-argument constructor and the delegating ones) mean that every pass runs and
 * serialise no keep key.
 */
class RebomOptionsKeepPassesTest {

	private static final List<String> KEEP_KEYS = List.of("keepExcludedScope", "keepPersonalData", "keepLocalPaths");
	private static final MissingSbomComponent MISSING = new MissingSbomComponent("r", "httpd", "2.4.68", "container",
			"Example Org", "Example Org", null, null, null, null, MissingSbomReason.NO_SBOM_ARTIFACT);
	private static final ReleaseNodeFacts FACTS = new ReleaseNodeFacts("Example Org",
			List.of(new BomHash("SHA-256", "ab")), "MIT", null);

	/** Every component other than the three keep switches set, so a copy that drops one shows. */
	private static RebomOptions everyOtherComponentSet() {
		return new RebomOptions("name", "group", "1.0.0", ArtifactBelongsTo.RELEASE, "hash", true, true, true, 20,
				List.of(MISSING), FACTS, List.of(UUID.randomUUID()), List.of(UUID.randomUUID()), "supplier",
				BomStructureType.HIERARCHICAL, "notes", StripBom.FALSE, "serial", "digest", "fileDigest", 42L,
				"application/json", "purl", RootComponentMergeMode.FLATTEN_UNDER_NEW_ROOT, "3", "0".repeat(64),
				MissingSbomMode.OMIT);
	}

	/** {@code o} with exactly the switch at {@code knob} TRUE (0 to 2), the other two null; -1 none. */
	private static RebomOptions keeping(RebomOptions o, int knob) {
		return o.withKeepPasses(0 == knob ? Boolean.TRUE : null, 1 == knob ? Boolean.TRUE : null,
				2 == knob ? Boolean.TRUE : null);
	}

	private static List<Boolean> keeps(RebomOptions o) {
		return Arrays.asList(o.keepExcludedScope(), o.keepPersonalData(), o.keepLocalPaths());
	}

	private static List<Boolean> expected(int knob) {
		return Arrays.asList(0 == knob ? Boolean.TRUE : null, 1 == knob ? Boolean.TRUE : null,
				2 == knob ? Boolean.TRUE : null);
	}

	/** The nine copies, each given the value the record already holds or a new one of its own. */
	private static final List<UnaryOperator<RebomOptions>> COPIES = List.of(
			o -> o.withBelongsTo(ArtifactBelongsTo.DELIVERABLE),
			o -> o.withMergeVersion(19),
			o -> o.withMissingSbomComponents(List.of(MISSING, MISSING)),
			o -> o.withReleaseNode(new ReleaseNodeFacts("Other", null, null, null)),
			o -> o.withReleaseRootIds(List.of(UUID.randomUUID())),
			o -> o.withAttachedRootIds(List.of(UUID.randomUUID())),
			o -> o.withSupplierName("other"),
			o -> o.withReleaseNodeFactsKey("1".repeat(64)),
			o -> o.withMissingSbomMode(MissingSbomMode.PLACEHOLDER));

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2 })
	void everyCopyKeepsTheOneSwitchSetAndLeavesTheOtherTwoNull(int knob) {
		RebomOptions set = keeping(everyOtherComponentSet(), knob);
		assertEquals(expected(knob), keeps(set));
		for (int i = 0; i < COPIES.size(); i++) {
			assertEquals(expected(knob), keeps(COPIES.get(i).apply(set)), "copy " + i);
		}
		assertEquals(expected(knob), keeps(keeping(keeping(set, (knob + 1) % 3), knob)), "withKeepPasses replaces all three");
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2 })
	void withKeepPassesChangesOnlyTheThree(int knob) {
		RebomOptions o = everyOtherComponentSet();
		RebomOptions k = keeping(o, knob);
		assertEquals(new RebomOptions(o.name(), o.group(), o.version(), o.belongsTo(), o.hash(), o.tldOnly(), o.ignoreDev(),
				o.excludeFileComponents(), 0 == knob ? Boolean.TRUE : null, 1 == knob ? Boolean.TRUE : null,
				2 == knob ? Boolean.TRUE : null, o.mergeVersion(), o.missingSbomComponents(), o.releaseNode(),
				o.releaseRootIds(), o.attachedRootIds(), o.supplierName(), o.structure(), o.notes(), o.stripBom(),
				o.serialNumber(), o.bomDigest(), o.originalFileDigest(), o.originalFileSize(), o.originalMediaType(),
				o.purl(), o.rootComponentMergeMode(), o.bomVersion(), o.releaseNodeFactsKey(), o.missingSbomMode()), k);
		assertEquals(o, k.withKeepPasses(null, null, null));
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2 })
	void theOneSwitchSetIsSerialisedAndTheOthersAreNot(int knob) throws Exception {
		String json = Utils.OM.writeValueAsString(keeping(everyOtherComponentSet(), knob));
		for (int k = 0; k < KEEP_KEYS.size(); k++) {
			assertEquals(k == knob, json.contains("\"" + KEEP_KEYS.get(k) + "\":true"), KEEP_KEYS.get(k) + " in " + json);
			if (k != knob) assertFalse(json.contains(KEEP_KEYS.get(k)), json);
		}
	}

	@Test
	void theShapesFromBeforeTheSwitchesRunEveryPassAndSerialiseNoKeepKey() throws Exception {
		RebomOptions o = everyOtherComponentSet();
		RebomOptions kept27 = new RebomOptions(o.name(), o.group(), o.version(), o.belongsTo(), o.hash(), o.tldOnly(),
				o.ignoreDev(), o.excludeFileComponents(), o.mergeVersion(), o.missingSbomComponents(), o.releaseNode(),
				o.releaseRootIds(), o.attachedRootIds(), o.supplierName(), o.structure(), o.notes(), o.stripBom(),
				o.serialNumber(), o.bomDigest(), o.originalFileDigest(), o.originalFileSize(), o.originalMediaType(), o.purl(),
				o.rootComponentMergeMode(), o.bomVersion(), o.releaseNodeFactsKey(), o.missingSbomMode());
		RebomOptions kept15 = new RebomOptions("name", "group", "1.0.0", ArtifactBelongsTo.RELEASE, "hash", true, true,
				true, BomStructureType.HIERARCHICAL, "notes", StripBom.FALSE, "serial", "digest", "purl",
				RootComponentMergeMode.FLATTEN_UNDER_NEW_ROOT);
		RebomOptions kept5 = new RebomOptions(ArtifactBelongsTo.RELEASE, false, false, null, BomStructureType.FLAT);
		assertEquals(o, kept27, "the 27-argument shape is the canonical one with the three null");
		for (RebomOptions r : List.of(kept27, kept15, kept5, new RebomOptions())) {
			assertEquals(Arrays.asList(null, null, null), keeps(r));
			String json = Utils.OM.writeValueAsString(r);
			for (String key : KEEP_KEYS) assertFalse(json.contains(key), key + " in " + json);
		}
	}

	@Test
	void aStoredRowReadsBackItsSwitches() throws Exception {
		RebomOptions o = keeping(new RebomOptions(ArtifactBelongsTo.RELEASE, false, false, null, BomStructureType.FLAT), 1);
		RebomOptions read = Utils.OM.readValue(Utils.OM.writeValueAsString(o), RebomOptions.class);
		assertNull(read.keepExcludedScope());
		assertTrue(read.keepPersonalData());
		assertNull(read.keepLocalPaths());
		assertEquals(o, read);
	}
}
