/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import io.reliza.common.LogCapture;
import io.reliza.common.VersRanges.ReleaseScheme;
import io.reliza.common.VersRanges;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseReference;
import io.reliza.model.ReleaseReferenceScopeState;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.repositories.ReleaseRepository.ReleaseMark;
import io.reliza.service.ReleaseReferenceService.ScopeRead;

/**
 * Release references, the answers the service builds (TPF-306, design 3.7 steps 1 to 5; mutation round): the rows the
 * filter drops before anything is read, the scope of a pin and of a range, the scan of a range once per target
 * component and the warning at the read limit.
 */
class ReleaseReferenceReadViewsServiceTest extends ReleaseReferenceReadServiceBase {
	// ---------- views ----------

	@Test
	void theFilterDropsEachRowWhoseEndItDoesNotCoverBeforeAnythingOfItIsRead() {
		ReleaseReference both = link(SRC, TGT, TGT_REL, null);
		ReleaseReference noSource = link(HIDDEN, TGT, TGT_REL, null);
		ReleaseReference noTarget = link(SRC, HIDDEN, TGT_REL, null);
		ReleaseReference neither = link(HIDDEN, HIDDEN, TGT_REL, null);
		List<ReleaseReferenceView> v = assertDoesNotThrow(() -> service.views(List.of(noSource, noTarget, both, neither),
				only(SRC, TGT), ScopeRead.WITHOUT_SCOPE));
		assertEquals(List.of(both.getUuid()), ids(v));
		assertEquals(List.of(List.of(SRC, TGT)), componentReads.stream().map(c -> c.stream().sorted().toList()).toList());
		componentReads.clear();
		assertEquals(List.of(), assertDoesNotThrow(() -> service.views(List.of(noSource, noTarget, neither),
				only(SRC, TGT), ScopeRead.WITHOUT_SCOPE)));
		assertEquals(List.of(), componentReads, "no row is left, so nothing is read");
	}

	@Test
	void anEndThatIsNullIsNeverAskedFor() {
		ReleaseReference noSource = link(null, TGT, TGT_REL, null);
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.WARN)) {
			assertEquals(List.of(), assertDoesNotThrow(() -> service.views(List.of(noSource), ComponentReadFilter.all(),
					ScopeRead.WITHOUT_SCOPE)));
			assertEquals(1, log.at(Level.WARN).size());
		}
		assertEquals(List.of(List.of(TGT)), componentReads.stream().map(c -> c.stream().toList()).toList());
		assertEquals(List.of(), assertDoesNotThrow(() -> service.views(List.of(link(SRC, TGT, TGT_REL, null)), only(SRC),
				ScopeRead.WITHOUT_SCOPE)));
	}

	// ---------- the scan ----------

	@Test
	void aRangeScansOneMoreThanTheScanLimitOncePerTargetComponentAndNothingForAnUnreadableRange() {
		ReleaseReference a = link(SRC, TGT, null, RANGE);
		ReleaseReference b = link(SRC, TGT, null, "vers:semver/>=1.2.0");
		ReleaseReference c = link(SRC, TGT2, null, RANGE);
		ReleaseReference unreadable = link(SRC, TGT, null, "not a range");
		service.views(List.of(a, b, c, unreadable), ComponentReadFilter.all(), ScopeRead.WITH_SCOPE);
		assertEquals(List.of("scan " + TGT + " 10001", "scan " + TGT2 + " 10001"),
				calls.stream().filter(s -> s.startsWith("scan")).toList());
		calls.clear();
		service.setScanLimitForTests(5);
		service.views(List.of(unreadable, a), ComponentReadFilter.all(), ScopeRead.WITH_SCOPE);
		assertEquals(List.of("scan " + TGT + " 6"), calls.stream().filter(s -> s.startsWith("scan")).toList());
		calls.clear();
		service.views(List.of(unreadable), ComponentReadFilter.all(), ScopeRead.WITH_SCOPE);
		assertEquals(List.of(), calls.stream().filter(s -> s.startsWith("scan")).toList(), "an unreadable range reads nothing");
		service.views(List.of(a), ComponentReadFilter.all(), ScopeRead.WITHOUT_SCOPE);
		assertEquals(List.of(), calls.stream().filter(s -> s.startsWith("scan")).toList(), "no scope, no scan");
	}

	@Test
	void aScopeListsTheNewestTwoHundredAndCountsEveryOneInsideAtTheScanLimit() {
		scanStore.put(TGT.toString(), releases(TGT, 201));
		ReleaseReference a = link(SRC, TGT, null, RANGE);
		ReleaseReferenceView.Scope s = service.views(List.of(a), ComponentReadFilter.all(), ScopeRead.WITH_SCOPE).get(0)
				.scope();
		assertEquals(ReleaseReferenceScopeState.RESOLVED, s.state());
		assertEquals(201, s.tested());
		assertEquals(201, s.total());
		assertEquals(200, s.releases().size());
	}

	@Test
	void aRangeIsReadOncePerSchemeAndTextAndEachComponentReadsItUnderItsOwnScheme() {
		component(TGT2, "YYYY.0M");
		ReleaseReference a = link(SRC, TGT, null, RANGE);
		ReleaseReference b = link(SRC, TGT2, null, RANGE);
		ReleaseReference c = link(SRC, TGT, null, RANGE);
		List<String> read = new ArrayList<>();
		List<ReleaseReferenceView> v;
		try (MockedStatic<VersRanges> vr = mockStatic(VersRanges.class, i -> {
			if ("releaseRange".equals(i.getMethod().getName())) read.add(i.getArgument(0) + " " + i.getArgument(1));
			return i.callRealMethod();
		})) {
			v = service.views(List.of(a, b, c), ComponentReadFilter.all(), ScopeRead.WITH_SCOPE);
		}
		assertEquals(List.of("SEMVER " + RANGE, "GENERIC " + RANGE), read);
		assertEquals(List.of(ReleaseReferenceScopeState.RESOLVED, ReleaseReferenceScopeState.SCHEME_CHANGED,
				ReleaseReferenceScopeState.RESOLVED), v.stream().map(x -> x.scope().state()).toList());
		assertEquals(ReleaseScheme.GENERIC, ReleaseScheme.ofVersionSchema("YYYY.0M"));
	}

	private static ReleaseReference archived(ReleaseReference row) {
		row.getRecordData().put("status", "ARCHIVED");
		return row;
	}

	@Test
	void aPinAnswersItsOneReleaseARangeTheReleasesItHoldsAndAnArchivedLinkNoScope() {
		ReleaseMark newest = new Mark(UUID.randomUUID(), ORG.toString(), TGT.toString(), "2.0.0", "GENERAL_AVAILABILITY",
				Instant.parse("2026-03-03T00:00:00Z"));
		ReleaseMark inside = new Mark(UUID.randomUUID(), ORG.toString(), TGT.toString(), "1.5.0", "ASSEMBLED",
				Instant.parse("2026-03-02T00:00:00Z"));
		ReleaseMark nightly = new Mark(UUID.randomUUID(), ORG.toString(), TGT.toString(), "nightly", "DRAFT",
				Instant.parse("2026-03-01T12:00:00Z"));
		ReleaseMark below = new Mark(UUID.randomUUID(), ORG.toString(), TGT.toString(), "0.9.0", "ASSEMBLED",
				Instant.parse("2026-03-01T00:00:00Z"));
		scanStore.put(TGT.toString(), List.of(newest, inside, nightly, below));
		ReleaseReference pin = link(SRC, TGT, TGT_REL, null);
		ReleaseReference range = link(SRC, TGT, null, RANGE);
		ReleaseReference archivedPin = archived(link(SRC, TGT, TGT_REL, null));
		ReleaseReference archivedRange = archived(link(SRC, TGT, null, RANGE));
		List<ReleaseReference> rows = List.of(pin, range, archivedPin, archivedRange);
		ReleaseReferenceView.Release pinned = ReleaseReferenceScopes.release(markStore.get(TGT_REL));

		List<ReleaseReferenceView> v = assertDoesNotThrow(() -> service.views(rows, ComponentReadFilter.all(),
				ScopeRead.WITH_SCOPE));
		assertEquals(List.of(pin.getUuid(), range.getUuid(), archivedPin.getUuid(), archivedRange.getUuid()), ids(v));
		assertEquals(pinned, v.get(0).targetRelease());
		assertEquals(null, v.get(1).targetRelease());
		assertEquals(pinned, v.get(2).targetRelease());
		assertEquals(new ReleaseReferenceView.Scope(ReleaseReferenceScopeState.RESOLVED, 1, 1, 0, List.of(pinned)),
				v.get(0).scope());
		assertNotNull(v.get(1).scope());
		assertEquals(new ReleaseReferenceView.Scope(ReleaseReferenceScopeState.RESOLVED, 4, 2, 1,
				List.of(ReleaseReferenceScopes.release(newest), ReleaseReferenceScopes.release(inside))), v.get(1).scope());
		assertEquals(null, v.get(2).scope(), "an archived link has no scope");
		assertEquals(null, v.get(3).scope(), "an archived link has no scope");

		List<ReleaseReferenceView> without = assertDoesNotThrow(() -> service.views(rows, ComponentReadFilter.all(),
				ScopeRead.WITHOUT_SCOPE));
		assertEquals(List.of(), without.stream().map(ReleaseReferenceView::scope).filter(x -> null != x).toList());
		assertEquals(pinned, without.get(0).targetRelease());
	}

	// ---------- the warning at the read limit ----------

	@Test
	void aReadThatReachesTheLimitWarnsOnceWithNoRangeText() {
		ComponentData target = componentStore.get(TGT);
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.WARN)) {
			when(repository.findLivePinsOfTarget(anyString(), anyString(), anyString(), anyInt())).thenReturn(rows(999));
			when(repository.findLiveRangesOfTargetComponent(anyString(), anyString(), anyString(), anyInt()))
					.thenReturn(rows(999));
			service.toRelease(ORG, TGT_REL, "1.5.0", target, ReleaseReferenceType.DESCRIBES, only(SRC, TGT));
			assertEquals(List.of(), log.lines(), "below the limit there is no warning");

			when(repository.findLivePinsOfTarget(anyString(), anyString(), anyString(), anyInt())).thenReturn(rows(1000));
			service.toRelease(ORG, TGT_REL, "1.5.0", target, ReleaseReferenceType.DESCRIBES, only(SRC, TGT));
			assertEquals(List.of("Release references: the live pins of release " + TGT_REL
					+ " reached the read limit of 1000; older ones are not read"),
					log.at(Level.WARN).stream().map(l -> l.message()).toList());
		}
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.WARN)) {
			when(repository.findLivePinsOfTarget(anyString(), anyString(), anyString(), anyInt())).thenReturn(List.of());
			when(repository.findLiveRangesOfTargetComponent(anyString(), anyString(), anyString(), anyInt()))
					.thenReturn(rows(1000));
			service.toRelease(ORG, TGT_REL, "1.5.0", target, ReleaseReferenceType.DESCRIBES, only(SRC, TGT));
			assertEquals(List.of("Release references: the live range links of component " + TGT
					+ " reached the read limit of 1000; older ones are not read"),
					log.at(Level.WARN).stream().map(l -> l.message()).toList());
		}
	}

	@Test
	void aRowAfterADroppedOneAnswersItsOwnCreationDate() {
		ReleaseReference first = link(SRC, TGT, TGT_REL, null);
		ReleaseReference hidden = link(HIDDEN, TGT, TGT_REL, null);
		ReleaseReference last = link(SRC, TGT, TGT_REL, null);
		first.setCreatedDate(ZonedDateTime.parse("2026-01-01T00:00:00Z"));
		hidden.setCreatedDate(ZonedDateTime.parse("2026-02-02T00:00:00Z"));
		last.setCreatedDate(ZonedDateTime.parse("2026-03-03T00:00:00Z"));
		List<ReleaseReferenceView> v = service.views(List.of(first, hidden, last), only(SRC, TGT), ScopeRead.WITHOUT_SCOPE);
		assertEquals(List.of(first.getUuid(), last.getUuid()), ids(v));
		assertEquals(List.of(true, true), v.stream().map(x -> null != x.createdDate()).toList(), "every answer has its creation date");
		assertEquals(List.of(first.getCreatedDate().toInstant(), last.getCreatedDate().toInstant()),
				v.stream().map(x -> x.createdDate().toInstant()).toList());
	}
}
