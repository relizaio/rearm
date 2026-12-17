/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.model.ReleaseReference;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.model.dto.ReleaseReferenceView;
import jakarta.persistence.EntityManager;

/**
 * Release references, the row lock and the refresh of the replace and of the archive (TPF-306, design 3.6 rule 10 and
 * D18; mutation round). A second writer waits for the lock of the row the first holds and then decides from what
 * the first left; a row the transaction already manages is refreshed before it is decided from. Every statement of a
 * lock or a concurrent change runs on the entity manager, so that it is part of the transaction the test opened.
 */
class ReleaseReferenceServiceLockTest extends ReleaseReferenceTestBase {

	@Autowired private PlatformTransactionManager transactions;
	@Autowired private EntityManager em;

	private static WhoUpdated wu(World w) {
		return WhoUpdated.getWhoUpdated(w.w());
	}

	private UUID pin(World w, UUID source, UUID target) {
		return releaseReferenceService.create(w.org(), new ReleaseReferenceInput(source, null, null, ReleaseReferenceType.DESCRIBES,
				w.p(), target, null, null, null), w.d(), wu(w)).uuid();
	}

	private ReleaseReferenceView replace(World w, UUID source, UUID target, UUID replaces) {
		return releaseReferenceService.create(w.org(), new ReleaseReferenceInput(source, null, null, ReleaseReferenceType.DESCRIBES,
				w.p(), target, null, null, replaces), w.d(), wu(w));
	}

	/** What the holder takes on the row: the exclusive lock, or only a shared one. */
	private String holding = "FOR UPDATE";

	private void lock(UUID link) {
		em.createNativeQuery("SELECT uuid FROM rearm.release_references WHERE uuid = ?1 " + holding)
				.setParameter(1, link).getResultList();
	}

	private void set(UUID link, String key, String value) {
		em.createNativeQuery("UPDATE rearm.release_references SET record_data = jsonb_set(record_data, CAST(?1 AS text[]), to_jsonb(CAST(?2 AS text)))"
				+ " WHERE uuid = ?3").setParameter(1, "{" + key + "}").setParameter(2, value).setParameter(3, link)
				.executeUpdate();
	}

	/**
	 * Holds the lock of {@code link} in a transaction of its own, lets {@code writer} start, shows that the writer
	 * waits, then does {@code change} and commits. Answers what the writer ended with.
	 */
	private <T> Throwable waitedFor(UUID link, Runnable change, Callable<T> writer) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch go = new CountDownLatch(1);
		try {
			Future<?> holder = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(s -> {
				lock(link);
				locked.countDown();
				try {
					go.await(30, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				change.run();
			}));
			assertEquals(true, locked.await(30, TimeUnit.SECONDS), "the holder has the lock");
			Future<T> second = pool.submit(writer);
			assertThrows(TimeoutException.class, () -> second.get(1500, TimeUnit.MILLISECONDS),
					"the writer waits for the lock of the row");
			go.countDown();
			assertDoesNotThrow(() -> holder.get(30, TimeUnit.SECONDS), "the holder commits what it changed");
			ExecutionException e = assertThrows(ExecutionException.class, () -> second.get(30, TimeUnit.SECONDS),
					"the writer decides from what the holder left, and is refused");
			return e.getCause();
		} finally {
			go.countDown();
			pool.shutdownNow();
		}
	}

	@Test
	void anArchiveWaitsForTheLockOfItsRowAndThenReadsWhatTheHolderLeft() throws Exception {
		World w = world();
		UUID link = pin(w, w.d1(), w.p100());
		UUID elsewhere = UUID.randomUUID();
		Throwable end = waitedFor(link, () -> set(link, "sourceComponent", elsewhere.toString()),
				() -> releaseReferenceService.archive(link, w.d(), w.p(), wu(w)));
		assertInstanceOf(AccessDeniedException.class, end);
		assertEquals("ACTIVE", status(link));
		assertEquals(0, revision(link));
		assertEquals(0, auditRows(link));
		assertEquals(elsewhere.toString(), jdbc.queryForObject(
				"SELECT record_data->>'sourceComponent' FROM rearm.release_references WHERE uuid = ?", String.class, link));
	}

	@Test
	void aReplaceWaitsForTheLockOfTheLinkItReplacesAndThenReadsWhatTheHolderLeft() throws Exception {
		World w = world();
		UUID old = pin(w, w.d1(), w.p100());
		int rows = rowsOfOrg(w.org());
		Throwable end = waitedFor(old, () -> set(old, "status", "ARCHIVED"),
				() -> replace(w, w.d1(), w.p150(), old));
		ReleaseReferenceRefusedException refused = assertInstanceOf(ReleaseReferenceRefusedException.class, end);
		assertEquals(Reason.REPLACES_MISMATCH, refused.getReason());
		assertEquals(rows, rowsOfOrg(w.org()), "nothing is written");
		assertEquals(0, revision(old), "the holder's change is the only one");
		assertEquals(0, auditRows(old));
	}

	/** Runs {@code body} in a transaction that has loaded {@code link}, then changed it behind the entity manager. */
	private void withStaleEntity(UUID link, Map<String, String> changes, Runnable body) {
		new TransactionTemplate(transactions).executeWithoutResult(s -> {
			ReleaseReference loaded = em.find(ReleaseReference.class, link);
			assertEquals(link, loaded.getUuid());
			changes.forEach((k, v) -> set(link, k, v));
			body.run();
		});
	}

	@Test
	void anArchiveDecidesFromTheRowAsItIsNotAsThisTransactionLoadedIt() throws Exception {
		World w = world();
		UUID link = pin(w, w.d1(), w.p100());
		// two more rows, so that a read of "any other row" finds several whatever the other tests left behind
		pin(w, w.d1(), w.p150());
		pin(w, w.d1(), w.p200());
		UUID elsewhere = UUID.randomUUID();
		assertThrows(AccessDeniedException.class, () -> withStaleEntity(link, Map.of("sourceComponent", elsewhere.toString()),
				() -> releaseReferenceService.archive(link, w.d(), w.p(), wu(w))));
		assertEquals("ACTIVE", status(link));
		assertEquals(0, revision(link));
		assertEquals(0, auditRows(link));
	}

	@Test
	void anArchiveOfARowThatTurnedArchivedUnderItWritesNothing() throws Exception {
		World w = world();
		UUID link = pin(w, w.d1(), w.p100());
		UUID[] answered = new UUID[1];
		new TransactionTemplate(transactions).executeWithoutResult(s -> {
			ReleaseReference loaded = em.find(ReleaseReference.class, link);
			assertEquals(link, loaded.getUuid());
			set(link, "status", "ARCHIVED");
			ReleaseReferenceView answer = releaseReferenceService.archive(link, w.d(), w.p(), wu(w));
			answered[0] = answer.uuid();
			assertEquals(ReleaseReferenceStatus.ARCHIVED, answer.status());
		});
		assertEquals(link, answered[0]);
		assertEquals(0, revision(link), "the archive of an archived link writes no revision");
		assertEquals(0, auditRows(link), "and no audit row");
		assertEquals(null, jdbc.queryForObject("SELECT record_data->>'archivedBy' FROM rearm.release_references WHERE uuid = ?",
				String.class, link), "and no archiver");
	}

	@Test
	void aReplaceDecidesFromTheLinkAsItIsNotAsThisTransactionLoadedIt() throws Exception {
		World w = world();
		UUID old = pin(w, w.d1(), w.p100());
		int rows = rowsOfOrg(w.org());
		ReleaseReferenceRefusedException refused = assertThrows(ReleaseReferenceRefusedException.class,
				() -> withStaleEntity(old, Map.of("status", "ARCHIVED"), () -> replace(w, w.d1(), w.p150(), old)));
		assertEquals(Reason.REPLACES_MISMATCH, refused.getReason());
		assertEquals(rows, rowsOfOrg(w.org()));
		assertEquals(0, revision(old));
		assertEquals(0, auditRows(old));
	}

	@Test
	void aReplaceOfALinkThatMovedUnderItIsRefusedToo() throws Exception {
		World w = world();
		UUID old = pin(w, w.d1(), w.p100());
		int rows = rowsOfOrg(w.org());
		ReleaseReferenceRefusedException refused = assertThrows(ReleaseReferenceRefusedException.class,
				() -> withStaleEntity(old, Map.of("sourceComponent", UUID.randomUUID().toString()),
						() -> replace(w, w.d1(), w.p150(), old)));
		assertEquals(Reason.REPLACES_MISMATCH, refused.getReason());
		assertEquals(rows, rowsOfOrg(w.org()));
		assertEquals("ACTIVE", status(old));
	}

	@Test
	void anArchiveWaitsEvenForAHolderThatOnlySharesTheRow() throws Exception {
		World w = world();
		UUID link = pin(w, w.d1(), w.p100());
		UUID elsewhere = UUID.randomUUID();
		holding = "FOR SHARE";
		Throwable end = waitedFor(link, () -> set(link, "sourceComponent", elsewhere.toString()),
				() -> releaseReferenceService.archive(link, w.d(), w.p(), wu(w)));
		assertInstanceOf(AccessDeniedException.class, end);
		assertEquals("ACTIVE", status(link));
		assertEquals(0, auditRows(link));
	}
}
