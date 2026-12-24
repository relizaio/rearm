/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.Invocation;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.model.AnalysisScope;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Organization;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextRecordRepository;
import io.reliza.service.AuthorizationService;

/**
 * SAFE-72 architecture 4.3, k1-k4 (REQ-7205): the reads the hint adds to one proposal list response,
 * counted on spies (so this class starts its own Spring context). The caller is an org admin by an
 * ORGANIZATION-scope grant, so the per-org predicates are built.
 */
class SafetyContextVersionHintReadCountIntegrationTest extends SafetyContextDataFetcherTestBase {

	@MockitoSpyBean SafetyContextProposalRepository spiedProposals;
	@MockitoSpyBean SafetyContextRecordRepository spiedRecords;
	@MockitoSpyBean AuthorizationService spiedAuthorization;

	private static final String HINT = "rejectedOnOtherVersion { version level otherVersionCount }";
	private static final String INBOX = "query($o: ID!, $s: ProposalStatus) { getSafetyContextProposals(org: $o, "
		+ "status: $s, limit: 500) { uuid " + HINT + " } }";
	private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");

	private UserData admin;
	private UUID mainBranch;

	@BeforeEach
	void countFixture() throws Exception {
		admin = user(PermissionScope.ORGANIZATION, org.getUuid());
		mainBranch = branchService.findBranchByName(component, "main", true, WU).get().getUuid();
	}

	private static String base() {
		return "pkg:generic/acme/pump-" + UUID.randomUUID().toString().substring(0, 8);
	}

	private SafetyContextProposalData proposal(String purl, ProposalStatus status, AnalysisScope scope, UUID scopeUuid,
			UUID upload) {
		SafetyContextProposalData d = fill(new SafetyContextProposalData(), scope, scopeUuid, upload, purl,
			"asset-" + UUID.randomUUID(), "Class C", 2);
		d.setLineageKey("lineage-" + UUID.randomUUID());
		d.setStatus(status);
		if (status == ProposalStatus.REJECTED) {
			d.setRejectKind(RejectKind.REVIEWED);
			d.setActedBy(UUID.randomUUID());
			d.setActedAt(T1);
		}
		return safetyContextService.saveProposal(d, WU);
	}

	private List<Map<String, Object>> inbox(String status) {
		return rows(as(admin, INBOX, Map.of("o", org.getUuid().toString(), "s", status)), "getSafetyContextProposals");
	}

	private long count(Object spy, String method) {
		return mockingDetails(spy).getInvocations().stream().filter(i -> i.getMethod().getName().equals(method)).count();
	}

	private List<Invocation> calls(Object spy, String method) {
		return mockingDetails(spy).getInvocations().stream().filter(i -> i.getMethod().getName().equals(method)).toList();
	}

	@SuppressWarnings("unchecked")
	private Set<UUID> listLightArguments() {
		Set<UUID> out = new HashSet<>();
		for (Invocation i : calls(sharedReleaseService, "getReleaseDataListLight")) {
			out.addAll((Collection<UUID>) i.getArgument(0));
		}
		return out;
	}

	private void clearSpies() {
		clearInvocations(spiedProposals, spiedRecords, spiedAuthorization, sharedReleaseService);
	}

	/** k1: one response over 40 candidates and 26 rejections at five kinds of target. */
	@Test
	void k1_oneResponseReadsOnceOverAllRows() throws Exception {
		String a = base();
		String b = base();
		List<SafetyContextProposalData> candidates = new ArrayList<>();
		for (String pkg : List.of(a, b)) {
			for (String v : List.of("3.3.0", "3.4.0")) {
				for (int i = 0; i < 10; i++) {
					candidates.add(proposal(pkg + "@" + v, ProposalStatus.PENDING, AnalysisScope.COMPONENT, component, r2));
				}
			}
		}
		// the baseline: the same query with no rejection in the org
		clearSpies();
		inbox("PENDING");
		long baseListLight = count(sharedReleaseService, "getReleaseDataListLight");
		long baseLight = count(sharedReleaseService, "getReleaseDataLight");
		long baseFull = count(sharedReleaseService, "getReleaseData");
		long baseAuth = count(spiedAuthorization, "isUserAuthorizedForObjectGraphQL");

		Branch main = branchService.findBranchByName(component, "main", true, WU).get();
		List<UUID> releaseTargets = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			UUID rel = release(main, "2.0." + i);
			releaseTargets.add(rel);
			proposal((i % 2 == 0 ? a : b) + "@" + (i % 4 < 2 ? "3.1.0" : "3.2.0"), ProposalStatus.REJECTED,
				AnalysisScope.RELEASE, rel, rel);
		}
		proposal(a + "@3.1.0", ProposalStatus.REJECTED, AnalysisScope.COMPONENT, component, r1);
		proposal(b + "@3.2.0", ProposalStatus.REJECTED, AnalysisScope.COMPONENT, component, r1);
		proposal(a + "@3.2.0", ProposalStatus.REJECTED, AnalysisScope.BRANCH, mainBranch, r1);
		proposal(b + "@3.1.0", ProposalStatus.REJECTED, AnalysisScope.BRANCH, UUID.randomUUID(), r1);
		proposal(a + "@3.2.0", ProposalStatus.REJECTED, AnalysisScope.ORG, org.getUuid(), r1);
		proposal(b + "@3.1.0", ProposalStatus.REJECTED, AnalysisScope.ORG, org.getUuid(), r1);
		// one MANUAL acceptance that passes level and time for the first RELEASE-scope rejection (a@3.1.0)
		SafetyContextRecordData acc = fill(new SafetyContextRecordData(), AnalysisScope.RELEASE, releaseTargets.get(0),
			releaseTargets.get(0), a + "@3.1.0", "asset-acc", "Class C", 2);
		acc.setAcceptedVia(AcceptedVia.MANUAL);
		acc.setAcceptedAt(Instant.now());
		safetyContextService.saveRecord(acc, WU);

		clearSpies();
		List<Map<String, Object>> rows = inbox("PENDING");

		verify(spiedProposals, times(1)).findRejectionsForPackageBases(anyString(), anyString(), anyString());
		verify(spiedRecords, times(1)).findManualAcceptancesForPackageBases(anyString(), anyString(), anyString());
		assertTrue(count(sharedReleaseService, "getReleaseData") <= baseFull, "no full release read for the hint");
		assertEquals(baseListLight + 1, count(sharedReleaseService, "getReleaseDataListLight"));
		Set<UUID> batched = listLightArguments();
		assertTrue(batched.containsAll(releaseTargets), batched.toString());
		assertTrue(!batched.contains(r2), "no proposal's upload release");
		assertEquals(baseLight, count(sharedReleaseService, "getReleaseDataLight"));
		for (Invocation i : calls(sharedReleaseService, "getReleaseDataLight")) {
			assertTrue(!releaseTargets.contains(i.getArgument(0)), "no single read of a rejection's release");
		}
		List<Invocation> readability = calls(spiedAuthorization, "releaseReadability");
		Set<List<Object>> pairs = new HashSet<>();
		for (Invocation i : readability) {
			PermissionFunction f = i.getArgument(2);
			assertTrue(f == PermissionFunction.FINDING_ANALYSIS_READ || f == PermissionFunction.RESOURCE, f.name());
			assertTrue(pairs.add(List.of(i.getArgument(1), f)), "once per (org, function): " + readability);
		}
		assertTrue(count(spiedAuthorization, "isUserAuthorizedForObjectGraphQL") <= baseAuth + 2,
			"one component check and one org gate");
		for (SafetyContextProposalData p : candidates) {
			assertNotNull(byUuid(rows, p.getUuid(), null).get("rejectedOnOtherVersion"), p.getComponentPurl());
		}
	}

	/** k2: the Rejected filter has no candidate: neither new read is made. */
	@Test
	void k2_rejectedFilterReadsNothing() throws Exception {
		String a = base();
		proposal(a + "@3.3.0", ProposalStatus.PENDING, AnalysisScope.COMPONENT, component, r2);
		proposal(a + "@3.2.0", ProposalStatus.REJECTED, AnalysisScope.COMPONENT, component, r1);
		clearSpies();
		List<Map<String, Object>> rows = inbox("REJECTED");
		assertEquals(1, rows.size());
		verify(spiedProposals, never()).findRejectionsForPackageBases(any(), any(), any());
		verify(spiedRecords, never()).findManualAcceptancesForPackageBases(any(), any(), any());
	}

	/** k3: pending proposals with no rejection of their package: one rejection read and nothing else. */
	@Test
	void k3_noRejectionNoFurtherRead() throws Exception {
		String a = base();
		for (int i = 0; i < 5; i++) proposal(a + "@3.3.0", ProposalStatus.PENDING, AnalysisScope.COMPONENT, component, r2);
		proposal(base() + "@3.2.0", ProposalStatus.REJECTED, AnalysisScope.COMPONENT, component, r1);
		clearSpies();
		List<Map<String, Object>> rows = inbox("PENDING");
		assertTrue(rows.stream().allMatch(r -> r.get("rejectedOnOtherVersion") == null), rows.toString());
		verify(spiedProposals, times(1)).findRejectionsForPackageBases(anyString(), anyString(), anyString());
		verify(spiedRecords, never()).findManualAcceptancesForPackageBases(any(), any(), any());
		verify(sharedReleaseService, never()).getReleaseDataListLight(any(), any());
	}

	/** k4: a RELEASE target of another org and a deleted upload release go through the one batch read. */
	@Test
	void k4_otherOrgTargetAndDeletedUploadRelease() throws Exception {
		Organization other = testInitializer.obtainOrganization();
		UUID otherComponent = componentService.createComponent(CreateComponentDto.builder()
			.organization(other.getUuid()).name("safe72-" + UUID.randomUUID()).type(ComponentType.COMPONENT)
			.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		Branch otherMain = branchService.findBranchByName(otherComponent, "main", true, WU).get();
		UUID otherRelease = ossReleaseService.createRelease(ReleaseDto.builder().component(otherComponent)
			.branch(otherMain.getUuid()).org(other.getUuid()).status(ReleaseData.ReleaseStatus.ACTIVE)
			.lifecycle(ReleaseData.ReleaseLifecycle.DRAFT).version("1.0.0").build(), WU).getUuid();
		UUID deleted = UUID.randomUUID();
		String a = base();
		String b = base();
		SafetyContextProposalData pa = proposal(a + "@3.3.0", ProposalStatus.PENDING, AnalysisScope.COMPONENT, component, r2);
		SafetyContextProposalData pb = proposal(b + "@3.3.0", ProposalStatus.PENDING, AnalysisScope.COMPONENT, component, r2);
		proposal(a + "@3.2.0", ProposalStatus.REJECTED, AnalysisScope.RELEASE, otherRelease, r1);
		proposal(b + "@3.2.0", ProposalStatus.REJECTED, AnalysisScope.COMPONENT, component, deleted);

		clearSpies();
		List<Map<String, Object>> rows = inbox("PENDING");

		verify(sharedReleaseService, times(1)).getReleaseDataListLight(any(), any());
		assertTrue(listLightArguments().containsAll(Set.of(otherRelease, deleted)), listLightArguments().toString());
		verify(sharedReleaseService, never()).getReleaseDataLight(otherRelease, org.getUuid());
		verify(sharedReleaseService, never()).getReleaseDataLight(deleted, org.getUuid());
		assertNull(byUuid(rows, pa.getUuid(), null).get("rejectedOnOtherVersion"), "RELEASE target of another org");
		assertEquals(Map.of("version", "3.2.0", "level", "Class C", "otherVersionCount", 0),
			byUuid(rows, pb.getUuid(), null).get("rejectedOnOtherVersion"), "deleted upload release, org-wide reader");
	}
}
