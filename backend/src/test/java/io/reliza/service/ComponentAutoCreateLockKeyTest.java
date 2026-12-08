/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * TPF-275 T-1405: the lock key of an auto-create is at least as coarse as the lookup it guards
 * (3.3.1): two calls the lookup answers with the same component build the same key.
 */
public class ComponentAutoCreateLockKeyTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final UUID OTHER_ORG = UUID.randomUUID();
	private static final String URI = "https://github.com/O/R.git";

	private static String key(UUID org, String reference, String vcsUri, String repoPath) {
		return ComponentService.autoCreateLockKey(org, reference, vcsUri, repoPath);
	}

	@Test
	void aNameIsFoldedAndTrimmedLikeTheLookup() {
		String foo = key(ORG, "Foo", URI, ".");
		assertEquals(foo, key(ORG, " foo ", URI, "."));
		assertEquals(foo, key(ORG, "FOO", URI, "."));
		assertEquals(foo, key(ORG, "Foo", "github.com/other/repo", "svc"), "the repository and path do not count for a name");
	}

	@Test
	void namesOrganizationsAndKindsAreKeptApart() {
		assertNotEquals(key(ORG, "foo", URI, "."), key(ORG, "bar", URI, "."));
		assertNotEquals(key(ORG, "foo", URI, "."), key(OTHER_ORG, "foo", URI, "."));
		assertNotEquals(key(ORG, "foo", null, null), key(ORG, null, "foo", null),
				"a name and a path built from the same text");
		assertNotEquals(key(ORG, null, URI, "a"), key(ORG, null, URI, "b"));
		assertNotEquals(key(ORG, null, URI, "."), key(OTHER_ORG, null, URI, "."));
	}

	@Test
	void theRootPathHasOneKey() {
		String root = key(ORG, null, URI, null);
		assertEquals(root, key(ORG, null, URI, ""));
		assertEquals(root, key(ORG, null, URI, "."));
		assertEquals(root, key(ORG, "", URI, "."), "an empty reference is no reference");
	}

	@Test
	void theRepositoryIsCanonicalAndCaseFolded() {
		String path = key(ORG, null, "https://github.com/O/R.git", "svc");
		assertEquals(path, key(ORG, null, "git@github.com:o/r.git", "svc"));
		assertEquals(path, key(ORG, null, "github.com/o/r", "svc"));
	}
}
