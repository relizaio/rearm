/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ApiKey;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.ProposalStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.model.VexStatementProposalData;
import io.reliza.repositories.VexStatementProposalRepository;
import io.reliza.repositories.VexStatementProposalRepository.VexAuthorityReportRow;
import io.reliza.service.VexImportAuthorityReportService.VexImportAuthorityReport;
import io.reliza.service.VexImportAuthorityReportService.VexImportAuthorityRow;

/**
 * SAFE-1 design 4.2 item 18 (REQ-111): the import authority report over rows a..h and two
 * out-of-scope rows. Rows "written before SAFE-1" are seeded through the repository as saveProposal
 * stored them then (no REQ-115 keys, the attribution of the named WhoUpdated); rows f and g are
 * accepted through the real accept path with the credential the real {@link ImportAuthorityService}
 * returns for the uploading key.
 */
class VexImportAuthorityReportServiceTest extends ImportAuthorityTestBase {

	@Autowired private VexImportAuthorityReportService reportService;
	@Autowired private VulnAnalysisService vulnAnalysisService;

	/** The seeded org and its rows by letter. */
	private record Seeded(World w, Map<String, UUID> rows, UserData admin, UserData cUser, UserData eUser,
			ApiKey dKey, UserData fOwner, ApiKey fKey, ApiKey gKey, UUID outOfScopeExploitable, UUID outOfScopePending) {}

	/** A new row: a PENDING proposal accepted by an import with the credential the real authority gives {@code key}. */
	private UUID acceptedByImport(World w, ApiKey key, UUID attribution) throws Exception {
		VexStatementProposalData p = pending(w.org().getUuid(), AnalysisScope.COMPONENT, w.a().getUuid(),
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE);
		ImportAuthority authority = forKey(w, key);
		assertTrue(authority.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.COMPONENT, w.a().getUuid())),
				"the uploading key holds FAW at upload time");
		proposalService.accept(p.getUuid(), null, VexProposalAcceptedVia.IMPORT, authority.credential(), api(attribution));
		return p.getUuid();
	}

	private Seeded seed() throws Exception {
		World w = world();
		UUID org = w.org().getUuid();
		UUID compA = w.a().getUuid();
		UserData admin = orgAdmin(w.org());
		UserData cUser = member(w.org(), PermissionScope.ORGANIZATION, org, PermissionType.READ_WRITE, NO_FAW);
		UserData eUser = member(w.org(), PermissionScope.COMPONENT, compA, PermissionType.READ_WRITE, NO_FAW);
		ApiKey dKey = componentKey(w.org(), w.a());
		UserData fOwner = member(w.org(), PermissionScope.COMPONENT, compA, PermissionType.READ_WRITE, FAW);
		ApiKey fKey = userKey(w.org(), fOwner, grant(PermissionScope.COMPONENT, compA, PermissionType.READ_WRITE, FAW));
		ApiKey gKey = freeform(w.org(), null, grant(PermissionScope.COMPONENT, compA, PermissionType.READ_WRITE, FAW));

		Map<String, UUID> rows = new HashMap<>();
		rows.put("a", seedOld(orgRow(org), ProposalStatus.ACCEPTED, api(admin.getUuid())));
		rows.put("b", seedOld(orgRow(org), ProposalStatus.ACCEPTED, manual(admin)));
		rows.put("c", seedOld(orgRow(org), ProposalStatus.ACCEPTED, api(cUser.getUuid())));
		rows.put("d", seedOld(componentRow(org, compA), ProposalStatus.ACCEPTED, api(dKey.getUuid())));
		rows.put("e", seedOld(componentRow(org, compA), ProposalStatus.ACCEPTED, manual(eUser)));
		rows.put("f", acceptedByImport(w, fKey, fOwner.getUuid()));
		rows.put("g", acceptedByImport(w, gKey, gKey.getUuid()));
		VexStatementProposalData h = componentRow(org, compA);
		h.setMitigationAttestation(UUID.randomUUID());
		h.setTargetVulnAnalysis(UUID.randomUUID());
		rows.put("h", seedOld(h, ProposalStatus.ACCEPTED, manual(admin)));

		UUID exploitable = seedOld(proposalData(org, AnalysisScope.COMPONENT, compA, AnalysisState.EXPLOITABLE, null),
				ProposalStatus.ACCEPTED, manual(admin));
		UUID pendingOrg = seedOld(orgRow(org), ProposalStatus.PENDING, api(admin.getUuid()));
		return new Seeded(w, rows, admin, cUser, eUser, dKey, fOwner, fKey, gKey, exploitable, pendingOrg);
	}

	private static VexStatementProposalData orgRow(UUID org) {
		return proposalData(org, AnalysisScope.ORG, org, AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_REACHABLE);
	}

	private static VexStatementProposalData componentRow(UUID org, UUID component) {
		return proposalData(org, AnalysisScope.COMPONENT, component, AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_REACHABLE);
	}

	/** The rows of the report by letter; fails on a row that is not one of {@code s}'s. */
	private static Map<String, VexImportAuthorityRow> byLetter(Seeded s, VexImportAuthorityReport report) {
		Map<UUID, String> letters = s.rows().entrySet().stream()
				.collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey));
		Map<String, VexImportAuthorityRow> out = new HashMap<>();
		for (VexImportAuthorityRow r : report.rows()) {
			String letter = letters.get(r.proposal());
			assertNotNull(letter, "unexpected row " + r);
			assertNull(out.put(letter, r), "row twice: " + letter);
		}
		return out;
	}

	private static void assertRow(VexImportAuthorityRow r, ImportPrincipal kind, UUID acceptedBy, UUID actedBy,
			VexProposalAcceptedVia via, ImportAuthorityCheck check) {
		String at = "row " + r.proposal();
		assertEquals(kind, r.acceptedByKind(), at + " acceptedByKind");
		assertEquals(acceptedBy, r.acceptedBy(), at + " acceptedBy");
		assertEquals(actedBy, r.actedBy(), at + " actedBy");
		assertEquals(via, r.acceptedVia(), at + " acceptedVia");
		assertEquals(check, r.holdsFindingAnalysisWriteNow(), at + " check");
		assertNotNull(r.acceptedAt(), at + " acceptedAt");
	}

	/** Revision and last write of every proposal of the org, and of the analyses named. */
	private Map<String, String> writeMarks(UUID org, List<UUID> analyses) {
		Map<String, String> marks = new HashMap<>();
		jdbcTemplate.query("SELECT uuid, revision, last_updated_date FROM rearm.vex_statement_proposals"
				+ " WHERE record_data->>'org' = ?", rs -> {
					marks.put("p:" + rs.getString(1), rs.getInt(2) + "@" + rs.getTimestamp(3));
				}, org.toString());
		for (UUID a : analyses) {
			marks.put("va:" + a, jdbcTemplate.queryForObject(
					"SELECT revision || '@' || last_updated_date FROM rearm.vuln_analysis WHERE uuid = ?", String.class, a));
		}
		return marks;
	}

	@Test
	void theDefaultCallListsWhatCannotBeShownToHoldFindingAnalysisWriteNow() throws Exception {
		Seeded s = seed();
		UUID org = s.w().org().getUuid();
		VexStatementProposalData g = proposalService.getProposal(s.rows().get("g")).orElseThrow();
		VexStatementProposalData f = proposalService.getProposal(s.rows().get("f")).orElseThrow();

		// before f's key is narrowed, f is held (judged on the key) and shows only with includeHeld
		Map<String, VexImportAuthorityRow> beforeNarrowing = byLetter(s, reportService.report(org, true));
		assertEquals(ImportAuthorityCheck.YES, beforeNarrowing.get("f").holdsFindingAnalysisWriteNow());
		apiKeyService.setPermissionsOnApiKey(s.fKey().getUuid(), null, List.of(grant(PermissionScope.COMPONENT,
				s.w().a().getUuid(), PermissionType.READ_WRITE, NO_FAW)), WU);

		List<UUID> analyses = List.of(g.getTargetVulnAnalysis(), f.getTargetVulnAnalysis());
		Map<String, String> before = writeMarks(org, analyses);
		VexImportAuthorityReport report = reportService.report(org, false);
		assertFalse(report.truncated());
		Map<String, VexImportAuthorityRow> rows = byLetter(s, report);
		assertEquals(Set.of("a", "c", "d", "e", "f", "h"), rows.keySet());

		UUID admin = s.admin().getUuid();
		assertRow(rows.get("a"), ImportPrincipal.USER_KEY, null, admin, VexProposalAcceptedVia.IMPORT,
				ImportAuthorityCheck.UNKNOWN);
		assertRow(rows.get("c"), ImportPrincipal.USER_KEY, null, s.cUser().getUuid(), VexProposalAcceptedVia.IMPORT,
				ImportAuthorityCheck.NO);
		assertRow(rows.get("d"), ImportPrincipal.COMPONENT_KEY, s.dKey().getUuid(), s.dKey().getUuid(),
				VexProposalAcceptedVia.IMPORT, ImportAuthorityCheck.NO);
		assertRow(rows.get("e"), ImportPrincipal.USER, s.eUser().getUuid(), s.eUser().getUuid(), null,
				ImportAuthorityCheck.NO);
		// judged on the key, not on the owner, who still holds FAW on the component
		assertRow(rows.get("f"), ImportPrincipal.USER_KEY, s.fKey().getUuid(), s.fOwner().getUuid(),
				VexProposalAcceptedVia.IMPORT, ImportAuthorityCheck.NO);
		assertTrue(importAuthorityService.forUser(reload(s.fOwner()), org)
				.holdsFindingAnalysisWrite(new ImportTarget(AnalysisScope.COMPONENT, s.w().a().getUuid())));
		assertRow(rows.get("h"), ImportPrincipal.USER, null, admin, null, ImportAuthorityCheck.UNKNOWN);

		assertEquals(AnalysisScope.ORG, rows.get("a").scope());
		assertEquals(org, rows.get("a").scopeUuid());
		assertEquals(AnalysisState.NOT_AFFECTED, rows.get("a").analysisState());
		assertNull(rows.get("a").analysisStillAsAccepted(), "no analysis written for the seeded row");
		assertEquals(f.getTargetVulnAnalysis(), rows.get("f").targetVulnAnalysis());
		assertEquals(Boolean.TRUE, rows.get("f").analysisStillAsAccepted());
		assertNotNull(rows.get("h").mitigationAttestation());

		// includeHeld adds b and g
		Map<String, VexImportAuthorityRow> all = byLetter(s, reportService.report(org, true));
		assertEquals(Set.of("a", "b", "c", "d", "e", "f", "g", "h"), all.keySet());
		assertRow(all.get("b"), ImportPrincipal.USER, admin, admin, null, ImportAuthorityCheck.YES);
		assertRow(all.get("g"), ImportPrincipal.FREEFORM_KEY, s.gKey().getUuid(), s.gKey().getUuid(),
				VexProposalAcceptedVia.IMPORT, ImportAuthorityCheck.YES);
		assertEquals(Boolean.TRUE, all.get("g").analysisStillAsAccepted());

		// the report wrote nothing
		assertEquals(before, writeMarks(org, analyses));
	}

	@Test
	void analysisStillAsAcceptedTurnsFalseWhenTheAnalysisIsChangedByHand() throws Exception {
		Seeded s = seed();
		UUID org = s.w().org().getUuid();
		UUID target = proposalService.getProposal(s.rows().get("g")).orElseThrow().getTargetVulnAnalysis();
		assertNotNull(target);
		assertEquals(Boolean.TRUE, byLetter(s, reportService.report(org, true)).get("g").analysisStillAsAccepted());

		vulnAnalysisService.updateAnalysisState(target, AnalysisState.IN_TRIAGE, null, null, null, null, WU);

		Map<String, String> before = writeMarks(org, List.of(target));
		VexImportAuthorityRow g = byLetter(s, reportService.report(org, true)).get("g");
		assertEquals(target, g.targetVulnAnalysis());
		assertEquals(AnalysisState.NOT_AFFECTED, g.analysisState(), "the statement's state, as accepted");
		assertEquals(Boolean.FALSE, g.analysisStillAsAccepted());
		assertEquals(before, writeMarks(org, List.of(target)), "the report wrote nothing");
	}

	@Test
	void theRepositoryReturnsTheProjectionOnly() throws Exception {
		Seeded s = seed();
		UUID org = s.w().org().getUuid();
		List<VexAuthorityReportRow> raw = proposalRepository.findAuthorityReportRows(org.toString(), 100);
		assertEquals(Set.copyOf(s.rows().values()), raw.stream().map(VexAuthorityReportRow::getUuid)
				.collect(Collectors.toSet()), "accepted rows in scope only; the EXPLOITABLE COMPONENT and PENDING ORG"
						+ " rows are left out");
		assertFalse(raw.stream().anyMatch(r -> r.getUuid().equals(s.outOfScopeExploitable())
				|| r.getUuid().equals(s.outOfScopePending())));
		Method finder = VexStatementProposalRepository.class.getMethod("findAuthorityReportRows", String.class,
				int.class);
		ParameterizedType returned = (ParameterizedType) finder.getGenericReturnType();
		assertEquals(List.class, returned.getRawType());
		assertEquals(VexAuthorityReportRow.class, returned.getActualTypeArguments()[0]);
		assertThrows(NoSuchMethodException.class, () -> VexAuthorityReportRow.class.getMethod("getSourceStatementJson"));
		Set<String> getters = Arrays.stream(VexAuthorityReportRow.class.getMethods()).map(Method::getName)
				.collect(Collectors.toSet());
		for (String never : List.of("getSourceStatementJson", "getDetails", "getResponses", "getTranslationNotes",
				"getFindingAliases")) {
			assertFalse(getters.contains(never), never);
		}

		VexAuthorityReportRow g = raw.stream().filter(r -> r.getUuid().equals(s.rows().get("g"))).findFirst()
				.orElseThrow();
		assertEquals("IMPORT", g.getAcceptedVia());
		assertEquals("FREEFORM_KEY", g.getAcceptedByKind());
		assertEquals(s.gKey().getUuid().toString(), g.getAcceptedByCredential());
		assertNotNull(g.getActedAtJson());
		VexAuthorityReportRow a = raw.stream().filter(r -> r.getUuid().equals(s.rows().get("a"))).findFirst()
				.orElseThrow();
		assertNull(a.getAcceptedVia());
		assertEquals("API", a.getCreatedType());
		assertEquals(s.admin().getUuid().toString(), a.getLastUpdatedBy());
	}

	/**
	 * F-1 (mutant-tester run-1): the 5000-row truncation boundary
	 * ({@code report}: {@code raw.size() > MAX_ROWS}) was not independently pinned -- mutant M-24
	 * ({@code >} to {@code >=}) survived because no test seeded exactly {@code MAX_ROWS} or
	 * {@code MAX_ROWS + 1} rows. At exactly {@code MAX_ROWS} the query's own {@code MAX_ROWS + 1}
	 * read limit returns exactly {@code MAX_ROWS} raw rows, so {@code truncated} must be false and
	 * every row returned; one row over, it must flip true and the list must still cap at
	 * {@code MAX_ROWS}.
	 */
	@Test
	void theReportTruncatesOnlyStrictlyAboveMaxRows() throws Exception {
		World w = world();
		UUID org = w.org().getUuid();
		UserData admin = orgAdmin(w.org());
		for (int i = 0; i < VexImportAuthorityReportService.MAX_ROWS; i++) {
			seedOld(orgRow(org), ProposalStatus.ACCEPTED, api(admin.getUuid()));
		}

		VexImportAuthorityReport atBoundary = reportService.report(org, true);
		assertFalse(atBoundary.truncated(), "exactly MAX_ROWS rows must not be marked truncated");
		assertEquals(VexImportAuthorityReportService.MAX_ROWS, atBoundary.rows().size(),
				"exactly MAX_ROWS rows must all be returned");

		seedOld(orgRow(org), ProposalStatus.ACCEPTED, api(admin.getUuid()));
		VexImportAuthorityReport overBoundary = reportService.report(org, true);
		assertTrue(overBoundary.truncated(), "MAX_ROWS + 1 rows must be marked truncated");
		assertEquals(VexImportAuthorityReportService.MAX_ROWS, overBoundary.rows().size(),
				"over the boundary, the list must still cap at MAX_ROWS");
	}

	/**
	 * F-2 (mutant-tester run-1): {@code classify}'s H0 "deferred attestation" guard
	 * ({@code r.getMitigationAttestation() != null && r.getTargetVulnAnalysis() != null}) was not
	 * independently pinned -- mutant M-26 ({@code &&} to {@code ||}) survived because no seeded row
	 * had exactly one of the two fields set. Each row here has only one of the two H0 fields;
	 * correctly, that is not H0, so the manual accept by the org admin falls through to H1 and reads
	 * {@code YES} (org-wide ADMIN clears everything). Under the {@code ||} mutant, either row alone
	 * would wrongly take the H0 branch and read {@code UNKNOWN}.
	 */
	@Test
	void classifyRequiresBothMitigationAttestationAndTargetVulnAnalysisForH0() throws Exception {
		World w = world();
		UUID org = w.org().getUuid();
		UUID compA = w.a().getUuid();
		UserData admin = orgAdmin(w.org());

		VexStatementProposalData onlyAttestation = componentRow(org, compA);
		onlyAttestation.setMitigationAttestation(UUID.randomUUID());
		UUID onlyAttestationRow = seedOld(onlyAttestation, ProposalStatus.ACCEPTED, manual(admin));

		VexStatementProposalData onlyTarget = componentRow(org, compA);
		onlyTarget.setTargetVulnAnalysis(UUID.randomUUID());
		UUID onlyTargetRow = seedOld(onlyTarget, ProposalStatus.ACCEPTED, manual(admin));

		VexImportAuthorityReport report = reportService.report(org, true);
		Map<UUID, VexImportAuthorityRow> byProposal = report.rows().stream()
				.collect(Collectors.toMap(VexImportAuthorityRow::proposal, r -> r));

		VexImportAuthorityRow attestationOnlyRow = byProposal.get(onlyAttestationRow);
		assertNotNull(attestationOnlyRow, "mitigationAttestation-only row must appear in the report");
		assertNull(attestationOnlyRow.acceptedVia(), "H1 manual accept carries no acceptedVia");
		assertEquals(ImportPrincipal.USER, attestationOnlyRow.acceptedByKind());
		assertEquals(ImportAuthorityCheck.YES, attestationOnlyRow.holdsFindingAnalysisWriteNow(),
				"mitigationAttestation alone must not classify as H0 (deferred attestation)");

		VexImportAuthorityRow targetOnlyRow = byProposal.get(onlyTargetRow);
		assertNotNull(targetOnlyRow, "targetVulnAnalysis-only row must appear in the report");
		assertNull(targetOnlyRow.acceptedVia(), "H1 manual accept carries no acceptedVia");
		assertEquals(ImportPrincipal.USER, targetOnlyRow.acceptedByKind());
		assertEquals(ImportAuthorityCheck.YES, targetOnlyRow.holdsFindingAnalysisWriteNow(),
				"targetVulnAnalysis alone must not classify as H0 (deferred attestation)");
	}
}
