/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.AnalysisScope;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;

/**
 * SAFE-72 architecture 4.2, g1-g9 (REQ-7200, REQ-7202, REQ-7203; g8 and g9 for mutants M-35 and M-36, the
 * scope gate of an accept): the hint through GraphQL with real grants.
 * P is a PENDING proposal for {@code <base>@3.3.0} uploaded on r2, R a REVIEWED rejection of the same level
 * for {@code <base>@3.2.0}; each test uses its own package base, and the base class gives each
 * test its own organization ({@code SafetyContextDataFetcherTestBase:101-107}).
 */
class SafetyContextDataFetcherVersionHintTest extends SafetyContextDataFetcherTestBase {

	private static final String HINT = "rejectedOnOtherVersion { version level otherVersionCount }";
	private static final String FIELDS = "uuid proposalStatus " + HINT;
	private static final String INBOX = "query($o: ID!, $s: ProposalStatus) { getSafetyContextProposals(org: $o, "
		+ "status: $s, limit: 500) { " + FIELDS + " } }";
	private static final String BY_RELEASE = "query($o: ID!, $r: ID!) { getSafetyContextProposalsByRelease(org: $o, "
		+ "release: $r, limit: 500) { " + FIELDS + " } }";
	private static final String BY_ARTIFACT = "query($o: ID!, $a: ID!) { getSafetyContextProposalsBySourceArtifact(org: $o, "
		+ "artifact: $a, limit: 500) { " + FIELDS + " } }";
	private static final String RECORDS = "query($o: ID!, $r: ID!) { getSafetyContextRecordsByRelease(org: $o, release: $r) "
		+ "{ uuid " + HINT + " } }";
	private static final String ACCEPT = "mutation($u: ID!) { acceptSafetyContextProposal(uuid: $u, comment: \"x\") { "
		+ FIELDS + " } }";
	private static final String REJECT = "mutation($u: ID!) { rejectSafetyContextProposal(uuid: $u, reason: \"x\") { "
		+ FIELDS + " } }";

	private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");
	private static final Instant T2 = Instant.parse("2026-12-02T10:00:00Z");

	private String base;
	private UUID mainBranch;
	private UserData admin;

	@BeforeEach
	void hintFixture() throws Exception {
		base = "pkg:generic/acme/pump-" + UUID.randomUUID().toString().substring(0, 8);
		mainBranch = branchService.findBranchByName(component, "main", true, WU).get().getUuid();
		admin = user(PermissionScope.ORGANIZATION, org.getUuid());
	}

	private SafetyContextProposalData proposal(String version, ProposalStatus status, AnalysisScope scope, UUID scopeUuid,
			UUID upload, Instant actedAt) {
		SafetyContextProposalData d = fill(new SafetyContextProposalData(), scope, scopeUuid, upload, base + "@" + version,
			"asset-" + UUID.randomUUID(), "Class C", 2);
		d.setLineageKey("lineage-" + UUID.randomUUID());
		d.setStatus(status);
		d.setMatchStatus(MatchStatus.MATCHED);
		d.setSourceArtifact(UUID.randomUUID());
		if (status == ProposalStatus.REJECTED) {
			d.setRejectKind(RejectKind.REVIEWED);
			d.setActedBy(UUID.randomUUID());
			d.setActedAt(actedAt);
		}
		return safetyContextService.saveProposal(d, WU);
	}

	/** P: PENDING, 3.3.0, COMPONENT scope, uploaded on r2. */
	private SafetyContextProposalData pending() {
		return proposal("3.3.0", ProposalStatus.PENDING, AnalysisScope.COMPONENT, component, r2, null);
	}

	/** R: a REVIEWED rejection of {@code version} at (scope, scopeUuid), uploaded on {@code upload}, at T1. */
	private SafetyContextProposalData rejected(String version, AnalysisScope scope, UUID scopeUuid, UUID upload) {
		return proposal(version, ProposalStatus.REJECTED, scope, scopeUuid, upload, T1);
	}

	private Map<String, Object> rowOf(UserData user, String query, Map<String, Object> vars, String field, UUID uuid) {
		return byUuid(rows(as(user, query, vars), field), uuid, null);
	}

	private Map<String, Object> byRelease(UserData user, UUID p) {
		return rowOf(user, BY_RELEASE, Map.of("o", org.getUuid().toString(), "r", r2.toString()),
			"getSafetyContextProposalsByRelease", p);
	}

	private Map<String, Object> inbox(UserData user, String status, UUID p) {
		return rowOf(user, INBOX, Map.of("o", org.getUuid().toString(), "s", status), "getSafetyContextProposals", p);
	}

	private static Map<String, Object> hint(String version, int others) {
		return Map.of("version", version, "level", "Class C", "otherVersionCount", others);
	}

	private static Object hintOf(Map<String, Object> row) {
		return row.get("rejectedOnOtherVersion");
	}

	/** A second component of the org with one release on its main branch; returns {component, release}. */
	private UUID[] secondComponent() throws Exception {
		UUID c2 = componentService.createComponent(CreateComponentDto.builder()
			.organization(org.getUuid()).name("safe72-" + UUID.randomUUID()).type(ComponentType.COMPONENT)
			.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		Branch main2 = branchService.findBranchByName(c2, "main", true, WU).get();
		UUID rel = ossReleaseService.createRelease(ReleaseDto.builder().component(c2).branch(main2.getUuid())
			.org(org.getUuid()).status(ReleaseData.ReleaseStatus.ACTIVE).lifecycle(ReleaseData.ReleaseLifecycle.DRAFT)
			.version("1.0.0").build(), WU).getUuid();
		return new UUID[] {c2, rel};
	}

	/** g1: the org admin sees the hint on PENDING and ACCEPTED proposals; a REJECTED row carries none. */
	@Test
	void g1_orgAdminPendingAcceptedAndRejected() throws Exception {
		SafetyContextProposalData r = rejected("3.2.0", AnalysisScope.COMPONENT, component, r1);
		SafetyContextProposalData p = pending();
		SafetyContextProposalData accepted = proposal("3.4.0", ProposalStatus.ACCEPTED, AnalysisScope.COMPONENT, component,
			r2, null);
		assertEquals(hint("3.2.0", 0), hintOf(inbox(admin, "PENDING", p.getUuid())));
		assertEquals(hint("3.2.0", 0), hintOf(inbox(admin, "ACCEPTED", accepted.getUuid())));
		assertNull(hintOf(inbox(admin, "REJECTED", r.getUuid())));
	}

	/** g2: a RELEASE-scope holder on r2 sees only rejections scoped to r2 (and uploaded on r2). */
	@Test
	void g2_releaseScopeHolder() throws Exception {
		UserData holder = user(PermissionScope.RELEASE, r2);
		SafetyContextProposalData p = pending();

		SafetyContextProposalData r = rejected("3.2.0", AnalysisScope.RELEASE, r1, r1);
		assertNull(hintOf(byRelease(holder, p.getUuid())), "RELEASE r1, uploaded on r1");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		r = rejected("3.2.0", AnalysisScope.COMPONENT, component, r1);
		assertNull(hintOf(byRelease(holder, p.getUuid())), "COMPONENT, uploaded on r1");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		r = rejected("3.2.0", AnalysisScope.RELEASE, r2, r2);
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(holder, p.getUuid())), "RELEASE r2, uploaded on r2");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		// d5 (a) alone: SC7 passes for anything uploaded on r2
		r = rejected("3.2.0", AnalysisScope.COMPONENT, component, r2);
		assertNull(hintOf(byRelease(holder, p.getUuid())), "COMPONENT, uploaded on r2");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		r = rejected("3.2.0", AnalysisScope.RELEASE, r1, r2);
		assertNull(hintOf(byRelease(holder, p.getUuid())), "RELEASE r1, uploaded on r2");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		// a RELEASE target that loads no release in the org fails for everyone but a global administrator
		rejected("3.2.0", AnalysisScope.RELEASE, UUID.randomUUID(), r2);
		assertNull(hintOf(byRelease(holder, p.getUuid())), "missing release target");
		assertNull(hintOf(byRelease(admin, p.getUuid())), "missing release target, org admin");
	}

	/** g3: a COMPONENT-scope holder sees rejections at its releases or its component, never BRANCH, ORG or another component. */
	@Test
	void g3_componentScopeHolder() throws Exception {
		UserData holder = user(PermissionScope.COMPONENT, component);
		UUID[] second = secondComponent();
		SafetyContextProposalData p = pending();

		SafetyContextProposalData r = rejected("3.2.0", AnalysisScope.RELEASE, r1, r1);
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(holder, p.getUuid())), "RELEASE r1");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		r = rejected("3.2.0", AnalysisScope.COMPONENT, component, r1);
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(holder, p.getUuid())), "COMPONENT");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		// d5 (a) alone: each uploaded on r1, so SC7 passes
		r = rejected("3.2.0", AnalysisScope.BRANCH, mainBranch, r1);
		assertNull(hintOf(byRelease(holder, p.getUuid())), "BRANCH");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		r = rejected("3.2.0", AnalysisScope.ORG, org.getUuid(), r1);
		assertNull(hintOf(byRelease(holder, p.getUuid())), "ORG");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		rejected("3.2.0", AnalysisScope.COMPONENT, second[0], r1);
		assertNull(hintOf(byRelease(holder, p.getUuid())), "COMPONENT of another component");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
	}

	/** g4: SC7 alone: a COMPONENT-scope rejection on the holder's component uploaded where the holder cannot read. */
	@Test
	void g4_sc7Alone() throws Exception {
		UserData holder = user(PermissionScope.COMPONENT, component);
		UUID[] second = secondComponent();
		SafetyContextProposalData p = pending();

		SafetyContextProposalData r = rejected("3.2.0", AnalysisScope.COMPONENT, component, second[1]);
		assertNull(hintOf(byRelease(holder, p.getUuid())), "uploaded on another component's release");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
		rejectAway(r);

		rejected("3.2.0", AnalysisScope.COMPONENT, component, UUID.randomUUID());
		assertNull(hintOf(byRelease(holder, p.getUuid())), "upload release does not load");
		assertEquals(hint("3.2.0", 0), hintOf(byRelease(admin, p.getUuid())));
	}

	/** g5: the choice and the count are made over the readable rejections only. */
	@Test
	void g5_selectionOverReadableOnly() throws Exception {
		UserData holder = user(PermissionScope.RELEASE, r2);
		SafetyContextProposalData p = pending();
		proposal("3.2.0", ProposalStatus.REJECTED, AnalysisScope.RELEASE, r1, r1, T2);
		proposal("3.1.0", ProposalStatus.REJECTED, AnalysisScope.RELEASE, r2, r2, T1);
		assertEquals(hint("3.1.0", 0), hintOf(byRelease(holder, p.getUuid())));
		assertEquals(hint("3.2.0", 1), hintOf(byRelease(admin, p.getUuid())));
	}

	/** g6: the accept and reject responses and the record rows carry no hint. */
	@Test
	void g6_mutationsAndRecordsCarryNone() throws Exception {
		User w = member();
		userService.setUserPermission(w.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
			PermissionType.READ_WRITE, List.of(PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ,
				PermissionFunction.FINDING_ANALYSIS_WRITE), null, WU);
		UserData writer = reload(w);
		rejected("3.2.0", AnalysisScope.COMPONENT, component, r1);
		SafetyContextProposalData toAccept = pending();
		SafetyContextProposalData toReject = proposal("3.4.0", ProposalStatus.PENDING, AnalysisScope.RELEASE, r2, r2, null);
		assertEquals(hint("3.2.0", 0), hintOf(inbox(writer, "PENDING", toAccept.getUuid())), "the list shows it");

		Map<String, Object> accepted = mutation(as(writer, ACCEPT, Map.of("u", toAccept.getUuid().toString())),
			"acceptSafetyContextProposal");
		assertEquals("ACCEPTED", accepted.get("proposalStatus"));
		assertNull(hintOf(accepted));
		Map<String, Object> rejectedRow = mutation(as(writer, REJECT, Map.of("u", toReject.getUuid().toString())),
			"rejectSafetyContextProposal");
		assertEquals("REJECTED", rejectedRow.get("proposalStatus"));
		assertNull(hintOf(rejectedRow));

		List<Map<String, Object>> records = rows(as(writer, RECORDS, Map.of("o", org.getUuid().toString(),
			"r", r2.toString())), "getSafetyContextRecordsByRelease");
		records.forEach(row -> assertNull(hintOf(row), row.toString()));
	}

	/** g7: the source-artifact list carries the hint. */
	@Test
	void g7_bySourceArtifact() throws Exception {
		rejected("3.2.0", AnalysisScope.COMPONENT, component, r1);
		SafetyContextProposalData p = pending();
		assertEquals(hint("3.2.0", 0), hintOf(rowOf(admin, BY_ARTIFACT, Map.of("o", org.getUuid().toString(),
			"a", p.getSourceArtifact().toString()), "getSafetyContextProposalsBySourceArtifact", p.getUuid())));
	}

	/** Moves a rejection out of the way of the next case: an UPLOAD_UNDONE rejection does not count. */
	private void rejectAway(SafetyContextProposalData r) {
		r.setRejectKind(RejectKind.UPLOAD_UNDONE);
		safetyContextService.saveProposal(r, WU);
	}

	/** A user with RESOURCE and Finding Analysis read+write at the org, able to accept proposals. */
	private UserData writer() throws Exception {
		User w = member();
		userService.setUserPermission(w.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
			PermissionType.READ_WRITE, List.of(PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ,
				PermissionFunction.FINDING_ANALYSIS_WRITE), null, WU);
		return reload(w);
	}

	/**
	 * SAFE-72 mutant M-35: a BRANCH-scoped proposal is gated like any non-COMPONENT, non-RELEASE
	 * scope (at the org), not mistaken for a component scope merely because it carries a scopeUuid.
	 */
	@Test
	void g8_branchScopeProposalAcceptedLikeOrgScope() throws Exception {
		UserData writer = writer();
		SafetyContextProposalData p = proposal("3.5.0", ProposalStatus.PENDING, AnalysisScope.BRANCH, mainBranch, r1, null);
		Map<String, Object> accepted = mutation(as(writer, ACCEPT, Map.of("u", p.getUuid().toString())),
			"acceptSafetyContextProposal");
		assertEquals("ACCEPTED", accepted.get("proposalStatus"));
	}

	/**
	 * SAFE-72 mutant M-36: a COMPONENT-scoped proposal whose component no longer exists must be
	 * refused exactly like a missing uuid, not crash with an uncaught exception from reading the
	 * empty Optional on the right side of an AND.
	 */
	@Test
	void g9_componentScopeProposalWithMissingComponentLooksUniformlyMissing() throws Exception {
		UserData writer = writer();
		SafetyContextProposalData p = proposal("3.5.0", ProposalStatus.PENDING, AnalysisScope.COMPONENT,
			UUID.randomUUID(), r1, null);
		ExecutionResult brokenComponent = as(writer, ACCEPT, Map.of("u", p.getUuid().toString()));
		ExecutionResult missing = as(writer, ACCEPT, Map.of("u", UUID.randomUUID().toString()));
		assertFalse(brokenComponent.getErrors().isEmpty(), "a missing component must still be refused");
		assertEquals(missing.getErrors().size(), brokenComponent.getErrors().size());
		assertEquals(missing.getErrors().get(0).getMessage(), brokenComponent.getErrors().get(0).getMessage(),
			"a proposal whose component cannot be found must look exactly like a missing uuid");
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> mutation(ExecutionResult r, String field) {
		assertEquals(List.of(), r.getErrors(), String.valueOf(r.getErrors()));
		return (Map<String, Object>) ((Map<String, Object>) r.getData()).get(field);
	}
}
