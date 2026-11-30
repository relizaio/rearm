/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.CommonVariables;
import io.reliza.common.Utils;
import io.reliza.common.oss.LicensingConstants;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseSbomVersionData;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.model.SbomProfileData;
import io.reliza.model.ScopedSettingsSource;
import io.reliza.model.SettingsScope;
import io.reliza.repositories.ReleaseSbomRepository;
import io.reliza.repositories.SbomProfileRepository;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;
import io.reliza.service.ReleaseSbomService.VersionWrite;
import io.reliza.service.SbomProfileResolver.SbomProfileResolution;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-7 row 3: {@link ReleaseSbomService#ensureVersion} over the test database: one head and one version row
 * per content change, reuse on equal content, an in-place revision of the same artifact row whose earlier
 * version stays readable, needsBind from the release row, and rows that commit on their own.
 */
class ReleaseSbomServiceIntegrationTest extends ReleaseSbomIntegrationTestBase {

	@Autowired PlatformTransactionManager transactionManager;
	@Autowired SbomProfileRepository sbomProfileRepository;
	@Autowired SbomProfileResolver sbomProfileResolver;
	@Autowired ReleaseSbomRepository releaseSbomRepository;

	@Test
	void oneHeadAndAVersionPerContentChangeOnOneArtifactRow() throws Exception {
		World w = componentRelease("pkg:generic/pump@1.0.0");
		SbomProfileData recipe = SbomProfileData.builtInDefault(org.getUuid());
		recipe.setUuid(UUID.randomUUID());
		recipe.setRevision(5);
		JsonNode d1 = doc("pkg:generic/pump@1.0.0");

		EnsureOutcome first = ensure(w.release(), d1, ReleaseSbomWriter.pkg(recipe));
		ReleaseSbomRef p1 = first.pin();
		assertTrue(first.created());
		List<Map<String, Object>> heads = headRows(w.release());
		assertEquals(1, heads.size());
		assertEquals(p1.serial(), heads.get(0).get("uuid"), "the serial is the head uuid");
		assertEquals(PROFILE, heads.get(0).get("profile_name"));
		assertEquals(1, heads.get(0).get("latest_version"));
		List<Map<String, Object>> rows = versionRows(p1.serial());
		assertEquals(1, rows.size());
		ArtifactData stored = artifactService.getArtifactData(p1.artifact()).orElseThrow();
		String sha1 = TeaPublicationService.digestOf(stored, DigestScope.AS_UPLOADED).orElseThrow();
		assertEquals(sha1, rows.get(0).get("sha256"));
		assertEquals(sha1, p1.sha256());
		assertEquals(TeaCollectionAssembler.contentDigest(d1), rows.get(0).get("content_digest"));
		assertEquals(p1.artifact(), rows.get(0).get("artifact"));
		String record = (String) rows.get(0).get("record");
		assertTrue(record.contains("\"writer\": \"PACKAGE\"") || record.contains("\"writer\":\"PACKAGE\""), record);
		assertTrue(record.contains(recipe.getUuid().toString()), record);
		assertTrue(record.contains("\"recipeRevision\": 5") || record.contains("\"recipeRevision\":5"), record);
		assertEquals("urn:uuid:" + p1.serial(), "urn:uuid:" + stored.getInternalBom().id());

		// needsBind follows the release row's synthetic list
		assertTrue(first.needsBind());
		EnsureOutcome same = ensure(w.release(), doc("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(recipe));
		assertFalse(same.created());
		assertEquals(p1, same.pin());
		assertTrue(same.needsBind(), "not bound yet");
		bind(w.release(), p1.artifact());
		assertFalse(ensure(w.release(), d1, ReleaseSbomWriter.pkg(recipe)).needsBind(), "bound by the caller");
		assertEquals(1, versionRows(p1.serial()).size(), "equal content wrote nothing");

		// changed content: version 2 on the same row, the head moves, version 1 stays readable
		UUID publication = UUID.randomUUID();
		EnsureOutcome bumped = ensure(w.release(), doc("pkg:generic/pump@1.0.0", "pkg:generic/seal@2"),
				ReleaseSbomWriter.tea(publication, recipe));
		ReleaseSbomRef p2 = bumped.pin();
		assertEquals(p1.serial(), p2.serial());
		assertEquals(2, p2.version());
		assertEquals(p1.artifact(), p2.artifact());
		assertFalse(bumped.needsBind(), "the same bound row");
		assertEquals(2, headRows(w.release()).get(0).get("latest_version"));
		assertEquals(2, versionRows(p1.serial()).size());
		assertTrue(((String) versionRows(p1.serial()).get(1).get("record")).contains("TEA"));
		ArtifactData v1 = artifactService.getArtifactDataByVersion(p1.artifact(), 1).orElseThrow();
		assertEquals(sha1, TeaPublicationService.digestOf(v1, DigestScope.AS_UPLOADED).orElseThrow(),
				"the version 1 snapshot keeps version 1's digest");
		assertEquals(TeaCollectionAssembler.contentDigest(d1),
				TeaPublicationService.systemTagValue(v1, CommonVariables.TEA_CONTENT_DIGEST_TAG_KEY).orElseThrow(),
				"and version 1's tags");
		assertFalse(TeaPublicationService.systemTagValue(v1, CommonVariables.TEA_PUBLICATION_TAG_KEY).isPresent());
		ArtifactData v2 = artifactService.getArtifactData(p1.artifact()).orElseThrow();
		assertEquals(p2.sha256(), TeaPublicationService.digestOf(v2, DigestScope.AS_UPLOADED).orElseThrow());
		assertEquals(publication.toString(),
				TeaPublicationService.systemTagValue(v2, CommonVariables.TEA_PUBLICATION_TAG_KEY).orElseThrow());
		assertEquals(p1, releaseSbomService.pinOf(p1.serial(), 1).orElseThrow());
		assertEquals(p2, releaseSbomService.latestPin(w.release(), PROFILE).orElseThrow());
	}

	/**
	 * FDAW-53 ARCHITECTURE r3 3.8, cell I1 (REQ-37): a bump on a row nothing lists. The identity's version 1 is
	 * never bound, and changed content is still stored as version 2 on the same row (the engine's upload counts
	 * the release's component among the identity row's holders), with version 1 readable by version.
	 */
	@Test
	void aBumpOnAnUnlistedIdentityRowStoresTheNextVersionOnTheSameRow() throws Exception {
		World w = componentRelease("pkg:generic/pump@1.0.0");
		EnsureOutcome first = ensure(w.release(), doc("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null));
		ReleaseSbomRef p1 = first.pin();
		assertEquals(1, p1.version());
		assertTrue(first.needsBind());
		String sha1 = p1.sha256();

		EnsureOutcome bumped = ensure(w.release(), doc("pkg:generic/pump@1.0.0", "pkg:generic/seal@2"),
				ReleaseSbomWriter.pkg(null));

		ReleaseSbomRef p2 = bumped.pin();
		assertTrue(bumped.created());
		assertEquals(p1.serial(), p2.serial());
		assertEquals(p1.artifact(), p2.artifact());
		assertEquals(2, p2.version());
		assertTrue(bumped.needsBind(), "still unbound");
		assertEquals(2, versionRows(p1.serial()).size());
		assertEquals(2, headRows(w.release()).get(0).get("latest_version"));
		ArtifactData v1 = artifactService.getArtifactDataByVersion(p1.artifact(), 1).orElseThrow();
		assertEquals(sha1, TeaPublicationService.digestOf(v1, DigestScope.AS_UPLOADED).orElseThrow(),
				"version 1 keeps its own digest");
		assertEquals(p1, releaseSbomService.pinOf(p1.serial(), 1).orElseThrow());
	}

	/**
	 * FDAW-53 ARCHITECTURE r3 3.8, cell I2 (REQ-38): {@code existsByReleaseAndArtifact} answers true only for the
	 * release whose head names the row, and only for that row.
	 */
	@Test
	void existsByReleaseAndArtifactAnswersTheHeadsOwnReleaseAndRowOnly() throws Exception {
		World w = componentRelease("pkg:generic/pump@1.0.0");
		World other = componentRelease("pkg:generic/valve@1.0.0");
		ReleaseSbomRef p1 = ensure(w.release(), doc("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null)).pin();

		assertTrue(releaseSbomRepository.existsByReleaseAndArtifact(w.release(), p1.artifact()));
		assertFalse(releaseSbomRepository.existsByReleaseAndArtifact(other.release(), p1.artifact()));
		assertFalse(releaseSbomRepository.existsByReleaseAndArtifact(w.release(), UUID.randomUUID()));
	}

	/**
	 * FDAW-19 row 16 (REQ-5, REQ-6, F-13 item 4): an identity minted under fda with B5's stored row keeps its serial
	 * once the migration retires the row and the built-in resolves: a document merged under the built-in with a
	 * different digest is version 2, an identical one stays version 1.
	 */
	@Test
	void anFdaIdentityMintedUnderB5sRowKeepsItsSerialUnderTheBuiltIn() throws Exception {
		World w = componentRelease("pkg:generic/infuser@1.0.0");
		jdbc.update("DELETE FROM rearm.sbom_profiles WHERE org = ? AND name = 'fda'", org.getUuid());
		UUID b5Row = UUID.randomUUID();
		Map<String, Object> b5 = new LinkedHashMap<>();
		b5.put("uuid", b5Row.toString());
		b5.put("org", org.getUuid().toString());
		b5.put("scope", "ORGANIZATION");
		b5.put("object", null);
		b5.put("name", "fda");
		b5.put("description", SbomProfilesMigrationTest.B5_DESCRIPTION);
		b5.put("mode", null);
		b5.put("followedPerspective", null);
		b5.put("dependencyDepth", "FULL");
		b5.put("optionalDependencies", "INCLUDE");
		b5.put("structure", "FLAT");
		b5.put("sources", List.of("DELIVERABLE", "RELEASE", "SOURCE_CODE"));
		b5.put("excludedCoverage", List.of("DEV", "TEST"));
		b5.put("supportMetadata", "INCLUDE");
		b5.put("internalMetadata", "EXCLUDE");
		b5.put("vulnerabilityDocuments", "NONE");
		jdbc.update("INSERT INTO rearm.sbom_profiles (uuid, org, scope, object, name, revision, record_data) VALUES "
				+ "(?, ?, 'ORGANIZATION', NULL, 'fda', 0, ?::jsonb)", b5Row, org.getUuid(),
				Utils.OM.writeValueAsString(b5));
		SbomProfileData stored = SbomProfileData.dataFromRecord(sbomProfileRepository.findById(b5Row).orElseThrow());

		// a document whose optional node the built-in's RUNTIME_ONLY leaves out
		JsonNode underB5 = doc("pkg:generic/infuser@1.0.0", "pkg:generic/optional-plugin@1.0.0");
		ReleaseSbomRef minted = ensureNamed(w.release(), "fda", underB5, ReleaseSbomWriter.pkg(stored)).pin();
		assertEquals(1, minted.version());
		bind(w.release(), minted.artifact());

		jdbc.execute(SbomProfilesMigrationTest.migrationSql());
		assertTrue(sbomProfileRepository.findById(b5Row).isEmpty(), "the migration retired B5's row");
		SbomProfileData builtIn = SbomProfileData.builtInFda(org.getUuid());
		if (!LicensingConstants.isOssEdition()) {
			SbomProfileResolution r = sbomProfileResolver.effectiveOfScope(org.getUuid(),
					SettingsScope.ORGANIZATION, null, "fda");
			assertEquals(ScopedSettingsSource.DEFAULT, r.source(), "the built-in resolves");
		}

		EnsureOutcome same = ensureNamed(w.release(), "fda", underB5, ReleaseSbomWriter.pkg(builtIn));
		assertFalse(same.created(), "an identical digest keeps version 1");
		assertEquals(minted, same.pin());

		EnsureOutcome rebuilt = ensureNamed(w.release(), "fda", doc("pkg:generic/infuser@1.0.0"),
				ReleaseSbomWriter.pkg(builtIn));
		assertEquals(minted.serial(), rebuilt.pin().serial(), "the serial is kept");
		assertEquals(2, rebuilt.pin().version(), "a different digest is version 2");
		assertEquals(2, versionRows(minted.serial()).size());
	}

	private EnsureOutcome ensureNamed(UUID release, String profileName, JsonNode document, ReleaseSbomWriter writer)
			throws Exception {
		try (TeaPublishLock.Lease lease = teaPublishLock.acquire(release, Duration.ofSeconds(10))) {
			return releaseSbomService.ensureVersion(stored(release), profileName, document, lease, writer, WU);
		}
	}

	/** FDAW-85 row 3 (REQ-124): a call inside a transaction is refused on the bean and on its target alike. */
	@Test
	void aCallInsideATransactionIsRefusedOnTheBeanAndOnItsTarget() throws Exception {
		String text = "the release SBOM cannot be stored inside an open transaction";
		World w = componentRelease("pkg:generic/pump@1.0.0");
		ReleaseSbomService target = AopTestUtils.getUltimateTargetObject(releaseSbomService);
		assertTrue(AopUtils.isAopProxy(releaseSbomService));
		assertNotSame(releaseSbomService, target);
		TransactionTemplate tx = new TransactionTemplate(transactionManager);
		Supplier<List<List<Map<String, Object>>>> rows = () -> List.of(headRows(w.release()), jdbc.queryForList(
				"SELECT uuid, version FROM rearm.release_sbom_versions WHERE release = ? ORDER BY uuid, version",
				w.release()));
		List<List<Map<String, Object>>> none = List.of(List.of(), List.of());

		tx.executeWithoutResult(s -> {
			IllegalStateException e = assertThrows(IllegalStateException.class,
					() -> ensure(w.release(), doc("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null)));
			assertEquals(text, e.getMessage());
		});
		assertEquals(none, rows.get());

		try (TeaPublishLock.Lease lease = teaPublishLock.acquire(w.release(), Duration.ofSeconds(10))) {
			tx.executeWithoutResult(s -> {
				IllegalStateException e = assertThrows(IllegalStateException.class, () -> target.ensureVersion(
						stored(w.release()), PROFILE, doc("pkg:generic/pump@1.0.0"), lease, ReleaseSbomWriter.pkg(null),
						WU));
				assertEquals(text, e.getMessage());
			});
			assertEquals(none, rows.get());

			EnsureOutcome o = target.ensureVersion(stored(w.release()), PROFILE, doc("pkg:generic/pump@1.0.0"), lease,
					ReleaseSbomWriter.pkg(null), WU);
			assertTrue(o.created());
			assertEquals(1, o.pin().version());
			assertEquals(1, headRows(w.release()).size());
			List<Map<String, Object>> versions = rows.get().get(1);
			assertEquals(1, versions.size());
			assertEquals(o.pin().serial(), versions.get(0).get("uuid"));
			assertEquals(1, versions.get(0).get("version"));
		}
	}

	/**
	 * Security F-6: a bump's {@code recordVersion} never advances a head whose stored serial is not the
	 * version row's own serial. This is defense-in-depth against a bug that bypasses the release's lease
	 * (the lease itself already serializes every normal writer): exercised directly against
	 * {@code recordVersion}, since nothing reachable through {@link #ensure} can present it a stale head.
	 */
	@Test
	void recordVersionNeverAdvancesAHeadOfAnotherSerial() throws Exception {
		World w = componentRelease("pkg:generic/pump@1.0.0");
		EnsureOutcome first = ensure(w.release(), doc("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null));
		ReleaseSbomRef p1 = first.pin();

		ReleaseSbomVersionData v = new ReleaseSbomVersionData();
		v.setUuid(UUID.randomUUID()); // not the stored head's serial
		v.setVersion(2);
		v.setOrg(org.getUuid());
		v.setRelease(w.release());
		v.setProfileName(PROFILE);
		v.setArtifact(p1.artifact());
		v.setSha256("4d".repeat(32));
		v.setContentDigest("mismatch");

		RelizaException e = assertThrows(RelizaException.class,
				() -> releaseSbomService.recordVersion(new VersionWrite(v, false)));
		assertTrue(e.getMessage().contains("the head of profile " + PROFILE + " is not this serial"), e.getMessage());
		assertEquals(1, headRows(w.release()).get(0).get("latest_version"), "the real head is untouched");
		assertEquals(p1.serial(), headRows(w.release()).get(0).get("uuid"));
	}
}
