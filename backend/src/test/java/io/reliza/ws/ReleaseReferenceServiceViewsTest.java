/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.LogCapture;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.common.Utils;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReference;
import io.reliza.model.ReleaseReferenceData;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceRangeExtent;
import io.reliza.model.ReleaseReferenceSourceKind;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceTargetMode;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.repositories.ReleaseReferenceRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.ComponentReadFilter;
import io.reliza.service.GetComponentService;
import io.reliza.service.ReleaseReferenceService;

/**
 * Release references, the answers built from stored rows (TPF-306, design 3.7 steps 2, 3 and 5; mutation round):
 * every field of a served answer, the light rows of the two ends, the extent of a range under the scheme of the
 * target component now, and the rows that are not served - each one by the one thing wrong with it, with one
 * warning that names the uuid of the link only. {@code views} is package-private, so it is called by reflection.
 * TPF-352 (T-4516): a link from a branch is served with its kind, branch and lifecycle and no source release, and is
 * not served when its branch is gone, of another organization or of another component than the link's copy.
 */
class ReleaseReferenceServiceViewsTest extends ReleaseReferenceTestBase {

	@Autowired private ReleaseReferenceRepository repository;

	private static WhoUpdated wu(World w) {
		return WhoUpdated.getWhoUpdated(w.w());
	}

	@SuppressWarnings("unchecked")
	private List<ReleaseReferenceView> views(UUID... links) {
		List<ReleaseReference> rows = Arrays.stream(links).map(u -> repository.findById(u).orElseThrow()).toList();
		ReleaseReferenceService target = AopTestUtils.getUltimateTargetObject(releaseReferenceService);
		return assertDoesNotThrow(() -> (List<ReleaseReferenceView>) ReflectionTestUtils.invokeMethod(target, "views", rows),
				"the rows are answered, or left out, and never throw");
	}

	private void editRelease(UUID release, String key, String value) {
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, CAST(? AS text[]),"
				+ " to_jsonb(CAST(? AS text))) WHERE uuid = ?", "{" + key + "}", value, release);
	}

	private void editComponent(UUID component, String key, String value) {
		jdbc.update("UPDATE rearm.components SET record_data = jsonb_set(record_data, CAST(? AS text[]),"
				+ " to_jsonb(CAST(? AS text))) WHERE uuid = ?", "{" + key + "}", value, component);
	}

	private UUID row(World w, String status, UUID sourceRelease, UUID sourceComponent, UUID targetComponent,
			UUID targetRelease, String range) {
		return insert(w.org(), "DESCRIBES", status, sourceRelease, sourceComponent, targetComponent, targetRelease, range);
	}

	private Instant stamp(String sql, UUID uuid) {
		return jdbc.queryForObject(sql, Timestamp.class, uuid).toInstant();
	}

	// ---------- a served answer ----------

	@Test
	void aServedPinAnswersEveryFieldOfTheLinkAndOfItsTwoEnds() throws Exception {
		World w = world();
		UUID doc = componentService.createComponent(CreateComponentDto.builder().name("tpf306-docs-" + suffix())
				.organization(w.org()).type(ComponentType.COMPONENT).versionSchema("semver")
				.featureBranchVersioning("Branch.Micro").identifiers(List.of(
						new RearmIdentifier(RearmIdentifierType.SPECIFICATION, "ARCHITECTURE"),
						new RearmIdentifier(RearmIdentifierType.PURL, "pkg:maven/tpf306/a@1"),
						new RearmIdentifier(RearmIdentifierType.COMPLIANCE_DOCUMENT, "tpf306-" + suffix())))
				.build(), WU).getUuid();
		UUID source = release(w.org(), doc, "1.0.0");
		editRelease(source, "lifecycle", "DRAFT");
		editRelease(w.p100(), "lifecycle", "GENERAL_AVAILABILITY");
		UUID link = releaseReferenceService.create(w.org(), new ReleaseReferenceInput(source, null, null, ReleaseReferenceType.DESCRIBES,
				w.p(), w.p100(), null, "  a note  ", null), doc, wu(w)).uuid();

		TimeZone before = TimeZone.getDefault();
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
		ReleaseReferenceView v;
		try {
			v = views(link).get(0);
		} finally {
			TimeZone.setDefault(before);
		}
		assertEquals(link, v.uuid());
		assertEquals(w.org(), v.org());
		assertEquals(ReleaseReferenceType.DESCRIBES, v.type());
		assertEquals(ReleaseReferenceStatus.ACTIVE, v.status());
		assertEquals("a note", v.note());
		assertEquals(wu(w).getLastUpdatedBy(), v.createdBy());
		assertNull(v.archivedBy());
		assertNull(v.archivedDate());
		assertEquals(stamp("SELECT created_date FROM rearm.release_references WHERE uuid = ?", link), v.createdDate().toInstant());
		assertEquals(0, v.createdDate().getOffset().getTotalSeconds());

		assertEquals(source, v.source().uuid());
		assertEquals("1.0.0", v.source().version());
		assertEquals(ReleaseLifecycle.DRAFT, v.source().lifecycle());
		assertNotNull(v.source().createdDate(), "the source release answers its creation date");
		assertEquals(stamp("SELECT created_date FROM rearm.releases WHERE uuid = ?", source), v.source().createdDate().toInstant());
		assertEquals(0, v.source().createdDate().getOffset().getTotalSeconds());
		assertEquals(w.p100(), v.targetRelease().uuid());
		assertEquals("1.0.0", v.targetRelease().version());
		assertEquals(ReleaseLifecycle.GENERAL_AVAILABILITY, v.targetRelease().lifecycle());
		assertNotNull(v.targetRelease().createdDate(), "the target release answers its creation date");
		assertEquals(stamp("SELECT created_date FROM rearm.releases WHERE uuid = ?", w.p100()),
				v.targetRelease().createdDate().toInstant());
		assertEquals(0, v.targetRelease().createdDate().getOffset().getTotalSeconds());

		assertEquals(doc, v.sourceComponent().uuid());
		assertEquals(jdbc.queryForObject("SELECT record_data->>'name' FROM rearm.components WHERE uuid = ?", String.class, doc),
				v.sourceComponent().name());
		assertEquals(ComponentType.COMPONENT, v.sourceComponent().type());
		assertEquals(StatusEnum.ACTIVE, v.sourceComponent().status());
		assertEquals(2, v.sourceComponent().documentIdentifiers().size(), "the PURL is not a document identifier");
		assertEquals(RearmIdentifierType.SPECIFICATION, v.sourceComponent().documentIdentifiers().get(0).getIdType());
		assertEquals("ARCHITECTURE", v.sourceComponent().documentIdentifiers().get(0).getIdValue());
		assertEquals(RearmIdentifierType.COMPLIANCE_DOCUMENT, v.sourceComponent().documentIdentifiers().get(1).getIdType());
		assertEquals(w.p(), v.targetComponent().uuid());
		assertEquals(jdbc.queryForObject("SELECT record_data->>'name' FROM rearm.components WHERE uuid = ?", String.class, w.p()),
				v.targetComponent().name());
		assertEquals(ComponentType.PRODUCT, v.targetComponent().type());
		assertEquals(StatusEnum.ACTIVE, v.targetComponent().status());
		assertEquals(List.of(), v.targetComponent().documentIdentifiers());

		assertEquals(ReleaseReferenceTargetMode.PIN, v.targetMode());
		assertNull(v.targetRange());
		assertNull(v.rangeExtent());
		assertNull(v.scope());
	}

	@Test
	void anArchivedRangeAnswersItsPeopleAndDatesAndTheExtentOfItsRange() throws Exception {
		World w = world();
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UUID standing = releaseReferenceService.create(w.org(), new ReleaseReferenceInput(w.d1(), null, null, ReleaseReferenceType.DESCRIBES,
				w.p(), null, "vers:semver/>=1.0.0", null, null), w.d(), wu(w)).uuid();
		UUID bounded = releaseReferenceService.create(w.org(), new ReleaseReferenceInput(d2, null, null, ReleaseReferenceType.DESCRIBES,
				w.p(), null, "vers:semver/>=1.0.0|<2.0.0", null, null), w.d(), wu(w)).uuid();
		ReleaseReferenceView archived = releaseReferenceService.archive(standing, w.d(), w.p(), wu(w));
		TimeZone before = TimeZone.getDefault();
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
		List<ReleaseReferenceView> out;
		try {
			out = views(standing, bounded);
		} finally {
			TimeZone.setDefault(before);
		}
		assertEquals(2, out.size());
		ReleaseReferenceView s = out.get(0);
		ReleaseReferenceView b = out.get(1);
		assertEquals(standing, s.uuid());
		assertEquals(bounded, b.uuid());
		assertEquals(ReleaseReferenceStatus.ARCHIVED, s.status());
		assertEquals(ReleaseReferenceStatus.ACTIVE, b.status());
		assertEquals(wu(w).getLastUpdatedBy(), s.archivedBy());
		assertEquals(wu(w).getLastUpdatedBy(), s.createdBy());
		assertNotNull(s.archivedDate());
		assertEquals(0, s.archivedDate().getOffset().getTotalSeconds());
		assertEquals(archived.archivedDate().toInstant().toEpochMilli(), s.archivedDate().toInstant().toEpochMilli());
		Instant created = stamp("SELECT created_date FROM rearm.release_references WHERE uuid = ?", standing);
		assertEquals(created, s.createdDate().toInstant(), "the creation, not the last update");
		assertNotEquals(created, stamp("SELECT last_updated_date FROM rearm.release_references WHERE uuid = ?", standing));
		assertEquals(0, s.createdDate().getOffset().getTotalSeconds());
		assertEquals(ReleaseReferenceTargetMode.RANGE, s.targetMode());
		assertNull(s.targetRelease());
		assertEquals("vers:semver/>=1.0.0", s.targetRange());
		assertEquals(ReleaseReferenceRangeExtent.STANDING, s.rangeExtent());
		assertEquals(ReleaseReferenceRangeExtent.BOUNDED, b.rangeExtent());
		assertEquals("vers:semver/>=1.0.0|<2.0.0", b.targetRange());
		assertNull(b.archivedBy());
		assertNull(b.archivedDate());
		assertEquals(w.d1(), s.source().uuid());
		assertEquals(d2, b.source().uuid());
		assertEquals(w.p(), s.targetComponent().uuid());
		assertEquals(w.d(), b.sourceComponent().uuid());
	}

	@Test
	void theExtentOfARangeIsReadUnderTheSchemeOfTheTargetComponentNowAndIsNullWhenItCannotBeRead() throws Exception {
		World w = world();
		UUID generic = componentService.createComponent("tpf306-generic-" + suffix(), w.org(), ComponentType.PRODUCT,
				"Micro", "Branch.Micro", null, WU).getUuid();
		UUID semverRange = row(w, "ARCHIVED", w.d1(), w.d(), w.p(), null, "vers:semver/>=1.0.0");
		UUID genericRange = row(w, "ARCHIVED", w.d1(), w.d(), generic, null, "vers:generic/>=1.0.0");
		UUID semverOnGeneric = row(w, "ARCHIVED", w.d1(), w.d(), generic, null, "vers:semver/>=1.0.0");
		UUID garbage = row(w, "ARCHIVED", w.d1(), w.d(), w.p(), null, "not a range");
		UUID blank = row(w, "ARCHIVED", w.d1(), w.d(), w.p(), null, "   ");
		List<ReleaseReferenceView> out = views(semverRange, genericRange, semverOnGeneric, garbage, blank);
		assertEquals(5, out.size());
		assertEquals(ReleaseReferenceRangeExtent.STANDING, out.get(0).rangeExtent());
		assertEquals(ReleaseReferenceRangeExtent.STANDING, out.get(1).rangeExtent(), "read under the generic scheme");
		assertNull(out.get(2).rangeExtent(), "a semver range on a generic component cannot be read");
		assertNull(out.get(3).rangeExtent());
		assertNull(out.get(4).rangeExtent());
		assertEquals("not a range", out.get(3).targetRange());
	}

	@Test
	void aPinHasNoExtentAndNothingIsReadForNoRows() throws Exception {
		World w = world();
		UUID pin = row(w, "ARCHIVED", w.d1(), w.d(), w.p(), w.p100(), null);
		assertNull(views(pin).get(0).rangeExtent());
		assertEquals(List.of(), views());
	}

	// ---------- the rows that are not served ----------

	private void notServed(String what, UUID link, String note) {
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.WARN)) {
			assertEquals(List.of(), views(link), what);
			var lines = log.at(Level.WARN);
			assertEquals(1, lines.size(), what + ": " + lines);
			assertEquals("Release reference " + link + " is not served: an end is missing, of another organization or moved",
					lines.get(0).message(), what);
			assertEquals(lines.get(0).message() + " " + link, lines.get(0).text(), what + ": only the uuid is named");
		}
	}

	@Test
	void aRowIsNotServedForEachOneThingWrongWithIt() throws Exception {
		World w = world();
		// the release of another organization, or in another component, or gone; and the same of the components
		notServed("the source release is gone", row(w, "ARCHIVED", UUID.randomUUID(), w.d(), w.p(), w.p100(), null), "x");
		notServed("the source component is gone", row(w, "ARCHIVED", w.d1(), UUID.randomUUID(), w.p(), w.p100(), null), "x");
		notServed("the target component is gone", row(w, "ARCHIVED", w.d1(), w.d(), UUID.randomUUID(), null, "vers:semver/>=1.0.0"), "x");
		notServed("the pinned release is gone", row(w, "ARCHIVED", w.d1(), w.d(), w.p(), UUID.randomUUID(), null), "x");

		UUID otherOrgSource = release(w.org(), w.d(), "3.0.0");
		editRelease(otherOrgSource, "org", UUID.randomUUID().toString());
		notServed("the source release is of another organization", row(w, "ARCHIVED", otherOrgSource, w.d(), w.p(), w.p100(), null), "x");

		UUID sourceOfOtherOrgComponent = componentService.createComponent("tpf306-doc2-" + suffix(), w.org(),
				ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU).getUuid();
		UUID s2 = release(w.org(), sourceOfOtherOrgComponent, "1.0.0");
		editComponent(sourceOfOtherOrgComponent, "org", UUID.randomUUID().toString());
		notServed("the source component is of another organization", row(w, "ARCHIVED", s2, sourceOfOtherOrgComponent, w.p(), w.p100(), null), "x");

		UUID otherOrgTarget = product(w.org());
		UUID t2 = release(w.org(), otherOrgTarget, "1.0.0");
		editComponent(otherOrgTarget, "org", UUID.randomUUID().toString());
		notServed("the target component is of another organization", row(w, "ARCHIVED", w.d1(), w.d(), otherOrgTarget, t2, null), "x");
		notServed("the target component of a range is of another organization",
				row(w, "ARCHIVED", w.d1(), w.d(), otherOrgTarget, null, "vers:semver/>=1.0.0"), "x");

		UUID movedSource = release(w.org(), w.d(), "4.0.0");
		editRelease(movedSource, "component", w.p().toString());
		notServed("the source release is in another component than the link says", row(w, "ARCHIVED", movedSource, w.d(), w.p(), w.p100(), null), "x");

		UUID otherOrgPinned = release(w.org(), w.p(), "3.0.0");
		editRelease(otherOrgPinned, "org", UUID.randomUUID().toString());
		notServed("the pinned release is of another organization", row(w, "ARCHIVED", w.d1(), w.d(), w.p(), otherOrgPinned, null), "x");

		UUID movedPinned = release(w.org(), w.p(), "4.5.0");
		editRelease(movedPinned, "component", w.d().toString());
		notServed("the pinned release is in another component than the link says", row(w, "ARCHIVED", w.d1(), w.d(), w.p(), movedPinned, null), "x");

		// the control: none of these edits touched the components and releases the good row uses
		assertEquals(1, views(row(w, "ARCHIVED", w.d1(), w.d(), w.p(), w.p100(), null)).size());
		assertEquals(1, views(row(w, "ARCHIVED", w.d1(), w.d(), w.p(), null, "vers:semver/>=1.0.0")).size(),
				"a range is served with no pinned release");
	}

	@Test
	void aRowThatIsNotServedDoesNotStopTheRowsAfterItAndEachAnswerIsOfItsOwnRow() throws Exception {
		World w = world();
		UUID a = row(w, "ARCHIVED", w.d1(), w.d(), w.p(), w.p100(), null);
		UUID gone = row(w, "ARCHIVED", UUID.randomUUID(), w.d(), w.p(), w.p100(), null);
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UUID c = row(w, "ARCHIVED", d2, w.d(), w.p(), null, "vers:semver/>=1.5.0");
		UUID e = row(w, "ARCHIVED", d2, w.d(), w.p(), w.p200(), null);
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.WARN)) {
			List<ReleaseReferenceView> out = views(a, gone, c, e);
			assertEquals(List.of(a, c, e), out.stream().map(ReleaseReferenceView::uuid).toList());
			assertEquals(1, log.at(Level.WARN).size());
			assertEquals(w.d1(), out.get(0).source().uuid());
			assertEquals(w.p100(), out.get(0).targetRelease().uuid());
			assertEquals(d2, out.get(1).source().uuid());
			assertNull(out.get(1).targetRelease());
			assertEquals(ReleaseReferenceTargetMode.RANGE, out.get(1).targetMode());
			assertEquals(d2, out.get(2).source().uuid());
			assertEquals(w.p200(), out.get(2).targetRelease().uuid());
			assertEquals(w.d(), out.get(2).sourceComponent().uuid());
			assertEquals(w.p(), out.get(2).targetComponent().uuid());
			assertTrue(out.stream().allMatch(v -> w.org().equals(v.org())));
		}
	}

	private void editBranch(UUID branch, String key, String value) {
		jdbc.update("UPDATE rearm.branches SET record_data = jsonb_set(record_data, CAST(? AS text[]),"
				+ " to_jsonb(CAST(? AS text))) WHERE uuid = ?", "{" + key + "}", value, branch);
	}

	@Test
	void aBranchLinkIsServedWithItsKindBranchAndLifecycleAndNoSourceRelease() throws Exception {
		World w = world();
		UUID feature = featureBranch(w.d());
		UUID link = releaseReferenceService.create(w.org(), branchInput(feature, ReleaseReferenceMinLifecycle.READY_TO_SHIP,
				ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, "a note", null), w.d(), wu(w)).uuid();
		UUID release = row(w, "ACTIVE", w.d1(), w.d(), w.p(), w.p150(), null);
		List<ReleaseReferenceView> out = views(link, release);
		assertEquals(List.of(link, release), out.stream().map(ReleaseReferenceView::uuid).toList());
		ReleaseReferenceView b = out.get(0);
		assertEquals(ReleaseReferenceSourceKind.BRANCH, b.sourceKind());
		assertNull(b.source());
		assertEquals(feature, b.sourceBranch().uuid());
		assertEquals(branchService.getBranchData(feature).orElseThrow().getName(), b.sourceBranch().name());
		assertEquals(BranchType.FEATURE, b.sourceBranch().type());
		assertEquals(StatusEnum.ACTIVE, b.sourceBranch().status());
		assertEquals(ReleaseReferenceMinLifecycle.READY_TO_SHIP, b.minLifecycle());
		assertEquals(w.d(), b.sourceComponent().uuid());
		assertEquals(w.p100(), b.targetRelease().uuid());
		assertEquals("a note", b.note());
		ReleaseReferenceView r = out.get(1);
		assertEquals(ReleaseReferenceSourceKind.RELEASE, r.sourceKind());
		assertEquals(w.d1(), r.source().uuid());
		assertNull(r.sourceBranch());
		assertNull(r.minLifecycle());
		// an archived branch is shown with its status, and a branch type the code does not know as none
		branchService.archiveBranch(feature, WU);
		assertEquals(StatusEnum.ARCHIVED, views(link).get(0).sourceBranch().status());
		editBranch(feature, "type", "NO_SUCH_TYPE");
		try {
			assertNull(views(link).get(0).sourceBranch().type());
		} finally {
			editBranch(feature, "type", BranchType.FEATURE.name());
		}
	}

	@Test
	void aBranchLinkIsNotServedForEachOneThingWrongWithItsBranchAndTheRowsAfterItAre() throws Exception {
		World w = world();
		World other = world();
		UUID x = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		notServed("the branch is gone",
				insertBranchLink(w.org(), "ACTIVE", UUID.randomUUID(), w.d(), w.p(), w.p100(), null), "x");
		notServed("the branch is of another organization",
				insertBranchLink(w.org(), "ACTIVE", baseBranch(other.d()), w.d(), w.p(), w.p100(), null), "x");
		UUID foreign = featureBranch(w.d());
		editBranch(foreign, "org", other.org().toString());
		notServed("the branch row names another organization",
				insertBranchLink(w.org(), "ACTIVE", foreign, w.d(), w.p(), null, "vers:semver/>=1.0.0"), "x");
		notServed("the branch is of another component than the link's copy",
				insertBranchLink(w.org(), "ACTIVE", baseBranch(x), w.d(), w.p(), w.p100(), null), "x");
		UUID moved = featureBranch(w.d());
		editBranch(moved, "component", x.toString());
		notServed("the branch row names another component",
				insertBranchLink(w.org(), "ARCHIVED", moved, w.d(), w.p(), w.p100(), null), "x");

		UUID gone = insertBranchLink(w.org(), "ACTIVE", UUID.randomUUID(), w.d(), w.p(), w.p150(), null);
		UUID after = insertBranchLink(w.org(), "ACTIVE", baseBranch(w.d()), w.d(), w.p(), w.p200(), null);
		UUID release = row(w, "ACTIVE", w.d1(), w.d(), w.p(), w.p200(), null);
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.WARN)) {
			assertEquals(List.of(after, release), views(gone, after, release).stream().map(ReleaseReferenceView::uuid)
					.toList());
			assertEquals(1, log.at(Level.WARN).size());
		}
	}

	@SuppressWarnings("unchecked")
	private List<ReleaseReferenceView> viewsOfRows(List<ReleaseReference> rows) {
		ReleaseReferenceService target = AopTestUtils.getUltimateTargetObject(releaseReferenceService);
		return assertDoesNotThrow(() -> (List<ReleaseReferenceView>) ReflectionTestUtils.invokeMethod(target, "views", rows),
				"the rows are answered, or left out, and never throw");
	}

	@Test
	void aCreationDateOfAnotherZoneIsAnsweredAsTheSameInstantInUtc() throws Exception {
		World w = world();
		UUID link = row(w, "ARCHIVED", w.d1(), w.d(), w.p(), w.p100(), null);
		ReleaseReference r = repository.findById(link).orElseThrow();
		ZonedDateTime tokyo = ZonedDateTime.of(2026, 3, 4, 20, 30, 15, 0, ZoneId.of("Asia/Tokyo"));
		r.setCreatedDate(tokyo);
		ReleaseReferenceView v = viewsOfRows(List.of(r)).get(0);
		assertEquals(tokyo.toInstant(), v.createdDate().toInstant());
		assertEquals(0, v.createdDate().getOffset().getTotalSeconds());
		assertEquals(11, v.createdDate().getHour());
	}

	private ReleaseReference withoutEnd(UUID link, boolean sourceRelease) {
		ReleaseReference row = repository.findById(link).orElseThrow();
		ReleaseReferenceData d = ReleaseReferenceData.dataFromRecord(row);
		if (sourceRelease) d.setSourceRelease(null);
		else d.setSourceComponent(null);
		row.setRecordData(Utils.dataToRecord(d));
		return row;
	}

	/** The arguments of each call a mock took of one method, in order. */
	private static List<List<Object>> callsOf(Object mock, String method) {
		return mockingDetails(mock).getInvocations().stream().filter(i -> method.equals(i.getMethod().getName()))
				.map(i -> Arrays.asList(i.getArguments())).toList();
	}

	@Test
	void nothingIsReadForNoRowsAndAnEndThatIsNullIsLeftOutOfTheReadsAndTheRowIsNotServed() throws Exception {
		World w = world();
		ReleaseReferenceService target = AopTestUtils.getUltimateTargetObject(releaseReferenceService);
		GetComponentService realComponents = (GetComponentService) ReflectionTestUtils.getField(target, "getComponentService");
		ReleaseRepository realReleases = (ReleaseRepository) ReflectionTestUtils.getField(target, "releaseRepository");
		GetComponentService components = mock(GetComponentService.class, delegatesTo(realComponents));
		ReleaseRepository releases = mock(ReleaseRepository.class, delegatesTo(realReleases));
		ReflectionTestUtils.setField(target, "getComponentService", components);
		ReflectionTestUtils.setField(target, "releaseRepository", releases);
		try {
			assertEquals(List.of(), viewsOfRows(List.of()));
			assertEquals(0, callsOf(components, "getListOfComponentData").size(), "no components are read for no rows");
			assertEquals(0, callsOf(releases, "findReleaseMarks").size(), "no release marks are read for no rows");
			UUID link = row(w, "ARCHIVED", w.d1(), w.d(), w.p(), w.p100(), null);
			assertEquals(List.of(), viewsOfRows(List.of(withoutEnd(link, false))), "no source component");
			assertEquals(List.of(), viewsOfRows(List.of(withoutEnd(link, true))), "no source release");
			assertEquals(2, callsOf(components, "getListOfComponentData").size());
			assertEquals(2, callsOf(releases, "findReleaseMarks").size());
			assertEquals(1, viewsOfRows(List.of(repository.findById(link).orElseThrow())).size());
		} finally {
			ReflectionTestUtils.setField(target, "getComponentService", realComponents);
			ReflectionTestUtils.setField(target, "releaseRepository", realReleases);
		}
	}

	@Test
	void t4538_theBranchLinksOfABranchAreNotServedForAReleaseThatIsNotInThatBranch() throws Exception {
		World w = world();
		UUID branch = featureBranch(w.d());
		UUID elsewhere = featureBranch(w.d());
		UUID inBranch = releaseOn(w.org(), w.d(), branch, "5.0.0");
		UUID link = releaseReferenceService.create(w.org(), branchInput(branch, null, ReleaseReferenceType.DESCRIBES,
				w.p(), w.p100(), null, null, null), w.d(), wu(w)).uuid();
		jdbc.update("UPDATE rearm.releases SET created_date = now() WHERE uuid = ?", inBranch);

		List<ReleaseReferenceView> served = releaseReferenceService.ofSource(w.org(), inBranch, branch, w.d(),
				ReleaseReferenceStatus.ACTIVE, ComponentReadFilter.all());
		assertEquals(List.of(link), served.stream().map(ReleaseReferenceView::uuid).toList(), "the release is in the branch");
		try (LogCapture log = LogCapture.of(ReleaseReferenceService.class, Level.WARN)) {
			List<ReleaseReferenceView> moved = releaseReferenceService.ofSource(w.org(), w.d1(), branch, w.d(),
					ReleaseReferenceStatus.ACTIVE, ComponentReadFilter.all());
			assertEquals(List.of(), moved, "the viewed release is of another branch: its mark names another");
			assertEquals(1, log.at(Level.WARN).size());
			assertTrue(log.at(Level.WARN).get(0).message().contains(link.toString()) || log.at(Level.WARN).get(0).text().contains(link.toString()));
		}
		assertEquals(List.of(), releaseReferenceService.ofSource(w.org(), inBranch, elsewhere, w.d(),
				ReleaseReferenceStatus.ACTIVE, ComponentReadFilter.all()), "a branch with no link");
	}
}
