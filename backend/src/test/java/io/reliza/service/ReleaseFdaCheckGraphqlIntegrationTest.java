/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.Resource;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.SbomScoreException;
import io.reliza.exceptions.SbomScoreException.SbomScoreErrorReason;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseFdaCheckState;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ArtifactUploadResponseDto;
import io.reliza.model.dto.OASResponseDto;

import io.reliza.service.readiness.ReadinessService;
import reactor.core.publisher.Mono;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-197 4.5: {@code releaseFdaCheck} over the test database, through the real resolver, gate and service. The
 * pinned bytes are readable as pinned: every OCI push is retained under its sha256 and served back by the spied
 * {@link SharedArtifactService} (the rig of {@code SubmissionIntegrationTestBase.retainBytes}); rebom's score is
 * mocked to the keyless fixture's report. A class spy makes this its own Spring context.
 */
class ReleaseFdaCheckGraphqlIntegrationTest extends ReleaseSbomIntegrationTestBase {

	// FDAW-312: the SharedArtifactService spy is TeaPublicationIntegrationTestBase.sharedArtifactSpy (main #1329 declares
	// it there, same name and type).

	/** Every pushed byte array, by its lowercase sha256. */
	final Map<String, byte[]> retained = new ConcurrentHashMap<>();

	static final String CHECK = "query($r: ID!, $p: String) { releaseFdaCheck(release: $r, profileName: $p) { release "
			+ "profileName profiles state message releaseSbom { serial version sha256 artifact } checker ranAt verdict "
			+ "score readiness { ruleSetVersion rows { rule severity outcome count justified text verb } } notes } }";

	static String resource(String name) {
		try (InputStream in = ReleaseFdaCheckGraphqlIntegrationTest.class.getResourceAsStream("/readiness/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@BeforeEach
	void retainBytes() throws Exception {
		retained.clear();
		doAnswer(inv -> {
			Resource r = inv.getArgument(0);
			byte[] bytes = r.getContentAsByteArray();
			String sha = Utils.bytesToHexSha256(bytes);
			retained.put(sha, bytes);
			OASResponseDto push = new OASResponseDto();
			ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
			oci.setDigest("sha256:" + sha);
			oci.setSize(String.valueOf(bytes.length));
			oci.setMediaType("application/octet-stream");
			push.setOciResponse(oci);
			push.setFileSHA256Digest(sha);
			push.setOciRepositoryName("downloadable-artifacts-test");
			return push;
		}).when(artifactService).uploadFileToConfiguredOci(any(), anyString(), any());
		doAnswer(inv -> {
			byte[] b = retained.get(inv.<String>getArgument(1));
			return null == b ? Mono.error(new RelizaException("nothing retained for " + inv.getArgument(1)))
					: Mono.just(b);
		}).when(sharedArtifactSpy).pullOciBlob(anyString(), anyString());
		when(rebomService.scoreBom(any(), any())).thenReturn(resource("fixture-keyless-report-2.json"));
	}

	/** A user of {@code o} READ_ONLY on {@code object} with {@code functions}, as SbomScoreGraphqlTestBase.user. */
	UserData scoped(Organization o, PermissionScope scope, UUID object, List<PermissionFunction> functions)
			throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Fda197 " + tag, "fdaw197-" + tag + "@check.io", true, List.of(o.getUuid()),
				"fdaw197-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), o.getUuid(), scope, object, PermissionType.READ_ONLY, functions,
				null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	UserData downloaderOf(World w) throws Exception {
		return scoped(org, PermissionScope.COMPONENT, w.component(),
				List.of(PermissionFunction.RESOURCE, PermissionFunction.ARTIFACT_DOWNLOAD));
	}

	/** {@link #doc} with the injector's stamp of components without an identifier, so all eleven rows answer. */
	static ObjectNode stamped(String... purls) {
		ObjectNode d = (ObjectNode) doc(purls);
		((ObjectNode) d.get("metadata")).putArray("properties").addObject()
				.put("name", SupportBomInjector.PROP_UNIDENTIFIED).put("value", "0");
		return d;
	}

	static Map<String, Object> checkVars(UUID release, String profileName) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("r", release.toString());
		m.put("p", profileName);
		return m;
	}

	Map<String, Object> check(UserData user, UUID release, String profileName) {
		return data(asUser(user, CHECK, checkVars(release, profileName)), "releaseFdaCheck");
	}

	static GraphQLError onlyError(ExecutionResult r) {
		assertEquals(1, r.getErrors().size(), r.getErrors().toString());
		return r.getErrors().get(0);
	}

	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> rows(Map<String, Object> check) {
		return (List<Map<String, Object>>) ((Map<String, Object>) check.get("readiness")).get("rows");
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> ref(Map<String, Object> check) {
		return (Map<String, Object>) check.get("releaseSbom");
	}

	static void assertPin(ReleaseSbomRef pin, Map<String, Object> check) {
		Map<String, Object> ref = ref(check);
		assertEquals(pin.serial().toString(), ref.get("serial"));
		assertEquals(pin.version(), ref.get("version"));
		assertEquals(pin.sha256(), ref.get("sha256"));
		assertEquals(pin.artifact().toString(), ref.get("artifact"));
	}

	String scoredText() {
		ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
		verify(rebomService, times(1)).scoreBom(text.capture(), eq(List.of("fda-premarket")));
		return text.getValue();
	}

	// ---- (a) one default pin

	@Test
	void aADefaultPinIsCheckedReadOnly() throws Exception {
		World w = componentRelease(null);
		ReleaseSbomRef pin = ensure(w.release(), stamped("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null)).pin();
		Map<String, Object> row = versionRows(pin.serial()).get(0);
		assertEquals(pin.sha256(), row.get("sha256"));
		clearInvocations(rebomService);

		Map<String, Object> c = check(downloaderOf(w), w.release(), null);
		assertEquals("CHECKED", c.get("state"));
		assertEquals(w.release().toString(), c.get("release"));
		assertEquals("default", c.get("profileName"));
		assertEquals(List.of("default"), c.get("profiles"));
		assertNull(c.get("message"));
		assertPin(pin, c);
		assertEquals(row.get("artifact"), pin.artifact());
		assertEquals("NOT_READY", c.get("verdict"));
		assertEquals(66, c.get("score"));
		assertEquals("rearm-cli 26.10.17", c.get("checker"));
		assertNotNull(c.get("ranAt"));
		assertEquals(List.of(), c.get("notes"));
		assertEquals(ReadinessService.RELEASE_SBOM_RULES, rows(c).stream().map(r -> r.get("rule")).toList());
		for (Map<String, Object> r : rows(c)) assertNull(r.get("verb"), String.valueOf(r.get("rule")));
		@SuppressWarnings("unchecked")
		Map<String, Object> readiness = (Map<String, Object>) c.get("readiness");
		assertEquals(ReadinessService.RULE_SET_VERSION, readiness.get("ruleSetVersion"));
		// the engine scored the pinned bytes as stored
		assertEquals(new String(retained.get(pin.sha256().toLowerCase()), StandardCharsets.UTF_8), scoredText());
	}

	@Test
	void aAnUnstampedPinAnswersTenRowsAndTheNote() throws Exception {
		World w = componentRelease(null);
		ensure(w.release(), doc("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null));
		Map<String, Object> c = check(downloaderOf(w), w.release(), null);
		assertEquals("CHECKED", c.get("state"));
		assertEquals(10, rows(c).size());
		assertEquals(List.of(ReleaseFdaCheckService.VENDORED_NOT_CHECKED_TEXT), c.get("notes"));
	}

	// ---- (b) the newest version

	@Test
	void bTheNewestVersionIsChecked() throws Exception {
		World w = componentRelease(null);
		ensure(w.release(), stamped("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null));
		ReleaseSbomRef v2 = ensure(w.release(), stamped("pkg:generic/pump@1.0.0", "pkg:generic/valve@2.0.0"),
				ReleaseSbomWriter.pkg(null)).pin();
		assertEquals(2, v2.version());
		clearInvocations(rebomService);
		Map<String, Object> c = check(downloaderOf(w), w.release(), null);
		assertEquals(2, ref(c).get("version"));
		assertPin(v2, c);
		String scored = scoredText();
		assertEquals(new String(retained.get(v2.sha256().toLowerCase()), StandardCharsets.UTF_8), scored);
		assertTrue(scored.contains("pkg:generic/valve@2.0.0"), "version 2's bytes");
	}

	// ---- (c) two profiles

	@Test
	void cTwoProfilesAreListedAndSelectable() throws Exception {
		World w = componentRelease(null);
		ReleaseSbomRef alpha = ensure(w.release(), "alpha", stamped("pkg:generic/pump@1.0.0"),
				ReleaseSbomWriter.pkg(null)).pin();
		ReleaseSbomRef beta = ensure(w.release(), "beta", stamped("pkg:generic/valve@2.0.0"),
				ReleaseSbomWriter.pkg(null)).pin();
		UserData u = downloaderOf(w);
		Map<String, Object> first = check(u, w.release(), null);
		assertEquals(List.of("alpha", "beta"), first.get("profiles"));
		assertEquals("alpha", first.get("profileName"), "no default: the first by name");
		assertPin(alpha, first);
		Map<String, Object> named = check(u, w.release(), "beta");
		assertEquals("beta", named.get("profileName"));
		assertPin(beta, named);
		Map<String, Object> unknown = check(u, w.release(), "gamma");
		assertEquals("NO_RELEASE_SBOM", unknown.get("state"));
		assertEquals(List.of("alpha", "beta"), unknown.get("profiles"));
		assertNull(unknown.get("profileName"));
	}

	// ---- (d) no head

	@Test
	void dNoHeadIsNoReleaseSbom() throws Exception {
		World w = componentRelease(null);
		clearInvocations(rebomService);
		Map<String, Object> c = check(downloaderOf(w), w.release(), null);
		assertEquals(ReleaseFdaCheckState.NO_RELEASE_SBOM.name(), c.get("state"));
		assertEquals(ReleaseFdaCheckService.NO_RELEASE_SBOM_TEXT, c.get("message"));
		assertEquals(List.of(), c.get("profiles"));
		assertNull(c.get("profileName"));
		assertNull(c.get("readiness"));
		assertNull(c.get("releaseSbom"));
		verify(rebomService, never()).scoreBom(any(), any());
	}

	// ---- (e) permission cells (THREAT_MODEL 3, T-1)

	void assertRefusedWithoutReads(ExecutionResult r) throws Exception {
		assertEquals("Not authorized", onlyError(r).getMessage());
		verify(rebomService, never()).scoreBom(any(), any());
		verify(sharedArtifactSpy, never()).downloadRawArtifact(any());
	}

	@Test
	void ePermissionCells() throws Exception {
		World w = componentRelease(null);
		ensure(w.release(), stamped("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null));

		// the component's downloader answers
		clearInvocations(rebomService, sharedArtifactSpy);
		assertEquals("CHECKED", check(downloaderOf(w), w.release(), null).get("state"));

		// an organization reader without ARTIFACT_DOWNLOAD
		clearInvocations(rebomService, sharedArtifactSpy);
		UserData reader = scoped(org, PermissionScope.ORGANIZATION, org.getUuid(), List.of(PermissionFunction.RESOURCE));
		assertRefusedWithoutReads(asUser(reader, CHECK, checkVars(w.release(), null)));

		// a downloader of another organization
		clearInvocations(rebomService, sharedArtifactSpy);
		Organization other = testInitializer.obtainOrganization();
		UserData outsider = scoped(other, PermissionScope.ORGANIZATION, other.getUuid(),
				List.of(PermissionFunction.RESOURCE, PermissionFunction.ARTIFACT_DOWNLOAD));
		ExecutionResult otherOrg = asUser(outsider, CHECK, checkVars(w.release(), null));
		assertRefusedWithoutReads(otherOrg);

		// an unknown release: the same error as the other organization's
		clearInvocations(rebomService, sharedArtifactSpy);
		ExecutionResult unknown = asUser(outsider, CHECK, checkVars(UUID.randomUUID(), null));
		assertRefusedWithoutReads(unknown);
		assertEquals(onlyError(otherOrg).getMessage(), onlyError(unknown).getMessage());
	}

	// ---- (f) writes nothing (T-6)

	Map<String, Object> counts(UUID release) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (String t : List.of("rearm.release_sboms", "rearm.release_sbom_versions", "rearm.artifacts",
				"rearm.download_logs")) {
			m.put(t, jdbc.queryForObject("SELECT count(*) FROM " + t, Long.class));
		}
		m.put("release.last_updated_date", jdbc.queryForObject(
				"SELECT last_updated_date::text FROM rearm.releases WHERE uuid = ?", String.class, release));
		return m;
	}

	@Test
	void fACheckWritesNothing() throws Exception {
		World w = componentRelease(null);
		ensure(w.release(), stamped("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null));
		UserData u = downloaderOf(w);
		Map<String, Object> before = counts(w.release());
		assertEquals("CHECKED", check(u, w.release(), null).get("state"));
		assertEquals(before, counts(w.release()));
	}

	// ---- (g) an engine error

	@Test
	void gAnEngineErrorHasItsCodeAndReason() throws Exception {
		World w = componentRelease(null);
		ensure(w.release(), stamped("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null));
		doThrow(new SbomScoreException(SbomScoreErrorReason.INPUT_TOO_LARGE, "too large")).when(rebomService)
				.scoreBom(any(), any());
		ExecutionResult r = asUser(downloaderOf(w), CHECK, checkVars(w.release(), null));
		GraphQLError e = onlyError(r);
		assertNotNull(e.getExtensions());
		assertEquals(SbomScoreException.ERROR_CODE, e.getExtensions().get("code"));
		assertEquals(SbomScoreErrorReason.INPUT_TOO_LARGE.name(), e.getExtensions().get("reason"));
	}

	// ---- (h) a profile name over 255 characters (T-5)

	@Test
	void hAProfileNameTooLongIsRefusedBeforeAnyRead() throws Exception {
		World w = componentRelease(null);
		ensure(w.release(), stamped("pkg:generic/pump@1.0.0"), ReleaseSbomWriter.pkg(null));
		UserData u = downloaderOf(w);
		clearInvocations(rebomService, sharedArtifactSpy);
		ExecutionResult r = asUser(u, CHECK, checkVars(w.release(), "p".repeat(256)));
		assertEquals("Profile name is too long", onlyError(r).getMessage());
		verify(rebomService, never()).scoreBom(any(), any());
		verify(sharedArtifactSpy, never()).downloadRawArtifact(any());
		// control: 255 characters are read (no such head)
		Map<String, Object> c = check(u, w.release(), "p".repeat(255));
		assertEquals("NO_RELEASE_SBOM", c.get("state"));
	}
}
