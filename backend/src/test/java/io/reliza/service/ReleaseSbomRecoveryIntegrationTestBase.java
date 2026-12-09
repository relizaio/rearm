/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;

import io.reliza.common.CommonVariables;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.model.dto.ArtifactUploadResponseDto;
import io.reliza.model.dto.OASResponseDto;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-70 row 4, the rig: the release SBOM identity over the test database with every push of the registry
 * kept, so each recorded version can be traced to the bytes its sha256 names, and the whole identity compared
 * at once ({@link #whole}). FDAW-85 split it out of {@code ReleaseSbomRecoveryIntegrationTest} for
 * {@code ReleaseSbomTransactionGuardIntegrationTest}.
 */
abstract class ReleaseSbomRecoveryIntegrationTestBase extends ReleaseSbomIntegrationTestBase {

	@MockitoSpyBean ReleaseSbomService spy;
	@Autowired PlatformTransactionManager transactionManager;

	record Kept(String tag, byte[] bytes) {}

	final List<Kept> kept = Collections.synchronizedList(new ArrayList<>());

	static final JsonNode D1 = doc("pkg:generic/fdaw70-one@1");
	static final JsonNode D2 = doc("pkg:generic/fdaw70-two@1");
	static final JsonNode D3 = doc("pkg:generic/fdaw70-three@1");

	UUID release;
	String sha1;
	UUID S;
	UUID R;
	long p0;

	@BeforeEach
	void keepPushes() throws Exception {
		kept.clear();
		doAnswer(inv -> {
			Resource r = inv.getArgument(0);
			kept.add(new Kept(inv.getArgument(1), r.getContentAsByteArray()));
			OASResponseDto push = new OASResponseDto();
			ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
			oci.setDigest("sha256:" + "ab".repeat(32));
			oci.setMediaType("application/json");
			oci.setSize("100");
			push.setOciResponse(oci);
			push.setOciRepositoryName("downloadable-artifacts-test");
			return push;
		}).when(artifactService).uploadFileToConfiguredOci(any(), anyString(), any());
	}

	/** The start of each cell: version 1 of {@link #D1}. */
	void start() throws Exception {
		release = componentRelease("pkg:generic/fdaw70@1.0.0").release();
		ReleaseSbomRef p1 = ensure(D1).pin();
		sha1 = p1.sha256();
		S = p1.serial();
		R = p1.artifact();
		p0 = pushes();
	}

	EnsureOutcome ensure(JsonNode d) throws Exception {
		return ensure(release, d, ReleaseSbomWriter.pkg(null));
	}

	long pushes() {
		synchronized (kept) {
			return kept.stream().filter(k -> k.tag().startsWith("raw-")).count();
		}
	}

	String rowSha() {
		return TeaPublicationService.digestOf(artifactService.getArtifactData(R).orElseThrow(), DigestScope.AS_UPLOADED)
				.orElseThrow();
	}

	void assertPin(EnsureOutcome o, int v, String sha) {
		assertEquals(new ReleaseSbomRef(S, v, sha, R), o.pin());
	}

	Optional<byte[]> keptBytes(String sha) {
		synchronized (kept) {
			return kept.stream().filter(k -> ("raw-" + sha).equals(k.tag())).map(Kept::bytes).findFirst();
		}
	}

	/** rebom's newest version of {@link #S}, as the rig answers it. */
	int rebomNewest() {
		return uploaded.get(S).path("version").asInt();
	}

	void head(int h) {
		List<Map<String, Object>> heads = headRows(release);
		assertEquals(1, heads.size(), "one head");
		assertEquals(S, heads.get(0).get("uuid"));
		assertEquals(R, heads.get(0).get("artifact"));
		assertEquals(h, heads.get(0).get("latest_version"), "the head");
	}

	Set<Integer> versions() {
		Set<Integer> vs = new TreeSet<>();
		for (Map<String, Object> r : versionRows(S)) vs.add((Integer) r.get("version"));
		return vs;
	}

	Map<String, Object> versionRow(int v) {
		return versionRows(S).stream().filter(r -> Integer.valueOf(v).equals(r.get("version"))).findFirst()
				.orElseThrow();
	}

	/** The whole identity; {@code except} names a version whose bytes the row never kept (0: none). */
	void whole(int h, Set<Integer> vs, String rv, int rb, int k, int except) throws Exception {
		head(h);
		assertEquals(new TreeSet<>(vs), versions(), "the version rows");
		assertEquals(rv, artifactService.getArtifactData(R).orElseThrow().getVersion(), "the row's version");
		assertEquals(rb, rebomNewest(), "rebom's newest");
		assertEquals(p0 + k, pushes(), "the pushes");
		for (int v : vs) {
			if (v == except) continue;
			Map<String, Object> row = versionRow(v);
			ArtifactData at = artifactService.getArtifactDataByVersion(R, v).orElseThrow(() -> new AssertionError(
					"the row keeps no version " + v));
			String digest = TeaPublicationService.digestOf(at, DigestScope.AS_UPLOADED).orElseThrow();
			assertEquals(digest, row.get("sha256"), "version " + v + " names the row's bytes");
			byte[] bytes = keptBytes(digest).orElseThrow(() -> new AssertionError("no push of version " + v));
			assertEquals(digest, Utils.bytesToHexSha256(bytes));
			JsonNode parsed = Utils.OM.readTree(bytes);
			assertEquals("urn:uuid:" + S, parsed.get("serialNumber").asString());
			assertEquals(v, parsed.get("version").asInt());
			assertEquals(row.get("content_digest"), TeaCollectionAssembler.contentDigest(parsed));
		}
	}

	void whole(int h, Set<Integer> vs, String rv, int rb, int k) throws Exception {
		whole(h, vs, rv, rb, k, 0);
	}

	void failPersistOnce() throws Exception {
		doThrow(new IllegalStateException("injected")).doCallRealMethod().when(artifactService)
				.persistArtifact(any(), any());
	}

	void failRecordOnce() throws Exception {
		doThrow(new RelizaException("injected")).doCallRealMethod().when(spy).recordVersion(any());
	}

	static boolean causedBy(Throwable t, String message) {
		for (Throwable c = t; null != c; c = c.getCause()) {
			if (null != c.getMessage() && c.getMessage().contains(message)) return true;
		}
		return false;
	}

	/** State (c): version 2 of {@link #D2} stored on the row and in rebom, never recorded. */
	String rowAhead() throws Exception {
		failRecordOnce();
		RelizaException e = assertThrows(RelizaException.class, () -> ensure(D2));
		assertEquals("injected", e.getMessage());
		String sha2 = rowSha();
		assertEquals(TeaCollectionAssembler.contentDigest(D2), TeaPublicationService
				.systemTagValue(artifactService.getArtifactData(R).orElseThrow(),
						CommonVariables.TEA_CONTENT_DIGEST_TAG_KEY).orElseThrow());
		head(1);
		assertEquals(Set.of(1), versions());
		assertEquals("2", artifactService.getArtifactData(R).orElseThrow().getVersion());
		assertEquals(2, rebomNewest());
		assertEquals(p0 + 1, pushes());
		return sha2;
	}

}
