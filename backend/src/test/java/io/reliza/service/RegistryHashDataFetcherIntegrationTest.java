/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.Organization;
import io.reliza.model.RegistryHashLookupState;
import io.reliza.model.RegistryHashOrgSettings;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.registryhash.RegistryHashTexts;

/**
 * FDAW-168 T-11 (built as FDAW-207; architecture 3.7, threat model 8, 10 and 11): {@code lookUpRegistryHashes}
 * needs COMPONENT WRITE on the head and answers another organization's caller "release SBOM not found"; it queues
 * the eligible nodes, resets NOT_FOUND and FAILED rows and leaves FOUND and MISMATCH as they are;
 * {@code setRegistryHashSettings} needs organization ADMIN; and every hashless component shows its state with the
 * fixed {@code detail}.
 */
class RegistryHashDataFetcherIntegrationTest extends RegistryHashIntegrationTestBase {

	static final String LOOKUP = "mutation($h: ID!) { lookUpRegistryHashes(releaseSbom: $h) { key"
			+ " registryHash { state registry file fetchedAt detail } } }";
	static final String HASHLESS = "query($h: ID!) { releaseSbomHashlessComponents(releaseSbom: $h) { key"
			+ " registryHash { state registry file fetchedAt detail } } }";
	static final String SETTINGS = "query($o: ID!) { registryHashSettings(orgUuid: $o) { available enabled"
			+ " skipPatterns } }";
	static final String SET = "mutation($o: ID!, $e: Boolean!, $p: [String!]!) { setRegistryHashSettings(orgUuid: $o,"
			+ " enabled: $e, skipPatterns: $p) { available enabled skipPatterns } }";

	static final List<String> SUFFIXES = List.of("pending", "found", "notfound", "ambiguous", "toolarge", "mismatch",
			"failed");

	private record Fix(UUID head, UserData writer, UserData reader, UserData admin) {}

	private Fix fixture() throws Exception {
		World w = componentRelease(null);
		List<Node> nodes = new ArrayList<>();
		for (String s : SUFFIXES) nodes.add(hashless(npm(s)));
		nodes.add(hashless("pkg:deb/debian/" + run + "@1"));
		nodes.add(hashed(npm("hashed")));
		UUID head = headOf(w.release(), PROFILE, nodes);
		return new Fix(head, userOf(org, PermissionScope.COMPONENT, w.component(), PermissionType.READ_WRITE),
				userOf(org, PermissionScope.COMPONENT, w.component(), PermissionType.READ_ONLY),
				userOf(org, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.ADMIN));
	}

	/** registryHash per component key. */
	@SuppressWarnings("unchecked")
	static Map<String, Map<String, Object>> byKey(List<Map<String, Object>> list) {
		Map<String, Map<String, Object>> out = new LinkedHashMap<>();
		list.forEach(m -> out.put((String) m.get("key"), (Map<String, Object>) m.get("registryHash")));
		return out;
	}

	Map<String, Object> of(Map<String, Map<String, Object>> m, String suffix) {
		return m.get(keyOf(npm(suffix)));
	}

	static String error(ExecutionResult r) {
		assertFalse(r.getErrors().isEmpty(), "expected a refusal");
		return r.getErrors().get(0).getMessage();
	}

	@Test
	void theLookupNeedsComponentWriteAndAnotherOrganizationGetsNotFound() throws Exception {
		Fix f = fixture();
		orgSetting(true, List.of());
		Organization other = testInitializer.obtainOrganization();
		UserData otherWriter = userOf(other, PermissionScope.ORGANIZATION, other.getUuid(), PermissionType.READ_WRITE);
		for (UserData caller : List.of(f.reader(), otherWriter)) {
			assertEquals("release SBOM not found", error(asUser(caller, LOOKUP, vars("h", f.head().toString()))));
		}
		assertEquals("release SBOM not found",
				error(asUser(f.writer(), LOOKUP, vars("h", UUID.randomUUID().toString()))));
		assertEquals(0, cacheCount(SUFFIXES.toArray(String[]::new)), "nothing queued");
		// another organization's caller cannot read the states either
		assertEquals("release SBOM not found", error(asUser(otherWriter, HASHLESS, vars("h", f.head().toString()))));
	}

	@Test
	void theLookupQueuesResetsNotFoundAndFailedAndLeavesTheRest() throws Exception {
		Fix f = fixture();
		orgSetting(true, List.of());
		assertEquals(0, cacheCount(SUFFIXES.toArray(String[]::new)), "the head was stored with the setting off");
		Map<String, Map<String, Object>> first = byKey(data(asUser(f.writer(), LOOKUP,
				vars("h", f.head().toString())), "lookUpRegistryHashes"));
		assertEquals(SUFFIXES.size() + 1, first.size(), "the hashless list, the hashed node not in it");
		for (String s : SUFFIXES) assertEquals("PENDING", of(first, s).get("state"), s);
		assertEquals(SUFFIXES.size(), cacheCount(SUFFIXES.toArray(String[]::new)));
		assertEquals(0, cacheCount("hashed"));

		setRow("found", "FOUND", 1, "{\"hashes\":[{\"alg\":\"SHA-256\",\"content\":\"00\"}],\"registry\":\"npm\","
				+ "\"file\":\"x-1.0.0.tgz\",\"fetchedAt\":\"2026-12-01T10:00:00Z\"}");
		setRow("notfound", "NOT_FOUND", 3, "{}");
		setRow("failed", "FAILED", 8, "{}");
		setRow("mismatch", "MISMATCH", 1, "{}");
		Map<String, Map<String, Object>> second = byKey(data(asUser(f.writer(), LOOKUP,
				vars("h", f.head().toString())), "lookUpRegistryHashes"));
		Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
		cacheRows(SUFFIXES.toArray(String[]::new)).forEach(r -> rows.put((String) r.get("lookup_key"), r));
		for (String reset : List.of("notfound", "failed")) {
			assertEquals(0, rows.get(lookupKey(reset)).get("attempts"), reset);
			assertEquals(Boolean.TRUE, rows.get(lookupKey(reset)).get("due"), reset);
		}
		assertEquals("NOT_FOUND", of(second, "notfound").get("state"));
		assertEquals("FAILED", of(second, "failed").get("state"));
		for (String kept : List.of("found", "mismatch")) {
			assertEquals(1, rows.get(lookupKey(kept)).get("attempts"), kept);
			assertEquals(Boolean.FALSE, rows.get(lookupKey(kept)).get("due"), kept);
		}
		assertEquals("FOUND", of(second, "found").get("state"));
		assertEquals("MISMATCH", of(second, "mismatch").get("state"));
	}

	@Test
	void everyStateShowsWithItsFixedDetail() throws Exception {
		Fix f = fixture();
		String h = f.head().toString();
		Map<String, Map<String, Object>> off = byKey(data(asUser(f.reader(), HASHLESS, vars("h", h)),
				"releaseSbomHashlessComponents"));
		for (Map<String, Object> r : off.values()) {
			assertEquals("OFF", r.get("state"));
			assertEquals(RegistryHashTexts.detail(RegistryHashLookupState.OFF), r.get("detail"));
		}
		assertEquals(RegistryHashTexts.NOT_AVAILABLE, error(asUser(f.writer(), LOOKUP, vars("h", h))),
				"refused while the organization setting is off");

		orgSetting(true, List.of());
		Map<String, Map<String, Object>> before = byKey(data(asUser(f.reader(), HASHLESS, vars("h", h)),
				"releaseSbomHashlessComponents"));
		assertEquals("NOT_REQUESTED", of(before, "pending").get("state"));
		assertEquals("NOT_APPLICABLE", before.get(keyOf("pkg:deb/debian/" + run + "@1")).get("state"));

		data(asUser(f.writer(), LOOKUP, vars("h", h)), "lookUpRegistryHashes");
		setRow("found", "FOUND", 1, "{\"hashes\":[{\"alg\":\"SHA-256\",\"content\":\"00\"}],\"registry\":\"npm\","
				+ "\"mirror\":true,\"file\":\"x-1.0.0.tgz\",\"fetchedAt\":\"2026-12-01T10:00:00Z\"}");
		setRow("notfound", "NOT_FOUND", 1, "{}");
		setRow("ambiguous", "AMBIGUOUS", 1, "{\"registry\":\"npm\",\"fileCount\":3}");
		setRow("toolarge", "TOO_LARGE", 1, "{}");
		setRow("mismatch", "MISMATCH", 1, "{}");
		setRow("failed", "FAILED", 1, "{}");
		Map<String, Map<String, Object>> after = byKey(data(asUser(f.reader(), HASHLESS, vars("h", h)),
				"releaseSbomHashlessComponents"));
		Map<String, String> expected = Map.of("pending", "PENDING", "found", "FOUND", "notfound", "NOT_FOUND",
				"ambiguous", "AMBIGUOUS", "toolarge", "TOO_LARGE", "mismatch", "MISMATCH", "failed", "FAILED");
		expected.forEach((suffix, state) -> {
			Map<String, Object> r = of(after, suffix);
			assertEquals(state, r.get("state"), suffix);
			assertEquals(RegistryHashTexts.detail(RegistryHashLookupState.valueOf(state)), r.get("detail"), suffix);
			if (!"FOUND".equals(state)) {
				assertNull(r.get("registry"), suffix);
				assertNull(r.get("file"), suffix);
				assertNull(r.get("fetchedAt"), suffix);
			}
		});
		Map<String, Object> found = of(after, "found");
		assertEquals("npm", found.get("registry"));
		assertEquals("x-1.0.0.tgz", found.get("file"));
		assertEquals("2026-12-01T10:00:00.000Z", found.get("fetchedAt"));
		assertEquals("Found in the package registry; rebuild the draft to add it to the SBOM", found.get("detail"));
		assertEquals("The file the registry served did not match the digest it publishes; the hash is not used",
				of(after, "mismatch").get("detail"));
		assertEquals("The registry publishes several files for this version and the SBOM does not say which one"
				+ " was used", of(after, "ambiguous").get("detail"));

		orgSetting(true, List.of(run + "-pending"));
		assertEquals("NOT_APPLICABLE", of(byKey(data(asUser(f.reader(), HASHLESS, vars("h", h)),
				"releaseSbomHashlessComponents")), "pending").get("state"), "a skip pattern now matches it");
		relizaConfigProps.getRegistryHashes().setEnabled(false);
		assertEquals("OFF", of(byKey(data(asUser(f.reader(), HASHLESS, vars("h", h)),
				"releaseSbomHashlessComponents")), "found").get("state"), "the instance switch off");
		assertEquals(RegistryHashTexts.NOT_AVAILABLE, error(asUser(f.writer(), LOOKUP, vars("h", h))));
	}

	@Test
	void theSettingNeedsOrganizationAdmin() throws Exception {
		Fix f = fixture();
		String o = org.getUuid().toString();
		UserData member = userOf(org, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.READ_WRITE);
		assertFalse(asUser(member, SET, vars("o", o, "e", true, "p", List.of("@acme/"))).getErrors().isEmpty());
		assertEquals(new RegistryHashOrgSettings(null, null), registryHashService.orgSettings(org.getUuid()));
		assertEquals(Map.of("available", true, "enabled", false, "skipPatterns", List.of()),
				data(asUser(member, SETTINGS, vars("o", o)), "registryHashSettings"));

		Map<String, Object> set = data(asUser(f.admin(), SET, vars("o", o, "e", true, "p",
				List.of(" @acme/ ", "@acme/", "internal"))), "setRegistryHashSettings");
		assertEquals(Map.of("available", true, "enabled", true, "skipPatterns", List.of("@acme/", "internal")), set);
		assertEquals("A skip pattern is blank",
				error(asUser(f.admin(), SET, vars("o", o, "e", true, "p", List.of(" ")))));

		Organization other = testInitializer.obtainOrganization();
		UserData foreignAdmin = userOf(other, PermissionScope.ORGANIZATION, other.getUuid(), PermissionType.ADMIN);
		assertFalse(asUser(foreignAdmin, SET, vars("o", o, "e", false, "p", List.of())).getErrors().isEmpty());
		assertFalse(asUser(foreignAdmin, SETTINGS, vars("o", o)).getErrors().isEmpty());
		assertTrue(registryHashService.orgSettings(org.getUuid()).isOn());

		relizaConfigProps.getRegistryHashes().setEnabled(false);
		assertEquals(RegistryHashTexts.NOT_AVAILABLE,
				error(asUser(f.admin(), SET, vars("o", o, "e", true, "p", List.of()))));
		assertEquals(Map.of("available", false, "enabled", false, "skipPatterns", List.of()),
				data(asUser(f.admin(), SET, vars("o", o, "e", false, "p", List.of())), "setRegistryHashSettings"),
				"off is always allowed");
	}
}
