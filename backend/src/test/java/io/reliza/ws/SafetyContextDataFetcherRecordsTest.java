/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.GetComponentService;

/**
 * SAFE-2 GraphQL: the release view's new fields with their types (g4), and comparedRecordUuid
 * returned only to a caller who may read the compared record (REQ-212, g5). SAFE-4 g7: the release
 * view of a non-product release (REQ-402, REQ-407). Real organization,
 * component, releases and users; the release inventory is mocked (fixture in the base class).
 */
class SafetyContextDataFetcherRecordsTest extends SafetyContextDataFetcherTestBase {

	private static final String RECORDS = "query($o: ID!, $r: ID!) { getSafetyContextRecordsByRelease(org: $o, release: $r) "
		+ "{ uuid componentPurl comparedRecordUuid comparedWith levelChange overridesScope overridesLevel overridesRecordUuid "
		+ "carried shownForPurl componentMostConservative } }";
	private static final String PROPOSALS = "query($o: ID!, $r: ID!) { getSafetyContextProposalsByRelease(org: $o, release: $r) "
		+ "{ uuid comparedRecordUuid comparedWith levelChange } }";

	@Autowired GetComponentService getComponentService;

	@Test
	@SuppressWarnings("unchecked")
	void g7bReleaseViewOfAnUnknownReleaseNullsTheNewCounts() throws Exception {
		UserData admin = user(PermissionScope.ORGANIZATION, org.getUuid());
		ReflectionTestUtils.setField(admin, "globalAdmin", true);
		Map<String, Object> view = (Map<String, Object>) ((Map<String, Object>) as(admin,
			"query($o: ID!, $r: ID!) { getSafetyContextReleaseView(org: $o, release: $r) { release "
			+ "inventoryComponentCount undeclaredComponentCount selfComponentCount selfUndeclaredComponentCount "
			+ "releaseCreatedAt } }",
			Map.of("o", org.getUuid().toString(), "r", UUID.randomUUID().toString())).getData())
			.get("getSafetyContextReleaseView");
		assertNull(view.get("inventoryComponentCount"));
		assertNull(view.get("undeclaredComponentCount"));
		assertNull(view.get("selfComponentCount"), "SAFE-69 REQ-6902");
		assertNull(view.get("selfUndeclaredComponentCount"), "SAFE-69 REQ-6902");
		assertNull(view.get("releaseCreatedAt"));
	}

	@Test
	@SuppressWarnings("unchecked")
	void g7ReleaseViewOfANonProductReleaseIsItsRecordsWithTheReleaseNamed() throws Exception {
		record(AnalysisScope.COMPONENT, component, r1, PUMP_NEXT, "a1", "Class C", 2, null, null);
		record(AnalysisScope.COMPONENT, component, r1, TLS, "a3", "Class A", 0, null, null);
		UserData reader = user(PermissionScope.ORGANIZATION, org.getUuid());
		String fields = "{ uuid carried shownForPurl overridesRecordUuid appliesToRelease appliesToReleaseVersion "
			+ "appliesToComponent appliesToComponentName appliesToReleaseArchived }";
		Map<String, Object> view = (Map<String, Object>) ((Map<String, Object>) as(reader,
			"query($o: ID!, $r: ID!) { getSafetyContextReleaseView(org: $o, release: $r) { release productView totalRows "
			+ "complete incompleteReasons constituentReleaseCount summary { schemeKey level releaseCount recordCount } rows "
			+ fields + " } }").getData()).get("getSafetyContextReleaseView");
		List<Map<String, Object>> records = rows(as(reader, "query($o: ID!, $r: ID!) { getSafetyContextRecordsByRelease("
			+ "org: $o, release: $r) " + fields + " }"), "getSafetyContextRecordsByRelease");
		assertEquals(Boolean.FALSE, view.get("productView"));
		assertEquals(r2.toString(), view.get("release"));
		assertEquals(records, view.get("rows"));
		assertEquals(2, records.size(), "one exact row and one carried");
		assertEquals(List.of(Boolean.FALSE, Boolean.TRUE), records.stream().map(m -> m.get("carried")).toList());
		assertEquals(2, view.get("totalRows"));
		assertEquals(1, view.get("constituentReleaseCount"));
		assertEquals(Boolean.TRUE, view.get("complete"));
		String name = getComponentService.getComponentData(component).orElseThrow().getName();
		for (Map<String, Object> row : records) {
			assertEquals(r2.toString(), row.get("appliesToRelease"));
			assertEquals("1.0.1", row.get("appliesToReleaseVersion"));
			assertEquals(component.toString(), row.get("appliesToComponent"));
			assertEquals(name, row.get("appliesToComponentName"));
			assertEquals(Boolean.FALSE, row.get("appliesToReleaseArchived"));
		}
		List<Map<String, Object>> summary = (List<Map<String, Object>>) view.get("summary");
		assertEquals(1, summary.size());
		assertEquals("IEC-62304", summary.get(0).get("schemeKey"));
		assertEquals("Class C", summary.get(0).get("level"));
		assertEquals(1, summary.get(0).get("releaseCount"));
	}

	@Test
	void releaseViewFieldsAndComparedRecordPerCaller() throws Exception {
		SafetyContextRecordData onR1 = record(AnalysisScope.RELEASE, r1, r1, PUMP, "a1", "Class C", 2, null, null);
		SafetyContextRecordData compB = record(AnalysisScope.COMPONENT, component, r1, PUMP_NEXT, "a1", "Class B", 1, null, null);
		SafetyContextRecordData onR2 = record(AnalysisScope.RELEASE, r2, r2, PUMP_NEXT, "a1", "Class C", 2,
			onR1.getUuid(), ComparedWith.LATEST_FOR_PACKAGE);
		SafetyContextRecordData randomCompared = record(AnalysisScope.RELEASE, r2, r2, PUMP_NEXT, "a2", "Class A", 0,
			UUID.randomUUID(), ComparedWith.SHOWN_ON_RELEASE);
		SafetyContextRecordData tlsOld = record(AnalysisScope.COMPONENT, component, r1, TLS, "a3", "Class B", 1,
			compB.getUuid(), ComparedWith.CARRIED_ON_RELEASE);
		SafetyContextProposalData proposal = fill(new SafetyContextProposalData(), AnalysisScope.RELEASE, r2, r2, PUMP_NEXT,
			"a4", "Class A", 0);
		proposal.setLineageKey("lineage-" + UUID.randomUUID());
		proposal.setStatus(ProposalStatus.PENDING);
		proposal.setComparedRecordUuid(onR1.getUuid());
		proposal.setComparedWith(ComparedWith.LATEST_ON_CHAIN);
		proposal.setLevelChange(LevelChange.DOWNGRADE);
		safetyContextService.saveProposal(proposal, WU);

		UserData releaseReader = user(PermissionScope.RELEASE, r2);
		UserData orgReader = user(PermissionScope.ORGANIZATION, org.getUuid());

		List<Map<String, Object>> narrow = rows(as(releaseReader, RECORDS), "getSafetyContextRecordsByRelease");
		Map<String, Object> exact = byUuid(narrow, onR2.getUuid(), false);
		assertNull(exact.get("comparedRecordUuid"), "R2's reader may not learn R1's record uuid");
		assertEquals("LATEST_FOR_PACKAGE", exact.get("comparedWith"));
		assertEquals("UPGRADE", exact.get("levelChange"));
		assertEquals("COMPONENT", exact.get("overridesScope"));
		assertEquals("Class B", exact.get("overridesLevel"));
		assertEquals(compB.getUuid().toString(), exact.get("overridesRecordUuid"));
		assertEquals(Boolean.FALSE, exact.get("carried"));
		Map<String, Object> carried = byUuid(narrow, tlsOld.getUuid(), true);
		assertEquals(TLS_NEXT, carried.get("shownForPurl"));
		assertEquals(Boolean.FALSE, carried.get("componentMostConservative"));
		assertEquals("CARRIED_ON_RELEASE", carried.get("comparedWith"));
		assertEquals("SHOWN_ON_RELEASE", byUuid(narrow, randomCompared.getUuid(), false).get("comparedWith"));
		assertNull(byUuid(narrow, randomCompared.getUuid(), false).get("comparedRecordUuid"));
		Map<String, Object> narrowProposal = byUuid(rows(as(releaseReader, PROPOSALS), "getSafetyContextProposalsByRelease"),
			proposal.getUuid(), null);
		assertNull(narrowProposal.get("comparedRecordUuid"));
		assertEquals("LATEST_ON_CHAIN", narrowProposal.get("comparedWith"));
		assertEquals("DOWNGRADE", narrowProposal.get("levelChange"));

		List<Map<String, Object>> wide = rows(as(orgReader, RECORDS), "getSafetyContextRecordsByRelease");
		assertEquals(onR1.getUuid().toString(), byUuid(wide, onR2.getUuid(), false).get("comparedRecordUuid"));
		assertEquals(compB.getUuid().toString(), byUuid(wide, tlsOld.getUuid(), true).get("comparedRecordUuid"));
		assertNull(byUuid(wide, randomCompared.getUuid(), false).get("comparedRecordUuid"), "a missing record gives null");
		assertEquals(onR1.getUuid().toString(), byUuid(rows(as(orgReader, PROPOSALS), "getSafetyContextProposalsByRelease"),
			proposal.getUuid(), null).get("comparedRecordUuid"));
	}

	/** SAFE-3 REQ-314 (g4): uploadReleaseInventory is the enum on a record, null when unset and on a proposal. */
	@Test
	void uploadReleaseInventoryIsServedOnRecordsOnly() throws Exception {
		SafetyContextRecordData flagged = record(AnalysisScope.COMPONENT, component, r1, PUMP_NEXT, "f1", "Class C", 2,
			null, null);
		flagged.setUploadReleaseInventory(ReleaseInventory.NOT_IN_INVENTORY);
		safetyContextService.saveRecord(flagged, WU);
		SafetyContextRecordData unchecked = record(AnalysisScope.RELEASE, r2, r2, TLS_NEXT, "f2", "Class B", 1, null, null);
		SafetyContextProposalData proposal = fill(new SafetyContextProposalData(), AnalysisScope.RELEASE, r2, r2, PUMP_NEXT,
			"f3", "Class A", 0);
		proposal.setLineageKey("lineage-" + UUID.randomUUID());
		proposal.setStatus(ProposalStatus.PENDING);
		safetyContextService.saveProposal(proposal, WU);
		UserData orgReader = user(PermissionScope.ORGANIZATION, org.getUuid());

		List<Map<String, Object>> recs = rows(as(orgReader, "query($o: ID!, $r: ID!) { getSafetyContextRecordsByRelease("
			+ "org: $o, release: $r) { uuid carried uploadReleaseInventory } }"), "getSafetyContextRecordsByRelease");
		assertEquals("NOT_IN_INVENTORY", byUuid(recs, flagged.getUuid(), false).get("uploadReleaseInventory"));
		assertNull(byUuid(recs, unchecked.getUuid(), false).get("uploadReleaseInventory"));
		List<Map<String, Object>> props = rows(as(orgReader, "query($o: ID!, $r: ID!) { getSafetyContextProposalsByRelease("
			+ "org: $o, release: $r) { uuid uploadReleaseInventory } }"), "getSafetyContextProposalsByRelease");
		assertNull(byUuid(props, proposal.getUuid(), null).get("uploadReleaseInventory"));
	}
}
