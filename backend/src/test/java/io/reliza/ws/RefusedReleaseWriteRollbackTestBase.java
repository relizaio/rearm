/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.BranchData;
import io.reliza.model.Component;

/**
 * The row readings and refusal texts shared by the release write rollback tests: FDAW-87's
 * {@link RefusedReleaseWriteRollbackIntegrationTest} (the update and the programmatic creates) and
 * FDAW-99's {@link RefusedReleaseCreateRollbackIntegrationTest} (the manual add and the version mint).
 */
abstract class RefusedReleaseWriteRollbackTestBase extends SbomUpdateGuardProgrammaticTestBase {

	protected static final String LICENCE_REFUSED = "licenseExpression invalid: unknown licence id \"Apache\"";
	protected static final String EOS_AFTER_EOL = "eos must not be after eol (release lifecycle dates)";
	protected static final String REFUSED_LICENCE = "Apache License 2.0";

	/** The whole row as one string. Never used to compare two readings of a release row. */
	protected String row(String table, UUID uuid) {
		return jdbcTemplate.queryForObject("SELECT row_to_json(t)::text FROM rearm." + table + " t WHERE t.uuid = ?",
				String.class, uuid);
	}

	/**
	 * The whole release row as one string, without exactly the four {@code flow_control} keys of the
	 * auto-integrate worker, and with a {@code flow_control} that is empty without them read as null.
	 */
	protected String releaseRow(UUID uuid) {
		return jdbcTemplate.queryForObject("SELECT (to_jsonb(t) || jsonb_build_object('flow_control', NULLIF("
				+ "t.flow_control - 'autoIntegrateRequestedAt' - 'autoIntegrateSkipUntil' - 'autoIntegrateFailureCount'"
				+ " - 'autoIntegrateClaimedAt', '{}'::jsonb)))::text FROM rearm.releases t WHERE t.uuid = ?",
				String.class, uuid);
	}

	protected StatusEnum status(UUID artifact) {
		return artifactService.getArtifactData(artifact).orElseThrow().getStatus();
	}

	protected long count(String sql, Object arg) {
		return jdbcTemplate.queryForObject(sql, Long.class, arg);
	}

	protected Set<String> branchNames(Component component) {
		Set<String> names = new TreeSet<>();
		branchService.listBranchDataOfComponent(component.getUuid(), null).forEach(b -> names.add(b.getName()));
		return names;
	}

	protected static Set<String> plus(Set<String> names, String name) {
		Set<String> out = new TreeSet<>(names);
		out.add(name);
		return out;
	}

	protected UUID branchUuid(Component component, String name) {
		List<BranchData> found = branchService.listBranchDataOfComponent(component.getUuid(), null).stream()
				.filter(b -> name.equals(b.getName())).toList();
		assertEquals(1, found.size(), found.toString());
		return found.get(0).getUuid();
	}

	protected static String newBranchName(String prefix) {
		byte[] b = new byte[16];
		ThreadLocalRandom.current().nextBytes(b);
		return prefix + HexFormat.of().formatHex(b);
	}

	@SuppressWarnings("unchecked")
	protected void assertOneSceArtifact(String commit, UUID artifact) {
		List<Object> listed = sceArtifacts(commit);
		assertEquals(1, listed.size(), String.valueOf(listed));
		assertEquals(artifact.toString(), ((Map<String, Object>) listed.get(0)).get("artifactUuid"));
	}

	protected static String refusedText(ThrowingCall call) {
		return assertThrows(RelizaException.class, call::run).getMessage();
	}
}
