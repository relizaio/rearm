/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.AwarenessSource;
import io.reliza.model.ImportMode;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.UserData;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportCurrent;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRow;
import io.reliza.service.ImportAuthority;
import io.reliza.service.ImportOrigin;

/**
 * FDAW-226 T-3 (b) through the upload path and T-5: VEX imports and the awareness date. A received statement counts at
 * ReARM's receipt (the proposal's created_date) by the issuer class the trust gate stored, never the override the
 * uploader asked for; a SELF statement counts as the organization's own, staged or demoted; a date inside the document
 * is never read; an import never moves a stored value; the import preview carries no awareness value.
 */
class VulnAnalysisAwarenessImportIntegrationTest extends ReleaseVexImportTestBase {

	private static final ZonedDateTime OCT_1 = ZonedDateTime.parse("2026-10-01T00:00:00Z");
	private static final String OCT_1_AT = "2026-10-01T00:00:00.000000Z";
	private static final ZonedDateTime SEP_15 = ZonedDateTime.parse("2026-09-15T00:00:00Z");
	private static final String SEP_15_AT = "2026-09-15T00:00:00.000000Z";

	@Autowired private JdbcTemplate jdbc;

	private static VulnerabilityDto attributed(String purl, String id, ZonedDateTime at) {
		return new VulnerabilityDto(purl, id, VulnerabilitySeverity.HIGH, Set.of(), new LinkedHashSet<>(), Set.of(),
				null, null, at, null, null, null, null, null, null);
	}

	/** The import as the upload path runs it: the binding's class, the override asked for, the uploader's authority. */
	private UUID upload(World w, String doc, IssuerClass binding, IssuerClass override, ImportAuthority authority,
			ImportMode mode, WhoUpdated wu) throws Exception {
		UUID art = artifact(w.orgUuid(), ArtifactType.VEX, BomFormat.CYCLONEDX, false);
		ArtifactDto dto = ArtifactDto.builder().org(w.orgUuid()).type(ArtifactType.VEX).bomFormat(BomFormat.CYCLONEDX)
				.displayIdentifier("fdaw226-vex-" + UUID.randomUUID()).build();
		dto.setImportScope(AnalysisScope.RELEASE);
		dto.setImportMode(mode);
		dto.setUserIssuerClassOverride(override);
		ArtifactBelongsTo belongsTo = IssuerClass.SELF == binding ? ArtifactBelongsTo.RELEASE
				: IssuerClass.VENDOR == binding ? ArtifactBelongsTo.DELIVERABLE : ArtifactBelongsTo.AGENT_SESSION;
		importRegistry.dispatchAndRecord(art, dto, rd(w.release()), new ImportOrigin(belongsTo, binding),
				doc.getBytes(StandardCharsets.UTF_8), authority, wu);
		return art;
	}

	private UUID uploadAs(UserData user, World w, String doc, IssuerClass binding, IssuerClass override, ImportMode mode)
			throws Exception {
		return upload(w, doc, binding, override, importAuthorityService.forUser(user, w.orgUuid()), mode,
				WhoUpdated.getWhoUpdated(user));
	}

	private void received(VexStatementProposalData p, ZonedDateTime at) {
		jdbc.update("UPDATE rearm.vex_statement_proposals SET created_date = ? WHERE uuid = ?",
				Timestamp.from(at.toInstant()), p.getUuid());
	}

	private String storedIssuer(VexStatementProposalData p) {
		return jdbc.queryForObject("SELECT record_data->>'issuerClass' FROM rearm.vex_statement_proposals WHERE uuid = ?",
				String.class, p.getUuid());
	}

	/** A person records the finding EXPLOITABLE at the release (a create through the service). */
	private VulnAnalysisData personRecordsExploitable(World w, String c) throws Exception {
		return createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c, d -> {
			d.setState(AnalysisState.EXPLOITABLE);
			d.setDetails("Reachable");
			d.setResponses(List.of(AnalysisResponse.UPDATE));
		});
	}

	private VulnAnalysisData updateExploitable(VulnAnalysisData v) throws Exception {
		return vulnAnalysisService.updateAnalysisState(v.getUuid(), AnalysisState.EXPLOITABLE, null, "Reachable", null,
				null, List.of(AnalysisResponse.UPDATE), null, null, WU);
	}

	private String withFirstIssued(String doc) {
		return doc.replace("\"analysis\":{\"state\":\"exploitable\"",
				"\"analysis\":{\"firstIssued\":\"2020-01-01T00:00:00Z\",\"lastUpdated\":\"2020-01-02T00:00:00Z\","
						+ "\"state\":\"exploitable\"");
	}

	// ---- T-3 (b): the stored class decides, through the upload path ------------------------------

	@Test
	void anIgnoredSelfOverrideOfASupplierStatementStillCountsAsTheSuppliers() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		UUID art = uploadAs(componentWriter(w), w, vex(w.purl(), notAffected(c)), IssuerClass.VENDOR, IssuerClass.SELF,
				ImportMode.AUTO_ACCEPT);
		assertEquals(ImportOverrideOutcome.IGNORED, summary(art).getOverrideOutcome());
		VexStatementProposalData p = proposal(art, c);
		assertEquals("VENDOR", storedIssuer(p));
		assertEquals(IssuerClass.SELF, p.getUserIssuerClassOverride());
		received(p, SEP_15);
		VulnAnalysisData v = personRecordsExploitable(w, c);
		assertEquals(AwarenessSource.SUPPLIER_VEX_RECEIVED, v.getAwarenessSource());
		assertEquals(SEP_15_AT, v.getAwarenessAt());
	}

	@Test
	void anIgnoredVendorOverrideOfAThirdPartyStatementDoesNotCount() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		UUID art = uploadAs(componentWriter(w), w, vex(w.purl(), notAffected(c)), IssuerClass.THIRD_PARTY,
				IssuerClass.VENDOR, ImportMode.AUTO_ACCEPT);
		assertEquals(ImportOverrideOutcome.IGNORED, summary(art).getOverrideOutcome());
		VexStatementProposalData p = proposal(art, c);
		assertEquals("THIRD_PARTY", storedIssuer(p));
		assertEquals(IssuerClass.VENDOR, p.getUserIssuerClassOverride());
		received(p, SEP_15);
		VulnAnalysisData v = personRecordsExploitable(w, c);
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, v.getAwarenessSource());
		assertEquals(OCT_1_AT, v.getAwarenessAt());
	}

	@Test
	void aRaisedVendorOverrideCountsAsTheSuppliers() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		UUID art = uploadAs(orgFawUser(w), w, vex(w.purl(), notAffected(c)), IssuerClass.THIRD_PARTY,
				IssuerClass.VENDOR, ImportMode.STAGE);
		assertEquals(ImportOverrideOutcome.RAISED, summary(art).getOverrideOutcome());
		VexStatementProposalData p = proposal(art, c);
		assertEquals("VENDOR", storedIssuer(p));
		received(p, SEP_15);
		VulnAnalysisData v = personRecordsExploitable(w, c);
		assertEquals(AwarenessSource.SUPPLIER_VEX_RECEIVED, v.getAwarenessSource());
		assertEquals(SEP_15_AT, v.getAwarenessAt());
	}

	@Test
	void aLoweredThirdPartyOverrideOfASupplierStatementDoesNotCount() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		UUID art = uploadAs(componentWriter(w), w, vex(w.purl(), notAffected(c)), IssuerClass.VENDOR,
				IssuerClass.THIRD_PARTY, ImportMode.AUTO_ACCEPT);
		assertEquals(ImportOverrideOutcome.LOWERED, summary(art).getOverrideOutcome());
		VexStatementProposalData p = proposal(art, c);
		assertEquals("THIRD_PARTY", storedIssuer(p));
		received(p, SEP_15);
		VulnAnalysisData v = personRecordsExploitable(w, c);
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, v.getAwarenessSource());
		assertEquals(OCT_1_AT, v.getAwarenessAt());
	}

	// ---- T-5 -----------------------------------------------------------------------------------

	/** (a) a SELF exploitable statement with a 2020 firstIssued over a triaged record: the device's attribution. */
	@Test
	void aDocumentDateIsNeverRead() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		VulnAnalysisData triaged = createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c, d -> {});
		String doc = withFirstIssued(vex(w.purl(), exploitable(c)));
		assertTrue(doc.contains("2020-01-01"));
		UUID art = uploadAs(orgFawUser(w), w, doc, IssuerClass.SELF, null, ImportMode.AUTO_ACCEPT);
		VexStatementProposalData p = proposal(art, c);
		assertAutoAccepted(p, c);
		VulnAnalysisData v = vulnAnalysisService.getVulnAnalysisData(triaged.getUuid()).orElseThrow();
		assertEquals(AnalysisState.EXPLOITABLE, v.getAnalysisState());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, v.getAwarenessSource());
		assertEquals(OCT_1_AT, v.getAwarenessAt());
		assertFalse(v.getAwarenessAt().startsWith("2020"));
	}

	/** (b) the same statement creating the record for a finding no release carries: its own receipt. */
	@Test
	void anAutoAcceptedSelfStatementStartsTheClockAtItsReceipt() throws Exception {
		World w = world();
		String c = cve();
		UUID art = uploadAs(orgFawUser(w), w, withFirstIssued(vex(w.purl(), exploitable(c))), IssuerClass.SELF, null,
				ImportMode.AUTO_ACCEPT);
		VexStatementProposalData p = proposal(art, c);
		assertAutoAccepted(p, c);
		VulnAnalysisData v = analysisOf(p);
		assertEquals(AwarenessSource.OWN_VEX_RECEIVED, v.getAwarenessSource());
		Instant receipt = Instant.parse(v.getAwarenessAt());
		Instant created = jdbc.queryForObject("SELECT created_date FROM rearm.vex_statement_proposals WHERE uuid = ?",
				Timestamp.class, p.getUuid()).toInstant();
		assertEquals(created.toEpochMilli() / 1000, receipt.getEpochSecond(), "the proposal's created_date");
		assertFalse(receipt.isAfter(v.getAnalysisHistory().get(0).getCreatedDate().toInstant()),
				"not after the first entry");
	}

	/** (c) a staged VENDOR not_affected statement, then a person's EXPLOITABLE update: the supplier's receipt. */
	@Test
	void aStagedSupplierStatementCountsAtItsReceipt() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		VulnAnalysisData triaged = createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c, d -> {});
		UUID art = uploadAs(orgFawUser(w), w, vex(w.purl(), notAffected(c)), IssuerClass.VENDOR, null, ImportMode.STAGE);
		VexStatementProposalData p = proposal(art, c);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		received(p, SEP_15);
		VulnAnalysisData v = updateExploitable(triaged);
		assertEquals(AwarenessSource.SUPPLIER_VEX_RECEIVED, v.getAwarenessSource());
		assertEquals(SEP_15_AT, v.getAwarenessAt());
	}

	/** (d) an import over a record that already has a value leaves it unchanged. */
	@Test
	void anImportNeverMovesAStoredValue() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		VulnAnalysisData v = personRecordsExploitable(w, c);
		assertEquals(OCT_1_AT, v.getAwarenessAt());
		UserData u = orgFawUser(w);
		UUID first = uploadAs(u, w, vex(w.purl(), notAffected(c)), IssuerClass.SELF, null, ImportMode.AUTO_ACCEPT);
		acceptIfStaged(u, proposal(first, c));
		UUID second = uploadAs(u, w, vex(w.purl(), exploitable(c)), IssuerClass.SELF, null, ImportMode.AUTO_ACCEPT);
		acceptIfStaged(u, proposal(second, c));
		VulnAnalysisData fin = vulnAnalysisService.getVulnAnalysisData(v.getUuid()).orElseThrow();
		assertTrue(fin.getAnalysisHistory().size() >= 3, "both imports wrote an entry");
		assertEquals(AnalysisState.EXPLOITABLE, fin.getAnalysisState());
		assertEquals(OCT_1_AT, fin.getAwarenessAt());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, fin.getAwarenessSource());
		fin.getAnalysisHistory().forEach(e -> assertEquals(OCT_1_AT, e.getAwarenessAt()));
	}

	private void acceptIfStaged(UserData u, VexStatementProposalData p) throws Exception {
		if (ProposalStatus.ACCEPTED != p.getStatus()) acceptByHand(u, p.getUuid(), "accepted by hand");
	}

	/** (e) the import preview's row carries no awareness value. */
	@Test
	void thePreviewRowHasNoAwarenessValue() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		personRecordsExploitable(w, c);
		ReleaseVexImportPreview p = preview(importer(w), w, cdxDoc(entry(c, notAffectedAnalysis(), "high", w.purl())),
				AnalysisScope.RELEASE);
		assertEquals(1, p.rows().size());
		for (Class<?> type : List.of(ReleaseVexImportRow.class, ReleaseVexImportCurrent.class)) {
			for (RecordComponent rc : type.getRecordComponents()) {
				assertFalse(rc.getName().toLowerCase().contains("awareness"), type.getSimpleName() + "." + rc.getName());
			}
		}
		assertNotNull(p.rows().get(0).current());
	}

	/** (f) a SELF statement staged by the upload mode counts at its receipt, accepted or not. */
	@Test
	void aStagedSelfStatementStartsTheClockAtUpload() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		UserData u = orgFawUser(w);
		UUID art = uploadAs(u, w, vex(w.purl(), exploitable(c)), IssuerClass.SELF, null, ImportMode.STAGE);
		VexStatementProposalData p = proposal(art, c);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		received(p, SEP_15);
		acceptByHand(u, p.getUuid(), "accepted by hand");
		VulnAnalysisData v = analysisOf(proposalService.getProposal(p.getUuid()).orElseThrow());
		assertEquals(AnalysisState.EXPLOITABLE, v.getAnalysisState());
		assertEquals(AwarenessSource.OWN_VEX_RECEIVED, v.getAwarenessSource());
		assertEquals(SEP_15_AT, v.getAwarenessAt());

		// the same when a person sets the record EXPLOITABLE instead of accepting it
		String c2 = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1), attributed(w.purl(), c2, OCT_1));
		VulnAnalysisData triaged = createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c2, d -> {});
		UUID art2 = uploadAs(u, w, vex(w.purl(), exploitable(c2)), IssuerClass.SELF, null, ImportMode.STAGE);
		VexStatementProposalData p2 = proposal(art2, c2);
		assertEquals(ProposalStatus.PENDING, p2.getStatus());
		received(p2, SEP_15);
		VulnAnalysisData v2 = updateExploitable(triaged);
		assertEquals(AwarenessSource.OWN_VEX_RECEIVED, v2.getAwarenessSource());
		assertEquals(SEP_15_AT, v2.getAwarenessAt());
	}

	/** (g) a SELF statement demoted by a same-scope conflict counts at its receipt once accepted. */
	@Test
	void aDemotedSelfStatementStartsTheClockAtUpload() throws Exception {
		World w = world();
		String c = cve();
		seedFindings(w.release(), attributed(w.purl(), c, OCT_1));
		VulnAnalysisData notAffected = createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c, d -> {
			d.setState(AnalysisState.NOT_AFFECTED);
			d.setJustification(AnalysisJustification.CODE_NOT_REACHABLE);
		});
		UserData u = orgFawUser(w);
		UUID art = uploadAs(u, w, vex(w.purl(), exploitable(c)), IssuerClass.SELF, null, ImportMode.AUTO_ACCEPT);
		VexStatementProposalData p = proposal(art, c);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertTrue(null != p.getDemotionReason() && p.getDemotionReason().contains("SAME_SCOPE_CONFLICT"),
				"demotionReason " + p.getDemotionReason());
		received(p, SEP_15);
		acceptByHand(u, p.getUuid(), "accepted by hand");
		VulnAnalysisData v = vulnAnalysisService.getVulnAnalysisData(notAffected.getUuid()).orElseThrow();
		assertEquals(AnalysisState.EXPLOITABLE, v.getAnalysisState());
		assertEquals(AwarenessSource.OWN_VEX_RECEIVED, v.getAwarenessSource());
		assertEquals(SEP_15_AT, v.getAwarenessAt());
	}
}
