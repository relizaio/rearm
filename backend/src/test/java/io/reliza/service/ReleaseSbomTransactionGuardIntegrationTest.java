/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingSupplier;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.ServletWebRequest;

import io.reliza.model.ReleaseSbomRef;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;

/**
 * FDAW-85 row 2 (REQ-124, REQ-125): {@link ReleaseSbomService#ensureVersion} refuses a call made inside a
 * transaction over the test database, on the real upload path, and leaves everything as it was (the head, the
 * version rows, the organization's artifact rows, rebom and the registry pushes, compared whole); each refusal
 * has the same call outside a transaction as its control. A suspended transaction and a bound persistence
 * context are not transactions and are let through.
 */
class ReleaseSbomTransactionGuardIntegrationTest extends ReleaseSbomRecoveryIntegrationTestBase {

	static final String TEXT = "the release SBOM cannot be stored inside an open transaction";

	TransactionTemplate tx() {
		return new TransactionTemplate(transactionManager);
	}

	/** In {@code tx}: {@code call} is refused with {@link #TEXT}; the template then commits. */
	static void refusedIn(TransactionTemplate tx, ThrowingSupplier<EnsureOutcome> call) {
		tx.executeWithoutResult(s -> {
			IllegalStateException e = assertThrows(IllegalStateException.class, call::get);
			assertEquals(TEXT, e.getMessage());
		});
	}

	/** Everything a call could write, in five values. */
	List<Object> everything() {
		List<Map<String, Object>> versions = jdbc.queryForList("SELECT uuid, version, artifact, sha256, "
				+ "content_digest, created_by, record_data::text AS record FROM rearm.release_sbom_versions "
				+ "WHERE release = ? ORDER BY uuid, version", release);
		List<Map<String, Object>> artifacts = jdbc.queryForList("SELECT uuid, record_data::text AS record FROM "
				+ "rearm.artifacts WHERE record_data->>'org' = ? ORDER BY uuid", org.getUuid().toString());
		List<String> tags;
		synchronized (kept) {
			tags = kept.stream().map(Kept::tag).toList();
		}
		return List.of(headRows(release), versions, artifacts, new TreeSet<>(uploadedVersions.keySet()), tags);
	}

	/** The call as one request runs it: one EntityManager bound to the thread for the whole call (open-in-view). */
	<T> T inView(Callable<T> call) throws Exception {
		OpenEntityManagerInViewInterceptor interceptor = new OpenEntityManagerInViewInterceptor();
		interceptor.setEntityManagerFactory(emf);
		ServletWebRequest web = new ServletWebRequest(new MockHttpServletRequest());
		interceptor.preHandle(web);
		try {
			return call.call();
		} finally {
			interceptor.afterCompletion(web, null);
		}
	}

	/** The control of (a), (c), (d) and (e): the same bump outside a transaction. */
	void bumpOutside() throws Exception {
		EnsureOutcome o = ensure(D2);
		assertTrue(o.created());
		assertPin(o, 2, rowSha());
		whole(2, Set.of(1, 2), "2", 2, 1);
	}

	@Test
	void aBumpIsRefused() throws Exception {
		start();
		List<Object> before = everything();
		refusedIn(tx(), () -> ensure(D2));
		assertEquals(before, everything());
		whole(1, Set.of(1), "1", 1, 0);

		bumpOutside();
	}

	@Test
	void bAFirstVersionIsRefused() throws Exception {
		release = componentRelease("pkg:generic/fdaw85@1.0.0").release();
		List<Object> before = everything();
		assertTrue(headRows(release).isEmpty());
		refusedIn(tx(), () -> ensure(D1));
		assertEquals(before, everything());

		EnsureOutcome o = ensure(D1);
		assertTrue(o.created());
		ReleaseSbomRef pin = o.pin();
		assertEquals(1, pin.version());
		List<Map<String, Object>> heads = headRows(release);
		assertEquals(1, heads.size());
		assertEquals(pin.artifact(), heads.get(0).get("artifact"));
		assertEquals(1, heads.get(0).get("latest_version"));
		assertEquals("1", artifactService.getArtifactData(pin.artifact()).orElseThrow().getVersion());
		List<Object> after = everything();
		for (int i = 0; i < before.size(); i++) assertNotEquals(before.get(i), after.get(i), "value " + i);
	}

	@Test
	void cAReadOnlyTransactionIsRefused() throws Exception {
		start();
		TransactionTemplate tx = tx();
		tx.setReadOnly(true);
		List<Object> before = everything();
		refusedIn(tx, () -> ensure(D2));
		assertEquals(before, everything());

		bumpOutside();
	}

	@Test
	void dATransactionOfItsOwnInsideAnotherIsRefused() throws Exception {
		start();
		List<Object> before = everything();
		tx().executeWithoutResult(s -> {
			TransactionTemplate inner = tx();
			inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
			refusedIn(inner, () -> ensure(D2));
		});
		assertEquals(before, everything());

		bumpOutside();
	}

	@Test
	void eAnAfterCommitCallbackIsRefused() throws Exception {
		start();
		List<Object> before = everything();
		AtomicReference<Throwable> holder = new AtomicReference<>();
		tx().executeWithoutResult(s -> TransactionSynchronizationManager.registerSynchronization(
				new TransactionSynchronization() {
					@Override
					public void afterCommit() {
						try {
							ensure(D2);
						} catch (Throwable t) {
							holder.set(t);
						}
					}
				}));
		assertNotNull(holder.get(), "the holder is empty");
		assertEquals(IllegalStateException.class, holder.get().getClass());
		assertEquals(TEXT, holder.get().getMessage());
		assertEquals(before, everything());

		bumpOutside();
	}

	@Test
	void fASuspendedTransactionIsNotRefusedAndWhatItWroteSurvivesTheOuterRollback() throws Exception {
		start();
		AtomicReference<EnsureOutcome> o = new AtomicReference<>();
		IllegalStateException e = assertThrows(IllegalStateException.class, () -> tx().executeWithoutResult(s -> {
			TransactionTemplate inner = tx();
			inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
			o.set(inner.execute(st -> {
				try {
					return ensure(D2);
				} catch (Exception x) {
					throw new RuntimeException(x);
				}
			}));
			throw new IllegalStateException("the caller's act fails");
		}));
		assertEquals("the caller's act fails", e.getMessage());

		assertTrue(o.get().created());
		assertEquals(new ReleaseSbomRef(S, 2, rowSha(), R), o.get().pin());
		whole(2, Set.of(1, 2), "2", 2, 1);
	}

	@Test
	void gABoundPersistenceContextIsNotATransaction() throws Exception {
		start();
		EnsureOutcome o = inView(() -> {
			assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
			assertTrue(TransactionSynchronizationManager.hasResource(emf));
			return ensure(D2);
		});
		assertTrue(o.created());
		whole(2, Set.of(1, 2), "2", 2, 1);
	}
}
