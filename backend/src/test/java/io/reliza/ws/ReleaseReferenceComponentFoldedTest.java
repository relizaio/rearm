/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;

import io.reliza.common.LogCapture;
import io.reliza.service.ReleaseReferenceService;

/**
 * Release references, the re-pointing the duplicate-component repair asks for (TPF-306, design 3.9, D15; mutation
 * round): every link whose source component is the folded member, and every pin whose target component is, of the
 * one organization and of any status; a range keeps the component it was written for; nothing else is touched, and
 * nothing is revised, dated or audited. One line is logged, with the counts, when anything moved. TPF-352 (D13,
 * T-4514): a link from a branch stays on the branch it was written for, and so on the member, and a line counts it.
 */
class ReleaseReferenceComponentFoldedTest extends ReleaseReferenceTestBase {

	private UUID row(UUID org, String type, String status, UUID sourceComponent, UUID targetComponent, boolean range) {
		return insert(org, type, status, UUID.randomUUID(), sourceComponent, targetComponent,
				range ? null : UUID.randomUUID(), range ? "vers:semver/>=1.0.0" : null);
	}

	private String of(UUID link, String key) {
		return jdbc.queryForObject("SELECT record_data->>'" + key + "' FROM rearm.release_references WHERE uuid = ?",
				String.class, link);
	}

	@Test
	void everyLinkOfTheMemberAndEveryPinToItNamesTheLeaderAndNothingElseMoves() throws Exception {
		UUID org = UUID.randomUUID();
		UUID otherOrg = UUID.randomUUID();
		UUID member = UUID.randomUUID();
		UUID leader = UUID.randomUUID();
		UUID x = UUID.randomUUID();
		UUID activePinFrom = row(org, "DESCRIBES", "ACTIVE", member, x, false);
		UUID archivedPinFrom = row(org, "DESCRIBES", "ARCHIVED", member, x, false);
		UUID rangeFrom = row(org, "DESCRIBES", "ACTIVE", member, x, true);
		UUID derivedFrom = row(org, "DERIVED_FROM", "ACTIVE", member, x, false);
		UUID activePinTo = row(org, "DESCRIBES", "ACTIVE", x, member, false);
		UUID archivedPinTo = row(org, "DERIVED_FROM", "ARCHIVED", x, member, false);
		UUID rangeTo = row(org, "DESCRIBES", "ACTIVE", x, member, true);
		UUID both = row(org, "DESCRIBES", "ACTIVE", member, member, false);
		UUID rangeBoth = row(org, "DESCRIBES", "ACTIVE", member, member, true);
		UUID foreign = row(otherOrg, "DESCRIBES", "ACTIVE", member, member, false);
		UUID foreignRange = row(otherOrg, "DESCRIBES", "ACTIVE", member, member, true);
		UUID unrelated = row(org, "DESCRIBES", "ACTIVE", x, x, false);
		UUID unrelatedToLeader = row(org, "DESCRIBES", "ACTIVE", leader, leader, false);
		Map<UUID, Map<String, Object>> before = new HashMap<>();
		for (UUID u : List.of(activePinFrom, both, foreign)) {
			before.put(u, jdbc.queryForMap("SELECT revision, created_date, last_updated_date FROM rearm.release_references"
					+ " WHERE uuid = ?", u));
		}
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.INFO)) {
			assertDoesNotThrow(() -> releaseReferenceService.componentFolded(org, member, leader));
			var lines = log.at(Level.INFO).stream().filter(l -> l.message().contains("folded")).toList();
			assertEquals(1, lines.size(), lines.toString());
			assertEquals("Release references of folded component " + member + " re-pointed to " + leader
					+ " in organization " + org + ": 6 source, 3 pinned target", lines.get(0).message());
		}
		// the source component, every kind and status
		for (UUID u : List.of(activePinFrom, archivedPinFrom, rangeFrom, derivedFrom, both, rangeBoth)) {
			assertEquals(leader.toString(), of(u, "sourceComponent"), u.toString());
		}
		// the target component of pins, every type and status; a range keeps its target
		for (UUID u : List.of(activePinTo, archivedPinTo, both)) {
			assertEquals(leader.toString(), of(u, "targetComponent"), u.toString());
		}
		assertEquals(member.toString(), of(rangeTo, "targetComponent"));
		assertEquals(member.toString(), of(rangeBoth, "targetComponent"));
		// the ends that were not the member
		assertEquals(x.toString(), of(activePinFrom, "targetComponent"));
		assertEquals(x.toString(), of(rangeFrom, "targetComponent"));
		assertEquals(x.toString(), of(activePinTo, "sourceComponent"));
		assertEquals(x.toString(), of(rangeTo, "sourceComponent"));
		// another organization, and links that name neither
		assertEquals(member.toString(), of(foreign, "sourceComponent"));
		assertEquals(member.toString(), of(foreign, "targetComponent"));
		assertEquals(member.toString(), of(foreignRange, "sourceComponent"));
		assertEquals(member.toString(), of(foreignRange, "targetComponent"));
		assertEquals(x.toString(), of(unrelated, "sourceComponent"));
		assertEquals(x.toString(), of(unrelated, "targetComponent"));
		assertEquals(leader.toString(), of(unrelatedToLeader, "sourceComponent"));
		// in place: no revision, no date, no audit row; the rest of the record is as it was
		for (var e : before.entrySet()) {
			assertEquals(e.getValue(), jdbc.queryForMap("SELECT revision, created_date, last_updated_date"
					+ " FROM rearm.release_references WHERE uuid = ?", e.getKey()));
			assertEquals(0, auditRows(e.getKey()));
		}
		assertEquals("ACTIVE", of(activePinFrom, "status"));
		assertEquals("ARCHIVED", of(archivedPinFrom, "status"));
		assertEquals("DERIVED_FROM", of(derivedFrom, "type"));
		assertEquals(org.toString(), of(activePinFrom, "org"));
		assertEquals("vers:semver/>=1.0.0", of(rangeFrom, "targetRange"));
	}

	@Test
	void aBranchLinkOfTheMemberStaysOnItsBranchAndAPinOfABranchLinkMoves() throws Exception {
		UUID org = UUID.randomUUID();
		UUID member = UUID.randomUUID();
		UUID leader = UUID.randomUUID();
		UUID x = UUID.randomUUID();
		UUID memberBranch = UUID.randomUUID();
		UUID releaseLink = row(org, "DESCRIBES", "ACTIVE", member, x, false);
		UUID branchLink = insertBranchLink(org, "ACTIVE", memberBranch, member, x, UUID.randomUUID(), null);
		UUID otherBranch = UUID.randomUUID();
		UUID pinOfABranchLink = insertBranchLink(org, "ACTIVE", otherBranch, x, member, UUID.randomUUID(), null);
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.INFO)) {
			assertDoesNotThrow(() -> releaseReferenceService.componentFolded(org, member, leader));
			var lines = log.at(Level.INFO).stream().filter(l -> l.message().contains("folded")).toList();
			assertEquals(List.of("Release references of folded component " + member + " re-pointed to " + leader
					+ " in organization " + org + ": 1 source, 1 pinned target",
					"Release references of folded component " + member + " in organization " + org
							+ ": 1 branch links stay on its branches"),
					lines.stream().map(LogCapture.Line::message).toList());
		}
		assertEquals(leader.toString(), of(releaseLink, "sourceComponent"));
		assertEquals(member.toString(), of(branchLink, "sourceComponent"));
		assertEquals(memberBranch.toString(), of(branchLink, "sourceBranch"));
		assertEquals(x.toString(), of(branchLink, "targetComponent"));
		assertEquals(leader.toString(), of(pinOfABranchLink, "targetComponent"));
		assertEquals(x.toString(), of(pinOfABranchLink, "sourceComponent"));
		assertEquals(otherBranch.toString(), of(pinOfABranchLink, "sourceBranch"));
		assertEquals(0, auditRows(branchLink));
		// archived branch links stay behind too, and are counted; another organization's are not
		insertBranchLink(org, "ARCHIVED", memberBranch, member, x, null, "vers:semver/>=1.0.0");
		insertBranchLink(UUID.randomUUID(), "ACTIVE", memberBranch, member, x, null, "vers:semver/>=1.0.0");
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.INFO)) {
			assertDoesNotThrow(() -> releaseReferenceService.componentFolded(org, member, leader));
			assertEquals(List.of("Release references of folded component " + member + " in organization " + org
					+ ": 2 branch links stay on its branches"), log.at(Level.INFO).stream()
							.filter(l -> l.message().contains("folded")).map(LogCapture.Line::message).toList());
		}
		assertEquals(member.toString(), of(branchLink, "sourceComponent"));
	}

	@Test
	void aMemberThatOnlyPinsPointToIsLoggedAndOneThatNothingNamesIsNot() throws Exception {
		UUID org = UUID.randomUUID();
		UUID member = UUID.randomUUID();
		UUID leader = UUID.randomUUID();
		UUID x = UUID.randomUUID();
		UUID pinTo = row(org, "DESCRIBES", "ACTIVE", x, member, false);
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.INFO)) {
			assertDoesNotThrow(() -> releaseReferenceService.componentFolded(org, member, leader));
			var lines = log.at(Level.INFO).stream().filter(l -> l.message().contains("folded")).toList();
			assertEquals(1, lines.size(), lines.toString());
			assertTrue(lines.get(0).message().endsWith(": 0 source, 1 pinned target"), lines.get(0).message());
		}
		assertEquals(leader.toString(), of(pinTo, "targetComponent"));
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.INFO)) {
			assertDoesNotThrow(() -> releaseReferenceService.componentFolded(org, UUID.randomUUID(), leader));
			assertDoesNotThrow(() -> releaseReferenceService.componentFolded(UUID.randomUUID(), member, leader));
			assertTrue(log.lines().stream().noneMatch(l -> l.message().contains("folded")), log.lines().toString());
		}
		UUID rangeOnly = row(org, "DESCRIBES", "ACTIVE", x, member, true);
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.INFO)) {
			assertDoesNotThrow(() -> releaseReferenceService.componentFolded(org, member, leader));
			assertTrue(log.lines().stream().noneMatch(l -> l.message().contains("folded")), "a range alone moves nothing");
		}
		assertEquals(member.toString(), of(rangeOnly, "targetComponent"));
	}

	@Test
	void aMemberThatOnlyLinksStartFromIsLogged() throws Exception {
		UUID org = UUID.randomUUID();
		UUID member = UUID.randomUUID();
		UUID leader = UUID.randomUUID();
		UUID from = row(org, "DESCRIBES", "ACTIVE", member, UUID.randomUUID(), true);
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.INFO)) {
			assertDoesNotThrow(() -> releaseReferenceService.componentFolded(org, member, leader));
			var lines = log.at(Level.INFO).stream().filter(l -> l.message().contains("folded")).toList();
			assertEquals(1, lines.size(), lines.toString());
			assertTrue(lines.get(0).message().endsWith(": 1 source, 0 pinned target"), lines.get(0).message());
		}
		assertEquals(leader.toString(), of(from, "sourceComponent"));
	}
}
