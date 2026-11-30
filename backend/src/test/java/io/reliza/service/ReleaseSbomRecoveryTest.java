/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ReleaseSbomVersionData;
import io.reliza.model.ReleaseSbomWriter.Kind;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;

/**
 * FDAW-70 row 1 (REQ-83): a version the identity's row holds and the head does not is recorded on the
 * next call, by any gap, before content is compared; a failed record of it stops the call.
 */
class ReleaseSbomRecoveryTest extends ReleaseSbomServiceTestBase {

	static final String STORED = "was stored on artifact";
	static final String CONTINUING = "continuing at version";
	static final String OUT_OF_STEP = "is out of step with artifact";

	/** The start of (a) to (e) and (i): version 1 of a, then version 2 of b stored and not recorded. */
	void wedged() throws RelizaException {
		first("a");
		wedge("b");
	}

	void assertRecovered(ReleaseSbomVersionData v, String content, String sha) {
		assertEquals(content, v.getContentDigest());
		assertEquals(sha, v.getSha256());
		assertNull(v.getWriter(), "a recovered version has no writer");
		assertNull(v.getRecipe());
		assertNull(v.getCreatedBy());
	}

	@Test
	void aTheWedgeIsStoredOnTheRowAndNotRecorded() throws Exception {
		wedged();
		state(1, Set.of(1), "2", sha(2), 2, 2);
		verify(artifactService, never()).archiveArtifact(any(), any());
	}

	@Test
	void bTheSameContentRecordsTheStoredVersionAndReusesIt() throws Exception {
		wedged();
		logs.clear();
		EnsureOutcome o = ensure(d("b"), pkg());
		assertFalse(o.created());
		assertPin(o, 2, sha(2));
		assertEquals(2, attempts, "no upload");
		assertRecovered(row(2), cd("b"), sha(2));
		assertEquals(1, logged(Level.WARN, STORED));
		assertEquals(0, errors());
		assertEquals(0, loggedAny(CONTINUING));
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);
	}

	@Test
	void cOtherContentRecordsTheStoredVersionThenTakesTheNextNumber() throws Exception {
		wedged();
		logs.clear();
		EnsureOutcome o = ensure(d("c"), pkg());
		assertTrue(o.created());
		assertPin(o, 3, sha(3));
		assertEquals(3, uploadedDocuments.get(2).get("version").asInt());
		assertRecovered(row(2), cd("b"), sha(2));
		assertEquals(cd("c"), row(3).getContentDigest());
		assertEquals(Kind.PACKAGE, row(3).getWriter());
		assertEquals(0, loggedAny(CONTINUING));
		state(3, Set.of(1, 2, 3), "3", sha(3), 3, 3);

		EnsureOutcome again = ensure(d("c"), pkg());
		assertFalse(again.created());
		state(3, Set.of(1, 2, 3), "3", sha(3), 3, 3);
	}

	@Test
	void dContentEqualToVersionOneIsANewVersionAfterTheRecoveredOne() throws Exception {
		wedged();
		EnsureOutcome o = ensure(d("a"), pkg());
		assertTrue(o.created());
		assertEquals(3, o.pin().version());
		assertEquals(cd("b"), row(2).getContentDigest());
		assertEquals(cd("a"), row(3).getContentDigest());
		state(3, Set.of(1, 2, 3), "3", sha(3), 3, 3);
	}

	@Test
	void eATeaWriterReusesTheRecoveredVersionAndStampsItsTags() throws Exception {
		wedged();
		UUID p = UUID.randomUUID();
		EnsureOutcome o = ensure(d("b"), tea(p));
		assertFalse(o.created());
		assertEquals(2, o.pin().version());
		assertEquals(p.toString(), TeaPublicationService
				.systemTagValue(artifacts.get(R), CommonVariables.TEA_PUBLICATION_TAG_KEY).orElseThrow());
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);
	}

	@Test
	void fControlWithoutAWedge() throws Exception {
		assertEquals(1, first("a").pin().version());
		assertEquals(2, ensure(d("b"), pkg()).pin().version());
		assertEquals(3, ensure(d("a"), pkg()).pin().version());
		assertEquals(0, loggedAny(STORED));
		assertEquals(0, loggedAny(OUT_OF_STEP));
		assertEquals(0, loggedAny(CONTINUING));
		state(3, Set.of(1, 2, 3), "3", sha(3), 3, 3);
	}

	/** F-1: the row two above the head (rebom ahead, then the recovering bump's record failed). */
	@Test
	void gARowTwoAboveTheHeadIsRecordedAsItIs() throws Exception {
		first("a");
		rebom.put(S, 2);
		wedge("b");
		state(1, Set.of(1), "3", sha(2), 3, 2);

		logs.clear();
		EnsureOutcome o = ensure(d("b"), pkg());
		assertFalse(o.created());
		assertPin(o, 3, sha(2));
		assertEquals(cd("b"), row(3).getContentDigest());
		assertEquals(sha(2), row(3).getSha256());
		assertNull(row(3).getWriter());
		assertEquals(1, logged(Level.WARN, STORED));
		assertEquals(0, errors());
		state(3, Set.of(1, 3), "3", sha(2), 3, 2);

		EnsureOutcome c = ensure(d("c"), pkg());
		assertTrue(c.created());
		assertEquals(4, uploadedDocuments.get(uploadedDocuments.size() - 1).get("version").asInt());
		state(4, Set.of(1, 3, 4), "4", sha(3), 4, 3);
	}

	@Test
	void hASecondWriterWhoseLeaseWasLostMeetsTheKeyAndRetriesNothing() throws Exception {
		first("a");
		EnsureOutcome[] inner = new EnsureOutcome[1];
		store.beforeNextVersionSave = () -> {
			try {
				inner[0] = ensure(d("b"), pkg());
			} catch (RelizaException e) {
				throw new IllegalStateException(e);
			}
		};
		logs.clear();
		RelizaException e = assertThrows(RelizaException.class, () -> ensure(d("b"), pkg()));
		String text = "version 2 already exists: a second writer ran without the lease of release";
		assertTrue(e.getMessage().contains(text), e.getMessage());
		assertFalse(inner[0].created());
		assertPin(inner[0], 2, sha(2));
		assertEquals(cd("b"), row(2).getContentDigest());
		assertNull(row(2).getWriter());
		assertEquals(1, logged(Level.ERROR, text));
		verify(artifactService, never()).archiveArtifact(any(), any());
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);

		EnsureOutcome again = ensure(d("b"), pkg());
		assertFalse(again.created());
		assertPin(again, 2, sha(2));
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);
	}

	@Test
	void iAFailedRecordOfTheStoredVersionStopsTheCall() throws Exception {
		wedged();
		store.failNextVersionSave = new IllegalStateException("again");
		logs.clear();
		IllegalStateException e = assertThrows(IllegalStateException.class, () -> ensure(d("c"), pkg()));
		assertEquals("again", e.getMessage());
		assertEquals(2, attempts, "nothing uploaded");
		assertEquals(0, loggedAny(OUT_OF_STEP));
		state(1, Set.of(1), "2", sha(2), 2, 2);

		EnsureOutcome o = ensure(d("c"), pkg());
		assertTrue(o.created());
		state(3, Set.of(1, 2, 3), "3", sha(3), 3, 3);
		assertEquals(cd("b"), row(2).getContentDigest());
	}
}
