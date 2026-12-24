/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** FDAW-20 row 2 (REQ-2): the matcher's validation and its in-memory match, the Java twin of the SQL. */
class OverlayRuleMatcherTest {

	private static OverlayRuleMatcher type(String type) {
		return OverlayRuleMatcher.validated(OverlayRuleMatcherForm.TYPE, type, null, null);
	}

	private static OverlayRuleMatcher namespace(String type, String namespace) {
		return OverlayRuleMatcher.validated(OverlayRuleMatcherForm.NAMESPACE, type, namespace, null);
	}

	private static OverlayRuleMatcher name(String type, String namespace, String name) {
		return OverlayRuleMatcher.validated(OverlayRuleMatcherForm.NAME, type, namespace, name);
	}

	private static String refusal(OverlayRuleMatcherForm form, String type, String namespace, String name) {
		return assertThrows(IllegalArgumentException.class,
				() -> OverlayRuleMatcher.validated(form, type, namespace, name)).getMessage();
	}

	@Test
	void aTypeOutsideTheCharsetIsRefusedWithTheRuleMatcherText() {
		assertEquals("rule matcher: type must match [a-z0-9.+-]{1,64}", refusal(OverlayRuleMatcherForm.TYPE, "Py_Pi", null,
				null));
		assertEquals("rule matcher: type must match [a-z0-9.+-]{1,64}", refusal(OverlayRuleMatcherForm.NAME, "a%", null,
				"x"));
	}

	@Test
	void theNamespaceFormNeedsANamespaceAndStoresItEncoded() {
		assertEquals("rule matcher: namespace is required for the NAMESPACE form",
				refusal(OverlayRuleMatcherForm.NAMESPACE, "npm", null, null));
		assertEquals("rule matcher: namespace is required for the NAMESPACE form",
				refusal(OverlayRuleMatcherForm.NAMESPACE, "npm", "  ", null));
		OverlayRuleMatcher m = namespace("npm", "@acme");
		assertEquals("%40acme", m.namespace());
		assertNull(m.name());
	}

	@Test
	void theNameFormNeedsANameAndStoresTheCanonicalVersionlessSpelling() {
		assertEquals("rule matcher: name is required for the NAME form", refusal(OverlayRuleMatcherForm.NAME, "pypi",
				null, null));
		assertEquals("rule matcher: name is required for the NAME form", refusal(OverlayRuleMatcherForm.NAME, "pypi",
				null, " "));
		assertEquals("pkg:pypi/pytest", name("pypi", null, "pytest").versionless());
		OverlayRuleMatcher scoped = name("npm", "@acme", "x");
		assertEquals("pkg:npm/%40acme/x", scoped.versionless());
		assertEquals("%40acme", scoped.namespace());
		assertEquals("x", scoped.name());
	}

	@Test
	void aMissingFormIsRefusedWithTheRuleMatcherText() {
		assertEquals("rule matcher: form is required", refusal(null, "npm", null, null));
	}

	@Test
	void aBlankNamespaceOfTheNameFormIsNoNamespace() {
		OverlayRuleMatcher m = name("pypi", "  ", "pytest");
		assertNull(m.namespace());
		assertEquals("pkg:pypi/pytest", m.versionless());
	}

	@Test
	void aNameOverTheBoundIsRefusedWithTheRuleMatcherText() {
		assertEquals("rule matcher: name is longer than 512 characters", refusal(OverlayRuleMatcherForm.NAME, "pypi",
				null, "x".repeat(513)));
	}

	@Test
	void theDecodedNamespaceSentBackValidatesToTheSameMatcher() {
		for (String typed : new String[] { "@acme", "a b/c", "%40acme", "plain" }) {
			OverlayRuleMatcher ns = namespace("npm", typed);
			assertEquals(typed, ns.decodedNamespace());
			assertEquals(ns, namespace("npm", ns.decodedNamespace()));
			OverlayRuleMatcher n = name("npm", typed, "x");
			assertEquals(n, name("npm", n.decodedNamespace(), n.name()));
		}
		assertNull(type("npm").decodedNamespace());
		assertNull(name("pypi", null, "pytest").decodedNamespace());
		// FDAW-418 test 2: a type holding + decodes too (the namespace alone is escaped, never the whole purl)
		OverlayRuleMatcher plusType = namespace("c++", "@acme");
		assertEquals("@acme", plusType.decodedNamespace());
		assertEquals(plusType, namespace("c++", plusType.decodedNamespace()));
	}

	@Test
	void theTypeFormDropsASentNamespaceAndName() {
		OverlayRuleMatcher m = OverlayRuleMatcher.validated(OverlayRuleMatcherForm.TYPE, "npm", "@acme", "x");
		assertEquals("npm", m.type());
		assertNull(m.namespace());
		assertNull(m.name());
		assertNull(m.versionless());
	}

	@Test
	void theTypeFormMatchesTheTypeOnly() {
		assertTrue(type("pypi").matchesKey("pkg:pypi/pytest@7.4.0"));
		assertFalse(type("pypi").matchesKey("pkg:npm/pytest@1"));
	}

	@Test
	void aKeyThatIsNotAWellFormedPurlMatchesAsTheSqlDoes() {
		assertFalse(type("npm").matchesKey("xxxxnpm/x@1"), "the SQL's LIKE 'pkg:%'");
		assertFalse(type("npm").matchesKey("abc"));
		assertFalse(namespace("npm", "acme").matchesKey("xxxxnpm/acme/x@1"));
		assertFalse(type("npm").matchesKey(null));
		assertTrue(type("npm").matchesKey("pkg:npm"), "no slash: the type is the rest, as the SQL's split_part");
		assertFalse(namespace("npm", "acme").matchesKey("pkg:npm"));
		assertFalse(namespace("npm", "acme").matchesKey("pkg:npm/acme/@1"), "an empty name: the SQL's /[^/]+$");
	}

	@Test
	void theNamespaceFormMatchesTheExactNamespaceOnly() {
		OverlayRuleMatcher m = namespace("npm", "%40acme");
		assertEquals("%2540acme", m.namespace(), "a typed % is a literal and is encoded");
		OverlayRuleMatcher acme = namespace("npm", "@acme");
		assertTrue(acme.matchesKey("pkg:npm/%40acme/x@1"));
		assertTrue(acme.matchesKey("pkg:npm/%40acme/y@2"));
		assertFalse(acme.matchesKey("pkg:npm/%40acmex/x@1"), "a prefix of the namespace is not the namespace");
		assertFalse(acme.matchesKey("pkg:npm/x@1"), "no namespace");
	}

	@Test
	void theNameFormMatchesEveryVersionOfTheWholeName() {
		OverlayRuleMatcher m = name("pypi", null, "pytest");
		assertTrue(m.matchesKey("pkg:pypi/pytest@7.4.0"));
		assertTrue(m.matchesKey("pkg:pypi/pytest@8.0.0"));
		assertFalse(m.matchesKey("pkg:pypi/pytest-cov@1"));
		assertFalse(m.matchesKey("pkg:pypi/pytes@1"));
	}

	@Test
	void aQualifierAndASubpathDoNotChangeTheMatch() {
		String key = "pkg:deb/debian/libc6@2.36?arch=amd64#x";
		assertTrue(type("deb").matchesKey(key));
		assertTrue(namespace("deb", "debian").matchesKey(key));
		assertTrue(name("deb", "debian", "libc6").matchesKey(key));
		assertFalse(name("deb", "debian", "libc").matchesKey(key));
	}

	@Test
	void aQualifierOrASubpathOfAKeyWithoutAVersionDoesNotChangeTheMatch() {
		OverlayRuleMatcher m = name("generic", "acme", "tool");
		assertTrue(m.matchesKey("pkg:generic/acme/tool#bin/x"), "the subpath is dropped");
		assertTrue(m.matchesKey("pkg:generic/acme/tool?download_url=https://h/a/b"), "the qualifiers are dropped");
		assertTrue(namespace("generic", "acme").matchesKey("pkg:generic/acme/tool#bin/x"));
		assertTrue(namespace("generic", "acme").matchesKey("pkg:generic/acme/tool?download_url=https://h/a/b"));
	}

	@Test
	void aPercentOrAnUnderscoreInANamespaceMatchesOnlyItself() {
		OverlayRuleMatcher underscore = namespace("npm", "a_c");
		assertTrue(underscore.matchesKey("pkg:npm/a_c/x@1"));
		assertFalse(underscore.matchesKey("pkg:npm/abc/x@1"));
		OverlayRuleMatcher percent = namespace("npm", "a%c");
		assertTrue(percent.matchesKey("pkg:npm/" + percent.namespace() + "/x@1"));
		assertFalse(percent.matchesKey("pkg:npm/abc/x@1"));
		assertFalse(percent.matchesKey("pkg:npm/a%c/x@1"));
	}

	@Test
	void theSpecificityOrdersNameNamespaceType() {
		assertEquals(3, name("pypi", null, "pytest").specificity());
		assertEquals(2, namespace("npm", "@acme").specificity());
		assertEquals(1, type("pypi").specificity());
	}
}
