/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.dto.SafetyContextRedaction;

/**
 * SAFE-4 SC7 (REQ-409, tests g1-g6): a safety entry withholds its source-release fields from a caller
 * who may not read the release the level was uploaded on (RESOURCE READ on it; org-wide when it is
 * gone) and keeps the level; the readability is computed once per distinct source release per
 * response. Real organization, releases, users and grants; r2's inventory is mocked.
 */
class SafetyContextDataFetcherRedactionTest extends SafetyContextDataFetcherTestBase {

	/** Every SOURCE_FIELD plus the kept fields the asserts read. */
	private static final String FIELDS = "uuid kind scope scopeUuid componentPurl schemeKey levelRaw levelNormalized "
		+ "levelRank levelNote sourceRedacted " + String.join(" ", SafetyContextRedaction.SOURCE_FIELDS);
	private static final String RECORDS = "query($o: ID!, $r: ID!) { getSafetyContextRecordsByRelease(org: $o, release: $r) "
		+ "{ " + FIELDS + " } }";
	private static final String PROPOSALS = "query($o: ID!, $r: ID!) { getSafetyContextProposalsByRelease(org: $o, release: $r) "
		+ "{ " + FIELDS + " } }";
	private static final String INBOX = "query($o: ID!) { getSafetyContextProposals(org: $o, status: PENDING, limit: 500) "
		+ "{ " + FIELDS + " } }";
	private static final String BY_COMPONENT = "query($o: ID!, $c: ID!) { getSafetyContextRecordsByComponent(org: $o, "
		+ "component: $c, limit: 500) { " + FIELDS + " } }";

	private static final List<PermissionFunction> FAR = List.of(PermissionFunction.RESOURCE,
		PermissionFunction.FINDING_ANALYSIS_READ);

	/**
	 * A COMPONENT-scope Class B record for PUMP_NEXT (in r2's inventory) uploaded on {@code source},
	 * accepted MANUAL by {@code acceptor} with every source field set.
	 */
	private SafetyContextRecordData fullRecord(UUID source, User acceptor, String asset) {
		SafetyContextRecordData d = fill(new SafetyContextRecordData(), AnalysisScope.COMPONENT, component, source,
			PUMP_NEXT, asset, "Class B", 1);
		d.setAcceptedVia(AcceptedVia.MANUAL);
		d.setAcceptedAt(Instant.now());
		d.setAcceptedBy(acceptor.getUuid());
		d.setAcceptComment("checked against the design file");
		d.setUploadedBy(acceptor.getUuid());
		d.setOverrideActor(acceptor.getUuid());
		d.setIssuerOverride(IssuerClass.VENDOR);
		d.setSourceArtifact(UUID.randomUUID());
		d.setDocSerialNumber("urn:uuid:" + UUID.randomUUID());
		d.setDocVersion(3);
		d.setSourceDocumentHash("doc-" + UUID.randomUUID());
		d.setProposalUuid(UUID.randomUUID());
		d.setLevelChange(LevelChange.NEW);
		d.setUploadReleaseInventory(ReleaseInventory.NOT_IN_INVENTORY);
		return safetyContextService.saveRecord(d, WU);
	}

	private static void assertRedacted(Map<String, Object> row) {
		assertEquals(Boolean.TRUE, row.get("sourceRedacted"), row.toString());
		for (String f : SafetyContextRedaction.SOURCE_FIELDS) {
			assertNull(row.get(f), f + " must be withheld: " + row);
		}
		assertEquals("Class B", row.get("levelRaw"));
		assertEquals("Class B", row.get("levelNormalized"));
		assertEquals(1, row.get("levelRank"));
		assertEquals("IEC-62304", row.get("schemeKey"));
		assertNotNull(row.get("scope"));
	}

	/** g1: a release reader of r2 gets the record uploaded on r1 redacted; an org reader gets it in full. */
	@Test
	void recordFromAnUnreadableReleaseIsRedactedForTheReleaseReaderAndFullForTheOrgReader() throws Exception {
		User acceptor = member();
		String acceptorName = reload(acceptor).getName();
		SafetyContextRecordData rec = fullRecord(r1, acceptor, "g1");

		Map<String, Object> narrow = byUuid(rows(as(user(PermissionScope.RELEASE, r2), RECORDS),
			"getSafetyContextRecordsByRelease"), rec.getUuid(), null);
		assertRedacted(narrow);
		assertEquals("COMPONENT", narrow.get("scope"));
		assertEquals(component.toString(), narrow.get("scopeUuid"));
		assertEquals(PUMP_NEXT, narrow.get("componentPurl"));

		Map<String, Object> wide = byUuid(rows(as(user(PermissionScope.ORGANIZATION, org.getUuid()), RECORDS),
			"getSafetyContextRecordsByRelease"), rec.getUuid(), null);
		assertEquals(Boolean.FALSE, wide.get("sourceRedacted"));
		assertEquals(r1.toString(), wide.get("releaseUuid"));
		assertEquals("1.0.0", wide.get("sourceReleaseVersion"));
		assertEquals(acceptorName, wide.get("acceptedByName"));
		assertEquals(acceptorName, wide.get("overrideActorName"));
		assertEquals(acceptor.getUuid().toString(), wide.get("acceptedBy"));
		assertEquals(acceptor.getUuid().toString(), wide.get("uploadedBy"));
		assertEquals("checked against the design file", wide.get("acceptComment"));
		assertEquals(rec.getDocSerialNumber(), wide.get("docSerialNumber"));
		assertEquals(3, wide.get("docVersion"));
		assertEquals(rec.getSourceDocumentHash(), wide.get("sourceDocumentHash"));
		assertEquals(rec.getSourceAssertionHash(), wide.get("sourceAssertionHash"));
		assertEquals(rec.getProposalUuid().toString(), wide.get("proposalUuid"));
		assertEquals(rec.getSourceArtifact().toString(), wide.get("sourceArtifact"));
		assertEquals(Boolean.TRUE, wide.get("sourceDeleted"), "an artifact uuid with no row reads as deleted");
		// SAFE-3 F-14: the upload release's inventory flag is a source field, shown only to a reader of it
		assertEquals("NOT_IN_INVENTORY", wide.get("uploadReleaseInventory"));
		assertNull(narrow.get("uploadReleaseInventory"));
	}

	/** g2: RESOURCE READ on the source release suffices, without FINDING_ANALYSIS_READ there. */
	@Test
	void resourceReadOnTheSourceReleaseShowsTheFullRow() throws Exception {
		SafetyContextRecordData rec = fullRecord(r1, member(), "g2");
		User u = member();
		grant(u, PermissionScope.RELEASE, r2, FAR);
		grant(u, PermissionScope.RELEASE, r1, List.of(PermissionFunction.RESOURCE));
		Map<String, Object> row = byUuid(rows(as(reload(u), RECORDS), "getSafetyContextRecordsByRelease"),
			rec.getUuid(), null);
		assertEquals(Boolean.FALSE, row.get("sourceRedacted"));
		assertEquals(r1.toString(), row.get("releaseUuid"));
		assertEquals("1.0.0", row.get("sourceReleaseVersion"));
		assertEquals(rec.getDocSerialNumber(), row.get("docSerialNumber"));
	}

	/** g3: a source release that no longer exists is readable only org-wide. */
	@Test
	void deletedSourceReleaseIsReadableOnlyOrgWide() throws Exception {
		UUID gone = UUID.randomUUID();
		SafetyContextRecordData rec = fullRecord(gone, member(), "g3");

		Map<String, Object> wide = byUuid(rows(as(user(PermissionScope.ORGANIZATION, org.getUuid()), RECORDS),
			"getSafetyContextRecordsByRelease"), rec.getUuid(), null);
		assertEquals(Boolean.FALSE, wide.get("sourceRedacted"));
		assertEquals(gone.toString(), wide.get("releaseUuid"));
		assertNull(wide.get("sourceReleaseVersion"));
		assertEquals(rec.getDocSerialNumber(), wide.get("docSerialNumber"));

		assertRedacted(byUuid(rows(as(user(PermissionScope.RELEASE, r2), RECORDS), "getSafetyContextRecordsByRelease"),
			rec.getUuid(), null));
	}

	/**
	 * g4 (AC3 last sentence): a wide-scope proposal uploaded on r2, read by r2's release reader through
	 * the proposals of r2, keeps every field: its source is r2, which the gate's grant covers.
	 */
	@Test
	void wideScopeProposalOfTheViewedReleaseKeepsItsSourceFields() throws Exception {
		User uploader = member();
		SafetyContextProposalData p = fill(new SafetyContextProposalData(), AnalysisScope.ORG, org.getUuid(), r2,
			PUMP_NEXT, "g4", "Class B", 1);
		p.setLineageKey("lineage-" + UUID.randomUUID());
		p.setStatus(ProposalStatus.PENDING);
		p.setUploadedBy(uploader.getUuid());
		p.setDocSerialNumber("urn:uuid:" + UUID.randomUUID());
		safetyContextService.saveProposal(p, WU);

		Map<String, Object> row = byUuid(rows(as(user(PermissionScope.RELEASE, r2), PROPOSALS),
			"getSafetyContextProposalsByRelease"), p.getUuid(), null);
		assertEquals(Boolean.FALSE, row.get("sourceRedacted"));
		assertEquals(r2.toString(), row.get("releaseUuid"));
		assertEquals("1.0.1", row.get("sourceReleaseVersion"));
		assertEquals(uploader.getUuid().toString(), row.get("uploadedBy"));
		assertEquals(p.getLineageKey(), row.get("lineageKey"));
		assertEquals(p.getDocSerialNumber(), row.get("docSerialNumber"));
	}

	/** g5: the component records for a component reader, and the org inbox for an org reader, are full. */
	@Test
	void componentRecordsAndOrgInboxAreFullForTheirReaders() throws Exception {
		SafetyContextRecordData rec = fullRecord(r1, member(), "g5");
		Map<String, Object> byComponent = byUuid(rows(as(user(PermissionScope.COMPONENT, component), BY_COMPONENT,
			Map.of("o", org.getUuid().toString(), "c", component.toString())), "getSafetyContextRecordsByComponent"),
			rec.getUuid(), null);
		assertEquals(Boolean.FALSE, byComponent.get("sourceRedacted"));
		assertEquals(r1.toString(), byComponent.get("releaseUuid"));
		assertEquals("1.0.0", byComponent.get("sourceReleaseVersion"));
		assertEquals(rec.getDocSerialNumber(), byComponent.get("docSerialNumber"));

		SafetyContextProposalData p = fill(new SafetyContextProposalData(), AnalysisScope.COMPONENT, component, r1,
			PUMP_NEXT, "g5p", "Class B", 1);
		p.setLineageKey("lineage-" + UUID.randomUUID());
		p.setStatus(ProposalStatus.PENDING);
		p.setUploadedBy(member().getUuid());
		safetyContextService.saveProposal(p, WU);
		Map<String, Object> inbox = byUuid(rows(as(user(PermissionScope.ORGANIZATION, org.getUuid()), INBOX,
			Map.of("o", org.getUuid().toString())), "getSafetyContextProposals"), p.getUuid(), null);
		assertEquals(Boolean.FALSE, inbox.get("sourceRedacted"));
		assertEquals(r1.toString(), inbox.get("releaseUuid"));
		assertEquals("1.0.0", inbox.get("sourceReleaseVersion"));
		assertEquals(p.getLineageKey(), inbox.get("lineageKey"));
		assertEquals(p.getUploadedBy().toString(), inbox.get("uploadedBy"));
	}

	/** g6: 30 rows from one source release cost one release read for the response. */
	@Test
	void sourceReleaseIsReadOncePerResponse() throws Exception {
		User acceptor = member();
		for (int i = 0; i < 30; i++) {
			fullRecord(r1, acceptor, "g6-" + i);
		}
		UserData reader = user(PermissionScope.RELEASE, r2);
		clearInvocations(sharedReleaseService);
		List<Map<String, Object>> rows = rows(as(reader, RECORDS), "getSafetyContextRecordsByRelease");
		assertEquals(30, rows.size());
		assertTrue(rows.stream().allMatch(r -> Boolean.TRUE.equals(r.get("sourceRedacted"))), rows.toString());
		verify(sharedReleaseService, times(1)).getReleaseDataLight(r1, org.getUuid());
	}
}
