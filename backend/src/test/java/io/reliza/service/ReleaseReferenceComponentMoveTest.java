/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.service.ComponentDuplicateRepairService.RepairSummary;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * Release references when a component moves under them (TPF-306, design 3.6 and 3.9; tests T-2068, T-2069 and
 * T-2072): the duplicate-component repair re-points the links of a folded member in place, leaves them alone when it
 * does not fold, and the service compares the components the caller was authorized on with the row it locks.
 */
@SpringBootTest(classes = {App.class})
class ReleaseReferenceComponentMoveTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	@Autowired private ComponentService componentService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private BranchService branchService;
	@Autowired private ReleaseService releaseService;
	@Autowired private OssReleaseService ossReleaseService;
	@Autowired private VcsRepositoryService vcsRepositoryService;
	@Autowired private ComponentDuplicateRepairService repairService;
	@Autowired private ReleaseReferenceService releaseReferenceService;
	@Autowired private TestInitializer testInitializer;
	@Autowired private JdbcTemplate jdbc;

	/** An organization with a document component D and release d1, and two components L and X. */
	private record Fx(UUID org, UUID d, UUID d1, UUID l, UUID x) {}

	/** With {@code duplicates}, L and X share a repository, a path and a name, L the older: the repair's group. */
	private Fx fx(boolean duplicates) throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String slug = UUID.randomUUID().toString().substring(0, 8);
		UUID vcs = vcsRepositoryService.getVcsRepositoryByUri(org, "github.com/it-tpf306/" + slug, null, null, true, WU)
				.get().getUuid();
		UUID d = componentService.createComponent(CreateComponentDto.builder()
				.name("tpf306-doc-" + slug).organization(org).type(ComponentType.COMPONENT)
				.versionSchema("semver").featureBranchVersioning("Branch.Micro")
				.identifiers(List.of(new RearmIdentifier(RearmIdentifierType.SPECIFICATION,
						RearmSpecificationType.ARCHITECTURE.name())))
				.build(), WU).getUuid();
		UUID d1 = release(org, d, "1.0.0");
		UUID l = component(org, vcs, duplicates ? "tpf306-svc-" + slug : "tpf306-l-" + slug,
				duplicates ? "svc/app" : "svc/l");
		UUID x = component(org, vcs, duplicates ? "tpf306-svc-" + slug : "tpf306-x-" + slug,
				duplicates ? "svc/app" : "svc/x");
		return new Fx(org, d, d1, l, x);
	}

	private UUID component(UUID org, UUID vcs, String name, String repoPath) throws RelizaException {
		UUID uuid = componentService.createComponent(CreateComponentDto.builder()
				.organization(org).name(name).type(ComponentType.COMPONENT).vcs(vcs).repoPath(repoPath)
				.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		// created_date picks the leader: keep the two instants apart
		try { Thread.sleep(10); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
		return uuid;
	}

	private UUID release(UUID org, UUID component, String version) throws RelizaException {
		Branch branch = branchService.findBranchByName(component, "main", true, WU).get();
		return ossReleaseService.createRelease(ReleaseDto.builder()
				.component(component).branch(branch.getUuid()).org(org)
				.status(ReleaseData.ReleaseStatus.ACTIVE).lifecycle(ReleaseData.ReleaseLifecycle.ASSEMBLED)
				.version(version).build(), WU).getUuid();
	}

	private UUID pin(Fx fx, UUID source, UUID sourceComponent, ReleaseReferenceType type, UUID targetComponent,
			UUID targetRelease) {
		return releaseReferenceService.create(fx.org(), new ReleaseReferenceInput(source, null, null, type, targetComponent,
				targetRelease, null, null, null), sourceComponent, WU).uuid();
	}

	private String key(UUID link, String key) {
		return jdbc.queryForObject("SELECT record_data->>? FROM rearm.release_references WHERE uuid = ?", String.class,
				key, link);
	}

	/** Everything of a row and the number of its audit rows. */
	private Map<String, Object> state(UUID link) {
		return jdbc.queryForMap("SELECT revision, last_updated_date, record_data::text AS record,"
				+ " (SELECT count(*) FROM rearm.audit a WHERE a.entity_uuid = rr.uuid) AS audits"
				+ " FROM rearm.release_references rr WHERE uuid = ?", link);
	}

	private int rowsOfOrg(UUID org) {
		return jdbc.queryForObject("SELECT count(*) FROM rearm.release_references WHERE record_data->>'org' = ?",
				Integer.class, org.toString());
	}

	private StatusEnum componentStatus(UUID uuid) {
		return ComponentData.dataFromRecord(getComponentService.getComponent(uuid).orElseThrow()).getStatus();
	}

	@Test
	void t2068_theFoldRepointsTheLinksOfTheMemberInPlace() throws Exception {
		Fx fx = fx(true);
		release(fx.org(), fx.l(), "1.0.0");
		UUID x200 = release(fx.org(), fx.x(), "2.0.0");
		UUID x300 = release(fx.org(), fx.x(), "3.0.0");
		UUID one = pin(fx, fx.d1(), fx.d(), ReleaseReferenceType.DESCRIBES, fx.x(), x200);
		UUID two = releaseReferenceService.create(fx.org(), new ReleaseReferenceInput(fx.d1(), null, null,
				ReleaseReferenceType.DESCRIBES, fx.x(), null, "vers:semver/>=2.0.0", null, null), fx.d(), WU).uuid();
		UUID three = pin(fx, x300, fx.x(), ReleaseReferenceType.DERIVED_FROM, fx.d(), fx.d1());
		UUID four = pin(fx, fx.d1(), fx.d(), ReleaseReferenceType.DESCRIBES, fx.x(), x300);
		releaseReferenceService.archive(four, fx.d(), fx.x(), WU);
		Map<UUID, Map<String, Object>> before = Map.of(one, state(one), two, state(two), three, state(three),
				four, state(four));

		RepairSummary s = repairService.repairOrganization(fx.org(), WU);
		assertEquals(2, s.releasesFolded());
		assertEquals(1, s.componentsArchived());

		assertEquals(fx.l().toString(), key(one, "targetComponent"));
		assertEquals(fx.l().toString(), key(four, "targetComponent"));
		assertEquals(fx.l().toString(), key(three, "sourceComponent"));
		assertEquals(fx.d().toString(), key(three, "targetComponent"));
		assertEquals(fx.x().toString(), key(two, "targetComponent"), "a range stays on the component it was written for");
		assertEquals(fx.d().toString(), key(two, "sourceComponent"));
		for (UUID live : List.of(one, two, three)) assertEquals("ACTIVE", key(live, "status"));
		assertEquals("ARCHIVED", key(four, "status"));
		for (Map.Entry<UUID, Map<String, Object>> e : before.entrySet()) {
			Map<String, Object> after = state(e.getKey());
			assertEquals(e.getValue().get("revision"), after.get("revision"));
			assertEquals(e.getValue().get("last_updated_date"), after.get("last_updated_date"));
			assertEquals(e.getValue().get("audits"), after.get("audits"));
		}
	}

	@Test
	void t2069_noFoldNoRepoint() throws Exception {
		Fx fx = fx(true);
		release(fx.org(), fx.l(), "1.0.0");
		release(fx.org(), fx.l(), "2.0.0");
		UUID x200 = release(fx.org(), fx.x(), "2.0.0");
		UUID x300 = release(fx.org(), fx.x(), "3.0.0");
		UUID one = pin(fx, fx.d1(), fx.d(), ReleaseReferenceType.DESCRIBES, fx.x(), x200);
		UUID three = pin(fx, x300, fx.x(), ReleaseReferenceType.DERIVED_FROM, fx.d(), fx.d1());
		Map<String, Object> oneBefore = state(one);
		Map<String, Object> threeBefore = state(three);

		RepairSummary s = repairService.repairOrganization(fx.org(), WU);
		assertEquals(1, s.conflictGroups());
		assertEquals(0, s.releasesFolded());
		assertEquals(StatusEnum.ARCHIVED, componentStatus(fx.x()));
		assertEquals(2, releaseService.listReleasesByComponent(fx.x()).size());
		assertEquals(oneBefore, state(one));
		assertEquals(threeBefore, state(three));
	}

	@Test
	void t2072_theServiceComparesTheAuthorizedComponentsWithTheLockedRow() throws Exception {
		Fx fx = fx(false);
		UUID l100 = release(fx.org(), fx.l(), "1.0.0");
		UUID x200 = release(fx.org(), fx.x(), "2.0.0");
		UUID link = pin(fx, fx.d1(), fx.d(), ReleaseReferenceType.DESCRIBES, fx.l(), l100);

		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.archive(link, fx.x(), fx.l(), WU));
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.archive(link, fx.d(), fx.x(), WU));
		assertEquals("ACTIVE", key(link, "status"));
		assertEquals(0, (int) state(link).get("revision"));
		releaseReferenceService.archive(link, fx.d(), fx.l(), WU);
		assertEquals("ARCHIVED", key(link, "status"));

		int rows = rowsOfOrg(fx.org());
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.create(fx.org(),
				new ReleaseReferenceInput(fx.d1(), null, null, ReleaseReferenceType.DESCRIBES, fx.l(), l100, null, null, null),
				fx.x(), WU));
		assertEquals(rows, rowsOfOrg(fx.org()));

		UUID r = pin(fx, fx.d1(), fx.d(), ReleaseReferenceType.DESCRIBES, fx.l(), l100);
		rows = rowsOfOrg(fx.org());
		// (a) everything of R matches the input but its stored source component
		jdbc.update("UPDATE rearm.release_references SET record_data = jsonb_set(record_data, '{sourceComponent}',"
				+ " to_jsonb(?::text)) WHERE uuid = ?", fx.x().toString(), r);
		Map<String, Object> before = state(r);
		ReleaseReferenceRefusedException a = assertThrows(ReleaseReferenceRefusedException.class,
				() -> releaseReferenceService.create(fx.org(), new ReleaseReferenceInput(fx.d1(), null, null,
						ReleaseReferenceType.DESCRIBES, fx.l(), null, "vers:semver/>=1.0.0", null, r), fx.d(), WU));
		assertEquals(Reason.REPLACES_MISMATCH, a.getReason());
		assertEquals(before, state(r));
		assertEquals(rows, rowsOfOrg(fx.org()));

		// (b) R untouched, sitting on L; the pair authorized is (D, X)
		jdbc.update("UPDATE rearm.release_references SET record_data = jsonb_set(record_data, '{sourceComponent}',"
				+ " to_jsonb(?::text)) WHERE uuid = ?", fx.d().toString(), r);
		before = state(r);
		ReleaseReferenceRefusedException b = assertThrows(ReleaseReferenceRefusedException.class,
				() -> releaseReferenceService.create(fx.org(), new ReleaseReferenceInput(fx.d1(), null, null,
						ReleaseReferenceType.DESCRIBES, fx.x(), x200, null, null, r), fx.d(), WU));
		assertEquals(Reason.REPLACES_MISMATCH, b.getReason());
		assertEquals(before, state(r));
		assertEquals("ACTIVE", key(r, "status"));
		assertEquals(rows, rowsOfOrg(fx.org()));
	}
}
