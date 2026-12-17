/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.ReleaseSbomVersionData;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;
import io.reliza.service.ReleaseSbomService.VersionWrite;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-70 row 4 (REQ-83, REQ-84, REQ-85): the states an interrupted bump leaves, produced by real faults on
 * the upload path over the test database, and the call after each. Every push of the registry is kept, so
 * each recorded version can be traced to the bytes its sha256 names.
 */
class ReleaseSbomRecoveryIntegrationTest extends ReleaseSbomRecoveryIntegrationTestBase {

	@Test
	void aBlobOnly() throws Exception {
		start();
		doThrow(new RelizaException("BOM storage failed: injected")).when(rebomService).uploadSbom(any(), any(), any(),
				any(), any());
		RelizaException e = assertThrows(RelizaException.class, () -> ensure(D2));
		// the rig's rebom again: a when(...) over the throwing stub would call it, so the mock starts over
		Mockito.reset(rebomService);
		wireRebom();
		assertTrue(e.getMessage().endsWith("BOM storage failed: injected"), e.getMessage());
		assertFalse(uploadedVersions.containsKey(S + ":2"));
		whole(1, Set.of(1), "1", 1, 1);

		EnsureOutcome o = ensure(D2);
		assertTrue(o.created());
		assertPin(o, 2, rowSha());
		whole(2, Set.of(1, 2), "2", 2, 2);
	}

	@Test
	void bRebomAhead() throws Exception {
		start();
		failPersistOnce();
		Exception e = assertThrows(Exception.class, () -> ensure(D2));
		assertTrue(causedBy(e, "injected"), String.valueOf(e));
		assertTrue(uploadedVersions.containsKey(S + ":2"));
		assertEquals(sha1, rowSha());
		whole(1, Set.of(1), "1", 2, 1);

		EnsureOutcome o = ensure(D2);
		assertTrue(o.created());
		assertPin(o, 3, rowSha());
		assertTrue(artifactService.getArtifactDataByVersion(R, 2).isEmpty());
		whole(3, Set.of(1, 3), "3", 3, 2);
	}

	@Test
	void cRowAhead() throws Exception {
		start();
		String sha2 = rowAhead();

		EnsureOutcome o = ensure(D2);
		assertFalse(o.created());
		assertPin(o, 2, sha2);
		assertFalse(uploadedVersions.containsKey(S + ":3"));
		Map<String, Object> row2 = versionRow(2);
		assertNull(row2.get("created_by"));
		assertFalse(((String) row2.get("record")).contains("writer"), (String) row2.get("record"));
		whole(2, Set.of(1, 2), "2", 2, 1);
	}

	@Test
	void dRowAheadChangedContentOnce() throws Exception {
		start();
		rowAhead();
		EnsureOutcome o = ensure(D3);
		assertTrue(o.created());
		assertEquals(3, o.pin().version());
		whole(3, Set.of(1, 2, 3), "3", 3, 2);
		EnsureOutcome again = ensure(D3);
		assertFalse(again.created());
		whole(3, Set.of(1, 2, 3), "3", 3, 2);
	}

	@Test
	void eRowAheadContentBackToVersionOne() throws Exception {
		start();
		rowAhead();
		EnsureOutcome o = ensure(D1);
		assertTrue(o.created());
		assertPin(o, 3, rowSha());
		assertEquals(versionRow(1).get("content_digest"), versionRow(3).get("content_digest"));
		whole(3, Set.of(1, 2, 3), "3", 3, 2);
	}

	List<EnsureOutcome> together(JsonNode d) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<EnsureOutcome>> fs = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				fs.add(pool.submit(() -> {
					assertTrue(go.await(30, TimeUnit.SECONDS));
					return ensure(d);
				}));
			}
			go.countDown();
			List<EnsureOutcome> out = new ArrayList<>();
			for (Future<EnsureOutcome> f : fs) out.add(f.get(60, TimeUnit.SECONDS));
			return out;
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	void fTwoCallersAtOnce() throws Exception {
		start();
		String sha2 = rowAhead();
		for (EnsureOutcome o : together(D2)) assertPin(o, 2, sha2);
		whole(2, Set.of(1, 2), "2", 2, 1);

		List<EnsureOutcome> three = together(D3);
		assertEquals(three.get(0).pin(), three.get(1).pin());
		assertEquals(3, three.get(0).pin().version());
		assertEquals(1, three.stream().filter(EnsureOutcome::created).count());
		whole(3, Set.of(1, 2, 3), "3", 3, 2);
	}

	@Test
	void gControl() throws Exception {
		start();
		assertEquals(2, ensure(D2).pin().version());
		assertFalse(ensure(D2).created());
		whole(2, Set.of(1, 2), "2", 2, 1);
	}

	/**
	 * FDAW-70 cell (h), rebuilt by FDAW-85 row 2 (h): a caller's transaction can no longer reach the head-ahead
	 * state through {@code ensureVersion}, so a direct record of version 2 builds it, naming bytes the row never
	 * kept.
	 */
	@Test
	void hHeadAheadByADirectRecord() throws Exception {
		start();
		Map<String, Object> h = headRows(release).get(0);
		ReleaseSbomVersionData v = new ReleaseSbomVersionData();
		v.setUuid(S);
		v.setVersion(2);
		v.setOrg((UUID) h.get("org"));
		v.setRelease((UUID) h.get("release"));
		v.setProfileName((String) h.get("profile_name"));
		v.setArtifact(R);
		v.setSha256("ee".repeat(32));
		v.setContentDigest(TeaCollectionAssembler.contentDigest(D2));
		releaseSbomSpy.recordVersion(new VersionWrite(v, false));
		head(2);
		assertEquals(Set.of(1, 2), versions());
		assertEquals("1", artifactService.getArtifactData(R).orElseThrow().getVersion());
		assertEquals(sha1, rowSha());
		assertEquals(1, rebomNewest());
		assertEquals(p0, pushes());
		assertTrue(artifactService.getArtifactDataByVersion(R, 2).isEmpty());
		Map<String, Object> row2 = versionRow(2);

		EnsureOutcome o = ensure(D2);
		assertTrue(o.created());
		assertPin(o, 3, rowSha());
		whole(3, Set.of(1, 2, 3), "3", 3, 1, 2);
		assertEquals(row2, versionRow(2), "version 2's row is unchanged");
		assertTrue(artifactService.getArtifactDataByVersion(R, 2).isEmpty());
	}

	@Test
	void iTheRowTwoAboveTheHeadByTwoFaults() throws Exception {
		start();
		failPersistOnce();
		assertThrows(Exception.class, () -> ensure(D2));
		failRecordOnce();
		RelizaException e = assertThrows(RelizaException.class, () -> ensure(D2));
		assertEquals("injected", e.getMessage());
		String w = rowSha();
		head(1);
		assertEquals(Set.of(1), versions());
		assertEquals("3", artifactService.getArtifactData(R).orElseThrow().getVersion());
		assertEquals(3, rebomNewest());
		assertEquals(p0 + 2, pushes());

		EnsureOutcome o = ensure(D2);
		assertFalse(o.created());
		assertPin(o, 3, w);
		whole(3, Set.of(1, 3), "3", 3, 2);
		EnsureOutcome c = ensure(D3);
		assertTrue(c.created());
		whole(4, Set.of(1, 3, 4), "4", 4, 3);
		assertNotNull(c.pin());
	}
}
