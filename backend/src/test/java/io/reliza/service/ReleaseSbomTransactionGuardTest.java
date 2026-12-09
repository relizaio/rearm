/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * FDAW-85 row 1 (REQ-124, REQ-125): {@link ReleaseSbomService#ensureVersion} refuses a call made while a
 * transaction is active on the thread, before any read or write, in the unit rig of
 * {@link ReleaseSbomServiceTestBase}. The transaction is the thread state Spring keeps; no Spring context.
 */
class ReleaseSbomTransactionGuardTest extends ReleaseSbomServiceTestBase {

	static final String TEXT = "the release SBOM cannot be stored inside an open transaction";

	@AfterEach
	void noTransactionLeftOnTheThread() {
		assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
		assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
	}

	/** Runs {@code body} with an active transaction named fdaw85-caller on the thread. */
	static void inTransaction(boolean readOnly, Executable body) throws Throwable {
		TransactionSynchronizationManager.initSynchronization();
		try {
			TransactionSynchronizationManager.setActualTransactionActive(true);
			TransactionSynchronizationManager.setCurrentTransactionReadOnly(readOnly);
			TransactionSynchronizationManager.setCurrentTransactionName("fdaw85-caller");
			body.execute();
		} finally {
			TransactionSynchronizationManager.clear();
		}
	}

	static void refused(Executable call) {
		IllegalStateException e = assertThrows(IllegalStateException.class, call);
		assertEquals(IllegalStateException.class, e.getClass());
		assertEquals(TEXT, e.getMessage());
	}

	void untouched() {
		verifyNoInteractions(store.heads, store.versions, synthetic, artifactService, components, orgs, rebomService);
	}

	void clearMocks() {
		clearInvocations(store.heads, store.versions, synthetic, artifactService, components, orgs, rebomService);
	}

	@Test
	void aFirstVersionIsRefusedBeforeAnything() throws Throwable {
		assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
		logs.clear();
		inTransaction(false, () -> refused(() -> ensure(d("a"), pkg())));

		untouched();
		assertEquals(0, attempts);
		assertTrue(store.headRows.isEmpty());
		assertTrue(store.versionRows.isEmpty());
		assertTrue(artifacts.isEmpty());
		assertEquals(1, logs.size());
		LogEvent line = logs.get(0);
		assertEquals(Level.ERROR, line.getLevel());
		String text = line.getMessage().getFormattedMessage();
		assertTrue(text.contains("release SBOM of release " + rd.getUuid()
				+ ": ensureVersion was called inside a transaction"), text);
		assertTrue(text.contains("(name fdaw85-caller, read-only false); refused before any read or write"), text);
		assertEquals(IllegalStateException.class, line.getThrown().getClass());
		assertEquals(TEXT, line.getThrown().getMessage());

		assertTrue(first("a").created());
		state(1, Set.of(1), "1", sha(1), 1, 1);
	}

	@Test
	void anExistingIdentityRefusesABumpAReuseAndATeaReuse() throws Throwable {
		first("a");
		clearMocks();
		logs.clear();
		inTransaction(false, () -> refused(() -> ensure(d("b"), pkg())));
		inTransaction(false, () -> refused(() -> ensure(d("a"), pkg())));
		inTransaction(false, () -> refused(() -> ensure(d("a"), tea(UUID.randomUUID()))));

		untouched();
		state(1, Set.of(1), "1", sha(1), 1, 1);
		assertEquals(1, attempts);
		assertEquals(3, logged(Level.ERROR, "ensureVersion was called inside a transaction"));

		assertTrue(ensure(d("b"), pkg()).created());
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);
	}

	@Test
	void aReadOnlyTransactionIsRefusedToo() throws Throwable {
		logs.clear();
		inTransaction(true, () -> refused(() -> ensure(d("a"), pkg())));

		assertEquals(1, logged(Level.ERROR, "(name fdaw85-caller, read-only true); refused before any read or write"));
		untouched();
		assertEquals(0, attempts);

		assertTrue(first("a").created());
		state(1, Set.of(1), "1", sha(1), 1, 1);
	}

	@Test
	void synchronizationWithoutATransactionIsNotRefused() throws Exception {
		TransactionSynchronizationManager.initSynchronization();
		try {
			assertTrue(TransactionSynchronizationManager.isSynchronizationActive());
			assertTrue(first("a").created());
		} finally {
			TransactionSynchronizationManager.clearSynchronization();
		}
		state(1, Set.of(1), "1", sha(1), 1, 1);
	}

	@Test
	void theRefusalComesBeforeTheLeaseCheck() throws Throwable {
		TeaPublishLock.Lease other = new TeaPublishLock.Lease(null, UUID.randomUUID());
		inTransaction(false, () -> refused(() -> service.ensureVersion(rd, PROFILE, d("a"), other, pkg(), WU)));

		assertThrows(IllegalArgumentException.class,
				() -> service.ensureVersion(rd, PROFILE, d("a"), other, pkg(), WU));
	}
}
