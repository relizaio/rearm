/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;

/**
 * SAFE-3 4.2 i20 and i21's sweep half (REQ-312, t10, t15): the scheduler's sweep rechecks releases
 * whose rows still wait more than 2 minutes after upload, 20 per tick behind a wrapping cursor. No
 * assertion counts rows or releases the test did not create: rows other tests left behind only add
 * to N, the size of the sweep's set at the start, and are rechecked against the rig's default settled
 * empty inventory.
 */
class SafetyContextRecheckSweepIntegrationTest extends SafetyContextRecheckTestBase {

	private static final int SWEEP = 20;
	private static final int OLD = 180;

	/** i20: 26 releases with an old waiting row and one release Y whose row is 30 s old. */
	@Test
	void i20_sweepReachesEveryOldWaitingReleaseWithinTheBound() throws Exception {
		UUID org = newOrg();
		World first = pendingWorld(org, PUMP);
		Principal p = fawUser(first);
		Map<UUID, SafetyContextProposalData> mine = new LinkedHashMap<>();
		mine.put(first.release(), waitingUpload(first, p));
		for (int i = 1; i < 26; i++) {
			World w = pendingWorld(org, PUMP);
			mine.put(w.release(), waitingUpload(w, p));
		}
		World young = pendingWorld(org, PUMP);
		SafetyContextProposalData youngRow = waitingUpload(young, p);
		age(mine.values().stream().map(SafetyContextProposalData::getUuid).toList(), OLD);
		age(List.of(youngRow.getUuid()), 30);
		for (UUID release : mine.keySet()) inventory(org, release, false, PUMP);
		settle(young, PUMP);
		Map<UUID, List<Integer>> youngState = writeState(List.of(youngRow));

		Set<UUID> seen = sweepUntil(mine.keySet(), young.release());

		assertTrue(seen.containsAll(mine.keySet()), "every test release was swept within the bound");
		for (SafetyContextProposalData row : mine.values()) {
			assertAcceptedByRecheck(row, AcceptedVia.AUTO_SELF, componentOf(row.getReleaseUuid(), PUMP));
		}
		assertWaiting(reread(youngRow));
		assertEquals(youngState, writeState(List.of(youngRow)), "the young row is untouched");
	}

	/** i20, second case: one release's inventory read throws; the sweep goes on with the others. */
	@Test
	void i20_aFailingReleaseDoesNotStopTheSweep() throws Exception {
		UUID org = newOrg();
		World failing = pendingWorld(org, PUMP);
		Principal p = fawUser(failing);
		SafetyContextProposalData failingRow = waitingUpload(failing, p);
		World a = pendingWorld(org, PUMP);
		SafetyContextProposalData aRow = waitingUpload(a, p);
		World b = pendingWorld(org, PUMP);
		SafetyContextProposalData bRow = waitingUpload(b, p);
		age(List.of(failingRow.getUuid(), aRow.getUuid(), bRow.getUuid()), OLD);
		settle(a, PUMP);
		settle(b, PUMP);
		when(sbomComponentService.resolveReleaseComponentPurls(failing.release()))
			.thenThrow(new IllegalStateException("test: inventory read fails"));

		sweepUntil(Set.of(a.release(), b.release()), null);

		assertAcceptedByRecheck(aRow, AcceptedVia.AUTO_SELF, componentOf(a, PUMP));
		assertAcceptedByRecheck(bRow, AcceptedVia.AUTO_SELF, componentOf(b, PUMP));
		assertWaiting(reread(failingRow));
	}

	/**
	 * i21, sweep half (O17, o11): old waiting rows of a release uuid that does not exist in the org
	 * are found by the sweep and closed as UNMATCHED; the inventory of that uuid is never read.
	 */
	@Test
	void i21_sweepClosesRowsOfAReleaseThatIsGone() throws Exception {
		UUID org = newOrg();
		UUID ghost = UUID.randomUUID();
		UUID component = UUID.randomUUID();
		SafetyContextProposalData plain = seededWaitingRow(org, ghost, component, "asset-plain", GateRule.SBOM_PENDING);
		SafetyContextProposalData conflict = seededWaitingRow(org, ghost, component, "asset-conflict",
			GateRule.INTRA_ASSET_CONFLICT);
		age(List.of(plain.getUuid(), conflict.getUuid()), OLD);

		Set<UUID> seen = sweepUntil(Set.of(ghost), null);

		assertTrue(seen.contains(ghost));
		assertReleaseGone(plain, conflict);
		verify(sbomComponentService, never()).resolveReleaseComponentPurls(ghost);
		assertFalse(recheck.releasesWithSbomPending("", Integer.MAX_VALUE).stream()
			.anyMatch(r -> ghost.equals(r.release())), "no longer swept");
	}

	/**
	 * Calls {@code sweep(20)} until every release of {@code wanted} has been returned, at most
	 * ceil(N/20) + 1 times, N being the sweep's set at the start; each call returns at most 20 releases
	 * and never {@code neverReturned}. Returns the union of the returned lists.
	 */
	private Set<UUID> sweepUntil(Set<UUID> wanted, UUID neverReturned) {
		List<SafetyContextRecheckService.OrgRelease> start = recheck.releasesWithSbomPending("", Integer.MAX_VALUE);
		for (UUID r : wanted) {
			assertTrue(start.stream().anyMatch(x -> r.equals(x.release())), "the sweep query finds " + r);
		}
		if (neverReturned != null) {
			assertFalse(start.stream().anyMatch(x -> neverReturned.equals(x.release())), "a young row is not swept");
		}
		int bound = (start.size() + SWEEP - 1) / SWEEP + 1;
		Set<UUID> seen = new HashSet<>();
		List<Integer> sizes = new ArrayList<>();
		for (int call = 0; call < bound && !seen.containsAll(wanted); call++) {
			List<UUID> ran = recheck.sweep(SWEEP);
			sizes.add(ran.size());
			assertTrue(ran.size() <= SWEEP, "at most 20 releases per tick");
			if (neverReturned != null) assertFalse(ran.contains(neverReturned), "the young release is never swept");
			seen.addAll(ran);
		}
		assertTrue(seen.containsAll(wanted), "N=" + start.size() + " calls=" + sizes);
		return seen;
	}

	private SafetyContextProposalData waitingUpload(World w, Principal p) throws Exception {
		upload(w, p, doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		assertEquals(ProposalStatus.PENDING, row.getStatus());
		assertEquals(MatchStatus.SBOM_PENDING, row.getMatchStatus());
		assertFalse(row.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE));
		return row;
	}
}
