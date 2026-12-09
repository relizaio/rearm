/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.VersionResponse;
import io.reliza.common.oss.LicensingConstants;
import io.reliza.model.ApiKey;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.BranchData;
import io.reliza.model.Component;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.UserData;

/**
 * FDAW-99 (ARCHITECTURE round 1, section 4, rows 1 to 3): the release creates FDAW-87 left out. A
 * refused {@code addReleaseManual} that completes a PENDING release archives nothing (REQ-167); a
 * version mint refused while it records the build keeps no artifact row or attachment, the version
 * stays reserved for its head commit and a rebuild retry gets it (REQ-168); a mint on a branch the
 * call creates still answers a version, so the rule sits on {@code createReleaseFromVersion}, not on
 * the resolver. The releases here are PENDING or DRAFT, which request no auto-integrate worker; the
 * one release row compared twice is read with {@link #releaseRow} all the same.
 */
class RefusedReleaseCreateRollbackIntegrationTest extends RefusedReleaseWriteRollbackTestBase {

	private static final String ADD_MANUAL = "mutation($r: ReleaseInput!) { addReleaseManual(release: $r) { uuid } }";
	private static final String BOM_REFUSED = "CycloneDX JSON BOM has unrecognized or missing spec version. Supported versions: 1.0-1.7, 2.0";

	@Autowired private ComponentDataFetcher componentDataFetcher;

	@Test
	void aManualAddThatCompletesAPendingReleaseAndIsRefusedArchivesNothing() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Component c = component(org);
		UserData writer = orgWriter(org);
		UUID a = artifact(org.getUuid(), ArtifactType.BOM, BomFormat.CYCLONEDX, true);
		ExecutionResult made = addManual(writer, org.getUuid(), c, "99.1.1", "lifecycle", "PENDING",
				"artifacts", List.of(a.toString()));
		assertEquals(List.of(), made.getErrors());
		UUID pending = releaseOf(c, "99.1.1");
		assertEquals(ReleaseLifecycle.PENDING, lifecycle(pending));
		assertEquals(List.of(a), artifactsOf(pending));
		String releaseBefore = releaseRow(pending);
		String artifactBefore = row("artifacts", a);
		StatusEnum statusBefore = status(a);
		assertNotEquals(StatusEnum.ARCHIVED, statusBefore);

		ExecutionResult early = addManual(writer, org.getUuid(), c, "99.1.1", "artifacts", List.of(),
				"licenseExpression", REFUSED_LICENCE);
		assertEquals(LICENCE_REFUSED, errorMessage(early));
		assertEquals(artifactBefore, row("artifacts", a));
		assertEquals(releaseBefore, releaseRow(pending));

		// edition seam: CE's oss/OssReleaseService.updateRelease has no support-window block, so a PENDING completion
		// on CE does not apply eos/eol and has no such refusal; the licence refusal above and the completion below run on both
		if (!LicensingConstants.isOssEdition()) {
			ExecutionResult r = addManual(writer, org.getUuid(), c, "99.1.1", "artifacts", List.of(),
					"eos", "2031-01-02", "eol", "2031-01-01");
			assertEquals(EOS_AFTER_EOL, errorMessage(r));
			assertEquals(artifactBefore, row("artifacts", a));
			assertEquals(statusBefore, status(a));
			assertEquals(List.of(a), artifactsOf(pending));
			assertEquals(releaseBefore, releaseRow(pending));
			assertEquals(1, releaseRows(c, "99.1.1"));
		}

		ExecutionResult ok = addManual(writer, org.getUuid(), c, "99.1.1", "artifacts", List.of());
		assertEquals(List.of(), ok.getErrors());
		assertEquals(List.of(), artifactsOf(pending));
		assertEquals(StatusEnum.ARCHIVED, status(a));
		assertEquals(ReleaseLifecycle.DRAFT, lifecycle(pending));
		assertNotEquals(releaseBefore, releaseRow(pending));
		assertEquals(1, releaseRows(c, "99.1.1"));
	}

	@Test
	void aRefusedVersionMintKeepsNoRowOfItsReleasePartAndARebuildRetryGetsTheSameVersion() throws Exception {
		World w = world();
		ApiKey key = componentKey(w, w.b());
		UUID org = w.org().getUuid();
		UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();
		String uri = uri();
		String commit = commit();
		String head = commit();
		BranchData base = branchService.getBranchData(branchService.getBaseBranchOfComponent(w.b().getUuid())
				.orElseThrow().getUuid()).orElseThrow();
		long releasesBefore = count("SELECT count(*) FROM rearm.releases WHERE record_data->>'component' = ?",
				w.b().getUuid().toString());
		long assignedBefore = count("SELECT count(*) FROM rearm.version_assignments WHERE component = ?",
				w.b().getUuid());

		assertEquals(BOM_REFUSED, refusedText(() -> mint(key, mintInput(w.b(), base.getName(),
				sce(uri, head, "{}"), sce(uri, commit, cdx("urn:uuid:" + s1, 1))))));
		assertEquals(List.of(), sceArtifacts(commit));
		assertNull(sceArtifacts(head));
		assertEquals(0, artifactRowsWithSerial(org, s1));
		assertEquals(1, rebom.versionsStored(s1));
		assertEquals(releasesBefore, count("SELECT count(*) FROM rearm.releases WHERE record_data->>'component' = ?",
				w.b().getUuid().toString()));
		assertEquals(assignedBefore + 1, count("SELECT count(*) FROM rearm.version_assignments WHERE component = ?",
				w.b().getUuid()));
		String reserved = reservedFor(w.b(), head);
		assertEquals(0, releaseRows(w.b(), reserved));

		assertEquals("Commit " + head + " already has version " + reserved + " on branch " + base.getUuid()
				+ "; pass --rebuild to reuse it", refusedText(() -> mint(key, mintInput(w.b(), base.getName(),
				sce(uri, head, cdx("urn:uuid:" + s3, 1)), sce(uri, commit, cdx("urn:uuid:" + s2, 1))))));
		assertEquals(0, artifactRowsWithSerial(org, s2));
		assertEquals(0, rebom.versionsStored(s2));

		Map<String, Object> retry = mintInput(w.b(), base.getName(), sce(uri, head, cdx("urn:uuid:" + s3, 1)),
				sce(uri, commit, cdx("urn:uuid:" + s2, 1)));
		retry.put("rebuild", true);
		VersionResponse vr = mint(key, retry);
		assertEquals(reserved, vr.version());
		assertEquals(assignedBefore + 1, count("SELECT count(*) FROM rearm.version_assignments WHERE component = ?",
				w.b().getUuid()));
		assertEquals(1, releaseRows(w.b(), reserved));
		assertOneSceArtifact(commit, rowsOf(org, s2).get(0));
		assertOneSceArtifact(head, rowsOf(org, s3).get(0));
	}

	@Test
	void aMintOnABranchTheCallCreatesAnswersAVersion() throws Exception {
		World w = world();
		ApiKey key = componentKey(w, w.b());
		String name = newBranchName("fdaw99b");
		Set<String> before = branchNames(w.b());
		Map<String, Object> input = new HashMap<>();
		input.put(CommonVariables.COMPONENT_FIELD, w.b().getUuid().toString());
		input.put(CommonVariables.BRANCH_FIELD, name);
		input.put(CommonVariables.ONLY_VERSION_FLAG, true);
		VersionResponse vr = mint(key, input);
		assertFalse(vr.version().isBlank());
		assertEquals(plus(before, name), branchNames(w.b()));
		assertEquals(1, count("SELECT count(*) FROM rearm.version_assignments WHERE branch = ?",
				branchUuid(w.b(), name)));
	}

	private ExecutionResult addManual(UserData user, UUID org, Component c, String version, Object... pairs) {
		Map<String, Object> input = new LinkedHashMap<>();
		input.put("org", org.toString());
		input.put("branch", branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow().getUuid().toString());
		input.put("version", version);
		for (int i = 0; i < pairs.length; i += 2) input.put((String) pairs[i], pairs[i + 1]);
		return as(user, ADD_MANUAL, Map.of("r", input));
	}

	private ReleaseLifecycle lifecycle(UUID release) {
		return sharedReleaseService.getReleaseData(release).orElseThrow().getLifecycle();
	}

	private VersionResponse mint(ApiKey key, Map<String, Object> input) throws Exception {
		return componentDataFetcher.getNewVersionProgrammatic(env(key, "newVersionInput", input));
	}

	private Map<String, Object> mintInput(Component c, String branchName, Map<String, Object> head,
			Map<String, Object> commit) {
		Map<String, Object> input = new HashMap<>();
		input.put(CommonVariables.COMPONENT_FIELD, c.getUuid().toString());
		input.put(CommonVariables.BRANCH_FIELD, branchName);
		input.put(CommonVariables.SOURCE_CODE_ENTRY_FIELD, head);
		input.put(CommonVariables.COMMITS_FIELD, new ArrayList<>(List.of(commit)));
		return input;
	}

	private String reservedFor(Component c, String commit) {
		List<String> rows = jdbcTemplate.queryForList("SELECT version FROM rearm.version_assignments"
				+ " WHERE component = ? AND commit = ?", String.class, c.getUuid(), commit);
		assertEquals(1, rows.size(), rows.toString());
		return rows.get(0);
	}
}
