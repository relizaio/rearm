/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.ReleaseReference;
import io.reliza.repositories.BranchRepository;
import io.reliza.repositories.BranchRepository.BranchMark;
import io.reliza.repositories.ReleaseReferenceRepository;
import io.reliza.repositories.ReleaseReferenceRepository.LiveCounts;

/**
 * Release references of a branch (TPF-352, mutation round 2 of TPF-376, mutant tester T-1): the statements of the
 * repository called directly, each against rows that differ from the wanted ones in exactly one thing - the branch,
 * the key, the status, a pin where a range is wanted and the other way round, a link of a release whose uuid is the
 * branch's - written by JDBC, past every rule of the service. A finder is the first of two layers (then the unique
 * index) and a count the first of two (then the limit), and in a create the second answers where the first is lost:
 * these tests call the first alone, so no other layer can hide a statement that lets a wrong row in or keeps the
 * wanted one out. The keyed finders answer one row at most, so a statement that lets a second row in is seen as that.
 * The twin of {@link ReleaseReferenceFindersTest}, which holds the statements of a release.
 */
class ReleaseReferenceBranchFindersTest extends ReleaseReferenceTestBase {

	@Autowired private ReleaseReferenceRepository repository;
	@Autowired private BranchRepository branchRepository;
	@Autowired private PlatformTransactionManager transactionManager;

	private static final String RANGE = "vers:semver/>=1.0.0";
	private static final String DESCRIBES = "DESCRIBES";
	private static final String DERIVED_FROM = "DERIVED_FROM";

	private UUID branchPin(UUID org, String status, UUID branch, UUID targetComponent, UUID targetRelease) {
		return insertBranchLink(org, status, branch, UUID.randomUUID(), targetComponent, targetRelease, null);
	}

	private UUID branchRange(UUID org, String status, UUID branch, UUID targetComponent) {
		return insertBranchLink(org, status, branch, UUID.randomUUID(), targetComponent, null, RANGE);
	}

	private UUID releasePin(UUID org, String status, UUID sourceRelease, UUID targetComponent, UUID targetRelease) {
		return insert(org, DESCRIBES, status, sourceRelease, UUID.randomUUID(), targetComponent, targetRelease, null);
	}

	private UUID releaseRange(UUID org, String status, UUID sourceRelease, UUID targetComponent) {
		return insert(org, DESCRIBES, status, sourceRelease, UUID.randomUUID(), targetComponent, null, RANGE);
	}

	private Optional<ReleaseReference> livePin(UUID branch, String type, UUID target) {
		return assertDoesNotThrow(() -> repository.findLiveBranchPin(branch.toString(), type, target.toString()),
				"a keyed finder answers one row at most");
	}

	private Optional<ReleaseReference> liveRange(UUID branch, String type, UUID targetComponent) {
		return assertDoesNotThrow(() -> repository.findLiveBranchRange(branch.toString(), type, targetComponent.toString()),
				"a keyed finder answers one row at most");
	}

	// ---------- the keyed lookups ----------

	@Test
	void theLivePinOfABranchKeyIsTheOneRowOfThatBranchTypeAndTarget() {
		UUID org = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID t = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		UUID wanted = branchPin(org, "ACTIVE", b, c, t);
		branchPin(org, "ARCHIVED", b, c, t);
		branchPin(org, "ACTIVE", b, c, UUID.randomUUID());
		branchPin(org, "ACTIVE", UUID.randomUUID(), c, t);
		branchRange(org, "ACTIVE", b, c);
		releasePin(org, "ACTIVE", b, c, t);
		assertEquals(Optional.of(wanted), livePin(b, DESCRIBES, t).map(ReleaseReference::getUuid));
		assertEquals(Optional.empty(), livePin(b, DERIVED_FROM, t), "the type is part of the key");
		assertEquals(Optional.empty(), livePin(b, DESCRIBES, UUID.randomUUID()));
		assertEquals(Optional.empty(), livePin(UUID.randomUUID(), DESCRIBES, t));
	}

	@Test
	void aBranchPinThatIsOnlyArchivedIsNotTheLivePinOfItsKey() {
		UUID b = UUID.randomUUID();
		UUID t = UUID.randomUUID();
		branchPin(UUID.randomUUID(), "ARCHIVED", b, UUID.randomUUID(), t);
		assertEquals(Optional.empty(), livePin(b, DESCRIBES, t));
	}

	@Test
	void aPinOfAReleaseWhoseUuidIsTheBranchsIsNotTheLivePinOfTheBranch() {
		UUID b = UUID.randomUUID();
		UUID t = UUID.randomUUID();
		releasePin(UUID.randomUUID(), "ACTIVE", b, UUID.randomUUID(), t);
		assertEquals(Optional.empty(), livePin(b, DESCRIBES, t), "a release link has no source branch");
	}

	@Test
	void theLiveRangeOfABranchKeyIsTheOneRowOfThatBranchTypeAndTargetComponent() {
		UUID org = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		UUID wanted = branchRange(org, "ACTIVE", b, c);
		branchRange(org, "ARCHIVED", b, c);
		branchRange(org, "ACTIVE", b, UUID.randomUUID());
		branchRange(org, "ACTIVE", UUID.randomUUID(), c);
		branchPin(org, "ACTIVE", b, c, UUID.randomUUID());
		releaseRange(org, "ACTIVE", b, c);
		assertEquals(Optional.of(wanted), liveRange(b, DESCRIBES, c).map(ReleaseReference::getUuid));
		assertEquals(Optional.empty(), liveRange(b, DERIVED_FROM, c), "the type is part of the key");
		assertEquals(Optional.empty(), liveRange(b, DESCRIBES, UUID.randomUUID()));
		assertEquals(Optional.empty(), liveRange(UUID.randomUUID(), DESCRIBES, c));
	}

	@Test
	void aBranchRangeThatIsOnlyArchivedIsNotTheLiveRangeOfItsKey() {
		UUID b = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		branchRange(UUID.randomUUID(), "ARCHIVED", b, c);
		assertEquals(Optional.empty(), liveRange(b, DESCRIBES, c));
	}

	@Test
	void aBranchPinOfTheComponentIsNotTheLiveRangeOfTheComponentAndTheOtherWayRound() {
		UUID org = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		UUID t = UUID.randomUUID();
		UUID pin = branchPin(org, "ACTIVE", b, c, t);
		assertEquals(Optional.empty(), liveRange(b, DESCRIBES, c), "a pin holds no range");
		UUID c2 = UUID.randomUUID();
		UUID range = branchRange(org, "ACTIVE", b, c2);
		assertEquals(Optional.of(pin), livePin(b, DESCRIBES, t).map(ReleaseReference::getUuid));
		assertEquals(Optional.empty(), livePin(b, DESCRIBES, c2), "a range holds no pin");
		assertEquals(Optional.of(range), liveRange(b, DESCRIBES, c2).map(ReleaseReference::getUuid));
	}

	// ---------- the counts ----------

	@Test
	void theLiveLinksOfASourceBranchAreCountedAllAndAsRangesAndNoOtherLink() {
		UUID org = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		branchPin(org, "ACTIVE", b, UUID.randomUUID(), UUID.randomUUID());
		branchPin(org, "ACTIVE", b, UUID.randomUUID(), UUID.randomUUID());
		branchRange(org, "ACTIVE", b, UUID.randomUUID());
		branchRange(org, "ACTIVE", b, UUID.randomUUID());
		branchRange(org, "ACTIVE", b, UUID.randomUUID());
		branchPin(org, "ARCHIVED", b, UUID.randomUUID(), UUID.randomUUID());
		branchRange(org, "ARCHIVED", b, UUID.randomUUID());
		branchPin(org, "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
		branchRange(org, "ACTIVE", UUID.randomUUID(), UUID.randomUUID());
		releasePin(org, "ACTIVE", b, UUID.randomUUID(), UUID.randomUUID());
		releaseRange(org, "ACTIVE", b, UUID.randomUUID());
		LiveCounts counts = repository.countLiveOfSourceBranch(b.toString());
		assertEquals(5, counts.getTotal());
		assertEquals(3, counts.getRanges());
		LiveCounts none = repository.countLiveOfSourceBranch(UUID.randomUUID().toString());
		assertEquals(0, none.getTotal());
		assertEquals(0, none.getRanges());
	}

	@Test
	void theBranchLinksOfASourceComponentAreCountedOfAnyStatusAndNoReleaseLink() {
		UUID org = UUID.randomUUID();
		UUID component = UUID.randomUUID();
		insertBranchLink(org, "ACTIVE", UUID.randomUUID(), component, UUID.randomUUID(), UUID.randomUUID(), null);
		insertBranchLink(org, "ARCHIVED", UUID.randomUUID(), component, UUID.randomUUID(), UUID.randomUUID(), null);
		insertBranchLink(org, "ACTIVE", UUID.randomUUID(), component, UUID.randomUUID(), null, RANGE);
		insert(org, DESCRIBES, "ACTIVE", UUID.randomUUID(), component, UUID.randomUUID(), UUID.randomUUID(), null);
		insert(org, DESCRIBES, "ARCHIVED", UUID.randomUUID(), component, UUID.randomUUID(), null, RANGE);
		insertBranchLink(UUID.randomUUID(), "ACTIVE", UUID.randomUUID(), component, UUID.randomUUID(),
				UUID.randomUUID(), null);
		insertBranchLink(org, "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null);
		assertEquals(3, repository.countBranchLinksOfSourceComponent(org.toString(), component.toString()));
		assertEquals(0, repository.countBranchLinksOfSourceComponent(org.toString(), UUID.randomUUID().toString()));
		assertEquals(0, repository.countBranchLinksOfSourceComponent(UUID.randomUUID().toString(), component.toString()));
	}

	// ---------- the re-point of the fold ----------

	@Test
	void theRepointOfASourceComponentTakesTheReleaseLinksOfAnyStatusAndNeverABranchLink() {
		UUID org = UUID.randomUUID();
		UUID from = UUID.randomUUID();
		UUID to = UUID.randomUUID();
		UUID liveRelease = insert(org, DESCRIBES, "ACTIVE", UUID.randomUUID(), from, UUID.randomUUID(), UUID.randomUUID(), null);
		UUID archivedRelease = insert(org, DESCRIBES, "ARCHIVED", UUID.randomUUID(), from, UUID.randomUUID(), null, RANGE);
		UUID liveBranch = insertBranchLink(org, "ACTIVE", UUID.randomUUID(), from, UUID.randomUUID(), UUID.randomUUID(), null);
		UUID archivedBranch = insertBranchLink(org, "ARCHIVED", UUID.randomUUID(), from, UUID.randomUUID(), null, RANGE);
		UUID otherOrg = insert(UUID.randomUUID(), DESCRIBES, "ACTIVE", UUID.randomUUID(), from, UUID.randomUUID(),
				UUID.randomUUID(), null);
		UUID otherComponent = insert(org, DESCRIBES, "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
				UUID.randomUUID(), null);
		String otherComponentFrom = sourceComponentOf(otherComponent);
		int rows = new TransactionTemplate(transactionManager).execute(
				status -> repository.repointSourceComponent(org.toString(), from.toString(), to.toString()));
		assertEquals(2, rows, "the two release links of the member, whatever their status");
		assertEquals(to.toString(), sourceComponentOf(liveRelease));
		assertEquals(to.toString(), sourceComponentOf(archivedRelease));
		assertEquals(from.toString(), sourceComponentOf(liveBranch), "a branch link stays on the branch's component");
		assertEquals(from.toString(), sourceComponentOf(archivedBranch));
		assertEquals(from.toString(), sourceComponentOf(otherOrg), "nothing of another organization");
		assertEquals(otherComponentFrom, sourceComponentOf(otherComponent), "nothing of another component");
		int again = new TransactionTemplate(transactionManager).execute(
				status -> repository.repointSourceComponent(org.toString(), from.toString(), to.toString()));
		assertEquals(0, again, "nothing of a release link is left on the member");
		assertEquals(2, repository.countBranchLinksOfSourceComponent(org.toString(), from.toString()));
	}

	private String sourceComponentOf(UUID link) {
		return jdbc.queryForObject("SELECT record_data->>'sourceComponent' FROM rearm.release_references WHERE uuid = ?",
				String.class, link);
	}

	// ---------- the marks of branches ----------

	@Test
	void theMarksOfBranchesAreOneRowForEachNamedBranchAndNothingForAnUnknownOne() throws Exception {
		World w = world();
		UUID feature = featureBranch(w.d());
		UUID base = baseBranch(w.p());
		UUID archived = featureBranch(w.p());
		branchService.archiveBranch(archived, WU);
		UUID notNamed = featureBranch(w.d());
		String csv = feature + "," + base + "," + archived + "," + UUID.randomUUID();
		List<BranchMark> marks = assertDoesNotThrow(() -> branchRepository.findBranchMarks(csv),
				"the uuids are split on the comma");
		assertEquals(3, marks.size(), "one row for each named branch that exists, and not the branch that is not named " + notNamed);
		BranchMark f = marks.stream().filter(m -> feature.equals(m.getUuid())).findFirst().orElseThrow();
		BranchMark b = marks.stream().filter(m -> base.equals(m.getUuid())).findFirst().orElseThrow();
		BranchMark a = marks.stream().filter(m -> archived.equals(m.getUuid())).findFirst().orElseThrow();
		assertEquals(w.org().toString(), f.getOrg());
		assertEquals(w.d().toString(), f.getComponent());
		assertEquals(nameOf(feature), f.getName());
		assertEquals("FEATURE", f.getType());
		assertEquals("ACTIVE", f.getStatus());
		assertEquals(w.org().toString(), b.getOrg());
		assertEquals(w.p().toString(), b.getComponent());
		assertEquals(nameOf(base), b.getName());
		assertEquals("BASE", b.getType());
		assertEquals("ACTIVE", b.getStatus());
		assertEquals(w.org().toString(), a.getOrg());
		assertEquals(w.p().toString(), a.getComponent());
		assertEquals(nameOf(archived), a.getName());
		assertEquals("FEATURE", a.getType());
		assertEquals("ARCHIVED", a.getStatus());
		assertEquals(List.of(), branchRepository.findBranchMarks(UUID.randomUUID().toString()));
		assertEquals(1, branchRepository.findBranchMarks(notNamed.toString()).size());
	}

	private String nameOf(UUID branch) {
		return jdbc.queryForObject("SELECT record_data->>'name' FROM rearm.branches WHERE uuid = ?", String.class, branch);
	}
}
