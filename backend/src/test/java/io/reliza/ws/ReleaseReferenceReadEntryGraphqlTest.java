/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import graphql.ExecutionResult;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.service.ComponentReadFilter;
import io.reliza.service.ReleaseReferenceService;

/**
 * What the three read queries of release references answer at their entry and per type (TPF-312, round 2 of the
 * mutation hop, items T-1, T-2 and T-3 of the mutant tester): the layer that refuses a caller with no authentication,
 * the attributes of the fetchers and of the three reads that no call through a plain bean can see, and the type of a
 * served answer for each of the two types.
 */
class ReleaseReferenceReadEntryGraphqlTest extends ReleaseReferenceReadTestBase {

	private static final String K1 = "isAuthenticated()";

	private static Method fetcher(String name) throws NoSuchMethodException {
		return ReleaseReferenceDataFetcher.class.getMethod(name, DgsDataFetchingEnvironment.class);
	}

	// ---------- T-3: K1, the authentication layer of the entry ----------

	@Test
	void anUnauthenticatedCallerIsRefusedAtTheEntryOfEachQuery() throws Exception {
		World w = world();
		pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		SecurityContextHolder.clearContext();
		Map<String, ExecutionResult> answers = Map.of(
				"releaseReferencesOfSource", ofSource(w.d1(), null),
				"releaseReferencesToRelease", toRelease(w.p100(), "DESCRIBES"),
				"releaseReferencesToComponent", toComponent(w.p(), "DESCRIBES", 10, 0));
		assertEquals(3, answers.size());
		for (Map.Entry<String, ExecutionResult> a : answers.entrySet()) {
			ExecutionResult r = a.getValue();
			assertEquals(1, r.getErrors().size(), a.getKey() + ": " + r.getErrors());
			String message = r.getErrors().get(0).getMessage();
			assertNotEquals(NOT_AUTHORIZED, message, a.getKey() + ": the body refused, not the entry layer");
			assertTrue(message.startsWith("Internal server error"), a.getKey() + ": the entry layer answers: " + message);
			assertEquals("UNAVAILABLE", String.valueOf(r.getErrors().get(0).getExtensions().get("errorType")), a.getKey());
		}
	}

	@Test
	void eachQueryFetcherCarriesTheAuthenticationCheckOfTheEntry() throws Exception {
		for (String name : List.of("releaseReferencesOfSource", "releaseReferencesToRelease",
				"releaseReferencesToComponent", "releaseReferencesOfSourceBranch")) {
			PreAuthorize check = fetcher(name).getAnnotation(PreAuthorize.class);
			assertNotNull(check, name + " is checked at its entry");
			assertEquals(K1, check.value(), name);
		}
	}

	// ---------- T-1: the three reads are read-only transactions ----------

	@Test
	void theReadsAreReadOnlyTransactions() throws Exception {
		List<Method> reads = List.of(
				ReleaseReferenceService.class.getMethod("ofSource", UUID.class, UUID.class, UUID.class, UUID.class,
						ReleaseReferenceStatus.class, ComponentReadFilter.class),
				ReleaseReferenceService.class.getMethod("ofSourceBranch", UUID.class, UUID.class, UUID.class,
						ReleaseReferenceStatus.class, ComponentReadFilter.class),
				ReleaseReferenceService.class.getMethod("toRelease", UUID.class, UUID.class, String.class,
						ComponentData.class, ReleaseReferenceType.class, ComponentReadFilter.class),
				ReleaseReferenceService.class.getMethod("toComponent", UUID.class, UUID.class,
						ReleaseReferenceType.class, int.class, int.class, ComponentReadFilter.class));
		for (Method read : reads) {
			Transactional t = read.getAnnotation(Transactional.class);
			assertNotNull(t, read.getName() + " runs in a transaction");
			assertTrue(t.readOnly(), read.getName() + " runs in a read-only transaction");
		}
	}

	// ---------- T-2: the type of a served answer ----------

	@Test
	void aServedAnswerCarriesTheTypeOfItsLinkInEachOfTheThreeQueries() throws Exception {
		World w = world();
		UUID derived = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DERIVED_FROM, w.p(), w.p150());
		UUID describes = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID derivedOther = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DERIVED_FROM, w.p(), w.p200());
		signInAs(w.w());
		List<Map<String, Object>> ofSource = ofSourceLinks(w.d1());
		assertEquals(3, ofSource.size());
		assertEquals("DERIVED_FROM", linkOf(ofSource, derived).get("type"));
		assertEquals("DERIVED_FROM", linkOf(ofSource, derivedOther).get("type"));
		assertEquals("DESCRIBES", linkOf(ofSource, describes).get("type"));
		assertEquals("DERIVED_FROM", linkOf(toReleaseLinks(w.p150(), "DERIVED_FROM"), derived).get("type"));
		assertEquals("DESCRIBES", linkOf(toReleaseLinks(w.p100(), "DESCRIBES"), describes).get("type"));
		Page derivedPage = toComponentPage(w.p(), "DERIVED_FROM", null, null);
		assertEquals(2, derivedPage.references().size());
		assertEquals("DERIVED_FROM", linkOf(derivedPage.references(), derived).get("type"));
		assertEquals("DERIVED_FROM", linkOf(derivedPage.references(), derivedOther).get("type"));
		Page describesPage = toComponentPage(w.p(), "DESCRIBES", null, null);
		assertEquals(List.of(describes), describesPage.uuids());
		assertEquals("DESCRIBES", describesPage.references().get(0).get("type"));
		assertFalse(describesPage.hasMore());
	}
}
