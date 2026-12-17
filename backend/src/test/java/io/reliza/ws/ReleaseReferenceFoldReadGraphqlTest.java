/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.service.ComponentDuplicateRepairService;
import io.reliza.service.ComponentDuplicateRepairService.RepairSummary;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.VcsRepositoryService;

/**
 * Release references read after a release moved to another component (TPF-306, design 3.7 step 5 and 3.9; tests
 * T-2070 and T-2071): after the duplicate-component repair, visibility and listing follow the component that holds
 * the release now and a range stays on the folded member; a link whose component copy is stale is served to no one.
 */
class ReleaseReferenceFoldReadGraphqlTest extends ReleaseReferenceReadTestBase {

	private static final String DESCRIBES = "DESCRIBES";
	private static final String DERIVED_FROM = "DERIVED_FROM";

	@Autowired private VcsRepositoryService vcsRepositoryService;
	@Autowired private ComponentDuplicateRepairService repairService;
	@Autowired private SharedReleaseService sharedReleaseService;

	/** Two components of one name on one repository and path, L the older: the repair's group. */
	private record Duplicates(UUID l, UUID x) {}

	private Duplicates duplicates(UUID org) throws RelizaException {
		String slug = suffix();
		UUID vcs = vcsRepositoryService.getVcsRepositoryByUri(org, "github.com/it-tpf306/" + slug, null, null, true, WU)
				.get().getUuid();
		UUID l = repoComponent(org, vcs, "tpf306-svc-" + slug);
		UUID x = repoComponent(org, vcs, "tpf306-svc-" + slug);
		return new Duplicates(l, x);
	}

	private UUID repoComponent(UUID org, UUID vcs, String name) throws RelizaException {
		UUID uuid = componentService.createComponent(CreateComponentDto.builder()
				.organization(org).name(name).type(ComponentType.COMPONENT).vcs(vcs).repoPath("svc/app")
				.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		// created_date picks the leader: keep the two instants apart
		try { Thread.sleep(10); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
		return uuid;
	}

	@Test
	void t2070_afterAFoldTheLinksFollowTheComponentThatHoldsTheReleaseNow() throws Exception {
		World w = world();
		Duplicates dup = duplicates(w.org());
		release(w.org(), dup.l(), "1.0.0");
		UUID x200 = release(w.org(), dup.x(), "2.0.0");
		UUID x300 = release(w.org(), dup.x(), "3.0.0");
		UUID one = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, dup.x(), x200);
		UUID two = rangeLink(w.org(), w.d1(), w.d(), dup.x(), "vers:semver/>=2.0.0");
		UUID three = pinLink(w.org(), x300, dup.x(), ReleaseReferenceType.DERIVED_FROM, w.d(), w.d1());
		UUID four = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, dup.x(), x300);
		releaseReferenceService.archive(four, w.d(), dup.x(), WU);
		RepairSummary summary = repairService.repairOrganization(w.org(), WU);
		assertEquals(2, summary.releasesFolded());
		assertEquals(1, summary.componentsArchived());

		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, dup.l(), PermissionType.READ_ONLY)));
		List<Map<String, Object>> a = toReleaseLinks(x200, DESCRIBES);
		assertEquals(List.of(one), uuids(a));
		assertEquals(dup.l(), componentUuid(a.get(0), "targetComponent"));
		assertEquals(List.of(one), toComponentPage(dup.l(), DESCRIBES, null, null).uuids());
		assertEquals(List.of(one), uuids(ofSourceLinks(w.d1())));
		List<Map<String, Object>> derived = toReleaseLinks(w.d1(), DERIVED_FROM);
		assertEquals(List.of(three), uuids(derived));
		assertEquals(dup.l(), componentUuid(derived.get(0), "sourceComponent"));

		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, dup.x(), PermissionType.READ_ONLY)));
		List<Map<String, Object>> b = ofSourceLinks(w.d1());
		assertEquals(List.of(two), uuids(b));
		assertEquals("ARCHIVED", componentField(b.get(0), "targetComponent", "status"));
		assertEquals("RESOLVED", scopeOf(b.get(0)).get("state"));
		assertEquals(0, scopeOf(b.get(0)).get("tested"));
		assertEquals(0, scopeOf(b.get(0)).get("total"));
		assertEquals(List.of(two), toComponentPage(dup.x(), DESCRIBES, null, null).uuids());
		assertTrue(toReleaseLinks(w.d1(), DERIVED_FROM).isEmpty());

		signInAs(admin(w.org()));
		assertEquals(List.of(one), uuids(toReleaseLinks(x200, DESCRIBES)));
		assertEquals(Set.of(one, two), Set.copyOf(uuids(ofSourceLinks(w.d1()))));
	}

	@Test
	void t2071_aLinkWhoseComponentCopyIsStaleIsServedToNoOne() throws Exception {
		World w = world();
		UUID s1 = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		UUID s2 = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		UUID s = release(w.org(), s1, "1.0.0");
		UUID describes = pinLink(w.org(), s, s1, ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID derived = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DERIVED_FROM, s1, s);

		Release row = sharedReleaseService.getRelease(s).orElseThrow();
		ReleaseData rd = ReleaseData.dataFromRecord(row);
		Branch s2Base = branchService.getBaseBranchOfComponent(s2).orElseThrow();
		rd.repointToComponentBranch(s2, s2Base.getUuid());
		ossReleaseService.saveRelease(row, rd, WU, false);
		UUID second = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());

		signInAs(admin(w.org()));
		assertTrue(ofSourceLinks(s).isEmpty());
		assertEquals(List.of(second), uuids(toReleaseLinks(w.p100(), DESCRIBES)));
		assertEquals(List.of(second), toComponentPage(w.p(), DESCRIBES, null, null).uuids());
		assertTrue(toReleaseLinks(s, DERIVED_FROM).isEmpty());
		assertEquals(List.of(second), uuids(ofSourceLinks(w.d1())), "the stale DERIVED_FROM link " + derived
				+ " and DESCRIBES link " + describes + " are left out");
	}
}
