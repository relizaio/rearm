/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.ReleaseRepository.BranchReleaseMark;

/**
 * The batch statement of the branch reads (TPF-352, design 3.6; tests T-4524 and T-5900): for each named branch, each
 * component found on it and each named lifecycle, the newest release of the organization, one row at most, by line
 * order, then creation date; no row for a release of another organization, a pending or a cancelled one or an unnamed
 * branch; a release row of another component on the branch takes no row of the branch's own component; and the marks
 * answer their branch and line order.
 */
class ReleaseReferenceBatchFindersTest extends ReleaseReferenceReadTestBase {

	private static final String LIFECYCLES = "DRAFT,ASSEMBLED,READY_TO_SHIP,GENERAL_AVAILABILITY,END_OF_MARKETING,"
			+ "END_OF_DISTRIBUTION,END_OF_SUPPORT,END_OF_LIFE";

	@Autowired private ReleaseRepository releaseRepository;

	private void lineOrder(UUID release, String order) {
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{lineOrder}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", order, release);
	}

	private Map<String, UUID> byBranchAndLifecycle(List<BranchReleaseMark> rows) {
		return rows.stream().collect(Collectors.toMap(m -> m.getBranch() + " " + m.getLifecycle(),
				BranchReleaseMark::getUuid));
	}

	@Test
	void t4524_theNewestReleasePerBranchAndLifecycleAndNothingElse() throws Exception {
		World w = world();
		UUID b1 = featureBranch(w.d());
		UUID b2 = featureBranch(w.d());
		UUID b3 = featureBranch(w.d());
		UUID unnamed = featureBranch(w.d());
		UUID a1Old = releaseAt(w.org(), w.d(), b1, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID a1New = releaseAt(w.org(), w.d(), b1, "0.1.1", ReleaseLifecycle.ASSEMBLED, 2);
		UUID d1 = releaseAt(w.org(), w.d(), b1, "0.1.2", ReleaseLifecycle.DRAFT, 3);
		releaseAt(w.org(), w.d(), b1, "0.1.3", ReleaseLifecycle.PENDING, 4);
		releaseAt(w.org(), w.d(), b1, "0.1.4", ReleaseLifecycle.CANCELLED, 5);
		UUID foreign = releaseAt(w.org(), w.d(), b1, "0.1.5", ReleaseLifecycle.ASSEMBLED, 6);
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{org}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", UUID.randomUUID().toString(), foreign);
		UUID lined = releaseAt(w.org(), w.d(), b2, "0.2.0", ReleaseLifecycle.READY_TO_SHIP, 1);
		lineOrder(lined, "0001");
		UUID plainLater = releaseAt(w.org(), w.d(), b2, "0.2.1", ReleaseLifecycle.READY_TO_SHIP, 9);
		UUID higherLine = releaseAt(w.org(), w.d(), b2, "0.2.2", ReleaseLifecycle.GENERAL_AVAILABILITY, 1);
		lineOrder(higherLine, "0002");
		UUID lowerLine = releaseAt(w.org(), w.d(), b2, "0.2.3", ReleaseLifecycle.GENERAL_AVAILABILITY, 9);
		lineOrder(lowerLine, "0001");
		UUID only = releaseAt(w.org(), w.d(), b3, "0.3.0", ReleaseLifecycle.END_OF_LIFE, 1);

		String branches = b1 + "," + b2 + "," + b3 + "," + unnamed;
		List<BranchReleaseMark> rows = releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(branches, LIFECYCLES,
				w.org().toString());
		Map<String, UUID> found = byBranchAndLifecycle(rows);
		assertEquals(Map.of(b1 + " ASSEMBLED", a1New, b1 + " DRAFT", d1, b2 + " READY_TO_SHIP", lined,
				b2 + " GENERAL_AVAILABILITY", higherLine, b3 + " END_OF_LIFE", only), found,
				"one row per branch and lifecycle: the newest, a line order first; no pending, cancelled, foreign or unnamed");
		assertEquals(5, rows.size());
		assertEquals(List.of(), releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(branches, LIFECYCLES,
				UUID.randomUUID().toString()), "another organization names the same branches and gets nothing");
		assertEquals(List.of(), releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle("", LIFECYCLES,
				w.org().toString()));
		assertEquals(Map.of(b1 + " DRAFT", d1), byBranchAndLifecycle(releaseRepository
				.findNewestReleaseMarksPerBranchAndLifecycle(b1.toString(), "DRAFT", w.org().toString())),
				"only the named lifecycles");
		assertNotEquals(plainLater, found.get(b2 + " READY_TO_SHIP"));
		assertNotEquals(a1Old, found.get(b1 + " ASSEMBLED"));

		BranchReleaseMark mark = releaseRepository.findReleaseMarks(lined.toString()).get(0);
		assertEquals(b2.toString(), mark.getBranch());
		assertEquals("0001", mark.getLineOrder());
		assertEquals(jdbc.queryForObject("SELECT created_date FROM rearm.releases WHERE uuid = ?", Timestamp.class, lined)
				.toInstant(), mark.getCreatedDate());
		BranchReleaseMark plain = releaseRepository.findReleaseMarks(only.toString()).get(0);
		assertEquals(b3.toString(), plain.getBranch());
		assertNull(plain.getLineOrder());
	}

	@Test
	void theNamedBranchesAreOneTextWhateverTheirNumber() throws Exception {
		World w = world();
		UUID real = featureBranch(w.d());
		UUID release = releaseAt(w.org(), w.d(), real, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		String branches = Stream.concat(Stream.generate(UUID::randomUUID).limit(1500)
				.map(UUID::toString), Stream.of(real.toString())).collect(Collectors.joining(","));
		assertEquals(Map.of(real + " ASSEMBLED", release), byBranchAndLifecycle(releaseRepository
				.findNewestReleaseMarksPerBranchAndLifecycle(branches, LIFECYCLES, w.org().toString())));
	}

	/** Gives {@code releases} {@code branch} as their branch and leaves their component: no writer makes such a row. */
	private void moveBranchOnly(UUID branch, List<UUID> releases) {
		for (UUID release : releases) {
			jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{branch}',"
					+ " to_jsonb(CAST(? AS text))) WHERE uuid = ?", branch.toString(), release);
		}
	}

	private static List<UUID> uuidsOfComponent(List<BranchReleaseMark> rows, UUID component) {
		return rows.stream().filter(m -> component.toString().equals(m.getComponent())).map(BranchReleaseMark::getUuid)
				.sorted().toList();
	}

	@Test
	void t5900_aRowOfAnotherComponentOnTheBranchTakesNoRowOfTheBranchsOwnComponent() throws Exception {
		World w = world();
		UUID x1 = plainComponent(w.org());
		UUID x2 = plainComponent(w.org());
		UUID b1 = featureBranch(w.d());
		UUID b2 = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b1, "0.1.0", ReleaseLifecycle.GENERAL_AVAILABILITY, 1);
		releaseAt(w.org(), w.d(), b1, "0.1.1", ReleaseLifecycle.ASSEMBLED, 2);
		UUID r3 = releaseAt(w.org(), w.d(), b1, "0.1.2", ReleaseLifecycle.ASSEMBLED, 3);
		UUID r4 = releaseAt(w.org(), w.d(), b1, "0.1.3", ReleaseLifecycle.DRAFT, 4);
		UUID only = releaseAt(w.org(), w.d(), b2, "0.2.0", ReleaseLifecycle.ASSEMBLED, 5);
		UUID x2Release = releaseAt(w.org(), x2, featureBranch(x2), "0.1.0", ReleaseLifecycle.ASSEMBLED, 0);
		lineOrder(x2Release, "0001");
		UUID x1Branch = featureBranch(x1);
		List<UUID> x1Releases = new ArrayList<>();
		int minutes = 10;
		for (String lifecycle : LIFECYCLES.split(",")) {
			x1Releases.add(releaseAt(w.org(), x1, x1Branch, "0.1." + minutes, ReleaseLifecycle.valueOf(lifecycle),
					minutes++));
		}
		String branches = b1 + "," + b2;

		List<BranchReleaseMark> before = releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(branches,
				LIFECYCLES, w.org().toString());
		assertEquals(4, before.size(), "b1: r1, r3 and r4; b2: its one");
		assertEquals(Map.of(b1 + " GENERAL_AVAILABILITY", r1, b1 + " ASSEMBLED", r3, b1 + " DRAFT", r4,
				b2 + " ASSEMBLED", only), byBranchAndLifecycle(before));

		moveBranchOnly(b1, x1Releases);
		moveBranchOnly(b1, List.of(x2Release));
		List<BranchReleaseMark> after = releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(branches,
				LIFECYCLES, w.org().toString());
		assertEquals(13, after.size(), "four of D, eight of X1, one of X2");
		assertEquals(uuidsOfComponent(before, w.d()), uuidsOfComponent(after, w.d()),
				"the right component keeps its four rows, whatever the other components hold");
		assertEquals(x1Releases.stream().sorted().toList(), uuidsOfComponent(after, x1));
		assertEquals(List.of(x2Release), uuidsOfComponent(after, x2));
		assertEquals(13, after.stream().map(m -> m.getBranch() + " " + m.getComponent() + " " + m.getLifecycle())
				.distinct().count(), "no two rows agree in branch, component and lifecycle");

		List<BranchReleaseMark> assembled = releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(
				b1.toString(), "ASSEMBLED", w.org().toString());
		assertEquals(3, assembled.size());
		assertEquals(List.of(r3), uuidsOfComponent(assembled, w.d()));
	}
}
