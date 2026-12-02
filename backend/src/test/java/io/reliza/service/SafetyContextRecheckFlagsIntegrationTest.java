/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecord;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;

/**
 * SAFE-3 4.2 i18 and i19 (acceptance 3, REQ-303, REQ-310, REQ-318, F1 to F7): after a completed
 * reconcile the recheck flags the release's pending MATCHED proposals and ACTIVE records whose purl
 * the settled inventory lost, and unflags them when it comes back.
 */
class SafetyContextRecheckFlagsIntegrationTest extends SafetyContextRecheckTestBase {

	/**
	 * i18 (a): an ACTIVE COMPONENT pump record uploaded on R (with a SUPERSEDED one under it) and a
	 * PENDING MATCHED THIRD_PARTY tls proposal; the inventory drops both purls, then they come back.
	 */
	@Test
	void i18a_flagsFollowTheInventoryBothWays() throws Exception {
		World w = world(newOrg());
		settle(w, PUMP, TLS);
		Principal p = fawUser(w);
		upload(w, p, doc(pumpAt("class-b")));
		upload(w, p, doc(pumpAt("class-c")));
		upload(w, p, doc(tlsAt("SIL 2")), AnalysisScope.COMPONENT, null, null, UUID.randomUUID());
		SafetyContextRecordData pump = active(w).stream().filter(r -> PUMP.equals(r.getComponentPurl())).findFirst()
			.orElseThrow();
		SafetyContextRecordData superseded = safetyContextService.listRecordsForScopeTarget(w.org(),
			AnalysisScope.COMPONENT.name(), w.component().getUuid(), true, 100, 0).stream()
			.filter(r -> r.getStatus() == RecordStatus.SUPERSEDED).findFirst().orElseThrow();
		SafetyContextProposalData tls = rowOf(w, TLS);
		assertEquals(ProposalStatus.PENDING, tls.getStatus());
		assertEquals(MatchStatus.MATCHED, tls.getMatchStatus());
		assertEquals(GateRule.THIRD_PARTY_STAGE, tls.getGateRule());
		int pumpRevision = recordRevision(pump.getUuid());
		int pumpAudits = recordAudits(pump.getUuid());

		settle(w, NOT_YET);
		recheck.afterReconcile(w.release());

		assertEquals(ReleaseInventory.NOT_IN_INVENTORY, record(pump.getUuid()).getUploadReleaseInventory(), "F4");
		assertEquals(pumpRevision, recordRevision(pump.getUuid()), "the stamp writes no revision (REQ-318)");
		assertEquals(pumpAudits, recordAudits(pump.getUuid()), "the stamp writes no audit row");
		assertNull(record(superseded.getUuid()).getUploadReleaseInventory(), "F7: a SUPERSEDED record is not stamped");
		SafetyContextProposalData gone = reread(tls);
		assertEquals(ProposalStatus.PENDING, gone.getStatus());
		assertEquals(MatchStatus.UNMATCHED, gone.getMatchStatus(), "F1");
		assertNull(gone.getSbomComponentUuid());
		assertTrue(gone.getNotes().contains(Note.NOT_IN_RELEASE_INVENTORY));
		assertEquals(NOT_IN_SBOM_AFTER, gone.getStatusReason());
		assertEquals(GateRule.THIRD_PARTY_STAGE, gone.getGateRule(), "the gate rule is kept");
		assertThrows(RelizaException.class, () -> safetyContextService.accept(tls.getUuid(), null, "ok", WU),
			"accept now asks for a component");

		settle(w, PUMP, TLS);
		recheck.afterReconcile(w.release());

		assertEquals(ReleaseInventory.IN_INVENTORY, record(pump.getUuid()).getUploadReleaseInventory(), "F5");
		assertEquals(pumpRevision, recordRevision(pump.getUuid()));
		assertNull(record(superseded.getUuid()).getUploadReleaseInventory(), "F7");
		SafetyContextProposalData back = reread(tls);
		assertEquals(MatchStatus.MATCHED, back.getMatchStatus(), "F2");
		assertEquals(componentOf(w, TLS), back.getSbomComponentUuid());
		assertFalse(back.getNotes().contains(Note.NOT_IN_RELEASE_INVENTORY), "the note is removed");
		assertNull(back.getStatusReason(), "the reason is cleared");
		assertEquals(GateRule.THIRD_PARTY_STAGE, back.getGateRule());
	}

	/**
	 * i18 (b): a release whose only safety row is a PENDING MATCHED proposal (no record, nothing
	 * waiting): REQ-303's filter lets it through and the flag runs.
	 */
	@Test
	void i18b_aReleaseWithOnlyAPendingProposalIsFlagged() throws Exception {
		World w = world(newOrg());
		settle(w, PUMP, TLS);
		upload(w, fawUser(w), doc(tlsAt("SIL 2")), AnalysisScope.COMPONENT, null, null, UUID.randomUUID());
		SafetyContextProposalData tls = rowOf(w, TLS);
		assertEquals(MatchStatus.MATCHED, tls.getMatchStatus());
		assertTrue(active(w).isEmpty());

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextProposalData after = reread(tls);
		assertEquals(MatchStatus.UNMATCHED, after.getMatchStatus());
		assertTrue(after.getNotes().contains(Note.NOT_IN_RELEASE_INVENTORY));
	}

	/** i19 (threat 7): 1,201 ACTIVE records uploaded on R, none in the new inventory: keyset paging stamps all. */
	@Test
	void i19_flagPagesReachEveryRecordPast500() throws Exception {
		World w = world(newOrg());
		settle(w, PUMP);
		List<SafetyContextRecord> entities = new ArrayList<>();
		for (int i = 0; i < 1201; i++) entities.add(entity(seededRecord(w, "asset-" + i)));
		List<UUID> ids = recordRepository.saveAll(entities).stream().map(SafetyContextRecord::getUuid).toList();

		settle(w, TLS);
		recheck.afterReconcile(w.release());

		long stamped = recordRepository.findAllById(ids).stream().map(SafetyContextRecordData::dataFromRecord)
			.filter(r -> r.getUploadReleaseInventory() == ReleaseInventory.NOT_IN_INVENTORY).count();
		assertEquals(1201, stamped, "every page was reached");
	}

	private SafetyContextRecordData seededRecord(World w, String asset) {
		SafetyContextRecordData d = new SafetyContextRecordData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(w.org());
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(w.component().getUuid());
		d.setComponentPurl(PUMP);
		d.setSchemeKey(IEC_62304);
		d.setBlueprintRefId("bp-1");
		d.setAssetRefId(asset);
		d.setLevelRaw("class-c");
		d.setLevelNormalized("Class C");
		d.setLevelRank(2);
		d.setLevelNote(LevelNote.OK);
		d.setIssuerClassEffective(IssuerClass.SELF);
		d.setGateRule(GateRule.SELF_AUTO);
		d.setMatchStatus(MatchStatus.MATCHED);
		d.setSbomComponentUuid(componentOf(w, PUMP));
		d.setReleaseUuid(w.release());
		d.setReleaseComponent(w.component().getUuid());
		d.setSourceAssertionHash("assertion-" + UUID.randomUUID());
		d.setSourceDocumentHash("doc-i19");
		d.setStatus(RecordStatus.ACTIVE);
		d.setProposalUuid(UUID.randomUUID());
		d.setAcceptedVia(AcceptedVia.AUTO_SELF);
		d.setAcceptedAt(Instant.now());
		return d;
	}

	private static SafetyContextRecord entity(SafetyContextRecordData d) {
		SafetyContextRecord e = new SafetyContextRecord();
		e.setUuid(d.getUuid());
		e.setRecordData(d.toRecordData());
		return e;
	}
}
