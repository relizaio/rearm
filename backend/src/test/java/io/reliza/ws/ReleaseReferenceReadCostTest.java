/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.ComponentData;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.ComponentReadFilter;
import io.reliza.service.GetComponentService;
import io.reliza.service.StatementCounter;
import jakarta.persistence.EntityManagerFactory;

/**
 * Release references, what a read costs (TPF-306, design 3.7; test T-2064): the number of statements of the
 * release-side and the component-side query does not grow with the number of links, of source releases or of source
 * components. Through the queries for a reader with organization-wide read (no filter in the statement), and at the
 * service with a filter of the readable components (the statement's array). The entry check is held out of the
 * second measurement: how many statements a check of read on a release costs depends on the order of the caller's
 * grants, not on links.
 */
class ReleaseReferenceReadCostTest extends ReleaseReferenceReadTestBase {

	@Autowired private EntityManagerFactory emf;
	@Autowired private GetComponentService getComponentService;

	@Test
	void t2064_aReadCostsTheSameStatementsForTwoLinksAndForTwenty() throws Exception {
		World w = world();
		UUID few = product(w.org());
		UUID fewRelease = release(w.org(), few, "1.0.0");
		UUID many = product(w.org());
		UUID manyRelease = release(w.org(), many, "1.0.0");
		Set<UUID> readable = new HashSet<>(Set.of(few, many));
		for (int i = 0; i < 22; i++) {
			UUID d = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
			UUID r = release(w.org(), d, "1.0.0");
			readable.add(d);
			if (i < 2) {
				pinLink(w.org(), r, d, ReleaseReferenceType.DESCRIBES, few, fewRelease);
			} else {
				pinLink(w.org(), r, d, ReleaseReferenceType.DESCRIBES, many, manyRelease);
			}
		}
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));

		long toTwo = StatementCounter.fewest(emf, 3,
				() -> assertEquals(2, toReleaseLinks(fewRelease, "DESCRIBES").size()));
		long toTwenty = StatementCounter.fewest(emf, 3,
				() -> assertEquals(20, toReleaseLinks(manyRelease, "DESCRIBES").size()));
		assertEquals(toTwo, toTwenty, "releaseReferencesToRelease: statements for 2 links and for 20");

		long pageOfTwo = StatementCounter.fewest(emf, 3,
				() -> assertEquals(2, toComponentPage(few, "DESCRIBES", null, null).references().size()));
		long pageOfTwenty = StatementCounter.fewest(emf, 3,
				() -> assertEquals(20, toComponentPage(many, "DESCRIBES", null, null).references().size()));
		assertEquals(pageOfTwo, pageOfTwenty, "releaseReferencesToComponent: statements for 2 links and for 20");

		ComponentReadFilter filter = ComponentReadFilter.of(readable);
		ComponentData fewData = getComponentService.getComponentData(few).orElseThrow();
		ComponentData manyData = getComponentService.getComponentData(many).orElseThrow();
		long filteredTwo = StatementCounter.fewest(emf, 3, () -> assertEquals(2, releaseReferenceService.toRelease(
				w.org(), fewRelease, "1.0.0", fewData, ReleaseReferenceType.DESCRIBES, filter).size()));
		long filteredTwenty = StatementCounter.fewest(emf, 3, () -> assertEquals(20, releaseReferenceService.toRelease(
				w.org(), manyRelease, "1.0.0", manyData, ReleaseReferenceType.DESCRIBES, filter).size()));
		assertEquals(filteredTwo, filteredTwenty, "toRelease with a filter: statements for 2 links and for 20");
		long filteredPageTwo = StatementCounter.fewest(emf, 3, () -> assertEquals(2, releaseReferenceService
				.toComponent(w.org(), few, ReleaseReferenceType.DESCRIBES, 50, 0, filter).references().size()));
		long filteredPageTwenty = StatementCounter.fewest(emf, 3, () -> assertEquals(20, releaseReferenceService
				.toComponent(w.org(), many, ReleaseReferenceType.DESCRIBES, 50, 0, filter).references().size()));
		assertEquals(filteredPageTwo, filteredPageTwenty, "toComponent with a filter: statements for 2 links and for 20");
	}
}
