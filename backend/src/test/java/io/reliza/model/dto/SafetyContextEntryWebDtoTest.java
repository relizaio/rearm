/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.dto.SafetyContextEntryWebDto.Kind;
import io.reliza.model.dto.SafetyContextEntryWebDto.SourceReleaseState;

/** SAFE-8 SafetyContextEntryWebDto mapping: the LEVEL_ONLY keep-list (REQ-802) and the reject kind (REQ-820). */
class SafetyContextEntryWebDtoTest {

	/**
	 * i13's unit companion: from a record with every field set, levelOnly copies exactly the keep-list
	 * and leaves every other declared field at its default; the keep-list names only declared fields.
	 */
	@Test
	void levelOnlyCopiesOnlyTheKeepList() {
		SafetyContextDtoReflection.assertKeepListNamesDeclaredFields();
		SafetyContextRecordData r = SafetyContextDtoReflection.fillEveryField(new SafetyContextRecordData());
		SafetyContextEntryWebDto dto = SafetyContextEntryWebDto.levelOnly(r);
		SafetyContextDtoReflection.assertOnlyKeepListSet(dto);
		assertEquals(Kind.RECORD, dto.getKind());
		assertEquals(r.getOrg(), dto.getOrg());
		assertEquals(r.getScope(), dto.getScope());
		assertEquals(r.getComponentPurl(), dto.getComponentPurl());
		assertEquals(r.getSchemeKey(), dto.getSchemeKey());
		assertEquals(r.getLevelRaw(), dto.getLevelRaw());
		assertEquals(r.getLevelNormalized(), dto.getLevelNormalized());
		assertEquals(r.getLevelRank(), dto.getLevelRank());
		assertEquals(r.getStatus(), dto.getRecordStatus());
		assertEquals(r.getAcceptedVia(), dto.getAcceptedVia());
		assertEquals(r.getAcceptedAt().toString(), dto.getAcceptedAt());
		assertEquals(SourceReleaseState.NOT_VISIBLE, dto.getSourceReleaseState());
		// i26: with SAFE-4 merged, sourceRedacted joins the keep-list with the value true.
		assertTrue(SafetyContextEntryWebDto.LEVEL_ONLY_FIELDS.contains("sourceRedacted"));
		assertEquals(Boolean.TRUE, dto.getSourceRedacted());
	}

	/** REQ-820: a REJECTED row without a kind reads REVIEWED; the stored kind otherwise; null for other statuses. */
	@Test
	void rejectKindReadsReviewedWhenAbsentAndNullUnlessRejected() {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setUuid(UUID.randomUUID());
		d.setStatus(ProposalStatus.REJECTED);
		assertEquals(RejectKind.REVIEWED, SafetyContextEntryWebDto.fromProposal(d).getRejectKind());
		d.setRejectKind(RejectKind.UPLOAD_UNDONE);
		UUID batch = UUID.randomUUID();
		d.setRejectBatch(batch);
		SafetyContextEntryWebDto rejected = SafetyContextEntryWebDto.fromProposal(d);
		assertEquals(RejectKind.UPLOAD_UNDONE, rejected.getRejectKind());
		assertEquals(batch, rejected.getRejectBatch());
		for (ProposalStatus s : new ProposalStatus[] {ProposalStatus.PENDING, ProposalStatus.ACCEPTED, ProposalStatus.SUPERSEDED}) {
			d.setStatus(s);
			assertNull(SafetyContextEntryWebDto.fromProposal(d).getRejectKind(), s.name());
		}
	}
}
