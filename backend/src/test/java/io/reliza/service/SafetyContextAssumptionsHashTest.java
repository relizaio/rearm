/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.service.SafetyContextDocumentStatements.AssumptionIndex;
import io.reliza.service.SafetyContextDocumentStatements.Entry;
import io.reliza.service.SafetyContextDocumentStatements.Parsed;
import io.reliza.service.SafetyContextDocumentStatements.Walk;

/**
 * SAFE-54 architecture 4.1 u1-u9, u14, u16-u18: blueprint assumptions in the assertion hash, the
 * per-document bound on asset-assumption pairs and the lazy, memoised assumption digests. The
 * literal hashes are the specification (computed at rearm-saas 83a57257f for G0 and G7, and from
 * the formula of architecture 3.3 for the others). No Spring.
 */
class SafetyContextAssumptionsHashTest {

	static final String COMPONENT = "{\"refId\":\"comp-pump\",\"type\":\"firmware\",\"name\":\"comp-pump\",\"identifiers\":"
		+ "[{\"identities\":[{\"scheme\":\"purl\",\"value\":\"pkg:generic/acme/acme-pump-firmware@3.2.0\"}]}]}";
	static final String J = "{\"refId\":\"asset-pump\",\"name\":\"n\",\"componentRef\":\"comp-pump\",\"classification\":"
		+ "{\"safetyIntegrityLevels\":[{\"scheme\":\"IEC-62304\",\"level\":\"Class C\"}]}}";
	/** J without its refId member. */
	static final String J7 = "{\"name\":\"n\",\"componentRef\":\"comp-pump\",\"classification\":"
		+ "{\"safetyIntegrityLevels\":[{\"scheme\":\"IEC-62304\",\"level\":\"Class C\"}]}}";
	static final String A1 = "{\"refId\":\"as-1\",\"description\":\"The pump controller runs on a dedicated core\","
		+ "\"validity\":\"verified\",\"relatedAssets\":[\"asset-pump\"]}";
	static final String A1C = "{\"refId\":\"as-1\",\"description\":\"The pump controller runs on a shared core\","
		+ "\"validity\":\"verified\",\"relatedAssets\":[\"asset-pump\"]}";
	static final String A1D = "{\"refId\":\"as-1\",\"description\":\"The pump controller runs on a dedicated core\","
		+ "\"validity\":\"verified\",\"relatedAssets\":[\"asset-pump\",\"asset-pump\",null]}";
	static final String A2 = "{\"refId\":\"as-2\",\"description\":\"Operators are trained\",\"validity\":\"unverified\"}";
	static final String A3 = "{\"refId\":\"as-3\",\"description\":\"The display is read-only\",\"relatedAssets\":[\"asset-display\"]}";
	static final String A4 = "{\"refId\":\"as-4\",\"description\":\"Mains power is filtered\",\"relatedAssets\":[]}";

	static final String G0 = "441979a3c287b1d0aade0d708ed48275c211896daa62f8311c9929377a066afc";
	static final String G1 = "0fa6e08baa39b1fa60173595ad9daccef4a35a8c7873e6457ecff846f4c34298";
	static final String G2 = "726d7b0b546ed94d5d99a260fc42052b86f2fa1432eba5507a4045ba18978f3a";
	static final String G3 = "b9f43a9da10e55f19066727f7719aa3cb458e96d473716535f2acfb3e4fdf3bf";
	static final String G4 = "d06bba9ed0b6b6cebc17d40c81fe1f47566a660a4c717f5ae02e9fe1498584b5";
	static final String G5 = "ae9198e1d700538c3a11cc68d5b49b56c4e68326fba709e11d910a4c067eda39";
	static final String G6 = "569c113d9ce02a9b882b72deb43861a07f45b52f11c99b413d0b36cb5af74ac6";
	static final String G7 = "c5dc3fbbfe51c430dff98869121248051a4478a1084f1b64f80cab6cd25fbcd3";
	static final String G7B = "bc29d52303f7e045589e1767625876ac7ca2edb9557ae85a57f4ac5dd180db21";

	static final String LIMIT_REFUSAL = "Blueprint assumptions apply to too many assets (limit 100000 asset-assumption pairs)";

	/** F of architecture 4.1 with {@code asset}; {@code assumptionsMember} (e.g. {@code "assumptions":[...]}) follows the assets. */
	static String f(String asset, String assumptionsMember) {
		return "{\"specFormat\":\"CycloneDX\",\"specVersion\":\"2.0\",\"serialNumber\":\"urn:uuid:5d1c7a3e-2b4f-4c6a-9e8d-1f2a3b4c5d6e\","
			+ "\"version\":1,\"definitions\":{\"components\":[" + COMPONENT + "]},\"blueprints\":[{\"refId\":\"bp-1\",\"name\":\"bp\","
			+ "\"modelTypes\":[\"safety\"],\"assets\":[" + asset + "]" + (assumptionsMember == null ? "" : "," + assumptionsMember)
			+ "}]}";
	}

	/** F(assumptions) with asset J. */
	static String f(String... assumptions) {
		return f(J, "\"assumptions\":[" + String.join(",", assumptions) + "]");
	}

	static Parsed parsed(String json) {
		Parsed p = SafetyContextDocumentStatements.parse(json.getBytes(StandardCharsets.UTF_8));
		assertNull(p.refusal(), "fixture must parse");
		assertNotNull(p.doc());
		return p;
	}

	static Walk walk(String json) {
		Parsed p = parsed(json);
		return SafetyContextDocumentStatements.walk(p.doc(), p.root());
	}

	static Walk walk(String json, List<AssumptionIndex> built) {
		Parsed p = parsed(json);
		return SafetyContextDocumentStatements.walk(p.doc(), p.root(), built);
	}

	static Entry single(Walk w) {
		assertNull(w.refusal());
		assertEquals(1, w.entries().size());
		Entry e = w.entries().get(0);
		assertTrue(!e.isError(), "a statement, not an error");
		return e;
	}

	static String hashOf(String json) {
		return single(walk(json)).proto().getSourceAssertionHash();
	}

	/** One blueprint, components c1..cn and the given assets, plus {@code assumptions} after the assets. */
	static String twoComponentDoc(List<String> assets, List<String> assumptions) {
		String comps = "{\"refId\":\"c1\",\"type\":\"firmware\",\"name\":\"c1\",\"identifiers\":[{\"identities\":[{\"scheme\":"
			+ "\"purl\",\"value\":\"pkg:generic/acme/one@1.0.0\"}]}]},{\"refId\":\"c2\",\"type\":\"firmware\",\"name\":\"c2\","
			+ "\"identifiers\":[{\"identities\":[{\"scheme\":\"purl\",\"value\":\"pkg:generic/acme/two@1.0.0\"}]}]}";
		return "{\"specFormat\":\"CycloneDX\",\"specVersion\":\"2.0\",\"version\":1,\"definitions\":{\"components\":[" + comps
			+ "]},\"blueprints\":[{\"refId\":\"bp-1\",\"name\":\"bp\",\"modelTypes\":[\"safety\"],\"assets\":["
			+ String.join(",", assets) + "],\"assumptions\":[" + String.join(",", assumptions) + "]}]}";
	}

	static String levelAsset(String refId, String componentRef) {
		return "{\"refId\":\"" + refId + "\",\"name\":\"n\",\"componentRef\":\"" + componentRef + "\",\"classification\":"
			+ "{\"safetyIntegrityLevels\":[{\"scheme\":\"IEC-62304\",\"level\":\"Class C\"}]}}";
	}

	/** u1: a document without assumptions keeps the hash main 83a57257f computes. */
	@Test
	void u1_noAssumptionsKeepsTheOldHash() {
		Entry e = single(walk(f(J, null)));
		assertEquals(G0, e.proto().getSourceAssertionHash());
		assertEquals(J, e.proto().getSourceAssertionJson());
	}

	/** u2: assumptions that do not apply, an empty list, a null list and another blueprint's list leave the old hash. */
	@Test
	void u2_nonApplicableAssumptionsLeaveTheOldHash() {
		assertEquals(G0, hashOf(f(A3)), "A3 names another asset");
		assertEquals(G0, hashOf(f(J, "\"assumptions\":[]")), "an empty list has no element");
		assertEquals(G0, hashOf(f(J, "\"assumptions\":null")), "null reads as absent");
		String twoBlueprints = f(J, null);
		twoBlueprints = twoBlueprints.substring(0, twoBlueprints.length() - 2)
			+ ",{\"refId\":\"bp-2\",\"name\":\"bp2\",\"modelTypes\":[\"safety\"],\"assumptions\":[" + A2 + "]}]}";
		assertEquals(G0, hashOf(twoBlueprints), "another blueprint's assumptions never apply");
	}

	/** u3: one applicable assumption gives the new form; a changed description changes it. */
	@Test
	void u3_anApplicableAssumptionEntersTheHash() {
		Entry e1 = single(walk(f(A1)));
		assertEquals(G1, e1.proto().getSourceAssertionHash());
		assertEquals(J, e1.proto().getSourceAssertionJson());
		Entry e2 = single(walk(f(A1C)));
		assertEquals(G2, e2.proto().getSourceAssertionHash());
		assertEquals(J, e2.proto().getSourceAssertionJson());
	}

	/** u4: document order of the applicable assumptions; A3 contributes to neither. */
	@Test
	void u4_documentOrderOfApplicableAssumptions() {
		assertEquals(G4, hashOf(f(A2, A1, A3)));
		assertEquals(G5, hashOf(f(A1, A2, A3)));
	}

	/** u5: an empty relatedAssets list is blueprint-wide. */
	@Test
	void u5_emptyRelatedAssetsIsBlueprintWide() {
		assertEquals(G6, hashOf(f(A4)));
	}

	/** u6: an asset without refId gets only the blueprint-wide assumptions. */
	@Test
	void u6_assetWithoutRefIdGetsOnlyWideAssumptions() {
		assertEquals(G7B, hashOf(f(J7, "\"assumptions\":[" + A1 + "," + A2 + "]")));
		assertEquals(G7, hashOf(f(J7, null)));
	}

	/** u7: a repeated and a null relatedAssets entry apply the assumption once; the node text is hashed as written. */
	@Test
	void u7_repeatedAndNullEntriesApplyOnce() {
		Entry e = single(walk(f(A1D)));
		assertEquals(G3, e.proto().getSourceAssertionHash());
		assertEquals(SafetyContextDocumentStatements.assertionHash("IEC-62304", "Class C", J,
			Utils.sha256Hex(Utils.sha256Hex(A1D))), G3);
		assertNotEquals(G1, G3);
		assertNotEquals(G0, G3);
	}

	/** u8: two statements of one asset share one assumptions digest. */
	@Test
	void u8_statementsOfOneAssetShareTheDigest() {
		String asset = "{\"refId\":\"asset-pump\",\"name\":\"n\",\"componentRef\":\"comp-pump\",\"classification\":"
			+ "{\"safetyIntegrityLevels\":[{\"scheme\":\"IEC-62304\",\"level\":\"Class C\"},{\"scheme\":\"IEC-61508\",\"level\":\"SIL 2\"}]}}";
		Walk w = walk(f(asset, "\"assumptions\":[" + A1 + "]"));
		assertNull(w.refusal());
		assertEquals(2, w.entries().size());
		String d = Utils.sha256Hex(Utils.sha256Hex(A1));
		for (Entry e : w.entries()) {
			SafetyContextProposalData p = e.proto();
			assertEquals(SafetyContextDocumentStatements.assertionHash(p.getSchemeKey(), p.getLevelRaw(), asset, d),
				p.getSourceAssertionHash());
			assertEquals(asset, p.getSourceAssertionJson());
		}
		assertEquals("IEC-62304", w.entries().get(0).proto().getSchemeKey());
		assertEquals("IEC-61508", w.entries().get(1).proto().getSchemeKey());
	}

	/** u9: the hash function itself, with and without a digest. */
	@Test
	void u9_assertionHashFormula() {
		assertEquals(Utils.sha256Hex("S|L|{}"), SafetyContextDocumentStatements.assertionHash("S", "L", "{}", null));
		assertEquals(Utils.sha256Hex("S|L|{}|assumptions|ab"), SafetyContextDocumentStatements.assertionHash("S", "L", "{}", "ab"));
	}

	private static List<String> copies(String element, int n) {
		return new ArrayList<>(Collections.nCopies(n, element));
	}

	/** u14: the bound counts asset-assumption pairs of assets with statements; exactly 100000 is allowed. */
	@Test
	void u14_assumptionLinksBound() {
		List<String> twoAssets = List.of(levelAsset("a1", "c1"), levelAsset("a2", "c2"));
		Walk atLimit = walk(twoComponentDoc(twoAssets, copies("{\"description\":\"a\"}", 50000)));
		assertNull(atLimit.refusal());
		assertEquals(2, atLimit.entries().size());

		Walk over = walk(twoComponentDoc(twoAssets, copies("{\"description\":\"a\"}", 50001)));
		assertEquals(LIMIT_REFUSAL, over.refusal());
		assertEquals(1, over.entries().size());
		assertEquals("a1", over.entries().get(0).proto().getAssetRefId());

		String noLevels = "{\"refId\":\"a3\",\"name\":\"n\",\"componentRef\":\"c1\"}";
		Walk withLevelless = walk(twoComponentDoc(List.of(levelAsset("a1", "c1"), levelAsset("a2", "c2"), noLevels),
			copies("{\"description\":\"a\"}", 50000)));
		assertNull(withLevelless.refusal(), "an asset without statements adds nothing");
		assertEquals(2, withLevelless.entries().size());
	}

	/** u14 (continued): the refused asset's own level errors are not kept; only earlier assets' entries are. */
	@Test
	void u14_refusalKeepsOnlyEarlierAssetsEntries() {
		String a2WithError = "{\"refId\":\"a2\",\"name\":\"n\",\"componentRef\":\"c2\",\"classification\":"
			+ "{\"safetyIntegrityLevels\":[{\"scheme\":\"FOO-1\",\"level\":\"x\"},{\"scheme\":\"IEC-62304\",\"level\":\"Class C\"}]}}";
		Walk over = walk(twoComponentDoc(List.of(levelAsset("a1", "c1"), a2WithError),
			copies("{\"description\":\"a\"}", 50001)));
		assertEquals(LIMIT_REFUSAL, over.refusal());
		assertEquals(1, over.entries().size());
		assertEquals("a1", over.entries().get(0).proto().getAssetRefId());
	}

	/** u16: assumptions that apply to nothing are never hashed. */
	@Test
	void u16_nonApplicableAssumptionsAreNeverHashed() {
		List<String> assumptions = copies("{\"relatedAssets\":[\"asset-none\"]}", 1000);
		assumptions.add(A1);
		List<AssumptionIndex> built = new ArrayList<>();
		Walk w = walk(f(J, "\"assumptions\":[" + String.join(",", assumptions) + "]"), built);
		assertEquals(G1, single(w).proto().getSourceAssertionHash());
		assertEquals(1, built.size());
		assertEquals(1, built.get(0).digestsComputed());
	}

	/** u17: the asset that exceeds the bound computes no digest; at exactly the bound every digest is computed once. */
	@Test
	void u17_budgetCheckedBeforeDigests() {
		List<String> twoAssets = List.of(levelAsset("a1", "c1"), levelAsset("a2", "c2"));
		List<String> over = new ArrayList<>();
		over.add("{\"relatedAssets\":[\"a1\"]}");
		over.addAll(copies("{\"relatedAssets\":[\"a2\"]}", 100000));
		List<AssumptionIndex> builtOver = new ArrayList<>();
		Walk refused = walk(twoComponentDoc(twoAssets, over), builtOver);
		assertEquals(LIMIT_REFUSAL, refused.refusal());
		assertEquals(1, refused.entries().size());
		assertEquals("a1", refused.entries().get(0).proto().getAssetRefId());
		assertEquals(1, builtOver.get(0).digestsComputed());

		List<String> atLimit = new ArrayList<>();
		atLimit.add("{\"relatedAssets\":[\"a1\"]}");
		atLimit.addAll(copies("{\"relatedAssets\":[\"a2\"]}", 99999));
		List<AssumptionIndex> builtAt = new ArrayList<>();
		Walk ok = walk(twoComponentDoc(twoAssets, atLimit), builtAt);
		assertNull(ok.refusal());
		assertEquals(2, ok.entries().size());
		assertEquals(100000, builtAt.get(0).digestsComputed());
	}

	/** u18: counting computes no digest; digestFor merges in document order and reuses digests. */
	@Test
	void u18_indexCountsWithoutDigestsAndMemoises() {
		Parsed p = parsed(f(A3, A1, A2));
		AssumptionIndex index = AssumptionIndex.of(p.doc().getBlueprints().get(0).getAssumptions(),
			p.root().path("blueprints").path(0).path("assumptions"));
		assertEquals(2, index.applicableCount("asset-pump"));
		assertEquals(1, index.applicableCount(null));
		assertEquals(2, index.applicableCount("asset-display"));
		assertEquals(1, index.applicableCount("x"));
		assertEquals(0, index.digestsComputed());

		String pump = Utils.sha256Hex(Utils.sha256Hex(A1) + Utils.sha256Hex(A2));
		assertEquals(pump, index.digestFor("asset-pump"));
		assertEquals(2, index.digestsComputed());
		assertEquals(pump, index.digestFor("asset-pump"));
		assertEquals(2, index.digestsComputed());
		assertEquals(Utils.sha256Hex(Utils.sha256Hex(A3) + Utils.sha256Hex(A2)), index.digestFor("asset-display"));
		assertEquals(3, index.digestsComputed());
	}

	/** u18 (continued): a null assumption applies to nothing, and no assumption applying gives no digest. */
	@Test
	void u18_nullAssumptionAndNoApplicableGiveNoDigest() {
		Parsed p = parsed(f(J, "\"assumptions\":[null," + A3 + "]"));
		AssumptionIndex index = AssumptionIndex.of(p.doc().getBlueprints().get(0).getAssumptions(),
			p.root().path("blueprints").path(0).path("assumptions"));
		assertEquals(0, index.applicableCount("asset-pump"));
		assertNull(index.digestFor("asset-pump"));
		assertEquals(0, index.digestsComputed());
		assertEquals(1, index.applicableCount("asset-display"));
		assertEquals(Utils.sha256Hex(Utils.sha256Hex(A3)), index.digestFor("asset-display"));
	}
}
