/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.LinkedHashSet;
import java.util.Set;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.reliza.exceptions.RelizaException;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;

/**
 * FDAW-70 row 2 (REQ-84): a new revision is numbered one above the greatest of the head, the artifact row
 * and rebom's newest version of the serial; a number rebom does not give, or gives unreadably, counts as 0.
 */
class ReleaseSbomNumberTest extends ReleaseSbomServiceTestBase {

	int lastSent() {
		return uploadedDocuments.get(uploadedDocuments.size() - 1).get("version").asInt();
	}

	@Test
	void aRebomAheadIsSteppedOver() throws Exception {
		first("a");
		rebom.put(S, 2);
		state(1, Set.of(1), "1", sha(1), 2, 1);
		logs.clear();
		EnsureOutcome o = ensure(d("b"), pkg());
		assertTrue(o.created());
		assertEquals(3, lastSent());
		assertEquals(1, logged(Level.WARN, "continuing at version 3"));
		assertEquals(0, loggedAny("was stored on artifact"));
		assertEquals(0, errors());
		state(3, Set.of(1, 3), "3", sha(2), 3, 2);
	}

	@Test
	void bRebomAheadWithEqualContentReuses() throws Exception {
		first("a");
		rebom.put(S, 2);
		EnsureOutcome o = ensure(d("a"), pkg());
		assertFalse(o.created());
		assertEquals(1, o.pin().version());
		assertEquals(1, attempts);
		state(1, Set.of(1), "1", sha(1), 2, 1);
	}

	@ParameterizedTest
	@ValueSource(strings = { "x", "null", "throws" })
	void cRebomsNumberUnreadableCountsAsZero(String answer) throws Exception {
		first("a");
		switch (answer) {
			case "x" -> when(artifactService.getArtifactBomLatestVersion(any(), any())).thenReturn("x");
			case "null" -> when(artifactService.getArtifactBomLatestVersion(any(), any())).thenReturn(null);
			default -> when(artifactService.getArtifactBomLatestVersion(any(), any()))
					.thenThrow(new RelizaException("down"));
		}
		logs.clear();
		EnsureOutcome o = ensure(d("b"), pkg());
		assertTrue(o.created());
		assertEquals(2, lastSent());
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);
		assertEquals("throws".equals(answer) ? 1 : 0, logged(Level.WARN, "rebom's newest version of"));
	}

	@Test
	void dControl() throws Exception {
		first("a");
		logs.clear();
		ensure(d("b"), pkg());
		assertEquals(2, lastSent());
		assertEquals(0, loggedAny("continuing at version"));
		state(2, Set.of(1, 2), "2", sha(2), 2, 2);
	}

	@Test
	void eRebomSeveralVersionsAhead() throws Exception {
		first("a");
		rebom.put(S, 7);
		logs.clear();
		EnsureOutcome o = ensure(d("b"), pkg());
		assertTrue(o.created());
		assertEquals(8, lastSent());
		assertEquals(1, logged(Level.WARN, "continuing at version 8"));
		state(8, Set.of(1, 8), "8", sha(2), 8, 2);
	}

	@Test
	void fTheRowCountsWhenRebomsNumberIsMissing() throws Exception {
		first("a");
		tamper = a -> a.setDigestRecords(new LinkedHashSet<>());
		assertThrows(RelizaException.class, () -> ensure(d("b"), pkg()), "the read-back");
		tamper = a -> {};
		when(artifactService.getArtifactBomLatestVersion(any(), any())).thenReturn(null);
		EnsureOutcome o = ensure(d("b"), pkg());
		assertTrue(o.created());
		assertEquals(3, lastSent(), "above the row's 2");
		state(3, Set.of(1, 3), "3", sha(3), 3, 3);
	}
}
