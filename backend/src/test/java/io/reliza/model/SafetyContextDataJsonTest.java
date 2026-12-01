/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;

/** Stored timestamps are UTC RFC 3339 strings, not Utils.OM's default numeric form. */
class SafetyContextDataJsonTest {

	@Test
	void instantsRoundTripAsUtcStrings() {
		Instant at = Instant.parse("2026-11-21T10:15:30.123Z");
		SafetyContextRecordData record = new SafetyContextRecordData();
		record.setAcceptedAt(at);
		record.getNotes().add(Note.CROSS_DOC_CONFLICT);
		Map<String, Object> stored = record.toRecordData();
		assertEquals("2026-11-21T10:15:30.123Z", stored.get("acceptedAt"));
		assertEquals("UNVERIFIED", stored.get("verificationStatus"));

		SafetyContextRecord entity = new SafetyContextRecord();
		entity.setRecordData(stored);
		SafetyContextRecordData back = SafetyContextRecordData.dataFromRecord(entity);
		assertEquals(at, back.getAcceptedAt());
		assertEquals(Note.CROSS_DOC_CONFLICT, back.getNotes().get(0));
	}

	@Test
	void proposalActedAtIsAString() {
		SafetyContextProposalData proposal = new SafetyContextProposalData();
		proposal.setActedAt(Instant.parse("2026-11-21T00:00:00Z"));
		assertEquals("2026-11-21T00:00:00Z", proposal.toRecordData().get("actedAt"));
	}

	@Test
	void baselineFieldsRoundTripAndOldRowsReadWithNulls() {
		UUID component = UUID.randomUUID();
		UUID compared = UUID.randomUUID();
		SafetyContextProposalData proposal = new SafetyContextProposalData();
		proposal.setReleaseComponent(component);
		proposal.setComparedRecordUuid(compared);
		proposal.setComparedWith(ComparedWith.LATEST_FOR_PACKAGE);
		Map<String, Object> stored = proposal.toRecordData();
		assertEquals("LATEST_FOR_PACKAGE", stored.get("comparedWith"));

		SafetyContextRecordData record = new SafetyContextRecordData();
		record.copySharedFrom(proposal);
		SafetyContextRecord entity = new SafetyContextRecord();
		entity.setRecordData(record.toRecordData());
		SafetyContextRecordData back = SafetyContextRecordData.dataFromRecord(entity);
		assertEquals(component, back.getReleaseComponent());
		assertEquals(compared, back.getComparedRecordUuid());
		assertEquals(ComparedWith.LATEST_FOR_PACKAGE, back.getComparedWith());

		SafetyContextRecord old = new SafetyContextRecord();
		old.setRecordData(Map.<String, Object>of("org", UUID.randomUUID().toString(), "componentPurl", "pkg:generic/a@1"));
		SafetyContextRecordData legacy = SafetyContextRecordData.dataFromRecord(old);
		assertNull(legacy.getReleaseComponent());
		assertNull(legacy.getComparedRecordUuid());
		assertNull(legacy.getComparedWith());
	}

	/** SAFE-3 REQ-308, REQ-318 (g2): the recheck's stored inputs round trip; older rows read nulls. */
	@Test
	void recheckFieldsRoundTripAndOldRowsReadWithNulls() {
		UUID credential = UUID.randomUUID();
		SafetyContextProposalData proposal = new SafetyContextProposalData();
		proposal.setUploadCredentialKind(ImportPrincipal.USER_KEY);
		proposal.setUploadCredential(credential);
		proposal.setUploadFawAtTarget(ImportAuthorityCheck.YES);
		Map<String, Object> stored = proposal.toRecordData();
		assertEquals("USER_KEY", stored.get("uploadCredentialKind"));
		assertEquals("YES", stored.get("uploadFawAtTarget"));
		SafetyContextProposal pEntity = new SafetyContextProposal();
		pEntity.setRecordData(stored);
		SafetyContextProposalData pBack = SafetyContextProposalData.dataFromRecord(pEntity);
		assertEquals(ImportPrincipal.USER_KEY, pBack.getUploadCredentialKind());
		assertEquals(credential, pBack.getUploadCredential());
		assertEquals(ImportAuthorityCheck.YES, pBack.getUploadFawAtTarget());

		// Proposal-only: a record made from the proposal does not carry them.
		SafetyContextRecordData record = new SafetyContextRecordData();
		record.copySharedFrom(proposal);
		record.setUploadReleaseInventory(ReleaseInventory.NOT_IN_INVENTORY);
		Map<String, Object> rStored = record.toRecordData();
		assertFalse(rStored.containsKey("uploadCredential"));
		assertEquals("NOT_IN_INVENTORY", rStored.get("uploadReleaseInventory"));
		SafetyContextRecord rEntity = new SafetyContextRecord();
		rEntity.setRecordData(rStored);
		assertEquals(ReleaseInventory.NOT_IN_INVENTORY, SafetyContextRecordData.dataFromRecord(rEntity).getUploadReleaseInventory());

		Map<String, Object> legacyMap = Map.<String, Object>of("org", UUID.randomUUID().toString(),
			"componentPurl", "pkg:generic/a@1");
		SafetyContextProposal oldProposal = new SafetyContextProposal();
		oldProposal.setRecordData(legacyMap);
		SafetyContextProposalData legacyProposal = SafetyContextProposalData.dataFromRecord(oldProposal);
		assertNull(legacyProposal.getUploadCredentialKind());
		assertNull(legacyProposal.getUploadCredential());
		assertNull(legacyProposal.getUploadFawAtTarget());
		SafetyContextRecord oldRecord = new SafetyContextRecord();
		oldRecord.setRecordData(legacyMap);
		assertNull(SafetyContextRecordData.dataFromRecord(oldRecord).getUploadReleaseInventory());
		// NON_NULL: an unset value is not written.
		assertFalse(new SafetyContextProposalData().toRecordData().containsKey("uploadFawAtTarget"));
		assertFalse(new SafetyContextRecordData().toRecordData().containsKey("uploadReleaseInventory"));
	}
}
