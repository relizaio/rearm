/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ReleaseData.ReleaseUpdateAction;
import io.reliza.model.ReleaseData.ReleaseUpdateEvent;
import io.reliza.model.ReleaseData.ReleaseUpdateScope;

/** FDAW-29 row 15: the draft label the release events and the key-lane filter share, and the draft kinds. */
class SubmissionDraftDataTest {

	private static ReleaseUpdateEvent event(ReleaseUpdateScope scope, String oldValue, String newValue) {
		return new ReleaseUpdateEvent(scope, ReleaseUpdateAction.CHANGED, oldValue, newValue, UUID.randomUUID(), "why",
				ZonedDateTime.now(), null);
	}

	/** A draft row with this record: the columns are passed in, as the Pro entity does. */
	private static SubmissionDraftData read(Map<String, Object> rec) {
		RelizaEntity row = new RelizaEntity() {
			private Map<String, Object> data = rec;
			public UUID getUuid() { return UUID.fromString("00000000-0000-0000-0000-0000000002e6"); }
			public ZonedDateTime getCreatedDate() { return null; }
			public ZonedDateTime getLastUpdatedDate() { return null; }
			public Map<String, Object> getRecordData() { return data; }
			public void setRecordData(Map<String, Object> recordData) { data = recordData; }
			public int getSchemaVersion() { return 0; }
			public int getRevision() { return 4; }
		};
		return SubmissionDraftData.dataFromRecord(row, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
				PackageKind.FDA_PREMARKET, null, SubmissionDraftState.EDITING);
	}

	/** FDAW-230 T-1: a draft record written before FDAW-230 reads with no level stated; a stated level round-trips. */
	@Test
	void aRecordWithoutTheDocumentationLevelReadsItAsNotStated() {
		Map<String, Object> old = new LinkedHashMap<>(Map.of("plannedVersion", 2, "reasonCategory", "OTHER",
				"reasonText", "after review"));
		SubmissionDraftData d = read(old);
		assertNull(d.getDocumentationLevel());
		assertEquals("after review", d.getReasonText());

		d.setDocumentationLevel(FdaDocumentationLevel.ENHANCED);
		Map<String, Object> rec = d.toRecordData();
		assertEquals("ENHANCED", rec.get("documentationLevel"));
		assertEquals(FdaDocumentationLevel.ENHANCED, read(rec).getDocumentationLevel());

		Map<String, Object> later = new LinkedHashMap<>(rec);
		later.put("aKeyFromALaterBackend", "ignored");
		assertEquals(FdaDocumentationLevel.ENHANCED, read(later).getDocumentationLevel());
	}

	@Test
	void aDraftEventCarriesTheLabelOfAKindAsItsOldOrNewValue() {
		for (PackageKind k : PackageKind.values()) {
			String label = SubmissionDraftData.eventLabel(k);
			assertEquals(k.name() + " draft", label);
			assertTrue(SubmissionDraftData.isDraftEvent(event(ReleaseUpdateScope.SUBMISSION, null, label)));
			assertTrue(SubmissionDraftData.isDraftEvent(event(ReleaseUpdateScope.SUBMISSION, label, null)));
		}
	}

	/** FDAW-24 row 7: the inverse of the event label reads every kind back, and nothing else. */
	@Test
	void theKindOfAnEventLabelIsItsInverse() {
		for (PackageKind k : PackageKind.values()) {
			assertEquals(Optional.of(k), SubmissionDraftData.kindOfEventLabel(SubmissionDraftData.eventLabel(k)));
		}
		for (String other : new String[] {"FDA_PREMARKET", "NOPE draft", " draft", null, "FDA_PREMARKET draft "}) {
			assertEquals(Optional.empty(), SubmissionDraftData.kindOfEventLabel(other), String.valueOf(other));
		}
	}

	@Test
	void anyOtherEventIsNotADraftEvent() {
		assertFalse(SubmissionDraftData.isDraftEvent(event(ReleaseUpdateScope.SUBMISSION, null, "FDA_PREMARKET v1")));
		assertFalse(SubmissionDraftData.isDraftEvent(event(ReleaseUpdateScope.SUBMISSION, "FINAL v1", "CANCELLED")));
		assertFalse(SubmissionDraftData.isDraftEvent(event(ReleaseUpdateScope.SUBMISSION, null, null)));
		assertFalse(SubmissionDraftData.isDraftEvent(event(ReleaseUpdateScope.LIFECYCLE, null, "FDA_PREMARKET draft")));
		assertFalse(SubmissionDraftData.isDraftEvent(null));
	}

	@Test
	void theDraftLaneIsExactlyTheSixDraftKinds() {
		assertEquals(EnumSet.of(SubmissionActKind.START_DRAFT, SubmissionActKind.CONFIRM,
				SubmissionActKind.RETURN_TO_DRAFT, SubmissionActKind.DISCARD_DRAFT, SubmissionActKind.CHANGE_DRAFT_REASON,
				SubmissionActKind.CHANGE_DRAFT_DOCUMENTATION_LEVEL),
				SubmissionActKind.DRAFT_LANE);
	}
}
