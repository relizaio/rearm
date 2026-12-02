/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.service.SafetyContextTrustPolicy.ReleaseChain;

/** SAFE-8 REQ-808: the pending cap rule of the import writer, pure. */
class SafetyContextImportWriterTest {

	private static final int CAP = 10000;

	/** p2: (before, created, supersededPending) against cap 10000. */
	@Test
	void exceedsPendingCap() {
		assertFalse(SafetyContextImportWriter.exceedsPendingCap(9995, 4, 0, CAP), "9999, cap - 1");
		assertFalse(SafetyContextImportWriter.exceedsPendingCap(9995, 5, 0, CAP), "10000, cap");
		assertTrue(SafetyContextImportWriter.exceedsPendingCap(9995, 6, 0, CAP), "10001, cap + 1");
		assertFalse(SafetyContextImportWriter.exceedsPendingCap(9990, 10, 6, CAP), "worked example, 9994");
		assertFalse(SafetyContextImportWriter.exceedsPendingCap(10001, 0, 0, CAP), "over the cap, no growth");
		assertFalse(SafetyContextImportWriter.exceedsPendingCap(10001, 1, 1, CAP), "net 0");
		assertTrue(SafetyContextImportWriter.exceedsPendingCap(10000, 3, 2, CAP), "net 1, 10001");
		assertFalse(SafetyContextImportWriter.exceedsPendingCap(0, 0, 0, CAP), "nothing");
	}

	/** The cap key is the word pendingcap, the org and the release, and never starts like a line key (an org uuid). */
	@Test
	void pendingCapKey() {
		UUID org = UUID.randomUUID();
		UUID release = UUID.randomUUID();
		assertEquals("pendingcap|" + org + "|" + release,
			SafetyContextImportWriter.pendingCapKey(new ReleaseChain(org, release, UUID.randomUUID(), UUID.randomUUID())));
		assertEquals(SafetyContextImportService.MAX_PENDING_PER_RELEASE, new SafetyContextImportWriter().maxPendingPerRelease);
	}
}
