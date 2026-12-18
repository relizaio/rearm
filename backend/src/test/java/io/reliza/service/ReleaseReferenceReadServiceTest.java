/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.VersRanges;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseReference;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceScopeState;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.dto.ReleaseReferencePage;
import io.reliza.model.dto.ReleaseReferenceView;

/**
 * Release references, the three reads of the service on their own (TPF-306, design 3.7; mutation round): the statement
 * each read asks for with its arguments, the guards that read nothing and the filter at each layer. A limit, an offset,
 * a type, a status or an array that goes to a statement is an assertion on the call, and a hidden row or a range text
 * that is read is seen.
 */
class ReleaseReferenceReadServiceTest extends ReleaseReferenceReadServiceBase {
	// ---------- the constants ----------

	@Test
	void theLimitsAreTheDesignOnes() {
		assertEquals(10_000, ReleaseReferenceService.SCAN_LIMIT);
		assertEquals(200, ReleaseReferenceService.LIST_LIMIT);
		assertEquals(400, ReleaseReferenceService.SOURCE_READ_LIMIT);
		assertEquals(1000, ReleaseReferenceService.TO_RELEASE_READ_LIMIT);
		assertEquals(1, ReleaseReferenceService.PAGE_LIMIT_MIN);
		assertEquals(50, ReleaseReferenceService.PAGE_LIMIT_DEFAULT);
		assertEquals(200, ReleaseReferenceService.PAGE_LIMIT_MAX);
		assertEquals(10_000, ReleaseReferenceService.PAGE_OFFSET_MAX);
		assertEquals(10_000, ReflectionTestUtils.getField(service, "scanLimit"), "a service scans SCAN_LIMIT releases");
		service.setScanLimitForTests(7);
		assertEquals(7, ReflectionTestUtils.getField(service, "scanLimit"));
	}

	// ---------- read (a) ----------

	@Test
	void aSourceListAsksTheStatementOfItsFilterWithItsStatusAndTheLimit() {
		service.ofSource(ORG, SRC_REL, null, SRC, ReleaseReferenceStatus.ACTIVE, ComponentReadFilter.all());
		service.ofSource(ORG, SRC_REL, null, SRC, ReleaseReferenceStatus.ARCHIVED, ComponentReadFilter.all());
		assertEquals(List.of("findBySource " + ORG + " " + SRC_REL + " ACTIVE 400",
				"findBySource " + ORG + " " + SRC_REL + " ARCHIVED 400"), calls);
		calls.clear();
		service.ofSource(ORG, SRC_REL, null, SRC, ReleaseReferenceStatus.ACTIVE, only(SRC, TGT));
		service.ofSource(ORG, SRC_REL, null, SRC, ReleaseReferenceStatus.ARCHIVED, only(SRC, TGT));
		String both = new TreeSet<>(List.of(SRC.toString(), TGT.toString())).toString();
		assertEquals(List.of("findBySourceAmongTargets " + ORG + " " + SRC_REL + " ACTIVE " + both + " 400",
				"findBySourceAmongTargets " + ORG + " " + SRC_REL + " ARCHIVED " + both + " 400"), calls);
	}

	@Test
	void aSourceListOfAComponentTheFilterDoesNotCoverReadsNothing() {
		found = List.of(link(SRC, TGT, TGT_REL, null));
		assertEquals(List.of(), service.ofSource(ORG, SRC_REL, null, SRC, ReleaseReferenceStatus.ACTIVE, only(TGT)));
		assertEquals(List.of(), service.ofSource(ORG, SRC_REL, null, SRC, ReleaseReferenceStatus.ACTIVE,
				ComponentReadFilter.of(Set.of())));
		assertEquals(List.of(), calls, "no statement and no read");
		assertEquals(1, service.ofSource(ORG, SRC_REL, null, SRC, ReleaseReferenceStatus.ACTIVE, only(SRC, TGT)).size());
	}

	@Test
	void aSourceListDropsTheRowOfAComponentTheFilterHidesWhateverTheStatementReturned() {
		ReleaseReference hiddenSource = link(HIDDEN, TGT, TGT_REL, null);
		ReleaseReference served = link(SRC, TGT, TGT_REL, null);
		found = List.of(hiddenSource, served);
		List<ReleaseReferenceView> v = service.ofSource(ORG, SRC_REL, null, SRC, ReleaseReferenceStatus.ACTIVE, only(SRC, TGT));
		assertEquals(List.of(served.getUuid()), ids(v));
		assertNotNull(v.get(0).scope(), "a source list carries the scope of its live links");
		assertEquals(ReleaseReferenceScopeState.RESOLVED, v.get(0).scope().state());
		assertEquals(List.of(List.of(SRC, TGT)), componentReads.stream().map(c -> c.stream().sorted().toList()).toList(),
				"the hidden end was never read");
	}

	// ---------- read (b) ----------

	@Test
	void aReleaseListOfAComponentTheFilterDoesNotCoverReadsNothing() {
		ComponentData target = componentStore.get(TGT);
		found = List.of(link(SRC, TGT, TGT_REL, null));
		assertEquals(List.of(), service.toRelease(ORG, TGT_REL, "1.5.0", target, ReleaseReferenceType.DESCRIBES, only(SRC)));
		assertEquals(List.of(), calls);
	}

	@Test
	void aReleaseListReadsPinsOfTheTypeAndRangesOnlyForDescribes() {
		ComponentData target = componentStore.get(TGT);
		service.toRelease(ORG, TGT_REL, "1.5.0", target, ReleaseReferenceType.DESCRIBES, only(SRC, TGT));
		assertEquals(List.of("findLivePinsOfTarget " + ORG + " " + TGT_REL + " DESCRIBES 1000",
				"findLiveRangesOfTargetComponent " + ORG + " " + TGT + " DESCRIBES 1000"), calls);
		calls.clear();
		service.toRelease(ORG, TGT_REL, "1.5.0", target, ReleaseReferenceType.DERIVED_FROM, only(SRC, TGT));
		assertEquals(List.of("findLivePinsOfTarget " + ORG + " " + TGT_REL + " DERIVED_FROM 1000"), calls,
				"a derived-from link has no range");
	}

	@Test
	void aRangeOfAHiddenSourceIsNotReadAndARangeTextIsReadOnce() {
		ComponentData target = componentStore.get(TGT);
		List<String> read = new ArrayList<>();
		when(repository.findLivePinsOfTarget(anyString(), anyString(), anyString(), anyInt())).thenReturn(List.of());
		found = List.of(link(HIDDEN, TGT, null, "vers:semver/>=9.0.0"), link(SRC, TGT, null, RANGE),
				link(SRC, TGT, null, RANGE), link(SRC, TGT, null, "vers:semver/>=1.2.0"));
		try (MockedStatic<VersRanges> vr = mockStatic(VersRanges.class, i -> {
			if ("releaseRange".equals(i.getMethod().getName())) read.add(i.<String>getArgument(1));
			return i.callRealMethod();
		})) {
			List<ReleaseReferenceView> v = service.toRelease(ORG, TGT_REL, "1.5.0", target,
					ReleaseReferenceType.DESCRIBES, only(SRC, TGT));
			assertEquals(3, v.size(), "the hidden range is not served, the three of the reader are");
		}
		assertEquals(List.of(RANGE, "vers:semver/>=1.2.0", RANGE, "vers:semver/>=1.2.0"), read,
				"the visible texts each once to test the version, and once more when the answers are built; never the hidden one");
	}

	@Test
	void aReleaseListServesTheRangesThatHoldTheVersionAfterThePinsAndNoOtherRange() {
		ComponentData target = componentStore.get(TGT);
		ReleaseReference inside = link(SRC, TGT, null, RANGE);
		ReleaseReference outside = link(SRC, TGT, null, "vers:semver/>=2.0.0");
		ReleaseReference pin = link(SRC, TGT, TGT_REL, null);
		when(repository.findLivePinsOfTarget(anyString(), anyString(), anyString(), anyInt())).thenReturn(List.of(pin));
		when(repository.findLiveRangesOfTargetComponent(anyString(), anyString(), anyString(), anyInt()))
				.thenReturn(List.of(outside, inside));
		List<ReleaseReferenceView> v = service.toRelease(ORG, TGT_REL, "1.5.0", target, ReleaseReferenceType.DESCRIBES,
				only(SRC, TGT));
		assertEquals(List.of(pin.getUuid(), inside.getUuid()), ids(v), "pins first, then the range that holds it");
		assertEquals(List.of(), v.stream().map(ReleaseReferenceView::scope).filter(x -> null != x).toList(),
				"a release list carries no scope");
	}

	@Test
	void aPinWhoseTargetCopyOrSourceIsHiddenIsNotServedAndNoRangeOfAHiddenSourceIs() {
		ComponentData target = componentStore.get(TGT);
		ReleaseReference served = link(SRC, TGT, TGT_REL, null);
		when(repository.findLivePinsOfTarget(anyString(), anyString(), anyString(), anyInt())).thenReturn(
				List.of(link(SRC, HIDDEN, TGT_REL, null), link(HIDDEN, TGT, TGT_REL, null), served));
		found = List.of(link(HIDDEN, TGT, null, RANGE));
		List<ReleaseReferenceView> v = service.toRelease(ORG, TGT_REL, "1.5.0", target, ReleaseReferenceType.DESCRIBES,
				only(SRC, TGT));
		assertEquals(List.of(served.getUuid()), ids(v));
		assertEquals(List.of(List.of(SRC, TGT)), componentReads.stream().map(c -> c.stream().sorted().toList()).toList());
	}

	// ---------- read (c) ----------

	@Test
	void aPageOfAComponentTheFilterDoesNotCoverIsEmptyAndReadsNothing() {
		found = List.of(link(SRC, TGT, TGT_REL, null));
		assertEquals(new ReleaseReferencePage(List.of(), false),
				service.toComponent(ORG, TGT, ReleaseReferenceType.DESCRIBES, 5, 0, only(SRC)));
		assertEquals(List.of(), calls);
	}

	@Test
	void aPageAsksOneRowMoreThanItsLimitAtItsOffsetFromTheStatementOfItsFilter() {
		service.toComponent(ORG, TGT, ReleaseReferenceType.DESCRIBES, 5, 3, ComponentReadFilter.all());
		service.toComponent(ORG, TGT, ReleaseReferenceType.DERIVED_FROM, 7, 11, ComponentReadFilter.all());
		assertEquals(List.of("findLiveOfTargetComponent " + ORG + " " + TGT + " DESCRIBES 6 3",
				"findLiveOfTargetComponent " + ORG + " " + TGT + " DERIVED_FROM 8 11"), calls);
		calls.clear();
		service.toComponent(ORG, TGT, ReleaseReferenceType.DESCRIBES, 5, 3, only(SRC, TGT));
		service.toComponent(ORG, TGT, ReleaseReferenceType.DERIVED_FROM, 7, 11, only(SRC, TGT));
		String both = new TreeSet<>(List.of(SRC.toString(), TGT.toString())).toString();
		assertEquals(List.of("findLiveOfTargetComponentAmongSources " + ORG + " " + TGT + " DESCRIBES " + both + " 6 3",
				"findLiveOfTargetComponentAmongSources " + ORG + " " + TGT + " DERIVED_FROM " + both + " 8 11"), calls);
	}

	@Test
	void aPageSaysThereIsMoreOnlyWhenTheExtraRowCameBackAndCutsItOff() {
		ReleaseReference a = link(SRC, TGT, TGT_REL, null);
		ReleaseReference b = link(SRC, TGT, TGT_REL, null);
		ReleaseReference c = link(SRC, TGT, TGT_REL, null);
		for (ComponentReadFilter f : List.of(ComponentReadFilter.all(), only(SRC, TGT))) {
			found = List.of(a, b, c);
			ReleaseReferencePage more = service.toComponent(ORG, TGT, ReleaseReferenceType.DESCRIBES, 2, 0, f);
			assertTrue(more.hasMore());
			assertEquals(List.of(a.getUuid(), b.getUuid()), ids(more.references()),
					"the page has the limit's rows, never the extra one");
			found = List.of(a, b);
			ReleaseReferencePage last = service.toComponent(ORG, TGT, ReleaseReferenceType.DESCRIBES, 2, 0, f);
			assertFalse(last.hasMore(), "as many rows as the limit is not more");
			assertEquals(2, last.references().size());
		}
	}

	@Test
	void aPageDropsTheRowOfAHiddenSourceWhateverTheStatementReturned() {
		ReleaseReference hiddenSource = link(HIDDEN, TGT, TGT_REL, null);
		ReleaseReference served = link(SRC, TGT, TGT_REL, null);
		found = List.of(hiddenSource, served);
		ReleaseReferencePage page = assertDoesNotThrow(() -> service.toComponent(ORG, TGT, ReleaseReferenceType.DESCRIBES,
				5, 0, only(SRC, TGT)));
		assertEquals(List.of(served.getUuid()), ids(page.references()));
		assertNotNull(page.references().get(0).scope(), "a page carries the scope of its links");
		assertEquals(ReleaseReferenceScopeState.RESOLVED, page.references().get(0).scope().state());
		assertFalse(page.hasMore());
		assertEquals(List.of(List.of(SRC, TGT)), componentReads.stream().map(c -> c.stream().sorted().toList()).toList(),
				"the hidden end was never read");
	}

	@Test
	void aPageWhoseRowsWereAllDroppedAsDanglingStillSaysThereIsMoreWhenTheExtraRowCameBack() {
		markStore.remove(SRC_REL);
		ReleaseReference a = link(SRC, TGT, TGT_REL, null);
		ReleaseReference b = link(SRC, TGT, TGT_REL, null);
		found = List.of(a, b);
		for (ComponentReadFilter f : List.of(ComponentReadFilter.all(), only(SRC, TGT))) {
			ReleaseReferencePage page = assertDoesNotThrow(() -> service.toComponent(ORG, TGT,
					ReleaseReferenceType.DESCRIBES, 1, 0, f));
			assertEquals(List.of(), ids(page.references()), "the row of the page has no source release: not served");
			assertTrue(page.hasMore(), "the extra row came back, whatever became of the rows of the page");
		}
	}

}
