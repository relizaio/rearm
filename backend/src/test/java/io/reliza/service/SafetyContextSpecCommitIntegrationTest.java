/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.cdx.v20.Cdx20DocumentReader;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.SafetyContextEntryWebDto;

/**
 * SAFE-55: after a CycloneDX 2.0-dev pin bump, new proposals record the new pin as specCommit,
 * while rows stored under the old pin keep it on every read and through an identical re-import,
 * which re-stages nothing. A row "imported before the bump" is simulated by importing and then
 * setting its stored specCommit to the old pin (test setup only).
 */
class SafetyContextSpecCommitIntegrationTest extends SafetyContextImportTestBase {

	private static final String PIN = Cdx20DocumentReader.CDX_2_0_DEV_PINNED_COMMIT;
	private static final String OLD = "ea8c3605829d1da13339a0790b6da73548e42a6b";

	private SafetyContextRecordData activeFor(String purl) {
		return active().stream().filter(r -> purl.equals(r.getComponentPurl())).findFirst().orElseThrow();
	}

	private List<SafetyContextProposalData> pendingFor(String purl) {
		return pending().stream().filter(p -> org.equals(p.getOrg()) && purl.equals(p.getComponentPurl())).toList();
	}

	/** Imports {@code twoAssets("class-c")} (auto-accepts both) and sets both ACTIVE records' specCommit to OLD. */
	private List<SafetyContextRecordData> seedOldRecords() throws Exception {
		ImportSummary s = upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		assertEquals(2, s.getProposalsAutoAccepted());
		List<SafetyContextRecordData> records = active();
		assertEquals(2, records.size());
		for (SafetyContextRecordData r : records) {
			r.setSpecCommit(OLD);
			service.saveRecord(r, uploader);
		}
		return active();
	}

	/** i1: an import stamps the current pin on the records it creates. */
	@Test
	void importStampsThePin() throws Exception {
		ImportSummary s = upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		assertEquals(2, s.getProposalsAutoAccepted());
		List<SafetyContextRecordData> records = active();
		assertEquals(2, records.size());
		for (SafetyContextRecordData r : records) assertEquals(PIN, r.getSpecCommit(), r.getComponentPurl());
	}

	/** i2: records stored under the old pin keep it through reads and an identical re-import. */
	@Test
	void oldRecordKeepsItsCommitThroughAnIdenticalReimport() throws Exception {
		List<SafetyContextRecordData> before = seedOldRecords();
		Set<UUID> uuids = before.stream().map(SafetyContextRecordData::getUuid).collect(Collectors.toSet());

		ImportSummary again = upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		assertEquals(2, again.getStatementsUnchanged());
		assertEquals(0, again.getProposalsCreated());
		assertEquals(0, again.getProposalsAutoAccepted());

		for (UUID uuid : uuids) {
			SafetyContextRecordData r = service.getRecord(uuid).orElseThrow();
			assertEquals(uuid, r.getUuid());
			assertEquals(RecordStatus.ACTIVE, r.getStatus());
			assertEquals(OLD, r.getSpecCommit());
			assertEquals(OLD, SafetyContextEntryWebDto.fromRecord(r).getSpecCommit());
		}
		assertEquals(uuids, active().stream().map(SafetyContextRecordData::getUuid).collect(Collectors.toSet()));
		assertTrue(pendingFor(PUMP).isEmpty());
		assertTrue(pendingFor(TLS).isEmpty());
	}

	/**
	 * i3: a changed statement stages a proposal stamped with the new pin and leaves the old rows. The
	 * pump goes from class C to class B under IEC 62304, a DOWNGRADE, which always stages.
	 */
	@Test
	void changedStatementStampsThePinAndLeavesTheOldRow() throws Exception {
		seedOldRecords();
		UUID oldPump = activeFor(PUMP).getUuid();
		UUID oldTls = activeFor(TLS).getUuid();

		ImportSummary s = upload(twoAssets("class-b"), ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getProposalsCreated());
		assertEquals(1, s.getStatementsUnchanged());

		List<SafetyContextProposalData> pumpPending = pendingFor(PUMP);
		assertEquals(1, pumpPending.size());
		SafetyContextProposalData proposal = pumpPending.get(0);
		assertEquals(ProposalStatus.PENDING, proposal.getStatus());
		assertEquals(LevelChange.DOWNGRADE, proposal.getLevelChange());
		assertEquals(PIN, proposal.getSpecCommit());
		assertEquals(PIN, SafetyContextEntryWebDto.fromProposal(proposal).getSpecCommit());

		SafetyContextRecordData pump = service.getRecord(oldPump).orElseThrow();
		assertEquals(RecordStatus.ACTIVE, pump.getStatus());
		assertEquals(OLD, pump.getSpecCommit());
		SafetyContextRecordData tls = service.getRecord(oldTls).orElseThrow();
		assertEquals(RecordStatus.ACTIVE, tls.getStatus());
		assertEquals(OLD, tls.getSpecCommit());
		assertEquals(oldTls, activeFor(TLS).getUuid());
		assertTrue(pendingFor(TLS).isEmpty());
	}

	/** i4: PENDING proposals staged under the old pin are not re-staged by the same STAGE upload. */
	@Test
	void oldPendingProposalIsNotRestaged() throws Exception {
		ImportSummary staged = upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE, null, ImportMode.STAGE, uploader);
		assertEquals(2, staged.getProposalsCreated());
		List<SafetyContextProposalData> before = pending().stream().filter(p -> org.equals(p.getOrg())).toList();
		assertEquals(2, before.size());
		for (SafetyContextProposalData p : before) {
			p.setSpecCommit(OLD);
			service.saveProposal(p, uploader);
		}
		Set<UUID> uuids = before.stream().map(SafetyContextProposalData::getUuid).collect(Collectors.toSet());

		ImportSummary again = upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE, null, ImportMode.STAGE, uploader);
		assertEquals(2, again.getStatementsUnchanged());
		assertEquals(0, again.getProposalsCreated());
		assertEquals(0, again.getProposalsAutoAccepted());

		List<SafetyContextProposalData> after = pending().stream().filter(p -> org.equals(p.getOrg())).toList();
		assertEquals(uuids, after.stream().map(SafetyContextProposalData::getUuid).collect(Collectors.toSet()));
		for (SafetyContextProposalData p : after) {
			assertEquals(OLD, p.getSpecCommit());
			assertEquals(OLD, service.getProposal(p.getUuid()).orElseThrow().getSpecCommit());
		}
	}
}
