/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.reliza.model.OverlayRuleMatcher;

/**
 * FDAW-20 row 3 (REQ-2): the drain's paged SQL and {@code OverlayRuleMatcher.matchesKey} answer the same keys,
 * and the keyset paging answers the same set at any page size.
 */
class SbomOverlayRuleSelectorAgreementIntegrationTest extends SbomOverlayRuleTestBase {

	private static final List<String> KEYS = List.of("pkg:pypi/pytest@7.4.0", "pkg:pypi/pytest@8.0.0",
			"pkg:pypi/pytest-cov@1", "pkg:pypi/pytes@1", "pkg:npm/pytest@1", "pkg:npm/%40acme/x@1", "pkg:npm/%40acme/y@2",
			"pkg:npm/%40acmex/x@1", "pkg:npm/x@1", "pkg:deb/debian/libc6@2.36?arch=amd64#x", "pkg:npm/%40acme/a%40b@1",
			"pkg:golang/github.com/acme/tool@1.2.0", "pkg:generic/acme/tool#bin/x",
			"pkg:generic/acme/tool?download_url=https://h/a/b", "pkg:generic/acme/other", "urn:npm/%40acme/x@1",
			"pkg:npm/%40acme/@1");
	private static final String ROOT = "pkg:pypi/pytest@9.9.9";

	@Test
	void theSqlAndTheJavaTwinAnswerTheSameKeysForEveryForm() {
		components(org, null, KEYS, false);
		components(org, null, List.of(ROOT), true);
		List<OverlayRuleMatcher> matchers = List.of(typeMatcher("pypi"), typeMatcher("npm"),
				namespaceMatcher("npm", "@acme"), namespaceMatcher("golang", "github.com/acme"),
				nameMatcher("pypi", null, "pytest"), nameMatcher("npm", "@acme", "a@b"),
				namespaceMatcher("generic", "acme"), nameMatcher("generic", "acme", "tool"));
		for (OverlayRuleMatcher m : matchers) {
			Set<String> java = KEYS.stream().filter(m::matchesKey).collect(Collectors.toSet());
			assertFalse(java.isEmpty(), m.describe());
			assertEquals(java, new HashSet<>(ruleService.matchingKeys(org.getUuid(), m)), m.describe());
			assertEquals(java, new HashSet<>(ruleService.matchingKeys(org.getUuid(), m, 5)), m.describe() + " paged by 5");
			assertEquals(ruleService.matchingKeys(org.getUuid(), m, 500).size(), ruleService.matchingKeys(org.getUuid(), m,
					1).size(), m.describe() + " paged by 1, no key twice");
			assertEquals(ruleService.matchingKeys(org.getUuid(), m, 500).size(), ruleService.matchingKeys(org.getUuid(), m,
					2).size(), m.describe() + " paged by 2, each page after the last key of the one before");
		}
		assertEquals(true, typeMatcher("pypi").matchesKey(ROOT), "the root matches in memory and is left out by the SQL");
	}
}
