/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.ReleaseSbomVersionData;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;
import io.reliza.service.ReleaseSbomService.VersionWrite;

/**
 * FDAW-70 row 3 (REQ-85, REQ-86): an identity out of step with its row is never reused and never recorded
 * from a row that does not prove the version: another serial, no upload digest, no system content digest
 * tag. Each cell starts with version 1 of a.
 */
class ReleaseSbomOutOfStepTest extends ReleaseSbomServiceTestBase {

	static final String OUT_OF_STEP = "is out of step with artifact";
	static final String STORED = "was stored on artifact";

	/** Set by the cells (a) to (f), (i) and (k): the call named logged exactly one out-of-step ERROR. */
	boolean expectOutOfStep;

	@AfterEach
	void oneOutOfStepErrorAndNoRecovery() {
		if (!expectOutOfStep) return;
		assertEquals(1, logged(Level.ERROR, OUT_OF_STEP), "one out-of-step ERROR on the call named");
		assertEquals(0, loggedAny(STORED), "nothing recorded from the row");
	}

	/** The call named: logs cleared first. */
	EnsureOutcome named(String x) throws RelizaException {
		expectOutOfStep = true;
		logs.clear();
		return ensure(d(x), pkg());
	}

	/** A bump of b whose read-back fails under {@code t}: the row moves on, the head stays at 1. */
	void readBackFails(Consumer<ArtifactData> t) {
		tamper = t;
		assertThrows(RelizaException.class, () -> ensure(d("b"), pkg()), "the read-back");
		tamper = a -> {};
	}

	@Test
	void aNoUploadDigest() throws Exception {
		first("a");
		readBackFails(a -> a.setDigestRecords(new LinkedHashSet<>()));
		state(1, Set.of(1), "2", null, 2, 2);
		EnsureOutcome o = named("b");
		assertTrue(o.created());
		assertPin(o, 3, sha(3));
		state(3, Set.of(1, 3), "3", sha(3), 3, 3);
	}

	@Test
	void bAnotherSerial() throws Exception {
		first("a");
		readBackFails(a -> a.setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.SYNTHETIC)));
		state(1, Set.of(1), "2", sha(2), 2, 2);
		assertTrue(named("b").created());
		state(3, Set.of(1, 3), "3", sha(3), 3, 3);
	}

	void replaceDigestTag(TagRecord tag) {
		ArtifactData row = artifacts.get(R);
		List<TagRecord> tags = new ArrayList<>(row.getTags());
		tags.removeIf(t -> CommonVariables.TEA_CONTENT_DIGEST_TAG_KEY.equals(t.key()));
		tags.add(tag);
		row.setTags(tags);
	}

	@Test
	void cAUserTagIsNotTheSystemDigest() throws Exception {
		first("a");
		wedge("b");
		replaceDigestTag(new TagRecord(CommonVariables.TEA_CONTENT_DIGEST_TAG_KEY, cd("b"), Removable.YES));
		assertTrue(named("b").created());
		state(3, Set.of(1, 3), "3", sha(3), 3, 3);
	}

	@Test
	void cABlankSystemDigestIsNoDigest() throws Exception {
		first("a");
		wedge("b");
		replaceDigestTag(new TagRecord(CommonVariables.TEA_CONTENT_DIGEST_TAG_KEY, "", Removable.NO));
		assertTrue(named("b").created());
		state(3, Set.of(1, 3), "3", sha(3), 3, 3);
	}

	@Test
	void dHeadAheadIsNeverReused() throws Exception {
		first("a");
		ReleaseSbomVersionData v = new ReleaseSbomVersionData();
		v.setUuid(S);
		v.setVersion(2);
		v.setOrg(ORG);
		v.setRelease(rd.getUuid());
		v.setProfileName(PROFILE);
		v.setArtifact(R);
		v.setSha256("ee".repeat(32));
		v.setContentDigest(cd("b"));
		service.recordVersion(new VersionWrite(v, false));
		state(2, Set.of(1, 2), "1", sha(1), 1, 1);
		EnsureOutcome o = named("b");
		assertTrue(o.created());
		assertPin(o, 3, sha(2));
		state(3, Set.of(1, 2, 3), "3", sha(2), 3, 2);
	}

	@Test
	void eTheSameVersionWithAnotherDigest() throws Exception {
		first("a");
		artifacts.get(R).setDigestRecords(new LinkedHashSet<>(Set.of(new DigestRecord(DigestAlgorithm.SHA_256,
				"dd".repeat(32), DigestScope.AS_UPLOADED))));
		assertTrue(named("a").created());
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);
	}

	@Test
	void fContentEqualToVersionOneWhileTheRowIsAheadAndNotRecordable() throws Exception {
		first("a");
		readBackFails(a -> a.setDigestRecords(new LinkedHashSet<>()));
		assertTrue(named("a").created());
		state(3, Set.of(1, 3), "3", sha(3), 3, 3);
	}

	@Test
	void hADigestInAnotherLetterCaseIsInStep() throws Exception {
		tamper = a -> a.setDigestRecords(new LinkedHashSet<>(a.getDigestRecords().stream()
				.map(r -> new DigestRecord(r.algo(), r.digest().toUpperCase(), r.scope())).toList()));
		first("a");
		logs.clear();
		EnsureOutcome again = ensure(d("a"), pkg());
		assertFalse(again.created());
		assertEquals(1, attempts);
		assertEquals(0, errors());

		wedge("b");
		EnsureOutcome o = ensure(d("b"), pkg());
		assertFalse(o.created());
		assertEquals(sha(2), row(2).getSha256());
		assertEquals(sha(2).toLowerCase(), row(2).getSha256(), "recorded in lower case");
		state(2, Set.of(1, 2), "2", sha(2).toUpperCase(), 2, 2);
	}

	@Test
	void iARowVersionThatIsNotANumber() throws Exception {
		first("a");
		artifacts.get(R).setVersion("x");
		EnsureOutcome o = named("a");
		assertTrue(o.created());
		assertEquals(2, uploadedDocuments.get(1).get("version").asInt());
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);
	}

	@Test
	void jTheHeadsRowIsMissing() throws Exception {
		first("a");
		artifacts.remove(R);
		logs.clear();
		for (String x : List.of("a", "b")) {
			RelizaException e = assertThrows(RelizaException.class, () -> ensure(d(x), pkg()));
			assertTrue(e.getMessage().contains("its artifact " + R + " is missing"), e.getMessage());
		}
		assertEquals(1, attempts);
		assertEquals(1, store.headRows.get(S).getLatestVersion());
		assertEquals(1, store.versionRows.size());
		assertEquals(0, loggedAny(OUT_OF_STEP));
	}

	@Test
	void kTheRowUnderAnotherSerialAtTheHeadsVersion() throws Exception {
		first("a");
		artifacts.get(R).setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.SYNTHETIC));
		assertTrue(named("a").created());
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);
	}
}
