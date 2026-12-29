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

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.Awareness;
import io.reliza.model.AwarenessSource;
import io.reliza.model.ConclusionStamps;
import io.reliza.model.FindingType;
import io.reliza.model.IssuerClass;
import io.reliza.model.LocationType;
import io.reliza.model.Organization;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.SourceFormat;
import io.reliza.model.UserData;
import io.reliza.model.VexStatementProposal;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.VulnerabilityRecordData.Fetcher;
import io.reliza.model.VulnerabilityRecordData.UpstreamSource;
import io.reliza.model.VulnerabilityRecordData.VulnSourceSnapshot;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.VulnAnalysisWebDto;
import io.reliza.repositories.VexStatementProposalRepository;
import tools.jackson.core.type.TypeReference;

/**
 * FDAW-226 T-3 and T-4: the awareness date on the test database. T-3: the computed default of the first EXPLOITABLE
 * write (the device's earliest attribution, a supplier or own VEX receipt by the stored issuer class, the first entry),
 * never recomputed, derived for a legacy record, org-wide for ORG and RESOURCE_GROUP, bounded by the org. T-4: a
 * person's change with a reason (fixed clock), its refusals and what it keeps.
 */
class VulnAnalysisAwarenessIntegrationTest extends AssessmentIntegrationTestBase {

	private static final Instant TODAY = Instant.parse("2026-12-03T10:00:00Z");
	private static final ZonedDateTime OCT_1 = ZonedDateTime.parse("2026-10-01T00:00:00Z");
	private static final ZonedDateTime NOV_1 = ZonedDateTime.parse("2026-11-01T00:00:00Z");
	private static final ZonedDateTime SEP_15 = ZonedDateTime.parse("2026-09-15T00:00:00Z");
	private static final String OCT_1_AT = "2026-10-01T00:00:00.000000Z";
	private static final OffsetDateTime OCT_1_WIRE = OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC);
	private static final String SEP_15_AT = "2026-09-15T00:00:00.000000Z";
	private static final String REASON = "Supplier email of 2026-08-01";

	@Autowired JdbcTemplate jdbc;
	@Autowired VexStatementProposalRepository proposalRepository;
	@Autowired VulnerabilityRecordService vulnerabilityRecordService;

	@AfterEach
	void systemClock() {
		target().setClock(Clock.systemUTC());
	}

	private VulnAnalysisService target() {
		return AopTestUtils.getUltimateTargetObject(vulnAnalysisService);
	}

	private void fixedClock() {
		target().setClock(Clock.fixed(TODAY, ZoneOffset.UTC));
	}

	private static String cve() {
		return "CVE-2026-" + (1_000_000 + ThreadLocalRandom.current().nextInt(8_000_000));
	}

	private static VulnerabilityDto attributed(String purl, String cve, ZonedDateTime at) {
		return new VulnerabilityDto(purl, cve, ReleaseMetricsDto.VulnerabilitySeverity.HIGH, Set.of(),
				new LinkedHashSet<>(), Set.of(), null, null, at, null, null, null, null, null, null);
	}

	private VulnAnalysisData read(UUID uuid) {
		return vulnAnalysisService.getVulnAnalysisData(uuid).orElseThrow();
	}

	private static VulnAnalysisData.AnalysisHistory last(VulnAnalysisData vad) {
		return vad.getAnalysisHistory().get(vad.getAnalysisHistory().size() - 1);
	}

	private static Awareness.View awareness(VulnAnalysisData vad) {
		return Awareness.of(vad.getAnalysisHistory()).orElseThrow();
	}

	/** An EXPLOITABLE record at {@code scope} made the way the API makes it (conclusion only below ORG). */
	private VulnAnalysisData exploitable(Organization o, AnalysisScope scope, UUID scopeUuid, String purl, String cve)
			throws RelizaException {
		return record(o, scope, scopeUuid, purl, cve, AnalysisState.EXPLOITABLE, null, REACHABLE,
				List.of(AnalysisResponse.UPDATE), null, null, null,
				AnalysisScope.ORG == scope || AnalysisScope.RESOURCE_GROUP == scope ? null
						: ResidualRiskAcceptability.ACCEPTABLE,
				AnalysisScope.ORG == scope || AnalysisScope.RESOURCE_GROUP == scope ? null : RESIDUAL, null);
	}

	private VulnAnalysisData state(VulnAnalysisData v, AnalysisState s) throws RelizaException {
		AnalysisJustification j = AnalysisState.NOT_AFFECTED == s ? AnalysisJustification.CODE_NOT_REACHABLE : null;
		return vulnAnalysisService.updateAnalysisState(v.getUuid(), s, j, REACHABLE, null, null,
				List.of(AnalysisResponse.UPDATE), null, null, WU);
	}

	/** The world of (a): component releases with the finding attributed 2026-10-01 (other branch) and 2026-11-01. */
	private World device(String cve) throws Exception {
		World w = componentRelease(null);
		seedFindings(w.release(), attributed(P1, cve, NOV_1));
		UUID other = releaseOn(w.component(), "feature-" + UUID.randomUUID().toString().substring(0, 6));
		seedFindings(other, attributed(P1, cve, OCT_1));
		return w;
	}

	/** A proposal row of {@code o} about the finding, its created_date set on the row; issuer key removed when null. */
	private UUID proposal(Organization o, String cve, IssuerClass issuer, ZonedDateTime created, boolean keyAbsent) {
		String location = Utils.minimizePurl(P1);
		VexStatementProposalData d = VexStatementProposalData.createVexStatementProposalData(o.getUuid(),
				UUID.randomUUID(), SourceFormat.CDX_VEX, "h-" + UUID.randomUUID(), "{}", AnalysisScope.COMPONENT,
				UUID.randomUUID(), location, P1, LocationType.PURL, cve, List.of(), FindingType.VULNERABILITY,
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE, "details",
				ReleaseMetricsDto.VulnerabilitySeverity.MEDIUM, List.of(), null, null, List.of(), issuer, null, null);
		d.setStatus(ProposalStatus.REJECTED);
		Map<String, Object> record = d.toRecordData();
		if (keyAbsent) record.remove("issuerClass");
		WhoUpdated.injectWhoUpdatedIntoMap(record, WU);
		VexStatementProposal e = new VexStatementProposal();
		e.setUuid(d.getUuid());
		e.setRecordData(record);
		proposalRepository.save(e);
		jdbc.update("UPDATE rearm.vex_statement_proposals SET created_date = ? WHERE uuid = ?",
				Timestamp.from(created.toInstant()), d.getUuid());
		return d.getUuid();
	}

	/** The record as stored before FDAW-226: the four keys removed from the record and every entry. */
	private VulnAnalysisData legacy(VulnAnalysisData v) {
		VulnAnalysis va = vulnAnalysisRepository.findById(v.getUuid()).orElseThrow();
		Map<String, Object> rec = Utils.OM.convertValue(va.getRecordData(), new TypeReference<Map<String, Object>>() {});
		for (String k : List.of("awarenessAt", "awarenessSource", "awarenessReason")) rec.remove(k);
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> history = (List<Map<String, Object>>) rec.get("analysisHistory");
		for (Map<String, Object> e : history) {
			for (String k : List.of("awarenessAt", "awarenessSource", "awarenessReason", "awarenessEdit")) e.remove(k);
		}
		va.setRecordData(rec);
		vulnAnalysisRepository.save(va);
		return read(v.getUuid());
	}

	// ---- T-3 -----------------------------------------------------------------------------------

	@Test
	void aCreateExploitableTakesTheDevicesFirstAttribution() throws Exception {
		String c = cve();
		World w = device(c);
		VulnAnalysisData v = read(exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c).getUuid());
		assertEquals(OCT_1_AT, v.getAwarenessAt());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, v.getAwarenessSource());
		assertNull(v.getAwarenessReason());
		VulnAnalysisData.AnalysisHistory first = v.getAnalysisHistory().get(0);
		assertEquals(OCT_1_AT, first.getAwarenessAt());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, first.getAwarenessSource());
		assertNull(first.getAwarenessEdit());
		VulnAnalysisWebDto.AwarenessRecord rec = VulnAnalysisWebDto.fromVulnAnalysisData(v).getAwareness();
		assertEquals(OCT_1_WIRE, rec.at());
		assertFalse(rec.derived());
		assertEquals(OCT_1_WIRE, rec.firstSeenAt());
		assertFalse(rec.laterThanFirstSeen());
	}

	@Test
	void aStoredProposalCountsByItsStoredIssuerClass() throws Exception {
		record Case(IssuerClass issuer, boolean keyAbsent, AwarenessSource expected, String at) {}
		for (Case k : List.of(new Case(IssuerClass.VENDOR, false, AwarenessSource.SUPPLIER_VEX_RECEIVED, SEP_15_AT),
				new Case(IssuerClass.SELF, false, AwarenessSource.OWN_VEX_RECEIVED, SEP_15_AT),
				new Case(null, true, AwarenessSource.SUPPLIER_VEX_RECEIVED, SEP_15_AT),
				new Case(IssuerClass.THIRD_PARTY, false, AwarenessSource.FIRST_ATTRIBUTED, OCT_1_AT))) {
			String c = cve();
			World w = device(c);
			UUID p = proposal(org, c, k.issuer(), SEP_15, k.keyAbsent());
			if (k.keyAbsent()) {
				assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM rearm.vex_statement_proposals WHERE uuid = ?"
						+ " AND jsonb_exists(record_data, 'issuerClass')", Integer.class, p));
			}
			VulnAnalysisData v = exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c);
			String what = String.valueOf(k.issuer());
			assertEquals(k.expected(), v.getAwarenessSource(), what);
			assertEquals(k.at(), v.getAwarenessAt(), what);
		}
	}

	@Test
	void theValueIsNeverRecomputed() throws Exception {
		String c = cve();
		World w = device(c);
		VulnAnalysisData v = exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c);
		String stampBefore = v.getConcludedAt();
		v = state(v, AnalysisState.EXPLOITABLE);
		assertEquals(stampBefore, v.getConcludedAt());
		v = vulnAnalysisService.updateAnalysisState(v.getUuid(), null, null, null, null, null, null, null, null,
				new AssessmentFields(null, null, null, ResidualRiskAcceptability.NOT_ACCEPTABLE, "Open", null, null),
				WU);
		assertFalse(stampBefore.equals(v.getConcludedAt()), "the conclusion write stamps");
		String stampAfter = v.getConcludedAt();
		// an earlier attribution arrives, the finding leaves EXPLOITABLE and comes back
		UUID earlier = releaseOn(w.component(), "late-" + UUID.randomUUID().toString().substring(0, 6));
		seedFindings(earlier, attributed(P1, c, SEP_15));
		v = state(v, AnalysisState.NOT_AFFECTED);
		v = state(v, AnalysisState.EXPLOITABLE);
		VulnAnalysisData fin = read(v.getUuid());
		assertEquals(OCT_1_AT, fin.getAwarenessAt());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, fin.getAwarenessSource());
		for (VulnAnalysisData.AnalysisHistory e : fin.getAnalysisHistory()) {
			assertEquals(OCT_1_AT, e.getAwarenessAt());
			assertNull(e.getAwarenessEdit());
		}
		assertEquals(stampAfter, last(fin).getConcludedAt(), "only the conclusion write moved the stamp");
	}

	@Test
	void anUpdateToExploitableComputesFromTheFirstEntry() throws Exception {
		String c = cve();
		World w = componentRelease(null);
		VulnAnalysisData v = record(AnalysisScope.RELEASE, w.release(), P1, c, AnalysisState.IN_TRIAGE);
		assertNull(v.getAwarenessAt());
		ZonedDateTime firstEntry = v.getAnalysisHistory().get(0).getCreatedDate();
		Thread.sleep(5);
		v = state(v, AnalysisState.EXPLOITABLE);
		VulnAnalysisData fin = read(v.getUuid());
		assertEquals(AwarenessSource.FIRST_RECORDED, fin.getAwarenessSource());
		assertEquals(ConclusionStamps.format(firstEntry), fin.getAwarenessAt(), "the first entry's date, not the update's");
		assertNull(fin.getAnalysisHistory().get(0).getAwarenessAt());
		assertEquals(fin.getAwarenessAt(), last(fin).getAwarenessAt());
	}

	@Test
	void aLegacyRecordIsDerivedAndNothingIsStored() throws Exception {
		String c = cve();
		World w = device(c);
		VulnAnalysisData v = legacy(exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c));
		assertNull(v.getAwarenessAt());
		v = state(v, AnalysisState.EXPLOITABLE);
		VulnAnalysisData fin = read(v.getUuid());
		assertNull(fin.getAwarenessAt());
		fin.getAnalysisHistory().forEach(e -> assertNull(e.getAwarenessAt()));
		Awareness.View view = awareness(fin);
		assertTrue(view.derived());
		assertEquals(AwarenessSource.LEGACY_ESTIMATED, view.current().source());
		assertEquals(ConclusionStamps.format(fin.getAnalysisHistory().get(0).getCreatedDate()), view.current().at());
		assertTrue(VulnAnalysisWebDto.fromVulnAnalysisData(fin).getAwareness().derived());
	}

	@Test
	void orgWideRecordsTakeTheOrgsEarliestAndOtherFindingsTheirFirstEntry() throws Exception {
		String c = cve();
		World a = componentRelease(null);
		World b = componentRelease(null);
		seedFindings(a.release(), attributed(P1, c, NOV_1));
		seedFindings(b.release(), attributed(P1, c, OCT_1));
		VulnAnalysisData atOrg = exploitable(org, AnalysisScope.ORG, null, P1, c);
		assertEquals(OCT_1_AT, atOrg.getAwarenessAt());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, atOrg.getAwarenessSource());
		VulnAnalysisData atGroup = exploitable(org, AnalysisScope.RESOURCE_GROUP, UUID.randomUUID(), P1, c);
		assertEquals(OCT_1_AT, atGroup.getAwarenessAt());
		// a component record sees only its own component
		VulnAnalysisData atA = exploitable(org, AnalysisScope.COMPONENT, a.component(), P1, c);
		assertEquals("2026-11-01T00:00:00.000000Z", atA.getAwarenessAt());

		for (FindingType t : List.of(FindingType.VIOLATION, FindingType.WEAKNESS)) {
			CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
			dto.setOrg(org.getUuid());
			dto.setLocation(P1);
			dto.setLocationType(LocationType.PURL);
			dto.setFindingId(FindingType.WEAKNESS == t ? "CWE-79" : "LICENSE");
			dto.setFindingType(t);
			dto.setScope(AnalysisScope.RELEASE);
			dto.setScopeUuid(a.release());
			dto.setState(AnalysisState.EXPLOITABLE);
			dto.setDetails(REACHABLE);
			dto.setResponses(List.of(AnalysisResponse.UPDATE));
			VulnAnalysisData v = vulnAnalysisService.createVulnAnalysis(dto, WU);
			assertEquals(AwarenessSource.FIRST_RECORDED, v.getAwarenessSource(), t.name());
			assertEquals(ConclusionStamps.format(v.getAnalysisHistory().get(0).getCreatedDate()), v.getAwarenessAt());
		}
	}

	@Test
	void anotherOrgsEvidenceIsNeverUsed() throws Exception {
		String c = cve();
		Organization other = testInitializer.obtainOrganization();
		World theirs = componentReleaseIn(other, null);
		seedFindings(theirs.release(), attributed(P1, c, ZonedDateTime.parse("2025-01-01T00:00:00Z")));
		proposal(other, c, IssuerClass.VENDOR, ZonedDateTime.parse("2025-02-01T00:00:00Z"), false);
		proposal(other, c, IssuerClass.SELF, ZonedDateTime.parse("2025-03-01T00:00:00Z"), false);
		World w = device(c);
		VulnAnalysisData v = exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c);
		assertEquals(OCT_1_AT, v.getAwarenessAt());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, v.getAwarenessSource());
		VulnAnalysisData atOrg = exploitable(org, AnalysisScope.ORG, null, P1, c);
		assertEquals(OCT_1_AT, atOrg.getAwarenessAt());
	}

	// ---- T-4 -----------------------------------------------------------------------------------

	@Test
	void aPersonChangesTheDateWithAReason() throws Exception {
		fixedClock();
		String c = cve();
		World w = device(c);
		UserData actor = admin();
		VulnAnalysisData v = exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c);
		int size = v.getAnalysisHistory().size();
		String stamp = v.getConcludedAt();
		VulnAnalysisData changed = vulnAnalysisService.editAwareness(v.getUuid(), "2026-08-01", "  " + REASON + " ",
				actor, WhoUpdated.getWhoUpdated(actor));
		VulnAnalysisData fin = read(v.getUuid());
		assertEquals(size + 1, fin.getAnalysisHistory().size());
		VulnAnalysisData.AnalysisHistory e = last(fin);
		assertEquals("2026-08-01T00:00:00.000000Z", e.getAwarenessAt());
		assertEquals(AwarenessSource.MANUAL, e.getAwarenessSource());
		assertEquals(REASON, e.getAwarenessReason());
		assertEquals(actor.getUuid(), e.getAwarenessEdit().editedBy());
		assertEquals(actor.getName(), e.getAwarenessEdit().editedByName());
		assertEquals(actor.getUuid(), e.getWhoUpdated().getLastUpdatedBy());
		assertEquals(AnalysisState.EXPLOITABLE, fin.getAnalysisState());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, fin.getResidualRiskAcceptability());
		assertEquals(stamp, fin.getConcludedAt());
		assertEquals(stamp, e.getConcludedAt());
		Awareness.View view = awareness(fin);
		assertEquals(OCT_1_AT, view.firstSeen().at());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, view.firstSeen().source());
		assertFalse(view.laterThanFirstSeen());
		assertEquals(fin.getAwarenessAt(), changed.getAwarenessAt());

		// (h) a later state update and a withdrawal carry the MANUAL value
		state(fin, AnalysisState.EXPLOITABLE);
		vulnAnalysisService.clearConclusion(v.getUuid(), "Wrong scope", actor, WhoUpdated.getWhoUpdated(actor));
		VulnAnalysisData after = read(v.getUuid());
		List<VulnAnalysisData.AnalysisHistory> h = after.getAnalysisHistory();
		for (VulnAnalysisData.AnalysisHistory x : h.subList(h.size() - 2, h.size())) {
			assertEquals("2026-08-01T00:00:00.000000Z", x.getAwarenessAt());
			assertEquals(AwarenessSource.MANUAL, x.getAwarenessSource());
			assertEquals(REASON, x.getAwarenessReason());
			assertNull(x.getAwarenessEdit());
		}
	}

	@Test
	void theAdvisoryDateIsRecordedAsSuch() throws Exception {
		fixedClock();
		String c = cve();
		World w = device(c);
		VulnSourceSnapshot s = new VulnSourceSnapshot();
		s.setUpstreamSource(UpstreamSource.GITHUB);
		s.setUpstreamVulnId(c);
		s.setFetcher(Fetcher.DEPENDENCY_TRACK);
		s.setFetcherRef(UUID.randomUUID().toString());
		s.setDescription("advisory");
		s.setPublished(ZonedDateTime.parse("2026-07-14T18:30:00Z"));
		vulnerabilityRecordService.upsertFromSnapshots(org.getUuid(), Set.of(c), List.of(s), WhoUpdated.getAutoWhoUpdated());
		UserData actor = admin();
		VulnAnalysisData v = exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c);
		vulnAnalysisService.editAwareness(v.getUuid(), "2026-07-14", "Advisory date", actor,
				WhoUpdated.getWhoUpdated(actor));
		assertEquals(AwarenessSource.ADVISORY_PUBLISHED, read(v.getUuid()).getAwarenessSource());
		vulnAnalysisService.editAwareness(v.getUuid(), "2026-07-15", "A day later", actor,
				WhoUpdated.getWhoUpdated(actor));
		assertEquals(AwarenessSource.MANUAL, read(v.getUuid()).getAwarenessSource());
	}

	@Test
	void aFutureDateIsRefusedAndTodayIsAccepted() throws Exception {
		fixedClock();
		String c = cve();
		World w = device(c);
		UserData actor = admin();
		VulnAnalysisData v = exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c);
		int size = read(v.getUuid()).getAnalysisHistory().size();
		RelizaException e = assertThrows(RelizaException.class, () -> vulnAnalysisService.editAwareness(v.getUuid(),
				"2026-12-04", REASON, actor, WhoUpdated.getWhoUpdated(actor)));
		assertEquals(Awareness.DATE_IN_FUTURE, e.getMessage());
		RelizaException blank = assertThrows(RelizaException.class, () -> vulnAnalysisService.editAwareness(
				v.getUuid(), "2026-12-01", " ", actor, WhoUpdated.getWhoUpdated(actor)));
		assertEquals(Awareness.REASON_REQUIRED, blank.getMessage());
		assertEquals(size, read(v.getUuid()).getAnalysisHistory().size(), "nothing written");
		vulnAnalysisService.editAwareness(v.getUuid(), "2026-12-03", REASON, actor, WhoUpdated.getWhoUpdated(actor));
		assertEquals("2026-12-03T00:00:00.000000Z", read(v.getUuid()).getAwarenessAt());
	}

	@Test
	void aLaterDateIsAcceptedAndFlagged() throws Exception {
		fixedClock();
		String c = cve();
		World w = device(c);
		UserData actor = admin();
		VulnAnalysisData v = exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c);
		vulnAnalysisService.editAwareness(v.getUuid(), "2026-11-20", REASON, actor, WhoUpdated.getWhoUpdated(actor));
		VulnAnalysisWebDto.AwarenessRecord rec = VulnAnalysisWebDto.fromVulnAnalysisData(read(v.getUuid()))
				.getAwareness();
		assertTrue(rec.laterThanFirstSeen());
		assertEquals(OCT_1_WIRE, rec.firstSeenAt());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, rec.firstSeenSource());
	}

	@Test
	void neverExploitableIsRefusedAndALegacyRecordIsAccepted() throws Exception {
		fixedClock();
		String c = cve();
		World w = device(c);
		UserData actor = admin();
		VulnAnalysisData triage = record(AnalysisScope.RELEASE, w.release(), P1, c, AnalysisState.IN_TRIAGE);
		RelizaException e = assertThrows(RelizaException.class, () -> vulnAnalysisService.editAwareness(
				triage.getUuid(), "2026-08-01", REASON, actor, WhoUpdated.getWhoUpdated(actor)));
		assertEquals(Awareness.NOTHING_TO_EDIT, e.getMessage());
		assertEquals(1, read(triage.getUuid()).getAnalysisHistory().size());

		String c2 = cve();
		VulnAnalysisData old = legacy(exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c2));
		String derived = awareness(old).current().at();
		vulnAnalysisService.editAwareness(old.getUuid(), "2026-11-30", REASON, actor, WhoUpdated.getWhoUpdated(actor));
		Awareness.View view = awareness(read(old.getUuid()));
		assertEquals(derived, view.firstSeen().at());
		assertEquals(AwarenessSource.LEGACY_ESTIMATED, view.firstSeen().source());
		assertFalse(view.derived());
	}

	@Test
	void anOrgRecordWithAConclusionAndARecordThatLeftExploitableAreAccepted() throws Exception {
		fixedClock();
		String c = cve();
		UserData actor = admin();
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(org.getUuid());
		dto.setLocation(P1);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(c);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(AnalysisScope.ORG);
		dto.setScopeUuid(org.getUuid());
		dto.setState(AnalysisState.EXPLOITABLE);
		dto.setDetails(REACHABLE);
		dto.setResponses(List.of(AnalysisResponse.UPDATE));
		dto.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		dto.setResidualRiskRationale(RESIDUAL);
		VulnAnalysisData orgRecord = LegacyOrgConclusion.seed(vulnAnalysisService, vulnAnalysisRepository, dto, WU);
		assertNotNull(orgRecord.getAwarenessAt());
		vulnAnalysisService.editAwareness(orgRecord.getUuid(), "2026-08-01", REASON, actor,
				WhoUpdated.getWhoUpdated(actor));
		VulnAnalysisData orgAfter = read(orgRecord.getUuid());
		assertEquals(AwarenessSource.MANUAL, orgAfter.getAwarenessSource());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, orgAfter.getResidualRiskAcceptability());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, last(orgAfter).getResidualRiskAcceptability());

		World w = device(c);
		VulnAnalysisData left = state(exploitable(org, AnalysisScope.RELEASE, w.release(), P1, c),
				AnalysisState.NOT_AFFECTED);
		vulnAnalysisService.editAwareness(left.getUuid(), "2026-09-01", REASON, actor, WhoUpdated.getWhoUpdated(actor));
		VulnAnalysisData leftAfter = read(left.getUuid());
		assertEquals("2026-09-01T00:00:00.000000Z", leftAfter.getAwarenessAt());
		assertEquals(AnalysisState.NOT_AFFECTED, leftAfter.getAnalysisState());
		assertEquals(AnalysisState.NOT_AFFECTED, last(leftAfter).getState());
	}
}
