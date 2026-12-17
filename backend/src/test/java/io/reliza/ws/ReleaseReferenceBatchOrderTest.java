/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.Query;

import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.ReleaseRepository.BranchReleaseMark;

/**
 * The order of the batch statement of the branch reads (TPF-352, design 3.5 and 3.6; mutation round 1): a line order is
 * compared as plain characters (the C collation of the statement, not the database's own: a line order is 200
 * characters of 0-9, a-f and '-', and the default collation ignores the dashes at first), equal creation dates fall
 * to the uuid text, and the order in which the branches are named changes nothing.
 */
class ReleaseReferenceBatchOrderTest extends ReleaseReferenceReadTestBase {

	private static final String LIFECYCLES = "DRAFT,ASSEMBLED,READY_TO_SHIP,GENERAL_AVAILABILITY,END_OF_MARKETING,"
			+ "END_OF_DISTRIBUTION,END_OF_SUPPORT,END_OF_LIFE";

	@Autowired private ReleaseRepository releaseRepository;

	private void lineOrder(UUID release, String order) {
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{lineOrder}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", order, release);
	}

	private Map<String, UUID> newest(String branches, UUID org) {
		return releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(branches, LIFECYCLES, org.toString()).stream()
				.collect(Collectors.toMap(m -> m.getBranch() + " " + m.getLifecycle(), BranchReleaseMark::getUuid));
	}

	@Test
	void aLineOrderIsComparedAsPlainCharactersWhateverTheCollationOfTheDatabase() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID dashed = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID plain = releaseAt(w.org(), w.d(), b, "0.1.1", ReleaseLifecycle.ASSEMBLED, 2);
		lineOrder(dashed, "a-b" + "0".repeat(197));
		lineOrder(plain, "aab" + "0".repeat(197));
		assertEquals(Map.of(b + " ASSEMBLED", plain), newest(b.toString(), w.org()),
				"'a' is above '-': the plain one is the higher line order");
		lineOrder(dashed, "ab" + "0".repeat(198));
		lineOrder(plain, "a-" + "f".repeat(198));
		assertEquals(Map.of(b + " ASSEMBLED", dashed), newest(b.toString(), w.org()), "'b' above '-' as well");
		lineOrder(dashed, "-" + "f".repeat(199));
		lineOrder(plain, "0" + "0".repeat(199));
		assertEquals(Map.of(b + " ASSEMBLED", plain), newest(b.toString(), w.org()), "'0' is above '-'");
	}

	@Test
	void equalCreationDatesFallToTheUuidTextAscending() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		List<UUID> releases = new ArrayList<>();
		for (int i = 0; i < 6; i++) releases.add(releaseAt(w.org(), w.d(), b, "0.1." + i, ReleaseLifecycle.ASSEMBLED, 5));
		List<UUID> byText = new ArrayList<>(releases);
		byText.sort((x, y) -> x.toString().compareTo(y.toString()));
		assertEquals(Map.of(b + " ASSEMBLED", byText.get(0)), newest(b.toString(), w.org()),
				"six releases of one creation date: the lowest uuid text");
		jdbc.update("UPDATE rearm.releases SET created_date = created_date + INTERVAL '1 minute' WHERE uuid = ?",
				byText.get(5));
		assertEquals(Map.of(b + " ASSEMBLED", byText.get(5)), newest(b.toString(), w.org()), "a later date first");
	}

	@Test
	void theOrderInWhichTheBranchesAreNamedChangesNothing() throws Exception {
		World w = world();
		List<UUID> branches = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			UUID b = featureBranch(w.d());
			branches.add(b);
			releaseAt(w.org(), w.d(), b, "0." + i + ".0", ReleaseLifecycle.ASSEMBLED, 1);
			releaseAt(w.org(), w.d(), b, "0." + i + ".1", ReleaseLifecycle.DRAFT, 2);
			releaseAt(w.org(), w.d(), b, "0." + i + ".2", ReleaseLifecycle.GENERAL_AVAILABILITY, 3);
		}
		String inOrder = branches.stream().map(UUID::toString).collect(Collectors.joining(","));
		List<BranchReleaseMark> first = releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(inOrder, LIFECYCLES,
				w.org().toString());
		assertEquals(18, first.size());
		for (int i = 0; i < 12; i++) {
			List<UUID> shuffled = new ArrayList<>(branches);
			Collections.shuffle(shuffled, new Random(i));
			String csv = shuffled.stream().map(UUID::toString).collect(Collectors.joining(","));
			List<BranchReleaseMark> again = releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(csv, LIFECYCLES,
					w.org().toString());
			assertEquals(first.stream().map(m -> m.getBranch() + " " + m.getLifecycle() + " " + m.getUuid()).toList(),
					again.stream().map(m -> m.getBranch() + " " + m.getLifecycle() + " " + m.getUuid()).toList(),
					"the same rows in the same order, whichever way the branches are named (shuffle " + i + ")");
		}
	}

	/**
	 * The first test of this class shows the C collation only on a database whose default collation orders the
	 * characters of a line order otherwise (a locale that is not installed, as on the machines of the mutation round,
	 * falls back to C and shows nothing), so the clause is also pinned as written: the line order is read as plain
	 * characters, after the branch, the component and the lifecycle of the group and before the creation date and the uuid.
	 */
	@Test
	void theStatementOrdersTheLineOrderInTheCCollationWhateverTheDefaultOfTheDatabase() throws Exception {
		String sql = ReleaseRepository.class.getMethod("findNewestReleaseMarksPerBranchAndLifecycle", String.class,
				String.class, String.class).getAnnotation(Query.class).value().replaceAll("\\s+", " ");
		assertTrue(sql.contains("ORDER BY r.record_data->>'branch', r.record_data->>'component', r.record_data->>'lifecycle',"
				+ " ((r.record_data->>'lineOrder') COLLATE \"C\") DESC NULLS LAST, r.created_date DESC, r.uuid"), sql);
	}
}
