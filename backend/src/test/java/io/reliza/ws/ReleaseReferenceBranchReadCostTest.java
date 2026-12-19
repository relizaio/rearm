/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.ComponentReadFilter;
import io.reliza.service.StatementCounter;
import jakarta.persistence.EntityManagerFactory;

/**
 * Release references from a branch, what a read costs (TPF-352, design 3.6 step 2a; mutation round 1): the branches
 * of the links of an answer are read in one statement whatever their number, so the number of statements of a page
 * of two links from two branches is that of a page of twenty links from twenty branches.
 */
class ReleaseReferenceBranchReadCostTest extends ReleaseReferenceReadTestBase {

	@Autowired private EntityManagerFactory emf;

	@Test
	void aPageOfBranchLinksCostsTheSameStatementsForTwoBranchesAndForTwenty() throws Exception {
		World w = world();
		UUID few = product(w.org());
		UUID fewRelease = release(w.org(), few, "1.0.0");
		UUID many = product(w.org());
		UUID manyRelease = release(w.org(), many, "1.0.0");
		UUID d = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		for (int i = 0; i < 22; i++) {
			UUID branch = featureBranch(d);
			insertBranchLink(w.org(), "ACTIVE", branch, d, i < 2 ? few : many, i < 2 ? fewRelease : manyRelease, null);
		}
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));

		long pageOfTwo = StatementCounter.fewest(emf, 3, () -> assertEquals(2,
				toComponentPage(few, "DESCRIBES", null, null).references().size()));
		long pageOfTwenty = StatementCounter.fewest(emf, 3, () -> assertEquals(20,
				toComponentPage(many, "DESCRIBES", null, null).references().size()));
		assertEquals(pageOfTwo, pageOfTwenty, "releaseReferencesToComponent: statements for 2 branch links and for 20");
		long toTwo = StatementCounter.fewest(emf, 3, () -> assertEquals(2, toReleaseLinks(fewRelease, "DESCRIBES").size()));
		long toTwenty = StatementCounter.fewest(emf, 3,
				() -> assertEquals(20, toReleaseLinks(manyRelease, "DESCRIBES").size()));
		assertEquals(toTwo, toTwenty, "releaseReferencesToRelease: statements for 2 branch links and for 20");
		assertEquals(ReleaseReferenceType.DESCRIBES.name(), toReleaseLinks(fewRelease, "DESCRIBES").get(0).get("type"));
	}

	@Test
	void aLinkFromAReleaseAndALinkFromABranchCostTheSameStatementsEachReadingTheMarksOfItsOwnSource() throws Exception {
		World w = world();
		UUID fromRelease = product(w.org());
		release(w.org(), fromRelease, "1.0.0");
		UUID fromBranch = product(w.org());
		release(w.org(), fromBranch, "1.0.0");
		rangeLink(w.org(), w.d1(), w.d(), fromRelease, "vers:semver/>=1.0.0");
		insertBranchLink(w.org(), "ACTIVE", baseBranch(w.d()), w.d(), fromBranch, null, "vers:semver/>=1.0.0");
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));

		long ofARelease = StatementCounter.fewest(emf, 3, () -> assertEquals(1,
				toComponentPage(fromRelease, "DESCRIBES", null, null).references().size()));
		long ofABranch = StatementCounter.fewest(emf, 3, () -> assertEquals(1,
				toComponentPage(fromBranch, "DESCRIBES", null, null).references().size()));
		assertEquals(ofARelease, ofABranch, "one read of the marks of the source, a release or a branch, and no other");
	}

	@Test
	void t4534_everyReadCostsTheSameStatementsForTwoBranchLinksAndForTwentyWhateverTheirThresholds() throws Exception {
		World w = world();
		ReleaseReferenceMinLifecycle[] thresholds = ReleaseReferenceMinLifecycle.values();
		ReleaseLifecycle[] lifecycles = { ReleaseLifecycle.DRAFT, ReleaseLifecycle.ASSEMBLED,
				ReleaseLifecycle.READY_TO_SHIP, ReleaseLifecycle.GENERAL_AVAILABILITY };
		UUID few = product(w.org());
		UUID fewRelease = release(w.org(), few, "1.0.0");
		UUID many = product(w.org());
		UUID manyRelease = release(w.org(), many, "1.0.0");
		UUID d = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		for (int i = 0; i < 22; i++) {
			UUID branch = featureBranch(d);
			releaseAt(w.org(), d, branch, "1." + i + ".0", lifecycles[i % 4], i);
			UUID link = insertBranchLink(w.org(), "ACTIVE", branch, d, i < 2 ? few : many, i < 2 ? fewRelease : manyRelease,
					null);
			jdbc.update("UPDATE rearm.release_references SET record_data = jsonb_set(record_data, '{minLifecycle}',"
					+ " to_jsonb(CAST(? AS text))) WHERE uuid = ?", thresholds[(i / 2) % 4].name(), link);
		}
		UUID fewBranch = featureBranch(d);
		UUID manyBranch = featureBranch(d);
		UUID fewSource = releaseAt(w.org(), d, fewBranch, "7.0.0", ReleaseLifecycle.ASSEMBLED, 30);
		UUID manySource = releaseAt(w.org(), d, manyBranch, "8.0.0", ReleaseLifecycle.ASSEMBLED, 31);
		for (int i = 0; i < 20; i++) {
			UUID target = release(w.org(), many, "2." + i + ".0");
			if (i < 2) insertBranchLink(w.org(), "ACTIVE", fewBranch, d, many, target, null);
			insertBranchLink(w.org(), "ACTIVE", manyBranch, d, many, target, null);
		}
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));

		long toTwo = StatementCounter.fewest(emf, 3, () -> assertEquals(2, toReleaseLinks(fewRelease, "DESCRIBES").size()));
		long toTwenty = StatementCounter.fewest(emf, 3,
				() -> assertEquals(20, toReleaseLinks(manyRelease, "DESCRIBES").size()));
		assertEquals(toTwo, toTwenty, "releaseReferencesToRelease");
		long pageTwo = StatementCounter.fewest(emf, 3,
				() -> assertEquals(2, toComponentPage(few, "DESCRIBES", null, null).references().size()));
		long pageTwenty = StatementCounter.fewest(emf, 3,
				() -> assertEquals(20, toComponentPage(many, "DESCRIBES", 20, null).references().size()));
		assertEquals(pageTwo, pageTwenty, "releaseReferencesToComponent");
		long ofTwo = StatementCounter.fewest(emf, 3, () -> assertEquals(2, ofSourceLinks(fewSource).size()));
		long ofTwenty = StatementCounter.fewest(emf, 3, () -> assertEquals(20, ofSourceLinks(manySource).size()));
		assertEquals(ofTwo, ofTwenty, "releaseReferencesOfSource");
		long branchTwo = StatementCounter.fewest(emf, 3, () -> assertEquals(2, ofSourceBranchLinks(fewBranch, null).size()));
		long branchTwenty = StatementCounter.fewest(emf, 3, () -> assertEquals(20, ofSourceBranchLinks(manyBranch, null).size()));
		assertEquals(branchTwo, branchTwenty, "releaseReferencesOfSourceBranch");

		ComponentReadFilter filter = ComponentReadFilter.of(Set.of(d, few, many));
		long filteredTwo = StatementCounter.fewest(emf, 3, () -> assertEquals(2, releaseReferenceService
				.ofSourceBranch(w.org(), fewBranch, d, ReleaseReferenceStatus.ACTIVE, filter).size()));
		long filteredTwenty = StatementCounter.fewest(emf, 3, () -> assertEquals(20, releaseReferenceService
				.ofSourceBranch(w.org(), manyBranch, d, ReleaseReferenceStatus.ACTIVE, filter).size()));
		assertEquals(filteredTwo, filteredTwenty, "ofSourceBranch with a filter");
		long filteredSourceTwo = StatementCounter.fewest(emf, 3, () -> assertEquals(2, releaseReferenceService
				.ofSource(w.org(), fewSource, fewBranch, d, ReleaseReferenceStatus.ACTIVE, filter).size()));
		long filteredSourceTwenty = StatementCounter.fewest(emf, 3, () -> assertEquals(20, releaseReferenceService
				.ofSource(w.org(), manySource, manyBranch, d, ReleaseReferenceStatus.ACTIVE, filter).size()));
		assertEquals(filteredSourceTwo, filteredSourceTwenty, "ofSource with a filter");
	}
}
