/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.model.ReleaseReference;
import io.reliza.model.ReleaseReferenceData;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceSupersession;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.repositories.BranchRepository;
import io.reliza.repositories.BranchRepository.BranchMark;
import io.reliza.repositories.ReleaseRepository.BranchReleaseMark;
import io.reliza.service.ReleaseReferenceService.ScopeRead;

/**
 * The branch reads of the release reference service on the recorded fakes of the read rig (TPF-352, design 3.6;
 * mutation round 1): what is asked of each repository and how often (one batch for the whole answer, none for an
 * archived or DERIVED_FROM list, the viewed release read only when a link is served), the rows of another
 * organization or component that the batch must not be believed with, the viewed release that is missing, a link
 * stored without a threshold, the finders and limits of the two reads and the order and cut of the merged list.
 */
class ReleaseReferenceBranchViewsServiceTest extends ReleaseReferenceReadServiceBase {

	private static final UUID OTHER_ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
	private static final String LIFECYCLES = "[DRAFT, ASSEMBLED, READY_TO_SHIP, GENERAL_AVAILABILITY, END_OF_MARKETING,"
			+ " END_OF_DISTRIBUTION, END_OF_SUPPORT, END_OF_LIFE]";
	private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

	private final BranchRepository branchRepository = mock(BranchRepository.class);
	private final Map<UUID, BranchMark> branchStore = new HashMap<>();
	private final List<BranchReleaseMark> newestStore = new ArrayList<>();
	private List<ReleaseReference> foundOfBranch = List.of();

	private record Branch(UUID uuid, String org, String component) implements BranchMark {
		@Override public UUID getUuid() { return uuid; }
		@Override public String getOrg() { return org; }
		@Override public String getComponent() { return component; }
		@Override public String getName() { return "feature"; }
		@Override public String getType() { return "FEATURE"; }
		@Override public String getStatus() { return "ACTIVE"; }
	}

	@BeforeEach
	void wireBranches() {
		ReflectionTestUtils.setField(service, "branchRepository", branchRepository);
		when(branchRepository.findBranchMarks(anyString())).thenAnswer(i -> {
			String[] asked = ((String) i.getArgument(0)).split(",");
			calls.add("branches " + new TreeSet<>(Arrays.asList(asked)));
			return Arrays.stream(asked).map(UUID::fromString).map(branchStore::get).filter(b -> null != b).toList();
		});
		when(releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(anyString(), anyString(), anyString()))
				.thenAnswer(i -> {
					List<String> asked = Arrays.asList(((String) i.getArgument(0)).split(","));
					calls.add("newest " + new TreeSet<>(asked) + " [" + i.getArgument(1).toString().replace(",", ", ")
							+ "] " + i.getArgument(2));
					return newestStore.stream().filter(m -> asked.contains(m.getBranch())).toList();
				});
		when(repository.findBySourceBranch(anyString(), anyString(), anyString(), anyInt())).thenAnswer(i -> {
			calls.add("findBySourceBranch " + i.getArgument(0) + " " + i.getArgument(1) + " " + i.getArgument(2) + " "
					+ i.getArgument(3));
			return foundOfBranch;
		});
		when(repository.findBySourceBranchAmongTargets(anyString(), anyString(), anyString(), any(), anyInt()))
				.thenAnswer(i -> {
					calls.add("findBySourceBranchAmongTargets " + i.getArgument(0) + " " + i.getArgument(1) + " "
							+ i.getArgument(2) + " " + texts(i.getArgument(3)) + " " + i.getArgument(4));
					return foundOfBranch;
				});
	}

	private static UUID id(int n) {
		return UUID.fromString(String.format("00000000-0000-0000-0000-%012d", n));
	}

	private void branch(UUID uuid) {
		branchStore.put(uuid, new Branch(uuid, ORG.toString(), SRC.toString()));
	}

	/** A mark of a release of SRC on {@code branch}; kept as the mark of {@code uuid} when it is a source release. */
	private Mark markOn(UUID uuid, UUID branch, String lifecycle, int minutes, String org, UUID component) {
		return new Mark(uuid, org, component.toString(), "1.0." + minutes, lifecycle, T0.plusSeconds(60L * minutes),
				branch.toString(), null);
	}

	private ReleaseReference row(UUID uuid, ReleaseReferenceData d, ZonedDateTime created) {
		ReleaseReference r = new ReleaseReference();
		r.setUuid(uuid);
		r.setCreatedDate(created);
		r.setRecordData(Utils.dataToRecord(d));
		return r;
	}

	private ReleaseReferenceData data(ReleaseReferenceType type, ReleaseReferenceStatus status) {
		ReleaseReferenceData d = new ReleaseReferenceData();
		d.setOrg(ORG);
		d.setType(type);
		d.setStatus(status);
		d.setSourceComponent(SRC);
		d.setTargetComponent(TGT);
		d.setTargetRelease(TGT_REL);
		return d;
	}

	private ReleaseReference branchRow(UUID uuid, UUID branch, ReleaseReferenceMinLifecycle min,
			ReleaseReferenceType type, ReleaseReferenceStatus status, ZonedDateTime created) {
		ReleaseReferenceData d = data(type, status);
		d.setSourceBranch(branch);
		d.setMinLifecycle(min);
		return row(uuid, d, created);
	}

	private ReleaseReference releaseRow(UUID uuid, UUID sourceRelease, ReleaseReferenceType type,
			ReleaseReferenceStatus status, ZonedDateTime created) {
		ReleaseReferenceData d = data(type, status);
		d.setSourceRelease(sourceRelease);
		return row(uuid, d, created);
	}

	private static ZonedDateTime at(int minutes) {
		return T0.plusSeconds(60L * minutes).atZone(ZoneOffset.UTC);
	}

	private List<ReleaseReferenceView> views(List<ReleaseReference> rows, UUID viewed) {
		return assertDoesNotThrow(() -> service.views(rows, ComponentReadFilter.all(), ScopeRead.WITH_SCOPE, viewed));
	}

	private static List<UUID> uuids(List<ReleaseReferenceView> v) {
		return v.stream().map(ReleaseReferenceView::uuid).toList();
	}

	private static List<String> callsOf(List<String> calls, String prefix) {
		return calls.stream().filter(c -> c.startsWith(prefix)).toList();
	}

	@Test
	void oneBatchStatementServesTheWholeAnswerAndIsAskedForTheLiveBranchesOnly() {
		UUID b1 = id(101), b2 = id(102), b3 = id(103), b4 = id(104), b5 = id(105), b6 = id(106), b7 = id(107), b8 = id(108);
		for (UUID b : List.of(b1, b2, b3, b7)) branch(b);
		UUID s1 = id(201), s2 = id(202), s3 = id(203), s4 = id(204);
		markStore.put(s1, markOn(s1, b4, "ASSEMBLED", 1, ORG.toString(), SRC));
		markStore.put(s2, markOn(s2, b5, "ASSEMBLED", 2, ORG.toString(), SRC));
		markStore.put(s3, markOn(s3, b6, "ASSEMBLED", 3, ORG.toString(), SRC));
		markStore.put(s4, markOn(s4, b8, "ASSEMBLED", 4, ORG.toString(), SRC));
		ZonedDateTime t = at(5);
		List<ReleaseReference> rows = List.of(
				branchRow(id(1), b1, null, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, t),
				branchRow(id(2), b2, ReleaseReferenceMinLifecycle.DRAFT, ReleaseReferenceType.DESCRIBES,
						ReleaseReferenceStatus.ACTIVE, t),
				branchRow(id(3), b3, ReleaseReferenceMinLifecycle.READY_TO_SHIP, ReleaseReferenceType.DESCRIBES,
						ReleaseReferenceStatus.ACTIVE, t),
				branchRow(id(4), b7, null, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ARCHIVED, t),
				releaseRow(id(5), s1, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, t),
				releaseRow(id(6), s2, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, t),
				releaseRow(id(7), s3, ReleaseReferenceType.DERIVED_FROM, ReleaseReferenceStatus.ACTIVE, t),
				releaseRow(id(8), s4, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ARCHIVED, t));
		List<ReleaseReferenceView> v = views(rows, null);
		assertEquals(8, v.size(), "all eight are served");
		assertEquals(List.of("newest [" + b1 + ", " + b2 + ", " + b3 + ", " + b4 + ", " + b5 + "] " + LIFECYCLES + " " + ORG),
				callsOf(calls, "newest"), "one statement: the live branch links' branches and the live DESCRIBES sources' branches");
		assertEquals(List.of("branches [" + b1 + ", " + b2 + ", " + b3 + ", " + b7 + "]"), callsOf(calls, "branches"));
		assertEquals(1, callsOf(calls, "marks").size());
		assertEquals(List.of(id(4), id(7), id(8)), uuids(v).stream().filter(u -> null == supersessionOf(v, u)).toList(),
				"an archived link and a DERIVED_FROM link carry no mark");
	}

	private static ReleaseReferenceSupersession supersessionOf(List<ReleaseReferenceView> v, UUID link) {
		return v.stream().filter(x -> link.equals(x.uuid())).findFirst().orElseThrow().supersession();
	}

	@Test
	void aListOfArchivedAndDerivedLinksAsksNoBatchAtAll() {
		UUID b7 = id(107), s3 = id(203);
		branch(b7);
		markStore.put(s3, markOn(s3, id(106), "ASSEMBLED", 3, ORG.toString(), SRC));
		List<ReleaseReferenceView> v = views(List.of(
				branchRow(id(4), b7, null, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ARCHIVED, at(1)),
				releaseRow(id(7), s3, ReleaseReferenceType.DERIVED_FROM, ReleaseReferenceStatus.ACTIVE, at(2))), null);
		assertEquals(2, v.size());
		assertEquals(List.of(), callsOf(calls, "newest"), "nothing live needs a latest release");
		assertNull(v.get(0).source(), "an archived branch link names no source");
	}

	@Test
	void aLiveLinkWhoseSourceReleaseIsGoneIsNotServedAndThrowsNothing() {
		UUID gone = id(299);
		List<ReleaseReferenceView> v = views(List.of(
				releaseRow(id(5), gone, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, at(1))), null);
		assertEquals(List.of(), v, "a link whose source release did not come back is not served");
		assertEquals(List.of(), callsOf(calls, "newest"), "and no branch is asked for it");
	}

	@Test
	void aRowOfAnotherOrganizationOrComponentIsNeverTheLatestOfALink() {
		UUID b1 = id(101), b2 = id(102);
		branch(b1);
		branch(b2);
		newestStore.add(markOn(id(301), b1, "ASSEMBLED", 90, OTHER_ORG.toString(), SRC));
		newestStore.add(markOn(id(302), b1, "ASSEMBLED", 80, ORG.toString(), TGT));
		newestStore.add(markOn(id(303), b1, "ASSEMBLED", 10, ORG.toString(), SRC));
		newestStore.add(markOn(id(304), b2, "ASSEMBLED", 90, OTHER_ORG.toString(), SRC));
		newestStore.add(markOn(id(305), b2, "ASSEMBLED", 80, ORG.toString(), TGT));
		List<ReleaseReferenceView> v = views(List.of(
				branchRow(id(1), b1, ReleaseReferenceMinLifecycle.ASSEMBLED, ReleaseReferenceType.DESCRIBES,
						ReleaseReferenceStatus.ACTIVE, at(2)),
				branchRow(id(2), b2, ReleaseReferenceMinLifecycle.ASSEMBLED, ReleaseReferenceType.DESCRIBES,
						ReleaseReferenceStatus.ACTIVE, at(1))), null);
		assertEquals(2, v.size());
		assertEquals(id(303), v.get(0).source().uuid(), "the newest row of the link's organization and component");
		assertEquals(ReleaseReferenceSupersession.CURRENT, v.get(0).supersession());
		assertNull(v.get(1).source(), "rows of another organization or component only: nothing resolves");
		assertEquals(ReleaseReferenceSupersession.NOT_IN_EFFECT, v.get(1).supersession());
		assertNull(v.get(1).supersededBy());
	}

	@Test
	void aSourceReleaseIsJudgedAgainstTheRowsOfItsOwnOrganizationAndComponentOnly() {
		UUID b1 = id(101), s1 = id(201);
		Mark source = markOn(s1, b1, "ASSEMBLED", 1, ORG.toString(), SRC);
		markStore.put(s1, source);
		newestStore.add(markOn(id(301), b1, "ASSEMBLED", 90, OTHER_ORG.toString(), SRC));
		newestStore.add(markOn(id(302), b1, "ASSEMBLED", 80, ORG.toString(), TGT));
		List<ReleaseReferenceView> v = views(List.of(
				releaseRow(id(5), s1, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, at(1))), null);
		assertEquals(ReleaseReferenceSupersession.CURRENT, v.get(0).supersession(), "newer rows of others do not count");
		assertNull(v.get(0).supersededBy());
		newestStore.add(markOn(id(303), b1, "ASSEMBLED", 10, ORG.toString(), SRC));
		v = views(List.of(releaseRow(id(5), s1, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, at(1))), null);
		assertEquals(ReleaseReferenceSupersession.SUPERSEDED, v.get(0).supersession());
		assertEquals(id(303), v.get(0).supersededBy().uuid());
	}

	@Test
	void theViewedReleaseIsReadOnlyWhenALinkIsServedAndAMissingOneThrowsNothing() {
		UUID b1 = id(101);
		branch(b1);
		assertEquals(List.of(), views(List.of(), SRC_REL));
		assertEquals(List.of(), calls, "no link, nothing read, not even the viewed release");
		List<ReleaseReference> rows = List.of(
				branchRow(id(1), b1, null, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, at(1)));
		assertEquals(List.of(), views(rows, id(299)), "a viewed release that did not come back serves no branch link");
		assertEquals(List.of(), views(rows, SRC_REL), "a viewed release of no branch serves none either");
		markStore.put(SRC_REL, markOn(SRC_REL, id(102), "ASSEMBLED", 1, ORG.toString(), SRC));
		assertEquals(List.of(), views(rows, SRC_REL), "a viewed release of another branch serves none");
		markStore.put(SRC_REL, markOn(SRC_REL, b1, "ASSEMBLED", 1, ORG.toString(), SRC));
		assertEquals(List.of(id(1)), uuids(views(rows, SRC_REL)), "a viewed release of the link's branch serves it");
	}

	@Test
	void aBranchLinkStoredWithoutAThresholdResolvesNothingAndThrowsNothing() {
		UUID b1 = id(101);
		branch(b1);
		newestStore.add(markOn(id(301), b1, "ASSEMBLED", 10, ORG.toString(), SRC));
		List<ReleaseReferenceView> v = views(List.of(
				branchRow(id(1), b1, null, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, at(1))), null);
		assertEquals(1, v.size(), "the link is served");
		assertNull(v.get(0).source(), "a threshold that is not there is reached by no release");
		assertEquals(ReleaseReferenceSupersession.NOT_IN_EFFECT, v.get(0).supersession());
	}

	@Test
	void ofSourceAsksTheReleaseLinksAndTheBranchLinksWithTheSameStatusAndLimit() {
		UUID b1 = id(101);
		found = List.of();
		service.ofSource(ORG, SRC_REL, b1, SRC, ReleaseReferenceStatus.ACTIVE, ComponentReadFilter.all());
		assertEquals(List.of("findBySource " + ORG + " " + SRC_REL + " ACTIVE 400",
				"findBySourceBranch " + ORG + " " + b1 + " ACTIVE 400"), calls);
		calls.clear();
		service.ofSource(ORG, SRC_REL, b1, SRC, ReleaseReferenceStatus.ARCHIVED, ComponentReadFilter.all());
		assertEquals(List.of("findBySource " + ORG + " " + SRC_REL + " ARCHIVED 400"), calls,
				"the archived links of a branch are read by the branch query only");
		calls.clear();
		assertEquals(List.of(), assertDoesNotThrow(() -> service.ofSource(ORG, SRC_REL, null, SRC,
				ReleaseReferenceStatus.ACTIVE, ComponentReadFilter.all())));
		assertEquals(List.of("findBySource " + ORG + " " + SRC_REL + " ACTIVE 400"), calls,
				"a release with no branch asks for no branch links");
		calls.clear();
		service.ofSource(ORG, SRC_REL, b1, SRC, ReleaseReferenceStatus.ACTIVE, only(SRC, TGT));
		assertEquals(List.of("findBySourceAmongTargets " + ORG + " " + SRC_REL + " ACTIVE [" + SRC + ", " + TGT + "] 400",
				"findBySourceBranchAmongTargets " + ORG + " " + b1 + " ACTIVE [" + SRC + ", " + TGT + "] 400"), calls);
	}

	@Test
	void ofSourceBranchAsksNothingForASourceComponentTheCallerCannotReadAndOtherwiseOneFinder() {
		UUID b1 = id(101);
		assertEquals(List.of(), service.ofSourceBranch(ORG, b1, SRC, ReleaseReferenceStatus.ACTIVE, only(TGT)));
		assertEquals(List.of(), calls, "the caller does not read the source component: nothing is read");
		service.ofSourceBranch(ORG, b1, SRC, ReleaseReferenceStatus.ARCHIVED, ComponentReadFilter.all());
		assertEquals(List.of("findBySourceBranch " + ORG + " " + b1 + " ARCHIVED 400"), calls);
		calls.clear();
		service.ofSourceBranch(ORG, b1, SRC, ReleaseReferenceStatus.ACTIVE, only(SRC, TGT));
		assertEquals(List.of("findBySourceBranchAmongTargets " + ORG + " " + b1 + " ACTIVE [" + SRC + ", " + TGT + "] 400"),
				calls);
	}

	/** A merged read of a release R of branch b1: its release links and the branch's links, newest first, cut at 400. */
	private List<ReleaseReferenceView> mergedRead(List<ReleaseReference> ofRelease, List<ReleaseReference> ofBranch) {
		UUID b1 = id(101);
		branch(b1);
		markStore.put(SRC_REL, markOn(SRC_REL, b1, "ASSEMBLED", 1, ORG.toString(), SRC));
		found = ofRelease;
		foundOfBranch = ofBranch;
		return assertDoesNotThrow(() -> service.ofSource(ORG, SRC_REL, b1, SRC, ReleaseReferenceStatus.ACTIVE,
				ComponentReadFilter.all()));
	}

	private ReleaseReference releaseLinkAt(int uuid, int minutes) {
		return releaseRow(id(uuid), SRC_REL, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, at(minutes));
	}

	private ReleaseReference branchLinkAt(int uuid, int minutes) {
		return branchRow(id(uuid), id(101), null, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, at(minutes));
	}

	@Test
	void theMergedListIsNewestFirstThenByUuidTextAndTheTwoListsAreBothKept() {
		List<ReleaseReferenceView> v = mergedRead(List.of(releaseLinkAt(3, 2), releaseLinkAt(1, 1)),
				List.of(branchLinkAt(2, 3)));
		assertEquals(List.of(id(2), id(3), id(1)), uuids(v), "by creation, newest first, whichever list a link came from");
		v = mergedRead(List.of(releaseLinkAt(9, 5), releaseLinkAt(8, 4)), List.of(branchLinkAt(7, 5), branchLinkAt(6, 4)));
		assertEquals(List.of(id(7), id(9), id(6), id(8)), uuids(v), "equal creation dates: the lower uuid text first");
		v = mergedRead(List.of(releaseLinkAt(1, 1)), List.of());
		assertEquals(List.of(id(1)), uuids(v));
		v = mergedRead(List.of(), List.of(branchLinkAt(2, 1)));
		assertEquals(List.of(id(2)), uuids(v));
	}

	@Test
	void theMergedListIsCutAtFourHundredAndNotBefore() {
		List<ReleaseReference> release = new ArrayList<>();
		List<ReleaseReference> ofBranch = new ArrayList<>();
		for (int i = 0; i < 200; i++) release.add(releaseLinkAt(1000 + i, 2 * (200 - i)));
		for (int i = 0; i < 200; i++) ofBranch.add(branchLinkAt(2000 + i, 2 * (200 - i) - 1));
		List<ReleaseReferenceView> v = mergedRead(release, ofBranch);
		assertEquals(400, v.size(), "400 links in all: none cut");
		assertEquals(id(1000), v.get(0).uuid());
		assertEquals(id(2199), v.get(399).uuid());
		ofBranch.add(branchLinkAt(2200, 0));
		v = mergedRead(release, ofBranch);
		assertEquals(400, v.size(), "401 links: the oldest is cut");
		assertEquals(id(2199), v.get(399).uuid());
		release.add(releaseLinkAt(1200, 0));
		release.add(releaseLinkAt(1201, 0));
		v = mergedRead(release, ofBranch);
		assertEquals(400, v.size());
		assertEquals(id(2199), v.get(399).uuid(), "the three oldest are cut");
	}

	@Test
	void aReleaseLinkIsSupersededOnlyByANewerReleaseThatHasReachedAssembled() {
		UUID b1 = id(101), s1 = id(201);
		Mark source = markOn(s1, b1, "ASSEMBLED", 1, ORG.toString(), SRC);
		markStore.put(s1, source);
		newestStore.add(source);
		newestStore.add(markOn(id(310), b1, "DRAFT", 10, ORG.toString(), SRC));
		List<ReleaseReference> link = List.of(
				releaseRow(id(5), s1, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, at(1)));
		List<ReleaseReferenceView> v = views(link, null);
		assertEquals(ReleaseReferenceSupersession.CURRENT, v.get(0).supersession(), "a newer draft has not reached ASSEMBLED");
		assertNull(v.get(0).supersededBy());
		newestStore.add(markOn(id(320), b1, "ASSEMBLED", 20, ORG.toString(), SRC));
		v = views(link, null);
		assertEquals(ReleaseReferenceSupersession.SUPERSEDED, v.get(0).supersession(), "a newer ASSEMBLED one has");
		assertEquals(id(320), v.get(0).supersededBy().uuid());
		newestStore.add(markOn(id(330), b1, "READY_TO_SHIP", 30, ORG.toString(), SRC));
		v = views(link, null);
		assertEquals(id(330), v.get(0).supersededBy().uuid(), "the newest release that has reached ASSEMBLED, at any later lifecycle");
	}

	@Test
	void aLinkWithoutACreationDateIsListedLastInTheMergedListWhicheverListItCameFrom() {
		ReleaseReference undated = releaseRow(id(4), SRC_REL, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, null);
		List<ReleaseReferenceView> v = mergedRead(List.of(releaseLinkAt(3, 2), undated), List.of(branchLinkAt(2, 3)));
		assertEquals(List.of(id(2), id(3), id(4)), uuids(v), "the undated release link last");
		ReleaseReference undatedBranch = branchRow(id(6), id(101), null, ReleaseReferenceType.DESCRIBES,
				ReleaseReferenceStatus.ACTIVE, null);
		v = mergedRead(List.of(releaseLinkAt(3, 2)), List.of(undatedBranch, branchLinkAt(2, 3)));
		assertEquals(List.of(id(2), id(3), id(6)), uuids(v), "the undated branch link last");
	}

	@Test
	void aLiveLinkWithoutAnOrganizationAsksForNoBranchAndThrowsNothing() {
		UUID b1 = id(101), b2 = id(102), b3 = id(103), s1 = id(201), s2 = id(202);
		branch(b1);
		branch(b2);
		markStore.put(s1, markOn(s1, b1, "ASSEMBLED", 1, ORG.toString(), SRC));
		markStore.put(s2, markOn(s2, b3, "ASSEMBLED", 2, ORG.toString(), SRC));
		ReleaseReferenceData noOrgBranch = data(ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE);
		noOrgBranch.setOrg(null);
		noOrgBranch.setSourceBranch(b2);
		noOrgBranch.setMinLifecycle(ReleaseReferenceMinLifecycle.ASSEMBLED);
		ReleaseReferenceData noOrgRelease = data(ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE);
		noOrgRelease.setOrg(null);
		noOrgRelease.setSourceRelease(s2);
		List<ReleaseReferenceView> v = views(List.of(row(id(1), noOrgBranch, at(1)), row(id(2), noOrgRelease, at(2)),
				releaseRow(id(3), s1, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ACTIVE, at(3))), null);
		assertEquals(List.of(id(3)), uuids(v), "a link of no organization is not served");
		assertEquals(List.of("newest [" + b1 + "] " + LIFECYCLES + " " + ORG), callsOf(calls, "newest"),
				"only the branch of the link that has an organization is asked for");
	}

	@Test
	void aLiveLinkOfTheBranchQueryAndOfTheMergedReadCarriesItsScopeAndAnArchivedOneDoesNot() {
		UUID b1 = id(101);
		branch(b1);
		markStore.put(SRC_REL, markOn(SRC_REL, b1, "ASSEMBLED", 1, ORG.toString(), SRC));
		foundOfBranch = List.of(branchLinkAt(2, 3));
		List<ReleaseReferenceView> v = service.ofSourceBranch(ORG, b1, SRC, ReleaseReferenceStatus.ACTIVE, ComponentReadFilter.all());
		assertEquals(1, v.size());
		assertNotNull(v.get(0).scope(), "the branch query serves a live link with its scope");
		v = service.ofSource(ORG, SRC_REL, b1, SRC, ReleaseReferenceStatus.ACTIVE, ComponentReadFilter.all());
		assertEquals(1, v.size());
		assertNotNull(v.get(0).scope(), "the page of a release serves a live branch link with its scope");
		foundOfBranch = List.of(branchRow(id(3), b1, null, ReleaseReferenceType.DESCRIBES, ReleaseReferenceStatus.ARCHIVED, at(3)));
		v = service.ofSourceBranch(ORG, b1, SRC, ReleaseReferenceStatus.ARCHIVED, ComponentReadFilter.all());
		assertEquals(1, v.size());
		assertNull(v.get(0).scope(), "an archived link carries none");
	}
}
