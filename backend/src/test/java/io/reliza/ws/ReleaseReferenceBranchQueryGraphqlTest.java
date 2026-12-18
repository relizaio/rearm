/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import graphql.ExecutionResult;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.service.ComponentDuplicateRepairService;
import io.reliza.service.ComponentDuplicateRepairService.RepairSummary;
import io.reliza.service.VcsRepositoryService;

/**
 * The query of the links of a branch and the visibility of branch links (TPF-352, design 3.6 (d); tests T-4530,
 * T-4531, T-4533 and T-4536): the links of a branch newest first with scope, resolved release and supersession, the
 * archived ones without them, one answer for a branch the caller cannot read in every state of the system, the
 * filter on both components, a grant on the branch alone, and the read after a fold of a duplicate component.
 */
class ReleaseReferenceBranchQueryGraphqlTest extends ReleaseReferenceReadTestBase {

	private static final String DESCRIBES = "DESCRIBES";

	@Autowired private VcsRepositoryService vcsRepositoryService;
	@Autowired private ComponentDuplicateRepairService repairService;

	private UserData reader(UUID org, UUID... components) throws Exception {
		Map<UUID, PermissionType> grants = new HashMap<>();
		for (UUID c : components) grants.put(c, PermissionType.READ_ONLY);
		return user(org, grants);
	}

	@Test
	void t4530_theLinksOfABranchNewestFirstLiveWithScopeAndArchivedWithout() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID releaseLink = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200());
		UUID first = branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		UUID second = branchLink(w.org(), b, w.d(), null, w.p(), null, "vers:semver/>=1.5.0");
		UUID gone = branchLink(w.org(), b, w.d(), null, w.p(), w.p150(), null);
		releaseReferenceService.archive(gone, w.d(), w.p(), WU);
		UUID releaseArchived = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150());
		releaseReferenceService.archive(releaseArchived, w.d(), w.p(), WU);
		signInAs(reader(w.org(), w.d(), w.p()));

		List<Map<String, Object>> live = ofSourceBranchLinks(b, null);
		assertEquals(List.of(second, first), uuids(live), "newest first, the release links of its releases left out");
		for (Map<String, Object> l : live) {
			assertEquals("BRANCH", l.get("sourceKind"));
			assertEquals(b, uuidField(l, "sourceBranch"));
			assertEquals(r1, uuidField(l, "source"));
			assertEquals("ASSEMBLED", l.get("minLifecycle"));
			assertEquals("CURRENT", l.get("supersession"));
		}
		assertEquals("RESOLVED", scopeOf(linkOf(live, first)).get("state"));
		assertEquals(List.of(w.p100()), scopeReleases(linkOf(live, first)));
		assertEquals(List.of(w.p200(), w.p150()), scopeReleases(linkOf(live, second)));

		List<Map<String, Object>> archived = ofSourceBranchLinks(b, "ARCHIVED");
		assertEquals(List.of(gone), uuids(archived));
		assertNull(archived.get(0).get("scope"));
		assertNull(archived.get(0).get("source"));
		assertNull(archived.get(0).get("supersession"));
		assertEquals(b, uuidField(archived.get(0), "sourceBranch"));

		List<Map<String, Object>> ofRelease = ofSourceLinks(r1, "ARCHIVED");
		assertEquals(List.of(releaseArchived), uuids(ofRelease), "an archived branch link is read by the branch query only");
		assertTrue(uuids(ofSourceLinks(r1)).containsAll(List.of(releaseLink, first, second)), "ACTIVE holds both kinds");
	}

	@Test
	void t4531_aBranchTheCallerCannotReadIsOneAnswerInEveryStateOfTheSystem() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		World other = world();
		UUID foreign = featureBranch(other.d());
		signInAs(reader(w.org(), w.p()));
		UUID readable = baseBranch(w.p());

		assertTrue(ofSourceBranch(readable, null).getErrors().isEmpty(), "the reader reads the branch of P");
		for (UUID branch : List.of(b, UUID.randomUUID(), foreign)) {
			assertEquals(NOT_AUTHORIZED, onlyError(ofSourceBranch(branch, null)));
		}
		try {
			licenseStatus.setSystemSealed(true);
			String forReadable = onlyError(ofSourceBranch(readable, null));
			assertTrue(forReadable.startsWith(SEALED), forReadable);
			assertFalse(forReadable.contains(NOT_AUTHORIZED), forReadable);
			assertEquals(forReadable, onlyError(ofSourceBranch(UUID.randomUUID(), null)));
		} finally {
			licenseStatus.setSystemSealed(false);
		}
	}

	@Test
	void t4533_aLinkIsServedOnlyToACallerWhoReadsBothComponents() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID hiddenTarget = product(w.org());
		UUID hiddenRelease = release(w.org(), hiddenTarget, "1.0.0");
		UUID visible = branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		UUID hidden = branchLink(w.org(), b, w.d(), null, hiddenTarget, hiddenRelease, null);

		signInAs(reader(w.org(), w.p()));
		assertEquals(List.of(), uuids(toReleaseLinks(w.p100(), DESCRIBES)), "a reader of the target alone");
		assertEquals(List.of(), toComponentPage(w.p(), DESCRIBES, null, null).uuids());

		signInAs(reader(w.org(), w.d(), w.p()));
		assertEquals(List.of(visible), uuids(toReleaseLinks(w.p100(), DESCRIBES)));
		assertEquals(List.of(visible), toComponentPage(w.p(), DESCRIBES, 1, null).uuids());

		signInAs(reader(w.org(), w.d()));
		assertEquals(List.of(), uuids(ofSourceBranchLinks(b, null)), "a reader of the source alone sees no link");
		assertEquals(List.of(), uuids(ofSourceLinks(r1)));

		signInAs(reader(w.org(), w.d(), w.p()));
		assertEquals(List.of(visible), uuids(ofSourceBranchLinks(b, null)), "the hidden one takes no place");
		assertFalse(uuids(ofSourceLinks(r1)).contains(hidden));

		UserData onBranch = granted(user(w.org(), Map.of()), w.org(), PermissionScope.BRANCH, b, PermissionType.READ_ONLY);
		signInAs(onBranch);
		assertEquals(List.of(), uuids(ofSourceBranchLinks(b, null)), "a grant on the branch alone passes the entry and sees no link");

		World other = world();
		UUID foreignBranch = featureBranch(other.d());
		UUID foreignLink = insertBranchLink(w.org(), "ACTIVE", foreignBranch, w.d(), w.p(), w.p150(), null);
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));
		assertFalse(uuids(toReleaseLinks(w.p150(), DESCRIBES)).contains(foreignLink), "a branch of another organization");
	}

	@Test
	void t4536_afterAFoldTheReleaseLinkFollowsTheLeaderAndTheBranchLinkStaysOnTheDuplicate() throws Exception {
		World w = world();
		String slug = suffix();
		UUID vcs = vcsRepositoryService.getVcsRepositoryByUri(w.org(), "github.com/it-tpf352/" + slug, null, null, true, WU)
				.get().getUuid();
		UUID leader = documentRepoComponent(w.org(), vcs, "tpf352-doc-" + slug);
		UUID member = documentRepoComponent(w.org(), vcs, "tpf352-doc-" + slug);
		UUID memberRelease = releaseAt(w.org(), member, baseBranch(member), "1.0.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID releaseLink = pinLink(w.org(), memberRelease, member, ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID branchLink = branchLink(w.org(), baseBranch(member), member, null, w.p(), w.p150(), null);
		UUID leaderRelease = releaseAt(w.org(), leader, baseBranch(leader), "2.0.0", ReleaseLifecycle.ASSEMBLED, 5);
		RepairSummary summary = repairService.repairOrganization(w.org(), WU);
		assertEquals(1, summary.releasesFolded());

		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));
		Map<String, Object> release = linkOf(toReleaseLinks(w.p100(), DESCRIBES), releaseLink);
		assertEquals(leader, componentUuid(release, "sourceComponent"));
		assertEquals("SUPERSEDED", release.get("supersession"), "computed in the leader's branch");
		assertEquals(leaderRelease, uuidField(release, "supersededBy"));
		Map<String, Object> branch = linkOf(toReleaseLinks(w.p150(), DESCRIBES), branchLink);
		assertEquals(member, componentUuid(branch, "sourceComponent"), "the branch link stays on the duplicate");
		assertNull(branch.get("source"));
		assertEquals("NOT_IN_EFFECT", branch.get("supersession"));
	}

	private UUID documentRepoComponent(UUID org, UUID vcs, String name) throws RelizaException {
		UUID uuid = componentService.createComponent(CreateComponentDto.builder()
				.organization(org).name(name).type(ComponentType.COMPONENT).vcs(vcs).repoPath("svc/app")
				.identifiers(List.of(new RearmIdentifier(RearmIdentifierType.SPECIFICATION,
						RearmSpecificationType.ARCHITECTURE.name())))
				.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		try { Thread.sleep(10); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
		return uuid;
	}
}
