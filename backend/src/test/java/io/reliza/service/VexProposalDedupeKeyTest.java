/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SourceFormat;
import io.reliza.model.VexStatementProposal;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.ws.App;

/**
 * The real SQL of the proposal dedupe, called directly: both finders and the stored-row count keep
 * every part of the key (organization, artifact, statement hash, scope, scope uuid and, for the
 * six-part finder, the location with null and blank kept apart), return rows of any status in
 * uuid order, and createProposal and markSuperseded supersede through them without failing for
 * the number of rows they find.
 */
@SpringBootTest(classes = {App.class})
public class VexProposalDedupeKeyTest extends VexProposalImportTestBase {

	private static final String H1 = "hash-one";
	private static final String H2 = "hash-two";
	private static final String H3 = "hash-three";

	/** One key: the organization, the artifact and a target. Each test makes its own. */
	private record Key(UUID org, UUID artifact, UUID target) {
		static Key fresh() {
			return new Key(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
		}
	}

	private VexStatementProposalData data(UUID org, UUID artifact, String hash, AnalysisScope scope, UUID target,
			String location) {
		return VexStatementProposalData.createVexStatementProposalData(
				org, artifact, SourceFormat.OPENVEX, hash, "{}", scope, target,
				location, "pkg:maven/x/y@1.2.3", LocationType.PURL,
				"CVE-2026-1", List.of(), FindingType.VULNERABILITY,
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE,
				"details", VulnerabilitySeverity.MEDIUM, List.of(), null, null, List.of(),
				null, null, null);
	}

	private VexStatementProposalData data(Key k, String hash, String location) {
		return data(k.org(), k.artifact(), hash, AnalysisScope.RELEASE, k.target(), location);
	}

	/** Writes a row straight to the table, as it is (no dedupe), and returns its uuid. */
	private UUID seed(VexStatementProposalData d, ProposalStatus status, UUID uuid) {
		d.setUuid(uuid);
		d.setStatus(status);
		VexStatementProposal e = new VexStatementProposal();
		e.setUuid(uuid);
		e.setRecordData(d.toRecordData());
		proposalRepository.save((VexStatementProposal) WhoUpdated.injectWhoUpdatedData(e, WU));
		return uuid;
	}

	private UUID seed(VexStatementProposalData d, ProposalStatus status) {
		return seed(d, status, UUID.randomUUID());
	}

	private static Set<UUID> uuids(List<VexStatementProposal> rows) {
		return rows.stream().map(VexStatementProposal::getUuid).collect(Collectors.toCollection(LinkedHashSet::new));
	}

	private List<VexStatementProposal> five(Key k, String hash, AnalysisScope scope, UUID target) {
		return proposalRepository.findForDedupe(k.org().toString(), k.artifact().toString(), hash, scope.name(),
				target.toString());
	}

	private List<VexStatementProposal> six(Key k, String hash, AnalysisScope scope, UUID target, String location) {
		return proposalRepository.findForDedupeAtLocation(k.org().toString(), k.artifact().toString(), hash,
				scope.name(), target.toString(), location, "CVE-2026-1");
	}

	/** Seeds a row at every part of the key that differs by one, all at the location "L1". */
	private void seedNeighbours(Key k) {
		seed(data(UUID.randomUUID(), k.artifact(), H1, AnalysisScope.RELEASE, k.target(), "L1"), ProposalStatus.PENDING);
		seed(data(k.org(), UUID.randomUUID(), H1, AnalysisScope.RELEASE, k.target(), "L1"), ProposalStatus.PENDING);
		seed(data(k.org(), k.artifact(), H2, AnalysisScope.RELEASE, k.target(), "L1"), ProposalStatus.PENDING);
		seed(data(k.org(), k.artifact(), H1, AnalysisScope.BRANCH, k.target(), "L1"), ProposalStatus.PENDING);
		seed(data(k.org(), k.artifact(), H1, AnalysisScope.RELEASE, UUID.randomUUID(), "L1"), ProposalStatus.PENDING);
	}

	/** Both finders keep org, artifact, hash, scope and scope uuid; the six-part one keeps the location too. */
	@Test
	public void theFindersKeepEveryPartOfTheKey() {
		Key k = Key.fresh();
		UUID atL1 = seed(data(k, H1, "L1"), ProposalStatus.PENDING);
		UUID atL2 = seed(data(k, H1, "L2"), ProposalStatus.ACCEPTED);
		UUID atNull = seed(data(k, H1, null), ProposalStatus.REJECTED);
		UUID atBlank = seed(data(k, H1, ""), ProposalStatus.SUPERSEDED);
		UUID atSpace = seed(data(k, H1, " "), ProposalStatus.PENDING);
		seedNeighbours(k);

		assertEquals(Set.of(atL1, atL2, atNull, atBlank, atSpace), uuids(five(k, H1, AnalysisScope.RELEASE, k.target())));
		assertEquals(Set.of(atL1), uuids(six(k, H1, AnalysisScope.RELEASE, k.target(), "L1")));
		assertEquals(Set.of(atL2), uuids(six(k, H1, AnalysisScope.RELEASE, k.target(), "L2")));
		assertEquals(Set.of(atNull), uuids(six(k, H1, AnalysisScope.RELEASE, k.target(), null)));
		assertEquals(Set.of(atBlank), uuids(six(k, H1, AnalysisScope.RELEASE, k.target(), "")));
		assertEquals(Set.of(atSpace), uuids(six(k, H1, AnalysisScope.RELEASE, k.target(), " ")));
		assertEquals(Set.of(), uuids(six(k, H1, AnalysisScope.RELEASE, k.target(), "l1")));
		assertEquals(Set.of(), uuids(six(k, H1, AnalysisScope.RELEASE, k.target(), "L3")));
	}

	/** Each part of the key, changed on its own, finds none of the rows (and the six-part one the same). */
	@Test
	public void aKeyThatDiffersInOnePartFindsNothing() {
		Key k = Key.fresh();
		seed(data(k, H1, "L1"), ProposalStatus.PENDING);
		Key otherOrg = new Key(UUID.randomUUID(), k.artifact(), k.target());
		Key otherArtifact = new Key(k.org(), UUID.randomUUID(), k.target());
		Key otherTarget = new Key(k.org(), k.artifact(), UUID.randomUUID());

		assertEquals(0, five(otherOrg, H1, AnalysisScope.RELEASE, k.target()).size());
		assertEquals(0, six(otherOrg, H1, AnalysisScope.RELEASE, k.target(), "L1").size());
		assertEquals(0, five(otherArtifact, H1, AnalysisScope.RELEASE, k.target()).size());
		assertEquals(0, six(otherArtifact, H1, AnalysisScope.RELEASE, k.target(), "L1").size());
		assertEquals(0, five(k, H2, AnalysisScope.RELEASE, k.target()).size());
		assertEquals(0, six(k, H2, AnalysisScope.RELEASE, k.target(), "L1").size());
		assertEquals(0, five(k, H1, AnalysisScope.COMPONENT, k.target()).size());
		assertEquals(0, six(k, H1, AnalysisScope.COMPONENT, k.target(), "L1").size());
		assertEquals(0, five(otherTarget, H1, AnalysisScope.RELEASE, otherTarget.target()).size());
		assertEquals(0, six(k, H1, AnalysisScope.RELEASE, otherTarget.target(), "L1").size());
		assertEquals(1, five(k, H1, AnalysisScope.RELEASE, k.target()).size());
		assertEquals(1, six(k, H1, AnalysisScope.RELEASE, k.target(), "L1").size());
	}

	/** Several rows are normal: both finders return all of them, in uuid order whatever the insert order. */
	@Test
	public void theFindersReturnEveryRowInUuidOrder() {
		Key k = Key.fresh();
		List<UUID> ascending = new ArrayList<>();
		for (int i = 1; i <= 5; i++) ascending.add(UUID.fromString("00000000-0000-4000-8000-00000000000" + i));
		List<Integer> insertOrder = List.of(5, 3, 1, 4, 2);
		for (int i : insertOrder) {
			seed(data(k, H1, "L1"), ProposalStatus.PENDING, ascending.get(i - 1));
		}

		List<UUID> five = five(k, H1, AnalysisScope.RELEASE, k.target()).stream().map(VexStatementProposal::getUuid).toList();
		List<UUID> six = six(k, H1, AnalysisScope.RELEASE, k.target(), "L1").stream().map(VexStatementProposal::getUuid).toList();

		assertEquals(ascending, five, "the five-part finder");
		assertEquals(ascending, six, "the six-part finder");
	}

	/** The count is per (hash, scope, scope uuid): every status, every location, only the given hashes. */
	@Test
	public void theCountIsPerStatementAndTargetOverEveryRow() {
		Key k = Key.fresh();
		UUID t2 = UUID.randomUUID();
		seed(data(k, H1, "L1"), ProposalStatus.PENDING);
		seed(data(k, H1, "L1"), ProposalStatus.ACCEPTED);
		seed(data(k, H1, "L2"), ProposalStatus.SUPERSEDED);
		seed(data(k, H1, null), ProposalStatus.REJECTED);
		seed(data(k.org(), k.artifact(), H1, AnalysisScope.RELEASE, t2, "L1"), ProposalStatus.PENDING);
		seed(data(k.org(), k.artifact(), H1, AnalysisScope.ORG, k.target(), "L1"), ProposalStatus.PENDING);
		seed(data(k.org(), k.artifact(), H1, AnalysisScope.ORG, k.target(), "L2"), ProposalStatus.SUPERSEDED);
		seed(data(k, H2, "L1"), ProposalStatus.PENDING);
		seed(data(k, H2, "L2"), ProposalStatus.PENDING);
		for (int i = 0; i < 5; i++) seed(data(k, H3, "L" + i), ProposalStatus.PENDING);
		for (int i = 0; i < 4; i++) {
			seed(data(UUID.randomUUID(), k.artifact(), H1, AnalysisScope.RELEASE, k.target(), "L" + i), ProposalStatus.PENDING);
			seed(data(k.org(), UUID.randomUUID(), H1, AnalysisScope.RELEASE, k.target(), "L" + i), ProposalStatus.PENDING);
		}

		Map<String, Long> both = counts(k, H1, H2);
		assertEquals(Map.of(
				H1 + "|RELEASE|" + k.target(), 4L,
				H1 + "|RELEASE|" + t2, 1L,
				H1 + "|ORG|" + k.target(), 2L,
				H2 + "|RELEASE|" + k.target(), 2L), both);
		assertEquals(Map.of(
				H1 + "|RELEASE|" + k.target(), 4L,
				H1 + "|RELEASE|" + t2, 1L,
				H1 + "|ORG|" + k.target(), 2L), counts(k, H1));
		assertEquals(Map.of(H3 + "|RELEASE|" + k.target(), 5L), counts(k, H3));
		assertEquals(Map.of(), counts(k, "no-such-hash"));
	}

	private Map<String, Long> counts(Key k, String... hashes) {
		Map<String, Long> out = new HashMap<>();
		for (var row : proposalRepository.countByStatementAndTarget(k.org().toString(), k.artifact().toString(), hashes)) {
			out.put(row.getSourceStatementHash() + "|" + row.getScope() + "|" + row.getScopeUuid(), row.getN());
		}
		return out;
	}

	private Map<UUID, ProposalStatus> statuses(UUID... uuids) {
		Map<UUID, ProposalStatus> out = new HashMap<>();
		for (UUID u : uuids) {
			out.put(u, VexStatementProposalData.dataFromRecord(proposalRepository.findById(u).orElseThrow()).getStatus());
		}
		return out;
	}

	/** createProposal supersedes the open rows at its own location only, null and blank locations apart. */
	@Test
	public void createProposalSupersedesOnlyTheOpenRowsAtItsLocation() throws Exception {
		Key k = Key.fresh();
		UUID l1a = seed(data(k, H1, "L1"), ProposalStatus.PENDING);
		UUID l1b = seed(data(k, H1, "L1"), ProposalStatus.PENDING);
		UUID l1c = seed(data(k, H1, "L1"), ProposalStatus.PENDING);
		UUID l1accepted = seed(data(k, H1, "L1"), ProposalStatus.ACCEPTED);
		UUID l1rejected = seed(data(k, H1, "L1"), ProposalStatus.REJECTED);
		UUID l2 = seed(data(k, H1, "L2"), ProposalStatus.PENDING);
		UUID atNull = seed(data(k, H1, null), ProposalStatus.PENDING);
		UUID atBlank = seed(data(k, H1, ""), ProposalStatus.PENDING);
		UUID otherHash = seed(data(k, H2, "L1"), ProposalStatus.PENDING);
		UUID otherTarget = seed(data(k.org(), k.artifact(), H1, AnalysisScope.RELEASE, UUID.randomUUID(), "L1"),
				ProposalStatus.PENDING);
		UUID otherScope = seed(data(k.org(), k.artifact(), H1, AnalysisScope.BRANCH, k.target(), "L1"),
				ProposalStatus.PENDING);
		UUID otherArtifact = seed(data(k.org(), UUID.randomUUID(), H1, AnalysisScope.RELEASE, k.target(), "L1"),
				ProposalStatus.PENDING);
		UUID otherOrg = seed(data(UUID.randomUUID(), k.artifact(), H1, AnalysisScope.RELEASE, k.target(), "L1"),
				ProposalStatus.PENDING);

		VexStatementProposalData created = assertDoesNotThrow(() -> proposalService.createProposal(data(k, H1, "L1"), WU));

		Map<UUID, ProposalStatus> after = statuses(l1a, l1b, l1c, l1accepted, l1rejected, l2, atNull, atBlank,
				otherHash, otherTarget, otherScope, otherArtifact, otherOrg, created.getUuid());
		assertEquals(ProposalStatus.SUPERSEDED, after.get(l1a));
		assertEquals(ProposalStatus.SUPERSEDED, after.get(l1b));
		assertEquals(ProposalStatus.SUPERSEDED, after.get(l1c));
		assertEquals(ProposalStatus.ACCEPTED, after.get(l1accepted));
		assertEquals(ProposalStatus.REJECTED, after.get(l1rejected));
		for (UUID untouched : List.of(l2, atNull, atBlank, otherHash, otherTarget, otherScope, otherArtifact, otherOrg)) {
			assertEquals(ProposalStatus.PENDING, after.get(untouched), "untouched " + untouched);
		}
		assertEquals(ProposalStatus.PENDING, after.get(created.getUuid()));
		for (UUID u : List.of(l1a, l1b, l1c)) {
			assertNotNull(VexStatementProposalData.dataFromRecord(proposalRepository.findById(u).orElseThrow()).getActedAt());
		}
		assertNull(VexStatementProposalData.dataFromRecord(proposalRepository.findById(l2).orElseThrow()).getActedAt());

		VexStatementProposalData again = assertDoesNotThrow(() -> proposalService.createProposal(data(k, H1, "L1"), WU));
		assertEquals(ProposalStatus.SUPERSEDED, statuses(created.getUuid()).get(created.getUuid()));
		assertEquals(ProposalStatus.PENDING, statuses(again.getUuid()).get(again.getUuid()));

		VexStatementProposalData nullLocation = proposalService.createProposal(data(k, H1, null), WU);
		Map<UUID, ProposalStatus> afterNull = statuses(atNull, atBlank, l2, nullLocation.getUuid());
		assertEquals(ProposalStatus.SUPERSEDED, afterNull.get(atNull));
		assertEquals(ProposalStatus.PENDING, afterNull.get(atBlank));
		assertEquals(ProposalStatus.PENDING, afterNull.get(l2));
		assertEquals(ProposalStatus.PENDING, afterNull.get(nullLocation.getUuid()));

		VexStatementProposalData blankLocation = proposalService.createProposal(data(k, H1, ""), WU);
		Map<UUID, ProposalStatus> afterBlank = statuses(atBlank, nullLocation.getUuid(), blankLocation.getUuid());
		assertEquals(ProposalStatus.SUPERSEDED, afterBlank.get(atBlank));
		assertEquals(ProposalStatus.PENDING, afterBlank.get(nullLocation.getUuid()));
		assertEquals(ProposalStatus.PENDING, afterBlank.get(blankLocation.getUuid()));
	}

	/** markSuperseded takes every open row of the statement at the target, whatever the location. */
	@Test
	public void markSupersededTakesEveryOpenRowAtTheTargetWhateverTheLocation() throws Exception {
		Key k = Key.fresh();
		UUID l1a = seed(data(k, H1, "L1"), ProposalStatus.PENDING);
		UUID l1b = seed(data(k, H1, "L1"), ProposalStatus.PENDING);
		UUID l2 = seed(data(k, H1, "L2"), ProposalStatus.PENDING);
		UUID atNull = seed(data(k, H1, null), ProposalStatus.PENDING);
		UUID accepted = seed(data(k, H1, "L3"), ProposalStatus.ACCEPTED);
		UUID otherHash = seed(data(k, H2, "L1"), ProposalStatus.PENDING);
		UUID otherTarget = seed(data(k.org(), k.artifact(), H1, AnalysisScope.RELEASE, UUID.randomUUID(), "L1"),
				ProposalStatus.PENDING);
		UUID otherScope = seed(data(k.org(), k.artifact(), H1, AnalysisScope.BRANCH, k.target(), "L1"),
				ProposalStatus.PENDING);
		UUID otherArtifact = seed(data(k.org(), UUID.randomUUID(), H1, AnalysisScope.RELEASE, k.target(), "L1"),
				ProposalStatus.PENDING);
		UUID otherOrg = seed(data(UUID.randomUUID(), k.artifact(), H1, AnalysisScope.RELEASE, k.target(), "L1"),
				ProposalStatus.PENDING);

		assertDoesNotThrow(() -> proposalService.markSuperseded(k.org(), k.artifact(), H1, AnalysisScope.RELEASE,
				k.target(), WU));

		Map<UUID, ProposalStatus> after = statuses(l1a, l1b, l2, atNull, accepted, otherHash, otherTarget,
				otherScope, otherArtifact, otherOrg);
		for (UUID u : List.of(l1a, l1b, l2, atNull)) assertEquals(ProposalStatus.SUPERSEDED, after.get(u), "" + u);
		assertEquals(ProposalStatus.ACCEPTED, after.get(accepted));
		for (UUID u : List.of(otherHash, otherTarget, otherScope, otherArtifact, otherOrg)) {
			assertEquals(ProposalStatus.PENDING, after.get(u), "untouched " + u);
		}
	}
}
