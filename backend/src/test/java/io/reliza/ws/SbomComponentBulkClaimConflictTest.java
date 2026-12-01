/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.SupportClaimConflict;

/**
 * FDAW-161 3.4 item 1, architecture test 7: both bulk mutations refuse a request that carries actively maintained
 * with the end-of-support reason community project, with the constant text, before authorization. The fetcher is
 * built with every collaborator null, as in {@link SbomComponentBulkSupportCapTest}: reaching authorization, a
 * lookup or a repository would throw a NullPointerException instead of the refusal, so a caller without permission
 * gets the same refusal and nothing is read.
 */
class SbomComponentBulkClaimConflictTest {

	static Map<String, Object> unknown(String code) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("code", code);
		return m;
	}

	static Map<String, Object> typeSelector() {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("form", "TYPE");
		m.put("type", "npm");
		return m;
	}

	@Test
	void theExplicitFormRefusesThePairBeforeAnything() {
		SbomComponentDataFetcher f = new SbomComponentDataFetcher();
		RelizaException e = assertThrows(RelizaException.class, () -> f.bulkSetSbomComponentSupport(
				List.of(UUID.randomUUID()), LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null,
				null, null, unknown("COMMUNITY_PROJECT")));
		assertEquals(SupportClaimConflict.BULK_REQUEST_REFUSED, e.getMessage());
		// an empty id list is refused too: the refusal reads the request alone
		RelizaException empty = assertThrows(RelizaException.class, () -> f.bulkSetSbomComponentSupport(List.of(),
				LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null, null, null,
				unknown("COMMUNITY_PROJECT")));
		assertEquals(SupportClaimConflict.BULK_REQUEST_REFUSED, empty.getMessage());
	}

	@Test
	void theSelectorFormRefusesThePairBeforeAnything() {
		SbomComponentDataFetcher f = new SbomComponentDataFetcher();
		RelizaException e = assertThrows(RelizaException.class, () -> f.bulkSetSbomComponentSupportBySelector(
				UUID.randomUUID(), typeSelector(), null, LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null,
				null, null, unknown("COMMUNITY_PROJECT"), null));
		assertEquals(SupportClaimConflict.BULK_REQUEST_REFUSED, e.getMessage());
	}

	@Test
	void controlAnotherReasonPassesTheGuard() {
		SbomComponentDataFetcher f = new SbomComponentDataFetcher();
		// past the guard the null collaborators throw: the pair guard did not refuse it
		Throwable t = assertThrows(Throwable.class, () -> f.bulkSetSbomComponentSupport(List.of(UUID.randomUUID()),
				LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null, null, null,
				unknown("NO_COMMITTED_END_OF_SUPPORT")));
		assertInstanceOf(NullPointerException.class, t, t.toString());
		Throwable s = assertThrows(Throwable.class, () -> f.bulkSetSbomComponentSupportBySelector(UUID.randomUUID(),
				typeSelector(), null, LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null,
				unknown("NO_COMMITTED_END_OF_SUPPORT"), null));
		assertInstanceOf(NullPointerException.class, s, s.toString());
	}
}
