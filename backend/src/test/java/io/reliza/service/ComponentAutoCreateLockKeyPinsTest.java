/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.AdvisoryLockKey;

/**
 * TPF-275 3.3.1 and D5, mutation round for TPF-276: what the lock key must keep together and apart
 * beyond the cases of {@link ComponentAutoCreateLockKeyTest}. A name is folded the way
 * {@code String.equalsIgnoreCase} compares (code point by code point, both directions of the case
 * mapping), the two kinds of key (name, repository and path) never meet, and the parts of a path key
 * cannot slide into each other. Plain unit test; no database.
 */
public class ComponentAutoCreateLockKeyPinsTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final String URI = "https://github.com/O/R.git";

	private static String key(String reference, String vcsUri, String repoPath) {
		return ComponentService.autoCreateLockKey(ORG, reference, vcsUri, repoPath);
	}

	private static String cp(int codePoint) {
		return new String(Character.toChars(codePoint));
	}

	/** Every pair String.equalsIgnoreCase treats as the same name builds one key (the lock must be at least as coarse as the lookup). */
	@Test
	void everyPairTheLookupTreatsAsEqualBuildsOneKey() {
		String dotted = cp(0x130);
		String dotless = cp(0x131);
		String[][] pairs = {
				{dotted, "I"}, {dotted, "i"}, {dotless, "I"}, {dotless, "i"}, {dotted, dotless},
				{cp(0x10400), cp(0x10428)}, // Deseret capital and small letter: one code point each of two chars
				{cp(0x1E9E), cp(0xDF)}, // capital sharp s and sharp s
				{cp(0x3A3), cp(0x3C3)}, {cp(0x3C2), cp(0x3A3)}, // sigma, final sigma
				{"Svc-Api", "sVC-aPI"}};
		for (String[] pair : pairs) {
			assertTrue(pair[0].equalsIgnoreCase(pair[1]), "the lookup compares them equal: " + pair[0] + " " + pair[1]);
			assertEquals(key(pair[0], URI, "."), key(pair[1], URI, "."), "one key for " + pair[0] + " and " + pair[1]);
			assertEquals(key(" x" + pair[0] + "y ", URI, "."), key("X" + pair[1] + "Y", URI, "."),
					"inside a longer name, trimmed: " + pair[0] + " " + pair[1]);
		}
	}

	/** Two names the lookup tells apart do not share a key, whatever their code points are made of. */
	@Test
	void namesTheLookupTellsApartHaveTheirOwnKey() {
		assertNotEquals(key(cp(0x10400) + "a", URI, "."), key(cp(0x10401) + "a", URI, "."));
		assertNotEquals(key("a b", URI, "."), key("ab", URI, "."), "an inner space counts");
		assertNotEquals(key("svc", URI, "."), key("svc2", URI, "."));
	}

	/** A name never builds the key of a path, even one made of the same text. */
	@Test
	void aNameKeyCannotBeAPathKey() {
		// the path key of repository "x" at the root ends with "x|"; a name "x|" must not reach it
		assertNotEquals(key("x|", null, null), key(null, "x", null));
		assertNotEquals(key("x|", null, null), key(null, "x", "."));
		assertNotEquals(key("a|b", null, null), key(null, "a", "b"));
		assertTrue(key("foo", URI, ".").contains("name"), "a name key says so");
		assertTrue(key(null, URI, "svc").contains("path"), "a path key says so");
	}

	/** The repository and the path of a path key cannot slide into each other. */
	@Test
	void theRepositoryAndThePathAreSeparated() {
		assertNotEquals(key(null, "github.com/o/r", "sv"), key(null, "github.com/o/rs", "v"));
		assertNotEquals(key(null, "github.com/o/r", "svc"), key(null, "github.com/o/r", ""));
		assertNotEquals(key(null, "github.com/o/r", "svc"), key(null, "github.com/o/rsvc", null));
	}

	/** A path other than the root is kept as it is: its case and any character count. */
	@Test
	void aPathIsKeptAsItIs() {
		assertNotEquals(key(null, URI, "Svc"), key(null, URI, "svc"));
		assertNotEquals(key(null, URI, "apps/web"), key(null, URI, "apps/Web"));
		assertNotEquals(key(null, URI, "svc"), key(null, URI, " svc"));
		assertNotEquals(key(null, URI, "svc"), key(null, URI, "svc/"));
		assertNotEquals(key(null, URI, ".."), key(null, URI, "."), "only '.' is the root");
	}

	/** A missing, empty and blank repository is the same key; a null path is the root and builds a key. */
	@Test
	void absentPartsAreTheEmptyText() {
		assertEquals(key(null, null, "."), key(null, "", "."));
		assertEquals(key(null, null, "."), key(null, "   ", "."));
		assertEquals(assertDoesNotThrow(() -> key(null, URI, null)), key(null, URI, "."));
		assertEquals(assertDoesNotThrow(() -> key(null, URI, null)), key(null, URI, ""));
		assertEquals(assertDoesNotThrow(() -> key(null, null, null)), key(null, null, "."));
	}

	/** An empty reference is no reference, a reference of spaces is a name (its own key, no path key). */
	@Test
	void anEmptyReferenceIsNoReferenceAndSpacesAreAName() {
		assertEquals(key(null, URI, "svc"), key("", URI, "svc"));
		assertNotEquals(key(null, URI, "svc"), key("   ", URI, "svc"));
		assertEquals(key("   ", URI, "svc"), key("  ", null, null), "a reference of spaces trims to the empty name");
	}

	/** The key says what it is built from and nothing about the other kind: exact text for a name and for a path. */
	@Test
	void theKeysAreBuiltFromTheirParts() {
		assertEquals(ORG + "|name|foo bar", key("  Foo Bar ", URI, "svc"));
		assertEquals(ORG + "|path|github.com/o/r|svc", key(null, URI, "svc"));
		assertEquals(ORG + "|path|github.com/o/r|", key(null, URI, null));
		assertEquals(ORG + "|path||", key(null, null, null));
	}

	/** The organization is part of both keys. */
	@Test
	void theOrganizationIsPartOfBothKeys() {
		UUID other = UUID.randomUUID();
		assertNotEquals(ComponentService.autoCreateLockKey(ORG, "foo", null, null),
				ComponentService.autoCreateLockKey(other, "foo", null, null));
		assertNotEquals(ComponentService.autoCreateLockKey(ORG, null, URI, "a"),
				ComponentService.autoCreateLockKey(other, null, URI, "a"));
		assertTrue(ComponentService.autoCreateLockKey(ORG, "foo", null, null).startsWith(ORG.toString()));
		assertTrue(ComponentService.autoCreateLockKey(ORG, null, URI, "a").startsWith(ORG.toString()));
	}

	/**
	 * The lock class (the first of the two numbers of pg_advisory_xact_lock) is part of the lock's identity: two
	 * instances of the application, one of them an older release, exclude each other only with the same number, and
	 * 62 is the one TPF-275 D5 names (61 was the highest in use on every branch).
	 */
	@Test
	void theLockClassIsTheOneTheDesignNames() {
		assertEquals(62, AdvisoryLockKey.COMPONENT_AUTO_CREATE.getQueryVal());
		for (AdvisoryLockKey other : AdvisoryLockKey.values()) {
			if (other != AdvisoryLockKey.COMPONENT_AUTO_CREATE) assertNotEquals(62, other.getQueryVal(), other.name());
		}
	}
}
