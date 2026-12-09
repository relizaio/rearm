/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.SbomUpdateNotPermittedException;
import io.reliza.service.SbomUpdateGuard.UploadKind;
import io.reliza.service.SbomWriteAuthority;

/**
 * FDAW-53 ARCHITECTURE r3 3.8, cell G1 (REQ-38): rule B's holder walk counts the release's component
 * among the holders of a release SBOM identity's own row for the engine's upload, whether or not anything
 * lists the row, and for that row only; every other holder of the serial still gates.
 *
 * <p>The world's S has one row X at version 1, not a copy; each case unlists X from A's release first, so
 * nothing lists it. The engine is a test authority with no organization-wide write, write on its component
 * only, and an identity holder (its component) for its identity row only.
 */
class SbomUpdateGuardIdentityRowTest extends SbomUpdateGuardTestBase {

	/** The engine's shape (SyntheticWriteAuthority) for one upload: {@code component}, identity row {@code row}. */
	private record Engine(UUID component, UUID identityRow) implements SbomWriteAuthority {
		@Override public boolean orgWideWrite() { return false; }
		@Override public boolean canWrite(UUID c) { return component.equals(c); }
		@Override public String describe() { return "TEST:ENGINE:" + component; }
		@Override public UUID identityHolderOf(UUID row) {
			return null != identityRow && identityRow.equals(row) ? component : null;
		}
	}

	/** The world with X unlisted from A's release: S has one row, X, that nothing lists. */
	private World unlistedWorld() throws Exception {
		World w = world();
		unlistDirectly(w.releaseA(), w.x());
		assertEquals(List.of(), List.copyOf(guard.holdersOfArtifact(w.org().getUuid(), w.x()).components()));
		return w;
	}

	private UploadKind version2(World w, SbomWriteAuthority authority) throws Exception {
		return updateGuard.refuseUnauthorizedUpdate(w.org().getUuid(), w.serial(), w.serial().toString(), 2,
				authority, "urn:uuid:" + w.serial());
	}

	@Test
	void theEngineOnTheIdentitysOwnUnlistedRowIsAnAuthor() throws Exception {
		World w = unlistedWorld();

		assertEquals(UploadKind.AUTHOR, version2(w, new Engine(w.a().getUuid(), w.x())));
	}

	/**
	 * A re-upload (version 1, not above the recorded one) of the identity's own unlisted row is classified by
	 * the same walk (authorizesReupload): the identity holder makes the engine its AUTHOR; without it, nothing
	 * authorizes and it is a COPY. Mutation round 2 (G04: identity holder counted for the update walk only).
	 */
	@Test
	void aReuploadOfTheIdentitysOwnUnlistedRowIsTheEnginesAuthorAndOtherwiseACopy() throws Exception {
		World w = unlistedWorld();

		assertEquals(UploadKind.AUTHOR, version1(w, new Engine(w.a().getUuid(), w.x())));
		assertEquals(UploadKind.COPY, version1(w, new Engine(w.a().getUuid(), null)));
	}

	private UploadKind version1(World w, SbomWriteAuthority authority) throws Exception {
		return updateGuard.refuseUnauthorizedUpdate(w.org().getUuid(), w.serial(), w.serial().toString(), 1,
				authority, "urn:uuid:" + w.serial());
	}

	@Test
	void theEngineWithNoIdentityRowIsRefusedOnAnUnlistedSerial() throws Exception {
		World w = unlistedWorld();

		assertThrows(SbomUpdateNotPermittedException.class, () -> version2(w, new Engine(w.a().getUuid(), null)));
	}

	@Test
	void theEngineWhoseIdentityRowIsOfAnotherSerialIsRefused() throws Exception {
		World w = unlistedWorld();
		UUID z = bomArtifact(w.org().getUuid(), UUID.randomUUID(), "1");

		assertThrows(SbomUpdateNotPermittedException.class, () -> version2(w, new Engine(w.a().getUuid(), z)));
	}

	@Test
	void aSecondRowOfTheSerialHeldByAnotherComponentRefusesTheEngine() throws Exception {
		World w = unlistedWorld();
		UUID second = bomArtifact(w.org().getUuid(), w.serial(), "1");
		listDirectly(w.releaseB(), second);

		assertThrows(SbomUpdateNotPermittedException.class,
				() -> version2(w, new Engine(w.a().getUuid(), w.x())));
	}

	@Test
	void aSecondRowOfTheSerialHeldByTheEnginesOwnComponentStillPasses() throws Exception {
		World w = unlistedWorld();
		UUID second = bomArtifact(w.org().getUuid(), w.serial(), "1");
		listDirectly(release(w.org(), w.a(), List.of()), second);

		assertEquals(UploadKind.AUTHOR, version2(w, new Engine(w.a().getUuid(), w.x())));
	}

	/**
	 * The identity's own row listed on another component's release (a copy attached elsewhere, THREAT_MODEL r2
	 * residual): its holder still gates, so the engine of A is refused and the engine of B, which writes that
	 * holder, passes. Mutation round 3 (M-1, X06: the row's own holders dropped when the identity holder is added).
	 */
	@Test
	void theIdentitysOwnRowHeldByAnotherComponentRefusesTheEngine() throws Exception {
		World w = unlistedWorld();
		listDirectly(w.releaseB(), w.x());

		assertThrows(SbomUpdateNotPermittedException.class,
				() -> version2(w, new Engine(w.a().getUuid(), w.x())));
		assertEquals(UploadKind.AUTHOR, version2(w, new Engine(w.b().getUuid(), w.x())));
	}

	/**
	 * The identity's own row named by a source code entry of another organization: its holders do not resolve,
	 * and the identity holder does not stand in for them, so the engine is refused. Mutation round 3 (M-2, X02:
	 * the identity holder counted before the unresolved exit).
	 */
	@Test
	void theIdentitysOwnRowWithUnresolvedHoldersRefusesTheEngine() throws Exception {
		World w = unlistedWorld();
		UUID foreignOrg = testInitializer.obtainOrganization().getUuid();
		jdbcTemplate.update("INSERT INTO rearm.source_code_entries (uuid, record_data) VALUES (?, cast(? as jsonb))",
				UUID.randomUUID(), "{\"org\":\"" + foreignOrg + "\",\"commit\":\""
						+ UUID.randomUUID().toString().replace("-", "") + "\",\"artifacts\":[{\"artifactUuid\":\""
						+ w.x() + "\"}]}");
		assertTrue(guard.holdersOfArtifact(w.org().getUuid(), w.x()).unresolved());

		assertThrows(SbomUpdateNotPermittedException.class,
				() -> version2(w, new Engine(w.a().getUuid(), w.x())));
	}
}
