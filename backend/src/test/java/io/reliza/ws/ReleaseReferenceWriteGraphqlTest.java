/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import graphql.ExecutionResult;
import graphql.language.ObjectTypeDefinition;
import graphql.language.OperationDefinition;
import graphql.schema.idl.SchemaParser;
import io.reliza.common.Utils;
import io.reliza.model.BranchData;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionType;

/**
 * Release references, the write path through GraphQL (TPF-306, design 3.5 and 3.6; tests T-2030 to T-2037 and
 * T-2044): what a create stores and answers, the write checks on both ends, the order of the checks, and the archive.
 * TPF-352 (T-4506, T-4507, T-4513): a link from a branch or feature set, stored, answered, beside a release link of
 * the same branch, and archived.
 */
class ReleaseReferenceWriteGraphqlTest extends ReleaseReferenceTestBase {

	@Test
	@SuppressWarnings("unchecked")
	void t2030_aPinIsStoredWithItsKeysAndWritesNeitherRelease() throws Exception {
		World w = world();
		Map<String, Object> d1Before = releaseState(w.d1());
		Map<String, Object> pBefore = releaseState(w.p100());
		signInAs(w.w());
		Map<String, Object> link = data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())), "createReleaseReference");

		assertEquals("PIN", link.get("targetMode"));
		assertEquals("ACTIVE", link.get("status"));
		assertEquals("DESCRIBES", link.get("type"));
		assertEquals(w.org().toString(), link.get("org"));
		assertEquals(w.d1().toString(), ((Map<String, Object>) link.get("source")).get("uuid"));
		assertEquals("1.0.0", ((Map<String, Object>) link.get("source")).get("version"));
		assertEquals(w.d().toString(), ((Map<String, Object>) link.get("sourceComponent")).get("uuid"));
		assertEquals(w.p().toString(), ((Map<String, Object>) link.get("targetComponent")).get("uuid"));
		assertEquals(w.p100().toString(), ((Map<String, Object>) link.get("targetRelease")).get("uuid"));
		assertNull(link.get("targetRange"));
		assertNull(link.get("rangeExtent"));
		assertNull(link.get("scope"), "a mutation answers without scope");
		assertEquals(w.w().getUuid().toString(), link.get("createdBy"));
		assertNotNull(link.get("createdDate"));

		Map<String, Object> rec = Utils.OM.readValue((String) row(uuidOf(link)).get("record"), Map.class);
		assertEquals(w.org().toString(), rec.get("org"));
		assertEquals("DESCRIBES", rec.get("type"));
		assertEquals("ACTIVE", rec.get("status"));
		assertEquals(w.d1().toString(), rec.get("sourceRelease"));
		assertEquals(w.d().toString(), rec.get("sourceComponent"));
		assertEquals(w.p().toString(), rec.get("targetComponent"));
		assertEquals(w.p100().toString(), rec.get("targetRelease"));
		assertNull(rec.get("targetRange"));
		assertEquals(w.w().getUuid().toString(), rec.get("createdBy"));
		assertEquals(0, revision(uuidOf(link)));

		assertEquals(d1Before, releaseState(w.d1()), "the source release is not written");
		assertEquals(pBefore, releaseState(w.p100()), "the target release is not written");
	}

	@Test
	void t2031_aRangeIsStoredAsWrittenWithItsExtent() throws Exception {
		World w = world();
		UUID q = product(w.org());
		UserData u = user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_WRITE,
				q, PermissionType.READ_WRITE));
		signInAs(u);
		Map<String, Object> bounded = data(create(range(w.d1(), w.p(), "vers:semver/>=1.0.0|<2.0.0")),
				"createReleaseReference");
		assertEquals("vers:semver/>=1.0.0|<2.0.0", bounded.get("targetRange"));
		assertEquals("RANGE", bounded.get("targetMode"));
		assertEquals("BOUNDED", bounded.get("rangeExtent"));
		assertNull(bounded.get("targetRelease"));
		assertTrue(((String) row(uuidOf(bounded)).get("record")).contains("vers:semver/>=1.0.0|<2.0.0"));
		Map<String, Object> standing = data(create(range(w.d1(), q, "vers:semver/>=1.0.0")), "createReleaseReference");
		assertEquals("vers:semver/>=1.0.0", standing.get("targetRange"));
		assertEquals("STANDING", standing.get("rangeExtent"));
	}

	@Test
	void t2032_readOnlyOnTheSourceIsRefused() throws Exception {
		World w = world();
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, w.p(), PermissionType.READ_WRITE)));
		assertEquals(NOT_AUTHORIZED, onlyError(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100()))));
		assertEquals(NOT_AUTHORIZED, onlyError(create(range(w.d1(), w.p(), "vers:semver/>=1.0.0"))));
		assertEquals(0, rowsOfOrg(w.org()));
	}

	@Test
	void t2033_readOnlyOnTheTargetIsRefused() throws Exception {
		World w = world();
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_ONLY)));
		assertEquals(NOT_AUTHORIZED, onlyError(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100()))));
		assertEquals(NOT_AUTHORIZED, onlyError(create(range(w.d1(), w.p(), "vers:semver/>=1.0.0"))));
		assertEquals(0, rowsOfOrg(w.org()));
	}

	@Test
	void t2034_writeOnAProductIsNotWriteOnItsComponents() throws Exception {
		World w = world();
		UUID q = product(w.org());
		UUID c = plainComponent(w.org());
		UUID c1 = release(w.org(), c, "1.0.0");
		bundle(q, c);
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, q, PermissionType.READ_WRITE)));
		assertEquals(NOT_AUTHORIZED, onlyError(create(pin(w.d1(), "DESCRIBES", c, c1))));
		assertEquals(0, rowsOfOrg(w.org()));
	}

	@Test
	void t2035_unknownAndForeignEndsAnswerOneTextAndTheSystemStateComesFirst() throws Exception {
		World w = world();
		World other = world();
		signInAs(w.w());
		List<Map<String, Object>> refused = List.of(
				pin(UUID.randomUUID(), "DESCRIBES", w.p(), w.p100()),
				pin(w.d1(), "DESCRIBES", UUID.randomUUID(), w.p100()),
				pin(w.d1(), "DESCRIBES", other.p(), other.p100()),
				pin(other.d1(), "DESCRIBES", w.p(), w.p100()));
		for (Map<String, Object> in : refused) {
			assertEquals(NOT_AUTHORIZED, onlyError(create(in)), in.toString());
		}
		assertEquals(0, rowsOfOrg(w.org()));
		assertEquals(0, rowsOfOrg(other.org()));

		Map<String, Object> existing = pin(w.d1(), "DESCRIBES", w.p(), w.p100());
		Map<String, Object> unknown = pin(UUID.randomUUID(), "DESCRIBES", w.p(), w.p100());
		licenseStatus.setSystemSealed(true);
		try {
			for (Map<String, Object> in : List.of(existing, unknown)) {
				String message = onlyError(create(in));
				assertTrue(message.startsWith("System is sealed"), message);
				assertFalse(message.contains(NOT_AUTHORIZED), "the system state is answered before any lookup: " + message);
			}
		} finally {
			licenseStatus.setSystemSealed(false);
		}
		licenseStatus.setLicenseValid(false);
		try {
			for (Map<String, Object> in : List.of(existing, unknown)) {
				String message = onlyError(create(in));
				assertTrue(message.startsWith("License is invalid"), message);
				assertFalse(message.contains(NOT_AUTHORIZED), message);
			}
		} finally {
			licenseStatus.setLicenseValid(true);
		}
		assertEquals(0, rowsOfOrg(w.org()));
	}

	@Test
	void t2036_archiveNeedsWriteOnBothEndsAndTheSystemStateComesFirst() throws Exception {
		World w = world();
		signInAs(w.w());
		UUID link = uuidOf(data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())), "createReleaseReference"));
		UserData readSource = user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, w.p(), PermissionType.READ_WRITE));
		UserData readTarget = user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_ONLY));
		for (UserData u : List.of(readSource, readTarget)) {
			signInAs(u);
			assertEquals(NOT_AUTHORIZED, onlyError(archive(link)));
		}
		signInAs(w.w());
		assertEquals(NOT_AUTHORIZED, onlyError(archive(UUID.randomUUID())));
		assertEquals("ACTIVE", status(link));
		assertEquals(0, revision(link));

		licenseStatus.setSystemSealed(true);
		try {
			for (UUID u : List.of(link, UUID.randomUUID())) {
				String message = onlyError(archive(u));
				assertTrue(message.startsWith("System is sealed"), message);
				assertFalse(message.contains(NOT_AUTHORIZED), message);
			}
		} finally {
			licenseStatus.setSystemSealed(false);
		}
		assertEquals("ACTIVE", status(link));
		assertEquals(0, revision(link));
	}

	@Test
	void t2037_archiveGoesThroughTheFunnelOnceAndThenAnswersAsItIs() throws Exception {
		World w = world();
		signInAs(w.w());
		UUID link = uuidOf(data(create(range(w.d1(), w.p(), "vers:semver/>=1.0.0")), "createReleaseReference"));
		Map<String, Object> archived = data(archive(link), "archiveReleaseReference");
		assertEquals("ARCHIVED", archived.get("status"));
		assertEquals(w.w().getUuid().toString(), archived.get("archivedBy"));
		assertNotNull(archived.get("archivedDate"));
		assertEquals("ARCHIVED", status(link));
		assertEquals(1, revision(link));
		assertEquals(List.of("ACTIVE"), auditedStatuses(link), "one audit row, holding the live state");
		Map<String, Object> before = row(link);

		Map<String, Object> again = data(archive(link), "archiveReleaseReference");
		assertEquals("ARCHIVED", again.get("status"));
		assertEquals(archived.get("archivedDate"), again.get("archivedDate"));
		assertEquals(before, row(link), "a second archive writes nothing");
		assertEquals(1, auditRows(link));
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> mapOf(Map<String, Object> link, String key) {
		return (Map<String, Object>) link.get(key);
	}

	private Map<String, Object> stored(UUID link) throws Exception {
		return Utils.OM.readValue((String) row(link).get("record"), Map.class);
	}

	@Test
	void t4506_aBranchLinkIsStoredWithItsBranchAndLifecycleAndWritesNeitherBranchNorRelease() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		BranchData branch = branchService.getBranchData(base).orElseThrow();
		UUID q = product(w.org());
		UUID q1 = release(w.org(), q, "1.0.0");
		Map<String, Object> branchBefore = branchState(base);
		Map<String, Object> d1Before = releaseState(w.d1());
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_WRITE,
				q, PermissionType.READ_WRITE)));

		Map<String, Object> link = data(create(branchRange(base, w.p(), "vers:semver/>=1.0.0")), "createReleaseReference");
		assertEquals("BRANCH", link.get("sourceKind"));
		assertEquals("ASSEMBLED", link.get("minLifecycle"));
		assertEquals(w.d1().toString(), mapOf(link, "source").get("uuid"),
				"a branch link is resolved on read, to the newest assembled release of its branch");
		assertEquals(Map.of("uuid", base.toString(), "name", branch.getName(), "type", "BASE", "status", "ACTIVE"),
				mapOf(link, "sourceBranch"));
		assertEquals(w.d().toString(), mapOf(link, "sourceComponent").get("uuid"));
		assertEquals("RANGE", link.get("targetMode"));
		Map<String, Object> record = stored(uuidOf(link));
		assertEquals(base.toString(), record.get("sourceBranch"));
		assertEquals(w.d().toString(), record.get("sourceComponent"));
		assertEquals("ASSEMBLED", record.get("minLifecycle"));
		assertNull(record.get("sourceRelease"));

		Map<String, Object> ready = data(create(with(branchPin(base, q, q1), "minLifecycle", "READY_TO_SHIP")),
				"createReleaseReference");
		assertEquals("READY_TO_SHIP", ready.get("minLifecycle"));
		assertEquals("READY_TO_SHIP", stored(uuidOf(ready)).get("minLifecycle"));
		assertEquals("PIN", ready.get("targetMode"));
		assertEquals(q1.toString(), mapOf(ready, "targetRelease").get("uuid"));

		assertEquals(branchBefore, branchState(base), "the branch row is not written");
		assertEquals(d1Before, releaseState(w.d1()), "a release of the branch is not written");
	}

	@Test
	@SuppressWarnings("unchecked")
	void t4507_aReleaseLinkAndABranchLinkOfOneBranchLiveSideBySide() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		UUID q = product(w.org());
		UUID q1 = release(w.org(), q, "1.0.0");
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_WRITE,
				q, PermissionType.READ_WRITE)));
		data(create(range(w.d1(), q, "vers:semver/>=1.0.0")), "createReleaseReference");
		data(create(branchRange(base, q, "vers:semver/>=1.0.0")), "createReleaseReference");
		data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())), "createReleaseReference");
		data(create(branchPin(base, w.p(), w.p100())), "createReleaseReference");
		assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM rearm.release_references WHERE record_data->>'org' = ?"
				+ " AND record_data->>'status' = 'ACTIVE'", Integer.class, w.org().toString()));

		String toRelease = "query($r: ID!) { releaseReferencesToRelease(releaseUuid: $r, type: DESCRIBES) { "
				+ LINK_FIELDS + " } }";
		for (UUID target : List.of(w.p100(), q1)) {
			ExecutionResult r = dgsQueryExecutor.execute(toRelease, Map.of("r", target.toString()));
			assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
			List<Map<String, Object>> links = (List<Map<String, Object>>) ((Map<String, Object>) r.getData())
					.get("releaseReferencesToRelease");
			assertEquals(Set.of("RELEASE", "BRANCH"), links.stream().map(l -> (String) l.get("sourceKind"))
					.collect(Collectors.toSet()), target.toString());
			assertEquals(2, links.size(), target.toString());
			for (Map<String, Object> l : links) {
				boolean branchLink = "BRANCH".equals(l.get("sourceKind"));
				assertEquals(w.d1().toString(), null == l.get("source") ? null : mapOf(l, "source").get("uuid"),
						"a release link names its release, a branch link the release it resolves to: the same here");
				assertEquals(branchLink ? base.toString() : null, null == l.get("sourceBranch") ? null
						: mapOf(l, "sourceBranch").get("uuid"));
				assertEquals(branchLink ? "ASSEMBLED" : null, l.get("minLifecycle"));
			}
		}
	}

	@Test
	void t4513_aBranchLinkIsArchivedWithWriteOnBothEndsOnlyAndOnce() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		signInAs(w.w());
		UUID link = uuidOf(data(create(branchPin(base, w.p(), w.p100())), "createReleaseReference"));
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_ONLY)));
		assertEquals(NOT_AUTHORIZED, onlyError(archive(link)));
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, w.p(), PermissionType.READ_WRITE)));
		assertEquals(NOT_AUTHORIZED, onlyError(archive(link)));
		assertEquals("ACTIVE", status(link));
		assertEquals(0, revision(link));

		signInAs(w.w());
		Map<String, Object> archived = data(archive(link), "archiveReleaseReference");
		assertEquals("ARCHIVED", archived.get("status"));
		assertEquals("BRANCH", archived.get("sourceKind"));
		assertEquals(base.toString(), mapOf(archived, "sourceBranch").get("uuid"));
		assertEquals(w.w().getUuid().toString(), archived.get("archivedBy"));
		assertNotNull(archived.get("archivedDate"));
		assertEquals(1, revision(link));
		assertEquals(List.of("ACTIVE"), auditedStatuses(link), "one audit row, holding the live state");
		Map<String, Object> before = row(link);
		Map<String, Object> again = data(archive(link), "archiveReleaseReference");
		assertEquals("ARCHIVED", again.get("status"));
		assertEquals(archived.get("archivedDate"), again.get("archivedDate"));
		assertEquals(before, row(link), "a second archive writes nothing");
		assertEquals(1, auditRows(link));
	}

	@Test
	void t2044_theFieldsAreForSignedInUsersOnly() throws Exception {
		ProgrammaticSchemaRegistry registry = new ProgrammaticSchemaRegistry();
		ObjectTypeDefinition mutation = (ObjectTypeDefinition) new SchemaParser()
				.parse(new String(new ClassPathResource("schema/user.graphqls").getInputStream().readAllBytes(),
						StandardCharsets.UTF_8))
				.getType("Mutation").orElseThrow();
		Set<String> declared = mutation.getFieldDefinitions().stream().map(f -> f.getName()).collect(Collectors.toSet());
		for (String m : List.of("createReleaseReference", "archiveReleaseReference")) {
			assertFalse(registry.allows(OperationDefinition.Operation.MUTATION, m), m);
			assertTrue(declared.contains(m), m);
		}
		ObjectTypeDefinition query = (ObjectTypeDefinition) new SchemaParser()
				.parse(new String(new ClassPathResource("schema/user.graphqls").getInputStream().readAllBytes(),
						StandardCharsets.UTF_8))
				.getType("Query").orElseThrow();
		Set<String> queries = query.getFieldDefinitions().stream().map(f -> f.getName()).collect(Collectors.toSet());
		for (String q : List.of("releaseReferencesOfSource", "releaseReferencesToRelease",
				"releaseReferencesToComponent", "releaseReferencesOfSourceBranch")) {
			assertFalse(registry.allows(OperationDefinition.Operation.QUERY, q), q);
			assertTrue(queries.contains(q), q);
		}

		World w = world();
		signInAs(w.w());
		UUID link = uuidOf(data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())), "createReleaseReference"));
		Map<String, Object> another = pin(w.d1(), "DESCRIBES", w.p(), w.p150());

		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		ExecutionResult anonymous = create(another);
		assertFalse(anonymous.getErrors().isEmpty());
		assertEquals(1, rowsOfOrg(w.org()));

		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new TestingAuthenticationToken("tpf306", "n/a", "ROLE_USER"));
		SecurityContextHolder.setContext(ctx);
		assertTrue(ctx.getAuthentication().isAuthenticated());
		assertEquals(NOT_AUTHORIZED, onlyError(create(another)));
		assertEquals(NOT_AUTHORIZED, onlyError(archive(link)));
		assertEquals(NOT_AUTHORIZED, onlyError(dgsQueryExecutor.execute(
				"query($r: ID!) { releaseReferencesOfSource(releaseUuid: $r) { uuid } }", Map.of("r", w.d1().toString()))));
		assertEquals(NOT_AUTHORIZED, onlyError(dgsQueryExecutor.execute(
				"query($r: ID!) { releaseReferencesToRelease(releaseUuid: $r, type: DESCRIBES) { uuid } }",
				Map.of("r", w.p100().toString()))));
		assertEquals(NOT_AUTHORIZED, onlyError(dgsQueryExecutor.execute(
				"query($c: ID!) { releaseReferencesToComponent(componentUuid: $c, type: DESCRIBES) { hasMore } }",
				Map.of("c", w.p().toString()))));
		assertEquals(1, rowsOfOrg(w.org()));
		assertEquals("ACTIVE", status(link));
	}
}
