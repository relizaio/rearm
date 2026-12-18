/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.ReleaseReference;
import io.reliza.repositories.ReleaseReferenceRepository.LiveCounts;
import io.reliza.repositories.ReleaseReferenceRepository;
import io.reliza.repositories.ReleaseRepository.ReleaseMark;
import io.reliza.repositories.ReleaseRepository;

/**
 * Release references, the statements of the repository (TPF-306, design 3.3; mutation round): each finder and count
 * against rows that differ from the wanted ones in exactly one thing - the organization, the key, the type, the
 * status, a pin where a range is wanted and the other way round - written by JDBC, past every rule of the service.
 * The keyed finders answer one row at most, so a statement that lets a second row in is seen as that.
 */
class ReleaseReferenceFindersTest extends ReleaseReferenceTestBase {

	@Autowired private ReleaseReferenceRepository repository;
	@Autowired private ReleaseRepository releaseRepository;

	private static final String RANGE = "vers:semver/>=1.0.0";

	private UUID pin(UUID org, String type, String status, UUID sourceRelease, UUID targetComponent, UUID targetRelease) {
		return insert(org, type, status, sourceRelease, UUID.randomUUID(), targetComponent, targetRelease, null);
	}

	private UUID range(UUID org, String type, String status, UUID sourceRelease, UUID targetComponent) {
		return insert(org, type, status, sourceRelease, UUID.randomUUID(), targetComponent, null, RANGE);
	}

	private void created(UUID link, long epochSecond) {
		jdbc.update("UPDATE rearm.release_references SET created_date = ? WHERE uuid = ?",
				Timestamp.from(Instant.ofEpochSecond(epochSecond)), link);
	}

	private UUID renamed(UUID link, String uuid) {
		UUID to = UUID.fromString(uuid);
		jdbc.update("UPDATE rearm.release_references SET uuid = ? WHERE uuid = ?", to, link);
		return to;
	}

	private static List<UUID> uuids(List<ReleaseReference> rows) {
		return rows.stream().map(ReleaseReference::getUuid).toList();
	}

	// ---------- the lists ----------

	@Test
	void theLinksOfASourceReleaseAreThoseOfItsOrganizationAndStatusNewestFirstThenByUuidUpToTheLimit() {
		UUID org = UUID.randomUUID();
		UUID s = UUID.randomUUID();
		UUID oldest = pin(org, "DESCRIBES", "ACTIVE", s, UUID.randomUUID(), UUID.randomUUID());
		created(oldest, 1_000_000);
		// two links of one moment: the larger uuid is written first, so that only the uuid puts them in order
		UUID tieHigh = renamed(pin(org, "DESCRIBES", "ACTIVE", s, UUID.randomUUID(), UUID.randomUUID()),
				"ffffffff-0000-4000-8000-000000000001");
		UUID tieLow = renamed(pin(org, "DERIVED_FROM", "ACTIVE", s, UUID.randomUUID(), UUID.randomUUID()),
				"00000000-0000-4000-8000-000000000001");
		created(tieHigh, 2_000_000);
		created(tieLow, 2_000_000);
		UUID newest = range(org, "DESCRIBES", "ACTIVE", s, UUID.randomUUID());
		created(newest, 3_000_000);
		UUID archived = pin(org, "DESCRIBES", "ARCHIVED", s, UUID.randomUUID(), UUID.randomUUID());
		pin(UUID.randomUUID(), "DESCRIBES", "ACTIVE", s, UUID.randomUUID(), UUID.randomUUID());
		pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

		assertEquals(List.of(newest, tieLow, tieHigh, oldest), uuids(repository.findBySource(org.toString(), s.toString(), "ACTIVE", 10)));
		assertEquals(List.of(archived), uuids(repository.findBySource(org.toString(), s.toString(), "ARCHIVED", 10)));
		assertEquals(List.of(newest, tieLow), uuids(repository.findBySource(org.toString(), s.toString(), "ACTIVE", 2)));
		assertEquals(List.of(newest), uuids(repository.findBySource(org.toString(), s.toString(), "ACTIVE", 1)));
		assertEquals(List.of(), uuids(repository.findBySource(UUID.randomUUID().toString(), s.toString(), "ACTIVE", 10)));
	}

	@Test
	void theLivePinsOfATargetReleaseAreOfOneOrganizationAndTypeNewestFirstThenByUuidUpToTheLimit() {
		UUID org = UUID.randomUUID();
		UUID t = UUID.randomUUID();
		UUID oldest = pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), t);
		created(oldest, 1_000_000);
		UUID tieHigh = renamed(pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), t),
				"ffffffff-0000-4000-8000-000000000002");
		UUID tieLow = renamed(pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), t),
				"00000000-0000-4000-8000-000000000002");
		created(tieHigh, 2_000_000);
		created(tieLow, 2_000_000);
		UUID newest = pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), t);
		created(newest, 3_000_000);
		UUID derived = pin(org, "DERIVED_FROM", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), t);
		pin(org, "DESCRIBES", "ARCHIVED", UUID.randomUUID(), UUID.randomUUID(), t);
		pin(UUID.randomUUID(), "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), t);
		pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

		assertEquals(List.of(newest, tieLow, tieHigh, oldest),
				uuids(repository.findLivePinsOfTarget(org.toString(), t.toString(), "DESCRIBES", 10)));
		assertEquals(List.of(derived), uuids(repository.findLivePinsOfTarget(org.toString(), t.toString(), "DERIVED_FROM", 10)));
		assertEquals(List.of(newest, tieLow), uuids(repository.findLivePinsOfTarget(org.toString(), t.toString(), "DESCRIBES", 2)));
		assertEquals(List.of(newest), uuids(repository.findLivePinsOfTarget(org.toString(), t.toString(), "DESCRIBES", 1)));
	}

	@Test
	void theLiveRangesOfATargetComponentAreOfOneOrganizationAndTypeNewestFirstThenByUuidUpToTheLimit() {
		UUID org = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		UUID oldest = range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c);
		created(oldest, 1_000_000);
		UUID tieHigh = renamed(range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c), "ffffffff-0000-4000-8000-000000000003");
		UUID tieLow = renamed(range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c), "00000000-0000-4000-8000-000000000003");
		created(tieHigh, 2_000_000);
		created(tieLow, 2_000_000);
		UUID newest = range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c);
		created(newest, 3_000_000);
		UUID otherType = range(org, "DERIVED_FROM", "ACTIVE", UUID.randomUUID(), c);
		range(org, "DESCRIBES", "ARCHIVED", UUID.randomUUID(), c);
		range(UUID.randomUUID(), "DESCRIBES", "ACTIVE", UUID.randomUUID(), c);
		range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID());
		pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c, UUID.randomUUID());

		assertEquals(List.of(newest, tieLow, tieHigh, oldest),
				uuids(repository.findLiveRangesOfTargetComponent(org.toString(), c.toString(), "DESCRIBES", 10)));
		assertEquals(List.of(otherType),
				uuids(repository.findLiveRangesOfTargetComponent(org.toString(), c.toString(), "DERIVED_FROM", 10)));
		assertEquals(List.of(newest, tieLow),
				uuids(repository.findLiveRangesOfTargetComponent(org.toString(), c.toString(), "DESCRIBES", 2)));
		assertEquals(List.of(newest),
				uuids(repository.findLiveRangesOfTargetComponent(org.toString(), c.toString(), "DESCRIBES", 1)));
	}

	// ---------- the keyed lookups ----------

	@Test
	void theLivePinOfAKeyIsTheOneRowOfThatSourceTypeAndTarget() {
		UUID org = UUID.randomUUID();
		UUID s = UUID.randomUUID();
		UUID t = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		UUID wanted = pin(org, "DESCRIBES", "ACTIVE", s, c, t);
		pin(org, "DESCRIBES", "ARCHIVED", s, c, t);
		pin(org, "DERIVED_FROM", "ACTIVE", s, c, t);
		pin(org, "DESCRIBES", "ACTIVE", s, c, UUID.randomUUID());
		pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c, t);
		range(org, "DESCRIBES", "ACTIVE", s, c);
		Optional<ReleaseReference> found = assertDoesNotThrow(() -> repository.findLivePin(s.toString(), "DESCRIBES", t.toString()));
		assertEquals(wanted, found.orElseThrow().getUuid());
		assertEquals(Optional.empty(), assertDoesNotThrow(() -> repository.findLivePin(s.toString(), "DESCRIBES", UUID.randomUUID().toString())));
		assertEquals(wanted, assertDoesNotThrow(() -> repository.findLivePin(s.toString(), "DESCRIBES", t.toString())).orElseThrow().getUuid());
	}

	@Test
	void aPinThatIsOnlyArchivedIsNotTheLivePinOfItsKey() {
		UUID s = UUID.randomUUID();
		UUID t = UUID.randomUUID();
		pin(UUID.randomUUID(), "DESCRIBES", "ARCHIVED", s, UUID.randomUUID(), t);
		assertEquals(Optional.empty(), assertDoesNotThrow(() -> repository.findLivePin(s.toString(), "DESCRIBES", t.toString())));
	}

	@Test
	void theLiveRangeOfAKeyIsTheOneRowOfThatSourceTypeAndTargetComponent() {
		UUID org = UUID.randomUUID();
		UUID s = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		UUID wanted = range(org, "DESCRIBES", "ACTIVE", s, c);
		range(org, "DESCRIBES", "ARCHIVED", s, c);
		range(org, "DERIVED_FROM", "ACTIVE", s, c);
		range(org, "DESCRIBES", "ACTIVE", s, UUID.randomUUID());
		range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c);
		pin(org, "DESCRIBES", "ACTIVE", s, c, UUID.randomUUID());
		Optional<ReleaseReference> found = assertDoesNotThrow(() -> repository.findLiveRange(s.toString(), "DESCRIBES", c.toString()));
		assertEquals(wanted, found.orElseThrow().getUuid());
		assertEquals(Optional.empty(), assertDoesNotThrow(() -> repository.findLiveRange(s.toString(), "DESCRIBES", UUID.randomUUID().toString())));
	}

	@Test
	void aRangeThatIsOnlyArchivedIsNotTheLiveRangeOfItsKey() {
		UUID s = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		range(UUID.randomUUID(), "DESCRIBES", "ARCHIVED", s, c);
		assertEquals(Optional.empty(), assertDoesNotThrow(() -> repository.findLiveRange(s.toString(), "DESCRIBES", c.toString())));
	}

	// ---------- the counts ----------

	@Test
	void theLiveLinksOfASourceReleaseAreCountedAllAndAsRanges() {
		UUID org = UUID.randomUUID();
		UUID s = UUID.randomUUID();
		pin(org, "DESCRIBES", "ACTIVE", s, UUID.randomUUID(), UUID.randomUUID());
		pin(org, "DERIVED_FROM", "ACTIVE", s, UUID.randomUUID(), UUID.randomUUID());
		range(org, "DESCRIBES", "ACTIVE", s, UUID.randomUUID());
		range(org, "DESCRIBES", "ACTIVE", s, UUID.randomUUID());
		range(org, "DESCRIBES", "ACTIVE", s, UUID.randomUUID());
		pin(org, "DESCRIBES", "ARCHIVED", s, UUID.randomUUID(), UUID.randomUUID());
		range(org, "DESCRIBES", "ARCHIVED", s, UUID.randomUUID());
		pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
		range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID());
		LiveCounts counts = repository.countLiveOfSource(s.toString());
		assertEquals(5, counts.getTotal());
		assertEquals(3, counts.getRanges());
		LiveCounts none = repository.countLiveOfSource(UUID.randomUUID().toString());
		assertEquals(0, none.getTotal());
		assertEquals(0, none.getRanges());
	}

	@Test
	void theLivePinsOfATargetReleaseAreCountedOfEveryTypeAndOfNoOtherKind() {
		UUID org = UUID.randomUUID();
		UUID t = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c, t);
		pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c, t);
		pin(org, "DERIVED_FROM", "ACTIVE", UUID.randomUUID(), c, t);
		pin(org, "DESCRIBES", "ARCHIVED", UUID.randomUUID(), c, t);
		pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c, UUID.randomUUID());
		range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c);
		assertEquals(3, repository.countLivePinsOfTarget(t.toString()));
		assertEquals(0, repository.countLivePinsOfTarget(UUID.randomUUID().toString()));
	}

	@Test
	void theLiveRangesOfATargetComponentAreCountedOfOneTypeAndOfNoOtherKind() {
		UUID org = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c);
		range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c);
		range(org, "DERIVED_FROM", "ACTIVE", UUID.randomUUID(), c);
		range(org, "DESCRIBES", "ARCHIVED", UUID.randomUUID(), c);
		range(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), UUID.randomUUID());
		pin(org, "DESCRIBES", "ACTIVE", UUID.randomUUID(), c, UUID.randomUUID());
		assertEquals(2, repository.countLiveRangesOfTargetComponent(c.toString(), "DESCRIBES"));
		assertEquals(1, repository.countLiveRangesOfTargetComponent(c.toString(), "DERIVED_FROM"));
		assertEquals(0, repository.countLiveRangesOfTargetComponent(UUID.randomUUID().toString(), "DESCRIBES"));
	}

	// ---------- the marks of releases ----------

	@Test
	void theMarksOfReleasesAreOneRowForEachNamedReleaseAndNothingForAnUnknownOne() throws Exception {
		World w = world();
		editLifecycle(w.p100(), "READY_TO_SHIP");
		String csv = w.d1() + "," + w.p100() + "," + UUID.randomUUID();
		List<ReleaseMark> marks = assertDoesNotThrow(() -> new ArrayList<>(releaseRepository.findReleaseMarks(csv)),
				"the uuids are split on the comma");
		assertEquals(2, marks.size());
		ReleaseMark d = marks.stream().filter(m -> w.d1().equals(m.getUuid())).findFirst().orElseThrow();
		ReleaseMark p = marks.stream().filter(m -> w.p100().equals(m.getUuid())).findFirst().orElseThrow();
		assertEquals(w.org().toString(), d.getOrg());
		assertEquals(w.d().toString(), d.getComponent());
		assertEquals("1.0.0", d.getVersion());
		assertEquals("ASSEMBLED", d.getLifecycle());
		assertEquals(jdbc.queryForObject("SELECT created_date FROM rearm.releases WHERE uuid = ?", Timestamp.class, w.d1()).toInstant(),
				d.getCreatedDate());
		assertEquals(w.org().toString(), p.getOrg());
		assertEquals(w.p().toString(), p.getComponent());
		assertEquals("1.0.0", p.getVersion());
		assertEquals("READY_TO_SHIP", p.getLifecycle());
		assertEquals(jdbc.queryForObject("SELECT created_date FROM rearm.releases WHERE uuid = ?", Timestamp.class, w.p100()).toInstant(),
				p.getCreatedDate());
		assertEquals(List.of(), releaseRepository.findReleaseMarks(UUID.randomUUID().toString()));
		assertEquals(1, releaseRepository.findReleaseMarks(w.p150().toString()).size());
	}

	@Test
	void aLargeListAndAnEmptyOneAreBoundAsOneTextEach() throws Exception {
		World w = world();
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < 1500; i++) ids.add(UUID.randomUUID().toString());
		ids.add(700, w.p150().toString());
		ids.add(w.p200().toString());
		List<? extends ReleaseMark> marks = assertDoesNotThrow(() -> releaseRepository.findReleaseMarks(String.join(",", ids)));
		assertEquals(Set.of(w.p150(), w.p200()), marks.stream().map(ReleaseMark::getUuid).collect(Collectors.toSet()));
		assertEquals(2, marks.size());
		assertEquals(List.of(), assertDoesNotThrow(() -> releaseRepository.findReleaseMarks("")));
	}

	private void editLifecycle(UUID release, String lifecycle) {
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{lifecycle}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", lifecycle, release);
	}
}
