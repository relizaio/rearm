/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import io.reliza.exceptions.InvalidInputException;
import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.UserPermission.PermissionType;

/**
 * Release references, the steps of the fetcher in order (TPF-306, design 3.5; mutation round): each of K2 to K7 from
 * both sides, called on the bean with the arguments of a field, because the handler answers every one of the
 * refusals with the same {@code Not authorized}. Each refusal is the one thing wrong with the call: an end that is
 * null, gone, or without an organization, or of another one, in the release or in either component. K3 comes before
 * any argument is converted, K5 before any object is read, K7 before the permissions. TPF-352 (T-4512): the shape of
 * the source is refused at K4, and a source branch is loaded, compared and authorized at K6 to K8 as a source release.
 */
class ReleaseReferenceFetcherStepsTest extends ReleaseReferenceTestBase {

	@Autowired private ReleaseReferenceDataFetcher fetcher;

	private static final String MISSING_END = "release reference: an end of the link is missing";
	private static final String ORGS = "release reference: the ends of the link are of different organizations";
	private static final String NO_USER = "release reference: no user for the token";
	private static final String NOT_USER_TOKEN = "release reference: not a signed-in user";
	private static final String LINK_MISSING = "release reference: the link or an end of it is missing";
	private static final String LINK_ORGS = "release reference: the link and its ends are of different organizations";

	private DgsDataFetchingEnvironment dfe(String argument, Object value) {
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument(argument)).thenReturn(value);
		return dfe;
	}

	private void callCreate(Object input) throws RelizaException {
		fetcher.createReleaseReference(dfe("input", input));
	}

	private void callArchive(Object uuid) throws RelizaException {
		fetcher.archiveReleaseReference(dfe("uuid", uuid));
	}

	private String refusedCreate(Object input) {
		return assertThrows(AccessDeniedException.class, () -> callCreate(input), String.valueOf(input)).getMessage();
	}

	private String refusedArchive(Object uuid) {
		return assertThrows(AccessDeniedException.class, () -> callArchive(uuid), String.valueOf(uuid)).getMessage();
	}

	private void edit(String table, UUID row, String key, String value) {
		jdbc.update("UPDATE rearm." + table + " SET record_data = jsonb_set(record_data, CAST(? AS text[]),"
				+ " to_jsonb(CAST(? AS text))) WHERE uuid = ?", "{" + key + "}", value, row);
	}

	private void remove(String table, UUID row, String key) {
		jdbc.update("UPDATE rearm." + table + " SET record_data = record_data - ? WHERE uuid = ?", key, row);
	}

	private Map<String, Object> good(World w) {
		return pin(w.d1(), "DESCRIBES", w.p(), w.p100());
	}

	// ---------- K2 and the method security ----------

	@Test
	void aCallWithNoAuthenticationIsRefusedByTheMethodSecurityBeforeAnyStep() throws Exception {
		World w = world();
		SecurityContextHolder.clearContext();
		int rows = rowsOfOrg(w.org());
		AuthenticationCredentialsNotFoundException c = assertThrows(AuthenticationCredentialsNotFoundException.class,
				() -> callCreate(good(w)));
		assertEquals("An Authentication object was not found in the SecurityContext", c.getMessage());
		assertThrows(AuthenticationCredentialsNotFoundException.class, () -> callArchive(UUID.randomUUID()));
		assertEquals(rows, rowsOfOrg(w.org()));
	}

	@Test
	void anAuthenticationThatIsNotAUsersTokenIsRefusedAtK2() throws Exception {
		World w = world();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new UsernamePasswordAuthenticationToken("someone", "x", List.of(new SimpleGrantedAuthority("USER"))));
		SecurityContextHolder.setContext(ctx);
		assertEquals(NOT_USER_TOKEN, refusedCreate(good(w)));
		assertEquals(NOT_USER_TOKEN, refusedArchive(UUID.randomUUID().toString()));
	}

	// ---------- K3 before K4 ----------

	@Test
	void theStateOfTheSystemIsAnsweredBeforeAnyArgumentIsConverted() throws Exception {
		World w = world();
		signInAs(w.w());
		licenseStatus.setSystemSealed(true);
		try {
			RelizaException c = assertThrows(RelizaException.class, () -> callCreate(Map.of("sourceRelease", "not a uuid")));
			assertTrue(c.getMessage().startsWith("System is sealed"), c.getMessage());
			RelizaException a = assertThrows(RelizaException.class, () -> callArchive("not a uuid"));
			assertTrue(a.getMessage().startsWith("System is sealed"), a.getMessage());
		} finally {
			licenseStatus.setSystemSealed(false);
		}
		licenseStatus.setLicenseValid(false);
		try {
			RelizaException c = assertThrows(RelizaException.class, () -> callCreate(Map.of("sourceRelease", "not a uuid")));
			assertTrue(c.getMessage().startsWith("License is invalid"), c.getMessage());
		} finally {
			licenseStatus.setLicenseValid(true);
		}
	}

	// ---------- K4 ----------

	@Test
	void anArgumentThatDoesNotFitItsTypeIsAnInvalidInputAndNeverReachesTheUser() throws Exception {
		World w = world();
		signInAs(w.w());
		assertInstanceOf(InvalidInputException.class,
				assertThrows(RuntimeException.class, () -> callCreate(Map.of("sourceRelease", "not a uuid"))));
		assertInstanceOf(InvalidInputException.class, assertThrows(RuntimeException.class, () -> callArchive("not a uuid")));
		assertInstanceOf(InvalidInputException.class, assertThrows(RuntimeException.class, () -> callArchive(42)));
	}

	/** The reason of a create refused by a rule. */
	private Reason refusedByRule(Object input) {
		return assertThrows(ReleaseReferenceRefusedException.class, () -> callCreate(input), String.valueOf(input))
				.getReason();
	}

	@Test
	void bothSourcesOrNeitherAreRefusedAtK4AfterTheSystemStateAndBeforeTheUser() throws Exception {
		World w = world();
		Map<String, Object> neither = new LinkedHashMap<>(good(w));
		neither.remove("sourceRelease");
		Map<String, Object> both = with(good(w), "sourceBranch", baseBranch(w.d()).toString());
		Map<String, Object> unknownBoth = with(pin(UUID.randomUUID(), "DESCRIBES", UUID.randomUUID(), UUID.randomUUID()),
				"sourceBranch", UUID.randomUUID().toString());
		signInAs(user(w.org(), Map.of()));
		licenseStatus.setSystemSealed(true);
		try {
			for (Map<String, Object> in : List.of(neither, both)) {
				RelizaException sealed = assertThrows(RelizaException.class, () -> callCreate(in));
				assertTrue(sealed.getMessage().startsWith("System is sealed"), sealed.getMessage());
			}
		} finally {
			licenseStatus.setSystemSealed(false);
		}
		// a user with no grant at all, and then no user: the shape is answered before the user or any row is read
		for (Map<String, Object> in : List.of(neither, both, unknownBoth, with(neither, "minLifecycle", "DRAFT"))) {
			assertEquals(Reason.SOURCE_REQUIRED, refusedByRule(in));
		}
		doReturn(Optional.empty()).when(userService).getUserDataByAuth(any());
		assertEquals(Reason.SOURCE_REQUIRED, refusedByRule(unknownBoth));
		assertEquals(Reason.SOURCE_REQUIRED, refusedByRule(neither));
		assertEquals(0, rowsOfOrg(w.org()));
	}

	@Test
	void aSourceBranchIsLoadedComparedAndAuthorizedAsASourceRelease() throws Exception {
		World w = world();
		World other = world();
		UUID base = baseBranch(w.d());
		signInAs(w.w());
		assertEquals(MISSING_END, refusedCreate(branchPin(UUID.randomUUID(), w.p(), w.p100())));
		UUID orphan = featureBranch(w.d());
		edit("branches", orphan, "component", UUID.randomUUID().toString());
		assertEquals(MISSING_END, refusedCreate(branchPin(orphan, w.p(), w.p100())));
		assertEquals(ORGS, refusedCreate(branchPin(baseBranch(other.d()), w.p(), w.p100())));
		UUID foreign = featureBranch(w.d());
		edit("branches", foreign, "org", other.org().toString());
		assertEquals(ORGS, refusedCreate(branchPin(foreign, w.p(), w.p100())));
		UUID noOrg = featureBranch(w.d());
		remove("branches", noOrg, "org");
		assertEquals(ORGS, refusedCreate(branchPin(noOrg, w.p(), w.p100())));
		// K8: write on the branch's component and on the target, each alone, then both
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_ONLY)));
		String permission = refusedCreate(branchPin(base, w.p(), w.p100()));
		assertTrue(!ORGS.equals(permission) && !MISSING_END.equals(permission), permission);
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, w.p(), PermissionType.READ_WRITE)));
		refusedCreate(branchPin(base, w.p(), w.p100()));
		assertEquals(0, rowsOfOrg(w.org()));
		signInAs(w.w());
		callCreate(branchPin(base, w.p(), w.p100()));
		assertEquals(1, rowsOfOrg(w.org()));
	}

	@Test
	void aBranchThatIsMissingForeignOrNotWritableIsOneAnswerThroughTheEndpoint() throws Exception {
		World w = world();
		World other = world();
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, w.p(), PermissionType.READ_WRITE)));
		// unknown, of another organization, of a component the user only reads, of one the user has no grant on
		UUID ungranted = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		for (UUID branch : List.of(UUID.randomUUID(), baseBranch(other.d()), baseBranch(w.d()), baseBranch(ungranted))) {
			assertEquals(NOT_AUTHORIZED, onlyError(create(branchPin(branch, w.p(), w.p100()))), branch.toString());
		}
		assertEquals(0, rowsOfOrg(w.org()));
	}

	// ---------- K5 ----------

	@Test
	void aTokenWithNoUserIsRefusedBeforeAnyObjectIsRead() throws Exception {
		World w = world();
		signInAs(w.w());
		doReturn(Optional.empty()).when(userService).getUserDataByAuth(any());
		assertEquals(NO_USER, refusedCreate(good(w)));
		assertEquals(NO_USER, refusedCreate(pin(UUID.randomUUID(), "DESCRIBES", UUID.randomUUID(), UUID.randomUUID())));
		assertEquals(NO_USER, refusedArchive(UUID.randomUUID().toString()));
		assertEquals(0, rowsOfOrg(w.org()));
	}

	// ---------- K6 ----------

	@Test
	void aMissingOrNullEndOfACreateIsRefusedAtK6() throws Exception {
		World w = world();
		signInAs(w.w());
		Map<String, Object> noTarget = new LinkedHashMap<>(good(w));
		noTarget.remove("targetComponent");
		assertEquals(MISSING_END, refusedCreate(noTarget));
		assertEquals(MISSING_END, refusedCreate(with(good(w), "sourceRelease", UUID.randomUUID().toString())));
		assertEquals(MISSING_END, refusedCreate(with(good(w), "targetComponent", UUID.randomUUID().toString())));
		UUID orphan = release(w.org(), w.d(), "7.0.0");
		edit("releases", orphan, "component", UUID.randomUUID().toString());
		assertEquals(MISSING_END, refusedCreate(with(good(w), "sourceRelease", orphan.toString())));
		UUID noComponent = release(w.org(), w.d(), "7.1.0");
		remove("releases", noComponent, "component");
		assertEquals(MISSING_END, refusedCreate(with(good(w), "sourceRelease", noComponent.toString())));
		assertEquals(0, rowsOfOrg(w.org()));
	}

	@Test
	void aLinkOrAnEndOfAnArchiveThatIsMissingIsRefusedAtK6() throws Exception {
		World w = world();
		signInAs(w.w());
		assertEquals(LINK_MISSING, refusedArchive(UUID.randomUUID().toString()));
		UUID noSource = insert(w.org(), "DESCRIBES", "ACTIVE", w.d1(), UUID.randomUUID(), w.p(), w.p100(), null);
		assertEquals(LINK_MISSING, refusedArchive(noSource.toString()));
		UUID noTarget = insert(w.org(), "DESCRIBES", "ACTIVE", release(w.org(), w.d(), "8.0.0"), w.d(), UUID.randomUUID(),
				UUID.randomUUID(), null);
		assertEquals(LINK_MISSING, refusedArchive(noTarget.toString()));
		assertEquals("ACTIVE", status(noSource));
		assertEquals("ACTIVE", status(noTarget));
	}

	// ---------- K7 ----------

	@Test
	void anEndOfAnotherOrganizationOrWithNoneIsRefusedAtK7ForEachEndAlone() throws Exception {
		World w = world();
		signInAs(w.w());
		UUID other = UUID.randomUUID();
		UUID sourceOf = release(w.org(), w.d(), "7.0.0");
		edit("releases", sourceOf, "org", other.toString());
		assertEquals(ORGS, refusedCreate(with(good(w), "sourceRelease", sourceOf.toString())));
		UUID noOrg = release(w.org(), w.d(), "7.1.0");
		remove("releases", noOrg, "org");
		assertEquals(ORGS, refusedCreate(with(good(w), "sourceRelease", noOrg.toString())));

		World second = world();
		signInAs(second.w());
		edit("components", second.p(), "org", other.toString());
		assertEquals(ORGS, refusedCreate(good(second)), "the target component is of another organization");

		World third = world();
		signInAs(third.w());
		edit("components", third.d(), "org", other.toString());
		assertEquals(ORGS, refusedCreate(good(third)), "the source component is of another organization");
		assertEquals(0, rowsOfOrg(w.org()));
	}

	@Test
	void theOrganizationsAreCheckedBeforeThePermissionsEvenForAUserWithoutAny() throws Exception {
		World w = world();
		UUID nobody = user(w.org(), Map.of()).getUuid();
		signInAs(userService.getUserData(nobody).orElseThrow());
		UUID sourceOf = release(w.org(), w.d(), "7.0.0");
		edit("releases", sourceOf, "org", UUID.randomUUID().toString());
		assertEquals(ORGS, refusedCreate(with(good(w), "sourceRelease", sourceOf.toString())));
		String permission = refusedCreate(good(w));
		assertTrue(!ORGS.equals(permission) && !MISSING_END.equals(permission), permission);
	}

	@Test
	void anArchiveOfALinkWhoseOrganizationIsNotThatOfEachEndIsRefusedAtK7() throws Exception {
		World w = world();
		signInAs(w.w());
		UUID link = insert(w.org(), "DESCRIBES", "ACTIVE", w.d1(), w.d(), w.p(), w.p100(), null);
		edit("release_references", link, "org", UUID.randomUUID().toString());
		assertEquals(LINK_ORGS, refusedArchive(link.toString()));
		assertEquals("ACTIVE", status(link));
		World second = world();
		signInAs(second.w());
		UUID l2 = insert(second.org(), "DESCRIBES", "ACTIVE", second.d1(), second.d(), second.p(), second.p100(), null);
		edit("components", second.p(), "org", UUID.randomUUID().toString());
		assertEquals(LINK_ORGS, refusedArchive(l2.toString()), "the target component is of another organization");
		World third = world();
		signInAs(third.w());
		UUID l3 = insert(third.org(), "DESCRIBES", "ACTIVE", third.d1(), third.d(), third.p(), third.p100(), null);
		edit("components", third.d(), "org", UUID.randomUUID().toString());
		assertEquals(LINK_ORGS, refusedArchive(l3.toString()), "the source component is of another organization");
		assertEquals("ACTIVE", status(l2));
		assertEquals("ACTIVE", status(l3));
	}

	// ---------- K8: the permission on each end ----------

	@Test
	void writeOnOneEndAloneIsNotEnoughForACreateOrAnArchive() throws Exception {
		World w = world();
		UUID link = insert(w.org(), "DESCRIBES", "ACTIVE", w.d1(), w.d(), w.p(), w.p100(), null);
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_ONLY)));
		refusedCreate(good(w));
		refusedArchive(link.toString());
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, w.p(), PermissionType.READ_WRITE)));
		refusedCreate(good(w));
		refusedArchive(link.toString());
		assertEquals("ACTIVE", status(link));
		assertEquals(1, rowsOfOrg(w.org()));
	}
}
