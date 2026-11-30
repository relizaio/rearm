/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.common.VendoredIdentifier;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.SbomOverlayRule;
import io.reliza.service.SupportBomInjector.ComponentSupportFacts;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-15 row 11 (REQ-11): the fingerprint lines, the vendored keys and the count term; FDAW-20 rows 12 and 13
 * (REQ-7): the line names both rows of a key and the count term counts rule writes.
 */
class SbomComponentOverlayFingerprintTest extends SbomOverlayRuleTestBase {

	private List<String> lines(List<String> keys, Map<String, ComponentSupportFacts> facts) {
		return overlayService.fingerprintLines(org.getUuid(), keys, facts);
	}

	@Test
	void theLineMovesWithEveryWriteAndNeverRepeatsAcrossARemoval() throws Exception {
		ReleaseData rd = releaseOfOrg();
		String name = "libprint-" + random();
		String k1 = VendoredIdentifier.mint(org.getUuid(), name, "1");
		String k2 = VendoredIdentifier.mint(org.getUuid(), name, "2");
		List<String> keys = List.of(k1, k2);
		assertEquals(List.of("overlay:" + k1 + "=0", "overlay:" + k2 + "=0"), lines(keys, Map.of()));

		overlayService.describeVendored(rd, name, "1", new SbomComponentOverlayPatch("Acme", null, "d", null), null, random());
		assertEquals("overlay:" + k1 + "=1", lines(keys, Map.of()).get(0));
		overlayService.describeVendored(rd, name, "1", supplier(""), null, random());
		assertEquals("overlay:" + k1 + "=2", lines(keys, Map.of()).get(0));
		overlayService.removeVendoredDescription(rd, name, "1", "wrong", random());
		assertEquals("overlay:" + k1 + "=0", lines(keys, Map.of()).get(0));
		overlayService.describeVendored(rd, name, "1", description("other text"), null, random());
		assertEquals("overlay:" + k1 + "=4", lines(keys, Map.of()).get(0));
		assertEquals("overlay:" + k2 + "=0", lines(keys, Map.of()).get(1));
	}

	@Test
	void aFirstDescribeRemoveReDescribeReadsOneThenZeroThenThree() throws Exception {
		ReleaseData rd = releaseOfOrg();
		String name = "libthree-" + random();
		String key = VendoredIdentifier.mint(org.getUuid(), name, "1");
		overlayService.describeVendored(rd, name, "1", description("a"), null, random());
		assertEquals("overlay:" + key + "=1", lines(List.of(key), Map.of()).get(0));
		overlayService.removeVendoredDescription(rd, name, "1", "wrong", random());
		assertEquals("overlay:" + key + "=0", lines(List.of(key), Map.of()).get(0));
		overlayService.describeVendored(rd, name, "1", description("b"), null, random());
		assertEquals("overlay:" + key + "=3", lines(List.of(key), Map.of()).get(0));
	}

	@Test
	void theLineIsNamedByTheRecordedKeyAndReadsTheChosenRow() throws Exception {
		String salt = random().toString().substring(0, 8);
		for (String[] pair : List.of(new String[] {"pkg:deb/debian/libfoo" + salt + "@1.2+dfsg-1", "pkg:deb/debian/libfoo" + salt + "@1.2%2Bdfsg-1"},
				new String[] {"pkg:generic/acme" + salt + "/my%20lib@1", "pkg:generic/acme" + salt + "/my%2520lib@1"})) {
			String nodeKey = pair[0];
			SbomComponent row = components(org, null, List.of(pair[1]), false).get(0);
			Map<String, ComponentSupportFacts> facts = Map.of(nodeKey, new ComponentSupportFacts(row, null));
			assertEquals(List.of("overlay:" + nodeKey + "=0"), lines(List.of(nodeKey), facts));
			overlayService.setComponentOverlay(row.getUuid(), supplier("Acme"), null, random());
			assertEquals(List.of("overlay:" + nodeKey + "=1"), lines(List.of(nodeKey), facts));
		}
	}

	@Test
	void theCountTermCountsTheChosenRowsAuditAfterTheBuild() throws Exception {
		ReleaseData rd = releaseOfOrg();
		String name = "libcount-" + random();
		String key = VendoredIdentifier.mint(org.getUuid(), name, "1");
		String nodeKey = "pkg:deb/debian/libbar" + random().toString().substring(0, 8) + "@1+x";
		SbomComponent row = components(org, null, List.of(nodeKey.replace("+", "%2B")), false).get(0);
		Map<String, ComponentSupportFacts> facts = Map.of(nodeKey, new ComponentSupportFacts(row, null));
		List<String> keys = List.of(key, nodeKey);
		overlayService.describeVendored(rd, name, "1", description("before"), null, random());
		ZonedDateTime builtAt = ZonedDateTime.now();
		assertEquals(0, overlayService.countAuditSince(org.getUuid(), keys, facts, builtAt));

		overlayService.describeVendored(rd, name, "1", description("after"), null, random());
		assertEquals(1, overlayService.countAuditSince(org.getUuid(), keys, facts, builtAt));
		overlayService.setComponentOverlay(row.getUuid(), supplier("Acme"), null, random());
		assertEquals(2, overlayService.countAuditSince(org.getUuid(), keys, facts, builtAt));
		overlayService.removeVendoredDescription(rd, name, "1", "wrong", random());
		assertEquals(3, overlayService.countAuditSince(org.getUuid(), keys, facts, builtAt));
		overlayService.describeVendored(rd, "other-" + random(), "1", description("elsewhere"), null, random());
		assertEquals(3, overlayService.countAuditSince(org.getUuid(), keys, facts, builtAt));
	}

	private SbomOverlayRule disabled(SbomOverlayRule r) {
		SbomOverlayRule s = reloaded(r);
		return ruleService.setStatus(s.getUuid(), s.getVersion(), OverlayRuleStatus.DISABLED, random());
	}

	private SbomOverlayRule enabled(SbomOverlayRule r) {
		SbomOverlayRule s = reloaded(r);
		return ruleService.setStatus(s.getUuid(), s.getVersion(), OverlayRuleStatus.ACTIVE, random());
	}

	private SbomOverlayRule supplierOf(SbomOverlayRule r, String supplier) {
		SbomOverlayRule s = reloaded(r);
		return ruleService.update(s.getUuid(), s.getVersion(), s.getName(), OverlayRuleField.SUPPLIER, s.getPriority(),
				s.getMatcher(), new OverlayRuleValue(supplier), random());
	}

	@Test
	void theLineNamesTheRuleRowBesideTheManualRowAndEachWriteMovesItsOwnHalf() throws Exception {
		String both = key("npm");
		String ruleOnly = key("npm");
		String outside = key("npm");
		SbomComponent bothRow = components(org, null, List.of(both, ruleOnly, outside), false).get(0);
		List<String> keys = List.of(both, ruleOnly);
		overlayService.setComponentOverlay(bothRow.getUuid(), supplier("Manual"), null, random());
		assertEquals(List.of("overlay:" + both + "=1", "overlay:" + ruleOnly + "=0"), lines(keys, Map.of()));

		SbomOverlayRule r = supplierRule("fp", 0, typeMatcher("npm"), "RuleCo");
		pass(both, ruleOnly);
		assertEquals(List.of("overlay:" + both + "=1;rule=2", "overlay:" + ruleOnly + "=0;rule=1"), lines(keys, Map.of()));

		supplierOf(r, "RuleCo2");
		pass(both);
		assertEquals("overlay:" + both + "=1;rule=3", lines(keys, Map.of()).get(0), "a rule write moves only ;rule=");
		overlayService.setComponentOverlay(bothRow.getUuid(), supplier("Manual2"), null, random());
		assertEquals("overlay:" + both + "=2;rule=3", lines(keys, Map.of()).get(0), "a manual write moves only the first");

		List<String> before = lines(keys, Map.of());
		pass(outside);
		assertEquals(before, lines(keys, Map.of()), "a pass over a key outside the keys moves no line");
	}

	@Test
	void aRemovedRuleRowReadsTheManualValueAgainAndARecreatedOneNeverRepeatsAValue() throws Exception {
		String key = key("npm");
		SbomComponent row = components(org, null, List.of(key), false).get(0);
		overlayService.setComponentOverlay(row.getUuid(), supplier("Manual"), null, random());
		SbomOverlayRule r = supplierRule("fp-removed", 0, typeMatcher("npm"), "RuleCo");
		Set<String> seen = new HashSet<>();
		seen.add(lines(List.of(key), Map.of()).get(0));
		pass(key);
		assertTrue(seen.add(lines(List.of(key), Map.of()).get(0)));
		disabled(r);
		pass(key);
		assertEquals("overlay:" + key + "=1", lines(List.of(key), Map.of()).get(0));
		enabled(r);
		pass(key);
		String recreated = lines(List.of(key), Map.of()).get(0);
		assertEquals("overlay:" + key + "=1;rule=4", recreated);
		assertTrue(seen.add(recreated), "the re-created row's value differs from every earlier one: " + seen);
	}

	@Test
	void theRuleHalfIsReadFromTheChosenRowOfTheRecordedKey() throws Exception {
		String salt = random().toString().substring(0, 8);
		String nodeKey = "pkg:deb/debian/librule" + salt + "@1.2+dfsg-1";
		String rowKey = "pkg:deb/debian/librule" + salt + "@1.2%2Bdfsg-1";
		SbomComponent row = components(org, null, List.of(rowKey), false).get(0);
		Map<String, ComponentSupportFacts> facts = Map.of(nodeKey, new ComponentSupportFacts(row, null));
		supplierRule("fp-chosen", 0, typeMatcher("deb"), "RuleCo");
		pass(rowKey);
		assertEquals(List.of("overlay:" + nodeKey + "=0;rule=1"), lines(List.of(nodeKey), facts));
	}

	@Test
	void theCountTermCountsRuleWritesAndRemovalsOfTheKeysOnly() throws Exception {
		String key = key("npm");
		String outside = key("npm");
		components(org, null, List.of(key, outside), false);
		List<String> keys = List.of(key);
		ZonedDateTime builtAt = ZonedDateTime.now();
		SbomOverlayRule r = supplierRule("count", 0, typeMatcher("npm"), "RuleCo");
		assertEquals(0, overlayService.countAuditSince(org.getUuid(), keys, Map.of(), builtAt), "a rule save alone");
		pass(key);
		assertEquals(1, overlayService.countAuditSince(org.getUuid(), keys, Map.of(), builtAt));
		pass(outside);
		assertEquals(1, overlayService.countAuditSince(org.getUuid(), keys, Map.of(), builtAt), "a key outside");
		SbomOverlayRule s = reloaded(r);
		ruleService.update(s.getUuid(), s.getVersion(), "count-renamed-later", OverlayRuleField.SUPPLIER, 0, s.getMatcher(),
				new OverlayRuleValue("RuleCo"), random());
		assertEquals(1, overlayService.countAuditSince(org.getUuid(), keys, Map.of(), builtAt), "a save that wrote no row");
		disabled(r);
		pass(key);
		assertEquals(2, overlayService.countAuditSince(org.getUuid(), keys, Map.of(), builtAt), "the removal");
	}

	@Test
	void theVendoredKeysAreTheStillKeylessDescribableNodes() throws Exception {
		ObjectNode bom = Utils.OM.createObjectNode();
		ArrayNode components = bom.putArray("components");
		components.addObject().put("name", " libdosecalc").put("version", "");
		String described = VendoredIdentifier.mint(org.getUuid(), "described", "1");
		components.addObject().put("name", "described").put("version", "1").put("purl", VendoredIdentifier.exportPurl(described));
		components.addObject().put("name", "libdosecalc").put("purl", "libdosecalc");
		components.addObject().put("name", "n".repeat(513)).put("version", "1");
		// FDAW-98 row 7: an excluded type records no key; a keyless placeholder does, a keyed one does not
		components.addObject().put("type", "cryptographic-asset").put("name", "RSA");
		components.addObject().put("type", "library").put("name", "zot").put("version", "2.1.18")
				.putArray("properties").addObject().put("name", "reliza:sbom:missing").put("value", "NO_SBOM_ARTIFACT");
		components.addObject().put("type", "library").put("name", "keyed").put("version", "1").put("purl", "pkg:npm/keyed@1")
				.putArray("properties").addObject().put("name", "reliza:sbom:missing").put("value", "NO_SBOM_ARTIFACT");
		assertEquals(List.of(VendoredIdentifier.mint(org.getUuid(), "libdosecalc", null),
				VendoredIdentifier.mint(org.getUuid(), "zot", "2.1.18")),
				overlayService.vendoredKeysOf(org.getUuid(), bom));
	}
}
