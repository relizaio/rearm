/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.VexImportResult;
import io.reliza.ws.App;

/**
 * The proposal dedupe keys on the location: a statement whose references resolve to one target
 * keeps one proposal per location, a re-import supersedes only what is still open at each
 * location, a repeated reference leaves one open proposal, and no number of rows the dedupe finds
 * fails an import. Real pipeline, real proposal service and repository, real database.
 */
@SpringBootTest(classes = {App.class})
public class VexProposalLocationDedupeTest extends VexProposalImportTestBase {

	private static final List<String> ABC = List.of(purl("a"), purl("b"), purl("c"));

	private static String abcStatement() {
		return cdx(notAffected("CVE-2026-33101", ABC));
	}

	/** T-331 arm 1: three references at one release, staged: three PENDING proposals, one per location. */
	@Test
	public void threeReferencesAtOneReleaseKeepThreeProposals() throws Exception {
		Fixture f = fixture(ABC.toArray(String[]::new));
		UUID artifact = UUID.randomUUID();

		VexImportResult r = pipeline(pipelineInput(f, artifact, abcStatement(), AnalysisScope.RELEASE,
				ImportMode.STAGE, IssuerClass.SELF));

		assertEquals(3, r.getProposalsCreated());
		List<VexStatementProposalData> rows = proposalsOf(artifact);
		assertEquals(3, rows.size());
		assertEquals(3, withStatus(rows, ProposalStatus.PENDING).size());
		assertEquals(0, withStatus(rows, ProposalStatus.SUPERSEDED).size());
		assertEquals(1, rows.stream().map(VexStatementProposalData::getSourceStatementHash).distinct().count());
		assertEquals(minimized(ABC), locationsOf(rows));
		for (VexStatementProposalData p : rows) {
			assertEquals(AnalysisScope.RELEASE, p.getScope());
			assertEquals(f.release(), p.getScopeUuid());
		}
	}

	/** T-331 arm 2: the same statement applied: three ACCEPTED proposals and one analysis per location. */
	@Test
	public void threeReferencesAppliedWriteOneAnalysisPerLocation() throws Exception {
		Fixture f = fixture(ABC.toArray(String[]::new));
		UUID artifact = UUID.randomUUID();
		String exploitable = cdx(cdxEntry("CVE-2026-33102", "{\"state\":\"exploitable\"}", "", ABC));

		VexImportResult r = pipeline(pipelineInput(f, artifact, exploitable, AnalysisScope.RELEASE,
				ImportMode.AUTO_ACCEPT, IssuerClass.VENDOR));

		assertEquals(3, r.getProposalsAutoAccepted());
		List<VexStatementProposalData> rows = proposalsOf(artifact);
		assertEquals(3, rows.size());
		assertEquals(3, withStatus(rows, ProposalStatus.ACCEPTED).size());
		assertEquals(minimized(ABC), locationsOf(rows));
		List<Map<String, Object>> analyses = jdbc.queryForList("SELECT record_data->>'location' AS location,"
				+ " record_data->>'scope' AS scope, record_data->>'scopeUuid' AS scope_uuid"
				+ " FROM rearm.vuln_analysis WHERE record_data->>'org' = ?", f.org().toString());
		assertEquals(3, analyses.size());
		for (Map<String, Object> a : analyses) {
			assertEquals(AnalysisScope.RELEASE.name(), a.get("scope"));
			assertEquals(f.release().toString(), a.get("scope_uuid"));
		}
		assertEquals(minimized(ABC), minimized(analyses.stream().map(a -> (String) a.get("location")).toList()));
	}

	/** T-331 arm 3: the same at scope COMPONENT: three PENDING proposals at the component. */
	@Test
	public void threeReferencesAtOneComponentKeepThreeProposals() throws Exception {
		Fixture f = fixture(ABC.toArray(String[]::new));
		UUID artifact = UUID.randomUUID();

		VexImportResult r = pipeline(pipelineInput(f, artifact, abcStatement(), AnalysisScope.COMPONENT,
				ImportMode.STAGE, IssuerClass.SELF));

		assertEquals(3, r.getProposalsCreated());
		List<VexStatementProposalData> rows = proposalsOf(artifact);
		assertEquals(3, withStatus(rows, ProposalStatus.PENDING).size());
		assertEquals(0, withStatus(rows, ProposalStatus.SUPERSEDED).size());
		assertEquals(minimized(ABC), locationsOf(rows));
		for (VexStatementProposalData p : rows) {
			assertEquals(AnalysisScope.COMPONENT, p.getScope());
			assertEquals(f.component(), p.getScopeUuid());
		}
	}

	/**
	 * T-332: after T-331 arm 1 a person accepts the proposal at a and rejects the one at b; the
	 * same bytes imported again supersede only what is still open, per location, and a third
	 * import does the same on the rows of the second.
	 */
	@Test
	public void aReimportSupersedesOnlyWhatIsStillOpenPerLocation() throws Exception {
		Fixture f = fixture(ABC.toArray(String[]::new));
		UUID artifact = UUID.randomUUID();
		String doc = abcStatement();
		pipeline(pipelineInput(f, artifact, doc, AnalysisScope.RELEASE, ImportMode.STAGE, IssuerClass.SELF));
		Map<String, VexStatementProposalData> first = byLocation(proposalsOf(artifact));
		UUID atA = first.get(location(purl("a"))).getUuid();
		UUID atB = first.get(location(purl("b"))).getUuid();
		UUID atC = first.get(location(purl("c"))).getUuid();
		UUID analysis = proposalService.accept(atA, WU).getTargetVulnAnalysis();
		proposalService.reject(atB, WU, "not ours");
		Map<String, Object> analysisBefore = analysisRow(analysis);

		VexImportResult second = pipeline(pipelineInput(f, artifact, doc, AnalysisScope.RELEASE, ImportMode.STAGE,
				IssuerClass.SELF));

		assertEquals(3, second.getProposalsCreated());
		Map<UUID, ProposalStatus> afterSecond = statesOf(artifact);
		assertEquals(ProposalStatus.ACCEPTED, afterSecond.get(atA));
		assertEquals(ProposalStatus.REJECTED, afterSecond.get(atB));
		assertEquals(ProposalStatus.SUPERSEDED, afterSecond.get(atC));
		assertEquals(analysisBefore, analysisRow(analysis), "the accepted proposal's analysis is unchanged");
		assertOnePendingPerLocation(artifact, Set.copyOf(second.getCreatedProposalUuids()));

		VexImportResult third = pipeline(pipelineInput(f, artifact, doc, AnalysisScope.RELEASE, ImportMode.STAGE,
				IssuerClass.SELF));

		assertEquals(3, third.getProposalsCreated());
		Map<UUID, ProposalStatus> afterThird = statesOf(artifact);
		for (UUID u : second.getCreatedProposalUuids()) {
			assertEquals(ProposalStatus.SUPERSEDED, afterThird.get(u), "the second import's proposals");
		}
		assertEquals(ProposalStatus.ACCEPTED, afterThird.get(atA));
		assertEquals(ProposalStatus.REJECTED, afterThird.get(atB));
		assertEquals(analysisBefore, analysisRow(analysis));
		assertOnePendingPerLocation(artifact, Set.copyOf(third.getCreatedProposalUuids()));
		assertEquals(9, afterThird.size());
	}

	/** T-333: one statement that names the purl a three times leaves one open proposal, the last one made. */
	@Test
	public void aRepeatedReferenceLeavesOneOpenProposal() throws Exception {
		Fixture f = fixture(purl("a"));
		UUID artifact = UUID.randomUUID();
		String doc = cdx(notAffected("CVE-2026-33103", List.of(purl("a"), purl("a"), purl("a"))));

		VexImportResult r = pipeline(pipelineInput(f, artifact, doc, AnalysisScope.RELEASE, ImportMode.STAGE,
				IssuerClass.SELF));

		List<VexStatementProposalData> rows = proposalsOf(artifact);
		assertEquals(3, rows.size());
		assertEquals(Set.of(location(purl("a"))), locationsOf(rows));
		List<VexStatementProposalData> pending = withStatus(rows, ProposalStatus.PENDING);
		assertEquals(1, pending.size());
		assertEquals(2, withStatus(rows, ProposalStatus.SUPERSEDED).size());
		List<UUID> created = r.getCreatedProposalUuids();
		assertEquals(created.get(created.size() - 1), pending.get(0).getUuid(), "the one created last");
	}

	private static Map<String, VexStatementProposalData> byLocation(List<VexStatementProposalData> rows) {
		return rows.stream().collect(Collectors.toMap(VexStatementProposalData::getLocation, p -> p));
	}

	/** Exactly one PENDING proposal per location, and they are the given ones. */
	private void assertOnePendingPerLocation(UUID artifact, Set<UUID> expected) {
		List<VexStatementProposalData> pending = withStatus(proposalsOf(artifact), ProposalStatus.PENDING);
		assertEquals(minimized(ABC), locationsOf(pending));
		assertEquals(3, pending.size());
		assertTrue(pending.stream().allMatch(p -> expected.contains(p.getUuid())), "the new proposals are open");
	}

	private Map<String, Object> analysisRow(UUID analysis) {
		return jdbc.queryForMap("SELECT revision, record_data::text AS record FROM rearm.vuln_analysis WHERE uuid = ?",
				analysis);
	}
}
