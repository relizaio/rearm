/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables.TableName;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.model.ReleaseReference;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.repositories.ReleaseReferenceRepository;
import io.reliza.service.ReleaseReferenceService;
import jakarta.persistence.PersistenceException;

/**
 * Release references, the one writer and the archive (TPF-306, design 3.6; mutation round). The funnel: a violation
 * of a live-link index is answered DUPLICATE only when the cause chain names one of the two indexes, whichever of the
 * two exception types carries it, and anything else is rethrown as it is; the flush is inside the try. The writes:
 * the audit row, the revision, the last update, the people and the UTC date of an archive; the archive of a link
 * that is already archived. The service is called directly, and the repository is wrapped by a double that forwards to
 * the real one except where a test says otherwise. TPF-352 (T-4508): the two live indexes of a branch source are
 * answered DUPLICATE too, with the sentence of the kind of the row being saved.
 */
class ReleaseReferenceServiceFunnelTest extends ReleaseReferenceTestBase {

	@Autowired private ReleaseReferenceRepository repository;

	private ReleaseReferenceService target;

	@BeforeEach
	void unwrap() {
		target = AopTestUtils.getUltimateTargetObject(releaseReferenceService);
		assertNotNull(target, "the service is proxied for its transactions");
	}

	@AfterEach
	void putTheRepositoryBack() {
		ReflectionTestUtils.setField(target, "repository", repository);
	}

	/** A double of the repository that forwards every call to the real one; stub on the result. */
	private ReleaseReferenceRepository wrapped() {
		ReleaseReferenceRepository double_ = mock(ReleaseReferenceRepository.class, delegatesTo(repository));
		ReflectionTestUtils.setField(target, "repository", double_);
		return double_;
	}

	/** The writer as the one who updated: a real user, so that the people of a link are told apart from nothing. */
	private static WhoUpdated wu(World w) {
		return WhoUpdated.getWhoUpdated(w.w());
	}

	private ReleaseReferenceView create(World w, UUID source, UUID targetRelease) {
		return releaseReferenceService.create(w.org(), new ReleaseReferenceInput(source, null, null, ReleaseReferenceType.DESCRIBES,
				w.p(), targetRelease, null, null, null), w.d(), wu(w));
	}

	private ReleaseReferenceView createRange(World w, UUID source, String range) {
		return releaseReferenceService.create(w.org(), new ReleaseReferenceInput(source, null, null, ReleaseReferenceType.DESCRIBES,
				w.p(), null, range, null, null), w.d(), wu(w));
	}

	/** A date as the record keeps it: seconds since the epoch, with a fraction. */
	private static Instant instantOf(String seconds) {
		BigDecimal s = new BigDecimal(seconds);
		return Instant.ofEpochSecond(s.longValue(), s.remainder(BigDecimal.ONE).movePointRight(9).longValue());
	}

	private static SQLException violation(String constraint) {
		return new SQLException("ERROR: duplicate key value violates unique constraint \"" + constraint + "\"");
	}

	// ---------- DUPLICATE ----------

	@Test
	void aLiveKeyTheLookupMissesIsStillAnsweredDuplicateAtTheFlush() throws Exception {
		World w = world();
		UUID first = create(w, w.d1(), w.p100()).uuid();
		UUID range = createRange(w, w.d1(), "vers:semver/>=1.0.0").uuid();
		ReleaseReferenceRepository stub = wrapped();
		doReturn(Optional.empty()).when(stub).findLivePin(any(), any(), any());
		doReturn(Optional.empty()).when(stub).findLiveRange(any(), any(), any());
		int rows = rowsOfOrg(w.org());
		ReleaseReferenceRefusedException pin = assertThrows(ReleaseReferenceRefusedException.class,
				() -> create(w, w.d1(), w.p100()));
		assertEquals(Reason.DUPLICATE, pin.getReason(), "the pin index");
		ReleaseReferenceRefusedException twice = assertThrows(ReleaseReferenceRefusedException.class,
				() -> createRange(w, w.d1(), "vers:semver/>=1.5.0"));
		assertEquals(Reason.DUPLICATE, twice.getReason(), "the range index");
		assertEquals(rows, rowsOfOrg(w.org()));
		assertEquals("ACTIVE", status(first));
		assertEquals("ACTIVE", status(range));
	}

	private Throwable thrownBySave(World w, Throwable thrown) {
		ReleaseReferenceRepository stub = wrapped();
		doThrow(thrown).when(stub).save(any(ReleaseReference.class));
		int rows = rowsOfOrg(w.org());
		Throwable out = assertThrows(Throwable.class, () -> create(w, w.d1(), w.p100()));
		assertEquals(rows, rowsOfOrg(w.org()), "nothing is written");
		return out;
	}

	private void duplicate(World w, Throwable thrown, String what) {
		Throwable out = thrownBySave(w, thrown);
		assertEquals(ReleaseReferenceRefusedException.class, out.getClass(), what + ": " + out);
		assertEquals(Reason.DUPLICATE, ((ReleaseReferenceRefusedException) out).getReason(), what);
	}

	private void rethrown(World w, Throwable thrown, String what) {
		assertSame(thrown, thrownBySave(w, thrown), what);
	}

	@Test
	void aDataIntegrityViolationThatNamesALiveIndexAnywhereInItsCauseChainIsDuplicate() throws Exception {
		World w = world();
		String pin = "release_references_live_pin_key";
		String range = "release_references_live_range_key";
		duplicate(w, new DataIntegrityViolationException("could not execute statement", violation(pin)), "pin index");
		duplicate(w, new DataIntegrityViolationException("could not execute statement", violation(range)), "range index");
		duplicate(w, new DataIntegrityViolationException(pin), "the index in the message itself");
		duplicate(w, new DataIntegrityViolationException("a", new RuntimeException("b", violation(pin))), "second cause");
		duplicate(w, new DataIntegrityViolationException("a", new RuntimeException("b", new RuntimeException("c",
				violation(range)))), "third cause");
		duplicate(w, new DataIntegrityViolationException("a", new RuntimeException("b", new RuntimeException(
				"c", new IllegalStateException(violation(pin).getMessage())))), "fourth cause");
		duplicate(w, new DataIntegrityViolationException("a", new RuntimeException(null, violation(range))),
				"a cause with no message in the chain");
	}

	@Test
	void anyOtherViolationOrNameIsRethrownAsItIs() throws Exception {
		World w = world();
		rethrown(w, new DataIntegrityViolationException("a", violation("release_references_one_target")), "a check");
		rethrown(w, new DataIntegrityViolationException("a", violation("release_references_required_keys")), "a check");
		rethrown(w, new DataIntegrityViolationException("a", violation("release_references_pkey")), "the key");
		rethrown(w, new DataIntegrityViolationException(null), "no message at all");
		rethrown(w, new DataIntegrityViolationException("a", violation("release_references_live_pin")),
				"the start of the pin index name");
		rethrown(w, new DataIntegrityViolationException("a", violation("release_references_live_range")),
				"the start of the range index name");
		rethrown(w, new DataIntegrityViolationException("a", violation("release_references_live_pin_idx")),
				"another index with the start of the name");
		rethrown(w, new DataIntegrityViolationException("a", violation("release_references_live_other_key")),
				"another live index");
		rethrown(w, new DataIntegrityViolationException("a", violation("other_live_pin_key")), "a name that ends alike");
	}

	@Test
	void aPersistenceExceptionIsTranslatedTheSameWay() throws Exception {
		World w = world();
		duplicate(w, new PersistenceException("a", violation("release_references_live_pin_key")), "pin index");
		duplicate(w, new PersistenceException("a", violation("release_references_live_range_key")), "range index");
		duplicate(w, new PersistenceException("a", new RuntimeException("b", violation("release_references_live_pin_key"))),
				"a deeper cause");
		rethrown(w, new PersistenceException("a", violation("release_references_one_target")), "a check");
		rethrown(w, new PersistenceException("a", violation("release_references_live_pin")), "a name that only starts alike");
		rethrown(w, new PersistenceException("no cause"), "no cause");
	}

	private static final String BRANCH_DUPLICATE =
			"A live link of this source branch or feature set, type and target already exists.";
	private static final String RELEASE_DUPLICATE = "A live link of this source release, type and target already exists.";

	/** What a branch pin's save throws when the repository's save throws {@code thrown}; nothing is written. */
	private Throwable thrownByBranchSave(World w, Throwable thrown) {
		ReleaseReferenceRepository stub = wrapped();
		doThrow(thrown).when(stub).save(any(ReleaseReference.class));
		int rows = rowsOfOrg(w.org());
		Throwable out = assertThrows(Throwable.class, () -> releaseReferenceService.create(w.org(),
				branchInput(baseBranch(w.d()), null, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, null, null),
				w.d(), wu(w)));
		assertEquals(rows, rowsOfOrg(w.org()), "nothing is written");
		return out;
	}

	@Test
	void aViolationOfABranchIndexIsDuplicateWithTheSentenceOfTheKindOfTheSavedRow() throws Exception {
		World w = world();
		for (String index : List.of("release_references_live_branch_pin_key", "release_references_live_branch_range_key")) {
			for (Throwable thrown : List.of(new DataIntegrityViolationException("a", violation(index)),
					new PersistenceException("a", new RuntimeException("b", violation(index))))) {
				Throwable fromBranch = thrownByBranchSave(w, thrown);
				assertEquals(ReleaseReferenceRefusedException.class, fromBranch.getClass(), index + ": " + fromBranch);
				assertEquals(Reason.DUPLICATE, ((ReleaseReferenceRefusedException) fromBranch).getReason(), index);
				assertEquals(BRANCH_DUPLICATE, fromBranch.getMessage(), index);
				Throwable fromRelease = thrownBySave(w, thrown);
				assertEquals(Reason.DUPLICATE, ((ReleaseReferenceRefusedException) fromRelease).getReason(), index);
				assertEquals(RELEASE_DUPLICATE, fromRelease.getMessage(), index);
			}
		}
		// an index of a release source saved for a branch row is answered with the branch sentence
		assertEquals(BRANCH_DUPLICATE, thrownByBranchSave(w, new DataIntegrityViolationException("a",
				violation("release_references_live_pin_key"))).getMessage());
		for (String other : List.of("release_references_live_branch_pin", "release_references_live_branch_range",
				"release_references_source_branch_idx", "release_references_one_source",
				"release_references_branch_source", "release_references_live_branch_other_key")) {
			Throwable thrown = new DataIntegrityViolationException("a", violation(other));
			assertSame(thrown, thrownByBranchSave(w, thrown), other);
			assertSame(thrown, thrownBySave(w, thrown), other);
		}
	}

	@Test
	void nothingElseThatMentionsAnIndexIsCaught() throws Exception {
		World w = world();
		String named = "release_references_live_pin_key";
		rethrown(w, new IllegalStateException(named), "an illegal state");
		rethrown(w, new RuntimeException(named, violation(named)), "a runtime exception");
		rethrown(w, new IllegalArgumentException("a", violation(named)), "an illegal argument");
		rethrown(w, new DataAccessResourceFailureException(named, violation(named)), "a data access failure");
		rethrown(w, new AccessDeniedException(named), "an access denial");
	}

	// ---------- what a write leaves ----------

	@Test
	void anArchiveCopiesTheLiveRowToTheAuditThenAdvancesTheRow() throws Exception {
		World w = world();
		UUID link = create(w, w.d1(), w.p100()).uuid();
		Map<String, Object> before = jdbc.queryForMap("SELECT revision, created_date, last_updated_date,"
				+ " record_data->>'lastUpdatedBy' AS by FROM rearm.release_references WHERE uuid = ?", link);
		assertEquals(0, before.get("revision"));
		assertEquals(0, auditRows(link), "a new row has no audit row");
		ReleaseReferenceView archived = releaseReferenceService.archive(link, w.d(), w.p(), wu(w));

		Map<String, Object> after = jdbc.queryForMap("SELECT revision, created_date, last_updated_date,"
				+ " record_data->>'status' AS status, record_data->>'archivedBy' AS archived_by,"
				+ " record_data->>'archivedDate' AS archived_date, record_data->>'lastUpdatedBy' AS by,"
				+ " record_data->>'createdBy' AS created_by FROM rearm.release_references WHERE uuid = ?", link);
		assertEquals(1, after.get("revision"));
		assertEquals(before.get("created_date"), after.get("created_date"));
		assertTrue(((Timestamp) after.get("last_updated_date")).after((Timestamp) before.get("last_updated_date")),
				"the last update moves");
		assertEquals("ARCHIVED", after.get("status"));
		assertEquals(wu(w).getLastUpdatedBy().toString(), after.get("archived_by"));
		assertEquals(wu(w).getLastUpdatedBy().toString(), after.get("by"));
		assertEquals(wu(w).getLastUpdatedBy().toString(), after.get("created_by"), "the creator is kept");
		assertEquals(archived.archivedDate().toInstant().toEpochMilli(), instantOf((String) after.get("archived_date")).toEpochMilli());

		Map<String, Object> audit = jdbc.queryForMap("SELECT entity_name, revision, schema_version, entity_created_date,"
				+ " revision_created_date, revision_record_data->>'status' AS status,"
				+ " revision_record_data->>'archivedDate' AS archived_date FROM rearm.audit WHERE entity_uuid = ?", link);
		assertEquals(TableName.RELEASE_REFERENCES.toString(), audit.get("entity_name"));
		assertEquals("release_references", audit.get("entity_name"), "the table name, as stored rows file it (mutant tester T-3)");
		assertEquals(0, audit.get("revision"), "the audit holds the revision it replaces");
		assertEquals(0, audit.get("schema_version"));
		assertEquals(before.get("created_date"), audit.get("entity_created_date"));
		assertEquals(before.get("last_updated_date"), audit.get("revision_created_date"));
		assertEquals("ACTIVE", audit.get("status"));
		assertNull(audit.get("archived_date"));
		assertEquals(1, auditRows(link));
	}

	@Test
	void theArchiveDateIsTheMomentOfTheArchiveWhateverTheZoneOfTheServer() throws Exception {
		World w = world();
		UUID link = create(w, w.d1(), w.p100()).uuid();
		TimeZone before = TimeZone.getDefault();
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
		ReleaseReferenceView answer;
		Instant from = Instant.now();
		try {
			answer = releaseReferenceService.archive(link, w.d(), w.p(), wu(w));
		} finally {
			TimeZone.setDefault(before);
		}
		Instant to = Instant.now();
		String stored = jdbc.queryForObject("SELECT record_data->>'archivedDate' FROM rearm.release_references"
				+ " WHERE uuid = ?", String.class, link);
		Instant at = instantOf(stored);
		assertFalse(at.isBefore(from.minusSeconds(1)), "not before the call: " + at + " " + from);
		assertFalse(at.isAfter(to.plusSeconds(1)), "not after the call: " + at + " " + to);
		assertEquals(0, answer.archivedDate().getOffset().getTotalSeconds());
		assertEquals(at.toEpochMilli(), answer.archivedDate().toInstant().toEpochMilli());
	}

	@Test
	void aReplaceArchivesTheOldLinkThroughTheFunnelAndInsertsTheNewOneAtRevisionZero() throws Exception {
		World w = world();
		UUID old = create(w, w.d1(), w.p100()).uuid();
		ReleaseReferenceView fresh = releaseReferenceService.create(w.org(), new ReleaseReferenceInput(w.d1(), null, null,
				ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, "again", old), w.d(), wu(w));
		assertEquals("ARCHIVED", status(old));
		assertEquals(1, revision(old));
		assertEquals(List.of("ACTIVE"), auditedStatuses(old));
		assertEquals(0, revision(fresh.uuid()));
		assertEquals(0, auditRows(fresh.uuid()));
		assertEquals("ACTIVE", status(fresh.uuid()));
		assertEquals("again", fresh.note());
		assertEquals(wu(w).getLastUpdatedBy(), fresh.createdBy());
		assertNull(fresh.archivedBy());
		assertNull(fresh.archivedDate());
		Map<String, Object> oldRow = jdbc.queryForMap("SELECT record_data->>'archivedBy' AS archived_by,"
				+ " record_data->>'archivedDate' AS archived_date FROM rearm.release_references WHERE uuid = ?", old);
		assertEquals(wu(w).getLastUpdatedBy().toString(), oldRow.get("archived_by"));
		assertNotNull(oldRow.get("archived_date"));
	}

	// ---------- archive ----------

	@Test
	void anArchivedLinkIsAnsweredAsItIsOnlyToTheCallerAuthorizedOnItsComponents() throws Exception {
		World w = world();
		UUID link = create(w, w.d1(), w.p100()).uuid();
		ReleaseReferenceView first = releaseReferenceService.archive(link, w.d(), w.p(), wu(w));
		Map<String, Object> after = row(link);
		ReleaseReferenceView again = releaseReferenceService.archive(link, w.d(), w.p(), wu(w));
		assertEquals(ReleaseReferenceStatus.ARCHIVED, again.status());
		assertEquals(first.uuid(), again.uuid());
		assertEquals(first.archivedBy(), again.archivedBy());
		assertEquals(first.archivedDate().toInstant().truncatedTo(ChronoUnit.MILLIS),
				again.archivedDate().toInstant().truncatedTo(ChronoUnit.MILLIS));
		assertEquals(first.source(), again.source());
		assertEquals(first.targetRelease(), again.targetRelease());
		assertEquals(after, row(link), "the second archive writes nothing");
		assertEquals(1, auditRows(link));
		// the components are compared before the answer for an archived link
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.archive(link, w.p(), w.p(), wu(w)));
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.archive(link, w.d(), w.d(), wu(w)));
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.archive(link, w.p(), w.d(), wu(w)));
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.archive(link, null, null, wu(w)));
		assertEquals(after, row(link));
		assertThrows(AccessDeniedException.class,
				() -> releaseReferenceService.archive(UUID.randomUUID(), w.d(), w.p(), wu(w)));
	}

	@Test
	void theStoredLinkIsReadForTheFetcherOrNotAtAll() throws Exception {
		World w = world();
		UUID link = create(w, w.d1(), w.p100()).uuid();
		assertTrue(assertDoesNotThrow(() -> releaseReferenceService.getReleaseReferenceData(null)).isEmpty());
		assertTrue(releaseReferenceService.getReleaseReferenceData(UUID.randomUUID()).isEmpty());
		var data = releaseReferenceService.getReleaseReferenceData(link).orElseThrow();
		assertEquals(link, data.getUuid());
		assertEquals(w.org(), data.getOrg());
		assertEquals(w.d(), data.getSourceComponent());
		assertEquals(w.p(), data.getTargetComponent());
		assertEquals(w.p100(), data.getTargetRelease());
		assertTrue(data.isActive());
		assertFalse(data.isRange());
	}

	@Test
	void aWriteThatIsNotCommittedLeavesNothingWhenItsRowFailsToSave() throws Exception {
		World w = world();
		UUID link = create(w, w.d1(), w.p100()).uuid();
		Map<String, Object> before = row(link);
		ReleaseReferenceRepository stub = wrapped();
		doThrow(new DataIntegrityViolationException("a", violation("release_references_one_target"))).when(stub).save(any(ReleaseReference.class));
		assertThrows(DataIntegrityViolationException.class, () -> releaseReferenceService.archive(link, w.d(), w.p(), wu(w)));
		assertEquals(before, row(link));
		assertEquals(0, auditRows(link), "the audit row of the failed write is rolled back with it");
	}

	/** An exception whose cause is itself, as a faulty driver might build one; it has no message. */
	private static final class SelfCaused extends PersistenceException {
		private static final long serialVersionUID = 1L;

		SelfCaused() {
			super((String) null);
		}

		@Override
		public synchronized Throwable getCause() {
			return this;
		}

		@Override
		public String getMessage() {
			return null;
		}
	}

	@Test
	void theMessagesOfTheChainAreKeptApartAndAChainThatIsItsOwnCauseEnds() throws Exception {
		World w = world();
		rethrown(w, new PersistenceException("release_references_live_pin", new RuntimeException("_key")),
				"a name cut in two messages is not the name");
		rethrown(w, new PersistenceException("xrelease_references_live_range", new RuntimeException("_keyx")),
				"nor across the end of one and the start of the next");
		SelfCaused loop = new SelfCaused();
		Throwable out = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> thrownBySave(w, loop),
				"the walk of a chain stops at a cause that is the exception itself");
		assertSame(loop, out);
	}

	/** The arguments of each call a mock took of one method, in order. */
	private static List<List<Object>> callsOf(Object mock, String method) {
		return mockingDetails(mock).getInvocations().stream().filter(i -> method.equals(i.getMethod().getName()))
				.map(i -> Arrays.asList(i.getArguments())).toList();
	}

	@Test
	void theLookupsOfTheLiveKeyAreGivenTheSourceTheTypeAndTheTargetOfTheNewLink() throws Exception {
		World w = world();
		ReleaseReferenceRepository stub = wrapped();
		create(w, w.d1(), w.p100());
		createRange(w, w.d1(), "vers:semver/>=1.0.0");
		assertEquals(List.of(List.of(w.d1().toString(), "DESCRIBES", w.p100().toString())), callsOf(stub, "findLivePin"));
		assertEquals(List.of(List.of(w.d1().toString(), "DESCRIBES", w.p().toString())), callsOf(stub, "findLiveRange"));
	}

	@Test
	void anArchiveIsByTheOneWhoArchivesAndNotByTheOneWhoCreated() throws Exception {
		World w = world();
		var other = user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE));
		UUID link = create(w, w.d1(), w.p100()).uuid();
		ReleaseReferenceView archived = releaseReferenceService.archive(link, w.d(), w.p(), WhoUpdated.getWhoUpdated(other));
		assertEquals(other.getUuid(), archived.archivedBy());
		assertEquals(w.w().getUuid(), archived.createdBy());
		assertEquals(other.getUuid().toString(), jdbc.queryForObject("SELECT record_data->>'archivedBy'"
				+ " FROM rearm.release_references WHERE uuid = ?", String.class, link));
		UUID again = create(w, w.d1(), w.p150()).uuid();
		releaseReferenceService.create(w.org(), new ReleaseReferenceInput(w.d1(), null, null, ReleaseReferenceType.DESCRIBES, w.p(),
				w.p200(), null, null, again), w.d(), WhoUpdated.getWhoUpdated(other));
		assertEquals(other.getUuid().toString(), jdbc.queryForObject("SELECT record_data->>'archivedBy'"
				+ " FROM rearm.release_references WHERE uuid = ?", String.class, again), "a replace archives as its writer");
	}
}
