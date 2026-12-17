/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.service.ComponentDuplicateRepairService.RepairSummary;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Release references, where the duplicate-component repair calls {@code componentFolded} (TPF-306, design 3.9, D15;
 * mutation round): once for a folded member, with the organization, the member and the leader in that order; after
 * the releases it moved were flushed and before the member is archived; never for a member archived without a fold.
 * The service is spied, and what the repair's transaction holds at the moment of the call is recorded.
 */
@SpringBootTest(classes = {App.class})
class ReleaseReferenceRepairOrderTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	@MockitoSpyBean private ReleaseReferenceService releaseReferenceService;
	@Autowired private ComponentService componentService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private BranchService branchService;
	@Autowired private OssReleaseService ossReleaseService;
	@Autowired private VcsRepositoryService vcsRepositoryService;
	@Autowired private ComponentDuplicateRepairService repairService;
	@Autowired private TestInitializer testInitializer;
	@Autowired private JdbcTemplate jdbc;
	@PersistenceContext private EntityManager entityManager;

	/** Two components of one organization that share a repository, a path and a name, L the older. */
	private record Fx(UUID org, UUID l, UUID x) {}

	private Fx fx() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String slug = UUID.randomUUID().toString().substring(0, 8);
		UUID vcs = vcsRepositoryService.getVcsRepositoryByUri(org, "github.com/it-tpf306/" + slug, null, null, true, WU)
				.get().getUuid();
		UUID l = component(org, vcs, "tpf306-svc-" + slug);
		UUID x = component(org, vcs, "tpf306-svc-" + slug);
		return new Fx(org, l, x);
	}

	private UUID component(UUID org, UUID vcs, String name) throws RelizaException {
		UUID uuid = componentService.createComponent(CreateComponentDto.builder()
				.organization(org).name(name).type(ComponentType.COMPONENT).vcs(vcs).repoPath("svc/app")
				.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		try { Thread.sleep(10); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
		return uuid;
	}

	private void release(UUID org, UUID component, String version) throws RelizaException {
		Branch branch = branchService.findBranchByName(component, "main", true, WU).get();
		ossReleaseService.createRelease(ReleaseDto.builder()
				.component(component).branch(branch.getUuid()).org(org)
				.status(ReleaseData.ReleaseStatus.ACTIVE).lifecycle(ReleaseData.ReleaseLifecycle.ASSEMBLED)
				.version(version).build(), WU);
	}

	private StatusEnum statusOf(UUID component) {
		return ComponentData.dataFromRecord(getComponentService.getComponent(component).orElseThrow()).getStatus();
	}

	@Test
	void theFoldIsToldOnceWithTheMemberAfterTheFlushAndBeforeTheMemberIsArchived() throws Exception {
		Fx fx = fx();
		release(fx.org(), fx.l(), "1.0.0");
		release(fx.org(), fx.x(), "2.0.0");
		List<Object> seen = new ArrayList<>();
		doAnswer(inv -> {
			seen.add(List.of(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)));
			seen.add(statusOf(fx.x()));
			seen.add(entityManager.unwrap(Session.class).isDirty());
			return inv.callRealMethod();
		}).when(releaseReferenceService).componentFolded(any(), any(), any());

		RepairSummary s = repairService.repairOrganization(fx.org(), WU);

		assertEquals(1, s.componentsArchived());
		assertEquals(StatusEnum.ARCHIVED, statusOf(fx.x()));
		assertEquals(3, seen.size(), "one call: " + seen);
		assertEquals(List.of(fx.org(), fx.x(), fx.l()), seen.get(0), "the organization, the member, the leader");
		assertEquals(StatusEnum.ACTIVE, seen.get(1), "the member is not archived yet");
		assertFalse((Boolean) seen.get(2), "the releases that moved were flushed first");
	}

	@Test
	void aMemberArchivedWithoutAFoldIsNotToldAndTheOthersOfThatGroupAreNot() throws Exception {
		Fx fx = fx();
		release(fx.org(), fx.l(), "1.0.0");
		release(fx.org(), fx.l(), "2.0.0");
		release(fx.org(), fx.x(), "2.0.0");
		RepairSummary s = repairService.repairOrganization(fx.org(), WU);
		assertEquals(1, s.conflictGroups());
		assertEquals(0, s.releasesFolded());
		assertEquals(StatusEnum.ARCHIVED, statusOf(fx.x()));
		assertEquals(0, mockingDetails(releaseReferenceService).getInvocations().stream()
				.filter(i -> "componentFolded".equals(i.getMethod().getName())).count(), "no fold is told");
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM rearm.release_references WHERE record_data->>'org' = ?",
				Integer.class, fx.org().toString()));
	}
}
