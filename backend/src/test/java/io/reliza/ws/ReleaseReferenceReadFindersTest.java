/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.ReleaseReference;
import io.reliza.repositories.ReleaseReferenceRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.ReleaseRepository.ReleaseMark;

/**
 * Release references, the order and the bounds of the four statements this task adds (TPF-306, design 3.7;
 * mutation round), asked straight of the repositories: newest first with the uuid breaking a tie (fixed uuids; the
 * rows are written in the opposite of the expected order and the uuid that sorts first is written last), exactly
 * the limit, the offset, and what each filter leaves out. The rows are of organizations and components of their
 * own and are deleted after each test.
 */
class ReleaseReferenceReadFindersTest extends ReleaseReferenceTestBase {

	@Autowired private ReleaseReferenceRepository repository;
	@Autowired private ReleaseRepository releaseRepository;

	private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000f00a");
	private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000f00b");
	private static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000f00c");
	private static final UUID D = UUID.fromString("00000000-0000-0000-0000-00000000f00d");
	private static final UUID E = UUID.fromString("00000000-0000-0000-0000-00000000f00e");
	private static final UUID F = UUID.fromString("00000000-0000-0000-0000-00000000f00f");
	private static final UUID G = UUID.fromString("00000000-0000-0000-0000-00000000f010");
	private static final UUID H = UUID.fromString("00000000-0000-0000-0000-00000000f011");
	private static final UUID I = UUID.fromString("00000000-0000-0000-0000-00000000f012");
	private static final Instant T1 = Instant.parse("2026-03-01T00:00:01Z");
	private static final Instant T2 = Instant.parse("2026-03-01T00:00:02Z");
	private static final Instant T3 = Instant.parse("2026-03-01T00:00:03Z");
	private static final Instant T4 = Instant.parse("2026-03-01T00:00:04Z");
	private static final List<UUID> FIXED = List.of(A, B, C, D, E, F, G, H, I);

	private final UUID org = UUID.randomUUID();
	private final UUID otherOrg = UUID.randomUUID();
	private final UUID source = UUID.randomUUID();
	private final UUID sourceComponent = UUID.randomUUID();
	private final UUID otherSourceComponent = UUID.randomUUID();
	private final UUID target = UUID.randomUUID();
	private final UUID otherTarget = UUID.randomUUID();

	@AfterEach
	void cleanUp() {
		for (UUID u : FIXED) {
			jdbc.update("DELETE FROM rearm.release_references WHERE uuid = ?", u);
			jdbc.update("DELETE FROM rearm.releases WHERE uuid = ?", u);
		}
	}

	private void link(UUID uuid, Instant created, UUID org, String type, String status, UUID sourceRelease,
			UUID sourceComponent, UUID targetComponent) {
		jdbc.update("DELETE FROM rearm.release_references WHERE uuid = ?", uuid);
		jdbc.update("INSERT INTO rearm.release_references (uuid, created_date, record_data) VALUES (?, ?,"
				+ " jsonb_build_object('org', ?::text, 'type', ?::text, 'status', ?::text, 'sourceRelease', ?::text,"
				+ " 'sourceComponent', ?::text, 'targetComponent', ?::text, 'targetRelease', gen_random_uuid()::text))",
				uuid, Timestamp.from(created), org.toString(), type, status, sourceRelease.toString(),
				sourceComponent.toString(), targetComponent.toString());
	}

	/**
	 * Two rows of the newest instant (A before B by uuid, written B first), then D and C: the answer is A, B, D, C,
	 * and the written order is B, C, D, A. Beside them, one row of each kind a statement must leave out.
	 */
	private void rows() {
		link(B, T3, org, "DESCRIBES", "ACTIVE", source, sourceComponent, target);
		link(C, T1, org, "DESCRIBES", "ACTIVE", source, sourceComponent, target);
		link(D, T2, org, "DESCRIBES", "ACTIVE", source, sourceComponent, target);
		link(A, T3, org, "DESCRIBES", "ACTIVE", source, sourceComponent, target);
		link(E, T4, org, "DERIVED_FROM", "ACTIVE", source, sourceComponent, target);
		link(F, T4, org, "DESCRIBES", "ARCHIVED", source, sourceComponent, target);
		link(G, T4, otherOrg, "DESCRIBES", "ACTIVE", source, sourceComponent, target);
		link(H, T4, org, "DESCRIBES", "ACTIVE", source, otherSourceComponent, otherTarget);
	}

	private static List<UUID> uuids(List<ReleaseReference> rows) {
		return rows.stream().map(ReleaseReference::getUuid).toList();
	}

	@Test
	void theSourceListAmongTargetsIsNewestFirstWithTheUuidBreakingATieAndHasExactlyTheLimit() {
		rows();
		String[] targets = { target.toString() };
		assertEquals(List.of(E, A, B, D, C), uuids(repository.findBySourceAmongTargets(org.toString(), source.toString(),
				"ACTIVE", targets, 10)), "every type, newest first, the uuid breaking the tie of A and B");
		assertEquals(List.of(E, A, B), uuids(repository.findBySourceAmongTargets(org.toString(), source.toString(),
				"ACTIVE", targets, 3)));
		assertEquals(List.of(E), uuids(repository.findBySourceAmongTargets(org.toString(), source.toString(), "ACTIVE",
				targets, 1)));
		assertEquals(List.of(H), uuids(repository.findBySourceAmongTargets(org.toString(), source.toString(), "ACTIVE",
				new String[] { otherTarget.toString() }, 10)));
		assertEquals(List.of(F), uuids(repository.findBySourceAmongTargets(org.toString(), source.toString(), "ARCHIVED",
				targets, 10)));
		assertEquals(List.of(), uuids(repository.findBySourceAmongTargets(org.toString(), source.toString(), "ACTIVE",
				new String[0], 10)));
	}

	@Test
	void aPageOfALiveTargetComponentIsNewestFirstWithTheUuidBreakingATieAndPagesWithoutOverlap() {
		rows();
		String o = org.toString();
		String t = target.toString();
		assertEquals(List.of(A, B, D, C), uuids(repository.findLiveOfTargetComponent(o, t, "DESCRIBES", 10, 0)));
		assertEquals(List.of(A, B), uuids(repository.findLiveOfTargetComponent(o, t, "DESCRIBES", 2, 0)));
		assertEquals(List.of(B, D), uuids(repository.findLiveOfTargetComponent(o, t, "DESCRIBES", 2, 1)));
		assertEquals(List.of(D, C), uuids(repository.findLiveOfTargetComponent(o, t, "DESCRIBES", 2, 2)));
		assertEquals(List.of(C), uuids(repository.findLiveOfTargetComponent(o, t, "DESCRIBES", 3, 3)));
		assertEquals(List.of(E), uuids(repository.findLiveOfTargetComponent(o, t, "DERIVED_FROM", 10, 0)));
		assertEquals(List.of(H), uuids(repository.findLiveOfTargetComponent(o, otherTarget.toString(), "DESCRIBES", 10, 0)));
	}

	@Test
	void aPageOfALiveTargetComponentAmongSourcesIsNewestFirstWithTheUuidBreakingATieAndKeepsOnlyThoseSources() {
		rows();
		String o = org.toString();
		String t = target.toString();
		String[] sources = { sourceComponent.toString() };
		assertEquals(List.of(A, B, D, C), uuids(repository.findLiveOfTargetComponentAmongSources(o, t, "DESCRIBES",
				sources, 10, 0)));
		assertEquals(List.of(A, B), uuids(repository.findLiveOfTargetComponentAmongSources(o, t, "DESCRIBES", sources,
				2, 0)));
		assertEquals(List.of(B, D), uuids(repository.findLiveOfTargetComponentAmongSources(o, t, "DESCRIBES", sources,
				2, 1)));
		assertEquals(List.of(C), uuids(repository.findLiveOfTargetComponentAmongSources(o, t, "DESCRIBES", sources, 3,
				3)));
		assertEquals(List.of(E), uuids(repository.findLiveOfTargetComponentAmongSources(o, t, "DERIVED_FROM", sources,
				10, 0)));
		link(I, T4, org, "DESCRIBES", "ACTIVE", source, otherSourceComponent, target);
		assertEquals(List.of(I), uuids(repository.findLiveOfTargetComponentAmongSources(o, t, "DESCRIBES",
				new String[] { otherSourceComponent.toString() }, 10, 0)));
		assertEquals(List.of(), uuids(repository.findLiveOfTargetComponentAmongSources(o, t, "DESCRIBES", new String[0],
				10, 0)));
	}

	private void release(UUID uuid, Instant created, UUID org, UUID component, String version, String lifecycle) {
		jdbc.update("DELETE FROM rearm.releases WHERE uuid = ?", uuid);
		jdbc.update("INSERT INTO rearm.releases (uuid, created_date, record_data) VALUES (?, ?,"
				+ " jsonb_build_object('org', ?::text, 'component', ?::text, 'version', ?::text, 'lifecycle', ?::text))",
				uuid, Timestamp.from(created), org.toString(), component.toString(), version, lifecycle);
	}

	@Test
	void theMarksOfAComponentAreNewestFirstWithTheUuidBreakingATieOfEveryLifecycleAndHaveExactlyTheLimit() {
		UUID component = UUID.randomUUID();
		release(B, T3, org, component, "1.3.1", "CANCELLED");
		release(C, T1, org, component, "1.1.0", "ASSEMBLED");
		release(D, T2, org, component, "1.2.0", "REJECTED");
		release(A, T3, org, component, "1.3.0", "GENERAL_AVAILABILITY");
		release(E, T4, org, UUID.randomUUID(), "9.9.9", "ASSEMBLED");
		List<ReleaseMark> all = releaseRepository.findReleaseMarksOfComponent(component.toString(), 10);
		assertEquals(List.of(A, B, D, C), all.stream().map(ReleaseMark::getUuid).toList());
		assertEquals(List.of("1.3.0", "1.3.1", "1.2.0", "1.1.0"), all.stream().map(ReleaseMark::getVersion).toList());
		assertEquals(List.of("GENERAL_AVAILABILITY", "CANCELLED", "REJECTED", "ASSEMBLED"),
				all.stream().map(ReleaseMark::getLifecycle).toList());
		assertEquals(List.of(T3, T3, T2, T1), all.stream().map(ReleaseMark::getCreatedDate).toList());
		assertEquals(List.of(org.toString(), org.toString(), org.toString(), org.toString()),
				all.stream().map(ReleaseMark::getOrg).toList());
		assertEquals(List.of(component.toString(), component.toString(), component.toString(), component.toString()),
				all.stream().map(ReleaseMark::getComponent).toList());
		assertEquals(List.of(A, B, D), releaseRepository.findReleaseMarksOfComponent(component.toString(), 3).stream()
				.map(ReleaseMark::getUuid).toList());
		assertEquals(List.of(A), releaseRepository.findReleaseMarksOfComponent(component.toString(), 1).stream()
				.map(ReleaseMark::getUuid).toList());
	}
}
