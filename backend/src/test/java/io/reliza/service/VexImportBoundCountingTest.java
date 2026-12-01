/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.ImportSummary;
import io.reliza.ws.App;

/**
 * What the VEX import's plan counts, through the upload's entry: only the statements the
 * per-location dedupe opens (three candidates or more at one target, the rows the artifact already
 * holds included) and not those with two candidates at a target, references that match nothing or
 * what the mode rejects; the stored rows by target in what opens a group and over all targets in
 * the read sum; and candidates grouped by the statement's hash, not by the document's entry.
 */
@SpringBootTest(classes = {App.class})
public class VexImportBoundCountingTest extends VexProposalImportTestBase {

	private static final List<String> AB = List.of(purl("a"), purl("b"));

	/** T-340 arm 1: three statements, each with two candidates at the organization: none is opened. */
	@Test
	public void twoCandidatesAtATargetAreNotCounted() throws Exception {
		Fixture f = fixture(AB.toArray(String[]::new));
		limitsAtZero();
		UUID artifact = UUID.randomUUID();

		ImportSummary s = uploadCdx(f, artifact, AnalysisScope.ORG, cdx(notAffected("CVE-2026-34001", AB),
				notAffected("CVE-2026-34002", AB), notAffected("CVE-2026-34003", AB)));

		assertNotRefused(s);
		List<VexStatementProposalData> rows = proposalsOf(artifact);
		assertEquals(6, withStatus(rows, ProposalStatus.PENDING).size());
		Map<String, Long> perHash = rows.stream().collect(
				Collectors.groupingBy(VexStatementProposalData::getSourceStatementHash, Collectors.counting()));
		assertEquals(3, perHash.size());
		assertTrue(perHash.values().stream().allMatch(n -> n == 2L), "two per statement: " + perHash);
	}

	/** T-340 arm 2: references that match nothing are no candidates: two of twelve match, imported. */
	@Test
	public void referencesThatMatchNothingAreNotCounted() throws Exception {
		Fixture f = fixture(AB.toArray(String[]::new));
		limitsAtZero();
		UUID artifact = UUID.randomUUID();
		List<String> named = new ArrayList<>(AB);
		named.addAll(purls("t340-unheld-", 10));

		ImportSummary s = uploadCdx(f, artifact, AnalysisScope.RELEASE, cdx(notAffected("CVE-2026-34004", named)));

		assertNotRefused(s);
		List<VexStatementProposalData> rows = proposalsOf(artifact);
		assertEquals(2, rows.size());
		assertEquals(2, withStatus(rows, ProposalStatus.PENDING).size());
	}

	/** T-340 arm 3 (the control): a third candidate at one release opens the statement, refused at 0. */
	@Test
	public void aThirdCandidateAtOneTargetIsCounted() throws Exception {
		List<String> abc = List.of(purl("a"), purl("b"), purl("c"));
		Fixture f = fixture(abc.toArray(String[]::new));
		limitsAtZero();
		UUID artifact = UUID.randomUUID();
		Before before = before(f, artifact);

		ImportSummary s = uploadCdx(f, artifact, AnalysisScope.RELEASE, cdx(notAffected("CVE-2026-34005", abc)));

		assertRefused(s, f, artifact, before);
	}

	/** T-340 arm 4: what the mode rejects is not counted: five references under REJECT are not refused. */
	@Test
	public void whatTheModeRejectsIsNotCounted() throws Exception {
		List<String> rejected = purls("t340-reject-", 5);
		Fixture f = fixture(rejected.toArray(String[]::new));
		limitsAtZero();
		UUID artifact = UUID.randomUUID();

		ImportSummary s = upload(f, artifact, BomFormat.CYCLONEDX, AnalysisScope.ORG,
				ImportMode.REJECT, cdx(notAffected("CVE-2026-34006", rejected)));

		assertNotRefused(s);
		assertEquals(5, s.getProposalsAutoRejected());
		assertEquals(0, proposalsOf(artifact).size());
	}

	/**
	 * T-341: the rows an artifact already holds count, by target in what opens a group and over
	 * all targets in the read sum. The fifth import on the second artifact tells the two apart:
	 * counted over the group's own target only, its read sum would be 2 x (2 + 2) x (s + 1,000)
	 * and it would be imported.
	 */
	@Test
	public void theRowsAnArtifactHoldsCount() throws Exception {
		Fixture f = fixture(AB.toArray(String[]::new));
		String doc = cdx(notAffected("CVE-2026-34101", AB));
		long k = cdxTextLength(doc) + 1_000L;

		UUID first = UUID.randomUUID();
		limitsAtZero();
		ImportSummary i1 = uploadCdx(f, first, AnalysisScope.RELEASE, doc);
		assertNotRefused(i1);
		assertEquals(2, withStatus(proposalsOf(first), ProposalStatus.PENDING).size(), "import 1");
		List<UUID> firstTwo = List.copyOf(statesOf(first).keySet());

		resetLimits();
		limit(MAX_PROPOSALS, 1L);
		Before b2 = before(f, first);
		assertRefused(uploadCdx(f, first, AnalysisScope.RELEASE, doc), f, first, b2);

		resetLimits();
		limit(MAX_DEDUPE_READ_CHARS, 2 * 4 * k - 1);
		Before b3 = before(f, first);
		assertRefused(uploadCdx(f, first, AnalysisScope.RELEASE, doc), f, first, b3);

		limit(MAX_DEDUPE_READ_CHARS, 2 * 4 * k);
		ImportSummary i4 = uploadCdx(f, first, AnalysisScope.RELEASE, doc);
		assertNotRefused(i4);
		Map<UUID, ProposalStatus> after4 = statesOf(first);
		for (UUID u : firstTwo) assertEquals(ProposalStatus.SUPERSEDED, after4.get(u), "import 4, earlier row");
		assertEquals(4, after4.size());
		assertEquals(2, Collections.frequency(after4.values(), ProposalStatus.PENDING), "import 4");

		UUID second = UUID.randomUUID();
		resetLimits();
		assertNotRefused(uploadCdx(f, second, AnalysisScope.RELEASE, doc));
		assertNotRefused(uploadCdx(f, second, AnalysisScope.RELEASE, doc));
		limitsAtZero();
		assertNotRefused(uploadCdx(f, second, AnalysisScope.ORG, doc));
		List<VexStatementProposalData> atOrg = atScope(proposalsOf(second), AnalysisScope.ORG);
		assertEquals(2, withStatus(atOrg, ProposalStatus.PENDING).size(), "second artifact, import 3");
		Before b4 = before(f, second);
		assertRefused(uploadCdx(f, second, AnalysisScope.RELEASE, doc), f, second, b4);
		assertEquals(4, atScope(proposalsOf(second), AnalysisScope.RELEASE).size());
		assertEquals(2, atScope(proposalsOf(second), AnalysisScope.ORG).size());

		resetLimits();
		limit(MAX_DEDUPE_READ_CHARS, 2 * (2 + 6) * k - 1);
		Before b5 = before(f, second);
		assertRefused(uploadCdx(f, second, AnalysisScope.ORG, doc), f, second, b5);

		limit(MAX_DEDUPE_READ_CHARS, 2 * (2 + 6) * k);
		ImportSummary i6 = uploadCdx(f, second, AnalysisScope.ORG, doc);
		assertNotRefused(i6);
		Map<UUID, ProposalStatus> after6 = statesOf(second);
		for (VexStatementProposalData p : atOrg) {
			assertEquals(ProposalStatus.SUPERSEDED, after6.get(p.getUuid()), "import 6, earlier row at the organization");
		}
		List<VexStatementProposalData> orgRows = atScope(proposalsOf(second), AnalysisScope.ORG);
		assertEquals(4, orgRows.size());
		assertEquals(2, withStatus(orgRows, ProposalStatus.PENDING).size(), "import 6");
	}

	/** T-342: an OpenVEX document with one statement three times, text for text, is one group of three. */
	@Test
	public void candidatesAreGroupedByTheStatementsHash() throws Exception {
		Fixture f = fixture(purl("a"));
		String one = "{\"vulnerability\":{\"name\":\"CVE-2026-34201\"},\"products\":[{\"@id\":\"" + purl("a")
				+ "\"}],\"status\":\"fixed\"}";
		String doc = "{\"@context\":\"https://openvex.dev/ns/v0.2.0\",\"@id\":\"https://example.com/vex/t342\","
				+ "\"author\":\"t342\",\"timestamp\":\"2026-11-22T00:00:00Z\",\"version\":1,\"statements\":["
				+ one + "," + one + "," + one + "]}";

		limitsAtZero();
		UUID refused = UUID.randomUUID();
		Before before = before(f, refused);
		assertRefused(upload(f, refused, null, AnalysisScope.ORG, ImportMode.STAGE, doc), f, refused, before);

		resetLimits();
		UUID imported = UUID.randomUUID();
		ImportSummary s = upload(f, imported, null, AnalysisScope.ORG, ImportMode.STAGE, doc);
		assertNotRefused(s);
		List<VexStatementProposalData> rows = proposalsOf(imported);
		assertEquals(3, rows.size());
		assertEquals(Set.of(location(purl("a"))), locationsOf(rows));
		assertEquals(1, rows.stream().map(VexStatementProposalData::getSourceStatementHash).distinct().count());
		assertEquals(1, withStatus(rows, ProposalStatus.PENDING).size());
		assertEquals(2, withStatus(rows, ProposalStatus.SUPERSEDED).size());
	}

	private static List<VexStatementProposalData> atScope(List<VexStatementProposalData> rows, AnalysisScope scope) {
		return rows.stream().filter(p -> p.getScope() == scope).toList();
	}
}
